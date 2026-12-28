package com.quint.docscanner.backup

import android.content.Context
import com.quint.docscanner.TRANSLATED_TERMS
import com.quint.docscanner.TextLanguage
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.recognition.kindShownIn
import com.quint.docscanner.recognition.kindToStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate

/**
 * The page that shows a backup in the browser of a PC. It lies next to the PDFs and is opened from there
 * as a file. A browser lets such a page read no other file, so it contains the data itself.
 *
 * The page itself is `assets/backup-page.html`.
 */
internal class BackupPage(context: Context) {
    private val template = context.assets.open(ASSET).use { it.readBytes().decodeToString() }
    private val terms = JSONArray(TRANSLATED_TERMS.map { (german, english) -> JSONArray(listOf(german, english)) })

    /** Differs if this version of the app would make another page of the same data. */
    val version: String = hashOf(showing(EXAMPLE, "Archive"))

    fun showing(data: BackupData, archiveName: String): String {
        val content = JSONObject()
            .put("archive", archiveName)
            .put("savedAt", data.savedAt?.toString())
            .put("folders", JSONArray(data.folders.map { JSONObject().put("name", it.name).put("color", it.color.name) }))
            .put("documents", JSONArray(data.documents.map { it.forPage() }))
            .put("terms", terms)
            .toString()
            // Otherwise a name could end the script element that contains it.
            .replace("<", "\\u003c")
        val page = template.replace(DATA, content)
        return page.replaceFirst(MARK, MARK_START + hashOf(page))
    }

    private fun BackupDocument.forPage() = JSONObject()
        .put("folder", folder)
        .put("name", name)
        .put("path", path)
        .put("documentDate", documentDate?.toString())
        .put("kind", kind?.let(::kindToStore))
        .put("englishKind", kind?.let { kindShownIn(TextLanguage.ENGLISH, it) })
        .put("sender", sender)
        .put("addedAt", addedAt)
        .put("updatedAt", updatedAt)
        .put("fileModifiedAt", fileModifiedAt)

    companion object {
        const val FILE_NAME = "DocScanner.html"

        /** [FILE_NAME], also with the number it gets if the user has a file of that name. */
        val FILE_NAMES = Regex("""DocScanner( \(\d+\))?\.html""", RegexOption.IGNORE_CASE)
        private const val ASSET = "backup-page.html"

        /** Stands in the template where the data goes. */
        private const val DATA = "{{data}}"

        /** Begins every page, followed by the hash of its content, so that its start tells whose and which it is. */
        private const val MARK_START = "<!doctype html><!-- DocScanner backup page "
        private const val MARK = "$MARK_START{{hash}}"
        private const val HASH_LENGTH = 64
        private const val MARK_LENGTH = MARK_START.length + HASH_LENGTH

        /** The mark of the page that [input] contains, or null if it is no page of this app. */
        fun markIn(input: InputStream): String? =
            input.readNBytes(MARK_LENGTH).decodeToString().takeIf { it.startsWith(MARK_START) }

        fun markOf(page: String): String = page.take(MARK_LENGTH)

        /** Has every detail, so that a change in how one is shown changes [version]. */
        private val EXAMPLE = BackupData(
            backupId = "",
            folders = listOf(BackupFolder("Folder", FolderColor.BLUE)),
            documents = listOf(
                BackupDocument(
                    id = 1, folder = "Folder", name = "Name.pdf", path = "Folder/Name (2).pdf", size = 1,
                    documentDate = LocalDate.ofEpochDay(0), kind = "Invoice", sender = "Sender",
                    addedAt = 1, updatedAt = 2, fileModifiedAt = 3
                )
            )
        ).apply { savedAt = Instant.EPOCH }

        private fun hashOf(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).toHexString()
    }
}
