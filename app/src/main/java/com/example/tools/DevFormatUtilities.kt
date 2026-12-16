package com.example.tools

import com.example.data.remote.ManagedLinkItem
import com.example.data.remote.WatchSourceItem
import org.json.JSONArray
import org.json.JSONObject
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory

object DevFormatUtilities {
  private val UNSAFE_XML_DECL = Regex("""<!\s*(DOCTYPE|ENTITY)\b""", RegexOption.IGNORE_CASE)

  fun formatJson(raw: String, pretty: Boolean = true): Result<String> = runCatching {
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) { "JSON input is empty" }
    when {
      trimmed.startsWith("{") -> {
        val obj = JSONObject(trimmed)
        if (pretty) obj.toString(2) else obj.toString()
      }
      trimmed.startsWith("[") -> {
        val arr = JSONArray(trimmed)
        if (pretty) arr.toString(2) else arr.toString()
      }
      else -> throw IllegalArgumentException("Input must start with '{' or '['")
    }
  }

  fun formatXmlSafe(raw: String): Result<String> = runCatching {
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) { "XML input is empty" }
    if (UNSAFE_XML_DECL.containsMatchIn(trimmed)) {
      throw SecurityException("Blocked unsafe DOCTYPE or ENTITY declaration")
    }
    val dbf = DocumentBuilderFactory.newInstance().apply {
      runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
      runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
      runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
      runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
      isXIncludeAware = false
      isExpandEntityReferences = false
    }
    dbf.newDocumentBuilder().parse(InputSource(StringReader(trimmed)))

    val tokens = trimmed.replace(Regex(">\\s*<"), ">\n<").lines()
    val out = StringBuilder()
    var indent = 0
    for (line in tokens) {
      val t = line.trim()
      if (t.isEmpty()) continue
      if (t.startsWith("</")) {
        indent = (indent - 1).coerceAtLeast(0)
      }
      out.append("  ".repeat(indent)).append(t).append('\n')
      if (t.startsWith("<") && !t.startsWith("</") && !t.startsWith("<?") && !t.startsWith("<!") && !t.endsWith("/>") && !t.contains("</")) {
        indent += 1
      }
    }
    out.toString().trimEnd()
  }

  fun urlEncode(raw: String): String = URLEncoder.encode(raw, StandardCharsets.UTF_8.name())

  fun urlDecode(raw: String): Result<String> = runCatching {
    URLDecoder.decode(raw, StandardCharsets.UTF_8.name())
  }

  fun decodeJwt(token: String): Result<String> = runCatching {
    val parts = token.trim().split('.')
    require(parts.size >= 2) { "JWT must have header.payload[.signature]" }
    val decoder = Base64.getUrlDecoder()
    val headerJson = JSONObject(String(decoder.decode(parts[0]), StandardCharsets.UTF_8))
    val payloadJson = JSONObject(String(decoder.decode(parts[1]), StandardCharsets.UTF_8))
    JSONObject()
      .put("header", headerJson)
      .put("payload", payloadJson)
      .put("has_signature", parts.size == 3 && parts[2].isNotBlank())
      .toString(2)
  }

  fun sha256Hex(raw: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(StandardCharsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
  }

  private fun csvSafe(value: String): String {
    val trimmed = value.replace("\r", " ").replace("\n", " ")
    val neutralized = if (trimmed.isNotEmpty() && trimmed[0] in charArrayOf('=', '+', '-', '@', '\t')) {
      "'$trimmed"
    } else {
      trimmed
    }
    val escaped = neutralized.replace("\"", "\"\"")
    return "\"$escaped\""
  }

  fun exportLinksCsv(links: List<ManagedLinkItem>): String {
    val sb = StringBuilder("id,slug,target_url,campaign,source_tag,last_status,last_http_code,redirect_target\n")
    links.forEach { l ->
      sb.append(l.id).append(',')
        .append(csvSafe(l.slug)).append(',')
        .append(csvSafe(l.targetUrl)).append(',')
        .append(csvSafe(l.campaign)).append(',')
        .append(csvSafe(l.sourceTag)).append(',')
        .append(csvSafe(l.lastStatus)).append(',')
        .append(l.lastHttpCode).append(',')
        .append(csvSafe(l.redirectTarget)).append('\n')
    }
    return sb.toString()
  }

  fun exportLinksJson(links: List<ManagedLinkItem>): String {
    val arr = JSONArray()
    links.forEach { l ->
      arr.put(
        JSONObject()
          .put("id", l.id)
          .put("slug", l.slug)
          .put("target_url", l.targetUrl)
          .put("campaign", l.campaign)
          .put("source_tag", l.sourceTag)
          .put("last_status", l.lastStatus)
          .put("last_http_code", l.lastHttpCode)
          .put("redirect_target", l.redirectTarget)
      )
    }
    return JSONObject().put("links", arr).toString(2)
  }

  fun exportWatchtowerMarkdown(sources: List<WatchSourceItem>): String {
    val sb = StringBuilder("# VZ TOOL ULTRA — Social Watchtower Digest\n\n")
    sources.forEach { s ->
      sb.append("## [").append(s.platform).append("] ").append(s.handleOrLabel).append('\n')
      sb.append("- Feed: ").append(s.feedUrl).append('\n')
      sb.append("- Status: ").append(s.lastStatus).append(if (s.isPaused) " (PAUSED)" else "").append('\n')
      s.items.forEach { item ->
        sb.append("  - [").append(item.title.ifBlank { item.link }).append("](").append(item.link).append(")")
        if (item.published.isNotBlank()) sb.append(" (").append(item.published).append(")")
        sb.append('\n')
      }
      sb.append('\n')
    }
    return sb.toString()
  }

  fun exportWatchtowerJson(sources: List<WatchSourceItem>): String {
    val arr = JSONArray()
    sources.forEach { s ->
      val itemsArr = JSONArray()
      s.items.forEach { it ->
        itemsArr.put(
          JSONObject()
            .put("title", it.title)
            .put("url", it.link)
            .put("published", it.published)
        )
      }
      arr.put(
        JSONObject()
          .put("id", s.id)
          .put("platform", s.platform)
          .put("handle_or_label", s.handleOrLabel)
          .put("feed_url", s.feedUrl)
          .put("is_paused", s.isPaused)
          .put("last_status", s.lastStatus)
          .put("items", itemsArr)
      )
    }
    return JSONObject().put("sources", arr).toString(2)
  }
}
