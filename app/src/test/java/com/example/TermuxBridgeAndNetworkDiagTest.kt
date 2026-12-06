package com.example

import android.net.Uri
import com.example.tools.PrivilegeAndTermuxBridge
import com.example.tools.ToolDefinitions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
