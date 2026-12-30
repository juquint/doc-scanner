package com.quint.docscanner.data

import android.content.Context
import android.net.Uri
import android.system.ErrnoException
import android.system.OsConstants
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import com.quint.docscanner.acceptance.SampleFiles
import com.quint.docscanner.acceptance.samplePdf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Fetching several files at once. How the user picks one is in the walkthroughs. */
@RunWith(AndroidJUnit4::class)
class ImportStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var files: SampleFiles

    @Before
    fun setUp() {
        files = SampleFiles(temporaryFolder.root)
    }

    @Test
    fun aFileThatCannotBeFetched_isReportedByName_andTheOthersAreTaken() = runBlocking {
        val gone = files.put("Gone.pdf", samplePdf("Gone")).also(files::lose)
        val taken = ImportStore(context).take(
            listOf(files.put("First.pdf", samplePdf("First")), gone, files.put("Third.pdf", samplePdf("Third")))
        )
        assertEquals(listOf("First.pdf", "Third.pdf"), taken.copies.map { it.originalName })
        assertArrayEquals(samplePdf("First"), File(taken.copies[0].uri.path!!).readBytes())
        assertArrayEquals(samplePdf("Third"), File(taken.copies[1].uri.path!!).readBytes())
        assertEquals(listOf("Gone.pdf" to ImportProblem.NOT_FETCHED), taken.refused.map { it.originalName to it.problem })
        assertEquals(2, copies().size)
    }

    /** The sizes are not known, so it shows only while copying. */
    @Test
    fun ifTheRoomRunsOut_noneIsTaken() {
        var opened = 0
        val store = ImportStore(context) { file ->
            if (++opened == 1) FileOutputStream(file) else FullDisk(file)
        }
        val sources = listOf("First", "Second").map { files.put("$it.pdf", samplePdf(it), size = null) }
        val error = assertThrows(ArchiveException::class.java) { runBlocking { store.take(sources) } }
        assertEquals(context.getString(R.string.cause_no_room), error.text.resolve(context.resources))
        assertEquals(emptyList<File>(), copies())
    }

    @Test
    fun ifThePhoneHasTooLittleRoomForAll_noneIsFetched() {
        var opened = 0
        files.onRead = { opened++ }
        val sources = listOf(
            files.put("First.pdf", samplePdf("First")),
            files.put("Huge.pdf", samplePdf("Huge"), size = Long.MAX_VALUE / 2)
        )
        val error = assertThrows(ArchiveException::class.java) { runBlocking { ImportStore(context).take(sources) } }
        assertEquals(context.getString(R.string.cause_no_room), error.text.resolve(context.resources))
        assertEquals(0, opened)
        assertEquals(emptyList<File>(), copies())
    }

    /** The user can close the app and open it again while a file is still on its way. */
    @Test
    fun aCopyThatIsJustArriving_isNoLeftover() = runBlocking {
        val leftover = File(directory().apply { mkdirs() }, "0b6f.part").apply { writeText("%PDF-") }
        files.onRead = {
            runBlocking { ImportStore(context).deleteLeftovers() }
            assertEquals(false, leftover.exists())
            assertEquals(1, copies().size)
        }
        val copy = ImportStore(context).take(listOf(files.put("Letter.pdf", samplePdf("Letter")))).copies.single()
        ImportStore(context).deleteLeftovers()
        assertArrayEquals(samplePdf("Letter"), File(copy.uri.path!!).readBytes())

        ImportStore(context).release(copy.uri)
        ImportStore(context).deleteLeftovers()
        assertEquals(emptyList<File>(), copies())
    }

    @Test
    fun ifTheAppIsClosedMeanwhile_noCopyIsLeft() = runBlocking {
        val store = ImportStore(context)
        lateinit var closing: () -> Unit
        var opened = 0
        files.onRead = { if (++opened == 2) closing() }
        val sources = listOf("First", "Second").map { files.put("$it.pdf", samplePdf(it)) }
        val import = launch { store.take(sources) }
        closing = { import.cancel() }
        import.join()
        assertEquals(true, import.isCancelled)
        assertEquals(emptyList<File>(), copies())
    }

    private class FullDisk(file: File) : FileOutputStream(file) {
        override fun write(bytes: ByteArray, offset: Int, length: Int) =
            throw IOException("write failed", ErrnoException("write", OsConstants.ENOSPC))
    }

    private fun directory() = File(context.noBackupFilesDir, "imports")

    private fun copies(): List<File> = directory().listFiles().orEmpty().toList()
}
