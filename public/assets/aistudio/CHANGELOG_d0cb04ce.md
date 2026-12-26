# CHANGELOG — VUZ AI TOOL ULTRA PRO v5.0

Nâng cấp từ **v4.0** lên **v5.0** theo `Master_Prompt_VUZ_v5.0`, giữ nguyên kiến trúc gốc và tương thích ngược với `ai` / `vx` (v3.3 / v4.0).

## 1. Đã thêm mới
- **`vuz/web_dashboard.py`** (`vuz ui` / `vuz web-dashboard`):
  - Giao diện Web Dashboard local chạy bằng **Python stdlib (`http.server.ThreadingHTTPServer`)**, không cần cài thêm gói nặng.
  - **Chỉ bind `127.0.0.1`**, cổng mặc định cố định **`7979`** (`http://127.0.0.1:7979/`), **không có cờ `--lan`**.
  - Tự mở trình duyệt qua `termux-open-url` (nếu có); tắt bằng `--no-open`.
  - Đủ **11 tab** đồng bộ với TUI: Dashboard, AI Agents, Web Studio, API Center, Load Test, Audit, Network, Projects, X11, System, Settings.
  - Theme Dark Neon Cyan/Purple + tự nhận Dark/Light theo hệ thống + nút đổi theme + favicon SVG nội tuyến + responsive cho điện thoại.
  - Bảo mật: kiểm tra `Host` header (chỉ cho loopback, chống DNS rebinding), CSRF token (`X-VUZ-Token`) cho mọi request `POST`, không có endpoint thực thi shell tuỳ ý, luôn che bí mật bằng `mask_secret`/`redact`.
- **Template web mới trong `vuz/web_studio.py`**: thêm **`svelte`** và **`astro`** (cùng `detect_type`, `start_command`, `NEEDS`).
- **Thanh trạng thái cố định** ở đầu mọi tab trong `vuz/dashboard.py`: hiển thị `RAM`, `Pin`, `9R:ON/OFF`, số `Host` đã uỷ quyền, gợi ý `vuz ui`.
- **Hỗ trợ cờ `--proot`** cho `vuz ai install claude|opencode --proot` và lệnh tương thích `vx fix-claude`, `vx fix-opencode`.

## 2. Đã sửa lỗi quan trọng
- **Lỗi đệ quy vô tận `vx fix-claude` (nghiêm trọng)**:
  - Ở v4, `ai_manager.install_cli("claude")` gọi `vx fix-claude`, nhưng `install_vuz_v4.sh` lại định nghĩa `fix-claude) vuz ai install claude ;;` → lặp vô tận.
  - **Sửa:** `install_cli()` tự xử lý trực tiếp 3 tầng (`npm` → `Debian proot-distro` → fallback legacy), còn `vx fix-claude` gọi `vuz ai install claude --proot`.
- **Claude Code (`@anthropic-ai/claude-code@2.1.358`) không chạy trên Android**:
  - Đã xác minh trực tiếp qua `npm view` và giải nén tarball: gói phát hành binary native (`bin/claude.exe`) qua `optionalDependencies` (`linux-arm64`, `linux-arm64-musl`, ...), **không có bản `android-arm64`**.
  - **Sửa:** bổ sung hàm `install_via_debian_proot()` + `_write_proot_wrapper()` tạo shim wrapper trong `$PREFIX/bin/claude` truyền đầy đủ biến môi trường (`ROUTER_KEY`, `ANTHROPIC_*`, `USE_BUILTIN_RIPGREP=0`, `DISABLE_AUTOUPDATER=1`) mà **không ghi cứng key vào file**, kèm tầng dự phòng thứ 3 pin `@anthropic-ai/claude-code@1.0.128`.
- **OpenCode (`opencode-ai@1.19.6`) không chạy trên Android**:
  - Đã xác minh trực tiếp qua `npm view` và `postinstall.mjs`: `"os": ["darwin", "linux", "win32"]` (**không hỗ trợ `android`**), binary native qua `optionalDependencies`.
  - **Sửa:** thêm kiểm tra phiên bản Node.js (`>= 20.18.1` cho `9router`, `>= 18.0.0` cho Claude Code), hỗ trợ cài qua Debian `proot-distro` + shim wrapper `$PREFIX/bin/opencode`.
- **`ConfigStore.launch_env()` (`vuz/config.py`)**:
  - Bảo đảm `ROUTER_KEY`, `ANTHROPIC_BASE_URL`, `ANTHROPIC_AUTH_TOKEN`, `OPENAI_BASE_URL`, `OPENAI_API_KEY`, `USE_BUILTIN_RIPGREP=0`, `DISABLE_AUTOUPDATER=1` luôn được nạp đúng khi subprocess chạy (`{env:ROUTER_KEY}` trong `opencode.json`).
- **Chẩn đoán 3 loại lỗi rõ ràng** (`ai_manager.diagnose_ai_stack()`):
  - Phân biệt `(1) BINARY_ARCH`, `(2) KEY_OR_MODEL`, `(3) ROUTER_UNREACHABLE`, kèm lệnh sửa cụ thể trong cả `vuz ai test`, `vuz doctor`, và tab AI trên Web Dashboard.
- **`vuz doctor` (`vuz/system.py`)**:
  - Tích hợp chẩn đoán Node/Claude/OpenCode/9Router.
  - Ghi log chi tiết hơn (stdout/stderr + `rc`) khi `--fix` cài gói thất bại.
  - Cập nhật thông báo cập nhật sang `install_vuz_v5.sh`.
- **Bump version**: `core.VERSION = "5.0.0"`, cập nhật `vuz/__init__.py`, `vuz/__main__.py`, `install_vuz_v5.sh`, `README_VI.md`.

## 3. Giả định tự chọn (an toàn & bảo thủ nhất)
- **Web framework:** chọn Python stdlib `http.server.ThreadingHTTPServer` thay vì FastAPI/uvicorn để không bắt người dùng cài thêm gói.
- **Cổng Web Dashboard:** chọn cố định `7979` (dễ nhớ, ít đụng các cổng dev `3000/5173/8000/8080/20128`), chỉ bind `127.0.0.1`.
- **`Vuzspam_patched-51phdg.py`:** đã rà soát nhưng **không** tích hợp các header giả lập vượt phát hiện bot hay chế độ tải không giới hạn vào `vuz/loadtest.py`, để tuân thủ nghiêm ngặt mục 7 Master Prompt (không bỏ giới hạn cứng, không né tránh hệ thống bảo vệ bên thứ ba).
- **Bảo lưu dữ liệu:** giữ nguyên thư mục `~/.ai-kit/` và `state.json`, không xoá hay ghi đè dữ liệu người dùng.

## 4. Phần chưa thể kiểm thử thật & lý do
- Môi trường kiểm thử hiện tại là **Linux x86_64** (không phải Android Termux ARM64 bionic libc), không có `pkg`, `proot-distro`, `termux-x11`, và không có instance 9Router live / API key thật.
- Do đó, các bước đã **kiểm thử thật thành công** gồm: `py_compile`, `bash -n`, chạy `--help` cho mọi module, chạy `vuz doctor`, kiểm thử HTTP live trên `http://127.0.0.1:7979/` (HTTP 200, API JSON, Host-header block, CSRF block, chỉ bind loopback), và xác minh metadata/tarball thật của `@anthropic-ai/claude-code` & `opencode-ai` & `9router` từ npm registry.
- Việc chạy thực tế `claude` / `opencode` với 9Router thật trong `proot-distro` trên Android ARM64 cần người dùng chạy `vuz ai install claude --proot`, `vuz ai install opencode --proot` và `vuz ai test` trên thiết bị Termux thật.
