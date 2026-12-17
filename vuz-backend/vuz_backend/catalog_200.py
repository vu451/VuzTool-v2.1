"""VZ TOOL ULTRA 200+ Features Catalog (Categories A-J, #1-#200) for Web Portal & API."""

from __future__ import annotations

from typing import Any, Dict, List, Optional

CATEGORIES: List[Dict[str, str]] = [
    {"code": "A", "title_vi": "A. Web & Dev Formatters", "title_en": "A. Web & Dev Formatters"},
    {"code": "B", "title_vi": "B. Bảo mật & Kiểm định", "title_en": "B. Security & Diagnostics"},
    {"code": "C", "title_vi": "C. Thiết bị Android", "title_en": "C. Android Toolkit"},
    {"code": "D", "title_vi": "D. Companion Host OS", "title_en": "D. PC / Host Toolkit"},
    {"code": "E", "title_vi": "E. Termux & Lab Sandbox", "title_en": "E. Virtual PC & Sandbox"},
    {"code": "F", "title_vi": "F. Authorized Load Test", "title_en": "F. Authorized Load Test"},
    {"code": "G", "title_vi": "G. Mạng, DNS & Workflow", "title_en": "G. Network, Link & Workflow"},
    {"code": "H", "title_vi": "H. Giao diện, Vault & Backup", "title_en": "H. Customization & Vault"},
    {"code": "I", "title_vi": "I. Quản trị, RBAC & Server", "title_en": "I. Admin & Local Control"},
    {"code": "J", "title_vi": "J. AI Copilot & Prompt Lab", "title_en": "J. AI & Intelligent Diagnostics"},
]

_CAT_SPECS: List[tuple[str, List[tuple[str, str, str, str]]]] = [
    ("A", [
        ("JSON Formatter & Validator", "Định dạng & kiểm tra JSON", "web_dev_util", "json_pretty"),
        ("JSON Minifier", "Thu gọn JSON (Minify)", "web_dev_util", "json_minify"),
        ("Safe XML Formatter (No XXE)", "Định dạng XML an toàn", "web_dev_util", "xml_safe"),
        ("URL Encode / Decode", "Mã hóa / Giải mã URL", "web_dev_util", "url_encode"),
        ("Base64 Encode", "Mã hóa Base64", "web_dev_util", "b64_encode"),
        ("Base64 Decode", "Giải mã Base64", "web_dev_util", "b64_decode"),
        ("Regex Pattern Tester", "Kiểm thử Regex", "web_dev_util", "regex_test"),
        ("JWT Claims Decoder", "Giải mã JWT Header/Claims", "web_dev_util", "jwt_decode"),
        ("SHA-256 Digest Calculator", "Băm SHA-256 văn bản", "web_dev_util", "sha256"),
        ("Timestamp <-> ISO-8601", "Chuyển Unix Timestamp <-> ISO", "web_dev_util", "timestamp"),
        ("Password Entropy Scorer", "Đo độ mạnh & Entropy mật khẩu", "web_dev_util", "entropy"),
        ("UUIDv4 Generator", "Tạo UUIDv4", "web_dev_util", "uuid4"),
        ("JSON Config Key Diff", "So sánh khóa JSON Config", "web_dev_util", "json_pretty"),
        ("HTTPS Header & Latency", "Kiểm tra Header & Latency HTTPS", "web_inspect", "secInspect"),
        ("SSL/TLS Certificate Probe", "Kiểm tra chứng chỉ SSL/TLS", "web_inspect", "secInspect"),
        ("Robots & Sitemap Probe", "Kiểm tra Robots & Sitemap", "web_inspect", "secInspect"),
        ("DNS Record Lookup (SSRF-Safe)", "Tra cứu DNS công khai an toàn", "dns_lookup", "dnsLookup"),
        ("HTTP Redirect Chain Tracer", "Theo dõi chuỗi Redirect", "links", "secLinks"),
        ("Webhook Payload Formatter", "Kiểm tra JSON Webhook Payload", "web_dev_util", "json_pretty"),
        ("QR Code & Clean URL", "Tạo mã QR & làm sạch URL", "web_dev_util", "qr_gen"),
    ]),
    ("B", [
        ("Web Security Score (0-100)", "Chấm điểm Web Security (0-100)", "web_inspect", "secInspect"),
        ("HSTS, CSP & Frame Audit", "Kiểm tra HSTS, CSP & Frame", "web_inspect", "secInspect"),
        ("Secret & API Key Scanner", "Quét Secret lộ lọt", "android_app", "sec_secret_scanner"),
        ("Weak Credential Audit", "Kiểm tra mật khẩu yếu", "web_dev_util", "entropy"),
        ("HTTP 401 Root-Cause Doctor", "Chẩn đoán lỗi HTTP 401", "auth_diag", "secDiag"),
        ("App Permission Audit", "Kiểm tra quyền ứng dụng Android", "android_app", "sec_permission_audit"),
        ("APK SHA-256 Signature", "Xác minh chữ ký SHA-256 APK", "android_app", "apk_privacy"),
        ("EXIF/GPS Image Scrubber", "Xóa sạch EXIF/GPS ảnh", "android_app", "apk_privacy"),
        ("Bridge Deep Link Guard", "Kiểm tra Deep Link Bridge", "termux_cli", "vuz doctor --json"),
        ("TLS Protocol Verification", "Kiểm tra TLS & Cipher", "web_inspect", "secInspect"),
        ("Authorized LAN Port Check", "Kiểm tra cổng nội bộ được phép", "admin_diag", "serverDiagnostics"),
        ("Phishing URL Heuristics", "Kiểm tra liên kết lừa đảo", "android_app", "sec_url_phishing_heuristics"),
        ("Shizuku Privilege Matrix", "Kiểm tra quyền ADB/Shizuku", "android_app", "ecosystem"),
        ("Termux Policy Guard Audit", "Kiểm tra chính sách Termux Bridge", "termux_cli", "vuz doctor --json"),
        ("SSH Key Hash Audit", "Kiểm tra dấu vân tay SSH", "android_app", "sec_hash_toolkit"),
        ("Plugin SHA-256 Integrity", "Kiểm tra toàn vẹn Plugin", "plugins", "secPlugins"),
        ("HMAC-SHA256 Anti-Replay", "Xác thực HMAC Anti-Replay", "auth_diag", "secDiag"),
        ("Zero-Plaintext Secret Gate", "Rà soát bí mật không lưu thô", "android_app", "sec_secret_scanner"),
        ("Tracking Param Stripper", "Gỡ tham số theo dõi UTM/fbclid", "android_app", "net_url_sanitizer"),
        ("Security Audit Export (MD)", "Xuất báo cáo bảo mật Markdown", "admin_diag", "serverDiagnostics"),
    ]),
    ("C", [
        ("Device Hardware & ABI", "Thông tin phần cứng SoC & ABI", "android_app", "sys_device_info"),
        ("Battery Health & Temp", "Nhiệt độ & sức khỏe pin", "android_app", "sys_battery_health"),
        ("CPU Core & Frequency", "Xung nhịp & lõi CPU", "android_app", "sys_cpu_monitor"),
        ("RAM & Heap Inspector", "Phân tích RAM & Heap", "android_app", "sys_memory_info"),
        ("Internal Storage Stats", "Dung lượng lưu trữ nội bộ", "android_app", "sys_storage_stats"),
        ("Wi-Fi Signal & Speed", "Trạng thái Wi-Fi & tốc độ", "android_app", "net_wifi_info"),
        ("Connectivity & Gateway", "Trạng thái kết nối & Gateway", "android_app", "net_connectivity_state"),
        ("Live Hardware Sensors", "Kiểm thử cảm biến thiết bị", "android_app", "hardware"),
        ("Display DPI & Refresh Rate", "DPI, độ phân giải & Hz", "android_app", "sys_display_metrics"),
        ("Installed Packages List", "Liệt kê ứng dụng đã cài", "android_app", "sec_permission_audit"),
        ("Torch SOS & Haptics", "Đèn pin SOS & kiểm thử rung", "android_app", "hardware"),
        ("Intent & Deep Link Tester", "Kiểm thử Deep Link Bridge", "termux_cli", "vuz --bridge-ping"),
        ("Logcat Keyword Filter", "Lọc Logcat ứng dụng", "android_app", "logcat"),
        ("Non-Root Local DNS VPN", "Đổi DNS cục bộ VPN không Root", "android_app", "ecosystem"),
        ("Floating Telemetry HUD", "Cửa sổ nổi Telemetry HUD", "android_app", "ecosystem"),
        ("Secure Clipboard Vault", "Kho Clipboard tự xóa", "android_app", "daily_clipboard_cleaner"),
        ("APK Signature Verifier", "Kiểm định chữ ký APK", "android_app", "apk_privacy"),
        ("Zero-Perm Photo Picker EXIF", "Xem/Xóa EXIF không cần quyền", "android_app", "apk_privacy"),
        ("Home Screen Widget Sync", "Đồng bộ Widget màn hình chính", "guided", "home_widget"),
        ("Android Doze Guidance", "Kiểm tra tối ưu hóa pin Doze", "android_app", "sys_battery_health"),
    ]),
    ("D", [
        ("Companion CPU/RAM/Disk", "Đọc CPU/RAM/Disk Host OS", "host_metrics", "secDiag"),
        ("Top Host Processes", "Tiến trình Host đang chạy", "termux_cli", "vuz --diag"),
        ("Local Port Monitor", "Giám sát cổng cục bộ", "admin_diag", "serverDiagnostics"),
        ("Local Server Health Probe", "Kiểm tra /api/health Server", "auth_diag", "secDiag"),
        ("Python Environment Check", "Kiểm tra Python Host", "termux_cli", "python3 --version"),
        ("Node / NPM Check", "Kiểm tra Node & NPM", "termux_cli", "node -v"),
        ("Git Repository Status", "Xem trạng thái Git repo", "termux_cli", "git status -sb"),
        ("System Uptime & Load Avg", "Thời gian hoạt động & Load Avg", "admin_diag", "serverDiagnostics"),
        ("Disk Space Report", "Dung lượng đĩa trống", "host_metrics", "secDiag"),
        ("Memory Breakdown", "Thống kê bộ nhớ RAM", "host_metrics", "secDiag"),
        ("Network Interface Summary", "Thông số giao diện mạng", "termux_cli", "ip -brief addr"),
        ("Host DNS Resolver", "Cấu hình DNS của Host", "dns_lookup", "dnsLookup"),
        ("Web Local Control Hub", "Cổng điều khiển Web Local", "guided", "web_hub"),
        ("Host Diagnostics Bundle", "Xuất gói chẩn đoán Host", "admin_diag", "serverDiagnostics"),
        ("SSE Log Streamer", "Stream stdout/stderr qua SSE", "termux_cli", "vuz doctor --json"),
        ("Local Session Token Check", "Kiểm tra X-Vuz-Session-Token", "auth_diag", "secDiag"),
        ("Timestamp & Clock Skew", "Kiểm tra lệch giờ thiết bị", "auth_diag", "secDiag"),
        ("Server Error Log Viewer", "Xem nhật ký lỗi & cảnh báo", "admin_diag", "serverDiagnostics"),
        ("One-Click Host Probe", "Chẩn đoán 1 chạm toàn Host", "host_metrics", "secDiag"),
        ("Cross-Platform Companion Guide", "Hướng dẫn chạy Companion PC/Termux", "guided", "companion_start"),
    ]),
    ("E", [
        ("Termux Doctor 6-Step", "Termux Doctor kiểm tra 6 bước", "termux_cli", "vuz doctor --json"),
        ("Enable allow-external-apps", "Bật allow-external-apps=true", "termux_cli", "vuz --enable-external-apps"),
        ("CLI Doctor JSON", "Chạy `vuz doctor --json`", "termux_cli", "vuz doctor --json"),
        ("Vuz AI Kit Status", "Kiểm tra Vuz AI Kit Pro", "termux_cli", "vuz --kit-status"),
        ("Termux-X11 Readiness", "Kiểm tra Termux-X11 Desktop", "termux_cli", "vuz --x11-status"),
        ("XFCE4 / LXQT Setup", "Thiết lập XFCE4 / LXQT", "termux_cli", "vuz --x11-status"),
        ("VNC Port 5900 Probe", "Kiểm tra cổng VNC 5900", "admin_diag", "serverDiagnostics"),
        ("code-server Web IDE Check", "Kiểm tra code-server IDE", "termux_cli", "which code-server"),
        ("PRoot Distro Inventory", "Danh sách PRoot Distro Termux", "termux_cli", "proot-distro list"),
        ("Python Virtualenv Check", "Kiểm tra pip & virtualenv", "termux_cli", "python3 -m pip --version"),
        ("Clang Toolchain Check", "Kiểm tra trình biên dịch Clang", "termux_cli", "clang --version"),
        ("Disk >= 500MB Gate", "Kiểm tra dung lượng >= 500MB", "host_metrics", "secDiag"),
        ("Bridge Ping Deep Link", "Gửi Deep Link Bridge -> APK", "termux_cli", "vuz --bridge-ping"),
        ("SSH Tunnel LAN Guide", "Hướng dẫn SSH Tunnel LAN", "guided", "ssh_tunnel"),
        ("QEMU Binary Check", "Kiểm tra gói QEMU", "termux_cli", "which qemu-x86_64"),
        ("PulseAudio X11 Check", "Kiểm tra PulseAudio cho X11", "termux_cli", "which pulseaudio"),
        ("Termux Storage Link Check", "Kiểm tra ~/storage Termux", "termux_cli", "ls -la ~/storage"),
        ("Termux Wake-Lock Guide", "Hướng dẫn termux-wake-lock", "guided", "wake_lock"),
        ("termux.properties Check", "Kiểm tra termux.properties", "termux_cli", "vuz --x11-status"),
        ("Honest Sandbox Boundary", "Minh bạch giới hạn máy ảo OS", "guided", "sandbox_honest"),
    ]),
    ("F", [
        ("Single HTTP Latency Probe", "Đo độ trễ HTTP đơn", "load_test", "secInspect"),
        ("P50 / P95 / P99 Analyzer", "Tính phân vị P50/P95/P99", "load_test", "secInspect"),
        ("Concurrency Worker Control", "Điều chỉnh số Worker (1..10)", "load_test", "secInspect"),
        ("Token-Bucket RPS Limiter", "Giới hạn tốc độ RPS", "load_test", "secInspect"),
        ("Owner Confirmation Gate", "Cổng xác nhận chủ sở hữu", "load_test", "secInspect"),
        ("Target Allowlist Enforcer", "Kiểm soát Host Allowlist", "load_test", "secInspect"),
        ("Status Code Distribution", "Thống kê HTTP Status Code", "load_test", "secInspect"),
        ("Error Circuit Breaker", "Tự dừng khi vượt ngưỡng lỗi", "load_test", "secInspect"),
        ("Download Speed Benchmark", "Đo băng thông tải xuống", "android_app", "net_speed_probe"),
        ("TTFB Timing Probe", "Đo Time-To-First-Byte", "web_inspect", "secInspect"),
        ("HTTP Keep-Alive Reuse", "Kiểm tra tái sử dụng kết nối", "load_test", "secInspect"),
        ("JSON Response Validator", "Kiểm tra JSON phản hồi", "web_dev_util", "json_pretty"),
        ("Endpoint SLA Uptime", "Kiểm tra SLA khả dụng", "load_test", "secInspect"),
        ("Loopback 127.0.0.1 Bench", "Đo hiệu năng Local Server", "auth_diag", "secDiag"),
        ("Export Benchmark Summary", "Xuất báo cáo Load Test", "load_test", "secInspect"),
        ("Instant Load Abort Switch", "Nút dừng Load Test tức thì", "load_test", "secInspect"),
        ("DNS Resolution Latency", "Đo độ trễ phân giải DNS", "dns_lookup", "dnsLookup"),
        ("TLS Handshake Timing", "Đo thời gian bắt tay TLS", "web_inspect", "secInspect"),
        ("Load Config Comparator", "So sánh cấu hình Load Test", "web_dev_util", "json_pretty"),
        ("Authorized Compliance Gate", "Tuân thủ kiểm thử hợp pháp", "load_test", "secInspect"),
    ]),
    ("G", [
        ("Create Managed Slug Link", "Tạo Managed Link theo Slug", "links", "secLinks"),
        ("Campaign & Source Tagging", "Gắn thẻ Campaign & Source", "links", "secLinks"),
        ("Link Health & Redirect", "Kiểm tra Status & Redirect", "links", "secLinks"),
        ("Export Links CSV Safe", "Xuất Links CSV chống Formula", "links", "secLinks"),
        ("Export Links JSON", "Xuất Links JSON", "links", "secLinks"),
        ("Issue Scoped API Key", "Cấp API Key hiển thị 1 lần", "links", "secLinks"),
        ("Revoke API Key Instantly", "Thu hồi API Key tức thì", "links", "secLinks"),
        ("Watchtower Public RSS/Atom", "Watchtower nguồn RSS công khai", "watchtower", "secWatch"),
        ("Watchtower Keyword Alerts", "Lọc từ khóa cảnh báo", "watchtower", "secWatch"),
        ("Pause / Purge Watchtower", "Tạm dừng hoặc xóa sạch RSS", "watchtower", "secWatch"),
        ("Watchtower Export MD/JSON", "Xuất Watchtower Markdown/JSON", "watchtower", "secWatch"),
        ("Gateway & Route Diagnostics", "Chẩn đoán Gateway & Route", "android_app", "net_link_gateway_diag"),
        ("Captive Portal HTTP Probe", "Kiểm tra Captive Portal Wi-Fi", "android_app", "net_captive_http_probe"),
        ("Public IP & ISP Lookup", "Tra cứu IP công khai", "android_app", "net_public_ip"),
        ("Authorized LAN Discovery", "Quét thiết bị trong LAN", "android_app", "net_lan_discovery"),
        ("TCP Latency & Jitter Probe", "Đo Ping & Jitter TCP", "android_app", "net_ping_tcp"),
        ("Wake-on-LAN Magic Packet", "Gửi gói Wake-on-LAN", "android_app", "net_wol_packet"),
        ("IPv4 Subnet & CIDR Calc", "Tính Subnet & dải IP CIDR", "android_app", "net_cidr_calc"),
        ("Workflow Automation Engine", "Trình chạy Workflow tự động", "android_app", "workflows"),
        ("Web Content Watchdog", "Theo dõi thay đổi nội dung Web", "android_app", "web_watch"),
    ]),
    ("H", [
        ("Liquid Glass Dark/Light", "Giao diện Liquid Glass Sáng/Tối", "guided", "theme_prefs"),
        ("Accent Theme Packs", "Gói màu Cyber/Emerald/Amber", "guided", "theme_prefs"),
        ("VI / EN Bilingual Switch", "Chuyển ngôn ngữ Việt / Anh", "guided", "lang_prefs"),
        ("High-Contrast UI Mode", "Chế độ tương phản cao", "guided", "a11y_prefs"),
        ("Reduce-Motion Preference", "Chế độ giảm chuyển động", "guided", "a11y_prefs"),
        ("Biometric / PIN App Lock", "Khóa ứng dụng Sinh trắc học", "guided", "security_prefs"),
        ("AES-GCM Encrypted Vault", "Kho ghi chú mã hóa AES-GCM", "android_app", "vault"),
        ("Todo & Sprint Organizer", "Quản lý công việc Todo", "android_app", "todos"),
        ("Expense & Budget Ledger", "Sổ thu chi & ngân sách", "android_app", "expenses"),
        ("Pomodoro Focus Timer", "Đồng hồ tập trung Pomodoro", "android_app", "pomodoro"),
        ("E2EE Backup Export/Import", "Sao lưu dữ liệu mã hóa E2EE", "guided", "backup_e2ee"),
        ("Auto-Clear Clipboard", "Tự xóa Clipboard nhạy cảm", "android_app", "daily_clipboard_cleaner"),
        ("Google Cloud Conflict Sync", "Đồng bộ đám mây & xử lý xung đột", "guided", "cloud_sync"),
        ("Global Command Palette", "Tìm kiếm nhanh Command Palette", "guided", "cmd_palette"),
        ("Setup Center Checklist", "Hướng dẫn Setup 5 bước", "guided", "setup_center"),
        ("Room Non-Destructive Store", "Lưu trữ Room bảo toàn dữ liệu", "guided", "room_migration"),
        ("Notification Center", "Trung tâm thông báo hệ thống", "guided", "notifications"),
        ("Single-Use Recovery Codes", "Mã khôi phục tài khoản 1 lần", "account", "secAccount"),
        ("Zero-Tracking Transparency", "Bảng minh bạch quyền riêng tư", "android_app", "sec_permission_audit"),
        ("Safe App Cache Cleaner", "Dọn dẹp bộ nhớ đệm an toàn", "android_app", "sys_storage_stats"),
    ]),
    ("I", [
        ("Single Super Admin CLI", "Khởi tạo Super Admin qua CLI", "admin_diag", "serverDiagnostics"),
        ("3-Tier RBAC Matrix", "Phân quyền RBAC 3 cấp", "admin_route", "permissions"),
        ("User Account & Quota Control", "Quản lý User & gói cước", "admin_route", "users"),
        ("License Key Issue/Revoke", "Cấp & thu hồi License Key", "admin_route", "licenses"),
        ("Device Binding & Transfer", "Quản lý gắn kết thiết bị", "account", "secAccount"),
        ("HMAC + Nonce Anti-Replay", "Chống phát lại HMAC + Nonce", "auth_diag", "secDiag"),
        ("Server 401 Diagnostic Probe", "Chẩn đoán Auth 401 Server", "auth_diag", "secDiag"),
        ("Immutable Audit Logs", "Nhật ký kiểm toán bảo mật", "admin_route", "audit"),
        ("Local Port Conflict Monitor", "Giám sát xung đột cổng local", "admin_diag", "serverDiagnostics"),
        ("SQLite Table & DB Stats", "Thống kê SQLite & dung lượng DB", "admin_diag", "serverDiagnostics"),
        ("Runtime Binary Inventory", "Kiểm tra binary hệ thống", "admin_diag", "serverDiagnostics"),
        ("Split User Portal / Admin", "Tách Web User (/portal) & Admin (/admin)", "admin_diag", "serverDiagnostics"),
        ("Signed Plugin Verification", "Xác thực chữ ký Ed25519 Plugin", "admin_route", "plugins"),
        ("Direct APK SHA-256 Download", "Tải APK Direct + SHA-256", "guided", "apk_download"),
        ("OTA Release Management", "Quản lý OTA v1.1.1", "admin_route", "ota"),
        ("Remote Config Feature Flags", "Đồng bộ Remote Config & Flags", "admin_route", "flags"),
        ("Export Admin Security Report", "Xuất báo cáo Admin Security", "admin_diag", "serverDiagnostics"),
        ("Telegram & Webhook Alerts", "Cảnh báo Telegram & Webhook", "admin_route", "monitoring"),
        ("Local Session Token Gate", "Quản lý X-Vuz-Session-Token", "auth_diag", "secDiag"),
        ("Zero-Secret Hygiene Gate", "Kiểm tra không lộ Secret", "admin_diag", "serverDiagnostics"),
    ]),
    ("J", [
        ("Multi-Provider BYOK Setup", "Cấu hình AI BYOK đa nhà cung cấp", "android_app", "ai_settings"),
        ("AI Doctor Latency Probe", "Kiểm tra kết nối AI Doctor", "android_app", "ai_doctor"),
        ("Streaming AI Chat Copilot", "Trợ lý kỹ thuật AI Streaming", "android_app", "ai_chat"),
        ("AI Stacktrace Explainer", "Giải thích mã lỗi Stacktrace", "android_app", "logcat"),
        ("AI Logcat Root-Cause", "Phân tích Logcat tìm nguyên nhân", "android_app", "logcat"),
        ("AI Code Gen -> Mini Studio", "Sinh mã mở vào Mini Editor", "android_app", "editor"),
        ("Vuz AI Kit CLI (Ollama)", "Vuz AI Kit Ollama / 9Router", "termux_cli", "vuz --kit-status"),
        ("Technical Prompt Presets", "Thư viện Prompt chuyên sâu", "android_app", "ai_chat"),
        ("Agent Mode Multi-Step", "Chế độ Agent lập kế hoạch", "android_app", "ai_chat"),
        ("Share-to-AI Context Action", "Chia sẻ log từ app khác vào AI", "guided", "share_ai"),
        ("Security Remediation Guide", "Đề xuất vá lỗi Web Security", "web_inspect", "secInspect"),
        ("Config JSON/XML Validator", "Rà soát cấu hình JSON/XML", "web_dev_util", "json_pretty"),
        ("Interactive Regex Sandbox", "Kiểm thử biểu thức Regex", "web_dev_util", "regex_test"),
        ("Watchtower Digest Summary", "Tóm tắt bản tin Watchtower", "watchtower", "secWatch"),
        ("License Tier Explainer", "Giải thích quyền lợi License", "account", "secAccount"),
        ("DNS & Network Anomaly Guide", "Chẩn đoán bất thường DNS/Mạng", "dns_lookup", "dnsLookup"),
        ("AI History Search & Export", "Tìm & xuất lịch sử hội thoại AI", "android_app", "ai_chat"),
        ("Webhook Payload Inspector", "Kiểm tra JSON Webhook Payload", "web_dev_util", "json_pretty"),
        ("Untrusted Input Guard", "Chống Prompt Injection dữ liệu ngoài", "android_app", "sec_secret_scanner"),
        ("Honest Execution Principles", "Cam kết minh bạch không giả lập", "guided", "honest_ai"),
    ]),
]


def build_ultra_200_catalog() -> List[Dict[str, Any]]:
    cat_meta = {c["code"]: c for c in CATEGORIES}
    items: List[Dict[str, Any]] = []
    num = 1
    for cat_code, entries in _CAT_SPECS:
        meta = cat_meta[cat_code]
        for title_en, title_vi, exec_kind, target in entries:
            items.append(
                {
                    "number": num,
                    "category": cat_code,
                    "category_vi": meta["title_vi"],
                    "category_en": meta["title_en"],
                    "title_vi": title_vi,
                    "title_en": title_en,
                    "exec_kind": exec_kind,
                    "target": target,
                }
            )
            num += 1
    return items


ULTRA_200_ITEMS: List[Dict[str, Any]] = build_ultra_200_catalog()


def filter_ultra_200_catalog(category: Optional[str] = None, query: str = "") -> List[Dict[str, Any]]:
    cat_norm = (category or "").strip().upper()
    q_norm = (query or "").strip().lower()
    out: List[Dict[str, Any]] = []
    for item in ULTRA_200_ITEMS:
        if cat_norm and cat_norm != "ALL" and item["category"] != cat_norm:
            continue
        if q_norm:
            num_tag = f"#{item['number']}"
            if (
                q_norm not in num_tag
                and q_norm != str(item["number"])
                and q_norm not in item["title_vi"].lower()
                and q_norm not in item["title_en"].lower()
                and q_norm not in item["target"].lower()
            ):
                continue
        out.append(item)
    return out
