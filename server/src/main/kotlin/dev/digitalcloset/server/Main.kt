package dev.digitalcloset.server

import dev.digitalcloset.server.auth.AuthService
import dev.digitalcloset.server.auth.ServerSettings
import dev.digitalcloset.server.auth.authRoutes
import dev.digitalcloset.server.auth.profileRoutes
import dev.digitalcloset.server.db.AuthStore
import dev.digitalcloset.server.db.ClosetDatabase
import dev.digitalcloset.server.db.GarmentStore
import dev.digitalcloset.server.deletion.AccountDeletionService
import dev.digitalcloset.server.deletion.AccountDeletionStore
import dev.digitalcloset.server.deletion.accountDeletionRoutes
import dev.digitalcloset.server.garments.garmentRoutes
import dev.digitalcloset.server.db.WishlistStore
import dev.digitalcloset.server.wishlist.wishlistRoutes
import dev.digitalcloset.server.outfits.outfitRoutes
import dev.digitalcloset.server.media.PrivatePhotoStore
import dev.digitalcloset.server.media.PhotoUploadPolicy
import dev.digitalcloset.server.media.S3PhotoConfig
import dev.digitalcloset.server.media.S3PrivatePhotoStore
import dev.digitalcloset.server.media.UnavailablePhotoStore
import dev.digitalcloset.server.media.mediaRoutes
import dev.digitalcloset.server.media.PhotoStorageUnavailable
import dev.digitalcloset.contracts.ApiError
import dev.digitalcloset.contracts.HealthResponse
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.jwt.jwt
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.http.HttpStatusCode
import io.ktor.server.netty.Netty
import io.ktor.server.response.respond
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

fun main() {
    val environment = System.getenv()
    val port = serverPort(environment["PORT"])
    val settings = ServerSettings.fromEnvironment(environment)
    val photoConfig = S3PhotoConfig.fromEnvironment(environment)
    val policy = PhotoUploadPolicy.fromEnvironment(environment)
    val database = ClosetDatabase.open(settings.databasePath)
    val photos = photoConfig?.let(::S3PrivatePhotoStore) ?: UnavailablePhotoStore
    try {
        embeddedServer(Netty, port = port, host = "127.0.0.1") {
            module(settings, database, photos, policy)
        }.start(wait = true)
    } finally {
        (photos as? AutoCloseable)?.close()
    }
}

internal fun serverPort(configured: String?): Int {
    if (configured == null) return 8080
    return configured.toIntOrNull()?.takeIf { it in 1..65535 }
        ?: throw IllegalArgumentException("PORT must be an integer between 1 and 65535")
}

fun Application.module() {
    val settings = ServerSettings.fromApplicationConfig(environment.config)
    module(settings, ClosetDatabase.open(settings.databasePath))
}

internal fun Application.module(settings: ServerSettings, database: ClosetDatabase) {
    module(settings, database, UnavailablePhotoStore, PhotoUploadPolicy())
}

internal fun Application.module(settings: ServerSettings, database: ClosetDatabase, photos: PrivatePhotoStore) {
    module(settings, database, photos, PhotoUploadPolicy())
}

internal fun Application.module(
    settings: ServerSettings,
    database: ClosetDatabase,
    photos: PrivatePhotoStore,
    policy: PhotoUploadPolicy,
    configuredDeletionService: AccountDeletionService? = null,
    startDeletionWorker: Boolean = true,
) {
    val store = AuthStore(database.exposedDatabase)
    val sessions = AuthService(store, settings)
    val garments = GarmentStore(database.exposedDatabase)
    val outfits = dev.digitalcloset.server.db.OutfitStore(database.exposedDatabase)
    val wishlist = WishlistStore(database.exposedDatabase)
    val deletions = configuredDeletionService ?: AccountDeletionService(
        store,
        AccountDeletionStore(database.exposedDatabase),
        photos,
    )

    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = false })
    }
    install(StatusPages) {
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ApiError("invalid_request", "Request body is invalid"))
        }
        exception<PhotoStorageUnavailable> { call, _ ->
            call.respond(HttpStatusCode.ServiceUnavailable, ApiError("photo_storage_unavailable", "Private photo storage is not configured"))
        }
    }
    install(Authentication) {
        jwt("auth-jwt") {
            realm = "digital-closet"
            verifier(settings.jwtVerifier)
            validate { credential ->
                credential.payload.subject
                    ?.takeIf(String::isNotBlank)
                    ?.takeIf(store::isAccountActive)
                    ?.let { JWTPrincipal(credential.payload) }
            }
            challenge { _, _ ->
                call.respond(
                    HttpStatusCode.Unauthorized,
                    ApiError("unauthorized", "Authentication is required"),
                )
            }
        }
    }
    routing {
        listOf("/health", "/api/v1/health").forEach { path ->
            get(path) {
                call.respond(HealthResponse(status = "ok"))
            }
        }
        authRoutes(sessions)
        authenticate("auth-jwt") {
            accountDeletionRoutes(deletions)
            profileRoutes(store)
            mediaRoutes(garments, photos, policy)
            garmentRoutes(garments, photos)
            outfitRoutes(garments, outfits)
            wishlistRoutes(wishlist)
        }
    }
    if (startDeletionWorker) {
        val worker = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "account-deletion-retry").apply { isDaemon = true }
        }
        worker.scheduleWithFixedDelay(
            deletions::retryPending,
            0,
            DELETION_RETRY_INTERVAL_SECONDS,
            TimeUnit.SECONDS,
        )
        monitor.subscribe(ApplicationStopped) { worker.shutdownNow() }
    } else {
        // Isolated tests drive retries explicitly without a background executor.
        deletions.retryPending()
    }
}

private const val DELETION_RETRY_INTERVAL_SECONDS = 30L
