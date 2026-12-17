package com.example.tools

import android.net.Uri
import java.net.URI

/**
 * Validated parser for `vuz://` deep links:
 * - `vuz://tool/{id}`
 * - `vuz://setup`
 * - `vuz://import?url=...&name=...`
 * - `vuz://add-bot?name=...&type=...&url=...`
 * - `vuz://ai`
 * - `vuz://shadow`
 */
sealed interface VuzDeepLinkAction {
  data class OpenTool(val toolId: String) : VuzDeepLinkAction
  data object OpenSetupCenter : VuzDeepLinkAction
  data object OpenAiHub : VuzDeepLinkAction
  data object OpenShadowHub : VuzDeepLinkAction
  data class ConfirmImportConfig(val sourceUrl: String, val displayName: String = "") : VuzDeepLinkAction
  data class ConfirmAddBot(val name: String, val botType: String, val endpointUrl: String) : VuzDeepLinkAction
}

object VuzDeepLinkRouter {
  private val safeIdRegex = Regex("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$")
  private val allowedBotTypes = setOf("telegram", "webhook", "openai-compatible", "workflow")

  fun parse(uri: Uri?): VuzDeepLinkAction? {
    if (uri == null) return null
    val scheme = uri.scheme?.lowercase().orEmpty()
    if (scheme != "vuz") return null
    val host = uri.host?.lowercase().orEmpty()
    val segments = uri.pathSegments.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }

    return when (host) {
      "tool" -> {
        if (segments.size > 1) return null
        val rawId = segments.firstOrNull() ?: uri.getQueryParameter("id")?.trim().orEmpty()
        if (rawId.isBlank() || rawId == "." || rawId == ".." || rawId.contains("..")) return null
        if (safeIdRegex.matches(rawId)) VuzDeepLinkAction.OpenTool(rawId) else null
      }
      "setup" -> VuzDeepLinkAction.OpenSetupCenter
      "ai", "router" -> VuzDeepLinkAction.OpenAiHub
      "shadow", "hub" -> VuzDeepLinkAction.OpenShadowHub
      "import" -> {
        val rawUrl = uri.getQueryParameter("url")?.trim().orEmpty()
        val safeUrl = sanitizeExternalOrLocalUrl(rawUrl) ?: return null
        val name = sanitizeLabel(uri.getQueryParameter("name").orEmpty(), maxLen = 48)
        VuzDeepLinkAction.ConfirmImportConfig(sourceUrl = safeUrl, displayName = name)
      }
      "add-bot" -> {
        val name = sanitizeLabel(uri.getQueryParameter("name").orEmpty().ifBlank { "custom-bot" }, maxLen = 32)
        val type = uri.getQueryParameter("type")?.trim()?.lowercase().orEmpty()
          .let { if (it in allowedBotTypes) it else "webhook" }
        val rawEndpoint = uri.getQueryParameter("url")?.trim().orEmpty()
        val safeEndpoint = if (rawEndpoint.isBlank()) "" else sanitizeExternalOrLocalUrl(rawEndpoint) ?: return null
        VuzDeepLinkAction.ConfirmAddBot(name = name, botType = type, endpointUrl = safeEndpoint)
      }
      else -> null
    }
  }

  /**
   * Only allows public https:// URLs or explicit 127.0.0.1 / localhost loopback URLs.
   * Rejects javascript:, file:, content:, credentials-in-URL, and private LAN SSRF targets.
   */
  fun sanitizeExternalOrLocalUrl(raw: String): String? {
    val clean = raw.trim()
    if (clean.length !in 8..512) return null
    val parsed = runCatching { URI(clean) }.getOrNull() ?: return null
    if (!parsed.userInfo.isNullOrBlank()) return null
    val scheme = parsed.scheme?.lowercase().orEmpty()
    val host = parsed.host?.lowercase().orEmpty()
    if (host.isBlank()) return null
    if (scheme == "http") {
      return if (host == "127.0.0.1" || host == "localhost") clean else null
    }
    if (scheme != "https") return null
    if (isDisallowedPrivateHost(host)) return null
    return clean
  }

  private fun isDisallowedPrivateHost(host: String): Boolean {
    if (host == "localhost" || host == "127.0.0.1" || host == "0.0.0.0" || host == "::1" || host == "169.254.169.254") {
      return true
    }
    val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(host)
    if (ipv4 != null) {
      val o1 = ipv4.groupValues[1].toIntOrNull() ?: return true
      val o2 = ipv4.groupValues[2].toIntOrNull() ?: return true
      if (o1 == 10 || o1 == 127 || o1 == 0) return true
      if (o1 == 169 && o2 == 254) return true
      if (o1 == 172 && o2 in 16..31) return true
      if (o1 == 192 && o2 == 168) return true
    }
    return false
  }

  private fun sanitizeLabel(raw: String, maxLen: Int): String =
    raw.replace(Regex("[\\p{Cntrl}]"), "").trim().take(maxLen)
}
