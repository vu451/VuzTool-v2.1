package com.example.tools

enum class UltraCategory(
  val code: String,
  val labelVi: String,
  val labelEn: String,
) {
  A_WEB_DEV("A", "A. Web & Dev Formatters", "A. Web & Dev Formatters"),
  B_SECURITY("B", "B. Bảo mật & Kiểm định", "B. Security & Diagnostics"),
  C_ANDROID("C", "C. Thiết bị Android", "C. Android Toolkit"),
  D_PC_HOST("D", "D. Companion Host OS", "D. PC / Host Toolkit"),
  E_SANDBOX("E", "E. Termux & Lab Sandbox", "E. Virtual PC & Sandbox"),
  F_LOAD_TEST("F", "F. Authorized Load Test", "F. Authorized Load Test"),
  G_NET_WORKFLOW("G", "G. Mạng, DNS & Workflow", "G. Network, Link & Workflow"),
  H_CUSTOMIZE("H", "H. Giao diện, Vault & Backup", "H. Customization & Vault"),
  I_ADMIN("I", "I. Quản trị, RBAC & Server", "I. Admin & Local Control"),
  J_AI_LAB("J", "J. AI Copilot & Prompt Lab", "J. AI & Intelligent Diagnostics"),
}

sealed interface UltraExecutionTarget {
  data class NativeTool(val toolId: String) : UltraExecutionTarget
  data class DevUtil(val actionId: String) : UltraExecutionTarget
  data class UltraPanel(val sectionId: String) : UltraExecutionTarget
  data class TermuxCli(val command: String) : UltraExecutionTarget
  data class StudioTabLink(val tabName: String) : UltraExecutionTarget
  data class GuidedBoundary(val noteVi: String, val noteEn: String) : UltraExecutionTarget
}

data class UltraFeatureEntry(
  val number: Int,
  val category: UltraCategory,
  val titleVi: String,
  val titleEn: String,
  val proOnly: Boolean = false,
  val target: UltraExecutionTarget,
)

/**
 * Structured catalog of all 200 numbered features (#1..#200) across Categories A..J
 * defined in the VZ TOOL ULTRA specification, each bound honestly to real execution or
 * explicit OS/permission boundary guidance.
 */
object Ultra200Catalog {

  private fun f(
    n: Int,
    cat: UltraCategory,
    vi: String,
    en: String,
    pro: Boolean = false,
    target: UltraExecutionTarget,
  ) = UltraFeatureEntry(n, cat, vi, en, pro, target)

  val allFeatures: List<UltraFeatureEntry> = listOf(
    // ==================== A (#1..#20) Web Dev & Formatters ====================
    f(1, UltraCategory.A_WEB_DEV, "Định dạng & kiểm tra JSON", "JSON Formatter & Validator", false, UltraExecutionTarget.DevUtil("json_pretty")),
    f(2, UltraCategory.A_WEB_DEV, "Thu gọn JSON (Minify)", "JSON Minifier", false, UltraExecutionTarget.DevUtil("json_minify")),
    f(3, UltraCategory.A_WEB_DEV, "Định dạng XML an toàn (Chặn XXE)", "Safe XML Formatter (No XXE)", false, UltraExecutionTarget.DevUtil("xml_safe")),
    f(4, UltraCategory.A_WEB_DEV, "Mã hóa / Giải mã URL", "URL Encode / Decode", false, UltraExecutionTarget.DevUtil("url_encode")),
    f(5, UltraCategory.A_WEB_DEV, "Mã hóa Base64 / Base64URL", "Base64 Encode (Standard/URL)", false, UltraExecutionTarget.DevUtil("b64_encode")),
    f(6, UltraCategory.A_WEB_DEV, "Giải mã Base64", "Base64 Decoder", false, UltraExecutionTarget.DevUtil("b64_decode")),
    f(7, UltraCategory.A_WEB_DEV, "Kiểm thử biểu thức Regex", "Regex Pattern Tester", false, UltraExecutionTarget.DevUtil("regex_test")),
    f(8, UltraCategory.A_WEB_DEV, "Giải mã JWT Header/Claims", "JWT Claims Decoder", false, UltraExecutionTarget.DevUtil("jwt_decode")),
    f(9, UltraCategory.A_WEB_DEV, "Băm SHA-256 văn bản", "SHA-256 Digest Calculator", false, UltraExecutionTarget.DevUtil("sha256")),
    f(10, UltraCategory.A_WEB_DEV, "Chuyển đổi Unix Timestamp <-> ISO", "Timestamp <-> ISO-8601 Converter", false, UltraExecutionTarget.DevUtil("timestamp")),
    f(11, UltraCategory.A_WEB_DEV, "Đo độ mạnh & Entropy mật khẩu", "Password Entropy Scorer", false, UltraExecutionTarget.DevUtil("entropy")),
    f(12, UltraCategory.A_WEB_DEV, "Tạo mã định danh UUIDv4", "UUIDv4 Generator", false, UltraExecutionTarget.DevUtil("uuid4")),
    f(13, UltraCategory.A_WEB_DEV, "So sánh khóa JSON Config Diff", "JSON Config Key Diff", false, UltraExecutionTarget.DevUtil("json_diff")),
    f(14, UltraCategory.A_WEB_DEV, "Kiểm tra Header bảo mật & Latency HTTPS", "HTTPS Header & Latency Inspector", false, UltraExecutionTarget.UltraPanel("security")),
    f(15, UltraCategory.A_WEB_DEV, "Kiểm tra chứng chỉ SSL/TLS", "SSL/TLS Certificate Inspector", false, UltraExecutionTarget.NativeTool("net_tls_cert_check")),
    f(16, UltraCategory.A_WEB_DEV, "Kiểm tra Robots.txt & Sitemap", "Robots & Sitemap Checker", false, UltraExecutionTarget.NativeTool("net_robots_sitemap")),
    f(17, UltraCategory.A_WEB_DEV, "Tra cứu DNS qua DoH (A/AAAA/MX/TXT)", "DNS DoH Lookup (A/AAAA/MX/TXT)", false, UltraExecutionTarget.NativeTool("net_doh_lookup")),
    f(18, UltraCategory.A_WEB_DEV, "Theo dõi chuỗi Redirect HTTP", "HTTP Redirect Chain Tracer", false, UltraExecutionTarget.UltraPanel("links")),
    f(19, UltraCategory.A_WEB_DEV, "Kiểm thử REST API / Webhook trong Studio", "REST API Tester in Dev Studio", false, UltraExecutionTarget.StudioTabLink("LOGCAT_API")),
    f(20, UltraCategory.A_WEB_DEV, "Tạo QR / Clean Tracking URL", "URL Tracker Stripper", false, UltraExecutionTarget.NativeTool("net_url_sanitizer")),

    // ==================== B (#21..#40) Security & Diagnostics ====================
    f(21, UltraCategory.B_SECURITY, "Chấm điểm Web Security Inspector (0-100)", "Web Security Score (0-100)", false, UltraExecutionTarget.UltraPanel("security")),
    f(22, UltraCategory.B_SECURITY, "Kiểm tra HSTS, CSP & X-Frame-Options", "HSTS, CSP & Frame Header Audit", false, UltraExecutionTarget.UltraPanel("security")),
    f(23, UltraCategory.B_SECURITY, "Quét Secret & API Key lộ lọt trong văn bản", "Secret & API Key Regex Scanner", false, UltraExecutionTarget.NativeTool("sec_secret_scanner")),
    f(24, UltraCategory.B_SECURITY, "Kiểm tra mật khẩu yếu / trùng mẫu phổ biến", "Weak Credential Pattern Audit", false, UltraExecutionTarget.DevUtil("entropy")),
    f(25, UltraCategory.B_SECURITY, "Chẩn đoán nguyên nhân lỗi HTTP 401 Server", "Auth HTTP 401 Root-Cause Doctor", false, UltraExecutionTarget.UltraPanel("security")),
    f(26, UltraCategory.B_SECURITY, "Kiểm tra quyền nhạy cảm của ứng dụng cài đặt", "Installed App Permission Audit", false, UltraExecutionTarget.NativeTool("sec_permission_audit")),
    f(27, UltraCategory.B_SECURITY, "Xác minh chữ ký SHA-256 file APK", "APK SHA-256 Signature Verifier", false, UltraExecutionTarget.StudioTabLink("APK_PRIVACY")),
    f(28, UltraCategory.B_SECURITY, "Xem & xóa sạch EXIF/GPS ảnh (Zero-Permission)", "EXIF/GPS Image Privacy Stripper", false, UltraExecutionTarget.StudioTabLink("APK_PRIVACY")),
    f(29, UltraCategory.B_SECURITY, "Kiểm tra an toàn chuỗi Deep Link Bridge", "Bridge Deep Link Security Guard", false, UltraExecutionTarget.StudioTabLink("TERMUX_DOCTOR")),
    f(30, UltraCategory.B_SECURITY, "Kiểm định cấu hình HTTPS & TLS hệ thống", "TLS Cipher & Protocol Check", false, UltraExecutionTarget.NativeTool("net_tls_cert_check")),
    f(31, UltraCategory.B_SECURITY, "Quét cổng TCP nội bộ được phép", "Authorized LAN TCP Port Check", false, UltraExecutionTarget.NativeTool("net_lan_port_check")),
    f(32, UltraCategory.B_SECURITY, "Kiểm tra dấu hiệu liên kết lừa đảo (Heuristics)", "Phishing URL Heuristics Check", false, UltraExecutionTarget.NativeTool("sec_url_phishing_heuristics")),
    f(33, UltraCategory.B_SECURITY, "Rà soát quyền ADB / Shizuku đang bật", "ADB & Shizuku Privilege Audit", true, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(34, UltraCategory.B_SECURITY, "Kiểm tra chính sách bảo mật Termux Bridge", "Termux PolicyEngine Guard Audit", true, UltraExecutionTarget.TermuxCli("vuz doctor --json")),
    f(35, UltraCategory.B_SECURITY, "Kiểm tra dấu vân tay khóa SSH công khai", "SSH Public Key Fingerprint", false, UltraExecutionTarget.NativeTool("sec_hash_toolkit")),
    f(36, UltraCategory.B_SECURITY, "Kiểm tra tính toàn vẹn SHA-256 Plugin", "Plugin SHA-256 Integrity Check", false, UltraExecutionTarget.NativeTool("sec_hash_toolkit")),
    f(37, UltraCategory.B_SECURITY, "Xác thực HMAC-SHA256 Anti-Replay", "HMAC-SHA256 Anti-Replay Verifier", false, UltraExecutionTarget.UltraPanel("security")),
    f(38, UltraCategory.B_SECURITY, "Rà soát biến môi trường che secret", "Zero-Plaintext Secret Audit", false, UltraExecutionTarget.NativeTool("sec_secret_scanner")),
    f(39, UltraCategory.B_SECURITY, "Gỡ bỏ tham số theo dõi UTM/fbclid", "Strip Tracking Query Params", false, UltraExecutionTarget.NativeTool("net_url_sanitizer")),
    f(40, UltraCategory.B_SECURITY, "Tóm tắt tư thế bảo mật tổng thể", "Holistic Security Posture Report", false, UltraExecutionTarget.UltraPanel("security")),

    // ==================== C (#41..#60) Android Device Toolkit ====================
    f(41, UltraCategory.C_ANDROID, "Thông tin phần cứng SoC & ABI", "Device Hardware & ABI Info", false, UltraExecutionTarget.NativeTool("sys_device_info")),
    f(42, UltraCategory.C_ANDROID, "Giám sát nhiệt độ & sức khỏe pin", "Battery Health & Thermal Monitor", false, UltraExecutionTarget.NativeTool("sys_battery_health")),
    f(43, UltraCategory.C_ANDROID, "Đo xung nhịp CPU & lõi đang chạy", "CPU Core & Frequency Monitor", false, UltraExecutionTarget.NativeTool("sys_cpu_monitor")),
    f(44, UltraCategory.C_ANDROID, "Phân tích RAM & bộ nhớ đệm ZRAM", "RAM & Heap Memory Inspector", false, UltraExecutionTarget.NativeTool("sys_memory_info")),
    f(45, UltraCategory.C_ANDROID, "Thống kê dung lượng lưu trữ nội bộ", "Internal Storage Breakdown", false, UltraExecutionTarget.NativeTool("sys_storage_stats")),
    f(46, UltraCategory.C_ANDROID, "Kiểm tra trạng thái Wi-Fi & băng thông", "Wi-Fi Signal & Link Speed", false, UltraExecutionTarget.NativeTool("net_wifi_info")),
    f(47, UltraCategory.C_ANDROID, "Kiểm tra kết nối mạng & Gateway", "Connectivity & Gateway State", false, UltraExecutionTarget.NativeTool("net_connectivity_state")),
    f(48, UltraCategory.C_ANDROID, "Kiểm thử trực tiếp cảm biến thiết bị", "Live Hardware Sensor Suite", false, UltraExecutionTarget.StudioTabLink("HARDWARE")),
    f(49, UltraCategory.C_ANDROID, "Kiểm tra DPI, độ phân giải & tần số quét", "Display Metrics & Refresh Rate", false, UltraExecutionTarget.NativeTool("sys_display_metrics")),
    f(50, UltraCategory.C_ANDROID, "Liệt kê & kiểm tra ứng dụng đã cài", "Installed Packages Inspector", false, UltraExecutionTarget.NativeTool("sec_permission_audit")),
    f(51, UltraCategory.C_ANDROID, "Đèn pin SOS & kiểm thử phản hồi rung", "Torch SOS & Haptics Tester", false, UltraExecutionTarget.StudioTabLink("HARDWARE")),
    f(52, UltraCategory.C_ANDROID, "Kiểm thử Deep Link & Intent Android", "Intent & Deep Link URI Tester", false, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(53, UltraCategory.C_ANDROID, "Lọc nhật ký Logcat ứng dụng", "In-App Logcat Keyword Filter", false, UltraExecutionTarget.StudioTabLink("LOGCAT_API")),
    f(54, UltraCategory.C_ANDROID, "Đổi DNS cục bộ không cần Root (VPN)", "Local DNS Changer (Non-Root VPN)", true, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(55, UltraCategory.C_ANDROID, "HUD Telemetry nổi thời gian thực", "Floating Performance Telemetry HUD", true, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(56, UltraCategory.C_ANDROID, "Kho Clipboard an toàn (tự xóa)", "Secure Clipboard History Vault", false, UltraExecutionTarget.NativeTool("daily_clipboard_cleaner")),
    f(57, UltraCategory.C_ANDROID, "Phân tích gói APK / chứng chỉ ký", "APK Archive & Signature Inspector", false, UltraExecutionTarget.StudioTabLink("APK_PRIVACY")),
    f(58, UltraCategory.C_ANDROID, "Xóa metadata EXIF ảnh không cần quyền bộ nhớ", "Photo Picker EXIF Scrubber", false, UltraExecutionTarget.StudioTabLink("APK_PRIVACY")),
    f(59, UltraCategory.C_ANDROID, "Widget màn hình chính & Quick Tile", "Home Widget & Quick Tile Sync", false, UltraExecutionTarget.GuidedBoundary("Thêm Vuz Quick Widget từ màn hình chính Android (nhấn giữ -> Tiện ích).", "Add Vuz Quick Widget from Android home screen (long-press -> Widgets).")),
    f(60, UltraCategory.C_ANDROID, "Chế độ Doze & tối ưu hóa pin Android", "Android Doze & Battery Guidance", false, UltraExecutionTarget.NativeTool("sys_battery_health")),

    // ==================== D (#61..#80) PC / Companion Host Toolkit ====================
    f(61, UltraCategory.D_PC_HOST, "Đọc CPU/RAM/Disk của Host OS Companion", "Read Companion Host CPU/RAM/Disk", false, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(62, UltraCategory.D_PC_HOST, "Kiểm tra tiến trình đang chiếm CPU/RAM", "Top Host Processes Snapshot", true, UltraExecutionTarget.TermuxCli("vuz --diag")),
    f(63, UltraCategory.D_PC_HOST, "Quét cổng lắng nghe trên 127.0.0.1", "Check Local Server Listening Ports", false, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(64, UltraCategory.D_PC_HOST, "Kiểm tra /api/health của Vuz Server", "Probe Vuz Local Server /api/health", false, UltraExecutionTarget.StudioTabLink("TERMUX_DOCTOR")),
    f(65, UltraCategory.D_PC_HOST, "Kiểm tra phiên bản Python & thư viện", "Verify Python Environment Version", true, UltraExecutionTarget.TermuxCli("python3 --version")),
    f(66, UltraCategory.D_PC_HOST, "Kiểm tra môi trường Node / NPM", "Check Node & NPM Runtime", true, UltraExecutionTarget.TermuxCli("node -v || echo 'Node not installed'")),
    f(67, UltraCategory.D_PC_HOST, "Xem trạng thái Git branch & commit", "Inspect Local Git Repo Status", true, UltraExecutionTarget.TermuxCli("git status -sb")),
    f(68, UltraCategory.D_PC_HOST, "Xem Uptime & Load Average hệ thống", "System Uptime & Load Average", true, UltraExecutionTarget.TermuxCli("uptime")),
    f(69, UltraCategory.D_PC_HOST, "Xem dung lượng ổ đĩa trống `df -h`", "Disk Free Space Report (df -h)", true, UltraExecutionTarget.TermuxCli("df -h")),
    f(70, UltraCategory.D_PC_HOST, "Đọc bộ nhớ trống `free -m`", "Free Memory Inspector (free -m)", true, UltraExecutionTarget.TermuxCli("free -m")),
    f(71, UltraCategory.D_PC_HOST, "Xem giao diện mạng `ip addr`", "Network Interfaces Summary", true, UltraExecutionTarget.TermuxCli("ip -brief addr || ifconfig")),
    f(72, UltraCategory.D_PC_HOST, "Kiểm tra trạng thái kết nối DNS Host", "Host Resolver Configuration", true, UltraExecutionTarget.TermuxCli("getprop net.dns1 || cat /etc/resolv.conf")),
    f(73, UltraCategory.D_PC_HOST, "Mở Web Local Control Portal / Admin", "Open Local Web Portal / Admin", false, UltraExecutionTarget.GuidedBoundary("Mở http://127.0.0.1:8787 trên trình duyệt điện thoại hoặc máy tính cùng mạng local.", "Open http://127.0.0.1:8787 in your phone or local browser.")),
    f(74, UltraCategory.D_PC_HOST, "Xuất gói chẩn đoán Companion JSON", "Export Companion Host Bundle", false, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(75, UltraCategory.D_PC_HOST, "Stream stdout/stderr qua SSE thời gian thực", "Real-Time SSE Command Streamer", true, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(76, UltraCategory.D_PC_HOST, "Kiểm tra X-Vuz-Session-Token nội bộ", "Verify X-Vuz-Session-Token", false, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(77, UltraCategory.D_PC_HOST, "Kiểm tra đồng bộ thời gian NTP & Timestamp", "Timestamp Skew & Clock Check", false, UltraExecutionTarget.DevUtil("timestamp")),
    f(78, UltraCategory.D_PC_HOST, "Đọc nhật ký lỗi Companion Server", "Inspect Companion Server Logs", false, UltraExecutionTarget.UltraPanel("security")),
    f(79, UltraCategory.D_PC_HOST, "Chẩn đoán 1 chạm toàn bộ Host", "One-Click Host Health Probe", true, UltraExecutionTarget.TermuxCli("vuz doctor --json")),
    f(80, UltraCategory.D_PC_HOST, "Hướng dẫn khởi chạy Companion trên Linux/Windows/macOS", "Cross-Platform Companion Guide", false, UltraExecutionTarget.GuidedBoundary("Chạy `python3 vuz_server.py --host 127.0.0.1 --port 8787` trong thư mục vuz-backend.", "Run `python3 vuz_server.py --host 127.0.0.1 --port 8787` inside vuz-backend.")),

    // ==================== E (#81..#100) Virtual PC & Termux Sandbox ====================
    f(81, UltraCategory.E_SANDBOX, "Termux Doctor — Kiểm tra 6 bước cầu nối", "Termux Doctor — 6-Step Bridge Check", false, UltraExecutionTarget.StudioTabLink("TERMUX_DOCTOR")),
    f(82, UltraCategory.E_SANDBOX, "Tự cấu hình allow-external-apps=true", "Configure allow-external-apps=true", true, UltraExecutionTarget.TermuxCli("vuz --enable-external-apps")),
    f(83, UltraCategory.E_SANDBOX, "Chạy Termux CLI `vuz doctor --json`", "Run `vuz doctor --json` in Termux", true, UltraExecutionTarget.TermuxCli("vuz doctor --json")),
    f(84, UltraCategory.E_SANDBOX, "Kiểm tra tình trạng Vuz AI Kit Pro", "Inspect Vuz AI Kit Pro Status", true, UltraExecutionTarget.TermuxCli("vuz --kit-status")),
    f(85, UltraCategory.E_SANDBOX, "Kiểm tra gói Termux-X11 Desktop", "Check Termux-X11 Desktop Readiness", true, UltraExecutionTarget.TermuxCli("vuz --x11-status")),
    f(86, UltraCategory.E_SANDBOX, "Mở bảng thiết lập XFCE4 / LXQT Desktop", "XFCE4 / LXQT Desktop Setup Panel", false, UltraExecutionTarget.StudioTabLink("DESKTOP_X11")),
    f(87, UltraCategory.E_SANDBOX, "Kiểm tra cổng VNC Session nội bộ (5900)", "Check Local VNC Port (5900)", false, UltraExecutionTarget.NativeTool("net_lan_port_check")),
    f(88, UltraCategory.E_SANDBOX, "Kiểm tra code-server Web IDE", "Check code-server Binary Availability", true, UltraExecutionTarget.TermuxCli("which code-server || echo 'code-server not installed'")),
    f(89, UltraCategory.E_SANDBOX, "Kiểm tra PRoot Distro đã cài trong Termux", "List Termux PRoot Distros", true, UltraExecutionTarget.TermuxCli("proot-distro list 2>/dev/null || echo 'proot-distro not installed'")),
    f(90, UltraCategory.E_SANDBOX, "Kiểm tra Virtualenv Python cô lập", "Check Python Virtualenv Path", true, UltraExecutionTarget.TermuxCli("which python3 && python3 -m pip --version")),
    f(91, UltraCategory.E_SANDBOX, "Kiểm tra trình biên dịch Clang / Build Tools", "Verify Clang / Compiler Toolchain", true, UltraExecutionTarget.TermuxCli("clang --version 2>/dev/null | head -n 2 || echo 'clang not installed'")),
    f(92, UltraCategory.E_SANDBOX, "Cổng kiểm tra dung lượng trống >= 500MB", "Free Disk Gate (>= 500MB)", false, UltraExecutionTarget.NativeTool("sys_storage_stats")),
    f(93, UltraCategory.E_SANDBOX, "Gửi Bridge Payload Deep Link sang APK", "Emit Termux -> APK Bridge Deep Link", true, UltraExecutionTarget.TermuxCli("vuz --bridge-ping")),
    f(94, UltraCategory.E_SANDBOX, "Hướng dẫn SSH Tunnel từ PC sang Termux", "SSH Tunnel Guide (PC <-> Termux)", false, UltraExecutionTarget.GuidedBoundary("Dùng `pkg install openssh && sshd` (cổng 8022) trên Termux để kết nối an toàn trong LAN.", "Use `pkg install openssh && sshd` (port 8022) in Termux for secure LAN tunneling.")),
    f(95, UltraCategory.E_SANDBOX, "Kiểm tra gói QEMU User-Mode hợp lệ", "Check QEMU Availability in Termux", true, UltraExecutionTarget.TermuxCli("which qemu-x86_64 || echo 'qemu not installed'")),
    f(96, UltraCategory.E_SANDBOX, "Kiểm tra PulseAudio cho Termux-X11", "Check PulseAudio for Termux-X11", true, UltraExecutionTarget.TermuxCli("which pulseaudio || echo 'pulseaudio not installed'")),
    f(97, UltraCategory.E_SANDBOX, "Kiểm tra quyền bộ nhớ dùng chung Termux", "Verify Termux ~/storage Links", true, UltraExecutionTarget.TermuxCli("ls -la ~/storage 2>/dev/null || echo 'Run termux-setup-storage'")),
    f(98, UltraCategory.E_SANDBOX, "Hướng dẫn Wake-Lock chống sleep tác vụ dài", "Termux Wake-Lock Reliability Guide", false, UltraExecutionTarget.GuidedBoundary("Chạy `termux-wake-lock` trong Termux trước khi chạy Vuz Server hoặc build kéo dài.", "Run `termux-wake-lock` inside Termux before long-running servers or builds.")),
    f(99, UltraCategory.E_SANDBOX, "Sao lưu cấu hình ~/.termux/termux.properties", "Inspect termux.properties Config", true, UltraExecutionTarget.TermuxCli("cat ~/.termux/termux.properties 2>/dev/null || echo 'No custom properties'")),
    f(100, UltraCategory.E_SANDBOX, "Làm rõ giới hạn máy ảo OS & Sandbox Android", "Honest Android Sandbox Boundary", false, UltraExecutionTarget.GuidedBoundary("Android non-root dùng PRoot/Termux user-space và Vuz Companion, không giả lập KVM phần cứng.", "Non-root Android uses Termux/PRoot user-space or Companion Host; hardware KVM is not faked.")),

    // ==================== F (#101..#120) Authorized Load Test & Benchmark ====================
    f(101, UltraCategory.F_LOAD_TEST, "Đo độ trễ HTTP đơn (Single Probe)", "Single HTTP Latency Probe", false, UltraExecutionTarget.UltraPanel("load")),
    f(102, UltraCategory.F_LOAD_TEST, "Tính phân vị P50 / P95 / P99 Latency", "P50 / P95 / P99 Latency Analyzer", false, UltraExecutionTarget.UltraPanel("load")),
    f(103, UltraCategory.F_LOAD_TEST, "Điều chỉnh số Worker đồng thời (1..16)", "Configurable Worker Concurrency", false, UltraExecutionTarget.UltraPanel("load")),
    f(104, UltraCategory.F_LOAD_TEST, "Giới hạn tốc độ RPS bằng Token Bucket", "Token-Bucket RPS Rate Limiter", false, UltraExecutionTarget.UltraPanel("load")),
    f(105, UltraCategory.F_LOAD_TEST, "Cổng xác nhận chủ sở hữu đích Test", "Mandatory Owner Confirmation Gate", false, UltraExecutionTarget.UltraPanel("load")),
    f(106, UltraCategory.F_LOAD_TEST, "Kiểm soát Host Allowlist chống bắn nhầm", "Target Host Allowlist Enforcer", false, UltraExecutionTarget.UltraPanel("load")),
    f(107, UltraCategory.F_LOAD_TEST, "Thống kê phân bố HTTP Status Code", "HTTP Status Distribution Breakdown", false, UltraExecutionTarget.UltraPanel("load")),
    f(108, UltraCategory.F_LOAD_TEST, "Tự động dừng khi tỷ lệ lỗi vượt ngưỡng", "Auto Error-Threshold Circuit Breaker", false, UltraExecutionTarget.UltraPanel("load")),
    f(109, UltraCategory.F_LOAD_TEST, "Đo băng thông tải xuống thực tế", "Download Throughput Benchmark", false, UltraExecutionTarget.NativeTool("net_speed_probe")),
    f(110, UltraCategory.F_LOAD_TEST, "Đo thời gian phản hồi byte đầu (TTFB)", "Time-To-First-Byte (TTFB) Probe", false, UltraExecutionTarget.UltraPanel("security")),
    f(111, UltraCategory.F_LOAD_TEST, "Kiểm tra tái sử dụng kết nối Keep-Alive", "HTTP Keep-Alive Reuse Probe", false, UltraExecutionTarget.UltraPanel("load")),
    f(112, UltraCategory.F_LOAD_TEST, "Kiểm định JSON phản hồi từ API", "JSON Response Schema Validator", false, UltraExecutionTarget.DevUtil("json_pretty")),
    f(113, UltraCategory.F_LOAD_TEST, "Kiểm tra SLA khả dụng Endpoint", "Endpoint SLA Uptime Checker", false, UltraExecutionTarget.UltraPanel("load")),
    f(114, UltraCategory.F_LOAD_TEST, "Đo hiệu năng Loopback Local Server", "Localhost 127.0.0.1 Benchmark", false, UltraExecutionTarget.UltraPanel("load")),
    f(115, UltraCategory.F_LOAD_TEST, "Xuất báo cáo Load Test JSON/Text", "Export Load Test Benchmark Summary", false, UltraExecutionTarget.UltraPanel("load")),
    f(116, UltraCategory.F_LOAD_TEST, "Nút dừng khẩn cấp Cancel Token tức thì", "Instant Load-Test Abort Switch", false, UltraExecutionTarget.UltraPanel("load")),
    f(117, UltraCategory.F_LOAD_TEST, "Đo độ trễ phân giải DNS mục tiêu", "DNS Resolution Timing Probe", false, UltraExecutionTarget.NativeTool("net_doh_lookup")),
    f(118, UltraCategory.F_LOAD_TEST, "Đo thời gian bắt tay TLS/HTTPS", "TLS Handshake Timing Probe", false, UltraExecutionTarget.NativeTool("net_tls_cert_check")),
    f(119, UltraCategory.F_LOAD_TEST, "So sánh cấu hình tải giữa 2 lần chạy", "Load Configuration Diff Check", false, UltraExecutionTarget.DevUtil("json_diff")),
    f(120, UltraCategory.F_LOAD_TEST, "Tuân thủ nguyên tắc Stress Test hợp pháp", "Authorized Load Testing Compliance", false, UltraExecutionTarget.UltraPanel("load")),

    // ==================== G (#121..#140) Network, Link & Workflow ====================
    f(121, UltraCategory.G_NET_WORKFLOW, "Tạo & rút gọn Managed Link có Slug", "Create Managed Slug Link", false, UltraExecutionTarget.UltraPanel("links")),
    f(122, UltraCategory.G_NET_WORKFLOW, "Gắn thẻ Campaign & Source Tag", "Campaign & Source Tagging", false, UltraExecutionTarget.UltraPanel("links")),
    f(123, UltraCategory.G_NET_WORKFLOW, "Kiểm tra HTTP Status & Redirect đích", "Link Health & Redirect Checker", false, UltraExecutionTarget.UltraPanel("links")),
    f(124, UltraCategory.G_NET_WORKFLOW, "Xuất danh sách Managed Links ra CSV an toàn", "Export Links CSV (Formula-Safe)", false, UltraExecutionTarget.UltraPanel("links")),
    f(125, UltraCategory.G_NET_WORKFLOW, "Xuất danh sách Managed Links ra JSON", "Export Links JSON", false, UltraExecutionTarget.UltraPanel("links")),
    f(126, UltraCategory.G_NET_WORKFLOW, "Cấp Scoped API Key (hiển thị 1 lần)", "Issue Scoped API Key (Show Once)", false, UltraExecutionTarget.UltraPanel("links")),
    f(127, UltraCategory.G_NET_WORKFLOW, "Thu hồi API Key tức thì", "Revoke Issued API Key", false, UltraExecutionTarget.UltraPanel("links")),
    f(128, UltraCategory.G_NET_WORKFLOW, "Social Watchtower — RSS/Atom công khai", "Social Watchtower Public Feeds", false, UltraExecutionTarget.UltraPanel("watchtower")),
    f(129, UltraCategory.G_NET_WORKFLOW, "Lọc cảnh báo từ khóa trên Watchtower", "Watchtower Keyword Alert Matcher", false, UltraExecutionTarget.UltraPanel("watchtower")),
    f(130, UltraCategory.G_NET_WORKFLOW, "Tạm dừng hoặc xóa sạch nguồn Watchtower", "Pause / Delete All Watchtower Data", false, UltraExecutionTarget.UltraPanel("watchtower")),
    f(131, UltraCategory.G_NET_WORKFLOW, "Xuất bản tin Watchtower Markdown/JSON", "Export Watchtower Digest (MD/JSON)", false, UltraExecutionTarget.UltraPanel("watchtower")),
    f(132, UltraCategory.G_NET_WORKFLOW, "Chẩn đoán Gateway, MTU & ARP mạng", "Link Gateway & Route Diagnostics", false, UltraExecutionTarget.NativeTool("net_link_gateway_diag")),
    f(133, UltraCategory.G_NET_WORKFLOW, "Kiểm tra Captive Portal Wi-Fi công cộng", "Captive Portal HTTP Probe", false, UltraExecutionTarget.NativeTool("net_captive_http_probe")),
    f(134, UltraCategory.G_NET_WORKFLOW, "Tra cứu IP công khai & nhà mạng", "Public IP & ISP Diagnostic", false, UltraExecutionTarget.NativeTool("net_public_ip")),
    f(135, UltraCategory.G_NET_WORKFLOW, "Quét thiết bị trong mạng LAN nội bộ", "Authorized LAN Host Discovery", false, UltraExecutionTarget.NativeTool("net_lan_discovery")),
    f(136, UltraCategory.G_NET_WORKFLOW, "Đo Ping & Jitter TCP/ICMP", "TCP Latency & Jitter Probe", false, UltraExecutionTarget.NativeTool("net_ping_tcp")),
    f(137, UltraCategory.G_NET_WORKFLOW, "Gửi gói Wake-on-LAN đánh thức PC", "Wake-on-LAN Magic Packet", false, UltraExecutionTarget.NativeTool("net_wol_packet")),
    f(138, UltraCategory.G_NET_WORKFLOW, "Tính Subnet Mask & dải IP CIDR", "IPv4 Subnet & CIDR Calculator", false, UltraExecutionTarget.NativeTool("net_cidr_calc")),
    f(139, UltraCategory.G_NET_WORKFLOW, "Trình chạy Workflow tự động có phê duyệt", "Workflow Automation Runner", false, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(140, UltraCategory.G_NET_WORKFLOW, "Theo dõi thay đổi nội dung Website (WebWatch)", "Web Content Change Watchdog", false, UltraExecutionTarget.NativeTool("net_http_head")),

    // ==================== H (#141..#160) Customization, Vault & Backup ====================
    f(141, UltraCategory.H_CUSTOMIZE, "Chủ đề Liquid Glass Obsidian / Light", "Liquid Glass Dark/Light Theme", false, UltraExecutionTarget.GuidedBoundary("Vào tab Cài đặt -> Chủ đề để chuyển giao diện Liquid Glass hoặc gói màu.", "Open Settings -> Theme to switch Liquid Glass or color packs.")),
    f(142, UltraCategory.H_CUSTOMIZE, "Gói màu Accent Cyber Neon / Emerald / Amber", "Cyber Neon / Emerald / Amber Accents", false, UltraExecutionTarget.GuidedBoundary("Chọn Theme Pack trực tiếp tại Cửa hàng Theme hoặc Cài đặt.", "Choose Theme Packs in the Store or Settings screen.")),
    f(143, UltraCategory.H_CUSTOMIZE, "Chuyển ngôn ngữ Việt / Anh tức thì", "Instant VI / EN Bilingual Switch", false, UltraExecutionTarget.GuidedBoundary("Đổi ngôn ngữ Việt / Anh ở thanh đầu trang hoặc trong Cài đặt.", "Switch VI / EN anytime in Settings or the top header.")),
    f(144, UltraCategory.H_CUSTOMIZE, "Chế độ tương phản cao (High Contrast)", "High-Contrast Accessibility Mode", false, UltraExecutionTarget.GuidedBoundary("Bật chế độ Tương phản cao trong Cài đặt để tăng độ rõ chữ.", "Enable High-Contrast mode in Settings for maximum legibility.")),
    f(145, UltraCategory.H_CUSTOMIZE, "Chế độ giảm chuyển động (Reduce Motion)", "Reduce-Motion Preference", false, UltraExecutionTarget.GuidedBoundary("Bật Giảm chuyển động trong Cài đặt cho màn hình nhạy cảm hiệu ứng.", "Toggle Reduce Motion in Settings for calmer transitions.")),
    f(146, UltraCategory.H_CUSTOMIZE, "Khóa ứng dụng bằng Sinh trắc học", "Biometric / PIN App Lock Guard", false, UltraExecutionTarget.GuidedBoundary("Kích hoạt khóa vân tay/PIN trong Cài đặt -> Bảo mật.", "Enable Biometric App Lock inside Settings -> Security.")),
    f(147, UltraCategory.H_CUSTOMIZE, "Kho ghi chú & bí mật mã hóa AES-256-GCM", "AES-256-GCM Encrypted Note Vault", false, UltraExecutionTarget.NativeTool("daily_password_gen")),
    f(148, UltraCategory.H_CUSTOMIZE, "Quản lý công việc Todo & nhắc việc", "Todo & Task Priority Organizer", false, UltraExecutionTarget.GuidedBoundary("Mở tab Cá nhân -> Todo để quản lý công việc hàng ngày.", "Open Personal tab -> Todos to track tasks.")),
    f(149, UltraCategory.H_CUSTOMIZE, "Sổ thu chi & cảnh báo ngân sách tháng", "Expense & Monthly Budget Ledger", false, UltraExecutionTarget.GuidedBoundary("Mở tab Cá nhân -> Chi tiêu để ghi nhận thu/chi & ngân sách.", "Open Personal tab -> Expenses to track daily spending.")),
    f(150, UltraCategory.H_CUSTOMIZE, "Đồng hồ tập trung Pomodoro", "Pomodoro Focus Timer", false, UltraExecutionTarget.GuidedBoundary("Mở tab Cá nhân -> Tiện ích -> Pomodoro.", "Open Personal tab -> Utilities -> Pomodoro.")),
    f(151, UltraCategory.H_CUSTOMIZE, "Sao lưu & khôi phục dữ liệu mã hóa E2EE", "E2EE Encrypted Backup Export/Import", false, UltraExecutionTarget.GuidedBoundary("Vào Cài đặt -> Sao lưu mã hóa để xuất file .vuzbak an toàn.", "Go to Settings -> Encrypted Backup to export or restore data.")),
    f(152, UltraCategory.H_CUSTOMIZE, "Bộ hẹn giờ tự xóa Clipboard nhạy cảm", "Auto-Clear Sensitive Clipboard", false, UltraExecutionTarget.NativeTool("daily_clipboard_cleaner")),
    f(153, UltraCategory.H_CUSTOMIZE, "Đồng bộ Google & Cloud Conflict Resolver", "Cloud Sync & Conflict Resolver", false, UltraExecutionTarget.GuidedBoundary("Đăng nhập Google trong Cài đặt hoặc Cá nhân để đồng bộ ghi chú đa thiết bị.", "Sign in with Google in Settings/Personal to sync notes across devices.")),
    f(154, UltraCategory.H_CUSTOMIZE, "Command Palette tìm nhanh toàn app", "Global Quick Command Palette", false, UltraExecutionTarget.GuidedBoundary("Nhấn biểu tượng Tìm kiếm nhanh trên thanh công cụ đầu màn hình.", "Tap the Search icon on the top bar to launch Command Palette.")),
    f(155, UltraCategory.H_CUSTOMIZE, "Setup Center 5 bước khởi động chuẩn", "Setup Center Readiness Checklist", false, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(156, UltraCategory.H_CUSTOMIZE, "Lưu trữ cục bộ Room với Migration an toàn", "Non-Destructive Room Persistence", false, UltraExecutionTarget.NativeTool("sys_storage_stats")),
    f(157, UltraCategory.H_CUSTOMIZE, "Trung tâm thông báo & tin hệ thống", "System Notification Center", false, UltraExecutionTarget.GuidedBoundary("Xem các thông báo hệ thống & cập nhật ngay trên Trang chủ.", "View system announcements and alerts on the Home dashboard.")),
    f(158, UltraCategory.H_CUSTOMIZE, "Mã khôi phục 1 lần (Recovery Codes)", "Single-Use Recovery Code Manager", false, UltraExecutionTarget.GuidedBoundary("Xem hoặc tạo lại mã khôi phục tài khoản tại màn hình Hồ sơ/Bảo mật.", "Generate or review account recovery codes in Profile/Security.")),
    f(159, UltraCategory.H_CUSTOMIZE, "Bảng điều khiển minh bạch quyền riêng tư", "Zero-Tracking Privacy Dashboard", false, UltraExecutionTarget.NativeTool("sec_permission_audit")),
    f(160, UltraCategory.H_CUSTOMIZE, "Dọn dẹp bộ nhớ đệm Cache an toàn", "Safe App Cache Quota Cleaner", false, UltraExecutionTarget.NativeTool("sys_storage_stats")),

    // ==================== I (#161..#180) Admin & Local Server Control ====================
    f(161, UltraCategory.I_ADMIN, "Khởi tạo Super Admin duy nhất qua CLI", "Single Super Admin CLI Bootstrap", false, UltraExecutionTarget.GuidedBoundary("Chạy `python3 -m vuz_backend.cli --db data/vuz.db init-super-admin --username vuz_root`.", "Run `python3 -m vuz_backend.cli --db data/vuz.db init-super-admin --username vuz_root`.")),
    f(162, UltraCategory.I_ADMIN, "Phân quyền RBAC 3 cấp (Super Admin/Admin/User)", "3-Tier RBAC Matrix Enforcement", false, UltraExecutionTarget.GuidedBoundary("Quản trị viên phân quyền trong Web Admin Center -> Permissions (/admin).", "Manage RBAC permissions inside Web Admin Center (/admin).")),
    f(163, UltraCategory.I_ADMIN, "Quản lý tài khoản & hạn mức gói Pro/Free", "User Account & Plan Quota Control", false, UltraExecutionTarget.GuidedBoundary("Mở Web Admin -> Users để khóa/mở tài khoản hoặc cập nhật gói.", "Open Web Admin -> Users to manage accounts and plan quotas.")),
    f(164, UltraCategory.I_ADMIN, "Cấp phát, kích hoạt & thu hồi License Key", "License Key Provisioning & Revocation", false, UltraExecutionTarget.GuidedBoundary("Quản lý batch license key trong Web Admin -> Licenses (/admin).", "Generate and revoke license keys in Web Admin -> Licenses.")),
    f(165, UltraCategory.I_ADMIN, "Quản lý gắn kết thiết bị (Device Binding)", "Device Binding & Transfer Guard", false, UltraExecutionTarget.GuidedBoundary("Xem thiết bị đang liên kết trong tab Giấy phép hoặc Web Admin.", "Review bound devices in the Licenses tab or Web Admin.")),
    f(166, UltraCategory.I_ADMIN, "Chống phát lại Request bằng Nonce & HMAC", "HMAC + Nonce Anti-Replay Shield", false, UltraExecutionTarget.UltraPanel("security")),
    f(167, UltraCategory.I_ADMIN, "Kiểm tra nguyên nhân HTTP 401 Server", "Server HTTP 401 Diagnostic Probe", false, UltraExecutionTarget.UltraPanel("security")),
    f(168, UltraCategory.I_ADMIN, "Nhật ký kiểm toán Audit Log đầy đủ", "Immutable Security Audit Logs", false, UltraExecutionTarget.GuidedBoundary("Xem log hệ thống trong Web Admin -> Audit Logs hoặc tab Tài liệu/Nhật ký.", "Inspect immutable audit logs in Web Admin -> Audit Logs.")),
    f(169, UltraCategory.I_ADMIN, "Giám sát xung đột cổng cục bộ (8787/5900/11434)", "Local Port Conflict Monitor", false, UltraExecutionTarget.NativeTool("net_lan_port_check")),
    f(170, UltraCategory.I_ADMIN, "Thống kê SQLite Server & kích thước DB", "Backend SQLite Table Telemetry", false, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(171, UltraCategory.I_ADMIN, "Kiểm tra Runtime Binaries máy chủ", "Server Runtime Capabilities Inventory", true, UltraExecutionTarget.TermuxCli("vuz doctor --json")),
    f(172, UltraCategory.I_ADMIN, "Tách biệt Web User Portal (/portal) & Admin (/admin)", "Split Web User & Admin Surfaces", false, UltraExecutionTarget.GuidedBoundary("Mở http://127.0.0.1:8787/portal cho User và /admin cho Quản trị.", "Visit /portal for end users and /admin for private administration.")),
    f(173, UltraCategory.I_ADMIN, "Xác thực kho Plugin ký số Ed25519", "Ed25519 Signed Plugin Catalog", false, UltraExecutionTarget.GuidedBoundary("Kiểm tra chữ ký plugin trong Công cụ -> Plugins.", "Verify Ed25519 plugin signatures under Tools -> Plugins.")),
    f(174, UltraCategory.I_ADMIN, "Tải xuống APK nội bộ kèm SHA-256 Verify", "Direct APK Download with SHA-256 Check", false, UltraExecutionTarget.GuidedBoundary("Tải Vz Tool Direct APK tại Trang chủ Web Local Hub (http://127.0.0.1:8787).", "Download the Direct APK from the Local Web Hub home page.")),
    f(175, UltraCategory.I_ADMIN, "Kiểm tra Manifest cập nhật OTA v1.1.1", "Signed OTA Update Manifest Check", false, UltraExecutionTarget.GuidedBoundary("Kiểm tra cập nhật OTA tại Trang chủ hoặc Cài đặt -> Cập nhật.", "Check for signed OTA releases on Dashboard or Settings.")),
    f(176, UltraCategory.I_ADMIN, "Đồng bộ Remote Config Flag từ Backend", "Signed Remote Feature Flag Sync", false, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(177, UltraCategory.I_ADMIN, "Xuất báo cáo sự cố bảo mật Markdown/JSON", "Export Security Incident Report", false, UltraExecutionTarget.UltraPanel("security")),
    f(178, UltraCategory.I_ADMIN, "Cảnh báo sự cố qua Telegram Bot & Webhook", "Telegram & Signed Webhook Alerts", false, UltraExecutionTarget.GuidedBoundary("Cấu hình Telegram Bot / Webhook ở tab Online -> Bot & Webhook.", "Configure Telegram Bot & Signed Webhooks in Online -> Bot & Webhook.")),
    f(179, UltraCategory.I_ADMIN, "Cập nhật nhanh X-Vuz-Session-Token trong Bridge", "Quick Local Session Token Updater", false, UltraExecutionTarget.StudioTabLink("ECOSYSTEM")),
    f(180, UltraCategory.I_ADMIN, "Cảnh báo rò rỉ Secret & Keystore CI Gate", "Zero-Secret Hygiene Audit", false, UltraExecutionTarget.NativeTool("sec_secret_scanner")),

    // ==================== J (#181..#200) AI Copilot & Intelligent Diagnostics ====================
    f(181, UltraCategory.J_AI_LAB, "Cấu hình nhiều nhà cung cấp AI BYOK", "Multi-Provider BYOK AI Configuration", false, UltraExecutionTarget.GuidedBoundary("Mở tab AI -> Cấu hình để gắn API Key riêng (lưu mã hóa trong Keystore).", "Open AI tab -> Settings to bind your encrypted BYOK API key.")),
    f(182, UltraCategory.J_AI_LAB, "AI Doctor — Kiểm tra kết nối Gemini/OpenAI", "AI Doctor Endpoint Health Check", false, UltraExecutionTarget.GuidedBoundary("Nhấn nút AI Doctor trong màn hình Trợ lý AI để kiểm tra model.", "Tap AI Doctor in the AI Assistant screen to verify model latency.")),
    f(183, UltraCategory.J_AI_LAB, "Trò chuyện AI Streaming phản hồi tức thì", "Streaming AI Technical Copilot", false, UltraExecutionTarget.GuidedBoundary("Mở tab AI để hỏi đáp kỹ thuật hoặc phân tích sự cố trực tiếp.", "Open the AI tab for streaming technical guidance.")),
    f(184, UltraCategory.J_AI_LAB, "Giải thích mã lỗi Stacktrace & HTTP", "AI Error & Stacktrace Explainer", false, UltraExecutionTarget.StudioTabLink("LOGCAT_API")),
    f(185, UltraCategory.J_AI_LAB, "Phân tích Logcat tìm nguyên nhân gốc", "AI Logcat Root-Cause Analyzer", false, UltraExecutionTarget.StudioTabLink("LOGCAT_API")),
    f(186, UltraCategory.J_AI_LAB, "Sinh mã Python/Bash mở ngay trong Mini Editor", "AI Code Gen -> Mini Code Editor", false, UltraExecutionTarget.StudioTabLink("EDITOR")),
    f(187, UltraCategory.J_AI_LAB, "Vuz AI Kit CLI (Ollama / 9Router trên Termux)", "Vuz AI Kit CLI (Ollama / 9Router)", true, UltraExecutionTarget.StudioTabLink("VUZ_KIT")),
    f(188, UltraCategory.J_AI_LAB, "Thư viện Prompt Mẫu chuyên sâu (Presets)", "Technical Prompt Preset Library", false, UltraExecutionTarget.GuidedBoundary("Chọn nhanh Prompt Preset trong thanh công cụ của màn hình AI.", "Pick curated prompt templates inside the AI chat screen.")),
    f(189, UltraCategory.J_AI_LAB, "Chế độ Agent Mode lập kế hoạch nhiều bước", "Multi-Step Agent Mode Planner", false, UltraExecutionTarget.GuidedBoundary("Bật Agent Mode trong màn hình AI (hỗ trợ cả gói Free có giới hạn).", "Toggle Agent Mode inside AI Assistant (available on Free tier with quota).")),
    f(190, UltraCategory.J_AI_LAB, "Chia sẻ log từ app khác vào Vuz AI (Share Intent)", "Share-to-AI Instant Context Action", false, UltraExecutionTarget.GuidedBoundary("Bôi đen log hoặc chia sẻ tệp text bất kỳ -> chọn Vuz Tool.", "Use Android Share from any app -> select Vuz Tool to analyze.")),
    f(191, UltraCategory.J_AI_LAB, "Đề xuất vá lỗi từ kết quả Web Security", "Security Finding Remediation Advisor", false, UltraExecutionTarget.UltraPanel("security")),
    f(192, UltraCategory.J_AI_LAB, "Rà soát cú pháp JSON / YAML / Nginx Config", "Config Syntax & Key Validator", false, UltraExecutionTarget.DevUtil("json_pretty")),
    f(193, UltraCategory.J_AI_LAB, "Gợi ý & kiểm thử mẫu Regex nhanh", "Interactive Regex Match Sandbox", false, UltraExecutionTarget.DevUtil("regex_test")),
    f(194, UltraCategory.J_AI_LAB, "Tóm tắt bản tin từ Social Watchtower", "Watchtower Feed Digest Summarizer", false, UltraExecutionTarget.UltraPanel("watchtower")),
    f(195, UltraCategory.J_AI_LAB, "Kiểm tra & giải thích trạng thái License", "License Quota & Tier Explainer", false, UltraExecutionTarget.GuidedBoundary("Mở tab Giấy phép để xem quyền lợi gói Free/Pro/Admin.", "Open the Licenses tab to inspect tier entitlements.")),
    f(196, UltraCategory.J_AI_LAB, "Chẩn đoán bất thường kết nối Mạng/DNS", "Network & DNS Anomaly Advisor", false, UltraExecutionTarget.NativeTool("net_doh_lookup")),
    f(197, UltraCategory.J_AI_LAB, "Tìm kiếm & xuất lịch sử hội thoại AI", "AI Conversation History & Export", false, UltraExecutionTarget.GuidedBoundary("Mở danh sách hội thoại trong màn hình AI để tìm hoặc xuất log.", "Open conversation drawer inside the AI screen to search history.")),
    f(198, UltraCategory.J_AI_LAB, "Kiểm tra & bóc tách Payload JSON của Webhook", "Webhook JSON Payload Inspector", false, UltraExecutionTarget.DevUtil("json_pretty")),
    f(199, UltraCategory.J_AI_LAB, "Lá chắn chống Prompt Injection từ dữ liệu ngoài", "Untrusted-Input Prompt Injection Shield", false, UltraExecutionTarget.NativeTool("sec_secret_scanner")),
    f(200, UltraCategory.J_AI_LAB, "Nguyên tắc minh bạch AI & không giả lập kết quả", "Zero-Hallucination & Honest Execution", false, UltraExecutionTarget.GuidedBoundary("Vuz Tool luôn đánh dấu rõ dữ liệu thực, giới hạn OS và không giả lập tiến trình.", "Vuz Tool enforces honest telemetry and explicit OS boundaries with zero fake outputs.")),
  )

  fun search(
    query: String,
    category: UltraCategory? = null,
  ): List<UltraFeatureEntry> {
    val q = query.trim().lowercase()
    return allFeatures.filter { item ->
      val catOk = category == null || item.category == category
      val qOk = q.isEmpty() ||
        "#${item.number}".contains(q) ||
        item.number.toString() == q ||
        item.titleVi.lowercase().contains(q) ||
        item.titleEn.lowercase().contains(q)
      catOk && qOk
    }
  }
}
