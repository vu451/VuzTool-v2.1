package com.example.tools

import com.example.BuildConfig
import com.example.data.model.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit

data class RedirectHop(
  val url: String,
  val statusCode: Int,
  val location: String?,
)

data class SecurityHeaderFinding(
  val headerName: String,
  val status: String, // PASS, WARN, FAIL
  val severity: String, // INFO, LOW, MEDIUM, HIGH
  val detailVi: String,
  val detailEn: String,
)

data class WebSecurityReport(
  val ok: Boolean,
  val requestedUrl: String,
  val finalUrl: String,
  val finalStatusCode: Int,
  val score: Int,
  val grade: String,
  val isHttps: Boolean,
  val tlsProtocol: String,
  val cipherSuite: String,
  val certSubject: String,
  val certExpiresInDays: Long?,
  val redirectChain: List<RedirectHop>,
  val findings: List<SecurityHeaderFinding>,
  val responseHeaders: Map<String, String>,
  val mixedContentHttpUrls: Int,
  val durationMs: Long,
  val errorMessage: String? = null,
  val remediationHintsVi: List<String> = emptyList(),
  val remediationHintsEn: List<String> = emptyList(),
  val reconSummary: Map<String, String> = emptyMap(),
  val hardeningSnippet: String = WebSecurityInspector.DEFAULT_NGINX_HARDENING_SNIPPET,
) {
  fun toMarkdownReport(language: AppLanguage): String {
    val sb = StringBuilder()
    sb.appendLine("# VZ Tool Web Security & Header Audit")
    sb.appendLine("- **Target**: `$requestedUrl`")
    sb.appendLine("- **Final URL**: `$finalUrl` (HTTP $finalStatusCode)")
    sb.appendLine("- **Score**: **$score / 100** (**Grade $grade**)")
    if (isHttps) {
      sb.appendLine("- **TLS**: `${tlsProtocol.ifBlank { "unknown" }}` • `${cipherSuite.ifBlank { "unknown" }}`")
      if (certSubject.isNotBlank()) {
        sb.appendLine("- **Cert**: `$certSubject` (${certExpiresInDays?.let { "${it}d left" } ?: "n/a"})")
      }
    }
    if (redirectChain.isNotEmpty()) {
      sb.appendLine("\n## Redirect Chain (${redirectChain.size})")
      redirectChain.forEachIndexed { idx, hop ->
        sb.appendLine("${idx + 1}. `${hop.statusCode}` `${hop.url}` -> `${hop.location ?: "-"}`")
      }
    }
    sb.appendLine("\n## Findings")
    findings.forEach { f ->
      val msg = if (language == AppLanguage.VI) f.detailVi else f.detailEn
      sb.appendLine("- **[${f.status} / ${f.severity}] ${f.headerName}**: $msg")
    }
    val hints = if (language == AppLanguage.VI) remediationHintsVi else remediationHintsEn
    if (hints.isNotEmpty()) {
      sb.appendLine("\n## Remediation & Hardening")
      hints.distinct().forEachIndexed { i, h ->
        sb.appendLine("${i + 1}. $h")
      }
      sb.appendLine("\n```nginx\n$hardeningSnippet\n```")
    }
    return sb.toString().trim()
  }

  fun toJsonString(): String {
    val root = JSONObject()
      .put("ok", ok)
      .put("requested_url", requestedUrl)
      .put("final_url", finalUrl)
      .put("final_status_code", finalStatusCode)
      .put("score", score)
      .put("grade", grade)
      .put("is_https", isHttps)
      .put("tls_protocol", tlsProtocol)
      .put("cipher_suite", cipherSuite)
      .put("cert_subject", certSubject)
      .put("cert_expires_in_days", certExpiresInDays ?: JSONObject.NULL)
      .put("mixed_content_http_urls", mixedContentHttpUrls)
      .put("duration_ms", durationMs)
      .put("error_message", errorMessage ?: JSONObject.NULL)
      .put("hardening_snippet", hardeningSnippet)
    val chainArr = JSONArray()
    redirectChain.forEach { hop ->
      chainArr.put(
        JSONObject()
          .put("url", hop.url)
          .put("status_code", hop.statusCode)
          .put("location", hop.location ?: JSONObject.NULL),
      )
    }
    val findArr = JSONArray()
    findings.forEach { f ->
      findArr.put(
        JSONObject()
          .put("header", f.headerName)
          .put("status", f.status)
          .put("severity", f.severity)
          .put("detail_vi", f.detailVi)
          .put("detail_en", f.detailEn),
      )
    }
    val hintsArr = JSONArray()
    remediationHintsEn.distinct().forEach { hintsArr.put(it) }
    val reconObj = JSONObject()
    reconSummary.forEach { (k, v) -> reconObj.put(k, v) }
    root.put("redirect_chain", chainArr)
    root.put("findings", findArr)
    root.put("remediation_hints", hintsArr)
    root.put("recon_summary", reconObj)
    return root.toString(2)
  }
}

class WebSecurityInspector(
  baseClient: OkHttpClient = defaultInspectorClient(),
) {
  private val client: OkHttpClient = baseClient.newBuilder()
    .followRedirects(false)
    .followSslRedirects(false)
    .build()

  suspend fun inspect(
    rawUrl: String,
    allowLoopbackForTest: Boolean = false,
  ): WebSecurityReport = withContext(Dispatchers.IO) {
    val startedAt = System.currentTimeMillis()
    val cleanInput = rawUrl.trim()
    val (initialValid, initialErr) = WebWatchManager.validatePublicWebUrl(
      rawUrl = cleanInput,
      allowLoopbackForTest = allowLoopbackForTest,
    )
    if (!initialValid) {
      return@withContext WebSecurityReport(
        ok = false,
        requestedUrl = cleanInput,
        finalUrl = cleanInput,
        finalStatusCode = 0,
        score = 0,
        grade = "F",
        isHttps = false,
        tlsProtocol = "",
        cipherSuite = "",
        certSubject = "",
        certExpiresInDays = null,
        redirectChain = emptyList(),
        findings = listOf(
          SecurityHeaderFinding(
            headerName = "URL-Validation",
            status = "FAIL",
            severity = "HIGH",
            detailVi = initialErr ?: "URL không hợp lệ hoặc bị chặn SSRF.",
            detailEn = initialErr ?: "URL rejected by SSRF validation.",
          ),
        ),
        responseHeaders = emptyMap(),
        mixedContentHttpUrls = 0,
        durationMs = System.currentTimeMillis() - startedAt,
        errorMessage = initialErr ?: "Blocked URL",
      )
    }

    val chain = mutableListOf<RedirectHop>()
    var currentUrl = cleanInput
    val maxHops = 8

    for (hopIdx in 0..maxHops) {
      val (hopOk, hopErr) = WebWatchManager.validatePublicWebUrl(currentUrl, allowLoopbackForTest)
      if (!hopOk) {
        return@withContext WebSecurityReport(
          ok = false,
          requestedUrl = cleanInput,
          finalUrl = currentUrl,
          finalStatusCode = 0,
          score = 0,
          grade = "F",
          isHttps = currentUrl.startsWith("https://", ignoreCase = true),
          tlsProtocol = "",
          cipherSuite = "",
          certSubject = "",
          certExpiresInDays = null,
          redirectChain = chain,
          findings = listOf(
            SecurityHeaderFinding(
              headerName = "Redirect-SSRF",
              status = "FAIL",
              severity = "HIGH",
              detailVi = "Chuỗi chuyển hướng trỏ tới địa chỉ nội bộ bị chặn: $currentUrl",
              detailEn = "Redirect chain targeted forbidden internal address: $currentUrl",
            ),
          ),
          responseHeaders = emptyMap(),
          mixedContentHttpUrls = 0,
          durationMs = System.currentTimeMillis() - startedAt,
          errorMessage = hopErr ?: "Redirect blocked",
        )
      }

      val request = Request.Builder()
        .url(currentUrl)
        .header("User-Agent", "VzToolInspector/${BuildConfig.VERSION_NAME}")
        .get()
        .build()

      val stepResult = runCatching {
        client.newCall(request).execute().use { resp ->
          val status = resp.code
          val location = resp.header("Location")
          if (status in setOf(301, 302, 303, 307, 308) && !location.isNullOrBlank() && hopIdx < maxHops) {
            chain.add(RedirectHop(url = currentUrl, statusCode = status, location = location))
            val resolvedNext = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull()
              ?: return@use StepOutcome.Error("Không thể phân giải Location: $location")
            StepOutcome.Redirect(resolvedNext)
          } else {
            val headerMap = linkedMapOf<String, String>()
            for (i in 0 until resp.headers.size) {
              val name = resp.headers.name(i)
              val value = resp.headers.value(i)
              headerMap[name] = if (headerMap.containsKey(name)) "${headerMap[name]}; $value" else value
            }
            val setCookies = resp.headers.values("Set-Cookie")
            val hs = resp.handshake
            val cert = hs?.peerCertificates?.firstOrNull() as? X509Certificate
            val daysLeft = cert?.let {
              ((it.notAfter.time - System.currentTimeMillis()) / 86_400_000L)
            }
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            val bodySample = if (contentType.contains("html")) {
              resp.peekBody(256L * 1024L).string()
            } else {
              ""
            }
            StepOutcome.Final(
              finalUrl = currentUrl,
              status = status,
              headers = headerMap,
              setCookies = setCookies,
              isHttps = currentUrl.startsWith("https://", ignoreCase = true),
              tlsProtocol = hs?.tlsVersion?.javaName.orEmpty(),
              cipherSuite = hs?.cipherSuite?.javaName.orEmpty(),
              certSubject = cert?.subjectX500Principal?.name.orEmpty(),
              certExpiresInDays = daysLeft,
              htmlSample = bodySample,
            )
          }
        }
      }.getOrElse { ex ->
        StepOutcome.Error(ex.message ?: "Network error")
      }

      when (stepResult) {
        is StepOutcome.Redirect -> currentUrl = stepResult.nextUrl
        is StepOutcome.Error -> {
          return@withContext WebSecurityReport(
            ok = false,
            requestedUrl = cleanInput,
            finalUrl = currentUrl,
            finalStatusCode = 0,
            score = 0,
            grade = "F",
            isHttps = currentUrl.startsWith("https://", ignoreCase = true),
            tlsProtocol = "",
            cipherSuite = "",
            certSubject = "",
            certExpiresInDays = null,
            redirectChain = chain,
            findings = listOf(
              SecurityHeaderFinding(
                headerName = "Connectivity",
                status = "FAIL",
                severity = "HIGH",
                detailVi = stepResult.message,
                detailEn = stepResult.message,
              ),
            ),
            responseHeaders = emptyMap(),
            mixedContentHttpUrls = 0,
            durationMs = System.currentTimeMillis() - startedAt,
            errorMessage = stepResult.message,
          )
        }
        is StepOutcome.Final -> {
          return@withContext evaluateFinalResponse(
            requestedUrl = cleanInput,
            final = stepResult,
            redirectChain = chain,
            startedAtMs = startedAt,
            allowLoopbackForTest = allowLoopbackForTest,
          )
        }
      }
    }

    WebSecurityReport(
      ok = false,
      requestedUrl = cleanInput,
      finalUrl = currentUrl,
      finalStatusCode = 0,
      score = 0,
      grade = "F",
      isHttps = currentUrl.startsWith("https://", ignoreCase = true),
      tlsProtocol = "",
      cipherSuite = "",
      certSubject = "",
      certExpiresInDays = null,
      redirectChain = chain,
      findings = listOf(
        SecurityHeaderFinding(
          headerName = "Redirect-Loop",
          status = "FAIL",
          severity = "MEDIUM",
          detailVi = "Vượt quá 8 bước chuyển hướng.",
          detailEn = "Exceeded maximum 8 redirects.",
        ),
      ),
      responseHeaders = emptyMap(),
      mixedContentHttpUrls = 0,
      durationMs = System.currentTimeMillis() - startedAt,
      errorMessage = "Too many redirects",
    )
  }

  private val probeClient: OkHttpClient = client.newBuilder()
    .connectTimeout(3, TimeUnit.SECONDS)
    .readTimeout(3, TimeUnit.SECONDS)
    .callTimeout(4, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)
    .build()

  private fun probeCorsOriginReflection(url: String, allowLoopbackForTest: Boolean): Pair<Boolean, Boolean> {
    val (valid, _) = WebWatchManager.validatePublicWebUrl(url, allowLoopbackForTest)
    if (!valid) return false to false
    val untrustedOrigin = "https://untrusted-probe.example"
    return runCatching {
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", "VzToolInspector/${BuildConfig.VERSION_NAME}")
        .header("Origin", untrustedOrigin)
        .get()
        .build()
      probeClient.newCall(req).execute().use { resp ->
        val acao = resp.header("Access-Control-Allow-Origin").orEmpty().trim()
        val acac = resp.header("Access-Control-Allow-Credentials").orEmpty().trim()
        (acao == untrustedOrigin) to acac.equals("true", ignoreCase = true)
      }
    }.getOrDefault(false to false)
  }

  private fun probeOptionsAllowHeader(url: String, allowLoopbackForTest: Boolean): List<String> {
    val (valid, _) = WebWatchManager.validatePublicWebUrl(url, allowLoopbackForTest)
    if (!valid) return emptyList()
    return runCatching {
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", "VzToolInspector/${BuildConfig.VERSION_NAME}")
        .method("OPTIONS", null)
        .build()
      probeClient.newCall(req).execute().use { resp ->
        resp.header("Allow").orEmpty()
          .split(",")
          .map { it.trim().uppercase() }
          .filter { it.isNotBlank() }
      }
    }.getOrDefault(emptyList())
  }

  private fun probePassiveText(url: String, allowLoopbackForTest: Boolean): Pair<Int, String> {
    val (valid, _) = WebWatchManager.validatePublicWebUrl(url, allowLoopbackForTest)
    if (!valid) return 0 to ""
    return runCatching {
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", "VzToolInspector/${BuildConfig.VERSION_NAME}")
        .header("Accept", "text/plain,*/*")
        .get()
        .build()
      probeClient.newCall(req).execute().use { resp ->
        val body = if (resp.code == 200) resp.peekBody(24L * 1024L).string() else ""
        resp.code to body
      }
    }.getOrDefault(0 to "")
  }

  private fun evaluateFinalResponse(
    requestedUrl: String,
    final: StepOutcome.Final,
    redirectChain: List<RedirectHop>,
    startedAtMs: Long,
    allowLoopbackForTest: Boolean,
  ): WebSecurityReport {
    val findings = mutableListOf<SecurityHeaderFinding>()
    val hintsVi = mutableListOf<String>()
    val hintsEn = mutableListOf<String>()
    var score = 100
    val lowerHeaders = final.headers.entries.associate { it.key.lowercase() to it.value }

    // 1. HTTPS & HSTS
    if (!final.isHttps) {
      score -= 25
      findings.add(
        SecurityHeaderFinding(
          headerName = "Transport-TLS",
          status = "FAIL",
          severity = "HIGH",
          detailVi = "Trang cuối cùng dùng HTTP không mã hóa.",
          detailEn = "Final endpoint uses unencrypted HTTP.",
        ),
      )
    } else {
      findings.add(
        SecurityHeaderFinding(
          headerName = "Transport-TLS",
          status = "PASS",
          severity = "INFO",
          detailVi = "HTTPS hoạt động (${final.tlsProtocol.ifBlank { "TLS" }}).",
          detailEn = "HTTPS active (${final.tlsProtocol.ifBlank { "TLS" }}).",
        ),
      )
      val hsts = lowerHeaders["strict-transport-security"].orEmpty()
      if (hsts.isBlank()) {
        score -= 12
        findings.add(
          SecurityHeaderFinding(
            headerName = "Strict-Transport-Security",
            status = "FAIL",
            severity = "MEDIUM",
            detailVi = "Thiếu HSTS header.",
            detailEn = "Missing Strict-Transport-Security header.",
          ),
        )
      } else {
        val maxAge = Regex("""max-age=(\d+)""", RegexOption.IGNORE_CASE).find(hsts)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        if (maxAge < 15_552_000L) {
          score -= 5
          findings.add(
            SecurityHeaderFinding(
              headerName = "Strict-Transport-Security",
              status = "WARN",
              severity = "LOW",
              detailVi = "HSTS max-age=$maxAge (< 180 ngày khuyến nghị).",
              detailEn = "HSTS max-age=$maxAge (< 180 days recommended).",
            ),
          )
        } else {
          findings.add(
            SecurityHeaderFinding(
              headerName = "Strict-Transport-Security",
              status = "PASS",
              severity = "INFO",
              detailVi = "HSTS cấu hình tốt ($hsts).",
              detailEn = "Strong HSTS policy ($hsts).",
            ),
          )
        }
      }
      val daysLeft = final.certExpiresInDays
      if (daysLeft != null && daysLeft < 14L) {
        score -= 10
        findings.add(
          SecurityHeaderFinding(
            headerName = "X509-Certificate",
            status = "WARN",
            severity = "MEDIUM",
            detailVi = "Chứng chỉ TLS sắp hết hạn (còn $daysLeft ngày).",
            detailEn = "TLS certificate expiring soon ($daysLeft days left).",
          ),
        )
      }
    }

    // 2. Content-Security-Policy
    val csp = lowerHeaders["content-security-policy"].orEmpty()
    if (csp.isBlank()) {
      score -= 18
      findings.add(
        SecurityHeaderFinding(
          headerName = "Content-Security-Policy",
          status = "FAIL",
          severity = "HIGH",
          detailVi = "Thiếu Content-Security-Policy (tăng rủi ro XSS).",
          detailEn = "Missing Content-Security-Policy header (elevated XSS exposure).",
        ),
      )
    } else {
      val lowerCsp = csp.lowercase()
      val issues = mutableListOf<String>()
      if (lowerCsp.contains("'unsafe-inline'")) issues.add("'unsafe-inline'")
      if (lowerCsp.contains("'unsafe-eval'")) issues.add("'unsafe-eval'")
      if (Regex("""\s\*(?:\s|;|$)""").containsMatchIn(lowerCsp)) issues.add("wildcard *")
      if (issues.isNotEmpty()) {
        score -= 8
        findings.add(
          SecurityHeaderFinding(
            headerName = "Content-Security-Policy",
            status = "WARN",
            severity = "MEDIUM",
            detailVi = "CSP có chỉ thị lỏng: ${issues.joinToString(", ")}.",
            detailEn = "CSP contains permissive directives: ${issues.joinToString(", ")}.",
          ),
        )
      } else {
        findings.add(
          SecurityHeaderFinding(
            headerName = "Content-Security-Policy",
            status = "PASS",
            severity = "INFO",
            detailVi = "Có CSP không chứa unsafe-inline/unsafe-eval.",
            detailEn = "CSP present without unsafe-inline/unsafe-eval.",
          ),
        )
      }
    }

    // 3. Clickjacking protection (X-Frame-Options or CSP frame-ancestors)
    val xfo = lowerHeaders["x-frame-options"].orEmpty()
    val hasFrameAncestors = csp.lowercase().contains("frame-ancestors")
    if (xfo.isBlank() && !hasFrameAncestors) {
      score -= 10
      findings.add(
        SecurityHeaderFinding(
          headerName = "X-Frame-Options",
          status = "FAIL",
          severity = "MEDIUM",
          detailVi = "Thiếu X-Frame-Options hoặc CSP frame-ancestors (nguy cơ Clickjacking).",
          detailEn = "Missing X-Frame-Options and CSP frame-ancestors (clickjacking risk).",
        ),
      )
    } else {
      findings.add(
        SecurityHeaderFinding(
          headerName = "X-Frame-Options",
          status = "PASS",
          severity = "INFO",
          detailVi = "Đã chống nhúng iframe (${xfo.ifBlank { "CSP frame-ancestors" }}).",
          detailEn = "Framing protection enabled (${xfo.ifBlank { "CSP frame-ancestors" }}).",
        ),
      )
    }

    // 4. X-Content-Type-Options
    val xcto = lowerHeaders["x-content-type-options"].orEmpty()
    if (!xcto.equals("nosniff", ignoreCase = true)) {
      score -= 8
      findings.add(
        SecurityHeaderFinding(
          headerName = "X-Content-Type-Options",
          status = "FAIL",
          severity = "LOW",
          detailVi = "Thiếu X-Content-Type-Options: nosniff.",
          detailEn = "Missing X-Content-Type-Options: nosniff.",
        ),
      )
    } else {
      findings.add(
        SecurityHeaderFinding(
          headerName = "X-Content-Type-Options",
          status = "PASS",
          severity = "INFO",
          detailVi = "nosniff đã bật.",
          detailEn = "nosniff enabled.",
        ),
      )
    }

    // 5. Referrer-Policy & Permissions-Policy
    val refPol = lowerHeaders["referrer-policy"].orEmpty()
    if (refPol.isBlank()) {
      score -= 6
      findings.add(
        SecurityHeaderFinding(
          headerName = "Referrer-Policy",
          status = "WARN",
          severity = "LOW",
          detailVi = "Thiếu Referrer-Policy.",
          detailEn = "Missing Referrer-Policy header.",
        ),
      )
    } else {
      findings.add(
        SecurityHeaderFinding(
          headerName = "Referrer-Policy",
          status = "PASS",
          severity = "INFO",
          detailVi = "Referrer-Policy: $refPol",
          detailEn = "Referrer-Policy: $refPol",
        ),
      )
    }

    val permPol = lowerHeaders["permissions-policy"].orEmpty()
    if (permPol.isBlank()) {
      score -= 5
      findings.add(
        SecurityHeaderFinding(
          headerName = "Permissions-Policy",
          status = "WARN",
          severity = "LOW",
          detailVi = "Thiếu Permissions-Policy.",
          detailEn = "Missing Permissions-Policy header.",
        ),
      )
    } else {
      findings.add(
        SecurityHeaderFinding(
          headerName = "Permissions-Policy",
          status = "PASS",
          severity = "INFO",
          detailVi = "Permissions-Policy đã cấu hình.",
          detailEn = "Permissions-Policy configured.",
        ),
      )
    }

    // 6. CORS configuration hazard
    val acao = lowerHeaders["access-control-allow-origin"].orEmpty().trim()
    val acac = lowerHeaders["access-control-allow-credentials"].orEmpty().trim()
    if (acao == "*" && acac.equals("true", ignoreCase = true)) {
      score -= 12
      findings.add(
        SecurityHeaderFinding(
          headerName = "CORS-Policy",
          status = "FAIL",
          severity = "HIGH",
          detailVi = "CORS nguy hiểm: Allow-Origin: * kết hợp Allow-Credentials: true.",
          detailEn = "Unsafe CORS combination: Allow-Origin: * with Allow-Credentials: true.",
        ),
      )
    } else if (acao == "*") {
      findings.add(
        SecurityHeaderFinding(
          headerName = "CORS-Policy",
          status = "WARN",
          severity = "INFO",
          detailVi = "CORS mở công khai (Allow-Origin: *). Chỉ dùng cho tài nguyên công cộng.",
          detailEn = "Public wildcard CORS (Allow-Origin: *). Ensure only public data is exposed.",
        ),
      )
    }

    // 7. Cookie flags
    if (final.setCookies.isNotEmpty()) {
      val weakCookies = final.setCookies.count { cookie ->
        val lc = cookie.lowercase()
        (final.isHttps && !lc.contains("secure")) || !lc.contains("httponly") || !lc.contains("samesite")
      }
      if (weakCookies > 0) {
        score -= 8
        findings.add(
          SecurityHeaderFinding(
            headerName = "Set-Cookie",
            status = "WARN",
            severity = "MEDIUM",
            detailVi = "$weakCookies cookie thiếu cờ Secure / HttpOnly / SameSite.",
            detailEn = "$weakCookies Set-Cookie header(s) missing Secure / HttpOnly / SameSite.",
          ),
        )
      } else {
        findings.add(
          SecurityHeaderFinding(
            headerName = "Set-Cookie",
            status = "PASS",
            severity = "INFO",
            detailVi = "Tất cả ${final.setCookies.size} cookie có Secure, HttpOnly và SameSite.",
            detailEn = "All ${final.setCookies.size} cookies set Secure, HttpOnly, and SameSite.",
          ),
        )
      }
    }

    // 8. Mixed content in HTML
    val mixedCount = if (final.isHttps && final.htmlSample.isNotBlank()) {
      Regex("""(?:src|href|action)=["']http://[^"']+""", RegexOption.IGNORE_CASE).findAll(final.htmlSample).count()
    } else {
      0
    }
    if (mixedCount > 0) {
      score -= 6
      findings.add(
        SecurityHeaderFinding(
          headerName = "Mixed-Content",
          status = "WARN",
          severity = "LOW",
          detailVi = "Phát hiện $mixedCount liên kết http:// trong trang HTTPS.",
          detailEn = "Detected $mixedCount http:// subresource reference(s) inside HTTPS HTML.",
        ),
      )
      hintsVi.add("Chuyển toàn bộ tài nguyên http:// sang https:// để tránh Mixed Content.")
      hintsEn.add("Upgrade all http:// subresource links to https://.")
    }

    // 9. Server / Stack version leak
    val serverHdr = lowerHeaders["server"].orEmpty()
    val poweredHdr = lowerHeaders["x-powered-by"].orEmpty()
    val versionRegex = Regex("""\d+\.\d+""")
    val versionLeaks = listOf(serverHdr, poweredHdr).filter { it.isNotBlank() && versionRegex.containsMatchIn(it) }
    if (versionLeaks.isNotEmpty()) {
      score -= 3
      findings.add(
        SecurityHeaderFinding(
          headerName = "Server-Version-Leak",
          status = "WARN",
          severity = "LOW",
          detailVi = "Header tiết lộ phiên bản máy chủ: ${versionLeaks.joinToString(" | ").take(90)}.",
          detailEn = "Server/stack header exposes exact version: ${versionLeaks.joinToString(" | ").take(90)}.",
        ),
      )
      hintsVi.add("Ẩn số phiên bản server (server_tokens off; gỡ X-Powered-By).")
      hintsEn.add("Disable version banners (server_tokens off; strip X-Powered-By).")
    }

    // 10. Subresource Integrity (SRI) & Reverse Tabnabbing in HTML
    val extScripts = Regex("""<script\b[^>]*\bsrc\s*=\s*["']https?://[^"']+["'][^>]*>""", RegexOption.IGNORE_CASE)
      .findAll(final.htmlSample)
      .toList()
    val sriMissingCount = extScripts.count { match ->
      !Regex("""\bintegrity\s*=""", RegexOption.IGNORE_CASE).containsMatchIn(match.value)
    }
    if (sriMissingCount > 0) {
      score -= 4
      findings.add(
        SecurityHeaderFinding(
          headerName = "Subresource-Integrity",
          status = "WARN",
          severity = "LOW",
          detailVi = "$sriMissingCount thẻ <script> ngoài thiếu thuộc tính integrity= (SRI).",
          detailEn = "$sriMissingCount external <script> tag(s) omit SRI integrity= attribute.",
        ),
      )
      hintsVi.add("Thêm integrity='sha384-...' + crossorigin='anonymous' cho script CDN ngoài.")
      hintsEn.add("Add integrity='sha384-...' and crossorigin='anonymous' to third-party <script> tags.")
    }

    val blankLinks = Regex("""<a\b[^>]*\btarget\s*=\s*["']_blank["'][^>]*>""", RegexOption.IGNORE_CASE)
      .findAll(final.htmlSample)
      .toList()
    val tabnabbingCount = blankLinks.count { match ->
      !Regex("""\brel\s*=\s*["'][^"']*(?:noopener|noreferrer)""", RegexOption.IGNORE_CASE).containsMatchIn(match.value)
    }
    if (tabnabbingCount > 0) {
      score -= 3
      findings.add(
        SecurityHeaderFinding(
          headerName = "Reverse-Tabnabbing",
          status = "WARN",
          severity = "LOW",
          detailVi = "$tabnabbingCount liên kết target='_blank' thiếu rel='noopener noreferrer'.",
          detailEn = "$tabnabbingCount target='_blank' link(s) missing rel='noopener noreferrer'.",
        ),
      )
      hintsVi.add("Bổ sung rel='noopener noreferrer' vào các thẻ <a target='_blank'>.")
      hintsEn.add("Add rel='noopener noreferrer' to all target='_blank' anchors.")
    }

    // 11. Read-only CORS Origin reflection probe
    val (corsReflected, corsReflectedCreds) = probeCorsOriginReflection(final.finalUrl, allowLoopbackForTest)
    if (corsReflected) {
      score -= 12
      findings.add(
        SecurityHeaderFinding(
          headerName = "CORS-Origin-Reflection",
          status = "FAIL",
          severity = "HIGH",
          detailVi = "Server phản chiếu Origin lạ bất kỳ${if (corsReflectedCreds) " kèm Allow-Credentials: true" else ""}.",
          detailEn = "Server blindly reflects untrusted Origin header${if (corsReflectedCreds) " with Allow-Credentials: true" else ""}.",
        ),
      )
      hintsVi.add("Chỉ cho phép Origin nằm trong danh sách domain tin cậy thay vì phản chiếu Origin động.")
      hintsEn.add("Validate Origin against a strict allowlist instead of echoing arbitrary Origins.")
    }

    // 12. Read-only HTTP OPTIONS method probe
    val allowedMethods = probeOptionsAllowHeader(final.finalUrl, allowLoopbackForTest)
    val riskyMethods = allowedMethods.filter { it in setOf("TRACE", "TRACK") }
    if (riskyMethods.isNotEmpty()) {
      score -= 6
      findings.add(
        SecurityHeaderFinding(
          headerName = "HTTP-Methods-OPTIONS",
          status = "WARN",
          severity = "MEDIUM",
          detailVi = "Allow header bật phương thức rủi ro: ${riskyMethods.joinToString(", ")}.",
          detailEn = "OPTIONS Allow header exposes risky HTTP method(s): ${riskyMethods.joinToString(", ")}.",
        ),
      )
      hintsVi.add("Tắt phương thức TRACE/TRACK trên Web Server hoặc Reverse Proxy.")
      hintsEn.add("Disable TRACE/TRACK HTTP methods on your web server.")
    }

    // 13. Passive RFC 9116 security.txt & robots.txt exposure check
    val parsedUri = runCatching { URI(final.finalUrl) }.getOrNull()
    val originRoot = if (parsedUri != null && !parsedUri.scheme.isNullOrBlank() && !parsedUri.authority.isNullOrBlank()) {
      "${parsedUri.scheme}://${parsedUri.authority}"
    } else {
      ""
    }
    var securityTxtState = "unavailable"
    val sensitiveRobots = mutableListOf<String>()
    if (originRoot.isNotBlank()) {
      val (secCode, secText) = probePassiveText("$originRoot/.well-known/security.txt", allowLoopbackForTest)
      securityTxtState = when {
        secCode == 200 && secText.contains("contact:", ignoreCase = true) -> {
          findings.add(
            SecurityHeaderFinding(
              headerName = "Security-Txt",
              status = "PASS",
              severity = "INFO",
              detailVi = "Có /.well-known/security.txt hợp lệ (RFC 9116).",
              detailEn = "Valid RFC 9116 /.well-known/security.txt published.",
            ),
          )
          "present"
        }
        secCode == 200 -> {
          findings.add(
            SecurityHeaderFinding(
              headerName = "Security-Txt",
              status = "WARN",
              severity = "INFO",
              detailVi = "Có security.txt nhưng thiếu dòng Contact:.",
              detailEn = "security.txt found but lacks Contact: directive.",
            ),
          )
          "incomplete"
        }
        else -> {
          findings.add(
            SecurityHeaderFinding(
              headerName = "Security-Txt",
              status = "WARN",
              severity = "INFO",
              detailVi = "Chưa có /.well-known/security.txt (khuyến nghị RFC 9116).",
              detailEn = "No /.well-known/security.txt file published (RFC 9116).",
            ),
          )
          "missing"
        }
      }

      val (robCode, robText) = probePassiveText("$originRoot/robots.txt", allowLoopbackForTest)
      if (robCode == 200 && robText.isNotBlank()) {
        val sensitiveTokens = listOf(".env", ".git", "/admin", "/backup", "config", ".sql", "phpmyadmin")
        robText.lineSequence().forEach { line ->
          val m = Regex("""^\s*disallow:\s*(\S+)""", RegexOption.IGNORE_CASE).find(line)
          val path = m?.groupValues?.getOrNull(1).orEmpty()
          if (path.isNotBlank() && sensitiveTokens.any { path.contains(it, ignoreCase = true) }) {
            sensitiveRobots.add(path.take(60))
          }
        }
        if (sensitiveRobots.isNotEmpty()) {
          score -= 4
          findings.add(
            SecurityHeaderFinding(
              headerName = "Robots-Sensitive-Paths",
              status = "WARN",
              severity = "MEDIUM",
              detailVi = "/robots.txt liệt kê đường dẫn nhạy cảm: ${sensitiveRobots.take(4).joinToString(", ")}.",
              detailEn = "/robots.txt reveals sensitive Disallow paths: ${sensitiveRobots.take(4).joinToString(", ")}.",
            ),
          )
          hintsVi.add("Không dựa vào robots.txt để giấu /admin, .env, backup; hãy bảo vệ bằng xác thực hoặc xóa khỏi webroot.")
          hintsEn.add("Do not rely on robots.txt to hide admin/backup/config paths; restrict access on server.")
        }
      }
    }

    if (csp.isBlank()) {
      hintsVi.add("Thêm header Content-Security-Policy chặt chẽ để giảm rủi ro XSS.")
      hintsEn.add("Add a strict Content-Security-Policy header to mitigate XSS.")
    }
    if (final.isHttps && lowerHeaders["strict-transport-security"].isNullOrBlank()) {
      hintsVi.add("Bật Strict-Transport-Security (HSTS) tối thiểu 180 ngày.")
      hintsEn.add("Enable Strict-Transport-Security (HSTS) for at least 180 days.")
    }

    val boundedScore = score.coerceIn(0, 100)
    val grade = when {
      boundedScore >= 92 -> "A+"
      boundedScore >= 82 -> "A"
      boundedScore >= 70 -> "B"
      boundedScore >= 55 -> "C"
      else -> "D"
    }
    val reconSummary = linkedMapOf(
      "security_txt" to securityTxtState,
      "robots_sensitive" to sensitiveRobots.take(5).joinToString(",").ifBlank { "none" },
      "options_allow" to allowedMethods.joinToString(",").ifBlank { "n/a" },
      "cors_reflected" to corsReflected.toString(),
      "sri_missing_count" to sriMissingCount.toString(),
      "tabnabbing_count" to tabnabbingCount.toString(),
    )
    return WebSecurityReport(
      ok = true,
      requestedUrl = requestedUrl,
      finalUrl = final.finalUrl,
      finalStatusCode = final.status,
      score = boundedScore,
      grade = grade,
      isHttps = final.isHttps,
      tlsProtocol = final.tlsProtocol,
      cipherSuite = final.cipherSuite,
      certSubject = final.certSubject,
      certExpiresInDays = final.certExpiresInDays,
      redirectChain = redirectChain,
      findings = findings,
      responseHeaders = final.headers,
      mixedContentHttpUrls = mixedCount,
      durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L),
      remediationHintsVi = hintsVi.distinct(),
      remediationHintsEn = hintsEn.distinct(),
      reconSummary = reconSummary,
      hardeningSnippet = DEFAULT_NGINX_HARDENING_SNIPPET,
    )
  }

  private sealed interface StepOutcome {
    data class Redirect(val nextUrl: String) : StepOutcome
    data class Error(val message: String) : StepOutcome
    data class Final(
      val finalUrl: String,
      val status: Int,
      val headers: Map<String, String>,
      val setCookies: List<String>,
      val isHttps: Boolean,
      val tlsProtocol: String,
      val cipherSuite: String,
      val certSubject: String,
      val certExpiresInDays: Long?,
      val htmlSample: String,
    ) : StepOutcome
  }

  companion object {
    const val DEFAULT_NGINX_HARDENING_SNIPPET = """server_tokens off;
add_header Strict-Transport-Security "max-age=31536000; includeSubDomains" always;
add_header Content-Security-Policy "default-src 'self'; frame-ancestors 'none'; object-src 'none'" always;
add_header X-Frame-Options "DENY" always;
add_header X-Content-Type-Options "nosniff" always;
add_header Referrer-Policy "no-referrer" always;
add_header Permissions-Policy "camera=(), microphone=(), geolocation=()" always;"""

    fun defaultInspectorClient(): OkHttpClient = OkHttpClient.Builder()
      .connectTimeout(12, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .followRedirects(false)
      .followSslRedirects(false)
      .build()
  }
}
