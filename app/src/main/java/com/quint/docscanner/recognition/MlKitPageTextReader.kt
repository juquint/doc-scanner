package com.quint.docscanner.recognition

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Reads text on the device, with the model that ships with the app. */
class MlKitPageTextReader(private val context: Context) : PageTextReader {
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    override suspend fun read(page: Uri): List<TextLine> = withContext(Dispatchers.IO) {
        val image = InputImage.fromFilePath(context, page)
        val text = suspendCancellableCoroutine<Text> { continuation ->
            recognizer.process(image)
                .addOnSuccessListener(continuation::resume)
                .addOnFailureListener(continuation::resumeWithException)
        }
        text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            line.boundingBox?.let { TextLine(line.text, it.left, it.top, it.right, it.bottom) }
        }
    }
}
