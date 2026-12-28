package com.quint.docscanner

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.data.ArchiveDocument
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** `scripts/backup_page.test.mjs` tries the same cases on the backup page, so that both searches follow one rule. */
@RunWith(AndroidJUnit4::class)
class SearchCasesTest {
    @Test
    fun theApp_findsWhatTheCasesSay() {
        val cases = JSONArray(javaClass.getResource("/search-cases.json")!!.readText())
        for (index in 0 until cases.length()) {
            val case = cases.getJSONObject(index)
            fun field(name: String) = if (case.has(name)) case.getString(name) else null
            val document = ArchiveDocument(
                name = case.getString("name"), uri = Uri.EMPTY, lastModified = 0,
                folderName = field("folder"), kind = field("kind"), sender = field("sender")
            )
            val found = filterAndSortDocuments(listOf(document), DocumentSearchFilter(case.getString("query")))
            assertEquals(case.getString("why"), case.getBoolean("found"), found.isNotEmpty())
        }
    }
}
