package dev.digitalcloset.server.db

import java.nio.file.Path
import java.nio.file.Files
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.io.TempDir
import org.sqlite.SQLiteConfig

class ClosetDatabaseMigrationTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun v6PreservesPopulatedV4DataAndCascadesOwnerDeletionRequests() {
        val path = directory.resolve("v4-wishlist-upgrade.sqlite")
        val url = "jdbc:sqlite:$path"
        DriverManager.getConnection(url).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("CREATE TABLE schema_migrations(version INTEGER PRIMARY KEY, applied_at INTEGER NOT NULL)")
                listOf(
                    "V1__auth_profile.sql",
                    "V2__media_garments.sql",
                    "V3__outfits_feedback.sql",
                    "V4__garment_recommendation_metadata.sql",
                ).forEachIndexed { index, migration ->
                    checkNotNull(javaClass.getResource("/db/migration/$migration"))
                        .readText().split(';').map(String::trim)
                        .filter(String::isNotEmpty).forEach(statement::execute)
                    statement.executeUpdate("INSERT INTO schema_migrations VALUES (${index + 1},123)")
                }
                for (owner in listOf("a", "b")) {
                    statement.executeUpdate(
                        "INSERT INTO users VALUES ('$owner','$owner@example.com','hash','salt',600000,'active',123)",
                    )
                    statement.executeUpdate(
                        "INSERT INTO style_profiles VALUES ('$owner','[]','[]','[]')",
                    )
                }
                listOf(
                    "INSERT INTO refresh_tokens VALUES ('r','a','token-hash',123,456,NULL)",
                    "INSERT INTO media_uploads VALUES ('m','a','photos/a/one','image/jpeg',128,'attached',456,123)",
                    "INSERT INTO garments VALUES ('g','a','m','photos/a/one','top','navy','[]','all'," +
                        "'keep','active',1,123,123,'shirt','[]','[]')",
                    "INSERT INTO outfits VALUES ('o','a','work','minimal','saved','g','Keep explanation',10,123,123)",
                    "INSERT INTO outfit_items VALUES ('a','o','g',0)",
                    "INSERT INTO outfit_feedback VALUES ('f','a','o','g','g','LIKE',123)",
                ).forEach(statement::executeUpdate)
            }
        }
        fun rows(sql: String): List<List<String?>> =
            DriverManager.getConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(sql).use { result ->
                        buildList {
                            while (result.next()) {
                                add((1..result.metaData.columnCount).map(result::getString))
                            }
                        }
                    }
                }
            }
        val tables = listOf(
            "users", "style_profiles", "refresh_tokens", "media_uploads",
            "garments", "outfits", "outfit_items", "outfit_feedback",
        )
        val before = tables.associateWith { rows("SELECT * FROM $it ORDER BY 1") }
        val history = rows("SELECT * FROM schema_migrations ORDER BY version")
        ClosetDatabase.open(path.toString())
        for (table in tables) {
            assertEquals(before.getValue(table), rows("SELECT * FROM $table ORDER BY 1"))
        }
        assertEquals(
            history,
            rows("SELECT * FROM schema_migrations WHERE version < 5 ORDER BY version"),
        )
        assertEquals(
            listOf("1", "2", "3", "4", "5", "6"),
            rows("SELECT version FROM schema_migrations ORDER BY version").map { it[0] },
        )
        assertEquals(emptyList(), rows("SELECT * FROM account_deletion_requests"))
        val migrated = Files.readAllBytes(path)
        ClosetDatabase.open(path.toString())
        assertContentEquals(migrated, Files.readAllBytes(path))
        DriverManager.getConnection(url).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA foreign_keys=ON")
                statement.executeUpdate("UPDATE users SET status='deleting' WHERE id='b'")
                statement.executeUpdate("INSERT INTO account_deletion_requests VALUES ('b',123,456,0)")
                for (owner in listOf("a", "b")) {
                    statement.executeUpdate(
                        "INSERT INTO wishlist_items VALUES ('$owner','$owner','top',NULL,'More outfits','pending',123,123)",
                    )
                }
                statement.executeUpdate("DELETE FROM users WHERE id='a'")
            }
        }
        assertEquals(listOf(listOf("b", "b")), rows("SELECT id,owner_id FROM wishlist_items"))
        assertEquals(listOf(listOf("b")), rows("SELECT owner_id FROM account_deletion_requests"))
        DriverManager.getConnection(url).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA foreign_keys=ON")
                statement.executeUpdate("DELETE FROM users WHERE id='b'")
            }
        }
        assertEquals(emptyList(), rows("SELECT owner_id FROM account_deletion_requests"))
        assertEquals(emptyList(), rows("PRAGMA foreign_key_check"))
        assertEquals(emptyList(), rows("PRAGMA foreign_key_check"))
    }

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
                    assertEquals(listOf(1, 2, 3, 4, 5, 6), versions)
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
