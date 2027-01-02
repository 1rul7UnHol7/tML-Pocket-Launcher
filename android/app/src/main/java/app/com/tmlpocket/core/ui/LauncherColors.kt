package app.com.tmlpocket.core.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

internal fun launcherColors(skin: String, dark: Boolean): ColorScheme {
    // Background, panel, selected control, primary ink, secondary ink, edge and accent from the launcher skins.
    val palette = when (skin) {
        "tml" -> if (dark) listOf(0x131b37,0x212b4f,0x34477e,0xf1f5ff,0xbec9ee,0x465889,0xa9c6ff)
            else listOf(0xe4ecf8,0xf6f9ff,0xdde7f7,0x1d2a47,0x53648a,0xb7c5df,0x4369a6)
        "liquid" -> if (dark) listOf(0x080b13,0x181c28,0x223851,0xe8ecf5,0x98a2b8,0x333743,0x3898ff)
            else listOf(0xeef1f8,0xf7f8fc,0xdbeaff,0x1c1f26,0x586074,0xd3d7e0,0x007aff)
        "aero" -> if (dark) listOf(0x020a18,0x071a33,0x1560c4,0xf4faff,0xc4e6ff,0x2f5d8a,0x4db8ff)
            else listOf(0xd2ecff,0xeaf5ff,0xbcdcff,0x06203f,0x234f7a,0x6fa3d6,0x1463d6)
        "abyss" -> if (dark) listOf(0x040410,0x0c0e28,0x282d68,0xeef0ff,0xa8b0ee,0x4d56a8,0x8b94ff)
            else listOf(0xe4e7ff,0xf4f5ff,0xd2d8ff,0x14163a,0x4b5188,0x8e98db,0x525cd6)
        else -> if (dark) listOf(0x151c19,0x1d2721,0x2c3c2a,0xeef3e8,0xa1b09f,0x364337,0xb9d497)
            else listOf(0xf3f5f0,0xffffff,0xe9f0e5,0x1c2d25,0x68766d,0xe1e6df,0x2e674d)
    }.map { Color(it or 0xff000000.toInt()) }
    val (bg,panel,selected,ink,muted) = palette
    val edge = palette[5]
    val accent = palette.last()
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        background = bg, surface = panel, surfaceContainer = panel, surfaceContainerLow = panel,
        surfaceContainerHigh = panel, surfaceContainerHighest = selected, surfaceVariant = selected,
        primary = accent, onPrimary = if (dark) bg else Color.White, secondary = accent, outline = edge,
        outlineVariant = edge, onBackground = ink,onSurface = ink,onSurfaceVariant = muted,secondaryContainer = selected,
        primaryContainer = selected, onSecondaryContainer = ink, onPrimaryContainer = ink,
    )
}
