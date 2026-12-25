package com.quint.docscanner.backup

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.annotation.VisibleForTesting
import com.quint.docscanner.data.CopiedFile
import com.quint.docscanner.data.ListedEntry
import com.quint.docscanner.data.entryAt
import com.quint.docscanner.data.listAllEntriesIn
import com.quint.docscanner.data.rootOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONException
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.DateTimeException
import java.time.Instant
import java.util.UUID

/**
 * The files in a backup location. Paths are relative to it: `folder/file`, or a bare name directly in it.
 * An instance lists each folder once, so use a new one for each run.
 */
internal class BackupStorage(private val resolver: ContentResolver, treeUri: Uri) {
    private val root = rootOf(treeUri)
    private val listings = mutableMapOf<String, MutableList<ListedEntry>>()

    /** Fails if the location stays unreadable for a while, whatever was listed before. */
    suspend fun checkReachable() = retry("The location does not answer") {
        resolver.listAllEntriesIn(root)
        true
    }

    fun rootName(): String? = runCatching { resolver.entryAt(root).name }.getOrNull()

    /** Null if there is no backup here. */
    suspend fun readData(): BackupData? {
        val entries = entriesIn(ROOT)
        // The unfinished file is all there is if the app was stopped while replacing the finished one.
        val file = entries.find { it.name == BackupData.FILE_NAME }
            ?: entries.find { it.name == BackupData.FILE_NAME + UNFINISHED }
            ?: return null
        val json = resolver.openInputStream(file.uri).use { input ->
            input ?: throw IOException("The storage provider did not open the data file")
            input.readBytes().decodeToString()
        }
        return try {
            BackupData.fromJson(json)
        } catch (error: JSONException) {
            // Cut off before the finished file was touched, so no backup has started here.
            if (file.name != BackupData.FILE_NAME) return null
            throw BackupException(BackupProblem.DATA_NOT_READABLE, error)
        } catch (error: DateTimeException) {
            throw BackupException(BackupProblem.DATA_NOT_READABLE, error)
        }
    }

    /** Gives the data file its name if the app was stopped just before that. */
    suspend fun finishData() {
        val entries = entriesIn(ROOT)
        if (entries.any { it.name == BackupData.FILE_NAME }) return
        val unfinished = entries.find { it.name == BackupData.FILE_NAME + UNFINISHED } ?: return
        entries += rename(root, unfinished.uri, BackupData.FILE_NAME)
        entries -= unfinished
    }

    suspend fun writeData(data: BackupData, savedAt: Instant) {
        val written = write(BackupData.FILE_NAME, beforeNaming = { delete(BackupData.FILE_NAME) }) { output ->
            data.toJson(savedAt).toByteArray().let { output.write(it); it.size.toLong() }
        }
        if (written.name != BackupData.FILE_NAME) throw IOException("The data file got another name")
    }

    /** Also deletes an unfinished data file. */
    suspend fun deleteData() {
        listings -= ROOT
        delete(BackupData.FILE_NAME)
        delete(BackupData.FILE_NAME + UNFINISHED)
    }

    /** Calls [block] with the unique name of an empty file that is in the location only meanwhile. */
    suspend fun <T> withProbe(block: suspend (name: String) -> T): T {
        val name = UUID.randomUUID().toString() + UNFINISHED
        val probe = create(root, UNFINISHED_MIME_TYPE, name)
        try {
            return block(name)
        } finally {
            // Left behind, it would do no harm.
            runCatching { DocumentsContract.deleteDocument(resolver, probe) }
        }
    }

    /** The name of the folder for [requestedName], which is created if it is missing. */
    suspend fun ensureFolder(requestedName: String): String {
        val entries = entriesIn(ROOT)
        val existing = entries.filter { it.isDirectory }.let { folders ->
            folders.find { it.name == requestedName }
                ?: folders.find { it.name.equals(requestedName, ignoreCase = true) }
        }
        if (existing != null) return existing.name
        val name = uniqueName(requestedName, entries.map { it.name })
        val created = resolver.entryAt(create(root, Document.MIME_TYPE_DIR, name))
        entries += created
        listings[created.name] = mutableListOf()
        return created.name
    }

    suspend fun find(path: String): ListedEntry? =
        entriesIn(folderOf(path)).find { it.name == nameOf(path) && !it.isDirectory }

    suspend fun namesIn(folder: String): List<String> = entriesIn(folder).map { it.name }

    /** False if [file] has been changed since the app put it there, so that it must stay. */
    suspend fun deleteUnchanged(file: CopiedFile): Boolean {
        // Asked for anew, because the listing can be minutes old.
        val size = find(file.path)?.let { resolver.entryAt(it.uri).size }
        if (size != null && size != file.size) return false
        delete(file.path)
        return true
    }

    private suspend fun delete(path: String) {
        val entry = find(path) ?: return
        if (!DocumentsContract.deleteDocument(resolver, entry.uri)) throw IOException("Could not delete a file")
        // CIFS Documents Provider reports success even if the file is still there.
        if (runCatching { resolver.entryAt(entry.uri) }.isSuccess) throw IOException("A deleted file is still there")
        entriesIn(folderOf(path)) -= entry
    }

    /**
     * Writes a file that appears under its name only once it is whole. [write] returns how many bytes
     * it has written. When all of it has arrived, [replaces] is deleted and [beforeNaming] is called.
     * Until then nothing but the unfinished file is touched.
     */
    suspend fun write(
        path: String,
        replaces: CopiedFile? = null,
        beforeNaming: suspend (size: Long) -> Unit = {},
        write: suspend (OutputStream) -> Long
    ): ListedEntry {
        val folder = folderOf(path)
        val entries = entriesIn(folder)
        val folderUri = if (folder == ROOT) root else entriesIn(ROOT).first { it.isDirectory && it.name == folder }.uri

        val unfinishedPath = unfinishedPath(path)
        delete(unfinishedPath)

        val unfinished = create(folderUri, UNFINISHED_MIME_TYPE, nameOf(unfinishedPath))
        val size = try {
            resolver.openOutputStream(unfinished).use { output ->
                output ?: throw IOException("The storage provider did not open the new file")
                write(output).also {
                    output.flush()
                    // Not every provider supports this. The size below is checked in any case.
                    runCatching { (output as? FileOutputStream)?.fd?.sync() }
                }
            }.also {
                awaitSize(unfinished, it)
                if (replaces != null && !deleteUnchanged(replaces)) {
                    throw IOException("The old copy has just been changed")
                }
            }
        } catch (error: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, unfinished) }
            throw error
        }
        beforeNaming(size)
        val finished = rename(folderUri, unfinished, nameOf(path))
        entries += finished
        return finished
    }

    /**
     * CIFS Documents Provider goes on sending after the file is closed, so the size lags behind. A large
     * file can take minutes, so this gives up only when the size has stopped changing.
     */
    private suspend fun awaitSize(file: Uri, expected: Long) {
        var last: Long? = -1
        do {
            val before = last
            val hasArrived = try {
                retry("Only $last of $expected bytes have arrived") {
                    last = resolver.entryAt(file).size
                    last == null || last == expected
                }
                true
            } catch (error: IOException) {
                if (last == before) throw error
                false
            }
        } while (!hasArrived)
    }

    /**
     * For the same reason the file can still be in use at first. The answer is not trusted: it can get
     * lost, or name the old address. So the folder tells whether [file] is called [name] now, which no
     * other file in [folder] was before.
     */
    private suspend fun rename(folder: Uri, file: Uri, name: String): ListedEntry {
        var renamed: ListedEntry? = null
        retry("Could not name a file") {
            val attempt = runCatching { DocumentsContract.renameDocument(resolver, file, name) }
            renamed = attempt.getOrNull()?.let { runCatching { resolver.entryAt(it) }.getOrNull() }
                ?.takeUnless { it.name.endsWith(UNFINISHED) }
                ?: resolver.listAllEntriesIn(folder).find { it.name == name && !it.isDirectory }
            if (renamed == null) attempt.getOrThrow()
            renamed != null
        }
        return renamed!!
    }

    private fun create(folder: Uri, mimeType: String, name: String): Uri =
        DocumentsContract.createDocument(resolver, folder, mimeType, name)
            ?: throw IOException("The storage provider could not create a file or folder")

    /** Empty for a folder that does not exist. */
    private suspend fun entriesIn(folder: String): MutableList<ListedEntry> {
        listings[folder]?.let { return it }
        val uri = if (folder == ROOT) root else {
            entriesIn(ROOT).find { it.isDirectory && it.name == folder }?.uri
        }
        val entries = uri?.let { resolver.listAllEntriesIn(it) }.orEmpty().toMutableList()
        // Left over from interrupted uploads. The unfinished data file may still be needed. A file that
        // cannot be deleted, perhaps because it is still in use, only holds up its own document.
        if (folder != ROOT) entries.filter { it.name.endsWith(UNFINISHED) && !it.isDirectory }.forEach {
            if (runCatching { DocumentsContract.deleteDocument(resolver, it.uri) }.getOrDefault(false)) entries -= it
        }
        listings[folder] = entries
        return entries
    }

    /** Tries for [patienceMillis]. A failure in between counts as "not yet". */
    private suspend fun retry(failure: String, isDone: suspend () -> Boolean) {
        val start = System.nanoTime()
        var pause = 300L
        while (true) {
            val cause = try {
                if (isDone()) return
                null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                error
            }
            if ((System.nanoTime() - start) / 1_000_000 >= patienceMillis) throw IOException(failure, cause)
            delay(pause)
            pause = minOf(pause * 2, 3_000L)
        }
    }

    companion object {
        private const val ROOT = ""

        /** How long the location may take to show an effect. A FRITZ!Box can be busy for many seconds. */
        @VisibleForTesting
        var patienceMillis = 60_000L

        /** Ends the name of a file that is still being written. Only this app uses it. */
        const val UNFINISHED = ".docscanner-part"

        /** Unlike the type of a PDF, this one does not make providers add an extension. */
        private const val UNFINISHED_MIME_TYPE = "application/octet-stream"

        /** Not made of the whole name, which may already be as long as the file system allows. */
        fun unfinishedPath(path: String): String =
            if (path == BackupData.FILE_NAME) path + UNFINISHED
            else "${folderOf(path)}/${nameOf(path).hashCode().toHexString()}$UNFINISHED"

        fun folderOf(path: String) = path.substringBeforeLast('/', ROOT)
        fun nameOf(path: String) = path.substringAfterLast('/')

        /** [name], or with a number if it is among [taken]. Many file systems ignore case. */
        fun uniqueName(name: String, taken: Collection<String>): String {
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            return generateSequence(1) { it + 1 }
                .map { if (it == 1) name else "${name.take(dot)} ($it)${name.drop(dot)}" }
                .first { candidate -> taken.none { it.equals(candidate, ignoreCase = true) } }
        }
    }
}
