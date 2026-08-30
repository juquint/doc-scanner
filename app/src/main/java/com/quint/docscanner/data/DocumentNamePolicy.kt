package com.quint.docscanner.data

object DocumentNamePolicy {
    fun normalizePdfName(requestedName: String): String {
        val trimmed = requestedName.trim()
        require(trimmed.isNotEmpty()) { "Document name cannot be empty" }
        require('/' !in trimmed && '\\' !in trimmed) { "Document name cannot contain / or \\" }
        return if (trimmed.endsWith(".pdf", ignoreCase = true)) trimmed else "$trimmed.pdf"
    }
}
