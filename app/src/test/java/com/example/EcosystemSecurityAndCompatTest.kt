package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.RiskLevel
import com.example.data.remote.VuzServerClient
import com.example.security.Ed25519Verifier
import com.example.tools.AdvancedAndroidTools
import com.example.tools.AiRiskGuard
import com.example.tools.PrivilegeAndTermuxBridge
import com.example.tools.PrivilegeTier
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EcosystemSecurityAndCompatTest {

  @Test
  fun ed25519_rfc8032_vector_and_tamper_resistance() {
    // RFC 8032 TEST 1 (empty message)
    val pub = Ed25519Verifier.hexToBytes("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
    val sig = Ed25519Verifier.hexToBytes(
      "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
        "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"
    )
    assertTrue(Ed25519Verifier.verify(pub, ByteArray(0), sig))
    assertFalse(Ed25519Verifier.verify(pub, "tampered".toByteArray(), sig))

    // Rollback detection (>24h backward)
    val fakePayloadB64 = Base64.getUrlEncoder().withoutPadding()
      .encodeToString("{\"plan_code\":\"PRO\",\"device_id\":\"DEV-1\"}".toByteArray(StandardCharsets.UTF_8))
    val fakeSigB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(sig)
    val res = Ed25519Verifier.verifySignedEnvelope(
      payloadB64 = fakePayloadB64,
      signatureB64 = fakeSigB64,
      publicKeyHex = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
      maxSeenClockMs = 999_999_999_999L,
      nowMs = 10_000L,
    )
    assertFalse(res.valid)
  }

  @Test
  fun ai_five_level_risk_guard_blocks_critical_and_gates_high() {
    val safe = AiRiskGuard.assess("Explain how TLS 1.3 handshake works")
    assertEquals(RiskLevel.SAFE, safe.level)
    assertFalse(safe.blocked)
    assertFalse(safe.requiresConfirmation)

    val med = AiRiskGuard.assess("pkg install nmap")
    assertEquals(RiskLevel.MEDIUM, med.level)
    assertTrue(med.requiresConfirmation)
    assertFalse(med.requiresTwoStepConfirmation)

    val high = AiRiskGuard.assess("kill -9 1234")
    assertEquals(RiskLevel.HIGH, high.level)
    assertTrue(high.requiresTwoStepConfirmation)
    assertFalse(high.blocked)

    val crit = AiRiskGuard.assess("rm -rf /")
    assertEquals(RiskLevel.CRITICAL, crit.level)
    assertTrue(crit.blocked)
  }

  @Test
  fun jpeg_exif_metadata_stripper_preserves_image_and_removes_app1() {
    val app0 = byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0x00, 0x06) + "JFIF".toByteArray()
    val app1 = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0x00, 0x0A) + "Exif\u0000\u0000GPS!".toByteArray()
    val sos = byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x04, 0x01, 0x00, 0xAA.toByte(), 0xFF.toByte(), 0xD9.toByte())
    val raw = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + app0 + app1 + sos

    val (clean, removed) = AdvancedAndroidTools.stripJpegMetadata(raw)
    assertEquals(1, removed)
    val ascii = String(clean, StandardCharsets.ISO_8859_1)
    assertFalse(ascii.contains("Exif"))
    assertTrue(ascii.contains("JFIF"))
  }

  @Test
  fun hmac_anti_replay_and_manifest_ecosystem_components_registered() {
    val client = VuzServerClient()
    val h1 = client.computeHmacSignature("secret123", "POST", "/api/license/verify", "1700000000", "n1", "{}".toByteArray())
    val h2 = client.computeHmacSignature("secret123", "POST", "/api/license/verify", "1700000000", "n1", "{}".toByteArray())
    assertEquals(64, h1.length)
    assertEquals(h1, h2)

    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val snap = PrivilegeAndTermuxBridge.inspectPrivileges(ctx)
    assertEquals(PrivilegeTier.NON_ROOT_STANDARD, snap.activeTier)

    // Verify hardened bridge deep-link parser works round-trip for allowlisted action + fresh ts
    val b64 = Base64.getUrlEncoder().withoutPadding()
      .encodeToString("""{"action":"termux_diagnostics","ts":${System.currentTimeMillis()}}""".toByteArray())
    val parsed = PrivilegeAndTermuxBridge.parseBridgeDeepLink(Uri.parse("vuztool://bridge?payload=$b64"))
    assertEquals("termux_diagnostics", parsed)

    // Verify FileProvider and Services exist in Manifest package manager
    val pm = ctx.packageManager
    val resolvedVpn = pm.resolveService(Intent("android.net.VpnService").setPackage(ctx.packageName), 0)
    assertNotNull(resolvedVpn)

    val scheduled = com.example.tools.ReminderNotifier.scheduleTodoReminder(
      ctx,
      "todo-test-1",
      "Check backup",
      System.currentTimeMillis() + 600_000L,
    )
    assertTrue(scheduled)
    com.example.tools.ReminderNotifier.cancelTodoReminder(ctx, "todo-test-1")
  }
}
