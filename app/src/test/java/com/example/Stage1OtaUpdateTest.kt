package com.example

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import com.example.data.local.AppPreferences
import com.example.data.remote.VersionComparator
import com.example.data.remote.VersionComparator.optCleanString
import com.example.data.remote.VuzServerClient
import com.example.tools.ApkInstallManager
import com.example.tools.OtaDownloadWorker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage1OtaUpdateTest {

  @Test
  fun versionComparator_usesIntegerVersionCode_andNeverLoopsWhenRunningMatchesTag() {
    // Previously "1.0.0-18" > "1.0.0" always looped! Now runningVersionCode == 18 stops the loop.
    assertFalse(
      VersionComparator.isUpdateAvailable(
        candidateVersionCode = 18L,
        runningVersionCode = 18L,
        candidateVersionName = "1.0.0-18",
        runningVersionName = "1.0.0",
      ),
    )
    // Newer versionCode triggers update
    assertTrue(
      VersionComparator.isUpdateAvailable(
        candidateVersionCode = 19L,
        runningVersionCode = 18L,
        candidateVersionName = "1.0.0-19",
        runningVersionName = "1.0.0",
      ),
    )
    // Older versionCode never triggers update
    assertFalse(
      VersionComparator.isUpdateAvailable(
        candidateVersionCode = 17L,
        runningVersionCode = 18L,
        candidateVersionName = "1.0.0-17",
        runningVersionName = "1.0.0",
      ),
    )
    // Paused release never triggers update
    assertFalse(
      VersionComparator.isUpdateAvailable(
        candidateVersionCode = 99L,
        runningVersionCode = 18L,
        candidateVersionName = "2.0.0",
        runningVersionName = "1.0.0",
        isPaused = true,
      ),
    )
  }

  @Test
  fun nullBodyAndLiteralNullStrings_areNeverDisplayedAsNull() {
    val json = JSONObject("""{"body": null, "notes": "null", "clean": "  Sửa lỗi OTA  "}""")
    assertEquals("", json.optCleanString("body"))
    assertEquals("", json.optCleanString("notes"))
    assertEquals("Sửa lỗi OTA", json.optCleanString("clean"))
    assertEquals("", VersionComparator.sanitizeReleaseNotes(null))
    assertEquals("", VersionComparator.sanitizeReleaseNotes("null"))
    assertEquals("", VersionComparator.sanitizeReleaseNotes("  undefined "))

    assertEquals(18L, VersionComparator.extractBuildNumberFromTag("v1.0.0-18"))
    assertEquals(42L, VersionComparator.extractBuildNumberFromTag("1.0.0-42"))
    assertNull(VersionComparator.extractBuildNumberFromTag("v1.0.0"))
  }

  @Test
  fun parseUpdateJson_andSelectBestApkAsset_pickMatchingAbiAndReleaseApk() {
    val manifestJson = """
      {
        "versionCode": 21,
        "versionName": "1.0.0-21",
        "mandatory": true,
        "minVersionCode": 10,
        "releaseNotesVi": "Cập nhật bảo mật",
        "releaseNotesEn": "Security update",
        "sha256": "fallbacksha",
        "apkUrl": "https://example.com/universal.apk",
        "sizeBytes": 12345,
        "minSdk": 26,
        "assets": {
          "arm64-v8a": {
            "url": "https://example.com/app-arm64-v8a-release.apk",
            "sha256": "ARM64SHA256",
            "sizeBytes": 35000000
          },
          "universal": {
            "url": "https://example.com/app-universal-release.apk",
            "sha256": "UNISHA256",
            "sizeBytes": 42000000
          }
        }
      }
    """.trimIndent()
    val parsed = VersionComparator.parseUpdateJson(manifestJson, listOf("arm64-v8a", "armeabi-v7a"))
    assertNotNull(parsed)
    assertEquals(21L, parsed!!.versionCode)
    assertTrue(parsed.mandatory)
    assertEquals(10L, parsed.minVersionCode)
    assertEquals("https://example.com/app-arm64-v8a-release.apk", parsed.apkUrl)
    assertEquals("arm64sha256", parsed.sha256)
    assertEquals(35000000L, parsed.sizeBytes)

    // Fallback when update.json is malformed
    assertNull(VersionComparator.parseUpdateJson("{bad json"))

    // GitHub asset list should prefer arm64-v8a-release over arm64-v8a-debug or x86_64-release
    val assets = JSONArray(
      """
      [
        {"name":"app-arm64-v8a-debug.apk","browser_download_url":"https://example.com/dbg.apk","size":30000000},
        {"name":"app-x86_64-release.apk","browser_download_url":"https://example.com/x86.apk","size":31000000},
        {"name":"app-arm64-v8a-release.apk","browser_download_url":"https://example.com/rel.apk","digest":"sha256:AABBCC","size":29000000}
      ]
      """.trimIndent(),
    )
    val best = VersionComparator.selectBestApkAsset(assets, listOf("arm64-v8a"))
    assertNotNull(best)
    assertEquals("app-arm64-v8a-release.apk", best!!.name)
    assertEquals("aabbcc", best.sha256)
  }

  @Test
  fun otaBackendClient_handlesNullNotes_andComputesCorrectHasUpdateWithVersionCode() = runBlocking {
    val server = MockWebServer()
    server.start()
    try {
      server.enqueue(
        MockResponse().setBody(
          """
          {
            "release": {
              "channel": "Stable",
              "version": "1.0.0-18",
              "version_code": 18,
              "apk_url": "https://example.com/app-arm64-v8a-release.apk",
              "apk_sha256": "abc123",
              "release_notes": null,
              "is_paused": 0,
              "min_version_code": 4
            }
          }
          """.trimIndent(),
        ),
      )
      val client = VuzServerClient(OkHttpClient())
      val baseUrl = server.url("/").toString().trimEnd('/')
      // Wait: local MockWebServer uses http://127.0.0.1 which is explicitly allowed
      val sameBuild = client.checkForAppUpdate(
        backendUrl = baseUrl,
        channel = "Stable",
        currentVersion = "1.0.0",
        currentVersionCode = 18L,
      ).getOrThrow()
      assertFalse(sameBuild.hasUpdate)
      assertEquals("", sameBuild.releaseNotes)
      assertFalse(sameBuild.releaseNotes.equals("null", ignoreCase = true))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun preferences_persistsDismissedUpdateVersionCode() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val prefs = AppPreferences(ctx)
    prefs.setDismissedUpdateVersionCode(18L)
    assertEquals(18L, prefs.settingsFlow.first().dismissedUpdateVersionCode)
    prefs.setDismissedUpdateVersionCode(22L)
    assertEquals(22L, prefs.settingsFlow.first().dismissedUpdateVersionCode)
  }

  @Test
  fun otaDownloadWorker_rejectsNonHttps_andRejectsCorruptedSha256() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val res = OtaDownloadWorker.executeOtaTransfer(
      context = ctx,
      downloadUrl = "http://insecure.example.com/app.apk",
      expectedSha = "",
      expectedSize = 1024L,
      versionTag = "1.0.0-19",
      allowLoopbackForTest = false,
    )
    assertTrue(res is ListenableWorker.Result.Failure)
    assertEquals(OtaDownloadWorker.ERR_INVALID_URL, res.outputData.getString(OtaDownloadWorker.KEY_ERROR_CODE))

    val server = MockWebServer()
    server.start()
    try {
      server.enqueue(MockResponse().setBody("FAKE_APK_PAYLOAD_BYTES"))
      val badShaRes = OtaDownloadWorker.executeOtaTransfer(
        context = ctx,
        downloadUrl = server.url("/app-arm64-v8a-release.apk").toString(),
        expectedSha = "0000000000000000000000000000000000000000000000000000000000000000",
        expectedSize = 22L,
        versionTag = "1.0.0-19",
        allowLoopbackForTest = true,
      )
      assertTrue(badShaRes is ListenableWorker.Result.Failure)
      assertEquals(OtaDownloadWorker.ERR_SHA256_MISMATCH, badShaRes.outputData.getString(OtaDownloadWorker.KEY_ERROR_CODE))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun apkInstallManager_reportsMissingFileSafely_acrossAndroidSdkLevels() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val missing = File(ctx.cacheDir, "does_not_exist_ota.apk")
    val check = ApkInstallManager.checkOtaSignature(ctx, missing)
    assertFalse(check.ok)
    assertFalse(check.mismatchDetected)
    assertTrue(Build.VERSION.SDK_INT >= 26)
  }

  @Test
  fun sha256SumsParser_extractsHashForSpecificAssetName() {
    val raw = """
      0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef  app-universal-release.apk
      fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210  app-arm64-v8a-release.apk
    """.trimIndent()
    assertEquals(
      "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",
      VersionComparator.parseSha256FromSumsText(raw, "app-arm64-v8a-release.apk"),
    )
    assertEquals("", VersionComparator.parseSha256FromSumsText(raw, "missing.apk"))
  }
}
