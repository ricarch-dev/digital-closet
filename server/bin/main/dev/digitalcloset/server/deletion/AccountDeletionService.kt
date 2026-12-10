package dev.digitalcloset.server.deletion

import dev.digitalcloset.server.auth.PasswordHasher
import dev.digitalcloset.server.db.AuthStore
import dev.digitalcloset.server.media.PrivatePhotoStore
import java.time.Duration

internal enum class AccountDeletionResult {
    Accepted,
    InvalidPassword,
    AccountUnavailable,
}

internal class AccountDeletionService(
    private val authStore: AuthStore,
    private val deletionStore: AccountDeletionStore,
    private val photos: PrivatePhotoStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val passwordHasher: PasswordHasher = PasswordHasher(),
) {
    fun requestDeletion(ownerId: String, password: String): AccountDeletionResult {
        val account = authStore.findActiveAccount(ownerId)
        if (account == null) {
            return if (deletionStore.isPending(ownerId)) {
                AccountDeletionResult.Accepted
            } else {
                AccountDeletionResult.AccountUnavailable
            }
        }
        if (!passwordHasher.verify(password, account.passwordHash)) {
            return AccountDeletionResult.InvalidPassword
        }

        val requestedAt = now()
        val notBefore = requestedAt + photos.signedUrlLifetime.toMillis() + CLOCK_SKEW_GRACE.toMillis()
        if (!deletionStore.requestDeletion(ownerId, requestedAt, notBefore)) {
            return if (deletionStore.isPending(ownerId)) {
                AccountDeletionResult.Accepted
            } else {
                AccountDeletionResult.AccountUnavailable
            }
        }
        retryPending()
        return AccountDeletionResult.Accepted
    }

    @Synchronized
    fun retryPending() {
        val pending = runCatching(deletionStore::pendingRequests).getOrNull() ?: return
        for (request in pending) {
            val attemptAt = now()
            if (request.notBefore > attemptAt || request.retryAfter > attemptAt) continue
            val cleaned = try {
                val keys = deletionStore.photoKeys(request.ownerId)
                var allDeleted = true
                for (key in keys) {
                    try {
                        photos.delete(key)
                    } catch (_: Exception) {
                        allDeleted = false
                    }
                }
                allDeleted && deletionStore.purgeAccount(request.ownerId, now())
            } catch (_: Exception) {
                false
            }
            if (!cleaned) {
                runCatching {
                    deletionStore.deferRetry(request.ownerId, now() + RETRY_BACKOFF.toMillis())
                }
            }
        }
    }

    private companion object {
        val CLOCK_SKEW_GRACE: Duration = Duration.ofMinutes(1)
        val RETRY_BACKOFF: Duration = Duration.ofSeconds(30)
    }
}
