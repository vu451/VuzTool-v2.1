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

  @Test
  fun repository_syncsProApproval_paymentStatus_andRevocation_viaSignedEd25519Envelope() = runBlocking {
    val keyPair = Ed25519Sign.KeyPair.newKeyPair()
    val signer = Ed25519Sign(keyPair.privateKey)
    val pubHex = bytesToHex(keyPair.publicKey)

    fun signedEnvelope(planCode: String, hashes: List<String>, expiresAt: Long?): JSONObject {
      val now = System.currentTimeMillis()
      val payloadBytes = JSONObject().apply {
        put("plan_code", planCode)
        put("device_id", if (hashes.isEmpty()) "UNBOUND" else "ANDROID-DEV")
        put("device_hashes", JSONArray(hashes))
        put("issued_at", now)
        if (expiresAt != null) put("expires_at", expiresAt) else put("expires_at", JSONObject.NULL)
        put("offline_grace_until", now + Ed25519Verifier.MAX_OFFLINE_GRACE_MS)
      }.toString().toByteArray(StandardCharsets.UTF_8)
      return JSONObject().apply {
        put("payload_b64", b64Url(payloadBytes))
        put("signature_ed25519_b64", b64Url(signer.sign(payloadBytes)))
        put("public_key_hex", pubHex)
      }
    }

    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val repo = VuzRepository(ctx)
    repo.initialize()
    val (session, _) = repo.registerFreeUser("sync_tester", "KimVu@2026#Safe").getOrThrow()

    val server = okhttp3.mockwebserver.MockWebServer()
    var currentPlan = "FREE"
    var currentPaymentStatus = "PENDING"
    var boundHashes = mutableListOf(repo.deviceHash)

    server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
      override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
        val path = request.path ?: "/"
        val respJson = when {
          path == "/api/health" -> JSONObject().apply {
            put("ok", true)
            put("service", "vuz-unified-backend")
            put("ed25519_public_key_hex", pubHex)
          }
          path == "/api/auth/login" -> JSONObject().apply {
            put("ok", true)
            put("access_token", "jwt-access-1")
            put("refresh_token", "vuzrt-refresh-1")
            put("device_hmac_secret", "sec-hmac-1")
            put("user", JSONObject().put("id", 7).put("username", "sync_tester").put("role", "user"))
            put("license_envelope", signedEnvelope(currentPlan, boundHashes, null))
          }
          path == "/api/plans" -> JSONObject().put("ok", true).put("plans", JSONArray())
          path == "/api/payments/request" -> JSONObject().apply {
            put("ok", true)
            put("id", 99)
            put("plan_code", "MONTHLY")
            put("method", "BANK_TRANSFER")
            put("transfer_ref", "VUZ-SYNC-8899")
            put("amount_vnd", 79000)
            put("status", currentPaymentStatus)
            put("note", "Pending Web Admin")
            put("created_at", System.currentTimeMillis())
          }
          path == "/api/license/transfer" -> {
            if (repo.deviceHash !in boundHashes) boundHashes.add(repo.deviceHash)
            val exp = if (currentPlan == "FREE") null else System.currentTimeMillis() + 30L * 86_400_000L
            JSONObject().put("ok", true).put("license_envelope", signedEnvelope(currentPlan, boundHashes, exp))
          }
          path == "/api/me" -> {
            val exp = if (currentPlan == "FREE") null else System.currentTimeMillis() + 30L * 86_400_000L
            val pays = JSONArray().put(
              JSONObject().apply {
                put("transfer_ref", "VUZ-SYNC-8899")
                put("plan_code", "MONTHLY")
                put("amount_vnd", 79000)
                put("method", "BANK_TRANSFER")
                put("status", currentPaymentStatus)
                put("note", if (currentPaymentStatus == "APPROVED") "Approved by admin" else "Pending")
                put("created_at", System.currentTimeMillis())
              }
            )
            JSONObject().apply {
              put("ok", true)
              put("user", JSONObject().put("id", 7).put("username", "sync_tester").put("role", "user"))
              put("license_envelope", signedEnvelope(currentPlan, boundHashes, exp))
              put("payments", pays)
            }
          }
          else -> JSONObject().put("error", "Not found")
        }
        val code = if (path == "/api/payments/request") 201 else 200
        return okhttp3.mockwebserver.MockResponse()
          .setResponseCode(code)
          .addHeader("Content-Type", "application/json")
          .setBody(respJson.toString())
      }
    }
    server.start()
    try {
      val baseUrl = server.url("/").toString().trimEnd('/')
      val linkRes = repo.linkOrLoginBackend(
        usernameRaw = "sync_tester",
        password = "KimVu@2026#Safe",
        registerIfMissing = false,
        localUserId = session.userId,
        urlOverride = baseUrl,
      )
      assertTrue(linkRes.isSuccess)
      assertEquals("FREE", linkRes.getOrThrow().planCode)
      assertFalse(repo.isProFeatureUnlocked(session.userId))

      // Submit payment request -> lands in Room with server's exact ref
      val payReq = repo.submitPaymentRequest(session, PlanType.MONTHLY.code, "BANK_TRANSFER").getOrThrow()
      assertEquals("VUZ-SYNC-8899", payReq.transferRef)
      assertEquals("PENDING", payReq.status)

      // Simulate Admin approving payment on Web Admin AND granting with unbound device list
      currentPlan = "MONTHLY"
      currentPaymentStatus = "APPROVED"
      boundHashes = mutableListOf(CryptoVault.sha256Hex("WEB-PORTAL-01"))

      val syncPro = repo.syncLicenseFromBackend(session.userId).getOrThrow()
      assertEquals("MONTHLY", syncPro.planCode)
      assertTrue(repo.isProFeatureUnlocked(session.userId))
      assertEquals("APPROVED", repo.db.paymentDao().findByTransferRef("VUZ-SYNC-8899")?.status)

      // Simulate Admin revoking back to FREE
      currentPlan = "FREE"
      val syncFree = repo.syncLicenseFromBackend(session.userId).getOrThrow()
      assertEquals("FREE", syncFree.planCode)
      assertFalse(repo.isProFeatureUnlocked(session.userId))
    } finally {
      server.shutdown()
    }
  }
}
