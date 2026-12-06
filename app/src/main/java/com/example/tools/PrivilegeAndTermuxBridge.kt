package com.example.tools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.security.Ed25519Verifier
import rikka.shizuku.Shizuku
import java.io.File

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
)

object PrivilegeAndTermuxBridge {

  fun inspectPrivileges(context: Context): PrivilegeStatusSnapshot {
    val pm = context.packageManager
    val shizukuInstalled = isPackageInstalled(pm, "moe.shizuku.privileged.api")
    val termuxInstalled = isPackageInstalled(pm, "com.termux")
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
   * Dispatches a command to Termux via com.termux.RUN_COMMAND (Play-friendly explicit Intent).
   * Note: Termux requires `allow-external-apps=true` in ~/.termux/termux.properties.
   */
  fun launchTermuxCommand(
    context: Context,
    executablePath: String = "/data/data/com.termux/files/usr/bin/bash",
    arguments: Array<String> = arrayOf("-lc", "vuz --diag"),
    background: Boolean = false,
  ): Pair<Boolean, String> {
    if (!isPackageInstalled(context.packageManager, "com.termux")) {
      return false to "Termux (com.termux) chưa được cài đặt trên thiết bị."
    }
    return runCatching {
      val intent = Intent("com.termux.RUN_COMMAND").apply {
        setClassName("com.termux", "com.termux.app.RunCommandService")
        putExtra("com.termux.RUN_COMMAND_PATH", executablePath)
        putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arguments)
        putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
        putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
        putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
      true to "Đã gửi lệnh sang Termux Bridge: ${arguments.joinToString(" ")}"
    }.getOrElse { err ->
      // Fallback: open Termux app directly so user can run `vuz` if background start was restricted
      runCatching {
        val launch = context.packageManager.getLaunchIntentForPackage("com.termux")
          ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (launch != null) context.startActivity(launch)
      }
      false to "Termux chưa bật allow-external-apps=true hoặc hạn chế nền: ${err.message}"
    }
  }

  fun parseBridgeDeepLink(uri: Uri?): String? {
    if (uri == null || uri.scheme != "vuztool" || uri.host != "bridge") return null
    val raw = uri.getQueryParameter("payload") ?: return null
    return runCatching {
      String(Ed25519Verifier.decodeBase64Url(raw), Charsets.UTF_8)
    }.getOrNull()
  }

  private fun isPackageInstalled(pm: PackageManager, pkg: String): Boolean {
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
      } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(pkg, 0)
      }
      true
    }.getOrDefault(false)
  }

  private fun isRootBinaryPresent(): Boolean {
    val paths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su")
    return paths.any { runCatching { File(it).exists() }.getOrDefault(false) }
  }
}
