package dev.digitalcloset.server.outfits

import dev.digitalcloset.server.module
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

class OutfitRouteTest {
    @TempDir lateinit var directory: Path

    @Test
    fun ownerCanGenerateSaveReplaceAndExcludeOnlyTheExactCombination() = testApplication {
        val path = directory.resolve("outfits.sqlite")
        environment {
            config = MapApplicationConfig(
                "jwt.secret" to Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(ByteArray(32) { it.toByte() }),
                "database.path" to path.toString(),
            )
        }
        application { module() }
        suspend fun register(email: String): String {
            val response = client.post("/api/v1/auth/register") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"$email","password":"long-password-2026"}""")
            }
            assertEquals(HttpStatusCode.Created, response.status)
            return Json.parseToJsonElement(response.bodyAsText()).jsonObject
                .getValue("accessToken").jsonPrimitive.content
        }
        val owner = register("outfit-owner@example.com")
        val other = register("outfit-other@example.com")
        val invalidLimit = client.post("/api/v1/outfits/generate") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody("""{"limit":0}""")
        }
        assertEquals(HttpStatusCode.BadRequest, invalidLimit.status)
        assertEquals(
            """{"code":"unsupported_filter","message":"Occasion and style filters are not available until garment metadata is supported"}""",
            invalidLimit.bodyAsText(),
        )
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                val ownerId = statement.executeQuery(
                    "SELECT id FROM users WHERE normalized_email = 'outfit-owner@example.com'",
                ).use { rows -> check(rows.next()); rows.getString(1) }
                val otherId = statement.executeQuery(
                    "SELECT id FROM users WHERE normalized_email = 'outfit-other@example.com'",
                ).use { rows -> check(rows.next()); rows.getString(1) }
                for ((id, userId, category) in listOf(
                    Triple("top-a", ownerId, "top"),
                    Triple("top-b", ownerId, "top"),
                    Triple("bottom", ownerId, "bottom"),
                    Triple("foreign", otherId, "shoes"),
                )) {
                    statement.executeUpdate(
                        """
                        INSERT INTO media_uploads(id, owner_id, object_key, mime_type, byte_size,
                                                  status, expires_at, created_at)
                        VALUES ('media-$id', '$userId', 'photos/$userId/$id', 'image/jpeg',
                                128, 'attached', 9999999999999, 1)
                        """.trimIndent(),
                    )
                    statement.executeUpdate(
                        """
                        INSERT INTO garments(id, owner_id, photo_upload_id, photo_key, category,
                                             color, tags, season, notes, status, available,
                                             created_at, updated_at, name, occasions, styles)
                        VALUES ('$id', '$userId', 'media-$id', 'photos/$userId/$id',
                                '$category', 'navy', '["minimal"]', 'all', '',
                                'active', 1, 1, 1, '$id',
                                '${if (id == "top-b") "[\"casual\"]" else "[\"formal\"]"}',
                                '${if (id == "top-b") "[\"sport\"]" else "[\"classic\"]"}')
                        """.trimIndent(),
                    )
                }
            }
        }
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.post("/api/v1/outfits/generate") {
                contentType(ContentType.Application.Json)
                setBody("{}")
            }.status,
        )
        suspend fun generate() = client.post("/api/v1/outfits/generate") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody("""{"limit":10}""")
        }
        val generated = generate()
        assertEquals(HttpStatusCode.OK, generated.status)
        val outfits = Json.parseToJsonElement(generated.bodyAsText()).jsonObject
            .getValue("outfits").jsonArray
        assertEquals(2, outfits.size)
        suspend fun filtered() = client.post("/api/v1/outfits/generate") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody("""{"occasion":"formal","style":"classic","limit":10}""")
        }
        val initiallyFiltered = filtered()
        assertEquals(HttpStatusCode.OK, initiallyFiltered.status)
        assertEquals(listOf("bottom,top-a"),
            Json.parseToJsonElement(initiallyFiltered.bodyAsText()).jsonObject.getValue("outfits").jsonArray
                .map { it.jsonObject.getValue("comboSignature").jsonPrimitive.content })
        val edited = client.patch("/api/v1/garments/top-b") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody("""{"occasions":["formal"],"styles":["classic"],"name":"Evening top"}""")
        }
        assertEquals(HttpStatusCode.OK, edited.status)
        assertEquals("Evening top",
            Json.parseToJsonElement(edited.bodyAsText()).jsonObject.getValue("name").jsonPrimitive.content)
        val styledGarments = client.get("/api/v1/garments?style=classic") {
            header(HttpHeaders.Authorization, "Bearer $owner")
        }
        assertEquals(HttpStatusCode.OK, styledGarments.status)
        assertEquals(3, Json.parseToJsonElement(styledGarments.bodyAsText()).jsonArray.size)
        val otherStyle = client.get("/api/v1/garments?style=sport") {
            header(HttpHeaders.Authorization, "Bearer $owner")
        }
        assertEquals(HttpStatusCode.OK, otherStyle.status)
        assertTrue(Json.parseToJsonElement(otherStyle.bodyAsText()).jsonArray.isEmpty())
        assertEquals(2,
            Json.parseToJsonElement(filtered().bodyAsText()).jsonObject.getValue("outfits").jsonArray.size)
        val first = outfits.first().jsonObject
        val id = first.getValue("id").jsonPrimitive.content
        val signature = first.getValue("comboSignature").jsonPrimitive.content
        assertTrue(signature in listOf("bottom,top-a", "bottom,top-b"))
        assertEquals(
            HttpStatusCode.NotFound,
            client.get("/api/v1/outfits/$id") {
                header(HttpHeaders.Authorization, "Bearer $other")
            }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.post("/api/v1/outfits/$id/save") {
                header(HttpHeaders.Authorization, "Bearer $other")
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.post("/api/v1/outfits/$id/save") {
                header(HttpHeaders.Authorization, "Bearer $owner")
            }.status,
        )
        val saved = client.get("/api/v1/outfits/saved") {
            header(HttpHeaders.Authorization, "Bearer $owner")
        }
        assertEquals(HttpStatusCode.OK, saved.status)
        assertTrue(Json.parseToJsonElement(saved.bodyAsText()).jsonArray.any {
            it.jsonObject.getValue("id").jsonPrimitive.content == id
        })
        assertEquals(
            HttpStatusCode.NotFound,
            client.post("/api/v1/outfits/$id/feedback") {
                header(HttpHeaders.Authorization, "Bearer $other")
                contentType(ContentType.Application.Json)
                setBody("""{"signal":"NEVER_SUGGEST_AGAIN"}""")
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.post("/api/v1/outfits/$id/feedback") {
                header(HttpHeaders.Authorization, "Bearer $owner")
                contentType(ContentType.Application.Json)
                setBody("""{"signal":"NEVER_SUGGEST_AGAIN"}""")
            }.status,
        )
        val remaining = Json.parseToJsonElement(generate().bodyAsText()).jsonObject
            .getValue("outfits").jsonArray
        assertEquals(1, remaining.size)
        assertTrue(remaining.single().jsonObject.getValue("comboSignature").jsonPrimitive.content != signature)
        val replacementId = if (signature.contains("top-a")) "top-b" else "top-a"
        val secondId = outfits.last().jsonObject.getValue("id").jsonPrimitive.content
        val replaced = client.post("/api/v1/outfits/$secondId/replace-item") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody("""{"garmentId":"$replacementId","replacementId":"${if (replacementId == "top-a") "top-b" else "top-a"}"}""")
        }
        assertEquals(HttpStatusCode.OK, replaced.status)
        assertEquals(
            signature,
            Json.parseToJsonElement(replaced.bodyAsText()).jsonObject
                .getValue("comboSignature").jsonPrimitive.content,
        )
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { it.execute("PRAGMA foreign_keys = ON") }
            val foreignOwner = connection.prepareStatement(
                "SELECT owner_id FROM garments WHERE id = 'foreign'",
            ).use { statement ->
                statement.executeQuery().use { rows -> check(rows.next()); rows.getString(1) }
            }
            val ownerId = connection.prepareStatement(
                "SELECT owner_id FROM outfits WHERE id = ?",
            ).use { statement ->
                statement.setString(1, id)
                statement.executeQuery().use { rows -> check(rows.next()); rows.getString(1) }
            }
            assertTrue(foreignOwner != ownerId)
            val crossOwnerInsert = runCatching {
                connection.prepareStatement(
                    "INSERT INTO outfit_items(owner_id,outfit_id,garment_id,position) VALUES(?,?,?,?)",
                ).use { statement ->
                    statement.setString(1, ownerId)
                    statement.setString(2, id)
                    statement.setString(3, "foreign")
                    statement.setInt(4, 99)
                    statement.executeUpdate()
                }
            }
            assertTrue(crossOwnerInsert.isFailure)
        }
    }
}
