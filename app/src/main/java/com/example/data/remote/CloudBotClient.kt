package com.example.data.remote

import com.example.core.security.CloudBotConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

enum class CloudErrorKind {
  INVALID_URL,
  MISSING_TOKEN,
  BAD_REQUEST,
  UNAUTHORIZED,
  SCOPE_PRO_ONLY,
  DEVICE_LIMIT,
  RATE_LIMITED,
  AI_ERROR,
  TELEGRAM_ERROR,
  NETWORK_OFFLINE,
  TIMEOUT,
  INVALID_JSON,
  UNKNOWN,
}

sealed class CloudResult<out T> {
  data class Success<T>(val data: T) : CloudResult<T>()
  data class Error(
    val kind: CloudErrorKind,
    val message: String,
    val httpCode: Int = 0,
    val reply: String = "",
  ) : CloudResult<Nothing>()
}

data class CloudHealth(
  val ok: Boolean,
  val name: String,
  val version: String,
)

data class CloudPairClaimResult(
  val ok: Boolean,
  val token: String,
  val deviceId: String,
  val deviceName: String,
  val scope: String = CloudBotConfig.SCOPE_FULL,
)

data class CloudProInfo(
  val active: Boolean = false,
  val untilEpochSec: Long = 0L,
  val shopEnabled: Boolean = false,
)

data class CloudMeSnapshot(
  val ok: Boolean,
  val deviceId: String,
  val deviceName: String,
  val deviceScope: String = CloudBotConfig.SCOPE_FULL,
  val model: String = "",
  val quotaUsed: Int = 0,
  val quotaLimit: Int = 40,
  val pro: CloudProInfo = CloudProInfo(),
)

data class CloudAskResult(
  val ok: Boolean,
  val reply: String,
)

/**
 * HTTPS-only API client matching `vz_cloud/worker.js` contract exactly.
 *
 * Security & reliability guarantees:
 * - Strictly requires `https://` in production ([allowInsecureForTest] is false by default).
 * - Short connect timeout (5s), 10s read timeout, 30s read timeout for `/api/ask`.
 * - Never throws exceptions to UI; returns [CloudResult].
 * - Never logs Bearer tokens or pairing codes.
 */
class CloudBotClient(
  private val allowInsecureForTest: Boolean = false,
  baseClient: OkHttpClient? = null,
) {
  private val standardClient: OkHttpClient = (baseClient?.newBuilder() ?: OkHttpClient.Builder())
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .writeTimeout(10, TimeUnit.SECONDS)
    .build()

  private val askClient: OkHttpClient = standardClient.newBuilder()
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

  private fun validateBaseUrl(rawUrl: String): CloudResult<String> {
    val clean = rawUrl.trim().trimEnd('/')
    if (clean.isEmpty()) {
      return CloudResult.Error(
        CloudErrorKind.INVALID_URL,
        "Hãy nhập Base URL của Vz Cloud Bot (ví dụ https://vz-bot.xxx.workers.dev).",
      )
    }
    val uri = runCatching { URI(clean) }.getOrNull()
    val scheme = uri?.scheme?.lowercase().orEmpty()
    val host = uri?.host?.lowercase().orEmpty()
    val schemeAllowed = scheme == "https" || (allowInsecureForTest && scheme == "http" && host in setOf("127.0.0.1", "localhost"))
    if (!schemeAllowed || host.isBlank()) {
      return CloudResult.Error(
        CloudErrorKind.INVALID_URL,
        "URL không hợp lệ — Cloud Bot chỉ chấp nhận địa chỉ https://.",
      )
    }
    return CloudResult.Success(clean)
  }

  private fun requireToken(rawToken: String): CloudResult<String> {
    val clean = rawToken.trim()
    if (clean.isEmpty()) {
      return CloudResult.Error(
        CloudErrorKind.MISSING_TOKEN,
        "Thiết bị chưa ghép đôi Cloud Bot. Nhắn /pair cho bot để lấy mã 8 số.",
      )
    }
    return CloudResult.Success(clean)
  }

  suspend fun health(rawBaseUrl: String): CloudResult<CloudHealth> = withContext(Dispatchers.IO) {
    val base = when (val b = validateBaseUrl(rawBaseUrl)) {
      is CloudResult.Success -> b.data
      is CloudResult.Error -> return@withContext b
    }
    val req = Request.Builder()
      .url("$base/api/health")
      .header("Accept", "application/json")
      .get()
      .build()
    executeJson(standardClient, req, isAskEndpoint = false) { obj ->
      CloudHealth(
        ok = obj.optBoolean("ok", false),
        name = obj.optString("name", ""),
        version = obj.optString("version", ""),
      )
    }
  }

  suspend fun claimPair(
    rawBaseUrl: String,
    rawCode: String,
    deviceName: String,
  ): CloudResult<CloudPairClaimResult> = withContext(Dispatchers.IO) {
    val base = when (val b = validateBaseUrl(rawBaseUrl)) {
      is CloudResult.Success -> b.data
      is CloudResult.Error -> return@withContext b
    }
    val digits = CloudBotConfig.sanitizePairingCode(rawCode)
    if (digits.length != 8) {
      return@withContext CloudResult.Error(
        CloudErrorKind.BAD_REQUEST,
        "Mã ghép đôi phải gồm đúng 8 chữ số (ví dụ 1234-5678).",
      )
    }
    val safeName = deviceName.replace(Regex("""[\r\n\[\]]"""), " ").trim().ifBlank { "Điện thoại" }.take(40)
    val payload = JSONObject()
      .put("code", digits)
      .put("device_name", safeName)
      .toString()

    val req = Request.Builder()
      .url("$base/api/pair/claim")
      .header("Accept", "application/json")
      .post(payload.toByteArray(StandardCharsets.UTF_8).toRequestBody(JSON_MEDIA_TYPE))
      .build()

    executeJson(standardClient, req, isAskEndpoint = false) { obj ->
      val rawScope = obj.optString("scope", CloudBotConfig.SCOPE_FULL).trim().lowercase()
      CloudPairClaimResult(
        ok = obj.optBoolean("ok", false),
        token = obj.optString("token", ""),
        deviceId = obj.optString("device_id", ""),
        deviceName = obj.optString("device_name", safeName),
        scope = if (rawScope == CloudBotConfig.SCOPE_PRO) CloudBotConfig.SCOPE_PRO else CloudBotConfig.SCOPE_FULL,
      )
    }
  }

  suspend fun me(rawBaseUrl: String, rawToken: String): CloudResult<CloudMeSnapshot> = withContext(Dispatchers.IO) {
    val base = when (val b = validateBaseUrl(rawBaseUrl)) {
      is CloudResult.Success -> b.data
      is CloudResult.Error -> return@withContext b
    }
    val token = when (val t = requireToken(rawToken)) {
      is CloudResult.Success -> t.data
      is CloudResult.Error -> return@withContext t
    }
    val req = Request.Builder()
      .url("$base/api/me")
      .header("Accept", "application/json")
      .header("Authorization", "Bearer $token")
      .get()
      .build()

    executeJson(standardClient, req, isAskEndpoint = false) { obj ->
      val dev = obj.optJSONObject("device")
      val quota = obj.optJSONObject("quota")
      val proObj = obj.optJSONObject("pro")
      val rawScope = dev?.optString("scope", CloudBotConfig.SCOPE_FULL)?.trim()?.lowercase().orEmpty()
      CloudMeSnapshot(
        ok = obj.optBoolean("ok", false),
        deviceId = dev?.optString("id").orEmpty(),
        deviceName = dev?.optString("name").orEmpty(),
        deviceScope = if (rawScope == CloudBotConfig.SCOPE_PRO) CloudBotConfig.SCOPE_PRO else CloudBotConfig.SCOPE_FULL,
        model = obj.optString("model", ""),
        quotaUsed = quota?.optInt("used", 0) ?: 0,
        quotaLimit = quota?.optInt("limit", 40) ?: 40,
        pro = CloudProInfo(
          active = proObj?.optBoolean("active", false) ?: false,
          untilEpochSec = proObj?.optLong("until", 0L) ?: 0L,
          shopEnabled = proObj?.optBoolean("shop", false) ?: false,
        ),
      )
    }
  }

  /**
   * Cloudflare KV can take a few seconds to propagate across edge regions right after claim.
   * Retries `/api/me` up to [maxAttempts] times spaced by [delayMs].
   */
  suspend fun fetchMeWithRetry(
    rawBaseUrl: String,
    rawToken: String,
    maxAttempts: Int = 3,
    delayMs: Long = 2000L,
  ): CloudResult<CloudMeSnapshot> {
    var lastError: CloudResult.Error? = null
    val tries = maxAttempts.coerceIn(1, 5)
    for (attempt in 1..tries) {
      when (val res = me(rawBaseUrl, rawToken)) {
        is CloudResult.Success -> return res
        is CloudResult.Error -> {
          lastError = res
          if (attempt < tries && (res.kind == CloudErrorKind.UNAUTHORIZED || res.kind == CloudErrorKind.NETWORK_OFFLINE || res.kind == CloudErrorKind.TIMEOUT)) {
            delay(delayMs)
          } else {
            return res
          }
        }
      }
    }
    return lastError ?: CloudResult.Error(CloudErrorKind.UNKNOWN, "Không thể kiểm tra /api/me.")
  }

  suspend fun notify(
    rawBaseUrl: String,
    rawToken: String,
    text: String,
  ): CloudResult<Boolean> = withContext(Dispatchers.IO) {
    val base = when (val b = validateBaseUrl(rawBaseUrl)) {
      is CloudResult.Success -> b.data
      is CloudResult.Error -> return@withContext b
    }
    val token = when (val t = requireToken(rawToken)) {
      is CloudResult.Success -> t.data
      is CloudResult.Error -> return@withContext t
    }
    val cleanText = text.trim()
    if (cleanText.isEmpty()) {
      return@withContext CloudResult.Error(CloudErrorKind.BAD_REQUEST, "Nội dung thông báo không được trống.")
    }
    val payload = JSONObject().put("text", cleanText.take(4096)).toString()
    val req = Request.Builder()
      .url("$base/api/notify")
      .header("Accept", "application/json")
      .header("Authorization", "Bearer $token")
      .post(payload.toByteArray(StandardCharsets.UTF_8).toRequestBody(JSON_MEDIA_TYPE))
      .build()
    executeJson(standardClient, req, isAskEndpoint = false) { obj ->
      obj.optBoolean("ok", false)
    }
  }

  suspend fun ask(
    rawBaseUrl: String,
    rawToken: String,
    text: String,
  ): CloudResult<CloudAskResult> = withContext(Dispatchers.IO) {
    val base = when (val b = validateBaseUrl(rawBaseUrl)) {
      is CloudResult.Success -> b.data
      is CloudResult.Error -> return@withContext b
    }
    val token = when (val t = requireToken(rawToken)) {
      is CloudResult.Success -> t.data
      is CloudResult.Error -> return@withContext t
    }
    val cleanText = text.trim()
    if (cleanText.isEmpty()) {
      return@withContext CloudResult.Error(CloudErrorKind.BAD_REQUEST, "Hãy nhập câu hỏi cho AI.")
    }
    val payload = JSONObject().put("text", cleanText.take(2000)).toString()
    val req = Request.Builder()
      .url("$base/api/ask")
      .header("Accept", "application/json")
      .header("Authorization", "Bearer $token")
      .post(payload.toByteArray(StandardCharsets.UTF_8).toRequestBody(JSON_MEDIA_TYPE))
      .build()
    executeJson(askClient, req, isAskEndpoint = true) { obj ->
      CloudAskResult(
        ok = obj.optBoolean("ok", false),
        reply = obj.optString("reply", ""),
      )
    }
  }

  suspend fun unpair(
    rawBaseUrl: String,
    rawToken: String,
  ): CloudResult<Boolean> = withContext(Dispatchers.IO) {
    val base = when (val b = validateBaseUrl(rawBaseUrl)) {
      is CloudResult.Success -> b.data
      is CloudResult.Error -> return@withContext b
    }
    val token = when (val t = requireToken(rawToken)) {
      is CloudResult.Success -> t.data
      is CloudResult.Error -> return@withContext t
    }
    val req = Request.Builder()
      .url("$base/api/unpair")
      .header("Accept", "application/json")
      .header("Authorization", "Bearer $token")
      .post("{}".toByteArray(StandardCharsets.UTF_8).toRequestBody(JSON_MEDIA_TYPE))
      .build()
    executeJson(standardClient, req, isAskEndpoint = false) { obj ->
      obj.optBoolean("ok", false)
    }
  }

  private fun <T> executeJson(
    client: OkHttpClient,
    request: Request,
    isAskEndpoint: Boolean,
    parser: (JSONObject) -> T,
  ): CloudResult<T> {
    return try {
      client.newCall(request).execute().use { resp ->
        val rawBody = resp.body?.string().orEmpty()
        val parsedObj = runCatching { JSONObject(rawBody) }.getOrNull()
        if (!resp.isSuccessful) {
          val serverErr = parsedObj?.optString("error").orEmpty().takeIf { it != "null" }.orEmpty()
          val serverReply = parsedObj?.optString("reply").orEmpty().takeIf { it != "null" }.orEmpty()
          return mapHttpError(resp.code, serverErr, serverReply, isAskEndpoint)
        }
        if (parsedObj == null) {
          return CloudResult.Error(
            CloudErrorKind.INVALID_JSON,
            "Phản hồi từ Cloud Bot không phải JSON hợp lệ (HTTP ${resp.code}).",
            resp.code,
          )
        }
        CloudResult.Success(parser(parsedObj))
      }
    } catch (e: SocketTimeoutException) {
      CloudResult.Error(
        CloudErrorKind.TIMEOUT,
        "Hết thời gian chờ phản hồi từ Cloud Bot. Thử lại sau nhé.",
      )
    } catch (e: ConnectException) {
      CloudResult.Error(
        CloudErrorKind.NETWORK_OFFLINE,
        "Không kết nối được tới Cloud Bot (kiểm tra mạng hoặc Base URL).",
      )
    } catch (e: UnknownHostException) {
      CloudResult.Error(
        CloudErrorKind.NETWORK_OFFLINE,
        "Không tìm thấy máy chủ Cloud Bot. Kiểm tra lại URL và kết nối mạng.",
      )
    } catch (t: Throwable) {
      CloudResult.Error(
        CloudErrorKind.UNKNOWN,
        "Lỗi kết nối Cloud Bot: ${t.javaClass.simpleName}",
      )
    }
  }

  companion object {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    fun mapHttpError(
      code: Int,
      serverError: String,
      serverReply: String,
      isAskEndpoint: Boolean,
    ): CloudResult.Error = when (code) {
      401 -> CloudResult.Error(
        CloudErrorKind.UNAUTHORIZED,
        "Thiết bị đã bị thu hồi, hãy ghép lại.",
        code,
      )
      403 -> CloudResult.Error(
        CloudErrorKind.SCOPE_PRO_ONLY,
        "Thiết bị này chỉ nhận trạng thái Pro.",
        code,
      )
      429 -> CloudResult.Error(
        CloudErrorKind.RATE_LIMITED,
        "Đợi 1 phút rồi thử lại (quá giới hạn 5 lần/phút).",
        code,
      )
      409 -> CloudResult.Error(
        CloudErrorKind.DEVICE_LIMIT,
        serverError.ifBlank { "Đã đủ 5 thiết bị, hãy /unpair bớt trong bot." },
        code,
      )
      400 -> CloudResult.Error(
        CloudErrorKind.BAD_REQUEST,
        serverError.ifBlank { "Mã ghép đôi sai hoặc đã hết hạn." },
        code,
      )
      502 -> if (isAskEndpoint && serverReply.isNotBlank()) {
        CloudResult.Error(
          CloudErrorKind.AI_ERROR,
          serverReply,
          code,
          reply = serverReply,
        )
      } else {
        CloudResult.Error(
          CloudErrorKind.TELEGRAM_ERROR,
          serverError.ifBlank { "Telegram hoặc dịch vụ cloud tạm lỗi (HTTP 502)." },
          code,
          reply = serverReply,
        )
      }
      else -> CloudResult.Error(
        CloudErrorKind.UNKNOWN,
        "Cloud Bot trả về HTTP $code${if (serverError.isNotBlank()) ": $serverError" else ""}.",
        code,
      )
    }
  }
}
