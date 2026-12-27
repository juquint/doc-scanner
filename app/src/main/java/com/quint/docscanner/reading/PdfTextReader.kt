package com.quint.docscanner.reading

import java.io.Closeable
import java.io.File

/** Turns a PDF into the text of its pages. The real one needs a device. */
fun interface PdfTextReader {
    /**
     * [pdf] is a copy on the phone, so a lost connection to the archive never shows here. Fails with
     * [UnreadablePdfException] if the PDF itself is the reason, and with any other exception if it may
     * work later.
     */
    suspend fun open(pdf: File): PdfPages
}

interface PdfPages : Closeable {
    val count: Int

    /**
     * The text of the page with this [number], counted from 1: line by line, and empty if there is
     * none. Fails like [PdfTextReader.open].
     */
    suspend fun read(number: Int): String
}

/** The PDF is damaged or has a password. Trying again does not help until the file changes. */
class UnreadablePdfException(cause: Throwable? = null) : Exception(cause)
