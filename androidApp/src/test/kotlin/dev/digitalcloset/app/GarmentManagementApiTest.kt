package dev.digitalcloset.app

import com.sun.net.httpserver.HttpServer
import dev.digitalcloset.contracts.GarmentResponse
import dev.digitalcloset.contracts.UpdateGarmentRequest
import java.net.InetSocketAddress
import java.util.Collections
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GarmentManagementApiTest {
    private val garment = GarmentResponse(
        "g1", "photo-1", "top", "blue", listOf("casual"), "all", "",
        "active", true, "Blue shirt", listOf("daily"), listOf("casual"),
    )

    private data class Call(val method: String, val path: String, val authorization: String?, val body: String)

    @Test
    fun privatePhotoUsesOwnerAuthorizationOnlyForSigning() {
        val calls = Collections.synchronizedList(mutableListOf<Call>())
        val server = server(calls) { path, _, port ->
            when (path) {
                "/api/v1/media/photo-1/read-url" -> 200 to
                    """{"url":"http://127.0.0.1:$port/object","expiresAt":9999999999}"""
                "/object" -> 200 to "photo-bytes"
                else -> 404 to ""
            }
        }
        try {
            assertContentEquals("photo-bytes".toByteArray(), api(server).photoBytes("owner-token", "photo-1"))
            assertEquals(listOf("GET", "GET"), calls.map { it.method })
            assertEquals("Bearer owner-token", calls[0].authorization)
            assertEquals("/api/v1/media/photo-1/read-url", calls[0].path)
            assertEquals("/object", calls[1].path)
            assertEquals(null, calls[1].authorization)
        } finally { server.stop(0) }
    }

    @Test
    fun deniedPhotoDoesNotRequestStorage() {
        val calls = Collections.synchronizedList(mutableListOf<Call>())
        val server = server(calls) { _, _, _ ->
            404 to """{"code":"not_found","message":"Photo was not found"}"""
        }
        try {
            assertFailsWith<IllegalStateException> { api(server).photoBytes("other-owner", "photo-1") }
            assertEquals(1, calls.size)
        } finally { server.stop(0) }
    }

    @Test
    fun privatePhotoRejectsInsecureNonLocalStorageBeforeFetching() {
        val calls = Collections.synchronizedList(mutableListOf<Call>())
        val server = server(calls) { _, _, _ ->
            200 to """{"url":"http://example.test/private","expiresAt":9999999999}"""
        }
        try {
            assertFailsWith<IllegalArgumentException> { api(server).photoBytes("owner-token", "photo-1") }
            assertEquals(1, calls.size)
        } finally { server.stop(0) }
    }

    @Test
    fun privatePhotoDoesNotFollowStorageRedirects() {
        val calls = Collections.synchronizedList(mutableListOf<Call>())
        val server = server(calls) { path, _, port ->
            if (path.endsWith("read-url")) {
                200 to """{"url":"http://127.0.0.1:$port/redirect","expiresAt":9999999999}"""
            } else 302 to ""
        }
        try {
            assertFailsWith<IllegalStateException> { api(server).photoBytes("owner-token", "photo-1") }
            assertEquals(listOf("/api/v1/media/photo-1/read-url", "/redirect"), calls.map { it.path })
            assertEquals(null, calls.last().authorization)
        } finally { server.stop(0) }
    }

    @Test
    fun privatePhotoRejectsResponsesAboveTenMiB() {
        val calls = Collections.synchronizedList(mutableListOf<Call>())
        val oversized = "x".repeat(10_485_761)
        val server = server(calls) { path, _, port ->
            if (path.endsWith("read-url")) {
                200 to """{"url":"http://127.0.0.1:$port/object","expiresAt":9999999999}"""
            } else 200 to oversized
        }
        try {
            assertFailsWith<IllegalArgumentException> { api(server).photoBytes("owner-token", "photo-1") }
        } finally { server.stop(0) }
    }

    @Test
    fun privatePhotoAlsoBoundsChunkedResponses() {
        val calls = Collections.synchronizedList(mutableListOf<Call>())
        val oversized = "x".repeat(10_485_761)
        val server = server(calls) { path, _, port ->
            if (path.endsWith("read-url")) {
                200 to """{"url":"http://127.0.0.1:$port/chunked","expiresAt":9999999999}"""
            } else 200 to oversized
        }
        try {
            assertFailsWith<IllegalArgumentException> { api(server).photoBytes("owner-token", "photo-1") }
        } finally { server.stop(0) }
    }

    @Test
    fun editSendsPatchWithOnlyRequestedFieldsAndOwnerToken() {
        val calls = Collections.synchronizedList(mutableListOf<Call>())
        val updated = garment.copy(name = "Camisa de algodón · edición", color = "green")
        val server = server(calls) { _, _, _ -> 200 to Json.encodeToString(updated) }
        try {
            assertEquals(updated, api(server).updateGarment(
                "owner-token", "g1", UpdateGarmentRequest(name = "Camisa de algodón · edición", color = "green"),
            ))
            val call = calls.single()
            assertEquals("PATCH", call.method)
            assertEquals("/api/v1/garments/g1", call.path)
            assertEquals("Bearer owner-token", call.authorization)
            val payload = Json.parseToJsonElement(call.body).jsonObject
            assertEquals(setOf("name", "color"), payload.keys)
            assertEquals("Camisa de algodón · edición", payload.getValue("name").jsonPrimitive.content)
            assertEquals("green", payload.getValue("color").jsonPrimitive.content)
        } finally { server.stop(0) }
    }

    @Test
    fun archiveAndRestoreChangeOnlyStatus() {
        val calls = Collections.synchronizedList(mutableListOf<Call>())
        val server = server(calls) { _, body, _ ->
            val status = Json.parseToJsonElement(body).jsonObject.getValue("status").jsonPrimitive.content
            200 to Json.encodeToString(garment.copy(status = status))
        }
        try {
            val api = api(server)
            assertEquals("archived", api.updateGarment("owner-token", "g1",
                UpdateGarmentRequest(status = "archived")).status)
            assertEquals("active", api.updateGarment("owner-token", "g1",
                UpdateGarmentRequest(status = "active")).status)
            calls.forEach {
                assertEquals("PATCH", it.method)
                assertEquals("Bearer owner-token", it.authorization)
                assertEquals(setOf("status"), Json.parseToJsonElement(it.body).jsonObject.keys)
            }
            assertEquals(2, calls.size)
        } finally { server.stop(0) }
    }

    @Test
    fun patchDoesNotFollowRedirectsWithTheOwnerToken() {
        val calls = Collections.synchronizedList(mutableListOf<Call>())
        val server = server(calls) { _, _, _ -> 302 to "" }
        try {
            assertFailsWith<IllegalStateException> {
                api(server).updateGarment("owner-token", "g1", UpdateGarmentRequest(name = "Edited"))
            }
            assertEquals(1, calls.size)
        } finally { server.stop(0) }
    }

    @Test
    fun unexpectedDeleteSuccessStatusDoesNotRemoveLocalGarment() {
        val calls = Collections.synchronizedList(mutableListOf<Call>())
        val server = server(calls) { _, _, _ -> 200 to "{}" }
        try {
            var removed = false
            assertFailsWith<IllegalStateException> {
                commitBeforeRefresh(
                    create = { api(server).deleteGarment("owner-token", "g1") },
                    publish = { removed = true },
                    refresh = {},
                )
            }
            assertFalse(removed)
        } finally { server.stop(0) }
    }

    @Test
    fun deleteAcceptsNoContentAndDoesNotPublishOnFailure() {
        val calls = Collections.synchronizedList(mutableListOf<Call>())
        val fail = java.util.concurrent.atomic.AtomicBoolean(false)
        val server = server(calls) { _, _, _ ->
            if (fail.get()) 500 to """{"code":"cleanup_failed","message":"Storage cleanup failed"}""" else 204 to ""
        }
        try {
            val api = api(server)
            var removed = false
            commitBeforeRefresh(
                create = { api.deleteGarment("owner-token", "g1") },
                publish = { removed = true },
                refresh = {},
            )
            assertTrue(removed)
            assertEquals("DELETE", calls.single().method)
            assertEquals("Bearer owner-token", calls.single().authorization)
            assertEquals("", calls.single().body)
            fail.set(true)
            removed = false
            assertFailsWith<IllegalStateException> {
                commitBeforeRefresh(
                    create = { api.deleteGarment("owner-token", "g1") },
                    publish = { removed = true },
                    refresh = {},
                )
            }
            assertFalse(removed)
        } finally { server.stop(0) }
    }

    private fun api(server: HttpServer) = ClosetApi("http://127.0.0.1:${server.address.port}")

    private fun server(
        calls: MutableList<Call>,
        response: (path: String, body: String, port: Int) -> Pair<Int, String>,
    ): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            val body = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            calls += Call(exchange.requestMethod, path, exchange.requestHeaders.getFirst("Authorization"), body)
            val (status, text) = response(path, body, server.address.port)
            if (status == 302) exchange.responseHeaders.add("Location", "/must-not-follow")
            if (status == 204) {
                exchange.sendResponseHeaders(status, -1)
                exchange.close()
            } else {
                val bytes = text.toByteArray()
                exchange.sendResponseHeaders(status, if (path == "/chunked") 0 else bytes.size.toLong())
                try {
                    exchange.responseBody.use { it.write(bytes) }
                } catch (_: java.io.IOException) {
                    exchange.close() // Expected when an oversized response is rejected early.
                }
            }
        }
        server.start()
        return server
    }
}
