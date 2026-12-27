package com.quint.docscanner.recognition

import com.quint.docscanner.TextLanguage

/** A kind of the fixed list. Both terms name it, and the German one is what the app stores. */
class Kind(val german: String, val english: String) {
    val terms: List<String> = listOf(german, english)

    fun termIn(language: TextLanguage): String = when (language) {
        TextLanguage.GERMAN -> german
        TextLanguage.ENGLISH -> english
    }

    companion object {
        /** The kind of the list that [term] names in either language, whatever its case. Null for a kind of the user's own. */
        fun of(term: String): Kind? = term.trim().let { trimmed ->
            RECOGNIZED_KINDS.firstOrNull { kind -> kind.terms.any { it.equals(trimmed, ignoreCase = true) } }
        }
    }
}

/** [kind], stored or entered, as the app shows it in [language]. A kind of the user's own is not translated. */
fun kindShownIn(language: TextLanguage, kind: String): String = Kind.of(kind)?.termIn(language) ?: kind

/** [kind] as the app stores it. Earlier versions also stored the English terms and any case. */
fun kindToStore(kind: String): String = Kind.of(kind)?.german ?: kind
