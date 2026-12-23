package com.quint.docscanner.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArchiveDatabaseTest {
    private lateinit var database: ArchiveDatabase
    private lateinit var dao: DocumentMetadataDao

    @Before
    fun createDatabase() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ArchiveDatabase::class.java
        ).build()
        dao = database.documentMetadataDao()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun metadataCanBeInsertedUpdatedAndDeleted() = runBlocking {
        val id = dao.insert(entity())
        val inserted = requireNotNull(dao.findByUri("archive-a", "document-a"))
        assertEquals(id, inserted.id)

        dao.update(inserted.copy(documentDateEpochDay = 20_000, updatedAt = 200))
        val updated = requireNotNull(dao.findByUri("archive-a", "document-a"))
        assertEquals(20_000L, updated.documentDateEpochDay)
        assertEquals(200L, updated.updatedAt)

        dao.deleteById(id)
        assertNull(dao.findByUri("archive-a", "document-a"))
    }

    @Test
    fun archiveMetadataIsKeptSeparate() = runBlocking {
        dao.insert(entity(archiveUri = "archive-a"))
        dao.insert(entity(archiveUri = "archive-b"))

        assertEquals(1, dao.listForArchive("archive-a").size)
        assertEquals(1, dao.listForArchive("archive-b").size)
    }

    @Test
    fun folderColorsAreStoredSeparatelyForEachArchive() = runBlocking {
        val folderDao = database.folderMetadataDao()
        folderDao.upsert(FolderMetadataEntity("archive-a", "Taxes", "PURPLE"))
        folderDao.upsert(FolderMetadataEntity("archive-b", "Taxes", "GREEN"))

        assertEquals("PURPLE", folderDao.listForArchive("archive-a").single().color)
        assertEquals("GREEN", folderDao.listForArchive("archive-b").single().color)
    }

    private fun entity(archiveUri: String = "archive-a") = DocumentMetadataEntity(
        archiveUri = archiveUri,
        documentUri = "document-a",
        name = "Letter.pdf",
        folderName = "Letters",
        documentDateEpochDay = null,
        createdAt = 100,
        createdAtFromFile = true,
        updatedAt = 100,
        fileLastModifiedAt = 50
    )
}
