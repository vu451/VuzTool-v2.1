package com.example

import com.example.data.remote.VersionComparator
import com.example.tools.HashVerifier
import com.example.tools.PolicyEngine
import com.example.tools.PolicyRequest
import com.example.tools.PolicyTier
import com.example.tools.VuzKitManager
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class B1OtaSecurityAndApkCheckerTest {

  private val sampleHashA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
  private val sampleSigner = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"

  @Test
  fun hashVerifier_normalizesValidatesAndParsesContentRange() {
    assertEquals(sampleHashA, HashVerifier.normalizeSha256("  SHA256: $sampleHashA  ".uppercase()))
    assertEquals(sampleHashA, HashVerifier.normalizeSha256("sha-256: $sampleHashA"))
    assertTrue(HashVerifier.isValidSha256Hex("sha256:${sampleHashA.uppercase()}"))
    assertFalse(HashVerifier.isValidSha256Hex("abc123"))

    assertTrue(HashVerifier.verifySha256(sampleHashA.uppercase(), "sha256:$sampleHashA"))
    assertFalse(HashVerifier.verifySha256(sampleHashA, sampleSigner))

    val cr = HashVerifier.parseContentRange("bytes 1024-2047/4096")
    assertNotNull(cr)
    assertEquals(1024L, cr!!.start)
    assertEquals(2047L, cr.end)
    assertEquals(4096L, cr.total)

    val crUnknownTotal = HashVerifier.parseContentRange("bytes 0-511/*")
    assertNotNull(crUnknownTotal)
    assertNull(crUnknownTotal!!.total)

    assertNull(HashVerifier.parseContentRange("bytes 500-100/1000"))
    assertNull(HashVerifier.parseContentRange("invalid"))
  }

  @Test
  fun releaseManifestParser_parsesAbiAssetsSignerCertAndPenalizesDebugApks() {
    val manifestJson = """
      {
        "versionCode": 5,
        "versionName": "3.0.0",
        "mandatory": true,
        "minVersionCode": 3,
        "signerCertSha256": "$sampleSigner",
        "releaseNotesVi": "Ban phat hanh 3.0.0",
        "releaseNotesEn": "Release 3.0.0",
        "assets": {
          "arm64-v8a": {
            "url": "https://github.com/vu451/VuzTool-v2.1/releases/download/v3.0.0/app-arm64-v8a-release.apk",
            "sha256": "sha256:$sampleHashA",
            "signerCertSha256": "$sampleSigner",
            "sizeBytes": 28000000
          },
          "universal": {
            "url": "https://github.com/vu451/VuzTool-v2.1/releases/download/v3.0.0/app-universal-release.apk",
            "sha256": "$sampleSigner",
            "sizeBytes": 35000000
          }
        }
      }
    """.trimIndent()

    val parsed = VersionComparator.parseUpdateJson(manifestJson, listOf("arm64-v8a"))
    assertNotNull(parsed)
    assertEquals(5L, parsed!!.versionCode)
    assertEquals("3.0.0", parsed.versionName)
    assertEquals(sampleHashA, parsed.sha256)
    assertEquals(sampleSigner, parsed.signerCertSha256)
    assertEquals(28_000_000L, parsed.sizeBytes)

    // Debug APK must never outrank a signed release APK even if ABI matches
    val assets = JSONArray(
      """
      [
        {"name":"app-arm64-v8a-debug.apk","browser_download_url":"https://example.com/app-arm64-v8a-debug.apk","size":20000000},
        {"name":"app-universal-release.apk","browser_download_url":"https://example.com/app-universal-release.apk","digest":"sha256:$sampleHashA","size":35000000}
      ]
      """.trimIndent(),
    )
    val selected = VersionComparator.selectBestApkAsset(assets, listOf("arm64-v8a"))
    assertNotNull(selected)
    assertEquals("app-universal-release.apk", selected!!.name)
  }

  @Test
  fun vuzKitVxCommandsAndNineRouterTestJson_areAllowedAtExpectedTiersAndParsedCleanly() {
    for (cmd in listOf("vx start", "vx dev", "vx doctor", "vx stop")) {
      val decision = PolicyEngine.evaluate(PolicyRequest(cmd))
      assertEquals("Expected T2 for $cmd", PolicyTier.T2_APPROVAL_REQUIRED, decision.tier)
      assertTrue(decision.allowed)
      assertFalse(decision.blocked)
    }

    for (cmd in listOf("vuz --kit-detect-key --json", "vuz --kit-test-endpoints --json")) {
      val decision = PolicyEngine.evaluate(PolicyRequest(cmd))
      assertEquals("Expected T0 for $cmd", PolicyTier.T0_READ_ONLY, decision.tier)
      assertTrue(decision.allowed)
      assertFalse(decision.blocked)
    }

    for (badCmd in listOf("vx start; rm -rf /", "vx $(whoami)", "vx ~/.ssh/id_rsa")) {
      val maliciousVx = PolicyEngine.evaluate(PolicyRequest(badCmd))
      assertEquals("Expected T3 for $badCmd", PolicyTier.T3_BLOCKED, maliciousVx.tier)
      assertTrue(maliciousVx.blocked)
    }

    val reportJson = """
      {
        "ok": false,
        "base_url": "http://127.0.0.1:20128",
        "model": "auto-code",
        "diagnosis": "/v1 OK nhung route Gemini that bai",
        "endpoints": [
          {"label":"OpenAI /v1/models","method":"GET","path":"/v1/models","status_code":200,"ok":true,"latency_ms":12,"detail":""},
          {"label":"Gemini generateContent","method":"POST","path":"/v1beta/models/auto-code:generateContent","status_code":404,"ok":false,"latency_ms":8,"detail":"Not Found"}
        ]
      }
    """.trimIndent()
    val parsedReport = VuzKitManager.parseNineRouterTestJson(reportJson)
    assertNotNull(parsedReport)
    assertFalse(parsedReport!!.ok)
    assertEquals(2, parsedReport.endpoints.size)
    assertTrue(parsedReport.endpoints[0].ok)
    assertEquals(404, parsedReport.endpoints[1].statusCode)
  }
}
