package com.quint.docscanner.data

import androidx.annotation.StringRes
import com.quint.docscanner.R
import com.quint.docscanner.UiText

/** A failure with a known cause, which the user gets to read in the app's language. */
open class ArchiveException(val text: UiText, cause: Throwable? = null) : Exception(cause) {
    constructor(@StringRes textId: Int, vararg args: Any) : this(UiText(textId, *args))
}

/** A folder is called like the one to be created, as [existingName], maybe in upper or lower case. */
class FolderExistsException(val existingName: String) : ArchiveException(R.string.cause_folder_exists, existingName)

/** The storage has not confirmed that the folder was created. Hand the [attempt] over when trying again. */
class FolderUnconfirmedException(@StringRes textId: Int, val attempt: FolderAttempt) : ArchiveException(textId)

/** An attempt to create a folder called [name] in an archive that held [namesBefore]. */
class FolderAttempt(val name: String, private val namesBefore: Set<String>) {
    /** Whether the folder called [other] comes from this attempt. The storage may have replaced special characters. */
    fun hasCreated(other: String): Boolean = other !in namesBefore && other.length == name.length &&
        name.indices.all { name[it] == other[it] || !name[it].isLetterOrDigit() }
}

/** The operation failed, but what the archive holds has changed or may have, so it has to be loaded again. */
open class DocumentChangedException(text: UiText) : ArchiveException(text)

/** It is not certain whether the operation has failed. The archive may show it once it is loaded again. */
class ChangeUnconfirmedException(text: UiText) : DocumentChangedException(text)
