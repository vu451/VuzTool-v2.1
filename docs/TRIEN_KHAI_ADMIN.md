# Hướng dẫn Triển khai Backend, CI/CD & Web Admin — Vz Tool v3.0.0

> Tài liệu vận hành cho quản trị viên hệ thống, quy trình phát hành APK ký số trên GitHub Actions và bảng kiểm **Thiết lập lần đầu** trên Web Admin.

---

## 1. Bí mật cần cấu hình trên GitHub Repository Secrets

Vào **GitHub Repository → Settings → Secrets and variables → Actions** và cấu hình:

| Tên Secret / Variable | Bắt buộc | Mô tả |
|---|---|---|
| `RELEASE_KEYSTORE_BASE64` | Có (CI Release) | Chuỗi Base64 của tệp keystore phát hành (`.jks` / `.keystore`) |
| `RELEASE_STORE_PASSWORD` | Có (CI Release) | Mật khẩu keystore phát hành |
| `RELEASE_KEY_ALIAS` | Có (CI Release) | Alias khóa ký Release |
| `RELEASE_KEY_PASSWORD` | Có (CI Release) | Mật khẩu của key alias |
| `RELEASE_SIGNER_CERT_SHA256` | Khuyên dùng | SHA-256 chữ ký APK (64 hex) đưa vào `release-manifest.json` |
| `VUZ_BACKEND_URL` | Tùy chọn | URL backend công khai dùng HTTPS (vd: `https://api.example.com`) |
| `VUZ_CI_OTA_TOKEN` | Tùy chọn | Token để CI gọi `POST /api/admin/ota/import-manifest` tự động |
| `VUZ_SUPPORT_EMAIL` | Tùy chọn | Email hỗ trợ ghi vào `BuildConfig.SUPPORT_EMAIL` |

---

## 2. Quy trình CI/CD (`.github/workflows/build-apk.yml`)

Mỗi lần đẩy mã hoặc tạo tag phát hành:
1. Kiểm tra đồng bộ phiên bản (`gradle.properties` = `3.0.0` / build `5`, `vuz-backend`, `vuz-tool-termux`) qua `verify_version_sync.py`.
2. Chạy unit test Python (`vuz-backend/tests`, `vuz-tool-termux/tests`, `release_manifest_tool.py --self-test`).
3. Chạy Gradle `:app:testDebugUnitTest` và `:app:lintDebug`.
4. Ở nhánh phát hành (khi có đủ secrets keystore): giải mã keystore bằng `decode_keystore.py`, build `:app:assembleRelease` cho cả kênh **Direct** và **Store** (`-PdistributionChannel=store`), xuất `release-manifest.json` + `SHA256SUMS.txt` và đồng bộ lên backend (nếu có `VUZ_BACKEND_URL` & `VUZ_CI_OTA_TOKEN`).

---

## 3. Triển khai `vuz-backend` & Thiết lập lần đầu trên Web Admin

1. **Khởi tạo Super Admin & biến môi trường backend:**
   - Đặt reverse proxy **HTTPS** (Nginx / Caddy / Cloudflare Tunnel) trước backend — không mở HTTP công khai.
   - Cấu hình `VUZ_CI_OTA_TOKEN` (nếu dùng CI import manifest OTA tự động).
   - Thực hiện sao lưu định kỳ SQLite/data directory theo lịch hệ thống.
2. **Kiểm tra trong Web Admin (`/admin/`):**
   - Đăng nhập bằng tài khoản **Super Admin** và bật **2FA TOTP** ngay trong lần đầu tiên.
   - Quan sát thẻ **"Thiết lập lần đầu & Sức khỏe phát hành"** trên tab **Tổng quan**:
     - Tài khoản Super Admin duy nhất
     - Bảo mật 2FA TOTP
     - Kết nối HTTPS
     - Trạng thái Sao lưu gần nhất
     - Kênh OTA Stable (`versionCode`, `sha256` 64 hex, trạng thái kiểm tra URL trực tiếp)
   - Trong tab **Cửa hàng & OTA**, có thể:
     - Dán JSON `release-manifest.json` từ CI để nhập nhanh phiên bản mới (**Nhập release-manifest.json**).
     - Bấm **Kiểm tra URL OTA** (`POST /api/admin/ota/verify-url`) để tải kiểm chứng trực tiếp tệp `.apk` khớp `SHA-256` trước khi mở cho người dùng cập nhật.

---

## 4. Hạng mục bảo mật không thay đổi
- **Không commit** keystore thật, `google-services.json` nội bộ nhạy cảm hay khóa bí mật vào Git.
- Không bật `fallbackToDestructiveMigration()` trong Room.
- Mọi dữ liệu từ log/web/file do AI đọc đều được bọc `<UNTRUSTED_DATA>` và không tự kích hoạt lệnh.
