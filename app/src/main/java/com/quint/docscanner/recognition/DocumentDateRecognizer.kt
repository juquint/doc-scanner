package com.quint.docscanner.recognition

import android.net.Uri
import java.time.LocalDate

/** Reads the text of one scanned page. */
fun interface PageTextReader {
    suspend fun read(page: Uri): List<TextLine>
}

/** Recognises the document date from the pages of a scan. */
class DocumentDateRecognizer(
    private val reader: PageTextReader,
    private val today: () -> LocalDate = LocalDate::now
) {
    /**
     * Letters and invoices carry the date on the first page, contracts often next to the signature
     * on the last one. The pages between are skipped, so long scans stay fast.
     */
    suspend fun recognize(pages: List<Uri>): LocalDate? {
        val first = pages.firstOrNull() ?: return null
        return findDocumentDate(reader.read(first), today())
            ?: pages.drop(1).lastOrNull()?.let { findDocumentDate(reader.read(it), today()) }
    }
}
