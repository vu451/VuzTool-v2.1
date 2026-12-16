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

data class BotActionResult(
  val success: Boolean,
  val message: String,
  val detail: String = "",
)

class BotWebhookClient(
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .build(),
  private val telegramApiBase: String = "https://api.telegram.org",
) {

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

  private fun sanitizeSecret(input: String, secret: String): String {
    if (secret.isBlank()) return input
    return input.replace(secret, "***REDACTED***")
  }
}
