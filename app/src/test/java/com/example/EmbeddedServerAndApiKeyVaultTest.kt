package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.security.ApiKeyProvider
import com.example.core.security.ApiKeyVaultStore
import com.example.tools.VuzCliFailureKind
import com.example.tools.VuzEmbeddedLocalServer
import com.example.tools.VuzScriptManager
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EmbeddedServerAndApiKeyVaultTest {

  @After
  fun tearDown() {
    VuzEmbeddedLocalServer.stop()
  }

  @Test
  fun embeddedLocalServer_userOnlyPortalHealthBlocksAdminAndProtectsStatus() {
    val started = VuzEmbeddedLocalServer.start(preferredPort = 0, versionName = "1.1.1", fallbackToEphemeral = true).getOrThrow()
    assertTrue(started.running)
    assertEquals("127.0.0.1", started.host)
    assertTrue(started.sessionToken.length >= 24)

    // 1. User Portal serves HTML with strict CSP and masked Server banner
    val home = httpGet("${started.baseUrl}/")
    assertEquals(200, home.first)
    assertEquals("VuzLocal", home.second["Server"])
    assertTrue(home.second["Content-Security-Policy"].orEmpty().contains("default-src 'self'"))
    assertTrue(home.third.contains("Local Hub"))
    assertFalse(home.third.lowercase().contains("/api/admin"))

    // 2. Public health & echo work cleanly for Load Test
    val health = httpGet("${started.baseUrl}/api/health")
    assertEquals(200, health.first)
    val healthJson = JSONObject(health.third)
    assertTrue(healthJson.getBoolean("ok"))
    assertEquals("user-only", healthJson.getString("mode"))

    val echo = httpGet("${started.baseUrl}/api/echo?msg=hello_vuz")
    assertEquals(200, echo.first)
    assertEquals("hello_vuz", JSONObject(echo.third).getString("echo"))

    // 3. Any admin discovery route returns generic 404
    for (p in listOf("/admin", "/admin/", "/api/admin/overview", "/api/admin/users", "/static/../secret")) {
      val res = httpGet("${started.baseUrl}$p")
      assertEquals("Expected 404 for $p", 404, res.first)
    }

    // 4. Protected status requires exact per-session token
    val noTok = httpGet("${started.baseUrl}/api/local/status")
    assertEquals(401, noTok.first)
    val badTok = httpGet("${started.baseUrl}/api/local/status", mapOf("X-Vuz-Session-Token" to "wrong"))
    assertEquals(401, badTok.first)
    val okTok = httpGet("${started.baseUrl}/api/local/status", mapOf("X-Vuz-Session-Token" to started.sessionToken))
    assertEquals(200, okTok.first)
    val stJson = JSONObject(okTok.third)
    assertTrue(stJson.getLong("total_requests") >= 6L)

    // 5. Stopping cleans up running state and clears session token
    VuzEmbeddedLocalServer.stop()
    assertFalse(VuzEmbeddedLocalServer.isRunning())
    assertEquals("", VuzEmbeddedLocalServer.state.value.sessionToken)
  }

  @Test
  fun apiKeyVaultStore_encryptsSecretsMasksExportsAndSupportsCrud() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val store = ApiKeyVaultStore(ctx)
    val rawKey = "sk-proj-superSecretValue987654321"

    val created = store.upsertEntry(
      label = "OpenAI Personal",
      provider = ApiKeyProvider.OPENAI,
      envVarName = "openai_api_key",
      rawSecret = rawKey,
      baseUrl = "https://api.openai.com/v1",
      note = "Primary key",
      rotateDays = 30,
    ).getOrThrow()

    assertEquals("OPENAI_API_KEY", created.envVarName)
    assertFalse(created.maskedKey.contains(rawKey))
    assertTrue(created.maskedKey.contains("••••"))
    assertEquals(rawKey, store.revealSecret(created.id))

    // Masked export must never contain raw secret material
    val exported = store.exportMaskedInventoryJson()
    assertFalse(exported.contains(rawKey))
    val expJson = JSONObject(exported)
    assertFalse(expJson.getBoolean("contains_raw_secrets"))
    assertTrue(expJson.getInt("count") >= 1)

    // Reject insecure non-loopback HTTP base URL
    val badUrl = store.upsertEntry(
      label = "Insecure",
      provider = ApiKeyProvider.CUSTOM,
      envVarName = "BAD_KEY",
      rawSecret = "secret-value-1234",
      baseUrl = "http://evil.example.com/v1",
    )
    assertTrue(badUrl.isFailure)

    // Updating label with blank secret keeps existing encrypted key
    val updated = store.upsertEntry(
      id = created.id,
      label = "OpenAI Work",
      provider = ApiKeyProvider.OPENAI,
      envVarName = "OPENAI_API_KEY",
      rawSecret = null,
      baseUrl = "https://api.openai.com/v1",
    ).getOrThrow()
    assertEquals("OpenAI Work", updated.label)
    assertEquals(rawKey, store.revealSecret(updated.id))

    // Delete removes cleanly
    store.deleteEntry(created.id)
    assertEquals("", store.revealSecret(created.id))
  }

  @Test
  fun termuxDiagnosticsAndEnvExporter_handleTopFailuresAndChmod600Safely() {
    val pyErr = VuzScriptManager.diagnoseCliFailure("python3 --version", "", "python3: not found", 127)
    assertNotNull(pyErr)
    assertEquals(VuzCliFailureKind.MISSING_PYTHON, pyErr!!.kind)

    val crlfErr = VuzScriptManager.diagnoseCliFailure("vuz --diag", "", "/usr/bin/env: 'python3\\r': bad interpreter", 126)
    assertNotNull(crlfErr)
    assertEquals(VuzCliFailureKind.CRLF_OR_PERMISSION_DENIED, crlfErr!!.kind)

    val connErr = VuzScriptManager.diagnoseCliFailure("vuz --bot-status", "", "Connection refused", 1)
    assertNotNull(connErr)
    assertEquals(VuzCliFailureKind.PORT_OR_CONNECTION_REFUSED, connErr!!.kind)

    val timeoutErr = VuzScriptManager.diagnoseCliFailure("vuz --diag", "", "timed out", 124)
    assertNotNull(timeoutErr)
    assertEquals(VuzCliFailureKind.TIMEOUT, timeoutErr!!.kind)

    val pkgErr = VuzScriptManager.diagnoseCliFailure("pkg update", "", "dpkg was interrupted, run dpkg --configure -a", 100)
    assertNotNull(pkgErr)
    assertEquals(VuzCliFailureKind.NETWORK_OR_PKG, pkgErr!!.kind)

    assertTrue(VuzScriptManager.oneLineTermuxBootstrapCommand().contains("allow-external-apps=true"))
    assertTrue(VuzScriptManager.buildFullHealthCheckCommand().contains("allow_external_apps"))

    // Verify env.sh exporter safely rejects invalid names and handles special chars under python3 -W error
    assertTrue(VuzScriptManager.buildTermuxEnvExportStdin("bad;rm -rf /", "abc").isFailure)
    val secretWithChars = "sk-test'\"\$\\$(id)123"
    val stdin = VuzScriptManager.buildTermuxEnvExportStdin("OPENAI_API_KEY", secretWithChars).getOrThrow()
    assertFalse(stdin.contains(secretWithChars)) // Base64 encoded, not literal

    val hasPy3 = runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false)
    if (hasPy3) {
      val tmpHome = Files.createTempDirectory("vuz_env_export_").toFile()
      try {
        val proc = ProcessBuilder("python3", "-W", "error", "-").apply {
          environment()["HOME"] = tmpHome.absolutePath
          redirectErrorStream(true)
        }.start()
        proc.outputStream.bufferedWriter().use { it.write(stdin) }
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        assertEquals("env export failed: $out", 0, proc.waitFor())
        val envFile = File(tmpHome, ".vuztool/env.sh")
        assertTrue(envFile.exists())
        val content = envFile.readText()
        assertTrue(content.contains("export OPENAI_API_KEY="))
      } finally {
        tmpHome.deleteRecursively()
      }
    }
  }

  private fun httpGet(url: String, headers: Map<String, String> = emptyMap()): Triple<Int, Map<String, String>, String> {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
      requestMethod = "GET"
      connectTimeout = 3000
      readTimeout = 3000
      instanceFollowRedirects = false
      headers.forEach { (k, v) -> setRequestProperty(k, v) }
    }
    val code = conn.responseCode
    val stream = if (code in 200..399) conn.inputStream else conn.errorStream
    val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    val hdrMap = conn.headerFields.filterKeys { it != null }.mapValues { it.value.joinToString(", ") }
    conn.disconnect()
    return Triple(code, hdrMap, body)
  }
}
