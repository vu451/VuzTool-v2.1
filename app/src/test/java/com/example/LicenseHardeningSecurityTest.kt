package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.UserEntity
import com.example.data.local.UserLicenseEntity
import com.example.data.model.AdminPermission
import com.example.data.model.AuthSessionState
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
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LicenseHardeningSecurityTest {

  private fun b64Url(bytes: ByteArray): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

  private fun bytesToHex(bytes: ByteArray): String =
    bytes.joinToString("") { "%02x".format(it) }

  @Test
  fun proEntitlement_ignoresRawRoomRowsAndAdminRolesWithoutEd25519Envelope() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val repo = VuzRepository(ctx)
    repo.initialize()
    repo.prefs.clearVerifiedLicenseEnvelope()

    val uid = repo.db.userDao().insert(
      UserEntity(
        username = "admin_no_pro_${System.nanoTime()}",
        pwHash = CryptoVault.hashPassword("VuzStrong#2026"),
        role = UserRole.SUPER_ADMIN.dbValue,
      )
    )

    // Inject raw Room user_licenses MONTHLY row (even with valid local HMAC)
    val now = System.currentTimeMillis()
    val futureExp = now + 30L * 86_400_000L
    val futureGrace = now + Ed25519Verifier.MAX_OFFLINE_GRACE_MS
    val rawPayload = "$uid|MONTHLY|${repo.deviceId}|$futureExp|$futureGrace|${repo.deviceHash}"
    repo.db.licenseDao().insertLicense(
      UserLicenseEntity(
        userId = uid,
        planCode = PlanType.MONTHLY.code,
        deviceId = repo.deviceId,
        boundDeviceHashesCsv = repo.deviceHash,
        expiresAt = futureExp,
        offlineGraceUntil = futureGrace,
        signatureHmac = CryptoVault.signLicensePayload(rawPayload),
      )
    )

    val summary = repo.evaluateLicense(uid)
    assertEquals(PlanType.FREE.code, summary.planCode)
    assertTrue(summary.anomalyDetected)
    assertFalse(repo.isProFeatureUnlocked(uid))
  }

  @Test
  fun proEntitlement_grantsProOnlyWithValidBoundEd25519Envelope_andRejectsClockRollbackOrOtherDevice() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val repo = VuzRepository(ctx)
    repo.initialize()
    repo.prefs.clearVerifiedLicenseEnvelope()

    val uid = repo.db.userDao().insert(
      UserEntity(
        username = "pro_user_${System.nanoTime()}",
        pwHash = CryptoVault.hashPassword("VuzStrong#2026"),
        role = UserRole.USER.dbValue,
      )
    )

    val kp = Ed25519Sign.KeyPair.newKeyPair()
    val signer = Ed25519Sign(kp.privateKey)
    val pubHex = bytesToHex(kp.publicKey)
    val now = System.currentTimeMillis()

    val validBytes = JSONObject().apply {
      put("plan_code", "MONTHLY")
      put("device_id", repo.deviceId)
      put("device_hashes", JSONArray(listOf(repo.deviceHash)))
      put("issued_at", now - 10_000L)
      put("expires_at", now + 25L * 86_400_000L)
      put("offline_grace_until", now + Ed25519Verifier.MAX_OFFLINE_GRACE_MS)
    }.toString().toByteArray(StandardCharsets.UTF_8)

    repo.prefs.setTrustedBackendPublicKeyHex(pubHex)
    repo.prefs.saveVerifiedLicenseEnvelope(
      payloadB64 = b64Url(validBytes),
      signatureB64 = b64Url(signer.sign(validBytes)),
      publicKeyHex = pubHex,
    )

    val validSummary = repo.evaluateLicense(uid)
    assertEquals("MONTHLY", validSummary.planCode)
    assertTrue(validSummary.deviceBound)
    assertFalse(validSummary.anomalyDetected)
    assertTrue(repo.isProFeatureUnlocked(uid))

    // Envelope bound to a different device must drop back to FREE
    val otherDevBytes = JSONObject().apply {
      put("plan_code", "YEARLY")
      put("device_id", "OTHER-DEV")
      put("device_hashes", JSONArray(listOf(CryptoVault.sha256Hex("other-device-id"))))
      put("issued_at", now - 10_000L)
      put("expires_at", now + 25L * 86_400_000L)
      put("offline_grace_until", now + Ed25519Verifier.MAX_OFFLINE_GRACE_MS)
    }.toString().toByteArray(StandardCharsets.UTF_8)

    repo.prefs.saveVerifiedLicenseEnvelope(
      payloadB64 = b64Url(otherDevBytes),
      signatureB64 = b64Url(signer.sign(otherDevBytes)),
      publicKeyHex = pubHex,
    )
    val wrongDevSummary = repo.evaluateLicense(uid)
    assertEquals(PlanType.FREE.code, wrongDevSummary.planCode)
    assertTrue(wrongDevSummary.anomalyDetected)

    // Clock rollback (>24h backward) must block Pro even with a valid signature
    repo.prefs.saveVerifiedLicenseEnvelope(
      payloadB64 = b64Url(validBytes),
      signatureB64 = b64Url(signer.sign(validBytes)),
      publicKeyHex = pubHex,
    )
    repo.prefs.recordMonotonicClock(now + 3L * 86_400_000L)
    val rollbackSummary = repo.evaluateLicense(uid)
    assertEquals(PlanType.FREE.code, rollbackSummary.planCode)
    assertTrue(rollbackSummary.anomalyDetected)
  }

  @Test
  fun offlineActivationAndLocalAdminProGrant_areStrictlyBlocked() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val repo = VuzRepository(ctx)
    repo.initialize()
    repo.byokStore.clearBackendSession()

    val actor = AuthSessionState(
      userId = 1L,
      username = "local_admin",
      role = UserRole.SUPER_ADMIN,
      permissions = AdminPermission.entries.toSet(),
      sessionToken = "tok",
      deviceId = repo.deviceId,
    )

    val redeemRes = repo.redeemActivationCode(actor, "VUZ-OFFLINE-FAKE-CODE")
    assertTrue(redeemRes.isFailure)

    val localGrantRes = repo.adminGrantOrRevokeLicense(actor, 1L, PlanType.YEARLY.code)
    assertTrue(localGrantRes.isFailure)
    assertTrue(localGrantRes.exceptionOrNull() is SecurityException)

    val localMintRes = repo.generateActivationCode(actor, PlanType.MONTHLY.code, 30)
    assertTrue(localMintRes.isFailure)
    assertTrue(localMintRes.exceptionOrNull() is SecurityException)
  }
}
