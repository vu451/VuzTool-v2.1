package com.example.core.ai

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.common.UiState
import com.example.data.model.AiProvider
import com.example.security.CryptoVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private val Context.geminiModelCacheStore by preferencesDataStore(name = "vuz_gemini_model_cache")

data class GeminiModelInfo(
  val id: String,
  val displayName: String,
  val description: String = "",
  val inputTokenLimit: Int = 0,
  val outputTokenLimit: Int = 0,
  val supportedMethods: List<String> = listOf("generateContent"),
)

class GeminiModelRepository(
  private val context: Context? = null,
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(20, TimeUnit.SECONDS)
      .build(),
  private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
  private data class CacheEntry(
    val fetchedAtMs: Long,
    val models: List<GeminiModelInfo>,
  )

  private val memoryCache = ConcurrentHashMap<String, CacheEntry>()

  fun normalizeModelId(raw: String): String {
    var s = raw
      .replace(INVISIBLE_AND_SPACE_REGEX, "")
      .trim()
    while (s.startsWith("models/", ignoreCase = true)) {
      s = s.substring(7)
    }
    return s.trim('/')
  }

  suspend fun fetchModels(
    apiKey: String,
    baseUrl: String = AiProvider.GEMINI.defaultBaseUrl,
    forceRefresh: Boolean = false,
  ): UiState<List<GeminiModelInfo>> = withContext(Dispatchers.IO) {
    val cleanKey = apiKey.trim()
    if (cleanKey.isBlank()) {
      return@withContext UiState.Error(
        message = "API Key Gemini trống. Vui lòng nhập key hợp lệ.",
        httpCode = 401,
        retryable = false,
      )
    }

    val cleanBase = baseUrl.ifBlank { AiProvider.GEMINI.defaultBaseUrl }.trim().trimEnd('/')
    val cacheKey = CryptoVault.sha256Hex("$cleanBase|$cleanKey").take(16)
    val now = clockMs()

    if (!forceRefresh) {
      memoryCache[cacheKey]?.let { entry ->
        if (now - entry.fetchedAtMs < CACHE_TTL_MS && entry.models.isNotEmpty()) {
          return@withContext UiState.Content(entry.models)
        }
      }
      readPersistedCache(cacheKey, now)?.let { persisted ->
        memoryCache[cacheKey] = CacheEntry(now, persisted)
        return@withContext UiState.Content(persisted)
      }
    }

    val collected = mutableListOf<GeminiModelInfo>()
    var pageToken: String? = null
    var pages = 0

    try {
      do {
        pages++
        val url = buildString {
          append(cleanBase)
          append("/models?pageSize=100")
          if (!pageToken.isNullOrBlank()) {
            append("&pageToken=")
            append(URLEncoder.encode(pageToken, StandardCharsets.UTF_8.name()))
          }
        }
        val req = Request.Builder()
          .url(url)
          .addHeader("x-goog-api-key", cleanKey)
          .addHeader("Accept", "application/json")
          .get()
          .build()

        httpClient.newCall(req).execute().use { resp ->
          val body = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            val apiMsg = runCatching {
              JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
            }.getOrDefault("")
            val mappedMsg = when (resp.code) {
              400 -> "Gemini 400: Yêu cầu danh sách model không hợp lệ (${apiMsg.ifBlank { "Bad Request" }})."
              401, 403 -> "Gemini ${resp.code}: API Key không hợp lệ hoặc project chưa bật Generative Language API."
              404, 410 -> "Gemini ${resp.code}: Endpoint danh sách model không khả dụng ($cleanBase)."
              429 -> "Gemini 429: Vượt giới hạn tần suất gọi API. Vui lòng thử lại sau."
              in 500..599 -> "Gemini ${resp.code}: Máy chủ Google AI tạm thời quá tải."
              else -> "Gemini HTTP ${resp.code}: ${apiMsg.ifBlank { body.take(160) }}"
            }
            return@withContext UiState.Error(
              message = mappedMsg,
              httpCode = resp.code,
              retryable = resp.code == 429 || resp.code >= 500,
            )
          }

          val root = JSONObject(body)
          val arr = root.optJSONArray("models") ?: JSONArray()
          for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val methods = mutableListOf<String>()
            val methodsArr = item.optJSONArray("supportedGenerationMethods")
            if (methodsArr != null) {
              for (m in 0 until methodsArr.length()) {
                val methodName = methodsArr.optString(m)
                if (methodName.isNotBlank()) methods.add(methodName)
              }
            }
            if (!methods.contains("generateContent")) continue
            val rawName = item.optString("name", "")
            val id = normalizeModelId(rawName)
            if (id.isBlank()) continue
            collected.add(
              GeminiModelInfo(
                id = id,
                displayName = item.optString("displayName", id).ifBlank { id },
                description = item.optString("description", ""),
                inputTokenLimit = item.optInt("inputTokenLimit", 0),
                outputTokenLimit = item.optInt("outputTokenLimit", 0),
                supportedMethods = methods,
              )
            )
          }
          pageToken = root.optString("nextPageToken", "").takeIf { it.isNotBlank() }
        }
      } while (pageToken != null && pages < MAX_PAGES)
    } catch (e: IOException) {
      return@withContext UiState.Error(
        message = "Không kết nối được Gemini API (Offline hoặc Timeout): ${e.message ?: "IOException"}",
        httpCode = -1,
        retryable = true,
      )
    } catch (e: Exception) {
      return@withContext UiState.Error(
        message = "Lỗi phân tích danh sách model Gemini: ${e.message ?: "Unknown"}",
        httpCode = 0,
        retryable = false,
      )
    }

    val distinctSorted = collected
      .distinctBy { it.id }
      .sortedWith(modelSortComparator)

    if (distinctSorted.isEmpty()) {
      return@withContext UiState.Empty
    }

    memoryCache[cacheKey] = CacheEntry(now, distinctSorted)
    persistCache(cacheKey, now, distinctSorted)
    UiState.Content(distinctSorted)
  }

  fun selectDefaultFlashModel(models: List<GeminiModelInfo>): String? {
    if (models.isEmpty()) return null
    val flashCandidates = models.filter { m ->
      val lower = m.id.lowercase()
      lower.contains("flash") &&
        !lower.contains("tts") &&
        !lower.contains("image") &&
        !lower.contains("audio") &&
        !lower.contains("live") &&
        !lower.contains("robotics") &&
        !lower.contains("computer-use")
    }.ifEmpty {
      models.filter { it.id.contains("flash", ignoreCase = true) }
    }

    val pool = flashCandidates.ifEmpty {
      models.filter { it.id.contains("gemini", ignoreCase = true) }
    }.ifEmpty { models }

    return pool.sortedWith(modelSortComparator).firstOrNull()?.id
  }

  suspend fun clearCache() {
    memoryCache.clear()
    context?.geminiModelCacheStore?.edit { it.clear() }
  }

  private suspend fun readPersistedCache(cacheKey: String, nowMs: Long): List<GeminiModelInfo>? {
    val ctx = context ?: return null
    return runCatching {
      val prefKey = stringPreferencesKey("cache_$cacheKey")
      val raw = ctx.geminiModelCacheStore.data.first()[prefKey] ?: return null
      val root = JSONObject(raw)
      val fetchedAt = root.optLong("fetchedAtMs", 0L)
      if (nowMs - fetchedAt >= CACHE_TTL_MS) return null
      val arr = root.optJSONArray("models") ?: return null
      val out = mutableListOf<GeminiModelInfo>()
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val id = normalizeModelId(o.optString("id", ""))
        if (id.isNotBlank()) {
          out.add(
            GeminiModelInfo(
              id = id,
              displayName = o.optString("displayName", id),
              description = o.optString("description", ""),
              inputTokenLimit = o.optInt("inputTokenLimit", 0),
              outputTokenLimit = o.optInt("outputTokenLimit", 0),
            )
          )
        }
      }
      out.takeIf { it.isNotEmpty() }
    }.getOrNull()
  }

  private suspend fun persistCache(cacheKey: String, nowMs: Long, models: List<GeminiModelInfo>) {
    val ctx = context ?: return
    runCatching {
      val prefKey = stringPreferencesKey("cache_$cacheKey")
      val arr = JSONArray().apply {
        models.forEach { m ->
          put(
            JSONObject()
              .put("id", m.id)
              .put("displayName", m.displayName)
              .put("description", m.description.take(180))
              .put("inputTokenLimit", m.inputTokenLimit)
              .put("outputTokenLimit", m.outputTokenLimit)
          )
        }
      }
      val json = JSONObject()
        .put("fetchedAtMs", nowMs)
        .put("models", arr)
        .toString()
      ctx.geminiModelCacheStore.edit { it[prefKey] = json }
    }
  }

  companion object {
    const val CACHE_TTL_MS = 6L * 3_600_000L
    private const val MAX_PAGES = 10
    private val INVISIBLE_AND_SPACE_REGEX = Regex("[\\s\\u200B-\\u200D\\uFEFF\\u00A0]+")
    private val VERSION_REGEX = Regex("""(\d+)(?:\.(\d+))?""")

    private val modelSortComparator = Comparator<GeminiModelInfo> { a, b ->
      val stableA = isStableGeneralModel(a.id)
      val stableB = isStableGeneralModel(b.id)
      if (stableA != stableB) return@Comparator if (stableA) -1 else 1

      val verA = extractVersionScore(a.id)
      val verB = extractVersionScore(b.id)
      if (verA != verB) return@Comparator verB.compareTo(verA)

      val coreFlashA = isCoreFlash(a.id)
      val coreFlashB = isCoreFlash(b.id)
      if (coreFlashA != coreFlashB) return@Comparator if (coreFlashA) -1 else 1

      a.id.compareTo(b.id)
    }

    private fun isStableGeneralModel(id: String): Boolean {
      val l = id.lowercase()
      return !l.contains("exp") &&
        !l.contains("preview") &&
        !l.contains("latest") &&
        !l.contains("lite") &&
        !l.contains("-00")
    }

    private fun isCoreFlash(id: String): Boolean {
      val l = id.lowercase()
      return l.contains("flash") && !l.contains("lite") && !l.contains("8b")
    }

    private fun extractVersionScore(id: String): Int {
      val match = VERSION_REGEX.find(id) ?: return 0
      val major = match.groupValues.getOrNull(1)?.toIntOrNull() ?: 0
      val minor = match.groupValues.getOrNull(2)?.toIntOrNull() ?: 0
      return major * 100 + minor
    }
  }
}
