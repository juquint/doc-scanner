package com.quint.docscanner.viewer

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.quint.docscanner.data.entryAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Fetches PDFs from the archive to show them. */
class PdfLoader(context: Context, private val opener: PdfOpener) {
    private val resolver = context.contentResolver
    private val directory = File(context.cacheDir, "viewing")

    /**
     * Shows a copy, because the archive can be on a network drive. Fails with
     * [UnreadablePdfException][com.quint.docscanner.reading.UnreadablePdfException] if the PDF is the
     * reason, and with any other exception if it may work later.
     */
    suspend fun load(document: Uri, id: String): OpenPdf {
        // Out here, because a result gets lost if this is cancelled just when it is returned.
        var copy: ParcelFileDescriptor? = null
        var pdf: OpenPdf? = null
        try {
            withContext(Dispatchers.IO) {
                copy = copyOf(document)
                // To the end, or nobody would close what is just being opened.
                withContext(NonCancellable) {
                    val whole = copy!!
                    copy = null
                    pdf = opener.open(whole, id)
                }
            }
            currentCoroutineContext().ensureActive()
            return pdf!!
        } catch (error: Throwable) {
            copy?.close()
            pdf?.close()
            throw error
        }
    }

    private suspend fun copyOf(document: Uri): ParcelFileDescriptor {
        directory.mkdirs()
        val file = File.createTempFile("document", ".pdf", directory)
        val output = try {
            file.outputStream()
        } catch (error: IOException) {
            file.delete()
            throw error
        }
        return output.use {
            val copy = try {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            } finally {
                // Its content stays until the last access to it is closed, even if that is because the app
                // was killed. So no copy is ever left over.
                file.delete()
            }
            try {
                copyWhole(document, output)
                copy
            } catch (error: Throwable) {
                copy.close()
                throw error
            }
        }
    }

    private suspend fun copyWhole(document: Uri, output: OutputStream) {
        val size = resolver.entryAt(document).version.size
        val input = resolver.openInputStream(document) ?: throw IOException("The storage provider returned no content")
        var copied = 0L
        input.use {
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                copied += count
            }
        }
        // A lost connection can look like the end of the file, and the PDF then like a damaged one.
        if (size != null && size != copied) throw IOException("The PDF did not arrive completely")
    }
}
