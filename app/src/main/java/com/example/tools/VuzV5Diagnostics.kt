package com.example.tools

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

enum class VuzWebTemplate(val code: String, val label: String) {
  SVELTE("svelte", "Svelte"),
  ASTRO("astro", "Astro"),
}

enum class VuzAiErrorCategory(val labelVi: String, val labelEn: String) {
  HEALTHY("Ổn định", "Healthy"),
  BINARY_ARCH_OR_MISSING(
    "Thiếu / sai kiến trúc binary (cần --proot)",
    "Missing or incompatible binary (use --proot)",
  ),
  KEY_OR_MODEL(
    "Lỗi API key hoặc tên model",
    "Invalid API key or model name",
  ),
  ROUTER_UNREACHABLE(
    "9Router không phản hồi (127.0.0.1:20128)",
    "9Router unreachable (127.0.0.1:20128)",
  ),
}

data class VuzAiDiagnosis(
  val category: VuzAiErrorCategory,
  val summaryVi: String,
  val summaryEn: String,
  val fixCommand: String,
  val fixArgs: List<String>,
)

data class VuzEndpointProbe(
  val url: String,
  val reachable: Boolean,
  val httpCode: Int = 0,
  val latencyMs: Long = 0L,
  val error: String = "",
)

data class VuzV5ProbeSnapshot(
  val webDashboard: VuzEndpointProbe,
  val nineRouter: VuzEndpointProbe,
  val checkedAtMs: Long,
)

/**
 * Lightweight, loopback-only diagnostics for VUZ v5.0 / v5.1 Termux tooling:
 * - Web Dashboard: http://127.0.0.1:7979/
 * - 9Router AI gateway: http://127.0.0.1:20128/
 * - 3-category AI error classification with exact --proot / router fixes
 * - Safe Web Studio command builder for Svelte & Astro templates
 */
object VuzV5Diagnostics {
  const val WEB_DASHBOARD_URL = "http://127.0.0.1:7979/"
  const val NINE_ROUTER_URL = "http://127.0.0.1:20128/"
  const val VUZ_BINARY_PATH = "/data/data/com.termux/files/usr/bin/vuz"
  const val PROBE_CACHE_TTL_MS = 2_500L

  private val allowedLoopbackHosts = setOf("127.0.0.1", "localhost")
  private val validProjectSlugRegex = Regex("^[a-z0-9][a-z0-9-]{0,39}$")

  private val httpClient: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(1500, TimeUnit.MILLISECONDS)
    .readTimeout(2500, TimeUnit.MILLISECONDS)
    .callTimeout(3000, TimeUnit.MILLISECONDS)
    .followRedirects(false)
    .build()

  private val cachedSnapshot = AtomicReference<VuzV5ProbeSnapshot?>(null)

  fun isLoopbackUrl(url: String): Boolean = runCatching {
    val uri = URI(url)
    val scheme = uri.scheme?.lowercase()
    val host = uri.host?.lowercase()
    (scheme == "http" || scheme == "https") && host in allowedLoopbackHosts
  }.getOrDefault(false)

  fun probeEndpoint(
    url: String,
    client: OkHttpClient = httpClient,
  ): VuzEndpointProbe {
    if (!isLoopbackUrl(url)) {
      return VuzEndpointProbe(
        url = url,
        reachable = false,
        error = "Blocked non-loopback URL",
      )
    }
    val startNs = System.nanoTime()
    return try {
      val req = Request.Builder().url(url).get().build()
      client.newCall(req).execute().use { resp ->
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
        // Any HTTP response from loopback proves the local daemon is listening.
        VuzEndpointProbe(
          url = url,
          reachable = true,
          httpCode = resp.code,
          latencyMs = elapsedMs,
        )
      }
    } catch (e: Exception) {
      val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
      VuzEndpointProbe(
        url = url,
        reachable = false,
        latencyMs = elapsedMs,
        error = e.javaClass.simpleName + ": " + (e.message?.take(120) ?: "unreachable"),
      )
    }
  }

  fun probeLocalStack(
    forceRefresh: Boolean = false,
    dashboardUrl: String = WEB_DASHBOARD_URL,
    routerUrl: String = NINE_ROUTER_URL,
    nowMs: Long = System.currentTimeMillis(),
    client: OkHttpClient = httpClient,
  ): VuzV5ProbeSnapshot {
    val cached = cachedSnapshot.get()
    if (!forceRefresh && cached != null && (nowMs - cached.checkedAtMs) in 0L..PROBE_CACHE_TTL_MS &&
      cached.webDashboard.url == dashboardUrl && cached.nineRouter.url == routerUrl
    ) {
      return cached
    }
    val snap = VuzV5ProbeSnapshot(
      webDashboard = probeEndpoint(dashboardUrl, client),
      nineRouter = probeEndpoint(routerUrl, client),
      checkedAtMs = nowMs,
    )
    cachedSnapshot.set(snap)
    return snap
  }

  fun clearCache() {
    cachedSnapshot.set(null)
  }

  /**
   * Classifies VUZ v5.1 AI errors into the 3 documented failure buckets:
   * 1) BINARY_ARCH_OR_MISSING (glibc / missing android-arm64 / command not found)
   * 2) KEY_OR_MODEL (401/403/invalid api key/model not found)
   * 3) ROUTER_UNREACHABLE (127.0.0.1:20128 connection refused / timeout)
   */
  fun diagnoseAiOutput(
    rawLog: String,
    routerReachable: Boolean,
  ): VuzAiDiagnosis {
    val text = rawLog.lowercase()

    val isBinaryIssue = text.contains("glibc") ||
      text.contains("android-arm64") ||
      text.contains("unsupported platform") ||
      text.contains("no such file or directory") ||
      text.contains("command not found") ||
      text.contains("exec format error") ||
      text.contains("ld-linux") ||
      text.contains("cannot execute binary") ||
      text.contains("enoent") ||
      text.contains("optional dependency")

    if (isBinaryIssue) {
      val target = if (text.contains("opencode")) "opencode" else "claude"
      return VuzAiDiagnosis(
        category = VuzAiErrorCategory.BINARY_ARCH_OR_MISSING,
        summaryVi = "$target cần binary glibc Linux nên không chạy trực tiếp trên Termux ARM64. Cài qua proot-distro.",
        summaryEn = "$target ships a glibc Linux binary incompatible with native Termux ARM64. Install via proot-distro.",
        fixCommand = "vuz ai install $target --proot",
        fixArgs = listOf("ai", "install", target, "--proot"),
      )
    }

    val isKeyOrModelIssue = text.contains("401") ||
      text.contains("403") ||
      text.contains("unauthorized") ||
      text.contains("invalid api key") ||
      text.contains("api_key") ||
      text.contains("authentication") ||
      text.contains("model not found") ||
      text.contains("unknown model") ||
      text.contains("quota") ||
      text.contains("insufficient")

    if (isKeyOrModelIssue) {
      return VuzAiDiagnosis(
        category = VuzAiErrorCategory.KEY_OR_MODEL,
        summaryVi = "Khóa API không hợp lệ, thiếu quyền hoặc tên model chưa đúng trên 9Router.",
        summaryEn = "Invalid API key, missing permission, or wrong model ID configured in 9Router.",
        fixCommand = "vuz ai key",
        fixArgs = listOf("ai", "key"),
      )
    }

    val isRouterLogIssue = text.contains("20128") ||
      text.contains("econnrefused") ||
      text.contains("connection refused") ||
      text.contains("9router") ||
      text.contains("failed to connect") ||
      text.contains("timeout")

    if (!routerReachable || isRouterLogIssue) {
      return VuzAiDiagnosis(
        category = VuzAiErrorCategory.ROUTER_UNREACHABLE,
        summaryVi = "Không kết nối được 9Router tại 127.0.0.1:20128 (yêu cầu Node >= 20.18.1).",
        summaryEn = "Cannot reach 9Router at 127.0.0.1:20128 (requires Node >= 20.18.1).",
        fixCommand = "vuz ai on",
        fixArgs = listOf("ai", "on"),
      )
    }

    return VuzAiDiagnosis(
      category = VuzAiErrorCategory.HEALTHY,
      summaryVi = "9Router đang phản hồi tại 127.0.0.1:20128. Có thể chạy 'vuz ai test' để xác minh end-to-end.",
      summaryEn = "9Router is responding on 127.0.0.1:20128. Run 'vuz ai test' to verify end-to-end.",
      fixCommand = "vuz ai test",
      fixArgs = listOf("ai", "test"),
    )
  }

  /**
   * Sanitizes and validates a Web Studio project name for Svelte / Astro scaffolding.
   * Rejects any shell metacharacters or path traversal.
   */
  fun sanitizeProjectSlug(raw: String): String =
    raw.trim()
      .lowercase()
      .replace(Regex("[\\s_]+"), "-")
      .replace(Regex("[^a-z0-9-]"), "")
      .replace(Regex("-+"), "-")
      .trim('-')
      .take(40)

  fun buildWebStudioCommand(
    rawProjectName: String,
    template: VuzWebTemplate,
  ): Result<Pair<String, List<String>>> {
    val slug = sanitizeProjectSlug(rawProjectName)
    if (slug.isEmpty() || !validProjectSlugRegex.matches(slug)) {
      return Result.failure(
        IllegalArgumentException("Project name must contain letters or digits (a-z, 0-9, '-')."),
      )
    }
    val args = listOf("web", "new", slug, template.code)
    return Result.success("vuz ${args.joinToString(" ")}" to args)
  }
}
