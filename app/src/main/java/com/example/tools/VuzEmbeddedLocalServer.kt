package com.example.tools

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class LocalServerSnapshot(
  val running: Boolean = false,
  val host: String = VuzEmbeddedLocalServer.LOOPBACK_HOST,
  val port: Int = VuzEmbeddedLocalServer.DEFAULT_PORT,
  val baseUrl: String = "http://${VuzEmbeddedLocalServer.LOOPBACK_HOST}:${VuzEmbeddedLocalServer.DEFAULT_PORT}",
  val sessionToken: String = "",
  val startedAtMs: Long = 0L,
  val uptimeSeconds: Long = 0L,
  val totalRequests: Long = 0L,
  val ok2xxCount: Long = 0L,
  val err4xxCount: Long = 0L,
  val err5xxCount: Long = 0L,
  val avgLatencyMs: Double = 0.0,
  val currentRps: Int = 0,
  val rpsHistory: List<Int> = emptyList(),
  val lastError: String? = null,
)

/**
 * In-app loopback-only User HTTP Server (`127.0.0.1`) so APK-only users can browse the mobile
 * User Portal and run Load Test Ultra immediately without downloading any ZIP or opening Termux.
 *
 * Strictly user-only: contains zero admin routes, zero admin assets, and returns a generic 404
 * for admin paths and `/api/admin` endpoints. Protected status endpoint requires per-session token.
 */
object VuzEmbeddedLocalServer {

  const val LOOPBACK_HOST = "127.0.0.1"
  const val DEFAULT_PORT = 8787
  private const val MAX_HEADER_BYTES = 8 * 1024
  private const val MAX_BODY_BYTES = 64 * 1024
  private const val MAX_WORKERS = 32
  private const val SOCKET_TIMEOUT_MS = 5_000
  private const val MAX_HISTORY = 24

  private val runningFlag = AtomicBoolean(false)
  private val rng = SecureRandom()
  private var serverSocket: ServerSocket? = null
  private var acceptThread: Thread? = null
  private var workerPool = Executors.newFixedThreadPool(MAX_WORKERS)

  private val totalReq = AtomicLong(0L)
  private val ok2xx = AtomicLong(0L)
  private val err4xx = AtomicLong(0L)
  private val err5xx = AtomicLong(0L)
  private val totalLatencyMicros = AtomicLong(0L)
  private val currentSecondBucket = AtomicLong(0L)
  private val currentSecondHits = AtomicLong(0L)
  private val historyLock = Any()
  private val rpsSamples = ArrayDeque<Int>(MAX_HISTORY)

  @Volatile private var activePort: Int = DEFAULT_PORT
  @Volatile private var sessionToken: String = ""
  @Volatile private var startedAtMs: Long = 0L
  @Volatile private var appVersion: String = "1.1.1"

  private val _state = MutableStateFlow(LocalServerSnapshot())
  val state: StateFlow<LocalServerSnapshot> = _state.asStateFlow()

  private val faviconSvg = (
    """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32">""" +
      """<rect width="32" height="32" rx="8" fill="#070b16"/>""" +
      """<circle cx="16" cy="16" r="11" fill="none" stroke="#00d8f5" stroke-width="2.2"/>""" +
      """<path d="M10.5 11.5L16 22.5L21.5 11.5" fill="none" stroke="#a78bfa" stroke-width="2.8" stroke-linecap="round" stroke-linejoin="round"/>""" +
      """</svg>"""
    ).toByteArray(StandardCharsets.UTF_8)

  private val robotsTxt = (
    "User-agent: *\n" +
      "Allow: /\n" +
      "Disallow: /api/\n"
    ).toByteArray(StandardCharsets.UTF_8)

  @Synchronized
  fun start(preferredPort: Int = DEFAULT_PORT, versionName: String = "1.1.1", fallbackToEphemeral: Boolean = true): Result<LocalServerSnapshot> {
    if (runningFlag.get() && serverSocket?.isClosed == false) {
      return Result.success(snapshotNow())
    }
    appVersion = versionName.ifBlank { "1.1.1" }
    val bindAddr = InetAddress.getByName(LOOPBACK_HOST)
    val socket = openLoopbackSocket(bindAddr, preferredPort, fallbackToEphemeral)
      ?: return Result.failure(IllegalStateException("Không thể mở cổng local $LOOPBACK_HOST:$preferredPort"))

    serverSocket = socket
    activePort = socket.localPort
    val rawTok = ByteArray(24).also { rng.nextBytes(it) }
    sessionToken = Base64.getUrlEncoder().withoutPadding().encodeToString(rawTok)
    startedAtMs = System.currentTimeMillis()
    totalReq.set(0L)
    ok2xx.set(0L)
    err4xx.set(0L)
    err5xx.set(0L)
    totalLatencyMicros.set(0L)
    currentSecondBucket.set(startedAtMs / 1000L)
    currentSecondHits.set(0L)
    synchronized(historyLock) { rpsSamples.clear() }

    if (workerPool.isShutdown || workerPool.isTerminated) {
      workerPool = Executors.newFixedThreadPool(MAX_WORKERS)
    }

    runningFlag.set(true)
    val thread = Thread({
      while (runningFlag.get()) {
        val client = try {
          socket.accept()
        } catch (_: Exception) {
          break
        }
        try {
          workerPool.execute { handleClient(client) }
        } catch (_: Exception) {
          runCatching { client.close() }
        }
      }
    }, "vuz-local-server-$activePort").apply {
      isDaemon = true
      start()
    }
    acceptThread = thread

    val snap = snapshotNow(lastError = null)
    _state.value = snap
    return Result.success(snap)
  }

  @Synchronized
  fun stop() {
    runningFlag.set(false)
    runCatching { serverSocket?.close() }
    serverSocket = null
    acceptThread = null
    runCatching { workerPool.shutdownNow() }
    sessionToken = ""
    _state.value = snapshotNow(lastError = null).copy(running = false, sessionToken = "", currentRps = 0)
  }

  fun refreshSnapshot(): LocalServerSnapshot {
    val snap = snapshotNow(lastError = _state.value.lastError)
    _state.value = snap
    return snap
  }

  fun isRunning(): Boolean = runningFlag.get() && serverSocket?.isClosed == false

  private fun openLoopbackSocket(bindAddr: InetAddress, preferredPort: Int, fallback: Boolean): ServerSocket? {
    val candidates = buildList {
      if (preferredPort in 1024..65535) add(preferredPort)
      if (fallback) {
        for (p in (preferredPort + 1)..(preferredPort + 10)) {
          if (p in 1024..65535) add(p)
        }
        add(0)
      }
    }
    for (port in candidates) {
      val sock = runCatching {
        ServerSocket(port, 64, bindAddr).apply { reuseAddress = true }
      }.getOrNull()
      if (sock != null) return sock
    }
    return null
  }

  private fun snapshotNow(lastError: String? = null): LocalServerSnapshot {
    val now = System.currentTimeMillis()
    val uptime = if (runningFlag.get() && startedAtMs > 0L) ((now - startedAtMs) / 1000L).coerceAtLeast(0L) else 0L
    val hits = totalReq.get()
    val avgMs = if (hits > 0L) (totalLatencyMicros.get().toDouble() / hits.toDouble()) / 1000.0 else 0.0
    val nowSec = now / 1000L
    val curRps = if (currentSecondBucket.get() == nowSec) currentSecondHits.get().toInt() else 0
    val hist = synchronized(historyLock) { rpsSamples.toList() }
    return LocalServerSnapshot(
      running = runningFlag.get() && serverSocket?.isClosed == false,
      host = LOOPBACK_HOST,
      port = activePort,
      baseUrl = "http://$LOOPBACK_HOST:$activePort",
      sessionToken = sessionToken,
      startedAtMs = startedAtMs,
      uptimeSeconds = uptime,
      totalRequests = hits,
      ok2xxCount = ok2xx.get(),
      err4xxCount = err4xx.get(),
      err5xxCount = err5xx.get(),
      avgLatencyMs = avgMs,
      currentRps = curRps,
      rpsHistory = hist,
      lastError = lastError,
    )
  }

  private fun recordMetrics(statusCode: Int, latencyNanos: Long) {
    val hits = totalReq.incrementAndGet()
    when (statusCode) {
      in 200..299 -> ok2xx.incrementAndGet()
      in 400..499 -> err4xx.incrementAndGet()
      in 500..599 -> err5xx.incrementAndGet()
    }
    totalLatencyMicros.addAndGet((latencyNanos / 1000L).coerceAtLeast(1L))
    val sec = System.currentTimeMillis() / 1000L
    val prevSec = currentSecondBucket.get()
    if (sec == prevSec) {
      currentSecondHits.incrementAndGet()
    } else if (currentSecondBucket.compareAndSet(prevSec, sec)) {
      val flushed = currentSecondHits.getAndSet(1L).toInt()
      synchronized(historyLock) {
        if (rpsSamples.size >= MAX_HISTORY) rpsSamples.removeFirst()
        rpsSamples.addLast(flushed)
      }
    }
    // Throttle UI StateFlow emission slightly during high load tests
    if (hits <= 20L || hits % 10L == 0L || sec != prevSec) {
      _state.value = snapshotNow()
    }
  }

  private fun handleClient(socket: Socket) {
    val startNs = System.nanoTime()
    var statusCode = 500
    try {
      socket.soTimeout = SOCKET_TIMEOUT_MS
      val input = BufferedInputStream(socket.getInputStream())
      val output = BufferedOutputStream(socket.getOutputStream())

      val headerBytes = readHeaderBlock(input) ?: return
      val headerText = String(headerBytes, StandardCharsets.ISO_8859_1)
      val lines = headerText.split("\r\n")
      val requestLine = lines.firstOrNull()?.trim().orEmpty()
      val parts = requestLine.split(" ")
      if (parts.size < 2) {
        statusCode = 400
        writeJson(output, 400, JSONObject().put("ok", false).put("error", "Bad request"))
        return
      }
      val method = parts[0].uppercase()
      val rawTarget = parts[1]
      val qIdx = rawTarget.indexOf('?')
      val path = (if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget).ifBlank { "/" }
      val queryStr = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""
      val headers = mutableMapOf<String, String>()
      for (i in 1 until lines.size) {
        val ln = lines[i]
        val colon = ln.indexOf(':')
        if (colon > 0) {
          headers[ln.substring(0, colon).trim().lowercase()] = ln.substring(colon + 1).trim()
        }
      }

      val rawLen = headers["content-length"] ?: "0"
      val contentLen = rawLen.toIntOrNull()
      if (contentLen == null || contentLen < 0) {
        statusCode = 400
        writeJson(output, 400, JSONObject().put("ok", false).put("error", "Invalid Content-Length"))
        return
      }
      if (contentLen > MAX_BODY_BYTES) {
        statusCode = 413
        writeJson(output, 413, JSONObject().put("ok", false).put("error", "Payload too large"))
        return
      }
      if (contentLen > 0) {
        var remaining = contentLen
        val discard = ByteArray(minOf(remaining, 4096))
        while (remaining > 0) {
          val n = input.read(discard, 0, minOf(remaining, discard.size))
          if (n <= 0) break
          remaining -= n
        }
      }

      // Strictly block any admin path discovery — generic 404 (no hint admin exists)
      val lowerPath = path.lowercase()
      if (lowerPath == "/admin" ||
        lowerPath.startsWith("/admin/") ||
        lowerPath.startsWith("/api/admin") ||
        lowerPath.contains("..") ||
        lowerPath.contains("\\")
      ) {
        statusCode = 404
        writeJson(output, 404, JSONObject().put("ok", false).put("error", "Not found"), sendBody = method != "HEAD")
        return
      }

      if (method == "OPTIONS") {
        statusCode = 403
        writeJson(output, 403, JSONObject().put("ok", false).put("error", "CORS preflight disabled"))
        return
      }

      val origin = headers["origin"].orEmpty()
      if (origin.isNotEmpty() && !isAllowedLoopbackOrigin(origin, activePort)) {
        statusCode = 403
        writeJson(output, 403, JSONObject().put("ok", false).put("error", "Cross-origin request blocked"))
        return
      }

      val sendBody = method != "HEAD"
      when {
        method in setOf("GET", "HEAD") && (path == "/" || path == "/portal" || path == "/portal/") -> {
          statusCode = 200
          writeBytes(output, 200, "text/html; charset=utf-8", USER_PORTAL_HTML.toByteArray(StandardCharsets.UTF_8), sendBody, isStatic = false)
        }
        method in setOf("GET", "HEAD") && path == "/static/app.css" -> {
          statusCode = 200
          writeBytes(output, 200, "text/css; charset=utf-8", USER_PORTAL_CSS.toByteArray(StandardCharsets.UTF_8), sendBody, isStatic = true)
        }
        method in setOf("GET", "HEAD") && path == "/static/app.js" -> {
          statusCode = 200
          writeBytes(output, 200, "application/javascript; charset=utf-8", USER_PORTAL_JS.toByteArray(StandardCharsets.UTF_8), sendBody, isStatic = true)
        }
        method in setOf("GET", "HEAD") && (path == "/favicon.svg" || path == "/favicon.ico") -> {
          statusCode = 200
          writeBytes(output, 200, "image/svg+xml; charset=utf-8", faviconSvg, sendBody, isStatic = true)
        }
        method in setOf("GET", "HEAD") && path == "/robots.txt" -> {
          statusCode = 200
          writeBytes(output, 200, "text/plain; charset=utf-8", robotsTxt, sendBody, isStatic = true)
        }
        method in setOf("GET", "HEAD") && path == "/api/health" -> {
          val snap = snapshotNow()
          val json = JSONObject()
            .put("ok", true)
            .put("mode", "user-only")
            .put("server", "VuzLocal")
            .put("version", appVersion)
            .put("uptime_sec", snap.uptimeSeconds)
            .put("total_requests", snap.totalRequests)
            .put("avg_latency_ms", (snap.avgLatencyMs * 100.0).toLong() / 100.0)
          statusCode = 200
          writeJson(output, 200, json, sendBody)
        }
        method in setOf("GET", "POST", "HEAD") && path == "/api/echo" -> {
          val msg = parseQueryParam(queryStr, "msg").take(240).ifBlank { "pong" }
          val json = JSONObject()
            .put("ok", true)
            .put("method", method)
            .put("echo", msg)
            .put("ts_ms", System.currentTimeMillis())
          statusCode = 200
          writeJson(output, 200, json, sendBody)
        }
        method in setOf("GET", "HEAD") && (path == "/tracuu" || path == "/tracuu/") -> {
          val sbd = parseQueryParam(queryStr, "sbd").trim().take(24)
          val html = buildDemoLookupHtml(sbd)
          statusCode = 200
          writeBytes(output, 200, "text/html; charset=utf-8", html.toByteArray(StandardCharsets.UTF_8), sendBody, isStatic = false)
        }
        method == "GET" && path == "/api/local/status" -> {
          val provided = extractToken(headers)
          if (!isTokenValid(provided)) {
            statusCode = 401
            writeJson(output, 401, JSONObject().put("ok", false).put("error", "Valid X-Vuz-Session-Token required"))
          } else {
            val snap = snapshotNow()
            val arr = JSONArray().apply { snap.rpsHistory.forEach { put(it) } }
            val json = JSONObject()
              .put("ok", true)
              .put("mode", "user-only")
              .put("host", snap.host)
              .put("port", snap.port)
              .put("version", appVersion)
              .put("uptime_sec", snap.uptimeSeconds)
              .put("total_requests", snap.totalRequests)
              .put("ok_2xx", snap.ok2xxCount)
              .put("err_4xx", snap.err4xxCount)
              .put("err_5xx", snap.err5xxCount)
              .put("current_rps", snap.currentRps)
              .put("avg_latency_ms", (snap.avgLatencyMs * 100.0).toLong() / 100.0)
              .put("rps_history", arr)
            statusCode = 200
            writeJson(output, 200, json, sendBody)
          }
        }
        else -> {
          statusCode = 404
          writeJson(output, 404, JSONObject().put("ok", false).put("error", "Not found"), sendBody)
        }
      }
    } catch (_: SocketTimeoutException) {
      statusCode = 408
    } catch (_: Exception) {
      statusCode = 500
    } finally {
      runCatching { socket.close() }
      recordMetrics(statusCode, System.nanoTime() - startNs)
    }
  }

  private fun readHeaderBlock(input: BufferedInputStream): ByteArray? {
    val out = ArrayList<Byte>(256)
    var state = 0
    while (out.size < MAX_HEADER_BYTES) {
      val b = input.read()
      if (b == -1) return null
      out.add(b.toByte())
      state = when {
        state == 0 && b == '\r'.code -> 1
        state == 1 && b == '\n'.code -> 2
        state == 2 && b == '\r'.code -> 3
        state == 3 && b == '\n'.code -> return out.toByteArray()
        b == '\r'.code -> 1
        else -> 0
      }
    }
    return null
  }

  private fun extractToken(headers: Map<String, String>): String {
    val direct = headers["x-vuz-session-token"]?.trim().orEmpty()
    if (direct.isNotEmpty()) return direct
    val auth = headers["authorization"]?.trim().orEmpty()
    if (auth.startsWith("Bearer ", ignoreCase = true)) {
      return auth.substring(7).trim()
    }
    return ""
  }

  private fun isTokenValid(provided: String): Boolean {
    val expected = sessionToken
    if (expected.isEmpty() || provided.isEmpty()) return false
    return MessageDigest.isEqual(
      expected.toByteArray(StandardCharsets.UTF_8),
      provided.toByteArray(StandardCharsets.UTF_8),
    )
  }

  private fun isAllowedLoopbackOrigin(origin: String, port: Int): Boolean {
    val clean = origin.trim().lowercase().trimEnd('/')
    return clean == "http://127.0.0.1:$port" || clean == "http://localhost:$port"
  }

  private fun escapeHtml(raw: String): String = raw
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&#39;")

  private fun buildDemoLookupHtml(sbdRaw: String): String {
    val safeSbd = escapeHtml(sbdRaw)
    val resultSection = if (safeSbd.isBlank()) {
      "<p class=\"hint\">Nhập SBD bất kỳ (ví dụ: <strong>01023456</strong>) để xem kết quả mẫu cho VuzBot Web Task.</p>"
    } else {
      val seed = (sbdRaw.hashCode() and 0x7fffffff)
      val toan = 6.5 + ((seed % 35) / 10.0)
      val van = 6.0 + (((seed / 7) % 35) / 10.0)
      val anh = 6.2 + (((seed / 13) % 36) / 10.0)
      val total = ((toan + van + anh) * 100).toInt() / 100.0
      val rank = when {
        total >= 25.0 -> "Giỏi"
        total >= 21.0 -> "Khá"
        else -> "Đạt"
      }
      """
      <h2>Kết quả tra cứu — SBD: $safeSbd</h2>
      <table>
        <tr><th>Môn thi</th><th>Điểm</th></tr>
        <tr><td>Toán</td><td>${"%.1f".format(java.util.Locale.US, toan)}</td></tr>
        <tr><td>Ngữ văn</td><td>${"%.1f".format(java.util.Locale.US, van)}</td></tr>
        <tr><td>Tiếng Anh</td><td>${"%.1f".format(java.util.Locale.US, anh)}</td></tr>
        <tr><th>Tổng điểm</th><th>${"%.2f".format(java.util.Locale.US, total)}</th></tr>
        <tr><td>Xếp loại</td><td>$rank (Dữ liệu mẫu cục bộ)</td></tr>
      </table>
      """.trimIndent()
    }
    return """<!doctype html>
<html lang="vi">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Tra cứu điểm mẫu — Vz Tool Local</title>
  <link rel="stylesheet" href="/static/app.css" />
</head>
<body>
  <main class="shell">
    <section class="card">
      <div class="badge">TRANG MẪU KIỂM THỬ VUZBOT</div>
      <h1>Tra cứu điểm thi (Demo Local)</h1>
      <form id="lookup-form" method="GET" action="/tracuu">
        <label for="sbd-input">Số báo danh (SBD)</label><br />
        <input id="sbd-input" name="sbd" type="text" placeholder="Ví dụ: 01023456" value="$safeSbd" required />
        <button type="submit">Tra cứu điểm</button>
      </form>
    </section>
    <section class="card">$resultSection</section>
  </main>
</body>
</html>"""
  }

  private fun parseQueryParam(query: String, key: String): String {
    if (query.isEmpty()) return ""
    for (pair in query.split('&')) {
      val idx = pair.indexOf('=')
      if (idx > 0 && pair.substring(0, idx) == key) {
        return runCatching { URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name()) }
          .getOrDefault("")
      }
    }
    return ""
  }

  private fun writeJson(out: BufferedOutputStream, status: Int, json: JSONObject, sendBody: Boolean = true) {
    writeBytes(out, status, "application/json; charset=utf-8", json.toString().toByteArray(StandardCharsets.UTF_8), sendBody, isStatic = false)
  }

  private fun writeBytes(
    out: BufferedOutputStream,
    status: Int,
    contentType: String,
    body: ByteArray,
    sendBody: Boolean,
    isStatic: Boolean,
  ) {
    val reason = when (status) {
      200 -> "OK"
      400 -> "Bad Request"
      401 -> "Unauthorized"
      403 -> "Forbidden"
      404 -> "Not Found"
      408 -> "Request Timeout"
      413 -> "Payload Too Large"
      else -> "Internal Server Error"
    }
    val headers = buildString {
      append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
      append("Server: VuzLocal\r\n")
      append("Content-Type: ").append(contentType).append("\r\n")
      append("Content-Length: ").append(body.size).append("\r\n")
      append("X-Content-Type-Options: nosniff\r\n")
      append("X-Frame-Options: DENY\r\n")
      append("Referrer-Policy: no-referrer\r\n")
      append("Permissions-Policy: camera=(), microphone=(), geolocation=()\r\n")
      append("Cross-Origin-Opener-Policy: same-origin\r\n")
      append("Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'\r\n")
      append("Cache-Control: ").append(if (isStatic) "public, max-age=300" else "no-store").append("\r\n")
      append("Connection: close\r\n\r\n")
    }
    out.write(headers.toByteArray(StandardCharsets.ISO_8859_1))
    if (sendBody && body.isNotEmpty()) {
      out.write(body)
    }
    out.flush()
  }

  private const val USER_PORTAL_HTML = """<!doctype html>
<html lang="vi">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Vz Tool — Local User Hub</title>
  <link rel="icon" href="/favicon.svg" type="image/svg+xml" />
  <link rel="stylesheet" href="/static/app.css" />
</head>
<body>
  <main class="shell">
    <header class="hero">
      <div class="badge">USER ONLY • LOOPBACK 127.0.0.1</div>
      <h1>Vz Tool Local Hub</h1>
      <p>Server nội bộ chạy trực tiếp trong ứng dụng Android — không cần tải ZIP, không mở cổng công khai.</p>
    </header>
    <section class="grid">
      <article class="card">
        <span class="label">Trạng thái</span>
        <strong id="st-ok" class="metric">Đang kiểm tra…</strong>
      </article>
      <article class="card">
        <span class="label">Phiên bản</span>
        <strong id="st-ver" class="metric">—</strong>
      </article>
      <article class="card">
        <span class="label">Tổng Request</span>
        <strong id="st-req" class="metric">0</strong>
      </article>
      <article class="card">
        <span class="label">Độ trễ TB</span>
        <strong id="st-lat" class="metric">0 ms</strong>
      </article>
    </section>
    <section class="card actions">
      <h2>Kiểm tra nhanh Endpoint</h2>
      <div class="btn-row">
        <button id="btn-health" type="button">Ping /api/health</button>
        <button id="btn-echo" type="button" class="secondary">Test /api/echo</button>
      </div>
      <pre id="out" class="out">Nhấn nút để kiểm tra…</pre>
    </section>
    <section class="card guide">
      <h2>Hướng dẫn nhanh Load Test</h2>
      <ol>
        <li>Mở app <strong>Vz Tool → Online → Load &amp; Py</strong>.</li>
        <li>Nhấn chip <strong>Local Server :8787</strong> (tự điền <code>/api/health</code>).</li>
        <li>Tick xác nhận quyền sở hữu và nhấn <strong>Chạy Ultra</strong>.</li>
      </ol>
    </section>
  </main>
  <script src="/static/app.js"></script>
</body>
</html>"""

  private const val USER_PORTAL_CSS = """*{box-sizing:border-box}
body{margin:0;font-family:system-ui,-apple-system,sans-serif;background:#070b16;color:#e6eefc;min-height:100vh;padding:16px}
.shell{max-width:720px;margin:0 auto;display:grid;gap:14px}
.hero{padding:18px;border-radius:16px;background:linear-gradient(135deg,#0f1a33,#131029);border:1px solid #1e325c}
.badge{display:inline-block;padding:4px 10px;border-radius:999px;font-size:11px;font-weight:700;letter-spacing:.06em;color:#00e5ff;background:rgba(0,229,255,.12);border:1px solid rgba(0,229,255,.35)}
h1{margin:10px 0 6px;font-size:26px}h2{margin:0 0 10px;font-size:16px}p{margin:0;color:#9eb2d4;line-height:1.45}
.grid{display:grid;grid-template-columns:repeat(2,1fr);gap:10px}
.card{padding:14px;border-radius:14px;background:#0d1426;border:1px solid #1f2e4f}
.label{display:block;font-size:12px;color:#8da2c6;margin-bottom:4px}.metric{font-size:20px;color:#00e5ff}
.btn-row{display:flex;gap:10px;flex-wrap:wrap;margin-bottom:10px}
button{min-height:48px;padding:0 16px;border:none;border-radius:12px;font-weight:700;cursor:pointer;background:#00d8f5;color:#04101f}
button.secondary{background:#233252;color:#e6eefc}
.out{margin:0;padding:12px;border-radius:10px;background:#050811;color:#8ff7d1;overflow-x:auto;font-size:12px;line-height:1.45;border:1px solid #172440}
.guide ol{margin:0;padding-left:20px;color:#c7d5f0;line-height:1.6}code{color:#00e5ff}
input{width:100%;min-height:48px;margin:8px 0 10px;padding:0 12px;border-radius:10px;border:1px solid #2b4170;background:#050811;color:#e6eefc;font-size:16px}
table{width:100%;border-collapse:collapse;margin-top:8px}th,td{padding:10px;border-bottom:1px solid #1f2e4f;text-align:left}th{color:#00e5ff}.hint{color:#9eb2d4}
@media(min-width:600px){.grid{grid-template-columns:repeat(4,1fr)}}"""

  private const val USER_PORTAL_JS = """(function(){
  const okEl=document.getElementById('st-ok');
  const verEl=document.getElementById('st-ver');
  const reqEl=document.getElementById('st-req');
  const latEl=document.getElementById('st-lat');
  const outEl=document.getElementById('out');
  async function pingHealth(){
    const t0=performance.now();
    try{
      const r=await fetch('/api/health',{cache:'no-store'});
      const d=await r.json();
      const ms=(performance.now()-t0).toFixed(1);
      okEl.textContent=d.ok?'ONLINE':'ERROR';
      verEl.textContent='v'+(d.version||'?');
      reqEl.textContent=String(d.total_requests||0);
      latEl.textContent=ms+' ms';
      outEl.textContent=JSON.stringify(d,null,2);
    }catch(e){
      okEl.textContent='OFFLINE';
      outEl.textContent=String(e);
    }
  }
  async function pingEcho(){
    try{
      const r=await fetch('/api/echo?msg=vuz_local_ok',{cache:'no-store'});
      const d=await r.json();
      outEl.textContent=JSON.stringify(d,null,2);
    }catch(e){outEl.textContent=String(e);}
  }
  document.getElementById('btn-health').addEventListener('click',pingHealth);
  document.getElementById('btn-echo').addEventListener('click',pingEcho);
  pingHealth();
})();"""
}
