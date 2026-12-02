package com.example.data.remote

import com.example.data.local.AiKeyConfigEntity
import com.example.data.model.AiMode
import com.example.data.model.AiProvider
import com.example.data.model.AppLanguage
import com.example.data.model.ToolDefinition
import com.example.security.CryptoVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

data class AiCompletionResponse(
  val success: Boolean,
  val text: String,
  val providerUsed: AiProvider,
  val promptTokens: Long = 0L,
  val completionTokens: Long = 0L,
  val isAuthError: Boolean = false,
  val isRetryableError: Boolean = false,
  val proposedToolId: String? = null,
  val proposedToolParams: Map<String, String> = emptyMap(),
)

class AiProviderClient(
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .build(),
) {
  fun validateBaseUrl(provider: AiProvider, url: String): String? {
    if (provider != AiProvider.CUSTOM_OPENAI && provider != AiProvider.LOCAL) return null
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return "URL không hợp lệ / Invalid URL"
    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase().orEmpty()
    if (scheme == "https") return null
    if (scheme == "http" && host in setOf("127.0.0.1", "localhost", "10.0.2.2")) return null
    return "Base URL bắt buộc HTTPS (HTTP chỉ cho localhost/127.0.0.1)"
  }

  suspend fun testConnection(config: AiKeyConfigEntity): Pair<Boolean, String> = withContext(Dispatchers.IO) {
    val provider = AiProvider.fromId(config.providerId)
    val rawKey = CryptoVault.decryptSecret(config.encryptedApiKey)
    if (provider == AiProvider.FIREBASE_AI) {
      return@withContext true to "Firebase AI Logic (App Check active, no API key needed)"
    }
    if (provider == AiProvider.LOCAL) {
      // Check if Ollama endpoint is reachable; otherwise report built-in offline engine ready
      val url = config.baseUrl.trimEnd('/') + "/models"
      val reachable = runCatching {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { it.isSuccessful }
      }.getOrDefault(false)
      return@withContext if (reachable) {
        true to "Ollama endpoint reachable at ${config.baseUrl}"
      } else {
        true to "On-device Local Engine ready (offline mode)"
      }
    }
    if (rawKey.isBlank()) return@withContext false to "API Key chưa được cấu hình / API key missing"
    val urlErr = validateBaseUrl(provider, config.baseUrl)
    if (urlErr != null) return@withContext false to urlErr

    val ping = complete(
      config = config,
      mode = AiMode.CHAT,
      language = AppLanguage.EN,
      userMessage = "Reply with only: OK",
      history = emptyList(),
      availableTools = emptyList(),
    )
    ping.success to if (ping.success) "Connected (${ping.providerUsed.displayName}: ${config.selectedModel})" else ping.text
  }

  suspend fun complete(
    config: AiKeyConfigEntity,
    mode: AiMode,
    language: AppLanguage,
    userMessage: String,
    history: List<Pair<String, String>>,
    availableTools: List<ToolDefinition>,
  ): AiCompletionResponse = withContext(Dispatchers.IO) {
    val provider = AiProvider.fromId(config.providerId)
    val rawKey = CryptoVault.decryptSecret(config.encryptedApiKey)

    if (provider == AiProvider.LOCAL) {
      return@withContext runLocalOrOllama(config, mode, language, userMessage, availableTools)
    }

    if (provider == AiProvider.FIREBASE_AI) {
      return@withContext AiCompletionResponse(
        success = false,
        text = "Firebase AI Logic routes via FirebaseAiService.",
        providerUsed = provider,
        isRetryableError = true,
      )
    }

    if (rawKey.isBlank()) {
      return@withContext AiCompletionResponse(
        success = false,
        text = "Missing API Key for ${provider.displayName}. Please add your key in AI BYOK Settings.",
        providerUsed = provider,
        isAuthError = true,
      )
    }

    val urlErr = validateBaseUrl(provider, config.baseUrl)
    if (urlErr != null) {
      return@withContext AiCompletionResponse(false, urlErr, provider)
    }

    val systemPrompt = buildSystemPrompt(mode, language, availableTools)
    val result = runCatching {
      when (provider) {
        AiProvider.GEMINI -> callGemini(config, rawKey, systemPrompt, history, userMessage)
        AiProvider.CLAUDE -> callClaude(config, rawKey, systemPrompt, history, userMessage)
        AiProvider.OPENAI, AiProvider.DEEPSEEK, AiProvider.CUSTOM_OPENAI ->
          callOpenAiCompatible(provider, config, rawKey, systemPrompt, history, userMessage)
        AiProvider.LOCAL -> runLocalOrOllama(config, mode, language, userMessage, availableTools)
        AiProvider.FIREBASE_AI -> error("Handled via FirebaseAiService")
      }
    }.getOrElse { e ->
      AiCompletionResponse(
        success = false,
        text = "Network/Provider error (${provider.displayName}): ${e.message}",
        providerUsed = provider,
        isRetryableError = true,
      )
    }

    if (result.success && mode == AiMode.AGENT) {
      parseAgentToolCall(result, availableTools)
    } else {
      result
    }
  }

  private fun callOpenAiCompatible(
    provider: AiProvider,
    config: AiKeyConfigEntity,
    apiKey: String,
    systemPrompt: String,
    history: List<Pair<String, String>>,
    userMessage: String,
  ): AiCompletionResponse {
    val base = config.baseUrl.ifBlank { provider.defaultBaseUrl }.trimEnd('/')
    val messages = JSONArray().apply {
      put(JSONObject().put("role", "system").put("content", systemPrompt))
      history.takeLast(8).forEach { (r, c) ->
        put(JSONObject().put("role", if (r == "user") "user" else "assistant").put("content", c))
      }
      put(JSONObject().put("role", "user").put("content", userMessage))
    }
    val payload = JSONObject()
      .put("model", config.selectedModel.ifBlank { provider.defaultModel })
      .put("messages", messages)
      .put("temperature", 0.3)
      .toString()

    val req = Request.Builder()
      .url("$base/chat/completions")
      .addHeader("Authorization", "Bearer $apiKey")
      .addHeader("Content-Type", "application/json")
      .post(payload.toRequestBody("application/json".toMediaType()))
      .build()

    httpClient.newCall(req).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        return AiCompletionResponse(
          success = false,
          text = "${provider.displayName} HTTP ${resp.code}: ${body.take(220)}",
          providerUsed = provider,
          isAuthError = resp.code in listOf(401, 403),
          isRetryableError = resp.code == 429 || resp.code >= 500,
        )
      }
      val json = JSONObject(body)
      val content = json.optJSONArray("choices")?.optJSONObject(0)
        ?.optJSONObject("message")?.optString("content").orEmpty()
      val usage = json.optJSONObject("usage")
      return AiCompletionResponse(
        success = true,
        text = content.ifBlank { "(empty response)" },
        providerUsed = provider,
        promptTokens = usage?.optLong("prompt_tokens") ?: 0L,
        completionTokens = usage?.optLong("completion_tokens") ?: 0L,
      )
    }
  }

  private fun callGemini(
    config: AiKeyConfigEntity,
    apiKey: String,
    systemPrompt: String,
    history: List<Pair<String, String>>,
    userMessage: String,
  ): AiCompletionResponse {
    val model = config.selectedModel.ifBlank { AiProvider.GEMINI.defaultModel }
    val base = config.baseUrl.ifBlank { AiProvider.GEMINI.defaultBaseUrl }.trimEnd('/')
    val contents = JSONArray().apply {
      history.takeLast(8).forEach { (r, c) ->
        put(
          JSONObject()
            .put("role", if (r == "user") "user" else "model")
            .put("parts", JSONArray().put(JSONObject().put("text", c)))
        )
      }
      put(
        JSONObject()
          .put("role", "user")
          .put("parts", JSONArray().put(JSONObject().put("text", userMessage)))
      )
    }
    val payload = JSONObject()
      .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
      .put("contents", contents)
      .toString()

    val req = Request.Builder()
      .url("$base/models/$model:generateContent")
      .addHeader("x-goog-api-key", apiKey)
      .addHeader("Content-Type", "application/json")
      .post(payload.toRequestBody("application/json".toMediaType()))
      .build()

    httpClient.newCall(req).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        val apiMsg = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull().orEmpty()
        val friendly = when (resp.code) {
          503 -> "Gemini 503: Model '$model' đang quá tải tạm thời. Hãy thử lại sau vài giây hoặc đổi sang 'gemini-2.5-flash' trong BYOK."
          429 -> "Gemini 429: Vượt giới hạn quota/tốc độ API Key. Kiểm tra hạn mức hoặc bật Fallback."
          401, 403 -> "Gemini ${resp.code}: API Key không hợp lệ hoặc chưa được cấp quyền."
          404 -> "Gemini 404: Không tìm thấy model '$model'. Hãy chọn 'gemini-2.5-flash' trong BYOK."
          else -> "Gemini HTTP ${resp.code}: ${apiMsg.ifBlank { body.take(180) }}"
        }
        return AiCompletionResponse(
          success = false,
          text = friendly,
          providerUsed = AiProvider.GEMINI,
          isAuthError = resp.code in listOf(401, 403, 404),
          isRetryableError = resp.code == 429 || resp.code >= 500,
        )
      }
      val json = JSONObject(body)
      val text = json.optJSONArray("candidates")?.optJSONObject(0)
        ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)
        ?.optString("text").orEmpty()
      val usage = json.optJSONObject("usageMetadata")
      return AiCompletionResponse(
        success = true,
        text = text.ifBlank { "(empty response)" },
        providerUsed = AiProvider.GEMINI,
        promptTokens = usage?.optLong("promptTokenCount") ?: 0L,
        completionTokens = usage?.optLong("candidatesTokenCount") ?: 0L,
      )
    }
  }

  private fun callClaude(
    config: AiKeyConfigEntity,
    apiKey: String,
    systemPrompt: String,
    history: List<Pair<String, String>>,
    userMessage: String,
  ): AiCompletionResponse {
    val base = config.baseUrl.ifBlank { AiProvider.CLAUDE.defaultBaseUrl }.trimEnd('/')
    val messages = JSONArray().apply {
      history.takeLast(8).forEach { (r, c) ->
        put(JSONObject().put("role", if (r == "user") "user" else "assistant").put("content", c))
      }
      put(JSONObject().put("role", "user").put("content", userMessage))
    }
    val payload = JSONObject()
      .put("model", config.selectedModel.ifBlank { AiProvider.CLAUDE.defaultModel })
      .put("max_tokens", 1024)
      .put("system", systemPrompt)
      .put("messages", messages)
      .toString()

    val req = Request.Builder()
      .url("$base/messages")
      .addHeader("x-api-key", apiKey)
      .addHeader("anthropic-version", "2023-06-01")
      .addHeader("Content-Type", "application/json")
      .post(payload.toRequestBody("application/json".toMediaType()))
      .build()

    httpClient.newCall(req).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        return AiCompletionResponse(
          success = false,
          text = "Claude HTTP ${resp.code}: ${body.take(220)}",
          providerUsed = AiProvider.CLAUDE,
          isAuthError = resp.code in listOf(401, 403),
          isRetryableError = resp.code == 429 || resp.code >= 500,
        )
      }
      val json = JSONObject(body)
      val text = json.optJSONArray("content")?.optJSONObject(0)?.optString("text").orEmpty()
      val usage = json.optJSONObject("usage")
      return AiCompletionResponse(
        success = true,
        text = text.ifBlank { "(empty response)" },
        providerUsed = AiProvider.CLAUDE,
        promptTokens = usage?.optLong("input_tokens") ?: 0L,
        completionTokens = usage?.optLong("output_tokens") ?: 0L,
      )
    }
  }

  private fun runLocalOrOllama(
    config: AiKeyConfigEntity,
    mode: AiMode,
    language: AppLanguage,
    userMessage: String,
    availableTools: List<ToolDefinition>,
  ): AiCompletionResponse {
    // 1. Try local Ollama OpenAI-compatible endpoint if configured and reachable
    val ollamaBase = config.baseUrl.ifBlank { AiProvider.LOCAL.defaultBaseUrl }.trimEnd('/')
    val err = validateBaseUrl(AiProvider.LOCAL, ollamaBase)
    if (err == null) {
      val attempt = runCatching {
        callOpenAiCompatible(
          provider = AiProvider.LOCAL,
          config = config,
          apiKey = "ollama",
          systemPrompt = buildSystemPrompt(mode, language, availableTools),
          history = emptyList(),
          userMessage = userMessage,
        )
      }.getOrNull()
      if (attempt != null && attempt.success) {
        return if (mode == AiMode.AGENT) parseAgentToolCall(attempt, availableTools) else attempt
      }
    }

    // 2. Deterministic offline Vuz Local Engine (always works without internet/API key)
    val q = userMessage.lowercase()
    if (mode == AiMode.AGENT) {
      val matchedTool = when {
        q.contains("dns") || q.contains("domain") -> availableTools.firstOrNull { it.id == "net_dns_lookup" }
        q.contains("tls") || q.contains("ssl") || q.contains("cert") -> availableTools.firstOrNull { it.id == "net_tls_cert" }
        q.contains("ip") || q.contains("mạng") || q.contains("network") -> availableTools.firstOrNull { it.id == "net_local_interfaces" }
        q.contains("ram") || q.contains("memory") || q.contains("bộ nhớ") -> availableTools.firstOrNull { it.id == "sys_memory_monitor" }
        q.contains("pin") || q.contains("battery") -> availableTools.firstOrNull { it.id == "sys_battery_health" }
        q.contains("diag") || q.contains("chẩn đoán") -> availableTools.firstOrNull { it.id == "diag_full_report" }
        q.contains("jwt") -> availableTools.firstOrNull { it.id == "sec_jwt_audit" }
        q.contains("uuid") -> availableTools.firstOrNull { it.id == "dev_uuid_gen" }
        q.contains("hash") || q.contains("sha") -> availableTools.firstOrNull { it.id == "sec_hash_gen" }
        else -> null
      }
      if (matchedTool != null) {
        val defaultParams = matchedTool.params.associate { it.key to it.defaultValue }
        val msg = if (language == AppLanguage.VI) {
          "[Local Agent] Đề xuất chạy công cụ `${matchedTool.nameVi}` (${matchedTool.id}) — Mức rủi ro: ${matchedTool.risk.labelVi}."
        } else {
          "[Local Agent] Proposed tool `${matchedTool.nameEn}` (${matchedTool.id}) — Risk: ${matchedTool.risk.labelEn}."
        }
        return AiCompletionResponse(
          success = true,
          text = msg,
          providerUsed = AiProvider.LOCAL,
          proposedToolId = matchedTool.id,
          proposedToolParams = defaultParams,
        )
      }
    }

    val reply = when (mode) {
      AiMode.TERMINAL -> {
        if (language == AppLanguage.VI) {
          """
          # Vuz Local Terminal Helper
          # Gợi ý lệnh Termux / Python an toàn cho: "$userMessage"
          python3 vuz.py --diag
          python3 vuz_server.py --host 127.0.0.1 --port 8787
          # Lưu ý: Thêm API key (Gemini/OpenAI/Claude/DeepSeek) hoặc bật Ollama local để nhận suy luận LLM đầy đủ.
          """.trimIndent()
        } else {
          """
          # Vuz Local Terminal Helper
          # Safe Termux / Python commands for: "$userMessage"
          python3 vuz.py --diag
          python3 vuz_server.py --host 127.0.0.1 --port 8787
          # Tip: Configure a BYOK API key or local Ollama endpoint for full LLM reasoning.
          """.trimIndent()
        }
      }
      else -> {
        if (language == AppLanguage.VI) {
          "Chế độ Local Engine (ngoại tuyến) đang hoạt động. Tôi đã phân tích yêu cầu: \"$userMessage\". Hãy mở Trung tâm Công cụ hoặc thêm API Key (Gemini / OpenAI / Claude / DeepSeek) trong Cài đặt BYOK để kích hoạt phân tích LLM đám mây."
        } else {
          "Local Engine (offline) is active. Request received: \"$userMessage\". Use Tool Center or add a BYOK API key (Gemini / OpenAI / Claude / DeepSeek) in BYOK Settings for cloud LLM reasoning."
        }
      }
    }
    return AiCompletionResponse(
      success = true,
      text = reply,
      providerUsed = AiProvider.LOCAL,
      promptTokens = (userMessage.length / 4).toLong().coerceAtLeast(1),
      completionTokens = (reply.length / 4).toLong().coerceAtLeast(1),
    )
  }

  private fun buildSystemPrompt(
    mode: AiMode,
    language: AppLanguage,
    availableTools: List<ToolDefinition>,
  ): String {
    val langNote = if (language == AppLanguage.VI) "Respond in Vietnamese." else "Respond in English."
    return when (mode) {
      AiMode.CHAT ->
        "You are Vuz Tool AI Assistant (Cybersecurity, Networking, Android/Termux, Software Architecture). $langNote Be concise, defensive-only, and accurate. Never ask for or output secrets."
      AiMode.TERMINAL ->
        "You are Vuz Tool Terminal Copilot. $langNote Output clean, safe Linux/Termux/Python/Android commands inside code blocks with short explanations. Never generate destructive rm -rf, privilege escalation, or exploit payloads."
      AiMode.AGENT -> {
        val toolList = availableTools.joinToString("\n") { t ->
          val p = t.params.joinToString(", ") { "${it.key}=${it.defaultValue}" }
          "- ${t.id} (${t.risk.name}): ${t.nameEn} [params: $p]"
        }
        """
        You are Vuz Tool Agent. $langNote
        You may ONLY propose registered tools from the list below. Never invent shell commands or external execution.
        To invoke a tool, include a JSON block on its own line:
        {"tool_call":{"id":"<tool_id>","params":{"key":"value"}}}
        Available permitted tools:
        $toolList
        """.trimIndent()
      }
    }
  }

  private fun parseAgentToolCall(
    resp: AiCompletionResponse,
    availableTools: List<ToolDefinition>,
  ): AiCompletionResponse {
    val match = Regex("""\{"tool_call"\s*:\s*\{.*?\}\s*\}""", RegexOption.DOT_MATCHES_ALL)
      .find(resp.text) ?: return resp
    return runCatching {
      val root = JSONObject(match.value).getJSONObject("tool_call")
      val id = root.getString("id")
      val allowed = availableTools.any { it.id == id && it.aiCallable }
      if (!allowed) return@runCatching resp
      val paramsObj = root.optJSONObject("params")
      val paramsMap = buildMap {
        paramsObj?.keys()?.forEach { k -> put(k, paramsObj.optString(k)) }
      }
      resp.copy(proposedToolId = id, proposedToolParams = paramsMap)
    }.getOrDefault(resp)
  }
}
