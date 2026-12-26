package com.example.ui.theme

import android.content.Context
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.nextGenStyleDataStore by preferencesDataStore(name = "vuz_nextgen_style")

enum class VuzDesignStyle(
  val code: String,
  val labelVi: String,
  val labelEn: String,
  val subtitleVi: String,
  val subtitleEn: String,
) {
  CYBER_LIQUID_GLASS(
    code = "cyber_liquid_glass",
    labelVi = "A · Liquid Glass",
    labelEn = "A · Liquid Glass",
    subtitleVi = "Kính mờ nhiều lớp, viền xanh điện",
    subtitleEn = "Layered glass, electric blue edge",
  ),
  PREMIUM_MINIMAL(
    code = "premium_minimal",
    labelVi = "B · Minimal",
    labelEn = "B · Minimal",
    subtitleVi = "Tối giản, phẳng, sắc nét",
    subtitleEn = "Clean, flat, high clarity",
  ),
  CYBER_TECH(
    code = "cyber_tech",
    labelVi = "C · Cyber Tech",
    labelEn = "C · Cyber Tech",
    subtitleVi = "Góc sắc cạnh, neon độ tương phản cao",
    subtitleEn = "Sharp HUD edges, crisp neon",
  ),
  TERMINAL_PRO(
    code = "terminal_pro",
    labelVi = "D · Terminal Pro",
    labelEn = "D · Terminal Pro",
    subtitleVi = "Monospace kiểu console/hacker sạch",
    subtitleEn = "Monospace console styling",
  ),
  MATERIAL_EXPRESSIVE(
    code = "material_expressive",
    labelVi = "E · Expressive",
    labelEn = "E · Expressive",
    subtitleVi = "Bo tròn mềm mại, màu sắc nổi bật",
    subtitleEn = "Expressive rounds, vibrant tones",
  ),
  CUSTOM_HYBRID(
    code = "custom_hybrid",
    labelVi = "F · Custom",
    labelEn = "F · Custom",
    subtitleVi = "Tự chọn màu, bo góc, kính & hiệu ứng",
    subtitleEn = "Customize accent, corners, glass & motion",
  ),
  ;

  companion object {
    fun fromCode(code: String?): VuzDesignStyle =
      entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: PREMIUM_MINIMAL
  }
}

enum class UiDensity(
  val code: String,
  val labelVi: String,
  val labelEn: String,
  val cardPaddingDp: Int,
  val itemSpacingDp: Int,
) {
  COMFORTABLE("comfortable", "Thoáng", "Comfortable", 16, 12),
  COMPACT("compact", "Gọn", "Compact", 12, 8),
  ;

  companion object {
    fun fromCode(code: String?): UiDensity =
      entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: COMFORTABLE
  }
}

enum class AnimationIntensity(val code: String, val labelVi: String, val labelEn: String) {
  OFF("off", "Tắt", "Off"),
  SUBTLE("subtle", "Nhẹ", "Subtle"),
  SMOOTH("smooth", "Mượt", "Smooth"),
  ;

  companion object {
    fun fromCode(code: String?): AnimationIntensity =
      entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: SMOOTH
  }
}

@Immutable
data class HybridAccentPreset(
  val id: String,
  val label: String,
  val primary: Color,
  val secondary: Color,
  val onPrimary: Color,
)

val HybridAccentPresets: List<HybridAccentPreset> = listOf(
  HybridAccentPreset("electric_blue", "Blue", NextGenPrimary, NextGenSecondary, Color(0xFF04101F)),
  HybridAccentPreset("cyber_cyan", "Cyan", Color(0xFF36C5FF), Color(0xFF27D99A), Color(0xFF04141D)),
  HybridAccentPreset("emerald", "Emerald", Color(0xFF27D99A), Color(0xFF36C5FF), Color(0xFF041A12)),
  HybridAccentPreset("violet", "Violet", Color(0xFFA78BFA), Color(0xFF36C5FF), Color(0xFF150A2B)),
  HybridAccentPreset("amber", "Amber", Color(0xFFFFBE55), Color(0xFFFF7A90), Color(0xFF1E1202)),
  HybridAccentPreset("rose", "Rose", Color(0xFFFF5D73), Color(0xFFA78BFA), Color(0xFF1F050A)),
)

@Immutable
data class CustomHybridThemeConfig(
  val accentId: String = "electric_blue",
  val cornerRadiusDp: Int = 18,
  val glassAlpha: Float = 0.08f,
  val borderAlpha: Float = 0.42f,
  val animIntensity: AnimationIntensity = AnimationIntensity.SMOOTH,
) {
  fun resolveAccent(): HybridAccentPreset =
    HybridAccentPresets.firstOrNull { it.id == accentId } ?: HybridAccentPresets.first()
}

@Immutable
data class NextGenStyleState(
  val style: VuzDesignStyle = VuzDesignStyle.PREMIUM_MINIMAL,
  val density: UiDensity = UiDensity.COMFORTABLE,
  val customHybrid: CustomHybridThemeConfig = CustomHybridThemeConfig(),
)

@Immutable
data class VuzStyleTokens(
  val style: VuzDesignStyle,
  val cornerRadiusDp: Int,
  val cardBorderWidthDp: Float,
  val glassHighlightAlpha: Float,
  val borderAlpha: Float,
  val tonalElevationDp: Float,
  val useMonospace: Boolean,
  val animIntensity: AnimationIntensity,
  val cardPaddingDp: Int = 16,
  val itemSpacingDp: Int = 12,
)

fun resolveStyleTokens(
  style: VuzDesignStyle,
  customHybrid: CustomHybridThemeConfig = CustomHybridThemeConfig(),
  density: UiDensity = UiDensity.COMFORTABLE,
): VuzStyleTokens = when (style) {
  VuzDesignStyle.CYBER_LIQUID_GLASS -> VuzStyleTokens(
    style = style,
    cornerRadiusDp = 20,
    cardBorderWidthDp = 1f,
    glassHighlightAlpha = 0.09f,
    borderAlpha = 0.40f,
    tonalElevationDp = 1f,
    useMonospace = false,
    animIntensity = AnimationIntensity.SMOOTH,
    cardPaddingDp = density.cardPaddingDp,
    itemSpacingDp = density.itemSpacingDp,
  )
  VuzDesignStyle.PREMIUM_MINIMAL -> VuzStyleTokens(
    style = style,
    cornerRadiusDp = 16,
    cardBorderWidthDp = 0.75f,
    glassHighlightAlpha = 0.0f,
    borderAlpha = 0.24f,
    tonalElevationDp = 0f,
    useMonospace = false,
    animIntensity = AnimationIntensity.SUBTLE,
    cardPaddingDp = density.cardPaddingDp,
    itemSpacingDp = density.itemSpacingDp,
  )
  VuzDesignStyle.CYBER_TECH -> VuzStyleTokens(
    style = style,
    cornerRadiusDp = 8,
    cardBorderWidthDp = 1.25f,
    glassHighlightAlpha = 0.06f,
    borderAlpha = 0.65f,
    tonalElevationDp = 2f,
    useMonospace = false,
    animIntensity = AnimationIntensity.SMOOTH,
    cardPaddingDp = density.cardPaddingDp,
    itemSpacingDp = density.itemSpacingDp,
  )
  VuzDesignStyle.TERMINAL_PRO -> VuzStyleTokens(
    style = style,
    cornerRadiusDp = 6,
    cardBorderWidthDp = 1f,
    glassHighlightAlpha = 0.02f,
    borderAlpha = 0.55f,
    tonalElevationDp = 0f,
    useMonospace = true,
    animIntensity = AnimationIntensity.SUBTLE,
    cardPaddingDp = density.cardPaddingDp,
    itemSpacingDp = density.itemSpacingDp,
  )
  VuzDesignStyle.MATERIAL_EXPRESSIVE -> VuzStyleTokens(
    style = style,
    cornerRadiusDp = 24,
    cardBorderWidthDp = 0.75f,
    glassHighlightAlpha = 0.04f,
    borderAlpha = 0.28f,
    tonalElevationDp = 3f,
    useMonospace = false,
    animIntensity = AnimationIntensity.SMOOTH,
    cardPaddingDp = density.cardPaddingDp,
    itemSpacingDp = density.itemSpacingDp,
  )
  VuzDesignStyle.CUSTOM_HYBRID -> VuzStyleTokens(
    style = style,
    cornerRadiusDp = customHybrid.cornerRadiusDp.coerceIn(4, 28),
    cardBorderWidthDp = if (customHybrid.borderAlpha >= 0.65f) 1.25f else 1f,
    glassHighlightAlpha = customHybrid.glassAlpha.coerceIn(0f, 0.18f),
    borderAlpha = customHybrid.borderAlpha.coerceIn(0.10f, 0.90f),
    tonalElevationDp = if (customHybrid.glassAlpha > 0.03f) 1.5f else 0f,
    useMonospace = false,
    animIntensity = customHybrid.animIntensity,
    cardPaddingDp = density.cardPaddingDp,
    itemSpacingDp = density.itemSpacingDp,
  )
}

val LocalVuzStyle = staticCompositionLocalOf {
  resolveStyleTokens(VuzDesignStyle.PREMIUM_MINIMAL)
}

fun buildShapesForCornerRadius(cornerDp: Int): Shapes {
  val base = cornerDp.coerceIn(4, 28)
  return Shapes(
    small = RoundedCornerShape((base * 0.55f).toInt().coerceAtLeast(4).dp),
    medium = RoundedCornerShape((base * 0.80f).toInt().coerceAtLeast(6).dp),
    large = RoundedCornerShape(base.dp),
    extraLarge = RoundedCornerShape((base + 6).coerceAtMost(32).dp),
  )
}

fun buildTypographyForStyle(style: VuzDesignStyle): Typography {
  if (style != VuzDesignStyle.TERMINAL_PRO) return VuzTypography
  return VuzTypography.copy(
    displayLarge = VuzTypography.displayLarge.copy(fontFamily = JetBrainsMonoFamily),
    headlineMedium = VuzTypography.headlineMedium.copy(fontFamily = JetBrainsMonoFamily),
    headlineSmall = VuzTypography.headlineSmall.copy(fontFamily = JetBrainsMonoFamily),
    titleLarge = VuzTypography.titleLarge.copy(fontFamily = JetBrainsMonoFamily),
    titleMedium = VuzTypography.titleMedium.copy(fontFamily = JetBrainsMonoFamily),
    titleSmall = VuzTypography.titleSmall.copy(fontFamily = JetBrainsMonoFamily),
    bodyLarge = VuzTypography.bodyLarge.copy(fontFamily = JetBrainsMonoFamily),
    bodyMedium = VuzTypography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily),
    bodySmall = VuzTypography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
    labelLarge = VuzTypography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
    labelMedium = VuzTypography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
    labelSmall = VuzTypography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
  )
}

fun buildColorSchemeForStyle(
  style: VuzDesignStyle,
  isDark: Boolean,
  isAmoled: Boolean,
  baseDarkScheme: ColorScheme,
  lightScheme: ColorScheme,
  customHybrid: CustomHybridThemeConfig = CustomHybridThemeConfig(),
): ColorScheme {
  if (!isDark) {
    return when (style) {
      VuzDesignStyle.PREMIUM_MINIMAL -> lightScheme.copy(
        primary = Color(0xFF1E293B),
        onPrimary = Color.White,
        secondary = Color(0xFF0F766E),
        background = Color(0xFFF8FAFC),
        surface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFFF1F5F9),
        outline = Color(0xFFCBD5E1),
      )
      VuzDesignStyle.TERMINAL_PRO -> lightScheme.copy(
        primary = Color(0xFF047857),
        onPrimary = Color.White,
        secondary = Color(0xFF0369A1),
        background = Color(0xFFF2F7F4),
        surface = Color(0xFFFAFCFB),
        surfaceVariant = Color(0xFFE6F0EB),
        outline = Color(0xFF9FBCAE),
      )
      VuzDesignStyle.MATERIAL_EXPRESSIVE -> lightScheme.copy(
        primary = Color(0xFF2563EB),
        onPrimary = Color.White,
        secondary = Color(0xFF7C3AED),
        tertiary = Color(0xFF059669),
        background = Color(0xFFF4F6FF),
        surface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFFE9EEFF),
        outline = Color(0xFFC5CEE8),
      )
      VuzDesignStyle.CUSTOM_HYBRID -> {
        val accent = customHybrid.resolveAccent()
        lightScheme.copy(
          primary = accent.primary,
          onPrimary = if (ContrastUtils.contrastRatio(Color.White, accent.primary) >= 3.0) Color.White else accent.onPrimary,
          secondary = accent.secondary,
        )
      }
      VuzDesignStyle.CYBER_LIQUID_GLASS,
      VuzDesignStyle.CYBER_TECH -> lightScheme.copy(
        primary = Color(0xFF0B66D6),
        onPrimary = Color.White,
        secondary = Color(0xFF0284C7),
      )
    }
  }

  val styled = when (style) {
    VuzDesignStyle.CYBER_LIQUID_GLASS -> baseDarkScheme
    VuzDesignStyle.PREMIUM_MINIMAL -> darkColorScheme(
      primary = Color(0xFFE2E8F0),
      onPrimary = Color(0xFF0B0F17),
      primaryContainer = Color(0xFF1E2634),
      onPrimaryContainer = Color(0xFFF4F8FF),
      secondary = Color(0xFF7AA7D9),
      onSecondary = Color(0xFF07111F),
      secondaryContainer = Color(0xFF172334),
      onSecondaryContainer = Color(0xFFD6E6FF),
      tertiary = NextGenSuccess,
      onTertiary = Color(0xFF041A12),
      background = Color(0xFF0B0E14),
      onBackground = NextGenTextPrimary,
      surface = Color(0xFF12161F),
      onSurface = NextGenTextPrimary,
      surfaceVariant = Color(0xFF191F2B),
      onSurfaceVariant = Color(0xFF9AA8BC),
      outline = Color(0xFF283142),
      error = NextGenError,
      onError = Color(0xFF1A050A),
    )
    VuzDesignStyle.CYBER_TECH -> darkColorScheme(
      primary = Color(0xFF00E5FF),
      onPrimary = Color(0xFF031419),
      primaryContainer = Color(0xFF073440),
      onPrimaryContainer = Color(0xFFBDF7FF),
      secondary = Color(0xFF5390FF),
      onSecondary = Color(0xFF041126),
      secondaryContainer = Color(0xFF11264D),
      onSecondaryContainer = Color(0xFFD8E6FF),
      tertiary = Color(0xFF27D99A),
      onTertiary = Color(0xFF031A12),
      background = Color(0xFF050811),
      onBackground = Color(0xFFF2F9FF),
      surface = Color(0xFF0A1221),
      onSurface = Color(0xFFF2F9FF),
      surfaceVariant = Color(0xFF101E34),
      onSurfaceVariant = Color(0xFF93ADC9),
      outline = Color(0xFF1D4E68),
      error = NextGenError,
      onError = Color(0xFF1A050A),
    )
    VuzDesignStyle.TERMINAL_PRO -> darkColorScheme(
      primary = Color(0xFF34E89E),
      onPrimary = Color(0xFF031910),
      primaryContainer = Color(0xFF0B3524),
      onPrimaryContainer = Color(0xFFBBF7D0),
      secondary = Color(0xFF38BDF8),
      onSecondary = Color(0xFF041724),
      secondaryContainer = Color(0xFF0B2F44),
      onSecondaryContainer = Color(0xFFBAE6FD),
      tertiary = Color(0xFFFFBE55),
      onTertiary = Color(0xFF1F1202),
      background = Color(0xFF060A08),
      onBackground = Color(0xFFEAF7EF),
      surface = Color(0xFF0C1410),
      onSurface = Color(0xFFEAF7EF),
      surfaceVariant = Color(0xFF13201A),
      onSurfaceVariant = Color(0xFF8EB8A2),
      outline = Color(0xFF234736),
      error = NextGenError,
      onError = Color(0xFF1A050A),
    )
    VuzDesignStyle.MATERIAL_EXPRESSIVE -> darkColorScheme(
      primary = Color(0xFF7CB4FF),
      onPrimary = Color(0xFF061B38),
      primaryContainer = Color(0xFF173A6B),
      onPrimaryContainer = Color(0xFFD6E6FF),
      secondary = Color(0xFFC4B5FD),
      onSecondary = Color(0xFF1D1040),
      secondaryContainer = Color(0xFF332163),
      onSecondaryContainer = Color(0xFFEDE9FE),
      tertiary = Color(0xFF5EEAD4),
      onTertiary = Color(0xFF04201C),
      background = Color(0xFF0B1020),
      onBackground = NextGenTextPrimary,
      surface = Color(0xFF141B30),
      onSurface = NextGenTextPrimary,
      surfaceVariant = Color(0xFF1E2844),
      onSurfaceVariant = Color(0xFFA7B4CC),
      outline = Color(0xFF314166),
      error = NextGenError,
      onError = Color(0xFF1A050A),
    )
    VuzDesignStyle.CUSTOM_HYBRID -> {
      val accent = customHybrid.resolveAccent()
      baseDarkScheme.copy(
        primary = accent.primary,
        onPrimary = accent.onPrimary,
        secondary = accent.secondary,
        onSecondary = Color(0xFF04101F),
        primaryContainer = accent.primary.copy(alpha = 0.20f),
        onPrimaryContainer = NextGenTextPrimary,
      )
    }
  }

  return if (isAmoled) {
    styled.copy(
      background = AmoledBg,
      surface = AmoledSurface,
      surfaceVariant = AmoledElevated,
      outline = AmoledBorder,
    )
  } else {
    styled
  }
}

object NextGenStyleStore {
  private val KEY_STYLE = stringPreferencesKey("design_style")
  private val KEY_DENSITY = stringPreferencesKey("ui_density")
  private val KEY_ACCENT_ID = stringPreferencesKey("custom_accent_id")
  private val KEY_CORNER_DP = intPreferencesKey("custom_corner_dp")
  private val KEY_GLASS_ALPHA = floatPreferencesKey("custom_glass_alpha")
  private val KEY_BORDER_ALPHA = floatPreferencesKey("custom_border_alpha")
  private val KEY_ANIM_INTENSITY = stringPreferencesKey("custom_anim_intensity")

  fun flow(context: Context): Flow<NextGenStyleState> =
    context.applicationContext.nextGenStyleDataStore.data.map { p ->
      NextGenStyleState(
        style = VuzDesignStyle.fromCode(p[KEY_STYLE]),
        density = UiDensity.fromCode(p[KEY_DENSITY]),
        customHybrid = CustomHybridThemeConfig(
          accentId = p[KEY_ACCENT_ID] ?: "electric_blue",
          cornerRadiusDp = (p[KEY_CORNER_DP] ?: 18).coerceIn(4, 28),
          glassAlpha = (p[KEY_GLASS_ALPHA] ?: 0.08f).coerceIn(0f, 0.18f),
          borderAlpha = (p[KEY_BORDER_ALPHA] ?: 0.42f).coerceIn(0.10f, 0.90f),
          animIntensity = AnimationIntensity.fromCode(p[KEY_ANIM_INTENSITY]),
        ),
      )
    }

  suspend fun setStyle(context: Context, style: VuzDesignStyle) {
    context.applicationContext.nextGenStyleDataStore.edit { it[KEY_STYLE] = style.code }
  }

  suspend fun setDensity(context: Context, density: UiDensity) {
    context.applicationContext.nextGenStyleDataStore.edit { it[KEY_DENSITY] = density.code }
  }

  suspend fun updateCustomHybrid(context: Context, config: CustomHybridThemeConfig) {
    context.applicationContext.nextGenStyleDataStore.edit { p ->
      p[KEY_STYLE] = VuzDesignStyle.CUSTOM_HYBRID.code
      p[KEY_ACCENT_ID] = config.accentId
      p[KEY_CORNER_DP] = config.cornerRadiusDp.coerceIn(4, 28)
      p[KEY_GLASS_ALPHA] = config.glassAlpha.coerceIn(0f, 0.18f)
      p[KEY_BORDER_ALPHA] = config.borderAlpha.coerceIn(0.10f, 0.90f)
      p[KEY_ANIM_INTENSITY] = config.animIntensity.code
    }
  }

  suspend fun resetToDefault(context: Context) {
    context.applicationContext.nextGenStyleDataStore.edit { it.clear() }
  }
}
