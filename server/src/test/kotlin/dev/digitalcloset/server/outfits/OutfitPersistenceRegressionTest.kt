package dev.digitalcloset.server.outfits

import dev.digitalcloset.server.db.ClosetDatabase
import dev.digitalcloset.server.db.GarmentStore
import dev.digitalcloset.server.db.OutfitStore
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class OutfitPersistenceRegressionTest {
    @TempDir lateinit var directory: Path

    @Test
    fun deletingAnOwnedGarmentRemovesAffectedOutfitsAndKeepsOtherOwnersData() {
        val path = directory.resolve("delete.sqlite")
        val database = ClosetDatabase.open(path.toString())
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                for (owner in listOf("alice", "bob")) {
                    statement.executeUpdate(
                        """INSERT INTO users(id, normalized_email, password_hash, password_salt,
                            password_iterations, status, created_at)
                           VALUES ('$owner', '$owner@example.com', 'hash', 'salt', 600000, 'active', 1)""",
                    )
                    statement.executeUpdate(
                        """INSERT INTO media_uploads(id, owner_id, object_key, mime_type, byte_size,
                            status, expires_at, created_at)
                           VALUES ('m-$owner', '$owner', 'photo-$owner', 'image/jpeg', 128,
                            'attached', 9999999999999, 1)""",
                    )
                    statement.executeUpdate(
                        """INSERT INTO garments(id, owner_id, photo_upload_id, photo_key, category,
                            color, tags, season, notes, status, available, created_at, updated_at)
                           VALUES ('g-$owner', '$owner', 'm-$owner', 'photo-$owner', 'one_piece',
                            'navy', '[]', 'all', '', 'active', 1, 1, 1)""",
                    )
                }
                statement.executeUpdate(
                    """INSERT INTO media_uploads(id, owner_id, object_key, mime_type, byte_size,
                        status, expires_at, created_at)
                       VALUES ('m-spare', 'alice', 'photo-spare', 'image/jpeg', 128,
                        'attached', 9999999999999, 1)""",
                )
                statement.executeUpdate(
                    """INSERT INTO garments(id, owner_id, photo_upload_id, photo_key, category,
                        color, tags, season, notes, status, available, created_at, updated_at)
                       VALUES ('g-spare', 'alice', 'm-spare', 'photo-spare', 'one_piece',
                        'navy', '[]', 'all', '', 'active', 1, 1, 1)""",
                )
            }
        }
        val outfits = OutfitStore(database.exposedDatabase)
        fun generate(owner: String) = outfits.saveGenerated(
            owner, null, null,
            recommendOutfits(OutfitRecommendationRequest(
                listOf(RecommendationGarment("g-$owner", "one_piece", "navy")),
            )).outfits,
        ).single()
        val mine = generate("alice")
        val theirs = generate("bob")
        val replaced = generate("alice")
        outfits.feedback("alice", replaced.id, FeedbackSignal.LIKE, "g-alice")
        assertEquals(
            listOf("g-spare"),
            outfits.replace("alice", replaced.id, replaced.comboSignature, listOf("g-spare"))?.garmentIds,
        )
        assertTrue(GarmentStore(database.exposedDatabase).deleteGarment("alice", "g-alice"))
        assertNull(outfits.find("alice", mine.id))
        assertEquals(listOf("g-spare"), outfits.find("alice", replaced.id)?.garmentIds)
        assertTrue(outfits.history("alice").feedback.isEmpty())
        assertEquals(theirs, outfits.find("bob", theirs.id))
    }
}
