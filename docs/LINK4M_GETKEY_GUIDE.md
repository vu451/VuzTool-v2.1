# Hướng dẫn triển khai Link4m & Web Get Key 24h (Vuz Tool)

Tài liệu này hướng dẫn thiết lập hoàn chỉnh cổng **Get Key 24h miễn phí** qua **Link4m** kết hợp **Cloudflare Worker (`vz_cloud/worker.js`)** và trang web tối giản (`vz_cloud/getkey-web.html`), hoạt động song song với ứng dụng Android **Vuz Tool**.

> **Nguyên tắc an toàn & tuân thủ:**
> - **Không nhúng SDK quảng cáo** vào trong APK.
> - **Không hard-code khóa ký HMAC (`KEY_SIGNING_SECRET`)** trong mã nguồn Android hay GitHub. Mọi chữ ký và kiểm tra key 24h đều nằm trên Cloudflare Worker (biến môi trường bí mật).
> - Người dùng có hai lựa chọn song song: **(1) Mở link Link4m lấy key miễn phí 24h** hoặc **(2) Nhập key thủ công** đã có.

---

## 1. Kiến trúc tổng quan

```text
[Vuz Tool App]
   ├── Bấm "Lấy Key miễn phí" ──► Mở /getkey (hoặc link Link4m rút gọn)
   │                                  │
   │                         [Vượt link Link4m]
   │                                  │
   │                                  ▼
   │                    /key-page?tier=standard&t=<KEY_PAGE_TOKEN>
   │                    /key-page?tier=pro&t=<KEY_PAGE_TOKEN>
   │                    (Worker tự sinh key xoay mỗi ngày UTC bằng HMAC-SHA256)
   │
   └── Nhập Key vào App ──────► POST /api/access-key/verify
                                      │
                                      ▼
                        Cloudflare Worker xác minh chữ ký
                        + ghi thống kê vào KV (nếu có)
                        + App lưu grant mã hóa AES-GCM (CryptoVault)
                        + Chống tua ngược đồng hồ & chống spam (AccessKeyAbuseGuard)
```

---

## 2. Bước 1 — Triển khai Cloudflare Worker (`vz_cloud/worker.js`)

1. Đăng nhập **Cloudflare Dashboard → Workers & Pages → Create Worker**.
2. Dán nội dung file `vz_cloud/worker.js` vào Worker và nhấn **Deploy**.
3. (Tùy chọn nhưng khuyến nghị) Tạo một **KV Namespace** (ví dụ `VZ_KV`) và bind vào Worker với tên biến **`KV`** để lưu bộ đếm thống kê chuyển đổi (`verify_ok`, `verify_fail`, `key_page_views`).
4. Vào **Settings → Variables and Secrets** của Worker, cấu hình các biến sau:

| Tên biến | Loại | Bắt buộc | Mô tả |
|---|---|---|---|
| `KEY_SIGNING_SECRET` | **Secret** | **Có** | Chuỗi bí mật ngẫu nhiên (tối thiểu 32 ký tự) để sinh/xác minh key 24h bằng HMAC-SHA256 |
| `ADMIN_KEY` | **Secret** | Khuyến nghị | Khóa quản trị dùng để xem thống kê `/api/access-key/stats?k=<ADMIN_KEY>` |
| `KEY_PAGE_TOKEN` | **Secret** | Khuyến nghị | Token bảo vệ URL `/key-page` tránh truy cập trực tiếp không qua Link4m |
| `LINK4M_STANDARD_URL` | Variable | Khuyến nghị | Link rút gọn Link4m dẫn tới trang nhận **Key Thường (Standard 24h)** |
| `LINK4M_PRO_URL` | Variable | Tùy chọn | Link rút gọn Link4m dẫn tới trang nhận **Key Pro (24h)** |

> Lưu ý: Chỉ sử dụng URL `https://` hợp lệ cho `LINK4M_STANDARD_URL` và `LINK4M_PRO_URL` (Worker tự chặn các scheme không an toàn như `javascript:` hay `http://`).

---

## 3. Bước 2 — Tạo 2 link rút gọn trên Link4m

Giả sử domain Worker của bạn là `https://vz-cloud.<subdomain>.workers.dev` và `KEY_PAGE_TOKEN` là `<YOUR_TOKEN>`:

1. **Link Key Thường (Standard 24h):**
   - URL đích nhập vào Link4m:
     ```text
     https://vz-cloud.<subdomain>.workers.dev/key-page?tier=standard&t=<YOUR_TOKEN>
     ```
   - Rút gọn trên Link4m → dán kết quả `https://link4m.com/...` vào biến **`LINK4M_STANDARD_URL`** trên Worker (và trong mục cấu hình Key của Vuz Tool).

2. **Link Key Pro (24h):**
   - URL đích nhập vào Link4m:
     ```text
     https://vz-cloud.<subdomain>.workers.dev/key-page?tier=pro&t=<YOUR_TOKEN>
     ```
   - Rút gọn trên Link4m → dán kết quả `https://link4m.com/...` vào biến **`LINK4M_PRO_URL`** trên Worker.

Nếu không dùng `KEY_PAGE_TOKEN`, bỏ tham số `&t=<YOUR_TOKEN>` khỏi URL đích.

---

## 4. Bước 3 — Sử dụng trang Web Get Key (`/getkey` hoặc HTML độc lập)

Bạn có 2 cách phát hành giao diện web Get Key tối giản:

1. **Tích hợp sẵn trên Worker (khuyên dùng):**
   - Mở trực tiếp `https://vz-cloud.<subdomain>.workers.dev/getkey`.
   - Giao diện tự động hiển thị nút **Lấy Key Thường** và **Lấy Key Pro** đọc từ `LINK4M_STANDARD_URL` / `LINK4M_PRO_URL`, kèm đồng hồ đếm ngược tới `00:00 UTC`.
2. **Host file tĩnh riêng (`vz_cloud/getkey-web.html`):**
   - Đẩy `vz_cloud/getkey-web.html` lên Cloudflare Pages / GitHub Pages / Nginx.
   - Mở file, cập nhật 3 biến cấu hình đầu `<script>` (`workerBase`, `standardUrl`, `proUrl`) theo domain HTTPS thật của bạn.

---

## 5. Bước 4 — Cấu hình trong ứng dụng Vuz Tool

1. Mở **Vuz Tool → Cài đặt → Quản lý Key 24h (Link4m)** (hoặc màn hình **Key 24h**).
2. Điền:
   - **Worker Base URL:** `https://vz-cloud.<subdomain>.workers.dev`
   - **Link4m Standard URL:** `https://link4m.com/...`
   - **Link4m Pro URL:** `https://link4m.com/...`
3. Nhấn **Lưu cấu hình**. Từ lúc này:
   - Người dùng bấm **Lấy Key miễn phí** hoặc **Mở trang web Get Key (`/getkey`)** sẽ mở trình duyệt ngoài.
   - Khi nhận key, dán vào ô **Nhập Key 24h** và nhấn **Kích hoạt**.
   - Key hợp lệ được mã hóa lưu cục bộ bằng **AES-GCM (`CryptoVault`)**, hiển thị vòng tròn đếm ngược **24h** và tự xoay mới sau `00:00 UTC` / hết hạn 24 giờ.

---

## 6. Cơ chế chống lạm dụng & Bảo mật

- **Cooldown & giới hạn lượt thử (`AccessKeyAbuseGuard` trên app):**
  - Nhập sai **3 lần liên tiếp** → khóa tạm **30 giây**.
  - Nhập sai tối đa **10 lần trong 1 ngày UTC** → tạm khóa đến `00:00 UTC` hôm sau.
  - Nhập key đúng → reset bộ đếm lỗi ngay lập tức.
- **Chống tua ngược đồng hồ (`AccessKeyStore`):** So sánh cả `wallClockMs` và `elapsedRealtimeMs` để phát hiện chỉnh giờ máy nhằm kéo dài hạn key.
- **Chỉ chấp nhận HTTPS:** Cả `AccessKeyClient` lẫn `worker.js` (`safeHttpsUrl`) đều từ chối URL không phải `https://`.
- **Thoát HTML an toàn (`escHtml`):** Ngăn XSS trên các trang `/getkey` và `/key-page`.

---

## 7. Xem thống kê chuyển đổi (chỉ Admin)

Nếu đã bind KV namespace `KV` và đặt `ADMIN_KEY`:

```bash
curl "https://vz-cloud.<subdomain>.workers.dev/api/access-key/stats?k=<ADMIN_KEY>"
```

Phản hồi JSON gồm bộ đếm ngày UTC hiện tại (số lượt xem trang key, số lần kích hoạt thành công, số lần thất bại).

---

## 8. Khắc phục sự cố thường gặp

| Triệu chứng | Nguyên nhân | Cách sửa |
|---|---|---|
| Nút **Lấy Key** không mở được link | URL chưa phải `https://` hoặc chưa cấu hình `LINK4M_STANDARD_URL` | Kiểm tra lại định dạng `https://...` trong Worker và Settings app |
| Trang `/key-page` báo `403` | Sai hoặc thiếu tham số `t=<KEY_PAGE_TOKEN>` | Cập nhật đúng URL đích trong Link4m khớp với secret `KEY_PAGE_TOKEN` |
| App báo `HTTP 401` / key không hợp lệ | Key hết hạn qua ngày UTC mới hoặc đổi `KEY_SIGNING_SECRET` | Lấy lại key mới từ `/getkey` sau `00:00 UTC` |
| Bị tạm khóa 30 giây / hết lượt thử | Nhập sai liên tiếp >= 3 hoặc >= 10 lần/ngày UTC | Chờ hết đếm ngược cooldown hoặc chờ reset lúc `00:00 UTC` |
| Không thấy số liệu tại `/api/access-key/stats` | Chưa bind KV (`KV`) hoặc sai `ADMIN_KEY` | Kiểm tra KV binding tên `KV` và query param `?k=<ADMIN_KEY>` |

---

## 9. Kiểm thử nhanh trước khi phát hành

```bash
node --check vz_cloud/worker.js
./gradlew :app:testDebugUnitTest --max-workers=2 --console=plain
```

> Lưu ý: Kiểm tra luồng Link4m thật, KV binding trên Cloudflare và Termux:X11 thực tế cần thực hiện trên thiết bị Android thật sau khi deploy Worker.
