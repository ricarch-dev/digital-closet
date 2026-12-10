package dev.digitalcloset.server.garments

import dev.digitalcloset.server.module
import dev.digitalcloset.server.auth.ServerSettings
import dev.digitalcloset.server.db.ClosetDatabase
import dev.digitalcloset.server.media.PhotoMetadata
import dev.digitalcloset.server.media.PrivatePhotoStore
import dev.digitalcloset.server.media.SignedUpload
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.testApplication
import java.nio.file.Path
import java.nio.file.Files
import java.security.MessageDigest
import java.sql.DriverManager
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir

class MediaGarmentRouteTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun signingFailureDoesNotPersistAnUnusableUpload() = testApplication {
        val path = directory.resolve("signing-failure.sqlite")
        val config = MapApplicationConfig(
            "jwt.secret" to Base64.getUrlEncoder().withoutPadding()
                .encodeToString(ByteArray(32) { it.toByte() }),
            "database.path" to path.toString(),
        )
        val photos = FakePhotos()
        environment { this.config = config }
        application {
            module(ServerSettings.fromApplicationConfig(config), ClosetDatabase.open(path.toString()), photos)
        }
        val registration = client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"failed-signature@example.com","password":"long-password-2026"}""")
        }
        val token = Json.parseToJsonElement(registration.bodyAsText()).jsonObject
            .getValue("accessToken").jsonPrimitive.content
        fun databaseHash() = MessageDigest.getInstance("SHA-256")
            .digest(Files.readAllBytes(path)).joinToString("") { "%02x".format(it) }
        suspend fun upload() = client.post("/api/v1/media/upload-url") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"contentType":"image/jpeg","byteSize":128}""")
        }
        repeat(2) {
            val before = databaseHash()
            photos.failNextSign = true
            val response = upload()
            assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
            assertEquals(
                """{"code":"photo_storage_unavailable","message":"Private photo storage is unavailable"}""",
                response.bodyAsText(),
            )
            assertEquals(before, databaseHash())
        }
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT COUNT(*) FROM media_uploads").use { rows ->
                    check(rows.next())
                    assertEquals(0, rows.getInt(1))
                }
            }
        }
        val recovered = upload()
        assertEquals(HttpStatusCode.Created, recovered.status)
        val uploadId = Json.parseToJsonElement(recovered.bodyAsText()).jsonObject
            .getValue("uploadId").jsonPrimitive.content
        photos.completeUpload("image/jpeg", 128)
        assertEquals(
            HttpStatusCode.OK,
            client.post("/api/v1/media/$uploadId/confirm") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.get("/api/v1/media/$uploadId/read-url") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }.status,
        )
    }

    @Test
    fun missingPrivateStorageDoesNotCreatePendingUploads() = testApplication {
        val path = directory.resolve("without-storage.sqlite")
        val config = MapApplicationConfig(
            "jwt.secret" to Base64.getUrlEncoder().withoutPadding()
                .encodeToString(ByteArray(32) { it.toByte() }),
            "database.path" to path.toString(),
        )
        environment { this.config = config }
        application { module() }
        val registration = client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"no-storage@example.com","password":"long-password-2026"}""")
        }
        val token = Json.parseToJsonElement(registration.bodyAsText()).jsonObject
            .getValue("accessToken").jsonPrimitive.content
        val response = client.post("/api/v1/media/upload-url") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"contentType":"image/jpeg","byteSize":128}""")
        }
        assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT COUNT(*) FROM media_uploads").use { rows ->
                    check(rows.next())
                    assertEquals(0, rows.getInt(1))
                }
            }
        }
    }

    @Test
    fun ownerControlsUploadConfirmationReadAndGarmentLifecycle() = testApplication {
        val config = MapApplicationConfig(
            "jwt.secret" to Base64.getUrlEncoder().withoutPadding()
                .encodeToString(ByteArray(32) { it.toByte() }),
            "database.path" to directory.resolve("closet.sqlite").toString(),
        )
        val photos = FakePhotos()
        environment { this.config = config }
        application {
            module(ServerSettings.fromApplicationConfig(config), ClosetDatabase.open(
                directory.resolve("closet.sqlite").toString(),
            ), photos)
        }
        suspend fun register(email: String): String {
            val response = client.post("/api/v1/auth/register") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"$email","password":"long-password-2026"}""")
            }
            assertEquals(HttpStatusCode.Created, response.status)
            return Json.parseToJsonElement(response.bodyAsText()).jsonObject
                .getValue("accessToken").jsonPrimitive.content
        }
        val owner = register("photo-owner@example.com")
        val other = register("photo-other@example.com")
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.post("/api/v1/media/upload-url") {
                contentType(ContentType.Application.Json)
                setBody("""{"contentType":"image/jpeg","byteSize":128}""")
            }.status,
        )
        for (body in listOf(
            """{"contentType":"image/gif","byteSize":128}""",
            """{"contentType":"image/jpeg","byteSize":10485761}""",
        )) {
            assertEquals(
                HttpStatusCode.BadRequest,
                client.post("/api/v1/media/upload-url") {
                    header(HttpHeaders.Authorization, "Bearer $owner")
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }.status,
            )
        }
        val request = """{"contentType":"image/jpeg","byteSize":128}"""
        val upload = client.post("/api/v1/media/upload-url") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        assertEquals(HttpStatusCode.Created, upload.status)
        val uploadBody = Json.parseToJsonElement(upload.bodyAsText()).jsonObject
        val uploadId = uploadBody.getValue("uploadId").jsonPrimitive.content
        assertTrue(uploadBody.getValue("url").jsonPrimitive.content.startsWith("https://photos.example.invalid/"))
        assertEquals(
            HttpStatusCode.Conflict,
            client.post("/api/v1/media/$uploadId/confirm") {
                header(HttpHeaders.Authorization, "Bearer $owner")
            }.status,
        )
        photos.completeUpload("image/png", 128)
        assertEquals(
            HttpStatusCode.Conflict,
            client.post("/api/v1/media/$uploadId/confirm") {
                header(HttpHeaders.Authorization, "Bearer $owner")
            }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.get("/api/v1/media/$uploadId/read-url") {
                header(HttpHeaders.Authorization, "Bearer $owner")
            }.status,
        )
        photos.completeUpload("image/jpeg", 128)
        assertEquals(
            HttpStatusCode.NotFound,
            client.post("/api/v1/media/$uploadId/confirm") {
                header(HttpHeaders.Authorization, "Bearer $other")
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.post("/api/v1/media/$uploadId/confirm") {
                header(HttpHeaders.Authorization, "Bearer $owner")
            }.status,
        )
        val createBody =
            """{"uploadId":"$uploadId","category":"top","color":"navy","tags":["minimal"],"season":"all","notes":""}"""
        assertEquals(
            HttpStatusCode.NotFound,
            client.post("/api/v1/garments") {
                header(HttpHeaders.Authorization, "Bearer $other")
                contentType(ContentType.Application.Json)
                setBody(createBody)
            }.status,
        )
        val garment = client.post("/api/v1/garments") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody(createBody)
        }
        assertEquals(HttpStatusCode.Created, garment.status)
        val id = Json.parseToJsonElement(garment.bodyAsText()).jsonObject.getValue("id").jsonPrimitive.content
        val otherList = client.get("/api/v1/garments") { header(HttpHeaders.Authorization, "Bearer $other") }
        assertEquals(0, Json.parseToJsonElement(otherList.bodyAsText()).jsonArray.size)
        assertEquals(
            HttpStatusCode.NotFound,
            client.get("/api/v1/garments/$id") { header(HttpHeaders.Authorization, "Bearer $other") }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.patch("/api/v1/garments/$id") {
                header(HttpHeaders.Authorization, "Bearer $other")
                contentType(ContentType.Application.Json)
                setBody("""{"color":"red"}""")
            }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.delete("/api/v1/garments/$id") {
                header(HttpHeaders.Authorization, "Bearer $other")
            }.status,
        )
        val updated = client.patch("/api/v1/garments/$id") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody("""{"status":"archived","color":"cream"}""")
        }
        assertEquals(HttpStatusCode.OK, updated.status)
        assertEquals(
            "archived",
            Json.parseToJsonElement(updated.bodyAsText()).jsonObject.getValue("status").jsonPrimitive.content,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.get("/api/v1/media/$uploadId/read-url") {
                header(HttpHeaders.Authorization, "Bearer $other")
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.get("/api/v1/media/$uploadId/read-url") {
                header(HttpHeaders.Authorization, "Bearer $owner")
            }.status,
        )
        val filtered = client.get("/api/v1/garments?category=top&color=cream&tag=minimal") {
            header(HttpHeaders.Authorization, "Bearer $owner")
        }
        assertEquals(1, Json.parseToJsonElement(filtered.bodyAsText()).jsonArray.size)
        photos.failNextDelete = true
        assertEquals(
            HttpStatusCode.InternalServerError,
            client.delete("/api/v1/garments/$id") {
                header(HttpHeaders.Authorization, "Bearer $owner")
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.get("/api/v1/garments/$id") {
                header(HttpHeaders.Authorization, "Bearer $owner")
            }.status,
        )
        assertEquals(
            HttpStatusCode.NoContent,
            client.delete("/api/v1/garments/$id") {
                header(HttpHeaders.Authorization, "Bearer $owner")
            }.status,
        )
        assertEquals(1, photos.deleted.size)
        assertEquals(
            HttpStatusCode.NotFound,
            client.get("/api/v1/garments/$id") { header(HttpHeaders.Authorization, "Bearer $owner") }.status,
        )
    }

    private class FakePhotos : PrivatePhotoStore {
        private var key: String? = null
        private var metadata: PhotoMetadata? = null
        val deleted = mutableListOf<String>()
        var failNextSign = false
        var failNextDelete = false

        override fun presignUpload(key: String, contentType: String, byteSize: Long): SignedUpload {
            if (failNextSign) {
                failNextSign = false
                error("Simulated signing failure")
            }
            this.key = key
            return SignedUpload("https://photos.example.invalid/upload", mapOf("Content-Type" to contentType))
        }

        fun completeUpload(contentType: String, byteSize: Long) {
            metadata = PhotoMetadata(contentType, byteSize)
        }

        override fun metadata(key: String): PhotoMetadata? = metadata.takeIf { key == this.key }

        override fun presignRead(key: String): String = "https://photos.example.invalid/read"

        override fun delete(key: String) {
            if (failNextDelete) {
                failNextDelete = false
                error("Simulated photo storage failure")
            }
            deleted.add(key)
        }
    }
}
