package com.example.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class HostMetricsSnapshot(
  val hostname: String,
  val platform: String,
  val cpuCount: Int,
  val loadAvg: List<Double>,
  val memUsedMb: Double,
  val memTotalMb: Double,
  val diskFreeGb: Double,
  val diskTotalGb: Double,
  val listeningPorts: List<Int>,
)

data class ManagedLinkItem(
  val id: Long,
  val slug: String,
  val targetUrl: String,
  val campaign: String,
  val sourceTag: String,
  val lastStatus: String,
  val lastHttpCode: Int,
  val redirectTarget: String,
)

data class IssuedApiKeyItem(
  val id: Long,
  val label: String,
  val keyPreview: String,
  val scope: String,
  val usageLimit: Int,
  val usageCount: Int,
  val isRevoked: Boolean,
)

data class IssuedApiKeyCreated(
  val keyOnce: String,
  val key: IssuedApiKeyItem,
)

data class WatchFeedPost(
  val title: String,
  val link: String,
  val published: String,
  val matchedKeywords: List<String>,
)

data class WatchSourceItem(
  val id: Long,
  val platform: String,
  val handleOrLabel: String,
  val feedUrl: String,
  val keywords: List<String>,
  val isPaused: Boolean,
  val lastStatus: String,
  val lastError: String,
  val items: List<WatchFeedPost>,
)

class UltraEcosystemClient(
  private val httpClient: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .build(),
  private val serverClient: VuzServerClient = VuzServerClient(httpClient),
) {
  private fun buildRequest(
    baseUrl: String,
    path: String,
    method: String,
    body: JSONObject? = null,
    accessToken: String? = null,
    localSessionToken: String? = null,
  ): Request {
    val cleanBase = baseUrl.trim().trimEnd('/')
    val builder = Request.Builder().url("$cleanBase$path")
    if (!localSessionToken.isNullOrBlank()) {
      builder.header("X-Vuz-Session-Token", localSessionToken.trim())
    }
    if (!accessToken.isNullOrBlank()) {
      builder.header("Authorization", "Bearer ${accessToken.trim()}")
    }
    val jsonBytes = (body?.toString() ?: "{}").toByteArray(StandardCharsets.UTF_8)
    when (method.uppercase()) {
      "GET" -> builder.get()
      "DELETE" -> builder.delete()
      else -> builder.post(jsonBytes.toRequestBody("application/json".toMediaType()))
    }
    return builder.build()
  }

  private suspend fun executeJson(
    baseUrl: String,
    path: String,
    method: String,
    body: JSONObject? = null,
    accessToken: String? = null,
    localSessionToken: String? = null,
  ): Result<JSONObject> = withContext(Dispatchers.IO) {
    val (ok, err) = serverClient.isAllowedBackendUrl(baseUrl)
    if (!ok) return@withContext Result.failure(IllegalArgumentException(err ?: "Invalid backend URL"))
    runCatching {
      val req = buildRequest(baseUrl, path, method, body, accessToken, localSessionToken)
      httpClient.newCall(req).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        val parsed = runCatching { JSONObject(raw) }.getOrNull()
        if (!resp.isSuccessful) {
          val msg = parsed?.optString("error", "").orEmpty().ifBlank { "HTTP ${resp.code}" }
          error("HTTP ${resp.code}: $msg")
        }
        parsed ?: JSONObject()
      }
    }
  }

  suspend fun fetchHostMetrics(
    baseUrl: String,
    accessToken: String? = null,
    localSessionToken: String? = null,
  ): Result<HostMetricsSnapshot> = executeJson(
    baseUrl = baseUrl,
    path = "/api/system/host-metrics",
    method = "GET",
    accessToken = accessToken,
    localSessionToken = localSessionToken,
  ).map { j ->
    val mem = j.optJSONObject("memory") ?: JSONObject()
    val disk = j.optJSONObject("disk") ?: JSONObject()
    val loadsArr = j.optJSONArray("load_avg") ?: JSONArray()
    val portsArr = j.optJSONArray("listening_ports") ?: j.optJSONArray("loopback_open_ports") ?: JSONArray()
    HostMetricsSnapshot(
      hostname = j.optString("hostname", "localhost"),
      platform = j.optString("platform").ifBlank { j.optString("os", "Host OS") },
      cpuCount = j.optInt("cpu_count", 1),
      loadAvg = List(loadsArr.length()) { loadsArr.optDouble(it, 0.0) },
      memUsedMb = mem.optDouble("used_mb", 0.0),
      memTotalMb = mem.optDouble("total_mb", 0.0),
      diskFreeGb = disk.optDouble("free_gb", 0.0),
      diskTotalGb = disk.optDouble("total_gb", 0.0),
      listeningPorts = List(portsArr.length()) { portsArr.optInt(it, 0) }.filter { it > 0 },
    )
  }

  suspend fun listLinks(
    baseUrl: String,
    accessToken: String,
    localSessionToken: String? = null,
  ): Result<List<ManagedLinkItem>> = executeJson(
    baseUrl, "/api/links", "GET", null, accessToken, localSessionToken,
  ).map { j ->
    val arr = j.optJSONArray("links") ?: JSONArray()
    List(arr.length()) { idx -> parseLink(arr.getJSONObject(idx)) }
  }

  suspend fun createLink(
    baseUrl: String,
    accessToken: String,
    slug: String,
    targetUrl: String,
    campaign: String,
    sourceTag: String = "android",
    localSessionToken: String? = null,
  ): Result<ManagedLinkItem> = executeJson(
    baseUrl,
    "/api/links",
    "POST",
    JSONObject()
      .put("slug", slug.trim())
      .put("target_url", targetUrl.trim())
      .put("campaign", campaign.trim())
      .put("source_tag", sourceTag.trim()),
    accessToken,
    localSessionToken,
  ).map { j -> parseLink(j.getJSONObject("link")) }

  suspend fun checkLink(
    baseUrl: String,
    accessToken: String,
    linkId: Long,
    localSessionToken: String? = null,
  ): Result<ManagedLinkItem> = executeJson(
    baseUrl, "/api/links/$linkId/check", "POST", JSONObject(), accessToken, localSessionToken,
  ).map { j -> parseLink(j.getJSONObject("link")) }

  suspend fun deleteLink(
    baseUrl: String,
    accessToken: String,
    linkId: Long,
    localSessionToken: String? = null,
  ): Result<Unit> = executeJson(
    baseUrl, "/api/links/$linkId", "DELETE", null, accessToken, localSessionToken,
  ).map { }

  suspend fun listKeys(
    baseUrl: String,
    accessToken: String,
    localSessionToken: String? = null,
  ): Result<List<IssuedApiKeyItem>> = executeJson(
    baseUrl, "/api/keys", "GET", null, accessToken, localSessionToken,
  ).map { j ->
    val arr = j.optJSONArray("keys") ?: JSONArray()
    List(arr.length()) { idx -> parseKey(arr.getJSONObject(idx)) }
  }

  suspend fun issueKey(
    baseUrl: String,
    accessToken: String,
    label: String,
    scope: String = "read",
    expiresDays: Int = 30,
    usageLimit: Int = 0,
    localSessionToken: String? = null,
  ): Result<IssuedApiKeyCreated> = executeJson(
    baseUrl,
    "/api/keys",
    "POST",
    JSONObject()
      .put("label", label.trim())
      .put("scope", scope)
      .put("expires_days", expiresDays)
      .put("usage_limit", usageLimit),
    accessToken,
    localSessionToken,
  ).map { j ->
    IssuedApiKeyCreated(
      keyOnce = j.optString("key_once", ""),
      key = parseKey(j.getJSONObject("key")),
    )
  }

  suspend fun revokeKey(
    baseUrl: String,
    accessToken: String,
    keyId: Long,
    localSessionToken: String? = null,
  ): Result<Unit> = executeJson(
    baseUrl, "/api/keys/$keyId/revoke", "POST", JSONObject(), accessToken, localSessionToken,
  ).map { }

  suspend fun listWatchSources(
    baseUrl: String,
    accessToken: String,
    localSessionToken: String? = null,
  ): Result<List<WatchSourceItem>> = executeJson(
    baseUrl, "/api/watchtower/sources", "GET", null, accessToken, localSessionToken,
  ).map { j ->
    val arr = j.optJSONArray("sources") ?: JSONArray()
    List(arr.length()) { idx -> parseWatchSource(arr.getJSONObject(idx)) }
  }

  suspend fun addWatchSource(
    baseUrl: String,
    accessToken: String,
    platform: String,
    handleOrLabel: String,
    feedUrl: String,
    keywordsCsv: String,
    localSessionToken: String? = null,
  ): Result<Long> = executeJson(
    baseUrl,
    "/api/watchtower/sources",
    "POST",
    JSONObject()
      .put("platform", platform)
      .put("handle_or_label", handleOrLabel.trim())
      .put("feed_url", feedUrl.trim())
      .put("keywords", keywordsCsv),
    accessToken,
    localSessionToken,
  ).map { it.optLong("id", 0L) }

  suspend fun refreshWatchSource(
    baseUrl: String,
    accessToken: String,
    sourceId: Long,
    localSessionToken: String? = null,
  ): Result<List<WatchFeedPost>> = executeJson(
    baseUrl, "/api/watchtower/sources/$sourceId/refresh", "POST", JSONObject(), accessToken, localSessionToken,
  ).map { j ->
    val arr = j.optJSONArray("items") ?: JSONArray()
    List(arr.length()) { idx -> parseWatchPost(arr.getJSONObject(idx)) }
  }

  suspend fun toggleWatchSource(
    baseUrl: String,
    accessToken: String,
    sourceId: Long,
    localSessionToken: String? = null,
  ): Result<Boolean> = executeJson(
    baseUrl, "/api/watchtower/sources/$sourceId/toggle", "POST", JSONObject(), accessToken, localSessionToken,
  ).map { it.optBoolean("is_paused", false) }

  suspend fun deleteWatchSource(
    baseUrl: String,
    accessToken: String,
    sourceId: Long,
    localSessionToken: String? = null,
  ): Result<Unit> = executeJson(
    baseUrl, "/api/watchtower/sources/$sourceId", "DELETE", null, accessToken, localSessionToken,
  ).map { }

  suspend fun purgeAllWatchtower(
    baseUrl: String,
    accessToken: String,
    localSessionToken: String? = null,
  ): Result<Unit> = executeJson(
    baseUrl, "/api/watchtower/all", "DELETE", null, accessToken, localSessionToken,
  ).map { }

  private fun parseLink(o: JSONObject) = ManagedLinkItem(
    id = o.optLong("id"),
    slug = o.optString("slug"),
    targetUrl = o.optString("target_url"),
    campaign = o.optString("campaign"),
    sourceTag = o.optString("source_tag", "direct"),
    lastStatus = o.optString("last_status", "UNCHECKED"),
    lastHttpCode = o.optInt("last_http_code", 0),
    redirectTarget = o.optString("redirect_target"),
  )

  private fun parseKey(o: JSONObject) = IssuedApiKeyItem(
    id = o.optLong("id"),
    label = o.optString("label"),
    keyPreview = o.optString("key_preview"),
    scope = o.optString("scope", "read"),
    usageLimit = o.optInt("usage_limit", 0),
    usageCount = o.optInt("usage_count", 0),
    isRevoked = o.optBoolean("is_revoked", false),
  )

  private fun parseWatchSource(o: JSONObject): WatchSourceItem {
    val kwArr = o.optJSONArray("keywords") ?: JSONArray()
    val itemArr = o.optJSONArray("items") ?: JSONArray()
    return WatchSourceItem(
      id = o.optLong("id"),
      platform = o.optString("platform", "rss"),
      handleOrLabel = o.optString("handle_or_label"),
      feedUrl = o.optString("feed_url"),
      keywords = List(kwArr.length()) { kwArr.optString(it) }.filter { it.isNotBlank() },
      isPaused = o.optBoolean("is_paused", false),
      lastStatus = o.optString("last_status", "NEW"),
      lastError = o.optString("last_error"),
      items = List(itemArr.length()) { parseWatchPost(itemArr.getJSONObject(it)) },
    )
  }

  private fun parseWatchPost(o: JSONObject): WatchFeedPost {
    val mArr = o.optJSONArray("matched_keywords")
    val kws = if (mArr != null) {
      List(mArr.length()) { mArr.optString(it) }.filter { it.isNotBlank() }
    } else {
      o.optString("matched_keywords").split(",").map { it.trim() }.filter { it.isNotBlank() }
    }
    return WatchFeedPost(
      title = o.optString("title"),
      link = o.optString("url").ifBlank { o.optString("link") },
      published = o.optString("published"),
      matchedKeywords = kws,
    )
  }
}
