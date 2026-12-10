package dev.digitalcloset.server.deletion

import com.auth0.jwt.JWT
import dev.digitalcloset.server.auth.PasswordHasher
import dev.digitalcloset.server.auth.ServerSettings
import dev.digitalcloset.server.db.AuthStore
import dev.digitalcloset.server.db.ClosetDatabase
import dev.digitalcloset.server.db.GarmentStore
import dev.digitalcloset.server.media.PhotoMetadata
import dev.digitalcloset.server.media.PhotoUploadPolicy
import dev.digitalcloset.server.media.PrivatePhotoStore
import dev.digitalcloset.server.media.SignedUpload
import dev.digitalcloset.server.module
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import java.nio.file.Path
import java.sql.DriverManager
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir
import org.sqlite.SQLiteConfig

class AccountDeletionTest {
    @TempDir
    lateinit var temporaryDirectory: Path

    @Test
    fun accountDeletionRequestImmediatelyRevokesAccessAndSessions() = testApplication {
        val databasePath = temporaryDirectory.resolve("deletion.sqlite").toString()
        val photos = FakePrivatePhotoStore()
        val clock = MutableClock(System.currentTimeMillis())
        lateinit var service: AccountDeletionService
        application {
            service = installDeletionModule(databasePath, photos, clock)
        }

        val registered = client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"delete@example.com","password":"$PASSWORD"}""")
        }
        assertEquals(HttpStatusCode.Created, registered.status)
        val session = Json.parseToJsonElement(registered.bodyAsText()).jsonObject
        val accessToken = session.getValue("accessToken").jsonPrimitive.content
        val refreshToken = session.getValue("refreshToken").jsonPrimitive.content
        val ownerId = JWT.decode(accessToken).subject

        val deletion = client.delete("/api/v1/account") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"$PASSWORD"}""")
        }

        assertEquals(HttpStatusCode.Accepted, deletion.status, deletion.bodyAsText())
        assertEquals("""{"status":"pending"}""", deletion.bodyAsText())
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.get("/api/v1/profile") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
            }.status,
        )
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.post("/api/v1/auth/login") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"delete@example.com","password":"$PASSWORD"}""")
            }.status,
        )
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.post("/api/v1/auth/refresh") {
                contentType(ContentType.Application.Json)
                setBody("""{"refreshToken":"$refreshToken"}""")
            }.status,
        )
        assertEquals(
            AccountDeletionResult.Accepted,
            service.requestDeletion(ownerId, PASSWORD),
        )
        assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM account_deletion_requests"))
        assertTrue(photos.deletedKeys.isEmpty())
    }

    @Test
    fun invalidPasswordAndClientOwnerCannotRequestDeletion() = testApplication {
        val databasePath = temporaryDirectory.resolve("invalid-request.sqlite").toString()
        val photos = FakePrivatePhotoStore()
        val clock = MutableClock(System.currentTimeMillis())
        application { installDeletionModule(databasePath, photos, clock) }

        val registered = client.register("reject@example.com")
        val token = registered.accessToken()
        val invalidPassword = client.delete("/api/v1/account") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"wrong-password"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, invalidPassword.status)
        assertEquals(
            """{"code":"invalid_password","message":"Password is incorrect"}""",
            invalidPassword.bodyAsText(),
        )

        val suppliedOwner = client.delete("/api/v1/account") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"password":"$PASSWORD","ownerId":"someone-else"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, suppliedOwner.status)
        assertEquals(
            """{"code":"invalid_request","message":"Request body is invalid"}""",
            suppliedOwner.bodyAsText(),
        )
        assertEquals(0, scalar(databasePath, "SELECT COUNT(*) FROM account_deletion_requests"))
        assertEquals(
            HttpStatusCode.OK,
            client.get("/api/v1/profile") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }.status,
        )
        assertEquals(HttpStatusCode.OK, client.login("reject@example.com").status)
        assertTrue(photos.deletedKeys.isEmpty())
    }

    @Test
    fun deletionWaitsForSignedUrlsRetriesEveryUploadAndPurgesForeignKeysAfterRestart() {
        val databasePath = temporaryDirectory.resolve("retry-restart.sqlite").toString()
        val photos = FakePrivatePhotoStore()
        val clock = MutableClock(System.currentTimeMillis())
        var ownerId = ""
        var accessToken = ""
        var refreshToken = ""
        var garmentId = ""
        var objectKeys = emptyList<String>()
        var requestedAt = 0L
        var notBefore = 0L

        testApplication {
            application { installDeletionModule(databasePath, photos, clock) }
            val registered = client.register("retry@example.com")
            accessToken = registered.accessToken()
            refreshToken = registered.refreshToken()
            ownerId = JWT.decode(accessToken).subject

            val attachedUpload = client.uploadUrl(accessToken)
            val unattachedUpload = client.uploadUrl(accessToken)
            assertEquals(HttpStatusCode.Created, attachedUpload.status)
            assertEquals(HttpStatusCode.Created, unattachedUpload.status)
            val attachedId = attachedUpload.uploadId()
            val unattachedId = unattachedUpload.uploadId()
            assertEquals(HttpStatusCode.OK, client.confirmUpload(accessToken, attachedId).status)
            val garmentResponse = client.post("/api/v1/garments") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                contentType(ContentType.Application.Json)
                setBody(
                    """{"uploadId":"$attachedId","category":"top","color":"navy","tags":[],"season":"all","notes":""}""",
                )
            }
            assertEquals(HttpStatusCode.Created, garmentResponse.status, garmentResponse.bodyAsText())
            garmentId = Json.parseToJsonElement(garmentResponse.bodyAsText())
                .jsonObject.getValue("id").jsonPrimitive.content
            seedRelationships(databasePath, ownerId, garmentId)
            objectKeys = stringRows(
                databasePath,
                "SELECT object_key FROM media_uploads WHERE owner_id = '$ownerId' ORDER BY object_key",
            )
            assertEquals(2, objectKeys.size)
            assertTrue(stringRows(
                databasePath,
                "SELECT id FROM media_uploads WHERE id = '$unattachedId'",
            ).isNotEmpty())

            val response = client.deleteAccount(accessToken)
            assertEquals(HttpStatusCode.Accepted, response.status)
            requestedAt = scalar(
                databasePath,
                "SELECT requested_at FROM account_deletion_requests WHERE owner_id = '$ownerId'",
            )
            notBefore = scalar(
                databasePath,
                "SELECT not_before FROM account_deletion_requests WHERE owner_id = '$ownerId'",
            )
            assertEquals(
                photos.signedUrlLifetime.toMillis() + CLOCK_SKEW_GRACE.toMillis(),
                notBefore - requestedAt,
            )
            assertTrue(photos.deletedKeys.isEmpty())
        }

        clock.millis = requestedAt + photos.signedUrlLifetime.toMillis() + CLOCK_SKEW_GRACE.toMillis() - 1
        testApplication {
            application { installDeletionModule(databasePath, photos, clock) }
            assertEquals(HttpStatusCode.OK, client.get("/health").status)
            assertTrue(photos.deletedKeys.isEmpty(), "objects must remain until the full grace period expires")
            assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM users WHERE id = '$ownerId'"))
        }

        clock.millis += 1
        assertEquals(notBefore, clock.millis, "the retry clock must have reached the persisted expiry")
        assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM account_deletion_requests WHERE owner_id = '$ownerId'"))
        assertEquals(0, scalar(databasePath, "SELECT retry_after FROM account_deletion_requests WHERE owner_id = '$ownerId'"))
        val pending = AccountDeletionStore(ClosetDatabase.open(databasePath).exposedDatabase).pendingRequests()
        assertEquals(1, pending.size)
        assertEquals(clock.millis, pending.single().notBefore)
        assertEquals(0, pending.single().retryAfter)
        photos.failDeletes = true
        testApplication {
            application { installDeletionModule(databasePath, photos, clock) }
            assertEquals(HttpStatusCode.OK, client.get("/health").status)
            assertEquals(objectKeys.toSet(), photos.attemptedKeys.toSet())
            assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM users WHERE id = '$ownerId'"))
            assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM garments WHERE owner_id = '$ownerId'"))
            assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM outfits WHERE owner_id = '$ownerId'"))
            assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM outfit_items WHERE owner_id = '$ownerId'"))
            assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM outfit_feedback WHERE owner_id = '$ownerId'"))
            assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM wishlist_items WHERE owner_id = '$ownerId'"))
            assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM account_deletion_requests WHERE owner_id = '$ownerId'"))
            assertEquals(emptyList(), stringRows(databasePath, "PRAGMA foreign_key_check"))
        }

        clock.millis += RETRY_BACKOFF.toMillis()
        photos.failDeletes = false
        testApplication {
            application { installDeletionModule(databasePath, photos, clock) }
            assertEquals(HttpStatusCode.OK, client.get("/health").status)
            assertEquals(objectKeys.toSet(), photos.deletedKeys.toSet())
            assertEquals(0, scalar(databasePath, "SELECT COUNT(*) FROM users WHERE id = '$ownerId'"))
            assertEquals(0, scalar(databasePath, "SELECT COUNT(*) FROM media_uploads"))
            assertEquals(0, scalar(databasePath, "SELECT COUNT(*) FROM garments"))
            assertEquals(0, scalar(databasePath, "SELECT COUNT(*) FROM outfits"))
            assertEquals(0, scalar(databasePath, "SELECT COUNT(*) FROM outfit_items"))
            assertEquals(0, scalar(databasePath, "SELECT COUNT(*) FROM outfit_feedback"))
            assertEquals(0, scalar(databasePath, "SELECT COUNT(*) FROM wishlist_items"))
            assertEquals(0, scalar(databasePath, "SELECT COUNT(*) FROM account_deletion_requests"))
            assertEquals(emptyList(), stringRows(databasePath, "PRAGMA foreign_key_check"))
            assertEquals(
                HttpStatusCode.Unauthorized,
                client.login("retry@example.com").status,
            )
            assertEquals(
                HttpStatusCode.Unauthorized,
                client.post("/api/v1/auth/refresh") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"refreshToken":"$refreshToken"}""")
                }.status,
            )
        }
        assertEquals(2, objectKeys.size)
        assertTrue(photos.attemptedKeys.containsAll(objectKeys))
    }

    @Test
    fun inFlightUploadIsTrackedBeforeDeletionAndLaterUploadsFailClosed() {
        val databasePath = temporaryDirectory.resolve("upload-race.sqlite").toString()
        val database = ClosetDatabase.open(databasePath)
        val auth = AuthStore(database.exposedDatabase)
        val photos = FakePrivatePhotoStore()
        val userId = checkNotNull(auth.createAccount("race@example.com", PasswordHasher().hash(PASSWORD)))
        val store = GarmentStore(database.exposedDatabase)
        val clock = MutableClock(System.currentTimeMillis())
        val deletion = AccountDeletionService(
            auth,
            AccountDeletionStore(database.exposedDatabase),
            photos,
            clock::now,
        )
        val presignEntered = CountDownLatch(1)
        val allowPresignToFinish = CountDownLatch(1)
        val deletionEntered = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val upload = pool.submit<Pair<dev.digitalcloset.server.db.UploadRecord, SignedUpload>?> {
                store.createUpload(userId, "image/jpeg", 128, clock.now() + Duration.ofMinutes(5).toMillis()) {
                    presignEntered.countDown()
                    check(allowPresignToFinish.await(5, TimeUnit.SECONDS))
                    SignedUpload("https://storage.invalid/$it", emptyMap())
                }
            }
            assertTrue(presignEntered.await(5, TimeUnit.SECONDS))
            val request = pool.submit<AccountDeletionResult> {
                deletionEntered.countDown()
                deletion.requestDeletion(userId, PASSWORD)
            }
            assertTrue(deletionEntered.await(5, TimeUnit.SECONDS))
            allowPresignToFinish.countDown()
            assertNotNull(upload.get(5, TimeUnit.SECONDS))
            assertEquals(AccountDeletionResult.Accepted, request.get(5, TimeUnit.SECONDS))
            assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM media_uploads WHERE owner_id = '$userId'"))

            val latePresigns = AtomicInteger()
            assertNull(
                store.createUpload(
                    userId,
                    "image/jpeg",
                    128,
                    clock.now() + Duration.ofMinutes(5).toMillis(),
                ) {
                    latePresigns.incrementAndGet()
                    SignedUpload("https://storage.invalid/$it", emptyMap())
                },
            )
            assertEquals(0, latePresigns.get())
            assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM media_uploads WHERE owner_id = '$userId'"))
        } finally {
            allowPresignToFinish.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun concurrentRetryAttemptsDoNotDeleteTheSameAccountAtOnce() {
        val databasePath = temporaryDirectory.resolve("retry-race.sqlite").toString()
        val database = ClosetDatabase.open(databasePath)
        val auth = AuthStore(database.exposedDatabase)
        val userId = checkNotNull(auth.createAccount("retry-race@example.com", PasswordHasher().hash(PASSWORD)))
        checkNotNull(
            GarmentStore(database.exposedDatabase).createUpload(
                userId,
                "image/jpeg",
                128,
                System.currentTimeMillis() + Duration.ofMinutes(5).toMillis(),
            ) { SignedUpload("https://storage.invalid/$it", emptyMap()) },
        )
        val clock = MutableClock(System.currentTimeMillis())
        val enteredDelete = CountDownLatch(1)
        val releaseDelete = CountDownLatch(1)
        val photos = FakePrivatePhotoStore().apply {
            beforeDelete = {
                enteredDelete.countDown()
                check(releaseDelete.await(5, TimeUnit.SECONDS))
            }
        }
        val service = AccountDeletionService(
            auth,
            AccountDeletionStore(database.exposedDatabase),
            photos,
            clock::now,
        )
        assertEquals(AccountDeletionResult.Accepted, service.requestDeletion(userId, PASSWORD))
        clock.millis += photos.signedUrlLifetime.toMillis() + CLOCK_SKEW_GRACE.toMillis()

        val pool = Executors.newFixedThreadPool(2)
        try {
            val first = pool.submit { service.retryPending() }
            assertTrue(enteredDelete.await(5, TimeUnit.SECONDS))
            val second = pool.submit { service.retryPending() }
            assertFalse(second.isDone)
            releaseDelete.countDown()
            first.get(5, TimeUnit.SECONDS)
            second.get(5, TimeUnit.SECONDS)
            assertEquals(1, photos.attemptedKeys.size)
            assertEquals(0, scalar(databasePath, "SELECT COUNT(*) FROM users WHERE id = '$userId'"))
        } finally {
            releaseDelete.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun stalledStartupCleanupDoesNotDelayHealthRoute() = testApplication {
        val databasePath = temporaryDirectory.resolve("startup-cleanup.sqlite").toString()
        val database = ClosetDatabase.open(databasePath)
        val auth = AuthStore(database.exposedDatabase)
        val userId = checkNotNull(auth.createAccount("startup@example.com", PasswordHasher().hash(PASSWORD)))
        checkNotNull(
            GarmentStore(database.exposedDatabase).createUpload(
                userId, "image/jpeg", 128, System.currentTimeMillis() + Duration.ofMinutes(5).toMillis(),
            ) { SignedUpload("https://storage.invalid/$it", emptyMap()) },
        )
        val clock = MutableClock(System.currentTimeMillis())
        val enteredDelete = CountDownLatch(1)
        val releaseDelete = CountDownLatch(1)
        val photos = FakePrivatePhotoStore().apply {
            beforeDelete = {
                enteredDelete.countDown()
                check(releaseDelete.await(5, TimeUnit.SECONDS))
            }
        }
        val deletion = AccountDeletionService(
            auth, AccountDeletionStore(database.exposedDatabase), photos, clock::now,
        )
        assertEquals(AccountDeletionResult.Accepted, deletion.requestDeletion(userId, PASSWORD))
        clock.millis += photos.signedUrlLifetime.toMillis() + CLOCK_SKEW_GRACE.toMillis()
        application {
            module(settings(databasePath), database, photos, PhotoUploadPolicy(), deletion, startDeletionWorker = true)
        }
        try {
            val startedAt = System.nanoTime()
            assertEquals(HttpStatusCode.OK, client.get("/health").status)
            assertTrue(System.nanoTime() - startedAt < TimeUnit.SECONDS.toNanos(4))
            assertTrue(enteredDelete.await(5, TimeUnit.SECONDS))
            assertEquals(1, scalar(databasePath, "SELECT COUNT(*) FROM users WHERE id = '$userId'"))
        } finally {
            releaseDelete.countDown()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (scalar(databasePath, "SELECT COUNT(*) FROM account_deletion_requests") != 0L &&
                System.nanoTime() < deadline
            ) {
                Thread.sleep(10)
            }
            assertEquals(0L, scalar(databasePath, "SELECT COUNT(*) FROM account_deletion_requests"))
        }
    }

    private fun Application.installDeletionModule(
        databasePath: String,
        photos: FakePrivatePhotoStore,
        clock: MutableClock,
    ): AccountDeletionService {
        val database = ClosetDatabase.open(databasePath)
        val auth = AuthStore(database.exposedDatabase)
        val service = AccountDeletionService(
            auth,
            AccountDeletionStore(database.exposedDatabase),
            photos,
            clock::now,
        )
        module(
            settings(databasePath),
            database,
            photos,
            PhotoUploadPolicy(),
            service,
            startDeletionWorker = false,
        )
        return service
    }

    private fun settings(databasePath: String) = ServerSettings.fromEnvironment(
        mapOf(
            "JWT_SECRET" to TEST_SECRET,
            "JWT_ISSUER" to "digital-closet-tests",
            "JWT_AUDIENCE" to "digital-closet-test-client",
            "DATABASE_PATH" to databasePath,
        ),
    )

    private fun seedRelationships(databasePath: String, ownerId: String, garmentId: String) {
        DriverManager.getConnection(databasePath.jdbcUrl(), foreignKeyProperties()).use { connection ->
            connection.prepareStatement(
                """INSERT INTO outfits(id,owner_id,occasion,style,status,combo_signature,explanation,score,created_at,updated_at)
                   VALUES ('outfit-1',?,?,?,'saved',?,'test outfit',1,1,1)""",
            ).use { statement ->
                statement.setString(1, ownerId)
                statement.setString(2, "work")
                statement.setString(3, "minimal")
                statement.setString(4, garmentId)
                statement.executeUpdate()
            }
            connection.prepareStatement(
                "INSERT INTO outfit_items(owner_id,outfit_id,garment_id,position) VALUES (?, 'outfit-1', ?, 0)",
            ).use {
                it.setString(1, ownerId)
                it.setString(2, garmentId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                """INSERT INTO outfit_feedback(id,owner_id,outfit_id,garment_id,combo_signature,signal,created_at)
                   VALUES ('feedback-1',?,'outfit-1',?,?,'LIKE',1)""",
            ).use {
                it.setString(1, ownerId)
                it.setString(2, garmentId)
                it.setString(3, garmentId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                """INSERT INTO wishlist_items(id,owner_id,category,piece,reason,status,created_at,updated_at)
                   VALUES ('wishlist-1',?,'top',NULL,'test','pending',1,1)""",
            ).use {
                it.setString(1, ownerId)
                it.executeUpdate()
            }
        }
    }

    private fun scalar(databasePath: String, sql: String): Long =
        DriverManager.getConnection(databasePath.jdbcUrl(), foreignKeyProperties()).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(sql).use { rows ->
                    check(rows.next())
                    rows.getLong(1)
                }
            }
        }

    private fun stringRows(databasePath: String, sql: String): List<String> =
        DriverManager.getConnection(databasePath.jdbcUrl(), foreignKeyProperties()).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(sql).use { rows ->
                    buildList { while (rows.next()) add(rows.getString(1)) }
                }
            }
        }

    private fun foreignKeyProperties() = SQLiteConfig().apply { enforceForeignKeys(true) }.toProperties()

    private fun String.jdbcUrl() = "jdbc:sqlite:$this"

    private suspend fun HttpClient.register(email: String) = post("/api/v1/auth/register") {
        contentType(ContentType.Application.Json)
        setBody("""{"email":"$email","password":"$PASSWORD"}""")
    }

    private suspend fun HttpClient.login(email: String) = post("/api/v1/auth/login") {
        contentType(ContentType.Application.Json)
        setBody("""{"email":"$email","password":"$PASSWORD"}""")
    }

    private suspend fun HttpClient.uploadUrl(token: String) = post("/api/v1/media/upload-url") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"contentType":"image/jpeg","byteSize":128}""")
    }

    private suspend fun HttpClient.confirmUpload(token: String, uploadId: String) =
        post("/api/v1/media/$uploadId/confirm") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }

    private suspend fun HttpClient.deleteAccount(token: String) = delete("/api/v1/account") {
        header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ContentType.Application.Json)
        setBody("""{"password":"$PASSWORD"}""")
    }

    private suspend fun io.ktor.client.statement.HttpResponse.accessToken(): String =
        Json.parseToJsonElement(bodyAsText()).jsonObject.getValue("accessToken").jsonPrimitive.content

    private suspend fun io.ktor.client.statement.HttpResponse.refreshToken(): String =
        Json.parseToJsonElement(bodyAsText()).jsonObject.getValue("refreshToken").jsonPrimitive.content

    private suspend fun io.ktor.client.statement.HttpResponse.uploadId(): String =
        Json.parseToJsonElement(bodyAsText()).jsonObject.getValue("uploadId").jsonPrimitive.content

    private class FakePrivatePhotoStore : PrivatePhotoStore {
        override val signedUrlLifetime = Duration.ofMinutes(5)
        val attemptedKeys = CopyOnWriteArrayList<String>()
        val deletedKeys = CopyOnWriteArrayList<String>()
        @Volatile var failDeletes: Boolean = false
        @Volatile var beforeDelete: (() -> Unit)? = null

        override fun presignUpload(key: String, contentType: String, byteSize: Long) =
            SignedUpload("https://storage.invalid/$key", emptyMap())

        override fun metadata(key: String): PhotoMetadata = PhotoMetadata("image/jpeg", 128)

        override fun presignRead(key: String): String = "https://storage.invalid/$key"

        override fun delete(key: String) {
            attemptedKeys += key
            beforeDelete?.invoke()
            if (failDeletes) error("injected storage failure")
            deletedKeys += key
        }
    }

    private companion object {
        const val PASSWORD = "a-long-test-password-2026"
        val TEST_SECRET = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("0123456789abcdef0123456789abcdef".toByteArray())
        val CLOCK_SKEW_GRACE: Duration = Duration.ofMinutes(1)
        val RETRY_BACKOFF: Duration = Duration.ofSeconds(30)
    }

    private class MutableClock(var millis: Long) {
        fun now(): Long = millis
    }
}
