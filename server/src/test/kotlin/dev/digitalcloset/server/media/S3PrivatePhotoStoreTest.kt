package dev.digitalcloset.server.media

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class S3PrivatePhotoStoreTest {
    @Test
    fun photoStorageRequiresACompleteExplicitConfiguration() {
        assertNull(S3PhotoConfig.fromEnvironment(emptyMap()))
        assertFailsWith<IllegalStateException> {
            S3PhotoConfig.fromEnvironment(mapOf("PHOTO_S3_BUCKET" to "photos"))
        }
        assertFailsWith<IllegalStateException> {
            S3PhotoConfig.fromEnvironment(configValues() + ("PHOTO_S3_ENDPOINT" to "http://example.com"))
        }
    }

    @Test
    fun signedUrlsUsePrivateBucketAndExpireWithoutContactingStorage() {
        val config = requireNotNull(S3PhotoConfig.fromEnvironment(configValues()))
        S3PrivatePhotoStore(config).use { photos ->
            val upload = photos.presignUpload("photos/owner/random", "image/jpeg", 128)
            assertTrue(upload.url.contains("/private-closet/photos/owner/random"))
            assertTrue(upload.url.contains("X-Amz-Expires=300"))
            assertFalse(upload.url.contains("fixture-secret"))
            assertEquals("image/jpeg", upload.headers["content-type"])
            val read = photos.presignRead("photos/owner/random")
            assertTrue(read.contains("X-Amz-Expires=300"))
            assertTrue(read.contains("/private-closet/photos/owner/random"))
        }
    }

    @Test
    fun explicitLocalEndpointHandlesUploadConfirmationAndDeletion() {
        val objectPath = "/private-closet/photos/owner/random"
        var storedType: String? = null
        var storedSize: Long? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext(objectPath) { exchange ->
            when (exchange.requestMethod) {
                "PUT" -> {
                    storedType = exchange.requestHeaders.getFirst("Content-Type")
                    storedSize = exchange.requestBody.use { it.readAllBytes().size.toLong() }
                    exchange.sendResponseHeaders(200, -1)
                }
                "HEAD" -> {
                    if (storedSize == null) {
                        exchange.sendResponseHeaders(404, -1)
                    } else {
                        exchange.responseHeaders.add("Content-Type", storedType)
                        exchange.responseHeaders.add("Content-Length", storedSize.toString())
                        exchange.sendResponseHeaders(200, -1)
                    }
                }
                "DELETE" -> {
                    storedType = null
                    storedSize = null
                    exchange.sendResponseHeaders(204, -1)
                }
                else -> exchange.sendResponseHeaders(405, -1)
            }
            exchange.close()
        }
        server.start()
        try {
            val config = requireNotNull(S3PhotoConfig.fromEnvironment(
                configValues() + ("PHOTO_S3_ENDPOINT" to "http://127.0.0.1:${server.address.port}"),
            ))
            S3PrivatePhotoStore(config).use { photos ->
                val key = "photos/owner/random"
                assertNull(photos.metadata(key))
                val upload = photos.presignUpload(key, "image/jpeg", 128)
                val request = HttpRequest.newBuilder(URI.create(upload.url))
                    .header("Content-Type", requireNotNull(upload.headers["content-type"]))
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(ByteArray(128)))
                    .build()
                assertEquals(200, HttpClient.newHttpClient()
                    .send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
                assertEquals(PhotoMetadata("image/jpeg", 128), photos.metadata(key))
                photos.delete(key)
                assertNull(photos.metadata(key))
            }
        } finally {
            server.stop(0)
        }
    }

    private fun configValues() = mapOf(
        "PHOTO_S3_ENDPOINT" to "https://photos.example.invalid",
        "PHOTO_S3_BUCKET" to "private-closet",
        "PHOTO_S3_REGION" to "us-east-1",
        "PHOTO_S3_ACCESS_KEY" to "fixture-key",
        "PHOTO_S3_SECRET_KEY" to "fixture-secret",
    )
}
