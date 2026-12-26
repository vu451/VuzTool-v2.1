package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

val LocalReducedMotion = staticCompositionLocalOf { false }

enum class VuzThemeMode(val code: String, val labelVi: String, val labelEn: String) {
  SYSTEM("system", "Hệ thống", "System"),
  LIGHT("light", "Sáng", "Light"),
  DARK("dark", "Tối", "Dark"),
  AMOLED("amoled", "AMOLED", "AMOLED"),
  ;

  companion object {
    fun fromCode(code: String?): VuzThemeMode =
      entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: DARK
  }
}

private val VuzDarkColorScheme =
  darkColorScheme(
    primary = NextGenPrimary,
    onPrimary = Color(0xFF04101F),
    primaryContainer = Color(0xFF122C54),
    onPrimaryContainer = Color(0xFFD6E9FF),
    secondary = NextGenSecondary,
    onSecondary = Color(0xFF04141D),
    secondaryContainer = Color(0xFF102E42),
    onSecondaryContainer = Color(0xFFCFF2FF),
    tertiary = NextGenSuccess,
    onTertiary = Color(0xFF041A12),
    tertiaryContainer = Color(0xFF0D3326),
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = NextGenBg,
    onBackground = NextGenTextPrimary,
    surface = NextGenSurface,
    onSurface = NextGenTextPrimary,
    surfaceVariant = NextGenElevated,
    onSurfaceVariant = NextGenTextSecondary,
    outline = DarkBorder,
    outlineVariant = Color(0xFF1A2840),
    inverseSurface = Color(0xFFF4F8FF),
    inverseOnSurface = Color(0xFF070B14),
    inversePrimary = Color(0xFF0B66D6),
    error = NextGenError,
    onError = Color(0xFF1F0509),
  )

private val VuzAmoledColorScheme =
  VuzDarkColorScheme.copy(
    background = AmoledBg,
    surface = AmoledSurface,
    surfaceVariant = AmoledElevated,
    outline = AmoledBorder,
  )

private val VuzLightColorScheme =
  lightColorScheme(
    primary = LightPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8F3F8),
    onPrimaryContainer = Color(0xFF083344),
    secondary = LightAccentGold,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFEF3C7),
    onSecondaryContainer = Color(0xFF451A03),
    tertiary = LightSuccess,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD1FAE5),
    onTertiaryContainer = Color(0xFF064E3B),
    background = LightBg,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightTextSecondary,
    outline = LightBorder,
    outlineVariant = Color(0xFFE2E8F0),
    inverseSurface = Color(0xFF181C24),
    inverseOnSurface = Color(0xFFF8FAFC),
    inversePrimary = Color(0xFF4FD8EB),
    error = LightDanger,
    onError = Color.White,
  )

private val CyberSakuraScheme =
  darkColorScheme(
    primary = Color(0xFFFF6EC7),
    onPrimary = Color(0xFF1A0815),
    primaryContainer = Color(0xFF3E1530),
    onPrimaryContainer = Color(0xFFFFA8DE),
    secondary = Color(0xFFC084FC),
    onSecondary = Color(0xFF190A2E),
    secondaryContainer = Color(0xFF2D1942),
    onSecondaryContainer = Color(0xFFF3E8FF),
    tertiary = Color(0xFFFB7185),
    onTertiary = Color(0xFF1A0815),
    background = Color(0xFF110714),
    onBackground = DarkTextPrimary,
    surface = Color(0xFF1B0E20),
    onSurface = DarkTextPrimary,
    surfaceVariant = Color(0xFF26142E),
    onSurfaceVariant = Color(0xFFEAD4F0),
    outline = Color(0xFF472554),
    inverseSurface = Color(0xFFF2F4F8),
    inverseOnSurface = Color(0xFF110714),
    error = RoseDanger,
    onError = Color(0xFF110714),
  )

private val EmeraldMatrixScheme =
  darkColorScheme(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF041A12),
    primaryContainer = Color(0xFF0B3626),
    onPrimaryContainer = Color(0xFF6EE7B7),
    secondary = Color(0xFF4FD8EB),
    onSecondary = Color(0xFF061B20),
    secondaryContainer = Color(0xFF0B2F38),
    onSecondaryContainer = Color(0xFFA5F3FC),
    tertiary = Color(0xFFA3E635),
    onTertiary = Color(0xFF121C04),
    background = Color(0xFF07110C),
    onBackground = DarkTextPrimary,
    surface = Color(0xFF0D1B14),
    onSurface = DarkTextPrimary,
    surfaceVariant = Color(0xFF14291E),
    onSurfaceVariant = Color(0xFFBBE7D2),
    outline = Color(0xFF234B37),
    inverseSurface = Color(0xFFF2F4F8),
    inverseOnSurface = Color(0xFF07110C),
    error = RoseDanger,
    onError = Color(0xFF07110C),
  )

private val SolarGoldScheme =
  darkColorScheme(
    primary = Color(0xFFE6C36A),
    onPrimary = Color(0xFF1C1302),
    primaryContainer = Color(0xFF3D2D09),
    onPrimaryContainer = Color(0xFFFDE68A),
    secondary = Color(0xFF4FD8EB),
    onSecondary = Color(0xFF041A20),
    secondaryContainer = Color(0xFF0E2F36),
    onSecondaryContainer = Color(0xFFA5F3FC),
    tertiary = Color(0xFF34D399),
    onTertiary = Color(0xFF041A12),
    background = Color(0xFF120E06),
    onBackground = DarkTextPrimary,
    surface = Color(0xFF1B150A),
    onSurface = DarkTextPrimary,
    surfaceVariant = Color(0xFF271F10),
    onSurfaceVariant = Color(0xFFE8D8B8),
    outline = Color(0xFF4B3A1D),
    inverseSurface = Color(0xFFF2F4F8),
    inverseOnSurface = Color(0xFF120E06),
    error = RoseDanger,
    onError = Color(0xFF120E06),
  )

data class VuzThemePreset(
  val id: String,
  val nameVi: String,
  val nameEn: String,
  val accentColor: Color,
  val scheme: ColorScheme,
)

object VuzThemeRegistry {
  val presets: List<VuzThemePreset> = listOf(
    VuzThemePreset("default_obsidian", "Liquid Glass Ultra", "Liquid Glass Ultra", NeonCyan, VuzDarkColorScheme),
    VuzThemePreset("theme_cyber_sakura", "Cyber Sakura", "Cyber Sakura", Color(0xFFFF6EC7), CyberSakuraScheme),
    VuzThemePreset("theme_emerald_matrix", "Emerald Matrix", "Emerald Matrix", Color(0xFF42D6A4), EmeraldMatrixScheme),
    VuzThemePreset("theme_solar_gold", "Solar Gold", "Solar Gold", Color(0xFFFFBF69), SolarGoldScheme),
  )

  fun resolve(packId: String): ColorScheme =
    presets.firstOrNull { it.id == packId }?.scheme ?: VuzDarkColorScheme
}

object VuzColorSchemes {
  val dark: ColorScheme = VuzDarkColorScheme
  val light: ColorScheme = VuzLightColorScheme
  val amoled: ColorScheme = VuzAmoledColorScheme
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
  themeMode: String = VuzThemeMode.DARK.code,
  reducedMotion: Boolean = false,
  designStyle: VuzDesignStyle = VuzDesignStyle.PREMIUM_MINIMAL,
  density: UiDensity = UiDensity.COMFORTABLE,
  customHybrid: CustomHybridThemeConfig = CustomHybridThemeConfig(),
  content: @Composable () -> Unit,
) {
  val context = LocalContext.current
  val mode = VuzThemeMode.fromCode(themeMode)
  val systemDark = isSystemInDarkTheme()
  val isDark = when (mode) {
    VuzThemeMode.SYSTEM -> systemDark
    VuzThemeMode.LIGHT -> false
    VuzThemeMode.DARK, VuzThemeMode.AMOLED -> true
  }

  val basePreset = VuzThemeRegistry.resolve(themePackId)
  val styleTokens = resolveStyleTokens(designStyle, customHybrid, density)
  val usePackPresetOverride = themePackId != "default_obsidian" && designStyle == VuzDesignStyle.CYBER_LIQUID_GLASS

  val scheme = when {
    dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
      val dyn = if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      if (mode == VuzThemeMode.AMOLED) {
        dyn.copy(background = AmoledBg, surface = AmoledSurface)
      } else {
        dyn
      }
    }
    usePackPresetOverride && isDark && mode == VuzThemeMode.AMOLED -> basePreset.copy(
      background = AmoledBg,
      surface = AmoledSurface,
      surfaceVariant = AmoledElevated,
      outline = AmoledBorder,
    )
    usePackPresetOverride && isDark -> basePreset
    else -> buildColorSchemeForStyle(
      style = designStyle,
      isDark = isDark,
      isAmoled = mode == VuzThemeMode.AMOLED,
      baseDarkScheme = basePreset,
      lightScheme = VuzLightColorScheme,
      customHybrid = customHybrid,
    )
  }

  val semantic = when {
    !isDark -> LightSemanticColors.copy(
      background = scheme.background,
      surface = scheme.surface,
      surfaceElevated = scheme.surfaceVariant,
      border = scheme.outline,
      accentPrimary = scheme.primary,
      accentSecondary = scheme.secondary,
    )
    mode == VuzThemeMode.AMOLED -> AmoledSemanticColors.copy(
      accentPrimary = scheme.primary,
      accentSecondary = scheme.secondary,
    )
    else -> DarkSemanticColors.copy(
      background = scheme.background,
      surface = scheme.surface,
      surfaceElevated = scheme.surfaceVariant,
      border = scheme.outline,
      accentPrimary = scheme.primary,
      accentSecondary = scheme.secondary,
      onAccent = scheme.onPrimary,
      textPrimary = scheme.onBackground,
      textSecondary = scheme.onSurfaceVariant,
    )
  }

  val effectiveReducedMotion = reducedMotion || styleTokens.animIntensity == AnimationIntensity.OFF
  val dynamicShapes = buildShapesForCornerRadius(styleTokens.cornerRadiusDp)
  val dynamicTypography = buildTypographyForStyle(designStyle)

  CompositionLocalProvider(
    LocalVuzColors provides semantic,
    LocalVuzStyle provides styleTokens,
    LocalReducedMotion provides effectiveReducedMotion,
  ) {
    MaterialTheme(
      colorScheme = scheme,
      typography = dynamicTypography,
      shapes = dynamicShapes,
      content = content,
    )
  }
}
