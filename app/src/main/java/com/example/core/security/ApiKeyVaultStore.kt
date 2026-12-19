package com.example.core.security

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.security.CryptoVault
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.apiKeyVaultStore by preferencesDataStore(name = "vuz_api_key_vault")

enum class ApiKeyProvider(val label: String, val defaultEnvVar: String, val defaultBaseUrl: String) {
  OPENAI("OpenAI / 9Router", "OPENAI_API_KEY", "https://api.openai.com/v1"),
  GEMINI("Gemini API", "GEMINI_API_KEY", "https://generativelanguage.googleapis.com"),
  ANTHROPIC("Anthropic Claude", "ANTHROPIC_API_KEY", "https://api.anthropic.com/v1"),
  OPENROUTER("OpenRouter", "OPENROUTER_API_KEY", "https://openrouter.ai/api/v1"),
  GROQ("Groq", "GROQ_API_KEY", "https://api.groq.com/openai/v1"),
  TELEGRAM("Telegram Bot", "TELEGRAM_BOT_TOKEN", "https://api.telegram.org"),
  GITHUB("GitHub Token", "GITHUB_TOKEN", "https://api.github.com"),
  CUSTOM("Custom", "CUSTOM_API_KEY", ""),
}

/**
 * Metadata-only projection safe to hold in UI state (never contains plaintext secrets).
 */
data class ApiKeyEntrySummary(
  val id: String,
  val label: String,
  val provider: ApiKeyProvider,
  val envVarName: String,
  val baseUrl: String,
  val maskedKey: String,
  val note: String,
  val rotateDays: Int,
  val updatedAtMs: Long,
) {
  fun isRotationDue(nowMs: Long = System.currentTimeMillis()): Boolean {
    if (rotateDays <= 0) return false
    return (nowMs - updatedAtMs) > rotateDays.toLong() * 86_400_000L
  }
}

/**
 * Encrypted local API Key Vault backed by Android Keystore AES-256-GCM (`CryptoVault`).
 * Every API key is encrypted individually before being persisted into DataStore.
 * Export helper strictly omits raw secret material.
 */
class ApiKeyVaultStore(private val context: Context) {

  private val keyEntries = stringPreferencesKey("entries_json")

  suspend fun listEntries(): List<ApiKeyEntrySummary> {
    val raw = context.apiKeyVaultStore.data.first()[keyEntries].orEmpty()
    if (raw.isBlank()) return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          val provName = o.optString("provider", ApiKeyProvider.CUSTOM.name)
          val prov = runCatching { ApiKeyProvider.valueOf(provName) }.getOrDefault(ApiKeyProvider.CUSTOM)
          add(
            ApiKeyEntrySummary(
              id = o.optString("id"),
              label = o.optString("label"),
              provider = prov,
              envVarName = o.optString("env_var", prov.defaultEnvVar),
              baseUrl = o.optString("base_url"),
              maskedKey = o.optString("mask"),
              note = o.optString("note"),
              rotateDays = o.optInt("rotate_days", 90),
              updatedAtMs = o.optLong("updated_at_ms", 0L),
            ),
          )
        }
      }.sortedByDescending { it.updatedAtMs }
    }.getOrDefault(emptyList())
  }

  suspend fun upsertEntry(
    id: String? = null,
    label: String,
    provider: ApiKeyProvider,
    envVarName: String,
    rawSecret: String?,
    baseUrl: String = "",
    note: String = "",
    rotateDays: Int = 90,
  ): Result<ApiKeyEntrySummary> {
    val cleanLabel = label.trim()
    if (cleanLabel.isEmpty()) return Result.failure(IllegalArgumentException("Tên key không được để trống."))
    val cleanEnv = sanitizeEnvVarName(envVarName.ifBlank { provider.defaultEnvVar })
    if (!isValidEnvVarName(cleanEnv)) {
      return Result.failure(IllegalArgumentException("Tên biến môi trường phải dạng CHU_HOA_SO (vd: OPENAI_API_KEY)."))
    }
    val cleanSecret = rawSecret?.trim().orEmpty()
    val cleanBaseUrl = baseUrl.trim()
    if (cleanBaseUrl.isNotEmpty() && !cleanBaseUrl.startsWith("https://") && !cleanBaseUrl.startsWith("http://127.0.0.1") && !cleanBaseUrl.startsWith("http://localhost")) {
      return Result.failure(IllegalArgumentException("Base URL nên dùng https:// hoặc http://127.0.0.1."))
    }

    var saved: ApiKeyEntrySummary? = null
    var error: Throwable? = null
    context.apiKeyVaultStore.edit { prefs ->
      val arr = runCatching { JSONArray(prefs[keyEntries].orEmpty().ifBlank { "[]" }) }.getOrDefault(JSONArray())
      val existingIdx = if (!id.isNullOrBlank()) {
        (0 until arr.length()).firstOrNull { arr.optJSONObject(it)?.optString("id") == id }
      } else null

      val existingObj = existingIdx?.let { arr.optJSONObject(it) }
      val encSecret = when {
        cleanSecret.isNotEmpty() -> CryptoVault.encryptSecret(cleanSecret)
        existingObj != null -> existingObj.optString("secret_enc")
        else -> ""
      }
      if (encSecret.isBlank()) {
        error = IllegalArgumentException("Vui lòng nhập giá trị API key.")
        return@edit
      }
      val mask = if (cleanSecret.isNotEmpty()) {
        CryptoVault.maskApiKey(cleanSecret)
      } else {
        existingObj?.optString("mask").orEmpty()
      }
      val finalId = id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
      val now = System.currentTimeMillis()
      val record = JSONObject()
        .put("id", finalId)
        .put("label", cleanLabel.take(64))
        .put("provider", provider.name)
        .put("env_var", cleanEnv)
        .put("base_url", cleanBaseUrl.take(200))
        .put("secret_enc", encSecret)
        .put("mask", mask)
        .put("note", note.trim().take(240))
        .put("rotate_days", rotateDays.coerceIn(0, 365))
        .put("updated_at_ms", now)

      if (existingIdx != null) {
        arr.put(existingIdx, record)
      } else {
        arr.put(record)
      }
      prefs[keyEntries] = arr.toString()
      saved = ApiKeyEntrySummary(
        id = finalId,
        label = record.getString("label"),
        provider = provider,
        envVarName = cleanEnv,
        baseUrl = record.getString("base_url"),
        maskedKey = mask,
        note = record.getString("note"),
        rotateDays = record.getInt("rotate_days"),
        updatedAtMs = now,
      )
    }
    return error?.let { Result.failure(it) } ?: Result.success(saved!!)
  }

  suspend fun revealSecret(id: String): String {
    val raw = context.apiKeyVaultStore.data.first()[keyEntries].orEmpty()
    if (raw.isBlank()) return ""
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return ""
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      if (o.optString("id") == id) {
        return CryptoVault.decryptSecret(o.optString("secret_enc"))
      }
    }
    return ""
  }

  suspend fun deleteEntry(id: String) {
    context.apiKeyVaultStore.edit { prefs ->
      val raw = prefs[keyEntries].orEmpty()
      if (raw.isBlank()) return@edit
      val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
      val next = JSONArray()
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        if (o.optString("id") != id) next.put(o)
      }
      prefs[keyEntries] = next.toString()
    }
  }

  suspend fun exportMaskedInventoryJson(): String {
    val list = listEntries()
    val arr = JSONArray()
    list.forEach { e ->
      arr.put(
        JSONObject()
          .put("id", e.id)
          .put("label", e.label)
          .put("provider", e.provider.name)
          .put("env_var", e.envVarName)
          .put("base_url", e.baseUrl)
          .put("key_mask", e.maskedKey)
          .put("rotate_days", e.rotateDays)
          .put("rotation_due", e.isRotationDue())
          .put("updated_at_ms", e.updatedAtMs),
      )
    }
    return JSONObject()
      .put("format", "vuztool-api-keys-masked-v1")
      .put("contains_raw_secrets", false)
      .put("count", list.size)
      .put("entries", arr)
      .toString(2)
  }

  companion object {
    private val envVarRegex = Regex("""^[A-Z][A-Z0-9_]{1,48}$""")

    fun sanitizeEnvVarName(raw: String): String =
      raw.trim().uppercase().replace(Regex("[^A-Z0-9_]"), "_")

    fun isValidEnvVarName(raw: String): Boolean = envVarRegex.matches(raw.trim())

    fun checkKeyFormatHint(provider: ApiKeyProvider, rawKey: String): String? {
      val k = rawKey.trim()
      if (k.length < 8) return "Key hơi ngắn (< 8 ký tự)."
      return when (provider) {
        ApiKeyProvider.OPENAI -> if (!k.startsWith("sk-")) "OpenAI thường bắt đầu bằng sk-." else null
        ApiKeyProvider.GEMINI -> if (!k.startsWith("AIza")) "Gemini API Key thường bắt đầu bằng AIza." else null
        ApiKeyProvider.ANTHROPIC -> if (!k.startsWith("sk-ant-")) "Anthropic thường bắt đầu bằng sk-ant-." else null
        ApiKeyProvider.OPENROUTER -> if (!k.startsWith("sk-or-")) "OpenRouter thường bắt đầu bằng sk-or-." else null
        ApiKeyProvider.GROQ -> if (!k.startsWith("gsk_")) "Groq thường bắt đầu bằng gsk_." else null
        ApiKeyProvider.GITHUB -> if (!k.startsWith("ghp_") && !k.startsWith("github_pat_")) "GitHub PAT thường bắt đầu bằng ghp_ hoặc github_pat_." else null
        ApiKeyProvider.TELEGRAM -> if (!k.contains(":")) "Telegram Bot Token thường có dạng 123456:ABC..." else null
        ApiKeyProvider.CUSTOM -> null
      }
    }
  }
}
