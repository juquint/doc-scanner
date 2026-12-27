package com.quint.docscanner.reading

import android.net.Uri
import com.quint.docscanner.DocumentSearchFilter
import com.quint.docscanner.DocumentText
import com.quint.docscanner.SearchableText
import com.quint.docscanner.TextMatch
import com.quint.docscanner.TextPage
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.DocumentTextDao
import com.quint.docscanner.data.StoredPage
import com.quint.docscanner.findInTexts
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun interface TextSearch {
    /**
     * Those of [documents], all from the archive at [rootUri], that [filter] finds only with their
     * text, and where. Emits again when that changes because the app has read more.
     */
    fun find(rootUri: Uri, documents: List<ArchiveDocument>, filter: DocumentSearchFilter): Flow<List<TextMatch>>
}

/** Keeps the pages in memory, prepared for comparing, because the user searches again with every letter. */
class RoomTextSearch(
    private val texts: DocumentTextDao,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) : TextSearch {
    private class Page(val documentId: Long, val page: TextPage)

    /** By the id of the stored page, which never stands for another text. */
    private val pages = HashMap<Long, Page>()
    private val access = Mutex()

    override fun find(
        rootUri: Uri,
        documents: List<ArchiveDocument>,
        filter: DocumentSearchFilter
    ): Flow<List<TextMatch>> = texts.observePages(rootUri.toString())
        .conflate()
        .distinctUntilChanged()
        .map { stored -> findInTexts(documents, filter, textsOf(stored)) }
        .distinctUntilChanged()
        .flowOn(dispatcher)

    private suspend fun textsOf(stored: List<StoredPage>): Map<Long, DocumentText> = access.withLock {
        pages.keys.retainAll(stored.mapTo(HashSet()) { it.id })
        stored.map { it.id }.filter { it !in pages }.chunked(PAGES_AT_ONCE).forEach { ids ->
            // What is prepared so far stays if the user types on.
            currentCoroutineContext().ensureActive()
            texts.pages(ids).forEach { pages[it.id] = Page(it.documentId, TextPage(it.number, SearchableText(it.text))) }
        }
        pages.values.sortedBy { it.page.number }.groupBy({ it.documentId }, { it.page }).mapValues { DocumentText(it.value) }
    }

    private companion object {
        const val PAGES_AT_ONCE = 100
    }
}
