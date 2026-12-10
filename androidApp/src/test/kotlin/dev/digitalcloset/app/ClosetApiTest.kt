package dev.digitalcloset.app

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ClosetApiTest {
    @Test
    fun usbPhoneUsesLoopbackWhileEmulatorKeepsItsDevelopmentAddress() {
        assertEquals("http://127.0.0.1:8080", developmentApiUrl(DevelopmentTarget.USB_PHONE))
        assertEquals("http://10.0.2.2:8080", developmentApiUrl(DevelopmentTarget.EMULATOR))
        ClosetApi(developmentApiUrl(DevelopmentTarget.USB_PHONE))
        ClosetApi(developmentApiUrl(DevelopmentTarget.EMULATOR))
    }

    @Test
    fun usbPhoneAcceptsLoopbackStorageButRejectsInsecureEmulatorAndLanStorage() {
        val api = ClosetApi(developmentApiUrl(DevelopmentTarget.USB_PHONE))
        assertEquals("127.0.0.1", api.validateSignedUrl("http://127.0.0.1:9000/photo").host)
        for (url in listOf("http://10.0.2.2:9000/photo", "http://192.168.1.10:9000/photo")) {
            val error = assertFailsWith<IllegalArgumentException> { api.validateSignedUrl(url) }
            assertEquals("Signed photo URL must use HTTPS", error.message)
        }
    }

    @Test
    fun connectedJourneyUsesOwnerTokenAndSignedUploadHeaders() {
        val requests = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            requests += "${exchange.requestMethod} $path ${exchange.requestHeaders.getFirst("Authorization") ?: ""}"
            val body = when (path) {
                "/api/v1/auth/register" -> """{"accessToken":"private-token","refreshToken":"refresh"}"""
                "/api/v1/media/upload-url" -> """{"uploadId":"photo-1","url":"http://127.0.0.1:${server.address.port}/signed","headers":{"Content-Type":"image/png"},"expiresAt":9999999999}"""
                "/signed" -> {
                    assertEquals("image/png", exchange.requestHeaders.getFirst("Content-Type"))
                    assertEquals(null, exchange.requestHeaders.getFirst("Authorization"))
                    assertTrue(exchange.requestBody.readBytes().contentEquals(byteArrayOf(1, 2, 3)))
                    ""
                }
                "/api/v1/media/photo-1/confirm" -> """{"uploadId":"photo-1"}"""
                "/api/v1/garments" -> if (exchange.requestMethod == "GET") {
                    """[{"id":"g1","photoId":"photo-1","category":"top","color":"blue","tags":[],"season":"all","notes":"","status":"active","available":true,"name":"Blue shirt"}]"""
                } else {
                    """{"id":"g1","photoId":"photo-1","category":"top","color":"blue","tags":[],"season":"all","notes":"","status":"active","available":true,"name":"Blue shirt"}"""
                }
                "/api/v1/outfits/generate" -> """{"outfits":[{"id":"o1","garmentIds":["g1"],"comboSignature":"g1","score":1,"explanation":"Blue shirt works","status":"suggested"}],"missingItems":[]}"""
                else -> error("Unexpected path $path")
            }
            val response = body.toByteArray()
            exchange.sendResponseHeaders(if (path == "/signed") 200 else 200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val api = ClosetApi("http://127.0.0.1:${server.address.port}")
            val session = api.register("owner@example.test", "password123")
            val garment = api.addGarment(session.accessToken, byteArrayOf(1, 2, 3), "image/png", "Blue shirt", "top")
            assertEquals("g1", garment.id)
            assertEquals("Blue shirt", api.garments(session.accessToken).single().name)
            assertEquals("Blue shirt works", api.generate(session.accessToken).outfits.single().explanation)
            assertEquals(
                listOf("POST /api/v1/auth/register ", "POST /api/v1/media/upload-url Bearer private-token",
                    "PUT /signed ", "POST /api/v1/media/photo-1/confirm Bearer private-token",
                    "POST /api/v1/garments Bearer private-token", "GET /api/v1/garments Bearer private-token",
                    "POST /api/v1/outfits/generate Bearer private-token"),
                requests,
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun rejectsSignedUploadOnNonLoopbackHttpWithoutSendingBytes() {
        val api = ClosetApi("https://example.test")
        assertFailsWith<IllegalArgumentException> {
            api.validateSignedUrl("http://example.test/private")
        }
    }

    @Test
    fun deniedLoginShowsServerErrorWithoutExposingCredentials() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/auth/login") { exchange ->
            val body = """{"code":"invalid_credentials","message":"Invalid credentials"}""".toByteArray()
            exchange.sendResponseHeaders(401, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val error = assertFailsWith<IllegalStateException> {
                ClosetApi("http://127.0.0.1:${server.address.port}")
                    .login("person@example.test", "private-password")
            }
            assertEquals("Invalid credentials (401)", error.message)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun creationIsPublishedBeforeARefreshFailure() {
        val events = mutableListOf<String>()
        assertFailsWith<IllegalStateException> {
            commitBeforeRefresh(
                create = { events += "created"; "g1" },
                publish = { events += "published:$it" },
                refresh = { _: String -> events += "refresh"; throw IllegalStateException("offline") },
            )
        }
        assertEquals(listOf("created", "published:g1", "refresh"), events)
    }

    @Test
    fun emulatorHostIsValidOnlyForLocalDevelopmentSignedUploads() {
        val api = ClosetApi("http://10.0.2.2:8080")
        assertEquals("10.0.2.2", api.validateSignedUrl("http://10.0.2.2:9000/photo").host)
        assertFailsWith<IllegalArgumentException> {
            ClosetApi("https://api.example.test")
                .validateSignedUrl("http://10.0.2.2:9000/photo")
        }
    }
}
