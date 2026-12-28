package com.quint.docscanner.viewer

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.quint.docscanner.data.copyWhole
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
        val (output, copy) = openNamelessFile()
        return output.use {
            try {
                resolver.copyWhole(document, resolver.entryAt(document).version, output)
                copy
            } catch (error: Throwable) {
                copy.close()
                throw error
            }
        }
    }

    /**
     * The same new file to write and to read. It is deleted already, and its content stays until the last
     * access to it is closed, even if that is because the app was killed. So no copy is ever left over. If
     * the app is killed right in here, an empty file is, which the next call uses and deletes.
     */
    private fun openNamelessFile(): Pair<OutputStream, ParcelFileDescriptor> = synchronized(FILE_LOCK) {
        directory.mkdirs()
        val file = File(directory, "document.pdf")
        try {
            val output = file.outputStream()
            try {
                output to ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            } catch (error: IOException) {
                output.close()
                throw error
            }
        } finally {
            file.delete()
        }
    }

    private companion object {
        val FILE_LOCK = Any()
    }
}
