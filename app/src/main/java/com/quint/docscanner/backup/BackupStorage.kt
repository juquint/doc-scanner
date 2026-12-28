package com.quint.docscanner.backup

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.quint.docscanner.data.CopiedFile
import com.quint.docscanner.data.ListedEntry
import com.quint.docscanner.data.entryAt
import com.quint.docscanner.data.listAllEntriesIn
import com.quint.docscanner.data.rootOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONException
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.DateTimeException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The location answers, but a file has not arrived or got its name after waiting for it. */
internal class NotArrivedException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The files in a backup location, or in the archive while a scan is saved or a backup is restored into
 * it. Paths are relative to it: `folder/file`, or a bare name directly in it.
 * An instance remembers what it has listed, so use a new one for each run.
 *
 * An access that fails ends the operation at once, except that a refused renaming is repeated, and
 * that a refused move counts if the file has moved all the same. After a failure, the caller cannot
 * tell how far it got, and has to look again after [forgetListings]. Only a [NotArrivedException]
 * comes after a wait.
 */
internal class BackupStorage(
    private val resolver: ContentResolver,
    treeUri: Uri,
    /** How long a file may show no progress. A FRITZ!Box can be busy for many seconds. */
    private val patienceMillis: Long = PATIENCE_MILLIS
) {
    private val root = rootOf(treeUri)
    private val listings = mutableMapOf<String, MutableList<ListedEntry>>()

    /** Fails if the location cannot be read right now, whatever was listed before. */
    suspend fun checkReachable() {
        resolver.listAllEntriesIn(root)
    }

    fun forgetListings() = listings.clear()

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
        rename(unfinished.name, unfinished.uri, BackupData.FILE_NAME, unfinished.size)
    }

    suspend fun writeData(data: BackupData, savedAt: Instant) = replace(BackupData.FILE_NAME, data.toJson(savedAt))

    /**
     * Puts [page] into the location unless it is there already. It replaces an earlier page of the app. A
     * file of the user's that has its name stays, and the page gets a number.
     */
    suspend fun savePage(page: String) {
        val entries = entriesIn(ROOT)
        // Opens no more files than needed, because one that is locked on a PC would hold up the page.
        val earlier = entries.asSequence()
            .filter { !it.isDirectory && BackupPage.FILE_NAMES.matches(it.name) }
            .sortedBy { it.name.length }
            .firstNotNullOfOrNull { file -> pageMarkOf(file)?.let { file.name to it } }
        if (earlier?.second == BackupPage.markOf(page)) return
        replace(earlier?.first ?: uniqueName(BackupPage.FILE_NAME, entries.map { it.name }), page)
    }

    private fun pageMarkOf(file: ListedEntry): String? = resolver.openInputStream(file.uri).use { input ->
        BackupPage.markIn(input ?: throw IOException("The storage provider did not open the page"))
    }

    /** Writes [text] to the file called [name] directly in the location, whether there is one yet or not. */
    private suspend fun replace(name: String, text: String) {
        val written = write(name, beforeNaming = { delete(name) }) { output ->
            text.toByteArray().let { output.write(it); it.size.toLong() }
        }
        if (written.name != name) throw IOException("A file got another name")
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
        // The location may be a folder of the archive, which a load then cleans up meanwhile.
        probes += name
        try {
            val probe = create(root, UNFINISHED_MIME_TYPE, name)
            try {
                return block(name)
            } finally {
                // Left behind, it would do no harm.
                runCatching { DocumentsContract.deleteDocument(resolver, probe) }
            }
        } finally {
            probes -= name
        }
    }

    /** The name of the folder for [requestedName], which is created if it is missing. */
    suspend fun ensureFolder(requestedName: String): String {
        // A folder of the archive could be called like the trash.
        if (requestedName.equals(TrashedDocument.FOLDER, ignoreCase = true)) {
            return ensureFolder("$requestedName (2)")
        }
        return findOrCreateFolder(requestedName)
    }

    suspend fun ensureTrash(): String = findOrCreateFolder(TrashedDocument.FOLDER)

    private suspend fun findOrCreateFolder(requestedName: String): String {
        val entries = entriesIn(ROOT)
        val (folders, files) = entries.partition { it.isDirectory }
        folders.find { it.name == requestedName }?.let { return it.name }
        // If a file has the name, the folder got a number the first time.
        val name = uniqueName(requestedName, files.map { it.name })
        folders.find { it.name.equals(name, ignoreCase = true) }?.let { return it.name }
        val created = resolver.entryAt(create(root, Document.MIME_TYPE_DIR, name))
        entries += created
        listings[created.name] = mutableListOf()
        return created.name
    }

    suspend fun find(path: String): ListedEntry? =
        entriesIn(folderOf(path)).find { it.name == nameOf(path) && !it.isDirectory }

    suspend fun filesIn(folder: String): List<ListedEntry> = entriesIn(folder).filterNot { it.isDirectory }

    /** Deletes what an interrupted run has left in [folder]. */
    suspend fun deleteUnfinishedIn(folder: String) {
        listings -= folder
        // The first look at a folder does it.
        entriesIn(folder)
    }

    suspend fun folderNames(): List<String> = entriesIn(ROOT).filter { it.isDirectory }.map { it.name }

    suspend fun namesIn(folder: String): List<String> = entriesIn(folder).map { it.name }

    /**
     * Moves [file] to [folder] without sending it. As with [rename], only new listings prove that it
     * has worked. Nothing may be called like it in [folder].
     */
    suspend fun move(file: CopiedFile, folder: String) {
        val entry = find(file.path) ?: throw IOException("A copy is gone")
        val source = checkNotNull(uriOf(folderOf(file.path))) { "The folder is missing" }
        val target = checkNotNull(uriOf(folder)) { "The target folder is missing" }
        val refusal = try {
            DocumentsContract.moveDocument(resolver, entry.uri, source, target)
            null
        } catch (error: Exception) {
            error
        }
        val hasArrived = listAgain(folder).any { it.name == entry.name && it.hasSize(file.size) }
        val hasLeft = listAgain(folderOf(file.path)).none { it.name == entry.name }
        if (!hasArrived || !hasLeft) throw IOException("Could not move a copy", refusal)
    }

    /** Gives [file] another name in its folder, which must be free there. */
    suspend fun rename(file: CopiedFile, name: String) {
        val entry = find(file.path) ?: throw IOException("A copy is gone")
        rename(file.path, entry.uri, name, file.size)
    }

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
        if (listAgain(folderOf(path)).any { it.name == entry.name }) throw IOException("A deleted file is still there")
    }

    /**
     * Writes a file that appears under its name only once it is whole. [write] returns how many bytes
     * it has written. When all of it has arrived, [replaces] is deleted and [beforeNaming] is called.
     * Until then nothing but the unfinished file is touched. Two writes of the same file take turns.
     */
    suspend fun write(
        path: String,
        replaces: CopiedFile? = null,
        beforeNaming: suspend (size: Long) -> Unit = {},
        write: suspend (OutputStream) -> Long
    ): ListedEntry = lockOf(root, unfinishedPath(path)).withLock {
        val unfinishedPath = clearedUnfinishedPath(path)
        // Another name than usual needs its own lock against being cleaned up.
        if (unfinishedPath == unfinishedPath(path)) {
            writeAs(unfinishedPath, path, replaces, beforeNaming, write)
        } else {
            lockOf(root, unfinishedPath).withLock { writeAs(unfinishedPath, path, replaces, beforeNaming, write) }
        }
    }

    /**
     * Where the file for [path] can be written. A leftover of an earlier try can still be in use, for
     * example while CIFS Documents Provider goes on sending it, and then another name is taken. A file
     * directly in the location keeps its one name, under which [readData] looks for the data file.
     */
    private suspend fun clearedUnfinishedPath(path: String): String {
        val usual = unfinishedPath(path)
        return try {
            delete(usual)
            usual
        } catch (error: IOException) {
            if (folderOf(path) == ROOT) throw error
            "${folderOf(path)}/${UUID.randomUUID()}$UNFINISHED"
        }
    }

    private suspend fun writeAs(
        unfinishedPath: String,
        path: String,
        replaces: CopiedFile?,
        beforeNaming: suspend (size: Long) -> Unit,
        write: suspend (OutputStream) -> Long
    ): ListedEntry {
        val folderUri = checkNotNull(uriOf(folderOf(path))) { "The folder is missing" }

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
        return rename(unfinishedPath, unfinished, nameOf(path), size)
    }

    /**
     * CIFS Documents Provider goes on sending after the file is closed, so the size lags behind. A large
     * file can take minutes, so this gives up only when the size has stopped changing.
     */
    private suspend fun awaitSize(file: Uri, expected: Long) {
        var size = resolver.entryAt(file).size
        while (size != null && size != expected) {
            val before = size
            waitUntil({ "Only $before of $expected bytes have arrived" }) {
                size = resolver.entryAt(file).size
                size != before
            }
        }
    }

    /**
     * For the same reason the file can still be in use at first. The answer is not trusted: it can get
     * lost, or name the old address. Only a new listing proves that the file at [path] is called [name].
     */
    private suspend fun rename(path: String, file: Uri, name: String, size: Long?): ListedEntry {
        var answer: Uri? = null
        var refusal: Exception? = null
        var isMoved = false
        var renamed: ListedEntry? = null
        waitUntil({ "Could not name a file" }, { refusal }) {
            if (!isMoved) try {
                answer = DocumentsContract.renameDocument(resolver, file, name)
            } catch (error: Exception) {
                refusal = error
            }
            val entries = listAgain(folderOf(path))
            isMoved = entries.none { it.name == nameOf(path) }
            if (isMoved) {
                // The provider may have adjusted the name.
                // The answer first: someone else may have taken the name meanwhile.
                val found = entries.find { it.uri == answer } ?: entries.find { it.name == name }
                    ?: throw IOException("A file is gone after naming it", refusal)
                // The listing may still show an older size.
                renamed = found.takeIf { it.hasSize(size) }
            }
            renamed != null
        }
        return renamed!!
    }

    private fun ListedEntry.hasSize(expected: Long?) = size == null || expected == null || size == expected

    private fun create(folder: Uri, mimeType: String, name: String): Uri =
        DocumentsContract.createDocument(resolver, folder, mimeType, name)
            ?: throw IOException("The storage provider could not create a file or folder")

    /** Empty for a folder that does not exist. */
    private suspend fun entriesIn(folder: String): MutableList<ListedEntry> {
        listings[folder]?.let { return it }
        val entries = listAgain(folder)
        // Left over from interrupted uploads. The unfinished data file may still be needed. A file that
        // cannot be deleted, perhaps because it is still in use, only holds up its own document.
        if (folder != ROOT) entries.filter(::isUnfinished).forEach {
            if (deleteLeftover(resolver, root, folder, it)) entries -= it
        }
        return entries
    }

    private suspend fun listAgain(folder: String): MutableList<ListedEntry> {
        val entries = uriOf(folder)?.let { resolver.listAllEntriesIn(it) }.orEmpty().toMutableList()
        listings[folder] = entries
        return entries
    }

    private suspend fun uriOf(folder: String): Uri? =
        if (folder == ROOT) root else entriesIn(ROOT).find { it.isDirectory && it.name == folder }?.uri

    /** Asks for [patienceMillis]. A failure of [isDone] ends the wait. */
    private suspend fun waitUntil(
        failure: () -> String,
        cause: () -> Throwable? = { null },
        isDone: suspend () -> Boolean
    ) {
        val start = System.nanoTime()
        var pause = 300L
        while (!isDone()) {
            if ((System.nanoTime() - start) / 1_000_000 >= patienceMillis) throw NotArrivedException(failure(), cause())
            delay(pause)
            pause = minOf(pause * 2, 3_000L)
        }
    }

    companion object {
        private const val ROOT = ""
        const val PATIENCE_MILLIS = 60_000L

        /** Ends the name of a file that is still being written. Only this app uses it. */
        const val UNFINISHED = ".docscanner-part"

        /** Unlike the type of a PDF, this one does not make providers add an extension. */
        private const val UNFINISHED_MIME_TYPE = "application/octet-stream"

        fun isUnfinished(entry: ListedEntry) = !entry.isDirectory && entry.name.endsWith(UNFINISHED)

        /** One for each unfinished file that was written or deleted since the app was started. */
        private val writing = ConcurrentHashMap<String, Mutex>()

        /** The names of the files that [withProbe] has in a location right now. */
        private val probes: MutableSet<String> = ConcurrentHashMap.newKeySet()

        private fun lockOf(root: Uri, path: String) = writing.getOrPut("$root/$path") { Mutex() }

        /**
         * Deletes [file], which is called [UNFINISHED] and lies in [folder] below [root], unless the app is
         * writing it right now. False if it is still there.
         */
        fun deleteLeftover(resolver: ContentResolver, root: Uri, folder: String, file: ListedEntry): Boolean {
            if (file.name in probes) return false
            val lock = lockOf(root, "$folder/${file.name}")
            if (!lock.tryLock()) return false
            return try {
                runCatching { DocumentsContract.deleteDocument(resolver, file.uri) }.getOrDefault(false)
            } finally {
                lock.unlock()
            }
        }

        /** In a folder, not made of the whole name, which may already be as long as the file system allows. */
        fun unfinishedPath(path: String): String =
            if (folderOf(path) == ROOT) path + UNFINISHED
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
