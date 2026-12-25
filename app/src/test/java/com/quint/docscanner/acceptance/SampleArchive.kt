package com.quint.docscanner.acceptance

import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.DocumentMetadataEntity
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.FolderMetadataEntity
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric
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

    init {
        SampleArchiveProvider.directory = directory
        SampleArchiveProvider.allowsDuplicateNames = false
        makeReadable()
        SampleArchiveProvider.ignoresCase = false
        SampleArchiveProvider.pretendsCaseChanges = false
        SampleArchiveProvider.failsAfterRenaming = false
        SampleArchiveProvider.keepsIds = false
        SampleArchiveProvider.keptIds.clear()
        refuseRenaming { false }
        Robolectric.buildContentProvider(SampleArchiveProvider::class.java).create(
            ProviderInfo().apply {
                authority = SampleArchiveProvider.AUTHORITY
                exported = true
                grantUriPermissions = true
                readPermission = "android.permission.MANAGE_DOCUMENTS"
                writePermission = readPermission
            }
        )
        runBlocking { FOLDERS.forEach { addFolder(it) } }
    }

    fun file(path: String) = File(directory, path)

    /** From now on the storage provider fails to list the content of [folder], or of the archive. */
    fun makeUnlistable(folder: String = SampleArchiveProvider.ROOT_ID) {
        SampleArchiveProvider.unlistable += folder
    }

    /** From now on the storage provider lists one document of [folder] and an error. */
    fun makeListedInPart(folder: String) {
        SampleArchiveProvider.listedInPart[folder] =
            Bundle().apply { putString(DocumentsContract.EXTRA_ERROR, "Connection lost") }
    }

    /** From now on the storage provider lists one entry of [folder] or the archive and is still loading. */
    fun makeStillLoading(folder: String = SampleArchiveProvider.ROOT_ID) {
        SampleArchiveProvider.listedInPart[folder] =
            Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
    }

    /** From now on the storage provider fails when asked about just the folder or document at [path]. */
    fun makeUnqueryable(path: String) {
        SampleArchiveProvider.unqueryable += path
    }

    /** From now on listing [folder] or the archive waits until [makeReadable], and fails after 30 seconds. */
    fun makeSlow(folder: String = SampleArchiveProvider.ROOT_ID) {
        SampleArchiveProvider.isListingWaiting = false
        SampleArchiveProvider.listingGate = CountDownLatch(1)
        SampleArchiveProvider.slowFolder = folder
    }

    /** Whether the app is waiting for the listing that [makeSlow] holds back. */
    fun isListingWaiting() = SampleArchiveProvider.isListingWaiting

    /** From now on a folder created with the name of an existing one becomes a second one with that name. */
    fun allowDuplicateNames() {
        SampleArchiveProvider.allowsDuplicateNames = true
    }

    /** Deletes the second folder called [name], as the user can outside the app. */
    fun deleteDuplicate(name: String) {
        check(file(name + SampleArchiveProvider.DUPLICATE_SUFFIX).delete()) { "No second $name" }
    }

    /** From now on names that differ only in upper and lower case mean the same file, as on a phone. */
    fun makeCaseInsensitive() {
        SampleArchiveProvider.ignoresCase = true
    }

    /** From now on the storage provider reports success when only the case changes, but changes nothing. */
    fun pretendCaseChanges() {
        makeCaseInsensitive()
        SampleArchiveProvider.pretendsCaseChanges = true
    }

    /** From now on the storage provider reports a failure for each rename, after renaming the file. */
    fun failAfterRenaming() {
        SampleArchiveProvider.failsAfterRenaming = true
    }

    /** From now on a document keeps its URI when it is renamed. */
    fun keepUrisWhenRenaming() {
        SampleArchiveProvider.keepsIds = true
    }

    /** Renames the document at [path], as another app can. It keeps its URI. */
    fun renameOutsideTheApp(path: String, newName: String) {
        val renamed = File(file(path).parentFile, newName)
        check(file(path).renameTo(renamed)) { "Could not rename $path" }
        SampleArchiveProvider.keepId(path, renamed.relativeTo(directory).invariantSeparatorsPath)
    }

    /** The storage provider fails to list the content of [folder] once it was asked to rename [times] times. */
    fun makeUnlistableOnceRenaming(folder: String, times: Int = 1) {
        var asked = 0
        SampleArchiveProvider.beforeRenaming = { if (++asked == times) makeUnlistable(folder) }
    }

    /** The storage provider lists one document of [folder] and is still loading until it is asked to rename. */
    fun makeStillLoadingUntilRenaming(folder: String) {
        makeStillLoading(folder)
        SampleArchiveProvider.beforeRenaming = { SampleArchiveProvider.listedInPart -= folder }
    }

    /** Adds a document at [path], as another app can. */
    fun addDocument(path: String): File = file(path).apply { writeBytes(samplePdf(name)) }

    /** When the storage provider is asked to rename, someone else adds a document at [path]. */
    fun addDocumentOnceRenaming(path: String) {
        SampleArchiveProvider.beforeRenaming = { addDocument(path) }
    }

    /**
     * When the storage provider is asked to rename, someone else adds a document at [path], and from
     * then on the provider lists only that one in its folder and is still loading.
     */
    fun addDocumentAndListOnlyThatOnceRenaming(path: String) {
        SampleArchiveProvider.beforeRenaming = {
            SampleArchiveProvider.outdatedListings[path.substringBeforeLast('/')] = listOf(addDocument(path))
        }
    }

    /** From now on the storage provider lists [folder] as it is now and is still loading. */
    fun makeListingOutdated(folder: String) {
        SampleArchiveProvider.outdatedListings[folder] = file(folder).listFiles().orEmpty().toList()
    }

    /** From now on the storage provider fails to rename to a name that [isRefused], by default to any. */
    fun refuseRenaming(isRefused: (String) -> Boolean = { true }) {
        SampleArchiveProvider.refusesRenameTo = isRefused
    }

    /** Lets the listing through that [makeSlow] holds back. Other disturbances stay. */
    fun endSlowListing() {
        SampleArchiveProvider.slowFolder = null
        SampleArchiveProvider.isListingWaiting = false
        SampleArchiveProvider.listingGate.countDown()
    }

    fun makeReadable() {
        SampleArchiveProvider.unlistable.clear()
        SampleArchiveProvider.beforeRenaming = {}
        SampleArchiveProvider.listedInPart.clear()
        SampleArchiveProvider.outdatedListings.clear()
        SampleArchiveProvider.unqueryable.clear()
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
