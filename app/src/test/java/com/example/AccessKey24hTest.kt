package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.security.AccessKeyConfig
import com.example.core.security.AccessKeyGrant
import com.example.core.security.AccessKeySnapshot
import com.example.core.security.AccessKeyStore
import com.example.core.security.AccessKeyTier
import com.example.data.remote.AccessKeyClient
import com.example.tools.AccessKeyManager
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
class AccessKey24hTest {

  private lateinit var server: MockWebServer
  private lateinit var baseUrl: String
  private lateinit var testClient: AccessKeyClient
  private lateinit var context: Context

  @Before
  fun setUp() = runBlocking {
    context = ApplicationProvider.getApplicationContext()
    AccessKeyStore(context).clearAllForTest()
    server = MockWebServer()
    server.start()
    baseUrl = server.url("/").toString().trimEnd('/')
    testClient = AccessKeyClient(allowInsecureForTest = true)
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  @Test
  fun urlValidationEnforcesHttpsAndBlocksDangerousSchemes() {
    assertTrue(AccessKeyStore.isSafeHttpsUrl("https://link4m.com/abc123"))
    assertTrue(AccessKeyStore.isSafeHttpsUrl("https://my-worker.example.workers.dev"))
    assertFalse(AccessKeyStore.isSafeHttpsUrl("http://link4m.com/abc123"))
    assertFalse(AccessKeyStore.isSafeHttpsUrl("javascript:alert(1)"))
    assertFalse(AccessKeyStore.isSafeHttpsUrl("file:///etc/passwd"))
    assertFalse(AccessKeyStore.isSafeHttpsUrl("data:text/html,hi"))
    assertFalse(AccessKeyStore.isSafeHttpsUrl("intent://scan/#Intent;end"))
    assertFalse(AccessKeyStore.isSafeHttpsUrl("https://user:pass@example.com/key"))
    assertTrue(AccessKeyStore.isSafeHttpsUrl("http://127.0.0.1:8787", allowLoopbackHttp = true))
  }

  @Test
  fun keyRedactionHidesRawValue() {
    assertEquals("****-9A2F", AccessKeyStore.redactKey("VZ-1234-5678-9a2f"))
    assertEquals("****", AccessKeyStore.redactKey("abc"))
  }

  @Test
  fun clientRejectsHttpInProductionMode() = runBlocking {
    val prodClient = AccessKeyClient(allowInsecureForTest = false)
    val res = prodClient.verifyKey("http://example.workers.dev", "VZ-1234-5678-ABCD", AccessKeyTier.STANDARD)
    assertFalse(res.ok)
    assertTrue(res.errorMessage.contains("https://"))
  }

  @Test
  fun verifyAndActivateStandardAndProKeysPersistFor24Hours() = runBlocking {
    val store = AccessKeyStore(context)
    val nowMs = 1_760_000_000_000L
    val expiresMs = nowMs + AccessKeyStore.KEY_TTL_MS

    // Save config (use empty server URL? No, save valid HTTPS first, then test via direct client on mock server)
    store.saveConfig(
      AccessKeyConfig(
        verifyServerUrl = "https://example.workers.dev",
        standardLink4mUrl = "https://link4m.com/std",
        proLink4mUrl = "https://link4m.com/pro",
        gateEnabled = true,
      ),
    )

    // Verify client against MockWebServer for Standard & Pro
    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        JSONObject()
          .put("ok", true)
          .put("tier", "standard")
          .put("cycleId", "2026-12-25")
          .put("expiresAtMs", expiresMs)
          .toString(),
      ),
    )
    val stdResp = testClient.verifyKey(baseUrl, "vz-1111-2222-3333", AccessKeyTier.STANDARD, "dev1")
    assertTrue(stdResp.ok)
    assertEquals(AccessKeyTier.STANDARD, stdResp.tier)
    assertEquals(expiresMs, stdResp.expiresAtMs)

    // Persist grant and verify gate unlocks
    store.saveGrant(
      AccessKeyGrant(
        tier = AccessKeyTier.STANDARD,
        cycleId = stdResp.cycleId,
        activatedAtMs = nowMs,
        expiresAtMs = stdResp.expiresAtMs,
        keyHint = AccessKeyStore.redactKey("vz-1111-2222-3333"),
      ),
      nowMs = nowMs,
    )
    val unlocked = AccessKeyManager.refresh(context, nowMs = nowMs + 1000L)
    assertTrue(unlocked.standardActive)
    assertFalse(unlocked.proActive)
    assertFalse(unlocked.gateRequiredAndLocked)
    assertEquals("23:59", AccessKeyManager.formatRemaining(unlocked.standardRemainingMs))

    // Wrong key returns 403 error cleanly
    server.enqueue(
      MockResponse().setResponseCode(403).setBody(
        JSONObject().put("ok", false).put("error", "Key sai hoặc đã hết hạn chu kỳ 24h").toString(),
      ),
    )
    val badResp = testClient.verifyKey(baseUrl, "VZP-WRONG-KEY1", AccessKeyTier.PRO, "dev1")
    assertFalse(badResp.ok)
    assertTrue(badResp.errorMessage.contains("24h"))

    // After 24h expires, Standard key automatically locks again
    val expired = AccessKeyManager.refresh(context, nowMs = expiresMs + 1000L)
    assertFalse(expired.standardActive)
    assertTrue(expired.gateRequiredAndLocked)
  }

  @Test
  fun clockRollbackLocksActiveGrants() {
    val nowMs = 1_760_000_000_000L
    val snap = AccessKeySnapshot(
      config = AccessKeyConfig(
        verifyServerUrl = "https://example.workers.dev",
        standardLink4mUrl = "https://link4m.com/std",
        gateEnabled = true,
      ),
      standardGrant = AccessKeyGrant(
        tier = AccessKeyTier.STANDARD,
        cycleId = "2026-12-25",
        activatedAtMs = nowMs,
        expiresAtMs = nowMs + AccessKeyStore.KEY_TTL_MS,
        keyHint = "****-3333",
      ),
      maxSeenClockMs = nowMs + 3_600_000L, // Clock was 1h ahead -> rollback!
    )
    val state = AccessKeyManager.evaluateSnapshot(snap, nowMs = nowMs)
    assertTrue(state.clockTampered)
    assertFalse(state.standardActive)
    assertTrue(state.gateRequiredAndLocked)
  }

  @Test
  fun unconfiguredGateNeverBricksAppOnStartup() {
    val snap = AccessKeySnapshot(
      config = AccessKeyConfig(gateEnabled = false),
      standardGrant = null,
    )
    val state = AccessKeyManager.evaluateSnapshot(snap, nowMs = 1_760_000_000_000L)
    assertFalse(state.gateRequiredAndLocked)

    val halfConfigured = AccessKeySnapshot(
      config = AccessKeyConfig(gateEnabled = true, verifyServerUrl = "", standardLink4mUrl = ""),
      standardGrant = null,
    )
    val state2 = AccessKeyManager.evaluateSnapshot(halfConfigured, nowMs = 1_760_000_000_000L)
    assertFalse(state2.gateRequiredAndLocked)
  }

  @Test
  fun saveConfigRejectsInsecureUrls() = runBlocking {
    val store = AccessKeyStore(context)
    val badSrv = store.saveConfig(AccessKeyConfig(verifyServerUrl = "http://bad.example.com"))
    assertTrue(badSrv.isFailure)
    val badLink = store.saveConfig(AccessKeyConfig(standardLink4mUrl = "javascript:alert(1)"))
    assertTrue(badLink.isFailure)
    val ok = store.saveConfig(
      AccessKeyConfig(
        verifyServerUrl = "https://good.workers.dev",
        standardLink4mUrl = "https://link4m.com/std",
        proLink4mUrl = "https://link4m.com/pro",
        gateEnabled = true,
      ),
    )
    assertTrue(ok.isSuccess)
  }
}
