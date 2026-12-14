package com.example.tools

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.core.common.VuzErrorRegistry
import com.example.data.local.AppMode
import com.example.data.local.SystemSettingsState
import com.example.data.model.AppLanguage
import com.example.data.remote.BackendProbeResult
import com.example.data.remote.NetworkStatus
import com.example.ui.theme.VuzStrings

enum class SetupCheckState {
  PASS,
  WARN,
  FAIL,
}

enum class SetupFixAction {
  OPEN_SETTINGS,
  REQUEST_NOTIFICATIONS,
  OPEN_APP_PERMISSIONS,
  OPEN_DEV_TERMUX,
  OPEN_DEV_X11,
  OPEN_DEV_ECOSYSTEM,
  COPY_TERMUX_ALLOW_EXT,
  NONE,
}

data class SetupJargonTerm(
  val term: String,
  val explainVi: String,
  val explainEn: String,
)

data class SetupCheckItem(
  val id: String,
  val titleVi: String,
  val titleEn: String,
  val reasonVi: String,
  val reasonEn: String,
  val state: SetupCheckState,
  val required: Boolean,
  val estMinutes: Int,
  val errorCode: String? = null,
  val jargon: SetupJargonTerm? = null,
  val fixAction: SetupFixAction = SetupFixAction.NONE,
  val developerOnly: Boolean = false,
)

data class SetupChecklistSnapshot(
  val appMode: AppMode,
  val items: List<SetupCheckItem>,
  val passedCount: Int,
  val totalCount: Int,
  val completionPercent: Int,
) {
  fun toSummaryLines(language: AppLanguage): List<String> = items.map { item ->
    val mark = when (item.state) {
      SetupCheckState.PASS -> "OK"
      SetupCheckState.WARN -> "WARN"
      SetupCheckState.FAIL -> "FAIL"
    }
    val code = item.errorCode?.let { " [$it]" }.orEmpty()
    val title = VuzStrings.t(language, item.titleVi, item.titleEn)
    val reason = VuzStrings.t(language, item.reasonVi, item.reasonEn)
    "$mark$code $title: $reason"
  }
}

object SetupCenterEngine {

  private val termuxPkg = "com.termux"
  private val termuxX11Pkg = "com.termux.x11"

  fun collectSnapshot(
    context: Context,
    appMode: AppMode,
    settings: SystemSettingsState,
    networkStatus: NetworkStatus,
    backendProbe: BackendProbeResult?,
    hasGoogleSignIn: Boolean,
  ): SetupChecklistSnapshot {
    val priv = PrivilegeAndTermuxBridge.inspectPrivileges(context)
    val notifGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val x11AppInstalled = runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getPackageInfo(termuxX11Pkg, PackageManager.PackageInfoFlags.of(0))
      } else {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(termuxX11Pkg, 0)
      }
      true
    }.getOrDefault(false)

    return buildChecklist(
      appMode = appMode,
      isOnline = networkStatus.isOnline,
      backendReachable = backendProbe?.reachable == true,
      backendUrl = settings.backendUrl,
      appLockConfigured = settings.appLockEnabled && settings.appLockPinConfigured,
      hasGoogleSignIn = hasGoogleSignIn,
      lastCloudSyncAt = settings.lastCloudSyncAt,
      notificationsGranted = notifGranted,
      termuxInstalled = priv.termuxInstalled,
      termuxRunCmdGranted = priv.termuxRunCommandGranted,
      termuxServiceResolvable = priv.termuxServiceResolvable,
      localTokenConfigured = settings.localServerToken.isNotBlank(),
      x11Installed = x11AppInstalled,
      shizukuReady = priv.shizukuBinderAlive && priv.shizukuPermissionGranted,
      shizukuInstalled = priv.shizukuInstalled,
    )
  }

  /**
   * Pure deterministic checklist evaluator (unit-tested without Android framework dependencies).
   */
  fun buildChecklist(
    appMode: AppMode,
    isOnline: Boolean,
    backendReachable: Boolean,
    backendUrl: String,
    appLockConfigured: Boolean,
    hasGoogleSignIn: Boolean,
    lastCloudSyncAt: Long,
    notificationsGranted: Boolean,
    termuxInstalled: Boolean,
    termuxRunCmdGranted: Boolean,
    termuxServiceResolvable: Boolean,
    localTokenConfigured: Boolean,
    x11Installed: Boolean,
    shizukuReady: Boolean,
    shizukuInstalled: Boolean,
  ): SetupChecklistSnapshot {
    val allItems = buildList {
      // 1. Offline-first / Network & Sync Backend
      val netState = when {
        !isOnline -> SetupCheckState.WARN
        backendUrl.isBlank() || backendReachable -> SetupCheckState.PASS
        else -> SetupCheckState.WARN
      }
      add(
        SetupCheckItem(
          id = "network_sync",
          titleVi = "Mạng & Đồng bộ",
          titleEn = "Network & Sync",
          reasonVi = when {
            !isOnline -> "Đang ngoại tuyến: dữ liệu vẫn lưu an toàn trên máy."
            backendReachable -> "Kết nối mạng và máy chủ đồng bộ hoạt động bình thường."
            backendUrl.isBlank() -> "Mạng ổn định (đang chạy chế độ ngoại tuyến độc lập)."
            else -> "Có mạng nhưng máy chủ đồng bộ chưa phản hồi."
          },
          reasonEn = when {
            !isOnline -> "Offline mode active: local Room & Vault data stays safe."
            backendReachable -> "Internet and sync backend are reachable."
            backendUrl.isBlank() -> "Online and running safely in standalone local mode."
            else -> "Online, but sync backend has not responded yet."
          },
          state = netState,
          required = false,
          estMinutes = 1,
          errorCode = if (netState == SetupCheckState.PASS) null else "VZ-1001",
          jargon = SetupJargonTerm(
            term = "SHA-256",
            explainVi = "Mã kiểm tra toàn vẹn tệp duy nhất giúp phát hiện tệp cập nhật bị hỏng hoặc giả mạo.",
            explainEn = "A unique checksum fingerprint verifying that downloaded files are intact and unmodified.",
          ),
          fixAction = SetupFixAction.OPEN_SETTINGS,
        ),
      )

      // 2. App Lock PIN
      add(
        SetupCheckItem(
          id = "app_lock_pin",
          titleVi = "Khóa PIN bảo vệ dữ liệu",
          titleEn = "App Lock PIN Protection",
          reasonVi = if (appLockConfigured) {
            "Đã bật khóa PIN PBKDF2-SHA256 bảo vệ ghi chú, Két mật khẩu và Widget."
          } else {
            "Chưa đặt mã PIN khóa nhanh khi rời ứng dụng (khuyên dùng)."
          },
          reasonEn = if (appLockConfigured) {
            "PBKDF2-SHA256 App Lock PIN protects Notes, Vault, and Widgets."
          } else {
            "No App Lock PIN configured yet (recommended to lock your Vault)."
          },
          state = if (appLockConfigured) SetupCheckState.PASS else SetupCheckState.WARN,
          required = false,
          estMinutes = 1,
          fixAction = SetupFixAction.OPEN_SETTINGS,
        ),
      )

      // 3. Notifications permission (Android 13+)
      add(
        SetupCheckItem(
          id = "notifications",
          titleVi = "Thông báo nhắc việc & tải xuống",
          titleEn = "Reminders & Download Alerts",
          reasonVi = if (notificationsGranted) {
            "Đã cấp quyền thông báo cho nhắc việc và tiến trình tải."
          } else {
            "Chưa cấp quyền thông báo nên lời nhắc việc làm có thể không hiện."
          },
          reasonEn = if (notificationsGranted) {
            "Notification permission granted for reminders and downloads."
          } else {
            "Notification permission is off; task reminders may stay silent."
          },
          state = if (notificationsGranted) SetupCheckState.PASS else SetupCheckState.WARN,
          required = false,
          estMinutes = 1,
          fixAction = SetupFixAction.REQUEST_NOTIFICATIONS,
        ),
      )

      // 4. Cloud / Backup readiness
      val backupOk = (hasGoogleSignIn && lastCloudSyncAt > 0L)
      add(
        SetupCheckItem(
          id = "cloud_backup",
          titleVi = "Đồng bộ Cloud & Sao lưu",
          titleEn = "Cloud Sync & Backup",
          reasonVi = if (backupOk) {
            "Đã liên kết Google và đồng bộ dữ liệu gần đây."
          } else if (hasGoogleSignIn) {
            "Đã đăng nhập Google — hãy bấm Đồng bộ ngay để lưu bản sao lên Cloud."
          } else {
            "Chưa liên kết Google (vẫn có thể xuất tệp sao lưu E2E .vuzbak thủ công)."
          },
          reasonEn = if (backupOk) {
            "Google account linked and synced recently."
          } else if (hasGoogleSignIn) {
            "Signed in with Google — run Sync Now to back up your workspace."
          } else {
            "Guest mode active (you can still export an encrypted .vuzbak backup)."
          },
          state = if (backupOk) SetupCheckState.PASS else SetupCheckState.WARN,
          required = false,
          estMinutes = 2,
          errorCode = if (backupOk) null else "VZ-6002",
          jargon = SetupJargonTerm(
            term = "App Check",
            explainVi = "Cơ chế chống giả mạo giúp Firebase xác nhận yêu cầu đến từ đúng ứng dụng Vz Tool chính chủ.",
            explainEn = "Anti-tampering attestation confirming API requests originate from an authentic Vz Tool build.",
          ),
          fixAction = SetupFixAction.OPEN_SETTINGS,
        ),
      )

      // Developer Mode ONLY items (hidden completely in Normal / Basic Mode!)
      if (appMode == AppMode.DEVELOPER) {
        val termuxState = when {
          termuxInstalled && termuxRunCmdGranted && termuxServiceResolvable -> SetupCheckState.PASS
          termuxInstalled -> SetupCheckState.WARN
          else -> SetupCheckState.FAIL
        }
        add(
          SetupCheckItem(
            id = "dev_termux",
            titleVi = "Termux & Cầu lệnh RUN_COMMAND",
            titleEn = "Termux & RUN_COMMAND Bridge",
            reasonVi = when (termuxState) {
              SetupCheckState.PASS -> "Termux đã cài và sẵn sàng nhận lệnh có xác nhận."
              SetupCheckState.WARN -> "Đã có Termux nhưng thiếu quyền RUN_COMMAND hoặc allow-external-apps=true."
              SetupCheckState.FAIL -> "Chưa cài Termux (com.termux) trên thiết bị."
            },
            reasonEn = when (termuxState) {
              SetupCheckState.PASS -> "Termux is installed and ready for confirmed execution."
              SetupCheckState.WARN -> "Termux found, but RUN_COMMAND permission or allow-external-apps=true needs setup."
              SetupCheckState.FAIL -> "Termux (com.termux) is not installed on this device."
            },
            state = termuxState,
            required = true,
            estMinutes = 2,
            errorCode = when (termuxState) {
              SetupCheckState.PASS -> null
              SetupCheckState.WARN -> "VZ-4002"
              SetupCheckState.FAIL -> "VZ-4001"
            },
            jargon = SetupJargonTerm(
              term = "allow-external-apps",
              explainVi = "Dòng cấu hình trong ~/.termux/termux.properties cho phép Vz Tool gửi lệnh an toàn sang Termux.",
              explainEn = "Setting in ~/.termux/termux.properties allowing Vz Tool to dispatch confirmed Termux commands.",
            ),
            fixAction = if (termuxInstalled) SetupFixAction.COPY_TERMUX_ALLOW_EXT else SetupFixAction.OPEN_DEV_TERMUX,
            developerOnly = true,
          ),
        )

        add(
          SetupCheckItem(
            id = "dev_local_bridge",
            titleVi = "Local Bridge (127.0.0.1:8787)",
            titleEn = "Local Bridge (127.0.0.1:8787)",
            reasonVi = if (localTokenConfigured) {
              "Đã lưu Session Token cho Local Server SSE."
            } else {
              "Chưa nhập X-Vuz-Session-Token để streaming log trực tiếp theo thời gian thực."
            },
            reasonEn = if (localTokenConfigured) {
              "Session token saved for realtime Local Server SSE streaming."
            } else {
              "Session token missing; add X-Vuz-Session-Token for live SSE logs."
            },
            state = if (localTokenConfigured) SetupCheckState.PASS else SetupCheckState.WARN,
            required = false,
            estMinutes = 1,
            errorCode = if (localTokenConfigured) null else "VZ-4003",
            jargon = SetupJargonTerm(
              term = "PTY",
              explainVi = "Kênh terminal tương tác (Pseudo-Terminal) cho phép chạy CLI tương tác và đọc output liên tục.",
              explainEn = "Pseudo-Terminal stream used for interactive CLIs and continuous output.",
            ),
            fixAction = SetupFixAction.OPEN_SETTINGS,
            developerOnly = true,
          ),
        )

        add(
          SetupCheckItem(
            id = "dev_x11",
            titleVi = "Termux:X11 & VS Code Desktop",
            titleEn = "Termux:X11 & VS Code Desktop",
            reasonVi = if (x11Installed) {
              "Đã cài Termux:X11 — dùng 'vx start' hoặc 'vx dev' trong Vuz Kit."
            } else {
              "Chưa cài ứng dụng Termux:X11 (tùy chọn nếu muốn chạy XFCE Desktop)."
            },
            reasonEn = if (x11Installed) {
              "Termux:X11 installed — use 'vx start' or 'vx dev' inside Vuz Kit."
            } else {
              "Termux:X11 app not found (optional unless running XFCE Desktop)."
            },
            state = if (x11Installed) SetupCheckState.PASS else SetupCheckState.WARN,
            required = false,
            estMinutes = 3,
            errorCode = if (x11Installed) null else "VZ-4004",
            fixAction = SetupFixAction.OPEN_DEV_X11,
            developerOnly = true,
          ),
        )

        add(
          SetupCheckItem(
            id = "dev_shizuku",
            titleVi = "Shizuku (Nâng quyền không Root)",
            titleEn = "Shizuku (Non-Root Elevated)",
            reasonVi = when {
              shizukuReady -> "Shizuku đang chạy và đã cấp quyền cho Vz Tool."
              shizukuInstalled -> "Đã cài Shizuku — cần bật dịch vụ và cấp quyền trong tab Ecosystem."
              else -> "Chưa cài Shizuku (chỉ cần nếu muốn tối ưu hệ thống không cần root)."
            },
            reasonEn = when {
              shizukuReady -> "Shizuku binder is active and authorized."
              shizukuInstalled -> "Shizuku installed — start the service and authorize Vz Tool."
              else -> "Shizuku not installed (optional for non-root system actions)."
            },
            state = if (shizukuReady) SetupCheckState.PASS else SetupCheckState.WARN,
            required = false,
            estMinutes = 2,
            errorCode = if (shizukuReady) null else "VZ-5002",
            fixAction = SetupFixAction.OPEN_DEV_ECOSYSTEM,
            developerOnly = true,
          ),
        )
      }
    }

    val visibleItems = if (appMode == AppMode.DEVELOPER) {
      allItems
    } else {
      allItems.filterNot { it.developerOnly }
    }
    val passed = visibleItems.count { it.state == SetupCheckState.PASS }
    val total = visibleItems.size.coerceAtLeast(1)
    val pct = ((passed * 100) / total).coerceIn(0, 100)
    return SetupChecklistSnapshot(
      appMode = appMode,
      items = visibleItems,
      passedCount = passed,
      totalCount = visibleItems.size,
      completionPercent = pct,
    )
  }

  fun errorHelpLine(errorCode: String?, language: AppLanguage): String? {
    if (errorCode.isNullOrBlank()) return null
    val desc = VuzErrorRegistry.lookup(errorCode) ?: return errorCode
    return "[$errorCode] ${VuzStrings.t(language, desc.fixHintVi, desc.fixHintEn)}"
  }
}
