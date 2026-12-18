# VuzBot v1.1 – tài liệu bàn giao cho Antigravity

Lõi bot đã xong và đã test (Telegram, Zalo OA, webhook, notify, console). Chỉ dùng thư viện chuẩn Python 3.8+.
Phần việc của Antigravity: **tích hợp vào app, tạo token/OA, mở URL công khai, thêm kênh mới**.

## 1. Chạy thử trong 2 phút (Termux)
```
python vuzbot.py init          # tạo ~/.vuztool/bot/config.json
python vuzbot.py console       # thử lệnh ngay, không cần token
python vuzbot.py doctor        # kiểm tra cấu hình
python vuzbot.py start         # chạy nền   (stop / status --json / run)
```

## 2. Cấu hình (config.json) – chỉ cần điền phần bạn dùng
| Mục | Việc cần làm |
|---|---|
| `owner_ids.telegram` | Nhắn `/id` cho bot, copy ID vào danh sách |
| `telegram.token` | Lấy từ @BotFather. Nên dùng `"@env:VUZBOT_TG"` |
| `zalo.*` | `app_id`, `oa_secret_key`, `oa_access_token`, `oa_refresh_token` từ Zalo Developers (OA) |
| `webhook.secret` | Chuỗi ngẫu nhiên dài, dùng cho `/hook` và `/notify` |
| `ai.base_url` | Endpoint OpenAI-compatible (mặc định `http://127.0.0.1:20128/v1`) |
| `tools.enabled` | `true` mới cho chạy lệnh máy; lệnh khai báo trong `tools.commands` |

Zalo cần **URL HTTPS công khai** trỏ về gateway (`127.0.0.1:8790`, đường dẫn `/zalo/webhook`): dùng Cloudflare Tunnel / ngrok.

## 3. App đẩy thông báo cho chủ bot
- Từ shell/Termux: `python vuzbot.py notify "Backup xong"`
- Từ code (HTTP): `POST /notify`, header `X-Signature = hex(HMAC_SHA256(webhook.secret, body))`
  ```json
  {"text": "Nội dung", "ts": 1766000000, "platforms": ["telegram"]}
  ```
  `ts` = unix giây (lệch tối đa `webhook.max_skew`=300s, chống phát lại). `platforms` là tùy chọn.
- Hỏi bot từ app: `POST /hook` body `{"user":"app1","text":"...","ts":...}` → trả `{"reply": "..."}`.
  Muốn `/hook` được ra lệnh thì thêm `"app1"` vào `owner_ids.webhook`.

## 4. Thêm kênh mới (Discord, Messenger, Matrix…)
1. Viết một adapter (xem `TelegramAdapter` làm mẫu), khi có tin gọi `core.handle("tên_nền_tảng", user_id, text)` rồi gửi lại kết quả.
2. Trong `__init__` gọi `core.register_channel("tên_nền_tảng", hàm_gửi(user_id, text))` → `/notify` tự gửi được tới kênh đó.
3. Thêm `owner_ids.<tên_nền_tảng>` vào config và khởi tạo adapter trong `Runtime.start()`.

## 5. Quy tắc an toàn (đừng gỡ)
- Chỉ `owner_ids` được ra lệnh; người lạ chỉ có `/id`.
- Tool mặc định TẮT, lệnh cố định trong config, lệnh rủi ro cần `/confirm <mã>` trong 60s.
- Không log nội dung chat; token/secret được che trong log và audit.
- Gateway mặc định chỉ nghe `127.0.0.1`; đừng mở `0.0.0.0` nếu chưa có tunnel/HTTPS.

## 6. Test
`python e2e_test.py vuzbot.py` – dựng server giả cho Telegram/AI/Zalo và kiểm tra toàn bộ luồng.
