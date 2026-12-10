package dev.digitalcloset.server.wishlist

import dev.digitalcloset.server.module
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
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir

class WishlistRouteTest {
    @TempDir lateinit var directory: Path

    @Test
    fun ownerCanManageCategoryOrPieceWithoutExposingItemsToOtherAccounts() = testApplication {
        environment {
            config = MapApplicationConfig(
                "jwt.secret" to Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(ByteArray(32) { it.toByte() }),
                "database.path" to directory.resolve("wishlist.sqlite").toString(),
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
        val owner = register("wishlist-owner@example.com")
        val other = register("wishlist-other@example.com")
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/wishlist-items").status)
        val created = client.post("/api/v1/wishlist-items") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody("""{"category":"outerwear","reason":"More combinations"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status)
        val item = Json.parseToJsonElement(created.bodyAsText()).jsonObject
        val id = item.getValue("id").jsonPrimitive.content
        assertEquals("pending", item.getValue("status").jsonPrimitive.content)
        assertEquals("outerwear", item.getValue("category").jsonPrimitive.content)
        assertEquals("More combinations", item.getValue("reason").jsonPrimitive.content)
        val piece = client.post("/api/v1/wishlist-items") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody("""{"piece":"Navy scarf","reason":"Winter outfit"}""")
        }
        assertEquals(HttpStatusCode.Created, piece.status)
        assertEquals("Navy scarf", Json.parseToJsonElement(piece.bodyAsText())
            .jsonObject.getValue("piece").jsonPrimitive.content)
        for (invalidBody in listOf(
            """{"category":"outerwear","piece":"Navy scarf","reason":"ambiguous"}""",
            """{"category":"","reason":"missing idea"}""",
        )) {
            val invalidCreate = client.post("/api/v1/wishlist-items") {
                header(HttpHeaders.Authorization, "Bearer $owner")
                contentType(ContentType.Application.Json)
                setBody(invalidBody)
            }
            assertEquals(HttpStatusCode.BadRequest, invalidCreate.status)
        }
        val otherItems = client.get("/api/v1/wishlist-items") {
            header(HttpHeaders.Authorization, "Bearer $other")
        }
        assertEquals(HttpStatusCode.OK, otherItems.status)
        assertTrue(Json.parseToJsonElement(otherItems.bodyAsText()).jsonArray.isEmpty())
        assertEquals(HttpStatusCode.Unauthorized, client.patch("/api/v1/wishlist-items/$id") {
            contentType(ContentType.Application.Json)
            setBody("""{"status":"added"}""")
        }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.delete("/api/v1/wishlist-items/$id").status)
        val denied = client.patch("/api/v1/wishlist-items/$id") {
            header(HttpHeaders.Authorization, "Bearer $other")
            contentType(ContentType.Application.Json)
            setBody("""{"status":"added"}""")
        }
        assertEquals(HttpStatusCode.NotFound, denied.status)
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/v1/wishlist-items/$id") {
            header(HttpHeaders.Authorization, "Bearer $other")
        }.status)
        val invalid = client.patch("/api/v1/wishlist-items/$id") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody("""{"status":"unknown"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, invalid.status)
        val ownItems = client.get("/api/v1/wishlist-items") {
            header(HttpHeaders.Authorization, "Bearer $owner")
        }
        assertEquals(2, Json.parseToJsonElement(ownItems.bodyAsText()).jsonArray.size)
        assertEquals("pending", Json.parseToJsonElement(ownItems.bodyAsText()).jsonArray
            .first { it.jsonObject.getValue("id").jsonPrimitive.content == id }
            .jsonObject.getValue("status").jsonPrimitive.content)
        val updated = client.patch("/api/v1/wishlist-items/$id") {
            header(HttpHeaders.Authorization, "Bearer $owner")
            contentType(ContentType.Application.Json)
            setBody("""{"status":"added"}""")
        }
        assertEquals(HttpStatusCode.OK, updated.status)
        assertEquals("added", Json.parseToJsonElement(updated.bodyAsText())
            .jsonObject.getValue("status").jsonPrimitive.content)
        for (status in listOf("discarded", "pending")) {
            val transition = client.patch("/api/v1/wishlist-items/$id") {
                header(HttpHeaders.Authorization, "Bearer $owner")
                contentType(ContentType.Application.Json)
                setBody("""{"status":"$status"}""")
            }
            assertEquals(HttpStatusCode.OK, transition.status)
            assertEquals(status, Json.parseToJsonElement(transition.bodyAsText())
                .jsonObject.getValue("status").jsonPrimitive.content)
        }
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/wishlist-items/$id") {
            header(HttpHeaders.Authorization, "Bearer $owner")
        }.status)
        val remaining = client.get("/api/v1/wishlist-items") {
            header(HttpHeaders.Authorization, "Bearer $owner")
        }
        assertEquals(1, Json.parseToJsonElement(remaining.bodyAsText()).jsonArray.size)
    }
}
