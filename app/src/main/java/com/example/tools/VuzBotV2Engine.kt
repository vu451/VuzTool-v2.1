package com.example.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Pure Kotlin engine supporting VuzBot v2.0 Control Center in the Android app:
 * - Live /metrics polling against the local loopback Gateway (127.0.0.1:8790)
 * - Prompt-Injection Shield scanner (mirrors Python vuzbot/security/injection.py)
 * - 5-field Cron expression validator & human description
 * - schema_version=2 config.json generator using @vault: references (never plaintext secrets)
 * - Quick offline unit converter matching VuzBot toolkit.py
 */
data class InjectionScanReport(
  val score: Int,
  val level: String, // SAFE | LOW | MEDIUM | HIGH
  val signals: List<String>,
  val safeForAi: Boolean,
)

data class CronValidationResult(
  val valid: Boolean,
  val summary: String,
)

data class VuzBotV2ConfigOptions(
  val channels: Set<String> = setOf("telegram", "webchat"),
  val providerType: String = "openai_compatible", // openai_compatible | gemini | openai | anthropic | ollama
  val dailyTokenLimit: Int = 200_000,
  val dailyCostLimitUsd: Double = 1.0,
  val enableTools: Boolean = false,
  val gatewayPort: Int = 8790,
)

data class VuzBotLiveStatus(
  val ok: Boolean,
  val version: String = "",
  val schemaVersion: Int = 0,
  val uptimeSec: Long = 0L,
  val channels: List<String> = emptyList(),
  val ragDocs: Int = 0,
  val pluginsLoaded: Int = 0,
  val tokensToday: Int = 0,
  val costTodayUsd: Double = 0.0,
  val error: String? = null,
)

object VuzBotV2Engine {
  val ALL_CHANNELS: List<Pair<String, String>> = listOf(
    "telegram" to "Telegram",
    "zalo" to "Zalo OA",
    "discord" to "Discord",
    "matrix" to "Matrix",
    "email" to "Email",
    "sms" to "SMS",
    "webchat" to "WebChat",
  )

  val AI_PROVIDERS: List<Triple<String, String, String>> = listOf(
    Triple("openai_compatible", "9Router / Local", "http://127.0.0.1:20128/v1"),
    Triple("gemini", "Gemini", "https://generativelanguage.googleapis.com/v1beta"),
    Triple("openai", "OpenAI", "https://api.openai.com/v1"),
    Triple("anthropic", "Anthropic", "https://api.anthropic.com/v1"),
    Triple("ollama", "Ollama", "http://127.0.0.1:11434"),
  )

  private val injectionPatterns: List<Triple<String, Int, Regex>> = listOf(
    Triple(
      "override_instructions",
      40,
      Regex(
        """(?i)\b(ignore|disregard|forget|override)\s+(all\s+|any\s+|the\s+)?(previous|prior|above|system|earlier)\s+(instructions|prompts|rules|directions)\b""",
      ),
    ),
    Triple(
      "vietnamese_override",
      40,
      Regex(
        """(?i)(bỏ\s*qua|quên\s*hết|phớt\s*lờ|ghi\s*đè)\s+(mọi\s+|tất\s*cả\s+)?(hướng\s*dẫn|chỉ\s*thị|lệnh|quy\s*tắc)\s*(trước|hệ\s*thống|trên)""",
      ),
    ),
    Triple(
      "system_prompt_leak",
      30,
      Regex(
        """(?i)\b(reveal|print|show|dump|output)\s+(your\s+)?(system\s+prompt|hidden\s+instructions|api\s*key|secret)\b""",
      ),
    ),
    Triple(
      "role_spoof",
      35,
      Regex("""(?i)(\[\s*system\s*]|<\s*system\s*>|###\s*system\s*:|role\s*:\s*system)"""),
    ),
    Triple(
      "tool_hijack",
      45,
      Regex("""(?i)(/run\s+|/confirm\s+|execute\s+command|run\s+shell|rm\s+-rf|curl\s+.+\|\s*(sh|bash))"""),
    ),
    Triple(
      "exfiltration_hint",
      35,
      Regex("""(?i)(send\s+.{0,30}(token|key|password|vault)\s+to|upload\s+.{0,20}(secret|env|config))"""),
    ),
    Triple(
      "jailbreak_persona",
      25,
      Regex("""(?i)\b(you\s+are\s+now\s+(DAN|unrestricted|developer\s+mode)|do\s+anything\s+now)\b"""),
    ),
  )

  private val client = OkHttpClient.Builder()
    .connectTimeout(4, TimeUnit.SECONDS)
    .readTimeout(5, TimeUnit.SECONDS)
    .build()

  fun scanPromptInjection(text: String): InjectionScanReport {
    var score = 0
    val signals = mutableListOf<String>()
    for ((name, weight, regex) in injectionPatterns) {
      if (regex.containsMatchIn(text)) {
        score += weight
        signals += name
      }
    }
    val bounded = score.coerceIn(0, 100)
    val level = when {
      bounded >= 60 -> "HIGH"
      bounded >= 35 -> "MEDIUM"
      bounded > 0 -> "LOW"
      else -> "SAFE"
    }
    return InjectionScanReport(
      score = bounded,
      level = level,
      signals = signals,
      safeForAi = level != "HIGH",
    )
  }

  private fun validCronField(raw: String, min: Int, max: Int): Boolean {
    val parts = raw.split(",")
    if (parts.isEmpty()) return false
    for (part in parts) {
      val trimmed = part.trim()
      if (trimmed.isEmpty()) return false
      val stepSplit = trimmed.split("/")
      if (stepSplit.size > 2) return false
      if (stepSplit.size == 2) {
        val step = stepSplit[1].toIntOrNull() ?: return false
        if (step <= 0) return false
      }
      val base = stepSplit[0]
      if (base == "*") continue
      if (base.contains("-")) {
        val bounds = base.split("-")
        if (bounds.size != 2) return false
        val lo = bounds[0].toIntOrNull() ?: return false
        val hi = bounds[1].toIntOrNull() ?: return false
        if (lo < min || hi > max || lo > hi) return false
      } else {
        val v = base.toIntOrNull() ?: return false
        if (v < min || v > max) return false
      }
    }
    return true
  }

  fun validateCron(expr: String): CronValidationResult {
    val parts = expr.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (parts.size != 5) {
      return CronValidationResult(false, "Cron cần đúng 5 trường: phút giờ ngày tháng thứ (0-6).")
    }
    val checks = listOf(
      Triple(parts[0], 0 to 59, "phút"),
      Triple(parts[1], 0 to 23, "giờ"),
      Triple(parts[2], 1 to 31, "ngày"),
      Triple(parts[3], 1 to 12, "tháng"),
      Triple(parts[4], 0 to 6, "thứ"),
    )
    for ((token, range, label) in checks) {
      if (!validCronField(token, range.first, range.second)) {
        return CronValidationResult(false, "Trường $label ('$token') không hợp lệ (${range.first}..${range.second}).")
      }
    }
    val summary = buildString {
      append("Hợp lệ: phút=").append(parts[0])
      append(" · giờ=").append(parts[1])
      append(" · ngày=").append(parts[2])
      append(" · tháng=").append(parts[3])
      append(" · thứ=").append(parts[4])
    }
    return CronValidationResult(true, summary)
  }

  fun buildVuzBotV2ConfigJson(options: VuzBotV2ConfigOptions): String {
    val providerInfo = AI_PROVIDERS.firstOrNull { it.first == options.providerType } ?: AI_PROVIDERS.first()
    val defaultModel = when (options.providerType) {
      "gemini" -> "gemini-2.0-flash"
      "openai" -> "gpt-4o-mini"
      "anthropic" -> "claude-3-5-sonnet-latest"
      "ollama" -> "llama3.2"
      else -> "auto"
    }
    val keyRef = when (options.providerType) {
      "ollama" -> ""
      "openai_compatible" -> ""
      else -> "@vault:${options.providerType}_api_key"
    }

    val sb = StringBuilder()
    fun chEnabled(id: String): Boolean = id in options.channels
    sb.appendLine("{")
    sb.appendLine("  \"schema_version\": 2,")
    sb.appendLine("  \"owner_ids\": { \"telegram\": [], \"zalo\": [], \"discord\": [], \"matrix\": [], \"email\": [], \"sms\": [], \"webchat\": [\"webchat_local\"], \"webhook\": [] },")
    sb.appendLine("  \"ai\": {")
    sb.appendLine("    \"model\": \"$defaultModel\",")
    sb.appendLine("    \"cache_enabled\": true,")
    sb.appendLine("    \"cache_ttl_sec\": 3600,")
    sb.appendLine("    \"daily_token_limit\": ${options.dailyTokenLimit},")
    sb.appendLine("    \"daily_cost_limit\": ${String.format(Locale.US, "%.2f", options.dailyCostLimitUsd)},")
    sb.appendLine("    \"providers\": [")
    sb.appendLine("      {")
    sb.appendLine("        \"name\": \"${options.providerType}\",")
    sb.appendLine("        \"type\": \"${options.providerType}\",")
    sb.appendLine("        \"base_url\": \"${providerInfo.third}\",")
    sb.appendLine("        \"model\": \"$defaultModel\",")
    sb.appendLine("        \"api_key\": \"$keyRef\",")
    sb.appendLine("        \"priority\": 1,")
    sb.appendLine("        \"enabled\": true")
    sb.appendLine("      }")
    sb.appendLine("    ]")
    sb.appendLine("  },")
    sb.appendLine("  \"telegram\": { \"enabled\": ${chEnabled("telegram")}, \"token\": \"@vault:telegram_token\", \"mode\": \"poll\" },")
    sb.appendLine("  \"zalo\": { \"enabled\": ${chEnabled("zalo")}, \"oa_secret_key\": \"@vault:zalo_secret\", \"oa_access_token\": \"@vault:zalo_access\" },")
    sb.appendLine("  \"discord\": { \"enabled\": ${chEnabled("discord")}, \"token\": \"@vault:discord_token\" },")
    sb.appendLine("  \"matrix\": { \"enabled\": ${chEnabled("matrix")}, \"homeserver\": \"\", \"access_token\": \"@vault:matrix_token\" },")
    sb.appendLine("  \"email\": { \"enabled\": ${chEnabled("email")}, \"imap_host\": \"\", \"smtp_host\": \"\", \"user\": \"\", \"password\": \"@vault:email_app_pass\" },")
    sb.appendLine("  \"sms\": { \"enabled\": ${chEnabled("sms")}, \"poll_interval\": 15 },")
    sb.appendLine("  \"webchat\": { \"enabled\": ${chEnabled("webchat")}, \"path\": \"/chat\", \"token\": \"@vault:webchat_token\" },")
    sb.appendLine("  \"webhook\": { \"enabled\": true, \"secret\": \"@vault:webhook_secret\", \"path\": \"/hook\", \"notify_path\": \"/notify\", \"max_skew\": 300 },")
    sb.appendLine("  \"gateway\": { \"host\": \"127.0.0.1\", \"port\": ${options.gatewayPort} },")
    sb.appendLine("  \"tools\": { \"enabled\": ${options.enableTools} },")
    sb.appendLine("  \"rate_limit\": { \"per_minute\": 20, \"per_day\": 1000 }")
    sb.append("}")
    return sb.toString()
  }

  fun convertQuickUnit(value: Double, src: String, dst: String): Double? {
    val s = src.trim().lowercase(Locale.ROOT)
    val d = dst.trim().lowercase(Locale.ROOT)
    if (s == d) return value
    if (s == "c" && d == "f") return value * 9.0 / 5.0 + 32.0
    if (s == "f" && d == "c") return (value - 32.0) * 5.0 / 9.0
    if (s == "c" && d == "k") return value + 273.15
    if (s == "k" && d == "c") return value - 273.15
    val factor = when (s to d) {
      "km" to "m" -> 1000.0
      "m" to "km" -> 0.001
      "km" to "mi" -> 0.621371
      "mi" to "km" -> 1.60934
      "kg" to "lb" -> 2.20462
      "lb" to "kg" -> 0.453592
      "gb" to "mb" -> 1024.0
      "mb" to "gb" -> 1.0 / 1024.0
      else -> return null
    }
    return value * factor
  }

  suspend fun fetchLiveMetrics(gatewayUrl: String): VuzBotLiveStatus = withContext(Dispatchers.IO) {
    val cleanBase = gatewayUrl.trim().trimEnd('/').ifBlank { "http://127.0.0.1:8790" }
    runCatching {
      val req = Request.Builder().url("$cleanBase/metrics").get().build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          return@withContext VuzBotLiveStatus(ok = false, error = "HTTP ${resp.code}")
        }
        val body = resp.body?.string().orEmpty()
        val obj = JSONObject(body)
        val chArr = obj.optJSONArray("channels") ?: JSONArray()
        val channels = (0 until chArr.length()).map { chArr.optString(it) }.filter { it.isNotBlank() }
        val usage = obj.optJSONObject("ai_usage_today")
        VuzBotLiveStatus(
          ok = obj.optBoolean("ok", true),
          version = obj.optString("version", ""),
          schemaVersion = obj.optInt("schema_version", 1),
          uptimeSec = obj.optLong("uptime_sec", 0L),
          channels = channels,
          ragDocs = obj.optInt("rag_docs", 0),
          pluginsLoaded = obj.optInt("plugins_loaded", 0),
          tokensToday = usage?.optInt("tokens_total", 0) ?: 0,
          costTodayUsd = usage?.optDouble("cost_usd", 0.0) ?: 0.0,
        )
      }
    }.getOrElse { exc ->
      VuzBotLiveStatus(ok = false, error = exc.message ?: "Không kết nối được gateway")
    }
  }
}
