package com.example.tools

import android.content.Context
import android.content.Intent
import com.example.security.CryptoVault
import com.example.tools.PrivilegeAndTermuxBridge.withLocalBridgeAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

enum class VuzTokenProfile(
  val id: String,
  val labelVi: String,
  val labelEn: String,
  val descVi: String,
  val descEn: String,
  val thinkingTokens: String,
) {
  ULTRA_SAVE(
    id = "ultra-save",
    labelVi = "Ultra-Save (-65%)",
    labelEn = "Ultra-Save (-65%)",
    descVi = "Tắt thinking ngầm & telemetry, tối ưu chi phí.",
    descEn = "Disables hidden thinking & telemetry for max token savings.",
    thinkingTokens = "0",
  ),
  BALANCED(
    id = "balanced",
    labelVi = "Balanced (2048)",
    labelEn = "Balanced (2048)",
    descVi = "Suy luận ngắn gọn cho tác vụ code trung bình.",
    descEn = "Short reasoning budget for everyday debugging.",
    thinkingTokens = "2048",
  ),
  DEEP_THINK(
    id = "deep-think",
    labelVi = "Deep-Think (8192)",
    labelEn = "Deep-Think (8192)",
    descVi = "Phân tích kiến trúc sâu (tốn nhiều output token).",
    descEn = "Deep architectural reasoning (higher token usage).",
    thinkingTokens = "8192",
  ),
}

enum class CliRuntimeTarget(val labelVi: String, val labelEn: String) {
  TERMUX_NATIVE("Termux Gốc", "Termux Native"),
  PROOT_ARM64("proot Ubuntu ARM64", "proot Ubuntu ARM64"),
  HYBRID("Termux / proot", "Termux / proot"),
}

data class CliFeasibilitySpec(
  val cmd: String,
  val displayName: String,
  val runtime: CliRuntimeTarget,
  val minRamGb: Int,
  val diskNote: String,
  val summaryVi: String,
  val summaryEn: String,
  val installCmd: String,
)

data class NineRouterStatus(
  val reachable: Boolean,
  val authenticated: Boolean,
  val latencyMs: Long,
  val models: List<String>,
  val statusMessage: String,
)

data class LocalJobSummary(
  val jobId: String,
  val command: String,
  val kind: String,
  val status: String,
  val exitCode: Int?,
  val truncated: Boolean,
  val createdAtMs: Long,
)

object VuzKitManager {

  const val DEFAULT_NINE_ROUTER_BASE = "http://127.0.0.1:20128"

  val CLI_FEASIBILITY_MATRIX: List<CliFeasibilitySpec> = listOf(
    CliFeasibilitySpec(
      cmd = "claude",
      displayName = "Claude Code",
      runtime = CliRuntimeTarget.HYBRID,
      minRamGb = 4,
      diskNote = "~450 MB (Node 20+)",
      summaryVi = "Refactor đa tệp, đọc @PROMPT.md, tối ưu mạnh với .claudeignore.",
      summaryEn = "Multi-file refactor & repo agent; works best with .claudeignore.",
      installCmd = "npm install -g @anthropic-ai/claude-code",
    ),
    CliFeasibilitySpec(
      cmd = "opencode",
      displayName = "OpenCode TUI",
      runtime = CliRuntimeTarget.TERMUX_NATIVE,
      minRamGb = 3,
      diskNote = "~220 MB",
      summaryVi = "TUI đa model tương thích 9Router (đổi model ngay trong phiên).",
      summaryEn = "Multi-model OpenAI-compatible TUI pre-wired for 9Router.",
      installCmd = "npm install -g opencode-ai",
    ),
    CliFeasibilitySpec(
      cmd = "gemini",
      displayName = "Gemini CLI",
      runtime = CliRuntimeTarget.TERMUX_NATIVE,
      minRamGb = 3,
      diskNote = "~280 MB (Node 20+)",
      summaryVi = "Phân tích repo ngữ cảnh dài qua Google / 9Router endpoint.",
      summaryEn = "Long-context codebase assistant via Google or 9Router.",
      installCmd = "npm install -g @google/gemini-cli",
    ),
    CliFeasibilitySpec(
      cmd = "qwen",
      displayName = "Qwen Code",
      runtime = CliRuntimeTarget.TERMUX_NATIVE,
      minRamGb = 3,
      diskNote = "~200 MB",
      summaryVi = "CLI nhẹ chạy nhanh trên Android ARM64 qua Node.",
      summaryEn = "Lightweight coding CLI running smoothly on Termux ARM64.",
      installCmd = "npm install -g @qwen-code/qwen-code",
    ),
    CliFeasibilitySpec(
      cmd = "codex",
      displayName = "Codex CLI",
      runtime = CliRuntimeTarget.PROOT_ARM64,
      minRamGb = 4,
      diskNote = "~600 MB (proot Ubuntu)",
      summaryVi = "Khuyên chạy trong proot-distro Ubuntu ARM64 để ổn định sandbox & TTY.",
      summaryEn = "Recommended inside proot-distro Ubuntu ARM64 for full sandbox support.",
      installCmd = "proot-distro login ubuntu -- npm install -g @openai/codex",
    ),
    CliFeasibilitySpec(
      cmd = "agy",
      displayName = "Antigravity CLI",
      runtime = CliRuntimeTarget.PROOT_ARM64,
      minRamGb = 6,
      diskNote = "~800 MB (proot + Desktop)",
      summaryVi = "Môi trường agent nâng cao; nên dùng proot ARM64 hoặc Termux:X11.",
      summaryEn = "Extended agent toolchain; best paired with proot ARM64 or Termux:X11.",
      installCmd = "vuz --kit-status --json",
    ),
  )

  private val client = OkHttpClient.Builder()
    .connectTimeout(2, TimeUnit.SECONDS)
    .readTimeout(4, TimeUnit.SECONDS)
    .build()

  suspend fun probeNineRouter(
    baseUrl: String = DEFAULT_NINE_ROUTER_BASE,
    apiKey: String = "",
  ): NineRouterStatus = withContext(Dispatchers.IO) {
    val cleanBase = baseUrl.trim().trimEnd('/').ifEmpty { DEFAULT_NINE_ROUTER_BASE }
    val targetBase = if (PrivilegeAndTermuxBridge.isLocalLoopbackUrl(cleanBase)) cleanBase else DEFAULT_NINE_ROUTER_BASE
    val url = if (targetBase.endsWith("/v1")) "$targetBase/models" else "$targetBase/v1/models"

    val t0 = System.currentTimeMillis()
    runCatching {
      val req = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .apply {
          if (apiKey.isNotBlank()) header("Authorization", "Bearer ${apiKey.trim()}")
        }
        .get()
        .build()
      client.newCall(req).execute().use { resp ->
        val latency = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
        val raw = resp.body?.string().orEmpty()
        if (resp.isSuccessful) {
          val arr = runCatching { JSONObject(raw).optJSONArray("data") }.getOrNull()
          val models = buildList {
            if (arr != null) {
              for (i in 0 until arr.length()) {
                val id = arr.optJSONObject(i)?.optString("id", "").orEmpty().trim()
                if (id.isNotEmpty()) add(id)
              }
            }
          }
          NineRouterStatus(
            reachable = true,
            authenticated = true,
            latencyMs = latency,
            models = models,
            statusMessage = "Online (${latency}ms • ${models.size} models)",
          )
        } else {
          NineRouterStatus(
            reachable = true,
            authenticated = false,
            latencyMs = latency,
            models = emptyList(),
            statusMessage = if (resp.code == 401) "Port open • Cần ROUTER_KEY (HTTP 401)" else "HTTP ${resp.code}",
          )
        }
      }
    }.getOrElse {
      NineRouterStatus(
        reachable = false,
        authenticated = false,
        latencyMs = 0L,
        models = emptyList(),
        statusMessage = "Offline (127.0.0.1:20128)",
      )
    }
  }

  suspend fun fetchLocalJobs(
    context: Context,
    localServerUrl: String = PrivilegeAndTermuxBridge.DEFAULT_LOCAL_SERVER_URL,
    localSessionToken: String = "",
  ): Result<List<LocalJobSummary>> = withContext(Dispatchers.IO) {
    runCatching {
      val base = if (PrivilegeAndTermuxBridge.isLocalLoopbackUrl(localServerUrl)) {
        localServerUrl.trimEnd('/')
      } else {
        PrivilegeAndTermuxBridge.DEFAULT_LOCAL_SERVER_URL
      }
      val devId = CryptoVault.computeDeviceId(context)
      val req = Request.Builder()
        .url("$base/api/jobs")
        .withLocalBridgeAuth(localSessionToken, "GET", "/api/jobs", ByteArray(0), devId)
        .get()
        .build()
      client.newCall(req).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) error("HTTP ${resp.code}: ${raw.take(180)}")
        val arr = JSONObject(raw).optJSONArray("jobs")
        buildList {
          if (arr != null) {
            for (i in 0 until arr.length()) {
              val o = arr.optJSONObject(i) ?: continue
              add(
                LocalJobSummary(
                  jobId = o.optString("job_id", ""),
                  command = o.optString("command", ""),
                  kind = o.optString("kind", "command"),
                  status = o.optString("status", "unknown"),
                  exitCode = if (o.isNull("exit_code")) null else o.optInt("exit_code"),
                  truncated = o.optBoolean("truncated", false),
                  createdAtMs = o.optLong("created_at_ms", 0L),
                ),
              )
            }
          }
        }
      }
    }
  }

  suspend fun stopLocalJob(
    context: Context,
    jobId: String,
    localServerUrl: String = PrivilegeAndTermuxBridge.DEFAULT_LOCAL_SERVER_URL,
    localSessionToken: String = "",
  ): Result<Boolean> = withContext(Dispatchers.IO) {
    runCatching {
      val cleanId = jobId.trim()
      require(cleanId.isNotEmpty() && !cleanId.contains('/')) { "Invalid job_id" }
      val base = if (PrivilegeAndTermuxBridge.isLocalLoopbackUrl(localServerUrl)) {
        localServerUrl.trimEnd('/')
      } else {
        PrivilegeAndTermuxBridge.DEFAULT_LOCAL_SERVER_URL
      }
      val devId = CryptoVault.computeDeviceId(context)
      val path = "/api/jobs/$cleanId"
      val req = Request.Builder()
        .url("$base$path")
        .withLocalBridgeAuth(localSessionToken, "DELETE", path, ByteArray(0), devId)
        .delete("".toRequestBody("application/json; charset=utf-8".toMediaType()))
        .build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) error("HTTP ${resp.code}")
        true
      }
    }
  }

  fun launchTermuxInteractiveIntent(context: Context): Intent? {
    return context.packageManager.getLaunchIntentForPackage("com.termux")
      ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }

  fun formatSpecialKeyHint(currentCommand: String, keyToken: String): String {
    return when (keyToken) {
      "TAB" -> "$currentCommand\t"
      "CLEAR" -> ""
      "CTRL_C" -> ""
      else -> currentCommand
    }
  }
}
