package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.example.tools.PrivilegeAndTermuxBridge
import com.example.tools.TermuxBridgeDispatchMode
import com.example.tools.TermuxCommandResultReceiver
import com.example.tools.ToolDefinitions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
class TermuxBridgeAndNetworkDiagTest {

  @Test
  fun executablePathAllowlist_blocksTraversalAndUnknownBinaries() {
    assertTrue(PrivilegeAndTermuxBridge.isAllowedExecutablePath("/data/data/com.termux/files/usr/bin/bash"))
    assertTrue(PrivilegeAndTermuxBridge.isAllowedExecutablePath("/data/data/com.termux/files/usr/bin/python3"))
    assertFalse(PrivilegeAndTermuxBridge.isAllowedExecutablePath("/data/data/com.termux/files/usr/bin/../rm"))
    assertFalse(PrivilegeAndTermuxBridge.isAllowedExecutablePath("/system/bin/sh"))
    assertFalse(PrivilegeAndTermuxBridge.isAllowedExecutablePath("/bin/rm"))
  }

  @Test
  fun localLoopbackUrl_onlyPermitsLocalhost() {
    assertTrue(PrivilegeAndTermuxBridge.isLocalLoopbackUrl("http://127.0.0.1:8787"))
    assertTrue(PrivilegeAndTermuxBridge.isLocalLoopbackUrl("http://localhost:8787"))
    assertFalse(PrivilegeAndTermuxBridge.isLocalLoopbackUrl("http://192.168.1.10:8787"))
    assertFalse(PrivilegeAndTermuxBridge.isLocalLoopbackUrl("https://evil.example.com"))
    assertFalse(PrivilegeAndTermuxBridge.isLocalLoopbackUrl("file:///etc/passwd"))
  }

  @Test
  fun parseBridgeDeepLink_sanitizesAndRejectsInvalidPayloads() {
    val now = System.currentTimeMillis()
    val validJson = """{"action":"termux_diagnostics","ts":$now,"summary":"\u001B[31mOK\u001B[0m"}"""
    val b64Valid = Base64.getUrlEncoder().withoutPadding().encodeToString(validJson.toByteArray())
    val parsed = PrivilegeAndTermuxBridge.parseBridgeDeepLink(Uri.parse("vuztool://bridge?payload=$b64Valid"))
    assertEquals("termux_diagnostics: OK", parsed)

    val ultraJson = """{"action":"open_ultra_hub","ts":$now,"target":"dns_lookup","summary":"Ready"}"""
    val b64Ultra = Base64.getUrlEncoder().withoutPadding().encodeToString(ultraJson.toByteArray())
    val parsedUltra = PrivilegeAndTermuxBridge.parseBridgeDeepLink(Uri.parse("vuztool://bridge?payload=$b64Ultra"))
    assertTrue(parsedUltra?.contains("open_ultra_hub") == true)

    // Stale timestamp (> 24h) rejected
    val staleTs = now - 100_000_000L
    val staleJson = """{"action":"diag","ts":$staleTs}"""
    val b64Stale = Base64.getUrlEncoder().withoutPadding().encodeToString(staleJson.toByteArray())
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLink(Uri.parse("vuztool://bridge?payload=$b64Stale")))

    // Oversized payload rejected
    val huge = "A".repeat(5000)
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLink(Uri.parse("vuztool://bridge?payload=$huge")))

    // Wrong host/scheme rejected
    assertNull(PrivilegeAndTermuxBridge.parseBridgeDeepLink(Uri.parse("https://bridge?payload=$b64Valid")))
  }

  @Test
  fun termuxCommandResultReceiver_extractsBothBundleAndTopLevelExtras() {
    val bundleIntent = Intent().apply {
      putExtra(
        "result",
        Bundle().apply {
          putString("stdout", "bundle-ok")
          putString("stderr", "")
          putInt("exitCode", 0)
          putInt("err", 0)
        },
      )
    }
    val fromBundle = TermuxCommandResultReceiver.extractResult(bundleIntent)
    assertEquals("bundle-ok", fromBundle.stdout)
    assertEquals(0, fromBundle.exitCode)
    assertEquals(0, fromBundle.errCode)

    val directIntent = Intent().apply {
      putExtra("stdout", "direct-ok")
      putExtra("stderr", "warn-line")
      putExtra("exitCode", 2)
      putExtra("err", 1)
      putExtra("errmsg", "perm denied")
    }
    val fromDirect = TermuxCommandResultReceiver.extractResult(directIntent)
    assertEquals("direct-ok", fromDirect.stdout)
    assertEquals("warn-line", fromDirect.stderr)
    assertEquals(2, fromDirect.exitCode)
    assertEquals(1, fromDirect.errCode)
    assertEquals("perm denied", fromDirect.errMsg)
  }

  @Test
  fun executeTermuxCommand_localSseOnlyRequiresTokenAndGivesGuidance() = runBlocking {
    val res = PrivilegeAndTermuxBridge.executeTermuxCommand(
      context = RuntimeEnvironment.getApplication(),
      command = "vuz doctor --json",
      localServerUrl = "http://127.0.0.1:8787",
      localSessionToken = "",
      preferredChannel = TermuxBridgeDispatchMode.LOCAL_SSE_ONLY,
    )
    assertFalse(res.running)
    assertEquals(1, res.exitCode)
    assertTrue(res.stderr.contains("X-Vuz-Session-Token") || res.statusMessage.contains("Token"))
  }

  @Test
  fun consumePendingNonce_rejectsBlankAndUnknown() {
    assertFalse(PrivilegeAndTermuxBridge.consumePendingNonce(""))
    assertFalse(PrivilegeAndTermuxBridge.consumePendingNonce("unknown-nonce"))
  }

  @Test
  fun newNetworkDiagnosticTools_areRegistered() {
    assertNotNull(ToolDefinitions.find("net_doh_lookup"))
    assertNotNull(ToolDefinitions.find("net_link_gateway_diag"))
    assertNotNull(ToolDefinitions.find("net_captive_http_probe"))
  }
}
