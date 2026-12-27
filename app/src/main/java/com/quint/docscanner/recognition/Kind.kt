package com.quint.docscanner.recognition

import com.quint.docscanner.SPACES
import com.quint.docscanner.TextLanguage
import com.quint.docscanner.withWholeUmlauts

/** A kind of the fixed list. Both terms name it, and the German one is what the app stores. */
class Kind(val german: String, val english: String) {
    val terms: List<String> = listOf(german, english)

    fun termIn(language: TextLanguage): String = when (language) {
        TextLanguage.GERMAN -> german
        TextLanguage.ENGLISH -> english
    }

    companion object {
        /**
         * The kind of the list that [term] names in either language. Case does not matter, nor do special
         * spaces and umlauts in two parts, as in pasted text. Null for a kind of the user's own.
         */
        fun of(term: String): Kind? {
            val plain = term.withWholeUmlauts().replace(SPACES, " ").trim()
            return RECOGNIZED_KINDS.firstOrNull { kind -> kind.terms.any { it.equals(plain, ignoreCase = true) } }
        }

        /** Everything that names the same as [kind], which can be one of the user's own. */
        fun termsFor(kind: String): List<String> = of(kind)?.terms ?: listOf(kind)
    }
}

/** [kind], stored or entered, as the app shows it in [language]. A kind of the user's own is not translated. */
fun kindShownIn(language: TextLanguage, kind: String): String = Kind.of(kind)?.termIn(language) ?: kind

/** [kind] as the app stores it. Earlier versions also stored the English terms and any case. */
fun kindToStore(kind: String): String = Kind.of(kind)?.german ?: kind
