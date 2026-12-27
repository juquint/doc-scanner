package com.quint.docscanner.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.quint.docscanner.ColorTheme

private val LocalColorTheme = staticCompositionLocalOf { ColorTheme.PAPER }

@Composable
fun DocScannerTheme(
    colorTheme: ColorTheme = ColorTheme.PAPER,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when (colorTheme) {
        ColorTheme.PAPER -> if (darkTheme) PaperDark else PaperLight
        ColorTheme.PLUM -> if (darkTheme) PlumDark else PlumLight
        ColorTheme.PHONE -> if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }

    CompositionLocalProvider(LocalColorTheme provides colorTheme) {
        MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
    }
}

/** The colour of the floating button: the main colour, or what Material takes with the phone's colours. */
@Composable
fun floatingButtonColor(): Color = with(MaterialTheme.colorScheme) {
    if (LocalColorTheme.current == ColorTheme.PHONE) primaryContainer else primary
}
