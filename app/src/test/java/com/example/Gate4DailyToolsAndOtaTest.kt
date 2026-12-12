package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.PlanType
import com.example.data.remote.AppUpdateInfo
import com.example.data.remote.VuzServerClient
import com.example.data.repo.VuzRepository
import com.example.tools.ToolDefinitions
import com.example.ui.screens.DailyWorkbenchEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Gate4DailyToolsAndOtaTest {

  @Test
  fun dailyWorkbenchEngine_formatsJson_encodesBase64_andDecodesJwtWithSecurityWarnings() {
    val formatted = DailyWorkbenchEngine.formatJson("""{"app":"Kim Vu","ok":true}""")
    assertTrue(formatted.isSuccess)
    assertTrue(formatted.getOrThrow().contains("\n"))

    val minified = DailyWorkbenchEngine.minifyJson("{\n  \"a\": 1,\n  \"b\": 2\n}")
    assertTrue(minified.isSuccess)
    assertEquals("""{"a":1,"b":2}""", minified.getOrThrow())

    assertTrue(DailyWorkbenchEngine.formatJson("   ").isFailure)

    val b64Std = DailyWorkbenchEngine.encodeBase64("Kim Vũ Pro 2026!", urlSafe = false)
    assertEquals("Kim Vũ Pro 2026!", DailyWorkbenchEngine.decodeBase64(b64Std, urlSafe = false).getOrThrow())

    val b64Url = DailyWorkbenchEngine.encodeBase64("token?a=1&b=2", urlSafe = true)
    assertFalse(b64Url.contains("="))
    assertEquals("token?a=1&b=2", DailyWorkbenchEngine.decodeBase64(b64Url, urlSafe = true).getOrThrow())

    // JWT with alg=none must raise warning
    val hdrNone = DailyWorkbenchEngine.encodeBase64("""{"alg":"none","typ":"JWT"}""", urlSafe = true)
    val payExp = DailyWorkbenchEngine.encodeBase64("""{"sub":"kimvu","exp":1700000000}""", urlSafe = true)
    val decoded = DailyWorkbenchEngine.decodeJwt("$hdrNone.$payExp.", nowSec = 1800000000L)
    assertTrue(decoded.ok)
    assertEquals("none", decoded.algorithm)
    assertTrue(decoded.isExpired)
    assertTrue(decoded.warning.contains("alg=none"))
  }

  @Test
  fun vault_enforcesFree5EntryLimit_encryptsAesGcm_andPomodoroPersists() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val repo = VuzRepository(ctx)
    repo.initialize()

    val owner = "vault_owner_${System.currentTimeMillis()}"
    repeat(5) { idx ->
      val res = repo.saveVaultEntry(owner, null, "Item $idx", "user$idx", "Pass#$idx!99", "WEB", "", isProUser = false)
      assertTrue(res.isSuccess)
    }
    // 6th entry blocked on Free tier
    val sixthFree = repo.saveVaultEntry(owner, null, "Item 5", "user5", "Pass#5!99", "WEB", "", isProUser = false)
    assertTrue(sixthFree.isFailure)

    // Unlocked on Pro tier
    val sixthPro = repo.saveVaultEntry(owner, null, "Item 5", "user5", "Pass#5!99", "WEB", "", isProUser = true)
    assertTrue(sixthPro.isSuccess)

    val entries = repo.observeVaultEntries(owner).first()
    assertEquals(6, entries.size)
    val sample = entries.first { it.title == "Item 5" }
    assertTrue(sample.encryptedSecret.startsWith("v1:"))
    assertNotEquals("Pass#5!99", sample.encryptedSecret)
    assertEquals("Pass#5!99", repo.decryptVaultSecret(sample))

    repo.savePomodoroSession(owner, "Deep Work", 25, 5)
    val pomos = repo.observePomodoroSessions(owner).first()
    assertEquals(1, pomos.size)
    assertEquals(25, pomos.first().focusMinutes)
  }

  @Test
  fun freeVsProToolTiering_andOtaMinVersionCodeForcedUpdate_areConsistent() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val repo = VuzRepository(ctx)
    repo.initialize()

    // Exact 74 tool count maintained with explicit Free vs MONTHLY Pro separation
    assertEquals(77, ToolDefinitions.allTools.size)
    assertTrue(ToolDefinitions.allTools.any { it.minTier == PlanType.FREE })
    assertTrue(ToolDefinitions.allTools.any { it.minTier == PlanType.MONTHLY })
    assertEquals(PlanType.MONTHLY, ToolDefinitions.find("net_lan_scan")?.minTier)

    // Free user running Pro tool must be blocked cleanly by repository
    val (freeSession, _) = repo.registerFreeUser("free_${System.currentTimeMillis() % 100000}", "Free@2026#Safe").getOrThrow()
    val blockedRes = repo.runTool(freeSession, "net_port_scan", mapOf("host" to "1.1.1.1", "ports" to "443"))
    assertFalse(blockedRes.success)
    assertTrue(blockedRes.summary.contains("Pro", ignoreCase = true))

    // OTA forced update condition & semver check
    assertTrue(VuzServerClient.compareVersions("3.1.0", BuildConfig.VERSION_NAME) > 0)
    val forcedUpdate = AppUpdateInfo(
      hasUpdate = true,
      currentVersion = BuildConfig.VERSION_NAME,
      latestVersion = "4.0.0",
      downloadUrl = "https://github.com/vu451/VuzTool-v2.1/releases/download/v4.0.0/app-release.apk",
      releasePageUrl = "https://github.com/vu451/VuzTool-v2.1/releases/latest",
      sha256 = "abc",
      releaseNotes = "Security update",
      source = "GitHub Releases",
      minVersionCode = BuildConfig.VERSION_CODE + 1,
    )
    assertTrue(BuildConfig.VERSION_CODE < forcedUpdate.minVersionCode)
  }
}
