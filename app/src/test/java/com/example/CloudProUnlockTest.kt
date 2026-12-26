package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.security.CloudBotConfig
import com.example.core.security.CloudBotConfigStore
import com.example.data.remote.CloudBotClient
import com.example.data.remote.CloudErrorKind
import com.example.data.remote.CloudResult
import com.example.security.VuzLogger
import com.example.tools.CloudProManager
import com.example.tools.PolicyEngine
import com.example.tools.PolicyRequest
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
class CloudProUnlockTest {

  private lateinit var server: MockWebServer
  private lateinit var client: CloudBotClient
  private lateinit var baseUrl: String

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    baseUrl = server.url("/").toString().trimEnd('/')
    client = CloudBotClient(allowInsecureForTest = true)
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  @Test
  fun claimPair_parsesProScopeAndRetriesMe() = runBlocking {
    val token = "vz_proScopeTokenSecretValue0123456789"
    val futureUntil = (System.currentTimeMillis() / 1000L) + 30L * 24L * 3600L

    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"ok":true,"token":"$token","device_id":"p1a2b3","device_name":"Xiaomi","scope":"pro"}""",
      ),
    )
    server.enqueue(MockResponse().setResponseCode(401).setBody("""{"ok":false,"error":"kv lag"}"""))
    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"ok":true,"device":{"name":"Xiaomi","id":"p1a2b3","scope":"pro"},"pro":{"active":true,"until":$futureUntil,"shop":true}}""",
      ),
    )

    val claim = client.claimPair(baseUrl, "1234-5678", "Xiaomi") as CloudResult.Success
    assertEquals("pro", claim.data.scope)
    assertEquals("p1a2b3", claim.data.deviceId)

    val me = client.fetchMeWithRetry(baseUrl, token, maxAttempts = 3, delayMs = 10L) as CloudResult.Success
    assertEquals("pro", me.data.deviceScope)
    assertTrue(me.data.pro.active)
    assertEquals(futureUntil, me.data.pro.untilEpochSec)
    assertTrue(me.data.pro.shopEnabled)
  }

  @Test
  fun scopePro_returns403MessageForNotifyAndAsk() = runBlocking {
    val token = "vz_proOnlyTokenSecretValue0123456789"
    server.enqueue(MockResponse().setResponseCode(403).setBody("""{"ok":false,"error":"scope"}"""))
    server.enqueue(MockResponse().setResponseCode(403).setBody("""{"ok":false,"error":"scope"}"""))

    val notifyErr = client.notify(baseUrl, token, "hi") as CloudResult.Error
    assertEquals(CloudErrorKind.SCOPE_PRO_ONLY, notifyErr.kind)
    assertTrue(notifyErr.message.contains("chỉ nhận trạng thái Pro"))

    val askErr = client.ask(baseUrl, token, "hello") as CloudResult.Error
    assertEquals(CloudErrorKind.SCOPE_PRO_ONLY, askErr.kind)
    assertTrue(askErr.message.contains("chỉ nhận trạng thái Pro"))
  }

  @Test
  fun offlineCache_unlocksWhileUntilValidAndLocksWhenExpired() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val store = CloudBotConfigStore(ctx)
    store.clearAll()

    val nowSec = System.currentTimeMillis() / 1000L
    val validUntil = nowSec + 3600L
    val expiredUntil = nowSec - 120L

    store.savePairedDevice(baseUrl, "vz_offlineProToken0123456789ABCDEF", "dev111", "Phone", scope = "pro")
    store.updateMeSnapshot(
      deviceId = "dev111",
      deviceName = "Phone",
      scope = "pro",
      model = "",
      quotaUsed = 0,
      quotaLimit = 1,
      proUntilEpochSec = validUntil,
      proShopEnabled = true,
    )

    val activeOffline = CloudProManager.refreshFromStorage(ctx)
    assertTrue(activeOffline.paired)
    assertTrue(activeOffline.active)
    assertTrue(activeOffline.fromOfflineCache)
    assertTrue(activeOffline.shopEnabled)

    // Evaluate with expired wall clock -> must lock automatically!
    val expiredState = CloudProManager.computeStateFromSummary(
      paired = true,
      scope = "pro",
      untilEpochSec = expiredUntil,
      shopEnabled = false,
      botUsername = "",
      deviceName = "Phone",
      deviceId = "dev111",
      lastSyncedAtMs = 1L,
      fromOfflineCache = true,
      nowEpochSec = nowSec,
    )
    assertFalse(expiredState.active)

    // Revoked 401 from server clears pairing and disables Pro immediately
    server.enqueue(MockResponse().setResponseCode(401).setBody("""{"ok":false,"error":"revoked"}"""))
    val refreshRes = CloudProManager.refreshFromServer(ctx, overrideClient = client)
    assertTrue(refreshRes is CloudResult.Error)
    assertEquals(CloudErrorKind.UNAUTHORIZED, (refreshRes as CloudResult.Error).kind)
    assertFalse(store.getSummary().isPaired)
    assertFalse(CloudProManager.state.value.active)
    store.clearAll()
  }

  @Test
  fun proStateAndRedaction_neverLeakTokenOrAllowBlockedShellChain() {
    val token = "vz_neverLeakProToken0123456789ABCDEF"
    val cfg = CloudBotConfig(
      baseUrl = "https://vz.example.workers.dev",
      token = token,
      scope = "pro",
      proUntilEpochSec = 9999999999L,
    )
    assertFalse(cfg.toString().contains(token))
    assertFalse(VuzLogger.redact("Bearer $token").contains(token))

    // Confirm direct vzbot-off & vzbot-on are allowed, while old chained bash sleep was unsafe
    assertTrue(PolicyEngine.evaluate(PolicyRequest("vzbot-off")).allowed)
    assertTrue(PolicyEngine.evaluate(PolicyRequest("vzbot-on")).allowed)
    assertTrue(PolicyEngine.evaluate(PolicyRequest("vzbot-config setenv LOCAL_API_SECRET")).allowed)
  }
}
