package com.example.security

import android.util.Base64
import org.json.JSONObject
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Pure-Kotlin RFC 8032 Ed25519 public-key signature verifier and offline license envelope checker.
 * Zero external dependencies; identical math to vuz-backend/ed25519_pure.py.
 */
object Ed25519Verifier {
  private val Q: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
  private val L: BigInteger = BigInteger.ONE.shiftLeft(252)
    .add(BigInteger("27742317777372353535851937790883648493"))

  private val D: BigInteger = BigInteger.valueOf(-121665)
    .multiply(BigInteger.valueOf(121666).modInverse(Q))
    .mod(Q)

  private val I: BigInteger = BigInteger.valueOf(2)
    .modPow(Q.subtract(BigInteger.ONE).divide(BigInteger.valueOf(4)), Q)

  private val BX: BigInteger
  private val BY: BigInteger

  init {
    BY = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(Q)).mod(Q)
    BX = xRecover(BY)
  }

  private data class Point(
    val x: BigInteger,
    val y: BigInteger,
    val z: BigInteger,
    val t: BigInteger,
  )

  private val B_POINT = Point(BX, BY, BigInteger.ONE, BX.multiply(BY).mod(Q))
  private val IDENT_POINT = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

  private fun xRecover(y: BigInteger): BigInteger {
    val y2 = y.multiply(y).mod(Q)
    val xx = y2.subtract(BigInteger.ONE)
      .multiply(D.multiply(y2).add(BigInteger.ONE).modInverse(Q))
      .mod(Q)
    var x = xx.modPow(Q.add(BigInteger.valueOf(3)).divide(BigInteger.valueOf(8)), Q)
    if (x.multiply(x).subtract(xx).mod(Q) != BigInteger.ZERO) {
      x = x.multiply(I).mod(Q)
    }
    if (x.testBit(0)) {
      x = Q.subtract(x)
    }
    return x
  }

  private fun edwardsAdd(p: Point, q: Point): Point {
    val a = p.y.subtract(p.x).multiply(q.y.subtract(q.x)).mod(Q)
    val b = p.y.add(p.x).multiply(q.y.add(q.x)).mod(Q)
    val c = p.t.multiply(BigInteger.valueOf(2)).multiply(D).multiply(q.t).mod(Q)
    val dd = p.z.multiply(BigInteger.valueOf(2)).multiply(q.z).mod(Q)
    val e = b.subtract(a).mod(Q)
    val f = dd.subtract(c).mod(Q)
    val g = dd.add(c).mod(Q)
    val h = b.add(a).mod(Q)
    return Point(
      x = e.multiply(f).mod(Q),
      y = g.multiply(h).mod(Q),
      z = f.multiply(g).mod(Q),
      t = e.multiply(h).mod(Q),
    )
  }

  private fun scalarMult(base: Point, scalar: BigInteger): Point {
    var q = IDENT_POINT
    var p = base
    var e = scalar
    while (e > BigInteger.ZERO) {
      if (e.testBit(0)) {
        q = edwardsAdd(q, p)
      }
      p = edwardsAdd(p, p)
      e = e.shiftRight(1)
    }
    return q
  }

  private fun encodePoint(p: Point): ByteArray {
    val zi = p.z.modInverse(Q)
    val xp = p.x.multiply(zi).mod(Q)
    val yp = p.y.multiply(zi).mod(Q)
    val out = toLittleEndian32(yp)
    if (xp.testBit(0)) {
      out[31] = (out[31].toInt() or 0x80).toByte()
    }
    return out
  }

  private fun decodePoint(s: ByteArray): Point {
    require(s.size == 32) { "Invalid point length" }
    val copy = s.copyOf()
    val sign = (copy[31].toInt() ushr 7) and 1
    copy[31] = (copy[31].toInt() and 0x7F).toByte()
    val y = fromLittleEndian(copy)
    require(y < Q) { "y >= q" }
    val y2 = y.multiply(y).mod(Q)
    val xx = y2.subtract(BigInteger.ONE)
      .multiply(D.multiply(y2).add(BigInteger.ONE).modInverse(Q))
      .mod(Q)
    var x = xx.modPow(Q.add(BigInteger.valueOf(3)).divide(BigInteger.valueOf(8)), Q)
    if (x.multiply(x).subtract(xx).mod(Q) != BigInteger.ZERO) {
      x = x.multiply(I).mod(Q)
    }
    require(x.multiply(x).subtract(xx).mod(Q) == BigInteger.ZERO) { "No square root" }
    if ((if (x.testBit(0)) 1 else 0) != sign) {
      x = Q.subtract(x)
    }
    require(!(x == BigInteger.ZERO && sign == 1)) { "Invalid zero x with sign" }
    return Point(x, y, BigInteger.ONE, x.multiply(y).mod(Q))
  }

  private fun fromLittleEndian(bytes: ByteArray): BigInteger {
    val be = bytes.reversedArray()
    return BigInteger(1, be)
  }

  private fun toLittleEndian32(value: BigInteger): ByteArray {
    val be = value.toByteArray()
    val out = ByteArray(32)
    val srcStart = if (be.size > 32 && be[0] == 0.toByte()) 1 else 0
    val len = minOf(32, be.size - srcStart)
    for (i in 0 until len) {
      out[i] = be[be.size - 1 - i]
    }
    return out
  }

  fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
    if (publicKey.size != 32 || signature.size != 64) return false
    return runCatching {
      val aPt = decodePoint(publicKey)
      val rBytes = signature.copyOfRange(0, 32)
      val rPt = decodePoint(rBytes)
      val s = fromLittleEndian(signature.copyOfRange(32, 64))
      if (s >= L) return false
      val sha = MessageDigest.getInstance("SHA-512").apply {
        update(rBytes)
        update(publicKey)
        update(message)
      }.digest()
      val h = fromLittleEndian(sha).mod(L)
      val lhs = scalarMult(B_POINT, s)
      val rhs = edwardsAdd(rPt, scalarMult(aPt, h))
      encodePoint(lhs).contentEquals(encodePoint(rhs))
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
