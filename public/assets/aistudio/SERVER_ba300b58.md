# Vuz Hub — Bản chạy LOCAL (Backend + Web)

Chạy được ngay, **chỉ cần Python 3.8+**, không cài thêm gói nào.

```sh
sh run_local.sh                 # lần đầu hỏi tạo Super Admin, rồi mở http://127.0.0.1:8787
# hoặc thủ công:
python3 vuz_server.py create-superadmin
python3 vuz_server.py           # --port 9000 --data-dir ~/vuz-data
python3 vuz_server.py backup    # sao lưu database
```
Mở trình duyệt: <http://127.0.0.1:8787>. Trên Termux dùng y hệt (mở bằng trình duyệt điện thoại).
Dữ liệu: `~/.vuzhub-server/` (SQLite `vuzhub.db`, quyền 600). Đổi bằng `--data-dir` hoặc `VUZ_SERVER_DATA`.

## Có gì
- **Tài khoản:** đăng ký/đăng nhập Username+Password (scrypt), mã khôi phục dùng một lần, quản lý phiên, khóa tạm khi nhập sai 5 lần.
- **Phân quyền ở Backend:** đúng 1 Super Admin (ràng buộc ở database), nhiều Admin với quyền riêng
  (`users.manage, licenses.manage, payments.confirm, codes.manage, tools.manage, notifications.manage, audit.view`).
  Admin không tự nâng quyền, không tạo Admin, không đụng Super Admin/Admin khác.
- **License:** Free / Trial (1 lần) / Monthly / Yearly / Lifetime / Custom; Super Admin sửa giá, thời hạn, nhóm công cụ.
  Một License = một thiết bị tại một thời điểm (gắn lúc chạy tool đầu tiên; chuyển thiết bị tối đa N lần/30 ngày; admin reset được).
  Kích hoạt bằng mã (chỉ lưu bản băm, dùng một lần, gia hạn cộng dồn). Có lịch sử License + giao dịch.
- **Thanh toán:** yêu cầu chuyển khoản có nội dung riêng → Admin đối chiếu sao kê rồi xác nhận thủ công → License tự cấp. Không nhận ảnh chụp làm bằng chứng.
- **Tool Center:** dùng lại Tool Registry cũ: tìm kiếm, lọc nhóm, yêu thích, gần đây, form tham số, xác nhận cho tool rủi ro.
- **Admin:** tổng quan + biểu đồ, người dùng, phiên, thanh toán, mã, gói & giá, bật/tắt tool, thông báo, Audit Logs, cài đặt, backup.
- **UI:** Việt/Anh (mặc định Việt), Cyberpunk Cyan/Purple, logo SVG, responsive cho điện thoại.

## Giới hạn bảo mật của tool qua web (cố ý)
- Tool đụng file, cấu hình, tiến trình, cài đặt, AI chat, nhập mật khẩu **không mở qua web** (`WEB_DENY`).
- Tool lộ thông tin máy chủ (`device_info`, `process_list`, log…) chỉ dành cho Admin/Super Admin (`STAFF_ONLY`).
- Người dùng thường không quét được `localhost`/IP nội bộ qua tool mạng.
- Tool chạy **trên máy chủ**, không phải trên máy người dùng.

## Chưa làm trong bản local này
Android APK, AI Assistant nhiều provider/BYOK trên web, vượt link/campaign, webhook thanh toán tự động,
Plugin Manager/Marketplace trên web, Offline Grace Period, Push, backup mã hóa & restore từ UI,
chữ ký bản cập nhật, GitHub Actions/Release. Argon2id không có trong thư viện chuẩn → dùng **scrypt**.
HTTPS: bản local chạy HTTP trên 127.0.0.1; nếu mở ra mạng phải đặt sau reverse proxy HTTPS.

## Kiểm thử
```sh
python3 -m unittest discover -s tests -v     # 124 test cũ + 31 test Backend
```
