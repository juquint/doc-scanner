package com.quint.docscanner.acceptance

import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.quint.docscanner.backup.BackupData
import com.quint.docscanner.backup.BackupPage
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.DocumentMetadataEntity
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.FolderMetadataEntity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch

/** The invented archive every acceptance check starts from. */
class SampleArchive(parent: File) {
    val directory = File(parent, "Sample archive").apply { mkdirs() }
    val uri: Uri = DocumentsContract.buildTreeDocumentUri(
        SampleArchiveProvider.AUTHORITY,
        SampleArchiveProvider.ROOT_ID
    )

    val storage = SampleStorage(directory)

    init {
        SampleArchiveProvider.start(SampleArchiveProvider.AUTHORITY, storage)
        runBlocking { FOLDERS.forEach { addFolder(it) } }
    }

    fun file(path: String) = File(directory, path)

    /** From now on the storage provider fails to list the content of [folder], or of the archive. */
    fun makeUnlistable(folder: String = SampleArchiveProvider.ROOT_ID) {
        storage.unlistable += folder
    }

    /** From now on the storage provider lists one document of [folder] and an error. */
    fun makeListedInPart(folder: String) {
        storage.listedInPart[folder] =
            Bundle().apply { putString(DocumentsContract.EXTRA_ERROR, "Connection lost") }
    }

    /** From now on the storage provider lists one entry of [folder] or the archive and is still loading. */
    fun makeStillLoading(folder: String = SampleArchiveProvider.ROOT_ID) {
        storage.listedInPart[folder] =
            Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
    }

    /** From now on the storage provider fails when asked about just the folder or document at [path]. */
    fun makeUnqueryable(path: String) {
        storage.unqueryable += path
    }

    /** From now on listing [folder] or the archive waits until [makeReadable], and fails after 30 seconds. */
    fun makeSlow(folder: String = SampleArchiveProvider.ROOT_ID) {
        storage.isListingWaiting = false
        storage.listingGate = CountDownLatch(1)
        storage.slowFolder = folder
    }

    /** Whether the app is waiting for the listing that [makeSlow] holds back. */
    fun isListingWaiting() = storage.isListingWaiting

    /** From now on a folder created with the name of an existing one becomes a second one with that name. */
    fun allowDuplicateNames() {
        storage.allowsDuplicateNames = true
    }

    /** The storage provider creates the next folder, but its answer gets lost. The archive cannot be listed either if [isGone]. */
    fun loseNextFolderAnswer(isGone: Boolean) {
        storage.lostFolderAnswers = 1
        if (isGone) storage.beforeCreatingFolder = { makeUnlistable() }
    }

    /** Deletes the second folder called [name], as the user can outside the app. */
    fun deleteDuplicate(name: String) {
        check(file(name + SampleArchiveProvider.DUPLICATE_SUFFIX).delete()) { "No second $name" }
    }

    /** From now on names that differ only in upper and lower case mean the same file, as on a phone. */
    fun makeCaseInsensitive() {
        storage.ignoresCase = true
    }

    /** From now on the storage provider reports success when only the case changes, but changes nothing. */
    fun pretendCaseChanges() {
        makeCaseInsensitive()
        storage.pretendsCaseChanges = true
    }

    /** From now on the storage provider reports a failure for each rename, after renaming the file. */
    fun failAfterRenaming() {
        storage.failsAfterRenaming = true
    }

    /** From now on a document keeps its URI when it is renamed. */
    fun keepUrisWhenRenaming() {
        storage.keepsIds = true
    }

    /** Renames the document at [path], as another app can. It keeps its URI. */
    fun renameOutsideTheApp(path: String, newName: String) {
        val renamed = File(file(path).parentFile, newName)
        check(file(path).renameTo(renamed)) { "Could not rename $path" }
        storage.keepId(path, renamed.relativeTo(directory).invariantSeparatorsPath)
    }

    /** The storage provider fails to list the content of [folder] once it was asked to rename [times] times. */
    fun makeUnlistableOnceRenaming(folder: String, times: Int = 1) {
        var asked = 0
        storage.beforeRenaming = { if (++asked == times) makeUnlistable(folder) }
    }

    /** The storage provider lists one document of [folder] and is still loading until it is asked to rename. */
    fun makeStillLoadingUntilRenaming(folder: String) {
        makeStillLoading(folder)
        storage.beforeRenaming = { storage.listedInPart -= folder }
    }

    /** Adds a document at [path], as another app can. */
    fun addDocument(path: String): File = file(path).apply { writeBytes(samplePdf(name)) }

    /** When the storage provider is asked to rename, someone else adds a document at [path]. */
    fun addDocumentOnceRenaming(path: String) {
        storage.beforeRenaming = { addDocument(path) }
    }

    /**
     * When the storage provider is asked to rename, someone else adds a document at [path], and from
     * then on the provider lists only that one in its folder and is still loading.
     */
    fun addDocumentAndListOnlyThatOnceRenaming(path: String) {
        storage.beforeRenaming = {
            storage.outdatedListings[path.substringBeforeLast('/')] = listOf(addDocument(path))
        }
    }

    /** From now on the storage provider lists [folder] as it is now and is still loading. */
    fun makeListingOutdated(folder: String) {
        storage.outdatedListings[folder] = file(folder).listFiles().orEmpty().toList()
    }

    /** From now on the storage provider fails to rename to a name that [isRefused], by default to any. */
    fun refuseRenaming(isRefused: (String) -> Boolean = { true }) {
        storage.refusesRenameTo = isRefused
    }

    /** Lets the listing through that [makeSlow] holds back. Other disturbances stay. */
    fun endSlowListing() {
        storage.slowFolder = null
        storage.isListingWaiting = false
        storage.listingGate.countDown()
    }

    /**
     * From now on the document at [path] can be neither renamed, moved nor deleted, as while a program on a
     * PC has it open. The storage provider reports its deletion as a success if it [pretendsDeleting].
     */
    fun openOnPc(path: String, pretendsDeleting: Boolean = true) {
        storage.undeletable += path
        storage.pretendsDeleting = pretendsDeleting
    }

    /**
     * The connection drops when the storage provider is asked to delete the document at [path]: just before
     * that, or if [deletes], just after. In the first case the document is as in [openOnPc] from now on.
     */
    fun loseConnectionOnceDeleting(path: String, deletes: Boolean) {
        if (!deletes) openOnPc(path)
        storage.beforeDeleting = { id -> if (id == path) makeUnlistable(path.substringBeforeLast('/')) }
    }

    /** Only the first access after a deletion fails, as when the connection drops for a moment. */
    fun loseConnectionBrieflyOnceDeleting() {
        // The deletion itself asks too, after this.
        storage.beforeDeleting = { failOnce(accessesBefore = 1) }
    }

    /** The same after a renaming. */
    fun loseConnectionBrieflyOnceRenaming() {
        storage.beforeRenaming = { failOnce(accessesBefore = 0) }
    }

    /** The same after a move. */
    fun loseConnectionBrieflyOnceMoving() {
        storage.beforeMoving = { failOnce(accessesBefore = 0) }
    }

    /** The storage provider fails to list the content of the [folders] once it was asked to move a document. */
    fun makeUnlistableOnceMoving(vararg folders: String) {
        storage.beforeMoving = { folders.forEach { makeUnlistable(it) } }
    }

    private fun failOnce(accessesBefore: Int) {
        var accesses = 0
        storage.fails = { accesses++ == accessesBefore }
    }

    /** Once its deletion is asked for, the document at [path] stays listed but cannot be opened any more. */
    fun markAsDeletedOnly(path: String) {
        openOnPc(path)
        storage.beforeDeleting = { id -> if (id == path) storage.unreadable += id }
    }

    fun makeReadable() {
        storage.unlistable.clear()
        storage.beforeRenaming = {}
        storage.beforeMoving = {}
        storage.beforeDeleting = {}
        storage.beforeCreatingFolder = {}
        storage.listedInPart.clear()
        storage.outdatedListings.clear()
        storage.unqueryable.clear()
        endSlowListing()
    }

    fun fileNames(folder: String): Set<String> = file(folder).list().orEmpty().toSet()

    private suspend fun addFolder(folder: SampleFolder) {
        file(folder.name).mkdir()
        val database = ArchiveDatabase.getInstance(ApplicationProvider.getApplicationContext())
        database.folderMetadataDao().upsert(
            FolderMetadataEntity(uri.toString(), folder.name, folder.color.name)
        )
        folder.documents.forEach { document ->
            val modified = document.modified.atTime(12, 0)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val path = "${folder.name}/${document.name}"
            file(path).apply {
                writeBytes(samplePdf(document.name))
                setLastModified(modified)
            }
            database.documentMetadataDao().insert(
                DocumentMetadataEntity(
                    archiveUri = uri.toString(),
                    documentUri =
                        DocumentsContract.buildDocumentUriUsingTree(uri, path).toString(),
                    name = document.name,
                    folderName = folder.name,
                    documentDateEpochDay = document.documentDate?.toEpochDay(),
                    createdAt = modified,
                    createdAtFromFile = true,
                    updatedAt = modified,
                    fileLastModifiedAt = modified
                )
            )
        }
    }

    private class SampleFolder(
        val name: String,
        val color: FolderColor,
        vararg val documents: SampleDocument
    )

    private class SampleDocument(
        val name: String,
        val modified: LocalDate,
        val documentDate: LocalDate? = null
    )

    private companion object {
        val FOLDERS = listOf(
            SampleFolder(
                "Insurance", FolderColor.BLUE,
                SampleDocument("Car policy.pdf", LocalDate.of(2026, 3, 14), LocalDate.of(2026, 3, 1)),
                SampleDocument("Home contents.pdf", LocalDate.of(2025, 11, 2))
            ),
            SampleFolder(
                "Medical", FolderColor.GREEN,
                SampleDocument("Vaccination record.pdf", LocalDate.of(2024, 6, 20), LocalDate.of(2024, 6, 18))
            ),
            SampleFolder(
                "Taxes", FolderColor.RED,
                SampleDocument("Tax return 2024.pdf", LocalDate.of(2025, 5, 30), LocalDate.of(2025, 5, 28)),
                SampleDocument(
                    "Assessment with a deliberately long name to check wrapping.pdf",
                    LocalDate.of(2025, 8, 9)
                )
            ),
            SampleFolder("Receipts", FolderColor.YELLOW)
        )
    }
}

/** An empty folder on a stand-in for the network drive that the archive is backed up to. */
class SampleBackupLocation(parent: File, name: String = "Backup of my phone", authority: String = AUTHORITY) {
    val directory = File(parent, name).apply { mkdirs() }
    val uri: Uri = DocumentsContract.buildTreeDocumentUri(authority, SampleArchiveProvider.ROOT_ID)
    val storage = SampleStorage(directory)

    init {
        SampleArchiveProvider.start(authority, storage)
    }

    fun file(path: String) = File(directory, path)

    /** Paths of all files, without the data file and the page. */
    fun files(): Set<String> = directory.walkTopDown().filter { it.isFile }
        .map { it.relativeTo(directory).invariantSeparatorsPath }
        .filter { it != BackupData.FILE_NAME && it != BackupPage.FILE_NAME }.toSet()

    fun data(): BackupData = BackupData.fromJson(file(BackupData.FILE_NAME).readText())

    /** What the page tells its script. */
    fun pageData(name: String = BackupPage.FILE_NAME): JSONObject = JSONObject(
        file(name).readText().substringAfter("<script type=\"application/json\" id=\"data\">").substringBefore("</script>")
    )

    private companion object {
        const val AUTHORITY = "com.quint.docscanner.samplebackup"
    }
}

/** A minimal one-page PDF that says [title]. */
fun samplePdf(title: String): ByteArray {
    val text = "BT /F1 18 Tf 40 100 Td (${title.filter { it.isLetterOrDigit() || it == ' ' }}) Tj ET"
    val objects = listOf(
        "<< /Type /Catalog /Pages 2 0 R >>",
        "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 200] /Contents 4 0 R " +
            "/Resources << /Font << /F1 5 0 R >> >> >>",
        "<< /Length ${text.length} >>\nstream\n$text\nendstream",
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"
    )
    val pdf = StringBuilder("%PDF-1.4\n")
    val offsets = objects.mapIndexed { index, body ->
        pdf.length.also { pdf.append("${index + 1} 0 obj\n$body\nendobj\n") }
    }
    val xref = pdf.length
    pdf.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
    offsets.forEach { pdf.append("%010d 00000 n \n".format(it)) }
    pdf.append("trailer << /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    return pdf.toString().toByteArray(Charsets.US_ASCII)
}
