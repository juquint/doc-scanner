package com.quint.docscanner

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources

/**
 * A text of the app that is looked up only when it is shown, so that it follows a change of language.
 * [args] fill its placeholders and can be further [UiText]s.
 */
class UiText(@param:StringRes private val id: Int, private vararg val args: Any) {
    fun resolve(resources: Resources): String = resources.getString(
        id,
        *args.map { if (it is UiText) it.resolve(resources) else it }.toTypedArray()
    )

    @Composable
    fun resolve(): String = resolve(LocalResources.current)
}

/** What failed and why. [cause] is a [UiText], or a technical text that stays untranslated. */
fun failureText(@StringRes whatFailed: Int, cause: Any): UiText =
    UiText(R.string.error_with_cause, UiText(whatFailed), cause)
