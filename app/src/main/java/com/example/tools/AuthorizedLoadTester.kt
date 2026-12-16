package com.example.tools

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

data class LoadTestConfig(
  val targetUrl: String,
  val authorizedHostAllowlist: List<String>,
  val ownerAuthorizationConfirmed: Boolean,
  val concurrency: Int = 2,
  val requestsPerSecond: Int = 5,
  val durationSeconds: Int = 5,
  val autoStopErrorRate: Double = 0.50,
  val autoStopLatencyMs: Long = 5000L,
)

data class LoadTestProgress(
  val completedRequests: Int,
  val errorRequests: Int,
  val elapsedMs: Long,
  val currentRps: Double,
  val avgLatencyMs: Double,
)

data class LoadTestResult(
  val ok: Boolean,
  val targetUrl: String,
  val totalRequests: Int,
  val status2xx: Int,
  val status3xx: Int,
  val status4xx: Int,
  val status5xx: Int,
  val networkErrors: Int,
  val minLatencyMs: Long,
  val avgLatencyMs: Double,
  val p95LatencyMs: Long,
  val maxLatencyMs: Long,
  val actualRps: Double,
  val totalBytes: Long,
  val durationMs: Long,
  val stoppedEarly: Boolean,
  val stopReason: String,
  val errorMessage: String? = null,
)

class AuthorizedLoadTester(
  private val httpClient: OkHttpClient = defaultLoadClient(),
) {
  companion object {
    const val MIN_CONCURRENCY = 1
    const val MAX_CONCURRENCY = 10
    const val MIN_RPS = 1
    const val MAX_RPS = 20
    const val MIN_DURATION_SEC = 1
    const val MAX_DURATION_SEC = 30

    fun clampConcurrency(value: Int): Int = value.coerceIn(MIN_CONCURRENCY, MAX_CONCURRENCY)
    fun clampRps(value: Int): Int = value.coerceIn(MIN_RPS, MAX_RPS)
    fun clampDurationSec(value: Int): Int = value.coerceIn(MIN_DURATION_SEC, MAX_DURATION_SEC)

    fun defaultLoadClient(): OkHttpClient = OkHttpClient.Builder()
      .connectTimeout(8, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .followRedirects(false)
      .build()

    fun validateConfig(config: LoadTestConfig): Pair<Boolean, String?> {
      if (!config.ownerAuthorizationConfirmed) {
        return false to "Cần xác nhận quyền sở hữu / ủy quyền kiểm thử (owner confirmation)."
      }
      val rawUrl = config.targetUrl.trim()
      val uri = runCatching { URI(rawUrl) }.getOrNull()
        ?: return false to "URL mục tiêu không hợp lệ."
      val scheme = uri.scheme?.lowercase().orEmpty()
      val host = uri.host?.lowercase()?.trim().orEmpty()
      if (host.isBlank()) {
        return false to "Thiếu tên miền trong URL."
      }
      val normalizedAllowlist = config.authorizedHostAllowlist
        .map { it.trim().lowercase() }
        .filter { it.isNotBlank() }
        .toSet()
      if (host !in normalizedAllowlist) {
        return false to "Tên miền '$host' chưa có trong Authorized Host Allowlist."
      }
      val isLoopback = host == "127.0.0.1" || host == "localhost"
      if (isLoopback) {
        if (scheme !in setOf("http", "https")) {
          return false to "Loopback chỉ hỗ trợ http:// hoặc https://."
        }
        return true to null
      }
      if (scheme != "https") {
        return false to "Mục tiêu ngoài localhost bắt buộc phải dùng HTTPS."
      }
      val (publicValid, publicErr) = WebWatchManager.validatePublicWebUrl(rawUrl, allowLoopbackForTest = false)
      if (!publicValid) {
        return false to (publicErr ?: "URL bị chặn bởi kiểm tra mạng công khai.")
      }
      return true to null
    }
  }

  suspend fun run(
    config: LoadTestConfig,
    stopSignal: AtomicBoolean = AtomicBoolean(false),
    onProgress: (LoadTestProgress) -> Unit = {},
  ): LoadTestResult = withContext(Dispatchers.IO) {
    val (valid, errMsg) = validateConfig(config)
    if (!valid) {
      return@withContext LoadTestResult(
        ok = false,
        targetUrl = config.targetUrl.trim(),
        totalRequests = 0,
        status2xx = 0,
        status3xx = 0,
        status4xx = 0,
        status5xx = 0,
        networkErrors = 0,
        minLatencyMs = 0L,
        avgLatencyMs = 0.0,
        p95LatencyMs = 0L,
        maxLatencyMs = 0L,
        actualRps = 0.0,
        totalBytes = 0L,
        durationMs = 0L,
        stoppedEarly = true,
        stopReason = "VALIDATION_REJECTED",
        errorMessage = errMsg,
      )
    }

    val workers = clampConcurrency(config.concurrency)
    val maxRps = clampRps(config.requestsPerSecond)
    val durationSec = clampDurationSec(config.durationSeconds)
    val target = config.targetUrl.trim()
    val startMs = System.currentTimeMillis()
    val deadlineMs = startMs + durationSec * 1000L
    val intervalPerWorkerMs = max(50L, (workers * 1000L) / maxRps)

    val totalCount = AtomicInteger(0)
    val c2xx = AtomicInteger(0)
    val c3xx = AtomicInteger(0)
    val c4xx = AtomicInteger(0)
    val c5xx = AtomicInteger(0)
    val cNetErr = AtomicInteger(0)
    val errorTotal = AtomicInteger(0)
    val consecutiveErrors = AtomicInteger(0)
    val bytesTotal = AtomicLong(0L)
    val latencySumMs = AtomicLong(0L)
    val latencies = Collections.synchronizedList(mutableListOf<Long>())
    var stopReason = "COMPLETED"
    val stoppedEarly = AtomicBoolean(false)

    coroutineScope {
      val jobs = List(workers) { workerIndex ->
        launch {
          // Stagger workers smoothly so RPS stays bounded
          delay((workerIndex * intervalPerWorkerMs) / workers)
          while (isActive && !stopSignal.get() && System.currentTimeMillis() < deadlineMs) {
            val reqStart = System.currentTimeMillis()
            val req = Request.Builder()
              .url(target)
              .header("User-Agent", "VzToolAuthorizedLoadTest/${BuildConfig.VERSION_NAME}")
              .get()
              .build()
            val (code, bytes) = runCatching {
              httpClient.newCall(req).execute().use { resp ->
                val bodyLen = resp.body?.bytes()?.size?.toLong() ?: 0L
                resp.code to bodyLen
              }
            }.getOrElse {
              -1 to 0L
            }
            val dt = max(1L, System.currentTimeMillis() - reqStart)
            latencies.add(dt)
            latencySumMs.addAndGet(dt)
            bytesTotal.addAndGet(bytes)
            val totalNow = totalCount.incrementAndGet()

            val isErr = when (code) {
              in 200..299 -> {
                c2xx.incrementAndGet()
                consecutiveErrors.set(0)
                false
              }
              in 300..399 -> {
                c3xx.incrementAndGet()
                consecutiveErrors.set(0)
                false
              }
              in 400..499 -> {
                c4xx.incrementAndGet()
                true
              }
              in 500..599 -> {
                c5xx.incrementAndGet()
                true
              }
              else -> {
                cNetErr.incrementAndGet()
                true
              }
            }
            val errNow = if (isErr) {
              consecutiveErrors.incrementAndGet()
              errorTotal.incrementAndGet()
            } else {
              errorTotal.get()
            }

            val elapsed = max(1L, System.currentTimeMillis() - startMs)
            val avgNow = latencySumMs.get().toDouble() / max(1, totalNow)
            onProgress(
              LoadTestProgress(
                completedRequests = totalNow,
                errorRequests = errNow,
                elapsedMs = elapsed,
                currentRps = (totalNow * 1000.0) / elapsed,
                avgLatencyMs = avgNow,
              ),
            )

            // Circuit breaker checks
            if (consecutiveErrors.get() >= 5) {
              if (stopSignal.compareAndSet(false, true)) {
                stopReason = "CIRCUIT_BREAKER_CONSECUTIVE_ERRORS"
                stoppedEarly.set(true)
              }
              break
            }
            if (totalNow >= 5) {
              val errRate = errNow.toDouble() / totalNow.toDouble()
              if (errRate >= config.autoStopErrorRate) {
                if (stopSignal.compareAndSet(false, true)) {
                  stopReason = "CIRCUIT_BREAKER_ERROR_RATE"
                  stoppedEarly.set(true)
                }
                break
              }
              if (avgNow > config.autoStopLatencyMs) {
                if (stopSignal.compareAndSet(false, true)) {
                  stopReason = "CIRCUIT_BREAKER_LATENCY"
                  stoppedEarly.set(true)
                }
                break
              }
            }

            val remainPause = intervalPerWorkerMs - (System.currentTimeMillis() - reqStart)
            if (remainPause > 0L && !stopSignal.get()) {
              delay(min(remainPause, max(0L, deadlineMs - System.currentTimeMillis())))
            }
          }
        }
      }
      jobs.forEach { it.join() }
    }

    if (stopSignal.get() && !stoppedEarly.get()) {
      stoppedEarly.set(true)
      stopReason = "USER_EMERGENCY_STOP"
    }

    val durationMs = max(1L, System.currentTimeMillis() - startMs)
    val sorted = synchronized(latencies) { latencies.sorted() }
    val minLat = sorted.firstOrNull() ?: 0L
    val maxLat = sorted.lastOrNull() ?: 0L
    val p95Lat = if (sorted.isEmpty()) {
      0L
    } else {
      val idx = ((sorted.size - 1) * 0.95).toInt().coerceIn(0, sorted.size - 1)
      sorted[idx]
    }
    val total = totalCount.get()
    val avgLat = if (total > 0) latencySumMs.get().toDouble() / total else 0.0
    val actualRps = (total * 1000.0) / durationMs

    LoadTestResult(
      ok = total > 0 && stopReason == "COMPLETED",
      targetUrl = target,
      totalRequests = total,
      status2xx = c2xx.get(),
      status3xx = c3xx.get(),
      status4xx = c4xx.get(),
      status5xx = c5xx.get(),
      networkErrors = cNetErr.get(),
      minLatencyMs = minLat,
      avgLatencyMs = avgLat,
      p95LatencyMs = p95Lat,
      maxLatencyMs = maxLat,
      actualRps = actualRps,
      totalBytes = bytesTotal.get(),
      durationMs = durationMs,
      stoppedEarly = stoppedEarly.get(),
      stopReason = stopReason,
    )
  }
}
