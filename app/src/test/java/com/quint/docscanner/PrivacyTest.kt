package com.quint.docscanner

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.content.res.XmlResourceParser
import androidx.annotation.XmlRes
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

/** Scanned documents can be sensitive, so the app must not be able to send anything off the phone. */
@RunWith(AndroidJUnit4::class)
class PrivacyTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun theApp_hasNoInternetPermission() {
        val requested = app.packageManager
            .getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty().toList()

        assertFalse("A library brought INTERNET back", Manifest.permission.INTERNET in requested)
    }

    @Test
    fun cloudBackup_excludesEverything_butDeviceTransferDoesNot() {
        val rules = rules(R.xml.data_extraction_rules)

        assertEquals(ALL_DOMAINS, rules.filter { it.isIn("cloud-backup", "exclude") }.domains())
        assertEquals(emptyList<Rule>(), rules.filter { it.section != "cloud-backup" })
    }

    @Test
    @Config(sdk = [28])
    fun beforeAndroid12_onlyDeviceTransferIncludesData() {
        val rules = rules(R.xml.backup_rules)

        assertEquals(ALL_DOMAINS, rules.filter { it.tag == "include" }.domains())
        assertEquals(setOf("deviceToDeviceTransfer"), rules.map { it.requireFlags }.toSet())
    }

    @Test
    @Config(sdk = [26])
    fun beforeAndroid9_nothingIsBackedUp() {
        val rules = rules(R.xml.backup_rules)

        assertEquals(ALL_DOMAINS, rules.domains())
        assertEquals(setOf("exclude"), rules.map { it.tag }.toSet())
    }

    private data class Rule(
        val section: String,
        val tag: String,
        val domain: String?,
        val path: String?,
        val requireFlags: String?
    ) {
        fun isIn(section: String, tag: String) = this.section == section && this.tag == tag
    }

    private fun List<Rule>.domains() = filter { it.path == "." }.map { it.domain }.toSet()

    private fun rules(@XmlRes id: Int): List<Rule> = app.resources.getXml(id).use { xml ->
        buildList {
            var section = ""
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                if (xml.name == "include" || xml.name == "exclude") add(xml.rule(section))
                else section = xml.name
            }
        }
    }

    private fun XmlResourceParser.rule(section: String) = Rule(
        section,
        name,
        getAttributeValue(null, "domain"),
        getAttributeValue(null, "path"),
        getAttributeValue(null, "requireFlags")
    )

    private companion object {
        val ALL_DOMAINS = setOf(
            "root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref"
        )
    }
}
