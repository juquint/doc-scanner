package com.quint.docscanner.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageImageSizeTest {
    @Test
    fun aPageOfUsualSize_isDrawnWith200DotsPerInch() {
        assertEquals(ImageSize(1653, 2339), imageSize(595, 842))
    }

    @Test
    fun aPageOfAnySize_staysWithinTheLimit() {
        val sides = listOf(0, 1, 32, 595, 14_400, 1_000_000, Int.MAX_VALUE)
        sides.forEach { width ->
            sides.forEach { height ->
                val size = imageSize(width, height)
                assertTrue("$width x $height", size.width >= MIN_SIDE && size.height >= MIN_SIDE)
                // Rounding both sides up can add a little.
                assertTrue("$width x $height", size.width.toLong() * size.height <= MAX_PIXELS * 1.01)
            }
        }
    }
}
