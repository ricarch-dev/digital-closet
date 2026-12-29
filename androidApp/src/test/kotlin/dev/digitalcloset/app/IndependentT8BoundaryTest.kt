package dev.digitalcloset.app

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class IndependentT8BoundaryTest {
    @Test
    fun unexpectedDeleteSuccessCannotPublishRemoval() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") {
            it.sendResponseHeaders(202, -1)
            it.close()
        }
        server.start()
        try {
            val api = ClosetApi("http://127.0.0.1:${server.address.port}")
            var published = false
            var refreshed = false
            val error = assertFailsWith<IllegalStateException> {
                commitBeforeRefresh(
                    create = { api.deleteGarment("owner", "g") },
                    publish = { published = true },
                    refresh = { refreshed = true },
                )
            }
            assertEquals("Unexpected response (202)", error.message)
            assertEquals(false, published)
            assertEquals(false, refreshed)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun emptyPrivateObjectIsNotAcceptedAsPhoto() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val authorizations = mutableListOf<String?>()
        server.createContext("/") {
            authorizations += it.requestHeaders.getFirst("Authorization")
            if (it.requestURI.path.endsWith("/read-url")) {
                val body = """
                    {"url":"http://127.0.0.1:${server.address.port}/object","expiresAt":9999999999}
                """.trimIndent().toByteArray(Charsets.UTF_8)
                it.sendResponseHeaders(200, body.size.toLong())
                it.responseBody.use { output -> output.write(body) }
            } else {
                assertEquals("no-store", it.requestHeaders.getFirst("Cache-Control"))
                it.sendResponseHeaders(200, -1)
            }
            it.close()
        }
        server.start()
        try {
            val api = ClosetApi("http://127.0.0.1:${server.address.port}")
            val error = assertFailsWith<IllegalArgumentException> {
                api.photoBytes("owner", "p")
            }
            assertEquals("Cannot read photo", error.message)
            assertEquals(listOf("Bearer owner", null), authorizations)
        } finally {
            server.stop(0)
        }
    }
}
