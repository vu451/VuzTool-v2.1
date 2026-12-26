package com.example.tools

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.security.CryptoVault
import com.example.security.Ed25519Verifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.File
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class PrivilegeTier(val labelVi: String, val labelEn: String) {
  NON_ROOT_STANDARD("Non-Root Chuẩn", "Non-Root Standard"),
  SHIZUKU_ELEVATED("Shizuku (Quyền ADB)", "Shizuku Elevated (ADB)"),
  ROOT_OPTIONAL("Root (su)", "Root (su)"),
}

data class PrivilegeStatusSnapshot(
  val activeTier: PrivilegeTier,
  val shizukuInstalled: Boolean,
  val shizukuBinderAlive: Boolean,
  val shizukuPermissionGranted: Boolean,
  val shizukuUid: Int,
  val rootAvailable: Boolean,
  val writeSecureSettingsGranted: Boolean,
  val termuxInstalled: Boolean,
  val canDrawOverlays: Boolean,
  val termuxVersionName: String = "",
  val termuxRunCommandGranted: Boolean = false,
  val termuxServiceResolvable: Boolean = false,
)

enum class TermuxDoctorStatus {
  PASS,
  WARN,
  FAIL,
}

data class TermuxDoctorItem(
  val id: String,
  val titleVi: String,
  val titleEn: String,
  val status: TermuxDoctorStatus,
  val detailVi: String,
  val detailEn: String,
  val fixStepsVi: String,
  val fixStepsEn: String,
  val fixCommand: String = "",
  val canRequestRunCommandPermission: Boolean = false,
  val canRequestShizukuPermission: Boolean = false,
)

data class TermuxDoctorReport(
  val checkedAtMs: Long,
  val items: List<TermuxDoctorItem>,
  val localServerReachable: Boolean,
  val termuxInstalled: Boolean,
  val runCommandGranted: Boolean,
)

enum class TermuxExecChannel(val labelVi: String, val labelEn: String) {
  LOCAL_SERVER_SSE("Server cục bộ (127.0.0.1 SSE)", "Local Server (127.0.0.1 SSE)"),
  RUN_COMMAND_INTENT("Termux RUN_COMMAND (PendingIntent)", "Termux RUN_COMMAND (PendingIntent)"),
}

data class TermuxExecState(
  val running: Boolean = false,
  val channel: TermuxExecChannel? = null,
  val jobId: String? = null,
  val command: String = "",
  val stdout: String = "",
  val stderr: String = "",
  val exitCode: Int? = null,
  val statusMessage: String = "",
  val truncated: Boolean = false,
  val updatedAtMs: Long = 0L,
)

enum class TermuxBridgeDispatchMode(val labelVi: String, val labelEn: String) {
  AUTO("Tự động (SSE -> RUN_COMMAND)", "Auto (SSE -> RUN_COMMAND)"),
  LOCAL_SSE_ONLY("Chỉ Local Server (SSE)", "Local Server SSE Only"),
  RUN_COMMAND_ONLY("Chỉ Termux RUN_COMMAND", "Termux RUN_COMMAND Only"),
}

data class BridgeDeepLinkRequest(
  val action: String,
  val target: String = "",
  val summary: String = "",
  val timestampMs: Long,
)

object PrivilegeAndTermuxBridge {

  const val PERMISSION_TERMUX_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"
  const val DEFAULT_LOCAL_SERVER_URL = "http://127.0.0.1:8787"
  const val MAX_OUTPUT_CHARS = 65_536
  const val MAX_CONCURRENT_JOBS = 2
  const val DEFAULT_TIMEOUT_SEC = 15
  const val MAX_TIMEOUT_SEC = 60
  private const val MAX_DEEP_LINK_PAYLOAD_LEN = 4096
  private const val MAX_DEEP_LINK_AGE_MS = 15L * 60_000L

  val ALLOWED_BRIDGE_ACTIONS = setOf(
    "open_termux_doctor",
    "open_network_doctor",
    "termux_diagnostics",
    "open_ultra_hub",
  )

  private val forbiddenBridgePayloadKeys = setOf(
    "command", "cmd", "script", "url", "uri", "path", "file", "exec", "shell", "args",
  )

  private val allowedTargetRegex = Regex("^[a-zA-Z0-9._-]{0,64}$")

  private val allowedTermuxExecutables = setOf(
    "/data/data/com.termux/files/usr/bin/bash",
    "/data/data/com.termux/files/usr/bin/sh",
    "/data/data/com.termux/files/usr/bin/python",
    "/data/data/com.termux/files/usr/bin/python3",
    "/data/data/com.termux/files/usr/bin/vuz",
    "/data/data/com.termux/files/usr/bin/vuzbot",
    "/data/data/com.termux/files/usr/bin/vzbot-on",
    "/data/data/com.termux/files/usr/bin/vzbot-off",
    "/data/data/com.termux/files/usr/bin/vzbot-status",
    "/data/data/com.termux/files/usr/bin/vzbot-logs",
    "/data/data/com.termux/files/usr/bin/vzbot-config",
    "/data/data/com.termux/files/usr/bin/vuz-kit",
    "/data/data/com.termux/files/usr/bin/vx",
    "/data/data/com.termux/files/usr/bin/ping",
    "/data/data/com.termux/files/usr/bin/dig",
    "/data/data/com.termux/files/usr/bin/ip",
  )

  private val rng = SecureRandom()
  private val pendingNonces = Collections.synchronizedSet(mutableSetOf<String>())
  private val activeJobsCount = AtomicInteger(0)
  private val stopRequested = AtomicBoolean(false)
  @Volatile private var activeHttpCall: Call? = null
  @Volatile private var activeLocalJobId: String? = null

  private val _execState = MutableStateFlow(TermuxExecState())
  val execState: StateFlow<TermuxExecState> = _execState.asStateFlow()

  private val localHttpClient = OkHttpClient.Builder()
    .connectTimeout(3, TimeUnit.SECONDS)
    .readTimeout(65, TimeUnit.SECONDS)
    .build()

  fun inspectPrivileges(context: Context): PrivilegeStatusSnapshot {
    val pm = context.packageManager
    val termuxPkg = getPackageInfoCompat(pm, "com.termux")
    val termuxInstalled = termuxPkg != null
    val termuxVersion = termuxPkg?.versionName.orEmpty()
    val runCmdGranted = ContextCompat.checkSelfPermission(
      context,
      PERMISSION_TERMUX_RUN_COMMAND,
    ) == PackageManager.PERMISSION_GRANTED
    val serviceResolvable = if (termuxInstalled) {
      val probe = Intent("com.termux.RUN_COMMAND").setClassName("com.termux", "com.termux.app.RunCommandService")
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.resolveService(probe, PackageManager.ResolveInfoFlags.of(0)) != null
        } else {
          @Suppress("DEPRECATION")
          pm.resolveService(probe, 0) != null
        }
      }.getOrDefault(false)
    } else false

    val shizukuInstalled = isPackageInstalled(pm, "moe.shizuku.privileged.api")
    val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    val shizukuGranted = if (binderAlive) {
      runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
    } else false
    val shizukuUid = if (binderAlive) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1
    val writeSecure = ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.WRITE_SECURE_SETTINGS,
    ) == PackageManager.PERMISSION_GRANTED
    val rootAvail = isRootBinaryPresent()
    val overlayOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      Settings.canDrawOverlays(context)
    } else true

    val activeTier = when {
      binderAlive && shizukuGranted -> PrivilegeTier.SHIZUKU_ELEVATED
      rootAvail -> PrivilegeTier.ROOT_OPTIONAL
      else -> PrivilegeTier.NON_ROOT_STANDARD
    }

    return PrivilegeStatusSnapshot(
      activeTier = activeTier,
      shizukuInstalled = shizukuInstalled,
      shizukuBinderAlive = binderAlive,
      shizukuPermissionGranted = shizukuGranted,
      shizukuUid = shizukuUid,
      rootAvailable = rootAvail,
      writeSecureSettingsGranted = writeSecure,
      termuxInstalled = termuxInstalled,
      canDrawOverlays = overlayOk,
      termuxVersionName = termuxVersion,
      termuxRunCommandGranted = runCmdGranted,
      termuxServiceResolvable = serviceResolvable,
    )
  }

  fun requestShizukuPermission(requestCode: Int = 9001): Boolean {
    return runCatching {
      if (!Shizuku.pingBinder()) return false
      if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return true
      Shizuku.requestPermission(requestCode)
      true
    }.getOrDefault(false)
  }

  fun openOverlaySettingsIntent(context: Context): Intent {
    return Intent(
      Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
      Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }

  fun adbGrantCommands(packageName: String): List<String> = listOf(
    "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS",
    "adb shell appops set $packageName RUN_IN_BACKGROUND allow",
    "adb shell sm fstrim",
    "adb shell pm trim-caches 512M",
  )

  fun isAllowedExecutablePath(path: String): Boolean {
    val clean = path.trim()
    if (clean.contains("..") || clean.contains('\u0000')) return false
    return clean in allowedTermuxExecutables
  }

  fun isLocalLoopbackUrl(rawUrl: String): Boolean {
    val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase().orEmpty()
    return scheme in setOf("http", "https") && host in setOf("127.0.0.1", "localhost")
  }

  fun runRootCommand(cmd: String): Pair<Boolean, String> {
    if (!isRootBinaryPresent()) {
      return false to "Root binary (su) not present on device"
    }
    val decision = PolicyEngine.evaluate(PolicyRequest(cmd))
    if (decision.blocked) {
      return false to decision.reasonEn
    }
    return runCatching {
      val proc = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
      val out = proc.inputStream.bufferedReader().readText().trim()
      val code = proc.waitFor()
      (code == 0) to out.ifBlank { "Exit code $code" }
    }.getOrElse { false to (it.message ?: "Root exec failed") }
  }

  /**
   * Runs Termux Doctor checks in strict order:
   * 1) Termux installed & version
   * 2) com.termux.permission.RUN_COMMAND granted
   * 3) allow-external-apps=true in ~/.termux/termux.properties
   * 4) Python available
   * 5) Vuz local server running (GET /api/health)
   * 6) Shizuku running
   */
  suspend fun runTermuxDoctorChecks(
    context: Context,
    localServerUrl: String = DEFAULT_LOCAL_SERVER_URL,
    localSessionToken: String = "",
  ): TermuxDoctorReport = withContext(Dispatchers.IO) {
    val snap = inspectPrivileges(context)
    val baseUrl = if (isLocalLoopbackUrl(localServerUrl)) localServerUrl.trimEnd('/') else DEFAULT_LOCAL_SERVER_URL

    // Probe local server /api/health & optional /api/termux/doctor
    var healthOk = false
    var healthDetail = ""
    var externalAppsProp: Boolean? = null
    var pythonVersion = ""

    runCatching {
      val req = Request.Builder()
        .url("$baseUrl/api/health")
        .apply { if (localSessionToken.isNotBlank()) header("X-Vuz-Session-Token", localSessionToken.trim()) }
        .get()
        .build()
      localHttpClient.newCall(req).execute().use { resp ->
        healthOk = resp.isSuccessful
        val body = resp.body?.string().orEmpty()
        if (resp.isSuccessful) {
          val j = runCatching { JSONObject(body) }.getOrNull()
          val ver = j?.optString("version", "").orEmpty()
          healthDetail = if (ver.isNotBlank()) "v$ver (HTTP ${resp.code})" else "HTTP ${resp.code}"
        } else {
          healthDetail = "HTTP ${resp.code}"
        }
      }
    }.onFailure { e ->
      healthDetail = e.message ?: "Connection refused"
    }

    if (healthOk) {
      runCatching {
        val devId = CryptoVault.computeDeviceId(context)
        val docReq = Request.Builder()
          .url("$baseUrl/api/termux/doctor")
          .withLocalBridgeAuth(localSessionToken, "GET", "/api/termux/doctor", ByteArray(0), devId)
          .get()
          .build()
        localHttpClient.newCall(docReq).execute().use { resp ->
          if (resp.isSuccessful) {
            val j = JSONObject(resp.body?.string().orEmpty())
            if (j.has("allow_external_apps")) {
              externalAppsProp = j.optBoolean("allow_external_apps")
            }
            pythonVersion = j.optString("python_version", "").trim()
          }
        }
      }
    }

    val items = buildList {
      // 1. Termux installed + version
      add(
        TermuxDoctorItem(
          id = "termux_installed",
          titleVi = "1. Ứng dụng Termux (com.termux)",
          titleEn = "1. Termux App (com.termux)",
          status = if (snap.termuxInstalled) TermuxDoctorStatus.PASS else TermuxDoctorStatus.FAIL,
          detailVi = if (snap.termuxInstalled) {
            "Đã cài đặt ${snap.termuxVersionName.ifBlank { "(unknown version)" }}"
          } else {
            "Chưa cài đặt Termux trên thiết bị."
          },
          detailEn = if (snap.termuxInstalled) {
            "Installed ${snap.termuxVersionName.ifBlank { "(unknown version)" }}"
          } else {
            "Termux is not installed on this device."
          },
          fixStepsVi = "Cài đặt Termux bản chính thức từ GitHub Releases hoặc F-Droid (tránh bản Play Store cũ).",
          fixStepsEn = "Install official Termux from GitHub Releases or F-Droid (avoid outdated Play Store build).",
          fixCommand = "https://github.com/termux/termux-app/releases",
        ),
      )

      // 2. RUN_COMMAND permission
      add(
        TermuxDoctorItem(
          id = "run_command_permission",
          titleVi = "2. Quyền com.termux.permission.RUN_COMMAND",
          titleEn = "2. com.termux.permission.RUN_COMMAND Permission",
          status = when {
            !snap.termuxInstalled -> TermuxDoctorStatus.FAIL
            snap.termuxRunCommandGranted -> TermuxDoctorStatus.PASS
            else -> TermuxDoctorStatus.FAIL
          },
          detailVi = if (snap.termuxRunCommandGranted) "Đã cấp quyền thực thi lệnh Termux." else "Chưa cấp quyền RUN_COMMAND.",
          detailEn = if (snap.termuxRunCommandGranted) "RUN_COMMAND runtime permission granted." else "RUN_COMMAND permission not granted.",
          fixStepsVi = "Nhấn 'Sửa' để yêu cầu cấp quyền RUN_COMMAND từ Android hoặc bật trong Cài đặt ứng dụng > Quyền.",
          fixStepsEn = "Tap 'Fix' to request RUN_COMMAND permission or enable it in App Settings > Permissions.",
          canRequestRunCommandPermission = snap.termuxInstalled && !snap.termuxRunCommandGranted,
        ),
      )

      // 3. allow-external-apps=true
      val extStatus = when {
        !snap.termuxInstalled -> TermuxDoctorStatus.FAIL
        externalAppsProp == true -> TermuxDoctorStatus.PASS
        externalAppsProp == false -> TermuxDoctorStatus.FAIL
        else -> TermuxDoctorStatus.WARN
      }
      add(
        TermuxDoctorItem(
          id = "allow_external_apps",
          titleVi = "3. Cấu hình allow-external-apps=true",
          titleEn = "3. allow-external-apps=true in termux.properties",
          status = extStatus,
          detailVi = when (externalAppsProp) {
            true -> "Đã bật allow-external-apps=true trong ~/.termux/termux.properties."
            false -> "Chưa bật allow-external-apps=true trong ~/.termux/termux.properties."
            null -> "Không đọc trực tiếp từ sandbox Android (cần kiểm tra trong Termux hoặc qua Server cục bộ)."
          },
          detailEn = when (externalAppsProp) {
            true -> "allow-external-apps=true is enabled in ~/.termux/termux.properties."
            false -> "allow-external-apps=true is missing in ~/.termux/termux.properties."
            null -> "Cannot read Termux home directly from Android sandbox; verify in Termux or start local server."
          },
          fixStepsVi = "Mở Termux, dán lệnh sau để bật allow-external-apps=true và tải lại cấu hình:",
          fixStepsEn = "Open Termux and run this command to enable allow-external-apps=true and reload settings:",
          fixCommand = "mkdir -p ~/.termux && grep -qxF 'allow-external-apps=true' ~/.termux/termux.properties || echo 'allow-external-apps=true' >> ~/.termux/termux.properties && termux-reload-settings",
        ),
      )

      // 4. Python available
      val pyStatus = when {
        !snap.termuxInstalled -> TermuxDoctorStatus.FAIL
        pythonVersion.isNotBlank() -> TermuxDoctorStatus.PASS
        else -> TermuxDoctorStatus.WARN
      }
      add(
        TermuxDoctorItem(
          id = "python_available",
          titleVi = "4. Python 3 trong Termux",
          titleEn = "4. Python 3 Availability",
          status = pyStatus,
          detailVi = if (pythonVersion.isNotBlank()) "Sẵn sàng ($pythonVersion)" else "Chưa xác minh được Python (khởi động Vuz Server hoặc kiểm tra trong Termux).",
          detailEn = if (pythonVersion.isNotBlank()) "Available ($pythonVersion)" else "Python not verified yet (start Vuz local server or check in Termux).",
          fixStepsVi = "Cài đặt Python 3 trong Termux bằng lệnh bên dưới:",
          fixStepsEn = "Install Python 3 in Termux using the command below:",
          fixCommand = "pkg update -y && pkg install -y python && python3 --version",
        ),
      )

      // 5. Vuz local server GET /api/health
      add(
        TermuxDoctorItem(
          id = "vuz_local_server",
          titleVi = "5. Vuz Local Server (127.0.0.1)",
          titleEn = "5. Vuz Local Server (GET /api/health)",
          status = if (healthOk) TermuxDoctorStatus.PASS else TermuxDoctorStatus.WARN,
          detailVi = if (healthOk) "Đang chạy tại $baseUrl ($healthDetail)" else "Chưa kết nối được $baseUrl ($healthDetail). Sẽ dùng RUN_COMMAND dự phòng.",
          detailEn = if (healthOk) "Running at $baseUrl ($healthDetail)" else "Not reachable at $baseUrl ($healthDetail). Fallback RUN_COMMAND will be used.",
          fixStepsVi = "Chạy Vuz Local Server trong Termux để hỗ trợ JSON & stream stdout/stderr qua SSE:",
          fixStepsEn = "Start Vuz Local Server in Termux for JSON + SSE stdout/stderr streaming:",
          fixCommand = "cd ~/VuzTool-v2.1/vuz-backend && python3 vuz_server.py --host 127.0.0.1 --port 8787",
        ),
      )

      // 6. Shizuku running
      val shizukuStatus = when {
        snap.shizukuBinderAlive && snap.shizukuPermissionGranted -> TermuxDoctorStatus.PASS
        snap.shizukuInstalled -> TermuxDoctorStatus.WARN
        else -> TermuxDoctorStatus.WARN
      }
      add(
        TermuxDoctorItem(
          id = "shizuku_running",
          titleVi = "6. Dịch vụ Shizuku (ADB nâng cao)",
          titleEn = "6. Shizuku Service (Elevated ADB)",
          status = shizukuStatus,
          detailVi = when {
            snap.shizukuBinderAlive && snap.shizukuPermissionGranted -> "Đang chạy & đã cấp quyền (UID ${snap.shizukuUid})."
            snap.shizukuBinderAlive -> "Shizuku đang chạy nhưng chưa cấp quyền cho Vuz Tool."
            snap.shizukuInstalled -> "Đã cài Shizuku nhưng dịch vụ chưa khởi động."
            else -> "Chưa cài Shizuku (tùy chọn cho tác vụ ADB không root)."
          },
          detailEn = when {
            snap.shizukuBinderAlive && snap.shizukuPermissionGranted -> "Running & authorized (UID ${snap.shizukuUid})."
            snap.shizukuBinderAlive -> "Shizuku running but permission not granted."
            snap.shizukuInstalled -> "Shizuku installed but service is not started."
            else -> "Shizuku not installed (optional for non-root ADB tasks)."
          },
          fixStepsVi = "Mở ứng dụng Shizuku, khởi động dịch vụ qua Wireless Debugging rồi cấp quyền cho Vuz Tool.",
          fixStepsEn = "Open Shizuku, start the service via Wireless Debugging, then grant permission to Vuz Tool.",
          canRequestShizukuPermission = snap.shizukuBinderAlive && !snap.shizukuPermissionGranted,
        ),
      )
    }

    TermuxDoctorReport(
      checkedAtMs = System.currentTimeMillis(),
      items = items,
      localServerReachable = healthOk,
      termuxInstalled = snap.termuxInstalled,
      runCommandGranted = snap.termuxRunCommandGranted,
    )
  }

  /**
   * Executes a Termux command using the requested or prioritized execution channel:
   * 1) Local server (127.0.0.1) with X-Vuz-Session-Token & SSE streaming
   * 2) Fallback: RUN_COMMAND background Intent with PendingIntent result receiver.
   * All commands are strictly evaluated by PolicyEngine before dispatch.
   */
  suspend fun executeTermuxCommand(
    context: Context,
    command: String,
    localServerUrl: String = DEFAULT_LOCAL_SERVER_URL,
    localSessionToken: String = "",
    timeoutSec: Int = DEFAULT_TIMEOUT_SEC,
    preferredChannel: TermuxBridgeDispatchMode = TermuxBridgeDispatchMode.AUTO,
    onAudit: (target: String, details: String, severity: String) -> Unit = { _, _, _ -> },
  ): TermuxExecState = withContext(Dispatchers.IO) {
    val cleanCmd = command.trim()
    if (cleanCmd.isEmpty()) {
      return@withContext TermuxExecState(running = false, exitCode = 1, statusMessage = "Empty command")
    }

    val decision = PolicyEngine.evaluate(PolicyRequest(cleanCmd))
    if (decision.blocked) {
      onAudit("termux_bridge", "BLOCKED (${decision.tier}): ${cleanCmd.take(160)}", "ALERT")
      val blockedState = TermuxExecState(
        running = false,
        command = cleanCmd,
        stderr = decision.reasonVi,
        exitCode = 126,
        statusMessage = decision.reasonVi,
        updatedAtMs = System.currentTimeMillis(),
      )
      _execState.value = blockedState
      return@withContext blockedState
    }

    if (activeJobsCount.get() >= MAX_CONCURRENT_JOBS) {
      val busy = TermuxExecState(
        running = false,
        command = cleanCmd,
        stderr = "Đã đạt giới hạn tiến trình song song ($MAX_CONCURRENT_JOBS). Hãy dừng tiến trình đang chạy.",
        exitCode = 125,
        statusMessage = "Concurrency limit reached ($MAX_CONCURRENT_JOBS)",
        updatedAtMs = System.currentTimeMillis(),
      )
      _execState.value = busy
      return@withContext busy
    }

    activeJobsCount.incrementAndGet()
    stopRequested.set(false)
    val clampedTimeout = timeoutSec.coerceIn(1, MAX_TIMEOUT_SEC)

    try {
      val canRunCommandFallback =
        com.example.security.DistributionPolicy.allowTermuxBridge &&
          isPackageInstalled(context.packageManager, "com.termux") &&
          ContextCompat.checkSelfPermission(context, PERMISSION_TERMUX_RUN_COMMAND) == PackageManager.PERMISSION_GRANTED

      var localFailureNote: String? = null

      if (preferredChannel != TermuxBridgeDispatchMode.RUN_COMMAND_ONLY) {
        val baseUrl = if (isLocalLoopbackUrl(localServerUrl)) localServerUrl.trimEnd('/') else DEFAULT_LOCAL_SERVER_URL
        val devId = CryptoVault.computeDeviceId(context)
        val serverRes = tryExecuteViaLocalServerSse(
          baseUrl = baseUrl,
          sessionToken = localSessionToken,
          deviceId = devId,
          command = cleanCmd,
          timeoutSec = clampedTimeout,
          allowFallbackOnAuthError = (preferredChannel == TermuxBridgeDispatchMode.AUTO && canRunCommandFallback),
        )
        if (serverRes != null) {
          VuzScriptManager.observeBridgeExecResult(cleanCmd, serverRes.stdout, serverRes.stderr, serverRes.exitCode)
          onAudit(
            "termux_local_sse",
            "cmd=${cleanCmd.take(140)} exit=${serverRes.exitCode}",
            if ((serverRes.exitCode ?: 0) == 0) "INFO" else "WARN",
          )
          return@withContext serverRes
        }
        if (preferredChannel == TermuxBridgeDispatchMode.LOCAL_SSE_ONLY) {
          val msg = if (localSessionToken.isBlank()) {
            "Thiếu X-Vuz-Session-Token cho Local Server (127.0.0.1). Dán token từ ~/.vuztool/local_session_token."
          } else {
            "Không kết nối được Local Server $baseUrl/api/termux/exec."
          }
          val localOnlyErr = TermuxExecState(
            running = false,
            channel = TermuxExecChannel.LOCAL_SERVER_SSE,
            command = cleanCmd,
            stderr = msg,
            exitCode = 1,
            statusMessage = msg,
            updatedAtMs = System.currentTimeMillis(),
          )
          _execState.value = localOnlyErr
          return@withContext localOnlyErr
        }
        if (localSessionToken.isBlank()) {
          localFailureNote = "Local SSE bỏ qua (chưa nhập Session Token)"
        }
      }

      // Priority 2 (or RUN_COMMAND_ONLY): RUN_COMMAND Intent with PendingIntent callback
      val (dispatched, msg) = launchTermuxCommand(
        context = context,
        executablePath = "/data/data/com.termux/files/usr/bin/bash",
        arguments = arrayOf("-lc", cleanCmd),
        background = true,
      )
      val combinedStatus = if (dispatched && localFailureNote != null) {
        "$msg ($localFailureNote -> RUN_COMMAND)"
      } else {
        msg
      }
      val state = TermuxExecState(
        running = dispatched,
        channel = TermuxExecChannel.RUN_COMMAND_INTENT,
        command = cleanCmd,
        statusMessage = combinedStatus,
        stderr = if (dispatched) "" else combinedStatus,
        exitCode = if (dispatched) null else 1,
        updatedAtMs = System.currentTimeMillis(),
      )
      _execState.value = state
      onAudit(
        "termux_run_command",
        "dispatched=$dispatched cmd=${cleanCmd.take(140)}",
        if (dispatched) "INFO" else "WARN",
      )
      state
    } finally {
      activeJobsCount.decrementAndGet()
    }
  }

  private fun tryExecuteViaLocalServerSse(
    baseUrl: String,
    sessionToken: String,
    deviceId: String,
    command: String,
    timeoutSec: Int,
    allowFallbackOnAuthError: Boolean = false,
  ): TermuxExecState? {
    val payload = JSONObject().apply {
      put("command", command)
      put("timeout_sec", timeoutSec)
      put("max_output_bytes", MAX_OUTPUT_CHARS)
    }.toString()
    val payloadBytes = payload.toByteArray(StandardCharsets.UTF_8)

    val startReq = Request.Builder()
      .url("$baseUrl/api/termux/exec")
      .withLocalBridgeAuth(sessionToken, "POST", "/api/termux/exec", payloadBytes, deviceId)
      .post(payloadBytes.toRequestBody("application/json; charset=utf-8".toMediaType()))
      .build()

    val startResp = runCatching { localHttpClient.newCall(startReq).execute() }.getOrNull() ?: return null
    startResp.use { resp ->
      if (!resp.isSuccessful) {
        // 404 means local server doesn't have /api/termux/exec; fall back cleanly.
        if (resp.code == 404) return null
        // When AUTO mode has a valid RUN_COMMAND fallback, fall back instead of trapping user on 401/403.
        if ((resp.code == 401 || resp.code == 403) && allowFallbackOnAuthError) return null
        val errBody = resp.body?.string().orEmpty().take(400)
        val authHint = if (resp.code == 401 || resp.code == 403) {
          "\n[Gợi ý 401] Dán X-Vuz-Session-Token từ ~/.vuztool/local_session_token hoặc bật RUN_COMMAND trong Termux Doctor."
        } else {
          ""
        }
        val failState = TermuxExecState(
          running = false,
          channel = TermuxExecChannel.LOCAL_SERVER_SSE,
          command = command,
          stderr = "Local server HTTP ${resp.code}: $errBody$authHint",
          exitCode = 1,
          statusMessage = if (resp.code == 401) "Local HTTP 401 (Thiếu/sai Session Token)" else "Server error HTTP ${resp.code}",
          updatedAtMs = System.currentTimeMillis(),
        )
        _execState.value = failState
        return failState
      }

      val startJson = runCatching { JSONObject(resp.body?.string().orEmpty()) }.getOrNull() ?: return null
      val jobId = startJson.optString("job_id", "").trim()
      if (jobId.isEmpty()) return null

      activeLocalJobId = jobId
      val stdoutBuf = StringBuilder()
      val stderrBuf = StringBuilder()
      var exitCode: Int? = null
      var truncated = false

      _execState.value = TermuxExecState(
        running = true,
        channel = TermuxExecChannel.LOCAL_SERVER_SSE,
        jobId = jobId,
        command = command,
        statusMessage = "Đang stream SSE từ 127.0.0.1...",
        updatedAtMs = System.currentTimeMillis(),
      )

      val sseReq = Request.Builder()
        .url("$baseUrl/api/termux/exec/stream?job_id=$jobId")
        .withLocalBridgeAuth(sessionToken, "GET", "/api/termux/exec/stream", ByteArray(0), deviceId)
        .header("Accept", "text/event-stream")
        .get()
        .build()

      val call = localHttpClient.newCall(sseReq)
      activeHttpCall = call
      try {
        call.execute().use { sseResp ->
          val reader = sseResp.body?.byteStream()?.bufferedReader()
          if (reader != null) {
            var currentEvent = "message"
            while (!stopRequested.get()) {
              val line = reader.readLine() ?: break
              if (line.startsWith("event:")) {
                currentEvent = line.removePrefix("event:").trim()
              } else if (line.startsWith("data:")) {
                val dataRaw = line.removePrefix("data:").trim()
                val evJson = runCatching { JSONObject(dataRaw) }.getOrNull()
                if (evJson != null) {
                  val chunk = evJson.optString("chunk", "")
                  when (currentEvent) {
                    "stdout" -> if (appendCapped(stdoutBuf, chunk)) truncated = true
                    "stderr" -> if (appendCapped(stderrBuf, chunk)) truncated = true
                    "done" -> {
                      exitCode = evJson.optInt("exit_code", 0)
                      if (evJson.optBoolean("truncated", false)) truncated = true
                    }
                  }
                  _execState.value = TermuxExecState(
                    running = exitCode == null && !stopRequested.get(),
                    channel = TermuxExecChannel.LOCAL_SERVER_SSE,
                    jobId = jobId,
                    command = command,
                    stdout = stdoutBuf.toString(),
                    stderr = stderrBuf.toString(),
                    exitCode = exitCode,
                    truncated = truncated,
                    statusMessage = if (exitCode != null) "Hoàn tất (exit $exitCode)" else "Đang chạy...",
                    updatedAtMs = System.currentTimeMillis(),
                  )
                  if (currentEvent == "done") break
                }
              }
            }
          }
        }
      } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        if (stopRequested.get()) {
          stderrBuf.append("\n[Stopped by user]")
          exitCode = 130
        } else {
          com.example.security.VuzLogger.w("TermuxBridge", "Local SSE stream interrupted", e)
          stderrBuf.append("\n[SSE interrupted: ${com.example.security.VuzLogger.redact(e.message ?: e.javaClass.simpleName)}]")
          if (exitCode == null) exitCode = 1
        }
      } finally {
        activeHttpCall = null
        activeLocalJobId = null
      }

      val finalState = TermuxExecState(
        running = false,
        channel = TermuxExecChannel.LOCAL_SERVER_SSE,
        jobId = jobId,
        command = command,
        stdout = stdoutBuf.toString(),
        stderr = stderrBuf.toString(),
        exitCode = exitCode ?: if (stopRequested.get()) 130 else 0,
        truncated = truncated,
        statusMessage = if (stopRequested.get()) "Đã dừng tiến trình" else "Hoàn tất (exit ${exitCode ?: 0})",
        updatedAtMs = System.currentTimeMillis(),
      )
      _execState.value = finalState
      return finalState
    }
  }

  fun stopActiveExecution(
    localServerUrl: String = DEFAULT_LOCAL_SERVER_URL,
    localSessionToken: String = "",
    deviceId: String = "ANDROID",
  ) {
    stopRequested.set(true)
    activeHttpCall?.cancel()
    val jobId = activeLocalJobId
    if (!jobId.isNullOrBlank() && isLocalLoopbackUrl(localServerUrl)) {
      val baseUrl = localServerUrl.trimEnd('/')
      val bodyBytes = JSONObject().put("job_id", jobId).toString().toByteArray(StandardCharsets.UTF_8)
      val req = Request.Builder()
        .url("$baseUrl/api/termux/stop")
        .withLocalBridgeAuth(localSessionToken, "POST", "/api/termux/stop", bodyBytes, deviceId)
        .post(bodyBytes.toRequestBody("application/json; charset=utf-8".toMediaType()))
        .build()
      runCatching { localHttpClient.newCall(req).execute().close() }
    }
    _execState.value = _execState.value.copy(
      running = false,
      exitCode = 130,
      statusMessage = "Đã dừng theo yêu cầu người dùng",
      updatedAtMs = System.currentTimeMillis(),
    )
  }

  internal fun Request.Builder.withLocalBridgeAuth(
    sessionToken: String,
    method: String,
    path: String,
    bodyBytes: ByteArray,
    deviceId: String,
  ): Request.Builder {
    val tok = sessionToken.trim()
    if (tok.isEmpty()) return this
    val ts = (System.currentTimeMillis() / 1000L).toString()
    val nonceBytes = ByteArray(12).also { rng.nextBytes(it) }
    val nonce = nonceBytes.joinToString("") { "%02x".format(it) }
    val bodySha = MessageDigest.getInstance("SHA-256").digest(bodyBytes).joinToString("") { "%02x".format(it) }
    val canonical = "${method.uppercase()}\n$path\n$ts\n$nonce\n$bodySha"
    val mac = Mac.getInstance("HmacSHA256").apply {
      init(SecretKeySpec(tok.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
    }
    val sig = mac.doFinal(canonical.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
    header("X-Vuz-Session-Token", tok)
    header("X-Vuz-Device-Id", deviceId.ifBlank { "ANDROID" })
    header("X-Vuz-Timestamp", ts)
    header("X-Vuz-Nonce", nonce)
    header("X-Vuz-Signature", sig)
    return this
  }

  private fun appendCapped(sb: StringBuilder, chunk: String): Boolean {
    if (chunk.isEmpty()) return false
    val remaining = MAX_OUTPUT_CHARS - sb.length
    if (remaining <= 0) return true
    if (chunk.length <= remaining) {
      sb.append(chunk)
      return false
    }
    sb.append(chunk.substring(0, remaining))
    return true
  }

  /**
   * Dispatches a command to Termux via com.termux.RUN_COMMAND (Play-friendly explicit Intent).
   * Enforces PolicyEngine & executable allowlist before dispatch and attaches PendingIntent callback.
   */
  fun launchTermuxCommand(
    context: Context,
    executablePath: String = "/data/data/com.termux/files/usr/bin/bash",
    arguments: Array<String> = arrayOf("-lc", "vuz --diag"),
    background: Boolean = false,
    openTermuxOnFailure: Boolean = false,
  ): Pair<Boolean, String> {
    if (!isPackageInstalled(context.packageManager, "com.termux")) {
      return false to "Termux (com.termux) chưa được cài đặt trên thiết bị."
    }
    if (!isAllowedExecutablePath(executablePath)) {
      return false to "Bị chặn: Đường dẫn thực thi không nằm trong allowlist ($executablePath)."
    }
    val isSecretSetEnv = executablePath.endsWith("/vzbot-config") &&
      arguments.size >= 3 &&
      arguments[0] == "setenv"
    val safeArgsDisplay = if (isSecretSetEnv) {
      "setenv ${arguments[1]} ***"
    } else {
      arguments.joinToString(" ")
    }
    val cmdSummary = if (isSecretSetEnv) {
      "vzbot-config setenv ${arguments[1]}"
    } else if (arguments.size >= 2 && arguments[0] == "-lc") {
      arguments.drop(1).joinToString(" ")
    } else {
      "${executablePath.substringAfterLast('/')} ${arguments.joinToString(" ")}".trim()
    }
    val decision = PolicyEngine.evaluate(PolicyRequest(cmdSummary))
    if (decision.blocked) {
      return false to decision.reasonVi
    }
    val hasPermission = ContextCompat.checkSelfPermission(
      context,
      PERMISSION_TERMUX_RUN_COMMAND,
    ) == PackageManager.PERMISSION_GRANTED
    if (!hasPermission) {
      return false to "Thiếu quyền com.termux.permission.RUN_COMMAND. Vui lòng cấp quyền trong Termux Doctor."
    }

    return runCatching {
      val nonceBytes = ByteArray(16).also { rng.nextBytes(it) }
      val nonce = nonceBytes.joinToString("") { "%02x".format(it) }
      pendingNonces.add(nonce)

      val callbackIntent = Intent(context, TermuxCommandResultReceiver::class.java).apply {
        setPackage(context.packageName)
        putExtra(TermuxCommandResultReceiver.EXTRA_BRIDGE_NONCE, nonce)
      }
      val flags = PendingIntent.FLAG_UPDATE_CURRENT or
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
      val reqCode = nonce.hashCode() and 0x7FFFFFFF
      val pendingIntent = PendingIntent.getBroadcast(context, reqCode, callbackIntent, flags)

      val intent = Intent("com.termux.RUN_COMMAND").apply {
        setClassName("com.termux", "com.termux.app.RunCommandService")
        putExtra("com.termux.RUN_COMMAND_PATH", executablePath)
        putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arguments)
        putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
        putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
        putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
        putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pendingIntent)
      }
      // Termux docs recommend startService() first to avoid ForegroundServiceDidNotStartInTimeException
      // on MIUI/HyperOS/Android 12+ when RunCommandService executes a short background command.
      try {
        context.startService(intent)
      } catch (startEx: Exception) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          context.startForegroundService(intent)
        } else {
          throw startEx
        }
      }
      true to "Đã gửi lệnh sang Termux Bridge: ${safeArgsDisplay.ifBlank { executablePath.substringAfterLast('/') }}"
    }.getOrElse { err ->
      if (openTermuxOnFailure) {
        runCatching {
          val launch = context.packageManager.getLaunchIntentForPackage("com.termux")
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          if (launch != null) context.startActivity(launch)
        }
      }
      false to "Termux từ chối lệnh nền (${err.javaClass.simpleName}). Hãy kiểm tra allow-external-apps=true, tắt tối ưu pin cho Termux, và đảm bảo đã mở Termux ít nhất 1 lần."
    }
  }

  fun consumePendingNonce(nonce: String): Boolean {
    if (nonce.isBlank()) return false
    return pendingNonces.remove(nonce)
  }

  fun onTermuxPendingIntentResult(
    stdout: String,
    stderr: String,
    exitCode: Int,
    errCode: Int,
    errMsg: String,
  ) {
    val combinedErr = buildString {
      if (stderr.isNotBlank()) append(stderr.take(MAX_OUTPUT_CHARS))
      if (errCode != 0 || errMsg.isNotBlank()) {
        if (isNotEmpty()) append("\n")
        append("Termux err=$errCode $errMsg".trim())
      }
    }
    val truncated = stdout.length > MAX_OUTPUT_CHARS || combinedErr.length > MAX_OUTPUT_CHARS
    _execState.value = _execState.value.copy(
      running = false,
      channel = TermuxExecChannel.RUN_COMMAND_INTENT,
      stdout = stdout.take(MAX_OUTPUT_CHARS),
      stderr = combinedErr.take(MAX_OUTPUT_CHARS),
      exitCode = exitCode,
      truncated = truncated,
      statusMessage = if (exitCode == 0 && errCode == 0) "Hoàn tất qua RUN_COMMAND (exit 0)" else "Hoàn tất (exit $exitCode)",
      updatedAtMs = System.currentTimeMillis(),
    )
    VuzScriptManager.observeBridgeExecResult(
      command = _execState.value.command,
      stdout = stdout.take(MAX_OUTPUT_CHARS),
      stderr = combinedErr.take(MAX_OUTPUT_CHARS),
      exitCode = exitCode,
    )
  }

  /**
   * Probes the currently installed Termux `vuz` version via RUN_COMMAND (`vuz --version`).
   */
  fun probeInstalledVuzVersion(
    context: Context,
    onAudit: (target: String, details: String, severity: String) -> Unit = { _, _, _ -> },
  ): Pair<Boolean, String> {
    if (!com.example.security.DistributionPolicy.allowTermuxBridge) {
      return false to "Bản Store không hỗ trợ Termux RUN_COMMAND."
    }
    VuzScriptManager.refreshBundledMetadata(context)
    val (dispatched, msg) = launchTermuxCommand(
      context = context,
      executablePath = "/data/data/com.termux/files/usr/bin/bash",
      arguments = arrayOf("-lc", "vuz --version"),
      background = true,
    )
    _execState.value = TermuxExecState(
      running = dispatched,
      channel = TermuxExecChannel.RUN_COMMAND_INTENT,
      command = "vuz --version",
      statusMessage = msg,
      stderr = if (dispatched) "" else msg,
      exitCode = if (dispatched) null else 1,
      updatedAtMs = System.currentTimeMillis(),
    )
    onAudit("vuz_cli_probe", "dispatched=$dispatched", if (dispatched) "INFO" else "WARN")
    return dispatched to msg
  }

  internal fun buildVerifiedVuzUpdateIntent(
    context: Context,
    asset: BundledVuzAsset,
    installerStdin: String,
    nonce: String,
  ): Intent {
    val callbackIntent = Intent(context, TermuxCommandResultReceiver::class.java).apply {
      setPackage(context.packageName)
      putExtra(TermuxCommandResultReceiver.EXTRA_BRIDGE_NONCE, nonce)
    }
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    val reqCode = nonce.hashCode() and 0x7FFFFFFF
    val pendingIntent = PendingIntent.getBroadcast(context, reqCode, callbackIntent, flags)

    return Intent("com.termux.RUN_COMMAND").apply {
      setClassName("com.termux", "com.termux.app.RunCommandService")
      putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/python3")
      putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-"))
      putExtra("com.termux.RUN_COMMAND_STDIN", installerStdin)
      putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
      putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
      putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
      putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pendingIntent)
    }
  }

  /**
   * Updates `/data/data/com.termux/files/usr/bin/vuz` via Termux RUN_COMMAND using a two-stage
   * SHA-256 verification: verified in Kotlin against `assets/vuz_meta.json`, then recomputed in
   * Termux Python 3 via STDIN before atomic `os.replace`. Never writes target on SHA-256 mismatch.
   */
  fun dispatchVerifiedVuzScriptUpdate(
    context: Context,
    onAudit: (target: String, details: String, severity: String) -> Unit = { _, _, _ -> },
  ): Pair<Boolean, String> {
    if (!com.example.security.DistributionPolicy.allowTermuxBridge) {
      return false to "Bản Store không hỗ trợ cập nhật qua Termux RUN_COMMAND."
    }
    if (!isPackageInstalled(context.packageManager, "com.termux")) {
      return false to "Termux (com.termux) chưa được cài đặt trên thiết bị."
    }
    val hasPermission = ContextCompat.checkSelfPermission(
      context,
      PERMISSION_TERMUX_RUN_COMMAND,
    ) == PackageManager.PERMISSION_GRANTED
    if (!hasPermission) {
      return false to "Thiếu quyền com.termux.permission.RUN_COMMAND. Hãy cấp quyền trong Setup Center / Termux Doctor."
    }

    val assetResult = VuzScriptManager.loadAndVerifyBundledAsset(context)
    val asset = assetResult.getOrElse { err ->
      onAudit("vuz_cli_update", "BLOCKED asset verification failed: ${err.message}", "ALERT")
      return false to "Lỗi xác thực SHA-256 gói vuz trong app: ${err.message}"
    }
    val stdinScript = VuzScriptManager.buildVerifiedInstallerStdin(
      scriptBytes = asset.scriptBytes,
      expectedSha256 = asset.sha256,
      expectedVersion = asset.version,
      targetPath = asset.targetPath,
    ).getOrElse { err ->
      onAudit("vuz_cli_update", "BLOCKED installer build failed: ${err.message}", "ALERT")
      return false to "Không thể tạo trình cài đặt SHA-256: ${err.message}"
    }

    return runCatching {
      val nonceBytes = ByteArray(16).also { rng.nextBytes(it) }
      val nonce = nonceBytes.joinToString("") { "%02x".format(it) }
      pendingNonces.add(nonce)

      val intent = buildVerifiedVuzUpdateIntent(context, asset, stdinScript, nonce)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        try {
          context.startForegroundService(intent)
        } catch (_: Exception) {
          context.startService(intent)
        }
      } else {
        context.startService(intent)
      }
      val statusMsg = "Đang cập nhật vuz v${asset.version} qua RUN_COMMAND (SHA-256: ${asset.sha256.take(12)}...)"
      _execState.value = TermuxExecState(
        running = true,
        channel = TermuxExecChannel.RUN_COMMAND_INTENT,
        command = "vuz-update v${asset.version}",
        statusMessage = statusMsg,
        updatedAtMs = System.currentTimeMillis(),
      )
      onAudit("vuz_cli_update", "Dispatched verified vuz v${asset.version} sha256=${asset.sha256}", "INFO")
      true to statusMsg
    }.getOrElse { err ->
      onAudit("vuz_cli_update", "Dispatch failed: ${err.message}", "WARN")
      false to "Không gửi được lệnh cập nhật sang Termux (hãy bật allow-external-apps=true): ${err.message}"
    }
  }

  /**
   * Probes the currently installed Termux `vuzbot` version via RUN_COMMAND (`vuz --bot-version --json`).
   */
  fun probeInstalledVuzBotVersion(
    context: Context,
    onAudit: (target: String, details: String, severity: String) -> Unit = { _, _, _ -> },
  ): Pair<Boolean, String> {
    if (!com.example.security.DistributionPolicy.allowTermuxBridge) {
      return false to "Bản Store không hỗ trợ Termux RUN_COMMAND."
    }
    VuzScriptManager.refreshBundledMetadata(context)
    val (dispatched, msg) = launchTermuxCommand(
      context = context,
      executablePath = "/data/data/com.termux/files/usr/bin/bash",
      arguments = arrayOf("-lc", "vuz --bot-version --json"),
      background = true,
    )
    _execState.value = TermuxExecState(
      running = dispatched,
      channel = TermuxExecChannel.RUN_COMMAND_INTENT,
      command = "vuz --bot-version --json",
      statusMessage = msg,
      stderr = if (dispatched) "" else msg,
      exitCode = if (dispatched) null else 1,
      updatedAtMs = System.currentTimeMillis(),
    )
    onAudit("vuzbot_probe", "dispatched=$dispatched", if (dispatched) "INFO" else "WARN")
    return dispatched to msg
  }

  /**
   * Installs or updates `/data/data/com.termux/files/usr/bin/vuzbot` via Termux RUN_COMMAND
   * with two-stage SHA-256 verification.
   */
  fun dispatchVerifiedVuzBotUpdate(
    context: Context,
    onAudit: (target: String, details: String, severity: String) -> Unit = { _, _, _ -> },
  ): Pair<Boolean, String> {
    val botAsset = VuzScriptManager.loadAndVerifyBundledBotAsset(context).getOrElse { err ->
      onAudit("vuzbot_update", "BLOCKED asset verification failed: ${err.message}", "ALERT")
      return false to "Lỗi xác thực SHA-256 VuzBot trong app: ${err.message}"
    }
    return dispatchVerifiedStdinItems(
      context = context,
      items = listOf(botAsset),
      commandLabel = "vuzbot-update v${botAsset.version}",
      successLabel = "Đang cập nhật VuzBot v${botAsset.version} qua RUN_COMMAND (SHA-256: ${botAsset.sha256.take(12)}...)",
      auditTarget = "vuzbot_update",
      onAudit = onAudit,
    )
  }

  /**
   * Atomically updates `vuz`, `vuzbot`, and optional `py_tools` (`lt_ultra.py`, `net_probe.py`,
   * `sys_watchdog.py`, `hash_vault.py`) via RUN_COMMAND after SHA-256 checks on every item.
   */
  fun dispatchVerifiedBundleUpdate(
    context: Context,
    includePyTools: Boolean = true,
    onAudit: (target: String, details: String, severity: String) -> Unit = { _, _, _ -> },
  ): Pair<Boolean, String> {
    val vuzAsset = VuzScriptManager.loadAndVerifyBundledAsset(context).getOrElse { err ->
      return false to "Lỗi xác thực SHA-256 vuz: ${err.message}"
    }
    val botAsset = VuzScriptManager.loadAndVerifyBundledBotAsset(context).getOrElse { err ->
      return false to "Lỗi xác thực SHA-256 vuzbot: ${err.message}"
    }
    val items = mutableListOf(vuzAsset, botAsset)
    if (includePyTools) {
      val pyPairs = VuzScriptManager.loadAndVerifyBundledPyTools(context).getOrElse { err ->
        return false to "Lỗi xác thực SHA-256 py_tools: ${err.message}"
      }
      items.addAll(pyPairs.map { it.second })
    }
    return dispatchVerifiedStdinItems(
      context = context,
      items = items,
      commandLabel = "vuz-bundle-update (${items.size} files)",
      successLabel = "Đang đồng bộ ${items.size} thành phần (vuz + VuzBot + Py Tools) qua SHA-256...",
      auditTarget = "vuz_bundle_update",
      onAudit = onAudit,
    )
  }

  /**
   * Pushes a bundled or custom `.py` tool to `~/.vuztool/py_tools/<filename>` with SHA-256 check.
   */
  fun dispatchVerifiedPyToolInstall(
    context: Context,
    filename: String,
    scriptBytes: ByteArray,
    expectedSha256: String,
    version: String = "1.0.0",
    onAudit: (target: String, details: String, severity: String) -> Unit = { _, _, _ -> },
  ): Pair<Boolean, String> {
    if (!CustomPyToolStore.isValidPyFilename(filename)) {
      return false to "Tên file Python không hợp lệ: $filename"
    }
    val asset = BundledVuzAsset(
      packageName = filename,
      version = version,
      sha256 = expectedSha256,
      targetPath = "${VuzScriptManager.TARGET_PY_TOOLS_DIR}/$filename",
      scriptBytes = scriptBytes,
      executable = true,
    )
    return dispatchVerifiedStdinItems(
      context = context,
      items = listOf(asset),
      commandLabel = "py-tool-install $filename",
      successLabel = "Đang cài $filename sang Termux ~/.vuztool/py_tools/ (SHA-256: ${expectedSha256.take(12)}...)",
      auditTarget = "py_tool_install",
      onAudit = onAudit,
    )
  }

  /**
   * Safely exports an API key into Termux `~/.vuztool/env.sh` (`chmod 600`) via Base64 STDIN.
   * Raw secret values are never logged or placed in command-line arguments.
   */
  fun dispatchVerifiedEnvKeySync(
    context: Context,
    envVarName: String,
    rawSecret: String,
    onAudit: (target: String, details: String, severity: String) -> Unit = { _, _, _ -> },
  ): Pair<Boolean, String> {
    if (!com.example.security.DistributionPolicy.allowTermuxBridge) {
      return false to "Bản Store không hỗ trợ đồng bộ qua Termux RUN_COMMAND."
    }
    if (!isPackageInstalled(context.packageManager, "com.termux")) {
      return false to "Termux (com.termux) chưa được cài đặt trên thiết bị."
    }
    val hasPermission = ContextCompat.checkSelfPermission(
      context,
      PERMISSION_TERMUX_RUN_COMMAND,
    ) == PackageManager.PERMISSION_GRANTED
    if (!hasPermission) {
      return false to "Thiếu quyền com.termux.permission.RUN_COMMAND. Hãy cấp quyền trong Setup Center."
    }
    val stdinScript = VuzScriptManager.buildTermuxEnvExportStdin(envVarName, rawSecret).getOrElse { err ->
      return false to "Không hợp lệ: ${err.message}"
    }
    val cleanName = envVarName.trim().uppercase()
    return runCatching {
      val nonceBytes = ByteArray(16).also { rng.nextBytes(it) }
      val nonce = nonceBytes.joinToString("") { "%02x".format(it) }
      pendingNonces.add(nonce)

      val dummyAsset = BundledVuzAsset("env", "1.0.0", "0".repeat(64), "~/.vuztool/env.sh", ByteArray(0))
      val intent = buildVerifiedVuzUpdateIntent(context, dummyAsset, stdinScript, nonce)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        try {
          context.startForegroundService(intent)
        } catch (_: Exception) {
          context.startService(intent)
        }
      } else {
        context.startService(intent)
      }
      val msg = "Đang lưu $cleanName vào Termux ~/.vuztool/env.sh (chmod 600)..."
      _execState.value = TermuxExecState(
        running = true,
        channel = TermuxExecChannel.RUN_COMMAND_INTENT,
        command = "sync-env $cleanName",
        statusMessage = msg,
        updatedAtMs = System.currentTimeMillis(),
      )
      onAudit("api_key_termux_sync", "Synced env var $cleanName (value redacted)", "INFO")
      true to msg
    }.getOrElse { err ->
      onAudit("api_key_termux_sync", "Dispatch failed for $cleanName: ${err.message}", "WARN")
      false to "Không gửi được sang Termux (hãy bật allow-external-apps=true): ${err.message}"
    }
  }

  private fun dispatchVerifiedStdinItems(
    context: Context,
    items: List<BundledVuzAsset>,
    commandLabel: String,
    successLabel: String,
    auditTarget: String,
    onAudit: (target: String, details: String, severity: String) -> Unit,
  ): Pair<Boolean, String> {
    if (!com.example.security.DistributionPolicy.allowTermuxBridge) {
      return false to "Bản Store không hỗ trợ cập nhật qua Termux RUN_COMMAND."
    }
    if (!isPackageInstalled(context.packageManager, "com.termux")) {
      return false to "Termux (com.termux) chưa được cài đặt trên thiết bị."
    }
    val hasPermission = ContextCompat.checkSelfPermission(
      context,
      PERMISSION_TERMUX_RUN_COMMAND,
    ) == PackageManager.PERMISSION_GRANTED
    if (!hasPermission) {
      return false to "Thiếu quyền com.termux.permission.RUN_COMMAND. Hãy cấp quyền trong Setup Center / Termux Doctor."
    }

    val stdinScript = VuzScriptManager.buildVerifiedMultiInstallerStdin(items).getOrElse { err ->
      onAudit(auditTarget, "BLOCKED installer build failed: ${err.message}", "ALERT")
      return false to "Không thể tạo trình cài đặt SHA-256: ${err.message}"
    }

    return runCatching {
      val nonceBytes = ByteArray(16).also { rng.nextBytes(it) }
      val nonce = nonceBytes.joinToString("") { "%02x".format(it) }
      pendingNonces.add(nonce)

      val intent = buildVerifiedVuzUpdateIntent(context, items.first(), stdinScript, nonce)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        try {
          context.startForegroundService(intent)
        } catch (_: Exception) {
          context.startService(intent)
        }
      } else {
        context.startService(intent)
      }
      _execState.value = TermuxExecState(
        running = true,
        channel = TermuxExecChannel.RUN_COMMAND_INTENT,
        command = commandLabel,
        statusMessage = successLabel,
        updatedAtMs = System.currentTimeMillis(),
      )
      onAudit(auditTarget, "Dispatched $commandLabel", "INFO")
      true to successLabel
    }.getOrElse { err ->
      onAudit(auditTarget, "Dispatch failed: ${err.message}", "WARN")
      false to "Không gửi được lệnh cập nhật sang Termux (hãy bật allow-external-apps=true): ${err.message}"
    }
  }

  /**
   * Parses and strictly validates incoming vuztool://bridge?payload=... BROWSABLE deep links.
   * Rejects extra parameters, double encoding, forbidden keys (command/url/path/...),
   * non-allowlisted actions, shell metacharacters, stale timestamps (>15m), and path traversal.
   */
  fun parseBridgeDeepLinkRequest(
    uri: Uri?,
    nowMs: Long = System.currentTimeMillis(),
  ): BridgeDeepLinkRequest? {
    if (uri == null || uri.scheme != "vuztool" || uri.host != "bridge") return null
    val encodedQuery = uri.encodedQuery.orEmpty()
    if (encodedQuery.contains("%25", ignoreCase = true)) return null
    val paramNames = runCatching { uri.queryParameterNames }.getOrNull() ?: return null
    if (paramNames != setOf("payload")) return null

    val raw = uri.getQueryParameter("payload") ?: return null
    if (raw.isBlank() || raw.length > MAX_DEEP_LINK_PAYLOAD_LEN) return null

    return runCatching {
      val decoded = String(Ed25519Verifier.decodeBase64Url(raw), StandardCharsets.UTF_8)
      if (decoded.length > MAX_DEEP_LINK_PAYLOAD_LEN) return null
      val json = JSONObject(decoded)

      for (forbidden in forbiddenBridgePayloadKeys) {
        if (json.has(forbidden)) return null
      }

      val action = sanitizeUntrustedText(json.optString("action", ""))
      if (action !in ALLOWED_BRIDGE_ACTIONS) return null

      val ts = json.optLong("ts", 0L)
      if (ts <= 0L || kotlin.math.abs(nowMs - ts) > MAX_DEEP_LINK_AGE_MS) return null

      val target = sanitizeUntrustedText(json.optString("target", ""))
      if (!allowedTargetRegex.matches(target) || target.contains("..")) return null

      val rawSummary = json.optString("summary", "")
      val lowerSummary = rawSummary.lowercase()
      val dangerousSummaryMarkers = listOf(
        "&&", "||", ";", "|", "`", "$(", "\${",
        "http://", "https://", "/etc/", "/sdcard/", "/data/", "~/", "..",
      )
      if (dangerousSummaryMarkers.any { lowerSummary.contains(it) }) return null
      val summary = sanitizeUntrustedText(rawSummary).take(240)

      BridgeDeepLinkRequest(
        action = action,
        target = target,
        summary = summary,
        timestampMs = ts,
      )
    }.getOrNull()
  }

  fun parseBridgeDeepLink(uri: Uri?): String? {
    val req = parseBridgeDeepLinkRequest(uri) ?: return null
    return if (req.summary.isNotBlank()) "${req.action}: ${req.summary}" else req.action
  }

  private fun sanitizeUntrustedText(input: String): String {
    // Strip ANSI escape codes and control characters
    return input
      .replace(Regex("""\u001B\[[0-9;]*[A-Za-z]"""), "")
      .filter { it >= ' ' || it == '\n' }
      .trim()
  }

  private fun getPackageInfoCompat(pm: PackageManager, pkg: String) = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
    } else {
      @Suppress("DEPRECATION")
      pm.getPackageInfo(pkg, 0)
    }
  }.getOrNull()

  private fun isPackageInstalled(pm: PackageManager, pkg: String): Boolean =
    getPackageInfoCompat(pm, pkg) != null

  private fun isRootBinaryPresent(): Boolean {
    val paths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su")
    return paths.any { runCatching { File(it).exists() }.getOrDefault(false) }
  }
}
