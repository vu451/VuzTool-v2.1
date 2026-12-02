package com.example.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

data class BackendProbeResult(
  val reachable: Boolean,
  val statusCode: Int,
  val latencyMs: Long,
  val detail: String,
)

class VuzServerClient(
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .build(),
) {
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

  suspend fun probeHealth(baseUrl: String): BackendProbeResult = withContext(Dispatchers.IO) {
    val (ok, err) = isAllowedBackendUrl(baseUrl)
    if (!ok) return@withContext BackendProbeResult(false, 0, 0L, err ?: "Blocked URL")
    val cleanBase = baseUrl.trimEnd('/')
    val start = System.currentTimeMillis()
    runCatching {
      val req = Request.Builder().url("$cleanBase/api/health").get().build()
      httpClient.newCall(req).execute().use { resp ->
        val dt = System.currentTimeMillis() - start
        val body = resp.body?.string().orEmpty().take(240)
        BackendProbeResult(resp.isSuccessful, resp.code, dt, body.ifBlank { "HTTP ${resp.code}" })
      }
    }.getOrElse { e ->
      BackendProbeResult(false, 0, System.currentTimeMillis() - start, e.message ?: "Connection failed")
    }
  }

  suspend fun remoteLogin(baseUrl: String, username: String, password: String): Result<JSONObject> =
    withContext(Dispatchers.IO) {
      val (ok, err) = isAllowedBackendUrl(baseUrl)
      if (!ok) return@withContext Result.failure(IllegalArgumentException(err ?: "Invalid URL"))
      val cleanBase = baseUrl.trimEnd('/')
      runCatching {
        val payload = JSONObject().apply {
          put("username", username)
          put("password", password)
        }.toString()
        val req = Request.Builder()
          .url("$cleanBase/api/login")
          .post(payload.toRequestBody("application/json".toMediaType()))
          .build()
        httpClient.newCall(req).execute().use { resp ->
          val text = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            error("HTTP ${resp.code}: ${text.take(180)}")
          }
          JSONObject(text)
        }
      }
    }
}
