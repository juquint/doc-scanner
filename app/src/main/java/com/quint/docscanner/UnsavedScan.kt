package com.quint.docscanner

import android.net.Uri
import android.os.Bundle
import java.time.LocalDateTime

/**
 * What Android keeps of a pending scan or import, or of a lost one the user does not know about yet, when it ends
 * the app in the background. The dialog keeps what was typed.
 */
class UnsavedScan(
    val uri: Uri,
    val pages: List<Uri>,
    val scannedAt: LocalDateTime,
    /** The archive that the folder called [folderName] was chosen in. */
    val rootUri: Uri?,
    val folderName: String?,
    /** What the file was called before it was imported, or null for a scan. */
    val importedName: String? = null
) {
    fun toBundle() = Bundle().apply {
        putString(URI, uri.toString())
        putStringArrayList(PAGES, ArrayList(pages.map(Uri::toString)))
        putString(SCANNED_AT, scannedAt.toString())
        putString(ROOT, rootUri?.toString())
        putString(FOLDER, folderName)
        putString(IMPORTED_NAME, importedName)
    }

    companion object {
        /** Null if no scan was kept. */
        fun from(bundle: Bundle): UnsavedScan? {
            return UnsavedScan(
                uri = Uri.parse(bundle.getString(URI) ?: return null),
                pages = bundle.getStringArrayList(PAGES).orEmpty().map(Uri::parse),
                scannedAt = LocalDateTime.parse(bundle.getString(SCANNED_AT) ?: return null),
                rootUri = bundle.getString(ROOT)?.let(Uri::parse),
                folderName = bundle.getString(FOLDER),
                importedName = bundle.getString(IMPORTED_NAME)
            )
        }

        private const val URI = "uri"
        private const val PAGES = "pages"
        private const val SCANNED_AT = "scanned_at"
        private const val ROOT = "root"
        private const val FOLDER = "folder"
        private const val IMPORTED_NAME = "imported_name"
    }
}
