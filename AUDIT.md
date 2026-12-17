# Vz Tool (VuzTool v1.1.1) — Phase 0 Engineering Audit (`AUDIT.md`)

**Package:** `com.aistudio.vuztool.kxmpzq` (`versionName = 1.1.1`, `versionCode = 7`, `minSdk = 26`, `targetSdk = 36`)  
**Audited Layers:** Android App (`app/`), Python Local Server & Split Web (`vuz-backend/`), Termux CLI (`vuz-tool-termux/`)

---

## 1. Current Architecture Diagram

```
MainActivity (FragmentActivity + Compose)
  ├── VuzViewModel (AndroidViewModel) ──> VuzRepository (applicationContext singleton)
  │     ├── Room DB (VuzDatabase v8, 25 entities, deterministic MIGRATION_1_2 .. 7_8)
  │     ├── DataStore (AppPreferences, SecureByokStore AES-GCM, BotConnectorStore)
  │     ├── AI Layer (AiProviderClient, GeminiModelRepository, FirebaseAiService, AgentModeEngine)
  │     ├── Security (CryptoVault, Ed25519Verifier, PolicyEngine, AiRiskGuard, E2EBackupCrypto, VuzLogger)
  │     ├── Ecosystem (PrivilegeAndTermuxBridge, VuzKitManager, TermuxX11Manager, SignedPluginManager,
  │     │              PluginSandboxEnforcer, VuzPkgManager, ModHubManager, WorkflowEngine, WebWatchManager)
  │     └── Networking & Checks (VuzServerClient, UltraEcosystemClient, WebSecurityInspector, AuthorizedLoadTester)
  ├── PersonalSyncViewModel ──> PersonalSyncRepository (Notes/Todos/Expenses + Firebase Auth/Firestore)
  ├── Android Services / Receivers / Widgets:
  │     ├── VuzDnsVpnService (local 10.88.0.1 TUN DNS forwarder)
  │     ├── FloatingHudService (foreground telemetry overlay)
  │     ├── TermuxCommandResultReceiver, ApkInstallStatusReceiver, TodoReminderReceiver
  │     └── Glance Widgets (VuzQuick, Todo, Pomodoro, NetworkStatus)
  └── Companion Runtimes:
        ├── vuz-backend (127.0.0.1:8787 HTTP API, SSE, Split /portal User & /admin Center)
        └── vuz-tool-termux (CLI `vuz`, `vx`, Termux bridge `vuztool://bridge`, 9Router 127.0.0.1:20128)
```

---

## 2. Defect & Improvement Register

| ID | Severity | Symptom | Root Cause | File : Line | Proposed Fix | Effort |
|---|---|---|---|---|---|---|
| **AUD-01** | **Blocker** | Rotating screen or changing dark/font/locale jumps straight back to `HOME` and resets sub-tabs | `currentDest`, `personalTab`, `personalUtility`, `showSetupCenterSheet`, `pendingTool*` and screen sub-tabs (`ToolCenterScreen.subTab`, `PersonalScreen.selectedTab`, `DevStudio.activeTab`, `OnlineCenter.activeSubTab`, `PluginStore.storeTab`, `AiAssistant.mode`) use `remember { mutableStateOf(...) }` instead of `rememberSaveable` | `MainActivity.kt:248-298`, `ToolCenterScreen.kt:96`, `PersonalScreen.kt:87`, `DevStudioAndEcosystemScreen.kt:90`, `AiAssistantScreen.kt:117`, `OnlineCenterScreen.kt:79`, `PluginStoreScreen.kt:79` | Migrate top-level navigation state, sub-tabs, filter pills, and sheet flags to `rememberSaveable` with enum/name savers + `BackHandler` | Low–Med |
| **AUD-02** | **High** | Setup Center requires manual clicking across multiple tabs to fix Termux/Server issues | `SetupCenterSheet` renders `Fix for me` per item without a sequential 1-tap `Fix All` runner or complete S1–S7 Termux/Server/Phantom-Process checks | `SetupCenterEngine.kt:122-372`, `SetupCenterSheet.kt:88-333` | Add S1–S7 deterministic checks (Termux/API, `RUN_COMMAND`, `allow-external-apps`, idempotent pkg bootstrap, `:8787/:8788` health, Android 12+ battery/phantom-process advice + confirmed Shizuku command, active channel) + sequential `Sửa tất cả` button | Medium |
| **AUD-03** | **High** | AI Providers have single explicit fallback, lacking Combo strategy, circuit breaker, and alias routing | `VuzRepository.resolveFallbackProviderOrder` returns a static list without latency telemetry, circuit-breaker cooldowns, or semantic model aliases (`nhanh`, `thong-minh`, `code`, `local-only`) | `VuzRepository.kt:108-136`, `AiProviderClient.kt:43-157` | Introduce `AiComboRouter` with `FAILOVER`, `LATENCY_FIRST`, `COST_FIRST`, `ROUND_ROBIN`, circuit breaker (`CLOSED`/`OPEN`/`HALF_OPEN`), and alias mapping + quick switcher UI | Medium |
| **AUD-04** | **High** | No unified Shadowrocket-style INI import, diff preview, or dry-run rule tester | Rules (`WorkflowEngine`), bots (`BotConnectorStore`), and mods (`ModHubManager`) live separately without an INI `[General]/[Bot]/[Rule]` parser, `@keystore:` resolver, or dry-run simulator | `ModHubManager.kt`, `WorkflowEngine.kt`, `BotConnectorStore.kt`, `VuzDnsVpnService.kt` | Add `ShadowHubEngine` (INI parser, `@keystore:` safety check, diff preview, snapshot undo, dry-run rule simulator, and optional local DNS sinkhole blocklist for `VuzDnsVpnService`) | Medium |
| **AUD-05** | **Medium** | `vuz://tool/{id}`, `vuz://setup`, `vuz://import?url=...`, `vuz://add-bot` deep links missing | `AndroidManifest.xml` only declares `vuztool://bridge` | `AndroidManifest.xml:46-53`, `MainActivity.kt:115,147` | Add `<data android:scheme="vuz"/>` intent filter + `VuzDeepLinkRouter` with safe validation & confirmation dialogs | Low |
| **AUD-06** | **Medium** | Android 14+ predictive back gesture not declared on `<application>` | Missing `android:enableOnBackInvokedCallback="true"` | `AndroidManifest.xml:25-35` | Enable `android:enableOnBackInvokedCallback="true"` cleanly | Low |
| **AUD-07** | **Low** | Compiler warnings (`Icons.Filled.HelpOutline/FactCheck/OpenInNew` deprecated, unused expression in `OnlineSpeedAndWebTools.kt:137`) | Legacy Material icon imports | `VuzKitProPanel.kt:201`, `TermuxX11DesktopPanel.kt:399`, `UltraModulesPanel.kt:958`, `WebWatchPanel.kt:255`, `OnlineSpeedAndWebTools.kt:137` | Switch to `Icons.AutoMirrored.Filled.*` and remove unused expression | Low |

---

## 3. State Retention (`remember` vs `rememberSaveable`) & Lifecycle Audit

- **Navigation & Destroying Activity (`MainActivity.kt`):**
  - `currentDest`, `personalTab`, `personalUtility`, `pendingToolWebWatch`, `pendingToolUltraLab`, `pendingAiPrompt`, `pendingStudioTab`, `pendingToolCategory`, `showSetupCenterSheet`, `showGuideDialog`, `showCommandPalette`, `pinInput`, `pinError` previously used `remember`. Switching to `rememberSaveable` preserves state across screen rotation, theme/font/locale changes, and Android `"Don't keep activities"` process recreation.
- **Screen Sub-Tabs & Inputs:**
  - `ToolCenterScreen`: `subTab`, `searchQuery`, `selectedCategory`, `onlyFavorites`.
  - `PersonalScreen`: `selectedTab`, `selectedUtility`, `PersonalNotesView` `query`/`filterCategory`, `TodosAndCalendarView` `showCalendar`/`dateFilter`.
  - `DevStudioAndEcosystemScreen`: `activeTab`.
  - `AiAssistantScreen`: `mode`, `input`, `showByokSheet`, `showAiDoctorDialog`.
  - `OnlineCenterScreen`: `activeSubTab`, `hostInput`, `urlInput`.
  - `PluginStoreScreen`: `storeTab`, `selectedTypeFilter`.
  - `UltraModulesPanel`: `selectedSection`, `catalogCategory`, `catalogQuery`.
- **Singletons & Context Holding:**
  - `VuzRepository.shared(context)` converts via `context.applicationContext` safely (`VuzRepository.kt:98`); no `Activity` `Context` is leaked inside `VuzViewModel`.

---

## 4. Permissions, Exported Components & Store Compliance Audit

- **`direct` Channel (`build.gradle.kts`):** Keeps `RUN_COMMAND`, `REQUEST_INSTALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `BIND_VPN_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `CAMERA`.
- **`store` Channel (`StripStoreSensitivePermissionsTask`):** Automatically strips `REQUEST_INSTALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, and `com.termux.permission.RUN_COMMAND` from the merged manifest for Google Play / Creator compliance.
- **Exported Components:**
  - `MainActivity` (`exported="true"`): Launcher + Share + `vuztool://bridge` & `vuz://` deep links (all external bridge/import intents force explicit user confirmation UI).
  - Glance Widget Receivers (`exported="true"`): System `APPWIDGET_UPDATE` only.
  - `ShizukuProvider` (`exported="true"`, guarded by `INTERACT_ACROSS_USERS_FULL`).
  - `VuzDnsVpnService`, `FloatingHudService`, internal receivers (`TermuxCommandResultReceiver`, `ApkInstallStatusReceiver`, `TodoReminderReceiver`), and `FileProvider`: all `exported="false"`.
- **Network Security (`network_security_config.xml`):** Global `cleartextTrafficPermitted="false"`, HTTP permitted strictly for `127.0.0.1` and `localhost`.

---

## 5. Performance & Dead Code Audit

- **Performance:** All Room flows use `SharingStarted.WhileSubscribed(5000)`. Network/crypto/Room operations dispatch off main thread (`Dispatchers.IO`). `LazyColumn`/`LazyRow` keys are provided on main lists (`ToolCenterScreen`, `UltraModulesPanel`, `SetupCenterSheet`).
- **Compiler Warnings / Hygiene:** 4 deprecated `Icons.Filled.*` references (`OpenInNew`, `HelpOutline`, `FactCheck`) and 1 unused expression (`OnlineSpeedAndWebTools.kt:137`) identified for cleanup.
- **Database Safety:** `VuzDatabase` v8 has complete migrations (`1→2` through `7→8`) verified by `RoomMigrationFullHistoryTest` and `WebWatchAndMigration7To8Test`, with zero `fallbackToDestructiveMigration`.

---

## 6. Prioritized Roadmap & Implementation Status (Completed)

1. **Phase 1 (Completed):** `rememberSaveable` across `MainActivity` + all screen tabs/filters, `enableOnBackInvokedCallback="true"`, validated `vuz://` deep links (`VuzDeepLinkRouter`) with explicit confirmation dialogs.
2. **Phase 2 (Completed):** Setup Center S1–S7 sequential checks + `"Sửa tất cả"` (`Fix All`) 1-tap assistant + battery optimization & Android 12+ Phantom Process guidance.
3. **Phase 4 (Completed):** `AiComboRouter` (4 routing strategies, semantic aliases `nhanh`/`thong-minh`/`code`/`local-only`, 3-failure `OPEN`/`HALF_OPEN` circuit breaker, EWMA latency telemetry) wired into `VuzRepository` + AI Quick Router strip.
4. **Phase 5 & VPN (Completed):** `ShadowHubEngine` (`[General]/[Bot]/[Rule]` INI parser, `@keystore:` check, `shellAllowed=false` default, diff preview, 1-tap snapshot undo, dry-run rule simulator) + `VuzDnsVpnService` optional NXDOMAIN blocklist sinkhole + `UltraSection.SHADOW_HUB` UI panel.
5. **Phase 6/7/8/9 (Completed):** Command Palette Setup & Shadow Hub shortcuts, Material `AutoMirrored` & unused-expression warning cleanup, `GodModePhasesTest` Robolectric verification suite, `CHANGELOG.md` update, and full `direct` + `store` + Python build/test verification.
