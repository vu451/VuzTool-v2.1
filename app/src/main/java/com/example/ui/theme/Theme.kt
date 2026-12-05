package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val VuzDarkColorScheme =
  darkColorScheme(
    primary = NeonCyan,
    onPrimary = ObsidianBg,
    primaryContainer = ColorTokens.CyanContainer,
    onPrimaryContainer = NeonCyan,
    secondary = ElectricPurple,
    onSecondary = TextPrimary,
    secondaryContainer = ColorTokens.PurpleContainer,
    onSecondaryContainer = TextPrimary,
    tertiary = VuzRed,
    onTertiary = TextPrimary,
    tertiaryContainer = ColorTokens.RedContainer,
    onTertiaryContainer = TextPrimary,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextSecondary,
    outline = SurfaceBorder,
    error = RoseDanger,
    onError = TextPrimary,
  )

private val CyberSakuraScheme =
  darkColorScheme(
    primary = Color(0xFFFF6EC7),
    onPrimary = Color(0xFF1A0815),
    primaryContainer = Color(0xFF3E1530),
    onPrimaryContainer = Color(0xFFFFA8DE),
    secondary = Color(0xFFC084FC),
    onSecondary = Color(0xFFFDF4FF),
    secondaryContainer = Color(0xFF2D1942),
    onSecondaryContainer = Color(0xFFF3E8FF),
    tertiary = Color(0xFFFB7185),
    onTertiary = TextPrimary,
    background = Color(0xFF110714),
    onBackground = TextPrimary,
    surface = Color(0xFF1B0E20),
    onSurface = TextPrimary,
    surfaceVariant = Color(0xFF26142E),
    onSurfaceVariant = Color(0xFFD8B4DE),
    outline = Color(0xFF472554),
    error = RoseDanger,
    onError = TextPrimary,
  )

private val EmeraldMatrixScheme =
  darkColorScheme(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF041A12),
    primaryContainer = Color(0xFF0B3626),
    onPrimaryContainer = Color(0xFF6EE7B7),
    secondary = Color(0xFF22D3EE),
    onSecondary = Color(0xFF061B20),
    secondaryContainer = Color(0xFF0B2F38),
    onSecondaryContainer = Color(0xFFA5F3FC),
    tertiary = Color(0xFFA3E635),
    onTertiary = Color(0xFF121C04),
    background = Color(0xFF040F0A),
    onBackground = TextPrimary,
    surface = Color(0xFF0A1912),
    onSurface = TextPrimary,
    surfaceVariant = Color(0xFF10261B),
    onSurfaceVariant = Color(0xFFA7D8C2),
    outline = Color(0xFF1E4532),
    error = RoseDanger,
    onError = TextPrimary,
  )

private val SolarGoldScheme =
  darkColorScheme(
    primary = Color(0xFFFBBF24),
    onPrimary = Color(0xFF1F1402),
    primaryContainer = Color(0xFF3D2906),
    onPrimaryContainer = Color(0xFFFDE68A),
    secondary = Color(0xFFFB923C),
    onSecondary = Color(0xFF220F03),
    secondaryContainer = Color(0xFF3E1E0B),
    onSecondaryContainer = Color(0xFFFED7AA),
    tertiary = Color(0xFF38BDF8),
    onTertiary = Color(0xFF041A26),
    background = Color(0xFF120C04),
    onBackground = TextPrimary,
    surface = Color(0xFF1C1308),
    onSurface = TextPrimary,
    surfaceVariant = Color(0xFF2A1D0D),
    onSurfaceVariant = Color(0xFFE5CFA6),
    outline = Color(0xFF4E371A),
    error = RoseDanger,
    onError = TextPrimary,
  )

private object ColorTokens {
  val CyanContainer = Color(0xFF0E2A3C)
  val PurpleContainer = Color(0xFF231942)
  val RedContainer = Color(0xFF361B22)
}

data class VuzThemePreset(
  val id: String,
  val nameVi: String,
  val nameEn: String,
  val accentColor: Color,
  val scheme: ColorScheme,
)

object VuzThemeRegistry {
  val presets: List<VuzThemePreset> = listOf(
    VuzThemePreset("default_obsidian", "Kim Vũ Obsidian (Mặc định)", "Kim Vu Obsidian (Default)", NeonCyan, VuzDarkColorScheme),
    VuzThemePreset("theme_cyber_sakura", "Cyber Sakura", "Cyber Sakura", Color(0xFFFF6EC7), CyberSakuraScheme),
    VuzThemePreset("theme_emerald_matrix", "Emerald Matrix", "Emerald Matrix", Color(0xFF34D399), EmeraldMatrixScheme),
    VuzThemePreset("theme_solar_gold", "Solar Gold", "Solar Gold", Color(0xFFFBBF24), SolarGoldScheme),
  )

  fun resolve(packId: String): ColorScheme =
    presets.firstOrNull { it.id == packId }?.scheme ?: VuzDarkColorScheme
}

val VuzShapes =
  Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
  )

@Composable
fun VuzToolTheme(
  dynamicColor: Boolean = false,
  themePackId: String = "default_obsidian",
  content: @Composable () -> Unit,
) {
  val context = LocalContext.current
  val scheme = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    dynamicDarkColorScheme(context)
  } else {
    VuzThemeRegistry.resolve(themePackId)
  }
  MaterialTheme(
    colorScheme = scheme,
    typography = VuzTypography,
    shapes = VuzShapes,
    content = content,
  )
}
