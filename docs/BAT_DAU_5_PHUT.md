# Hướng dẫn bắt đầu nhanh trong 5 phút — Vz Tool v3.0.0

> Dành cho người dùng cuối & nhà phát triển muốn chạy **Vz Tool**, **Setup Center**, và **VUZ AI KIT PRO v3.1** an toàn, offline-first.

---

## 1. Dành cho mọi người dùng (Chế độ Cơ bản — Normal Mode)

1. **Cài đặt APK chính thức**
   - Tải bản **Release đã ký** từ trang tải chính thức hoặc GitHub Releases (`app-arm64-v8a-release.apk` / `app-universal-release.apk`).
   - Trình cài đặt & OTA bên trong Vz Tool tự động kiểm tra **SHA-256** và **chữ ký chứng chỉ APK** trước khi cài, chặn bản Debug và chặn hạ cấp phiên bản.
2. **Làm quen lần đầu (Onboarding)**
   - Chọn **Cơ bản (Normal)** nếu bạn chỉ dùng To-Do, Ghi chú, Pomodoro, Thu/Chi, Tiện ích nhanh và AI hỏi đáp cơ bản.
   - Bật **PIN khóa app** + **Sinh trắc học** trong **Cài đặt** để bảo vệ Két mật khẩu và ẩn dữ liệu nhạy cảm trên Widget.
3. **Kiểm tra trạng thái qua Setup Center**
   - Mở **Hồ sơ → Trung tâm Thiết lập & Kiểm tra** (hoặc trong **Cài đặt**) để xem tỷ lệ sẵn sàng (`✔ / ⚠ / ✖`), đọc giải thích nhanh các thuật ngữ kỹ thuật (`ⓘ`) và bấm **"Sửa giúp tôi"** cho từng mục.
   - Khi cần gửi hỗ trợ, bấm **"Chép báo cáo"** — hệ thống tự ẩn toàn bộ token, API key, JWT, email (`<REDACTED>`).

---

## 2. Dành cho Nhà phát triển (Developer Mode + VUZ AI KIT PRO v3.1)

1. **Bật Developer Mode**
   - Chọn **Nâng cao / Dev** ngay ở bước cuối Onboarding hoặc chuyển trong **Cài đặt**.
   - Nếu cần giao diện tiếng Anh/Việt, đổi trực tiếp trong **Cài đặt**.
2. **Cài đặt Termux & VUZ AI KIT PRO v3.1**
   - Cài **Termux** từ GitHub Releases / F-Droid (không dùng bản Play Store cũ).
   - Bật `allow-external-apps=true` trong `~/.termux/termux.properties` rồi chạy `termux-reload-settings`.
   - Chạy bộ cài đặt Kit trong Termux:
     ```bash
     bash setup.sh
     ```
   - Hoặc quản lý nhanh bằng CLI `vuz` và `vx`:
     - `vuz --kit-status --json` — kiểm tra 9Router, CLI và thông tin hệ thống.
     - `vuz --kit-detect-key --json` — tự tìm `ROUTER_KEY` từ `~/.9router/db.json` hoặc SQLite DB.
     - `vuz --kit-test-endpoints --json` — kiểm tra 4 endpoint (`/v1/models`, `/v1/chat/completions`, `/v1/messages`, `/v1beta/models/...:generateContent`).
     - `vx start` / `vx dev` / `vx code` / `vx vnc` / `vx doctor` / `vx stop` — điều khiển Termux:X11 Desktop & VS Code.
3. **Kết nối Local Bridge (`127.0.0.1:8787`)**
   - Khởi động `vuz_server` trong Termux và dán `X-Vuz-Session-Token` vào **Cài đặt** để xem log SSE trực tiếp và điều khiển phiên tác vụ trong tab **Dev Studio**.

---

## 3. Khắc phục nhanh theo mã lỗi `VZ-xxxx`

| Mã | Ý nghĩa | Cách xử lý nhanh |
|---|---|---|
| `VZ-1001` | Mất kết nối backend / timeout | Kiểm tra Wi-Fi/4G hoặc tiếp tục dùng offline-first |
| `VZ-2002` | Lệch SHA-256 / App Check | Dùng bản APK Release đã ký khớp fingerprint trên Firebase |
| `VZ-2003` | Thiếu/lỗi `ROUTER_KEY` | Chạy `vuz --kit-detect-key --json` hoặc nhập key tại `127.0.0.1:20128` |
| `VZ-3002` / `VZ-3003` | Lỗi SHA-256 hoặc chữ ký APK OTA | Bỏ tệp lỗi, tải lại bản Release chính thức |
| `VZ-4001` / `VZ-4002` | Termux chưa sẵn sàng / thiếu `allow-external-apps` | Cài Termux GitHub/F-Droid, bật `allow-external-apps=true` |
| `VZ-4003` | Local Bridge `127.0.0.1:8787` chưa bật/thiếu token | Khởi chạy `vuz_server` và nhập Session Token |
| `VZ-4004` | Chưa cài Termux:X11 | Cài Termux:X11 và chạy `vx doctor` |
| `VZ-6002` | Lỗi Google Sign-In / Firestore | Mở tab **Tôi** để kiểm tra cấu hình Google Auth & Sync |
