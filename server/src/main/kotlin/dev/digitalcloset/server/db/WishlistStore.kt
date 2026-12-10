package dev.digitalcloset.server.db

import dev.digitalcloset.contracts.CreateWishlistItemRequest
import dev.digitalcloset.contracts.UpdateWishlistItemRequest
import dev.digitalcloset.contracts.WishlistItemResponse
import java.util.UUID
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update

internal class WishlistStore(private val database: Database) {
    fun create(ownerId: String, request: CreateWishlistItemRequest): WishlistItemResponse =
        transaction(database) {
            val id = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            WishlistItems.insert {
                it[WishlistItems.id] = id
                it[WishlistItems.ownerId] = ownerId
                it[category] = request.category
                it[piece] = request.piece
                it[reason] = request.reason
                it[status] = "pending"
                it[createdAt] = now
                it[updatedAt] = now
            }
            WishlistItemResponse(id, request.category, request.piece, request.reason, "pending")
        }

    fun list(ownerId: String): List<WishlistItemResponse> = transaction(database) {
        WishlistItems.selectAll().where { WishlistItems.ownerId eq ownerId }
            .sortedWith(compareBy<ResultRow> { it[WishlistItems.createdAt] }.thenBy { it[WishlistItems.id] })
            .map(::toResponse)
    }

    fun update(ownerId: String, id: String, request: UpdateWishlistItemRequest): WishlistItemResponse? =
        transaction(database) {
            val existing = WishlistItems.selectAll()
                .where { (WishlistItems.ownerId eq ownerId) and (WishlistItems.id eq id) }
                .singleOrNull() ?: return@transaction null
            WishlistItems.update({ (WishlistItems.ownerId eq ownerId) and (WishlistItems.id eq id) }) {
                it[status] = request.status ?: existing[WishlistItems.status]
                it[reason] = request.reason ?: existing[WishlistItems.reason]
                it[updatedAt] = System.currentTimeMillis()
            }
            toResponse(
                WishlistItems.selectAll()
                    .where { (WishlistItems.ownerId eq ownerId) and (WishlistItems.id eq id) }
                    .single(),
            )
        }

    fun delete(ownerId: String, id: String): Boolean = transaction(database) {
        WishlistItems.deleteWhere { (WishlistItems.ownerId eq ownerId) and (WishlistItems.id eq id) } == 1
    }

    private fun toResponse(row: ResultRow) = WishlistItemResponse(
        row[WishlistItems.id],
        row[WishlistItems.category],
        row[WishlistItems.piece],
        row[WishlistItems.reason],
        row[WishlistItems.status],
    )
}

private object WishlistItems : Table("wishlist_items") {
    val id = varchar("id", 36)
    val ownerId = varchar("owner_id", 36)
    val category = text("category").nullable()
    val piece = text("piece").nullable()
    val reason = text("reason")
    val status = varchar("status", 20)
    val createdAt = long("created_at")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(id)
}
