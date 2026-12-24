package com.quint.docscanner.data

import com.quint.docscanner.R

object DocumentNamePolicy {
    fun normalizePdfName(requestedName: String): String {
        val trimmed = requestedName.trim()
        if (trimmed.isEmpty()) throw ArchiveException(R.string.cause_document_name_empty)
        if ('/' in trimmed || '\\' in trimmed) throw ArchiveException(R.string.cause_document_name_slash)
        return if (trimmed.endsWith(".pdf", ignoreCase = true)) trimmed else "$trimmed.pdf"
    }
}
