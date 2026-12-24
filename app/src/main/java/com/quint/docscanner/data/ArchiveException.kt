package com.quint.docscanner.data

import androidx.annotation.StringRes
import com.quint.docscanner.UiText

/** A failure with a known cause, which the user gets to read in the app's language. */
class ArchiveException(val text: UiText, cause: Throwable? = null) : Exception(cause) {
    constructor(@StringRes textId: Int, vararg args: Any) : this(UiText(textId, *args))
}
