package com.example.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.BuildConfig
import com.example.data.local.WebWatchEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.math.min

data class WebWatchCheckOutcome(
  val updated: WebWatchEntity,
  val priceAlertTriggered: Boolean,
  val messageVi: String,
  val messageEn: String,
)

object WebWatchManager {
  const val MIN_CHECK_INTERVAL_MS = 15 * 60_000L
  private const val MAX_BACKOFF_MS = 24 * 60 * 60_000L
  private const val USER_AGENT = "VzToolWatch/${BuildConfig.VERSION_NAME} (+https://github.com/vu451/VuzTool-v2.1)"

  const val STATUS_ACTIVE = "ACTIVE"
  const val STATUS_ALERT = "ALERT"
  const val STATUS_BOT_BLOCKED = "BOT_BLOCKED"
  const val STATUS_ROBOTS_DISALLOWED = "ROBOTS_DISALLOWED"
  const val STATUS_RATE_LIMITED = "RATE_LIMITED"
  const val STATUS_ERROR = "ERROR"

  private val defaultClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(12, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  fun validatePublicWebUrl(
    rawUrl: String,
    allowLoopbackForTest: Boolean = false,
  ): Pair<Boolean, String?> {
    val trimmed = rawUrl.trim()
    val uri = runCatching { URI(trimmed) }.getOrNull()
      ?: return false to "URL không hợp lệ."
    val scheme = uri.scheme?.lowercase().orEmpty()
    if (scheme !in setOf("https", "http")) {
      return false to "Chỉ hỗ trợ URL http:// hoặc https:// công khai."
    }
    val host = uri.host?.lowercase()?.trim().orEmpty()
    if (host.isBlank()) {
      return false to "Thiếu tên miền trong URL."
    }
    if (!allowLoopbackForTest && isForbiddenHost(host)) {
      return false to "Không cho phép truy cập mạng nội bộ / loopback ($host)."
    }
    return true to null
  }

  internal fun isForbiddenHost(host: String): Boolean {
    val lower = host.lowercase().trim().removeSurrounding("[", "]")
    if (lower in setOf("localhost", "0.0.0.0", "::1", "::", "metadata.google.internal")) return true
    if (lower.endsWith(".local") || lower.endsWith(".internal") || lower.endsWith(".localhost")) return true
    if (lower.startsWith("127.") || lower.startsWith("10.") || lower.startsWith("192.168.") || lower.startsWith("169.254.")) {
      return true
    }
    if (lower.startsWith("172.")) {
      val second = lower.split(".").getOrNull(1)?.toIntOrNull()
      if (second != null && second in 16..31) return true
    }
    if (lower.startsWith("fe80:") || lower.startsWith("fc") || lower.startsWith("fd")) return true
    return runCatching {
      InetAddress.getAllByName(lower).any { isPrivateOrReservedAddress(it) }
    }.getOrDefault(false)
  }

  private fun isPrivateOrReservedAddress(addr: InetAddress): Boolean {
    if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
      addr.isSiteLocalAddress || addr.isMulticastAddress
    ) {
      return true
    }
    return when (addr) {
      is Inet4Address -> {
        val b = addr.address
        val first = b[0].toInt() and 0xFF
        val second = b[1].toInt() and 0xFF
        first == 0 || first == 10 || first == 127 ||
          (first == 100 && second in 64..127) || // CGNAT
          (first == 169 && second == 254) ||
          (first == 172 && second in 16..31) ||
          (first == 192 && second == 168)
      }
      is Inet6Address -> {
        val b0 = addr.address[0].toInt() and 0xFF
        val b1 = addr.address[1].toInt() and 0xFF
        (b0 and 0xFE) == 0xFC || // fc00::/7 unique local
          (b0 == 0xFE && (b1 and 0xC0) == 0x80) // fe80::/10 link local
      }
      else -> false
    }
  }

  /**
   * Parses robots.txt for `User-agent: *` or `User-agent: VzToolWatch` rules.
   * Returns true if fetching [rawPath] is allowed.
   */
  fun isPathAllowedByRobotsTxt(robotsTxt: String, rawPath: String): Boolean {
    if (robotsTxt.isBlank()) return true
    val path = rawPath.ifBlank { "/" }
    var currentAgents = emptyList<String>()
    val specificRules = mutableListOf<Pair<Boolean, String>>() // (allow, pattern)
    val wildcardRules = mutableListOf<Pair<Boolean, String>>()
    var seenDirectiveInBlock = false

    for (rawLine in robotsTxt.lineSequence()) {
      val clean = rawLine.substringBefore('#').trim()
      if (clean.isBlank()) {
        currentAgents = emptyList()
        seenDirectiveInBlock = false
        continue
      }
      val idx = clean.indexOf(':')
      if (idx <= 0) continue
      val key = clean.substring(0, idx).trim().lowercase()
      val value = clean.substring(idx + 1).trim()
      when (key) {
        "user-agent" -> {
          val agent = value.lowercase()
          currentAgents = if (!seenDirectiveInBlock) {
            currentAgents + agent
          } else {
            seenDirectiveInBlock = false
            listOf(agent)
          }
        }
        "disallow" -> {
          seenDirectiveInBlock = true
          if (value.isNotEmpty()) {
            if (currentAgents.any { it.contains("vztool") }) specificRules += (false to value)
            if ("*" in currentAgents) wildcardRules += (false to value)
          }
        }
        "allow" -> {
          seenDirectiveInBlock = true
          if (value.isNotEmpty()) {
            if (currentAgents.any { it.contains("vztool") }) specificRules += (true to value)
            if ("*" in currentAgents) wildcardRules += (true to value)
          }
        }
      }
    }

    val activeRules = if (specificRules.isNotEmpty()) specificRules else wildcardRules
    var bestMatchLen = -1
    var bestAllow = true
    for ((allow, pattern) in activeRules) {
      if (pathMatchesRobotsPattern(path, pattern)) {
        if (pattern.length > bestMatchLen || (pattern.length == bestMatchLen && allow)) {
          bestMatchLen = pattern.length
          bestAllow = allow
        }
      }
    }
    return bestAllow
  }

  private fun pathMatchesRobotsPattern(path: String, pattern: String): Boolean {
    if (pattern == "/") return true
    val endAnchored = pattern.endsWith("$")
    val core = if (endAnchored) pattern.dropLast(1) else pattern
    val regexPattern = buildString {
      append("^")
      core.forEach { ch ->
        when (ch) {
          '*' -> append(".*")
          else -> append(Regex.escape(ch.toString()))
        }
      }
      if (endAnchored) append("$")
    }
    return runCatching { Regex(regexPattern).containsMatchIn(path) }.getOrDefault(path.startsWith(pattern))
  }

  fun isBotChallengePage(statusCode: Int, html: String): Boolean {
    if (statusCode == 403) return true
    val lower = html.lowercase()
    return lower.contains("cf-challenge") ||
      lower.contains("challenge-platform") ||
      lower.contains("/cdn-cgi/challenge-platform") ||
      lower.contains("cf-turnstile") ||
      lower.contains("g-recaptcha") ||
      lower.contains("hcaptcha.com") ||
      lower.contains("attention required! | cloudflare") ||
      lower.contains("verify you are human") ||
      lower.contains("robot or human")
  }

  fun extractPriceVnd(html: String): Long? {
    if (html.isBlank()) return null

    // 1. Structured OpenGraph / product meta tags
    val metaPatterns = listOf(
      Regex("""<meta[^>]+property=["'](?:product|og):price:amount["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
      Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["'](?:product|og):price:amount["']""", RegexOption.IGNORE_CASE),
      Regex("""itemprop=["']price["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
      Regex(""""price"\s*:\s*"?([0-9][0-9.,\s]{2,18})"?""", RegexOption.IGNORE_CASE),
    )
    for (rx in metaPatterns) {
      val match = rx.find(html)?.groupValues?.getOrNull(1)
      val parsed = match?.let { normalizePriceToken(it) }
      if (parsed != null && parsed >= 1000L) return parsed
    }

    // 2. Explicit VND currency strings in visible HTML text (strip tags first)
    val text = html
      .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
      .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
      .replace(Regex("<[^>]+>"), " ")
    val vndRegex = Regex(
      """([1-9][0-9]{0,3}(?:[.,\s][0-9]{3})+|[1-9][0-9]{4,9})\s*(?:₫|đ(?![\p{L}\p{N}_])|vn[dđ](?![\p{L}\p{N}_]))""",
      RegexOption.IGNORE_CASE,
    )
    val matchVnd = vndRegex.find(text)?.groupValues?.getOrNull(1)
    val parsedVnd = matchVnd?.let { normalizePriceToken(it) }
    if (parsedVnd != null && parsedVnd >= 1000L) return parsedVnd

    // 3. Compact "k" prices like 499k
    val kRegex = Regex("""\b([1-9][0-9]{1,4})\s*k\b""", RegexOption.IGNORE_CASE)
    val kMatch = kRegex.find(text)?.groupValues?.getOrNull(1)?.toLongOrNull()
    if (kMatch != null && kMatch in 10L..99_999L) return kMatch * 1000L

    return null
  }

  private fun normalizePriceToken(raw: String): Long? {
    var clean = raw.trim().replace(" ", "")
    if (clean.isBlank()) return null
    // Remove trailing decimal fraction like 1250000.00 or 1.250.000,00
    clean = clean.replace(Regex("""[.,][0-9]{2}$"""), "")
    val digitsOnly = clean.filter { it.isDigit() }
    return digitsOnly.toLongOrNull()?.takeIf { it > 0L }
  }

  fun shouldTriggerAlert(watch: WebWatchEntity, currentPriceVnd: Long): Boolean {
    if (watch.targetPriceVnd != null && watch.targetPriceVnd > 0L && currentPriceVnd <= watch.targetPriceVnd) {
      return true
    }
    val baseline = watch.baselinePriceVnd
    val dropPctTarget = watch.targetDropPct
    if (baseline != null && baseline > 0L && dropPctTarget != null && dropPctTarget > 0) {
      val dropPct = ((baseline - currentPriceVnd) * 100.0) / baseline.toDouble()
      if (dropPct >= dropPctTarget) return true
    }
    return false
  }

  fun buildOpenToBuyIntent(url: String): Intent? {
    val (ok, _) = validatePublicWebUrl(url)
    if (!ok) return null
    return Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }

  suspend fun checkWatch(
    watch: WebWatchEntity,
    nowMs: Long = System.currentTimeMillis(),
    client: OkHttpClient = defaultClient,
    allowLoopbackForTest: Boolean = false,
    contextForAlert: Context? = null,
  ): WebWatchCheckOutcome = withContext(Dispatchers.IO) {
    val (urlOk, urlErr) = validatePublicWebUrl(watch.url, allowLoopbackForTest = allowLoopbackForTest)
    if (!urlOk) {
      val updated = watch.copy(
        status = STATUS_ERROR,
        lastError = urlErr ?: "Invalid URL",
        lastCheckedAt = nowMs,
      )
      return@withContext WebWatchCheckOutcome(
        updated = updated,
        priceAlertTriggered = false,
        messageVi = urlErr ?: "URL không hợp lệ.",
        messageEn = urlErr ?: "Invalid URL.",
      )
    }

    if (nowMs < watch.nextAllowedCheckAt) {
      val waitMin = (((watch.nextAllowedCheckAt - nowMs) / 60_000L) + 1L).coerceAtLeast(1L)
      return@withContext WebWatchCheckOutcome(
        updated = watch,
        priceAlertTriggered = false,
        messageVi = "Đang giãn cách kiểm tra an toàn (còn ~$waitMin phút).",
        messageEn = "Cooldown active (~$waitMin min remaining).",
      )
    }

    val uri = URI(watch.url.trim())
    val portSuffix = if (uri.port > 0) ":${uri.port}" else ""
    val robotsUrl = "${uri.scheme}://${uri.host}$portSuffix/robots.txt"
    val path = (uri.rawPath ?: "/").ifBlank { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")

    val robotsAllowed = runCatching {
      val rReq = Request.Builder()
        .url(robotsUrl)
        .header("User-Agent", USER_AGENT)
        .get()
        .build()
      client.newCall(rReq).execute().use { resp ->
        if (resp.isSuccessful) {
          val txt = resp.body?.string().orEmpty().take(64 * 1024)
          isPathAllowedByRobotsTxt(txt, path)
        } else {
          true
        }
      }
    }.getOrDefault(true)

    if (!robotsAllowed) {
      val updated = watch.copy(
        status = STATUS_ROBOTS_DISALLOWED,
        lastError = "Bị chặn bởi robots.txt",
        lastCheckedAt = nowMs,
        nextAllowedCheckAt = nowMs + MIN_CHECK_INTERVAL_MS,
      )
      return@withContext WebWatchCheckOutcome(
        updated = updated,
        priceAlertTriggered = false,
        messageVi = "Trang web từ chối trong robots.txt — tôn trọng & dừng kiểm tra.",
        messageEn = "Disallowed by site's robots.txt — respecting policy.",
      )
    }

    val pageRes = runCatching {
      val req = Request.Builder()
        .url(watch.url.trim())
        .header("User-Agent", USER_AGENT)
        .header("Accept", "text/html,application/xhtml+xml")
        .get()
        .build()
      client.newCall(req).execute().use { resp ->
        val body = resp.body?.string().orEmpty().take(512 * 1024)
        resp.code to body
      }
    }

    pageRes.fold(
      onFailure = { err ->
        val updated = watch.copy(
          status = STATUS_ERROR,
          lastError = err.message?.take(140) ?: "Network error",
          lastCheckedAt = nowMs,
          nextAllowedCheckAt = nowMs + MIN_CHECK_INTERVAL_MS,
        )
        WebWatchCheckOutcome(
          updated = updated,
          priceAlertTriggered = false,
          messageVi = "Lỗi mạng: ${updated.lastError}",
          messageEn = "Network error: ${updated.lastError}",
        )
      },
      onSuccess = { (code, html) ->
        if (code == 429 || code == 503) {
          val nextBackoff = (watch.backoffLevel + 1).coerceIn(1, 6)
          val waitMs = min(MAX_BACKOFF_MS, MIN_CHECK_INTERVAL_MS shl nextBackoff)
          val updated = watch.copy(
            status = STATUS_RATE_LIMITED,
            lastError = "HTTP $code — giãn cách tự động",
            lastCheckedAt = nowMs,
            nextAllowedCheckAt = nowMs + waitMs,
            backoffLevel = nextBackoff,
          )
          return@fold WebWatchCheckOutcome(
            updated = updated,
            priceAlertTriggered = false,
            messageVi = "Máy chủ báo quá tải (HTTP $code) — đã bật backoff ${waitMs / 60_000L} phút.",
            messageEn = "Rate limited (HTTP $code) — exponential backoff ${waitMs / 60_000L}m.",
          )
        }

        if (isBotChallengePage(code, html)) {
          val updated = watch.copy(
            status = STATUS_BOT_BLOCKED,
            lastError = "Trang chặn bot — không hỗ trợ",
            lastCheckedAt = nowMs,
            nextAllowedCheckAt = nowMs + MIN_CHECK_INTERVAL_MS * 2,
          )
          return@fold WebWatchCheckOutcome(
            updated = updated,
            priceAlertTriggered = false,
            messageVi = "Trang chặn bot — không hỗ trợ.",
            messageEn = "Site uses bot protection — unsupported.",
          )
        }

        if (code !in 200..299) {
          val updated = watch.copy(
            status = STATUS_ERROR,
            lastError = "HTTP $code",
            lastCheckedAt = nowMs,
            nextAllowedCheckAt = nowMs + MIN_CHECK_INTERVAL_MS,
          )
          return@fold WebWatchCheckOutcome(
            updated = updated,
            priceAlertTriggered = false,
            messageVi = "Máy chủ trả HTTP $code.",
            messageEn = "Server returned HTTP $code.",
          )
        }

        val price = extractPriceVnd(html)
        if (price == null) {
          val updated = watch.copy(
            status = STATUS_ERROR,
            lastError = "Không tìm thấy giá hợp lệ trên trang.",
            lastCheckedAt = nowMs,
            nextAllowedCheckAt = nowMs + MIN_CHECK_INTERVAL_MS,
            backoffLevel = 0,
          )
          return@fold WebWatchCheckOutcome(
            updated = updated,
            priceAlertTriggered = false,
            messageVi = "Không trích xuất được giá từ HTML trang này.",
            messageEn = "Could not extract a valid price from page HTML.",
          )
        }

        val baseline = watch.baselinePriceVnd ?: price
        val withBaseline = watch.copy(baselinePriceVnd = baseline)
        val alert = shouldTriggerAlert(withBaseline, price)
        val updated = withBaseline.copy(
          lastPriceVnd = price,
          status = if (alert) STATUS_ALERT else STATUS_ACTIVE,
          lastError = "",
          lastCheckedAt = nowMs,
          nextAllowedCheckAt = nowMs + MIN_CHECK_INTERVAL_MS,
          backoffLevel = 0,
        )

        if (alert && contextForAlert != null) {
          ReminderNotifier.postLocalAlert(
            context = contextForAlert,
            id = (watch.id.hashCode() and 0x7FFFFFFF),
            title = "Vz Tool Săn Sale: ${watch.title}",
            body = "Giá mới: %,d đ — Chạm mở app để xem và tự mua.".format(price),
          )
        }

        WebWatchCheckOutcome(
          updated = updated,
          priceAlertTriggered = alert,
          messageVi = if (alert) {
            "CẢNH BÁO GIÁ TỐT: %,d đ! Mở trang để tự mua.".format(price)
          } else {
            "Giá hiện tại: %,d đ (theo dõi bình thường).".format(price)
          },
          messageEn = if (alert) {
            "PRICE ALERT: %,d VND! Open page to purchase.".format(price)
          } else {
            "Current price: %,d VND (watching).".format(price)
          },
        )
      },
    )
  }
}
