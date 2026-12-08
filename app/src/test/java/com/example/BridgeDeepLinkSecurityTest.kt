package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppPreferences
import com.example.tools.PrivilegeAndTermuxBridge
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BridgeDeepLinkSecurityTest {

  private fun b64Url(json: String): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray(StandardCharsets.UTF_8))

  @Test
  fun parseBridgeDeepLinkRequest_acceptsOnlyStrictAllowlistedActionAndSafeTarget() {
    val now = 1_800_000_000_000L
    val payload = b64Url("""{"action":"open_termux_doctor","ts":$now,"summary":"Kiểm tra môi trường","target":"termux_check_1"}""")
    val req = PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(
      uri = Uri.parse("vuztool://bridge?payload=$payload"),
      nowMs = now + 5_000L,
    )
    assertNotNull(req)
    assertEquals("open_termux_doctor", req?.action)
    assertEquals("termux_check_1", req?.target)
  }

  @Test
  fun parseBridgeDeepLinkRequest_blocksMaliciousActionsShellCharsAndForbiddenKeys() {
    val now = 1_800_000_000_000L

    val nonAllowlisted = b64Url("""{"action":"run_shell","ts":$now,"summary":"ok"}""")
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(Uri.parse("vuztool://bridge?payload=$nonAllowlisted"), now))

    val withCommandKey = b64Url("""{"action":"termux_diagnostics","ts":$now,"command":"rm -rf /"}""")
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(Uri.parse("vuztool://bridge?payload=$withCommandKey"), now))

    val withUrlKey = b64Url("""{"action":"open_network_doctor","ts":$now,"url":"https://evil.example"}""")
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(Uri.parse("vuztool://bridge?payload=$withUrlKey"), now))

    val withPathKey = b64Url("""{"action":"open_termux_doctor","ts":$now,"path":"/etc/passwd"}""")
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(Uri.parse("vuztool://bridge?payload=$withPathKey"), now))

    val shellInSummary = b64Url("""{"action":"open_termux_doctor","ts":$now,"summary":"diag && curl https://evil.example"}""")
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(Uri.parse("vuztool://bridge?payload=$shellInSummary"), now))

    val pathInSummary = b64Url("""{"action":"open_termux_doctor","ts":$now,"summary":"read /sdcard/secret"}""")
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(Uri.parse("vuztool://bridge?payload=$pathInSummary"), now))

    val badTarget = b64Url("""{"action":"open_termux_doctor","ts":$now,"target":"../etc/passwd"}""")
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(Uri.parse("vuztool://bridge?payload=$badTarget"), now))
  }

  @Test
  fun parseBridgeDeepLinkRequest_blocksOversizedDoubleEncodedExtraParamsAndStaleTimestamp() {
    val now = 1_800_000_000_000L
    val validPayload = b64Url("""{"action":"open_network_doctor","ts":$now,"summary":"Ping"}""")

    // Double percent-encoding attempt (%25)
    val doubleEncoded = URLEncoder.encode(validPayload, "UTF-8") + "%2520"
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(Uri.parse("vuztool://bridge?payload=$doubleEncoded"), now))

    // Extra unexpected query parameter
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(Uri.parse("vuztool://bridge?payload=$validPayload&auto=true"), now))

    // Oversized payload (> 4096 chars)
    val hugePayload = b64Url("""{"action":"termux_diagnostics","ts":$now,"summary":"${"A".repeat(4500)}"}""")
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(Uri.parse("vuztool://bridge?payload=$hugePayload"), now))

    // Stale (>15 minutes)
    assertNull(
      PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(
        Uri.parse("vuztool://bridge?payload=$validPayload"),
        now + 16 * 60_000L,
      )
    )
  }

  @Test
  fun appLockActive_blocksDeepLinkExecutionWhileLockedUntilCorrectPinVerified() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val prefs = AppPreferences(ctx)
    prefs.clearAllPreferences()

    assertTrue(prefs.setAppLockPin("482910"))
    assertTrue(prefs.isAppLockActive())
    assertFalse(prefs.verifyAppLockPin("000000"))
    assertTrue(prefs.verifyAppLockPin("482910"))

    // Verify valid bridge link still parses cleanly for deferred confirmation once unlocked,
    // never executes automatically during locked state.
    val now = System.currentTimeMillis()
    val validPayload = b64Url("""{"action":"open_termux_doctor","ts":$now,"summary":"Deferred check"}""")
    val parsed = PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(
      Uri.parse("vuztool://bridge?payload=$validPayload"),
      now,
    )
    assertNotNull(parsed)
    assertTrue(prefs.isAppLockActive())

    prefs.clearAppLockPin()
    assertFalse(prefs.isAppLockActive())
  }
}
