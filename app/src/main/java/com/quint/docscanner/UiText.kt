package com.quint.docscanner

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveException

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

/**
 * What failed and why. Known causes are in the app's language, the technical text of any other [error]
 * stays untranslated. Without such a text, the cause is [fallback] or the kind of error.
 */
fun failureText(
    @StringRes whatFailed: Int,
    error: Exception,
    @StringRes fallback: Int? = null
): UiText = UiText(R.string.error_with_cause, UiText(whatFailed), causeOf(error, fallback))

/** The same for one of several documents. With its folder, because another one can have the same name. */
fun failureText(document: ArchiveDocument, error: Exception): UiText =
    UiText(R.string.error_with_cause, "${document.name} (${document.folderName})", causeOf(error))

private fun causeOf(error: Exception, @StringRes fallback: Int? = null): Any =
    (error as? ArchiveException)?.text
        ?: error.message?.takeIf(String::isNotBlank)
        ?: fallback?.let { UiText(it) }
        ?: error.javaClass.simpleName
