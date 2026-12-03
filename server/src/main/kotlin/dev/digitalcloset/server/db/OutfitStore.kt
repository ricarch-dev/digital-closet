package dev.digitalcloset.server.db

import dev.digitalcloset.contracts.OutfitResponse
import dev.digitalcloset.server.outfits.FeedbackSignal
import dev.digitalcloset.server.outfits.FeedbackTarget
import dev.digitalcloset.server.outfits.OutfitFeedback
import dev.digitalcloset.server.outfits.RecommendedOutfit
import dev.digitalcloset.server.outfits.canonicalComboSignature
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

internal class OutfitStore(private val database: Database) {
    fun saveGenerated(
        ownerId: String,
        occasion: String?,
        style: String?,
        candidates: List<RecommendedOutfit>,
    ): List<OutfitResponse> = transaction(database) {
        candidates.map { candidate ->
            val id = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            Outfits.insert {
                it[Outfits.id] = id
                it[Outfits.ownerId] = ownerId
                it[Outfits.occasion] = occasion
                it[Outfits.style] = style
                it[status] = "generated"
                it[comboSignature] = candidate.comboSignature
                it[explanation] = candidate.explanation
                it[score] = candidate.score
                it[createdAt] = now
                it[updatedAt] = now
            }
            val garmentIds = candidate.garments.map { it.id }
            insertItems(ownerId, id, garmentIds)
            OutfitResponse(id, garmentIds, candidate.comboSignature, candidate.score,
                candidate.explanation, "generated", occasion, style)
        }
    }

    fun find(ownerId: String, id: String): OutfitResponse? = transaction(database) {
        Outfits.selectAll().where { (Outfits.ownerId eq ownerId) and (Outfits.id eq id) }
            .singleOrNull()?.let { toOutfit(ownerId, it) }
    }

    fun saved(ownerId: String): List<OutfitResponse> = transaction(database) {
        Outfits.selectAll().where { Outfits.ownerId eq ownerId }
            .filter { it[Outfits.status] in setOf("saved", "worn") }
            .map { toOutfit(ownerId, it) }
            .sortedBy { it.id }
    }

    fun markSaved(ownerId: String, id: String): OutfitResponse? = transaction(database) {
        val current = find(ownerId, id) ?: return@transaction null
        if (current.status == "discarded") return@transaction null
        Outfits.update({ (Outfits.ownerId eq ownerId) and (Outfits.id eq id) }) {
            it[status] = "saved"
            it[updatedAt] = System.currentTimeMillis()
        }
        current.copy(status = "saved")
    }

    fun replace(
        ownerId: String,
        id: String,
        expectedSignature: String,
        garmentIds: List<String>,
    ): OutfitResponse? = transaction(database) {
        val current = find(ownerId, id) ?: return@transaction null
        if (current.comboSignature != expectedSignature || current.status == "discarded") return@transaction null
        val signature = canonicalComboSignature(garmentIds.toSet())
        OutfitItems.deleteWhere { (OutfitItems.ownerId eq ownerId) and (OutfitItems.outfitId eq id) }
        insertItems(ownerId, id, garmentIds)
        Outfits.update({ (Outfits.ownerId eq ownerId) and (Outfits.id eq id) }) {
            it[comboSignature] = signature
            it[updatedAt] = System.currentTimeMillis()
        }
        current.copy(garmentIds = garmentIds, comboSignature = signature)
    }

    fun feedback(ownerId: String, id: String, signal: FeedbackSignal, garmentId: String?): OutfitResponse? =
        transaction(database) {
            val current = find(ownerId, id) ?: return@transaction null
            if (garmentId != null && garmentId !in current.garmentIds) return@transaction null
            val now = System.currentTimeMillis()
            OutfitFeedbackRows.insert {
                it[OutfitFeedbackRows.id] = UUID.randomUUID().toString()
                it[OutfitFeedbackRows.ownerId] = ownerId
                it[outfitId] = id
                it[OutfitFeedbackRows.garmentId] = garmentId
                it[comboSignature] = current.comboSignature
                it[OutfitFeedbackRows.signal] = signal.name
                it[createdAt] = now
            }
            val nextStatus = when (signal) {
                FeedbackSignal.WORN -> "worn"
                FeedbackSignal.DISLIKE, FeedbackSignal.NEVER_SUGGEST_AGAIN -> "discarded"
                FeedbackSignal.LIKE -> current.status
            }
            if (nextStatus != current.status) {
                Outfits.update({ (Outfits.ownerId eq ownerId) and (Outfits.id eq id) }) {
                    it[status] = nextStatus
                    it[updatedAt] = now
                }
            }
            current.copy(status = nextStatus)
        }

    fun history(ownerId: String): OutfitHistory = transaction(database) {
        val saved = saved(ownerId)
        val feedback = OutfitFeedbackRows.selectAll().where { OutfitFeedbackRows.ownerId eq ownerId }
            .map { row ->
                val signal = FeedbackSignal.valueOf(row[OutfitFeedbackRows.signal])
                val garment = row[OutfitFeedbackRows.garmentId]
                val target = if (garment != null) FeedbackTarget.Garment(garment)
                    else FeedbackTarget.Combination(row[OutfitFeedbackRows.comboSignature].split(',').toSet())
                OutfitFeedback(signal, target)
            }
        OutfitHistory(
            feedback,
            saved.filter { it.status == "saved" }.map { it.garmentIds.toSet() },
            saved.filter { it.status == "worn" }.map { it.garmentIds.toSet() },
            saved.filter { it.status == "worn" }.flatMap { it.garmentIds }.distinct(),
        )
    }

    private fun insertItems(ownerId: String, id: String, garmentIds: List<String>) {
        garmentIds.forEachIndexed { index, garmentId ->
            OutfitItems.insert {
                it[OutfitItems.ownerId] = ownerId
                it[outfitId] = id
                it[OutfitItems.garmentId] = garmentId
                it[position] = index
            }
        }
    }

    private fun toOutfit(ownerId: String, row: ResultRow): OutfitResponse {
        val id = row[Outfits.id]
        val garments = OutfitItems.selectAll()
            .where { (OutfitItems.ownerId eq ownerId) and (OutfitItems.outfitId eq id) }
            .sortedBy { it[OutfitItems.position] }
            .map { it[OutfitItems.garmentId] }
        return OutfitResponse(id, garments, row[Outfits.comboSignature], row[Outfits.score],
            row[Outfits.explanation], row[Outfits.status], row[Outfits.occasion], row[Outfits.style])
    }
}

internal data class OutfitHistory(
    val feedback: List<OutfitFeedback>,
    val saved: List<Set<String>>,
    val worn: List<Set<String>>,
    val recentlyWorn: List<String>,
)

internal object Outfits : Table("outfits") {
    val id = varchar("id", 36)
    val ownerId = varchar("owner_id", 36)
    val occasion = text("occasion").nullable()
    val style = text("style").nullable()
    val status = varchar("status", 20)
    val comboSignature = text("combo_signature")
    val explanation = text("explanation")
    val score = integer("score")
    val createdAt = long("created_at")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(id)
}

internal object OutfitItems : Table("outfit_items") {
    val ownerId = varchar("owner_id", 36)
    val outfitId = varchar("outfit_id", 36)
    val garmentId = varchar("garment_id", 36)
    val position = integer("position")
    override val primaryKey = PrimaryKey(outfitId, position)
}

internal object OutfitFeedbackRows : Table("outfit_feedback") {
    val id = varchar("id", 36)
    val ownerId = varchar("owner_id", 36)
    val outfitId = varchar("outfit_id", 36)
    val garmentId = varchar("garment_id", 36).nullable()
    val comboSignature = text("combo_signature")
    val signal = varchar("signal", 30)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}
