package com.quint.docscanner.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.quint.docscanner.data.FolderColor
import org.junit.Assert.assertEquals
import org.junit.Test

class ColorSchemesTest {
    @Test
    fun `the themes have the colours that were agreed on`() {
        assertColors(PaperLight, 0xFFFBF7EF, 0xFFF3EDE1, 0xFFEFE8DA, 0xFF2B4A5E, 0xFFD3E1E8, 0xFF22211D, 0xFF625D52)
        assertColors(PaperDark, 0xFF14130F, 0xFF1F1D18, 0xFF24221C, 0xFFA9CBDD, 0xFF31434D, 0xFFEAE5DA, 0xFFB3AC9D)
        assertColors(PlumLight, 0xFFFCF8FA, 0xFFF5EEF2, 0xFFF0E8EE, 0xFF6B3A5B, 0xFFF3DAE9, 0xFF211A1E, 0xFF645A60)
        assertColors(PlumDark, 0xFF151114, 0xFF201A1E, 0xFF261F24, 0xFFE5B8D3, 0xFF523B49, 0xFFEBE0E6, 0xFFB5A9B0)
    }

    @Test
    fun `texts can be read on everything they stand on`() = inEachTheme {
        for ((surface, background) in surfaces()) {
            assertContrast(TEXT, "onSurface on $surface", onSurface, background)
            assertContrast(TEXT, "onSurfaceVariant on $surface", onSurfaceVariant, background)
            // Section titles, text buttons, and the selected entry of the bar at the bottom.
            assertContrast(TEXT, "primary on $surface", primary, background)
            assertContrast(TEXT, "secondary on $surface", secondary, background)
            assertContrast(TEXT, "error on $surface", error, background)
        }
        assertContrast(TEXT, "onBackground", onBackground, background)
        assertContrast(TEXT, "onSurfaceVariant on surfaceVariant", onSurfaceVariant, surfaceVariant)
        assertContrast(TEXT, "onPrimary", onPrimary, primary)
        assertContrast(TEXT, "onPrimaryContainer", onPrimaryContainer, primaryContainer)
        assertContrast(TEXT, "onSecondary", onSecondary, secondary)
        assertContrast(TEXT, "onSecondaryContainer", onSecondaryContainer, secondaryContainer)
        assertContrast(TEXT, "onTertiary", onTertiary, tertiary)
        assertContrast(TEXT, "onTertiaryContainer", onTertiaryContainer, tertiaryContainer)
        assertContrast(TEXT, "onError", onError, error)
        assertContrast(TEXT, "onErrorContainer", onErrorContainer, errorContainer)
        assertContrast(TEXT, "inverseOnSurface", inverseOnSurface, inverseSurface)
        assertContrast(TEXT, "inversePrimary", inversePrimary, inverseSurface)
    }

    @Test
    fun `fields, switches and progress bars can be made out`() = inEachTheme {
        for ((surface, background) in surfaces()) assertContrast(SYMBOL, "outline on $surface", outline, background)
        assertContrast(SYMBOL, "progress on its track", primary, secondaryContainer)
    }

    @Test
    fun `folders can be made out, and texts can be read on their colours`() = inEachTheme { dark ->
        for (color in FolderColor.entries) {
            val accent = folderAccentColor(color, dark)
            val edge = folderEdgeColor(color, dark)
            // The chips, the cards, and those of either that are highlighted.
            for (alpha in listOf(0.10f, 0.14f, 0.28f)) {
                val tinted = accent.copy(alpha = alpha).compositeOver(surface)
                assertContrast(SYMBOL, "$color symbol at $alpha", edge, tinted)
                assertContrast(TEXT, "name on $color at $alpha", onSurface, tinted)
                if (alpha < 0.28f) assertContrast(TEXT, "count on $color at $alpha", onSurfaceVariant, tinted)
            }
            assertContrast(SYMBOL, "$color in the dialog", edge, surfaceContainerHigh)
            // Both stand out from the gap between them, whatever their contrast to each other is.
            assertContrast(SYMBOL, "ring around the chosen $color", onSurface, surfaceContainerHigh)
            val tile = folderTileColor(color, dark).compositeOver(surfaceContainerLow)
            assertContrast(SYMBOL, "document on a $color tile", edge, tile)
        }
    }

    private fun ColorScheme.surfaces() = mapOf(
        "surface" to surface,
        "surfaceContainerLowest" to surfaceContainerLowest,
        "surfaceContainerLow" to surfaceContainerLow,
        "surfaceContainer" to surfaceContainer,
        "surfaceContainerHigh" to surfaceContainerHigh,
        "surfaceContainerHighest" to surfaceContainerHighest
    )

    private var theme = ""

    private fun inEachTheme(check: ColorScheme.(dark: Boolean) -> Unit) {
        listOf(
            Triple("Paper, light", PaperLight, false),
            Triple("Paper, dark", PaperDark, true),
            Triple("Plum, light", PlumLight, false),
            Triple("Plum, dark", PlumDark, true)
        ).forEach { (name, colors, dark) ->
            theme = name
            colors.check(dark)
        }
    }

    private fun assertContrast(least: Float, what: String, foreground: Color, background: Color) {
        val (darker, lighter) = listOf(foreground.luminance(), background.luminance()).sorted()
        val contrast = (lighter + 0.05f) / (darker + 0.05f)
        if (contrast < least) throw AssertionError("$theme: $what has a contrast of $contrast, not $least")
    }

    private fun assertColors(
        colors: ColorScheme,
        background: Long,
        card: Long,
        bar: Long,
        main: Long,
        tint: Long,
        text: Long,
        secondaryText: Long
    ) {
        assertEquals(Color(background), colors.background)
        assertEquals(Color(background), colors.surface)
        assertEquals(Color(card), colors.surfaceContainerLow)
        assertEquals(Color(bar), colors.surfaceContainer)
        assertEquals(Color(main), colors.primary)
        assertEquals(Color(tint), colors.primaryContainer)
        assertEquals(Color(tint), colors.secondaryContainer)
        assertEquals(Color(text), colors.onSurface)
        assertEquals(Color(secondaryText), colors.onSurfaceVariant)
    }

    private companion object {
        const val TEXT = 4.5f
        const val SYMBOL = 3f
    }
}
