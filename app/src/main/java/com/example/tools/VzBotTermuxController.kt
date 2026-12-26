package com.example.tools

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

/**
 * Safe Termux RUN_COMMAND bridge wrapper for controlling `termux_server/vzbot_server.py`.
 * Reuses [PrivilegeAndTermuxBridge] and passes direct executable paths + argument arrays
 * (no shell string interpolation for secrets/tokens!).
 */
object VzBotTermuxController {
  private const val TERMUX_BIN = "/data/data/com.termux/files/usr/bin"
  const val BIN_VZBOT_ON = "$TERMUX_BIN/vzbot-on"
  const val BIN_VZBOT_OFF = "$TERMUX_BIN/vzbot-off"
  const val BIN_VZBOT_STATUS = "$TERMUX_BIN/vzbot-status"
  const val BIN_VZBOT_LOGS = "$TERMUX_BIN/vzbot-logs"
  const val BIN_VZBOT_CONFIG = "$TERMUX_BIN/vzbot-config"

  val ALLOWED_ENV_KEYS = setOf("BOT_TOKEN", "ALLOWED_CHAT_IDS", "LOCAL_PORT", "LOCAL_API_SECRET")
  private val UNSAFE_VALUE_CHARS = Regex("""[\r\n\u0000]""")

  data class PermissionState(
    val termuxInstalled: Boolean,
    val runCommandGranted: Boolean,
    val ready: Boolean,
  )

  fun inspectPermission(context: Context): PermissionState {
    val installed = runCatching {
      context.packageManager.getPackageInfo("com.termux", 0)
      true
    }.getOrDefault(false)
    val granted = ContextCompat.checkSelfPermission(
      context,
      PrivilegeAndTermuxBridge.PERMISSION_TERMUX_RUN_COMMAND,
    ) == PackageManager.PERMISSION_GRANTED
    return PermissionState(
      termuxInstalled = installed,
      runCommandGranted = granted,
      ready = installed && granted,
    )
  }

  fun validateSetEnvInput(key: String, value: String): Pair<Boolean, String?> {
    val cleanKey = key.trim().uppercase()
    if (cleanKey !in ALLOWED_ENV_KEYS) {
      return false to "Khóa '$cleanKey' không nằm trong danh sách cho phép ($ALLOWED_ENV_KEYS)."
    }
    if (value.isBlank() || UNSAFE_VALUE_CHARS.containsMatchIn(value)) {
      return false to "Giá trị của $cleanKey không hợp lệ (trống hoặc chứa ký tự xuống dòng)."
    }
    if (cleanKey == "LOCAL_API_SECRET" && value.trim().length < 16) {
      return false to "LOCAL_API_SECRET tối thiểu 16 ký tự."
    }
    if (cleanKey == "LOCAL_PORT") {
      val port = value.trim().toIntOrNull()
      if (port == null || port !in 1024..65535 || port == 20128) {
        return false to "LOCAL_PORT phải từ 1024–65535 và khác 20128."
      }
    }
    return true to null
  }

  fun startServer(context: Context): Pair<Boolean, String> {
    val perm = inspectPermission(context)
    if (!perm.termuxInstalled) return false to "Chưa cài đặt Termux (com.termux)."
    if (!perm.runCommandGranted) return false to "Chưa cấp quyền Termux RUN_COMMAND."
    return PrivilegeAndTermuxBridge.launchTermuxCommand(
      context = context,
      executablePath = BIN_VZBOT_ON,
      arguments = emptyArray(),
      background = true,
    )
  }

  fun stopServer(context: Context): Pair<Boolean, String> {
    val perm = inspectPermission(context)
    if (!perm.termuxInstalled) return false to "Chưa cài đặt Termux (com.termux)."
    if (!perm.runCommandGranted) return false to "Chưa cấp quyền Termux RUN_COMMAND."
    return PrivilegeAndTermuxBridge.launchTermuxCommand(
      context = context,
      executablePath = BIN_VZBOT_OFF,
      arguments = emptyArray(),
      background = true,
    )
  }

  suspend fun restartServerSuspend(context: Context, pauseMs: Long = 1300L): Pair<Boolean, String> {
    val perm = inspectPermission(context)
    if (!perm.termuxInstalled) return false to "Chưa cài đặt Termux (com.termux)."
    if (!perm.runCommandGranted) return false to "Chưa cấp quyền Termux RUN_COMMAND."
    stopServer(context)
    kotlinx.coroutines.delay(pauseMs.coerceIn(500L, 4000L))
    return startServer(context)
  }

  fun restartServer(context: Context): Pair<Boolean, String> {
    val perm = inspectPermission(context)
    if (!perm.termuxInstalled) return false to "Chưa cài đặt Termux (com.termux)."
    if (!perm.runCommandGranted) return false to "Chưa cấp quyền Termux RUN_COMMAND."
    // Avoid `bash -lc "vzbot-off && sleep 1 && vzbot-on"` which PolicyEngine rejects.
    val off = stopServer(context)
    val on = startServer(context)
    return if (on.first) {
      true to "Đã gửi lệnh tắt & bật lại VzBot server."
    } else {
      false to (if (!off.first) off.second else on.second)
    }
  }

  fun checkStatus(context: Context): Pair<Boolean, String> {
    val perm = inspectPermission(context)
    if (!perm.termuxInstalled) return false to "Chưa cài đặt Termux (com.termux)."
    if (!perm.runCommandGranted) return false to "Chưa cấp quyền Termux RUN_COMMAND."
    return PrivilegeAndTermuxBridge.launchTermuxCommand(
      context = context,
      executablePath = BIN_VZBOT_STATUS,
      arguments = emptyArray(),
      background = true,
    )
  }

  fun fetchLogs(context: Context, lines: Int = 50): Pair<Boolean, String> {
    val perm = inspectPermission(context)
    if (!perm.termuxInstalled) return false to "Chưa cài đặt Termux (com.termux)."
    if (!perm.runCommandGranted) return false to "Chưa cấp quyền Termux RUN_COMMAND."
    return PrivilegeAndTermuxBridge.launchTermuxCommand(
      context = context,
      executablePath = BIN_VZBOT_LOGS,
      arguments = arrayOf(lines.coerceIn(1, 500).toString()),
      background = true,
    )
  }

  /**
   * Pushes one env key/value into Termux `.env` via direct exec of `vzbot-config setenv KEY VALUE`
   * (zero shell interpolation so secrets cannot inject commands).
   */
  fun setEnv(context: Context, key: String, value: String): Pair<Boolean, String> {
    val (ok, err) = validateSetEnvInput(key, value)
    if (!ok) return false to (err ?: "Invalid input")
    val perm = inspectPermission(context)
    if (!perm.termuxInstalled) return false to "Chưa cài đặt Termux (com.termux)."
    if (!perm.runCommandGranted) return false to "Chưa cấp quyền Termux RUN_COMMAND."
    val cleanKey = key.trim().uppercase()
    return PrivilegeAndTermuxBridge.launchTermuxCommand(
      context = context,
      executablePath = BIN_VZBOT_CONFIG,
      arguments = arrayOf("setenv", cleanKey, value.trim()),
      background = true,
    )
  }
}
