# Danh mục 150 tính năng Vuz Tool (`F001–F150`)

> Tài liệu chuẩn hóa danh mục `F001–F150` cho ứng dụng **Vz Tool (Vuz Tool)** (Android Kotlin/Compose + Termux/Local Backend).  
> Ký hiệu mức ưu tiên: `[N]` Bắt buộc / Nền tảng (`Must Have`), `[S]` Nên có (`Should Have`), `[D]` Mở rộng (`Deferred / Nice to Have`).

---

## Nhóm A — Bảo mật lõi & Quyền riêng tư (`F001–F010`)
- **F001** `[N]` Xác thực gói Pro/License thuần qua phong bì chữ ký số **Ed25519** (`VerifiedLicenseEnvelope`), kiểm tra hạn dùng, ràng buộc thiết bị (`<= 2` SHA-256 device hash) và chống tua ngược đồng hồ.
- **F002** `[N]` Cô lập bảng quản trị/cấp phép trong Room (`activation_codes`, `payment_requests`, `campaigns`, `license_plans`, `user_licenses`) chỉ làm bộ nhớ đệm hiển thị; không cấp Pro cục bộ hoặc tự phát hành mã offline.
- **F003** `[N]` Bảo vệ Deep Link `vuztool://bridge` (`BROWSABLE`): allowlist hành động, kiểm tra chặt kiểu/độ dài/ký tự tham số, chặn double percent-encoding (`%25`), chặn shell/URL/path, khóa sau App Lock và bắt buộc màn hình xác nhận người dùng.
- **F004** `[N]` Firebase App Check chuẩn môi trường: bản Release bắt buộc dùng `PlayIntegrityAppCheckProviderFactory`, bản Debug dùng `DebugAppCheckProviderFactory`.
- **F005** `[N]` Phát hiện môi trường Root/Hook/giả lập, cảnh báo người dùng và hạ cấp tác vụ nhạy cảm khi cần.
- **F006** `[N]` Khóa ứng dụng (App Lock) bằng PIN `scrypt` + Sinh trắc học (`BiometricPrompt`), tự khóa theo timeout nền và bật `FLAG_SECURE` cho màn hình nhạy cảm.
- **F007** `[N]` Nhật ký kiểm toán (Audit Log) liên chuỗi băm SHA-256 (`prevHash` → `hash`) chống sửa lén, hỗ trợ xem, kiểm tra toàn vẹn và xuất báo cáo.
- **F008** `[S]` Điểm sức khỏe bảo mật (Security Health Score) chấm điểm cấu hình thiết bị, App Lock, Keystore và kênh kết nối.
- **F009** `[S]` Quản lý & xoay vòng API Key / Local Session Token an toàn (mã hóa AES-256-GCM qua Android Keystore).
- **F010** `[S]` Ghim chứng chỉ TLS (`CertificatePinner` qua `BuildConfig.BACKEND_CERT_PINS`) & chặn HTTP công cộng (`10.0.2.2` chỉ cho Debug).

## Nhóm B — Termux Bridge & Local Server (`F011–F020`)
- **F011** `[N]` Kiểm tra chữ ký APK Termux (`SignatureMismatch`) & cảnh báo lệch chữ ký khi cập nhật OTA.
- **F012** `[N]` Cảnh báo bản Termux cũ từ Google Play Store, hướng dẫn chuyển sang bản GitHub Releases / F-Droid.
- **F013** `[N]` Termux Doctor: kiểm tra theo thứ tự `com.termux`, quyền `RUN_COMMAND`, `allow-external-apps=true`, Python 3, Local Server (`/api/health` + `/api/termux/doctor`), và Shizuku.
- **F014** `[N]` Local Server `127.0.0.1:8787` (`vuz_server.py` / `vuz_backend`) xác thực token ngẫu nhiên theo phiên + `X-Vuz-Nonce` chống replay + `X-Vuz-Timestamp` (±60s) + HMAC hằng thời gian + `X-Vuz-Device-Id` + giới hạn tần suất + tắt CORS.
- **F015** `[S]` Hướng dẫn cài đặt tiện ích bổ sung Termux (Termux:Boot) và khởi động nền dịch vụ cục bộ.
- **F016** `[S]` Hỗ trợ kiểm tra & gọi tác vụ Termux:API khi người dùng cấp quyền.
- **F017** `[S]` Gợi ý shortcut Termux:Widget cho lệnh chuẩn hóa an toàn.
- **F018** `[S]` Quản lý nhiều phiên thực thi lệnh Termux kèm stream `stdout`/`stderr` thời gian thực qua SSE.
- **F019** `[S]` Trình cài đặt nhanh môi trường phát triển (Python/Node/Git check) qua hộp thoại xác nhận.
- **F020** `[D]` Trình xem workspace an toàn chỉ đọc (giới hạn trong thư mục hợp lệ, chặn symlink thoát workspace).

## Nhóm C — Policy Engine (`F021–F030`)
- **F021** `[N]` Allowlist lệnh cơ sở & nguyên tắc **mặc định TỪ CHỐI (default-deny)** cho lệnh lạ; Blocklist là lớp phòng thủ phụ.
- **F022** `[N]` Bộ phân tích shell an toàn: chặn ghép lệnh (`;`, `&&`, `||`, `|`), command substitution (`$()`, backtick), chuyển hướng (`>`, `<`) và newline injection.
- **F023** `[N]` Chuẩn hóa lệnh trước khi so khớp: loại bỏ ký tự điều khiển / zero-width Unicode, giải mã percent/hex/base64 hiển thị (`echo ... | base64 -d`), chặn mở rộng biến (`$VAR`, `${VAR}`) kể cả trong dấu nháy kép.
- **F024** `[N]` Chặn traversal (`..`), đường dẫn tuyệt đối thoát workspace, symlink nhạy cảm và các thư mục nhạy cảm (`~/.ssh`, `~/.gnupg`, `~/.aws`, `~/.kube`, file token).
- **F025** `[N]` Bộ test Policy >= 150 ca (hợp lệ, nguy hiểm, bị che giấu) + fuzz test cho parser chạy tự động trong CI.
- **F026** `[S]` Hồ sơ chính sách (`Policy Profiles`: Strict / Balanced / Developer) với ngưỡng T0–T3 rõ ràng.
- **F027** `[S]` Chế độ chạy thử (`Dry-run`) kiểm tra tầng rủi ro & giải thích lý do trước khi thực thi thật.
- **F028** `[S]` Giải thích rủi ro tiếng Việt/Anh dễ hiểu cho từng mức T0 (Chỉ đọc) → T3 (Bị chặn).
- **F029** `[S]` Cấp quyền tạm thời có thời hạn cho tác vụ T2 đã được người dùng phê duyệt thủ công.
- **F030** `[D]` Chính sách ký số (`Signed Policy-as-Code`) đồng bộ từ cấu hình từ xa đáng tin cậy.

## Nhóm D — Agent Mode (`F031–F040`)
- **F031** `[N]` Giới hạn cứng mỗi phiên Agent: số bước tối đa (`maxSteps`), thời gian (`maxWallClockMs`), dung lượng output (`maxOutputBytes`), tổng token (`maxTokens`) và chi phí ước tính (`maxEstimatedCostUsd`); chạm ngưỡng phải tạm dừng và hỏi người dùng.
- **F032** `[N]` Bộ xác minh thực (`Verifier`) kiểm tra tiêu chí thành công (`success_criteria`) độc lập sau mỗi bước, không tin cờ tự đánh giá của AI.
- **F033** `[N]` Tầng rủi ro hiệu lực do `ToolRegistry` quy định (`minRiskTier`), tự động bỏ qua mức rủi ro AI tự khai nếu thấp hơn.
- **F034** `[N]` Nút **Dừng ngay** hủy coroutine tiến trình Agent, gửi `/api/termux/stop` hủy tiến trình con, và chuyển trạng thái rõ ràng (`ABORTED`).
- **F035** `[S]` Nhật ký phiên Agent liên chuỗi băm SHA-256 hỗ trợ tua lại (Session Replay) và xuất báo cáo Markdown.
- **F036** `[S]` Điểm kiểm tra & khôi phục (`Checkpoint / Rollback`) cho bước tác động cấu hình có thể hoàn tác.
- **F037** `[S]` Khôi phục phiên làm việc dở dang khi app khởi động lại hoặc chuyển tab.
- **F038** `[S]` Thư viện mẫu Agent (Chẩn đoán mạng, Kiểm tra bảo mật thiết bị, Tóm tắt nhật ký).
- **F039** `[D]` Cơ chế đa vai trò có quyền phủ quyết (Planner / Critic / Verifier veto).
- **F040** `[D]` Chế độ giải thích kế hoạch trước khi hành động (`Explain-then-Act`) chi tiết từng bước.

## Nhóm E — Hệ sinh thái AI & Suy luận cục bộ (`F041–F050`)
- **F041** `[N]` Hỗ trợ đa nhà cung cấp AI (Firebase AI Logic mặc định, Gemini BYOK, OpenAI-compatible, Local Ollama) với cơ chế fallback khi lỗi/hạn mức.
- **F042** `[N]` Kiểm soát hạn mức token/lượt miễn phí hàng ngày & ngân sách ước tính hàng tháng.
- **F043** `[S]` Kết nối suy luận cục bộ (`Ollama` / `llama.cpp` GGUF qua loopback `127.0.0.1`).
- **F044** `[S]` Gợi ý model phù hợp theo RAM/CPU thiết bị & đo tốc độ phản hồi cơ bản.
- **F045** `[S]` Tương thích chuẩn API OpenAI cục bộ (`/v1/chat/completions`, `/v1/models`).
- **F046** `[S]` Chuyển giọng nói thành văn bản (STT) & đọc phản hồi (TTS) trên thiết bị.
- **F047** `[S]` Thư viện Prompt cài sẵn & Prompt tùy chỉnh theo ngữ cảnh.
- **F048** `[S]` Tra cứu ngữ cảnh nội bộ (Notes/Tools context RAG nhẹ).
- **F049** `[D]` Tự động tóm tắt hội thoại dài để tiết kiệm ngữ cảnh/token.
- **F050** `[D]` Chế độ thuần Offline (`Offline-only No-Cloud`) chặn mọi gọi AI đám mây.

## Nhóm F — Mạng & VPN Tường lửa nội bộ (`F051–F060`)
- **F051** `[N]` Network Doctor: kiểm tra trạng thái mạng, loại kết nối (Wi-Fi/Cellular/VPN), tính hợp lệ Internet & trạng thái Local Server.
- **F052** `[S]` Tường lửa `VpnService` nội bộ kiểm soát lưu lượng theo từng ứng dụng (không gửi dữ liệu ra máy chủ ngoài).
- **F053** `[S]` Luật chặn theo tên miền / địa chỉ IP tùy chỉnh.
- **F054** `[S]` Quy tắc lọc mạng theo khung giờ (Focus / Night mode).
- **F055** `[S]` Danh sách chặn quảng cáo & tracker cục bộ.
- **F056** `[S]` Kiểm tra & hỗ trợ DNS mã hóa (DoH / DoT / Private DNS diagnostics).
- **F057** `[S]` Nhật ký truy vấn DNS có tìm kiếm lọc theo domain/ứng dụng.
- **F058** `[S]` Cảnh báo vượt rào DNS (`DNS Bypass` / rò rỉ truy vấn).
- **F059** `[S]` Chặn HTTP:80 thuần hoặc tiết kiệm dữ liệu trên mạng di động.
- **F060** `[D]` Ghi/xuất gói tin tóm tắt cục bộ (`Local PCAP summary`) phục vụ gỡ lỗi mạng.

## Nhóm G — Tự động hóa & Workflow Engine (`F061–F070`)
- **F061** `[N]` Bộ máy Workflow đa bước tuần tự với cơ chế **tạm dừng chờ duyệt (T2+ Approval)** cho bước có rủi ro cao.
- **F062** `[S]` Bộ kích hoạt Workflow: Thủ công, Lịch định kỳ (`WorkManager`), Khởi động app, Đổi Wi-Fi/Sạc pin.
- **F063** `[S]` Trình dựng quy trình trực quan dạng danh sách bước & trạng thái chạy thực tế.
- **F064** `[S]` Thư viện mẫu Workflow (Morning Brief, Backup nhắc lịch, Kiểm tra an toàn định kỳ).
- **F065** `[S]` Truyền biến đầu ra giữa các bước (`contextOutputs`), thử lại khi lỗi.
- **F066** `[S]` Tích hợp gọi nhanh từ bên ngoài qua Intent/Bridge token hợp lệ.
- **F067** `[S]` Kích hoạt Workflow từ Widget, Share Sheet hoặc Bot Webhook đã ghép nối.
- **F068** `[S]` Kiểm tra tính toàn vẹn JSON Workflow (declarative only, không chạy mã thực thi động DCL).
- **F069** `[D]` Chuyển mô tả tiếng Việt tự nhiên thành bản nháp Workflow.
- **F070** `[D]` Trình giả lập chạy thử Workflow (`Dry-run Simulator`).

## Nhóm H — Kho bí mật & An toàn dữ liệu (`F071–F080`)
- **F071** `[N]` Kho bí mật (`Vault`) mã hóa AES-256-GCM bằng khóa Android Keystore, giới hạn thử sai & khóa theo App Lock.
- **F072** `[S]` Kiểm tra độ mạnh mật khẩu & phát hiện mật khẩu yếu/rò rỉ theo chuẩn k-anonymity (SHA-1 prefix).
- **F073** `[S]` Trình tạo mã 2FA TOTP & đọc/nhập chuẩn `otpauth://`.
- **F074** `[S]` Lưu trữ ghi chú khóa SSH/GPG an toàn trong Keystore Vault (tách khỏi thư mục nhạy cảm shell).
- **F075** `[S]` Tự động xóa bộ nhớ tạm (Auto-clear Clipboard) sau khi sao chép bí mật/mã khôi phục.
- **F076** `[S]` Quét phát hiện bí mật/API Key (`Secret Scanner`) trước khi gửi nội dung cho AI.
- **F077** `[S]` Tùy chọn bảo vệ bổ sung & ẩn dữ liệu nhạy cảm trên Widget/trình đa nhiệm (`FLAG_SECURE`).
- **F078** `[S]` Bảng điều khiển quyền riêng tư: xuất toàn bộ dữ liệu cá nhân JSON & xóa vĩnh viễn tài khoản + dữ liệu 1 chạm.
- **F079** `[D]` Tự động ẩn danh PII (`auto-redact PII`) trước khi gọi AI đám mây.
- **F080** `[D]` Chia sẻ ghi chú mã hóa 1 lần qua mã QR cục bộ.

## Nhóm I — Công cụ Lập trình & Mạng (`F081–F090`)
- **F081** `[S]` Bộ chuyển đổi định dạng (JSON/YAML/Base64/Hex/URL), băm (SHA-256/512), UUID, Timestamp.
- **F082** `[S]` Giải mã JWT cục bộ kèm cảnh báo bảo mật chữ ký (không mặc định tin payload chưa xác thực).
- **F083** `[S]` Kiểm thử Regex trực tiếp & giải thích biểu thức với AI.
- **F084** `[S]` Quét mạng LAN / mDNS & gửi gói Wake-on-LAN (WoL).
- **F085** `[S]` Ping, Traceroute/Hop check, Whois, kiểm tra chứng chỉ TLS & HTTP header.
- **F086** `[S]` Quản lý phiên bản kết nối SSH nhẹ / cấu hình host nhanh qua Termux an toàn.
- **F087** `[S]` Trình soạn thảo mã/văn bản nhanh hỗ trợ định dạng cơ bản.
- **F088** `[S]` Thao tác Git đọc trạng thái nhanh qua bộ lọc Policy an toàn.
- **F089** `[D]` Gom nhóm & phân cụm nhật ký lỗi (`Log Clustering`).
- **F090** `[D]` Phân tích thông tin APK đã cài chỉ đọc (quyền, chữ ký SHA-256, SDK target).

## Nhóm J — Năng suất cá nhân & Glance Widgets (`F091–F100`)
- **F091** `[S]` Quản lý Việc cần làm (To-Do) với ưu tiên, hạn hoàn thành & đồng bộ đám mây tùy chọn.
- **F092** `[S]` Ghi chú Markdown có ghim, lưu trữ, mã hóa ghi chú riêng tư & giải quyết xung đột.
- **F093** `[S]` Đồng hồ tập trung Pomodoro với nhật ký phiên học/làm việc.
- **F094** `[S]` Theo dõi Thu/Chi cá nhân kèm thống kê ngân sách tháng & xuất CSV.
- **F095** `[S]` Nhập nhanh bằng giọng nói / hộp thoại tạo nhanh & xử lý nội dung được Share tới app.
- **F096** `[S]` Bộ Glance Widgets màn hình chính (To-Do, Pomodoro, Trạng thái mạng, Lối tắt nhanh) ẩn dữ liệu & chặn thao tác khi bật App Lock.
- **F097** `[S]` Nhắc việc cục bộ (`Notification` / `ReminderNotifier`) cho To-Do đúng hạn.
- **F098** `[D]` Bản tin tổng hợp buổi sáng (`Morning Digest`).
- **F099** `[D]` Nhật ký phát triển hằng ngày (`Dev Journal`).
- **F100** `[S]` Nhập/xuất dữ liệu cá nhân chuẩn JSON/CSV/Markdown.

## Nhóm K — Quản trị Thiết bị & Shizuku (`F101–F110`)
- **F101** `[S]` HUD nổi (`FloatingHudService`) theo dõi thông số hệ thống gọn nhẹ khi cấp quyền overlay.
- **F102** `[S]` Quản lý ứng dụng qua Shizuku/ADB với xác nhận từng thao tác có tác động.
- **F103** `[S]` Theo dõi thông tin pin & mức tiêu thụ cơ bản trên thiết bị.
- **F104** `[S]` Dọn bộ nhớ đệm (App Cache) nội bộ & kiểm tra dung lượng lưu trữ an toàn.
- **F105** `[S]` Theo dõi quyền hệ thống đang cấp & lịch sử kiểm tra đặc quyền.
- **F106** `[S]` Kiểm tra mức bản vá bảo mật Android (`Security Patch Level`) & cấu hình thiết bị.
- **F107** `[S]` Hồ sơ ngữ cảnh sử dụng (Work / Dev / Focus) điều chỉnh hiển thị & công cụ.
- **F108** `[S]` Hỗ trợ cập nhật/cài đặt APK an toàn (xác minh SHA-256 & kiểm tra lệch chữ ký).
- **F109** `[S]` Kiểm tra trạng thái cập nhật môi trường Termux & Shizuku.
- **F110** `[D]` Trung tâm giám sát an ninh bỏ túi (`Pocket SOC`).

## Nhóm L — Plugin Sandbox & Hệ sinh thái (`F111–F120`)
- **F111** `[N]` Manifest khai báo năng lực (`Capability Manifest`) & lưu quyền đã duyệt trong `plugin_capability_grants`; từ chối plugin không đủ quyền hoặc bị thu hồi.
- **F112** `[S]` Xác minh chữ ký Ed25519 cho danh mục Plugin & kiểm tra danh sách thu hồi (Revocation).
- **F113** `[S]` Khung thực thi Plugin khai báo JSON thuần (`Declarative` / `PluginSandboxEnforcer`), tuân thủ Google Play — không tải mã thực thi động (`.dex`/`.jar`/`.so`).
- **F114** `[S]` Cửa hàng Plugin nội bộ tải qua HTTPS & hiển thị tiến độ WorkManager.
- **F115** `[S]` Mẫu & lược đồ Plugin chuẩn cho nhà phát triển tự định nghĩa pipeline HTTP/Tool an toàn.
- **F116** `[S]` Hỗ trợ tích hợp lệnh/tool chuẩn hóa đi qua PolicyEngine & Sandbox.
- **F117** `[S]` Gói giao diện & chế độ hiển thị tùy chỉnh (`Theme Pack` & `Normal/Developer Mode`).
- **F118** `[S]` Kết nối Bot Webhook (Telegram/Discord) có xác thực token lưu trong Encrypted Prefs/Keystore.
- **F119** `[D]` Trình kiểm tra an toàn định nghĩa Plugin bằng AI trước khi cài.
- **F120** `[D]` Sổ tay vận hành cộng đồng (`Community Runbooks`).

## Nhóm M — Trải nghiệm người dùng & Khả năng tiếp cận (`F121–F130`)
- **F121** `[N]` Điều hướng chính 4 điểm rõ ràng (`Trang chủ / Công cụ / AI Hub / Hồ sơ` + `NavigationRail` trên màn hình lớn) phù hợp cả người dùng phổ thông và lập trình viên.
- **F122** `[S]` Bảng lệnh toàn cục (`Command Palette`, phím tắt `Ctrl+K` / nút tìm nhanh) tìm công cụ, chuyển màn hình & chạy tác vụ nhanh.
- **F123** `[S]` Giao diện Material 3 hỗ trợ Dynamic Color, Edge-to-Edge `WindowInsets` & Predictive Back.
- **F124** `[S]` Hướng dẫn làm quen theo vai trò (`Onboarding`) & chọn chế độ Cơ bản / Nhà phát triển.
- **F125** `[S]` Trạng thái trống có hướng dẫn hành động tiếp theo cho người mới.
- **F126** `[S]` Phân cấp rủi ro T0–T3 đồng nhất bằng màu sắc, nhãn chữ và phản hồi rõ ràng.
- **F127** `[S]` Khả năng tiếp cận: `contentDescription` đầy đủ, vùng chạm tối thiểu `48dp`, hỗ trợ TalkBack & co giãn chữ.
- **F128** `[S]` Bố cục thích ứng OLED Dark, Tablet và thiết bị gập (`WindowSizeClass` / `widthIn(max = ...)`).
- **F129** `[S]` Thông báo hệ thống phân loại rõ (`INFO`, `UPDATE`, `SECURITY`, `PROMO`).
- **F130** `[D]` Chế độ học nhanh (`Learn Mode`) giải thích khái niệm bảo mật & mạng khi dùng công cụ.

## Nhóm N — Sao lưu E2E, Đồng bộ & Cấp phép (`F131–F140`)
- **F131** `[N]` Sao lưu mã hóa đầu-cuối (E2E Backup dùng Argon2id/PBKDF2 + AES-256-GCM) và kiểm thử khôi phục toàn vẹn dữ liệu.
- **F132** `[S]` Tùy chọn xuất/nhập bản sao lưu E2E qua bộ chọn tệp an toàn (SAF, không xin quyền storage rộng).
- **F133** `[S]` Đồng bộ đám mây Firebase Firestore có giải quyết xung đột (`conflictServerJson`) & đăng nhập Google Credential Manager.
- **F134** `[N]` Kiểm thử nâng cấp cơ sở dữ liệu liên tiếp qua toàn bộ lịch sử phiên bản (v1 → v7) không mất dữ liệu.
- **F135** `[S]` Kích hoạt Pro qua Web Admin + đồng bộ trạng thái thanh toán VietQR / Momo / Activation Code trực tuyến.
- **F136** `[S]` Quản lý tối đa 2 thiết bị ràng buộc (`SHA-256`) và đặt lại thiết bị trên Web Admin.
- **F137** `[S]` Hiển thị rõ thời hạn sử dụng offline còn lại (tối đa 7 ngày / 168 giờ) trên màn hình Giấy phép.
- **F138** `[S]` Remote Config & Kill Switch có chữ ký số Ed25519.
- **F139** `[S]` Bảng so sánh minh bạch quyền lợi Free vs Pro ngay trong ứng dụng.
- **F140** `[D]` Chia sẻ không gian làm việc nhóm/gia đình (`Team/Family Sharing`).

## Nhóm O — CI/CD, Chất lượng & Tuân thủ Google Play (`F141–F150`)
- **F141** `[N]` Quy trình CI GitHub Actions chạy tự động `lintDebug`, Unit/Robolectric tests, Policy 150+ ca + fuzz test, Migration v1→v7, và Python `unittest`.
- **F142** `[N]` Cấu hình Room `exportSchema = true`, đầy đủ `MIGRATION_*`, tuyệt đối không dùng `fallbackToDestructiveMigration()`.
- **F143** `[S]` Tối ưu kích thước APK phát hành (R8/ProGuard `isMinifyEnabled = true`, `isShrinkResources = true`, ABI splits).
- **F144** `[S]` Ghi nhận thông tin hỗ trợ & chẩn đoán ẩn danh dữ liệu nhạy cảm (`VuzLogger`, không ghi token/email/UID ra Release log).
- **F145** `[S]` Cấu hình email hỗ trợ tách biệt qua `BuildConfig.SUPPORT_EMAIL`, không hardcode email cá nhân trong mã nguồn.
- **F146** `[S]` Tuân thủ tiết kiệm pin cho dịch vụ nền & WorkManager (`DATA_SAVER` & `AUTO_SYNC` toggle).
- **F147** `[S]` Tài liệu tính năng, trạng thái triển khai thực tế (`VZ_FEATURES.md`, `FEATURE_STATUS.md`) và hướng dẫn phát hành.
- **F148** `[S]` Minh bạch quyền riêng tư, điều khoản hoàn tiền, giải thích quyền hệ thống & tuân thủ Nghị định 13/2023/NĐ-CP.
- **F149** `[S]` Phát hành GitHub Releases kèm `SHA256SUMS.txt` & manifest `update.json` xác thực OTA.
- **F150** `[D]` Tự kiểm toán bảo mật định kỳ (`Self Security Audit`) tổng hợp từ các bài kiểm thử tự động trong dự án.
