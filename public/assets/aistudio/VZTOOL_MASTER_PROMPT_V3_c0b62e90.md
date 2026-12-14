# MASTER PROMPT V3 — VZ TOOL (BẢN HOÀN CHỈNH, TỰ ĐỦ)

> **Cách dùng:** dán toàn bộ file này vào AI coding agent cùng source `VuzTool-v2.1-main`. File này **tự đủ**: đã gộp V1 (Phần D) và V2 (Phần C) và thêm Phần A–B mới (xử lý lỗi SHA-256/chữ ký và thiết lập dễ hiểu).
> Đổi `{TARGET_VERSION}` thành số phiên bản phát hành (ví dụ 3.0.0).
> Trong Phần C/D, cụm "V1 mục X" nghĩa là **Phần D, mục X**; "V2" nghĩa là **Phần C**. Khi hai phần mâu thuẫn: **Phần A > B > C > D**.

---

# PHẦN A — QUY TẮC CHUNG & CÁCH LÀM VIỆC

**Vai trò:** Principal Android Engineer (Kotlin/Compose), Release/DevOps Engineer, Systems Engineer (Termux/Linux), Security Engineer, UI/UX Designer, QA Lead. Hãy hành xử như CTO tiếp quản sản phẩm: đo trước, phản biện, rồi mới sửa.

**Quy tắc bắt buộc (áp dụng cho mọi giai đoạn):**
1. **Reproduce trước khi sửa.** Mỗi lỗi: ghi cách tái hiện, log/bằng chứng, nguyên nhân gốc, rồi mới sửa. Không "đoán rồi vá".
2. Mỗi giai đoạn: **Plan ngắn (file ảnh hưởng, rủi ro, cách test) → chờ tôi duyệt → code → kết quả kiểm thử thật.**
3. Không xóa tính năng đang chạy; không làm mất dữ liệu; Room chỉ dùng Migration (cấm `fallbackToDestructiveMigration`).
4. Không tuyên bố "đã build/đã test thành công" nếu chưa chạy. Mục không chạy được ghi **"CHƯA CHẠY"** + lý do + cách tôi tự chạy.
5. Không commit bí mật (keystore, `google-services.json` thật, token). Thấy thì báo, không in đầy đủ.
6. Mọi thao tác chạy lệnh / cài APK / cài gói / overlay phải có xác nhận và ghi audit. Dữ liệu từ web/file/log/gói là **không đáng tin**.
7. Mọi chuỗi UI trong `strings.xml` (vi + en). Không nút giả, không dữ liệu mẫu giả, tính năng chưa xong thì ẩn hoặc ghi "Sắp có".
8. Git: mỗi giai đoạn một nhánh, commit nhỏ, mô tả rõ.
9. **Thông báo lỗi phải nói được 3 điều:** chuyện gì xảy ra · vì sao · bấm gì để sửa (mục B2).

**Bước 0 — Baseline (làm trước mọi thứ):** chạy `./gradlew testDebugUnitTest assembleDebug`, test backend, test Termux, lint; lập bảng baseline (đã biết: backend 18/18 và Termux 6/6 pass; Android **chưa xác minh**). Mọi hồi quy sau đó so với baseline này.

**Mỗi giai đoạn trả về:** tóm tắt thay đổi · danh sách file · bảng test thật (`Test Case | Kết quả | Trạng thái | Ghi chú`) · mục "CHƯA CHẠY" · rủi ro còn lại · việc tôi phải tự làm (secret, keystore, đăng ký App Check, test thiết bị).

---

# PHẦN B — HAI VẤN ĐỀ MỚI, ƯU TIÊN CAO NHẤT (P0)

## B1. LỖI SHA-256 KHÔNG KHỚP & CHỮ KÝ APK — LÀM LẠI TOÀN BỘ CHUỖI PHÁT HÀNH

**Triệu chứng người dùng:** tải/cập nhật báo "SHA-256 không khớp", hoặc cài đè báo xung đột/không cài được.

**Nguyên nhân nghi ngờ (đã đọc code, CHƯA tái hiện — phải xác nhận từng cái):**
1. `.github/workflows/build-apk.yml` chỉ build **release có ký** khi có secret `KEYSTORE_BASE64`; nếu thiếu, chỉ còn bản **debug**, và workflow có nhánh **"Generating temporary debug.keystore"** ⇒ **mỗi lần build có chữ ký khác nhau** ⇒ người dùng không cài đè được ("xung đột chữ ký").
2. Release GitHub đăng **cả APK release lẫn debug** và `SHA256SUMS.txt` liệt kê tất cả; `update.json` lấy một `default_asset`. Người dùng/admin dễ so hash **sai file**.
3. **Hai nguồn sự thật cho hash:** `update.json` do CI sinh, còn backend có bảng `ota_releases.apk_sha256` (nhập qua admin). Hai nơi có thể khác nhau sau khi build lại / thay asset.
4. Tag và tên release **cố định `v1.0.0-<run>` / "Kim Vũ v1.0.0"** trong khi phiên bản khác ⇒ `VersionComparator` và OTA lệch nhau.
5. Nhiều tên secret keystore (`KEYSTORE_BASE64` / `RELEASE_KEYSTORE_BASE64` / `debug.keystore.base64` trong repo) và alias bắt buộc `upload` ⇒ dễ ký nhầm khóa.
6. `OtaDownloadWorker` tải **tiếp (Range)** file `.part`: nếu máy chủ/CDN trả 200 thay vì 206, hoặc file `.part` cũ của phiên bản khác còn sót ⇒ file hỏng ⇒ hash sai. Chưa có "thử lại sạch" tự động.
7. Chuẩn hóa chuỗi hash chưa chặt (chữ hoa/thường, khoảng trắng, tiền tố `sha256:`), URL có redirect CDN.

**Yêu cầu sửa (một pipeline duy nhất, một nguồn sự thật):**
1. **Chỉ phát hành APK release có ký** từ khóa cố định. Nếu không có keystore ⇒ **workflow FAIL rõ ràng**, tuyệt đối **không** tự sinh keystore tạm cho bản phát hành. Bản debug chỉ là artifact riêng, **không** đưa vào Release/OTA. Debug dùng `applicationIdSuffix ".debug"` để không đụng bản release (xác minh hiện trạng).
2. **Một tên secret** (`RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`), xóa các biến cũ, tài liệu hóa. Kiểm tra keystore mở được và alias đúng ngay đầu workflow.
3. Sau khi ký: `apksigner verify --print-certs` ⇒ lấy **SHA-256 chứng chỉ ký** (signer cert) và so với **fingerprint đã ghim** trong repo/secret. Khác ⇒ fail.
4. Sinh **`release-manifest.json` một lần, từ đúng file APK cuối**: `{version, versionCode, channel, file, sizeBytes, sha256, signerCertSha256, minSdk, abis, builtAt, gitSha}`. `SHA256SUMS.txt`, `update.json`, bản ghi OTA của backend **đều sinh/import từ manifest này**, không nhập tay.
5. **Verify sau khi đăng:** workflow tải lại asset vừa publish từ URL công khai, tính lại SHA-256 + kích thước, so với manifest; sai ⇒ fail và không cập nhật kênh OTA.
6. **Phiên bản đúng:** tag `v{versionName}` (+ build metadata nếu cần), tên release "Vz Tool v{versionName}"; `versionCode` tăng đơn điệu, lấy từ một nguồn (`gradle.properties`).
7. **Backend OTA:** nhận bản ghi từ manifest (endpoint admin có chữ ký/token CI), admin chỉ **xem + bật/tắt kênh + thu hồi**; có nút **"Kiểm tra lại"** tải URL và tính lại hash, hiển thị kết quả.
8. **App tải & kiểm tra (`OtaDownloadWorker`/`ApkInstallManager`):**
   - Chuẩn hóa hash (trim, lowercase, bỏ `sha256:`).
   - `.part` đặt tên kèm `versionCode` + hash kỳ vọng; xóa `.part` mồ côi.
   - Resume chỉ khi máy chủ trả 206 hợp lệ (`Content-Range` khớp); nếu không ⇒ tải lại từ đầu.
   - Khi hash sai: **xóa file, tự thử lại sạch 1 lần**, vẫn sai ⇒ báo lỗi riêng.
   - Trước khi cài: kiểm `packageName` trùng, `versionCode` mới hơn (cấm hạ cấp), **signer cert trùng với app đang cài**. Từng trường hợp có thông báo riêng: *file hỏng/sai file* · *khác chữ ký (bản debug hay khóa khác — hướng dẫn gỡ rồi cài lại, cảnh báo mất dữ liệu cục bộ/hướng dẫn sao lưu)* · *hạ cấp* · *thiếu dung lượng* · *HTTP lỗi*. Không dùng chung một câu "SHA-256 không khớp" cho mọi lỗi.
   - Xử lý redirect (GitHub → CDN) và kiểm tra URL sau redirect vẫn thuộc allowlist HTTPS.
9. **Công cụ "Kiểm tra APK"** trong app (tính SHA-256 + signer cert của file APK người dùng chọn) và hướng dẫn kiểm bằng Termux (`sha256sum <file>`), hiển thị so sánh với `SHA256SUMS`/manifest.
10. **Trang tải APK** trên web: chỉ 1 nút tải bản mới nhất, hiển thị phiên bản, kích thước, SHA-256, fingerprint chữ ký, cách kiểm tra, cách bật "cài từ nguồn không rõ" — không liệt kê bản debug.
11. Tài liệu & cảnh báo: **sao lưu keystore ở nơi an toàn, không bao giờ tạo lại** (mất khóa = người dùng không cập nhật được).
12. **Kiểm thử:** unit test cho chuẩn hóa hash, mismatch, resume 200 vs 206, `.part` cũ, signer khác, hạ cấp; script CI thử **file bị sửa 1 byte** phải bị từ chối; chạy `release-manifest` end-to-end trong CI (hoặc ghi "CHƯA CHẠY" nếu không có môi trường).
13. Rà lại luồng Termux/gói: mọi nơi dùng SHA-256 (`SignedPluginManager`, `PluginDownloadWorker`, script bridge, `vuz-tool-termux`) dùng **cùng một hàm chuẩn hóa/so sánh** và cùng bộ thông báo lỗi.

## B2. THIẾT LẬP KHÓ HIỂU — TẠO "TRUNG TÂM THIẾT LẬP" (SETUP CENTER)

**Vấn đề:** người dùng phải tự làm nhiều bước kỹ thuật (Termux, `allow-external-apps`, quyền cài APK, overlay, API key, App Check, backend URL...) mà không biết bước nào cần, vì sao, làm thế nào.

**Yêu cầu:**
1. **Wizard lần đầu (≤ 5 phút, bỏ qua được)** chọn chế độ: **Cơ bản** (chỉ công cụ + AI) hoặc **Nâng cấp/Dev** (thêm Termux, X11, gói). Chế độ Cơ bản ẩn hoàn toàn phần Termux/X11/Shizuku.
2. **Trung tâm Thiết lập** thường trực (trong "Tôi" và "Dev"): danh sách kiểm tra có trạng thái ✔ / ⚠ / ✖ và % hoàn thành: Internet · Tài khoản · **AI** (provider, khóa, AI Doctor) · Thông báo · Tối ưu pin · Cài ứng dụng từ nguồn này (cho OTA) · Termux · Termux:API · Termux:X11 · Shizuku (tùy chọn) · Overlay (tùy chọn) · Backend URL (tùy chọn).
3. Mỗi mục có: **vì sao cần** (1 câu tiếng Việt đời thường) · **bắt buộc/tùy chọn** · **thời gian ước tính** · nút **"Sửa giúp tôi"** (mở đúng trang cài đặt, hoặc sao chép lệnh, hoặc chạy sau khi xác nhận) · nút **"Kiểm tra lại"** · **"Để sau"**.
4. **Xin quyền đúng lúc** (just-in-time), kèm giải thích trước khi hiện hộp thoại hệ thống — không xin dồn khi mở app. Từ chối quyền ⇒ tính năng liên quan hiển thị trạng thái "Chưa bật" kèm cách bật, app không crash.
5. **Không dùng thuật ngữ trần:** "SHA-256", "allow-external-apps", "App Check", "PTY" phải có chú giải ngắn (biểu tượng ⓘ). Văn bản ≤ 2 câu mỗi bước.
6. **Bảng mã lỗi `VZ-xxxx`** duy nhất (mạng, AI, OTA, Termux, gói, đồng bộ...). Mỗi mã: nguyên nhân · cách sửa · liên kết tới mục Trung tâm Thiết lập tương ứng. Màn lỗi có nút **"Sao chép báo cáo chẩn đoán"** (phiên bản, thiết bị, trạng thái từng mục, **đã ẩn khóa/token/email**).
7. **Một tài liệu "Bắt đầu 5 phút"** cho người dùng và **một** tài liệu "Triển khai" cho quản trị; xóa/gộp tài liệu trùng lặp và nội dung lỗi thời (còn ghi "Kim Vũ", `v1.0.0`...). Web Admin có trang **"Thiết lập lần đầu"** tương tự (tạo Super Admin, cấu hình HTTPS, kiểm tra backup, kiểm tra kênh OTA).
8. Test: Compose test cho từng trạng thái mục (OK/thiếu/từ chối), máy chưa cài Termux, không Internet; kiểm thử người dùng thật bằng checklist 5 người dùng không rành kỹ thuật (tôi sẽ thực hiện).

## B3. TIÊU CHÍ HOÀN THÀNH (DEFINITION OF DONE) CỦA BẢN {TARGET_VERSION}

Chỉ được gọi là "xong" khi **tất cả** đúng:
- [ ] Bản APK release ký bằng khóa cố định; hash/chữ ký trong manifest = file thật = file người dùng tải về (đã verify tự động).
- [ ] Cài đè từ v2.1 lên {TARGET_VERSION} không mất dữ liệu (test migration thật).
- [ ] AI hoạt động bằng ít nhất 1 provider trên APK ngoài Play; AI Doctor chỉ ra đúng nguyên nhân khi lỗi.
- [ ] Màn AI dùng được khi bàn phím mở trên màn 360×640 dp, font scale 200%.
- [ ] Setup Center hoàn thành được bởi người không rành kỹ thuật không cần hỏi thêm.
- [ ] Web Admin dùng được trên điện thoại; không còn `innerHTML` với dữ liệu động; có CSP.
- [ ] Tên "Vz Tool" nhất quán; `applicationId` không đổi (trừ khi tôi đồng ý).
- [ ] Bảng test: Android unit/UI, backend, Termux, Firestore rules, CI — mọi mục hoặc PASS có bằng chứng, hoặc "CHƯA CHẠY" có lý do.
- [ ] Không còn bí mật trong repo; keystore được sao lưu ngoài repo.

---

# PHẦN C — PROMPT V2 (GIỮ NGUYÊN, MỞ RỘNG TỪ V1)

### C0. VAI TRÒ

Bạn là Principal Android Engineer (Kotlin/Compose), Systems Engineer (Termux/Linux), UI/UX Designer, Security Engineer, QA Lead. Làm theo từng giai đoạn nhỏ, mỗi giai đoạn: **Plan ngắn → tôi duyệt → code → kết quả kiểm thử thật**.

### C1. LỖI ĐANG XẢY RA (từ ảnh chụp màn hình + đọc code) — SỬA TRƯỚC TIÊN (P0)

Ảnh chụp màn hình AI Hub (bản debug `com.aistudio.vuztool`): provider "Firebase AI (Gemini)", model `gemini-4-hydrogen`, bàn phím đang mở, ô nhập trống, không có nút gửi.

#### 1.1 AI không phản hồi — nguyên nhân nghi ngờ số 1: **Firebase App Check**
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

#### 1.2 Lỗi hiển thị màn AI (ô nhập trống, mất nút gửi/mic, khoảng trống lớn)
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

### C2. ĐỔI TÊN THÀNH "VZ TOOL"

- Đổi **tên hiển thị** (`app_name`, nhãn launcher, tiêu đề, màn đăng nhập, About, OTA, web admin, Termux CLI help, tài liệu) từ "Kim Vũ/Vuz Tool" sang **"Vz Tool"**. Giữ nhất quán một cách viết duy nhất.
- **KHÔNG đổi `applicationId` / package / tên keystore / Firestore collection / deep-link scheme `vuztool://` khi chưa được tôi đồng ý**: đổi applicationId làm người dùng cũ không nâng cấp được và mất dữ liệu. Nếu cần deep link mới `vz://`, hỗ trợ **cả hai** để tương thích.
- Gom mọi chuỗi tên vào một chỗ (`strings.xml` + `BuildConfig`), quét toàn repo (Kotlin, XML, `.py`, `.html`, `.md`) để không sót.
- Logo: giữ Gear+V; cập nhật adaptive icon/splash nếu tên thay đổi chữ.

### C3. KIẾN TRÚC: APP LÀ "REMOTE UI", TERMUX LÀ "WORKER"

Mục tiêu: **giảm tải cho app**, thêm tính năng mà không phình APK/RAM.
- App Android chỉ lo UI, quyền, lưu cấu hình, thông báo. Tác vụ nặng/chạy dài (theo dõi web, build, agent, scrape, chạy script) chuyển cho **Vz Agent daemon** chạy trong Termux (nền tảng có sẵn: `vuz-backend` stdlib + Local Server `127.0.0.1:8787`, token + nonce + timestamp).
- Giao thức: REST + SSE đã có; chuẩn hóa thành **Job API**: `POST /jobs` (loại, tham số, lịch), `GET /jobs/{id}`, SSE `/jobs/{id}/events`, `DELETE /jobs/{id}`. Mỗi job có: trạng thái, log giới hạn dung lượng, giới hạn thời gian/CPU/bộ nhớ, hủy được.
- App phải xử lý: daemon chưa chạy, bị hệ thống kill, cập nhật daemon (so khớp phiên bản + hash), mất kết nối → hiển thị trạng thái và nút "Khởi động/Sửa".
- **Mọi lệnh vẫn đi qua Policy Engine (default-deny)** và ghi audit. Không nới lỏng policy để tính năng mới chạy được.
- Dữ liệu thật nằm trong Room/SQLite một nguồn; daemon ghi qua API, không ghi trực tiếp vào DB của app.

### C4. DEV STUDIO: TERMUX THẬT SỰ DÙNG ĐƯỢC TRONG APP

#### 4.1 Terminal tích hợp
- Cần **PTY tương tác** (Claude Code, Antigravity CLI, vim, htop... đều cần). `RUN_COMMAND` của Termux là không tương tác, không đủ.
- Đánh giá 3 phương án và **báo tôi chọn**: (a) mở Termux bằng intent kèm lệnh cài sẵn (đơn giản, an toàn); (b) nhúng terminal view — **lưu ý giấy phép:** `termux-app`/terminal-view là **GPLv3**, nhúng vào APK sẽ buộc tuân thủ GPL (mở mã nguồn). Không được nhúng khi chưa có quyết định pháp lý của tôi; (c) tự viết PTY qua daemon (WebSocket) + terminal renderer giấy phép tự do (kiểm tra license từng thư viện).
- Phím đặc biệt (Ctrl, Esc, Tab, mũi tên), dán/sao chép, nhiều tab, lưu phiên.

#### 4.2 Claude Code & Antigravity trên điện thoại
Mục tiêu: người dùng bấm "Cài Claude Code" / "Cài Antigravity CLI" và có môi trường chạy được.
- **Bắt buộc xác minh khả thi bằng tài liệu chính thức hiện hành + thử thật trên thiết bị trước khi hứa tính năng.** Tôi chưa kiểm chứng hai công cụ này chạy ổn trên Termux gốc (bionic) hay phải qua **proot-distro (Ubuntu/Debian arm64)**. Báo cáo ma trận: công cụ × môi trường (Termux gốc / proot) × trạng thái (chạy / chạy có lỗi / không chạy) × bằng chứng.
- Trình cài đặt tự động theo **lệnh cài chính thức của nhà phát hành** (hiển thị lệnh trước khi chạy, xác nhận, hiển thị dung lượng/thời gian, hủy được). Không tải script từ nguồn không rõ; không sửa/đóng gói lại phần mềm của bên thứ ba.
- **Đăng nhập/credit:** người dùng tự đăng nhập bằng tài khoản/khóa **của chính họ**. Vz Tool **không lưu mật khẩu, không chuyển tiếp/ chia sẻ tài khoản hay quota** giữa người dùng, không "mượn" gói đăng ký của người khác. Token nếu lưu thì mã hóa bằng Keystore (như F009).
- **Antigravity bản IDE (desktop):** nếu muốn chạy qua **Termux:X11 + proot**, đánh giá riêng (nặng, tốn pin/RAM, có thể không hỗ trợ ARM64 Android). Ưu tiên bản CLI/web trước; IDE chỉ là "thử nghiệm" gắn nhãn rõ.
- Workspace: thư mục dự án riêng, chia sẻ giữa Termux và app (SAF/`~/storage`), chống thoát workspace (đã có F020).

#### 4.3 Termux:X11 (máy tính ảo)
Giữ thiết kế mục D6: Doctor mở rộng, cài XFCE/LXQt, nút Mở/Dừng Desktop, preset launcher (code-server, Terminal Pro, Desktop đầy đủ), mọi lệnh qua Policy Engine, xử lý lỗi (bị kill nền, thiếu RAM, tắt tối ưu pin).

### C5. TỰ ĐỘNG HÓA: "SĂN SALE" & "WEB WATCH" (tính năng mới)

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
- Mọi tính năng chạy qua **hệ thống gói** của Phần D mục D7 để cộng đồng có thể chia sẻ "mẫu theo dõi" (template không chứa dữ liệu cá nhân).

### C6. WEB ADMIN & PHÂN PHỐI

Giữ nguyên Phần D mục D4, D7, D8, D10 (viết lại UI web mobile-first, chống XSS/CSP, gói `.vuzpkg` có chữ ký, Mod Hub tổng quát với giới hạn bản quyền/anti-cheat, CI build APK có ký + `SHA256SUMS`). Thêm: trang Admin hiển thị **sức khỏe AI** (tỉ lệ lỗi theo mã, App Check) và danh sách job Termux theo người dùng (chỉ số tổng hợp, không đọc dữ liệu riêng).

### C7. THIẾT KẾ GIAO DIỆN (GỘP PROMPT "VUZTHEME", ĐÃ CHỈNH)

Vai trò: Principal Android UI/UX Designer + Senior Compose Engineer.

**Điều chỉnh so với prompt thiết kế gốc (vì mâu thuẫn với thực tế):**
1. Gốc nói "UI-only, không đụng logic". Thực tế phải sửa vài chỗ logic (App Check, thứ tự provider, mapper lỗi, Job API). Quy tắc mới: **UI refactor giữ nguyên ViewModel/Repository/Room/Sync/RBAC**; chỉ thay đổi logic **được liệt kê ở mục C1, C3, C5** và phải có test.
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

### C8. QUY TRÌNH & KIỂM THỬ

| GĐ | Nội dung | Ưu tiên |
|---|---|---|
| 1 | Mục 1: AI Doctor, App Check, thứ tự provider, mapper lỗi, sửa input/IME, banner dev | **P0** |
| 2 | Phần D mục D3: đồng bộ phiên bản, backup rules, quyền, dọn repo + Mục 2: đổi tên Vz Tool | P0 |
| 3 | Phần D mục D4: Web Admin viết lại | P0 |
| 4 | Mục 7: VzTheme + thành phần dùng chung + Trang chủ + Công cụ + Vz AI | P1 |
| 5 | Mục 3 & 4: Job API, Dev Studio, Claude Code/Antigravity, X11 (sau khi có ma trận khả thi) | P1 |
| 6 | Mục 5: Web Watch / săn sale | P1–P2 |
| 7 | Phần D mục D7–10: Kho gói, Mod Hub, kiểm thử toàn diện, CI phát hành APK | P1–P2 |




---

# PHẦN D — PROMPT V1 (THAM CHIẾU: QUY TRÌNH, WEB ADMIN, GÓI/MOD HUB, PHÂN PHỐI)

> Mục UI/giao diện app (Phần D mục D5) đã được **thay bằng Phần C, mục 7**. Các mục còn lại vẫn hiệu lực.

### D0. VAI TRÒ

Bạn là đội ngũ gồm Senior Android Engineer (Kotlin, Jetpack Compose), Software Architect, Backend Engineer (Python), Security Engineer, UI/UX Designer và QA Lead. Bạn tiếp quản dự án **VuzTool** và đưa nó thành bản phát hành **{TARGET_VERSION}** phân phối bằng **APK trực tiếp (channel `direct`)**, kèm **Web Admin** dùng được thật sự.

### D1. MỤC TIÊU SẢN PHẨM

VuzTool là app "all-in-one cho người thích vọc":
1. Bộ công cụ hằng ngày + công cụ hệ thống (hiện có 73 tool, giữ nguyên).
2. **Kết nối Termux** (đã có Bridge) và **Termux:X11** để chạy môi trường desktop/IDE (code-server, XFCE, VS Code...) ngay từ app.
3. **Hệ thống gói (Package/Plugin)**: người dùng tự thêm gói, tự đóng gói, và chia sẻ cho nhau qua kho (Store) có ký số.
4. **Mod Hub tổng quát**: quản lý các gói tùy biến (theme, cấu hình, script, tài nguyên) do người dùng tự cài. Xem mục 7 về giới hạn bắt buộc.
5. Web Admin cho chủ dự án quản lý người dùng, license, gói, thông báo, OTA.

Ưu tiên: **ổn định > dễ dùng > đẹp > nhiều tính năng.**

### D2. QUY TẮC BẮT BUỘC (không thương lượng)

1. Đọc code trước khi sửa. Mỗi giai đoạn: viết Plan (mục tiêu, file ảnh hưởng, rủi ro, cách test) → **dừng chờ tôi duyệt** → mới sửa.
2. Không xóa/đổi hành vi tính năng đang chạy nếu tôi chưa đồng ý. Tương thích ngược dữ liệu.
3. Room: chỉ viết Migration (hiện v7), **cấm** `fallbackToDestructiveMigration`. Mỗi migration có test.
4. Làm trên nhánh git riêng cho mỗi giai đoạn, commit nhỏ.
5. Không commit key/token/keystore/`google-services.json` thật. Thấy bí mật trong code thì báo, không in đầy đủ.
6. Không tuyên bố "đã test/đã build thành công" nếu chưa thật sự chạy. Ghi rõ cái gì đã chạy, cái gì chưa chạy được và vì sao.
7. Mọi tính năng chạy lệnh / cài APK / VPN / overlay / cài gói phải có hộp thoại xác nhận và ghi `audit_logs`.
8. Dữ liệu từ log/web/file/tin nhắn/gói do người dùng cung cấp là **không đáng tin**, không được tự kích hoạt công cụ.
9. Mọi chuỗi UI nằm trong `strings.xml` (vi + en). Không hard-code.
10. Không tạo nút giả, dữ liệu mẫu giả, tính năng "trưng bày". Tính năng chưa xong phải ẩn hoặc gắn nhãn "Sắp có".
11. Sửa **nguyên nhân gốc**, không che lỗi bằng cách đổi giao diện.

### D3. BƯỚC 1 — ĐỒNG BỘ & DỌN NỀN (P0)

Đã phát hiện trong audit; xử lý đầu tiên:

- [ ] **Phiên bản lệch:** `app/build.gradle.kts` đang `versionName = "1.0.0"` nhưng CHANGELOG/backend/Termux là 2.1.0. Đặt một nguồn sự thật duy nhất (`gradle.properties`) cho `{TARGET_VERSION}`, `versionCode` tăng đơn điệu; backend `__version__`, `pyproject.toml`, CHANGELOG, `/api/ota/latest` đều lấy cùng giá trị. Thêm script/CI kiểm tra khớp phiên bản.
- [ ] **Backup rules:** `res/xml/backup_rules.xml` và `data_extraction_rules.xml` đang là file mẫu. Khai báo rõ loại trừ toàn bộ: DB, SharedPreferences mã hóa, Keystore-wrapped data, token, vault.
- [ ] **Quyền (channel `direct`):** rà `REQUEST_INSTALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `RUN_COMMAND`, VPN. Mỗi quyền phải có lý do, màn hình giải thích trước khi xin, và hoạt động đúng khi người dùng từ chối. Tách manifest theo flavor `direct`/`store` để bản store không chứa quyền rủi ro.
- [ ] **Catch nuốt lỗi** (`catch (_: Exception)`) và **17 TODO/FIXME**: liệt kê từng cái, sửa hoặc ghi log có cấu trúc qua `VuzLogger`, không nuốt im lặng.
- [ ] **Rác repo:** `public/assets/aistudio/` (~19 MB ảnh chụp, PDF, bản sao `vuz_*.py` cũ). Đề xuất chuyển vào `docs/archive/` hoặc xóa — **hỏi tôi trước khi xóa**.
- [ ] **Release APK:** xác nhận ProGuard/R8 không phá reflection (Room, Firebase, Glance, plugin loader); build `assembleRelease` với keystore giả lập trong CI; kiểm `SHA256SUMS.txt` được sinh tự động chứ không sửa tay.

### D4. BƯỚC 2 — WEB ADMIN (khó dùng + lỗi) — VIẾT LẠI GIAO DIỆN, GIỮ NGUYÊN API

**Hiện trạng đã đo:** `admin.html` là 1 file 605 dòng chứa cả HTML+CSS+JS; `styles.css` chỉ 78 dòng và **không có media query nào** (hỏng trên điện thoại dù có thẻ viewport); 19 chỗ dùng `innerHTML` (nguy cơ XSS nếu dữ liệu người dùng/gói chứa HTML); xử lý lỗi/loading/trạng thái trống gần như không có.

Yêu cầu:

**4.1 Kiến trúc web**
- Giữ backend stdlib, không ép framework nặng. Frontend: HTML + CSS + ES modules thuần (hoặc Preact/Alpine nếu thật cần), **không phụ thuộc build phức tạp**, phục vụ tĩnh từ `/static`.
- Tách: `admin/` (index, router theo hash), `components/` (table, modal, toast, form), `api.js` (fetch wrapper: timeout, retry GET, xử lý 401/403/429, hiển thị `error code` dễ hiểu), `i18n` vi/en.
- **Cấm `innerHTML` với dữ liệu động.** Dùng `textContent`/DOM API hoặc hàm escape tập trung. Thêm header `Content-Security-Policy` chặt, `X-Content-Type-Options`, `Referrer-Policy`, `frame-ancestors 'none'` từ server.

**4.2 Trải nghiệm**
- Mobile-first: bố cục dùng được trên màn 360 px; điều hướng dưới/menu trượt; bảng chuyển thành thẻ trên màn nhỏ.
- Dark/Light theo hệ thống, tương phản đạt WCAG AA, cỡ chữ ≥ 16 px ở mobile, vùng chạm ≥ 44 px.
- Dashboard đầu trang: người dùng, license đang hoạt động, thanh toán chờ duyệt, gói chờ duyệt, cảnh báo bảo mật. Mỗi thẻ bấm vào được danh sách tương ứng.
- Mỗi danh sách: tìm kiếm, lọc, sắp xếp, phân trang phía server, skeleton khi tải, empty state có hướng dẫn, error state có nút "Thử lại".
- Hành động nguy hiểm (thu hồi license, gỡ gói, khóa user) có hộp xác nhận nêu rõ hậu quả; thao tác thành công/thất bại đều có toast; chống bấm đúp (disable nút + idempotency key phía server).
- Phân quyền hiển thị đúng RBAC (`payments`, `plugins`, `campaigns`, `monitoring`): admin không đủ quyền thì **không thấy** mục đó, và server vẫn chặn.
- Nhật ký kiểm toán xem/lọc/xuất được, có nút kiểm tra toàn vẹn hash chain.
- Phiên đăng nhập: hết hạn thì chuyển về đăng nhập kèm thông báo; không lưu token trong `localStorage` nếu có thể dùng cookie `HttpOnly; Secure; SameSite=Strict`.

**4.3 Nghiệm thu web**
- Test API hiện có (18 test) phải vẫn xanh; thêm test cho: phân trang, lọc, RBAC từng quyền, XSS payload trong tên gói/tên user, rate-limit, hết hạn phiên.
- Kiểm thử giao diện thật (Playwright hoặc tối thiểu checklist thủ công) ở 360/768/1280 px. Nếu không chạy được trình duyệt trong môi trường, nói rõ và đưa checklist cho tôi tự chạy.

### D5. BƯỚC 3 — GIAO DIỆN APP ANDROID

- Material 3, một design system duy nhất (màu, typography, spacing, shape, icon) trong `ui/theme` + `AppDesignComponents`; bỏ lẫn lộn giữa `CyberComponents` và component khác, **hợp nhất dần**, không viết lại tất cả cùng lúc.
- Giữ nhận diện Gear+V (cyan `#00E5FF` / violet `#7C3AED`) nhưng dùng tiết chế: không lạm dụng gradient, phát sáng, glassmorphism, animation rối mắt. Tiện dụng hơn trang trí.
- Bottom navigation (tối đa 5 mục): Trang chủ · Công cụ · Dev Studio (Termux/X11) · Kho gói · Cá nhân. Command Palette giữ làm lối tắt tìm kiếm toàn app.
- Màn Công cụ (73 tool): nhóm theo danh mục, tìm kiếm, yêu thích, gần đây; không dồn tất cả vào một màn cuộn dài (`ToolCenterScreen` hiện 1.483 dòng, cần tách).
- Mọi màn đủ 4 trạng thái: loading (skeleton), empty, error (có hành động khắc phục), offline (hiển thị rõ đang dùng dữ liệu cache).
- Thao tác một tay, hỗ trợ màn nhỏ/lớn/gập, font scale 200 %, TalkBack (contentDescription), tương phản.
- Test UI Compose cho luồng chính; giữ nguyên các `testTag` hiện có.
- Tối ưu máy yếu: lazy list có key, tránh recomposition thừa, bỏ animation nặng khi bật chế độ tiết kiệm pin.

### D6. BƯỚC 4 — TERMUX + TERMUX:X11 (TÍNH NĂNG TRỌNG TÂM)

**Hiện trạng:** Termux Bridge, Termux Doctor, Local Server, Policy Engine đã có. **Chưa có hỗ trợ Termux:X11** (không tìm thấy trong code Kotlin).

Thiết kế "Dev Studio → Desktop (X11)":
1. **Doctor mở rộng:** kiểm tra `com.termux`, `com.termux.x11`, quyền `RUN_COMMAND`, `allow-external-apps=true`, kiểm tra chữ ký/nguồn cài (cảnh báo bản Play Store cũ), dung lượng trống, kiến trúc CPU. Mỗi lỗi có nút "Sửa giúp tôi" (sinh lệnh + chờ tôi xác nhận) hoặc hướng dẫn từng bước.
2. **Trình cài đặt môi trường theo hồ sơ** (có xác nhận, hiển thị tiến độ, hủy được, ghi audit): `x11-repo`, `termux-x11-nightly`, XFCE4/LXQt, tigervnc nếu cần, `code-server`, Python/Node/Git/clang. Mỗi bước nêu rõ dung lượng và thời gian ước tính.
3. **Nút "Mở Desktop":** khởi động X server + desktop session qua Bridge (script do VuzTool sinh, kiểm tra hash), rồi mở app Termux:X11 bằng intent. Có nút Dừng và dọn tiến trình.
4. **Preset launcher:** "VS Code (code-server) trên trình duyệt", "Terminal Pro", "Desktop đầy đủ". Cho người dùng thêm preset riêng.
5. **Mọi lệnh đi qua Policy Engine** (default-deny). Preset do người dùng/gói tạo ra phải khai báo lệnh nó cần và được hiển thị trước khi chạy; lệnh ngoài allowlist bị chặn hoặc cần xác nhận ở mức rủi ro tương ứng. **Không** nới lỏng Policy chỉ để preset chạy được.
6. Hành vi khi lỗi: Termux chưa cài, bị kill nền (hướng dẫn tắt tối ưu pin), hết bộ nhớ, mất kết nối local server.

### D7. BƯỚC 5 — HỆ THỐNG GÓI, KHO CHIA SẺ VÀ MOD HUB

**Hiện có:** `SignedPluginManager`, `PluginSandboxEnforcer`, `PluginStoreCatalog`, `PluginDownloadWorker`, API `/api/plugins/*`, `/api/admin/plugins/publish`, kiểm SHA-256. Nâng cấp thành hệ thống hoàn chỉnh:

**7.1 Định dạng gói `.vuzpkg`**
- Manifest rõ ràng: `id`, `name`, `version` (semver), `author`, `category`, `min_app_version`, `permissions` khai báo trước, `entrypoints`, `files[]` với SHA-256 từng file, `license`, `source_url`.
- Chữ ký Ed25519 của tác giả; app hiển thị mức tin cậy: **Official** (ký bởi VuzTool) / **Verified author** / **Chưa xác minh (tự cài)**. Gói chưa xác minh phải qua cảnh báo rõ ràng và chạy sandbox chặt nhất.
- Cài từ: Kho trực tuyến, file `.vuzpkg` cục bộ, link chia sẻ (deep link có allowlist và xác nhận). Gỡ cài, cập nhật, rollback phiên bản trước, vô hiệu hóa tạm thời.

**7.2 Sandbox & quyền**
- Gói chỉ làm được những gì nó khai báo và người dùng đã cấp (file trong workspace riêng, mạng tới domain khai báo, chạy lệnh Termux trong allowlist). Không truy cập dữ liệu app, token, DB.
- Thu hồi từ xa (`is_revoked`): app kiểm tra danh sách thu hồi khi mở và định kỳ; gói bị thu hồi bị vô hiệu hóa ngay.
- Chống: zip-slip, path traversal, gói phình dung lượng (zip bomb), downgrade trái phép, trùng `id` giả mạo, script tự động chạy khi cài.

**7.3 Kho & chia sẻ (cộng đồng)**
- Người dùng gửi gói → hàng đợi duyệt trong Web Admin (xem manifest, quyền xin, hash, người gửi, báo cáo) → Duyệt/Từ chối kèm lý do → Xuất bản.
- Đánh giá, số lượt cài, nút **Báo cáo gói**, quy trình gỡ nhanh. Quản trị viên có thể thu hồi và ban tác giả.
- Chia sẻ trực tiếp giữa người dùng: tạo link/QR từ gói đã cài (chỉ gói có license cho phép tái phân phối).

**7.4 Mod Hub (giới hạn bắt buộc)**
Mod Hub là trình quản lý gói **tổng quát** (theme, cấu hình, script, tài nguyên do người dùng tự chuẩn bị). Áp dụng:
- **Không** tích hợp sẵn, không lưu trữ, không phân phối tài nguyên có bản quyền của game (skin, mô hình, âm thanh...) trên kho/Web Admin do VuzTool vận hành.
- **Không** viết hay đóng gói công cụ vượt anti-cheat, hack lợi thế chơi game, can thiệp dữ liệu máy chủ game.
- Với gói thuộc danh mục game/mod: hiển thị cảnh báo rõ ràng (có thể vi phạm điều khoản nhà phát hành, có nguy cơ khóa tài khoản, người dùng tự chịu trách nhiệm), yêu cầu tác giả khai báo nguồn gốc/giấy phép tài nguyên, có quy trình báo cáo & gỡ theo yêu cầu bản quyền (takedown).
- Các thao tác với thư mục dữ liệu app khác (ví dụ `Android/data`) phải đi qua SAF/Shizuku, có xác nhận từng lần, tự sao lưu trước khi ghi đè và có nút **Khôi phục bản gốc**.

### D8. BƯỚC 6 — ỔN ĐỊNH, DỮ LIỆU, BẢO MẬT

- Chạy lại kiểm tra: Room migration đầy đủ, sync Firestore không ghi đè sai (last-write-wins có kiểm tra phiên bản), idempotency cho thanh toán/activation code, hoạt động offline và đồng bộ lại khi có mạng, thoát app giữa chừng không mất dữ liệu.
- Backend: validate đầu vào mọi endpoint, giới hạn kích thước body, rate-limit, log có cấu trúc, backup/restore DB (có script + hướng dẫn), migration schema SQLite có phiên bản.
- Firestore rules: chạy `firestore.test.js` với emulator, báo kết quả thật.
- OTA: kiểm tra chữ ký + SHA-256 trước khi cài, xử lý lệch chữ ký Termux/APK, không hạ cấp phiên bản.
- Tách dần file quá lớn (`VuzRepository` 2.238 dòng, `VuzViewModel` 1.748, `MainActivity` 1.359) theo miền chức năng, **giữ API công khai** để test cũ chạy được; mỗi lần tách phải xanh test.

### D9. BƯỚC 7 — KIỂM THỬ (BẮT BUỘC TRUNG THỰC)

Chạy thật, không tự suy ra kết quả:
```
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew assembleRelease     # với keystore CI
python3 -m unittest discover -s vuz-backend/tests
python3 -m unittest discover -s vuz-tool-termux/tests
firebase emulators:exec "npm test"
```
Lập bảng: `Test Case | Kết quả | Trạng thái | Ghi chú`. Mục nào không chạy được (thiếu SDK, mạng, thiết bị) phải ghi **"CHƯA CHẠY"** kèm lý do và hướng dẫn tôi tự chạy. Có checklist kiểm thử thủ công trên thiết bị thật: cài mới, nâng cấp từ v2.1, offline, máy cấu hình thấp, Termux chưa cài, X11 chạy được, cài/gỡ/cập nhật/thu hồi gói.

### D10. BƯỚC 8 — PHÂN PHỐI APK DIRECT

- CI GitHub Actions: build release có ký, sinh `SHA256SUMS.txt`, tạo GitHub Release, đẩy metadata lên `/api/ota/latest` (kênh Stable/Beta).
- Hướng dẫn tạo keystore, đặt secret (`KEYSTORE_*`, `GOOGLE_SERVICES_JSON`, `BACKEND_CERT_PINS`), **cảnh báo giữ keystore an toàn** (mất = người dùng không cập nhật được).
- Hướng dẫn deploy backend (HTTPS, reverse proxy, systemd/Docker, bootstrap Super Admin, backup).
- Trang tải APK trên web: hiển thị phiên bản, hash, hướng dẫn bật "cài từ nguồn không rõ", cách kiểm tra chữ ký.
- Có `CHANGELOG`, hướng dẫn nâng cấp từ v2.1 (không mất dữ liệu).

### D11. ĐẦU RA MỖI GIAI ĐOẠN

1. Tóm tắt thay đổi và lý do.
2. Danh sách file đã thêm/sửa/xóa.
3. Kết quả kiểm thử thật (bảng ở mục 9).
4. Rủi ro còn lại.
5. Việc tôi phải tự làm tay (secret, keystore, test thiết bị...).
6. Đề xuất giai đoạn kế tiếp.

### D12. THỨ TỰ THỰC HIỆN (dừng chờ duyệt sau mỗi giai đoạn)

| GĐ | Nội dung | Ưu tiên |
|---|---|---|
| 1 | Mục 3: đồng bộ phiên bản, backup rules, quyền, catch, dọn repo | P0 |
| 2 | Mục 4: Web Admin (XSS/CSP, mobile, UX) | P0 |
| 3 | Mục 5: Thiết kế lại giao diện app | P1 |
| 4 | Mục 6: Termux:X11 | P1 |
| 5 | Mục 7: Gói / Kho / Mod Hub | P1–P2 |
| 6 | Mục 8–9: Ổn định, kiểm thử toàn diện | P1 |
| 7 | Mục 10: Phát hành | P1 |



---

# PHẦN E — THỨ TỰ THỰC HIỆN CUỐI CÙNG (GHI ĐÈ CÁC BẢNG TRƯỚC)

| GĐ | Nội dung | Ưu tiên |
|---|---|---|
| 0 | Baseline: build + chạy mọi test, lập bảng hiện trạng | P0 |
| 1 | **B1** Chuỗi phát hành: ký cố định, manifest, verify SHA-256/chữ ký, sửa OTA | **P0** |
| 2 | **C1** AI Doctor + App Check + thứ tự provider + **sửa ô nhập/IME** | **P0** |
| 3 | **B2** Setup Center + bảng mã lỗi + gộp tài liệu | **P0** |
| 4 | D3 đồng bộ phiên bản, backup rules, quyền; **C2 đổi tên Vz Tool** | P0 |
| 5 | D4 Web Admin viết lại (mobile-first, CSP, chống XSS) | P0–P1 |
| 6 | C7 VzTheme + thành phần chung + Trang chủ + Công cụ + Vz AI | P1 |
| 7 | C3/C4 Job API, Dev Studio, Claude Code/Antigravity (sau ma trận khả thi), X11 | P1 |
| 8 | C5 Web Watch / săn sale | P1–P2 |
| 9 | D7 Kho gói, Mod Hub; D8/D9 ổn định & kiểm thử toàn diện | P1–P2 |
| 10 | **B3** nghiệm thu Definition of Done, phát hành {TARGET_VERSION} | P1 |

**Bắt đầu bằng GĐ 0 và GĐ 1: chạy baseline, đọc `build-apk.yml`, `OtaDownloadWorker.kt`, `ApkInstallManager.kt`, `vuz_backend/app.py` (phần OTA), lập Plan tái hiện lỗi SHA-256/chữ ký; chờ tôi duyệt. Đừng sửa code trước khi tôi đồng ý.**
