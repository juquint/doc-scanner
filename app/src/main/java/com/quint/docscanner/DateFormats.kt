package com.quint.docscanner

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** How dates are shown in the language of the texts. File names do not use this. */
class DateFormats(resources: Resources) {
    /**
     * The texts' own language, not the phone's: with a phone set to French the texts are English. The
     * region comes from the phone's languages if one of them fits, as it decides on which day a week starts.
     */
    val locale: Locale = Locale.forLanguageTag(resources.getString(R.string.language_tag)).let { language ->
        val phoneLocales = resources.configuration.locales
        // A language chosen for the app comes first there, but without a region.
        (0 until phoneLocales.size()).map(phoneLocales::get)
            .firstOrNull { it.language == language.language && it.country.isNotEmpty() }
            ?: language
    }
    private val date = DateTimeFormatter.ofPattern(resources.getString(R.string.date_pattern), locale)
    private val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
    private val monthAndYear = DateTimeFormatter.ofPattern("MMM yyyy", locale)
    private val month = DateTimeFormatter.ofPattern("LLL", locale)

    fun format(date: LocalDate): String = this.date.format(date)

    fun format(timestamp: Long): String =
        format(Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate())

    fun formatWithTime(timestamp: Long): String =
        "${format(timestamp)}, ${time.format(Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()))}"

    fun format(month: YearMonth): String = monthAndYear.format(month)

    fun format(month: Month): String = this.month.format(month)
}

@Composable
fun dateFormats(): DateFormats {
    val resources = LocalResources.current
    return remember(resources, resources.configuration.locales) { DateFormats(resources) }
}
