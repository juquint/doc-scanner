package com.quint.docscanner.data

import com.quint.docscanner.R

object DocumentNamePolicy {
    const val EXTENSION = ".pdf"

    /** The file name for a document that the user wants to call [requestedName], which must not be empty. */
    fun normalizePdfName(requestedName: String): String {
        val fileName = withExtension(requestedName)
        if (fileName.dropLast(EXTENSION.length).isBlank()) throw ArchiveException(R.string.cause_document_name_empty)
        if ('/' in fileName || '\\' in fileName) throw ArchiveException(R.string.cause_document_name_slash)
        return fileName
    }

    /**
     * [name] without the characters that a network drive refuses. They leave no trace at its end, whether
     * or not it has its extension.
     */
    fun cleanScanName(name: String): String {
        val cleaned = name.withoutForbiddenCharacters()
        if (!cleaned.endsWith(EXTENSION, ignoreCase = true)) return cleaned
        return cleaned.dropLast(EXTENSION.length).withoutForbiddenCharacters() + cleaned.takeLast(EXTENSION.length)
    }

    /** [name] as a file name, even if nothing but the extension is left of it. */
    fun withExtension(name: String): String {
        val trimmed = name.trim()
        return if (trimmed.endsWith(EXTENSION, ignoreCase = true)) trimmed else trimmed + EXTENSION
    }
}
