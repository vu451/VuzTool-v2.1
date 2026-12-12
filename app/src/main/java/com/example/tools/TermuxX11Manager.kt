package com.example.tools

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.example.data.model.AppLanguage
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

data class X11DoctorSnapshot(
  val termuxInstalled: Boolean,
  val termuxVersion: String,
  val termuxInstallerPackage: String,
  val isPlayStoreTermux: Boolean,
  val termuxX11Installed: Boolean,
  val termuxX11Version: String,
  val runCommandGranted: Boolean,
  val freeStorageMb: Long,
  val supportedAbis: List<String>,
  val primaryAbi: String,
  val items: List<TermuxDoctorItem>,
)

data class X11DesktopProfile(
  val id: String,
  val nameVi: String,
  val nameEn: String,
  val descVi: String,
  val descEn: String,
  val packagesLabel: String,
  val estimatedSizeMb: Int,
  val estimatedEtaMin: Int,
  val installCommand: String,
  val launchCommand: String,
)

data class X11LaunchPlan(
  val profileId: String,
  val title: String,
  val command: String,
  val scriptSha256: String,
  val policyDecision: PolicyDecision,
)

data class X11Preset(
  val id: String,
  val titleVi: String,
  val titleEn: String,
  val descVi: String,
  val descEn: String,
  val command: String,
  val isCustom: Boolean = false,
)

object TermuxX11Manager {

  const val PKG_TERMUX = "com.termux"
  const val PKG_TERMUX_X11 = "com.termux.x11"
  const val PLAY_STORE_INSTALLER = "com.android.vending"
  const val MIN_RECOMMENDED_FREE_MB = 2048L
  const val TERMUX_X11_RELEASES_URL = "https://github.com/termux/termux-x11/releases"
  const val TERMUX_GITHUB_RELEASES_URL = "https://github.com/termux/termux-app/releases"

  private const val PREF_NAME = "vuz_x11_desktop_prefs"
  private const val KEY_CUSTOM_PRESETS = "custom_presets_json"

  val profiles: List<X11DesktopProfile> = listOf(
    X11DesktopProfile(
      id = "x11_base",
      nameVi = "Nền tảng Termux:X11",
      nameEn = "Termux:X11 Base Runtime",
      descVi = "Kho x11-repo + termux-x11-nightly + dbus để chạy giao diện đồ họa tốc độ cao.",
      descEn = "x11-repo + termux-x11-nightly + dbus runtime for hardware-accelerated X11 display.",
      packagesLabel = "x11-repo, termux-x11-nightly, dbus",
      estimatedSizeMb = 85,
      estimatedEtaMin = 1,
      installCommand = "pkg install -y x11-repo && pkg install -y termux-x11-nightly dbus",
      launchCommand = "termux-x11 :0",
    ),
    X11DesktopProfile(
      id = "xfce4_desktop",
      nameVi = "Desktop XFCE4 Đầy Đủ",
      nameEn = "XFCE4 Full Desktop",
      descVi = "Môi trường desktop nhẹ, ổn định kèm trình quản lý tệp & cửa sổ đầy đủ.",
      descEn = "Lightweight, stable desktop environment with file manager and xfce4-terminal.",
      packagesLabel = "xfce4, xfce4-terminal, dbus, termux-x11-nightly",
      estimatedSizeMb = 320,
      estimatedEtaMin = 3,
      installCommand = "pkg install -y x11-repo && pkg install -y termux-x11-nightly xfce4 xfce4-terminal dbus",
      launchCommand = "termux-x11 :0 && dbus-launch --exit-with-session startxfce4",
    ),
    X11DesktopProfile(
      id = "lxqt_desktop",
      nameVi = "Desktop LXQt Siêu Nhẹ",
      nameEn = "LXQt Ultra-Light Desktop",
      descVi = "Tiết kiệm RAM cho máy cấu hình vừa, khởi động nhanh trên Termux:X11.",
      descEn = "Low-RAM desktop optimized for mid-range devices on Termux:X11.",
      packagesLabel = "lxqt, qterminal, dbus, termux-x11-nightly",
      estimatedSizeMb = 280,
      estimatedEtaMin = 3,
      installCommand = "pkg install -y x11-repo && pkg install -y termux-x11-nightly lxqt qterminal dbus",
      launchCommand = "termux-x11 :0 && dbus-launch --exit-with-session startlxqt",
    ),
    X11DesktopProfile(
      id = "vnc_tiger",
      nameVi = "TigerVNC Dự Phòng",
      nameEn = "TigerVNC Fallback",
      descVi = "Dùng khi thiết bị không tương thích X11 trực tiếp; mở qua VNC client 127.0.0.1:5901.",
      descEn = "Fallback VNC display server for 127.0.0.1:5901 VNC viewers.",
      packagesLabel = "tigervnc, xorg-xauth",
      estimatedSizeMb = 110,
      estimatedEtaMin = 1,
      installCommand = "pkg install -y x11-repo && pkg install -y tigervnc",
      launchCommand = "vncserver :1 -localhost yes",
    ),
    X11DesktopProfile(
      id = "code_server_dev",
      nameVi = "VS Code Web (code-server)",
      nameEn = "VS Code Web (code-server)",
      descVi = "IDE VS Code chạy trên 127.0.0.1:8080, mở trực tiếp bằng trình duyệt hoặc WebView.",
      descEn = "Browser-based VS Code IDE on 127.0.0.1:8080.",
      packagesLabel = "nodejs-lts, code-server, git",
      estimatedSizeMb = 260,
      estimatedEtaMin = 3,
      installCommand = "pkg install -y nodejs-lts git && npm install -g code-server",
      launchCommand = "code-server --bind-addr 127.0.0.1:8080 --auth none",
    ),
    X11DesktopProfile(
      id = "full_dev_suite",
      nameVi = "Bộ Dev Python/Node/Git/Clang",
      nameEn = "Full Dev Toolchain (Py/Node/Git/Clang)",
      descVi = "Đầy đủ trình biên dịch C/C++, Python 3, Node.js và Git cho lập trình trên Termux.",
      descEn = "Python 3, Node.js LTS, Git, and Clang toolchain.",
      packagesLabel = "python, nodejs-lts, git, clang",
      estimatedSizeMb = 410,
      estimatedEtaMin = 4,
      installCommand = "pkg update -y && pkg install -y python nodejs-lts git clang",
      launchCommand = "python3 --version && node --version && git --version",
    ),
  )

  val builtInPresets: List<X11Preset> = listOf(
    X11Preset(
      id = "preset_vscode_web",
      titleVi = "VS Code Web (127.0.0.1:8080)",
      titleEn = "VS Code Web (127.0.0.1:8080)",
      descVi = "Khởi chạy code-server chỉ gắn loopback 127.0.0.1:8080.",
      descEn = "Launch code-server bound strictly to 127.0.0.1:8080.",
      command = "code-server --bind-addr 127.0.0.1:8080 --auth none",
    ),
    X11Preset(
      id = "preset_terminal_pro",
      titleVi = "Terminal Pro (Chẩn đoán nhanh)",
      titleEn = "Terminal Pro (Quick Check)",
      descVi = "Kiểm tra nhanh môi trường Python, RAM, dung lượng và trạng thái X11.",
      descEn = "Run Vuz Termux + X11 environment health check.",
      command = "vuz --x11-status --json",
    ),
    X11Preset(
      id = "preset_xfce_desktop",
      titleVi = "Full XFCE Desktop (X11)",
      titleEn = "Full XFCE Desktop (X11)",
      descVi = "Khởi động Termux:X11 :0 cùng XFCE4 + dbus.",
      descEn = "Start Termux:X11 display :0 with XFCE4 session.",
      command = "termux-x11 :0 && dbus-launch --exit-with-session startxfce4",
    ),
  )

  fun inspectDesktopEnvironment(
    context: Context,
    baseReport: TermuxDoctorReport? = null,
  ): X11DoctorSnapshot {
    val pm = context.packageManager
    val termuxPkg = getPackageInfoCompat(pm, PKG_TERMUX)
    val x11Pkg = getPackageInfoCompat(pm, PKG_TERMUX_X11)
    val termuxInstalled = termuxPkg != null
    val x11Installed = x11Pkg != null
    val installerPkg = if (termuxInstalled) readInstallerPackage(pm, PKG_TERMUX) else ""
    val isPlayStore = installerPkg == PLAY_STORE_INSTALLER
    val runCmdGranted = baseReport?.runCommandGranted ?: PrivilegeAndTermuxBridge.inspectPrivileges(context).termuxRunCommandGranted

    val freeMb = readFreeInternalStorageMb()
    val abis = Build.SUPPORTED_ABIS?.toList().orEmpty().ifEmpty { listOf("unknown") }
    val primaryAbi = abis.firstOrNull().orEmpty().ifBlank { "unknown" }

    val items = buildList {
      add(
        TermuxDoctorItem(
          id = "x11_termux_source",
          titleVi = "A. Termux chính thức & nguồn cài đặt",
          titleEn = "A. Termux & Install Source",
          status = when {
            !termuxInstalled -> TermuxDoctorStatus.FAIL
            isPlayStore -> TermuxDoctorStatus.WARN
            else -> TermuxDoctorStatus.PASS
          },
          detailVi = when {
            !termuxInstalled -> "Chưa cài đặt com.termux."
            isPlayStore -> "Phát hiện cài từ Play Store (${termuxPkg?.versionName.orEmpty()}) — bản cũ dễ lỗi X11/kho gói!"
            else -> "Đã cài ${termuxPkg?.versionName.orEmpty()} (nguồn: ${installerPkg.ifBlank { "sideload/F-Droid" }})."
          },
          detailEn = when {
            !termuxInstalled -> "com.termux is not installed."
            isPlayStore -> "Installed from Play Store (${termuxPkg?.versionName.orEmpty()}) — outdated repo/X11 issues!"
            else -> "Installed ${termuxPkg?.versionName.orEmpty()} (source: ${installerPkg.ifBlank { "sideload/F-Droid" }})."
          },
          fixStepsVi = "Cài bản Termux từ GitHub Releases hoặc F-Droid để hỗ trợ kho x11-repo đầy đủ.",
          fixStepsEn = "Install Termux from GitHub Releases or F-Droid for full x11-repo compatibility.",
          fixCommand = TERMUX_GITHUB_RELEASES_URL,
        ),
      )

      add(
        TermuxDoctorItem(
          id = "x11_app_installed",
          titleVi = "B. Ứng dụng Termux:X11 (com.termux.x11)",
          titleEn = "B. Termux:X11 App (com.termux.x11)",
          status = if (x11Installed) TermuxDoctorStatus.PASS else TermuxDoctorStatus.FAIL,
          detailVi = if (x11Installed) {
            "Đã cài đặt Termux:X11 ${x11Pkg?.versionName.orEmpty()}."
          } else {
            "Chưa cài Termux:X11 để hiển thị màn hình Linux GUI."
          },
          detailEn = if (x11Installed) {
            "Termux:X11 ${x11Pkg?.versionName.orEmpty()} installed."
          } else {
            "Termux:X11 is missing (required for GUI desktop)."
          },
          fixStepsVi = "Tải Termux:X11 nightly/release APK chính thức từ GitHub termux/termux-x11.",
          fixStepsEn = "Install official Termux:X11 APK from GitHub termux/termux-x11 releases.",
          fixCommand = TERMUX_X11_RELEASES_URL,
        ),
      )

      add(
        TermuxDoctorItem(
          id = "x11_storage_space",
          titleVi = "C. Dung lượng bộ nhớ trống (>= 2 GiB)",
          titleEn = "C. Free Internal Storage (>= 2 GiB)",
          status = when {
            freeMb >= MIN_RECOMMENDED_FREE_MB -> TermuxDoctorStatus.PASS
            freeMb >= 1024L -> TermuxDoctorStatus.WARN
            else -> TermuxDoctorStatus.FAIL
          },
          detailVi = "Còn trống ${freeMb} MB (khuyến nghị >= ${MIN_RECOMMENDED_FREE_MB} MB cho XFCE4/code-server).",
          detailEn = "${freeMb} MB free (recommended >= ${MIN_RECOMMENDED_FREE_MB} MB for XFCE4/code-server).",
          fixStepsVi = "Giải phóng bộ nhớ hoặc chọn profile nhẹ hơn (Termux:X11 Base hoặc LXQt).",
          fixStepsEn = "Free up storage or select a lighter profile (X11 Base or LXQt).",
        ),
      )

      add(
        TermuxDoctorItem(
          id = "x11_cpu_abi",
          titleVi = "D. Kiến trúc CPU (ABI)",
          titleEn = "D. CPU ABI Architecture",
          status = if (primaryAbi.contains("64") || primaryAbi == "x86_64") TermuxDoctorStatus.PASS else TermuxDoctorStatus.WARN,
          detailVi = "ABI chính: $primaryAbi • Hỗ trợ: ${abis.joinToString(", ")}",
          detailEn = "Primary ABI: $primaryAbi • Supported: ${abis.joinToString(", ")}",
          fixStepsVi = "Các gói code-server / termux-x11 hoạt động tốt nhất trên arm64-v8a / x86_64.",
          fixStepsEn = "code-server and termux-x11 work best on arm64-v8a / x86_64.",
        ),
      )
    }

    return X11DoctorSnapshot(
      termuxInstalled = termuxInstalled,
      termuxVersion = termuxPkg?.versionName.orEmpty(),
      termuxInstallerPackage = installerPkg,
      isPlayStoreTermux = isPlayStore,
      termuxX11Installed = x11Installed,
      termuxX11Version = x11Pkg?.versionName.orEmpty(),
      runCommandGranted = runCmdGranted,
      freeStorageMb = freeMb,
      supportedAbis = abis,
      primaryAbi = primaryAbi,
      items = items,
    )
  }

  fun readFreeInternalStorageMb(dataPath: String = Environment.getDataDirectory().path): Long {
    return runCatching {
      val stat = StatFs(dataPath)
      stat.availableBytes / (1024L * 1024L)
    }.getOrDefault(0L)
  }

  fun sha256Hex(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(StandardCharsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
  }

  fun buildFixExternalAppsCommand(): String = "vuz --x11-enable-external --json"

  fun buildStopDesktopCommand(): String = "vuz --x11-stop --json"

  fun buildVerifiedLaunchPlan(
    profile: X11DesktopProfile,
    fromUntrustedSource: Boolean = false,
  ): X11LaunchPlan {
    val cmd = profile.launchCommand.trim()
    val decision = PolicyEngine.evaluate(PolicyRequest(command = cmd, fromUntrustedSource = fromUntrustedSource))
    return X11LaunchPlan(
      profileId = profile.id,
      title = profile.nameEn,
      command = cmd,
      scriptSha256 = sha256Hex(cmd),
      policyDecision = decision,
    )
  }

  fun buildVerifiedInstallPlan(profile: X11DesktopProfile): X11LaunchPlan {
    val cmd = profile.installCommand.trim()
    val decision = PolicyEngine.evaluate(PolicyRequest(command = cmd, fromUntrustedSource = false))
    return X11LaunchPlan(
      profileId = profile.id,
      title = "Install ${profile.nameEn}",
      command = cmd,
      scriptSha256 = sha256Hex(cmd),
      policyDecision = decision,
    )
  }

  fun verifyPlanIntegrity(plan: X11LaunchPlan): Boolean {
    return !plan.policyDecision.blocked && sha256Hex(plan.command) == plan.scriptSha256
  }

  fun openTermuxX11Activity(context: Context): Pair<Boolean, String> {
    val launch = context.packageManager.getLaunchIntentForPackage(PKG_TERMUX_X11)
      ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      ?: return false to "Chưa cài đặt Termux:X11 (com.termux.x11). Hãy tải bản chính thức từ GitHub."
    return runCatching {
      context.startActivity(launch)
      true to "Đã mở ứng dụng Termux:X11."
    }.getOrElse { err ->
      false to "Không mở được Termux:X11: ${err.message}"
    }
  }

  fun openExternalReleasePage(context: Context, url: String): Boolean {
    val clean = url.trim()
    if (!clean.startsWith("https://")) return false
    return runCatching {
      val intent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      context.startActivity(intent)
      true
    }.getOrDefault(false)
  }

  fun validateCustomPresetCommand(command: String): PolicyDecision {
    return PolicyEngine.evaluate(PolicyRequest(command = command.trim(), fromUntrustedSource = true))
  }

  fun loadCustomPresets(context: Context): List<X11Preset> {
    val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
      .getString(KEY_CUSTOM_PRESETS, null)
      ?: return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val id = obj.optString("id", "").trim()
          val title = obj.optString("title", "").trim()
          val cmd = obj.optString("command", "").trim()
          if (id.isNotBlank() && title.isNotBlank() && cmd.isNotBlank()) {
            add(
              X11Preset(
                id = id,
                titleVi = title,
                titleEn = title,
                descVi = obj.optString("desc", "Preset tùy chỉnh (luôn kiểm duyệt trước khi chạy)"),
                descEn = obj.optString("desc", "Custom user preset (PolicyEngine verified)"),
                command = cmd,
                isCustom = true,
              )
            )
          }
        }
      }
    }.getOrDefault(emptyList())
  }

  fun saveCustomPreset(
    context: Context,
    title: String,
    command: String,
    language: AppLanguage = AppLanguage.VI,
  ): Result<X11Preset> {
    val cleanTitle = title.trim().take(48)
    val cleanCmd = command.trim()
    if (cleanTitle.isBlank() || cleanCmd.isBlank()) {
      return Result.failure(
        IllegalArgumentException(
          if (language == AppLanguage.VI) "Tên preset và lệnh không được để trống."
          else "Preset title and command are required.",
        )
      )
    }
    val decision = validateCustomPresetCommand(cleanCmd)
    if (decision.blocked) {
      return Result.failure(
        SecurityException(
          if (language == AppLanguage.VI) decision.reasonVi else decision.reasonEn,
        )
      )
    }
    val newPreset = X11Preset(
      id = "custom_${System.currentTimeMillis()}",
      titleVi = cleanTitle,
      titleEn = cleanTitle,
      descVi = "Preset tùy chỉnh của bạn",
      descEn = "User custom preset",
      command = cleanCmd,
      isCustom = true,
    )
    val updated = (loadCustomPresets(context) + newPreset).takeLast(20)
    persistCustomPresets(context, updated)
    return Result.success(newPreset)
  }

  fun deleteCustomPreset(context: Context, id: String): List<X11Preset> {
    val updated = loadCustomPresets(context).filterNot { it.id == id }
    persistCustomPresets(context, updated)
    return updated
  }

  fun remediationHints(language: AppLanguage): List<Pair<String, String>> = listOf(
    if (language == AppLanguage.VI) {
      "Thiếu Termux / Bản Play Store" to "Gỡ bản Play Store, cài com.termux & com.termux.x11 bản mới nhất từ GitHub Releases hoặc F-Droid."
    } else {
      "Missing / Play Store Termux" to "Remove Play Store build and install com.termux + com.termux.x11 from GitHub Releases or F-Droid."
    },
    if (language == AppLanguage.VI) {
      "Android kill tiến trình nền (Signal 9)" to "Vào Cài đặt Android -> Ứng dụng -> Termux -> Pin -> Không hạn chế (Unrestricted) và tắt Phantom Process Killer."
    } else {
      "Killed by Battery Saver / Signal 9" to "Set Battery optimization to Unrestricted for Termux and Termux:X11."
    },
    if (language == AppLanguage.VI) {
      "Hết RAM (OOM) khi mở Desktop" to "Chọn profile LXQt thay cho XFCE4 và đóng các tab trình duyệt nặng trước khi chạy."
    } else {
      "Out of Memory (OOM)" to "Use LXQt ultra-light profile instead of XFCE4 and close background apps."
    },
    if (language == AppLanguage.VI) {
      "Bridge 127.0.0.1:8787 Offline" to "Chạy 'python3 vuz_server.py' trong Termux để stream output cài đặt, hoặc dùng RUN_COMMAND dự phòng."
    } else {
      "Local Bridge Offline" to "Start 'python3 vuz_server.py' inside Termux for live SSE progress or fallback to RUN_COMMAND."
    },
  )

  private fun persistCustomPresets(context: Context, presets: List<X11Preset>) {
    val arr = JSONArray()
    presets.forEach { p ->
      arr.put(
        JSONObject().apply {
          put("id", p.id)
          put("title", p.titleEn)
          put("desc", p.descEn)
          put("command", p.command)
        }
      )
    }
    context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
      .edit()
      .putString(KEY_CUSTOM_PRESETS, arr.toString())
      .apply()
  }

  private fun readInstallerPackage(pm: PackageManager, pkg: String): String {
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val info = pm.getInstallSourceInfo(pkg)
        info.installingPackageName?.takeIf { it.isNotBlank() }
          ?: info.initiatingPackageName?.takeIf { it.isNotBlank() }
          ?: @Suppress("DEPRECATION") pm.getInstallerPackageName(pkg).orEmpty()
      } else {
        @Suppress("DEPRECATION")
        pm.getInstallerPackageName(pkg).orEmpty()
      }
    }.getOrDefault("")
  }

  private fun getPackageInfoCompat(pm: PackageManager, pkg: String) = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
    } else {
      @Suppress("DEPRECATION")
      pm.getPackageInfo(pkg, 0)
    }
  }.getOrNull()
}
