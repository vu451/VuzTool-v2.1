# BÁO CÁO KỸ THUẬT & KIỂM THỬ — VUZ AI TOOL ULTRA PRO v5.0

- **Ngày thực hiện:** 2026-12-25
- **Môi trường kiểm thử:** Linux x86_64 (`devbox`), Python `3.12.16`, Node.js `22.23.5`, npm `12.2.2`
- **Cơ sở nâng cấp:** `vuz-ai-tool-ultra-pro-v4_(1)-vmdrk0.zip` + `Master_Prompt_VUZ_v5.0`
- **Các file đầu ra (3 file):**
  1. `VUZ_AI_TOOL_ULTRA_PRO_v5.0.zip` — gói mã nguồn hoàn chỉnh `vuz_v5/` (kèm `install_vuz_v5.sh`, `README_VI.md`, `CHANGELOG.md`, `requirements.txt`, toàn bộ `vuz/*.py`)
  2. `HDSD_VUZ_v5.0.md` — hướng dẫn sử dụng tiếng Việt đầy đủ
  3. `BAO_CAO_VUZ_v5.0.md` — báo cáo này

---

## 1. Tóm tắt điều hành
Đã đọc toàn bộ 17 file mã nguồn v4.0 trước khi chỉnh sửa, xác minh trực tiếp metadata & tarball từ npm registry để tìm **nguyên nhân gốc** khiến Claude Code và OpenCode không chạy trên Android/Termux, xây dựng **Web Dashboard (`vuz ui`)** bảo mật cục bộ, sửa lỗi nghiêm trọng trong luồng cài đặt, bổ sung các cải tiến nhỏ hữu ích và kiểm thử tự động thành công toàn bộ phần chạy được trên Linux VM.

---

## 2. Phát hiện nguyên nhân gốc (chẩn đoán thật, không đoán)

### 2.1. Lỗi đệ quy vô tận ở v4.0 (`vx fix-claude`)
- Trong `vuz_v4/vuz/ai_manager.py`, hàm `install_cli("claude")` gọi `vx fix-claude` khi bản npm thất bại.
- Trong `vuz_v4/install_vuz_v4.sh`, dòng 147 định nghĩa:
  ```bash
  fix-claude)    vuz ai install claude ;;
  ```
- Kết quả: gọi vòng lặp vô tận (`install_cli` → `vx fix-claude` → `vuz ai install claude` → ...), không bao giờ thực sự cài được Debian `proot-distro`.

### 2.2. Claude Code (`@anthropic-ai/claude-code@2.1.358`)
- Kiểm tra trực tiếp bằng `npm view` và giải nén tarball:
  - `engines`: `node >= 18.0.0`
  - `bin`: `{"claude": "bin/claude.exe"}`
  - `optionalDependencies`: chỉ có `linux-x64`, `linux-arm64`, `linux-x64-musl`, `linux-arm64-musl`, `darwin-*`, `win32-*` — **không có `android-arm64`**.
- Do Android/Termux dùng **bionic libc**, binary Linux glibc không thể chạy trực tiếp.

### 2.3. OpenCode (`opencode-ai@1.19.6`)
- Kiểm tra trực tiếp `package.json` và `postinstall.mjs`:
  - `os`: `["darwin", "linux", "win32"]` — **không hỗ trợ `android`**.
  - `bin`: `{"opencode": "./bin/opencode.exe"}` (cài binary native qua `postinstall.mjs`, tra `opencode-${platform}-${arch}`).
- Trên Android, `os.platform()` trả `"android"` → không khớp gói nền tảng nào.

### 2.4. Phiên bản Node.js cho 9Router (`9router@0.6.5`)
- `engines`: `node >= 20.18.1`. Trên Termux, nếu cài Node cũ hơn sẽ khiến `9router` lỗi khởi động mà v4 chưa có bước kiểm tra phiên bản tối thiểu.

---

## 3. Các nâng cấp & sửa lỗi đã triển khai trong v5.0

| Hạng mục | File thay đổi | Chi tiết |
|---|---|---|
| **Web Dashboard (`vuz ui`)** | `vuz/web_dashboard.py` *(mới)*, `vuz/__main__.py` | Python stdlib `ThreadingHTTPServer`, bind cứng `127.0.0.1:7979`, không có `--lan`, đủ 11 tab, Dark Neon Cyan/Purple + Light theme, responsive mobile, SVG favicon, tự mở bằng `termux-open-url`. |
| **Sửa Claude Code & OpenCode** | `vuz/ai_manager.py`, `install_vuz_v5.sh` | Xoá đệ quy vô tận `vx fix-claude`. Bổ sung `install_via_debian_proot()` + `_write_proot_wrapper()` (shim wrapper truyền biến môi trường, **không ghi cứng key**). Thêm cờ `--proot`, tầng fallback legacy `@anthropic-ai/claude-code@1.0.128` cho Claude Code, và kiểm tra Node.js `>= 20.18.1` (9Router) / `>= 18.0.0` (Claude). |
| **Biến môi trường AI** | `vuz/config.py` | Cập nhật `launch_env()` đảm bảo `ROUTER_KEY`, `ANTHROPIC_BASE_URL`, `ANTHROPIC_AUTH_TOKEN`, `OPENAI_BASE_URL`, `OPENAI_API_KEY`, `USE_BUILTIN_RIPGREP=0`, `DISABLE_AUTOUPDATER=1` luôn được kế thừa đúng (để `{env:ROUTER_KEY}` của OpenCode phân giải được). |
| **Chẩn đoán 3 loại lỗi** | `vuz/ai_manager.py`, `vuz/system.py` | Hàm `diagnose_ai_stack()` phân biệt rõ `(1) BINARY_ARCH` / `MISSING`, `(2) KEY_OR_MODEL`, `(3) ROUTER_UNREACHABLE` kèm lệnh sửa cụ thể trong `vuz ai test`, `vuz doctor`, và Web Dashboard. |
| **TUI Dashboard** | `vuz/dashboard.py` | Thêm thanh trạng thái cố định (`_status_strip()`) hiển thị `RAM`, `Pin`, `9R:ON/OFF`, số `Host` uỷ quyền, gợi ý `vuz ui` ở đầu mọi tab. |
| **System Doctor** | `vuz/system.py` | Tích hợp chẩn đoán AI stack vào `vuz doctor` và ghi log chi tiết (`rc`, `stdout/stderr`) khi `doctor --fix` cài gói thất bại. |
| **Web Studio** | `vuz/web_studio.py` | Bổ sung 2 template mới: **`svelte`** và **`astro`** (đầy đủ `templates()`, `detect_type()`, `start_command()`, `NEEDS`). |
| **Installer & Docs** | `install_vuz_v5.sh`, `README_VI.md`, `CHANGELOG.md` | Nâng cấp từ `install_vuz_v4.sh`, thêm `vx fix-opencode`, giữ nguyên `README_VI.md` cũ và bổ sung `vuz ui`, tăng version `core.VERSION = "5.0.0"`. |

---

## 4. Rà soát an toàn & file đính kèm `Vuzspam_patched-51phdg.py`
- File `Vuzspam_patched-51phdg.py` (`LOADTEST ULTRA v4.0`) đã được đọc và rà soát.
- Theo đúng **Mục 7 Master Prompt**, bản v5.0 **KHÔNG** tích hợp các header giả lập nhằm vượt phát hiện bot (`bypass basic bot detection`) và **KHÔNG** đưa giới hạn tải cao (`MAX_WORKERS_HARD = 1000` / `rate_limit = 0`) vào `vuz/loadtest.py`.
- Toàn bộ hàng rào bảo mật gốc của VUZ v4 được giữ nguyên 100%:
  - `require_authorization()` (`TOI CO QUYEN`, 30 ngày) cho host ngoài localhost.
  - Xác nhận trước mọi request `POST/PUT/PATCH/DELETE` (riêng `DELETE` từ xa phải gõ `DELETE`).
  - Giới hạn cứng của `vuz/loadtest.py` (chỉ `GET`/`HEAD`).
  - Web Dashboard chỉ bind `127.0.0.1`, kiểm tra `Host` header (trả `403` chống DNS rebinding), yêu cầu CSRF token `X-VUZ-Token` cho mọi `POST`, không có endpoint thực thi shell tuỳ ý, luôn che bí mật bằng `mask_secret`/`redact`.

---

## 5. Kết quả kiểm thử thực tế

| Bài kiểm thử | Kết quả | Ghi chú |
|---|---|---|
| `python3 -m py_compile vuz/*.py` | **PASS** | Không có lỗi cú pháp hoặc cảnh báo biên dịch |
| `bash -n install_vuz_v5.sh` | **PASS** | Cú pháp Bash hợp lệ |
| `python3 -m vuz --version` | **PASS** | `VUZ AI TOOL ULTRA PRO v5.0.0` |
| `--help` cho `ai, web, api, loadtest, audit, net, project, x11, system, ui` | **PASS** | 10/10 module chạy sạch |
| `python3 -m vuz web types` | **PASS** | Hiển thị đủ 12 loại (gồm `svelte`, `astro`) |
| `python3 -m vuz doctor` | **PASS** | `DOCTOR_RC=0` (0 lỗi, 3 cảnh báo môi trường non-Termux/thiếu key) |
| `python3 -m vuz ai test` | **PASS** | Phân biệt rõ `[OK] node`, `[MISSING] claude/opencode`, `[ROUTER_UNREACHABLE] 9router`, thiếu key |
| Web Dashboard `GET /` | **PASS** | HTTP `200`, header `X-Frame-Options: DENY` |
| Web Dashboard `GET /api/{11 endpoints}` | **PASS** | 11/11 trả HTTP `200` JSON hợp lệ |
| Bảo mật Web Dashboard: `Host` giả mạo | **PASS** | HTTP `403 Forbidden` |
| Bảo mật Web Dashboard: `POST` thiếu CSRF | **PASS** | HTTP `403 Forbidden` |
| Web Dashboard: `POST /api/action/doctor` có CSRF | **PASS** | HTTP `200`, trả đúng findings JSON |
| Bind address Web Dashboard | **PASS** | Khóa cứng `127.0.0.1` |

---

## 6. Giới hạn kiểm thử & việc người dùng cần chạy trên Android
- Máy kiểm thử là **Linux x86_64**, không phải **Android Termux ARM64 (bionic libc)**, không có `pkg`, `proot-distro`, `termux-x11`, và không có 9Router live / API key thật.
- Do đó, trên điện thoại Android thật, bạn hãy chạy 3 lệnh sau để hoàn tất xác minh cuối:
  ```bash
  bash install_vuz_v5.sh
  vuz ai install claude --proot && vuz ai install opencode --proot
  vuz ai on && vuz ai test
  ```
