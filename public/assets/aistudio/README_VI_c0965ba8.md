# VUZ AI TOOL ULTRA PRO v5.0

Workstation AI & Web Development cho Termux (Android), nâng cấp từ VUZ AI TOOL ULTRA PRO v4.0 (và tương thích ngược v3.3).

## 1. Cài đặt

1. Cài app **Termux** từ F-Droid (không dùng bản Play Store, đã ngừng cập nhật).
2. Tải và giải nén bản VUZ v5 (phải có file `install_vuz_v5.sh` và thư mục `vuz/` nằm cạnh nhau).
3. Trong Termux:
   ```bash
   cd đường-dẫn-vừa-giải-nén
   bash install_vuz_v5.sh
   ```
4. Cài app **Termux:X11** (APK riêng, không cài qua `pkg` được):
   https://github.com/termux/termux-x11/releases (chọn bản `arm64-v8a`)
5. Chạy `source ~/.bashrc` (hoặc mở lại Termux).

Script cài đặt **chạy lại nhiều lần vẫn an toàn** (idempotent) — không xoá cấu hình, dữ liệu,
hay API key cũ của bạn. Nếu một bước lỗi (ví dụ do mất mạng giữa chừng), chỉ cần chạy lại
`bash install_vuz_v5.sh`.

## 2. Lệnh chính

```
vuz                  mở Dashboard TUI (giao diện 11 tab + thanh trạng thái trên cùng)
vuz ui               mở Web Dashboard local tại http://127.0.0.1:7979/ (tự mở trình duyệt)
vuz web-dashboard    alias của 'vuz ui' (chỉ bind 127.0.0.1, không có --lan)
vuz doctor           System Doctor — kiểm tra toàn bộ (RAM, pin, Node, Claude, OpenCode, 9Router, mạng...)
vuz doctor --fix     kiểm tra và tự sửa các lỗi an toàn (ghi log chi tiết nếu thất bại)
vuz stop-all         dừng TOÀN BỘ dịch vụ (X11, code-server, VNC, 9Router, load test)
vuz allow <host>     uỷ quyền kiểm thử một website (bắt buộc trước khi ping/loadtest/audit host lạ)
```

### AI Agent Center — `vuz ai`
```
vuz ai status                  xem CLI nào đã cài, trạng thái 9Router, model, profile
vuz ai claude [thư-mục]        mở Claude Code (tương tự: opencode / gemini / qwen / codex)
vuz ai install claude|all      cài CLI (thử npm, nếu lỗi trên Android thì tự chuyển sang Debian proot)
vuz ai on / off                bật / tắt 9Router (gateway gom nhiều nhà cung cấp AI)
vuz ai key [KEY]                dán hoặc tự dò API key của 9Router
vuz ai test                    chẩn đoán lỗi "Invalid API key"
vuz ai fix                     tự thử lần lượt các model đến khi chạy được
vuz ai model <tên>             đặt model mặc định       vuz ai profile ultra-save|balanced|deep-think
vuz ai provider add <tên> <url> openai|anthropic|gemini   thêm nhà cung cấp AI khác (khoá qua biến môi trường)
vuz ai check [thư-mục]         rà cú pháp Python/JS/Bash/JSON (phát hiện lỗi, không cần gọi AI)
vuz ai prompt <thư-mục> "mục tiêu"   tạo file prompt kèm cấu trúc dự án + lỗi phát hiện được
```
Lần đầu chạy AI trong một thư mục, VUZ sẽ **hỏi xác nhận** vì AI sẽ đọc/sửa mã nguồn ở đó.

### Web Development Studio — `vuz web`
```
vuz web types                      xem các loại dự án: html, express, flask, fastapi,
                                    vite, react, vue, next, php, ts
vuz web new <tên> <loại>            tạo dự án mới (cấu trúc thư mục tự động + .gitignore)
vuz web install <tên>              cài dependency (npm install / pip install)
vuz web start <tên> [--port N]      chạy local server (mặc định chỉ 127.0.0.1)
vuz web start <tên> --lan           mở ra cả mạng LAN (sẽ hỏi xác nhận, không mật khẩu)
vuz web stop <tên|all>              dừng server
vuz web logs <tên>                  xem log
vuz web check <tên>                 kiểm tra lỗi JS/TS/HTML/CSS/JSON/PHP/Python
vuz web build <tên>                 build và xuất file .zip
vuz web git <tên> status|init|commit "msg"
vuz web github <tên> <url-github>   gắn remote GitHub (đẩy code bằng SSH key/gh CLI của bạn)
vuz web sql <file.db> "SELECT..."   chạy SQL trên SQLite (lệnh sửa dữ liệu sẽ tự backup trước)
```

### API Management Center — `vuz api`
```
vuz api env add dev http://127.0.0.1:3000     tạo môi trường
vuz api cred set ten                          lưu Bearer token/API key (nhập ẩn, mã hoá quyền 600)
vuz api send GET /api/health --env dev
vuz api send POST /items -d '{"a":1}' --env dev --cred ten
vuz api save ten GET /api/health --env dev     lưu request mẫu để chạy lại: vuz api run ten
vuz api report --format html --last 20         xuất báo cáo (không chứa token)
vuz api import-postman file.json / export-postman out.json
```
Request POST/PUT/PATCH/DELETE **luôn hỏi xác nhận**; DELETE tới máy chủ từ xa phải gõ đúng chữ
`DELETE`. Credential chỉ được gửi tới đúng host đã khai báo trong môi trường — chống rò rỉ.

### Website Load Test Lab — `vuz loadtest`
Công cụ đo **hiệu năng website của bạn**, không phải công cụ tấn công:
```
vuz loadtest run http://127.0.0.1:3000/ --rps 5 --duration 30 --label before
vuz loadtest compare before.json after.json
vuz loadtest limits        xem giới hạn cứng (localhost tối đa 50 req/s/300s/5000 req;
                            host lạ tối đa 10 req/s/120s/1000 req — có uỷ quyền mới chạy được)
vuz loadtest stop          dừng ngay bài test đang chạy
```
Luôn chỉ GET/HEAD, một máy, không phân tán, tự dừng khi tỉ lệ lỗi > 20%, p95 > 5s, RAM máy
sắp cạn, hoặc bạn nhấn Ctrl+C / `vuz loadtest stop`.

### Security Audit — `vuz audit`
```
vuz audit health https://trang-cua-ban.vn     DNS, SSL, redirect, tốc độ, availability
vuz audit site https://trang-cua-ban.vn        + security header, cookie flag, file lộ cấu hình
vuz audit project [thư-mục]                    quét secret trong mã nguồn, kiểm tra .gitignore,
                                                npm audit / pip-audit nếu có
```
Chỉ dò quét **thụ động** (không khai thác, không vượt xác thực). Host khác localhost cần
`vuz allow <host>` trước (gõ đúng cụm xác nhận quyền kiểm thử).

### Network & Connectivity Center — `vuz net`
```
vuz net check                  kiểm tra Internet
vuz net dns ten-mien            ping host [-c 4]        tcp host port
vuz net local                  cổng dịch vụ đang chạy trên máy
vuz net http https://...       phân tích HTTP (timing DNS/kết nối/TTFB)
vuz net proxy                  cấu hình proxy hiện tại
```

### Project Workspace — `vuz project`
```
vuz project list                tìm & liệt kê dự án (bookmark + quét thư mục)
vuz project info/tree/tokens [thư-mục]
vuz project find "*.py" / grep "regex"
vuz project pack [thư-mục]      đóng gói mã nguồn sạch thành 1 file cho AI (tự che bí mật)
vuz project ignore [thư-mục]    tạo/bổ sung .gitignore + .claudeignore (chỉ thêm, không ghi đè)
vuz project backup [thư-mục]    restore <file.tar.gz> <thư-mục-mới>
```

### Termux:X11 Desktop — `vuz x11`
```
vuz x11 start / stop / status / fix (sửa màn hình đen)
vuz x11 dev [thư-mục]           bật XFCE + VS Code + Claude Code bằng 1 lệnh
vuz x11 code [thư-mục]          VS Code (code-server) -> http://127.0.0.1:8080
vuz x11 vnc start/stop          xem từ máy tính (cùng mạng Wi-Fi)
vuz x11 gpu off|virgl|zink      đổi chế độ tăng tốc đồ hoạ (mặc định OFF — không phải máy nào cũng hỗ trợ)
vuz x11 dpi 120                 đổi độ phân giải hiển thị
vuz x11 kali install            cài Kali Linux qua proot-distro (môi trường học tập/CTF của bạn)
vuz x11 kali shell / run <lệnh>
```

### System Core — `vuz system` (hoặc gọi tắt một số lệnh ở gốc)
```
vuz doctor [--fix]        kiểm tra ARM64/RAM/CPU/pin/nhiệt độ/dung lượng/gói/mạng
vuz system info/ps/storage
vuz system backup [--no-secrets]   system restore <file>
vuz stop-all               dừng toàn bộ dịch vụ, nhả wake-lock
vuz system power normal|save
vuz system logs [vuz|router|code]
vuz system update           cập nhật pkg + các CLI AI đã cài
```

## 3. Khắc phục lỗi thường gặp

| Vấn đề | Cách sửa |
|---|---|
| `Invalid API key` | `vuz ai key` rồi `vuz ai test` |
| Model lỗi | `vuz ai fix` (tự thử model đến khi chạy được) |
| Thiếu app Termux:X11 | github.com/termux/termux-x11/releases (bản arm64-v8a) |
| Màn hình đen khi bật X11 | `vuz x11 fix` |
| Claude Code không chạy trên Android | `vuz ai install claude` (tự chuyển sang Debian proot) |
| Muốn biết máy thiếu gì | `vuz doctor` hoặc `vuz doctor --fix` |
| Lỡ xoá/ghi đè cấu hình | `vuz system restore` (luôn tự sao lưu bản hiện tại trước khi ghi đè) |

## 4. Bảo mật & quyền riêng tư (xin đọc trước khi dùng)

- API key, token, credential **không bao giờ** bị ghi ra log hay báo cáo (tự động che `***`).
- `~/.ai-kit/state.json`, `env.sh`, và thư mục `data/` (chứa credential) có quyền `600`
  (chỉ bạn đọc được).
- Kiểm thử tải (load test) và dò quét bảo mật/mạng với **host khác localhost** luôn yêu cầu
  bạn tự gõ xác nhận "TOI CO QUYEN" — hiệu lực 30 ngày, có thể thu hồi bằng `vuz loadtest revoke <host>`.
- Mọi request POST/PUT/PATCH/DELETE trong API Center đều hỏi xác nhận trước khi gửi.
- VUZ không tự gửi mã nguồn của bạn lên dịch vụ nào ngoài CLI AI bạn đã chọn chạy, và chỉ sau
  khi bạn đồng ý cho AI làm việc trong thư mục đó.
- VUZ không chứa chức năng khai thác lỗ hổng, vượt xác thực, hay tấn công từ chối dịch vụ.
  Mọi công cụ "kiểm thử" ở đây đều có giới hạn tốc độ thấp và chỉ nhắm vào nơi bạn đã xác nhận
  có quyền.

## 5. Tương thích ngược với v3.3

Lệnh `ai` và `vx` của bản v3.3 **vẫn dùng được như cũ** — chúng nay chỉ là lớp gọi lệnh `vuz`
bên dưới. File cấu hình `~/.ai-kit/state.json` được đọc và bổ sung thêm khoá mới, không bị
ghi đè hay mất dữ liệu cũ (bookmark, model, token profile...).

## 6. Cấu trúc file

```
install_vuz_v4.sh     bộ cài đặt chính (chạy 1 lần, an toàn khi chạy lại)
requirements.txt       các gói Python TUỲ CHỌN (chỉ cần nếu bạn chạy dự án Flask/FastAPI mẫu)
README_VI.md           tài liệu này
vuz/                   gói Python core — sao chép vào ~/.ai-kit/vuz khi cài đặt
  core.py              nền tảng dùng chung (log, redact, chạy lệnh an toàn, ghi file nguyên tử)
  config.py            cấu hình (tương thích v3.3), uỷ quyền kiểm thử, đồng bộ env/opencode
  network.py           Network & Connectivity Center
  project_manager.py   Project Workspace (tìm, đóng gói, backup, git)
  system.py            System Core (doctor, backup/restore, stop-all, power, logs, update)
  ai_manager.py         AI Agent Center + 9Router
  web_studio.py         Web Development Studio
  api_manager.py        API Management Center
  loadtest.py           Website Load Test Lab (có kiểm soát)
  security_audit.py      Website Health & Security Audit
  x11_manager.py        Termux:X11 Desktop + VS Code + VNC + Kali Linux
  dashboard.py          Giao diện TUI Dark Neon 11 tab
  __main__.py           launcher gốc ("vuz ...")
```

Mỗi file `.py` có thể chạy độc lập để kiểm tra: `python3 -m vuz.<ten-module> --help`.
