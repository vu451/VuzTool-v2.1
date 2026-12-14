package com.example.core.common

import com.example.BuildConfig
import com.example.data.local.AppMode
import com.example.data.model.AppLanguage
import com.example.ui.theme.VuzStrings

data class VuzErrorDescriptor(
  val code: String,
  val categoryVi: String,
  val categoryEn: String,
  val summaryVi: String,
  val summaryEn: String,
  val fixHintVi: String,
  val fixHintEn: String,
)

object VuzErrorRegistry {
  val entries: Map<String, VuzErrorDescriptor> = listOf(
    VuzErrorDescriptor(
      code = "VZ-1001",
      categoryVi = "Mạng / Máy chủ",
      categoryEn = "Network / Server",
      summaryVi = "Không kết nối được tới máy chủ đồng bộ hoặc hết thời gian chờ.",
      summaryEn = "Cannot reach sync backend or connection timed out.",
      fixHintVi = "Kiểm tra Wi-Fi/4G, hoặc chạy ứng dụng ở chế độ ngoại tuyến.",
      fixHintEn = "Check Wi-Fi/Cellular or keep using offline-first local storage.",
    ),
    VuzErrorDescriptor(
      code = "VZ-1002",
      categoryVi = "Bảo mật kết nối",
      categoryEn = "Connection Security",
      summaryVi = "URL máy chủ không dùng HTTPS an toàn.",
      summaryEn = "Server URL does not use HTTPS transport.",
      fixHintVi = "Chỉ dùng địa chỉ https:// hoặc 127.0.0.1 cục bộ.",
      fixHintEn = "Use an https:// endpoint or local 127.0.0.1 loopback.",
    ),
    VuzErrorDescriptor(
      code = "VZ-1003",
      categoryVi = "Phiên đăng nhập",
      categoryEn = "Auth Session",
      summaryVi = "Phiên đăng nhập hết hạn hoặc chưa cấp quyền.",
      summaryEn = "Authentication session expired or unauthorized.",
      fixHintVi = "Đăng nhập lại ở tab Tôi để làm mới phiên.",
      fixHintEn = "Sign in again on the Me tab to refresh your session.",
    ),
    VuzErrorDescriptor(
      code = "VZ-2001",
      categoryVi = "Trợ lý AI",
      categoryEn = "AI Quota",
      summaryVi = "Đã hết lượt AI miễn phí trong ngày hoặc bị giới hạn tần suất.",
      summaryEn = "Daily free AI quota reached or rate-limited.",
      fixHintVi = "Thử lại sau hoặc dùng khóa cá nhân (BYOK) / 9Router.",
      fixHintEn = "Retry later or switch to BYOK / local 9Router.",
    ),
    VuzErrorDescriptor(
      code = "VZ-2002",
      categoryVi = "Firebase App Check",
      categoryEn = "Firebase App Check",
      summaryVi = "Chữ ký ứng dụng hoặc App Check chưa khớp với bản phát hành.",
      summaryEn = "App signature or App Check token rejected for this build.",
      fixHintVi = "Dùng bản APK ký Release chính thức có SHA-256 đã đăng ký trên Firebase.",
      fixHintEn = "Install an official signed build matching the Firebase SHA-256 fingerprint.",
    ),
    VuzErrorDescriptor(
      code = "VZ-2003",
      categoryVi = "Khóa AI / 9Router",
      categoryEn = "AI / 9Router Key",
      summaryVi = "Thiếu ROUTER_KEY hoặc khóa API không hợp lệ.",
      summaryEn = "Missing or invalid ROUTER_KEY / AI provider key.",
      fixHintVi = "Chạy 'vuz --kit-detect-key --json' hoặc nhập khóa hợp lệ trong Cài đặt.",
      fixHintEn = "Run 'vuz --kit-detect-key --json' or update your key in Settings.",
    ),
    VuzErrorDescriptor(
      code = "VZ-3001",
      categoryVi = "Tải bản cập nhật",
      categoryEn = "OTA Download",
      summaryVi = "Không tải được tệp cập nhật hoặc nguồn tải không hợp lệ.",
      summaryEn = "Failed to download update package or URL rejected.",
      fixHintVi = "Kiểm tra mạng rồi bấm Thử lại để tải sạch từ đầu.",
      fixHintEn = "Check your internet connection and retry a clean download.",
    ),
    VuzErrorDescriptor(
      code = "VZ-3002",
      categoryVi = "Toàn vẹn SHA-256",
      categoryEn = "SHA-256 Mismatch",
      summaryVi = "Mã kiểm tra tệp tải về không khớp (tệp lỗi hoặc bị thay đổi).",
      summaryEn = "Downloaded APK SHA-256 mismatch (corrupted or tampered file).",
      fixHintVi = "Ứng dụng đã chặn cài đặt; tải lại từ trang chính thức hoặc dùng Trình kiểm tra APK.",
      fixHintEn = "Install was blocked safely; re-download or verify via APK Checker.",
    ),
    VuzErrorDescriptor(
      code = "VZ-3003",
      categoryVi = "Chữ ký APK",
      categoryEn = "APK Signer Mismatch",
      summaryVi = "Chữ ký nhà phát triển của tệp APK không khớp với ứng dụng đang chạy.",
      summaryEn = "APK signing certificate does not match the running app.",
      fixHintVi = "Không cài bản APK không rõ nguồn. Chỉ cài bản phát hành chính thức.",
      fixHintEn = "Refuse untrusted builds and download only official signed releases.",
    ),
    VuzErrorDescriptor(
      code = "VZ-3004",
      categoryVi = "Chống hạ cấp",
      categoryEn = "Downgrade Blocked",
      summaryVi = "Phiên bản APK cũ hơn bản đang cài trên máy.",
      summaryEn = "Target APK versionCode is older than the installed version.",
      fixHintVi = "Chỉ cài bản có mã build lớn hơn bản hiện tại.",
      fixHintEn = "Only install packages with a newer versionCode.",
    ),
    VuzErrorDescriptor(
      code = "VZ-4001",
      categoryVi = "Termux",
      categoryEn = "Termux Runtime",
      summaryVi = "Chưa cài Termux hoặc dịch vụ RUN_COMMAND chưa sẵn sàng.",
      summaryEn = "Termux app is missing or RUN_COMMAND service is unreachable.",
      fixHintVi = "Cài Termux từ nguồn chính thức rồi cấp quyền RUN_COMMAND.",
      fixHintEn = "Install Termux and grant RUN_COMMAND permission.",
    ),
    VuzErrorDescriptor(
      code = "VZ-4002",
      categoryVi = "Termux External Apps",
      categoryEn = "Termux External Apps",
      summaryVi = "Chưa bật allow-external-apps=true trong Termux.",
      summaryEn = "Termux allow-external-apps=true or permission is disabled.",
      fixHintVi = "Mở Termux chạy lệnh bật allow-external-apps rồi termux-reload-settings.",
      fixHintEn = "Enable allow-external-apps=true in ~/.termux/termux.properties and reload.",
    ),
    VuzErrorDescriptor(
      code = "VZ-4003",
      categoryVi = "Local Bridge",
      categoryEn = "Local Bridge",
      summaryVi = "Local Server (127.0.0.1:8787) chưa bật hoặc thiếu Session Token.",
      summaryEn = "Local Bridge (127.0.0.1:8787) unreachable or session token missing.",
      fixHintVi = "Khởi động vuz_server trên Termux và dán X-Vuz-Session-Token vào Cài đặt.",
      fixHintEn = "Start vuz_server in Termux and save X-Vuz-Session-Token in Settings.",
    ),
    VuzErrorDescriptor(
      code = "VZ-4004",
      categoryVi = "Termux:X11 Desktop",
      categoryEn = "Termux:X11 Desktop",
      summaryVi = "Chưa cài ứng dụng Termux:X11 hoặc dịch vụ hiển thị chưa khởi chạy.",
      summaryEn = "Termux:X11 companion app is not installed or display failed.",
      fixHintVi = "Cài Termux:X11 và chạy 'vx doctor' để kiểm tra môi trường đồ họa.",
      fixHintEn = "Install Termux:X11 and run 'vx doctor' to verify dependencies.",
    ),
    VuzErrorDescriptor(
      code = "VZ-5001",
      categoryVi = "Gói mở rộng",
      categoryEn = "Signed Package",
      summaryVi = "Chữ ký Ed25519 của gói mở rộng không hợp lệ.",
      summaryEn = "Plugin/package Ed25519 signature verification failed.",
      fixHintVi = "Đồng bộ lại kho plugin chính thức hoặc gỡ gói vừa chọn.",
      fixHintEn = "Resync the official plugin catalog or discard the untrusted file.",
    ),
    VuzErrorDescriptor(
      code = "VZ-5002",
      categoryVi = "Shizuku",
      categoryEn = "Shizuku Privilege",
      summaryVi = "Dịch vụ Shizuku chưa chạy hoặc chưa cấp quyền.",
      summaryEn = "Shizuku service is stopped or permission is not granted.",
      fixHintVi = "Mở Shizuku, khởi chạy qua Wireless Debugging rồi cấp quyền cho Vz Tool.",
      fixHintEn = "Start Shizuku via Wireless Debugging and authorize Vz Tool.",
    ),
    VuzErrorDescriptor(
      code = "VZ-6001",
      categoryVi = "Sao lưu E2E",
      categoryEn = "E2E Backup",
      summaryVi = "Mật khẩu giải mã không đúng hoặc tệp .vuzbak bị hỏng.",
      summaryEn = "Wrong E2E passphrase or corrupted .vuzbak archive.",
      fixHintVi = "Kiểm tra lại mật khẩu sao lưu (>= 8 ký tự) và tệp nguồn.",
      fixHintEn = "Double-check your backup passphrase and file integrity.",
    ),
    VuzErrorDescriptor(
      code = "VZ-6002",
      categoryVi = "Đồng bộ Cloud",
      categoryEn = "Cloud Sync",
      summaryVi = "Đăng nhập Google hoặc đồng bộ Firestore chưa hoàn tất.",
      summaryEn = "Google Sign-In or Firestore cloud sync encountered an error.",
      fixHintVi = "Kiểm tra SHA-1/SHA-256 Firebase trong Tab Tôi và thử đồng bộ lại.",
      fixHintEn = "Inspect Google Auth diagnostics on the Me tab and retry sync.",
    ),
  ).associateBy { it.code }

  fun lookup(code: String): VuzErrorDescriptor? = entries[code.trim().uppercase()]

  fun formatSummary(code: String, language: AppLanguage): String {
    val d = lookup(code) ?: return code
    return "[$code] ${VuzStrings.t(language, d.summaryVi, d.summaryEn)}"
  }

  private val secretPatterns: List<Pair<Regex, String>> = listOf(
    Regex("""(?i)(bearer\s+)[A-Za-z0-9._~+/=-]{8,}""") to "$1<REDACTED>",
    Regex("""\bAIza[0-9A-Za-z_-]{16,}\b""") to "<REDACTED_GOOGLE_KEY>",
    Regex("""\bsk-[A-Za-z0-9_-]{8,}\b""") to "<REDACTED_API_KEY>",
    Regex("""\bghp_[A-Za-z0-9]{12,}\b""") to "<REDACTED_GITHUB_TOKEN>",
    Regex("""\bvuz(?:rt|at)_[A-Za-z0-9_-]{8,}\b""") to "<REDACTED_SESSION_TOKEN>",
    Regex("""\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{6,}(?:\.[A-Za-z0-9_-]+)?""") to "<REDACTED_JWT>",
    Regex("""(?i)((?:x-vuz-session-token|x-vuz-ci-token|authorization|password|passphrase|token|secret|api_?key|router_?key)\s*[:=]\s*["']?)[^\s"'&,\n]{4,}""") to "$1<REDACTED>",
    Regex("""[A-Za-z0-9._%+-]{2,}@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""") to "<REDACTED_EMAIL>",
  )

  fun redactSecrets(raw: String): String {
    var out = raw
    for ((regex, replacement) in secretPatterns) {
      out = regex.replace(out, replacement)
    }
    return out
  }

  fun buildRedactedDiagnosticReport(
    appMode: AppMode,
    channel: String,
    isOnline: Boolean,
    transportLabel: String,
    backendReachable: Boolean,
    lastErrorOrStatus: String,
    checklistLines: List<String>,
  ): String {
    val raw = buildString {
      appendLine("=== Vz Tool Diagnostic Report ===")
      appendLine("Version: ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
      appendLine("Channel: $channel | Mode: ${appMode.code}")
      appendLine("Network: ${if (isOnline) "ONLINE ($transportLabel)" else "OFFLINE"} | Backend: ${if (backendReachable) "OK" else "UNREACHABLE"}")
      if (lastErrorOrStatus.isNotBlank()) {
        appendLine("Status: $lastErrorOrStatus")
      }
      if (checklistLines.isNotEmpty()) {
        appendLine("Checklist:")
        checklistLines.forEach { appendLine("- $it") }
      }
    }
    return redactSecrets(raw).trim()
  }
}
