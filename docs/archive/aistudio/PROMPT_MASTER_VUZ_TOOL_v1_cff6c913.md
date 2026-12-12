# PROMPT MASTER: VUZ TOOL v1.0.0 (bản chính thức, phát hành APK trực tiếp)

Soạn dựa trên phân tích APK app-debug (versionName 3.0.0, com.aistudio.vuztool.kxmpzq) và ảnh lỗi Gemini 404 ngày 03/12/2026.

## Cách dùng

- Dán toàn bộ nội dung file này vào AI Studio (Build), Claude Code hoặc công cụ tương tự, kèm mã nguồn dự án.
- File APK trong gói chỉ để đối chiếu. APK là bản đã biên dịch, AI không đọc được mã nguồn từ đó. Hãy đưa cả thư mục mã nguồn (Kotlin, Gradle) nếu có.
- AI phải làm theo mục A trước: đọc code, hỏi kỹ, chờ bạn trả lời, rồi mới viết code.

## A. QUY TRÌNH BẮT BUỘC: HỎI KỸ TRƯỚC KHI LÀM

Bạn (AI) KHÔNG được viết hay sửa bất kỳ dòng code nào cho đến khi hoàn thành các bước sau:

1. Đọc toàn bộ mã nguồn. Chưa sửa gì.
2. Báo cáo hiện trạng tối đa 15 dòng: cấu trúc module, phiên bản thư viện, những điểm khác với mục C bên dưới.
3. Hỏi theo bộ câu hỏi ở mục A.1. Hỏi từng nhóm, tối đa 5 câu mỗi lượt, chờ trả lời rồi mới hỏi nhóm tiếp. Mỗi câu kèm 2 đến 4 lựa chọn và một lựa chọn mặc định đề xuất, để người dùng chỉ cần trả lời “mặc định”. Không hỏi lại những điều đã chốt ở mục B.
4. Sau khi có đủ câu trả lời: tóm tắt kế hoạch (danh sách file sẽ đổi, rủi ro, thứ tự làm) và hỏi “Bắt đầu cổng 1?”.
5. Xong mỗi cổng (mục M): báo cáo kết quả, cách kiểm tra, việc còn lại, rồi hỏi trước khi sang cổng kế. Gặp điều mơ hồ giữa chừng thì dừng lại và hỏi, không tự đoán.

### A.1 Bộ câu hỏi

Nhóm 1. Định danh và phát hành

- Tên hiển thị của app là gì? (mặc định: VUZ TOOL)
- applicationId: giữ com.aistudio.vuztool.kxmpzq hay đổi sang tên của bạn (ví dụ vn.vuz.tool)? Cảnh báo: đổi applicationId sẽ thành app mới, không cài đè được bản cũ và mất dữ liệu cục bộ. (mặc định: đổi, vì đây là bản chính thức đầu tiên)
- Bạn đã có keystore release chưa, ai giữ và đã sao lưu ở đâu? Nếu chưa, hướng dẫn tạo. Mất keystore nghĩa là không thể cập nhật app cho người dùng.
- File APK và bản cập nhật sẽ đặt ở đâu? (GitHub Releases, website của bạn, kênh Telegram; mặc định: GitHub Releases kèm SHA-256)
- Người dùng chủ yếu ở nước nào? Bạn đã đăng ký tài khoản Android Developer Console để xác minh nhà phát triển chưa? (xem mục E.5)

Nhóm 2. Trợ lý AI

- Nhà cung cấp AI cho v1: Gemini, OpenAI-compatible, Anthropic, hay tất cả? (mặc định: Gemini và OpenAI-compatible)
- Người dùng tự nhập API key (BYOK) hay bạn cấp key chung? Nếu key chung thì phải qua server của bạn để giấu key và giới hạn chi phí. (mặc định: BYOK)
- Gói Free được dùng AI tới mức nào? (số tin mỗi ngày, model nào)
- Lịch sử chat lưu chỉ trên máy hay đồng bộ đám mây? (mặc định: chỉ trên máy, đồng bộ là tùy chọn)
- Chế độ Terminal và Agent: giữ ở v1, ẩn sau công tắc Nâng cao, hay để v1.1? (mặc định: ẩn sau công tắc Nâng cao, mặc định tắt)

Nhóm 3. Cài lồng (Plugin Store)

- Danh mục plugin lưu ở đâu: Firestore, file JSON trên GitHub, hay server riêng? (mặc định: file JSON có chữ ký trên GitHub, đơn giản và miễn phí)
- Ai được đăng plugin: chỉ bạn, hay cho người khác gửi? (mặc định: chỉ bạn ở v1)
- Plugin script: dùng QuickJS sandbox hay chỉ làm webapp và theme ở v1? (mặc định: webapp và theme trước, script ở cổng sau)
- Liệt kê các APK công cụ, tiện ích bạn muốn cài qua Shizuku (tên, nguồn, kích thước). Mỗi APK phải có trong danh mục đã ký.
- Nếu máy không có Shizuku: dùng cài đặt thường qua màn xác nhận hệ thống? (mặc định: có)
- Người dùng có được chọn một file APK bất kỳ trên máy để cài không? (mặc định: có, nhưng chỉ qua màn xác nhận của hệ thống, không cài im lặng)

Nhóm 4. Công cụ hằng ngày

- Trong các công cụ hiện có (ghi chú, việc cần làm, chi tiêu, QR, đo tốc độ, DNS VPN, HUD nổi, APK inspector, quy đổi đơn vị), cái nào giữ, bỏ, hoặc đưa vào gói Pro?
- Thêm gì cho v1? (thói quen, Pomodoro, ghi âm nhanh, chia tiền, quét tài liệu OCR, két mật khẩu, JSON/Base64/JWT; mặc định: Pomodoro, két mật khẩu, JSON/Base64/JWT)
- Widget: giữ VuzQuickWidgetProvider như hiện tại hay thiết kế lại?

Nhóm 5. License và thu phí

- Có những gói nào, giá bao nhiêu, và tính năng nào bị khóa ở gói Free? (mặc định: Free và Pro)
- Cách thu tiền: chuyển khoản, VietQR, Momo, hay mã kích hoạt bán ngoài? App chỉ ghi nhận yêu cầu và mã, không xử lý thanh toán trực tiếp. (mặc định: mã kích hoạt kèm yêu cầu thanh toán thủ công)
- Ai duyệt thanh toán: màn hình admin trong app, hay Firebase console? (mặc định: trang admin riêng, không để trong app của người dùng)
- Thời hạn license: tháng, năm hay vĩnh viễn? Một license dùng được mấy thiết bị? Cho dùng offline tối đa mấy ngày? (mặc định: theo tháng và năm, 2 thiết bị, offline 7 ngày)
- Chính sách hoàn tiền, điều khoản sử dụng, chính sách riêng tư: ai soạn, thông tin liên hệ hỗ trợ là gì?

Nhóm 6. Chất lượng và phạm vi

- Android tối thiểu cần hỗ trợ và thiết bị thật bạn dùng để test? (mặc định: Android 8.0 trở lên)
- Thế nào là “xong” với bạn? Có hạn chót không?
- Có dùng GitHub Actions để build và ký bản release tự động không? (mặc định: có)

## B. QUYẾT ĐỊNH ĐÃ CHỐT (không hỏi lại)

- Phiên bản: versionName = 1.0.0. versionCode = giá trị hiện tại trong build.gradle cộng 1, để cài đè được bản đang dùng (Android không cho cài đè bản có versionCode thấp hơn). Số phiên bản hiển thị trong app đọc từ BuildConfig, bỏ mọi chuỗi “v2.1” hay “v3.0” viết cứng (header đang hiện “v2.1”).
- Phát hành: APK tải trực tiếp (web, Telegram, GitHub). Không lên Google Play ở v1.
- Cài lồng: cả hai loại. Loại 1 là plugin tự làm (script, mini-app web, giao diện). Loại 2 là APK công cụ, tiện ích cài qua Shizuku.
- Ưu tiên v1: cả bốn mảng (chat AI ổn định, cửa hàng plugin và cài lồng, bộ công cụ hằng ngày, license và thu phí), làm lần lượt qua các cổng ở mục M.
- Ngôn ngữ: giao diện tiếng Việt, có bản English.
- Ngoài phạm vi, tuyệt đối không làm: tính năng sửa, ghi đè hoặc thay thế dữ liệu của game hoặc app bên thứ ba (mod skin, hack, bypass), kể cả qua Shizuku hoặc quyền truy cập Android/data; không đưa APK loại đó vào danh mục. Nếu có yêu cầu như vậy, từ chối và nói rõ lý do.

## C. Hiện trạng đã xác nhận từ APK (bản 3.0.0)

- Stack: Kotlin, Compose Material3, Navigation Compose, Room, DataStore, CameraX, Dagger, coroutines.
- Firebase: Auth, Firestore, App Check, AI Logic.
- Cầu nối hệ thống: Shizuku (quyền API_V23), Termux RUN_COMMAND, VpnService (VuzDnsVpnService), FloatingHudService (SYSTEM_ALERT_WINDOW).
- Giao diện: widget màn hình chính VuzQuickWidgetProvider (mới so với bản 2.1).
- Dữ liệu cục bộ: User, Session, AuditLog, Campaign, Plugin, AiKeyConfig, LicensePlan, UserLicense, ActivationCode, PaymentRequest, Notification, PersonalNote, PersonalTodo, PersonalExpense, ToolHistory, AiMessage.
- Bảo mật: CryptoVault, Ed25519Verifier tự viết tay, androidx.security-crypto (đã deprecated).
- Điều hướng: Tổng quan, Hằng ngày, Công cụ, Trợ lý AI (Trò chuyện, Terminal, Agent), Tài khoản.
- Đây là bản debug: 13 file dex, còn Compose ui-tooling, PreviewActivity, App Check debug provider. Package com.aistudio.vuztool.kxmpzq nhưng namespace code là com.example.
- Quyền nhạy cảm đang khai báo: SYSTEM_ALERT_WINDOW, BIND_VPN_SERVICE, DUMP, INTERACT_ACROSS_USERS_FULL, CAMERA, POST_NOTIFICATIONS, USE_BIOMETRIC.

## D. Lỗi bắt buộc sửa (P0): Gemini 404

Triệu chứng: gửi “hello” thì nhận “Gemini 404: Không tìm thấy model ‘gemini-2.5-flash’. Hãy chọn ‘gemini-2.5-flash’ trong BYOK”. Thông báo tự mâu thuẫn và hiển thị như tin nhắn của AI.

Nguyên nhân cần loại trừ lần lượt:

- Model đã bị Google ngừng hoặc đổi tên (không được hardcode tên model).
- Ghép sai tên: API trả về “models/xxx”, nếu app nối thêm “models/” sẽ thành “models/models/xxx”.
- Sai phiên bản endpoint (v1 và v1beta), hoặc tên model có khoảng trắng hay ký tự ẩn.
- API key thuộc project chưa bật Generative Language API.

Yêu cầu:

- ModelRepository gọi GET https://generativelanguage.googleapis.com/v1beta/models bằng header x-goog-api-key (không để key trên URL). Lọc model có supportedGenerationMethods chứa generateContent. Phân trang bằng nextPageToken. Cache 6 giờ.
- Màn chọn model lấy danh sách động theo key của người dùng. Không còn danh sách model viết cứng.
- Model mặc định: model “flash” ổn định mới nhất trong danh sách trả về; người dùng ghi đè được.
- Gặp 404 hoặc 410 với model đang chọn: tự thử lại một lần với model mặc định mới, rồi báo “Model X không còn khả dụng, đã chuyển sang Y”.
- Chat dùng streamGenerateContent?alt=sse để hiện chữ dần.
- Ánh xạ lỗi, mỗi lỗi một câu tiếng Việt riêng: 400 (key hoặc request sai), 401 và 403 (key không hợp lệ hoặc chưa bật API), 404 (model không tồn tại), 429 (hết hạn mức, đọc Retry-After, đếm ngược rồi thử lại), 5xx (exponential backoff, tối đa 3 lần), mất mạng (thông báo riêng).
- Lỗi hiển thị bằng thẻ lỗi riêng (không phải bong bóng AI) có 3 nút: Thử lại, Đổi model, Kiểm tra key. Không bao giờ in key ra log.
- Unit test bằng MockWebServer: danh sách model, lỗi 404, tự chuyển model, lỗi 429.

## E. Kỹ thuật phát hành APK trực tiếp

### E.1 Ký và phiên bản

- Một keystore release duy nhất, không commit lên repo, lưu trong secret của CI. Hướng dẫn người dùng sao lưu keystore ở 2 nơi.
- Đổi applicationId và namespace theo câu trả lời nhóm 1, thống nhất toàn bộ code.
- versionName và versionCode theo mục B.

### E.2 Vệ sinh bản build

- Loại ui-tooling, ui-test-manifest, PreviewActivity khỏi release. App Check debug provider chỉ có trong debug.
- Bật R8 (minify và shrinkResources), thêm ProGuard rules cho Firebase, Room, Shizuku. Dùng ABI splits để mỗi file APK nhỏ hơn (hiện khoảng 34 MB cho bản debug).
- Tắt debuggable, tắt log nhạy cảm, tắt allowBackup nếu dữ liệu có key.

### E.3 Cập nhật trong app

- Kiểm tra bản mới từ một file JSON hoặc GitHub Releases API (version, versionCode, url, sha256, ghi chú).
- Tải bằng WorkManager, xác minh SHA-256 và chứng chỉ ký trùng với app đang chạy, rồi cài bằng PackageInstaller (hệ thống luôn hiện màn xác nhận).
- Có thể ép cập nhật khi phát hiện lỗi nghiêm trọng (minVersionCode).

### E.4 Hướng dẫn người dùng cài từ ngoài Play

- Màn chào lần đầu giải thích: cấp quyền cài app từ nguồn này, và trên Android 13 trở lên một số quyền nhạy cảm (overlay, trợ năng) có thể cần vào cài đặt app chọn “Cho phép cài đặt bị hạn chế”.
- Hướng dẫn xử lý cảnh báo của Play Protect: giải thích vì sao app cần từng quyền, công bố SHA-256 của APK, kiểm tra tệp trên VirusTotal trước khi đăng.
- Chỉ xin quyền khi người dùng bật tính năng cần quyền đó, kèm màn giải thích.

### E.5 Xác minh nhà phát triển của Android

Google đang triển khai yêu cầu: ứng dụng phải được đăng ký bởi nhà phát triển đã xác minh thì mới cài và cập nhật được trên thiết bị Android được chứng nhận. Từ 30/09/2026 áp dụng ở Brazil, Indonesia, Singapore, Thailand; mở rộng toàn cầu từ 2027. Ứng dụng chưa đăng ký vẫn cài được qua ADB hoặc “advanced flow”. Có loại tài khoản “limited distribution” cho học sinh và người làm sở thích, chia sẻ được tối đa 20 thiết bị, không cần giấy tờ hay phí.

Yêu cầu: hướng dẫn tôi từng bước đăng ký tài khoản Android Developer Console, đăng ký package name bằng APK đã ký bằng keystore release, và kiểm tra lại thông tin mới nhất tại developer.android.com/developer-verification trước khi phát hành vì lịch có thể thay đổi.

## F. Bảo mật

- Lưu API key BYOK bằng Android Keystore (AES-GCM) rồi ghi vào DataStore. Bỏ androidx.security-crypto.
- Thay Ed25519Verifier tự viết bằng thư viện đã kiểm chứng (Tink hoặc BouncyCastle; từ API 33 dùng java.security). Không tự cài đặt mật mã.
- Kiểm tra license phía server; client chỉ cache kết quả đã ký và có hạn dùng. Không tin cờ admin lưu ở client; dùng custom claims của Firebase Auth.
- Firestore Security Rules: mặc định từ chối, mỗi người chỉ đọc và ghi dữ liệu của uid mình, bảng admin chỉ cho role admin.
- Rà soát quyền: bỏ DUMP và INTERACT_ACROSS_USERS_FULL nếu không thật sự cần.
- Terminal và Agent: mọi lệnh có RiskLevel; lệnh rủi ro cao hiện hộp xác nhận với nguyên văn lệnh; ghi AuditLog; có danh sách lệnh bị chặn.

## G. AI Hub

Interface AiProvider (listModels, streamChat, countTokens, healthCheck) và các bản triển khai theo câu trả lời nhóm 2: Gemini (BYOK, hoặc qua Firebase AI Logic không cần key), OpenAI-compatible với base URL tùy chỉnh (OpenAI, OpenRouter, Groq, Ollama hoặc LM Studio trong mạng LAN), Anthropic (BYOK).

- Streaming, lưu lịch sử vào Room, nhiều cuộc trò chuyện, đổi tên, ghim, tìm kiếm, xuất Markdown.
- Preset system prompt (Lập trình, Dịch, Tóm tắt, Giải thích) thay cho chip cố định; người dùng tự tạo preset.
- Đính kèm ảnh, file, camera; nhập giọng nói; đọc to câu trả lời.
- Hiển thị Markdown, tô màu code, nút Sao chép và Chia sẻ trên mỗi khối code.
- Chế độ Agent: function calling gọi công cụ nội bộ; quy trình lập kế hoạch, người dùng duyệt, thực thi, báo kết quả.
- Hiển thị token đã dùng; kiểm tra sức khỏe provider.

## H. Cài lồng: Plugin Store

Mục tiêu: người dùng mở tab Cửa hàng, chọn tiện ích, bấm Cài đặt ngay trong app.

Hai nhóm, bốn loại plugin:

- Nhóm 1, plugin tự làm, không cần cài APK:
  - script: chạy trong sandbox (QuickJS), API giới hạn theo quyền khai báo.
  - webapp: mini-app HTML trong WebView sandbox, giao tiếp qua JS bridge có kiểm soát.
  - theme: gói giao diện, font, icon cho chính app.
- Nhóm 2, apk: ứng dụng Android công cụ, tiện ích cài qua Shizuku hoặc PackageInstaller.

manifest.json của mỗi plugin:

```json
{
  "id": "vn.vuz.plugin.qr-pro",
  "name": "QR Pro",
  "version": "1.2.0",
  "type": "script",
  "minHostVersion": "1.0.0",
  "permissions": ["camera", "storage.own"],
  "entry": "main.js",
  "sha256": "...",
  "signerCertSha256": "...",
  "signature": "...",
  "changelog": "..."
}
```

Luồng chung:

- Danh mục plugin có chữ ký Ed25519, chỉ chấp nhận nguồn trong danh sách cho phép của bạn.
- Tải bằng WorkManager: tiến trình, tạm dừng và tiếp tục, tự thử lại khi mất mạng.
- Xác minh SHA-256 và chữ ký trước khi cài. Sai thì xóa file và báo lỗi.
- Hộp thoại liệt kê quyền plugin yêu cầu; người dùng đồng ý mới tiếp tục.
- Cập nhật (huy hiệu bản mới), gỡ, khôi phục phiên bản trước, công tắc thu hồi từ xa (kill switch).
- Lưu trạng thái trong PluginEntity (id, version, type, trạng thái, thời điểm cài, hash).

Cài APK qua Shizuku:

- Kiểm tra Shizuku.pingBinder(). Nếu chưa chạy, hiện hướng dẫn bật (Wireless debugging, và phải chạy lại sau mỗi lần khởi động máy). Xin quyền bằng Shizuku.requestPermission() khi người dùng chủ động bật tính năng.
- Chỉ cài im lặng những APK có trong danh mục đã ký: khớp SHA-256 và chứng chỉ ký (signerCertSha256) trong manifest. Dùng cách cài do tài liệu Shizuku-API khuyến nghị hiện hành; kiểm tra tài liệu trước khi code, không dùng API bị ẩn hay đã gỡ.
- APK ngoài danh mục (người dùng tự chọn file) chỉ được cài qua PackageInstaller với màn xác nhận của hệ thống, không bao giờ cài im lặng.
- Máy không có Shizuku: tự động dùng PackageInstaller, khai báo REQUEST_INSTALL_PACKAGES, kiểm tra canRequestPackageInstalls() và đưa người dùng tới trang cấp quyền nếu thiếu.
- Hiển thị lỗi rõ ràng khi hệ thống từ chối (ví dụ APK nhắm API quá thấp, xung đột chữ ký, thiếu dung lượng).
- Mọi lần cài đều ghi AuditLog.

Giao diện: tab Cửa hàng (tìm kiếm, danh mục, nổi bật), trang chi tiết (ảnh, mô tả, quyền, nhật ký thay đổi), tab Đã cài (cập nhật hàng loạt), thẻ tiến trình khi tải và cài.

Môi trường ảo hóa chạy app song song kiểu container: không làm ở v1.

## I. Công cụ hằng ngày

Làm theo câu trả lời nhóm 4. Giữ dữ liệu hiện có (Room có migration). Mỗi công cụ có đủ 4 trạng thái: loading, empty, error, content. Quyền chỉ xin khi dùng công cụ cần quyền đó.

## J. License và thu phí

- Gói, giá, tính năng khóa theo câu trả lời nhóm 5. Bảng LicensePlan, UserLicense, ActivationCode, PaymentRequest dùng lại và bổ sung.
- Luồng: người dùng chọn gói, gửi PaymentRequest (kèm nội dung chuyển khoản), admin duyệt trên trang quản trị, server cấp license đã ký (Ed25519), app xác minh chữ ký và lưu cache có hạn.
- Nhập mã kích hoạt: server kiểm tra, đánh dấu đã dùng, trả license đã ký. Chống dùng lại mã.
- Gắn license với tối đa N thiết bị bằng định danh đã băm (không thu thập định danh nhạy cảm). Cho phép thu hồi và đổi thiết bị.
- Chế độ offline có thời hạn; hết hạn thì giảm về Free, không xóa dữ liệu người dùng.
- Không tin cờ Pro lưu ở client. Chấp nhận rằng chống bẻ khóa tuyệt đối là không thể; mục tiêu là làm khó và phát hiện.
- App không tự xử lý tiền; chỉ ghi nhận yêu cầu và mã.
- Có màn Điều khoản sử dụng, Chính sách riêng tư, Liên hệ hỗ trợ trong app.

## K. Giao diện và trải nghiệm

- Token màu và chữ, dark mặc định, tùy chọn dynamic color. Giữ phong cách cyber tối hiện có.
- Chuyển toàn bộ chuỗi (VuzStrings) sang strings.xml, có vi và en.
- Vùng chạm tối thiểu 48dp, TalkBack, tương phản đủ chuẩn.
- Edge-to-edge, predictive back, imePadding để ô nhập luôn nằm trên bàn phím; hàng chip gợi ý cuộn ngang mượt.
- Thích ứng máy tính bảng và màn hình gập (WindowSizeClass).

## L. Chất lượng

- Unit test cho ViewModel, Repository, bộ xác minh chữ ký và hash; UI test cho luồng chat, luồng cài plugin, luồng nhập mã license.
- CI (GitHub Actions): lint, detekt, test, assembleRelease, ký APK, tính SHA-256, đính kèm vào Release.
- Crashlytics và analytics chỉ khi người dùng đồng ý.
- Test trên ít nhất 3 máy thật hoặc emulator ở các mức Android khác nhau, gồm một máy có Shizuku và một máy không có.

## M. Lộ trình v1.0.0 theo cổng

Làm tuần tự. Hết mỗi cổng phải build, cài thử và được tôi xác nhận trước khi sang cổng kế.

Cổng 1, nền tảng và chat AI ổn định (mục D, E.1, E.2, F, G, K):

- Gửi “hello” bằng key hợp lệ nhận phản hồi streaming.
- Model bị gỡ thì app tự chuyển và báo rõ ràng.
- Bản release không còn thành phần debug, đã bật R8, header hiển thị v1.0.0.

Cổng 2, license và thu phí (mục J):

- Nhập mã kích hoạt hợp lệ mở khóa Pro; mã dùng lại bị từ chối.
- Sửa cờ Pro ở client không mở khóa được tính năng.
- Hết hạn hoặc hết thời gian offline thì giảm về Free đúng như thiết kế.

Cổng 3, cửa hàng plugin và cài lồng (mục H):

- Cài, cập nhật, gỡ một plugin theme, một webapp và một apk.
- Plugin sai hash hoặc sai chữ ký bị từ chối.
- Máy có Shizuku cài im lặng được APK trong danh mục; máy không có Shizuku vẫn cài được qua màn xác nhận.

Cổng 4, công cụ hằng ngày và hoàn thiện phát hành (mục E.3 đến E.5, I, L):

- Các công cụ đã chọn chạy đủ 4 trạng thái; widget hoạt động.
- Cập nhật trong app hoạt động, có hướng dẫn cài từ ngoài Play.
- CI xanh, có Release kèm SHA-256, đã đăng ký package name theo mục E.5.

## N. Quy tắc làm việc cho AI

- Luôn tuân thủ mục A: hỏi kỹ, chờ trả lời, rồi mới làm. Chỉ làm đúng một cổng mỗi lượt.
- Cuối mỗi lượt liệt kê file đã sửa, cách chạy test, việc còn lại.
- Không dùng API đã deprecated; kiểm tra phiên bản thư viện mới nhất trước khi thêm.
- Không hardcode bí mật (key, token, keystore), không ghi key vào log hay Firestore dạng thô.
- Không thu thập dữ liệu ẩn, không vượt cơ chế bảo mật của hệ điều hành.
- Comment tiếng Việt cho logic phức tạp; commit nhỏ, thông điệp rõ.
- Không phá dữ liệu hiện có: mọi thay đổi schema phải có migration và test.
- Tuân thủ phần “Ngoài phạm vi” ở mục B.
