package com.quint.docscanner.reading

import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.quint.docscanner.recognition.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Lets Android draw each page and reads it on the device, with the model that ships with the app. */
class MlKitPdfTextReader(private val drawer: PdfPageDrawer = AndroidPdfPageDrawer()) : PdfTextReader {
    override suspend fun open(pdf: File): PdfPages = RenderedPages(drawer.open(pdf))

    private class RenderedPages(private val pdf: DrawablePdf) : PdfPages {
        override val count: Int = pdf.count

        override suspend fun read(number: Int): String = withContext(Dispatchers.IO) {
            val image = pdf.draw(number)
            recognizer.process(InputImage.fromBitmap(image, 0))
                // Not after waiting: the recognition goes on when this is cancelled, and needs the image.
                .addOnCompleteListener { image.recycle() }
                .await()
                .text
        }

        override fun close() = pdf.close()
    }

    private companion object {
        /** One for all runs, because loading the model takes time and memory. */
        val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    }
}
