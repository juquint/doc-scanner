package com.quint.docscanner.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DocumentMetadataEntity::class, FolderMetadataEntity::class],
    version = 4,
    exportSchema = true
)
abstract class ArchiveDatabase : RoomDatabase() {
    abstract fun documentMetadataDao(): DocumentMetadataDao
    abstract fun folderMetadataDao(): FolderMetadataDao

    companion object {
        @Volatile
        private var instance: ArchiveDatabase? = null

        fun getInstance(context: Context): ArchiveDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ArchiveDatabase::class.java,
                "archive_metadata.db"
            ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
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
    }
}
