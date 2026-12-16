package com.example.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// VzTheme Liquid Glass Dark Palette (High-Contrast WCAG AA/AAA)
val DarkBg = Color(0xFF070B16)
val DarkSurface = Color(0xFF0D1424)
val DarkSurfaceElevated = Color(0xFF151F36)
val DarkBorder = Color(0xFF253252)
val DarkTextPrimary = Color(0xFFF3F4F6)
val DarkTextSecondary = Color(0xFFA0AEC0)
val DarkTextMuted = Color(0xFF8C96A8)

val LiquidGlassTint = Color(0x12FFFFFF)
val LiquidGlassBorder = Color(0x22FFFFFF)
val LiquidBlue = Color(0xFF69A7FF)
val LiquidViolet = Color(0xFFA78BFA)

val NeonCyan = LiquidBlue
val NeonCyanDim = Color(0xFF2563EB)
val ElectricPurple = LiquidViolet
val ElectricPurpleDim = Color(0xFF7C3AED)
val VioletDeep = Color(0xFF15122C)
val VuzRed = Color(0xFFFF647C)
val VuzRedDim = Color(0xFF991B1B)

val EmeraldSuccess = Color(0xFF42D6A4)
val AmberWarning = Color(0xFFFFBF69)
val RoseDanger = Color(0xFFFF647C)

// Light Palette (WCAG >= 4.5:1 / >= 7:1)
val LightBg = Color(0xFFF6F7FB)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceElevated = Color(0xFFEDF0F7)
val LightBorder = Color(0xFFCBD4E1)
val LightPrimary = Color(0xFF0E7490)
val LightAccentGold = Color(0xFF9A6700)
val LightTextPrimary = Color(0xFF111827)
val LightTextSecondary = Color(0xFF4B5563)
val LightTextMuted = Color(0xFF5A6577)
val LightSuccess = Color(0xFF047857)
val LightWarning = Color(0xFFB45309)
val LightDanger = Color(0xFFBE123C)

// AMOLED Pure Black Palette
val AmoledBg = Color(0xFF000000)
val AmoledSurface = Color(0xFF0C0E13)
val AmoledElevated = Color(0xFF161A23)
val AmoledBorder = Color(0xFF2B3242)

// Adaptive semantic getters so every existing screen automatically honors Light, Dark, and AMOLED themes
val ObsidianBg: Color
  @Composable
  @ReadOnlyComposable
  get() = LocalVuzColors.current.background

val SurfaceDark: Color
  @Composable
  @ReadOnlyComposable
  get() = LocalVuzColors.current.surface

val SurfaceElevated: Color
  @Composable
  @ReadOnlyComposable
  get() = LocalVuzColors.current.surfaceElevated

val SurfaceBorder: Color
  @Composable
  @ReadOnlyComposable
  get() = LocalVuzColors.current.border

val TextPrimary: Color
  @Composable
  @ReadOnlyComposable
  get() = LocalVuzColors.current.textPrimary

val TextSecondary: Color
  @Composable
  @ReadOnlyComposable
  get() = LocalVuzColors.current.textSecondary

val TextMuted: Color
  @Composable
  @ReadOnlyComposable
  get() = LocalVuzColors.current.textMuted

@Immutable
data class VuzSemanticColors(
  val isDark: Boolean,
  val background: Color,
  val surface: Color,
  val surfaceElevated: Color,
  val border: Color,
  val textPrimary: Color,
  val textSecondary: Color,
  val textMuted: Color,
  val accentPrimary: Color,
  val accentSecondary: Color,
  val onAccent: Color,
  val success: Color,
  val warning: Color,
  val danger: Color,
  val terminalBg: Color,
  val snackbarBg: Color,
  val snackbarText: Color,
)

val DarkSemanticColors = VuzSemanticColors(
  isDark = true,
  background = DarkBg,
  surface = DarkSurface,
  surfaceElevated = DarkSurfaceElevated,
  border = DarkBorder,
  textPrimary = DarkTextPrimary,
  textSecondary = DarkTextSecondary,
  textMuted = DarkTextMuted,
  accentPrimary = NeonCyan,
  accentSecondary = ElectricPurple,
  onAccent = DarkBg,
  success = EmeraldSuccess,
  warning = AmberWarning,
  danger = RoseDanger,
  terminalBg = Color(0xFF0B0D12),
  snackbarBg = Color(0xFFF2F4F8),
  snackbarText = Color(0xFF0F1115),
)

val AmoledSemanticColors = DarkSemanticColors.copy(
  background = AmoledBg,
  surface = AmoledSurface,
  surfaceElevated = AmoledElevated,
  border = AmoledBorder,
  terminalBg = Color(0xFF050608),
)

val LightSemanticColors = VuzSemanticColors(
  isDark = false,
  background = LightBg,
  surface = LightSurface,
  surfaceElevated = LightSurfaceElevated,
  border = LightBorder,
  textPrimary = LightTextPrimary,
  textSecondary = LightTextSecondary,
  textMuted = LightTextMuted,
  accentPrimary = LightPrimary,
  accentSecondary = LightAccentGold,
  onAccent = Color.White,
  success = LightSuccess,
  warning = LightWarning,
  danger = LightDanger,
  terminalBg = Color(0xFF141821),
  snackbarBg = Color(0xFF181C24),
  snackbarText = Color(0xFFF8FAFC),
)

val LocalVuzColors = staticCompositionLocalOf { DarkSemanticColors }

object ContrastUtils {
  fun relativeLuminance(color: Color): Double {
    fun channel(c: Float): Double {
      val v = c.toDouble().coerceIn(0.0, 1.0)
      return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
  }

  fun contrastRatio(foreground: Color, background: Color): Double {
    val l1 = relativeLuminance(foreground)
    val l2 = relativeLuminance(background)
    val bright = max(l1, l2)
    val dark = min(l1, l2)
    return (bright + 0.05) / (dark + 0.05)
  }
}
