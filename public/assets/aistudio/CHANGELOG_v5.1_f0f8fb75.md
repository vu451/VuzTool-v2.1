# CHANGELOG — VUZ v5.1 (bản vá sau khi test thật trên code Antigravity tạo ra)

Bản v5.0 do Antigravity tạo ra từ `Master_Prompt_VUZ_v5.0` **có nền tảng tốt** (đã xác minh
thật qua npm registry, chẩn đoán 3 loại lỗi rõ ràng, Web Dashboard bảo mật đúng cách — không có
endpoint thực thi lệnh tuỳ ý, chặn Host header, CSRF token, chỉ bind 127.0.0.1). Sau khi tải
repo thật về và chạy thử (`python3 -m py_compile`, dựng Web Dashboard thật, đo số lần gọi thật
tới các hàm chậm), đã tìm ra 2 lỗi cụ thể gây đúng 2 vấn đề bạn báo:

## 1. Lỗi gây "giật/lag" giao diện (đã xác định rõ nguyên nhân, không phải phỏng đoán)

**Nguyên nhân:** `dashboard.py` gọi `RouterSupervisor.probe()` (1 request HTTP tới 9Router),
`system.ram_info()`, và đặc biệt `system.battery_info()` (chạy `termux-battery-status` — lệnh
này trên Android thật có thể mất vài trăm ms đến vài giây vì phải đợi Android trả dữ liệu pin)
— **trên MỖI LẦN nhấn phím** (mỗi lần render lại màn hình), kể cả chỉ để di chuyển lên/xuống.
Bấm phím mũi tên vài lần liên tiếp = chạy lại `termux-battery-status` + gọi mạng tới 9Router
từng đó lần → đúng là cảm giác giật, trễ.

**Đã vá:** thêm lớp cache có hạn (`Dashboard._cached()`), các phép đo này giờ chỉ thực sự chạy
lại tối đa mỗi 2.5 giây (riêng pin: 10 giây, vì pin đổi chậm), còn lại dùng giá trị vừa đo. Đã
**chứng minh bằng đo số lần gọi thật** (không phải ước lượng): giả lập 8 lần render liên tiếp —
trước khi vá sẽ là 16 lần gọi thật, sau khi vá chỉ còn 2 lần. Nhấn phím `r` hoặc thực hiện một
hành động nào đó (bật/tắt dịch vụ...) sẽ làm mới cache ngay lập tức, không bị "đứng hình" dữ liệu cũ.

## 2. Lỗi "không cài được OpenCode"

**Nguyên nhân:** `install_vuz_v5.sh` có đoạn tự động chuyển sang cài qua Debian proot nếu
**Claude Code** cài lỗi trên Android (đúng, vì gói native không có bản `android-arm64`) —
nhưng **không có đoạn tương tự cho OpenCode**. OpenCode cũng bị lỗi y hệt (xác nhận trong
`CHANGELOG.md` gốc: gói `opencode-ai` khai `"os": ["darwin","linux","win32"]`, không có
`android`), nhưng installer chỉ `npm install -g opencode-ai` một lần rồi bỏ qua — không ai báo
cho bạn biết cần chạy `vx fix-opencode` thủ công.

**Đã vá:** thêm đúng một khối lệnh tương tự Claude Code cho OpenCode trong
`install_vuz_v5.sh` — cài đặt giờ tự kiểm tra, tự chuyển sang Debian proot, không cần bạn tự
gõ lệnh fix thủ công nữa.

## 3. Thêm vài lối tắt (phần bạn báo "ít lựa chọn")

- Tab AI Agents (TUI): thêm 2 mục bấm thẳng "Cài Claude Code qua Debian proot" / "Cài OpenCode
  qua Debian proot" — không cần nhớ lệnh `--proot`.
- Tab Dashboard (TUI): thêm "Mở OpenCode tại thư mục hiện tại" và "Mở Web Dashboard (trình duyệt)".

## 4. Không đổi

Không động vào phần logic cốt lõi (`ai_manager.diagnose_ai_stack`, `install_via_debian_proot`,
`web_dashboard.py` bảo mật) vì đã kiểm tra kỹ và thấy đúng/an toàn. Chỉ vá đúng 2 lỗi cụ thể +
thêm vài lối tắt, để tránh rủi ro làm hỏng phần đang chạy tốt.

Phiên bản: `core.VERSION = "5.1.0"`.
