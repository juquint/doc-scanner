package com.quint.docscanner

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

@RunWith(AndroidJUnit4::class)
class LanguageTest {
    @Test
    fun `the first phone language that is German or English is used`() {
        assertEquals("Dokumente", documentsTab("de-DE"))
        assertEquals("Documents", documentsTab("en-GB"))
        assertEquals("Dokumente", documentsTab("fr-FR,de-DE"))
        assertEquals("Documents", documentsTab("en-US,de-DE"))
        assertEquals("Dokumente", documentsTab("fr-FR,de-AT,en-US"))
        assertEquals("Documents", documentsTab("fr-FR,en-GB,de-DE"))
    }

    @Test
    fun `without German or English the app is in English`() {
        assertEquals("Documents", documentsTab("fr-FR"))
        assertEquals("Documents", documentsTab("fr-FR,ja-JP"))
    }

    private fun documentsTab(phoneLanguages: String) =
        contextFor(phoneLanguages).getString(R.string.documents)
}

fun contextFor(phoneLanguages: String): Context {
    val configuration = Configuration().apply {
        setLocales(LocaleList.forLanguageTags(phoneLanguages))
    }
    return RuntimeEnvironment.getApplication().createConfigurationContext(configuration)
}
