package com.example.security

import android.util.Log
import com.example.BuildConfig

/**
 * Centralized privacy- and secret-aware logger.
 * - Verbose/debug/info logs are suppressed when !BuildConfig.DEBUG.
 * - Warnings and errors always scrub API keys, bearer/JWT tokens, emails, PINs, and UIDs.
 */
object VuzLogger {
  private val jwtRegex = Regex("""eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{4,}""")
  private val googleKeyRegex = Regex("""AIza[0-9A-Za-z_-]{16,}""")
  private val telegramTokenRegex = Regex("""\d{6,12}:[A-Za-z0-9_-]{30,}""")
  private val prefixedTokenRegex = Regex("""\b(?:sk-ant-|sk-|vuzrt-|vuz_|vz_|ghp_|gho_|xoxb-)[A-Za-z0-9_-]{8,}""")
  private val bearerRegex = Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]{6,}""")
  private val headerSecretRegex = Regex("""(?i)\b(x-goog-api-key|x-api-key|x-vuz-session-token|x-vuz-signature|x-local-secret|authorization)\b(\s*[:=]\s*)("?)[^\s",;}{]+("?)""")
  private val keyValueSecretRegex = Regex("""(?i)("|')?\b(password|passphrase|secret|apiKey|api_key|refresh_token|access_token|device_secret|session_token|local_api_secret|bot_token|pin|private_key)\b("|')?(\s*[:=]\s*)("|')?[^"',\s}{]+("|')?""")
  private val emailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
  private val userIdJsonRegex = Regex("""(?i)("|')?(userId|uid|user_id)("|')?(\s*[:=]\s*)("|')?[A-Za-z0-9_-]{8,}("|')?""")

  fun redact(raw: String?): String {
    if (raw.isNullOrEmpty()) return ""
    var out = raw
    out = jwtRegex.replace(out, "[REDACTED_JWT]")
    out = googleKeyRegex.replace(out, "[REDACTED_API_KEY]")
    out = telegramTokenRegex.replace(out, "[REDACTED_BOT_TOKEN]")
    out = prefixedTokenRegex.replace(out, "[REDACTED_TOKEN]")
    out = bearerRegex.replace(out, "Bearer [REDACTED]")
    out = headerSecretRegex.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}[REDACTED]" }
    out = keyValueSecretRegex.replace(out) { m -> "${m.groupValues[2]}${m.groupValues[4]}[REDACTED]" }
    out = emailRegex.replace(out, "[REDACTED_EMAIL]")
    out = userIdJsonRegex.replace(out) { m -> "${m.groupValues[2]}${m.groupValues[4]}[REDACTED_UID]" }
    return out
  }

  private fun safeThrowNote(t: Throwable?): String {
    if (t == null) return ""
    val cls = t.javaClass.simpleName
    val msg = redact(t.message).take(180)
    return if (msg.isBlank()) cls else "$cls: $msg"
  }

  fun d(tag: String, message: String, isDebug: Boolean = BuildConfig.DEBUG) {
    if (!isDebug) return
    Log.d(tag, redact(message))
  }

  fun i(tag: String, message: String, isDebug: Boolean = BuildConfig.DEBUG) {
    if (!isDebug) return
    Log.i(tag, redact(message))
  }

  fun w(tag: String, message: String, throwable: Throwable? = null, isDebug: Boolean = BuildConfig.DEBUG) {
    val cleanMsg = redact(message)
    if (throwable != null && isDebug) {
      Log.w(tag, "$cleanMsg (${safeThrowNote(throwable)})")
    } else if (throwable != null) {
      Log.w(tag, "$cleanMsg [${throwable.javaClass.simpleName}]")
    } else {
      Log.w(tag, cleanMsg)
    }
  }

  fun e(tag: String, message: String, throwable: Throwable? = null, isDebug: Boolean = BuildConfig.DEBUG) {
    val cleanMsg = redact(message)
    if (throwable != null && isDebug) {
      Log.e(tag, "$cleanMsg (${safeThrowNote(throwable)})")
    } else if (throwable != null) {
      Log.e(tag, "$cleanMsg [${throwable.javaClass.simpleName}]")
    } else {
      Log.e(tag, cleanMsg)
    }
  }
}
