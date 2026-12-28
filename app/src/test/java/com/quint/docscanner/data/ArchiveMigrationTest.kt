package com.quint.docscanner.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.quint.docscanner.data.ArchiveDatabase.Companion.MIGRATION_10_11
import com.quint.docscanner.data.ArchiveDatabase.Companion.MIGRATION_11_12
import com.quint.docscanner.data.ArchiveDatabase.Companion.MIGRATION_1_2
import com.quint.docscanner.data.ArchiveDatabase.Companion.MIGRATION_2_3
import com.quint.docscanner.data.ArchiveDatabase.Companion.MIGRATION_3_4
import com.quint.docscanner.data.ArchiveDatabase.Companion.MIGRATION_4_5
import com.quint.docscanner.data.ArchiveDatabase.Companion.MIGRATION_5_6
import com.quint.docscanner.data.ArchiveDatabase.Companion.MIGRATION_6_7
import com.quint.docscanner.data.ArchiveDatabase.Companion.MIGRATION_7_8
import com.quint.docscanner.data.ArchiveDatabase.Companion.MIGRATION_8_9
import com.quint.docscanner.data.ArchiveDatabase.Companion.MIGRATION_9_10
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Updating the app must keep what the user has recorded about their documents. */
@RunWith(AndroidJUnit4::class)
class ArchiveMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ArchiveDatabase::class.java
    )

    // The full path, because on Windows Room does not find a bare name in a path with backslashes.
    private val database: String
        get() = InstrumentationRegistry.getInstrumentation().targetContext
            .getDatabasePath("migration-test.db").path

    @Test
    fun from1To2_keepsDocumentsAndTakesTimestampsFromTheFile() {
        helper.createDatabase(database, 1).use(::insertVersion1Documents)

        helper.runMigrationsAndValidate(database, 2, true, MIGRATION_1_2).use { db ->
            assertVersion1DocumentsSurvived(db)
        }
    }

    @Test
    fun from2To3_keepsDocumentsAndStartsWithoutFolderColors() {
        helper.createDatabase(database, 2).use { db ->
            db.execSQL(
                "INSERT INTO document_metadata VALUES " +
                    "(7, 'archive', 'scan', 'Scan.pdf', 'Letters', 20000, 300, 0, 400, 50)"
            )
        }

        helper.runMigrationsAndValidate(database, 3, true, MIGRATION_2_3).use { db ->
            assertEquals(
                listOf("7|archive|scan|Scan.pdf|Letters|20000|300|0|400|50"),
                documents(db)
            )
            db.query("SELECT * FROM folder_metadata").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun from3To4_keepsDocumentsAndStartsWithoutKindAndSender() {
        helper.createDatabase(database, 3).use { db ->
            db.execSQL(
                "INSERT INTO document_metadata VALUES " +
                    "(7, 'archive', 'scan', '2026-03-02 Rechnung Stadtwerke.pdf', 'Letters', " +
                    "20000, 300, 0, 400, 50), " +
                    "(8, 'archive', 'undated', 'Letter.pdf', 'Letters', NULL, 100, 1, 200, NULL)"
            )
            db.execSQL("INSERT INTO folder_metadata VALUES ('archive', 'Letters', 'PURPLE')")
        }

        helper.runMigrationsAndValidate(database, 4, true, MIGRATION_3_4).use { db ->
            assertEquals(
                listOf(
                    "7|archive|scan|2026-03-02 Rechnung Stadtwerke.pdf|Letters|20000|300|0|400|50",
                    "8|archive|undated|Letter.pdf|Letters|null|100|1|200|null"
                ),
                documents(db)
            )
            assertEquals(listOf("null|null", "null|null"), rows(db, "SELECT kind, sender FROM document_metadata"))
            assertEquals(listOf("archive|Letters|PURPLE"), rows(db, "SELECT * FROM folder_metadata"))
        }
    }

    @Test
    fun from4To5_keepsDocumentsAndStartsWithoutLearnedSenders() {
        helper.createDatabase(database, 4).use { db ->
            db.execSQL(
                "INSERT INTO document_metadata VALUES " +
                    "(7, 'archive', 'scan', 'Scan.pdf', 'Letters', 20000, 300, 0, 400, 50, " +
                    "'Rechnung', 'Musterfunk')"
            )
            db.execSQL("INSERT INTO folder_metadata VALUES ('archive', 'Letters', 'PURPLE')")
        }

        helper.runMigrationsAndValidate(database, 5, true, MIGRATION_4_5).use { db ->
            assertEquals(listOf("7|archive|scan|Scan.pdf|Letters|20000|300|0|400|50"), documents(db))
            assertEquals(listOf("Rechnung|Musterfunk"), rows(db, "SELECT kind, sender FROM document_metadata"))
            assertEquals(listOf("archive|Letters|PURPLE"), rows(db, "SELECT * FROM folder_metadata"))
            assertEquals(emptyList<String>(), rows(db, "SELECT * FROM learned_sender"))
            assertEquals(emptyList<String>(), rows(db, "SELECT * FROM learned_sender_mark"))
        }
    }

    @Test
    fun from5To6_keepsEverythingAndStartsWithoutBackup() {
        helper.createDatabase(database, 5).use { db ->
            db.execSQL(
                "INSERT INTO document_metadata VALUES " +
                    "(7, 'archive', 'scan', 'Scan.pdf', 'Letters', 20000, 300, 0, 400, 50, " +
                    "'Rechnung', 'Musterfunk')"
            )
            db.execSQL("INSERT INTO folder_metadata VALUES ('archive', 'Letters', 'PURPLE')")
            db.execSQL("INSERT INTO learned_sender VALUES (3, 'Musterfunk')")
            db.execSQL("INSERT INTO learned_sender_mark VALUES (3, 'DOMAIN', 'musterfunk.example')")
        }

        helper.runMigrationsAndValidate(database, 6, true, MIGRATION_5_6).use { db ->
            assertEquals(listOf("7|archive|scan|Scan.pdf|Letters|20000|300|0|400|50"), documents(db))
            assertEquals(listOf("Rechnung|Musterfunk"), rows(db, "SELECT kind, sender FROM document_metadata"))
            assertEquals(listOf("archive|Letters|PURPLE"), rows(db, "SELECT * FROM folder_metadata"))
            assertEquals(listOf("3|Musterfunk"), rows(db, "SELECT * FROM learned_sender"))
            assertEquals(listOf("3|DOMAIN|musterfunk.example"), rows(db, "SELECT * FROM learned_sender_mark"))
            assertEquals(emptyList<String>(), rows(db, "SELECT * FROM backup_location"))
            assertEquals(emptyList<String>(), rows(db, "SELECT * FROM backed_up_document"))
        }
    }

    @Test
    fun from6To7_keepsTheBackup() {
        helper.createDatabase(database, 6).use { db ->
            db.execSQL(
                "INSERT INTO backup_location VALUES ('archive', 'location', 'id', 'NAS', 1, 100, 'NOT_REACHABLE', 'a/BLUE')"
            )
            db.execSQL(
                "INSERT INTO backed_up_document VALUES " +
                    "('location', 7, 'Letters', 'Scan.pdf', 50, 1, 400, 'Letters/Scan.pdf', 900, NULL, NULL)"
            )
        }

        helper.runMigrationsAndValidate(database, 7, true, MIGRATION_6_7).use { db ->
            assertEquals(
                listOf("archive|location|id|NAS|1|100|NOT_REACHABLE|a/BLUE|null"),
                rows(db, "SELECT * FROM backup_location")
            )
            assertEquals(
                listOf("location|7|Letters|Scan.pdf|50|1|400|Letters/Scan.pdf|900|null|null"),
                rows(db, "SELECT * FROM backed_up_document")
            )
        }
    }

    @Test
    fun from7To8_keepsTheBackupAndStartsWithoutTrash() {
        helper.createDatabase(database, 7).use { db ->
            db.execSQL(
                "INSERT INTO backup_location VALUES " +
                    "('archive', 'location', 'id', 'NAS', 1, 100, 'NOT_REACHABLE', 'cause', 'a/BLUE')"
            )
            db.execSQL(
                "INSERT INTO backed_up_document VALUES " +
                    "('location', 7, 'Letters', 'Scan.pdf', 50, 1, 400, 'Letters/Scan.pdf', 900, NULL, NULL)"
            )
        }

        helper.runMigrationsAndValidate(database, 8, true, MIGRATION_7_8).use { db ->
            assertEquals(
                listOf("archive|location|id|NAS|1|100|NOT_REACHABLE|cause|a/BLUE|null"),
                rows(db, "SELECT * FROM backup_location")
            )
            assertEquals(
                listOf("location|7|Letters|Scan.pdf|50|1|400|Letters/Scan.pdf|900|null|null|null"),
                rows(db, "SELECT * FROM backed_up_document")
            )
        }
    }

    @Test
    fun from8To9_keepsTheBackupLocation() {
        helper.createDatabase(database, 8).use { db ->
            db.execSQL(
                "INSERT INTO backup_location (archiveUri, locationUri, backupId, allowsMobileData) " +
                    "VALUES ('archive', 'location', 'id', 1)"
            )
        }

        helper.runMigrationsAndValidate(database, 9, true, MIGRATION_8_9).use { db ->
            assertEquals(
                listOf("archive|location|id|1|null|null"),
                rows(
                    db,
                    "SELECT archiveUri, locationUri, backupId, allowsMobileData, restoresFrom, missingDocuments " +
                        "FROM backup_location"
                )
            )
        }
    }

    @Test
    fun from9To10_keepsAnUnfinishedRestore() {
        helper.createDatabase(database, 9).use { db ->
            db.execSQL(
                "INSERT INTO backup_location (archiveUri, locationUri, backupId, allowsMobileData, restoresFrom) " +
                    "VALUES ('archive', 'location', 'id', 1, 'other')"
            )
        }

        helper.runMigrationsAndValidate(database, 10, true, MIGRATION_9_10).use { db ->
            assertEquals(
                listOf("archive|location|id|1|other"),
                rows(db, "SELECT archiveUri, locationUri, backupId, allowsMobileData, restoresFrom FROM backup_location")
            )
            assertEquals(emptyList<String>(), rows(db, "SELECT * FROM unrestored_document"))
        }
    }

    @Test
    fun from10To11_keepsDocumentsAndStartsWithoutText() {
        val tables = mapOf(
            "document_metadata" to "(7, 'archive', 'scan', 'Scan.pdf', 'Letters', 20000, 300, 0, 400, 50, 'Rechnung', 'Muster')",
            "folder_metadata" to "('archive', 'Letters', 'PURPLE')",
            "learned_sender" to "(3, 'Muster')",
            "learned_sender_mark" to "(3, 'DOMAIN', 'muster.de')"
        )
        helper.createDatabase(database, 10).use { db ->
            tables.forEach { (table, values) -> db.execSQL("INSERT INTO $table VALUES $values") }
        }

        helper.runMigrationsAndValidate(database, 11, true, MIGRATION_10_11).use { db ->
            assertEquals(
                listOf("7|archive|scan|Scan.pdf|Letters|20000|300|0|400|50|Rechnung|Muster"),
                rows(db, "SELECT * FROM document_metadata")
            )
            assertEquals(listOf("archive|Letters|PURPLE"), rows(db, "SELECT * FROM folder_metadata"))
            assertEquals(listOf("3|DOMAIN|muster.de"), rows(db, "SELECT * FROM learned_sender_mark"))
            assertEquals(emptyList<String>(), rows(db, "SELECT * FROM document_reading"))
            assertEquals(emptyList<String>(), rows(db, "SELECT * FROM document_page"))
        }
    }

    @Test
    fun from11To12_keepsTheBackupLocationAndKnowsNoPage() {
        helper.createDatabase(database, 11).use { db ->
            db.execSQL(
                "INSERT INTO backup_location (archiveUri, locationUri, backupId, allowsMobileData, savedFolderColors) " +
                    "VALUES ('archive', 'location', 'id', 1, 'Letters/PURPLE')"
            )
        }

        helper.runMigrationsAndValidate(database, 12, true, MIGRATION_11_12).use { db ->
            assertEquals(
                listOf("archive|location|id|1|Letters/PURPLE|null"),
                rows(
                    db,
                    "SELECT archiveUri, locationUri, backupId, allowsMobileData, savedFolderColors, savedPageVersion " +
                        "FROM backup_location"
                )
            )
        }
    }

    @Test
    fun from1To12_keepsDocuments() {
        helper.createDatabase(database, 1).use(::insertVersion1Documents)

        helper.runMigrationsAndValidate(
            database, 12, true,
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
            MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12
        ).use { db ->
            assertVersion1DocumentsSurvived(db)
        }
    }

    private fun insertVersion1Documents(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO document_metadata VALUES " +
                "(1, 'archive', 'dated', 'Policy.pdf', 'Car', 20000, 100, 200, 50), " +
                "(2, 'archive', 'no-file-time', 'Letter.pdf', 'Letters', NULL, 100, 200, NULL)"
        )
    }

    private fun assertVersion1DocumentsSurvived(db: SupportSQLiteDatabase) = assertEquals(
        listOf(
            "1|archive|dated|Policy.pdf|Car|20000|50|1|50|50",
            "2|archive|no-file-time|Letter.pdf|Letters|null|100|1|200|null"
        ),
        documents(db)
    )

    private fun documents(db: SupportSQLiteDatabase): List<String> = rows(
        db,
        "SELECT id, archiveUri, documentUri, name, folderName, documentDateEpochDay, " +
            "createdAt, createdAtFromFile, updatedAt, fileLastModifiedAt " +
            "FROM document_metadata ORDER BY id"
    )

    private fun rows(db: SupportSQLiteDatabase, query: String): List<String> = db.query(query).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add((0 until cursor.columnCount).joinToString("|") { "${cursor.getString(it)}" })
            }
        }
    }
}
