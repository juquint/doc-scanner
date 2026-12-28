package com.quint.docscanner.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        DocumentMetadataEntity::class,
        FolderMetadataEntity::class,
        LearnedSenderEntity::class,
        LearnedSenderMarkEntity::class,
        BackupLocationEntity::class,
        BackedUpDocumentEntity::class,
        UnrestoredDocumentEntity::class,
        DocumentReadingEntity::class,
        DocumentPageEntity::class
    ],
    version = 12,
    exportSchema = true
)
abstract class ArchiveDatabase : RoomDatabase() {
    abstract fun documentMetadataDao(): DocumentMetadataDao
    abstract fun folderMetadataDao(): FolderMetadataDao
    abstract fun learnedSenderDao(): LearnedSenderDao
    abstract fun backupDao(): BackupDao
    abstract fun documentTextDao(): DocumentTextDao

    companion object {
        @Volatile
        private var instance: ArchiveDatabase? = null

        fun getInstance(context: Context): ArchiveDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ArchiveDatabase::class.java,
                "archive_metadata.db"
            ).addMigrations(
                MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
                MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12
            )
                .build()
                .also { instance = it }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE document_metadata " +
                        "ADD COLUMN createdAtFromFile INTEGER NOT NULL DEFAULT 1"
                )
                db.execSQL(
                    "UPDATE document_metadata " +
                        "SET createdAt = fileLastModifiedAt, updatedAt = fileLastModifiedAt " +
                        "WHERE fileLastModifiedAt IS NOT NULL"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS folder_metadata (" +
                        "archiveUri TEXT NOT NULL, " +
                        "folderName TEXT NOT NULL, " +
                        "color TEXT NOT NULL, " +
                        "PRIMARY KEY(archiveUri, folderName))"
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE document_metadata ADD COLUMN kind TEXT")
                db.execSQL("ALTER TABLE document_metadata ADD COLUMN sender TEXT")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS learned_sender (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "name TEXT NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_learned_sender_name " +
                        "ON learned_sender (name)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS learned_sender_mark (" +
                        "senderId INTEGER NOT NULL, " +
                        "type TEXT NOT NULL, " +
                        "value TEXT NOT NULL, " +
                        "PRIMARY KEY(senderId, type, value), " +
                        "FOREIGN KEY(senderId) REFERENCES learned_sender(id) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS backup_location (" +
                        "archiveUri TEXT NOT NULL, " +
                        "locationUri TEXT NOT NULL, " +
                        "backupId TEXT NOT NULL, " +
                        "name TEXT, " +
                        "allowsMobileData INTEGER NOT NULL, " +
                        "lastSuccessAt INTEGER, " +
                        "problem TEXT, " +
                        "savedFolderColors TEXT, " +
                        "PRIMARY KEY(archiveUri))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS backed_up_document (" +
                        "locationUri TEXT NOT NULL, " +
                        "documentId INTEGER NOT NULL, " +
                        "folderName TEXT NOT NULL, " +
                        "name TEXT NOT NULL, " +
                        "sourceModifiedAt INTEGER, " +
                        "isComplete INTEGER NOT NULL, " +
                        "savedDetailsAt INTEGER, " +
                        "path TEXT, " +
                        "size INTEGER, " +
                        "previous_path TEXT, " +
                        "previous_size INTEGER, " +
                        "PRIMARY KEY(locationUri, documentId))"
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE backup_location ADD COLUMN problemDetail TEXT")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE backup_location ADD COLUMN waitingSince INTEGER")
                db.execSQL("ALTER TABLE backed_up_document ADD COLUMN trashedAt INTEGER")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE backup_location ADD COLUMN restoresFrom TEXT")
                db.execSQL("ALTER TABLE backup_location ADD COLUMN missingDocuments TEXT")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS unrestored_document (" +
                        "copiesKey TEXT NOT NULL, " +
                        "path TEXT NOT NULL, " +
                        "title TEXT NOT NULL, " +
                        "size INTEGER NOT NULL, " +
                        "updatedAt INTEGER NOT NULL, " +
                        "state TEXT NOT NULL, " +
                        "turn INTEGER NOT NULL, " +
                        "stoppedRuns INTEGER NOT NULL, " +
                        "PRIMARY KEY(copiesKey, path))"
                )
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS document_reading (" +
                        "documentId INTEGER NOT NULL, " +
                        "state TEXT NOT NULL, " +
                        "fileSize INTEGER, " +
                        "fileModifiedAt INTEGER, " +
                        "isNewScan INTEGER NOT NULL, " +
                        "replacesText INTEGER NOT NULL, " +
                        "failures INTEGER NOT NULL, " +
                        "failedCopies INTEGER NOT NULL, " +
                        "triedAt INTEGER, " +
                        "rejectedAt INTEGER, " +
                        "begunAt INTEGER, " +
                        "wasOpened INTEGER NOT NULL, " +
                        "PRIMARY KEY(documentId), " +
                        "FOREIGN KEY(documentId) REFERENCES document_metadata(id) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS document_page (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "documentId INTEGER NOT NULL, " +
                        "number INTEGER NOT NULL, " +
                        "text TEXT NOT NULL, " +
                        "isCurrent INTEGER NOT NULL, " +
                        "FOREIGN KEY(documentId) REFERENCES document_metadata(id) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_document_page_documentId_isCurrent_number " +
                        "ON document_page (documentId, isCurrent, number)"
                )
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE backup_location ADD COLUMN savedPageVersion TEXT")
            }
        }
    }
}
