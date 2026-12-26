# PROMPT CHO ANTIGRAVITY — PHẦN APP: MỞ KHÓA PRO + CẦU NỐI VỚI BOT SHOP (bổ sung cho prompt số 4)

## Bối cảnh
Vz Cloud Bot v2 (đã viết xong, đã test, **không sửa `worker.js`**) bán gói **Vuz Tool Pro** ngay trong Telegram và lưu trạng thái Pro trên server. App chỉ cần: ghép đôi bằng mã (đã có trong prompt số 4) rồi **đọc trạng thái Pro**. Cần gì phía bot thì ghi vào `CONTRACT_REQUESTS.md`.
Không `git push`. Giữ nguyên tính năng cũ. Khảo sát trước (≤ 10 dòng): luồng Pro/đăng nhập/thanh toán hiện có trong app (`LicenseManager`, `Ed25519Verifier`, DAO thanh toán, màn "Nâng cấp Pro").

## Hợp đồng API (HTTPS, JSON, đã test)
- `POST /api/pair/claim` body `{code, device_name}` > `{ok, token, device_id, device_name, scope}`. **`scope`** là `"pro"` (mã lấy từ nút "Kích hoạt Pro trong app" / `/linkapp` của khách) hoặc `"full"` (mã `/pair` của chủ bot).
- `GET /api/me` (Bearer) > `{ok, device{name,id,scope}, pro{active:Boolean, until:Long(epoch giây), shop:Boolean}}`. Riêng `scope:"full"` còn có `model`, `quota`.
- `scope:"pro"`: `/api/notify`, `/api/ask` trả **403**. `/api/unpair` vẫn dùng được. 401 = token bị thu hồi.
- `pro.shop=false` nghĩa là bot chưa bật shop (chưa gắn D1): ẩn các nút mua.

## Việc cần làm
1. **`CloudBotClient`**: thêm trường `scope` và `pro` vào model `/api/me`; xử lý 403 cho scope `pro` bằng thông báo "Thiết bị này chỉ nhận trạng thái Pro".
2. **Màn hình Pro** (trong tab Bot & Kết nối > Cloud, hoặc màn Nâng cấp Pro hiện có):
   - Chưa ghép: nút "Kích hoạt Pro" > hướng dẫn 3 bước: (1) mở bot, mua gói Pro; (2) bấm "🔑 Kích hoạt Pro trong app" để nhận mã 8 số; (3) nhập mã vào app. Ô nhập mã tự format `1234-5678`, ô Base URL (https bắt buộc).
   - Đã ghép: hiện "👑 Pro đến dd/mm/yyyy" hoặc "Chưa có Pro", nút "Làm mới trạng thái", nút "Mở bot để mua" (deep link `https://t.me/<username_bot>` nếu người dùng nhập), nút "Hủy ghép đôi".
3. **Mở khóa tính năng**: `ProState` (StateFlow) lấy từ `/api/me`; tính năng Pro dùng `ProState.active`. Làm mới khi mở app, khi quay lại foreground, và bằng WorkManager (6-12 giờ). Nếu offline: dùng giá trị đã lưu **kèm hạn `until`** (hết hạn thì khóa lại), không khóa ngay khi chỉ mất mạng.
4. **Không tin client**: không lưu cờ Pro dạng boolean có thể sửa; lưu `until` đã ký bằng Keystore (hoặc mã hóa bằng `CryptoVault`). Coi `until` từ server là nguồn sự thật; so với giờ hiện tại có dung sai nhỏ.
5. Token lưu bằng Keystore/`CryptoVault`, loại khỏi backup, không log. Thử lại `/api/me` tối đa 3 lần cách 2 giây ngay sau khi claim (KV có thể trễ đồng bộ).
6. Xử lý lỗi bằng tiếng Việt: 401 > xóa token, "Thiết bị đã bị thu hồi, ghép lại"; 429 > "Đợi 1 phút"; 409 > "Đã đủ 5 thiết bị, hãy /unpair bớt trong bot"; mất mạng.
7. **Giữ tương thích** với luồng Pro/licence cũ: nếu người dùng đã có Pro theo cách cũ, không bị mất; chỉ thêm nguồn Pro mới từ bot.
8. Giữ nguyên quy tắc chuyển hướng giao diện của prompt số 5 (thiết kế lại): mọi chuỗi vào `strings.xml`, nút lớn, một hành động chính mỗi màn.

## Kiểm tra & bàn giao
- Unit test `MockWebServer`: claim scope `pro`, `/api/me` active/hết hạn, 403 cho notify/ask, 401 thu hồi, retry sau claim, token không xuất hiện trong log, offline dùng `until` đã lưu rồi khóa khi quá hạn.
- `./gradlew test lint assembleDebug`. Liệt kê file tạo/sửa. Hướng dẫn 4 bước test tay: tạo sản phẩm Pro trong bot, mua, `/linkapp`, nhập mã vào app.
