package com.example

import androidx.compose.ui.graphics.Color
import com.example.data.model.AppLanguage
import com.example.ui.components.VuzFormatters
import com.example.ui.theme.ContrastUtils
import com.example.ui.theme.DarkSemanticColors
import com.example.ui.theme.LightSemanticColors
import com.example.ui.theme.VuzColorSchemes
import com.example.ui.theme.VuzThemeMode
import com.example.ui.theme.VuzTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class Stage3UiContrastFormattingTest {

  @Test
  fun darkAndAmoledPalettesMeetWcagContrastThresholds() {
    val darkPrimaryBgRatio = ContrastUtils.contrastRatio(DarkSemanticColors.textPrimary, DarkSemanticColors.background)
    val darkPrimarySurfaceRatio = ContrastUtils.contrastRatio(DarkSemanticColors.textPrimary, DarkSemanticColors.surface)
    val darkSecondarySurfaceRatio = ContrastUtils.contrastRatio(DarkSemanticColors.textSecondary, DarkSemanticColors.surface)
    val darkAccentRatio = ContrastUtils.contrastRatio(DarkSemanticColors.accentPrimary, DarkSemanticColors.surface)
    val darkSnackbarRatio = ContrastUtils.contrastRatio(
      VuzColorSchemes.dark.inverseOnSurface,
      VuzColorSchemes.dark.inverseSurface,
    )

    assertTrue("Dark primary text vs bg ratio ($darkPrimaryBgRatio) must be >= 7.0", darkPrimaryBgRatio >= 7.0)
    assertTrue("Dark primary text vs surface ratio ($darkPrimarySurfaceRatio) must be >= 7.0", darkPrimarySurfaceRatio >= 7.0)
    assertTrue("Dark secondary text vs surface ratio ($darkSecondarySurfaceRatio) must be >= 4.5", darkSecondarySurfaceRatio >= 4.5)
    assertTrue("Dark accent vs surface ratio ($darkAccentRatio) must be >= 4.5", darkAccentRatio >= 4.5)
    assertTrue("Dark snackbar ratio ($darkSnackbarRatio) must be >= 7.0", darkSnackbarRatio >= 7.0)
  }

  @Test
  fun lightPaletteMeetsWcagContrastThresholds() {
    val lightPrimaryBgRatio = ContrastUtils.contrastRatio(LightSemanticColors.textPrimary, LightSemanticColors.background)
    val lightPrimarySurfaceRatio = ContrastUtils.contrastRatio(LightSemanticColors.textPrimary, LightSemanticColors.surface)
    val lightSecondarySurfaceRatio = ContrastUtils.contrastRatio(LightSemanticColors.textSecondary, LightSemanticColors.surface)
    val lightAccentRatio = ContrastUtils.contrastRatio(LightSemanticColors.accentPrimary, LightSemanticColors.surface)
    val lightSnackbarRatio = ContrastUtils.contrastRatio(
      VuzColorSchemes.light.inverseOnSurface,
      VuzColorSchemes.light.inverseSurface,
    )

    assertTrue("Light primary text vs bg ratio ($lightPrimaryBgRatio) must be >= 7.0", lightPrimaryBgRatio >= 7.0)
    assertTrue("Light primary text vs surface ratio ($lightPrimarySurfaceRatio) must be >= 7.0", lightPrimarySurfaceRatio >= 7.0)
    assertTrue("Light secondary text vs surface ratio ($lightSecondarySurfaceRatio) must be >= 4.5", lightSecondarySurfaceRatio >= 4.5)
    assertTrue("Light accent vs surface ratio ($lightAccentRatio) must be >= 4.5", lightAccentRatio >= 4.5)
    assertTrue("Light snackbar ratio ($lightSnackbarRatio) must be >= 7.0", lightSnackbarRatio >= 7.0)
  }

  @Test
  fun formattersFormatVietnameseCurrencyDatesAndSyncTimestamps() {
    assertEquals("5.000.000 ₫", VuzFormatters.formatVnd(5_000_000L))
    assertEquals("0 ₫", VuzFormatters.formatVnd(0L))
    assertEquals("5 tr ₫", VuzFormatters.formatCompactVnd(5_000_000L, AppLanguage.VI))
    assertEquals("5M ₫", VuzFormatters.formatCompactVnd(5_000_000L, AppLanguage.EN))

    val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
      set(2026, Calendar.DECEMBER, 5, 14, 22, 0)
      set(Calendar.MILLISECOND, 0)
    }
    assertEquals("05/12/2026", VuzFormatters.formatDate(cal.timeInMillis, AppLanguage.VI))
    assertEquals("Đã đồng bộ lúc 14:22", VuzFormatters.formatSyncTime(cal.timeInMillis, isOnline = true, lang = AppLanguage.VI))
    assertEquals("Synced at 14:22", VuzFormatters.formatSyncTime(cal.timeInMillis, isOnline = true, lang = AppLanguage.EN))
    assertEquals("Ngoại tuyến", VuzFormatters.formatSyncTime(cal.timeInMillis, isOnline = false, lang = AppLanguage.VI))
  }

  @Test
  fun typographyAndThemeModeMeetStage3Standards() {
    assertTrue(VuzTypography.bodyLarge.fontSize.value >= 16f)
    assertTrue(VuzTypography.bodySmall.fontSize.value >= 13f)
    assertTrue(VuzTypography.labelMedium.fontSize.value >= 13f)
    assertEquals(VuzThemeMode.LIGHT, VuzThemeMode.fromCode("light"))
    assertEquals(VuzThemeMode.AMOLED, VuzThemeMode.fromCode("amoled"))
    assertEquals(VuzThemeMode.SYSTEM, VuzThemeMode.fromCode("system"))
    assertEquals(VuzThemeMode.DARK, VuzThemeMode.fromCode("unknown"))
  }
}
