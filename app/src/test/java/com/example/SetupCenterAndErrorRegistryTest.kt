package com.example

import com.example.core.common.VuzErrorRegistry
import com.example.data.local.AppMode
import com.example.data.model.AppLanguage
import com.example.tools.SetupCenterEngine
import com.example.tools.SetupCheckState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupCenterAndErrorRegistryTest {

  @Test
  fun errorRegistry_looksUpAllStandardCodes_andRedactsAllSensitivePatterns() {
    for (code in listOf("VZ-1001", "VZ-2002", "VZ-2003", "VZ-3002", "VZ-3003", "VZ-4001", "VZ-4003", "VZ-4004", "VZ-6002")) {
      val d = VuzErrorRegistry.lookup(code)
      assertNotNull("Missing error code $code", d)
      assertTrue(VuzErrorRegistry.formatSummary(code, AppLanguage.VI).contains(code))
    }

    val dirtyLog = """
      Authorization: Bearer super_secret_token_99887766
      AIzaSyDummyGoogleKey1234567890abcd
      sk-proj-abc1234567890xyz
      ghp_1234567890abcdef123456
      vuzrt_abcdef1234567890
      eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ1c2VyMSJ9.sigValueHere
      X-Vuz-Session-Token: secret_local_session_999
      password=MySecretPassword!123
      user_email=private.tester@example.com
    """.trimIndent()

    val clean = VuzErrorRegistry.redactSecrets(dirtyLog)
    assertFalse(clean.contains("super_secret_token_99887766"))
    assertFalse(clean.contains("AIzaSyDummyGoogleKey1234567890abcd"))
    assertFalse(clean.contains("sk-proj-abc1234567890xyz"))
    assertFalse(clean.contains("ghp_1234567890abcdef123456"))
    assertFalse(clean.contains("vuzrt_abcdef1234567890"))
    assertFalse(clean.contains("eyJhbGciOiJIUzI1NiJ9"))
    assertFalse(clean.contains("secret_local_session_999"))
    assertFalse(clean.contains("MySecretPassword!123"))
    assertFalse(clean.contains("private.tester@example.com"))
    assertTrue(clean.contains("<REDACTED"))

    val report = VuzErrorRegistry.buildRedactedDiagnosticReport(
      appMode = AppMode.NORMAL,
      channel = "direct",
      isOnline = true,
      transportLabel = "WIFI",
      backendReachable = false,
      lastErrorOrStatus = "Bearer leaked_token_abcdef12",
      checklistLines = listOf("WARN [VZ-6002] email=owner@example.com"),
    )
    assertFalse(report.contains("leaked_token_abcdef12"))
    assertFalse(report.contains("owner@example.com"))
  }

  @Test
  fun setupCenter_hidesDeveloperOnlyItemsInNormalMode_andShowsThemInDeveloperMode() {
    val normalSnapshot = SetupCenterEngine.buildChecklist(
      appMode = AppMode.NORMAL,
      isOnline = true,
      backendReachable = true,
      backendUrl = "https://api.example.com",
      appLockConfigured = true,
      hasGoogleSignIn = true,
      lastCloudSyncAt = 1_700_000_000_000L,
      notificationsGranted = true,
      termuxInstalled = false,
      termuxRunCmdGranted = false,
      termuxServiceResolvable = false,
      localTokenConfigured = false,
      x11Installed = false,
      shizukuReady = false,
      shizukuInstalled = false,
    )
    assertEquals(4, normalSnapshot.totalCount)
    assertEquals(4, normalSnapshot.passedCount)
    assertEquals(100, normalSnapshot.completionPercent)
    assertTrue(normalSnapshot.items.none { it.developerOnly })

    val devSnapshot = SetupCenterEngine.buildChecklist(
      appMode = AppMode.DEVELOPER,
      isOnline = true,
      backendReachable = true,
      backendUrl = "https://api.example.com",
      appLockConfigured = true,
      hasGoogleSignIn = true,
      lastCloudSyncAt = 1_700_000_000_000L,
      notificationsGranted = true,
      termuxInstalled = false,
      termuxRunCmdGranted = false,
      termuxServiceResolvable = false,
      localTokenConfigured = false,
      x11Installed = false,
      shizukuReady = false,
      shizukuInstalled = false,
    )
    assertEquals(8, devSnapshot.totalCount)
    assertEquals(4, devSnapshot.passedCount)
    assertEquals(50, devSnapshot.completionPercent)
    val termuxItem = devSnapshot.items.first { it.id == "dev_termux" }
    assertEquals(SetupCheckState.FAIL, termuxItem.state)
    assertEquals("VZ-4001", termuxItem.errorCode)
    assertNotNull(termuxItem.jargon)
  }
}
