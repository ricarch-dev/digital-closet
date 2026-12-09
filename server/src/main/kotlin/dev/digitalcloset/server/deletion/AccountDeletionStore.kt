package dev.digitalcloset.server.deletion

import dev.digitalcloset.server.db.Garments
import dev.digitalcloset.server.db.MediaUploads
import dev.digitalcloset.server.db.OutfitFeedbackRows
import dev.digitalcloset.server.db.Outfits
import dev.digitalcloset.server.db.Users
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update

internal data class PendingAccountDeletion(
    val ownerId: String,
    val requestedAt: Long,
    val notBefore: Long,
    val retryAfter: Long,
)

internal class AccountDeletionStore(private val database: Database) {
    fun requestDeletion(ownerId: String, requestedAt: Long, notBefore: Long): Boolean =
        transaction(database) {
            val marked = Users.update({
                (Users.id eq ownerId) and (Users.status eq ACTIVE_STATUS)
            }) {
                it[Users.status] = DELETING_STATUS
            }
            if (marked != 1) {
                return@transaction AccountDeletionRequests.selectAll()
                    .where { AccountDeletionRequests.ownerId eq ownerId }
                    .any()
            }
            AccountDeletionRequests.insert {
                it[AccountDeletionRequests.ownerId] = ownerId
                it[AccountDeletionRequests.requestedAt] = requestedAt
                it[AccountDeletionRequests.notBefore] = notBefore
                it[retryAfter] = 0L
            }
            true
        }

    fun isPending(ownerId: String): Boolean = transaction(database) {
        AccountDeletionRequests.selectAll()
            .where { AccountDeletionRequests.ownerId eq ownerId }
            .any()
    }

    fun pendingRequests(): List<PendingAccountDeletion> = transaction(database) {
        AccountDeletionRequests.selectAll().map { row ->
            PendingAccountDeletion(
                ownerId = row[AccountDeletionRequests.ownerId],
                requestedAt = row[AccountDeletionRequests.requestedAt],
                notBefore = row[AccountDeletionRequests.notBefore],
                retryAfter = row[AccountDeletionRequests.retryAfter],
            )
        }
    }

    fun photoKeys(ownerId: String): List<String> = transaction(database) {
        MediaUploads.selectAll()
            .where { MediaUploads.ownerId eq ownerId }
            .map { it[MediaUploads.objectKey] }
    }

    fun deferRetry(ownerId: String, retryAfter: Long) {
        transaction(database) {
            AccountDeletionRequests.update({
                AccountDeletionRequests.ownerId eq ownerId
            }) {
                it[AccountDeletionRequests.retryAfter] = retryAfter
            }
        }
    }

    fun purgeAccount(ownerId: String, now: Long): Boolean = transaction(database) {
        val request = AccountDeletionRequests.selectAll()
            .where { AccountDeletionRequests.ownerId eq ownerId }
            .singleOrNull()
            ?: return@transaction false
        if (request[AccountDeletionRequests.notBefore] > now) return@transaction false

        val deletingUserExists = Users.selectAll().where {
            (Users.id eq ownerId) and (Users.status eq DELETING_STATUS)
        }.any()
        if (!deletingUserExists) return@transaction false

        // V3 has restrictive garment references from both outfit tables.
        // Remove parent outfits first, then any remaining feedback, garments,
        // and every upload (including unattached uploads) before the account.
        Outfits.deleteWhere { Outfits.ownerId eq ownerId }
        OutfitFeedbackRows.deleteWhere { OutfitFeedbackRows.ownerId eq ownerId }
        Garments.deleteWhere { Garments.ownerId eq ownerId }
        MediaUploads.deleteWhere { MediaUploads.ownerId eq ownerId }
        Users.deleteWhere {
            (Users.id eq ownerId) and (Users.status eq DELETING_STATUS)
        } == 1
    }

    private companion object {
        const val ACTIVE_STATUS = "active"
        const val DELETING_STATUS = "deleting"
    }
}

private object AccountDeletionRequests : Table("account_deletion_requests") {
    val ownerId = varchar("owner_id", 36)
    val requestedAt = long("requested_at")
    val notBefore = long("not_before")
    val retryAfter = long("retry_after")

    override val primaryKey = PrimaryKey(ownerId)
}
