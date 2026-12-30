package com.quint.docscanner.acceptance

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException

/** Files of another app, such as the downloads, that the system's file picker offers. */
class SampleFiles(private val directory: File) {
    init {
        provided = this
        Robolectric.buildContentProvider(Provider::class.java)
            .create(ProviderInfo().apply { authority = AUTHORITY; exported = true })
    }

    private class Entry(val name: String?, val file: File, val size: Long?)

    private val entries = mutableListOf<Entry>()

    /** Called whenever a file is opened. */
    @Volatile
    var onRead: () -> Unit = {}

    /**
     * Returns the address of a file with this [content], which claims to have this [name] and [size]. Null means
     * that the other app does not say so.
     */
    fun put(name: String?, content: ByteArray, size: Long? = content.size.toLong()): Uri {
        val file = File(directory, "file-${entries.size}").apply { writeBytes(content) }
        entries += Entry(name, file, size)
        return Uri.parse("content://$AUTHORITY/${entries.size - 1}")
    }

    fun content(uri: Uri): ByteArray = entry(uri).file.readBytes()

    /** Takes the file away while the other app still knows its name. */
    fun lose(uri: Uri) {
        entry(uri).file.delete()
    }

    private fun entry(uri: Uri) = entries[uri.lastPathSegment!!.toInt()]

    class Provider : ContentProvider() {
        override fun onCreate() = true

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?
        ): Cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            provided.entry(uri).let { addRow(arrayOf<Any?>(it.name, it.size)) }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (mode != "r") throw FileNotFoundException("Only for reading")
            provided.onRead()
            return ParcelFileDescriptor.open(provided.entry(uri).file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun getType(uri: Uri) = "application/pdf"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    private companion object {
        const val AUTHORITY = "com.quint.docscanner.samplefiles"
        lateinit var provided: SampleFiles
    }
}
