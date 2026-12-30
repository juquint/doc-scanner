package com.quint.docscanner

import com.quint.docscanner.data.ImportedCopy

/**
 * The PDFs that the user imports one after the other, and how far they have come. It ends once none is left. A
 * scan in front of it does not belong to it, and leaves it as it is.
 */
data class ImportRow(
    /** The one the user is to save now. Null while a scan is pending instead, and between two of them. */
    val current: ImportedCopy? = null,
    /** Those that come after it, each as soon as nothing else is open. */
    val waiting: List<ImportedCopy> = emptyList(),
    val saved: Int = 0,
    /** How many were left out, also by cancelling all. */
    val skipped: Int = 0,
    /** The name of the folder that the previous one was saved to, or null if none was yet in this archive. */
    val folder: String? = null
) {
    /** The copies that are neither saved nor left out. */
    val left: List<ImportedCopy> get() = listOfNotNull(current) + waiting

    /** Which of the [total] the [current] one is, beginning with 1. */
    val position: Int get() = saved + skipped + 1
    val total: Int get() = saved + skipped + left.size

    /** Otherwise it is a single import, which the user need not see as one of several. */
    val hasSeveral: Boolean get() = total > 1

    fun beginning(copy: ImportedCopy) = copy(current = copy, waiting = waiting - copy)

    /** Puts the [current] one back, so that it is the next one again. */
    fun postponed() = copy(current = null, waiting = left)

    fun without(copies: List<ImportedCopy>) =
        copy(current = current.takeUnless { it in copies }, waiting = waiting - copies.toSet())

    /** What to say once none is [left], or null if it was a single import. */
    fun summary(): UiText? = when {
        !hasSeveral -> null
        skipped == 0 -> UiText(R.string.imports_saved, saved.toString())
        else -> UiText(R.string.imports_saved_and_skipped, saved.toString(), skipped.toString())
    }
}
