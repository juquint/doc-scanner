package com.quint.docscanner.viewer

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.util.Size
import android.view.Display
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.graphics.createBitmap
import androidx.pdf.PdfDocument
import androidx.pdf.view.PdfView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.TestActivity
import com.quint.docscanner.ui.theme.DocScannerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.RETURNS_DEFAULTS
import org.mockito.Mockito.mock

/** Google's viewer itself, with a document that draws nothing: that needs a device. */
@RunWith(AndroidJUnit4::class)
class ViewedPdfTest {
    @get:Rule
    val compose = createAndroidComposeRule<TestActivity>()

    @Test
    fun thePagesBeginWhereTheyShould_andKeepTheirPlace() {
        val document = document(pages = 9)
        val screen = StateRestorationTester(compose)
        screen.setContent {
            Viewer(document, firstPage = 5)
        }
        waitUntilVisible(4)

        compose.runOnUiThread { viewer()!!.scrollToPage(7) }
        waitUntilVisible(7)
        screen.emulateSavedInstanceStateRestore()
        waitUntilVisible(7)
        assertEquals(9, viewer()!!.pdfDocument!!.pageCount)
    }

    @Test
    fun aPageThatIsGone_leadsToTheLastOne() {
        val document = document(pages = 3)
        compose.setContent { Viewer(document, firstPage = 8) }

        waitUntilVisible(2)
    }

    @Composable
    private fun Viewer(document: PdfDocument, firstPage: Int) {
        val activity = LocalContext.current
        // Robolectric gives the activity no display.
        val context = remember {
            object : ContextWrapper(activity) {
                @Suppress("DEPRECATION")
                override fun getDisplay(): Display = compose.activity.windowManager.defaultDisplay
            }
        }
        CompositionLocalProvider(LocalContext provides context) {
            DocScannerTheme { ViewedPdf(document).Pages(firstPage, Modifier.fillMaxSize()) }
        }
    }

    /** [page] counts from 0, as in the viewer. */
    private fun waitUntilVisible(page: Int) = compose.waitUntil(10_000) {
        compose.waitForIdle()
        compose.runOnUiThread<Boolean> {
            // Nothing draws the window here, and the viewer counts as loaded once it has drawn a page.
            compose.activity.window.decorView.run { draw(Canvas(createBitmap(width, height))) }
            viewer()?.let { page in it.firstVisiblePage until it.firstVisiblePage + it.visiblePagesCount } == true
        }
    }

    private fun viewer(): PdfView? = compose.activity.window.decorView.find()

    private fun View.find(): PdfView? = this as? PdfView
        ?: (this as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { group.getChildAt(it).find() } }

    private fun document(pages: Int): PdfDocument = mock(PdfDocument::class.java) { call ->
        when (call.method.name) {
            "getUri" -> Uri.parse("pdf:test")
            "getPageCount" -> pages
            "getPageInfo" -> PdfDocument.PageInfo(call.getArgument(0), 842, 595, emptyList())
            "getPageLinks" -> PdfDocument.PdfPageLinks(emptyList(), emptyList())
            "getPageBitmapSource" -> page(call.getArgument(0))
            else -> RETURNS_DEFAULTS.answer(call)
        }
    }

    private fun page(number: Int) = object : PdfDocument.BitmapSource {
        override val pageNumber = number
        override suspend fun getBitmap(scaledPageSizePx: Size, tileRegion: android.graphics.Rect?): Bitmap =
            Bitmap.createBitmap(
                tileRegion?.width() ?: scaledPageSizePx.width,
                tileRegion?.height() ?: scaledPageSizePx.height,
                Bitmap.Config.ARGB_8888
            ).apply { eraseColor(Color.WHITE) }
        override fun close() = Unit
    }
}
