package com.example.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class BotActionResult(
  val success: Boolean,
  val message: String,
  val detail: String = "",
)

data class TelegramChatIdResult(
  val success: Boolean,
  val botUsername: String = "",
  val chatIds: List<String> = emptyList(),
  val message: String = "",
)

data class VuzBotMetricsSnapshot(
  val ok: Boolean = false,
  val version: String = "",
  val uptimeSec: Long = 0L,
  val messagesIn: Long = 0L,
  val messagesOut: Long = 0L,
  val llmCalls: Long = 0L,
  val llmErrors: Long = 0L,
  val toolsRun: Long = 0L,
  val confirmsPending: Long = 0L,
  val activeChannels: List<String> = emptyList(),
  val rateLimitedUsers: Int = 0,
  val errorMessage: String = "",
)

class BotWebhookClient(
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(20, TimeUnit.SECONDS)
      .build(),
  private val telegramApiBase: String = "https://api.telegram.org",
) {

  companion object {
    /**
     * Exact HMAC-SHA256 hex digest matching `vuzbot.py`:
     * message = f"{ts}.{raw_body}"
     */
    fun computeHmacSha256Hex(secret: String, timestampSec: Long, rawBodyBytes: ByteArray): String {
      val mac = Mac.getInstance("HmacSHA256").apply {
        init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
      }
      mac.update("$timestampSec.".toByteArray(StandardCharsets.UTF_8))
      mac.update(rawBodyBytes)
      return mac.doFinal().joinToString("") { "%02x".format(it) }
    }

    fun isAllowedGatewayUrl(rawUrl: String): Boolean {
      val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
      val scheme = uri.scheme?.lowercase().orEmpty()
      val host = uri.host?.lowercase().orEmpty()
      return scheme == "https" || (scheme == "http" && host in setOf("127.0.0.1", "localhost"))
    }
  }

  suspend fun verifyTelegramBot(rawToken: String): BotActionResult = withContext(Dispatchers.IO) {
    val token = rawToken.trim()
    if (token.isBlank()) {
      return@withContext BotActionResult(false, "Thiếu Telegram Bot Token.")
    }
    val base = telegramApiBase.trimEnd('/')
    val req = Request.Builder()
      .url("$base/bot$token/getMe")
      .header("Accept", "application/json")
      .get()
      .build()

    runCatching {
      httpClient.newCall(req).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (!resp.isSuccessful || json?.optBoolean("ok", false) != true) {
          val desc = json?.optString("description").orEmpty().ifBlank { "HTTP ${resp.code}" }
          return@use BotActionResult(false, "Telegram lỗi: ${sanitizeSecret(desc, token)}")
        }
        val res = json.optJSONObject("result")
        val botUser = res?.optString("username").orEmpty()
        val firstName = res?.optString("first_name").orEmpty()
        BotActionResult(
          success = true,
          message = "Bot kết nối OK: @$botUser ($firstName)",
          detail = "Bot ID: ${res?.optLong("id") ?: 0L}",
        )
      }
    }.getOrElse { e ->
      BotActionResult(false, "Lỗi kết nối Telegram: ${sanitizeSecret(e.message ?: "IOException", token)}")
    }
  }

  /**
   * Verifies [rawToken] via `getMe` and fetches recent unique `chat.id` values via `getUpdates`
   * so the user can auto-fill `Allowed Chat ID` right after sending `/start` to their bot.
   */
  suspend fun detectTelegramChatId(rawToken: String): TelegramChatIdResult = withContext(Dispatchers.IO) {
    val token = rawToken.trim()
    if (token.isBlank()) {
      return@withContext TelegramChatIdResult(false, message = "Hãy dán Telegram Bot Token (từ @BotFather) trước.")
    }
    val base = telegramApiBase.trimEnd('/')
    val meRes = verifyTelegramBot(token)
    if (!meRes.success) {
      return@withContext TelegramChatIdResult(false, message = meRes.message)
    }
    val botUsername = Regex("""@([A-Za-z0-9_]+)""").find(meRes.message)?.groupValues?.getOrNull(1).orEmpty()

    val req = Request.Builder()
      .url("$base/bot$token/getUpdates?limit=20&timeout=0")
      .header("Accept", "application/json")
      .get()
      .build()

    runCatching {
      httpClient.newCall(req).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (!resp.isSuccessful || json?.optBoolean("ok", false) != true) {
          val desc = json?.optString("description").orEmpty().ifBlank { "HTTP ${resp.code}" }
          return@use TelegramChatIdResult(
            success = false,
            botUsername = botUsername,
            message = "Token hợp lệ (@${botUsername.ifBlank { "bot" }}), nhưng không đọc được getUpdates: ${sanitizeSecret(desc, token)}",
          )
        }
        val updates = json.optJSONArray("result") ?: JSONArray()
        val found = linkedSetOf<String>()
        for (i in updates.length() - 1 downTo 0) {
          val item = updates.optJSONObject(i) ?: continue
          val chatObj = item.optJSONObject("message")?.optJSONObject("chat")
            ?: item.optJSONObject("edited_message")?.optJSONObject("chat")
            ?: item.optJSONObject("my_chat_member")?.optJSONObject("chat")
            ?: item.optJSONObject("channel_post")?.optJSONObject("chat")
          val id = chatObj?.optLong("id")?.takeIf { it != 0L }?.toString()
          if (!id.isNullOrBlank()) found.add(id)
        }
        if (found.isEmpty()) {
          TelegramChatIdResult(
            success = true,
            botUsername = botUsername,
            chatIds = emptyList(),
            message = "Token OK (@${botUsername.ifBlank { "bot" }}) nhưng chưa có tin nhắn nào. Mở Telegram → nhắn /start cho bot rồi bấm 'Lấy ID' lại.",
          )
        } else {
          TelegramChatIdResult(
            success = true,
            botUsername = botUsername,
            chatIds = found.toList(),
            message = "OK (@${botUsername.ifBlank { "bot" }}) — đã tìm thấy Chat ID: ${found.joinToString(", ")}.",
          )
        }
      }
    }.getOrElse { e ->
      TelegramChatIdResult(
        success = false,
        botUsername = botUsername,
        message = "Lỗi kết nối Telegram: ${sanitizeSecret(e.message ?: "IOException", token)}",
      )
    }
  }

  suspend fun sendTelegramMessage(
    rawToken: String,
    chatId: String,
    text: String,
  ): BotActionResult = withContext(Dispatchers.IO) {
    val token = rawToken.trim()
    val cleanChat = chatId.trim()
    val cleanText = text.trim()
    if (token.isBlank() || cleanChat.isBlank()) {
      return@withContext BotActionResult(false, "Cần nhập đủ Telegram Bot Token và Chat ID.")
    }
    if (cleanText.isBlank()) {
      return@withContext BotActionResult(false, "Nội dung tin nhắn không được trống.")
    }
    val base = telegramApiBase.trimEnd('/')
    val payload = JSONObject()
      .put("chat_id", cleanChat)
      .put("text", cleanText.take(3800))
      .toString()

    val req = Request.Builder()
      .url("$base/bot$token/sendMessage")
      .header("Content-Type", "application/json")
      .post(payload.toRequestBody("application/json".toMediaType()))
      .build()

    runCatching {
      httpClient.newCall(req).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (!resp.isSuccessful || json?.optBoolean("ok", false) != true) {
          val desc = json?.optString("description").orEmpty().ifBlank { "HTTP ${resp.code}" }
          return@use BotActionResult(false, "Gửi Telegram thất bại: ${sanitizeSecret(desc, token)}")
        }
        val msgId = json.optJSONObject("result")?.optLong("message_id") ?: 0L
        BotActionResult(true, "Đã gửi Telegram tới $cleanChat (message #$msgId)")
      }
    }.getOrElse { e ->
      BotActionResult(false, "Lỗi mạng Telegram: ${sanitizeSecret(e.message ?: "IOException", token)}")
    }
  }

  suspend fun sendWebhookAlert(
    rawWebhookUrl: String,
    title: String,
    message: String,
    allowLocalHttp: Boolean = true,
  ): BotActionResult = withContext(Dispatchers.IO) {
    val cleanUrl = rawWebhookUrl.trim()
    val uri = runCatching { URI(cleanUrl) }.getOrNull()
      ?: return@withContext BotActionResult(false, "Webhook URL không hợp lệ.")
    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase().orEmpty()
    val validScheme = scheme == "https" || (allowLocalHttp && scheme == "http" && host in setOf("127.0.0.1", "localhost"))
    if (!validScheme || host.isBlank()) {
      return@withContext BotActionResult(false, "Webhook bắt buộc dùng HTTPS (HTTP chỉ hỗ trợ localhost).")
    }

    val combined = if (title.isNotBlank()) "[$title]\n$message" else message
    val payload = JSONObject()
      .put("source", "Vuz Tool v${com.example.BuildConfig.VERSION_NAME}")
      .put("title", title.ifBlank { "Vuz Tool Alert" })
      .put("content", combined.take(1900))
      .put("text", combined.take(3800))
      .put("timestamp", System.currentTimeMillis())
      .toString()

    val req = Request.Builder()
      .url(cleanUrl)
      .header("Content-Type", "application/json")
      .post(payload.toRequestBody("application/json".toMediaType()))
      .build()

    runCatching {
      httpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          BotActionResult(false, "Webhook trả về HTTP ${resp.code}")
        } else {
          BotActionResult(true, "Đã gửi Webhook tới $host (HTTP ${resp.code})")
        }
      }
    }.getOrElse { e ->
      BotActionResult(false, "Lỗi gửi Webhook: ${e.message ?: "IOException"}")
    }
  }

  suspend fun probeVuzBotHealth(gatewayUrl: String): BotActionResult = withContext(Dispatchers.IO) {
    val cleanBase = gatewayUrl.trim().trimEnd('/')
    if (!isAllowedGatewayUrl(cleanBase)) {
      return@withContext BotActionResult(false, "URL VuzBot phải là HTTPS hoặc http://127.0.0.1 / localhost.")
    }
    val req = Request.Builder()
      .url("$cleanBase/healthz")
      .header("Accept", "application/json")
      .get()
      .build()
    runCatching {
      httpClient.newCall(req).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        val obj = runCatching { JSONObject(body) }.getOrNull()
        if (resp.isSuccessful && obj?.optBoolean("ok", false) == true) {
          val ver = obj.optString("version", "")
          val up = obj.optLong("uptime", 0L)
          BotActionResult(
            success = true,
            message = "VuzBot Gateway Online (v$ver)",
            detail = "Uptime ${up}s · HTTP 200",
          )
        } else {
          BotActionResult(false, "VuzBot /healthz HTTP ${resp.code}", body.take(120))
        }
      }
    }.getOrElse { e ->
      BotActionResult(false, "Không kết nối được VuzBot ($cleanBase): ${e.message ?: "Offline"}")
    }
  }

  suspend fun fetchVuzBotMetrics(gatewayUrl: String): VuzBotMetricsSnapshot = withContext(Dispatchers.IO) {
    val cleanBase = gatewayUrl.trim().trimEnd('/')
    if (!isAllowedGatewayUrl(cleanBase)) {
      return@withContext VuzBotMetricsSnapshot(ok = false, errorMessage = "Invalid gateway URL")
    }
    val req = Request.Builder()
      .url("$cleanBase/metrics")
      .header("Accept", "application/json")
      .get()
      .build()
    runCatching {
      httpClient.newCall(req).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        val obj = JSONObject(body)
        val counters = obj.optJSONObject("counters") ?: JSONObject()
        val chArr = obj.optJSONArray("channels") ?: JSONArray()
        val channels = buildList {
          for (i in 0 until chArr.length()) {
            add(chArr.optString(i))
          }
        }.filter { it.isNotBlank() }
        VuzBotMetricsSnapshot(
          ok = resp.isSuccessful && obj.optBoolean("ok", false),
          version = obj.optString("version", ""),
          uptimeSec = obj.optLong("uptime", 0L),
          messagesIn = counters.optLong("messages_in", 0L),
          messagesOut = counters.optLong("messages_out", 0L),
          llmCalls = counters.optLong("llm_calls", 0L),
          llmErrors = counters.optLong("llm_errors", 0L),
          toolsRun = counters.optLong("tools_run", 0L),
          confirmsPending = counters.optLong("confirms_pending", 0L),
          activeChannels = channels,
          rateLimitedUsers = obj.optInt("rate_limited_users", 0),
        )
      }
    }.getOrElse { e ->
      VuzBotMetricsSnapshot(ok = false, errorMessage = e.message ?: "Offline")
    }
  }

  suspend fun sendVuzBotNotify(
    gatewayUrl: String,
    hmacSecret: String,
    text: String,
    tsOverride: Long? = null,
  ): BotActionResult = withContext(Dispatchers.IO) {
    val cleanBase = gatewayUrl.trim().trimEnd('/')
    val secret = hmacSecret.trim()
    val cleanText = text.trim()
    if (!isAllowedGatewayUrl(cleanBase)) {
      return@withContext BotActionResult(false, "URL VuzBot phải là HTTPS hoặc localhost.")
    }
    if (secret.isBlank()) {
      return@withContext BotActionResult(false, "Thiếu VuzBot Webhook Secret để ký HMAC-SHA256.")
    }
    if (cleanText.isBlank()) {
      return@withContext BotActionResult(false, "Nội dung thông báo không được trống.")
    }

    val ts = tsOverride ?: (System.currentTimeMillis() / 1000L)
    val bodyStr = JSONObject()
      .put("ts", ts)
      .put("text", cleanText.take(3500))
      .toString()
    val bodyBytes = bodyStr.toByteArray(StandardCharsets.UTF_8)
    val sig = computeHmacSha256Hex(secret, ts, bodyBytes)

    val req = Request.Builder()
      .url("$cleanBase/notify")
      .header("Content-Type", "application/json")
      .header("X-Signature", "sha256=$sig")
      .post(bodyBytes.toRequestBody("application/json".toMediaType()))
      .build()

    runCatching {
      httpClient.newCall(req).execute().use { resp ->
        val respBody = resp.body?.string().orEmpty()
        val obj = runCatching { JSONObject(respBody) }.getOrNull()
        if (resp.isSuccessful && obj?.optBoolean("ok", false) == true) {
          BotActionResult(true, "Đã đẩy /notify qua VuzBot (HMAC OK)", respBody.take(160))
        } else {
          val err = obj?.optString("error").orEmpty().ifBlank { "HTTP ${resp.code}" }
          BotActionResult(false, "VuzBot /notify lỗi: ${sanitizeSecret(err, secret)}")
        }
      }
    }.getOrElse { e ->
      BotActionResult(false, "Lỗi kết nối VuzBot /notify: ${sanitizeSecret(e.message ?: "IOException", secret)}")
    }
  }

  suspend fun askVuzBotHook(
    gatewayUrl: String,
    hmacSecret: String,
    userId: String,
    text: String,
    tsOverride: Long? = null,
  ): BotActionResult = withContext(Dispatchers.IO) {
    val cleanBase = gatewayUrl.trim().trimEnd('/')
    val secret = hmacSecret.trim()
    val cleanText = text.trim()
    if (!isAllowedGatewayUrl(cleanBase)) {
      return@withContext BotActionResult(false, "URL VuzBot phải là HTTPS hoặc localhost.")
    }
    if (secret.isBlank()) {
      return@withContext BotActionResult(false, "Thiếu VuzBot Webhook Secret để ký HMAC-SHA256.")
    }
    if (cleanText.isBlank()) {
      return@withContext BotActionResult(false, "Tin nhắn trống.")
    }

    val ts = tsOverride ?: (System.currentTimeMillis() / 1000L)
    val bodyStr = JSONObject()
      .put("ts", ts)
      .put("user_id", userId.ifBlank { "android_owner" })
      .put("text", cleanText.take(3500))
      .toString()
    val bodyBytes = bodyStr.toByteArray(StandardCharsets.UTF_8)
    val sig = computeHmacSha256Hex(secret, ts, bodyBytes)

    val req = Request.Builder()
      .url("$cleanBase/hook")
      .header("Content-Type", "application/json")
      .header("X-Signature", "sha256=$sig")
      .post(bodyBytes.toRequestBody("application/json".toMediaType()))
      .build()

    runCatching {
      httpClient.newCall(req).execute().use { resp ->
        val respBody = resp.body?.string().orEmpty()
        val obj = runCatching { JSONObject(respBody) }.getOrNull()
        val repliesArr = obj?.optJSONArray("replies")
        val replyText = if (repliesArr != null && repliesArr.length() > 0) {
          buildString {
            for (i in 0 until repliesArr.length()) {
              if (i > 0) append("\n")
              append(repliesArr.optString(i))
            }
          }
        } else {
          respBody.take(300)
        }
        if (resp.isSuccessful && obj?.optBoolean("ok", false) == true) {
          BotActionResult(true, replyText.ifBlank { "(OK)" }, "HTTP 200")
        } else {
          val err = obj?.optString("error").orEmpty().ifBlank { "HTTP ${resp.code}" }
          BotActionResult(false, "VuzBot /hook lỗi: ${sanitizeSecret(err, secret)}", replyText)
        }
      }
    }.getOrElse { e ->
      BotActionResult(false, "Lỗi kết nối VuzBot /hook: ${sanitizeSecret(e.message ?: "IOException", secret)}")
    }
  }

  private fun sanitizeSecret(input: String, secret: String): String {
    if (secret.isBlank()) return input
    return input.replace(secret, "***REDACTED***")
  }
}
