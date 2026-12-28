package com.quint.docscanner.viewer

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quint.docscanner.OpenDocument
import com.quint.docscanner.reading.UnreadablePdfException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** What the viewer has of the PDF. */
sealed interface PdfContent {
    data object Loading : PdfContent
    data class Shown(val pdf: OpenPdf) : PdfContent

    /** The PDF could not be fetched. It may work later. Each failure is another one, so that each is noticed. */
    class NotLoaded : PdfContent

    /** It is damaged or has a password. */
    data object Unreadable : PdfContent
}

/** Holds the PDF of the open document, also while the screen is recreated. */
class ViewerViewModel(private val loader: PdfLoader) : ViewModel() {
    private var shownId: String? = null
    private var content by mutableStateOf<PdfContent>(PdfContent.Loading)
    private var loading: Job? = null
    private var loadedFrom: Uri? = null

    /** What there is to show of [document]. Nothing yet while the one before is still here. */
    fun contentOf(document: OpenDocument?): PdfContent = content.takeIf { document?.id == shownId } ?: PdfContent.Loading

    /**
     * Loads [document] unless it is here already, and lets go of the one before. Tries again if loading has
     * failed and the document turns out to be somewhere else, after a rename for example.
     */
    fun show(document: OpenDocument?) {
        if (document?.id == shownId) {
            if (document != null && document.document.uri != loadedFrom) retry(document)
            return
        }
        letGo()
        shownId = document?.id
        if (document != null) load(document)
    }

    fun retry(document: OpenDocument) {
        if (document.id == shownId && content is PdfContent.NotLoaded) load(document)
    }

    private fun load(document: OpenDocument) {
        content = PdfContent.Loading
        loadedFrom = document.document.uri
        loading = viewModelScope.launch {
            val loaded = try {
                PdfContent.Shown(loader.load(document.document.uri, document.id))
            } catch (error: CancellationException) {
                throw error
            } catch (error: UnreadablePdfException) {
                Log.w(TAG, "A PDF cannot be shown: ${error.cause?.javaClass?.simpleName}")
                PdfContent.Unreadable
            } catch (error: Exception) {
                // Only the type, because a message can contain the name of the document.
                Log.w(TAG, "Could not load a PDF: ${error.javaClass.simpleName}")
                PdfContent.NotLoaded()
            }
            // If it was cancelled, it can still fail with another error, and another document is open by now.
            ensureActive()
            content = loaded
        }
    }

    private fun letGo() {
        loading?.cancel()
        (content as? PdfContent.Shown)?.pdf?.close()
        content = PdfContent.Loading
    }

    override fun onCleared() = letGo()

    class Factory(private val loader: PdfLoader) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(ViewerViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return ViewerViewModel(loader) as T
        }
    }

    private companion object {
        const val TAG = "ViewerViewModel"
    }
}
