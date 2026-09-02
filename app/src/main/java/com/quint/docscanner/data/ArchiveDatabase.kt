package com.quint.docscanner.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DocumentMetadataEntity::class],
    version = 2,
    exportSchema = true
)
abstract class ArchiveDatabase : RoomDatabase() {
    abstract fun documentMetadataDao(): DocumentMetadataDao

    companion object {
        @Volatile
        private var instance: ArchiveDatabase? = null

        fun getInstance(context: Context): ArchiveDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ArchiveDatabase::class.java,
                "archive_metadata.db"
            ).addMigrations(MIGRATION_1_2)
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
    }
}
