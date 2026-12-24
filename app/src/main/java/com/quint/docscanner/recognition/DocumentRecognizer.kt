package com.quint.docscanner.recognition

import android.net.Uri
import java.time.LocalDate

/** Reads the text of one scanned page. */
fun interface PageTextReader {
    suspend fun read(page: Uri): List<TextLine>
}

/** What a scan says about itself. Null stands for parts that are not recognised. */
data class RecognizedDocument(
    val date: LocalDate? = null,
    val kind: String? = null,
    val sender: String? = null
)

/** Recognises document date, kind and sender from the pages of a scan. The text is not kept. */
class DocumentRecognizer(
    private val reader: PageTextReader,
    private val today: () -> LocalDate = LocalDate::now
) {
    /**
     * Letters and invoices carry the date on the first page, contracts often next to the signature
     * on the last one. The pages between are skipped, so long scans stay fast. Kind and sender come
     * from the first page only, because small print on the last one leads to wrong matches.
     */
    suspend fun recognize(pages: List<Uri>): RecognizedDocument {
        val first = reader.read(pages.firstOrNull() ?: return RecognizedDocument())
        return RecognizedDocument(
            date = findDocumentDate(first, today())
                ?: pages.drop(1).lastOrNull()?.let { findDocumentDate(reader.read(it), today()) },
            kind = findKind(first),
            sender = findSender(first)
        )
    }
}
