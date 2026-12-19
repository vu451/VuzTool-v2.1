package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.security.LocalBotConfig
import com.example.core.security.LocalBotConfigStore
import com.example.data.remote.BotErrorKind
import com.example.data.remote.BotResult
import com.example.data.remote.BotWebhookClient
import com.example.data.remote.LocalBotClient
import com.example.security.VuzLogger
import com.example.tools.PolicyEngine
import com.example.tools.PolicyRequest
import com.example.tools.PolicyTier
import com.example.tools.TelegramNotifier
import com.example.tools.VzBotTermuxController
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VzBotLocalServerTest {

  private lateinit var server: MockWebServer
  private lateinit var client: LocalBotClient

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    client = LocalBotClient(baseHostOverride = "127.0.0.1")
    TelegramNotifier.clearThrottleCacheForTest()
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  @Test
  fun health_parsesSuccessResponse() = runBlocking {
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .setBody("""{"ok":true,"bot_running":true,"uptime_sec":125,"port":${server.port},"version":"1.0.0"}"""),
    )

    val res = client.health(server.port)
    assertTrue(res is BotResult.Success)
    val data = (res as BotResult.Success).data
    assertTrue(data.ok)
    assertTrue(data.botRunning)
    assertEquals(125L, data.uptimeSec)
    assertEquals("1.0.0", data.version)

    val req = server.takeRequest()
    assertEquals("GET", req.method)
    assertEquals("/health", req.path)
  }

  @Test
  fun status_sendsSecretHeaderAndParsesMetrics() = runBlocking {
    val secret = "s3cr3t-value-long-enough-123456"
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .setBody(
          """
          {
            "ok": true,
            "version": "1.0.0",
            "uptime_sec": 42,
            "bot_running": true,
            "bot_error": null,
            "port": ${server.port},
            "ram": {"total_mb": 7800, "available_mb": 3200, "used_percent": 59.0},
            "disk": {"total_gb": 110.5, "free_gb": 48.2, "used_percent": 56.4},
            "battery": {"available": true, "percentage": 84, "status": "CHARGING", "plugged": "PLUGGED_AC"},
            "loadavg": [1.2, 0.9, 0.7],
            "router_9": {"reachable": true, "http": 200}
          }
          """.trimIndent(),
        ),
    )

    val res = client.status(server.port, secret)
    assertTrue(res is BotResult.Success)
    val data = (res as BotResult.Success).data
    assertEquals(7800L, data.ram?.totalMb)
    assertEquals(48.2, data.disk?.freeGb ?: 0.0, 0.01)
    assertTrue(data.battery.available)
    assertEquals(84, data.battery.percentage)
    assertEquals(3, data.loadAvg.size)
    assertTrue(data.router9.reachable)
    assertEquals(200, data.router9.httpCode)
    assertEquals("", data.botError)

    val req = server.takeRequest()
    assertEquals(secret, req.getHeader(LocalBotClient.HEADER_SECRET))
    assertEquals("/status", req.path)
  }

  @Test
  fun notify_dryRunAndRealSend() = runBlocking {
    val secret = "secret-key-for-notify-0123456789"
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .setBody("""{"ok":true,"dry_run":true,"targets":1,"chars":11}"""),
    )
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .setBody("""{"ok":true,"sent":1,"failed":0}"""),
    )

    val dry = client.notify(server.port, secret, "Hello world", chatId = "123456789", dryRun = true)
    assertTrue(dry is BotResult.Success)
    val dryData = (dry as BotResult.Success).data
    assertTrue(dryData.dryRun)
    assertEquals(1, dryData.targets)

    val dryReq = server.takeRequest()
    val dryJson = JSONObject(dryReq.body.readUtf8())
    assertEquals("Hello world", dryJson.getString("text"))
    assertEquals(123456789L, dryJson.getLong("chat_id"))
    assertTrue(dryJson.getBoolean("dry_run"))
    assertEquals(secret, dryReq.getHeader(LocalBotClient.HEADER_SECRET))

    val real = client.notify(server.port, secret, "Alert test", dryRun = false)
    assertTrue(real is BotResult.Success)
    val realData = (real as BotResult.Success).data
    assertFalse(realData.dryRun)
    assertEquals(1, realData.sent)
    assertEquals(0, realData.failed)
  }

  @Test
  fun updateConfig_parsesRestartRequired() = runBlocking {
    val secret = "secret-key-for-config-0123456789"
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .setBody("""{"ok":true,"updated":["BOT_TOKEN","ALLOWED_CHAT_IDS","LOCAL_PORT"],"restart_required":true}"""),
    )

    val res = client.updateConfig(
      port = server.port,
      secret = secret,
      botToken = "1234567:ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456",
      allowedChatIds = "111, 222;333",
      newLocalPort = 8766,
    )
    assertTrue(res is BotResult.Success)
    val data = (res as BotResult.Success).data
    assertTrue(data.restartRequired)
    assertEquals(listOf("BOT_TOKEN", "ALLOWED_CHAT_IDS", "LOCAL_PORT"), data.updated)

    val req = server.takeRequest()
    val body = JSONObject(req.body.readUtf8())
    assertEquals(3, body.getJSONArray("ALLOWED_CHAT_IDS").length())
    assertEquals(8766, body.getInt("LOCAL_PORT"))
  }

  @Test
  fun logsAndShutdown_workProperly() = runBlocking {
    val secret = "secret-key-for-logs-0123456789"
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .setBody("""{"ok":true,"lines":["line 1","line 2"]}"""),
    )
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .setBody("""{"ok":true}"""),
    )

    val logsRes = client.logs(server.port, secret, lines = 25)
    assertTrue(logsRes is BotResult.Success)
    assertEquals(listOf("line 1", "line 2"), (logsRes as BotResult.Success).data.lines)
    assertEquals("/logs?lines=25", server.takeRequest().path)

    val stopRes = client.shutdown(server.port, secret)
    assertTrue(stopRes is BotResult.Success)
    assertTrue((stopRes as BotResult.Success).data)
    assertEquals("/shutdown", server.takeRequest().path)
  }

  @Test
  fun httpErrorMapping_returnsVietnameseMessages() = runBlocking {
    val secret = "secret-key-errors-0123456789"
    server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"Unauthorized"}"""))
    server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":"No secret"}"""))
    server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"Invalid chat_id"}"""))
    server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"Not allowed"}"""))
    server.enqueue(MockResponse().setResponseCode(502).setBody("""{"error":"Bad Gateway"}"""))

    val e401 = client.status(server.port, secret) as BotResult.Error
    assertEquals(BotErrorKind.INVALID_SECRET, e401.kind)
    assertTrue(e401.message.contains("Sai Local API Secret"))

    val e503 = client.status(server.port, secret) as BotResult.Error
    assertEquals(BotErrorKind.SERVER_NO_SECRET, e503.kind)
    assertTrue(e503.message.contains("503"))

    val e400 = client.notify(server.port, secret, "hi") as BotResult.Error
    assertEquals(BotErrorKind.BAD_REQUEST, e400.kind)
    assertTrue(e400.message.contains("Invalid chat_id"))

    val e403 = client.notify(server.port, secret, "hi") as BotResult.Error
    assertEquals(BotErrorKind.FORBIDDEN, e403.kind)
    assertTrue(e403.message.contains("Not allowed"))

    val e502 = client.notify(server.port, secret, "hi") as BotResult.Error
    assertEquals(BotErrorKind.TELEGRAM_ERROR, e502.kind)
    assertTrue(e502.message.contains("Telegram"))
  }

  @Test
  fun malformedJson_andValidationErrors() = runBlocking {
    server.enqueue(MockResponse().setResponseCode(200).setBody("not-json"))
    val badJson = client.health(server.port) as BotResult.Error
    assertEquals(BotErrorKind.INVALID_JSON, badJson.kind)

    val badPort = client.health(20128) as BotResult.Error
    assertEquals(BotErrorKind.INVALID_PORT, badPort.kind)

    val missingSecret = client.status(server.port, "   ") as BotResult.Error
    assertEquals(BotErrorKind.MISSING_SECRET, missingSecret.kind)

    val nonLoopbackClient = LocalBotClient(baseHostOverride = "example.com")
    val blockedHost = nonLoopbackClient.health(8765) as BotResult.Error
    assertEquals(BotErrorKind.BAD_REQUEST, blockedHost.kind)
  }

  @Test
  fun timeout_returnsTimeoutError() = runBlocking {
    server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
    val res = client.health(server.port) as BotResult.Error
    assertEquals(BotErrorKind.TIMEOUT, res.kind)
    assertTrue(res.message.contains("Hết thời gian chờ"))
  }

  @Test
  fun config_masksSecretsAndRejectsReservedPort() = runBlocking {
    val rawToken = "123456789:ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    val rawSecret = "super_secret_local_api_value_987654321"
    val cfg = LocalBotConfig(
      botToken = rawToken,
      allowedChatIds = "111, 222",
      localPort = 8765,
      localApiSecret = rawSecret,
      telegramAlertsEnabled = true,
    )
    assertFalse(cfg.toString().contains(rawToken))
    assertFalse(cfg.toString().contains(rawSecret))
    assertTrue(cfg.toString().contains("hasToken=true"))
    assertTrue(cfg.toString().contains("hasSecret=true"))

    assertFalse(LocalBotConfig.isValidPort(20128))
    assertFalse(LocalBotConfig.isValidPort(80))
    assertFalse(LocalBotConfig.isValidPort(70000))
    assertTrue(LocalBotConfig.isValidPort(8765))

    val gen1 = LocalBotConfig.generateSecureSecret(32)
    val gen2 = LocalBotConfig.generateSecureSecret(32)
    assertTrue(gen1.length >= 32)
    assertNotEquals(gen1, gen2)

    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val store = LocalBotConfigStore(ctx)
    store.clearAll()
    store.saveConfig(
      botToken = rawToken,
      allowedChatIds = "111,222",
      localPort = 8765,
      localApiSecret = rawSecret,
      telegramAlertsEnabled = true,
    )
    val summary = store.getSummary()
    assertTrue(summary.hasBotToken)
    assertTrue(summary.hasLocalApiSecret)
    assertFalse(summary.botTokenMask.contains(rawToken))
    assertFalse(summary.localApiSecretMask.contains(rawSecret))
    assertNotNull(summary.localApiSecretMask)

    val loaded = store.getConfig()
    assertEquals(rawToken, loaded.botToken)
    assertEquals(rawSecret, loaded.localApiSecret)
    assertEquals("111,222", loaded.allowedChatIds)
    assertTrue(loaded.telegramAlertsEnabled)
    store.clearAll()
  }

  @Test
  fun telegramNotifier_deduplicatesWithin30Seconds() {
    val msg = "OTA update failed: checksum mismatch"
    assertTrue(TelegramNotifier.shouldSend(msg, nowMs = 100_000L))
    assertFalse(TelegramNotifier.shouldSend(msg, nowMs = 115_000L))
    assertFalse(TelegramNotifier.shouldSend(msg, nowMs = 129_999L))
    assertTrue(TelegramNotifier.shouldSend(msg, nowMs = 130_001L))
    assertTrue(TelegramNotifier.shouldSend("Different message", nowMs = 130_005L))
    assertFalse(TelegramNotifier.shouldSend("   ", nowMs = 130_010L))
  }

  @Test
  fun vuzLogger_redactsTelegramTokenAndLocalSecret() {
    val raw = "POST X-Local-Secret: mysecret1234567890 bot_token=12345678:ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 local_api_secret=abcdef1234567890"
    val redacted = VuzLogger.redact(raw)
    assertFalse(redacted.contains("mysecret1234567890"))
    assertFalse(redacted.contains("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"))
    assertFalse(redacted.contains("abcdef1234567890"))
    assertTrue(redacted.contains("[REDACTED]"))
  }

  @Test
  fun termuxController_validatesAllowedKeysAndRejectsInjection() {
    assertTrue(VzBotTermuxController.validateSetEnvInput("BOT_TOKEN", "123456:valid_token").first)
    assertTrue(VzBotTermuxController.validateSetEnvInput("ALLOWED_CHAT_IDS", "12345,67890").first)
    assertTrue(VzBotTermuxController.validateSetEnvInput("LOCAL_PORT", "8765").first)
    assertTrue(VzBotTermuxController.validateSetEnvInput("LOCAL_API_SECRET", "abcdefghijklmnop1234").first)

    assertFalse(VzBotTermuxController.validateSetEnvInput("PATH", "/evil").first)
    assertFalse(VzBotTermuxController.validateSetEnvInput("BOT_TOKEN", "abc\nwhoami").first)
    assertFalse(VzBotTermuxController.validateSetEnvInput("BOT_TOKEN", "abc\rwhoami").first)
    assertFalse(VzBotTermuxController.validateSetEnvInput("LOCAL_API_SECRET", "short").first)
    assertFalse(VzBotTermuxController.validateSetEnvInput("LOCAL_PORT", "20128").first)
    assertFalse(VzBotTermuxController.validateSetEnvInput("LOCAL_PORT", "80").first)
  }

  @Test
  fun policyEngine_allowsVzBotCommandsWithProperTiers() {
    val statusDecision = PolicyEngine.evaluate(PolicyRequest("vzbot-status"))
    assertTrue(statusDecision.allowed)
    assertFalse(statusDecision.blocked)
    assertEquals(PolicyTier.T0_READ_ONLY, statusDecision.tier)

    val logsDecision = PolicyEngine.evaluate(PolicyRequest("vzbot-logs 50"))
    assertTrue(logsDecision.allowed)
    assertFalse(logsDecision.blocked)
    assertEquals(PolicyTier.T0_READ_ONLY, logsDecision.tier)

    for (cmd in listOf("vzbot-on", "vzbot-off", "vzbot-config show-config")) {
      val d = PolicyEngine.evaluate(PolicyRequest(cmd))
      assertTrue("$cmd should be allowed", d.allowed)
      assertFalse("$cmd should not be blocked", d.blocked)
      assertEquals("$cmd tier", PolicyTier.T2_APPROVAL_REQUIRED, d.tier)
      assertTrue("$cmd requires approval", d.requiresApproval)
    }
  }

  @Test
  fun detectTelegramChatId_extractsIdsAndHandlesEmptyOrInvalidToken() = runBlocking {
    val tgClient = BotWebhookClient(telegramApiBase = server.url("/").toString().trimEnd('/'))
    val token = "12345678:ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

    // 1. Success with deduplicated chat IDs (newest first)
    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"ok":true,"result":{"id":999,"username":"my_vuz_bot","first_name":"Vuz"}}""",
      ),
    )
    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"ok":true,"result":[{"message":{"chat":{"id":111222333}}},{"message":{"chat":{"id":444555666}}},{"edited_message":{"chat":{"id":111222333}}}]}""",
      ),
    )
    val okRes = tgClient.detectTelegramChatId(token)
    assertTrue(okRes.success)
    assertEquals("my_vuz_bot", okRes.botUsername)
    assertEquals(listOf("111222333", "444555666"), okRes.chatIds)

    // 2. Empty updates asks user to send /start
    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"ok":true,"result":{"id":999,"username":"my_vuz_bot","first_name":"Vuz"}}""",
      ),
    )
    server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"result":[]}"""))
    val emptyRes = tgClient.detectTelegramChatId(token)
    assertTrue(emptyRes.success)
    assertTrue(emptyRes.chatIds.isEmpty())
    assertTrue(emptyRes.message.contains("/start"))

    // 3. Invalid token sanitizes secret in error message
    server.enqueue(
      MockResponse().setResponseCode(401).setBody("""{"ok":false,"description":"Unauthorized $token"}"""),
    )
    val badRes = tgClient.detectTelegramChatId(token)
    assertFalse(badRes.success)
    assertFalse(badRes.message.contains(token))
  }
}
