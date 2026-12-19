# PROMPT CHO ANTIGRAVITY — TÍCH HỢP VZBOT LOCAL SERVER VÀO APP VUZ TOOL (PHẦN KOTLIN)

## 0. BỐI CẢNH
Phần **Python đã viết xong và đã test** (thư mục `termux_server/`: `vzbot_server.py`, `install.sh`, `.env.example`, `.gitignore`). **KHÔNG viết lại, KHÔNG sửa logic server.** Việc của bạn là:
1. Đặt `termux_server/` vào repo, chạy `install.sh` trong Termux (hướng dẫn người dùng).
2. Làm toàn bộ phần **Kotlin/Android** gắn vào tab Bot hiện có.
Nếu thấy lỗi hoặc cần thêm endpoint ở Python, **ghi yêu cầu** vào `CONTRACT_REQUESTS.md` thay vì tự sửa.

## 1. KHẢO SÁT TRƯỚC KHI SỬA (bắt buộc, báo cáo ≤ 15 dòng)
- Đọc: tab Bot hiện có, `TermuxX11Manager.kt`, `PrivilegeAndTermuxBridge.kt`, `VuzKitManager.kt`, `VuzBotWebTaskEngine.kt`, `SystemAndDiagExecutor.kt`, `OtaDownloadWorker.kt`, `AndroidManifest.xml`, `app/build.gradle.kts`, `security/CryptoVault.kt`.
- Repo **đã có VuzBot cũ** (`vuz-tool-termux/vuz_termux/vuzbot.py`, cổng gateway 8790, HMAC). Bot mới chạy cổng **8765** và độc lập. Nêu rõ chỗ trùng lặp, đảm bảo hai bên không đụng cổng/tmux session (`vzbot` ≠ session cũ) và **không phá luồng cũ**.
- Kiểm tra `RUN_COMMAND` đã khai báo quyền `com.termux.permission.RUN_COMMAND` chưa, và Termux có `allow-external-apps=true` chưa.
- Giữ nguyên toàn bộ tính năng đang hoạt động. Không `git push`.

## 2. HỢP ĐỒNG LOCAL API (đã chốt, đã test)
Base: `http://127.0.0.1:<port>` (mặc định 8765). Header bảo vệ: `X-Local-Secret`. Mọi phản hồi là JSON `{ok: Boolean, ...}`.

| Endpoint | Auth | Body / Query | Kết quả |
|---|---|---|---|
| `GET /health` | không | — | `{ok, bot_running, uptime_sec, port, version}` |
| `GET /status` | có | — | `{ok, version, uptime_sec, bot_running, bot_error, port, ram{total_mb,available_mb,used_percent}, disk{total_gb,free_gb,used_percent}, battery{available,percentage,status,plugged,reason}, loadavg, router_9{reachable,http}}` |
| `POST /notify` | có | `{text, chat_id?, dry_run?}` | `{ok, sent, failed, error}`; `dry_run:true` chỉ kiểm tra, không gửi |
| `POST /config` | có | một hoặc nhiều khóa `BOT_TOKEN`, `ALLOWED_CHAT_IDS` (chuỗi hoặc mảng số), `LOCAL_PORT`, `LOCAL_API_SECRET` (≥16 ký tự) | `{ok, updated[], restart_required}`; server không bao giờ trả lại giá trị bí mật |
| `GET /logs?lines=50` | có | `lines` 1–500 | `{ok, lines[]}` đã che token/secret |
| `POST /shutdown` | có | — | `{ok}` rồi tắt |

Mã lỗi cần map ra thông báo tiếng Việt cụ thể: `401` sai secret, `503` server chưa có secret, `400` dữ liệu sai (đọc trường `error`), `403` chat_id không được phép, `502` Telegram lỗi, `ConnectException/Timeout` = server chưa chạy hoặc sai port.
Lệnh Termux: `vzbot-on`, `vzbot-off`, `vzbot-status`, `vzbot-logs [n]`, và `vzbot-config setenv <KEY> <VALUE>`.

**Bài toán khởi tạo secret (quan trọng):** `/config` cần secret nên không thể dùng để đặt secret lần đầu. `install.sh` tự sinh secret vào `.env`. Luồng đúng cho app:
- Nút **"Tạo ngẫu nhiên"** → sinh chuỗi 32+ ký tự bằng `SecureRandom`, lưu vào kho mã hóa của app, rồi đẩy sang Termux bằng `RUN_COMMAND`: `vzbot-config setenv LOCAL_API_SECRET <secret>`; xong thì gọi `/health` + `/status` để xác nhận.
- Hoặc người dùng dán secret từ `vzbot-config show-config` (hiện 4 ký tự cuối) — cung cấp ô nhập tay.
- Sau khi đã có secret thì mọi thay đổi khác (token, chat id) đi qua `POST /config`.
- Đổi `LOCAL_PORT`: `/config` trả `restart_required:true` → app tự gọi `vzbot-off` rồi `vzbot-on`.

## 3. VIỆC CẦN LÀM Ở KOTLIN
**3.1 Mạng local (Android 10+):** `res/xml/network_security_config.xml` chỉ cho cleartext tới `127.0.0.1` và `localhost`, **không** bật cleartext toàn cục; gắn vào manifest. Nếu manifest đã có network security config, hợp nhất thay vì ghi đè (giữ cấu hình debug/release hiện tại).
**3.2 `LocalBotClient.kt`:** OkHttp (hoặc `HttpURLConnection` nếu dự án đã dùng) với timeout ngắn (connect 2s, read 5s; `/notify` read 12s), tất cả là `suspend`, trả `sealed class BotResult` (Success/Error(kind,message)) — không ném exception ra UI. Không log header secret hay body chứa token.
**3.3 Lưu cấu hình:** `botToken`, `chatId(s)`, `localPort`, `localApiSecret`, cờ "gửi cảnh báo Telegram". Dùng `CryptoVault`/Keystore hiện có hoặc EncryptedSharedPreferences nếu tương thích (nếu không, nêu lý do và dùng app-private + mã hóa Keystore). **Cấm hardcode token** trong code/resources/APK/log; loại khỏi backup (`android:allowBackup`/`dataExtractionRules`) và khỏi `Logcat`.
**3.4 Điều khiển Termux:** tái sử dụng cầu nối `RUN_COMMAND` hiện có; kiểm tra quyền trước khi gọi; hiện trạng thái "Chưa cấp quyền Termux" kèm nút hướng dẫn (`allow-external-apps=true`). Gọi `vzbot-on/off/status`, `vzbot-config setenv`.
**3.5 UI tab Bot:** giữ Dark Minimalist (nền đen, nhấn Cyan + Purple Neon) đồng bộ theme hiện tại. Trường: Host `127.0.0.1` (chỉ đọc), Port `8765`, Bot Token (ẩn/hiện), Allowed Chat ID, Local API Secret (ẩn/hiện + Tạo ngẫu nhiên). Nút: Bật Server, Tắt Server, Kiểm tra kết nối, Đồng bộ cấu hình, Gửi tin thử, Xem log. Badge trạng thái **Online / Offline / Chưa cấp quyền Termux / Sai secret**. Dùng `StateFlow` trong ViewModel, không chặn main thread, chống bấm nhiều lần.
**3.6 Hook thông báo:** hàm `TelegramNotifier.notify(text)` fire-and-forget trên `Dispatchers.IO`, nuốt mọi exception, có chống spam (gộp/giới hạn ≥ 30s cùng nội dung), chỉ chạy khi người dùng bật tùy chọn. Gắn vào `SystemAndDiagExecutor.kt` (cảnh báo chẩn đoán) và `OtaDownloadWorker.kt` (có bản cập nhật / tải xong / lỗi). Không để thông báo làm chậm hoặc làm lỗi luồng gốc.
**3.7 Mở rộng nhỏ (nếu không phá gì):** hiển thị RAM/ổ đĩa/pin từ `/status` thành thẻ; nút "Chẩn đoán" gom kết quả `/health` + `/status` + `vzbot-status`.

## 4. BẢO MẬT & RÀNG BUỘC
- Không commit/ghi token thật vào code, log, Git. `.env` đã nằm trong `.gitignore`.
- Chỉ nói chuyện với `127.0.0.1`; không thêm bất kỳ cleartext domain nào khác.
- Không tự ý `git push`. Không xóa tính năng đang chạy.
- Secret/token chỉ hiển thị khi người dùng bấm "hiện"; che trong mọi log.

## 5. KIỂM TRA & BÀN GIAO
1. Liệt kê file **tạo mới** và **đã sửa**.
2. Unit test: `LocalBotClient` với `MockWebServer` (health ok, 401, 503, timeout, JSON sai), test mapping lỗi → thông báo tiếng Việt, test lưu cấu hình không lộ secret.
3. Chạy `./gradlew test lint assembleDebug` (nếu thiếu SDK thì in đúng lệnh cần chạy). Python: `python -m py_compile termux_server/vzbot_server.py`.
4. Test tay trên máy: `vzbot-on` → `/health` → Đồng bộ cấu hình → Gửi tin thử (`dry_run` trước, rồi gửi thật) → Xem log (xác nhận không lộ token).
5. In **hướng dẫn 5 bước ngắn** để tôi: cài Termux + Termux:API, chạy `install.sh`, điền `BOT_TOKEN` (từ @BotFather) trên tab Bot, nhắn `/start` cho bot để lấy Chat ID rồi dán vào, bấm Bật Server và Gửi tin thử.
