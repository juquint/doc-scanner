package com.quint.docscanner.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.quint.docscanner.data.FolderColor

/** The same in every colour theme, so that the user recognises their folders. */
@Composable
fun folderAccentColor(folderColor: FolderColor): Color = folderAccentColor(folderColor, isSystemInDarkTheme())

fun folderAccentColor(folderColor: FolderColor, dark: Boolean): Color = when (folderColor) {
    FolderColor.BLUE -> if (dark) Color(0xFF90CAF9) else Color(0xFF1565C0)
    FolderColor.TEAL -> if (dark) Color(0xFF80CBC4) else Color(0xFF00796B)
    FolderColor.GREEN -> if (dark) Color(0xFFA5D6A7) else Color(0xFF2E7D32)
    FolderColor.YELLOW -> if (dark) Color(0xFFFFE082) else Color(0xFFF9A825)
    FolderColor.ORANGE -> if (dark) Color(0xFFFFCC80) else Color(0xFFEF6C00)
    FolderColor.RED -> if (dark) Color(0xFFEF9A9A) else Color(0xFFC62828)
    FolderColor.PURPLE -> if (dark) Color(0xFFCE93D8) else Color(0xFF7B1FA2)
    FolderColor.PINK -> if (dark) Color(0xFFF48FB1) else Color(0xFFC2185B)
}

/** Yellow and orange are too pale for a light background and get a darker edge. The others are their own edge. */
@Composable
fun folderEdgeColor(folderColor: FolderColor): Color = folderEdgeColor(folderColor, isSystemInDarkTheme())

fun folderEdgeColor(folderColor: FolderColor, dark: Boolean): Color = when {
    folderColor == FolderColor.YELLOW && !dark -> Color(0xFF9A6200)
    folderColor == FolderColor.ORANGE && !dark -> Color(0xFFB85000)
    else -> folderAccentColor(folderColor, dark)
}

/** A folder in its colour. It says nothing to a screen reader, because the name is next to it. */
@Composable
fun FolderSymbol(folderColor: FolderColor, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Box(modifier = modifier.size(size)) {
        Icon(Icons.Default.Folder, null, tint = folderAccentColor(folderColor), modifier = Modifier.fillMaxSize())
        Icon(Icons.Outlined.Folder, null, tint = folderEdgeColor(folderColor), modifier = Modifier.fillMaxSize())
    }
}

/** Strong enough to tell the folders apart at a glance. */
fun folderTileColor(folderColor: FolderColor, dark: Boolean): Color =
    folderAccentColor(folderColor, dark).copy(alpha = 0.28f)

/** A document on a tile in the colour of its folder. It says nothing to a screen reader, like [FolderSymbol]. */
@Composable
fun DocumentSymbol(folderColor: FolderColor, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(40.dp)
            .background(folderTileColor(folderColor, isSystemInDarkTheme()), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Default.Description, null, tint = folderEdgeColor(folderColor))
    }
}
