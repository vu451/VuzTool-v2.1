# HƯỚNG DẪN SỬ DỤNG — VUZ AI TOOL ULTRA PRO v5.0

> Bộ công cụ lập trình, quản lý AI Agent (Claude Code, OpenCode, Gemini CLI, Qwen Code, Codex CLI + 9Router), Web Studio, API Center, Security Audit và Termux:X11 Desktop dành cho Android (Termux).

---

## 1. Yêu cầu trước khi cài
* Cài **Termux** từ **F-Droid** hoặc GitHub Releases (không dùng bản cũ trên Google Play).
* Cài **Termux:X11** (file APK riêng, chọn `arm64-v8a`) tại: `https://github.com/termux/termux-x11/releases`.
* *(Tùy chọn)* Cài **Termux:API** để đọc thông tin pin trong `vuz doctor`, TUI và Web Dashboard.

---

## 2. Cài đặt (hoặc nâng cấp từ v3.3 / v4.0)
Giải nén file **`VUZ_AI_TOOL_ULTRA_PRO_v5.0.zip`**, rồi chạy trong Termux:
```bash
cd vuz_v5
bash install_vuz_v5.sh
source ~/.bashrc
```
* Script cài đặt **idempotent** (chạy lại nhiều lần an toàn).
* **Không xoá** dữ liệu cũ (`~/.ai-kit/state.json`, `data/`, `backups/`).
* Lệnh cũ **`ai`** và **`vx`** của v3.3/v4.0 vẫn hoạt động bình thường.

---

## 3. Ba cách sử dụng giao diện

### Cách A — Web Dashboard mới (`vuz ui`) 🌟
```bash
vuz ui                  # Mở tại http://127.0.0.1:7979/ và tự mở trình duyệt
vuz ui --port 8088      # Đổi cổng nếu cần
vuz ui --no-open        # Không tự mở trình duyệt
vuz web-dashboard       # Tên lệnh tương đương
```
* Giao diện nền tối Neon Cyan/Purple (tự nhận Dark/Light theo hệ thống + nút đổi **Theme**), tối ưu cho màn hình điện thoại.
* Đầy đủ **11 tab** giống TUI: Dashboard, AI Agents, Web Studio, API Center, Load Test, Audit, Network, Projects, X11, System, Settings.
* **Bảo mật:** chỉ lắng nghe **`127.0.0.1`** (không có `--lan`), kiểm tra `Host` header, mọi nút thao tác `POST` đều bảo vệ bằng CSRF token, không bao giờ hiện API key đầy đủ.

### Cách B — Dashboard TUI trong terminal (`vuz`)
```bash
vuz                     # hoặc: vuz dashboard
```
* v5.0 bổ sung **thanh trạng thái cố định ở đầu màn hình** trên mọi tab: `RAM`, `Pin`, `9R:ON/OFF`, số `Host` đã uỷ quyền, gợi ý `vuz ui`.
* Phím điều khiển: `←/→` đổi tab · `↑/↓` chọn mục · `Enter` chạy · `1–9`, `0`, `-` nhảy tab nhanh · `r` làm mới · `q` thoát.

### Cách C — Dòng lệnh CLI trực tiếp
```bash
vuz --help              # Xem tất cả nhóm lệnh
vuz doctor              # Kiểm tra toàn bộ hệ thống (Node, Claude, OpenCode, 9Router, RAM, pin, X11...)
vuz doctor --fix        # Tự sửa lỗi an toàn (ghi log chi tiết nếu cài gói thất bại)
vuz stop-all            # Dừng toàn bộ dịch vụ (X11, code-server, VNC, 9Router, load test)
vuz allow <host>        # Uỷ quyền kiểm thử host ngoài (gõ đúng "TOI CO QUYEN", hiệu lực 30 ngày)
```

---

## 4. Khắc phục & chạy Claude Code / OpenCode trên Android

Do `@anthropic-ai/claude-code` (v2.1.358+) và `opencode-ai` (v1.19.6) hiện phát hành **binary native Linux (glibc)** và **không có bản `android-arm64`**, trên Termux (bionic libc) bạn cài/sửa bằng:

```bash
# Kiểm tra Node.js (9Router cần >= 20.18.1)
pkg install nodejs-lts

# Cài tự động (3 tầng: npm -> Debian proot-distro -> legacy fallback cho Claude)
vuz ai install claude
vuz ai install opencode

# Hoặc ép cài thẳng qua Debian proot-distro (khuyến nghị trên Termux ARM64)
vuz ai install claude --proot     # hoặc: vx fix-claude
vuz ai install opencode --proot   # hoặc: vx fix-opencode

# Khởi động 9Router, nhập key và kiểm tra chẩn đoán 3 loại lỗi
vuz ai on
vuz ai key
vuz ai test
```
Chạy AI trong thư mục dự án:
```bash
vuz ai claude [thư-mục]
vuz ai opencode [thư-mục]
```
Lần đầu chạy trong thư mục nào, VUZ sẽ hỏi xác nhận quyền đọc/sửa mã nguồn.

### Hiểu 3 mã lỗi trong `vuz ai test` / `vuz doctor`
| Mã lỗi | Ý nghĩa | Cách sửa |
|---|---|---|
| `[BINARY_ARCH]` / `[MISSING]` | **(1)** Chưa cài hoặc binary Linux không chạy được trên Android bionic libc | `vuz ai install claude --proot` hoặc `opencode --proot` |
| `[KEY_OR_MODEL]` | **(2)** Thiếu/sai `ROUTER_KEY` hoặc model lỗi | `vuz ai key` rồi `vuz ai fix` |
| `[ROUTER_UNREACHABLE]` | **(3)** 9Router đang tắt hoặc cổng `20128` đóng | `vuz ai on` (xem log: `vuz system logs router`) |

---

## 5. Các nhóm lệnh chính khác

* **Web Studio (`vuz web`):** hỗ trợ 12 loại dự án — `html`, `express`, `flask`, `fastapi`, `vite`, `react`, `vue`, `next`, `php`, `ts`, **`svelte`**, **`astro`**.
  ```bash
  vuz web new my-site astro
  vuz web install my-site
  vuz web start my-site
  ```
* **API Center (`vuz api`):** `env add`, `cred set` (ẩn, quyền `600`), `send`, `save`, `run-all`, `report`, `import-postman`/`export-postman`. Request `POST/PUT/PATCH/DELETE` luôn hỏi xác nhận.
* **Load Test Lab (`vuz loadtest`):** đo hiệu năng website **của bạn** (chỉ `GET`/`HEAD`, giới hạn cứng an toàn, tự dừng khi lỗi cao hoặc thiếu RAM).
* **Security Audit (`vuz audit`):** `health <url>`, `site <url>`, `project [thư-mục]` (quét secret, kiểm tra `.gitignore`, dependency audit).
* **Network (`vuz net`):** `check`, `dns`, `ping`, `tcp`, `ports` (tối đa 10 cổng), `local`, `http`, `proxy`.
* **Projects (`vuz project`):** `list`, `info`, `tokens`, `tree`, `find`, `grep`, `pack`, `ignore`, `backup`, `restore`, `git`.
* **X11 Desktop (`vuz x11`):** `start`, `stop`, `status`, `fix` (sửa màn hình đen), `dev`, `code` (`http://127.0.0.1:8080`), `vnc`, `gpu off|virgl|zink`, `dpi <số>`, `kali install|shell`.
* **System (`vuz system`):** `info`, `ps`, `storage`, `backup [--no-secrets]`, `restore`, `power normal|save`, `logs [vuz|router|code]`, `update`.

---

## 6. Xử lý sự cố nhanh
| Triệu chứng | Lệnh khắc phục |
|---|---|
| `Invalid API key` | `vuz ai key` rồi `vuz ai test` |
| Model không trả lời | `vuz ai fix` |
| Claude Code / OpenCode báo lỗi binary | `vuz ai install claude --proot` / `vuz ai install opencode --proot` |
| Node.js quá cũ | `pkg install nodejs-lts` |
| X11 màn hình đen | `vuz x11 fix` rồi `vuz x11 start` |
| Quá nhiều dịch vụ ngốn RAM | `vuz stop-all` và `vuz system power save` |
| Không mở được `vuz ui` trên cổng 7979 | `vuz ui --port 8088` |
