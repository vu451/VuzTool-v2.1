package com.example.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import com.example.data.model.ToolExecutionResult
import com.example.security.CryptoVault
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket
import kotlin.math.log2

class SecurityAndPrivacyExecutor(
  private val context: Context,
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build(),
) {
  fun execute(toolId: String, params: Map<String, String>): ToolExecutionResult {
    val start = System.currentTimeMillis()
    val res = runCatching {
      when (toolId) {
        "sec_password_audit" -> passwordAudit(params["password"].orEmpty())
        "sec_hash_gen" -> hashGen(params["input"].orEmpty())
        "sec_hmac_sha256" -> hmacSha256(params["message"].orEmpty(), params["secret"].orEmpty())
        "sec_jwt_audit" -> jwtAudit(params["token"].orEmpty())
        "sec_http_sec_headers" -> httpSecHeaders(params["url"].orEmpty())
        "sec_tls_cipher_audit" -> tlsCipherAudit(params["host"].orEmpty())
        "sec_checksum_verify" -> checksumVerify(params["input"].orEmpty(), params["expected"].orEmpty())
        "sec_totp_gen" -> totpGen(params["secret"].orEmpty())
        "sec_secret_scanner" -> secretScanner(params["text"].orEmpty())
        "sec_app_posture" -> appPosture()
        "priv_random_password" -> randomPassword(params["length"].orEmpty())
        "priv_aes_encrypt" -> aesEncrypt(params["text"].orEmpty(), params["passphrase"].orEmpty())
        "priv_aes_decrypt" -> aesDecrypt(params["cipher"].orEmpty(), params["passphrase"].orEmpty())
        "priv_clipboard_clear" -> clipboardClear()
        "priv_device_posture" -> devicePosture()
        "priv_device_fingerprint" -> deviceFingerprint()
        "priv_redact_pii" -> redactPii(params["text"].orEmpty())
        "priv_dns_vpn_status" -> {
          val vpn = VuzDnsVpnService.state.value
          val hud = FloatingHudService.state.value
          ToolExecutionResult(
            "priv_dns_vpn_status",
            true,
            if (vpn.running) "DNS VPN ON (${vpn.upstreamDns})" else "DNS VPN OFF",
            listOf(
              "Local DNS VPN" to if (vpn.running) "ACTIVE (${vpn.upstreamDns})" else "STOPPED",
              "DNS Queries Forwarded" to "${vpn.queriesForwarded}",
              "Floating HUD" to if (hud.running) "ACTIVE (${(hud.opacity * 100).toInt()}%)" else "STOPPED",
            ),
          )
        }
        else -> ToolExecutionResult(toolId, false, "Unknown security/privacy tool: $toolId")
      }
    }.getOrElse { e ->
      ToolExecutionResult(toolId, false, "Error: ${e.message}")
    }
    return res.copy(durationMs = System.currentTimeMillis() - start)
  }

  private fun passwordAudit(pw: String): ToolExecutionResult {
    require(pw.isNotEmpty()) { "Password is required" }
    var pool = 0
    if (pw.any { it.isLowerCase() }) pool += 26
    if (pw.any { it.isUpperCase() }) pool += 26
    if (pw.any { it.isDigit() }) pool += 10
    if (pw.any { !it.isLetterOrDigit() }) pool += 32
    val entropyBits = pw.length * log2(pool.coerceAtLeast(1).toDouble())
    val rating = when {
      entropyBits >= 80 -> "Very Strong"
      entropyBits >= 60 -> "Strong"
      entropyBits >= 40 -> "Moderate"
      else -> "Weak"
    }
    val hasSeq = listOf("1234", "abcd", "qwerty", "password", "admin").any { pw.lowercase().contains(it) }
    val rows = listOf(
      "Length" to "${pw.length} chars",
      "Charset Pool" to "$pool symbols",
      "Estimated Entropy" to "${"%.1f".format(entropyBits)} bits",
      "Rating" to rating,
      "Common Pattern Warning" to if (hasSeq) "Detected common substring!" else "None",
    )
    return ToolExecutionResult("sec_password_audit", true, "$rating (${"%.1f".format(entropyBits)} bits)", rows)
  }

  private fun hashGen(input: String): ToolExecutionResult {
    val bytes = input.toByteArray(StandardCharsets.UTF_8)
    fun digestHex(algo: String) =
      MessageDigest.getInstance(algo).digest(bytes).joinToString("") { "%02x".format(it) }
    val rows = listOf(
      "MD5 (legacy)" to digestHex("MD5"),
      "SHA-1 (legacy)" to digestHex("SHA-1"),
      "SHA-256" to digestHex("SHA-256"),
      "SHA-512" to digestHex("SHA-512"),
    )
    return ToolExecutionResult("sec_hash_gen", true, "Computed 4 cryptographic digests", rows, rows.joinToString("\n"))
  }

  private fun hmacSha256(msg: String, secret: String): ToolExecutionResult {
    require(secret.isNotEmpty()) { "Secret key is required" }
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
    val hex = mac.doFinal(msg.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
    return ToolExecutionResult(
      "sec_hmac_sha256",
      true,
      "HMAC-SHA256 generated",
      listOf("Algorithm" to "HmacSHA256", "Digest (Hex)" to hex),
      hex,
    )
  }

  private fun jwtAudit(token: String): ToolExecutionResult {
    val parts = token.trim().split(".")
    require(parts.size >= 2) { "Invalid JWT structure (expected header.payload.sig)" }
    fun b64UrlDecode(s: String) = String(Base64.decode(s, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), StandardCharsets.UTF_8)
    val header = JSONObject(b64UrlDecode(parts[0]))
    val payload = JSONObject(b64UrlDecode(parts[1]))
    val alg = header.optString("alg", "unknown")
    val exp = if (payload.has("exp")) payload.optLong("exp") else null
    val nowSec = System.currentTimeMillis() / 1000
    val expStatus = when {
      exp == null -> "No exp claim (risky for sessions)"
      exp < nowSec -> "EXPIRED (${nowSec - exp}s ago)"
      else -> "Valid (${exp - nowSec}s remaining)"
    }
    val warnings = buildList {
      if (alg.equals("none", ignoreCase = true)) add("CRITICAL: alg=none unsigned JWT!")
      if (parts.size < 3 || parts[2].isBlank()) add("WARNING: Missing signature segment")
      if (exp == null) add("WARN: Missing expiration (exp)")
    }
    val rows = listOf(
      "Header" to header.toString(),
      "Algorithm" to alg,
      "Subject" to payload.optString("sub", "-"),
      "Expiration Status" to expStatus,
      "Security Findings" to warnings.joinToString("; ").ifBlank { "No obvious structural flaws" },
    )
    return ToolExecutionResult("sec_jwt_audit", true, "JWT alg=$alg • $expStatus", rows, payload.toString(2))
  }

  private fun httpSecHeaders(rawUrl: String): ToolExecutionResult {
    val url = if (rawUrl.startsWith("http")) rawUrl.trim() else "https://${rawUrl.trim()}"
    val req = Request.Builder().url(url).get().build()
    httpClient.newCall(req).execute().use { resp ->
      val expected = listOf(
        "Strict-Transport-Security",
        "Content-Security-Policy",
        "X-Content-Type-Options",
        "X-Frame-Options",
        "Referrer-Policy",
        "Permissions-Policy",
      )
      var score = 0
      val rows = expected.map { h ->
        val value = resp.header(h)
        if (!value.isNullOrBlank()) {
          score++
          h to "PRESENT: ${value.take(70)}"
        } else {
          h to "MISSING"
        }
      }
      return ToolExecutionResult(
        "sec_http_sec_headers",
        true,
        "Security Header Score: $score / ${expected.size}",
        rows,
        rows.joinToString("\n"),
      )
    }
  }

  private fun tlsCipherAudit(rawHost: String): ToolExecutionResult {
    val host = rawHost.trim().removePrefix("https://").substringBefore("/")
    require(host.isNotBlank()) { "Host is required" }
    val sock = javax.net.ssl.SSLSocketFactory.getDefault().createSocket(host, 443) as SSLSocket
    sock.soTimeout = 5000
    sock.use { s ->
      s.startHandshake()
      val proto = s.session.protocol
      val cipher = s.session.cipherSuite
      val isModern = proto in setOf("TLSv1.3", "TLSv1.2")
      val rows = listOf(
        "Host" to "$host:443",
        "Negotiated Protocol" to proto,
        "Cipher Suite" to cipher,
        "Assessment" to if (isModern) "Modern TLS ($proto)" else "Legacy TLS ($proto) — upgrade recommended",
      )
      return ToolExecutionResult("sec_tls_cipher_audit", true, "$proto • $cipher", rows)
    }
  }

  private fun checksumVerify(input: String, expected: String): ToolExecutionResult {
    val actual = CryptoVault.sha256Hex(input)
    val exp = expected.trim().lowercase()
    val matched = if (exp.isBlank()) "N/A (no expected hash provided)" else if (actual == exp) "MATCHED" else "MISMATCH"
    val rows = listOf("SHA-256" to actual, "Verification" to matched)
    return ToolExecutionResult("sec_checksum_verify", true, "SHA-256: ${actual.take(16)}... ($matched)", rows)
  }

  private fun totpGen(rawSecret: String): ToolExecutionResult {
    val secretBytes = decodeBase32(rawSecret)
    require(secretBytes.isNotEmpty()) { "Valid Base32 secret required" }
    val step = (System.currentTimeMillis() / 1000L) / 30L
    val remaining = 30 - ((System.currentTimeMillis() / 1000L) % 30L)
    val msg = ByteBuffer.allocate(8).putLong(step).array()
    val mac = Mac.getInstance("HmacSHA1")
    mac.init(SecretKeySpec(secretBytes, "HmacSHA1"))
    val hash = mac.doFinal(msg)
    val offset = hash[hash.size - 1].toInt() and 0x0F
    val bin = ((hash[offset].toInt() and 0x7F) shl 24) or
      ((hash[offset + 1].toInt() and 0xFF) shl 16) or
      ((hash[offset + 2].toInt() and 0xFF) shl 8) or
      (hash[offset + 3].toInt() and 0xFF)
    val code = "%06d".format(bin % 1_000_000)
    return ToolExecutionResult(
      "sec_totp_gen",
      true,
      "TOTP: $code (${remaining}s left)",
      listOf("6-Digit Code" to code, "Valid For" to "${remaining}s", "Algorithm" to "RFC 6238 / HMAC-SHA1"),
    )
  }

  private fun secretScanner(text: String): ToolExecutionResult {
    val rules = listOf(
      "Google API Key" to Regex("AIza[0-9A-Za-z\\-_]{20,}"),
      "OpenAI / Generic sk-" to Regex("sk-[A-Za-z0-9]{20,}"),
      "GitHub Token" to Regex("gh[pousr]_[A-Za-z0-9]{20,}"),
      "Private Key PEM" to Regex("-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----"),
      "JWT Token" to Regex("eyJ[A-Za-z0-9_-]{8,}\\.eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]+"),
      "Generic Key Assignment" to Regex("(?i)(api_key|secret|password|token)\\s*=\\s*\\S+"),
    )
    val findings = mutableListOf<Pair<String, String>>()
    rules.forEach { (label, rx) ->
      val hits = rx.findAll(text).count()
      if (hits > 0) findings.add(label to "$hits match(es) detected")
    }
    return ToolExecutionResult(
      "sec_secret_scanner",
      true,
      if (findings.isEmpty()) "No secret patterns detected" else "${findings.size} secret pattern category(ies) flagged",
      findings.ifEmpty { listOf("Scan Status" to "Clean — 0 matches") },
    )
  }

  private fun appPosture(): ToolExecutionResult {
    val pm = context.packageManager
    val pkg = pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
    val perms = pkg.requestedPermissions?.toList().orEmpty()
    val rows = perms.map { p ->
      val granted = pm.checkPermission(p, context.packageName) == PackageManager.PERMISSION_GRANTED
      p.substringAfterLast(".") to if (granted) "GRANTED" else "NOT GRANTED"
    }
    return ToolExecutionResult("sec_app_posture", true, "${perms.size} declared permission(s)", rows)
  }

  private fun randomPassword(rawLen: String): ToolExecutionResult {
    val len = rawLen.trim().toIntOrNull()?.coerceIn(12, 64) ?: 20
    val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*-_+"
    val rng = SecureRandom()
    val pw = (1..len).map { chars[rng.nextInt(chars.length)] }.joinToString("")
    return ToolExecutionResult(
      "priv_random_password",
      true,
      "Generated $len-char CSPRNG password",
      listOf("Password" to pw, "Length" to "$len chars", "Entropy" to "${"%.1f".format(len * log2(chars.length.toDouble()))} bits"),
      pw,
    )
  }

  private fun aesEncrypt(text: String, pass: String): ToolExecutionResult {
    require(text.isNotEmpty() && pass.length >= 6) { "Text and passphrase (>= 6 chars) required" }
    val out = CryptoVault.encryptWithPassphrase(text, pass)
    return ToolExecutionResult("priv_aes_encrypt", true, "Encrypted with PBKDF2 + AES-256-GCM", listOf("Format" to "vuztool-backup-v1"), out)
  }

  private fun aesDecrypt(cipher: String, pass: String): ToolExecutionResult {
    require(cipher.isNotBlank() && pass.isNotBlank()) { "Cipher JSON and passphrase required" }
    val plain = CryptoVault.decryptWithPassphrase(cipher, pass)
      ?: error("Decryption failed (wrong passphrase or corrupted payload)")
    return ToolExecutionResult("priv_aes_decrypt", true, "Decrypted successfully", listOf("Plaintext Length" to "${plain.length}"), plain)
  }

  private fun clipboardClear(): ToolExecutionResult {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      cm.clearPrimaryClip()
    } else {
      cm.setPrimaryClip(ClipData.newPlainText("", ""))
    }
    return ToolExecutionResult("priv_clipboard_clear", true, "System clipboard sanitized", listOf("Clipboard" to "Cleared"))
  }

  private fun devicePosture(): ToolExecutionResult {
    val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    val testKeys = Build.TAGS?.contains("test-keys") == true
    val isEmulator = Build.FINGERPRINT.startsWith("generic") || Build.MODEL.contains("Emulator") || Build.MODEL.contains("sdk_gphone")
    val rows = listOf(
      "App Debuggable Flag" to isDebuggable.toString(),
      "OS Build Tags" to (Build.TAGS ?: "release-keys"),
      "Test-Keys Detected" to testKeys.toString(),
      "Emulator Environment" to isEmulator.toString(),
      "Android Security Patch" to Build.VERSION.SECURITY_PATCH,
    )
    return ToolExecutionResult("priv_device_posture", true, "Passive device posture checked", rows)
  }

  private fun deviceFingerprint(): ToolExecutionResult {
    val fp = CryptoVault.computeDeviceId(context)
    return ToolExecutionResult(
      "priv_device_fingerprint",
      true,
      "Device ID: $fp",
      listOf("Device Binding ID" to fp, "Model" to "${Build.MANUFACTURER} ${Build.MODEL}"),
      fp,
    )
  }

  private fun redactPii(text: String): ToolExecutionResult {
    var out = text
    out = out.replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "[REDACTED_EMAIL]")
    out = out.replace(Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b"), "[REDACTED_IP]")
    out = out.replace(Regex("(sk-|AIza|ghp_)[A-Za-z0-9_\\-]{10,}"), "[REDACTED_KEY]")
    out = out.replace(Regex("eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+"), "[REDACTED_JWT]")
    return ToolExecutionResult("priv_redact_pii", true, "PII & credentials redacted", listOf("Output Length" to "${out.length}"), out)
  }

  private fun decodeBase32(input: String): ByteArray {
    val clean = input.trim().uppercase().replace("=", "").replace(" ", "")
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    var buffer = 0
    var bitsLeft = 0
    val out = ArrayList<Byte>()
    for (c in clean) {
      val v = alphabet.indexOf(c)
      if (v < 0) return byteArrayOf()
      buffer = (buffer shl 5) or v
      bitsLeft += 5
      if (bitsLeft >= 8) {
        out.add(((buffer shr (bitsLeft - 8)) and 0xFF).toByte())
        bitsLeft -= 8
      }
    }
    return out.toByteArray()
  }
}
