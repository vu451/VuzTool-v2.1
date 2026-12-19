package com.example.tools

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
import java.security.cert.X509Certificate
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

enum class UltraLoadPattern(val labelVi: String, val labelEn: String) {
  CONSTANT("Ổn định (Constant)", "Constant"),
  RAMP_UP("Tăng dần (Ramp-Up)", "Ramp-Up"),
  STEP("Bậc thang (Step)", "Step"),
  SPIKE("Đột biến (Spike)", "Spike"),
  WAVE("Hình sin (Wave)", "Wave"),
  BURST("Xung nhịp (Burst)", "Burst"),
}

enum class UltraHttpMethod {
  GET, POST, PUT, PATCH, DELETE, HEAD, OPTIONS
}

enum class UltraCircuitState {
  CLOSED, OPEN, HALF_OPEN
}

enum class UltraTestPhase(val labelVi: String, val labelEn: String) {
  IDLE("Sẵn sàng", "Ready"),
  PREFLIGHT("Kiểm tra DNS/SSL", "Pre-Flight"),
  WARMUP("Làm nóng (Warmup)", "Warmup"),
  RUNNING("Đang chạy", "Running"),
  COOLDOWN("Hạ nhiệt (Cooldown)", "Cooldown"),
  DONE("Hoàn tất", "Completed"),
  STOPPED("Đã dừng", "Stopped"),
}

data class UltraLoadConfig(
  val targetUrl: String,
  val authorizedHostAllowlist: List<String>,
  val ownerAuthorizationConfirmed: Boolean,
  val method: UltraHttpMethod = UltraHttpMethod.GET,
  val pattern: UltraLoadPattern = UltraLoadPattern.CONSTANT,
  val workers: Int = 4,
  val durationSeconds: Int = 10,
  val timeoutSeconds: Int = 10,
  val rateLimitRps: Double = 0.0,
  val rampSeconds: Int = 5,
  val spikeNormalWorkers: Int = 2,
  val spikePeakWorkers: Int = 12,
  val spikeAtSecond: Int = 3,
  val spikeDurationSeconds: Int = 4,
  val waveMinWorkers: Int = 2,
  val waveMaxWorkers: Int = 10,
  val wavePeriodSeconds: Int = 8,
  val burstSizeWorkers: Int = 12,
  val burstIntervalSeconds: Int = 5,
  val burstDurationSeconds: Int = 2,
  val retries: Int = 1,
  val warmupSeconds: Int = 0,
  val cooldownSeconds: Int = 0,
  val autoThrottle: Boolean = true,
  val throttleErrorThreshold: Double = 0.35,
  val circuitBreakerEnabled: Boolean = true,
  val circuitFailureThreshold: Int = 5,
  val followRedirects: Boolean = true,
  val headers: Map<String, String> = emptyMap(),
  val jsonBody: String = "",
  val formBody: Map<String, String> = emptyMap(),
  val rawBody: String = "",
  val contentType: String = "application/json",
) {
  companion object {
    const val MAX_WORKERS = 32
    const val MAX_DURATION_SEC = 60
  }
}

data class PreflightDiagnosticsReport(
  val ok: Boolean,
  val targetUrl: String,
  val host: String,
  val resolvedIps: List<String> = emptyList(),
  val dnsTimeMs: Long = 0L,
  val dnsError: String = "",
  val sslChecked: Boolean = false,
  val sslValid: Boolean = false,
  val tlsProtocol: String = "",
  val tlsIssuer: String = "",
  val tlsDaysRemaining: Long? = null,
  val sslError: String = "",
  val httpStatusCode: Int = 0,
  val ttfbMs: Long = 0L,
  val serverHeader: String = "",
  val hasRateLimitHeaders: Boolean = false,
  val httpError: String = "",
)

data class HistogramBin(
  val label: String,
  val count: Int,
)

data class LoadTestUltraSnapshot(
  val phase: UltraTestPhase = UltraTestPhase.IDLE,
  val targetUrl: String = "",
  val pattern: UltraLoadPattern = UltraLoadPattern.CONSTANT,
  val method: UltraHttpMethod = UltraHttpMethod.GET,
  val totalRequests: Int = 0,
  val successRequests: Int = 0,
  val failedRequests: Int = 0,
  val errorRatePct: Double = 0.0,
  val elapsedSeconds: Double = 0.0,
  val durationSeconds: Double = 0.0,
  val overallRps: Double = 0.0,
  val rollingRps: Double = 0.0,
  val peakRps: Double = 0.0,
  val rpsHistory: List<Double> = emptyList(),
  val activeWorkers: Int = 0,
  val targetWorkers: Int = 0,
  val totalBytes: Long = 0L,
  val minLatencyMs: Long = 0L,
  val avgLatencyMs: Double = 0.0,
  val medianLatencyMs: Long = 0L,
  val p90LatencyMs: Long = 0L,
  val p95LatencyMs: Long = 0L,
  val p99LatencyMs: Long = 0L,
  val maxLatencyMs: Long = 0L,
  val histogram: List<HistogramBin> = emptyList(),
  val statusCodes: Map<Int, Int> = emptyMap(),
  val topErrors: Map<String, Int> = emptyMap(),
  val circuitState: UltraCircuitState = UltraCircuitState.CLOSED,
  val isThrottled: Boolean = false,
  val stopReason: String = "",
  val validationError: String? = null,
  val logs: List<String> = emptyList(),
)

/**
 * Pure Kotlin + OkHttp native engine porting LoadTest Ultra v4 features:
 * - Pre-flight DNS, TLS certificate & HTTP HEAD diagnostics
 * - 6 dynamic load patterns (Constant, Ramp-Up, Step, Spike, Wave, Burst)
 * - Token-bucket RPS rate limiter, retry with backoff + jitter, auto-throttle & circuit breaker
 * - Latency percentiles (min/avg/med/p90/p95/p99/max) & 12-bin histogram
 * - JSON / CSV / HTML reports + VuzBot summary formatting
 */
class LoadTestUltraEngine(
  private val clientProvider: (UltraLoadConfig) -> OkHttpClient = { cfg -> defaultClient(cfg) },
) {
  private val _snapshot = MutableStateFlow(LoadTestUltraSnapshot())
  val snapshot: StateFlow<LoadTestUltraSnapshot> = _snapshot.asStateFlow()

  fun clearValidationError() {
    if (_snapshot.value.validationError != null) {
      _snapshot.value = LoadTestUltraSnapshot()
    }
  }

  companion object {
    fun normalizeUrl(raw: String): String {
      val trimmed = raw.trim()
      if (trimmed.isBlank()) return ""
      if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        return trimmed
      }
      val low = trimmed.lowercase()
      val isLoopback = low == "localhost" || low.startsWith("localhost:") || low.startsWith("localhost/") ||
        low == "127.0.0.1" || low.startsWith("127.0.0.1:") || low.startsWith("127.0.0.1/") ||
        low == "::1" || low.startsWith("[::1]")
      return if (isLoopback) "http://$trimmed" else "https://$trimmed"
    }

    fun extractHost(raw: String): String {
      val norm = normalizeUrl(raw)
      if (norm.isBlank()) return ""
      return runCatching { URI(norm).host?.lowercase()?.trim().orEmpty() }.getOrDefault("")
    }

    fun defaultClient(cfg: UltraLoadConfig): OkHttpClient {
      val timeout = cfg.timeoutSeconds.coerceIn(2, 45).toLong()
      return OkHttpClient.Builder()
        .connectTimeout(timeout, TimeUnit.SECONDS)
        .readTimeout(timeout, TimeUnit.SECONDS)
        .writeTimeout(timeout, TimeUnit.SECONDS)
        .followRedirects(cfg.followRedirects)
        .build()
    }

    fun validateConfig(config: UltraLoadConfig): Pair<Boolean, String?> {
      if (!config.ownerAuthorizationConfirmed) {
        return false to "Cần xác nhận quyền sở hữu / ủy quyền kiểm thử trước khi chạy."
      }
      val rawUrl = normalizeUrl(config.targetUrl)
      if (rawUrl.isBlank()) return false to "URL mục tiêu không được để trống."
      val uri = runCatching { URI(rawUrl) }.getOrNull()
        ?: return false to "URL mục tiêu không hợp lệ."
      val scheme = uri.scheme?.lowercase().orEmpty()
      val host = uri.host?.lowercase()?.trim().orEmpty()
      if (host.isBlank()) return false to "Thiếu tên miền trong URL."

      val allowlist = config.authorizedHostAllowlist.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
      if (host !in allowlist) {
        return false to "Tên miền '$host' chưa có trong Authorized Host Allowlist."
      }
      val isLoopback = host == "127.0.0.1" || host == "localhost"
      if (isLoopback) {
        return if (scheme in setOf("http", "https")) true to null else false to "Loopback chỉ hỗ trợ http/https."
      }
      if (scheme != "https") {
        return false to "Mục tiêu ngoài localhost bắt buộc dùng HTTPS."
      }
      val (pubOk, pubErr) = WebWatchManager.validatePublicWebUrl(rawUrl, allowLoopbackForTest = false)
      return if (pubOk) true to null else false to (pubErr ?: "URL bị chặn bởi kiểm tra bảo vệ SSRF.")
    }

    fun computeTargetWorkers(config: UltraLoadConfig, elapsedSec: Double): Int {
      val maxW = config.workers.coerceIn(1, UltraLoadConfig.MAX_WORKERS)
      return when (config.pattern) {
        UltraLoadPattern.CONSTANT -> maxW
        UltraLoadPattern.RAMP_UP -> {
          val ramp = config.rampSeconds.coerceAtLeast(1).toDouble()
          if (elapsedSec >= ramp) maxW else max(1, (maxW * (elapsedSec / ramp)).toInt())
        }
        UltraLoadPattern.STEP -> {
          val dur = config.durationSeconds.coerceIn(1, UltraLoadConfig.MAX_DURATION_SEC).toDouble()
          val progress = (elapsedSec / dur).coerceIn(0.0, 1.0)
          val step = (progress * 4).toInt().coerceIn(0, 3) + 1
          max(1, (maxW * step) / 4)
        }
        UltraLoadPattern.SPIKE -> {
          val start = config.spikeAtSecond.toDouble()
          val end = start + config.spikeDurationSeconds.coerceAtLeast(1)
          if (elapsedSec in start..end) config.spikePeakWorkers.coerceIn(1, UltraLoadConfig.MAX_WORKERS)
          else config.spikeNormalWorkers.coerceIn(1, UltraLoadConfig.MAX_WORKERS)
        }
        UltraLoadPattern.WAVE -> {
          val period = config.wavePeriodSeconds.coerceAtLeast(2).toDouble()
          val phase = (elapsedSec % period) / period
          val s = 0.5 + 0.5 * sin(2.0 * PI * phase)
          val minW = config.waveMinWorkers.coerceIn(1, UltraLoadConfig.MAX_WORKERS)
          val maxWave = config.waveMaxWorkers.coerceIn(minW, UltraLoadConfig.MAX_WORKERS)
          max(1, (minW + (maxWave - minW) * s).toInt())
        }
        UltraLoadPattern.BURST -> {
          val interval = config.burstIntervalSeconds.coerceAtLeast(2).toDouble()
          val pos = elapsedSec % interval
          if (pos < config.burstDurationSeconds.coerceAtLeast(1)) {
            config.burstSizeWorkers.coerceIn(1, UltraLoadConfig.MAX_WORKERS)
          } else {
            max(1, maxW / 4)
          }
        }
      }
    }

    fun buildHistogram(latenciesMs: List<Long>): List<HistogramBin> {
      val bounds = listOf(10L, 25L, 50L, 100L, 200L, 350L, 500L, 800L, 1200L, 2000L, 5000L)
      val counts = IntArray(bounds.size + 1)
      for (lat in latenciesMs) {
        val idx = bounds.indexOfFirst { lat <= it }
        if (idx >= 0) counts[idx]++ else counts[bounds.size]++
      }
      val labels = listOf("<10", "25", "50", "100", "200", "350", "500", "800", "1.2s", "2s", "5s", ">5s")
      return labels.mapIndexed { i, lbl -> HistogramBin(lbl, counts[i]) }
    }

    fun exportJsonReport(snap: LoadTestUltraSnapshot): String {
      val codesObj = JSONObject()
      snap.statusCodes.forEach { (k, v) -> codesObj.put(k.toString(), v) }
      val errObj = JSONObject()
      snap.topErrors.forEach { (k, v) -> errObj.put(k, v) }
      return JSONObject()
        .put("tool", "LoadTest Ultra Native")
        .put("version", "4.0.0")
        .put("target_url", snap.targetUrl)
        .put("pattern", snap.pattern.name)
        .put("method", snap.method.name)
        .put("phase", snap.phase.name)
        .put("total_requests", snap.totalRequests)
        .put("success_requests", snap.successRequests)
        .put("failed_requests", snap.failedRequests)
        .put("error_rate_pct", "%.2f".format(snap.errorRatePct).toDoubleOrNull() ?: snap.errorRatePct)
        .put("elapsed_seconds", snap.elapsedSeconds)
        .put("overall_rps", snap.overallRps)
        .put("peak_rps", snap.peakRps)
        .put("total_bytes", snap.totalBytes)
        .put(
          "latency_ms",
          JSONObject()
            .put("min", snap.minLatencyMs)
            .put("avg", snap.avgLatencyMs)
            .put("median", snap.medianLatencyMs)
            .put("p90", snap.p90LatencyMs)
            .put("p95", snap.p95LatencyMs)
            .put("p99", snap.p99LatencyMs)
            .put("max", snap.maxLatencyMs),
        )
        .put("status_codes", codesObj)
        .put("top_errors", errObj)
        .put("rps_history", JSONArray(snap.rpsHistory))
        .put("stop_reason", snap.stopReason)
        .toString(2)
    }

    fun exportCsvReport(snap: LoadTestUltraSnapshot): String = buildString {
      appendLine("metric,value")
      appendLine("target_url,\"${snap.targetUrl.replace("\"", "\"\"")}\"")
      appendLine("pattern,${snap.pattern.name}")
      appendLine("method,${snap.method.name}")
      appendLine("total_requests,${snap.totalRequests}")
      appendLine("success_requests,${snap.successRequests}")
      appendLine("failed_requests,${snap.failedRequests}")
      appendLine("error_rate_pct,${"%.2f".format(snap.errorRatePct)}")
      appendLine("overall_rps,${"%.2f".format(snap.overallRps)}")
      appendLine("peak_rps,${"%.2f".format(snap.peakRps)}")
      appendLine("min_ms,${snap.minLatencyMs}")
      appendLine("avg_ms,${"%.2f".format(snap.avgLatencyMs)}")
      appendLine("median_ms,${snap.medianLatencyMs}")
      appendLine("p90_ms,${snap.p90LatencyMs}")
      appendLine("p95_ms,${snap.p95LatencyMs}")
      appendLine("p99_ms,${snap.p99LatencyMs}")
      appendLine("max_ms,${snap.maxLatencyMs}")
    }

    fun exportHtmlReport(snap: LoadTestUltraSnapshot): String {
      val safeUrl = snap.targetUrl.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
      return """
        <!doctype html>
        <html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>LoadTest Ultra Report</title>
        <style>body{background:#0b101b;color:#e6edf7;font-family:system-ui,sans-serif;padding:20px}
        .card{background:#121927;border:1px solid #24324c;border-radius:12px;padding:16px;margin-bottom:12px}
        .kpi{display:inline-block;margin-right:20px} .val{font-size:22px;font-weight:700;color:#22d3ee}</style></head>
        <body><h2>LoadTest Ultra v4 Report</h2><div class="card"><b>Target:</b> $safeUrl<br><b>Pattern:</b> ${snap.pattern.name} (${snap.method.name})</div>
        <div class="card"><div class="kpi"><div class="val">${snap.totalRequests}</div>Total</div>
        <div class="kpi"><div class="val">${"%.1f".format(snap.overallRps)}</div>RPS</div>
        <div class="kpi"><div class="val">${"%.1f".format(snap.avgLatencyMs)}ms</div>Avg</div>
        <div class="kpi"><div class="val">${snap.p95LatencyMs}ms</div>P95</div>
        <div class="kpi"><div class="val">${"%.1f".format(snap.errorRatePct)}%</div>Errors</div></div></body></html>
      """.trimIndent()
    }

    fun formatVuzBotSummary(snap: LoadTestUltraSnapshot): String {
      return "[LoadTest Ultra] ${snap.targetUrl} (${snap.pattern.name})\n" +
        "Req=${snap.totalRequests} OK=${snap.successRequests} Fail=${snap.failedRequests} (${"%.1f".format(snap.errorRatePct)}%)\n" +
        "RPS=${"%.1f".format(snap.overallRps)} (Peak ${"%.1f".format(snap.peakRps)}) | Avg=${"%.0f".format(snap.avgLatencyMs)}ms P95=${snap.p95LatencyMs}ms"
    }

    fun evaluateMonitorState(
      ok: Boolean,
      latencyMs: Long,
      consecutiveFails: Int,
      latencyWarnMs: Long,
    ): String = when {
      consecutiveFails >= 3 -> "DOWN"
      !ok || (latencyWarnMs > 0L && latencyMs >= latencyWarnMs) -> "LAGGING"
      else -> "OK"
    }

    fun formatMonitorAlert(url: String, newState: String, latencyMs: Long, statusCode: Int, consecutiveFails: Int): String =
      when (newState) {
        "DOWN" -> "🔴 $url KHÔNG PHẢN HỒI ($consecutiveFails lần liên tiếp, HTTP $statusCode)."
        "LAGGING" -> "🟠 $url đang chậm/lỗi — ${latencyMs}ms (HTTP $statusCode)."
        else -> "✅ $url đã ổn định trở lại (${latencyMs}ms, HTTP $statusCode)."
      }
  }

  data class MonitorBeat(
    val timestampMs: Long,
    val ok: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val error: String = "",
  )

  suspend fun runMonitorOnce(targetUrl: String, timeoutSec: Int = 10): MonitorBeat = withContext(Dispatchers.IO) {
    val clean = normalizeUrl(targetUrl)
    val (pubOk, pubErr) = runCatching {
      val uri = URI(clean)
      val host = uri.host?.lowercase().orEmpty()
      if (host == "127.0.0.1" || host == "localhost") {
        (uri.scheme?.lowercase() in setOf("http", "https")) to null
      } else {
        WebWatchManager.validatePublicWebUrl(clean, allowLoopbackForTest = false)
      }
    }.getOrElse { false to "URL không hợp lệ" }
    if (!pubOk) {
      return@withContext MonitorBeat(System.currentTimeMillis(), ok = false, statusCode = 0, latencyMs = 0L, error = pubErr ?: "Blocked URL")
    }

    val client = OkHttpClient.Builder()
      .connectTimeout(timeoutSec.coerceIn(2, 30).toLong(), TimeUnit.SECONDS)
      .readTimeout(timeoutSec.coerceIn(2, 30).toLong(), TimeUnit.SECONDS)
      .followRedirects(true)
      .build()
    val t0 = System.nanoTime()
    runCatching {
      val req = Request.Builder()
        .url(clean)
        .header("User-Agent", "LoadTestUltra-Monitor/4.0 VuzTool/${BuildConfig.VERSION_NAME}")
        .get()
        .build()
      client.newCall(req).execute().use { resp ->
        val dt = max(1L, (System.nanoTime() - t0) / 1_000_000L)
        MonitorBeat(System.currentTimeMillis(), ok = resp.code < 500, statusCode = resp.code, latencyMs = dt)
      }
    }.getOrElse { ex ->
      val dt = max(1L, (System.nanoTime() - t0) / 1_000_000L)
      MonitorBeat(System.currentTimeMillis(), ok = false, statusCode = 0, latencyMs = dt, error = ex.message?.take(80) ?: "Network error")
    }
  }

  suspend fun runPreflightChecks(config: UltraLoadConfig): PreflightDiagnosticsReport = withContext(Dispatchers.IO) {
    val rawUrl = normalizeUrl(config.targetUrl)
    val uri = runCatching { URI(rawUrl) }.getOrNull()
      ?: return@withContext PreflightDiagnosticsReport(false, rawUrl, "", dnsError = "Invalid URL")
    val host = uri.host.orEmpty().trim()
    if (host.isBlank()) {
      return@withContext PreflightDiagnosticsReport(false, rawUrl, "", dnsError = "Missing host")
    }

    val tDns = System.nanoTime()
    var ips = emptyList<String>()
    var dnsErr = ""
    runCatching {
      ips = InetAddress.getAllByName(host).mapNotNull { it.hostAddress }.distinct()
    }.onFailure { dnsErr = it.message ?: "DNS error" }
    val dnsMs = max(1L, (System.nanoTime() - tDns) / 1_000_000L)

    var sslChecked = false
    var sslValid = false
    var tlsProto = ""
    var tlsIssuer = ""
    var tlsDays: Long? = null
    var sslErr = ""
    if (uri.scheme?.equals("https", ignoreCase = true) == true) {
      sslChecked = true
      val port = if (uri.port > 0) uri.port else 443
      runCatching {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        (factory.createSocket(host, port) as SSLSocket).use { sock ->
          sock.soTimeout = 5000
          sock.startHandshake()
          val sess = sock.session
          tlsProto = sess.protocol.orEmpty()
          val cert = sess.peerCertificates.firstOrNull() as? X509Certificate
          if (cert != null) {
            tlsIssuer = cert.issuerX500Principal.name.substringAfter("O=").substringBefore(",").trim()
            tlsDays = ((cert.notAfter.time - System.currentTimeMillis()) / 86_400_000L)
          }
          sslValid = true
        }
      }.onFailure { sslErr = it.message ?: "SSL handshake failed" }
    }

    var httpCode = 0
    var ttfbMs = 0L
    var serverHdr = ""
    var rateLimitHdrs = false
    var httpErr = ""
    val headClient = clientProvider(config)
    val tHttp = System.nanoTime()
    runCatching {
      val req = Request.Builder()
        .url(rawUrl)
        .header("User-Agent", "VzToolLoadTestUltra/${BuildConfig.VERSION_NAME}")
        .head()
        .build()
      headClient.newCall(req).execute().use { resp ->
        httpCode = resp.code
        ttfbMs = max(1L, (System.nanoTime() - tHttp) / 1_000_000L)
        serverHdr = resp.header("Server").orEmpty()
        rateLimitHdrs = resp.headers.names().any { it.contains("ratelimit", ignoreCase = true) }
      }
    }.onFailure { httpErr = it.message ?: "HEAD failed" }

    // Fallback to lightweight GET if host rejects HEAD (common on Google Apps Script / APIs)
    if (httpCode == 0 || httpCode == 403 || httpCode == 405 || httpCode == 501) {
      val tGet = System.nanoTime()
      runCatching {
        val getReq = Request.Builder()
          .url(rawUrl)
          .header("User-Agent", "VzToolLoadTestUltra/${BuildConfig.VERSION_NAME}")
          .get()
          .build()
        headClient.newCall(getReq).execute().use { resp ->
          httpCode = resp.code
          ttfbMs = max(1L, (System.nanoTime() - tGet) / 1_000_000L)
          serverHdr = resp.header("Server").orEmpty().ifBlank { serverHdr }
          rateLimitHdrs = rateLimitHdrs || resp.headers.names().any { it.contains("ratelimit", ignoreCase = true) }
          httpErr = ""
        }
      }.onFailure { ex ->
        if (httpCode == 0) httpErr = ex.message ?: "GET probe failed"
      }
    }

    PreflightDiagnosticsReport(
      ok = dnsErr.isBlank() && (!sslChecked || sslValid) && httpCode > 0,
      targetUrl = rawUrl,
      host = host,
      resolvedIps = ips,
      dnsTimeMs = dnsMs,
      dnsError = dnsErr,
      sslChecked = sslChecked,
      sslValid = sslValid,
      tlsProtocol = tlsProto,
      tlsIssuer = tlsIssuer,
      tlsDaysRemaining = tlsDays,
      sslError = sslErr,
      httpStatusCode = httpCode,
      ttfbMs = ttfbMs,
      serverHeader = serverHdr,
      hasRateLimitHeaders = rateLimitHdrs,
      httpError = httpErr,
    )
  }

  suspend fun run(
    rawConfig: UltraLoadConfig,
    stopSignal: AtomicBoolean = AtomicBoolean(false),
    skipPreflight: Boolean = false,
  ): LoadTestUltraSnapshot = withContext(Dispatchers.IO) {
    val normalizedTarget = normalizeUrl(rawConfig.targetUrl)
    val config = rawConfig.copy(targetUrl = normalizedTarget)
    val (valid, errMsg) = validateConfig(config)
    if (!valid) {
      val rejected = LoadTestUltraSnapshot(
        phase = UltraTestPhase.STOPPED,
        targetUrl = config.targetUrl.trim(),
        pattern = config.pattern,
        method = config.method,
        stopReason = "VALIDATION_REJECTED",
        validationError = errMsg,
        logs = listOf("[BLOCKED] $errMsg"),
      )
      _snapshot.value = rejected
      return@withContext rejected
    }

    val logs = Collections.synchronizedList(mutableListOf<String>())
    fun pushLog(line: String) {
      logs.add(line)
      while (logs.size > 40) logs.removeAt(0)
    }

    val durationSec = config.durationSeconds.coerceIn(1, UltraLoadConfig.MAX_DURATION_SEC)
    val maxWorkers = config.workers.coerceIn(1, UltraLoadConfig.MAX_WORKERS)
    val client = clientProvider(config)

    if (!skipPreflight) {
      _snapshot.value = LoadTestUltraSnapshot(
        phase = UltraTestPhase.PREFLIGHT,
        targetUrl = config.targetUrl.trim(),
        pattern = config.pattern,
        method = config.method,
        durationSeconds = durationSec.toDouble(),
        logs = listOf("Checking DNS, TLS & HEAD ${config.targetUrl.trim()}..."),
      )
      val pf = runPreflightChecks(config)
      pushLog("DNS ${pf.dnsTimeMs}ms IPs=${pf.resolvedIps.joinToString(",")}")
      if (pf.sslChecked) {
        pushLog("TLS ${pf.tlsProtocol.ifBlank { pf.sslError }} (${pf.tlsDaysRemaining ?: "?"}d)")
      }
      pushLog("HEAD HTTP ${pf.httpStatusCode} (${pf.ttfbMs}ms)")
    }

    val startMs = System.currentTimeMillis()
    val deadlineMs = startMs + durationSec * 1000L

    val totalCount = AtomicInteger(0)
    val successCount = AtomicInteger(0)
    val failCount = AtomicInteger(0)
    val bytesTotal = AtomicLong(0L)
    val latencySumMs = AtomicLong(0L)
    val latencies = Collections.synchronizedList(mutableListOf<Long>())
    val statusCodes = ConcurrentHashMap<Int, AtomicInteger>()
    val errorCounts = ConcurrentHashMap<String, AtomicInteger>()
    val rpsBuckets = ConcurrentHashMap<Int, AtomicInteger>()
    val rpsHistory = Collections.synchronizedList(mutableListOf<Double>())
    var peakRps = 0.0

    val activeWorkersCount = AtomicInteger(0)
    val targetWorkersRef = AtomicInteger(1)
    val throttledFlag = AtomicBoolean(false)
    val cbStateRef = AtomicInteger(UltraCircuitState.CLOSED.ordinal)
    val consecutiveFailures = AtomicInteger(0)
    val cbOpenUntilMs = AtomicLong(0L)

    // Token bucket pacing
    val nextTokenAtNs = AtomicLong(System.nanoTime())
    fun acquireRateSlot() {
      val rps = config.rateLimitRps
      if (rps <= 0.0) return
      val stepNs = (1_000_000_000.0 / rps).toLong().coerceAtLeast(1_000L)
      while (!stopSignal.get()) {
        val now = System.nanoTime()
        val prev = nextTokenAtNs.get()
        val slot = max(now, prev + stepNs)
        if (nextTokenAtNs.compareAndSet(prev, slot)) {
          val waitMs = (slot - now) / 1_000_000L
          if (waitMs > 0) Thread.sleep(min(waitMs, 500L))
          return
        }
      }
    }

    fun buildOkHttpRequest(): Request {
      val builder = Request.Builder().url(config.targetUrl.trim())
      builder.header("User-Agent", "LoadTestUltra/4.0 VuzTool/${BuildConfig.VERSION_NAME}")
      config.headers.forEach { (k, v) -> if (k.isNotBlank()) builder.header(k.trim(), v) }
      val body: RequestBody? = when (config.method) {
        UltraHttpMethod.POST, UltraHttpMethod.PUT, UltraHttpMethod.PATCH -> {
          when {
            config.jsonBody.isNotBlank() -> config.jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType())
            config.formBody.isNotEmpty() -> FormBody.Builder().apply {
              config.formBody.forEach { (k, v) -> add(k, v) }
            }.build()
            config.rawBody.isNotBlank() -> config.rawBody.toRequestBody(config.contentType.toMediaType())
            else -> ByteArray(0).toRequestBody(null)
          }
        }
        else -> null
      }
      builder.method(config.method.name, body)
      return builder.build()
    }

    fun buildSnapshot(phase: UltraTestPhase, stopReason: String = ""): LoadTestUltraSnapshot {
      val elapsedSec = max(0.05, (System.currentTimeMillis() - startMs) / 1000.0)
      val tot = totalCount.get()
      val ok = successCount.get()
      val fail = failCount.get()
      val sorted = synchronized(latencies) { latencies.sorted() }
      fun pct(p: Double): Long {
        if (sorted.isEmpty()) return 0L
        val idx = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.size - 1)
        return sorted[idx]
      }
      val curSec = elapsedSec.toInt()
      val recentSamples = (max(0, curSec - 4)..curSec).map { (rpsBuckets[it]?.get() ?: 0).toDouble() }
      val rolling = if (recentSamples.isEmpty()) 0.0 else recentSamples.average()
      val overall = tot / elapsedSec
      if (rolling > peakRps) peakRps = rolling
      if (overall > peakRps) peakRps = overall

      return LoadTestUltraSnapshot(
        phase = phase,
        targetUrl = config.targetUrl.trim(),
        pattern = config.pattern,
        method = config.method,
        totalRequests = tot,
        successRequests = ok,
        failedRequests = fail,
        errorRatePct = if (tot > 0) (fail * 100.0) / tot else 0.0,
        elapsedSeconds = elapsedSec,
        durationSeconds = durationSec.toDouble(),
        overallRps = overall,
        rollingRps = rolling,
        peakRps = peakRps,
        rpsHistory = synchronized(rpsHistory) { rpsHistory.toList() },
        activeWorkers = activeWorkersCount.get(),
        targetWorkers = targetWorkersRef.get(),
        totalBytes = bytesTotal.get(),
        minLatencyMs = sorted.firstOrNull() ?: 0L,
        avgLatencyMs = if (tot > 0) latencySumMs.get().toDouble() / tot else 0.0,
        medianLatencyMs = pct(0.50),
        p90LatencyMs = pct(0.90),
        p95LatencyMs = pct(0.95),
        p99LatencyMs = pct(0.99),
        maxLatencyMs = sorted.lastOrNull() ?: 0L,
        histogram = buildHistogram(sorted),
        statusCodes = statusCodes.entries.associate { it.key to it.value.get() },
        topErrors = errorCounts.entries.sortedByDescending { it.value.get() }.take(5).associate { it.key to it.value.get() },
        circuitState = UltraCircuitState.values()[cbStateRef.get().coerceIn(0, 2)],
        isThrottled = throttledFlag.get(),
        stopReason = stopReason,
        logs = synchronized(logs) { logs.toList() },
      )
    }

    pushLog("Started ${config.pattern.name} (${config.method.name}) workers=$maxWorkers dur=${durationSec}s")

    coroutineScope {
      // Sampler & dynamic target worker coordinator (5 FPS UI updates + 1s RPS chart ticks)
      val coordinatorJob = launch {
        var lastTickSec = -1
        while (isActive && !stopSignal.get() && System.currentTimeMillis() < deadlineMs) {
          val elapsed = (System.currentTimeMillis() - startMs) / 1000.0
          var tgt = computeTargetWorkers(config, elapsed)
          val tot = totalCount.get()
          val errRate = if (tot >= 5) failCount.get().toDouble() / tot else 0.0
          if (config.autoThrottle && errRate > config.throttleErrorThreshold) {
            tgt = max(1, (tgt * 0.5).toInt())
            throttledFlag.set(true)
          } else {
            throttledFlag.set(false)
          }
          targetWorkersRef.set(tgt)

          val secIdx = elapsed.toInt()
          if (secIdx > lastTickSec) {
            lastTickSec = secIdx
            val prevSecCount = (rpsBuckets[max(0, secIdx - 1)]?.get() ?: 0).toDouble()
            synchronized(rpsHistory) {
              rpsHistory.add(prevSecCount)
              while (rpsHistory.size > 45) rpsHistory.removeAt(0)
            }
          }
          _snapshot.value = buildSnapshot(UltraTestPhase.RUNNING)
          delay(200L)
        }
      }

      // Worker coroutines up to maxWorkers; idle ones pause smoothly when index >= targetWorkersRef
      val workerJobs = List(maxWorkers) { workerIdx ->
        launch {
          while (isActive && !stopSignal.get() && System.currentTimeMillis() < deadlineMs) {
            if (workerIdx >= targetWorkersRef.get()) {
              delay(100L)
              continue
            }
            if (config.circuitBreakerEnabled) {
              val openUntil = cbOpenUntilMs.get()
              if (openUntil > 0L) {
                val now = System.currentTimeMillis()
                if (now < openUntil) {
                  cbStateRef.set(UltraCircuitState.OPEN.ordinal)
                  delay(200L)
                  continue
                } else {
                  cbStateRef.set(UltraCircuitState.HALF_OPEN.ordinal)
                }
              }
            }
            acquireRateSlot()
            if (stopSignal.get() || System.currentTimeMillis() >= deadlineMs) break

            activeWorkersCount.incrementAndGet()
            var code = 0
            var bytes = 0L
            var errMsg = ""
            var dt = 1L
            val maxAttempts = 1 + config.retries.coerceIn(0, 3)
            try {
              for (attempt in 1..maxAttempts) {
                val t0 = System.currentTimeMillis()
                val res = runCatching {
                  client.newCall(buildOkHttpRequest()).execute().use { resp ->
                    val bLen = resp.body?.bytes()?.size?.toLong() ?: 0L
                    resp.code to bLen
                  }
                }
                dt = max(1L, System.currentTimeMillis() - t0)
                if (res.isSuccess) {
                  code = res.getOrThrow().first
                  bytes = res.getOrThrow().second
                  if (code < 500 || attempt == maxAttempts) break
                } else {
                  code = 0
                  errMsg = res.exceptionOrNull()?.message?.take(64) ?: "NetworkError"
                  if (attempt == maxAttempts) break
                }
                val backoff = (150L shl (attempt - 1)) + Random.nextLong(50L)
                delay(backoff)
              }
            } finally {
              activeWorkersCount.decrementAndGet()
            }

            val ok = code in 200..399
            totalCount.incrementAndGet()
            if (ok) {
              successCount.incrementAndGet()
              consecutiveFailures.set(0)
              if (cbStateRef.get() != UltraCircuitState.CLOSED.ordinal) {
                cbStateRef.set(UltraCircuitState.CLOSED.ordinal)
                cbOpenUntilMs.set(0L)
                pushLog("CircuitBreaker -> CLOSED")
              }
            } else {
              failCount.incrementAndGet()
              val key = if (code > 0) "HTTP $code" else errMsg.ifBlank { "Error" }
              errorCounts.computeIfAbsent(key) { AtomicInteger(0) }.incrementAndGet()
              if (config.circuitBreakerEnabled) {
                val fails = consecutiveFailures.incrementAndGet()
                if (fails >= config.circuitFailureThreshold) {
                  cbStateRef.set(UltraCircuitState.OPEN.ordinal)
                  cbOpenUntilMs.set(System.currentTimeMillis() + 3000L)
                  pushLog("CircuitBreaker OPEN ($fails failures, cooldown 3s)")
                }
              }
            }
            if (code > 0) {
              statusCodes.computeIfAbsent(code) { AtomicInteger(0) }.incrementAndGet()
            }
            val secBucket = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(0)
            rpsBuckets.computeIfAbsent(secBucket) { AtomicInteger(0) }.incrementAndGet()
            latencies.add(dt)
            latencySumMs.addAndGet(dt)
            bytesTotal.addAndGet(bytes)
          }
        }
      }

      workerJobs.forEach { it.join() }
      coordinatorJob.cancel()
    }

    val reason = if (stopSignal.get()) "USER_STOPPED" else "COMPLETED"
    val finalPhase = if (stopSignal.get()) UltraTestPhase.STOPPED else UltraTestPhase.DONE
    pushLog("Finished ($reason): ${totalCount.get()} reqs")
    val finalSnap = buildSnapshot(finalPhase, reason)
    _snapshot.value = finalSnap
    finalSnap
  }
}
