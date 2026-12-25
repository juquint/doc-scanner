package com.quint.docscanner.backup

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.quint.docscanner.data.ListedEntry
import com.quint.docscanner.data.entryAt
import com.quint.docscanner.data.listEntriesIn
import kotlinx.coroutines.delay
import org.json.JSONException
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.DateTimeException
import java.time.Instant

/**
 * The files in a backup location. Paths are relative to it: `folder/file`, or a bare name directly in it.
 * An instance lists each folder once, so use a new one for each run.
 */
internal class BackupStorage(private val resolver: ContentResolver, treeUri: Uri) {
    private val root = DocumentsContract.buildDocumentUriUsingTree(
        treeUri,
        DocumentsContract.getTreeDocumentId(treeUri)
    )
    private val listings = mutableMapOf<String, MutableList<ListedEntry>>()

    /** Fails if the location cannot be read right now, whatever was listed before. */
    suspend fun checkReachable() {
        listWhenLoaded(root)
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
        entries += resolver.entryAt(rename(unfinished.uri, BackupData.FILE_NAME))
        entries -= unfinished
    }

    suspend fun writeData(data: BackupData, savedAt: Instant) {
        val written = write(BackupData.FILE_NAME) { output ->
            data.toJson(savedAt).toByteArray().let { output.write(it); it.size.toLong() }
        }
        if (written.name != BackupData.FILE_NAME) throw IOException("The data file got another name")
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

    /** Does nothing if the file is already gone. */
    suspend fun delete(path: String) {
        val entry = find(path) ?: return
        if (!DocumentsContract.deleteDocument(resolver, entry.uri)) throw IOException("Could not delete a file")
        entriesIn(folderOf(path)) -= entry
    }

    /**
     * Writes a file that appears under its name only once it is whole. [write] returns how many bytes
     * it has written. [beforePublishing] is called when the content has arrived, and nothing but the
     * unfinished file is touched before. Then a file at [path] or [replacing] makes way for the new one.
     */
    suspend fun write(
        path: String,
        replacing: String? = null,
        beforePublishing: suspend () -> Unit = {},
        write: suspend (OutputStream) -> Long
    ): ListedEntry {
        val folder = folderOf(path)
        val entries = entriesIn(folder)
        val folderUri = if (folder == ROOT) root else entriesIn(ROOT).first { it.isDirectory && it.name == folder }.uri
        delete(path + UNFINISHED)

        val unfinished = create(folderUri, UNFINISHED_MIME_TYPE, nameOf(path) + UNFINISHED)
        try {
            val size = resolver.openOutputStream(unfinished).use { output ->
                output ?: throw IOException("The storage provider did not open the new file")
                write(output).also {
                    output.flush()
                    // Not every provider supports this. The size below is checked in any case.
                    runCatching { (output as? FileOutputStream)?.fd?.sync() }
                }
            }
            awaitSize(unfinished, size)
        } catch (error: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, unfinished) }
            throw error
        }
        beforePublishing()
        delete(path)
        if (replacing != null) delete(replacing)
        val finished = resolver.entryAt(rename(unfinished, nameOf(path)))
        entries += finished
        return finished
    }

    /** Whether nothing is at [path], whatever was listed before. Fails if that cannot be told. */
    suspend fun isMissing(path: String): Boolean {
        val folder = entriesIn(ROOT).find { it.isDirectory && it.name == folderOf(path) } ?: return true
        return listWhenLoaded(folder.uri).none { it.name == nameOf(path) }
    }

    /**
     * A helper app may still be sending when the file is closed, so the size can lag behind. A large
     * file may take a while, so this gives up only when the size has stopped changing.
     */
    private suspend fun awaitSize(file: Uri, expected: Long) {
        var last: Long? = -1
        do {
            val before = last
            val hasArrived = try {
                retry("The file did not arrive whole") {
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

    /** For the same reason the file can still be in use for a moment. */
    private suspend fun rename(file: Uri, name: String): Uri {
        var renamed: Uri? = null
        var failure: Exception? = null
        try {
            retry("Could not rename a file") {
                try {
                    renamed = DocumentsContract.renameDocument(resolver, file, name)
                } catch (error: Exception) {
                    failure = error
                }
                renamed != null
            }
        } catch (error: IOException) {
            throw failure?.let(error::initCause) ?: error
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
        val entries = uri?.let { listWhenLoaded(it) }.orEmpty().toMutableList()
        // Left over from interrupted uploads. The unfinished data file may still be needed.
        if (folder != ROOT) entries.filter { it.name.endsWith(UNFINISHED) && !it.isDirectory }.forEach {
            if (DocumentsContract.deleteDocument(resolver, it.uri)) entries -= it
        }
        listings[folder] = entries
        return entries
    }

    private suspend fun listWhenLoaded(folder: Uri): List<ListedEntry> {
        var entries = emptyList<ListedEntry>()
        retry("The storage provider is still loading") {
            val listing = resolver.listEntriesIn(folder)
            entries = listing.entries
            listing.isComplete
        }
        return entries
    }

    private suspend fun retry(failure: String, isDone: suspend () -> Boolean) {
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) delay(RETRY_DELAY_MILLIS)
            if (isDone()) return
        }
        throw IOException(failure)
    }

    companion object {
        private const val ROOT = ""
        private const val ATTEMPTS = 10
        private const val RETRY_DELAY_MILLIS = 300L

        /** Ends the name of a file that is still being written. Only this app uses it. */
        const val UNFINISHED = ".docscanner-part"

        /** Unlike the type of a PDF, this one does not make providers add an extension. */
        private const val UNFINISHED_MIME_TYPE = "application/octet-stream"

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
