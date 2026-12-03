package dev.digitalcloset.server.db

import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.io.TempDir
import org.sqlite.SQLiteConfig

class ClosetDatabaseMigrationTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun upgradingV3GarmentsRetainsExistingValuesAndDefaultsNewMetadata() {
        val path = directory.resolve("v3-upgrade.sqlite")
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("CREATE TABLE schema_migrations(version INTEGER PRIMARY KEY, applied_at INTEGER NOT NULL)")
                for ((version, resource) in listOf(
                    "/db/migration/V1__auth_profile.sql",
                    "/db/migration/V2__media_garments.sql",
                    "/db/migration/V3__outfits_feedback.sql",
                ).withIndex()) {
                    val sql = checkNotNull(javaClass.getResource(resource)).readText()
                    sql.split(';').map(String::trim).filter(String::isNotEmpty).forEach(statement::execute)
                    statement.executeUpdate("INSERT INTO schema_migrations VALUES (${version + 1}, 1)")
                }
                statement.executeUpdate(
                    """INSERT INTO users(id, normalized_email, password_hash, password_salt,
                        password_iterations, status, created_at)
                       VALUES ('alice', 'alice@example.com', 'hash', 'salt', 600000, 'active', 1)""",
                )
                statement.executeUpdate(
                    """INSERT INTO media_uploads(id, owner_id, object_key, mime_type, byte_size,
                        status, expires_at, created_at)
                       VALUES ('upload', 'alice', 'photos/alice/one', 'image/jpeg', 128, 'attached', 1000, 1)""",
                )
                statement.executeUpdate(
                    """INSERT INTO garments(id, owner_id, photo_upload_id, photo_key, category,
                        color, tags, season, notes, status, available, created_at, updated_at)
                       VALUES ('old', 'alice', 'upload', 'photos/alice/one', 'top',
                        'navy', '["minimal"]', 'all', 'keep me', 'active', 1, 1, 1)""",
                )
            }
        }
        ClosetDatabase.open(path.toString())
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(
                    "SELECT notes, tags, name, occasions, styles FROM garments WHERE id = 'old'",
                ).use { rows ->
                    check(rows.next())
                    assertEquals("keep me", rows.getString("notes"))
                    assertEquals("[\"minimal\"]", rows.getString("tags"))
                    assertEquals("", rows.getString("name"))
                    assertEquals("[]", rows.getString("occasions"))
                    assertEquals("[]", rows.getString("styles"))
                }
            }
        }
    }

    @Test
    fun openingExistingAuthDatabaseAddsOwnerScopedPhotoAndGarmentTables() {
        val path = directory.resolve("upgrade.sqlite")
        val url = "jdbc:sqlite:$path"
        val first = ClosetDatabase.open(path.toString())
        DriverManager.getConnection(url).use { connection ->
            connection.prepareStatement(
                """
                INSERT INTO users(id, normalized_email, password_hash, password_salt,
                                  password_iterations, status, created_at)
                VALUES ('existing', 'existing@example.com', 'hash', 'salt', 600000, 'active', 1)
                """.trimIndent(),
            ).use { it.executeUpdate() }
        }
        ClosetDatabase.open(path.toString())
        DriverManager.getConnection(url).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT version FROM schema_migrations ORDER BY version").use { rows ->
                    val versions = buildList { while (rows.next()) add(rows.getInt(1)) }
                    assertEquals(listOf(1, 2, 3, 4), versions)
                }
                statement.executeQuery(
                    "SELECT normalized_email FROM users WHERE id = 'existing'",
                ).use { rows ->
                    check(rows.next())
                    assertEquals("existing@example.com", rows.getString(1))
                }
                statement.executeQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name IN ('media_uploads', 'garments') ORDER BY name",
                ).use { rows ->
                    val names = buildList { while (rows.next()) add(rows.getString(1)) }
                    assertEquals(listOf("garments", "media_uploads"), names)
                }
            }
        }
        assertEquals(first.exposedDatabase.url, ClosetDatabase.open(path.toString()).exposedDatabase.url)
    }

    @Test
    fun databaseRejectsGarmentPhotoBelongingToAnotherOwner() {
        val path = directory.resolve("cross-owner.sqlite")
        ClosetDatabase.open(path.toString())
        val properties = SQLiteConfig().apply { enforceForeignKeys(true) }.toProperties()
        DriverManager.getConnection("jdbc:sqlite:$path", properties).use { connection ->
            connection.createStatement().use { statement ->
                for (id in listOf("alice", "bob")) {
                    statement.executeUpdate(
                        """
                        INSERT INTO users(id, normalized_email, password_hash, password_salt,
                                          password_iterations, status, created_at)
                        VALUES ('$id', '$id@example.com', 'hash', 'salt', 600000, 'active', 1)
                        """.trimIndent(),
                    )
                }
                statement.executeUpdate(
                    """
                    INSERT INTO media_uploads(id, owner_id, object_key, mime_type, byte_size,
                                              status, expires_at, created_at)
                    VALUES ('upload', 'alice', 'photos/alice/object', 'image/jpeg', 128,
                            'confirmed', 1000, 1)
                    """.trimIndent(),
                )
                assertFailsWith<SQLException> {
                    statement.executeUpdate(
                        """
                        INSERT INTO garments(id, owner_id, photo_upload_id, photo_key, category,
                                             color, tags, season, notes, status, available,
                                             created_at, updated_at)
                        VALUES ('garment', 'bob', 'upload', 'photos/alice/object', 'top',
                                'navy', '[]', 'all', '', 'active', 1, 1, 1)
                        """.trimIndent(),
                    )
                }
                statement.executeQuery("SELECT COUNT(*) FROM garments").use { rows ->
                    check(rows.next())
                    assertEquals(0, rows.getInt(1))
                }
            }
        }
    }
}
