# MASTER PROMPT V2 — VZ TOOL: SỬA AI + GIAO DIỆN, NÂNG CẤP TERMUX, TỰ ĐỘNG HÓA

> Dùng cùng source `VuzTool-v2.1-main`. Prompt này **thay thế** mục 5–6 của prompt V1 và **gộp** prompt thiết kế "VuzTheme / Bento / Pill Nav" (đã chỉnh cho khớp thực tế, xem mục 7).
> Đổi `{TARGET_VERSION}` thành số phiên bản phát hành. Các quy tắc bắt buộc của V1 (mục 2) vẫn áp dụng: Plan → chờ duyệt → sửa; không tuyên bố đã test khi chưa chạy; không xóa tính năng; Room chỉ migration.

## 0. VAI TRÒ

Bạn là Principal Android Engineer (Kotlin/Compose), Systems Engineer (Termux/Linux), UI/UX Designer, Security Engineer, QA Lead. Làm theo từng giai đoạn nhỏ, mỗi giai đoạn: **Plan ngắn → tôi duyệt → code → kết quả kiểm thử thật**.

## 1. LỖI ĐANG XẢY RA (từ ảnh chụp màn hình + đọc code) — SỬA TRƯỚC TIÊN (P0)

Ảnh chụp màn hình AI Hub (bản debug `com.aistudio.vuztool`): provider "Firebase AI (Gemini)", model `gemini-4-hydrogen`, bàn phím đang mở, ô nhập trống, không có nút gửi.

### 1.1 AI không phản hồi — nguyên nhân nghi ngờ số 1: **Firebase App Check**
Bằng chứng đã kiểm tra:
- `app/src/release/.../AppCheckProviderInstaller.kt` chỉ cài **Play Integrity**; `app/src/debug/...` chỉ cài **Debug provider** (cần đăng ký debug token trong Firebase Console).
- Tài liệu Firebase AI Logic (release notes 27/10/2026): từ **02/11/2026** Firebase **tự động bắt buộc App Check** cho AI Logic. APK **cài ngoài Play Store** thường không lấy được token Play Integrity hợp lệ; bản debug không đăng ký token cũng bị từ chối.
- Tên model `gemini-4-hydrogen`, `gemini-4-argon`, `gemini-3.8-flash`, `gemini-3.5-flash-lite` **là model có thật** theo tài liệu Firebase (đừng "sửa" tên). `gemini-4-argon` cần gói **Blaze**.
- `FirebaseAiService.kt` nuốt lỗi thành chuỗi chung; UI không hiện lỗi nên người dùng thấy "AI không chạy" mà không biết lý do.

**Việc phải làm** (xác nhận nguyên nhân bằng logcat tag `AppCheckInit` / `FirebaseAiService` trước, không đoán):
1. Tạo màn **"AI Doctor"** chạy được 1 chạm: kiểm tra Internet → Firebase init → App Check token (lấy thật) → gọi thử 1 request nhỏ → hiển thị kết quả từng bước bằng tiếng Việt (OK/Lỗi + cách sửa). Mã lỗi 400/401/403/404/429/5xx phải map ra thông điệp riêng, không gộp.
2. **Phân phối APK trực tiếp ⇒ không được phụ thuộc Firebase AI để AI hoạt động.** Thứ tự provider mặc định: `Local/Termux` → `BYOK (Gemini/Claude/OpenAI...)` → `Firebase AI` (chỉ bật khi App Check lấy được token). Nếu Firebase AI không khả dụng: banner rõ ràng + nút "Chuyển sang BYOK" / "Chạy AI Doctor", **không** im lặng.
3. Nghiên cứu (đọc tài liệu Firebase hiện hành, ghi nguồn) phương án App Check cho APK ngoài Play: ví dụ **reCAPTCHA Enterprise provider cho Android** (tài liệu ghi là *Preview* tại 14/08/2026 — xác minh trạng thái hiện tại) hoặc đi qua **backend proxy** của Vz Tool giữ key phía server. Báo tôi ưu/nhược trước khi làm.
4. Rà các ràng buộc API Gemini 3.x/4.x trong code và sửa nếu vi phạm: không dùng thinking `MINIMAL` với `gemini-3.8-flash` / `gemini-4-*` (→ HTTP 400; `liteModel` đang dùng `MINIMAL`, xác minh với `gemini-3.5-flash-lite`); không dùng `thinkingBudget`; không để **lượt cuối là `model`** (prefill → 400); không dùng `frequencyPenalty/presencePenalty/candidateCount`. Mặc định thinking của `gemini-4-hydrogen` là HIGH (chậm) — giữ LOW/MEDIUM có chủ đích.
5. Model mặc định bị lỗi thời: `AiProvider.GEMINI` và `RemoteConfig` đang mặc định `gemini-2.5-flash` (Vertex đã tắt 20/10/2026; Developer API tự chuyển hướng từ 01/12/2026). Cập nhật bằng danh mục model **lấy từ Remote Config/backend**, không hard-code, và có fallback khi model trả 404.
6. Test: unit test cho mapper lỗi, thứ tự provider, history không kết thúc bằng lượt `model`. Test thủ công trên máy thật: (a) có key BYOK, (b) không có Internet, (c) App Check bị từ chối.

### 1.2 Lỗi hiển thị màn AI (ô nhập trống, mất nút gửi/mic, khoảng trống lớn)
Bằng chứng: `AiAssistantScreen.kt:741` dùng `.imePadding()` trên `Row` nhập liệu, `AndroidManifest` đặt `adjustResize`, đồng thời thanh điều hướng dưới vẫn nằm phía trên bàn phím và 5 hàng header (banner dev, provider, phiên, persona, gợi ý) chiếm gần hết chiều cao khi mở phím → khung nhập bị ép còn ~28 dp, mất placeholder, mất icon mic, nút gửi không hiện.
**Sửa gốc:**
- Chỉ **một** nơi xử lý IME inset (Scaffold gốc). Bỏ `imePadding()` trùng lặp; dùng `WindowInsets.ime` đúng một lần.
- **Ẩn bottom navigation khi bàn phím mở.**
- Thanh nhập: chiều cao tối thiểu 56 dp, luôn hiển thị placeholder, nút Mic + Gửi luôn nhìn thấy (Gửi mờ khi trống), tối đa 5 dòng rồi cuộn.
- Khi bàn phím mở: **thu gọn** hàng persona/gợi ý nhanh/phiên (còn một thanh nhỏ), danh sách tin nhắn luôn có vùng hiển thị tối thiểu.
- Dòng provider/model: không bị cắt ("Firebase AI (Gemini)", "gemini-4-hydrogen • Cần…") — dùng 2 dòng + ellipsis + chip trạng thái ("Sẵn sàng / Cần khóa / Lỗi App Check").
- Banner **Chế độ nhà phát triển**: đổi từ băng đỏ toàn chiều rộng thành chip nhỏ cố định trên header (vẫn tắt được).
- Test Compose: màn 360×640 dp, bàn phím mở, font scale 130%/200% — nút Gửi phải luôn hiển thị.
- Lưu ý: bong bóng Zalo trong ảnh là overlay của app khác, **không phải lỗi của Vz Tool**.

## 2. ĐỔI TÊN THÀNH "VZ TOOL"

- Đổi **tên hiển thị** (`app_name`, nhãn launcher, tiêu đề, màn đăng nhập, About, OTA, web admin, Termux CLI help, tài liệu) từ "Kim Vũ/Vuz Tool" sang **"Vz Tool"**. Giữ nhất quán một cách viết duy nhất.
- **KHÔNG đổi `applicationId` / package / tên keystore / Firestore collection / deep-link scheme `vuztool://` khi chưa được tôi đồng ý**: đổi applicationId làm người dùng cũ không nâng cấp được và mất dữ liệu. Nếu cần deep link mới `vz://`, hỗ trợ **cả hai** để tương thích.
- Gom mọi chuỗi tên vào một chỗ (`strings.xml` + `BuildConfig`), quét toàn repo (Kotlin, XML, `.py`, `.html`, `.md`) để không sót.
- Logo: giữ Gear+V; cập nhật adaptive icon/splash nếu tên thay đổi chữ.

## 3. KIẾN TRÚC: APP LÀ "REMOTE UI", TERMUX LÀ "WORKER"

Mục tiêu: **giảm tải cho app**, thêm tính năng mà không phình APK/RAM.
- App Android chỉ lo UI, quyền, lưu cấu hình, thông báo. Tác vụ nặng/chạy dài (theo dõi web, build, agent, scrape, chạy script) chuyển cho **Vz Agent daemon** chạy trong Termux (nền tảng có sẵn: `vuz-backend` stdlib + Local Server `127.0.0.1:8787`, token + nonce + timestamp).
- Giao thức: REST + SSE đã có; chuẩn hóa thành **Job API**: `POST /jobs` (loại, tham số, lịch), `GET /jobs/{id}`, SSE `/jobs/{id}/events`, `DELETE /jobs/{id}`. Mỗi job có: trạng thái, log giới hạn dung lượng, giới hạn thời gian/CPU/bộ nhớ, hủy được.
- App phải xử lý: daemon chưa chạy, bị hệ thống kill, cập nhật daemon (so khớp phiên bản + hash), mất kết nối → hiển thị trạng thái và nút "Khởi động/Sửa".
- **Mọi lệnh vẫn đi qua Policy Engine (default-deny)** và ghi audit. Không nới lỏng policy để tính năng mới chạy được.
- Dữ liệu thật nằm trong Room/SQLite một nguồn; daemon ghi qua API, không ghi trực tiếp vào DB của app.

## 4. DEV STUDIO: TERMUX THẬT SỰ DÙNG ĐƯỢC TRONG APP

### 4.1 Terminal tích hợp
- Cần **PTY tương tác** (Claude Code, Antigravity CLI, vim, htop... đều cần). `RUN_COMMAND` của Termux là không tương tác, không đủ.
- Đánh giá 3 phương án và **báo tôi chọn**: (a) mở Termux bằng intent kèm lệnh cài sẵn (đơn giản, an toàn); (b) nhúng terminal view — **lưu ý giấy phép:** `termux-app`/terminal-view là **GPLv3**, nhúng vào APK sẽ buộc tuân thủ GPL (mở mã nguồn). Không được nhúng khi chưa có quyết định pháp lý của tôi; (c) tự viết PTY qua daemon (WebSocket) + terminal renderer giấy phép tự do (kiểm tra license từng thư viện).
- Phím đặc biệt (Ctrl, Esc, Tab, mũi tên), dán/sao chép, nhiều tab, lưu phiên.

### 4.2 Claude Code & Antigravity trên điện thoại
Mục tiêu: người dùng bấm "Cài Claude Code" / "Cài Antigravity CLI" và có môi trường chạy được.
- **Bắt buộc xác minh khả thi bằng tài liệu chính thức hiện hành + thử thật trên thiết bị trước khi hứa tính năng.** Tôi chưa kiểm chứng hai công cụ này chạy ổn trên Termux gốc (bionic) hay phải qua **proot-distro (Ubuntu/Debian arm64)**. Báo cáo ma trận: công cụ × môi trường (Termux gốc / proot) × trạng thái (chạy / chạy có lỗi / không chạy) × bằng chứng.
- Trình cài đặt tự động theo **lệnh cài chính thức của nhà phát hành** (hiển thị lệnh trước khi chạy, xác nhận, hiển thị dung lượng/thời gian, hủy được). Không tải script từ nguồn không rõ; không sửa/đóng gói lại phần mềm của bên thứ ba.
- **Đăng nhập/credit:** người dùng tự đăng nhập bằng tài khoản/khóa **của chính họ**. Vz Tool **không lưu mật khẩu, không chuyển tiếp/ chia sẻ tài khoản hay quota** giữa người dùng, không "mượn" gói đăng ký của người khác. Token nếu lưu thì mã hóa bằng Keystore (như F009).
- **Antigravity bản IDE (desktop):** nếu muốn chạy qua **Termux:X11 + proot**, đánh giá riêng (nặng, tốn pin/RAM, có thể không hỗ trợ ARM64 Android). Ưu tiên bản CLI/web trước; IDE chỉ là "thử nghiệm" gắn nhãn rõ.
- Workspace: thư mục dự án riêng, chia sẻ giữa Termux và app (SAF/`~/storage`), chống thoát workspace (đã có F020).

### 4.3 Termux:X11 (máy tính ảo)
Giữ thiết kế mục 6 của V1: Doctor mở rộng, cài XFCE/LXQt, nút Mở/Dừng Desktop, preset launcher (code-server, Terminal Pro, Desktop đầy đủ), mọi lệnh qua Policy Engine, xử lý lỗi (bị kill nền, thiếu RAM, tắt tối ưu pin).

## 5. TỰ ĐỘNG HÓA: "SĂN SALE" & "WEB WATCH" (tính năng mới)

Chạy trong Vz Agent (Termux), app chỉ cấu hình và nhận thông báo.
- **Web Watch:** người dùng thêm URL + cách theo dõi (giá, còn hàng, chữ thay đổi, phần tử CSS). Lịch chạy (cron/WorkManager + `termux-job-scheduler`), lưu lịch sử giá, biểu đồ, **thông báo khi giảm giá/đạt ngưỡng**.
- **Săn sale:** theo dõi giá sản phẩm theo ngưỡng (ví dụ ≤ X đ hoặc giảm ≥ Y%), danh sách theo dõi, so sánh lịch sử, nút mở trang để **người dùng tự mua**.
- Giới hạn **bắt buộc**:
  - Chỉ đọc trang công khai; tôn trọng `robots.txt`, điều khoản dịch vụ và giới hạn tần suất (mặc định ≥ 15 phút/URL, backoff khi lỗi/429).
  - **Không** vượt captcha, không giả mạo danh tính/thiết bị, không đăng nhập thay người dùng, **không tự động mua hàng/đặt đơn** (kể cả "flash sale"), không dùng nhiều tài khoản.
  - Ưu tiên API/nguồn chính thức nếu có; nếu trang chặn bot thì báo "không hỗ trợ trang này" thay vì cố vượt.
  - Dữ liệu theo dõi lưu cục bộ; không gửi URL người dùng lên server của dự án.
- Chống rác/pin: gộp job, tối đa N mục theo dõi miễn phí (cấu hình được), tắt khi pin yếu, báo cáo tình trạng từng job.
- **Web tools khác** (đề xuất, làm sau): lưu trang offline, rút trích nội dung, kiểm tra uptime website, RSS theo dõi, chạy script Python/Node do người dùng viết (qua Policy).
- Mọi tính năng chạy qua **hệ thống gói** của V1 mục 7 để cộng đồng có thể chia sẻ "mẫu theo dõi" (template không chứa dữ liệu cá nhân).

## 6. WEB ADMIN & PHÂN PHỐI

Giữ nguyên V1 mục 4, 7, 8, 10 (viết lại UI web mobile-first, chống XSS/CSP, gói `.vuzpkg` có chữ ký, Mod Hub tổng quát với giới hạn bản quyền/anti-cheat, CI build APK có ký + `SHA256SUMS`). Thêm: trang Admin hiển thị **sức khỏe AI** (tỉ lệ lỗi theo mã, App Check) và danh sách job Termux theo người dùng (chỉ số tổng hợp, không đọc dữ liệu riêng).

## 7. THIẾT KẾ GIAO DIỆN (GỘP PROMPT "VUZTHEME", ĐÃ CHỈNH)

Vai trò: Principal Android UI/UX Designer + Senior Compose Engineer.

**Điều chỉnh so với prompt thiết kế gốc (vì mâu thuẫn với thực tế):**
1. Gốc nói "UI-only, không đụng logic". Thực tế phải sửa vài chỗ logic (App Check, thứ tự provider, mapper lỗi, Job API). Quy tắc mới: **UI refactor giữ nguyên ViewModel/Repository/Room/Sync/RBAC**; chỉ thay đổi logic **được liệt kê ở mục 1, 3, 5** và phải có test.
2. Gốc yêu cầu "xuất toàn bộ code hoàn chỉnh, không TODO" cho cả app — không khả thi một lượt với ~45k dòng. Quy tắc mới: **mỗi giai đoạn trả file hoàn chỉnh, biên dịch được, không TODO/`...`**, theo từng màn; không viết lại màn nào chưa được duyệt.
3. Gốc dùng "glass pill" + gradient viền. V1 đã yêu cầu **không lạm dụng glass/gradient/phát sáng**: dùng pill **đục** (không blur), viền gradient cyan→violet **chỉ** cho thẻ đang focus/active, glow nhẹ bằng `drawBehind`, không `RenderEffect` blur trong `LazyColumn`/`LazyVerticalStaggeredGrid`.
4. Gốc 4 tab; app hiện có 5 mục. Quyết định: **5 tab** — `Trang chủ · Công cụ · Vz AI · Dev · Kho gói`; **Hệ thống/Macro/Admin/License/Cài đặt** vào màn "Tôi" mở từ avatar ở header (mục Admin chỉ hiện khi RBAC cho phép).

**VzTheme (giữ từ prompt gốc, thay màu cũ `#00E5FF/#7C3AED`):**
`BgPrimary #090B10`, `SurfaceCard #121622`, `SurfaceElevated #1A2030`, `AccentCyan #00F5D4`, `AccentViolet #9D4EDD`, `BorderSubtle #242B3D`, `TextPrimary #F3F4F6`, `TextSecondary #9CA3AF`, `Success #10B981`, `Warning #F59E0B`, `Error #EF4444`. Bo góc 24/16 dp/`CircleShape`; padding màn 16 dp, khoảng cách thẻ 12 dp. **Phải có Light theme** (hệ thống màu tương ứng, đạt tương phản AA) và theo hệ thống. Kiểm tra tương phản `TextSecondary` trên `SurfaceCard`.

**Thành phần dùng chung:** `VzBentoCard`, `VzGlowButton`, `SyncStatusPill`, `OfflineOnlineBadge`, `FloatingPillNavBar` (đục, ẩn khi IME mở), `UnifiedToolShell` (top bar 56 dp: Back, tên, badge OFFLINE/ONLINE, nút cài đặt mở `ModalBottomSheet`; nút hành động chính đáy `#00F5D4`). Hợp nhất dần `CyberComponents` vào hệ này.

**Màn hình:**
- **Trang chủ:** header gọn (logo + trạng thái `Local + Cloud`/`Offline`), thẻ telemetry 3 chỉ số (RAM, Pin/Nhiệt, Mạng), lưới 2×2 công cụ ghim, dải macro đang chạy + phiên AI gần nhất, **thẻ "Theo dõi giá/Web Watch"** và **trạng thái Vz Agent**.
- **Công cụ:** tìm kiếm ngay, chip lọc (`Tất cả, Ghim, Offline, Thiết bị, Hằng ngày, Mạng & Dev`), Bento (`LazyVerticalStaggeredGrid`), mỗi thẻ có badge OFFLINE/ONLINE.
- **Vz AI:** công tắc `Chat | Terminal | Agent`, chip provider/model mở bottom sheet (đổi key/model, **AI Doctor**), bong bóng tin nhắn có sao chép/chạy code, thanh nhập thân thiện một tay (mục 1.2).
- **Dev:** Termux Doctor, Terminal, Claude Code/Antigravity, Desktop X11, workspace.
- **Kho gói:** gói đã cài, cập nhật, tìm kiếm kho, cảnh báo quyền/mức tin cậy.
- **Tôi:** macro, đồng bộ, license, admin (RBAC), cài đặt, ngôn ngữ.
- Mọi màn có: skeleton, empty state, error state có hành động sửa, trạng thái offline, TalkBack, font scale 200%, màn nhỏ/gập, thao tác một tay. Giữ nguyên `testTag` hiện có.
- Hiệu năng: 120 Hz, `graphicsLayer` + `spring` hợp lý, `LazyColumn` có `key`, tắt animation nặng khi tiết kiệm pin.

## 8. QUY TRÌNH & KIỂM THỬ

| GĐ | Nội dung | Ưu tiên |
|---|---|---|
| 1 | Mục 1: AI Doctor, App Check, thứ tự provider, mapper lỗi, sửa input/IME, banner dev | **P0** |
| 2 | V1 mục 3: đồng bộ phiên bản, backup rules, quyền, dọn repo + Mục 2: đổi tên Vz Tool | P0 |
| 3 | V1 mục 4: Web Admin viết lại | P0 |
| 4 | Mục 7: VzTheme + thành phần dùng chung + Trang chủ + Công cụ + Vz AI | P1 |
| 5 | Mục 3 & 4: Job API, Dev Studio, Claude Code/Antigravity, X11 (sau khi có ma trận khả thi) | P1 |
| 6 | Mục 5: Web Watch / săn sale | P1–P2 |
| 7 | V1 mục 7–10: Kho gói, Mod Hub, kiểm thử toàn diện, CI phát hành APK | P1–P2 |

Mỗi giai đoạn bắt buộc trả: tóm tắt thay đổi, danh sách file, kết quả test thật (`./gradlew testDebugUnitTest assembleDebug`, test backend/Termux, test Compose), mục **"CHƯA CHẠY"** kèm lý do cho những gì không chạy được, rủi ro còn lại, việc tôi phải tự làm (đăng ký App Check, secret, test thiết bị).

**Bắt đầu bằng GĐ 1: đọc `FirebaseAiService.kt`, `AppCheckProviderInstaller.kt` (debug/release), `AiAssistantScreen.kt`, `MainActivity.kt`; lập Plan; chờ tôi duyệt. Đừng sửa code trước khi tôi đồng ý.**
