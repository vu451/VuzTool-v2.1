# Changelog — VZ TOOL ULTRA Ecosystem (v1.1.1)

## v1.1.1 (VZ TOOL ULTRA — Security, Liquid Glass UX, Termux Doctor & Offline Dev Suite)
- **Version Update (`1.1.1`, `versionCode = 7`):** Synchronized version metadata across Android (`gradle.properties`, `BuildConfig.VERSION_NAME`, ProGuard, `metadata.json`), `vuz-backend`, Web Admin/Portal, `vuz-tool-termux`, CI release manifests, and documentation.
- **Backend Security, Proxy & Admin Controls (`vuz-backend/`):** Added proxy-aware CORS/Origin CSRF enforcement, HttpOnly `vuz_refresh` cookie rotation, Admin RBAC Role Presets (`GET /api/admin/role-presets`), Emergency Lock (`POST /api/admin/emergency-lock`), verified JSON Backup Restore (`POST /api/admin/backup/restore`), SSRF-safe server-side Web Security Inspector (`POST /api/tools/web-inspect`), Safe Staging Echo (`GET/POST /api/staging/echo`), Links/Watchtower exports (`/api/links/export`, `/api/watchtower/export`), Watchtower metadata patching (`PATCH /api/watchtower/sources/{id}/meta`), and host runtime capability probe (`GET /api/system/runtimes`).
- **Web Portal & Admin Liquid Glass Workspace (`vuz-backend/web/`):** Upgraded Portal and Admin with collapsible sidebar, mobile bottom nav, global quick search, favorites/recents, Reduced Motion toggle, offline JSON/XML/URL/JWT/SHA-256 utilities, bounded Load Tester with Circuit Breaker, Emergency Lock & Role Presets UI, and strict CSP compliance (zero `innerHTML`, inline `style=`, or inline `<script>`).
- **Termux CLI Diagnostics (`vuz-tool-termux/`):** Added `vuz doctor` positional subcommand (`--doctor`, `--auth-diag`) inspecting system readiness, Termux:X11, 9Router/AI Kit, offline Ed25519 cache, `/api/health`, `/api/diagnostics/auth` (HTTP 401 root causes & fixes), and Emergency Lock state.
- **Android Settings & Ultra Lab (`app/`):** Added persisted DataStore **Reduced Motion** accessibility setting wired to `LocalReducedMotion`, `rememberReduceMotion()`, and `MainActivity` navigation transitions; added Ultra Lab section filters, pinned favorites, XXE-safe offline Dev Utilities (`DevFormatUtilities.kt`), Link CSV/JSON export, Watchtower keyword filter, and Markdown/JSON report export.

## v1.0.0 (VZ TOOL ULTRA — Liquid Glass, Security Inspector, Load Tester, Link/Key & Watchtower)
- **Version Re-baseline (`1.0.0`, `versionCode = 6`):** Synchronized `gradle.properties`, Android APK (`BuildConfig.VERSION_NAME`), `vuz-backend`, `vuz-tool-termux`, CI release manifests, and Web portals to `v1.0.0` while keeping monotonic Android `versionCode = 6`.
- **P0 HTTP 401 & HTTPS Diagnostics:** Added `GET /api/diagnostics/auth` (secret-free header/cookie/token/clock inspection), `GET /api/system/host-metrics` (real host OS CPU/RAM/disk telemetry), and Android `VuzServerClient.diagnoseAuth401(...)` with HTTPS TLS chain & clock skew detection.
- **Liquid Glass UI Redesign:** Upgraded Web Frontend (`styles.css`, `index.html`, `portal.html`, `admin.html`) and Android Compose Theme (`Color.kt`, `Theme.kt`, `CyberComponents.kt`) to VisionOS-inspired dark frosted Liquid Glass (`#070B16` / `#0D1424` / `#69A7FF` / `#A78BFA`) preserving WCAG AA/AAA contrast and `rememberReduceMotion()`.
- **Core Real Security & Load Modules:** Added `WebSecurityInspector.kt` (real redirect chain, HSTS/CSP/CORS/Cookie flags, TLS expiry, mixed-content audit, 0–100 score) and `AuthorizedLoadTester.kt` (owner confirmation, allowlist enforcement, concurrency/RPS/duration caps, EMERGENCY STOP, and error/latency auto-abort).
- **Lawful Link & Key Manager + Social Watchtower:** Added SQLite tables & authenticated CRUD APIs (`/api/links`, `/api/keys`, `/api/watchtower/sources`) with SSRF protection, SHA-256 hash-only owner API keys, safe RSS/Atom feed keyword monitoring, and full retention purge, wired into Android `OnlineCenterScreen` (`Ultra Lab`) & `DevStudioAndEcosystemScreen`.

## v3.0.0 (Master Upgrade — Stages 1–7)
- **Single Source of Truth Versioning (`3.0.0`, `versionCode >= 5`):** Synchronized `gradle.properties`, `app/build.gradle.kts`, `vuz-backend`, `vuz-tool-termux`, OTA seed/API metadata, CI release workflows, and `CHANGELOG.md`, verified by `.github/scripts/verify_version_sync.py`.
- **Backup & Data Extraction Rules:** Hardened `backup_rules.xml` and `data_extraction_rules.xml` to explicitly exclude Room databases (`vuz_tool_core.db*`), encrypted DataStore/SharedPreferences, Tink/Keystore metadata, device secrets, and local plugin caches.
- **Channel-Gated Permissions & Rationale:** Preserved `-PdistributionChannel=direct|store`, stripped sensitive permissions (`REQUEST_INSTALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `RUN_COMMAND`) on `store` manifests, enforced rationale + audit logging for sensitive permissions on `direct`, and handled denials gracefully.
- **Structured Error Logging & Repo Cleanup:** Replaced silent `catch (_: ...)` blocks with secret-redacted `VuzLogger` telemetry, preserved R8/ProGuard keep rules, and archived historical AI Studio assets to `docs/archive/aistudio/`.
- **Web Admin & User Portal Hardening (`vuz-backend/`):** Added security headers, CSRF double-submit + Origin validation, PBKDF2-SHA256 + refresh token rotation + `super_admin`/RBAC audit trails, responsive mobile/desktop UI, `/download` Direct APK hub, and WAL-safe `backup-db` / verified `restore-db` CLI commands.
- **Android M3 Redesign & Tool Center Split:** Unified dark/light Material 3 surfaces, separated **ToolCenter** (local tools) from **PluginStore** (remote/community `.vuzpkg` & Mod Hub), and refactored `VuzRepository` with `RepositoryAgentHelper` & `RepositoryPluginOtaHelper`.
- **Termux & Termux:X11 Desktop (`vuz-tool-termux/`):** Added `vuz-termux x11` desktop bootstrap, XFCE4/Openbox/i3wm presets, hardware-accelerated VirGL/Mesa detection, 2-way `vuztool://bridge` command execution with PolicyEngine + confirmation gating, and `DevStudioAndEcosystemScreen` X11 launcher controls.
- **`.vuzpkg` Package System, Community Store & Mod Hub:** Implemented Zip-Bomb & Zip-Slip hardened `VuzPkgManager` with Ed25519 trust tiers (`OFFICIAL`, `VERIFIED_AUTHOR`, `UNVERIFIED` confirmation gate), anti-downgrade/anti-spoofing, community submit/rate/report endpoints, and `ModHubManager` (strict executable/anti-cheat blocklist, OSI/CC redistribution license gating, SHA-256 verified SAF original backup & 1-tap restore).
- **Direct APK Distribution & Lossless Upgrade Path:** Enhanced `.github/workflows/build-apk.yml` (`-PdistributionChannel=direct` release APK + `apksigner verify` + `update.json` + `SHA256SUMS.txt` + `mapping.txt`), documented VPS/Nginx/CLI deployment & lossless `v2.1 → 3.0.0` Room migration path.

## v2.1.0 (Master Ecosystem Upgrade)

### 1. Brand Identity (`Gear + V`)
- Designed unified **Gear + V** geometric emblem (Dark Cyberpunk Neon Cyan `#00E5FF` + Electric Violet `#7C3AED`, no slogan).
- Generated custom adaptive Android launcher icon (`ic_launcher_foreground.xml`, `ic_launcher_background.xml`, all 5 mipmap densities) and SVG/PNG/ASCII assets in `branding/`.

### 2. Unified Backend, User Portal & Super Admin Center (`vuz-backend/`)
- Implemented zero-dependency stdlib HTTP server + optional FastAPI/PostgreSQL schema (`schema_postgres.sql`, `requirements.txt`), SQLite WAL mode with PBKDF2-SHA256 + Ed25519 signing/verification (`ed25519_pure.py`).
- Single **Super Admin** bootstrap via CLI/env (`VUZ_SUPERADMIN_USER`), granular delegated Admin RBAC (`payments`, `plugins`, `campaigns`, `monitoring`), HTTP signup privilege escalation guards, refresh token rotation & reuse family revocation.
- Anti-replay HMAC-SHA256 + Timestamp + Nonce middleware (`X-Vuz-Timestamp`, `X-Vuz-Nonce`, `X-Vuz-Device-Id`, `X-Vuz-Signature`), clock anti-rollback (>24h), activation codes, bank webhook HMAC verification, shortlink campaign cooldowns, and SHA-256 plugin registry verification.
- Built responsive Dark Cyberpunk **User Portal** (`/portal`) and **Super Admin Center** (`/admin`).

### 3. Vuz Tool Termux Edition (`vuz-tool-termux/`)
- Pure-Python Termux CLI & interactive TUI (`vuz-termux`) supporting diagnostics, password entropy, lossless JPEG APP1 EXIF stripper, 5-level AI Risk Guard, SHA-256 plugin verification, Ed25519 license verification, and 2-way **Termux Bridge** integration with Android APK (`vuztool://bridge`).

### 4. Vuz Tool Android APK (v2.1.0, `versionCode = 2`)
- Preserved all 67 original tools, Daily Organizer tabs, Firebase Auth + Firestore sync, and Compose `testTag`s; expanded catalog to **73 unique tools**.
- Added 3-Tier privilege engine (**Non-Root Standard**, **Shizuku Elevated**, **Root Optional**), Shizuku permission flow, and **Termux Bridge** (`com.termux.RUN_COMMAND` + `vuztool://bridge` deep link).
- Added Non-Root Local DNS `VpnService` (`VuzDnsVpnService`), Draggable Floating Telemetry HUD (`FloatingHudService`), Dev Studio (`DevStudioAndEcosystemScreen`), zero-permission Photo Picker JPEG EXIF Stripper, SAF Empty-Folder Cleaner, Logcat Viewer, HTTP API Tester, and APK Inspector/Extractor.
- Integrated Pure-Kotlin RFC 8032 `Ed25519Verifier` + HMAC-SHA256 `VuzServerClient` + 5-Level `AiRiskGuard` (`SAFE`..`CRITICAL`) with critical blocking and 2-step confirmation.

### 5. Manual Production Configuration Steps
1. **Firebase Auth / App Check:** Register SHA-1 & SHA-256 from `debug.keystore` (and Play Store release signing key) in Firebase Console and supply `app/google-services.json` (or `GOOGLE_SERVICES_JSON` GitHub Secret).
2. **Backend Deployment:** Bootstrap the sole Super Admin via `python3 -m vuz_backend.cli init-super-admin` before exposing `vuz-backend` externally behind HTTPS/TLS.
3. **Device Bridges:** Install Termux (`com.termux`) with `allow-external-apps=true` for Termux Bridge, and Shizuku (`moe.shizuku.privileged.api`) for ADB-level tier elevation without root.
