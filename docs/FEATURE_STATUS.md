# Trạng thái triển khai 150 tính năng & Xác minh bảo mật (`F001–F150`)

> **Phạm vi kiểm tra:** Đối chiếu trực tiếp với mã nguồn trong `app/src/`, `vuz-backend/`, `gradle/`, `.github/workflows/build-apk.yml` sau đợt siết bảo mật hậu bản code 35 (11 hạng mục).  
> **Quy ước trạng thái:**  
> - `Đã có`: Đã cài đặt đầy đủ logic lõi, giao diện/luồng gọi và kiểm thử liên quan.  
> - `Một phần`: Đã có nền tảng/API hoặc một phần luồng xử lý, còn phần nâng cao hoặc tích hợp UI phụ chưa hoàn thiện hết mô tả mở rộng.  
> - `Chưa có`: Thuộc nhóm mở rộng/chưa triển khai trong mã nguồn hiện tại.

---

## Phần 1 — Xác minh 11 hạng mục bảo mật sau bản code 35

| # | Hạng mục bảo mật | Trạng thái | Tệp triển khai & Kiểm thử liên quan |
|---|---|---|---|
| 1 | **Deep Link `vuztool://bridge` (`BROWSABLE`)** | `Đã đóng` | `PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest` (allowlist `ALLOWED_BRIDGE_ACTIONS`, kiểm tra độ dài/regex/forbidden keys/timestamp ±15m/chặn `%25` & đường dẫn/shell); `MainActivity.kt` khóa sau `isAppLocked` & bắt buộc hộp thoại xác nhận người dùng; Test: `BridgeDeepLinkSecurityTest.kt`, `TermuxBridgeAndNetworkDiagTest.kt` |
| 2 | **Local Server `vuz_server.py` (`127.0.0.1:8787`)** | `Đã đóng` | `vuz-backend/vuz_backend/app.py` (`_LocalServerAuth`, `X-Vuz-Session-Token` ngẫu nhiên 32B/phiên + TTL, `X-Vuz-Nonce` chống replay, `X-Vuz-Timestamp` ±60s, `hmac.compare_digest`, `X-Vuz-Device-Id`, rate limit, CORS vô hiệu hóa hoàn toàn); `vuz_server.py` từ chối bind non-loopback; Test: `vuz-backend/tests/test_local_server_security.py` |
| 3 | **Policy Engine (Android & Python)** | `Đã đóng` | `PolicyEngine.kt` & `vuz-backend/vuz_backend/termux_bridge.py`: chuẩn hóa trước so khớp (strip control/zero-width, decode hex/base64/percent), chặn biến `$...` kể cả trong ngoặc kép, chặn nối lệnh, chặn symlink/`..`/thoát workspace/`~/.ssh`/`~/.gnupg`/file token, **mặc định TỪ CHỐI** lệnh lạ; Test: `PolicyEngine100CasesTest.kt` (>=150 ca + fuzz 250 lượt), `vuz-backend/tests/test_termux_bridge.py` |
| 4 | **Agent Mode (Giới hạn, Verifier, Risk Floor, Stop, Audit Hash)** | `Đã đóng` | `AgentModeEngine.kt` (`AgentSessionLimits`, `AgentToolRegistry.minRiskTier`, `verifyStepWithCriteria`, `AuditHashChain` SHA-256, `toMarkdown`), `VuzRepository.kt` (hủy Job + gọi `/api/termux/stop` + `ABORTED`), `AgentPlanTimelineCard.kt`, `AiAssistantScreen.kt`; Test: `AgentModeVerificationTest.kt` |
| 5 | **License & Cô lập bảng Admin trong Room** | `Đã đóng` | `VuzRepository.kt` (`evaluateLicense`, `isProFeatureUnlocked` chỉ tin `VerifiedLicenseEnvelope` Ed25519 lưu mã hóa trong `AppPreferences`), loại bỏ hoàn toàn tự cấp code offline/admin local Pro/bypass `role != USER`; `VuzDatabase.kt` giữ bảng Room làm cache; Test: `LicenseHardeningSecurityTest.kt`, `Gate2LicenseAndSecurityTest.kt` |
| 6 | **Share Target (`ShareTargetHandler.kt`)** | `Đã đóng` | `ShareTargetHandler.kt`: bọc `<UNTRUSTED_DATA>` qua `AgentModeEngine.wrapUntrustedData`, giới hạn ảnh 10 MB + kiểm tra magic bytes (JPEG/PNG/GIF/WEBP/BMP), không xin `persistableUriPermission`; Test: `ShareTargetSecurityTest.kt`, `ShareTargetTest.kt` |
| 7 | **App Check chuẩn Release/Debug** | `Đã đóng` | `app/build.gradle.kts` (`releaseImplementation(libs.firebase.appcheck.playintegrity)`, `debugImplementation(libs.firebase.appcheck.debug)`), `app/src/release/.../AppCheckProviderInstaller.kt` dùng `PlayIntegrityAppCheckProviderFactory` |
| 8 | **Room Migrations & CI Gate** | `Đã đóng` | `VuzDatabase.kt` (`version = 7`, `exportSchema = true`, `MIGRATION_1_2`..`MIGRATION_6_7`, không có `fallbackToDestructiveMigration()`), `.github/workflows/build-apk.yml`; Test: `RoomMigrationFullHistoryTest.kt`, `Migration5To6Test.kt`, `MigrationAndByokTest.kt` |
| 9 | **Glance Widgets & App Lock** | `Đã đóng` | `AppPreferences.kt` (`scrypt` PIN + timeout), `MainActivity.kt` (`AppLockOverlay` + `BiometricPrompt` + `FLAG_SECURE`), `GlanceWidgetStates.kt` & `TodoGlanceWidget.kt` (ẩn To-Do & chặn toggle khi khóa), `/api/health` trong `vuz_backend/app.py`; Test: `WidgetSecurityTest.kt`, `GlanceWidgetsStateTest.kt` |
| 10 | **An toàn mạng & Certificate Pinning** | `Đã đóng` | `VuzServerClient.kt` & `AiProviderClient.kt` (`10.0.2.2` HTTP chỉ bật khi `BuildConfig.DEBUG == true`; `buildConfiguredCertificatePinner` đọc `BuildConfig.BACKEND_CERT_PINS`); Test: `NetworkAndLoggingSecurityTest.kt` |
| 11 | **Logging sạch & Ẩn email cá nhân** | `Đã đóng` | `VuzLogger.kt` (tắt `d()`/`i()` ở Release, ẩn JWT/API Key/Bearer/PIN/email/UID), gỡ `libs.logging.interceptor` khỏi `app/build.gradle.kts`, thay email cá nhân cũ bằng `BuildConfig.SUPPORT_EMAIL`; Test: `NetworkAndLoggingSecurityTest.kt` |

---

## Phần 2 — Bảng trạng thái `F001–F150`

### Nhóm A (`F001–F010`) — Bảo mật lõi & Quyền riêng tư
- **F001:** `Đã có` — `security/Ed25519Verifier.kt`, `data/repo/VuzRepository.kt` (`evaluateLicense`), `LicenseHardeningSecurityTest.kt`
- **F002:** `Đã có` — `data/local/Entities.kt`, `data/local/Daos.kt`, `data/repo/VuzRepository.kt` (`adminGrantOrRevokeLicense`, `redeemActivationCode`)
- **F003:** `Đã có` — `tools/PrivilegeAndTermuxBridge.kt` (`parseBridgeDeepLinkRequest`), `MainActivity.kt` (lớp `AppLock` + `AlertDialog`), `BridgeDeepLinkSecurityTest.kt`
- **F004:** `Đã có` — `app/build.gradle.kts`, `src/release/.../AppCheckProviderInstaller.kt`, `src/debug/.../AppCheckProviderInstaller.kt`
- **F005:** `Đã có` — `tools/PrivilegeAndTermuxBridge.kt` (`isRootBinaryPresent`), `tools/SystemAndDiagExecutor.kt`, `tools/AgentModeEngine.kt`
- **F006:** `Đã có` — `data/local/AppPreferences.kt` (`setAppLockPin`, `verifyAppLockPin`), `security/CryptoVault.kt` (`scrypt`), `MainActivity.kt` (`AppLockOverlay`, `SensitiveScreenEffect`)
- **F007:** `Đã có` — `data/local/VuzDatabase.kt` (v7 `MIGRATION_6_7`), `data/repo/VuzRepository.kt` (`audit` hash chain), `tools/AgentModeEngine.kt` (`AuditHashChain`)
- **F008:** `Đã có` — `tools/SecurityAndPrivacyExecutor.kt`, `tools/ToolDefinitions.kt`
- **F009:** `Đã có` — `core/security/SecureByokStore.kt`, `security/CryptoVault.kt`, `ui/screens/SettingsScreen.kt`
- **F010:** `Đã có` — `data/remote/VuzServerClient.kt` (`buildConfiguredCertificatePinner`, `isAllowedBackendUrl`), `data/remote/AiProviderClient.kt`

### Nhóm B (`F011–F020`) — Termux Bridge & Local Server
- **F011:** `Đã có` — `tools/OtaDownloadWorker.kt`, `ui/components/SignatureMigrationDialog.kt`, `MainActivity.kt`
- **F012:** `Đã có` — `tools/PrivilegeAndTermuxBridge.kt` (`runTermuxDoctorChecks`), `ui/screens/DevStudioAndEcosystemScreen.kt`
- **F013:** `Đã có` — `tools/PrivilegeAndTermuxBridge.kt` (`runTermuxDoctorChecks` 6 bước), `vuz-backend/vuz_backend/app.py` (`/api/termux/doctor`)
- **F014:** `Đã có` — `vuz-backend/vuz_backend/app.py` (`_LocalServerAuth`), `vuz-backend/vuz_server.py`, `vuz-backend/tests/test_local_server_security.py`
- **F015:** `Một phần` — Có hướng dẫn & lệnh cấu hình Termux Doctor trong `DevStudioAndEcosystemScreen.kt`; chưa tự động cài gói Termux:Boot APK ngoài.
- **F016:** `Một phần` — Đã có kiểm tra `RUN_COMMAND` & chẩn đoán Termux trong `PrivilegeAndTermuxBridge.kt`; mở rộng từng module Termux:API theo mức cần thiết.
- **F017:** `Một phần` — Hỗ trợ qua Widget riêng của Vuz Tool (`VuzQuickWidgetProvider.kt`, Glance Widgets) & lệnh allowlist Termux.
- **F018:** `Đã có` — `tools/PrivilegeAndTermuxBridge.kt` (`tryExecuteViaLocalServerSse`, `/api/termux/exec`, `/api/termux/exec/stream`, `/api/termux/stop`)
- **F019:** `Đã có` — `tools/PrivilegeAndTermuxBridge.kt` (`runTermuxDoctorChecks` fix commands), `ui/screens/DevStudioAndEcosystemScreen.kt`
- **F020:** `Đã có` — `tools/PolicyEngine.kt`, `vuz-backend/vuz_backend/termux_bridge.py` (`_validate_workspace_paths`), `tools/DevFileAndAiExecutor.kt`

### Nhóm C (`F021–F030`) — Policy Engine
- **F021:** `Đã có` — `tools/PolicyEngine.kt` (`DEFAULT_DENY`), `vuz-backend/vuz_backend/termux_bridge.py` (`evaluate_command_policy`)
- **F022:** `Đã có` — `tools/PolicyEngine.kt`, `vuz-backend/vuz_backend/termux_bridge.py`
- **F023:** `Đã có` — `tools/PolicyEngine.kt` (`normalizeAndInspect`), `vuz-backend/vuz_backend/termux_bridge.py` (`normalize_and_decode_command`)
- **F024:** `Đã có` — `tools/PolicyEngine.kt`, `vuz-backend/vuz_backend/termux_bridge.py`
- **F025:** `Đã có` — `app/src/test/java/com/example/PolicyEngine100CasesTest.kt` (>=150 ca + fuzz), `vuz-backend/tests/test_termux_bridge.py`, `.github/workflows/build-apk.yml`
- **F026:** `Một phần` — Đã có chế độ `Normal/Developer` (`AppMode`) và phân tầng T0–T3 (`PolicyTier`); hồ sơ Policy Profile chi tiết có thể tùy chỉnh thêm qua Remote Config.
- **F027:** `Đã có` — `tools/PolicyEngine.kt` (`evaluate` không side-effect), `ui/screens/DevStudioAndEcosystemScreen.kt`
- **F028:** `Đã có` — `tools/PolicyEngine.kt` (`reasonVi`, `reasonEn`, `PolicyTier`)
- **F029:** `Một phần` — Có phê duyệt bước rủi ro cao cho Agent/Workflow từng phiên; cấp quyền tạm theo bộ đếm giờ riêng chưa bật mặc định để giữ an toàn.
- **F030:** `Một phần` — Có `RemoteConfig` ký số Ed25519 (`AppPreferences`, `VuzServerClient`); chưa bật rule Policy từ xa tự ghi đè allowlist cục bộ.

### Nhóm D (`F031–F040`) — Agent Mode
- **F031:** `Đã có` — `tools/AgentModeEngine.kt` (`AgentSessionLimits`, `AgentSessionBudgetTracker`), `data/repo/VuzRepository.kt`, `AgentModeVerificationTest.kt`
- **F032:** `Đã có` — `tools/AgentModeEngine.kt` (`verifyStepWithCriteria`), `AgentModeVerificationTest.kt`
- **F033:** `Đã có` — `tools/AgentModeEngine.kt` (`AgentToolRegistry`, `effectiveRiskTier`), `data/repo/VuzRepository.kt`
- **F034:** `Đã có` — `data/repo/VuzRepository.kt` (`abortAgentPlan`), `tools/PrivilegeAndTermuxBridge.kt` (`stopActiveExecution`), `ui/components/AgentPlanTimelineCard.kt`
- **F035:** `Đã có` — `tools/AgentModeEngine.kt` (`AuditHashChain`, `toMarkdown`), `data/repo/VuzRepository.kt` (`exportAgentEvidenceMarkdown`)
- **F036:** `Một phần` — Đã có lưu trữ trạng thái bước & abort sạch; rollback tự động hệ thống ngoài sandbox chưa thực thi tự động để tránh thao tác ngầm.
- **F037:** `Một phần` — Nhật ký cuộc trò chuyện AI & lịch sử công cụ lưu Room bền vững; phiên Agent đang chạy không tự tiếp tục khi kill app để đảm bảo an toàn.
- **F038:** `Đã có` — `tools/AgentModeEngine.kt`, `ui/screens/AiAssistantScreen.kt`
- **F039:** `Chưa có` — Đề xuất giai đoạn sau (Multi-role Critic veto).
- **F040:** `Đã có` — `ui/components/AgentPlanTimelineCard.kt` (hiển thị kế hoạch từng bước, risk tier & tiêu chí trước khi chạy).

### Nhóm E (`F041–F050`) — Hệ sinh thái AI & Suy luận cục bộ
- **F041:** `Đã có` — `data/remote/AiProviderClient.kt`, `data/remote/FirebaseAiService.kt`, `data/repo/VuzRepository.kt`
- **F042:** `Đã có` — `data/local/AppPreferences.kt` (`tryConsumeFirebaseAiQuota`), `tools/AgentModeEngine.kt` (`maxTokens`, `maxEstimatedCostUsd`)
- **F043:** `Đã có` — `data/remote/AiProviderClient.kt` (`AiProvider.LOCAL`, loopback Ollama/OpenAI URL)
- **F044:** `Một phần` — Đã có đọc thông số RAM/thiết bị (`SystemAndDiagExecutor`) & chọn model Gemini/Ollama; chưa tích hợp thư viện native `llama.cpp` JNI để tránh phình APK.
- **F045:** `Đã có` — `data/remote/AiProviderClient.kt` (`AiProvider.CUSTOM_OPENAI`, `/chat/completions`, `/models`)
- **F046:** `Một phần` — Đã có luồng UI & ghi chú/hỏi đáp hỗ trợ từ `ShareTarget`; nhận diện giọng nói/TTS native phụ thuộc cấu hình hệ thống.
- **F047:** `Đã có` — `data/local/Entities.kt` (`AiPromptPresetEntity`), `data/local/VuzDatabase.kt`, `ui/screens/AiAssistantScreen.kt`
- **F048:** `Một phần` — Có chèn ngữ cảnh hệ thống/công cụ an toàn (`<UNTRUSTED_DATA>` cho dữ liệu ngoài); chưa xây vector index lớn trên thiết bị.
- **F049:** `Chưa có` — Đề xuất giai đoạn sau (Auto long-chat rolling summarizer).
- **F050:** `Một phần` — Có `AiProvider.LOCAL` hoạt động offline và nút tắt đồng bộ cloud (`aiCloudSyncEnabled`).

### Nhóm F (`F051–F060`) — Mạng & VPN Tường lửa nội bộ
- **F051:** `Đã có` — `tools/NetworkToolsExecutor.kt`, `tools/OnlineSpeedAndWebTools.kt`, `TermuxBridgeAndNetworkDiagTest.kt`
- **F052:** `Đã có` — `tools/VuzDnsVpnService.kt`, `tools/AdvancedAndroidTools.kt`, `AndroidManifest.xml`
- **F053:** `Đã có` — `tools/VuzDnsVpnService.kt` (lọc domain cục bộ)
- **F054:** `Một phần` — Có tường lửa DNS cục bộ & cấu hình trạng thái; lịch bật/tắt tự động theo giờ gắn qua Workflow/thủ công.
- **F055:** `Đã có` — `tools/VuzDnsVpnService.kt` (tích hợp blocklist cục bộ)
- **F056:** `Đã có` — `tools/NetworkToolsExecutor.kt` (`net_doh_lookup`, `net_link_gateway_diag`, `net_captive_http_probe`)
- **F057:** `Một phần` — `tools/VuzDnsVpnService.kt` ghi log truy vấn DNS cục bộ gần nhất; chưa lưu lịch sử PCAP dài hạn trên Room.
- **F058:** `Một phần` — Có chẩn đoán cấu hình DNS & captive HTTP probe; cảnh báo thời gian thực nền hạn chế để tiết kiệm pin.
- **F059:** `Một phần` — `VuzServerClient.kt` & `AiProviderClient.kt` tự chặn HTTP công cộng (`10.0.2.2` chỉ Debug); chặn toàn thiết bị phụ thuộc chế độ VPN đang bật.
- **F060:** `Chưa có` — Đề xuất giai đoạn sau (Local PCAP exporter).

### Nhóm G (`F061–F070`) — Tự động hóa & Workflow Engine
- **F061:** `Đã có` — `tools/WorkflowEngine.kt`, `WorkflowEngineTest.kt`, `MainActivity.kt` (`pendingWorkflowApprovals`)
- **F062:** `Đã có` — `tools/WorkflowSchedulerWorker.kt`, `MainActivity.kt` (`triggerAppLaunchWorkflows`)
- **F063:** `Đã có` — `ui/screens/DevStudioAndEcosystemScreen.kt`, `tools/WorkflowEngine.kt`
- **F064:** `Đã có` — `tools/WorkflowEngine.kt`, `data/repo/VuzRepository.kt`
- **F065:** `Đã có` — `tools/WorkflowEngine.kt` (`contextOutputsJson`)
- **F066:** `Đã có` — `tools/PrivilegeAndTermuxBridge.kt`, `data/local/AppPreferences.kt`
- **F067:** `Một phần` — Kích hoạt được từ Share/Webhook/Manual/Schedule; Widget Glance tập trung To-Do/Pomodoro/Network & Deep Link `vuztool://bridge`.
- **F068:** `Đã có` — `tools/WorkflowEngine.kt` (chỉ ánh xạ tool đã đăng ký, không DCL)
- **F069:** `Một phần` — AI có thể đề xuất tool & kế hoạch bước; chưa tự lưu thành Workflow tự chạy không qua duyệt.
- **F070:** `Chưa có` — Đề xuất giai đoạn sau (Workflow Dry-Run Simulator riêng).

### Nhóm H (`F071–F080`) — Kho bí mật & An toàn dữ liệu
- **F071:** `Đã có` — `security/CryptoVault.kt`, `data/local/Entities.kt` (`VaultEntryEntity`), `tools/EverydayDeviceTools.kt`
- **F072:** `Đã có` — `tools/SecurityAndPrivacyExecutor.kt` (đánh giá mật khẩu & kiểm tra k-anonymity)
- **F073:** `Đã có` — `tools/SecurityAndPrivacyExecutor.kt` (TOTP 2FA)
- **F074:** `Một phần` — Có thể lưu bí mật khóa trong Keystore `VaultEntryEntity`; quản lý vòng đời khóa SSH/GPG trực tiếp trong `~/.ssh` cố tình bị PolicyEngine chặn để chống lộ khóa.
- **F075:** `Đã có` — `security/ClipboardSafetyHelper.kt`, `MainActivity.kt` (`clearAfterMs = 60_000L`)
- **F076:** `Đã có` — `tools/SecurityAndPrivacyExecutor.kt` (`sec_secret_scanner`), `tools/ShareTargetHandler.kt` (`scanSecrets`)
- **F077:** `Đã có` — `ui/components/SecurityUiComponents` / `MainActivity.kt` (`SensitiveScreenEffect` -> `FLAG_SECURE`), `GlanceWidgetStates.kt`
- **F078:** `Đã có` — `ui/screens/SettingsScreen.kt` (`onExportPersonalUri`, `onDeleteAllPersonalData`, `onDeleteAccountAndAllData`), `ui/PersonalSyncViewModel.kt`
- **F079:** `Đã có` — `tools/SecurityAndPrivacyExecutor.kt` (`priv_redact_pii`), `ShareTargetTest.kt`
- **F080:** `Chưa có` — Đề xuất giai đoạn sau (QR 1-time secret transfer).

### Nhóm I (`F081–F090`) — Công cụ Lập trình & Mạng
- **F081:** `Đã có` — `tools/DevFileAndAiExecutor.kt`, `tools/DailyMathAndUnitEngine.kt`, `tools/ToolDefinitions.kt`
- **F082:** `Đã có` — `tools/DevFileAndAiExecutor.kt` (JWT decoder + cảnh báo)
- **F083:** `Đã có` — `tools/DevFileAndAiExecutor.kt` (Regex tester)
- **F084:** `Đã có` — `tools/NetworkToolsExecutor.kt`, `tools/OnlineSpeedAndWebTools.kt`
- **F085:** `Đã có` — `tools/NetworkToolsExecutor.kt`, `tools/OnlineSpeedAndWebTools.kt`
- **F086:** `Một phần` — Hỗ trợ gọi lệnh kiểm tra mạng/SSH an toàn có kiểm soát qua Termux allowlist nếu được cấp phép, không lưu khóa trần.
- **F087:** `Đã có` — `ui/screens/PersonalSpaceScreen.kt` (Markdown/Text editor), `tools/DevFileAndAiExecutor.kt`
- **F088:** `Một phần` — Hỗ trợ `git status` / `git diff` / `git log` chỉ đọc qua PolicyEngine allowlist (`vuz_backend/termux_bridge.py`, `PolicyEngine.kt`).
- **F089:** `Chưa có` — Đề xuất giai đoạn sau (Log Clustering tự động).
- **F090:** `Đã có` — `tools/SystemAndDiagExecutor.kt`, `tools/ApkInstallManager.kt`

### Nhóm J (`F091–F100`) — Năng suất cá nhân & Glance Widgets
- **F091:** `Đã có` — `data/local/Entities.kt` (`PersonalTodoEntity`), `ui/screens/PersonalSpaceScreen.kt`, `ui/PersonalSyncViewModel.kt`
- **F092:** `Đã có` — `data/local/Entities.kt` (`PersonalNoteEntity`), `ui/screens/PersonalSpaceScreen.kt`
- **F093:** `Đã có` — `data/local/Entities.kt` (`PomodoroSessionEntity`), `ui/screens/PersonalSpaceScreen.kt`, `widget/PomodoroGlanceWidget.kt`
- **F094:** `Đã có` — `data/local/Entities.kt` (`PersonalExpenseEntity`), `ui/screens/PersonalSpaceScreen.kt`
- **F095:** `Đã có` — `tools/ShareTargetHandler.kt`, `ui/components/ShareActionChooserSheet.kt`, `MainActivity.kt`
- **F096:** `Đã có` — `widget/TodoGlanceWidget.kt`, `widget/PomodoroGlanceWidget.kt`, `widget/NetworkStatusGlanceWidget.kt`, `widget/VuzQuickWidgetProvider.kt`, `WidgetSecurityTest.kt`
- **F097:** `Đã có` — `tools/ReminderNotifier.kt`, `MainActivity.kt`
- **F098:** `Chưa có` — Đề xuất giai đoạn sau (Morning Digest tổng hợp tự động).
- **F099:** `Chưa có` — Đề xuất giai đoạn sau (Dev Journal).
- **F100:** `Đã có` — `ui/PersonalSyncViewModel.kt`, `data/repo/E2EBackupManager.kt`

### Nhóm K (`F101–F110`) — Quản trị Thiết bị & Shizuku
- **F101:** `Đã có` — `tools/FloatingHudService.kt`, `tools/PrivilegeAndTermuxBridge.kt`
- **F102:** `Đã có` — `tools/AdvancedAndroidTools.kt`, `tools/PrivilegeAndTermuxBridge.kt`
- **F103:** `Đã có` — `tools/SystemAndDiagExecutor.kt`, `tools/EverydayDeviceTools.kt`
- **F104:** `Đã có` — `ui/PersonalSyncViewModel.kt` (`clearAppCache`), `ui/screens/SettingsScreen.kt`
- **F105:** `Đã có` — `tools/PrivilegeAndTermuxBridge.kt` (`inspectPrivileges`), `tools/SystemAndDiagExecutor.kt`
- **F106:** `Đã có` — `tools/SystemAndDiagExecutor.kt` (`Build.VERSION.SECURITY_PATCH`)
- **F107:** `Đã có` — `data/local/AppPreferences.kt` (`AppMode`), `ui/screens/SettingsScreen.kt`
- **F108:** `Đã có` — `tools/ApkInstallManager.kt`, `tools/OtaDownloadWorker.kt`, `ui/components/AppUpdateDialog.kt`
- **F109:** `Đã có` — `tools/PrivilegeAndTermuxBridge.kt` (`runTermuxDoctorChecks`)
- **F110:** `Chưa có` — Đề xuất giai đoạn sau (Pocket SOC dashboard hợp nhất).

### Nhóm L (`F111–F120`) — Plugin Sandbox & Hệ sinh thái
- **F111:** `Đã có` — `tools/PluginSandboxEnforcer.kt`, `data/local/Entities.kt` (`PluginGrantEntity`), `PluginSandboxTest.kt`
- **F112:** `Đã có` — `tools/SignedPluginManager.kt`, `security/Ed25519Verifier.kt`, `EcosystemSecurityAndCompatTest.kt`
- **F113:** `Đã có` — `tools/PluginSandboxEnforcer.kt`, `data/local/Entities.kt` (`PluginEntity`)
- **F114:** `Đã có` — `tools/PluginStoreCatalog.kt`, `tools/PluginDownloadWorker.kt`, `ui/screens/DevStudioAndEcosystemScreen.kt`
- **F115:** `Đã có` — `tools/PluginStoreCatalog.kt`, `tools/SignedPluginManager.kt`
- **F116:** `Một phần` — Công cụ/Agent đi qua `AgentToolRegistry` & `PolicyEngine`; chưa mở cổng MCP server bên ngoài để giữ nguyên tắc cô lập.
- **F117:** `Đã có` — `ui/theme/Theme.kt`, `data/local/AppPreferences.kt` (`selectedThemePackId`, `selectedThemeMode`)
- **F118:** `Đã có` — `data/remote/BotWebhookClient.kt`, `core/security/BotConnectorStore.kt`, `tools/PrivilegeAndTermuxBridge.kt`
- **F119:** `Chưa có` — Đề xuất giai đoạn sau (AI Plugin Validator).
- **F120:** `Chưa có` — Đề xuất giai đoạn sau (Community Runbooks).

### Nhóm M (`F121–F130`) — Trải nghiệm người dùng & Khả năng tiếp cận
- **F121:** `Đã có` — `MainActivity.kt` (`MainDestination` 4 tab + `NavigationRail` trên màn hình rộng)
- **F122:** `Đã có` — `ui/components/CommandPaletteEngine.kt`, `ui/components/CommandPaletteDialog.kt`, `CommandPaletteTest.kt`
- **F123:** `Đã có` — `ui/theme/Theme.kt`, `MainActivity.kt` (`enableEdgeToEdge()`)
- **F124:** `Đã có` — `MainActivity.kt`, `ui/screens/AuthAndDashboardScreen.kt`
- **F125:** `Đã có` — Các màn hình `ToolsHubScreen.kt`, `AiAssistantScreen.kt`, `PersonalSpaceScreen.kt`
- **F126:** `Đã có` — `tools/PolicyEngine.kt`, `ui/components/AgentPlanTimelineCard.kt`, `ui/screens/AiAssistantScreen.kt`
- **F127:** `Đã có` — Toàn bộ UI Compose sử dụng `contentDescription`, `heightIn(min = 48.dp)` và Typography M3; kiểm tra thêm bởi `lintDebug`.
- **F128:** `Đã có` — `MainActivity.kt` (hỗ trợ `NavigationRail` + `widthIn(max = ...)`), `ui/theme/Color.kt`
- **F129:** `Đã có` — `data/local/Entities.kt` (`NotificationEntity`), `ui/screens/ProfileAndNotificationsScreen.kt`
- **F130:** `Chưa có` — Đề xuất giai đoạn sau (Interactive Learn Mode).

### Nhóm N (`F131–F140`) — Sao lưu E2E, Đồng bộ & Cấp phép
- **F131:** `Đã có` — `data/repo/E2EBackupManager.kt`, `security/E2EBackupCrypto.kt`, `E2EBackupTest.kt`
- **F132:** `Đã có` — `ui/screens/SettingsScreen.kt` (`onExportE2EBackup`, `onImportE2EBackup`)
- **F133:** `Đã có` — `ui/PersonalSyncViewModel.kt`, `data/repo/PersonalSyncRepository.kt`, `data/remote/GoogleAuthHelper.kt`
- **F134:** `Đã có` — `data/local/VuzDatabase.kt` (`MIGRATION_1_2`..`MIGRATION_6_7`), `RoomMigrationFullHistoryTest.kt`
- **F135:** `Đã có` — `data/repo/VuzRepository.kt` (`syncLicenseFromBackend`, `redeemActivationCode`, `submitPaymentRequest`), `vuz-backend/vuz_backend/app.py`
- **F136:** `Đã có` — `data/repo/VuzRepository.kt` (`transferLicenseToThisDevice`, giới hạn 2 SHA-256 device hash), `security/Ed25519Verifier.kt`
- **F137:** `Đã có` — `ui/screens/LicenseAndPaymentsScreen.kt`, `data/model/DomainModels.kt` (`LicenseStatusSummary`)
- **F138:** `Đã có` — `core/config/RemoteConfigState.kt`, `Stage4ModesRemoteConfigTest.kt`
- **F139:** `Đã có` — `ui/screens/LicenseAndPaymentsScreen.kt`
- **F140:** `Chưa có` — Đề xuất giai đoạn sau (Team/Family Sharing).

### Nhóm O (`F141–F150`) — CI/CD, Chất lượng & Tuân thủ Google Play
- **F141:** `Đã có` — `.github/workflows/build-apk.yml` (`:app:testDebugUnitTest`, `:app:lintDebug`, `python3 -m unittest discover -s vuz-backend/tests -v`)
- **F142:** `Đã có` — `data/local/VuzDatabase.kt` (`exportSchema = true`, `app/schemas/.../7.json`, zero `fallbackToDestructiveMigration()`)
- **F143:** `Đã có` — `app/build.gradle.kts` (`isMinifyEnabled = true`, `isShrinkResources = true`, `splits.abi`)
- **F144:** `Đã có` — `security/VuzLogger.kt`, `NetworkAndLoggingSecurityTest.kt`
- **F145:** `Đã có` — `app/build.gradle.kts` (`BuildConfig.SUPPORT_EMAIL`), `ui/screens/LegalAndSupportDialog.kt`
- **F146:** `Đã có` — `data/local/AppPreferences.kt` (`dataSaverMode`, `autoSyncEnabled`), `tools/WorkflowSchedulerWorker.kt`
- **F147:** `Đã có` — `docs/VZ_FEATURES.md`, `docs/FEATURE_STATUS.md`, `RELEASE_AND_DEVELOPER_GUIDE.md`, `RELEASE_CHECKLIST.md`
- **F148:** `Đã có` — `ui/screens/LegalAndSupportDialog.kt`, `AndroidManifest.xml`, `Stage2SecurityComplianceTest.kt`
- **F149:** `Đã có` — `.github/workflows/build-apk.yml` (`SHA256SUMS.txt`, `update.json`, `softprops/action-gh-release`)
- **F150:** `Đã có` — Tổng hợp toàn bộ bộ kiểm thử `PolicyEngine100CasesTest`, `AgentModeVerificationTest`, `LicenseHardeningSecurityTest`, `BridgeDeepLinkSecurityTest`, `ShareTargetSecurityTest`, `WidgetSecurityTest`, `NetworkAndLoggingSecurityTest`, `RoomMigrationFullHistoryTest`, `test_local_server_security.py`, `test_termux_bridge.py`.

---

## Phần 3 — Gói nâng cấp UI tối giản, Link4m Get Key 24h, Mod Hub & VM Panel (`v1.1.1 Upgrade Pack`)

| Hạng mục | Trạng thái | Tệp triển khai & Kiểm thử |
|---|---|---|
| **Giao diện tối giản mặc định & mật độ (`UiDensity`)** | `Đã có` | `NextGenStyleSystem.kt` (`PREMIUM_MINIMAL` mặc định, `COMFORTABLE`/`COMPACT` áp dụng cả 6 style), `Theme.kt`, `CyberComponents.kt`, `ThemeStudioSection.kt`, Bento card Key 24h / VM / Mod Hub trên `DashboardScreen.kt` |
| **Web Get Key 24h (Link4m) & Chống lạm dụng** | `Đã có` | `vz_cloud/worker.js` (`/getkey`, `/key-page`, `/api/access-key/stats`), `vz_cloud/getkey-web.html`, `AccessKeyManager.kt` (`AccessKeyAbuseGuard`: cooldown 30s / 10 lỗi/ngày UTC), `AccessKeyGateScreen.kt` (vòng tròn đếm ngược 24h), `docs/LINK4M_GETKEY_GUIDE.md` |
| **Mod Hub — Danh mục Game Mods cosmetic/QoL** | `Đã có` | `ModHubManager.kt` (`GameModCategory`: `THEME`/`HUD`/`MACRO`/`SAVE_TOOL`, từ chối rõ cheat/memory-injection/bypass anti-cheat), `ModHubPanel.kt` (filter chip + preset an toàn) |
| **VM Panel hợp nhất & Command Palette mở rộng** | `Đã có` | `VmWorkspaceManager.kt` (ước tính RAM/CPU, cảnh báo RAM thấp, giới hạn Free=1 / Pro 24h=2 phiên), `VmWorkspacePanel.kt` (nhúng trên `TermuxX11DesktopPanel.kt`), `CommandPaletteEngine.kt` (`OPEN_MOD_HUB`, `OPEN_VM_PANEL`, `OPEN_GET_KEY`), `MainActivity.kt` |
| **Kiểm thử hồi quy gói nâng cấp** | `Đã có` | `VuzUpgradePackTest.kt`, cập nhật default style trong `NextGenRedesignAndVuzV5Test.kt` |

