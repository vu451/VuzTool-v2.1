package com.example.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class BackendProbeResult(
  val reachable: Boolean,
  val statusCode: Int,
  val latencyMs: Long,
  val detail: String,
  val ed25519PublicKeyHex: String = "",
)

data class OtaReleaseInfo(
  val channel: String,
  val version: String,
  val apkUrl: String,
  val apkSha256: String,
  val termuxVersion: String,
  val releaseNotes: String,
  val isPaused: Boolean,
  val minVersionCode: Int = 1,
)

data class AppUpdateInfo(
  val hasUpdate: Boolean,
  val currentVersion: String,
  val latestVersion: String,
  val downloadUrl: String,
  val releasePageUrl: String,
  val sha256: String,
  val releaseNotes: String,
  val source: String,
  val isPaused: Boolean = false,
  val minVersionCode: Int = 1,
)

class VuzServerClient(
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .build(),
) {
  private val rng = SecureRandom()

  fun isAllowedBackendUrl(rawUrl: String): Pair<Boolean, String?> {
    val trimmed = rawUrl.trim()
    val uri = runCatching { URI(trimmed) }.getOrNull()
      ?: return false to "URL không hợp lệ / Invalid URL"
    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase().orEmpty()
    if (scheme == "https") return true to null
    if (scheme == "http" && host in setOf("127.0.0.1", "localhost", "10.0.2.2")) {
      return true to null
    }
    return false to "Bắt buộc HTTPS cho máy chủ từ xa (HTTP chỉ cho localhost/127.0.0.1)"
  }

  fun computeHmacSignature(
    deviceSecret: String,
    method: String,
    path: String,
    timestampSec: String,
    nonce: String,
    bodyBytes: ByteArray,
  ): String {
    val bodySha = MessageDigest.getInstance("SHA-256").digest(bodyBytes).joinToString("") { "%02x".format(it) }
    val canonical = "${method.uppercase()}\n$path\n$timestampSec\n$nonce\n$bodySha"
    val mac = Mac.getInstance("HmacSHA256").apply {
      init(SecretKeySpec(deviceSecret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
    }
    return mac.doFinal(canonical.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
  }

  private fun Request.Builder.withAntiReplay(
    accessToken: String?,
    deviceSecret: String?,
    deviceId: String?,
    method: String,
    path: String,
    bodyBytes: ByteArray,
  ): Request.Builder {
    if (!accessToken.isNullOrBlank()) {
      header("Authorization", "Bearer $accessToken")
    }
    if (!deviceSecret.isNullOrBlank()) {
      val ts = (System.currentTimeMillis() / 1000L).toString()
      val nonceBytes = ByteArray(12).also { rng.nextBytes(it) }
      val nonce = nonceBytes.joinToString("") { "%02x".format(it) }
      val sig = computeHmacSignature(deviceSecret, method, path, ts, nonce, bodyBytes)
      header("X-Vuz-Timestamp", ts)
      header("X-Vuz-Nonce", nonce)
      header("X-Vuz-Device-Id", deviceId.orEmpty().ifBlank { "ANDROID" })
      header("X-Vuz-Signature", sig)
    }
    return this
  }

  suspend fun probeHealth(baseUrl: String): BackendProbeResult = withContext(Dispatchers.IO) {
    val (ok, err) = isAllowedBackendUrl(baseUrl)
    if (!ok) return@withContext BackendProbeResult(false, 0, 0L, err ?: "Blocked URL")
    val cleanBase = baseUrl.trimEnd('/')
    val start = System.currentTimeMillis()
    runCatching {
      val req = Request.Builder().url("$cleanBase/api/health").get().build()
      httpClient.newCall(req).execute().use { resp ->
        val dt = System.currentTimeMillis() - start
        val body = resp.body?.string().orEmpty()
        val pubHex = runCatching { JSONObject(body).optString("ed25519_public_key_hex", "") }.getOrDefault("")
        BackendProbeResult(resp.isSuccessful, resp.code, dt, body.take(240).ifBlank { "HTTP ${resp.code}" }, pubHex)
      }
    }.getOrElse { e ->
      BackendProbeResult(false, 0, System.currentTimeMillis() - start, e.message ?: "Connection failed")
    }
  }

  suspend fun remoteRegister(baseUrl: String, username: String, password: String, deviceId: String): Result<JSONObject> =
    postJson(baseUrl, "/api/auth/register", JSONObject().apply {
      put("username", username)
      put("password", password)
      put("device_id", deviceId)
    })

  suspend fun remoteLogin(
    baseUrl: String,
    username: String,
    password: String,
    deviceId: String = "ANDROID",
  ): Result<JSONObject> =
    postJson(baseUrl, "/api/auth/login", JSONObject().apply {
      put("username", username)
      put("password", password)
      put("device_id", deviceId)
    })

  suspend fun verifyLicenseOnline(
    baseUrl: String,
    accessToken: String,
    deviceSecret: String?,
    deviceId: String,
  ): Result<JSONObject> =
    postJson(
      baseUrl = baseUrl,
      path = "/api/license/verify",
      bodyObj = JSONObject().apply {
        put("device_id", deviceId)
        put("client_clock_ms", System.currentTimeMillis())
      },
      accessToken = accessToken,
      deviceSecret = deviceSecret,
      deviceId = deviceId,
    )

  suspend fun redeemCodeOnline(
    baseUrl: String,
    accessToken: String,
    deviceSecret: String?,
    deviceId: String,
    code: String,
  ): Result<JSONObject> =
    postJson(
      baseUrl = baseUrl,
      path = "/api/license/redeem",
      bodyObj = JSONObject().apply {
        put("code", code)
        put("device_id", deviceId)
      },
      accessToken = accessToken,
      deviceSecret = deviceSecret,
      deviceId = deviceId,
    )

  suspend fun sendHeartbeat(
    baseUrl: String,
    accessToken: String,
    deviceSecret: String?,
    deviceId: String,
    cpuPct: Double,
    ramPct: Double,
    batteryTempC: Double,
  ): Result<JSONObject> =
    postJson(
      baseUrl = baseUrl,
      path = "/api/telemetry/heartbeat",
      bodyObj = JSONObject().apply {
        put("platform", "android")
        put("device_id", deviceId)
        put("cpu_pct", cpuPct)
        put("ram_pct", ramPct)
        put("battery_temp", batteryTempC)
      },
      accessToken = accessToken,
      deviceSecret = deviceSecret,
      deviceId = deviceId,
    )

  suspend fun submitPaymentRequest(
    baseUrl: String,
    accessToken: String,
    deviceSecret: String?,
    deviceId: String,
    planCode: String,
    method: String,
  ): Result<JSONObject> =
    postJson(
      baseUrl = baseUrl,
      path = "/api/payments/request",
      bodyObj = JSONObject().apply {
        put("plan_code", planCode)
        put("method", method)
        put("device_id", deviceId)
      },
      accessToken = accessToken,
      deviceSecret = deviceSecret,
      deviceId = deviceId,
    )

  suspend fun fetchPlans(baseUrl: String): Result<List<JSONObject>> = withContext(Dispatchers.IO) {
    val (ok, err) = isAllowedBackendUrl(baseUrl)
    if (!ok) return@withContext Result.failure(IllegalArgumentException(err ?: "Invalid URL"))
    val cleanBase = baseUrl.trimEnd('/')
    runCatching {
      val req = Request.Builder().url("$cleanBase/api/plans").get().build()
      httpClient.newCall(req).execute().use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) error("HTTP ${resp.code}: ${text.take(180)}")
        val arr = JSONObject(text).optJSONArray("plans") ?: return@use emptyList()
        buildList {
          for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { add(it) }
          }
        }
      }
    }
  }

  suspend fun fetchSignedPluginCatalogJson(catalogUrl: String): Result<String> = withContext(Dispatchers.IO) {
    val (ok, err) = isAllowedBackendUrl(catalogUrl)
    if (!ok) return@withContext Result.failure(IllegalArgumentException(err ?: "Blocked catalog URL"))
    runCatching {
      val req = Request.Builder()
        .url(catalogUrl.trim())
        .header("Accept", "application/json")
        .header("User-Agent", "KimVu-Android/1.0")
        .get()
        .build()
      httpClient.newCall(req).execute().use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) error("HTTP ${resp.code}: ${text.take(160)}")
        text
      }
    }
  }

  suspend fun fetchLatestOta(baseUrl: String, channel: String = "Stable"): Result<OtaReleaseInfo> =
    withContext(Dispatchers.IO) {
      val (ok, err) = isAllowedBackendUrl(baseUrl)
      if (!ok) return@withContext Result.failure(IllegalArgumentException(err ?: "Invalid URL"))
      val cleanBase = baseUrl.trimEnd('/')
      runCatching {
        val req = Request.Builder().url("$cleanBase/api/ota/latest?channel=$channel").get().build()
        httpClient.newCall(req).execute().use { resp ->
          val text = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) error("HTTP ${resp.code}: ${text.take(180)}")
          val rel = JSONObject(text).optJSONObject("release") ?: error("No release found for $channel")
          OtaReleaseInfo(
            channel = rel.optString("channel", channel),
            version = rel.optString("version", "1.0.0"),
            apkUrl = rel.optString("apk_url", ""),
            apkSha256 = rel.optString("apk_sha256", ""),
            termuxVersion = rel.optString("termux_version", "1.0.0"),
            releaseNotes = rel.optString("release_notes", ""),
            isPaused = rel.optInt("is_paused", 0) == 1,
            minVersionCode = rel.optInt("min_version_code", 1),
          )
        }
      }
    }

  suspend fun fetchLatestGithubRelease(
    repoSlug: String = "vu451/VuzTool-v2.1",
  ): Result<OtaReleaseInfo> = withContext(Dispatchers.IO) {
    runCatching {
      val req = Request.Builder()
        .url("https://api.github.com/repos/$repoSlug/releases/latest")
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "VuzTool-Android")
        .get()
        .build()
      httpClient.newCall(req).execute().use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) error("GitHub HTTP ${resp.code}")
        val json = JSONObject(text)
        val tag = json.optString("tag_name", "").removePrefix("v").ifBlank { "2.1.0" }
        val htmlUrl = json.optString("html_url", "https://github.com/$repoSlug/releases/latest")
        val body = json.optString("body", "").take(600)
        val assets = json.optJSONArray("assets")
        var apkUrl = htmlUrl
        var sha = ""
        if (assets != null) {
          for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "")
            if (name.endsWith(".apk", ignoreCase = true)) {
              apkUrl = a.optString("browser_download_url", htmlUrl)
              sha = a.optString("digest", "").removePrefix("sha256:")
              break
            }
          }
        }
        OtaReleaseInfo(
          channel = "GitHub",
          version = tag,
          apkUrl = apkUrl,
          apkSha256 = sha,
          termuxVersion = tag,
          releaseNotes = body.ifBlank { "Bản phát hành mới từ GitHub Releases ($tag)" },
          isPaused = false,
        )
      }
    }
  }

  suspend fun checkForAppUpdate(
    backendUrl: String,
    channel: String,
    currentVersion: String,
  ): Result<AppUpdateInfo> {
    val backendRes = if (backendUrl.isNotBlank()) fetchLatestOta(backendUrl, channel) else Result.failure(IllegalStateException("No backend"))
    val releaseAndSource: Pair<OtaReleaseInfo, String> = if (backendRes.isSuccess) {
      backendRes.getOrThrow() to "Vuz OTA Server"
    } else {
      val gh = fetchLatestGithubRelease().getOrElse { return Result.failure(it) }
      gh to "GitHub Releases"
    }
    val (rel, source) = releaseAndSource
    val newer = !rel.isPaused && compareVersions(rel.version, currentVersion) > 0
    val fallbackPage = "https://github.com/vu451/VuzTool-v2.1/releases/latest"
    val targetUrl = rel.apkUrl.takeIf { it.startsWith("https://") } ?: fallbackPage
    return Result.success(
      AppUpdateInfo(
        hasUpdate = newer,
        currentVersion = currentVersion,
        latestVersion = rel.version,
        downloadUrl = targetUrl,
        releasePageUrl = fallbackPage,
        sha256 = rel.apkSha256,
        releaseNotes = rel.releaseNotes,
        source = source,
        isPaused = rel.isPaused,
        minVersionCode = rel.minVersionCode,
      )
    )
  }

  companion object {
    fun compareVersions(candidate: String, current: String): Int {
      fun parseParts(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V")
          .split(".", "-", "_")
          .mapNotNull { seg -> seg.takeWhile { it.isDigit() }.toIntOrNull() }
          .ifEmpty { listOf(0) }
      val a = parseParts(candidate)
      val b = parseParts(current)
      val maxLen = maxOf(a.size, b.size)
      for (i in 0 until maxLen) {
        val ai = a.getOrElse(i) { 0 }
        val bi = b.getOrElse(i) { 0 }
        if (ai != bi) return ai.compareTo(bi)
      }
      return 0
    }
  }

  private suspend fun postJson(
    baseUrl: String,
    path: String,
    bodyObj: JSONObject,
    accessToken: String? = null,
    deviceSecret: String? = null,
    deviceId: String? = null,
  ): Result<JSONObject> = withContext(Dispatchers.IO) {
    val (ok, err) = isAllowedBackendUrl(baseUrl)
    if (!ok) return@withContext Result.failure(IllegalArgumentException(err ?: "Invalid URL"))
    val cleanBase = baseUrl.trimEnd('/')
    val bytes = bodyObj.toString().toByteArray(StandardCharsets.UTF_8)
    runCatching {
      val req = Request.Builder()
        .url("$cleanBase$path")
        .post(bytes.toRequestBody("application/json".toMediaType()))
        .withAntiReplay(accessToken, deviceSecret, deviceId, "POST", path, bytes)
        .build()
      httpClient.newCall(req).execute().use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) error("HTTP ${resp.code}: ${text.take(180)}")
        JSONObject(text)
      }
    }
  }
}
