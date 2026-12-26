package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppMode
import com.example.data.model.AppLanguage
import com.example.tools.AccessKeyAbuseGuard
import com.example.tools.AccessKeyAbuseSnapshot
import com.example.tools.GameModCategory
import com.example.tools.ModHubManager
import com.example.tools.TermuxX11Manager
import com.example.tools.VmWorkspaceManager
import com.example.ui.components.CommandPaletteActions
import com.example.ui.components.CommandPaletteEngine
import com.example.ui.components.CommandPaletteTarget
import com.example.ui.theme.NextGenStyleStore
import com.example.ui.theme.UiDensity
import com.example.ui.theme.VuzDesignStyle
import com.example.ui.theme.resolveStyleTokens
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VuzUpgradePackTest {

  @After
  fun tearDown() {
    VmWorkspaceManager.clearForTests()
  }

  @Test
  fun accessKeyAbuseGuardEnforcesCooldownAndDailyCap() {
    val t0 = 1_760_000_000_000L
    var snap = AccessKeyAbuseSnapshot()

    // First 2 failures allowed without cooldown
    snap = AccessKeyAbuseGuard.onFailure(snap, t0)
    assertTrue(AccessKeyAbuseGuard.checkAllowed(snap, t0 + 1_000L).first)
    snap = AccessKeyAbuseGuard.onFailure(snap, t0 + 2_000L)
    assertTrue(AccessKeyAbuseGuard.checkAllowed(snap, t0 + 3_000L).first)

    // 3rd failure triggers 30s cooldown
    snap = AccessKeyAbuseGuard.onFailure(snap, t0 + 4_000L)
    assertFalse(AccessKeyAbuseGuard.checkAllowed(snap, t0 + 10_000L).first)
    assertTrue(AccessKeyAbuseGuard.checkAllowed(snap, t0 + 35_000L).first)

    // Success resets failure counter cleanly
    snap = AccessKeyAbuseGuard.onSuccess(t0 + 36_000L)
    assertEquals(0, snap.failedAttempts)
    assertEquals(0L, snap.cooldownUntilMs)

    // 10 failures lock until next UTC day
    repeat(AccessKeyAbuseGuard.MAX_DAILY_FAILURES) { i ->
      snap = AccessKeyAbuseGuard.onFailure(snap, t0 + 40_000L + i * 1_000L)
    }
    assertFalse(AccessKeyAbuseGuard.checkAllowed(snap, t0 + 120_000L).first)
    // Next UTC day unlocks automatically
    assertTrue(AccessKeyAbuseGuard.checkAllowed(snap, t0 + 86_400_000L).first)
  }

  @Test
  fun uiDensityPersistsAndAppliesAcrossAllSixStyles() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    NextGenStyleStore.resetToDefault(context)

    val initial = NextGenStyleStore.flow(context).first()
    assertEquals(VuzDesignStyle.PREMIUM_MINIMAL, initial.style)
    assertEquals(UiDensity.COMFORTABLE, initial.density)

    NextGenStyleStore.setDensity(context, UiDensity.COMPACT)
    val updated = NextGenStyleStore.flow(context).first()
    assertEquals(UiDensity.COMPACT, updated.density)

    VuzDesignStyle.entries.forEach { style ->
      val comfortable = resolveStyleTokens(style, density = UiDensity.COMFORTABLE)
      val compact = resolveStyleTokens(style, density = UiDensity.COMPACT)
      assertEquals("Comfortable padding mismatch for $style", 16, comfortable.cardPaddingDp)
      assertEquals("Comfortable spacing mismatch for $style", 12, comfortable.itemSpacingDp)
      assertEquals("Compact padding mismatch for $style", 12, compact.cardPaddingDp)
      assertEquals("Compact spacing mismatch for $style", 8, compact.itemSpacingDp)
    }
  }

  @Test
  fun modHubAllowsOnlyCosmeticCategoriesAndBlocksCheatPayloads() {
    assertEquals(
      setOf(
        GameModCategory.THEME,
        GameModCategory.HUD,
        GameModCategory.MACRO,
        GameModCategory.SAVE_TOOL,
      ),
      ModHubManager.ALLOWED_GAME_MOD_CATEGORIES,
    )

    val validTheme = ModHubManager.validateModSubmission(
      name = "Minimal FPS HUD",
      license = "MIT",
      sourceUrl = "https://example.com/hud",
      payloadText = "{\"fps\":true,\"ping\":true}",
      fileNameHint = "hud_config.json",
    )
    assertTrue(validTheme.valid)
    assertTrue(validTheme.redistributable)

    val cheatBlocked = ModHubManager.validateModSubmission(
      name = "Aimbot Anti-Cheat Bypass",
      license = "MIT",
      sourceUrl = "https://example.com/bad",
      payloadText = "bypass frida libil2cpp",
      fileNameHint = "mod.json",
    )
    assertFalse(cheatBlocked.valid)

    val binaryBlocked = ModHubManager.validateModSubmission(
      name = "Custom Patch",
      license = "MIT",
      sourceUrl = "https://example.com/patch",
      payloadText = "safe text",
      fileNameHint = "libhack.so",
    )
    assertFalse(binaryBlocked.valid)
  }

  @Test
  fun vmWorkspaceEnforcesTierSessionCapsAndLowRamWarnings() {
    val lxqt = TermuxX11Manager.profiles.first { it.id == "lxqt_desktop" }
    val xfce = TermuxX11Manager.profiles.first { it.id == "xfce4_desktop" }

    val lxqtEst = VmWorkspaceManager.estimateProfileResources(lxqt)
    val xfceEst = VmWorkspaceManager.estimateProfileResources(xfce)
    assertTrue(xfceEst.estimatedRamMb > lxqtEst.estimatedRamMb)
    assertTrue(VmWorkspaceManager.isLowRamForProfile(availableRamMb = 500L, estimatedRamMb = xfceEst.estimatedRamMb))
    assertFalse(VmWorkspaceManager.isLowRamForProfile(availableRamMb = 4096L, estimatedRamMb = xfceEst.estimatedRamMb))

    val freeStart = VmWorkspaceManager.canStartSession(lxqt.id, isProUser = false, availableRamMb = 4096L)
    assertTrue(freeStart.allowed)
    assertFalse(freeStart.lowRamWarning)

    VmWorkspaceManager.recordSessionStarted(lxqt, nowMs = 1_000L)
    val freeSecond = VmWorkspaceManager.canStartSession(xfce.id, isProUser = false, availableRamMb = 4096L)
    assertFalse(freeSecond.allowed)

    val proSecond = VmWorkspaceManager.canStartSession(xfce.id, isProUser = true, availableRamMb = 4096L)
    assertTrue(proSecond.allowed)
    VmWorkspaceManager.recordSessionStarted(xfce, nowMs = 2_000L)

    val proThird = VmWorkspaceManager.canStartSession("vnc_tiger", isProUser = true, availableRamMb = 4096L)
    assertFalse(proThird.allowed)
  }

  @Test
  fun commandPaletteIndexFindsModHubVmPanelAndGetKey() {
    val index = CommandPaletteEngine.buildIndex(
      language = AppLanguage.VI,
      appMode = AppMode.DEVELOPER,
    )

    val modHits = CommandPaletteEngine.search(index, "mod hub")
    assertTrue(
      modHits.any { it.target == CommandPaletteTarget.QuickAction(CommandPaletteActions.OPEN_MOD_HUB) },
    )

    val vmHits = CommandPaletteEngine.search(index, "vm panel")
    assertTrue(
      vmHits.any { it.target == CommandPaletteTarget.QuickAction(CommandPaletteActions.OPEN_VM_PANEL) },
    )

    val keyHits = CommandPaletteEngine.search(index, "link4m")
    assertTrue(
      keyHits.any { it.target == CommandPaletteTarget.QuickAction(CommandPaletteActions.OPEN_GET_KEY) },
    )
  }
}
