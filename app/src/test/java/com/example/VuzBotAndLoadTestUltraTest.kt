package com.example

import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.core.security.BotConnectorSummary
import com.example.data.local.SystemSettingsState
import com.example.data.model.AppLanguage
import com.example.data.remote.BotWebhookClient
import com.example.data.remote.NetworkStatus
import com.example.tools.CustomPyToolStore
import com.example.tools.LoadTestUltraEngine
import com.example.tools.LoadTestUltraSnapshot
import com.example.tools.PolicyEngine
import com.example.tools.PolicyRequest
import com.example.tools.PolicyTier
import com.example.tools.UltraCircuitState
import com.example.tools.UltraHttpMethod
import com.example.tools.UltraLoadConfig
import com.example.tools.UltraLoadPattern
import com.example.tools.VuzBotStatusSnapshot
import com.example.tools.VuzCliFailureKind
import com.example.tools.VuzCliStatusSnapshot
import com.example.tools.VuzCliSyncStatus
import com.example.tools.VuzScriptManager
import com.example.ui.components.VuzCliVersionCard
import com.example.ui.screens.LoadTestUltraPanel
import com.example.ui.screens.OnlineCenterScreen
import com.example.ui.screens.PyToolsHubPanel
import com.example.ui.theme.VuzToolTheme
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VuzBotAndLoadTestUltraTest {

  @get:Rule
  val composeRule = createComposeRule()

  private lateinit var server: MockWebServer

  @Before
  fun setUp() {
    VuzScriptManager.resetStatusForTesting()
    server = MockWebServer()
    server.start()
  }

  @After
  fun tearDown() {
    VuzScriptManager.resetStatusForTesting()
    server.shutdown()
  }

  @Test
  fun bundledVuzBotAndPyTools_verifyExactSha256AndMultiInstaller() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()

    val botAsset = VuzScriptManager.loadAndVerifyBundledBotAsset(ctx).getOrThrow()
    assertEquals("1.2.0", botAsset.version)
    assertEquals(VuzScriptManager.TARGET_BOT_PATH, botAsset.targetPath)
    assertEquals(botAsset.sha256, VuzScriptManager.sha256Hex(botAsset.scriptBytes))

    val pyTools = VuzScriptManager.loadAndVerifyBundledPyTools(ctx).getOrThrow()
    assertEquals(4, pyTools.size)
    val filenames = pyTools.map { it.first.filename }.toSet()
    assertEquals(setOf("lt_ultra.py", "net_probe.py", "sys_watchdog.py", "hash_vault.py"), filenames)
    pyTools.forEach { (entry, asset) ->
      assertEquals(entry.sha256, VuzScriptManager.sha256Hex(asset.scriptBytes))
    }

    val multiStdin = VuzScriptManager.buildVerifiedMultiInstallerStdin(
      listOf(botAsset) + pyTools.map { it.second },
    ).getOrThrow()
    assertTrue(multiStdin.contains(botAsset.sha256))
    assertTrue(multiStdin.contains("SHA256_MISMATCH"))

    // Tampered SHA-256 rejected in Kotlin before installer generation
    val tampered = VuzScriptManager.buildVerifiedMultiInstallerStdin(
      listOf(botAsset.copy(sha256 = "0".repeat(64))),
    )
    assertTrue(tampered.isFailure)
    assertTrue(tampered.exceptionOrNull() is SecurityException)

    // Python execution check if python3 is present
    if (isPython3Available()) {
      val tmpHome = Files.createTempDirectory("vuzbot_multi_install_").toFile()
      try {
        val targetBot = File(tmpHome, "bin/vuzbot")
        val localBot = botAsset.copy(targetPath = targetBot.absolutePath)
        val validScript = VuzScriptManager.buildVerifiedMultiInstallerStdin(listOf(localBot)).getOrThrow()
        val tamperedScript = validScript.replace(botAsset.sha256, "f".repeat(64))

        val badProc = ProcessBuilder("python3", "-W", "error", "-").apply {
          environment()["HOME"] = tmpHome.absolutePath
        }.start()
        badProc.outputStream.bufferedWriter().use { it.write(tamperedScript) }
        assertEquals(3, badProc.waitFor())
        assertFalse(targetBot.exists())

        val okProc = ProcessBuilder("python3", "-W", "error", "-").apply {
          environment()["HOME"] = tmpHome.absolutePath
          redirectErrorStream(true)
        }.start()
        okProc.outputStream.bufferedWriter().use { it.write(validScript) }
        val okOut = okProc.inputStream.bufferedReader().use { it.readText() }
        val okCode = okProc.waitFor()
        assertEquals("Installer failed: $okOut", 0, okCode)
        val outJson = JSONObject(okOut.trim())
        val installedPath = outJson.getJSONArray("items").getJSONObject(0).getString("path")
        val installedFile = File(installedPath)
        assertTrue("Expected file at $installedPath (targetBot=${targetBot.absolutePath}); out=$okOut", installedFile.exists())
        assertEquals(botAsset.sha256, VuzScriptManager.sha256Hex(installedFile.readBytes()))
      } finally {
        tmpHome.deleteRecursively()
      }
    }
  }

  @Test
  fun diagnoseCliFailure_detectsMissingOrOutdatedVuzBot() {
    val diag = VuzScriptManager.diagnoseCliFailure(
      command = "vuz --bot-version --json",
      stdout = """{"ok":false,"error":"VUZBOT_NOT_INSTALLED"}""",
      stderr = "",
      exitCode = 1,
    )
    assertNotNull(diag)
    assertEquals(VuzCliFailureKind.OUTDATED_OR_MISSING_BOT, diag!!.kind)
    assertTrue(diag.fixLabelVi.contains("VuzBot"))
  }

  @Test
  fun policyEngine_enforcesTiersForVuzBotAndPyTools() {
    listOf(
      "vuzbot --version",
      "vuzbot --status --json",
      "vuz --bot-version --json",
      "vuz --py-tools --json",
    ).forEach { cmd ->
      val dec = PolicyEngine.evaluate(PolicyRequest(cmd))
      assertFalse("Expected allowed: $cmd", dec.blocked)
      assertEquals("Expected T0: $cmd", PolicyTier.T0_READ_ONLY, dec.tier)
    }

    listOf(
      "vuzbot start",
      "vuzbot stop",
      "vuz --bot-start --json",
      "vuz --bot-stop --json",
      "vuz --bot-init",
    ).forEach { cmd ->
      val dec = PolicyEngine.evaluate(PolicyRequest(cmd))
      assertFalse("Expected allowed with approval: $cmd", dec.blocked)
      assertEquals("Expected T2: $cmd", PolicyTier.T2_APPROVAL_REQUIRED, dec.tier)
      assertTrue(dec.requiresApproval)
    }

    listOf("vuzbot console", "vuzbot run").forEach { cmd ->
      val dec = PolicyEngine.evaluate(PolicyRequest(cmd))
      assertTrue("Expected blocked interactive loop: $cmd", dec.blocked)
      assertEquals(PolicyTier.T3_BLOCKED, dec.tier)
    }
  }

  @Test
  fun botWebhookClient_signsHmacSha256AndQueriesGatewayEndpoints() = runBlocking {
    val secret = "super_hmac_secret_123"
    val fixedTs = 1700000000L
    val capturedSignatures = mutableListOf<String>()
    val capturedBodies = mutableListOf<String>()

    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        return when (request.path) {
          "/healthz" -> MockResponse().setResponseCode(200)
            .setBody("""{"ok":true,"version":"1.2.0","uptime":42}""")
          "/metrics" -> MockResponse().setResponseCode(200)
            .setBody("""{"ok":true,"version":"1.2.0","uptime":42,"counters":{"messages_in":7,"messages_out":6,"llm_calls":3,"llm_errors":0,"tools_run":2,"confirms_pending":1},"channels":["webhook","telegram"],"rate_limited_users":0}""")
          "/notify" -> {
            val rawBody = request.body.readUtf8()
            capturedSignatures.add(request.getHeader("X-Signature").orEmpty())
            capturedBodies.add(rawBody)
            MockResponse().setResponseCode(200).setBody("""{"ok":true,"sent":["telegram"]}""")
          }
          "/hook" -> {
            val rawBody = request.body.readUtf8()
            capturedSignatures.add(request.getHeader("X-Signature").orEmpty())
            capturedBodies.add(rawBody)
            MockResponse().setResponseCode(200).setBody("""{"ok":true,"replies":["VuzBot v1.2.0 healthy"]}""")
          }
          else -> MockResponse().setResponseCode(404)
        }
      }
    }

    val client = BotWebhookClient(OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build())
    val baseUrl = server.url("/").toString().trimEnd('/')

    val health = client.probeVuzBotHealth(baseUrl)
    assertTrue(health.success)
    assertTrue(health.message.contains("1.2.0"))

    val metrics = client.fetchVuzBotMetrics(baseUrl)
    assertTrue(metrics.ok)
    assertEquals(7L, metrics.messagesIn)
    assertEquals(2L, metrics.toolsRun)
    assertEquals(listOf("webhook", "telegram"), metrics.activeChannels)

    val notifyRes = client.sendVuzBotNotify(baseUrl, secret, "Alert test", tsOverride = fixedTs)
    assertTrue(notifyRes.success)

    val hookRes = client.askVuzBotHook(baseUrl, secret, "owner_1", "/status", tsOverride = fixedTs)
    assertTrue(hookRes.success)
    assertEquals("VuzBot v1.2.0 healthy", hookRes.message)

    assertEquals(2, capturedSignatures.size)
    capturedSignatures.forEachIndexed { idx, sigHeader ->
      val expectedSig = "sha256=" + BotWebhookClient.computeHmacSha256Hex(
        secret,
        fixedTs,
        capturedBodies[idx].toByteArray(StandardCharsets.UTF_8),
      )
      assertEquals(expectedSig, sigHeader)
    }
  }

  @Test
  fun customPyToolStore_savesSanitizesExtractsArgsAndDeletes() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("evil.sh.py", CustomPyToolStore.sanitizeFilename("../../evil.sh"))
    assertFalse(CustomPyToolStore.isValidPyFilename("../hack.py"))

    val samplePy = """
      #!/usr/bin/env python3
      ""${'"'}Sample diagnostic script for Vuz Tool.""${'"'}
      import argparse
      p = argparse.ArgumentParser()
      p.add_argument("--host", default="127.0.0.1", help="Target host")
      p.add_argument("--json", action="store_true", help="JSON output")
    """.trimIndent()

    val saved = CustomPyToolStore.saveCustomScript(
      ctx,
      "my_probe.py",
      samplePy.toByteArray(StandardCharsets.UTF_8),
    ).getOrThrow()

    assertEquals("my_probe.py", saved.filename)
    assertTrue(saved.summary.contains("Sample diagnostic"))
    assertEquals(2, saved.parsedArgs.size)
    assertEquals("--host", saved.parsedArgs[0].flags)
    assertEquals("127.0.0.1", saved.parsedArgs[0].defaultValue)

    assertTrue(CustomPyToolStore.listCustomTools(ctx).any { it.filename == "my_probe.py" })
    assertNotNull(CustomPyToolStore.readScriptBytes(ctx, "my_probe.py"))
    assertTrue(CustomPyToolStore.deleteCustomTool(ctx, "my_probe.py"))
    assertFalse(CustomPyToolStore.listCustomTools(ctx).any { it.filename == "my_probe.py" })
  }

  @Test
  fun loadTestUltraEngine_validatesPatternsRunsAndExportsReports() = runBlocking {
    val engine = LoadTestUltraEngine()

    // Validation rejections
    val noOwner = engine.run(
      UltraLoadConfig(
        targetUrl = server.url("/ok").toString(),
        authorizedHostAllowlist = listOf("127.0.0.1", "localhost"),
        ownerAuthorizationConfirmed = false,
      ),
      skipPreflight = true,
    )
    assertEquals("VALIDATION_REJECTED", noOwner.stopReason)
    assertNotNull(noOwner.validationError)

    val noHttpsExternal = LoadTestUltraEngine.validateConfig(
      UltraLoadConfig(
        targetUrl = "http://example.com/test",
        authorizedHostAllowlist = listOf("example.com"),
        ownerAuthorizationConfirmed = true,
      ),
    )
    assertFalse(noHttpsExternal.first)

    // Pattern curve math
    UltraLoadPattern.entries.forEach { pat ->
      val cfg = UltraLoadConfig(
        targetUrl = "http://127.0.0.1:8790/healthz",
        authorizedHostAllowlist = listOf("127.0.0.1"),
        ownerAuthorizationConfirmed = true,
        pattern = pat,
        workers = 12,
        durationSeconds = 10,
      )
      val w = LoadTestUltraEngine.computeTargetWorkers(cfg, 4.0)
      assertTrue("Workers for $pat must be >= 1", w >= 1)
    }

    // Successful run + metrics + reports
    val okHits = AtomicInteger(0)
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        return when (request.path) {
          "/ok" -> {
            okHits.incrementAndGet()
            MockResponse().setResponseCode(200).setBody("""{"ok":true}""")
          }
          "/fail503" -> MockResponse().setResponseCode(503).setBody("overloaded")
          else -> MockResponse().setResponseCode(200)
        }
      }
    }

    val okSnap = engine.run(
      UltraLoadConfig(
        targetUrl = server.url("/ok").toString(),
        authorizedHostAllowlist = listOf("127.0.0.1", "localhost"),
        ownerAuthorizationConfirmed = true,
        method = UltraHttpMethod.POST,
        pattern = UltraLoadPattern.RAMP_UP,
        workers = 3,
        durationSeconds = 1,
        rateLimitRps = 25.0,
        jsonBody = """{"ping":1}""",
      ),
      skipPreflight = false,
    )
    assertTrue(okSnap.totalRequests >= 1)
    assertTrue(okSnap.successRequests >= 1)
    assertEquals(12, okSnap.histogram.size)

    val jsonReport = LoadTestUltraEngine.exportJsonReport(okSnap)
    val parsed = JSONObject(jsonReport)
    assertEquals("4.0.0", parsed.getString("version"))
    assertTrue(LoadTestUltraEngine.exportCsvReport(okSnap).contains("p95_ms"))
    assertTrue(LoadTestUltraEngine.exportHtmlReport(okSnap).contains("LoadTest Ultra v4 Report"))
    assertTrue(LoadTestUltraEngine.formatVuzBotSummary(okSnap).contains("[LoadTest Ultra]"))

    // Circuit breaker trips on repeated 503s
    val cbSnap = engine.run(
      UltraLoadConfig(
        targetUrl = server.url("/fail503").toString(),
        authorizedHostAllowlist = listOf("127.0.0.1", "localhost"),
        ownerAuthorizationConfirmed = true,
        workers = 2,
        durationSeconds = 2,
        retries = 0,
        circuitBreakerEnabled = true,
        circuitFailureThreshold = 2,
      ),
      skipPreflight = true,
    )
    assertTrue(cbSnap.failedRequests >= 2)
    assertTrue(
      cbSnap.circuitState == UltraCircuitState.OPEN ||
        cbSnap.logs.any { it.contains("CircuitBreaker OPEN") },
    )
  }

  @Test
  @Config(qualifiers = "vi")
  fun ui_setupCardPyToolsHubAndLoadTestUltraRenderAndValidate() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    VuzScriptManager.setStatusForTesting(
      VuzCliStatusSnapshot(bundledVersion = "1.1.1", bundledSha256 = "a".repeat(64), installedVersion = "1.0.0", syncStatus = VuzCliSyncStatus.OUTDATED),
    )
    VuzScriptManager.setBotStatusForTesting(
      VuzBotStatusSnapshot(bundledVersion = "1.2.0", bundledSha256 = "b".repeat(64), installedVersion = "1.0.0", syncStatus = VuzCliSyncStatus.OUTDATED),
    )

    composeRule.setContent {
      VuzToolTheme {
        androidx.compose.foundation.layout.Column(
          modifier = Modifier.verticalScroll(rememberScrollState()),
        ) {
          VuzCliVersionCard(language = AppLanguage.VI, context = ctx, onShowBanner = {})
          LoadTestUltraPanel(language = AppLanguage.VI)
        }
      }
    }

    composeRule.onNodeWithTag("setup_center_update_vuz_button").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("setup_center_update_bot_button").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("setup_center_update_bundle_button").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("loadtest_ultra_pattern_row").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("loadtest_ultra_pattern_constant").assertIsDisplayed()
    composeRule.onNodeWithTag("loadtest_ultra_start_btn").performScrollTo().performClick()
    composeRule.onNodeWithText("Cần xác nhận quyền sở hữu", substring = true).performScrollTo().assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "vi")
  fun ui_pyToolsHubRendersAllBundledTools() {
    composeRule.setContent {
      VuzToolTheme {
        androidx.compose.foundation.layout.Column(
          modifier = Modifier.verticalScroll(rememberScrollState()),
        ) {
          PyToolsHubPanel(language = AppLanguage.VI, settings = SystemSettingsState())
        }
      }
    }
    composeRule.onNodeWithTag("py_tools_import_btn").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("py_tools_create_btn").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("py_tool_card_lt_ultra").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("py_tool_run_native_lt_ultra").assertIsDisplayed()
    composeRule.onNodeWithTag("py_tool_card_net_probe").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("py_tool_run_native_net_probe").assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "vi")
  fun ui_onlineCenterRendersLoadTestPyAndVuzBotControls() {
    composeRule.setContent {
      VuzToolTheme {
        OnlineCenterScreen(
          language = AppLanguage.VI,
          networkStatus = NetworkStatus(isOnline = true, transportLabel = "WIFI"),
          settings = SystemSettingsState(),
          speedTestRunning = false,
          speedTestResult = null,
          toolRunState = com.example.ui.ToolRunUiState(),
          botSummary = BotConnectorSummary(hasVuzBotSecret = true, vuzbotSecretMask = "****1234"),
          onRunSpeedTest = {},
          onRunNetworkTool = { _, _ -> },
        )
      }
    }

    composeRule.onNodeWithTag("online_tab_loadtest_py").assertIsDisplayed().performClick()
    composeRule.onNodeWithTag("online_center_list").performScrollToNode(hasTestTag("loadtest_ultra_url_input"))
    composeRule.onNodeWithTag("loadtest_ultra_url_input").assertIsDisplayed()

    composeRule.onNodeWithTag("online_tab_bot_webhook").performClick()
    composeRule.onNodeWithTag("online_center_list").performScrollToNode(hasTestTag("vuzbot_gateway_url_input"))
    composeRule.onNodeWithTag("vuzbot_gateway_url_input").assertIsDisplayed()
    composeRule.onNodeWithTag("online_center_list").performScrollToNode(hasTestTag("vuzbot_chat_input"))
    composeRule.onNodeWithTag("vuzbot_chat_input").assertIsDisplayed()
    composeRule.onNodeWithTag("vuzbot_chat_send_btn").assertIsDisplayed()
  }

  private fun isPython3Available(): Boolean {
    return runCatching {
      ProcessBuilder("python3", "--version").start().waitFor() == 0
    }.getOrDefault(false)
  }
}
