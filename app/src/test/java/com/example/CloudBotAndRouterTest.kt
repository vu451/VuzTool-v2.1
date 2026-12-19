package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.security.CloudBotConfig
import com.example.core.security.CloudBotConfigStore
import com.example.core.security.NotifyChannel
import com.example.data.remote.CloudBotClient
import com.example.data.remote.CloudErrorKind
import com.example.data.remote.CloudResult
import com.example.security.VuzLogger
import com.example.tools.NotificationRouter
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudBotAndRouterTest {

  private lateinit var server: MockWebServer
  private lateinit var testClient: CloudBotClient
  private lateinit var baseUrl: String

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    baseUrl = server.url("/").toString().trimEnd('/')
    testClient = CloudBotClient(allowInsecureForTest = true)
    NotificationRouter.clearThrottleCacheForTest()
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  @Test
  fun enforcesHttpsInProductionClient() = runBlocking {
    val prodClient = CloudBotClient(allowInsecureForTest = false)
    val err = prodClient.health("http://vz-bot.example.workers.dev") as CloudResult.Error
    assertEquals(CloudErrorKind.INVALID_URL, err.kind)
    assertTrue(err.message.contains("https://"))

    val emptyErr = prodClient.health("   ") as CloudResult.Error
    assertEquals(CloudErrorKind.INVALID_URL, emptyErr.kind)
  }

  @Test
  fun healthAndClaimPair_successStripsDash() = runBlocking {
    server.enqueue(
      MockResponse().setResponseCode(200).setBody("""{"ok":true,"name":"vz-cloud-bot","version":"1.0.0"}"""),
    )
    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"ok":true,"token":"vz_testTokenSecretValue0123456789ABCDEF","device_id":"abc123","device_name":"Pixel 8"}""",
      ),
    )

    val h = testClient.health(baseUrl) as CloudResult.Success
    assertTrue(h.data.ok)
    assertEquals("vz-cloud-bot", h.data.name)
    assertEquals("1.0.0", h.data.version)

    val claim = testClient.claimPair(baseUrl, "1234-5678", "Pixel 8") as CloudResult.Success
    assertEquals("abc123", claim.data.deviceId)
    assertEquals("Pixel 8", claim.data.deviceName)
    assertTrue(claim.data.token.startsWith("vz_"))

    server.takeRequest() // health
    val claimReq = server.takeRequest()
    assertEquals("/api/pair/claim", claimReq.path)
    val body = JSONObject(claimReq.body.readUtf8())
    assertEquals("12345678", body.getString("code"))
    assertEquals("Pixel 8", body.getString("device_name"))
  }

  @Test
  fun claimPair_handles400_409_429() = runBlocking {
    server.enqueue(MockResponse().setResponseCode(400).setBody("""{"ok":false,"error":"Mã sai hoặc đã hết hạn"}"""))
    server.enqueue(MockResponse().setResponseCode(409).setBody("""{"ok":false,"error":"Tối đa 5 thiết bị, hãy /unpair bớt."}"""))
    server.enqueue(MockResponse().setResponseCode(429).setBody("""{"ok":false,"error":"Thử quá nhiều lần, đợi 1 phút."}"""))

    val e400 = testClient.claimPair(baseUrl, "1111-2222", "Phone") as CloudResult.Error
    assertEquals(CloudErrorKind.BAD_REQUEST, e400.kind)
    assertTrue(e400.message.contains("Mã sai"))

    val e409 = testClient.claimPair(baseUrl, "1111-2222", "Phone") as CloudResult.Error
    assertEquals(CloudErrorKind.DEVICE_LIMIT, e409.kind)
    assertTrue(e409.message.contains("5 thiết bị"))

    val e429 = testClient.claimPair(baseUrl, "1111-2222", "Phone") as CloudResult.Error
    assertEquals(CloudErrorKind.RATE_LIMITED, e429.kind)
    assertTrue(e429.message.contains("Đợi 1 phút"))
  }

  @Test
  fun me_retriesOnKvLagAndHandlesRevoked401() = runBlocking {
    val token = "vz_retryTokenSecretValue0123456789ABCDEF"
    server.enqueue(MockResponse().setResponseCode(401).setBody("""{"ok":false,"error":"token sai"}"""))
    server.enqueue(MockResponse().setResponseCode(401).setBody("""{"ok":false,"error":"token sai"}"""))
    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"ok":true,"device":{"name":"Redmi Note","id":"f00baa"},"model":"openrouter/free","quota":{"used":7,"limit":40}}""",
      ),
    )

    val retried = testClient.fetchMeWithRetry(baseUrl, token, maxAttempts = 3, delayMs = 10L)
    assertTrue(retried is CloudResult.Success)
    val me = (retried as CloudResult.Success).data
    assertEquals("Redmi Note", me.deviceName)
    assertEquals("f00baa", me.deviceId)
    assertEquals("openrouter/free", me.model)
    assertEquals(7, me.quotaUsed)
    assertEquals(40, me.quotaLimit)

    // Revoked 401
    server.enqueue(MockResponse().setResponseCode(401).setBody("""{"ok":false,"error":"token sai hoặc đã bị thu hồi"}"""))
    val revoked = testClient.me(baseUrl, token) as CloudResult.Error
    assertEquals(CloudErrorKind.UNAUTHORIZED, revoked.kind)
    assertTrue(revoked.message.contains("bị thu hồi"))
  }

  @Test
  fun ask_returnsReplyAndPreservesExact502Reply() = runBlocking {
    val token = "vz_askTokenSecretValue0123456789ABCDEF"
    val aiReply502 = "⏳ AI free đang quá tải hoặc hết hạn mức (OpenRouter free). Thử lại sau ít phút."
    server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"reply":"Xin chào! Tôi có thể giúp gì?"}"""))
    server.enqueue(MockResponse().setResponseCode(502).setBody("""{"ok":false,"reply":"$aiReply502"}"""))

    val ok = testClient.ask(baseUrl, token, "Chào bạn") as CloudResult.Success
    assertTrue(ok.data.ok)
    assertEquals("Xin chào! Tôi có thể giúp gì?", ok.data.reply)
    val req = server.takeRequest()
    assertEquals("Bearer $token", req.getHeader("Authorization"))

    val err502 = testClient.ask(baseUrl, token, "Hỏi tiếp") as CloudResult.Error
    assertEquals(CloudErrorKind.AI_ERROR, err502.kind)
    assertEquals(502, err502.httpCode)
    assertEquals(aiReply502, err502.reply)
    assertEquals(aiReply502, err502.message)
  }

  @Test
  fun notifyAndUnpair_workCorrectly() = runBlocking {
    val token = "vz_notifyTokenSecretValue0123456789ABCDEF"
    server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
    server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))

    val n = testClient.notify(baseUrl, token, "Test alert") as CloudResult.Success
    assertTrue(n.data)
    assertEquals("/api/notify", server.takeRequest().path)

    val u = testClient.unpair(baseUrl, token) as CloudResult.Success
    assertTrue(u.data)
    assertEquals("/api/unpair", server.takeRequest().path)
  }

  @Test
  fun configStore_encryptsTokenAndMasksToString() = runBlocking {
    val rawToken = "vz_superSecretCloudToken9876543210ABCDEF"
    val cfg = CloudBotConfig(
      baseUrl = "https://vz-bot.example.workers.dev",
      token = rawToken,
      deviceId = "d1e2f3",
      deviceName = "TestPhone",
      notifyChannel = NotifyChannel.BOTH,
    )
    assertFalse(cfg.toString().contains(rawToken))
    assertEquals("1234-5678", CloudBotConfig.formatPairingCode("12345678"))
    assertEquals("1234-5678", CloudBotConfig.formatPairingCode("1234-5678abc9"))

    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val store = CloudBotConfigStore(ctx)
    store.clearAll()
    store.savePairedDevice(
      baseUrl = "https://vz-bot.example.workers.dev",
      token = rawToken,
      deviceId = "d1e2f3",
      deviceName = "TestPhone",
    )
    store.setNotifyChannel(NotifyChannel.CLOUD)

    val sum = store.getSummary()
    assertTrue(sum.isPaired)
    assertFalse(sum.tokenMask.contains(rawToken))
    assertEquals(NotifyChannel.CLOUD, sum.notifyChannel)

    val loaded = store.getConfig()
    assertEquals(rawToken, loaded.token)
    assertEquals("d1e2f3", loaded.deviceId)

    // clearPairing keeps baseUrl & channel
    store.clearPairing()
    val afterClear = store.getSummary()
    assertFalse(afterClear.isPaired)
    assertEquals("https://vz-bot.example.workers.dev", afterClear.baseUrl)
    assertEquals(NotifyChannel.CLOUD, afterClear.notifyChannel)
    store.clearAll()
  }

  @Test
  fun loggerRedactsVzTokensAndRouterDeduplicates() {
    val token = "vz_secretTokenShouldNeverLeak0123456789"
    val redacted = VuzLogger.redact("Authorization: Bearer $token raw=$token")
    assertFalse(redacted.contains(token))
    assertTrue(redacted.contains("REDACTED"))

    assertEquals(true to false, NotificationRouter.resolveTargets(NotifyChannel.CLOUD))
    assertEquals(false to true, NotificationRouter.resolveTargets(NotifyChannel.TERMUX_LOCAL))
    assertEquals(true to true, NotificationRouter.resolveTargets(NotifyChannel.BOTH))
    assertEquals(false to false, NotificationRouter.resolveTargets(NotifyChannel.OFF))

    assertTrue(NotificationRouter.shouldSendCloud("Alert A", nowMs = 10_000L))
    assertFalse(NotificationRouter.shouldSendCloud("Alert A", nowMs = 25_000L))
    assertTrue(NotificationRouter.shouldSendCloud("Alert A", nowMs = 40_001L))
  }
}
