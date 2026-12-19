package com.example.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.math.max

data class WebFormField(
  val name: String,
  val type: String = "text",
  val label: String = "",
  val placeholder: String = "",
  val value: String = "",
  val options: List<String> = emptyList(),
  val required: Boolean = false,
  val isHidden: Boolean = false,
)

data class WebFormInfo(
  val index: Int,
  val id: String = "",
  val actionUrl: String = "",
  val method: String = "GET",
  val fields: List<WebFormField> = emptyList(),
) {
  val visibleFields: List<WebFormField> get() = fields.filter { !it.isHidden && it.type !in setOf("submit", "button", "reset", "image", "file") }
  val hiddenFields: List<WebFormField> get() = fields.filter { it.isHidden }
}

data class WebTaskInspection(
  val ok: Boolean,
  val requestedUrl: String,
  val finalUrl: String = "",
  val pageTitle: String = "",
  val forms: List<WebFormInfo> = emptyList(),
  val hasCaptcha: Boolean = false,
  val hasPasswordField: Boolean = false,
  val likelyRequiresJs: Boolean = false,
  val isGoogleAppsScript: Boolean = false,
  val previewText: String = "",
  val error: String? = null,
)

data class WebTaskIntentPlan(
  val summary: String,
  val fieldValues: Map<String, String>,
  val extractKeywords: List<String>,
) {
  val primaryLookupValue: String get() = fieldValues.values.firstOrNull { it.isNotBlank() }.orEmpty()
}

data class WebTaskResult(
  val ok: Boolean,
  val statusCode: Int = 0,
  val finalUrl: String = "",
  val pageTitle: String = "",
  val matchedLines: List<String> = emptyList(),
  val tableRows: List<List<String>> = emptyList(),
  val summaryText: String = "",
  val rawExcerpt: String = "",
  val elapsedMs: Long = 0L,
  val warnings: List<String> = emptyList(),
  val error: String? = null,
)

/**
 * In-memory cookie jar scoped to one Web Task session so CSRF/session cookies set during
 * form inspection are preserved cleanly for the user-confirmed form submission step.
 */
private class SessionMemoryCookieJar : CookieJar {
  private val store = mutableMapOf<String, MutableList<Cookie>>()

  override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
    synchronized(store) {
      val list = store.getOrPut(url.host) { mutableListOf() }
      for (c in cookies) {
        list.removeAll { it.name == c.name && it.path == c.path }
        list.add(c)
      }
    }
  }

  override fun loadForRequest(url: HttpUrl): List<Cookie> {
    val now = System.currentTimeMillis()
    return synchronized(store) {
      val list = store[url.host] ?: return emptyList()
      list.removeAll { it.expiresAt < now }
      list.filter { it.matches(url) }
    }
  }
}

/**
 * Safe, user-confirmed Web Task Automation engine for VuzBot (runs natively inside the APK).
 *
 * Flow:
 * 1. Inspect target page (`GET`) -> detect forms, labels, hidden CSRF tokens, CAPTCHA/login gates.
 * 2. Parse user's Vietnamese/English task instruction (e.g. "điền sbd 01023456 lấy điểm trả về")
 *    into editable form fields + extraction keywords.
 * 3. User reviews and confirms the exact URL, HTTP method, and values before submitting.
 * 4. Submit form with session cookies preserved, strip untrusted scripts/markup, and extract
 *    matching score/result lines and table rows as plain text data.
 */
class VuzBotWebTaskEngine(
  private val allowLoopbackForLocalDemo: Boolean = true,
) {
  private val cookieJar = SessionMemoryCookieJar()
  private val client: OkHttpClient = OkHttpClient.Builder()
    .cookieJar(cookieJar)
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .writeTimeout(15, TimeUnit.SECONDS)
    .followRedirects(true)
    .followSslRedirects(true)
    .build()

  suspend fun inspectPage(rawUrl: String): WebTaskInspection = withContext(Dispatchers.IO) {
    val (valid, cleanUrl, err) = validateTargetUrl(rawUrl, allowLoopbackForLocalDemo)
    if (!valid) {
      return@withContext WebTaskInspection(ok = false, requestedUrl = rawUrl.trim(), error = err)
    }

    val req = Request.Builder()
      .url(cleanUrl)
      .header("User-Agent", BROWSER_UA)
      .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
      .header("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8")
      .get()
      .build()

    runCatching {
      client.newCall(req).execute().use { resp ->
        val finalUrl = resp.request.url.toString()
        val (destOk, _, destErr) = validateTargetUrl(finalUrl, allowLoopbackForLocalDemo)
        if (!destOk) {
          return@withContext WebTaskInspection(
            ok = false,
            requestedUrl = cleanUrl,
            finalUrl = finalUrl,
            error = "Chuyển hướng bị chặn: $destErr",
          )
        }
        val html = resp.body?.string().orEmpty().take(MAX_HTML_BYTES)
        parseInspection(cleanUrl, finalUrl, html, resp.code)
      }
    }.getOrElse { ex ->
      WebTaskInspection(
        ok = false,
        requestedUrl = cleanUrl,
        error = "Không tải được trang: ${ex.message?.take(120) ?: "Network error"}",
      )
    }
  }

  suspend fun submitConfirmedForm(
    form: WebFormInfo,
    userFieldValues: Map<String, String>,
    extractKeywords: List<String>,
  ): WebTaskResult = withContext(Dispatchers.IO) {
    val (valid, cleanAction, err) = validateTargetUrl(form.actionUrl, allowLoopbackForLocalDemo)
    if (!valid) {
      return@withContext WebTaskResult(ok = false, error = "Địa chỉ gửi biểu mẫu không hợp lệ: $err")
    }

    val mergedFields = linkedMapOf<String, String>()
    // Preserve hidden CSRF / viewstate tokens untouched unless explicitly overridden
    form.hiddenFields.forEach { f -> if (f.name.isNotBlank()) mergedFields[f.name] = f.value }
    form.visibleFields.forEach { f ->
      if (f.name.isNotBlank()) {
        val chosen = userFieldValues[f.name]
        if (chosen != null) mergedFields[f.name] = chosen
        else if (f.value.isNotBlank()) mergedFields[f.name] = f.value
      }
    }
    // Include any explicit user-supplied extra keys
    userFieldValues.forEach { (k, v) -> if (k.isNotBlank() && k !in mergedFields) mergedFields[k] = v }

    val method = form.method.uppercase().ifBlank { "GET" }
    val t0 = System.nanoTime()
    val req = if (method == "POST") {
      val body = FormBody.Builder(StandardCharsets.UTF_8).apply {
        mergedFields.forEach { (k, v) -> add(k, v) }
      }.build()
      Request.Builder()
        .url(cleanAction)
        .header("User-Agent", BROWSER_UA)
        .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8")
        .header("Referer", cleanAction)
        .post(body)
        .build()
    } else {
      val urlBuilder = cleanAction.toHttpUrlOrNull()?.newBuilder()
        ?: return@withContext WebTaskResult(ok = false, error = "URL gửi biểu mẫu không hợp lệ.")
      mergedFields.forEach { (k, v) -> urlBuilder.setQueryParameter(k, v) }
      Request.Builder()
        .url(urlBuilder.build())
        .header("User-Agent", BROWSER_UA)
        .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8")
        .get()
        .build()
    }

    runCatching {
      client.newCall(req).execute().use { resp ->
        val dtMs = max(1L, (System.nanoTime() - t0) / 1_000_000L)
        val finalUrl = resp.request.url.toString()
        val (destOk, _, destErr) = validateTargetUrl(finalUrl, allowLoopbackForLocalDemo)
        if (!destOk) {
          return@withContext WebTaskResult(
            ok = false,
            statusCode = resp.code,
            finalUrl = finalUrl,
            elapsedMs = dtMs,
            error = "Chuyển hướng bị chặn: $destErr",
          )
        }
        val contentType = resp.header("Content-Type").orEmpty().lowercase()
        val raw = resp.body?.string().orEmpty().take(MAX_HTML_BYTES)
        val warnings = mutableListOf<String>()
        if (detectCaptcha(raw)) {
          warnings += "Trang phản hồi có dấu hiệu CAPTCHA — hãy mở trên trình duyệt để xác minh thủ công."
        }
        if (contentType.contains("application/json")) {
          val excerpt = raw.take(1500)
          val lines = excerpt.lines().map { it.trim() }.filter { it.isNotBlank() }.take(20)
          return@withContext WebTaskResult(
            ok = resp.isSuccessful,
            statusCode = resp.code,
            finalUrl = finalUrl,
            pageTitle = "JSON Response",
            matchedLines = lines,
            summaryText = lines.take(8).joinToString("\n"),
            rawExcerpt = excerpt,
            elapsedMs = dtMs,
            warnings = warnings,
            error = if (resp.isSuccessful) null else "HTTP ${resp.code}",
          )
        }
        extractResultFromHtml(resp.code, finalUrl, raw, extractKeywords, dtMs, warnings)
      }
    }.getOrElse { ex ->
      WebTaskResult(
        ok = false,
        error = "Gửi biểu mẫu thất bại: ${ex.message?.take(120) ?: "Network error"}",
      )
    }
  }

  /**
   * Direct single-fetch read/extract mode when the page has no form (e.g., query-string link or summary task).
   */
  suspend fun fetchAndExtract(rawUrl: String, extractKeywords: List<String>): WebTaskResult = withContext(Dispatchers.IO) {
    val (valid, cleanUrl, err) = validateTargetUrl(rawUrl, allowLoopbackForLocalDemo)
    if (!valid) return@withContext WebTaskResult(ok = false, error = err)
    val t0 = System.nanoTime()
    val req = Request.Builder()
      .url(cleanUrl)
      .header("User-Agent", BROWSER_UA)
      .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
      .header("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8")
      .get()
      .build()
    runCatching {
      client.newCall(req).execute().use { resp ->
        val dtMs = max(1L, (System.nanoTime() - t0) / 1_000_000L)
        val raw = resp.body?.string().orEmpty().take(MAX_HTML_BYTES)
        extractResultFromHtml(resp.code, resp.request.url.toString(), raw, extractKeywords, dtMs, emptyList())
      }
    }.getOrElse { ex ->
      WebTaskResult(ok = false, error = "Tải trang thất bại: ${ex.message?.take(120) ?: "Network error"}")
    }
  }

  companion object {
    private const val MAX_HTML_BYTES = 512 * 1024
    private const val BROWSER_UA =
      "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val SCRIPT_STYLE_REGEX = Regex("(?is)<(script|style|noscript|svg|iframe)[^>]*>.*?</\\1>")
    private val COMMENT_REGEX = Regex("(?s)<!--.*?-->")
    private val TITLE_REGEX = Regex("(?is)<title[^>]*>(.*?)</title>")
    private val FORM_REGEX = Regex("(?is)<form\\b([^>]*)>(.*?)</form>")
    private val INPUT_REGEX = Regex("(?is)<input\\b([^>]*)/?>")
    private val TEXTAREA_REGEX = Regex("(?is)<textarea\\b([^>]*)>(.*?)</textarea>")
    private val SELECT_REGEX = Regex("(?is)<select\\b([^>]*)>(.*?)</select>")
    private val OPTION_REGEX = Regex("(?is)<option\\b([^>]*)>(.*?)</option>")
    private val LABEL_REGEX = Regex("(?is)<label\\b[^>]*for\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</label>")
    private val TR_REGEX = Regex("(?is)<tr\\b[^>]*>(.*?)</tr>")
    private val CELL_REGEX = Regex("(?is)<t[hd]\\b[^>]*>(.*?)</t[hd]>")
    private val TAG_REGEX = Regex("(?is)<[^>]+>")
    private val ATTR_REGEX = Regex("([a-zA-Z_:][a-zA-Z0-9_:\\.-]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+))")
    private val BLOCK_BREAK_REGEX = Regex("(?i)</?(p|div|br|li|tr|h[1-6]|section|article|header|footer|pre)[^>]*>")
    private val WS_REGEX = Regex("[ \\t\\r\\f]+")

    private val FIELD_ALIASES = mapOf(
      "sbd" to listOf("sbd", "sobaodanh", "so_bao_danh", "số báo danh", "so bao danh", "roll", "candidate", "exam_id", "ma_thi_sinh", "id"),
      "mssv" to listOf("mssv", "ma_sv", "masv", "student_id", "ma_hs", "mahs", "code"),
      "cccd" to listOf("cccd", "cmnd", "citizen", "national_id"),
      "email" to listOf("email", "mail", "e-mail"),
      "sdt" to listOf("sdt", "phone", "tel", "mobile", "so_dien_thoai"),
      "q" to listOf("q", "query", "search", "keyword", "tu_khoa", "tukhoa", "tim"),
      "name" to listOf("name", "hoten", "ho_ten", "full_name"),
    )

    private val DEFAULT_SCORE_KEYWORDS = listOf(
      "điểm", "tổng", "toán", "văn", "ngữ văn", "anh", "ngoại ngữ", "lý", "hóa", "sinh",
      "sử", "địa", "gdcd", "họ tên", "sbd", "số báo danh", "xếp loại", "kết quả",
      "score", "total", "grade", "result", "status", "name",
    )

    fun validateTargetUrl(rawUrl: String, allowLoopback: Boolean): Triple<Boolean, String, String?> {
      val trimmed = rawUrl.trim()
      if (trimmed.isBlank()) return Triple(false, "", "URL không được để trống.")
      val normalized = if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) {
        "https://$trimmed"
      } else {
        trimmed
      }
      val uri = runCatching { URI(normalized) }.getOrNull()
        ?: return Triple(false, "", "URL không hợp lệ.")
      val scheme = uri.scheme?.lowercase().orEmpty()
      val host = uri.host?.lowercase()?.trim().orEmpty()
      if (host.isBlank() || scheme !in setOf("http", "https")) {
        return Triple(false, "", "Chỉ hỗ trợ đường dẫn http:// hoặc https:// hợp lệ.")
      }
      val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1"
      if (isLoopback) {
        return if (allowLoopback) Triple(true, normalized, null)
        else Triple(false, "", "Không cho phép truy cập localhost ở chế độ này.")
      }
      // Block private/link-local/metadata IP ranges to protect user's LAN
      val blockedAddr = runCatching {
        val addrs = InetAddress.getAllByName(host)
        addrs.any { a ->
          a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress ||
            a.isMulticastAddress || a.isAnyLocalAddress ||
            a.hostAddress.orEmpty().startsWith("169.254.") ||
            a.hostAddress.orEmpty().startsWith("100.64.")
        }
      }.getOrDefault(false)
      if (blockedAddr) {
        return Triple(false, "", "Đã chặn địa chỉ nội bộ/riêng tư ($host) để bảo vệ mạng LAN.")
      }
      return Triple(true, normalized, null)
    }

    fun parseInspection(requestedUrl: String, finalUrl: String, html: String, statusCode: Int): WebTaskInspection {
      if (statusCode >= 400) {
        return WebTaskInspection(
          ok = false,
          requestedUrl = requestedUrl,
          finalUrl = finalUrl,
          error = "Trang trả về mã lỗi HTTP $statusCode.",
        )
      }
      val title = decodeHtml(TITLE_REGEX.find(html)?.groupValues?.get(1).orEmpty()).trim()
      val labelsById = mutableMapOf<String, String>()
      LABEL_REGEX.findAll(html).forEach { m ->
        val forId = m.groupValues[1].trim()
        val labelTxt = stripTags(m.groupValues[2]).trim()
        if (forId.isNotBlank() && labelTxt.isNotBlank()) labelsById[forId] = labelTxt
      }

      val forms = mutableListOf<WebFormInfo>()
      FORM_REGEX.findAll(html).forEachIndexed { idx, fm ->
        val formAttrs = parseAttrs(fm.groupValues[1])
        val body = fm.groupValues[2]
        val actionRaw = formAttrs["action"].orEmpty()
        val resolvedAction = resolveUrl(finalUrl, actionRaw)
        val method = formAttrs["method"]?.uppercase()?.takeIf { it in setOf("GET", "POST") } ?: "GET"
        val fields = mutableListOf<WebFormField>()

        INPUT_REGEX.findAll(body).forEach { im ->
          val a = parseAttrs(im.groupValues[1])
          val name = a["name"].orEmpty().trim()
          if (name.isBlank()) return@forEach
          val type = a["type"]?.lowercase().orEmpty().ifBlank { "text" }
          val id = a["id"].orEmpty().trim()
          fields += WebFormField(
            name = name,
            type = type,
            label = labelsById[id].orEmpty().ifBlank { a["aria-label"].orEmpty() },
            placeholder = a["placeholder"].orEmpty(),
            value = decodeHtml(a["value"].orEmpty()),
            required = a.containsKey("required"),
            isHidden = type == "hidden",
          )
        }
        TEXTAREA_REGEX.findAll(body).forEach { tm ->
          val a = parseAttrs(tm.groupValues[1])
          val name = a["name"].orEmpty().trim()
          if (name.isBlank()) return@forEach
          val id = a["id"].orEmpty().trim()
          fields += WebFormField(
            name = name,
            type = "textarea",
            label = labelsById[id].orEmpty(),
            placeholder = a["placeholder"].orEmpty(),
            value = decodeHtml(tm.groupValues[2]).trim(),
            required = a.containsKey("required"),
          )
        }
        SELECT_REGEX.findAll(body).forEach { sm ->
          val a = parseAttrs(sm.groupValues[1])
          val name = a["name"].orEmpty().trim()
          if (name.isBlank()) return@forEach
          val opts = OPTION_REGEX.findAll(sm.groupValues[2]).mapNotNull { om ->
            val oa = parseAttrs(om.groupValues[1])
            oa["value"]?.takeIf { it.isNotBlank() } ?: stripTags(om.groupValues[2]).trim().takeIf { it.isNotBlank() }
          }.toList()
          val id = a["id"].orEmpty().trim()
          fields += WebFormField(
            name = name,
            type = "select",
            label = labelsById[id].orEmpty(),
            value = opts.firstOrNull().orEmpty(),
            options = opts,
          )
        }

        forms += WebFormInfo(
          index = idx,
          id = formAttrs["id"].orEmpty(),
          actionUrl = resolvedAction,
          method = method,
          fields = fields,
        )
      }

      val hasCaptcha = detectCaptcha(html)
      val hasPassword = forms.any { f -> f.fields.any { it.type == "password" } }
      val plain = htmlToLines(html).take(8).joinToString("\n")
      val isGas = detectGoogleAppsScript(finalUrl, html) || detectGoogleAppsScript(requestedUrl, html)
      val hasSpaMarkers =
        html.contains("id=\"root\"", true) ||
          html.contains("id=\"app\"", true) ||
          html.contains("id=\"__next\"", true) ||
          html.contains("__NEXT_DATA__", true) ||
          html.contains("__NUXT__", true) ||
          html.contains("data-reactroot", true) ||
          html.contains("ng-version", true) ||
          html.contains("<iframe", true)
      val scriptCount = Regex("(?is)<script\\b").findAll(html).count()
      val likelyJs = forms.isEmpty() && (
        isGas || hasSpaMarkers || (plain.length < 180 && scriptCount >= 2)
        )

      return WebTaskInspection(
        ok = true,
        requestedUrl = requestedUrl,
        finalUrl = finalUrl,
        pageTitle = title.ifBlank { finalUrl },
        forms = forms,
        hasCaptcha = hasCaptcha,
        hasPasswordField = hasPassword,
        likelyRequiresJs = likelyJs,
        isGoogleAppsScript = isGas,
        previewText = plain,
      )
    }

    /**
     * Parses a natural Vietnamese or English task prompt into concrete form field values
     * and result extraction keywords.
     */
    fun parseTaskDescription(taskDescription: String, form: WebFormInfo?): WebTaskIntentPlan {
      val clean = taskDescription.trim()
      val lower = clean.lowercase()
      val extractedPairs = linkedMapOf<String, String>()

      // 1. Explicit key=value or key: value tokens
      Regex("""([a-zA-Z0-9_]+)\s*[:=]\s*("[^"]+"|'[^']+'|[^\s,;]+)""").findAll(clean).forEach { m ->
        val k = m.groupValues[1].trim().lowercase()
        val v = m.groupValues[2].trim().trim('"', '\'')
        if (k !in setOf("http", "https") && v.isNotBlank()) {
          extractedPairs[k] = v
        }
      }

      // 2. Natural Vietnamese/English phrases for common lookup fields
      if ("sbd" !in extractedPairs) {
        val m = Regex("""(?:sbd|số báo danh|so bao danh|roll(?:\s*no)?|mã thí sinh|ma thi sinh)\s*(?:là|=|:|\s)\s*([A-Za-z0-9\-_]{3,24})""", RegexOption.IGNORE_CASE).find(clean)
        if (m != null) extractedPairs["sbd"] = m.groupValues[1].trim()
      }
      if ("mssv" !in extractedPairs) {
        val m = Regex("""(?:mssv|mã sinh viên|ma sinh vien|mã học sinh|ma hoc sinh|student\s*id)\s*(?:là|=|:|\s)\s*([A-Za-z0-9\-_]{3,24})""", RegexOption.IGNORE_CASE).find(clean)
        if (m != null) extractedPairs["mssv"] = m.groupValues[1].trim()
      }
      if ("cccd" !in extractedPairs) {
        val m = Regex("""(?:cccd|cmnd)\s*(?:là|=|:|\s)\s*([0-9]{9,12})""", RegexOption.IGNORE_CASE).find(clean)
        if (m != null) extractedPairs["cccd"] = m.groupValues[1].trim()
      }
      if (extractedPairs.isEmpty()) {
        // Fallback: grab first quoted string or numeric lookup code (e.g. "tra cứu 01023456")
        val quoted = Regex("\"([^\"]+)\"|'([^']+)'").find(clean)
        val numToken = Regex("""\b([0-9]{4,15})\b""").find(clean)
        val fallbackVal = quoted?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }
          ?: numToken?.groupValues?.get(1)
        if (!fallbackVal.isNullOrBlank()) {
          extractedPairs["q"] = fallbackVal.trim()
        }
      }

      // 3. Map extracted keys to actual detected form fields
      val mappedFields = linkedMapOf<String, String>()
      val visible = form?.visibleFields.orEmpty()
      for ((rawKey, valStr) in extractedPairs) {
        val targetField = visible.firstOrNull { f ->
          f.name.equals(rawKey, true) ||
            f.label.contains(rawKey, true) ||
            f.placeholder.contains(rawKey, true)
        } ?: run {
          val aliases = FIELD_ALIASES[rawKey].orEmpty()
          visible.firstOrNull { f ->
            val hay = "${f.name} ${f.label} ${f.placeholder}".lowercase()
            aliases.any { alias -> hay.contains(alias) }
          }
        } ?: if (visible.size == 1) {
          visible.first()
        } else {
          visible.firstOrNull { it.type in setOf("text", "search", "number", "tel") && it.name !in mappedFields }
        }

        if (targetField != null) {
          mappedFields[targetField.name] = valStr
        } else {
          mappedFields[rawKey] = valStr
        }
      }

      // 4. Build extraction keywords
      val kw = mutableListOf<String>()
      DEFAULT_SCORE_KEYWORDS.forEach { term ->
        if (lower.contains(term) || term in listOf("điểm", "tổng", "kết quả", "score", "result")) {
          kw += term
        }
      }
      extractedPairs.values.forEach { v -> if (v.length >= 3) kw += v.lowercase() }
      val uniqueKw = kw.distinct()

      val summary = if (mappedFields.isNotEmpty()) {
        val pairs = mappedFields.entries.joinToString(", ") { "${it.key}=${it.value}" }
        "Điền: $pairs • Lọc từ khóa: ${uniqueKw.take(4).joinToString(", ")}"
      } else {
        "Không tự nhận diện được giá trị cần điền — hãy nhập trực tiếp vào các ô bên dưới."
      }
      return WebTaskIntentPlan(summary = summary, fieldValues = mappedFields, extractKeywords = uniqueKw)
    }

    fun extractResultFromHtml(
      statusCode: Int,
      finalUrl: String,
      html: String,
      extractKeywords: List<String>,
      elapsedMs: Long,
      warnings: List<String> = emptyList(),
    ): WebTaskResult {
      val title = decodeHtml(TITLE_REGEX.find(html)?.groupValues?.get(1).orEmpty()).trim()
      val tableRows = mutableListOf<List<String>>()
      TR_REGEX.findAll(html).forEach { rm ->
        val cells = CELL_REGEX.findAll(rm.groupValues[1])
          .map { cm -> stripTags(cm.groupValues[1]).replace(WS_REGEX, " ").trim() }
          .filter { it.isNotBlank() }
          .toList()
        if (cells.size >= 2) tableRows += cells
      }

      val allLines = htmlToLines(html)
      val titleSafe = title.ifBlank { finalUrl }
      return buildResultFromLines(
        ok = statusCode in 200..399,
        statusCode = statusCode,
        finalUrl = finalUrl,
        pageTitle = titleSafe,
        allLines = allLines,
        tableRows = tableRows,
        extractKeywords = extractKeywords,
        elapsedMs = elapsedMs,
        initialWarnings = warnings,
      )
    }

    /**
     * Converts plain text (e.g., extracted from live WebView DOM or pasted from a sandboxed
     * Google Apps Script iframe) into a structured [WebTaskResult] with Prompt-Injection scanning.
     */
    fun extractResultFromPlainText(
      rawText: String,
      finalUrl: String,
      pageTitle: String,
      extractKeywords: List<String>,
      elapsedMs: Long,
      tableRows: List<List<String>> = emptyList(),
      warnings: List<String> = emptyList(),
    ): WebTaskResult {
      val allLines = rawText.lines()
        .map { it.replace(WS_REGEX, " ").trim() }
        .filter { it.length >= 2 }
        .distinct()
      return buildResultFromLines(
        ok = allLines.isNotEmpty() || tableRows.isNotEmpty(),
        statusCode = 200,
        finalUrl = finalUrl,
        pageTitle = pageTitle.ifBlank { finalUrl },
        allLines = allLines,
        tableRows = tableRows,
        extractKeywords = extractKeywords,
        elapsedMs = elapsedMs,
        initialWarnings = warnings,
      )
    }

    private fun buildResultFromLines(
      ok: Boolean,
      statusCode: Int,
      finalUrl: String,
      pageTitle: String,
      allLines: List<String>,
      tableRows: List<List<String>>,
      extractKeywords: List<String>,
      elapsedMs: Long,
      initialWarnings: List<String>,
    ): WebTaskResult {
      val kwLower = extractKeywords.map { it.trim().lowercase() }.filter { it.isNotBlank() }
      val matched = if (kwLower.isNotEmpty()) {
        allLines.filter { ln ->
          val ll = ln.lowercase()
          kwLower.any { k -> ll.contains(k) }
        }
      } else {
        emptyList()
      }

      val warnings = initialWarnings.toMutableList()
      val scanSample = allLines.take(40).joinToString("\n")
      if (scanSample.isNotBlank()) {
        val scan = VuzBotV2Engine.scanPromptInjection(scanSample)
        if (scan.signals.isNotEmpty()) {
          warnings += "Lá chắn Prompt-Injection (${scan.level}, điểm ${scan.score}): phát hiện ${scan.signals.joinToString(", ")}."
        }
      }

      val displayLines = if (matched.isNotEmpty()) matched.take(24) else allLines.take(18)
      val summary = buildString {
        if (tableRows.isNotEmpty()) {
          appendLine("Bảng kết quả (${tableRows.size} dòng):")
          tableRows.take(16).forEach { row -> appendLine("• " + row.joinToString(" | ")) }
        }
        if (displayLines.isNotEmpty()) {
          if (isNotEmpty()) appendLine()
          appendLine(if (matched.isNotEmpty()) "Dòng khớp yêu cầu:" else "Nội dung chính:")
          displayLines.take(16).forEach { appendLine("• $it") }
        }
      }.trim().ifBlank { "Không tìm thấy nội dung văn bản nào trong phản hồi." }

      return WebTaskResult(
        ok = ok,
        statusCode = statusCode,
        finalUrl = finalUrl,
        pageTitle = pageTitle,
        matchedLines = displayLines,
        tableRows = tableRows.take(24),
        summaryText = summary,
        rawExcerpt = allLines.take(45).joinToString("\n").take(3000),
        elapsedMs = elapsedMs,
        warnings = warnings.distinct(),
        error = if (statusCode in 200..399) null else "HTTP $statusCode",
      )
    }

    private fun escapeJsString(value: String): String = buildString(value.length + 2) {
      append('"')
      for (ch in value) {
        when (ch) {
          '\\' -> append("\\\\")
          '"' -> append("\\\"")
          '\'' -> append("\\'")
          '\n' -> append("\\n")
          '\r' -> append("\\r")
          '\t' -> append("\\t")
          '\b' -> append("\\b")
          '\u000c' -> append("\\f")
          '<' -> append("\\u003C")
          '>' -> append("\\u003E")
          '\u2028' -> append("\\u2028")
          '\u2029' -> append("\\u2029")
          else -> {
            if (ch.code < 0x20) append("\\u%04x".format(ch.code))
            else append(ch)
          }
        }
      }
      append('"')
    }

    /**
     * Builds a strictly escaped JS snippet to auto-fill the best matching input field and
     * optionally click the lookup/submit button across the main document and any same-origin iframes.
     */
    fun buildAutoFillJs(
      value: String,
      hintKeys: List<String> = emptyList(),
      autoClickSubmit: Boolean = true,
    ): String {
      val quotedVal = escapeJsString(value)
      val hintsJson = (hintKeys + listOf("sbd", "bao danh", "so bao danh", "mssv", "ma thi sinh", "ma sv", "roll", "search", "tim", "code", "id"))
        .map { it.trim().lowercase() }
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(prefix = "[", postfix = "]", separator = ",") { escapeJsString(it) }
      val submitFlag = if (autoClickSubmit) "true" else "false"
      return """
        (function(){
          var val = $quotedVal;
          var hints = $hintsJson;
          var shouldClick = $submitFlag;
          var crossOriginCount = 0;
          function collectDocs(win, depth){
            var docs = [];
            if(!win || depth > 3) return docs;
            try {
              if(win.document) docs.push({doc: win.document, win: win});
              var frames = win.document ? win.document.querySelectorAll('iframe,frame') : [];
              for(var i=0;i<frames.length;i++){
                try {
                  var cw = frames[i].contentWindow;
                  var cd = frames[i].contentDocument || (cw && cw.document);
                  if(cd && cd.body){
                    docs = docs.concat(collectDocs(cw, depth+1));
                  } else {
                    crossOriginCount++;
                  }
                } catch(e){ crossOriginCount++; }
              }
            } catch(e){}
            return docs;
          }
          function isVisible(el, win){
            if(!el) return false;
            var t = (el.getAttribute('type') || 'text').toLowerCase();
            if(t === 'hidden' || t === 'submit' || t === 'button' || t === 'checkbox' || t === 'radio' || t === 'file') return false;
            if(el.disabled || el.readOnly) return false;
            try {
              var st = win.getComputedStyle(el);
              if(st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
            } catch(e){}
            return el.offsetWidth > 0 || el.offsetHeight > 0 || el.getClientRects().length > 0;
          }
          function setNativeValue(el, win, v){
            try {
              var proto = win.HTMLInputElement && win.HTMLInputElement.prototype;
              var desc = proto ? Object.getOwnPropertyDescriptor(proto, 'value') : null;
              if(el.tagName === 'TEXTAREA' && win.HTMLTextAreaElement){
                desc = Object.getOwnPropertyDescriptor(win.HTMLTextAreaElement.prototype, 'value');
              }
              if(desc && desc.set){ desc.set.call(el, v); } else { el.value = v; }
            } catch(e){ el.value = v; }
            el.focus();
            el.dispatchEvent(new Event('input', {bubbles:true}));
            el.dispatchEvent(new Event('change', {bubbles:true}));
            el.dispatchEvent(new KeyboardEvent('keyup', {bubbles:true}));
          }
          var docs = collectDocs(window, 0);
          var best = null, bestScore = -1, bestDoc = null, bestWin = null;
          for(var d=0; d<docs.length; d++){
            var doc = docs[d].doc, win = docs[d].win;
            var inputs = doc.querySelectorAll('input,textarea');
            for(var i=0;i<inputs.length;i++){
              var el = inputs[i];
              if(!isVisible(el, win)) continue;
              var lblText = '';
              if(el.id){
                var lb = doc.querySelector('label[for="'+el.id+'"]');
                if(lb) lblText = lb.innerText || '';
              }
              var hay = ((el.name||'')+' '+(el.id||'')+' '+(el.placeholder||'')+' '+(el.getAttribute('aria-label')||'')+' '+lblText).toLowerCase();
              var score = 1;
              for(var h=0; h<hints.length; h++){
                if(hay.indexOf(hints[h]) >= 0){ score += 10; }
              }
              var typ = (el.getAttribute('type')||'text').toLowerCase();
              if(typ === 'search' || typ === 'number' || typ === 'tel' || typ === 'text') score += 2;
              if(score > bestScore){ bestScore = score; best = el; bestDoc = doc; bestWin = win; }
            }
          }
          if(!best){
            return JSON.stringify({status: crossOriginCount > 0 ? 'cross_origin_iframe' : 'no_input', crossOriginCount: crossOriginCount});
          }
          setNativeValue(best, bestWin, val);
          var clickedLabel = '';
          if(shouldClick){
            var btnRegex = /(tra\s*c[uứ]u|t[iì]m\s*ki[eế]m|xem\s*[dđ]i[eể]m|g[uử]i|search|lookup|submit|find|check)/i;
            var btns = bestDoc.querySelectorAll('button, input[type="submit"], input[type="button"], [role="button"]');
            var targetBtn = null;
            for(var b=0; b<btns.length; b++){
              var bt = btns[b];
              if(bt.disabled) continue;
              var txt = ((bt.innerText || bt.value || bt.getAttribute('aria-label') || '') + '').trim();
              if((bt.type === 'submit') || btnRegex.test(txt)){
                targetBtn = bt;
                clickedLabel = txt || 'submit';
                break;
              }
            }
            if(targetBtn){
              targetBtn.click();
            } else if(best.form && typeof best.form.requestSubmit === 'function'){
              best.form.requestSubmit();
              clickedLabel = 'form.requestSubmit';
            } else if(best.form){
              best.form.submit();
              clickedLabel = 'form.submit';
            }
          }
          return JSON.stringify({
            status: clickedLabel ? 'filled_and_submitted' : 'filled_only',
            matchedField: best.placeholder || best.name || best.id || 'input',
            clickedButton: clickedLabel,
            crossOriginCount: crossOriginCount
          });
        })();
      """.trimIndent()
    }

    /**
     * Safely reads rendered text and HTML table rows from the active document and same-origin iframes.
     */
    fun buildExtractDomJs(): String = """
      (function(){
        var crossOriginCount = 0;
        var chunks = [];
        var rows = [];
        function walk(win, depth){
          if(!win || depth > 3) return;
          try {
            var doc = win.document;
            if(!doc) return;
            if(doc.body && doc.body.innerText){
              chunks.push(doc.body.innerText);
            }
            var trs = doc.querySelectorAll('tr');
            for(var r=0; r<trs.length && rows.length<30; r++){
              var cells = trs[r].querySelectorAll('th,td');
              var row = [];
              for(var c=0; c<cells.length; c++){
                var t = (cells[c].innerText || '').replace(/\s+/g, ' ').trim();
                if(t) row.push(t);
              }
              if(row.length >= 2) rows.push(row);
            }
            var frames = doc.querySelectorAll('iframe,frame');
            for(var i=0;i<frames.length;i++){
              try {
                var cw = frames[i].contentWindow;
                var cd = frames[i].contentDocument || (cw && cw.document);
                if(cd && cd.body){ walk(cw, depth+1); } else { crossOriginCount++; }
              } catch(e){ crossOriginCount++; }
            }
          } catch(e){}
        }
        walk(window, 0);
        return JSON.stringify({
          title: document.title || '',
          text: chunks.join('\n').slice(0, 12000),
          rows: rows,
          crossOriginCount: crossOriginCount
        });
      })();
    """.trimIndent()

    fun detectGoogleAppsScript(url: String, html: String): Boolean {
      val lowUrl = url.lowercase()
      val lowHtml = html.lowercase()
      return lowUrl.contains("script.google.com/macros/") ||
        lowUrl.contains("script.googleusercontent.com") ||
        lowHtml.contains("goog.script.init") ||
        lowHtml.contains("sandboxframe") ||
        lowHtml.contains("userhtmlframe") ||
        lowHtml.contains("script.googleusercontent.com")
    }

    fun formatForVuzBotAudit(url: String, taskDesc: String, result: WebTaskResult): String = buildString {
      appendLine("🤖 VuzBot Web Task (${result.statusCode}, ${result.elapsedMs}ms)")
      appendLine("URL: $url")
      if (taskDesc.isNotBlank()) appendLine("Việc: ${taskDesc.take(120)}")
      appendLine("---")
      append(result.summaryText.take(1800))
    }

    private fun detectCaptcha(html: String): Boolean {
      val low = html.lowercase()
      return low.contains("g-recaptcha") ||
        low.contains("h-captcha") ||
        low.contains("cf-turnstile") ||
        low.contains("captcha")
    }

    private fun resolveUrl(baseUrl: String, relative: String): String {
      val rel = relative.trim()
      if (rel.isBlank()) return baseUrl
      return runCatching { URI(baseUrl).resolve(rel).toString() }.getOrDefault(baseUrl)
    }

    private fun parseAttrs(raw: String): Map<String, String> {
      val map = linkedMapOf<String, String>()
      ATTR_REGEX.findAll(raw).forEach { m ->
        val k = m.groupValues[1].lowercase()
        val v = m.groupValues[2].ifEmpty { m.groupValues[3].ifEmpty { m.groupValues[4] } }
        map[k] = decodeHtml(v)
      }
      // Boolean attributes like `required`
      if (Regex("""\brequired\b""", RegexOption.IGNORE_CASE).containsMatchIn(raw)) {
        map.putIfAbsent("required", "true")
      }
      return map
    }

    private fun stripTags(html: String): String = decodeHtml(TAG_REGEX.replace(html, " "))

    private fun htmlToLines(html: String): List<String> {
      var s = COMMENT_REGEX.replace(html, "")
      s = SCRIPT_STYLE_REGEX.replace(s, "")
      s = BLOCK_BREAK_REGEX.replace(s, "\n")
      s = TAG_REGEX.replace(s, " ")
      s = decodeHtml(s)
      return s.lines()
        .map { it.replace(WS_REGEX, " ").trim() }
        .filter { it.length >= 2 }
        .distinct()
    }

    private fun decodeHtml(s: String): String {
      return s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
        .replace(Regex("&#(\\d+);")) { m ->
          m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }
    }

    fun buildQueryUrl(baseUrl: String, params: Map<String, String>): String {
      if (params.isEmpty()) return baseUrl
      val sep = if (baseUrl.contains('?')) "&" else "?"
      val enc = params.entries.joinToString("&") { (k, v) ->
        "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
      }
      return "$baseUrl$sep$enc"
    }
  }
}
