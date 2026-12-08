# Kim Vũ (`com.aistudio.vuztool.kxmpzq`) — Release Signing, Play Protect & Android Developer Verification Guide

> **Hỗ trợ / Support:** `support@vuztool.example` (cấu hình qua `SUPPORT_EMAIL` khi build)  
> **Repository phân phối APK:** `https://github.com/vu451/VuzTool-v2.1`

---

## 1. Tạo & Sao Lưu Keystore Release (Bắt Buộc Trước Khi Phát Hành Bản Chính)

Không bao giờ dùng `debug.keystore` để phát hành bản chính trên GitHub Releases vì mỗi máy build khác nhau có thể sinh khóa debug khác nhau khiến người dùng không thể cập nhật đè (OTA) và mất chữ ký đồng nhất.

`app/build.gradle.kts` đã cấu hình sẵn `signingConfigs.release` đọc:
- File keystore: `${rootDir}/my-upload-key.jks` (hoặc biến môi trường `KEYSTORE_PATH`)
- Alias: `upload`
- Mật khẩu: `STORE_PASSWORD` và `KEY_PASSWORD`

### Tạo keystore mới bằng `keytool`
```bash
keytool -genkeypair -v \
  -keystore my-upload-key.jks \
  -alias upload \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000 \
  -storetype PKCS12 \
  -dname "CN=Kim Vu, OU=Mobile, O=Kim Vu Studio, L=Ho Chi Minh, C=VN"
```

### Xem SHA-1 / SHA-256 (để dán vào Firebase Console & OTA Pinning)
```bash
keytool -list -v -keystore my-upload-key.jks -alias upload
```

### Quy tắc sao lưu tối thiểu 2 nơi (KHÔNG commit `.jks` lên Git)
1. Lưu `my-upload-key.jks` + bản ghi `STORE_PASSWORD` / `KEY_PASSWORD` trong **Password Manager** cá nhân hoặc Vault mã hóa.
2. Lưu bản dự phòng thứ 2 trên **ổ cứng ngoài / USB offline mã hóa** (hoặc kho lưu trữ riêng tư tách biệt khỏi mã nguồn Git).
3. Mã hóa base64 để đưa vào GitHub Secrets:
   ```bash
   base64 -w 0 my-upload-key.jks > keystore.b64.txt
   ```

---

## 2. Cấu Hình GitHub Actions Secrets (`.github/workflows/build-apk.yml`)

Vào GitHub Repo → **Settings → Secrets and variables → Actions → New repository secret**:

| Secret Name | Nội dung | Bắt buộc cho Release APK |
|---|---|---|
| `KEYSTORE_BASE64` | Nội dung file `keystore.b64.txt` (base64 1 dòng của `my-upload-key.jks`) | Có (ký Release APK) |
| `STORE_PASSWORD` | Mật khẩu keystore `my-upload-key.jks` | Có |
| `KEY_PASSWORD` | Mật khẩu khóa alias `upload` | Có |
| `GOOGLE_SERVICES_JSON` | Toàn bộ JSON file `app/google-services.json` | Khuyến nghị (Google Sign-In / App Check) |
| `DEBUG_KEYSTORE_BASE64` | Bản base64 của `debug.keystore` cố định khi cần build debug đồng nhất | Tùy chọn |

Khi có đủ `KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD`, workflow tự động:
1. Chạy `:app:testDebugUnitTest`, `:app:lintDebug` và `vuz-backend/tests`.
2. Build `:app:assembleRelease` tạo APK universal + split ABI (`armeabi-v7a`, `arm64-v8a`, `x86_64`) với R8 minify + shrink resources.
3. Sinh `SHA256SUMS.txt` và phát hành GitHub Release chính thức.

---

## 3. Hướng Dẫn Cài Đặt APK Ngoài Cửa Hàng (Sideload) & Play Protect

Người dùng tải **Kim Vũ** từ GitHub Releases cần thực hiện:
1. **Đối chiếu SHA-256** với `SHA256SUMS.txt` đính kèm trên GitHub Release trước khi cài (và kiểm tra bản cập nhật OTA cùng chữ ký APK).
2. Bật **Cài đặt ứng dụng không xác định** (*Install unknown apps*) cho trình duyệt / trình quản lý tệp / app Kim Vũ (khi cập nhật OTA).
3. **Android 13 trở lên (Restricted Settings):** Nếu hệ thống khóa quyền nâng cao (ví dụ Accessibility / Notification / VPN hoặc sau khi sideload), vào **Cài đặt → Ứng dụng → Kim Vũ → Biểu tượng 3 chấm (góc trên bên phải) → "Cho phép cài đặt bị hạn chế" (*Allow restricted settings*)**.
4. **Cảnh báo Google Play Protect:** Với APK phân phối ngoài Google Play, hộp thoại Play Protect có thể xuất hiện lần đầu → chọn **"Chi tiết khác"** (*More details*) → **"Vẫn cài đặt"** (*Install anyway*). Không phát hành app ký bằng khóa debug ngẫu nhiên để giảm cảnh báo giả.

---

## 4. Android Developer Verification (Chính Sách Phân Phối Ngoài Store 2026+)

Theo lộ trình xác minh nhà phát triển Android khi cài APK ngoài Play Store trên thiết bị Android được chứng nhận (`developer.android.com/developer-verification`):

1. **Chế độ Phân phối Hạn chế (Limited Distribution Account):**
   - Miễn phí xác minh cơ bản, không yêu cầu xét duyệt thương mại phức tạp, giới hạn tối đa **50 thiết bị** đăng ký cài đặt cho giai đoạn thử nghiệm nội bộ / bạn bè.
2. **Chế độ Phân phối Rộng rãi (Full Verification Account):**
   - Dành cho phát hành công khai qua GitHub Releases với số lượng thiết bị không giới hạn.
   - Cần xác minh danh tính nhà phát triển trên Play Console / Android Developer Verification Portal và đăng ký **Package Name (`com.aistudio.vuztool.kxmpzq`)** cùng **SHA-256 Signing Certificate** của `my-upload-key.jks` (hoàn toàn không bắt buộc phát hành app lên Google Play Store).
3. **ADB luôn được phép cho dev:** Cài đặt qua `adb install` vẫn hoạt động bình thường trên máy phát triển mà không bị chặn.

---

## 5. Khóa Ký Danh Mục Plugin (Ed25519 GitHub Signed Catalog)

- Public key mặc định nhúng trong `SignedPluginManager.kt` (`DEFAULT_CATALOG_PUBLIC_KEY_HEX`) khớp cặp khóa mặc định trong `vuz-backend/vuz_backend/server.py` (hoặc biến môi trường `VUZ_ED25519_PRIVATE_KEY_HEX` khi triển khai production).
- Chỉ chủ sở hữu giữ private key mới có thể ký danh mục JSON (`/api/plugins/catalog` hoặc file JSON tĩnh trên GitHub Releases).
- APK công cụ trong danh mục (**Termux**, **Shizuku**, **Obtainium**) chỉ được phép cài qua **Shizuku** khi khớp đồng thời cả **File SHA-256** và **Signer Certificate SHA-256** và không nằm trong `revokedIds` (Kill Switch).
- Người dùng tự chọn APK cục bộ trên máy **luôn luôn** đi qua màn hình xác nhận hệ thống Android `PackageInstaller`.
