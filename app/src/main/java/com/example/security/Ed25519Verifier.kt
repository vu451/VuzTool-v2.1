package com.example.security

import android.util.Base64
import com.google.crypto.tink.subtle.Ed25519Verify
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * RFC 8032 Ed25519 public-key signature verifier powered by Google Tink's constant-time
 * [Ed25519Verify] primitive (replaces hand-rolled curve arithmetic) + offline license envelope checker.
 */
object Ed25519Verifier {

  fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
    if (publicKey.size != 32 || signature.size != 64) return false
    return runCatching {
      Ed25519Verify(publicKey).verify(signature, message)
      true
    }.getOrDefault(false)
  }

  fun hexToBytes(hex: String): ByteArray {
    val clean = hex.trim()
    require(clean.length % 2 == 0) { "Odd hex length" }
    return ByteArray(clean.length / 2) { i ->
      clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
  }

  fun decodeBase64Url(input: String): ByteArray {
    return runCatching {
      Base64.decode(input, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }.getOrElse {
      java.util.Base64.getUrlDecoder().decode(input)
    }
  }

  data class VerifiedLicenseEnvelope(
    val valid: Boolean,
    val reason: String,
    val planCode: String = "FREE",
    val deviceId: String = "",
    val expiresAt: Long? = null,
    val offlineGraceUntil: Long = 0L,
  )

  /**
   * Verifies an Ed25519 signed license envelope from Unified Backend and enforces anti-rollback clock bounds.
   */
  fun verifySignedEnvelope(
    payloadB64: String,
    signatureB64: String,
    publicKeyHex: String,
    maxSeenClockMs: Long,
    nowMs: Long = System.currentTimeMillis(),
  ): VerifiedLicenseEnvelope {
    if (publicKeyHex.length != 64) {
      return VerifiedLicenseEnvelope(false, "Invalid Ed25519 public key length")
    }
    val rawPayload = runCatching { decodeBase64Url(payloadB64) }.getOrNull()
      ?: return VerifiedLicenseEnvelope(false, "Malformed base64url payload")
    val sigBytes = runCatching { decodeBase64Url(signatureB64) }.getOrNull()
      ?: return VerifiedLicenseEnvelope(false, "Malformed Ed25519 signature")
    val pubBytes = runCatching { hexToBytes(publicKeyHex) }.getOrNull()
      ?: return VerifiedLicenseEnvelope(false, "Malformed hex public key")

    if (!verify(pubBytes, rawPayload, sigBytes)) {
      return VerifiedLicenseEnvelope(false, "Ed25519 cryptographic signature invalid (tamper detected)")
    }
    if (maxSeenClockMs > nowMs + 86_400_000L) {
      return VerifiedLicenseEnvelope(false, "Device clock rollback detected (>24h backward)")
    }
    return runCatching {
      val json = JSONObject(String(rawPayload, StandardCharsets.UTF_8))
      val plan = json.optString("plan_code", "FREE")
      val devId = json.optString("device_id", "")
      val exp = if (json.has("expires_at") && !json.isNull("expires_at")) json.getLong("expires_at") else null
      val grace = json.optLong("offline_grace_until", 0L)
      if (exp != null && nowMs > exp) {
        return VerifiedLicenseEnvelope(false, "License plan expired", plan, devId, exp, grace)
      }
      if (grace > 0L && nowMs > grace) {
        return VerifiedLicenseEnvelope(false, "Offline grace period expired", plan, devId, exp, grace)
      }
      VerifiedLicenseEnvelope(true, "Ed25519 verified ($plan)", plan, devId, exp, grace)
    }.getOrElse {
      VerifiedLicenseEnvelope(false, "Corrupted license payload JSON")
    }
  }
}
