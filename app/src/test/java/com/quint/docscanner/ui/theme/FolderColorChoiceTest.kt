package com.quint.docscanner.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.ColorTheme
import com.quint.docscanner.FolderColorChoice
import com.quint.docscanner.data.FolderColor
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class FolderColorChoiceTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theChosenColour_canBeMadeOut() = assertMarked()

    @Test
    @Config(qualifiers = "+night")
    fun theChosenColour_canBeMadeOutInTheDark() = assertMarked()

    /** What is drawn from the edge of the circle inwards has to change clearly twice: ring, gap, colour. */
    private fun assertMarked() {
        var theme by mutableStateOf(ColorTheme.PAPER)
        var color by mutableStateOf(FolderColor.BLUE)
        compose.setContent {
            DocScannerTheme(theme) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    FolderColorChoice(selected = color, onSelect = {})
                }
            }
        }
        for (shownTheme in ColorTheme.entries) for (shownColor in FolderColor.entries) {
            theme = shownTheme
            color = shownColor
            compose.waitForIdle()
            val pixels = compose.onNode(isSelected()).captureToImage().toPixelMap()
            val inwards = (0 until pixels.width / 2).map { pixels[it, pixels.height / 2] }
            var clearChanges = 0
            var last = inwards[pixels.width / 48]
            for (pixel in inwards.drop(pixels.width / 48)) {
                if (contrast(last, pixel) >= 3f) {
                    clearChanges++
                    last = pixel
                }
            }
            assertTrue("$shownTheme, $shownColor: $clearChanges", clearChanges >= 2)
        }
    }

    private fun contrast(one: Color, other: Color): Float {
        val (darker, lighter) = listOf(one.luminance(), other.luminance()).sorted()
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}
