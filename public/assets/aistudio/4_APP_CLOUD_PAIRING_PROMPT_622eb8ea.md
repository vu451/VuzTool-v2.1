# PROMPT CHO ANTIGRAVITY — GHÉP ĐÔI APP VUZ TOOL VỚI VZ CLOUD BOT

## 0. Bối cảnh
Có thêm **Vz Cloud Bot** (Cloudflare Worker, đã viết xong và test, thư mục `vz_cloud/`). **Không sửa `worker.js`.** Cần sửa gì thì ghi vào `CONTRACT_REQUESTS.md`.
Bot cloud lo: trò chuyện AI qua Telegram, thông báo. Bot Termux (cổng 8765) vẫn lo thiết bị. Hai bên **độc lập, dùng 2 token Telegram khác nhau**; app hỗ trợ cả hai.
Khảo sát trước: tab Bot hiện có, `LocalBotClient.kt` (nếu đã làm), kho lưu bí mật (`CryptoVault`), cấu hình mạng. Báo cáo ≤ 10 dòng. Giữ nguyên tính năng cũ. Không `git push`.

## 1. Hợp đồng API (HTTPS, JSON, đã test)
Base URL do người dùng nhập (vd `https://vz-bot.xxx.workers.dev`), **chỉ chấp nhận `https://`**.
| Endpoint | Auth | Body | Kết quả |
|---|---|---|---|
| `GET /api/health` | không | — | `{ok, name, version}` |
| `POST /api/pair/claim` | không | `{code, device_name}` (code 8 số, có hoặc không dấu `-`) | `{ok, token, device_id, device_name}` hoặc `{ok:false, error}`: 400 mã sai/hết hạn, 409 đủ 5 thiết bị, 429 thử quá 5 lần/phút |
| `GET /api/me` | `Authorization: Bearer <token>` | — | `{ok, device{name,id}, model, quota{used,limit}}` |
| `POST /api/notify` | Bearer | `{text}` | `{ok}` gửi về Telegram của người dùng |
| `POST /api/ask` | Bearer | `{text}` | `{ok, reply}` (502 + `reply` là thông báo lỗi tiếng Việt khi AI lỗi/hết hạn mức) |
| `POST /api/unpair` | Bearer | — | `{ok}` thu hồi chính thiết bị này |
401 = token sai/bị thu hồi.

## 2. Việc cần làm
1. **`CloudBotClient.kt`**: tất cả `suspend`, timeout (connect 5s, read 30s cho `/api/ask`), trả `sealed class CloudResult` (Success/Error(kind,message)), không ném exception ra UI, không log token/mã.
2. **Màn hình "Cloud"** trong tab Bot (cùng phong cách Dark Minimalist Cyan/Purple): ô Base URL, ô nhập **mã ghép đôi** (tự format `1234-5678`, 8 số), tên thiết bị (mặc định `Build.MODEL`), nút "Ghép đôi", hướng dẫn "Nhắn /pair cho bot cloud để lấy mã (hiệu lực 5 phút)". Sau khi ghép: hiện tên thiết bị, model, hạn mức hôm nay (`quota`), nút "Gửi tin thử", nút "Hủy ghép đôi".
3. **Lưu token** bằng Keystore/`CryptoVault` (không SharedPreferences thường, không backup, không log). Không hardcode URL/token.
4. **Sau khi claim**: KV của Cloudflare có thể trễ vài giây giữa các vùng → gọi `/api/me` thử lại tối đa 3 lần, cách 2s, rồi mới báo lỗi.
5. **Xử lý lỗi**: 401 → xóa token, hiện "Thiết bị đã bị thu hồi, ghép lại"; 429 → "Đợi 1 phút"; mất mạng → thông báo rõ; 502 từ `/api/ask` → hiển thị nguyên `reply`.
6. **Màn hình "Hỏi AI"** (tùy chọn nhưng nên làm): khung chat đơn giản gọi `/api/ask`, hiện hạn mức còn lại, chặn gửi liên tiếp khi đang chờ.
7. **Hook thông báo**: `NotificationRouter` chọn kênh theo cài đặt (Cloud / Termux local / cả hai). Cloud dùng `/api/notify`, fire-and-forget trên `Dispatchers.IO`, nuốt exception, chống spam (cùng nội dung ≥ 30s mới gửi lại). Gắn vào `SystemAndDiagExecutor.kt`, `OtaDownloadWorker.kt`.
8. **Mạng**: không đổi cleartext; cloud chỉ dùng HTTPS. Không thêm domain cleartext nào.

## 3. Kiểm tra & bàn giao
- Unit test với `MockWebServer`: claim thành công, mã sai (400), 409, 429, 401 thu hồi, `/api/ask` 502, retry `/api/me`, token không xuất hiện trong log.
- `./gradlew test lint assembleDebug`.
- Liệt kê file tạo/sửa và hướng dẫn 4 bước để tôi: tạo bot cloud, dán URL, `/pair`, nhập mã.
