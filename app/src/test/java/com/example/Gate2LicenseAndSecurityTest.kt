package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.UserLicenseEntity
import com.example.data.model.PlanType
import com.example.data.model.UserRole
import com.example.data.repo.VuzRepository
import com.example.security.CryptoVault
import com.example.security.Ed25519Verifier
import com.google.crypto.tink.subtle.Ed25519Sign
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Gate2LicenseAndSecurityTest {

  private fun b64Url(bytes: ByteArray): String =
    java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

  private fun bytesToHex(bytes: ByteArray): String =
    bytes.joinToString("") { "%02x".format(it) }

  @Test
  fun ed25519_signedEnvelope_enforcesMax2Devices_7DayOfflineGrace_andClockRollback() {
    val keyPair = Ed25519Sign.KeyPair.newKeyPair()
    val signer = Ed25519Sign(keyPair.privateKey)
    val pubHex = bytesToHex(keyPair.publicKey)
    val now = 1_800_000_000_000L
    val d1 = CryptoVault.sha256Hex("device-alpha")
    val d2 = CryptoVault.sha256Hex("device-beta")
    val d3 = CryptoVault.sha256Hex("device-gamma")

    val validPayload = JSONObject().apply {
      put("plan_code", "MONTHLY")
      put("device_id", "DEV-ALPHA")
      put("device_hashes", JSONArray(listOf(d1, d2)))
      put("issued_at", now)
      put("expires_at", now + 30L * 86_400_000L)
      put("offline_grace_until", now + Ed25519Verifier.MAX_OFFLINE_GRACE_MS)
    }.toString().toByteArray(StandardCharsets.UTF_8)

    val validEnv = Ed25519Verifier.verifySignedEnvelope(
      payloadB64 = b64Url(validPayload),
      signatureB64 = b64Url(signer.sign(validPayload)),
      publicKeyHex = pubHex,
      maxSeenClockMs = now - 10_000L,
      currentDeviceHash = d2,
      nowMs = now + 60_000L,
    )
    assertTrue(validEnv.valid)
    assertEquals("MONTHLY", validEnv.planCode)
    assertEquals(2, validEnv.deviceHashes.size)

    // Unbound 3rd device rejected
    val thirdDevEnv = Ed25519Verifier.verifySignedEnvelope(
      payloadB64 = b64Url(validPayload),
      signatureB64 = b64Url(signer.sign(validPayload)),
      publicKeyHex = pubHex,
      maxSeenClockMs = now,
      currentDeviceHash = d3,
      nowMs = now + 60_000L,
    )
    assertFalse(thirdDevEnv.valid)
    assertTrue(thirdDevEnv.reason.contains("Device hash not bound"))

    // >24h backward clock rollback rejected
    val rollbackEnv = Ed25519Verifier.verifySignedEnvelope(
      payloadB64 = b64Url(validPayload),
      signatureB64 = b64Url(signer.sign(validPayload)),
      publicKeyHex = pubHex,
      maxSeenClockMs = now + 2L * 86_400_000L,
      currentDeviceHash = d1,
      nowMs = now,
    )
    assertFalse(rollbackEnv.valid)
    assertTrue(rollbackEnv.reason.contains("rollback", ignoreCase = true))

    // >7d offline grace rejected
    val expiredGraceEnv = Ed25519Verifier.verifySignedEnvelope(
      payloadB64 = b64Url(validPayload),
      signatureB64 = b64Url(signer.sign(validPayload)),
      publicKeyHex = pubHex,
      maxSeenClockMs = now,
      currentDeviceHash = d1,
      nowMs = now + Ed25519Verifier.MAX_OFFLINE_GRACE_MS + 10_000L,
    )
    assertFalse(expiredGraceEnv.valid)

    // >2 device hashes rejected
    val tooManyDevs = JSONObject().apply {
      put("plan_code", "YEARLY")
      put("device_hashes", JSONArray(listOf(d1, d2, d3)))
      put("issued_at", now)
      put("offline_grace_until", now + 86_400_000L)
    }.toString().toByteArray(StandardCharsets.UTF_8)
    val tooManyRes = Ed25519Verifier.verifySignedEnvelope(
      payloadB64 = b64Url(tooManyDevs),
      signatureB64 = b64Url(signer.sign(tooManyDevs)),
      publicKeyHex = pubHex,
      maxSeenClockMs = now,
      currentDeviceHash = d1,
      nowMs = now,
    )
    assertFalse(tooManyRes.valid)
  }

  @Test
  fun repository_blocksPrivilegeEscalation_handlesVietQrAndMomo_andAutoDowngradesExpiredOfflineGrace() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val repo = VuzRepository(ctx)
    repo.initialize()

    val uniqueUser = "user_${System.currentTimeMillis() % 100000}"
    val regResult = repo.registerFreeUser(uniqueUser, "KimVu@2026#Safe")
    assertTrue(regResult.isSuccess)
    val (session, _) = regResult.getOrThrow()

    // Public self-registration ALWAYS creates USER (Admin only exists externally via Web Admin)
    assertEquals(UserRole.USER, session.role)
    assertTrue(repo.createAdmin(session, "hacker_admin", "Hack@2026#1", emptySet()).isFailure)

    // Payment requests support both BANK_TRANSFER (VietQR) and MOMO without local in-app money capture
    val vietQr = repo.submitPaymentRequest(session, PlanType.MONTHLY.code, "BANK_TRANSFER").getOrThrow()
    assertEquals("BANK_TRANSFER", vietQr.method)
    assertTrue(vietQr.transferRef.startsWith("VUZ-"))
    assertEquals("PENDING", vietQr.status)

    val momo = repo.submitPaymentRequest(session, PlanType.YEARLY.code, "MOMO").getOrThrow()
    assertEquals("MOMO", momo.method)
    assertTrue(momo.transferRef.startsWith("MOMO-"))
    assertEquals("PENDING", momo.status)

    // Expired offline grace auto-downgrades Pro -> FREE without deleting data
    val past = System.currentTimeMillis() - 9L * 86_400_000L
    val staleGrace = past + 7L * 86_400_000L
    val hashesCsv = repo.deviceHash
    val payload = "${session.userId}|${PlanType.MONTHLY.code}|${repo.deviceId}|${past + 30L * 86_400_000L}|$staleGrace|$hashesCsv"
    repo.db.licenseDao().revokeActiveForUser(session.userId)
    repo.db.licenseDao().insertLicense(
      UserLicenseEntity(
        userId = session.userId,
        planCode = PlanType.MONTHLY.code,
        deviceId = repo.deviceId,
        boundDeviceHashesCsv = hashesCsv,
        transferCount = 1,
        activatedAt = past,
        expiresAt = past + 30L * 86_400_000L,
        lastVerifiedAt = past,
        offlineGraceUntil = staleGrace,
        signatureHmac = CryptoVault.signLicensePayload(payload),
      )
    )
    val downgraded = repo.evaluateLicense(session.userId)
    assertEquals(PlanType.FREE.code, downgraded.planCode)
    assertFalse(repo.isProFeatureUnlocked(session.userId))
  }
}
