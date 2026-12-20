package com.example.data.remote

import com.example.core.security.LocalBotConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

enum class BotErrorKind {
  MISSING_SECRET,
  INVALID_SECRET,
  SERVER_NO_SECRET,
  BAD_REQUEST,
  FORBIDDEN,
  TELEGRAM_ERROR,
  NETWORK_OFFLINE,
  TIMEOUT,
  INVALID_JSON,
  INVALID_PORT,
  UNKNOWN,
}

sealed class BotResult<out T> {
  data class Success<T>(val data: T) : BotResult<T>()
  data class Error(val kind: BotErrorKind, val message: String, val httpCode: Int = 0) : BotResult<Nothing>()
}

data class LocalBotHealth(
  val ok: Boolean,
  val botRunning: Boolean,
  val uptimeSec: Long,
  val port: Int,
  val version: String,
)

data class RamStats(
  val totalMb: Long,
  val availableMb: Long,
  val usedPercent: Double,
)

data class DiskStats(
  val totalGb: Double,
  val freeGb: Double,
  val usedPercent: Double,
)

data class BatteryStats(
  val available: Boolean,
  val percentage: Int? = null,
  val status: String = "",
  val plugged: String = "",
  val reason: String = "",
)

data class RouterStats(
  val reachable: Boolean,
  val httpCode: Int? = null,
)

data class LocalBotStatus(
  val ok: Boolean,
  val version: String,
  val uptimeSec: Long,
  val botRunning: Boolean,
  val botError: String = "",
  val port: Int,
  val ram: RamStats? = null,
  val disk: DiskStats? = null,
  val battery: BatteryStats = BatteryStats(available = false),
  val loadAvg: List<Double> = emptyList(),
  val router9: RouterStats = RouterStats(reachable = false),
)

data class LocalBotNotifyResult(
  val ok: Boolean,
  val dryRun: Boolean = false,
  val targets: Int = 0,
  val chars: Int = 0,
  val sent: Int = 0,
  val failed: Int = 0,
  val error: String = "",
)

data class LocalBotConfigUpdateResult(
  val ok: Boolean,
  val updated: List<String>,
  val restartRequired: Boolean,
)

data class LocalBotLogsResult(
  val ok: Boolean,
  val lines: List<String>,
)

/**
 * Pure loopback HTTP client for `termux_server/vzbot_server.py` (default `http://127.0.0.1:8765`).
 *
 * Security & reliability guarantees:
 * - Strictly targets `127.0.0.1:<port>` (rejects arbitrary hosts and reserved port 20128).
 * - Short timeouts: connect 2s, read 5s (12s for `/notify`).
 * - Returns [BotResult] and never throws exceptions to UI.
 * - Never logs `X-Local-Secret`, `BOT_TOKEN`, or request bodies.
 */
class LocalBotClient(
  private val baseHostOverride: String = LOOPBACK_HOST,
  baseClient: OkHttpClient? = null,
) {
  private val standardClient: OkHttpClient = (baseClient?.newBuilder() ?: OkHttpClient.Builder())
    .connectTimeout(2, TimeUnit.SECONDS)
    .readTimeout(5, TimeUnit.SECONDS)
    .writeTimeout(5, TimeUnit.SECONDS)
    .build()

  private val notifyClient: OkHttpClient = standardClient.newBuilder()
    .readTimeout(12, TimeUnit.SECONDS)
    .build()

  private fun buildBaseUrl(port: Int): BotResult<String> {
    if (!LocalBotConfig.isValidPort(port)) {
      return BotResult.Error(
        BotErrorKind.INVALID_PORT,
        "Cổng không hợp lệ (chỉ dùng 1024–65535, tránh cổng 20128 của 9Router).",
      )
    }
    val host = baseHostOverride.trim().lowercase()
    if (host != "127.0.0.1" && host != "localhost") {
      return BotResult.Error(
        BotErrorKind.BAD_REQUEST,
        "LocalBotClient chỉ được phép kết nối tới 127.0.0.1 hoặc localhost.",
      )
    }
    return BotResult.Success("http://$host:$port")
  }

  private fun requireSecret(secret: String): BotResult<String> {
    val clean = secret.trim()
    if (clean.isEmpty()) {
      return BotResult.Error(
        BotErrorKind.MISSING_SECRET,
        "Chưa nhập Local API Secret. Nhấn 'Tạo ngẫu nhiên' hoặc dán secret từ vzbot-config show-config.",
      )
    }
    return BotResult.Success(clean)
  }

  suspend fun health(port: Int): BotResult<LocalBotHealth> = withContext(Dispatchers.IO) {
    val base = when (val b = buildBaseUrl(port)) {
      is BotResult.Success -> b.data
      is BotResult.Error -> return@withContext b
    }
    val req = Request.Builder()
      .url("$base/health")
      .header("Accept", "application/json")
      .get()
      .build()
    executeJson(standardClient, req) { obj ->
      LocalBotHealth(
        ok = obj.optBoolean("ok", false),
        botRunning = obj.optBoolean("bot_running", false),
        uptimeSec = obj.optLong("uptime_sec", 0L),
        port = obj.optInt("port", port),
        version = obj.optString("version", ""),
      )
    }
  }

  suspend fun status(port: Int, secret: String): BotResult<LocalBotStatus> = withContext(Dispatchers.IO) {
    val base = when (val b = buildBaseUrl(port)) {
      is BotResult.Success -> b.data
      is BotResult.Error -> return@withContext b
    }
    val sec = when (val s = requireSecret(secret)) {
      is BotResult.Success -> s.data
      is BotResult.Error -> return@withContext s
    }
    val req = Request.Builder()
      .url("$base/status")
      .header("Accept", "application/json")
      .header(HEADER_SECRET, sec)
      .get()
      .build()
    executeJson(standardClient, req) { obj ->
      val ramObj = obj.optJSONObject("ram")
      val diskObj = obj.optJSONObject("disk")
      val batObj = obj.optJSONObject("battery")
      val routerObj = obj.optJSONObject("router_9")
      val loadArr = obj.optJSONArray("loadavg")
      val load = buildList {
        if (loadArr != null) {
          for (i in 0 until loadArr.length()) {
            add(loadArr.optDouble(i, 0.0))
          }
        }
      }
      LocalBotStatus(
        ok = obj.optBoolean("ok", false),
        version = obj.optString("version", ""),
        uptimeSec = obj.optLong("uptime_sec", 0L),
        botRunning = obj.optBoolean("bot_running", false),
        botError = obj.optString("bot_error", "").takeIf { it != "null" }.orEmpty(),
        port = obj.optInt("port", port),
        ram = ramObj?.let {
          RamStats(
            totalMb = it.optLong("total_mb", 0L),
            availableMb = it.optLong("available_mb", 0L),
            usedPercent = it.optDouble("used_percent", 0.0),
          )
        },
        disk = diskObj?.let {
          DiskStats(
            totalGb = it.optDouble("total_gb", 0.0),
            freeGb = it.optDouble("free_gb", 0.0),
            usedPercent = it.optDouble("used_percent", 0.0),
          )
        },
        battery = batObj?.let {
          BatteryStats(
            available = it.optBoolean("available", false),
            percentage = if (it.has("percentage") && !it.isNull("percentage")) it.optInt("percentage") else null,
            status = it.optString("status", ""),
            plugged = it.optString("plugged", ""),
            reason = it.optString("reason", ""),
          )
        } ?: BatteryStats(available = false),
        loadAvg = load,
        router9 = routerObj?.let {
          RouterStats(
            reachable = it.optBoolean("reachable", false),
            httpCode = if (it.has("http") && !it.isNull("http")) it.optInt("http") else null,
          )
        } ?: RouterStats(reachable = false),
      )
    }
  }

  suspend fun notify(
    port: Int,
    secret: String,
    text: String,
    chatId: String? = null,
    dryRun: Boolean = false,
  ): BotResult<LocalBotNotifyResult> = withContext(Dispatchers.IO) {
    val base = when (val b = buildBaseUrl(port)) {
      is BotResult.Success -> b.data
      is BotResult.Error -> return@withContext b
    }
    val sec = when (val s = requireSecret(secret)) {
      is BotResult.Success -> s.data
      is BotResult.Error -> return@withContext s
    }
    if (text.isBlank()) {
      return@withContext BotResult.Error(BotErrorKind.BAD_REQUEST, "Nội dung tin nhắn không được để trống.")
    }
    val payload = JSONObject().apply {
      put("text", text.take(4096))
      if (!chatId.isNullOrBlank()) {
        put("chat_id", chatId.trim().toLongOrNull() ?: chatId.trim())
      }
      if (dryRun) {
        put("dry_run", true)
      }
    }.toString()
    val req = Request.Builder()
      .url("$base/notify")
      .header("Accept", "application/json")
      .header(HEADER_SECRET, sec)
      .post(payload.toByteArray(StandardCharsets.UTF_8).toRequestBody(JSON_MEDIA_TYPE))
      .build()
    executeJson(notifyClient, req) { obj ->
      LocalBotNotifyResult(
        ok = obj.optBoolean("ok", false),
        dryRun = obj.optBoolean("dry_run", false),
        targets = obj.optInt("targets", 0),
        chars = obj.optInt("chars", 0),
        sent = obj.optInt("sent", 0),
        failed = obj.optInt("failed", 0),
        error = obj.optString("error", "").takeIf { it != "null" }.orEmpty(),
      )
    }
  }

  suspend fun updateConfig(
    port: Int,
    secret: String,
    botToken: String? = null,
    allowedChatIds: String? = null,
    newLocalPort: Int? = null,
    newApiSecret: String? = null,
  ): BotResult<LocalBotConfigUpdateResult> = withContext(Dispatchers.IO) {
    val base = when (val b = buildBaseUrl(port)) {
      is BotResult.Success -> b.data
      is BotResult.Error -> return@withContext b
    }
    val sec = when (val s = requireSecret(secret)) {
      is BotResult.Success -> s.data
      is BotResult.Error -> return@withContext s
    }
    val payloadObj = JSONObject()
    if (!botToken.isNullOrBlank()) payloadObj.put("BOT_TOKEN", botToken.trim())
    if (allowedChatIds != null) {
      val list = allowedChatIds.split(Regex("[,\\s;]+")).map { it.trim() }.filter { it.isNotBlank() }
      payloadObj.put("ALLOWED_CHAT_IDS", JSONArray(list))
    }
    if (newLocalPort != null) payloadObj.put("LOCAL_PORT", newLocalPort)
    if (!newApiSecret.isNullOrBlank()) payloadObj.put("LOCAL_API_SECRET", newApiSecret.trim())
    if (payloadObj.length() == 0) {
      return@withContext BotResult.Error(BotErrorKind.BAD_REQUEST, "Không có khóa cấu hình nào để đồng bộ.")
    }
    val req = Request.Builder()
      .url("$base/config")
      .header("Accept", "application/json")
      .header(HEADER_SECRET, sec)
      .post(payloadObj.toString().toByteArray(StandardCharsets.UTF_8).toRequestBody(JSON_MEDIA_TYPE))
      .build()
    executeJson(standardClient, req) { obj ->
      val arr = obj.optJSONArray("updated")
      val updatedKeys = buildList {
        if (arr != null) {
          for (i in 0 until arr.length()) add(arr.optString(i))
        }
      }
      LocalBotConfigUpdateResult(
        ok = obj.optBoolean("ok", false),
        updated = updatedKeys,
        restartRequired = obj.optBoolean("restart_required", false),
      )
    }
  }

  suspend fun logs(port: Int, secret: String, lines: Int = 50): BotResult<LocalBotLogsResult> = withContext(Dispatchers.IO) {
    val base = when (val b = buildBaseUrl(port)) {
      is BotResult.Success -> b.data
      is BotResult.Error -> return@withContext b
    }
    val sec = when (val s = requireSecret(secret)) {
      is BotResult.Success -> s.data
      is BotResult.Error -> return@withContext s
    }
    val clamped = lines.coerceIn(1, 500)
    val req = Request.Builder()
      .url("$base/logs?lines=$clamped")
      .header("Accept", "application/json")
      .header(HEADER_SECRET, sec)
      .get()
      .build()
    executeJson(standardClient, req) { obj ->
      val arr = obj.optJSONArray("lines")
      val outLines = buildList {
        if (arr != null) {
          for (i in 0 until arr.length()) add(arr.optString(i))
        }
      }
      LocalBotLogsResult(ok = obj.optBoolean("ok", false), lines = outLines)
    }
  }

  suspend fun shutdown(port: Int, secret: String): BotResult<Boolean> = withContext(Dispatchers.IO) {
    val base = when (val b = buildBaseUrl(port)) {
      is BotResult.Success -> b.data
      is BotResult.Error -> return@withContext b
    }
    val sec = when (val s = requireSecret(secret)) {
      is BotResult.Success -> s.data
      is BotResult.Error -> return@withContext s
    }
    val req = Request.Builder()
      .url("$base/shutdown")
      .header("Accept", "application/json")
      .header(HEADER_SECRET, sec)
      .post(ByteArray(0).toRequestBody(JSON_MEDIA_TYPE))
      .build()
    executeJson(standardClient, req) { obj -> obj.optBoolean("ok", false) }
  }

  private fun <T> executeJson(
    client: OkHttpClient,
    request: Request,
    parser: (JSONObject) -> T,
  ): BotResult<T> {
    return try {
      client.newCall(request).execute().use { resp ->
        val rawBody = resp.body?.string().orEmpty()
        val parsedObj = runCatching { JSONObject(rawBody) }.getOrNull()
        if (!resp.isSuccessful) {
          val serverErr = parsedObj?.optString("error").orEmpty().takeIf { it != "null" }.orEmpty()
          return mapHttpError(resp.code, serverErr)
        }
        if (parsedObj == null) {
          return BotResult.Error(
            BotErrorKind.INVALID_JSON,
            "Phản hồi từ Local Server không phải JSON hợp lệ (HTTP ${resp.code}).",
            resp.code,
          )
        }
        BotResult.Success(parser(parsedObj))
      }
    } catch (e: SocketTimeoutException) {
      BotResult.Error(
        BotErrorKind.TIMEOUT,
        "Hết thời gian chờ phản hồi từ Local Server (server chưa chạy hoặc sai port).",
      )
    } catch (e: ConnectException) {
      BotResult.Error(
        BotErrorKind.NETWORK_OFFLINE,
        "Không kết nối được VzBot Local Server (chưa bật vzbot-on hoặc sai port).",
      )
    } catch (e: UnknownHostException) {
      BotResult.Error(
        BotErrorKind.NETWORK_OFFLINE,
        "Không phân giải được địa chỉ localhost (127.0.0.1).",
      )
    } catch (t: Throwable) {
      BotResult.Error(
        BotErrorKind.UNKNOWN,
        "Lỗi kết nối Local Server: ${t.javaClass.simpleName}",
      )
    }
  }

  companion object {
    const val LOOPBACK_HOST = "127.0.0.1"
    const val HEADER_SECRET = "X-Local-Secret"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    fun mapHttpError(code: Int, serverError: String): BotResult.Error = when (code) {
      401 -> BotResult.Error(
        BotErrorKind.INVALID_SECRET,
        "Sai Local API Secret (HTTP 401). Nếu vừa bấm 'Tạo', hãy bấm 'Tắt Server' rồi 'Bật Server' để nạp secret mới (hoặc xem LOCAL_API_SECRET trong ~/.vuz-workstation/bot/.env).",
        code,
      )
      503 -> BotResult.Error(
        BotErrorKind.SERVER_NO_SECRET,
        "Server chưa có LOCAL_API_SECRET (HTTP 503). Chạy lại install.sh hoặc đẩy secret qua Termux.",
        code,
      )
      400 -> BotResult.Error(
        BotErrorKind.BAD_REQUEST,
        "Dữ liệu không hợp lệ (HTTP 400): ${serverError.ifBlank { "kiểm tra lại trường nhập" }}.",
        code,
      )
      403 -> BotResult.Error(
        BotErrorKind.FORBIDDEN,
        "Bị từ chối quyền (HTTP 403): ${serverError.ifBlank { "chat_id không nằm trong danh sách cho phép" }}.",
        code,
      )
      502 -> BotResult.Error(
        BotErrorKind.TELEGRAM_ERROR,
        "Telegram trả về lỗi (HTTP 502): ${serverError.ifBlank { "kiểm tra BOT_TOKEN hoặc mạng Internet" }}.",
        code,
      )
      else -> BotResult.Error(
        BotErrorKind.UNKNOWN,
        "Local Server trả về HTTP $code${if (serverError.isNotBlank()) ": $serverError" else ""}.",
        code,
      )
    }
  }
}
