# VUZ TOOL v2 — PROMPT LÀM LẠI TỪ ĐẦU (giao diện + kiến trúc)  — thay thế file 2_VUZ_APP_MASTER_PROMPT.md

## 0. VAI TRÒ & MỆNH LỆNH
Bạn là Principal Android Engineer + Product Designer. Người dùng (tôi) thấy app **Vuz Tool v1.1.1 càng ngày càng khó dùng**. Nhiệm vụ: **thiết kế lại sản phẩm và viết lại phần giao diện + khung ứng dụng (shell, điều hướng, trạng thái) từ đầu**, nhưng **giữ lại các engine đã kiểm chứng** (xem mục 5). Mục tiêu: người mới mở app, trong 10 giây hiểu mình làm được gì, trong 3 chạm làm xong việc chính.
Tiếng Việt là ngôn ngữ chính, kèm tiếng Anh. Không `git push`.

## 1. HIỆN TRẠNG ĐO ĐƯỢC TỪ APK v1.1.1 (versionCode 52, minSdk 26, targetSdk 36)
- APK universal 13 MB; 2 file dex ~19 MB (phần lớn là thư viện: Compose, Firebase, Play Services, Credentials, Room, Glance, CameraX, OkHttp, Shizuku).
- **Chỉ 1 Activity** (`com.example.MainActivity`) cho toàn bộ app; 10 widget/receiver, 12 service (DNS VPN, Floating HUD, WorkManager, ...).
- Mã app dưới `com.example`: ~860 lớp — `data` 396, `tools` 288, `core` 117, `widget` 39, `security` 18. Lớp lớn nhất: `SystemSettingsState` (~96 phương thức), `PrivilegeAndTermuxBridge` (~85), `AiDao_Impl`, `UltraLoadConfig`, `VuzServerClient`.
- **~2.600 chuỗi tiếng Việt nằm cứng trong code** (không qua `strings.xml`) → khó sửa chữ, khó đa ngôn ngữ, giao diện rời rạc.
- `applicationId` hiện là **`com.aistudio.vuztool.kxmpzq`** với namespace `com.example` (tên tạm sinh tự động). Phải chốt trước khi phát hành vì đổi sau sẽ thành app khác.
- Quyền nhạy cảm đang khai báo: `SYSTEM_ALERT_WINDOW`, `REQUEST_INSTALL_PACKAGES`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE_SPECIAL_USE`, `CAMERA`, `USE_BIOMETRIC`, `com.termux.permission.RUN_COMMAND`, Shizuku API, cộng VPN service. Rất nhiều quyền cho một app công cụ → khó tin cậy, khó qua Google Play.
- Đang đóng gói kèm Python (`vuzbot.py`, `py_tools/*`, `lt_ultra.py`) để đẩy sang Termux.
- Có luồng "Nâng cấp Pro", đăng nhập Firebase/Google, DAO thanh toán, OTA, plugin có chữ ký, AI router nhiều nhà cung cấp, widget Glance, HUD nổi.

## 2. CHẨN ĐOÁN "KHÓ DÙNG" (giả thuyết — phải xác minh ở bước audit)
1. Quá nhiều tính năng ngang hàng, không có thứ bậc: người dùng không biết bắt đầu từ đâu.
2. Một `MainActivity` + trạng thái tập trung quá lớn → điều hướng rối, khó nhớ vị trí, khó back.
3. Chữ cứng, thuật ngữ kỹ thuật (SHA-256, Allowlist, Keystore, 9Router, Shizuku…) lộ ra mặt tiền.
4. Tính năng nâng cao/rủi ro (Shizuku, Termux, HUD nổi, VPN) trộn lẫn với việc hằng ngày.
5. Bước cấu hình (token, port, secret, URL) bắt người dùng tự làm tay.
Hãy chứng minh/bác bỏ từng điểm bằng dữ liệu từ repo (đếm màn hình, độ sâu điều hướng, số chạm cho các việc chính) rồi báo cáo ≤ 20 dòng.

## 3. NGUYÊN TẮC SẢN PHẨM (bắt buộc)
- **5 việc chính** (việc người dùng làm hằng tuần) lên mặt tiền; mọi thứ còn lại vào "Công cụ" hoặc "Nâng cao". Bạn đề xuất 5 việc đó từ dữ liệu, tôi duyệt.
- **Tìm kiếm trước**: một thanh tìm/Command Palette tìm được mọi công cụ, cài đặt, hành động.
- **Mỗi màn hình một hành động chính**, nút to, nhãn là động từ ("Kiểm tra mạng", không phải "NetDiag Executor").
- **Mở dần chi tiết**: kết quả hiện câu trả lời trước ("Mạng ổn, ping 32 ms"), chi tiết kỹ thuật bấm mới ra.
- **Mặc định an toàn, hỏi khi cần**: không xin quyền lúc mở app; xin đúng lúc dùng tính năng, kèm giải thích 1 câu và nút Bỏ qua.
- **Không bắt gõ cấu hình tay** nếu app tự làm được (tự sinh secret, ghép đôi bằng mã, quét QR).
- Mọi màn hình có trạng thái rỗng, đang tải, lỗi (có nút thử lại), và thông báo lỗi bằng tiếng người, không mã lỗi trần.
- Chữ nội dung ≥ 16sp, vùng chạm ≥ 48dp, tương phản WCAG AA, hỗ trợ TalkBack, cỡ chữ hệ thống, một tay (nút chính ở nửa dưới).

## 4. THIẾT KẾ THÔNG TIN & GIAO DIỆN ĐỀ XUẤT (được phép phản biện)
**Thanh dưới 5 tab:** Trang chủ · Công cụ · AI · Bot & Kết nối · Tôi.
- **Trang chủ:** trạng thái 1 dòng (mạng/pin/bot), 4–6 thẻ hành động nhanh tùy biến, "việc hôm nay" (todo, nhắc, Pomodoro), gợi ý ngữ cảnh.
- **Công cụ:** tìm kiếm, danh mục rõ (Mạng · Hệ thống · Bảo mật · File · Dev · Đời sống), Yêu thích, Gần đây. Dữ liệu điều khiển (registry) — thêm công cụ không đụng điều hướng.
- **AI:** chat gọn, chế độ Agent luôn xin xác nhận từng bước, hiện hạn mức còn lại.
- **Bot & Kết nối:** một màn hình duy nhất gộp Bot Cloud (ghép đôi bằng mã) và Bot Termux local; mỗi bên 1 dòng trạng thái + 3 nút (Bật/Tắt, Kiểm tra, Gửi tin thử); phần cấu hình chi tiết thu gọn.
- **Tôi:** hồ sơ, sao lưu/khôi phục, bảo mật (khóa sinh trắc), giao diện, ngôn ngữ, **Nâng cao** (Shizuku, Termux Hub, plugin, HUD, VPN) có cảnh báo rủi ro rõ.
**Design system mới:** token màu/chữ/khoảng cách/bo góc/đổ bóng, Material 3, 3 chế độ sáng/tối/AMOLED, phong cách tech Cyan + Purple Neon nhưng **tiết chế** (neon làm điểm nhấn, không làm nền chữ), bộ biểu tượng thống nhất, chuyển động ngắn (≤ 250 ms) và tắt được. Mọi thành phần dùng chung nằm ở `core:ui` có Preview.

## 5. KIẾN TRÚC MỚI & CHIẾN LƯỢC "ĐẬP ĐI LÀM LẠI" AN TOÀN
- Nhánh `v2-rebuild`. **Viết lại hoàn toàn**: UI, shell, điều hướng (Navigation Compose type-safe, nhiều màn hình thay vì nhét một Activity), ViewModel (tách nhỏ theo tính năng, UDF/StateFlow), thiết kế dữ liệu hiển thị.
- **Giữ và bọc qua interface** các engine đã kiểm chứng, chỉ sửa khi có lỗi: `CryptoVault`/Keystore, `Ed25519Verifier`, `PluginSandboxEnforcer`, lược đồ Room + migration (không mất dữ liệu người dùng), `AiComboRouter` và client AI, `NetworkToolsExecutor`, OTA có chữ ký. Mỗi engine có test; test cũ phải còn xanh.
- Đa module: `app`, `core:ui`, `core:data`, `core:security`, `core:network`, `feature:home|tools|ai|bot|settings`, `engine:*`. Hilt/Koin cho DI. DataStore cho cấu hình. WorkManager cho nền.
- **Mọi chuỗi giao diện vào `strings.xml`** (vi + en); lint chặn chuỗi cứng. Không để chữ cứng trong Composable.
- **Registry công cụ dạng dữ liệu**: mỗi tool có id, tên, mô tả, danh mục, quyền cần, mức rủi ro, điểm vào. Bảng "parity" liệt kê MỌI tính năng cũ → trạng thái (giữ/gộp/ẩn vào Nâng cao/bỏ), tôi duyệt trước khi xóa.
- Xóa mã chết, gộp trùng lặp, chia nhỏ lớp lớn (`SystemSettingsState`, `PrivilegeAndTermuxBridge`). Mục tiêu giảm rõ rệt số lớp và thời gian build.
- **Hai flavor**: `play` (tối giản quyền, đúng chính sách Google Play) và `full` (cài trực tiếp, đủ tính năng nâng cao). Quyền nhạy cảm chỉ có ở `full` hoặc phải qua màn hình giải thích opt-in.
- Chốt `applicationId`/namespace **trước khi code lớn** (hỏi tôi). Có công cụ xuất/nhập dữ liệu để người dùng v1.1.1 chuyển sang bản mới không mất dữ liệu.

## 6. TÍCH HỢP BOT (giữ nguyên hợp đồng, chỉ đổi giao diện)
- Bot Termux local (cổng 8765, header `X-Local-Secret`) và Bot Cloud (Cloudflare Worker, ghép đôi bằng mã 8 số, token Bearer): dùng đúng hợp đồng đã chốt trong `3_APP_TICH_HOP_VZBOT_PROMPT.md` và `4_APP_CLOUD_PAIRING_PROMPT.md`. Không đổi API phía bot; cần gì ghi vào `CONTRACT_REQUESTS.md`.
- Bí mật (token, secret) lưu bằng Keystore, loại khỏi backup và log.

## 7. RÀNG BUỘC ĐẠO ĐỨC & PHÁP LÝ (không thương lượng)
- Không tính năng tấn công/spam/DDoS/theo dõi lén. Công cụ load test chỉ cho mục tiêu **người dùng sở hữu hoặc được phép**: bắt buộc xác nhận quyền sở hữu, giới hạn tốc độ, cảnh báo; không giả danh trình duyệt để né bot-detection ở mặc định.
- VPN/DNS, overlay, cài APK, Shizuku, Termux: opt-in, giải thích rủi ro, có nút tắt/gỡ nhanh.
- Mơ hồ chính sách Google Play hay pháp lý → hỏi tôi.

## 7b. QUY TRÌNH — HỎI TRƯỚC KHI ĐẬP
1. **Audit** (mục 2) + đếm màn hình/độ sâu điều hướng/số chạm các việc chính. Báo cáo ≤ 20 dòng.
2. **Đề xuất 3 hướng giao diện** (khác nhau thật sự về bố cục/độ dày thông tin) dưới dạng mockup xem được ngay (Compose Preview hoặc HTML) + bảng parity tính năng.
3. **Hỏi tôi tối đa 8 câu trắc nghiệm**: 5 việc chính, tên + applicationId, phát hành Play hay APK, giữ/bỏ Pro-đăng nhập-thanh toán, mức neon, ngôn ngữ, những tính năng được phép bỏ.
4. Chờ tôi duyệt rồi mới code. Làm theo giai đoạn: (A) design system + shell + điều hướng; (B) Trang chủ + Công cụ + tìm kiếm; (C) Bot & Kết nối; (D) AI; (E) Tôi/Nâng cao/sao lưu/migration; (F) dọn dẹp, hiệu năng, phát hành. Xong mỗi giai đoạn: báo cáo + hỏi "tiếp tục không?".

## 8. TIÊU CHÍ NGHIỆM THU (đo được)
- 5 việc chính hoàn thành ≤ 3 chạm từ Trang chủ; người mới tìm được công cụ bất kỳ ≤ 10 giây bằng tìm kiếm.
- 0 chuỗi UI cứng (lint), có bản vi + en; TalkBack đọc được mọi màn hình chính; kiểm tra cỡ chữ lớn không vỡ bố cục.
- Cold start trên máy tầm trung < 1,5 s (có Baseline Profile); không ANR; APK `play` không to hơn v1.1.1 đáng kể (báo cáo kích thước từng module).
- Test cũ xanh + test mới cho điều hướng, ViewModel, migration Room, ghép đôi bot; `./gradlew test lint assembleDebug assemblePlayRelease` xanh.
- Dữ liệu người dùng v1.1.1 nhập được sang v2 (có test migration).

## 9. ĐẦU RA MỖI GIAI ĐOẠN
Danh sách file tạo/sửa/xóa · lệnh build/test · kết quả test thật (không bịa) · ảnh chụp/mô tả màn hình · bảng parity cập nhật · việc còn lại + rủi ro · câu hỏi tiếp theo.
**BẮT ĐẦU:** chỉ làm bước 1 → 3 của mục 7b rồi DỪNG chờ tôi trả lời. Không viết code trước khi tôi duyệt.
