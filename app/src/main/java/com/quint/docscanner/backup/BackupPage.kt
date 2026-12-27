package com.quint.docscanner.backup

import android.content.Context
import com.quint.docscanner.TRANSLATED_TERMS
import com.quint.docscanner.TextLanguage
import com.quint.docscanner.recognition.kindShownIn
import com.quint.docscanner.recognition.kindToStore
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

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
    val version: String = hashOf(template + terms)

    /** [archiveName] is null if the storage provider does not name the archive. */
    fun showing(data: BackupData, archiveName: String?): String {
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
        private const val ASSET = "backup-page.html"

        /** Stands in the template where the data goes. */
        private const val DATA = "{{data}}"

        /** Begins every page, followed by the hash of its content, so that its start tells whose and which it is. */
        private const val MARK_START = "<!doctype html><!-- DocScanner backup page "
        private const val MARK = "$MARK_START{{hash}}"
        private const val HASH_LENGTH = 64
        const val MARK_LENGTH = MARK_START.length + HASH_LENGTH

        /** Whether a file that starts with [start] is a page of this app, of whatever version. */
        fun isMark(start: String) = start.startsWith(MARK_START)

        private fun hashOf(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).toHexString()
    }
}
