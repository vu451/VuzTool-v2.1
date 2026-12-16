package com.example.data.remote

import android.os.Build
import com.example.BuildConfig
import com.example.data.remote.VersionComparator.optCleanString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CertificatePinner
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
import java.security.cert.X509Certificate

data class AuthDiagnosticReport(
  val ok: Boolean,
  val diagnosisCode: String,
  val httpStatus: Int,
  val isHttps: Boolean,
  val tlsProtocol: String = "",
  val cipherSuite: String = "",
  val certSubject: String = "",
  val certExpiresInDays: Long? = null,
  val clockSkewSec: Long? = null,
  val tokenPresent: Boolean = false,
  val tokenValid: Boolean = false,
  val tokenExpired: Boolean = false,
  val errorCode: String = "NONE",
  val hints: List<String> = emptyList(),
)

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
  val versionCode: Long = 0L,
  val mandatory: Boolean = false,
  val releaseNotesEn: String = "",
  val sizeBytes: Long = 0L,
  val minSdk: Int = 26,
  val signerCertSha256: String = "",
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
  val currentVersionCode: Long = 0L,
  val latestVersionCode: Long = 0L,
  val mandatory: Boolean = false,
  val releaseNotesEn: String = "",
  val sizeBytes: Long = 0L,
  val minSdk: Int = 26,
  val signerCertSha256: String = "",
)

class VuzServerClient(
  private val httpClient: OkHttpClient = defaultPinnedClient(),
) {
  private val rng = SecureRandom()

  fun isAllowedBackendUrl(
    rawUrl: String,
    isDebugBuild: Boolean = BuildConfig.DEBUG,
  ): Pair<Boolean, String?> {
    val trimmed = rawUrl.trim()
    val uri = runCatching { URI(trimmed) }.getOrNull()
      ?: return false to "URL không hợp lệ / Invalid URL"
    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase().orEmpty()
    if (scheme == "https") return true to null
    val isAllowedHttpHost = host in setOf("127.0.0.1", "localhost") || (isDebugBuild && host == "10.0.2.2")
    if (scheme == "http" && isAllowedHttpHost) {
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
    localSessionToken: String? = null,
  ): Request.Builder {
    if (!localSessionToken.isNullOrBlank()) {
      header("X-Vuz-Session-Token", localSessionToken.trim())
    }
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

  suspend fun probeHealth(baseUrl: String, localSessionToken: String? = null): BackendProbeResult = withContext(Dispatchers.IO) {
    val (ok, err) = isAllowedBackendUrl(baseUrl)
    if (!ok) return@withContext BackendProbeResult(false, 0, 0L, err ?: "Blocked URL")
    val cleanBase = baseUrl.trimEnd('/')
    val start = System.currentTimeMillis()
    runCatching {
      val req = Request.Builder()
        .url("$cleanBase/api/health")
        .apply {
          if (!localSessionToken.isNullOrBlank()) header("X-Vuz-Session-Token", localSessionToken.trim())
        }
        .get()
        .build()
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

  suspend fun resolveReachableBackendUrl(configuredUrl: String): Pair<String, BackendProbeResult> {
    val primary = configuredUrl.trim().trimEnd('/').ifBlank { "http://127.0.0.1:8787" }
    val pRes = probeHealth(primary)
    if (pRes.reachable && pRes.detail.contains("vuz-unified-backend")) {
      return primary to pRes
    }
    val alt = when {
      primary.endsWith(":8787") -> primary.removeSuffix(":8787") + ":8788"
      primary.endsWith(":8788") -> primary.removeSuffix(":8788") + ":8787"
      else -> null
    }
    if (alt != null) {
      val altRes = probeHealth(alt)
      if (altRes.reachable && altRes.detail.contains("vuz-unified-backend")) {
        return alt to altRes
      }
    }
    return primary to pRes
  }

  suspend fun diagnoseAuth401(
    baseUrl: String,
    accessToken: String? = null,
    localSessionToken: String? = null,
    nowMs: Long = System.currentTimeMillis(),
  ): AuthDiagnosticReport = withContext(Dispatchers.IO) {
    val (allowed, urlErr) = isAllowedBackendUrl(baseUrl)
    val cleanBase = baseUrl.trimEnd('/')
    val isHttps = cleanBase.lowercase().startsWith("https://")
    if (!allowed) {
      return@withContext AuthDiagnosticReport(
        ok = false,
        diagnosisCode = "URL_BLOCKED",
        httpStatus = 0,
        isHttps = isHttps,
        errorCode = "VZ-4003",
        hints = listOf(urlErr ?: "URL must use HTTPS or localhost"),
      )
    }

    runCatching {
      val req = Request.Builder()
        .url("$cleanBase/api/diagnostics/auth")
        .apply {
          if (!localSessionToken.isNullOrBlank()) header("X-Vuz-Session-Token", localSessionToken.trim())
          if (!accessToken.isNullOrBlank()) header("Authorization", "Bearer ${accessToken.trim()}")
        }
        .get()
        .build()

      httpClient.newCall(req).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        val hs = resp.handshake
        val tlsProto = hs?.tlsVersion?.javaName.orEmpty()
        val cipher = hs?.cipherSuite?.javaName.orEmpty()
        val peerCert = hs?.peerCertificates?.firstOrNull() as? X509Certificate
        val certSubject = peerCert?.subjectX500Principal?.name.orEmpty().take(120)
        val certDays = peerCert?.notAfter?.time?.let { expMs ->
          TimeUnit.MILLISECONDS.toDays(expMs - nowMs)
        }

        val json = runCatching { JSONObject(body) }.getOrNull()
        val serverEpoch = json?.optLong("server_epoch_sec", 0L) ?: 0L
        val skewSec = if (serverEpoch > 0L) kotlin.math.abs((nowMs / 1000L) - serverEpoch) else null
        val jsonHints = buildList {
          val arr = json?.optJSONArray("hints")
          if (arr != null) {
            for (i in 0 until arr.length()) {
              arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
            }
          }
          if (skewSec != null && skewSec > 120L) {
            add("Device clock differs from server by ${skewSec}s (anti-replay allows ±300s). Sync automatic date/time.")
          }
        }

        if (resp.code == 401) {
          val code = json?.optString("code", "UNAUTHORIZED").orEmpty()
          val mappedErr = if (code == "LOCAL_TOKEN_REQUIRED" || code == "LOCAL_TOKEN_EXPIRED") "VZ-1002" else "VZ-1003"
          return@use AuthDiagnosticReport(
            ok = false,
            diagnosisCode = code.ifBlank { "HTTP_401" },
            httpStatus = 401,
            isHttps = isHttps,
            tlsProtocol = tlsProto,
            cipherSuite = cipher,
            certSubject = certSubject,
            certExpiresInDays = certDays,
            clockSkewSec = skewSec,
            tokenPresent = !accessToken.isNullOrBlank(),
            tokenValid = false,
            tokenExpired = code == "TOKEN_EXPIRED",
            errorCode = mappedErr,
            hints = jsonHints.ifEmpty {
              listOf(
                json?.optString("error").orEmpty().ifBlank {
                  "HTTP 401 Unauthorized — check X-Vuz-Session-Token or sign in again."
                }
              )
            },
          )
        }

        val diagCode = json?.optString("diagnosis_code", "HTTP_${resp.code}").orEmpty()
        val tokValid = json?.optBoolean("token_valid", false) ?: false
        val tokExpired = json?.optBoolean("token_expired", false) ?: false
        val mappedErr = when {
          !resp.isSuccessful -> "VZ-1001"
          diagCode == "TOKEN_EXPIRED" || diagCode == "INVALID_TOKEN" || diagCode == "MISSING_CREDENTIALS" -> "VZ-1003"
          else -> "NONE"
        }
        AuthDiagnosticReport(
          ok = resp.isSuccessful && (tokValid || accessToken.isNullOrBlank()),
          diagnosisCode = diagCode,
          httpStatus = resp.code,
          isHttps = isHttps,
          tlsProtocol = tlsProto,
          cipherSuite = cipher,
          certSubject = certSubject,
          certExpiresInDays = certDays,
          clockSkewSec = skewSec,
          tokenPresent = json?.optBoolean("token_present", !accessToken.isNullOrBlank()) ?: !accessToken.isNullOrBlank(),
          tokenValid = tokValid,
          tokenExpired = tokExpired,
          errorCode = mappedErr,
          hints = jsonHints,
        )
      }
    }.getOrElse { exc ->
      val msg = exc.message.orEmpty()
      val isTlsFailure = msg.contains("SSL", ignoreCase = true) ||
        msg.contains("Cert", ignoreCase = true) ||
        msg.contains("Trust", ignoreCase = true)
      AuthDiagnosticReport(
        ok = false,
        diagnosisCode = if (isTlsFailure) "TLS_HANDSHAKE_FAILED" else "CONNECTION_FAILED",
        httpStatus = 0,
        isHttps = isHttps,
        errorCode = if (isTlsFailure) "VZ-4003" else "VZ-1001",
        hints = listOf(msg.ifBlank { "Unable to reach diagnostic endpoint" }),
      )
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

  suspend fun refreshTokenOnline(
    baseUrl: String,
    refreshToken: String,
    deviceId: String,
  ): Result<JSONObject> =
    postJson(baseUrl, "/api/auth/refresh", JSONObject().apply {
      put("refresh_token", refreshToken)
      put("device_id", deviceId)
    })

  suspend fun fetchMeOnline(
    baseUrl: String,
    accessToken: String,
    deviceSecret: String?,
    deviceId: String,
  ): Result<JSONObject> =
    getJson(
      baseUrl = baseUrl,
      path = "/api/me",
      accessToken = accessToken,
      deviceSecret = deviceSecret,
      deviceId = deviceId,
    )

  suspend fun transferLicenseOnline(
    baseUrl: String,
    accessToken: String,
    deviceSecret: String?,
    deviceId: String,
  ): Result<JSONObject> =
    postJson(
      baseUrl = baseUrl,
      path = "/api/license/transfer",
      bodyObj = JSONObject().apply {
        put("device_id", deviceId)
      },
      accessToken = accessToken,
      deviceSecret = deviceSecret,
      deviceId = deviceId,
    )

  suspend fun claimCampaignOnline(
    baseUrl: String,
    accessToken: String,
    deviceSecret: String?,
    deviceId: String,
    campaignId: Long,
    proofCode: String,
  ): Result<JSONObject> =
    postJson(
      baseUrl = baseUrl,
      path = "/api/campaigns/claim",
      bodyObj = JSONObject().apply {
        put("campaign_id", campaignId)
        put("proof_code", proofCode)
      },
      accessToken = accessToken,
      deviceSecret = deviceSecret,
      deviceId = deviceId,
    )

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
        .header("User-Agent", "VzTool-Android/${com.example.BuildConfig.VERSION_NAME}")
        .get()
        .build()
      httpClient.newCall(req).execute().use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) error("HTTP ${resp.code}: ${text.take(160)}")
        text
      }
    }
  }

  suspend fun submitCommunityPlugin(
    baseUrl: String,
    accessToken: String,
    deviceSecret: String?,
    deviceId: String,
    id: String,
    name: String,
    version: String,
    description: String,
    category: String,
    pluginType: String,
    licenseType: String,
    sourceUrl: String,
    manifestJson: String,
    permissions: List<String>,
  ): Result<JSONObject> =
    postJson(
      baseUrl = baseUrl,
      path = "/api/plugins/register",
      bodyObj = JSONObject().apply {
        put("id", id.trim().lowercase())
        put("name", name.trim())
        put("version", version.trim().ifBlank { "1.0.0" })
        put("description", description.trim())
        put("category", category.trim().ifBlank { "custom" })
        put("plugin_type", pluginType.trim().ifBlank { "DECLARATIVE" })
        put("license_type", licenseType.trim().ifBlank { "MIT" })
        put("source_url", sourceUrl.trim())
        put("manifest_json", manifestJson)
        put("permissions", org.json.JSONArray(permissions))
      },
      accessToken = accessToken,
      deviceSecret = deviceSecret,
      deviceId = deviceId,
    )

  suspend fun ratePlugin(
    baseUrl: String,
    accessToken: String,
    deviceSecret: String?,
    deviceId: String,
    pluginId: String,
    rating: Int,
    comment: String = "",
  ): Result<JSONObject> =
    postJson(
      baseUrl = baseUrl,
      path = "/api/plugins/${pluginId.trim()}/rate",
      bodyObj = JSONObject().apply {
        put("rating", rating.coerceIn(1, 5))
        put("comment", comment.trim())
      },
      accessToken = accessToken,
      deviceSecret = deviceSecret,
      deviceId = deviceId,
    )

  suspend fun reportPluginAbuse(
    baseUrl: String,
    accessToken: String,
    deviceSecret: String?,
    deviceId: String,
    pluginId: String,
    reason: String,
    details: String = "",
  ): Result<JSONObject> =
    postJson(
      baseUrl = baseUrl,
      path = "/api/plugins/${pluginId.trim()}/report",
      bodyObj = JSONObject().apply {
        put("reason", reason.trim())
        put("details", details.trim())
      },
      accessToken = accessToken,
      deviceSecret = deviceSecret,
      deviceId = deviceId,
    )

  suspend fun recordPluginInstallHit(
    baseUrl: String,
    accessToken: String,
    deviceSecret: String?,
    deviceId: String,
    pluginId: String,
  ): Result<JSONObject> =
    postJson(
      baseUrl = baseUrl,
      path = "/api/plugins/${pluginId.trim()}/install-hit",
      bodyObj = JSONObject(),
      accessToken = accessToken,
      deviceSecret = deviceSecret,
      deviceId = deviceId,
    )

  suspend fun fetchRemoteConfigJson(
    baseUrl: String,
    env: String = "production",
    username: String = "",
    localSessionToken: String? = null,
  ): Result<String> = withContext(Dispatchers.IO) {
    val (ok, err) = isAllowedBackendUrl(baseUrl)
    if (!ok) return@withContext Result.failure(IllegalArgumentException(err ?: "Invalid URL"))
    val cleanBase = baseUrl.trimEnd('/')
    val encodedUser = java.net.URLEncoder.encode(username.trim(), "UTF-8")
    val url = "$cleanBase/api/config/remote?env=$env&username=$encodedUser"
    runCatching {
      val req = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .header("User-Agent", "VzTool-Android/${com.example.BuildConfig.VERSION_NAME}")
        .apply {
          if (!localSessionToken.isNullOrBlank()) header("X-Vuz-Session-Token", localSessionToken.trim())
        }
        .get()
        .build()
      httpClient.newCall(req).execute().use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) error("HTTP ${resp.code}: ${text.take(160)}")
        text
      }
    }
  }

  suspend fun fetchLatestOta(baseUrl: String, channel: String = "Stable", localSessionToken: String? = null): Result<OtaReleaseInfo> =
    withContext(Dispatchers.IO) {
      val (ok, err) = isAllowedBackendUrl(baseUrl)
      if (!ok) return@withContext Result.failure(IllegalArgumentException(err ?: "Invalid URL"))
      val cleanBase = baseUrl.trimEnd('/')
      runCatching {
        val req = Request.Builder()
          .url("$cleanBase/api/ota/latest?channel=$channel")
          .apply {
            if (!localSessionToken.isNullOrBlank()) header("X-Vuz-Session-Token", localSessionToken.trim())
          }
          .get()
          .build()
        httpClient.newCall(req).execute().use { resp ->
          val text = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) error("HTTP ${resp.code}: ${text.take(180)}")
          val rel = JSONObject(text).optJSONObject("release") ?: error("No release found for $channel")
          val notesVi = VersionComparator.sanitizeReleaseNotes(
            rel.optCleanString("release_notes_vi").ifBlank { rel.optCleanString("release_notes") },
          )
          val notesEn = VersionComparator.sanitizeReleaseNotes(
            rel.optCleanString("release_notes_en").ifBlank { notesVi },
          )
          val ver = rel.optCleanString("version", "1.0.0")
          val vCode = rel.optLong("version_code", 0L)
            .takeIf { it > 0L }
            ?: rel.optLong("versionCode", 0L).takeIf { it > 0L }
            ?: (VersionComparator.extractBuildNumberFromTag(ver) ?: 0L)
          OtaReleaseInfo(
            channel = rel.optCleanString("channel", channel),
            version = ver,
            apkUrl = rel.optCleanString("apk_url"),
            apkSha256 = com.example.tools.HashVerifier.normalizeSha256(rel.optCleanString("apk_sha256")),
            termuxVersion = rel.optCleanString("termux_version", "1.0.0"),
            releaseNotes = notesVi,
            isPaused = rel.optInt("is_paused", 0) == 1,
            minVersionCode = rel.optInt("min_version_code", 1),
            versionCode = vCode,
            mandatory = rel.optBoolean("mandatory", false) || rel.optInt("mandatory", 0) == 1,
            releaseNotesEn = notesEn,
            sizeBytes = rel.optLong("size_bytes", 0L).coerceAtLeast(0L),
            minSdk = rel.optInt("min_sdk", 26).coerceAtLeast(21),
            signerCertSha256 = com.example.tools.HashVerifier.normalizeSha256(
              rel.optCleanString("signer_cert_sha256").ifBlank { rel.optCleanString("signerCertSha256") },
            ),
          )
        }
      }
    }

  private fun fetchTextResource(url: String): String? =
    runCatching {
      if (!url.startsWith("https://")) return@runCatching null
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", "VuzTool-Android")
        .get()
        .build()
      httpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use null
        resp.body?.string()
      }
    }.getOrNull()

  suspend fun fetchLatestGithubRelease(
    repoSlug: String = "vu451/VuzTool-v2.1",
    supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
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
        val rawTag = json.optCleanString("tag_name").removePrefix("v").removePrefix("V")
        val tag = rawTag.ifBlank { "1.0.0" }
        val htmlUrl = json.optCleanString("html_url", "https://github.com/$repoSlug/releases/latest")
        val body = VersionComparator.sanitizeReleaseNotes(json.optCleanString("body")).take(1200)
        val assets = json.optJSONArray("assets")

        var releaseManifestUrl = ""
        var updateJsonUrl = ""
        var sumsUrl = ""
        if (assets != null) {
          for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optCleanString("name")
            when {
              name.equals("release-manifest.json", ignoreCase = true) -> {
                releaseManifestUrl = a.optCleanString("browser_download_url")
              }
              name.equals("update.json", ignoreCase = true) -> {
                updateJsonUrl = a.optCleanString("browser_download_url")
              }
              name.equals("SHA256SUMS.txt", ignoreCase = true) -> {
                sumsUrl = a.optCleanString("browser_download_url")
              }
            }
          }
        }

        val manifestUrlToRead = releaseManifestUrl.ifBlank { updateJsonUrl }
        val manifest = if (manifestUrlToRead.isNotBlank()) {
          fetchTextResource(manifestUrlToRead)?.let { VersionComparator.parseUpdateJson(it, supportedAbis) }
        } else null

        val bestApk = VersionComparator.selectBestApkAsset(assets, supportedAbis)
        var resolvedApkUrl = manifest?.apkUrl?.takeIf { it.isNotBlank() }
          ?: bestApk?.downloadUrl
          ?: htmlUrl
        var resolvedSha = com.example.tools.HashVerifier.normalizeSha256(
          manifest?.sha256?.takeIf { it.isNotBlank() } ?: bestApk?.sha256.orEmpty(),
        )
        if (resolvedSha.isBlank() && sumsUrl.isNotBlank() && bestApk != null) {
          val sumsText = fetchTextResource(sumsUrl).orEmpty()
          resolvedSha = VersionComparator.parseSha256FromSumsText(sumsText, bestApk.name)
        }
        val resolvedSize = manifest?.sizeBytes?.takeIf { it > 0L } ?: (bestApk?.sizeBytes ?: 0L)
        val resolvedVersionCode = manifest?.versionCode?.takeIf { it > 0L }
          ?: VersionComparator.extractBuildNumberFromTag(tag)
          ?: 0L
        val resolvedVersionName = manifest?.versionName?.takeIf { it.isNotBlank() } ?: tag
        val notesVi = VersionComparator.sanitizeReleaseNotes(
          manifest?.releaseNotesVi?.takeIf { it.isNotBlank() } ?: body,
        )
        val notesEn = VersionComparator.sanitizeReleaseNotes(
          manifest?.releaseNotesEn?.takeIf { it.isNotBlank() } ?: notesVi,
        )

        OtaReleaseInfo(
          channel = "GitHub",
          version = resolvedVersionName,
          apkUrl = resolvedApkUrl,
          apkSha256 = resolvedSha,
          termuxVersion = resolvedVersionName,
          releaseNotes = notesVi,
          isPaused = false,
          minVersionCode = (manifest?.minVersionCode ?: 1L).toInt().coerceAtLeast(1),
          versionCode = resolvedVersionCode,
          mandatory = manifest?.mandatory ?: false,
          releaseNotesEn = notesEn,
          sizeBytes = resolvedSize,
          minSdk = manifest?.minSdk ?: 26,
          signerCertSha256 = manifest?.signerCertSha256.orEmpty(),
        )
      }
    }
  }

  suspend fun checkForAppUpdate(
    backendUrl: String,
    channel: String,
    currentVersion: String,
    currentVersionCode: Long = 0L,
    supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
  ): Result<AppUpdateInfo> {
    val backendRes = if (backendUrl.isNotBlank()) fetchLatestOta(backendUrl, channel) else Result.failure(IllegalStateException("No backend"))
    val releaseAndSource: Pair<OtaReleaseInfo, String> = if (backendRes.isSuccess) {
      backendRes.getOrThrow() to "Vuz OTA Server"
    } else {
      val gh = fetchLatestGithubRelease(supportedAbis = supportedAbis).getOrElse { return Result.failure(it) }
      gh to "GitHub Releases"
    }
    val (rel, source) = releaseAndSource
    val newer = VersionComparator.isUpdateAvailable(
      candidateVersionCode = rel.versionCode,
      runningVersionCode = currentVersionCode,
      candidateVersionName = rel.version,
      runningVersionName = currentVersion,
      isPaused = rel.isPaused,
    )
    val isMandatory = rel.mandatory || (currentVersionCode in 1L until rel.minVersionCode.toLong())
    val fallbackPage = "https://github.com/vu451/VuzTool-v2.1/releases/latest"
    val targetUrl = rel.apkUrl.takeIf { it.startsWith("https://") } ?: fallbackPage
    val cleanNotesVi = VersionComparator.sanitizeReleaseNotes(rel.releaseNotes)
    val cleanNotesEn = VersionComparator.sanitizeReleaseNotes(rel.releaseNotesEn.ifBlank { cleanNotesVi })
    return Result.success(
      AppUpdateInfo(
        hasUpdate = newer,
        currentVersion = currentVersion,
        latestVersion = rel.version,
        downloadUrl = targetUrl,
        releasePageUrl = fallbackPage,
        sha256 = rel.apkSha256,
        releaseNotes = cleanNotesVi,
        source = source,
        isPaused = rel.isPaused,
        minVersionCode = rel.minVersionCode,
        currentVersionCode = currentVersionCode,
        latestVersionCode = rel.versionCode,
        mandatory = isMandatory,
        releaseNotesEn = cleanNotesEn,
        sizeBytes = rel.sizeBytes,
        minSdk = rel.minSdk,
        signerCertSha256 = rel.signerCertSha256,
      )
    )
  }

  companion object {
    fun buildConfiguredCertificatePinner(
      pinsCsv: String = BuildConfig.BACKEND_CERT_PINS,
    ): CertificatePinner? {
      val entries = pinsCsv.split(',', ';', '\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
      if (entries.isEmpty()) return null
      val builder = CertificatePinner.Builder()
      var addedCount = 0
      for (entry in entries) {
        val eqIdx = entry.indexOf('=')
        if (eqIdx <= 0) continue
        val host = entry.substring(0, eqIdx).trim()
        val pin = entry.substring(eqIdx + 1).trim()
        if (host.isNotBlank() && (pin.startsWith("sha256/") || pin.startsWith("sha1/"))) {
          runCatching {
            builder.add(host, pin)
            addedCount++
          }
        }
      }
      return if (addedCount > 0) builder.build() else null
    }

    fun defaultPinnedClient(
      pinsCsv: String = BuildConfig.BACKEND_CERT_PINS,
    ): OkHttpClient = OkHttpClient.Builder()
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .apply {
        buildConfiguredCertificatePinner(pinsCsv)?.let { certificatePinner(it) }
      }
      .build()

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

  private fun parseHttpError(code: Int, text: String): String {
    val apiErr = runCatching { JSONObject(text).optString("error", "") }.getOrDefault("").trim()
    return if (apiErr.isNotBlank()) "HTTP $code: $apiErr" else "HTTP $code: ${text.take(180)}"
  }

  private suspend fun getJson(
    baseUrl: String,
    path: String,
    accessToken: String? = null,
    deviceSecret: String? = null,
    deviceId: String? = null,
  ): Result<JSONObject> = withContext(Dispatchers.IO) {
    val (ok, err) = isAllowedBackendUrl(baseUrl)
    if (!ok) return@withContext Result.failure(IllegalArgumentException(err ?: "Invalid URL"))
    val cleanBase = baseUrl.trimEnd('/')
    val emptyBytes = ByteArray(0)
    runCatching {
      val req = Request.Builder()
        .url("$cleanBase$path")
        .get()
        .withAntiReplay(accessToken, deviceSecret, deviceId, "GET", path, emptyBytes)
        .build()
      httpClient.newCall(req).execute().use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) error(parseHttpError(resp.code, text))
        JSONObject(text)
      }
    }
  }

  private suspend fun postJson(
    baseUrl: String,
    path: String,
    bodyObj: JSONObject,
    accessToken: String? = null,
    deviceSecret: String? = null,
    deviceId: String? = null,
    localSessionToken: String? = null,
  ): Result<JSONObject> = withContext(Dispatchers.IO) {
    val (ok, err) = isAllowedBackendUrl(baseUrl)
    if (!ok) return@withContext Result.failure(IllegalArgumentException(err ?: "Invalid URL"))
    val cleanBase = baseUrl.trimEnd('/')
    val bytes = bodyObj.toString().toByteArray(StandardCharsets.UTF_8)
    runCatching {
      val req = Request.Builder()
        .url("$cleanBase$path")
        .post(bytes.toRequestBody("application/json".toMediaType()))
        .withAntiReplay(accessToken, deviceSecret, deviceId, "POST", path, bytes, localSessionToken)
        .build()
      httpClient.newCall(req).execute().use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) error(parseHttpError(resp.code, text))
        JSONObject(text)
      }
    }
  }
}
