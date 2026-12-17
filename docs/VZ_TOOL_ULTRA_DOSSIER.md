# VZ TOOL ULTRA — v1.1.1 Architecture, Security, Acceptance & Operations Dossier

> **Version:** `1.1.1` (`versionCode = 7`, `applicationId = com.aistudio.vuztool.kxmpzq`)
> **Scope:** Unified cross-platform ecosystem spanning **Android (Kotlin + Jetpack Compose M3)**, **Unified Backend & Web Portal/Admin (`vuz-backend`)**, and **Termux CLI Kit (`vuz-tool-termux`)**.

---

## 1. Current-State Audit Report (Section 11.1)
1. **Stack & Entry Points:**
   - **Android (`app/`):** Kotlin, Jetpack Compose Material 3 (`minSdk 26`, `targetSdk 36`), Room (`VuzDatabase`, non-destructive migrations preserved), Jetpack DataStore (`AppPreferences`), Firebase Auth + Firestore (when configured), Android Keystore / AES-256-GCM (`SecureByokStore`), dual manifest channel build (`direct` vs `store` via `-PdistributionChannel`).
   - **Backend & Web (`vuz-backend/`):** Python 3 stdlib HTTP server (`vuz_server.py`, `vuz_backend/app.py`, `vuz_backend/ultra_modules.py`), SQLite WAL (`vuz_backend/db.py`), PBKDF2-SHA256 + Ed25519 + HMAC-SHA256 + TOTP 2FA (`vuz_backend/security.py`), CSP-hardened static Web frontend (`vuz-backend/web/`).
   - **Termux CLI (`vuz-tool-termux/`):** Pure-Python CLI/TUI (`vuz_termux/cli.py`, `tools.py`, `backend_client.py`, `vuz_kit.py`, `ai_terminal.py`).
2. **Pre-Upgrade Gaps Resolved in v1.1.1:**
   - **HTTP 401 & Proxy Auth Diagnosis (P0):** Added secret-free `/api/diagnostics/auth`, `VuzServerClient.diagnoseAuth401`, Termux `vuz doctor`, reverse-proxy HTTPS (`X-Forwarded-Proto`/`X-Forwarded-Host`) detection, and `vuz_refresh` HttpOnly cookie rotation.
   - **Web CSP & Security Controls:** Replaced inline styles/scripts/DOM HTML sinks with safe DOM APIs, added proxy-aware `Origin`/CSRF checks, RBAC role presets, Emergency Lock mode, and SHA-256 + payload-verified JSON Backup Restore.
   - **Accessibility & Performance:** Wired persisted DataStore `reducedMotionEnabled` into `LocalReducedMotion` / `rememberReduceMotion()` and Web CSS `data-reduced-motion`, kept Liquid Glass lightweight on Android (`Brush` specular borders without heavy `RenderEffect`), and added global quick search + section filtering + favorites.
   - **Lawful Limits:** Explicitly excluded unrooted fake hypervisors, anti-bot/CAPTCHA/get-key bypasses, credential harvesting, and unbounded load/DDoS modes.

---

## 2. Architecture Diagram (Section 11.2)
```
+-------------------------------------+       HTTPS/TLS + Bearer + Cookie + CSRF/Origin       +--------------------------------------+
|  Android App (Compose M3, v1.1.1)   | <---------------------------------------------------> | vuz-backend (Python stdlib + WAL)    |
|  - Liquid Glass + Reduced Motion    |   + Ed25519 Signed Remote Config & License Envelopes  | - Public Workspace (/)               |
|  - UltraLabDashboard + DevFormat    |   + /api/diagnostics/auth, /api/system/host-metrics   | - User Portal (/portal)              |
|  - WebSecurityInspector + LoadTest  |   + /api/tools/web-inspect, /api/staging/echo         | - Private Admin (/admin) + RBAC      |
+------------------+------------------+   + /api/links*, /api/keys*, /api/watchtower/*        | - Hash-Chain Audit + Emergency Lock  |
                   |                                                                          +--------------------------------------+
                   | RUN_COMMAND + PolicyEngine + User Confirmation + audit_logs
                   v
+-------------------------------------+
| Termux CLI Kit (`vuz-tool-termux`)  |
| vuz doctor / --auth-diag / vuz-kit  |
+-------------------------------------+
```

Three security zones are strictly enforced:
- **Public Workspace (`/`, `/download`, `/api/health`, `/api/staging/echo`):** Zero admin endpoints, zero secrets, zero internal host dumps.
- **Authenticated User Portal (`/portal`, `/api/links*`, `/api/keys*`, `/api/watchtower/*`, `/api/tools/web-inspect`):** User-scoped RBAC, HttpOnly cookies + CSRF `X-Vuz-Csrf-Token`, SSRF & XXE guards.
- **Private Admin & Local Control (`/admin`, `/api/admin/*`, `/api/system/host-metrics`, `127.0.0.1:8787`):** Loopback bind by default, sole `super_admin`, delegated RBAC presets, TOTP 2FA, Emergency Lock, and hash-chained `audit_logs`.

---

## 3. Source Code & Modified Files Inventory (Sections 11.3–11.4)
- **Backend & Web (`vuz-backend/`):** `vuz_backend/db.py`, `vuz_backend/security.py`, `vuz_backend/catalog_200.py`, `vuz_backend/ultra_modules.py`, `vuz_backend/app.py`, `vuz_server.py`, `web/api.js`, `web/styles.css`, `web/index.html`, `web/index.js`, `web/portal.html`, `web/portal.js`, `web/admin.html`, `web/admin/i18n.js`, `web/admin/app.js`, `tests/test_ultra_modules.py`.
- **Termux CLI (`vuz-tool-termux/`):** `vuz_termux/backend_client.py`, `vuz_termux/tools.py`, `vuz_termux/cli.py`, `tests/test_termux_cli.py`, `tests/test_vuz_kit.py`.
- **Android (`app/`):** `tools/Ultra200Catalog.kt`, `tools/DevFormatUtilities.kt`, `tools/PrivilegeAndTermuxBridge.kt`, `tools/TermuxCommandResultReceiver.kt`, `data/local/AppPreferences.kt`, `ui/theme/Theme.kt`, `ui/components/AppDesignComponents.kt`, `ui/VuzViewModel.kt`, `ui/screens/SettingsScreen.kt`, `ui/screens/ToolCenterScreen.kt`, `ui/screens/DevStudioAndEcosystemScreen.kt`, `ui/screens/UltraModulesPanel.kt`, `MainActivity.kt`, `res/values/strings.xml`, `test/java/com/example/UltraModulesSecurityAndLoadTest.kt`, `test/java/com/example/TermuxBridgeAndNetworkDiagTest.kt`.
- **Config & Docs:** `.env.example`, `CHANGELOG.md`, `docs/VZ_TOOL_ULTRA_DOSSIER.md`.

---

## 4. Migration & Backup/Restore Plan (Section 11.5)
- **Android Room DB (`VuzDatabase`):** Schema untouched in `v1.1.1`; `fallbackToDestructiveMigration` is strictly forbidden. Device upgrades from `versionCode <= 6` to `versionCode = 7` preserve local data and DataStore preferences (`reduced_motion_enabled` defaults safely to `false`).
- **Backend SQLite WAL (`vuz.db`):** New tables/columns added via idempotent `CREATE TABLE IF NOT EXISTS` / additive column checks in `vuz_backend/db.py`.
- **CLI WAL Snapshot & Restore:**
  ```bash
  python3 -m vuz_backend.cli --db vuz-backend/data/vuz.db backup-db --out backups/vuz.snap.db
  python3 -m vuz_backend.cli --db vuz-backend/data/vuz.db restore-db --in backups/vuz.snap.db
  ```
- **JSON Backup & Restore (Super Admin API/Web UI):** `GET /api/admin/backup` exports config/flags/campaigns/plugins; `POST /api/admin/backup/restore` validates payload structure and restores atomically inside an audit-logged transaction.

---

## 5. Build, Install & Environment Template (Sections 11.6–11.7)
- **Environment Template:** See root `.env.example` (contains zero secrets; Firebase AI Logic uses `app/google-services.json` + App Check, and custom keys live in AI Studio Secrets Panel or `SecureByokStore`).
- **Build Commands:**
  - Direct APK: `./gradlew :app:assembleDebug --no-daemon --max-workers=2 --no-configuration-cache`
  - Play Store Manifest Check (`REQUEST_INSTALL_PACKAGES` / `SYSTEM_ALERT_WINDOW` / `RUN_COMMAND` stripped): `./gradlew :app:assembleDebug -PdistributionChannel=store --no-daemon --max-workers=2 --no-configuration-cache`
  - Backend Server: `cd vuz-backend && python3 -m vuz_backend.server --host 127.0.0.1 --port 8787`
  - Termux CLI: `pip install -e ./vuz-tool-termux && vuz doctor`

---

## 6. API Documentation (Section 11.8)
- `GET /api/health` — Public liveness + synced `version` (`1.1.1`) + `emergency_lock` state.
- `GET /api/diagnostics/auth` — Secret-free diagnostic returning header presence (`Authorization`, `X-Vuz-Session-Token`, cookies), `X-Forwarded-Proto`/`X-Forwarded-Host`, `server_epoch_sec`, and remediation hints for HTTP `401` (`VZ-1002`, `VZ-1003`, `VZ-4003`).
- `POST /api/auth/login`, `POST /api/auth/refresh` — Rotates `vuz_refresh` HttpOnly cookie + JSON refresh token; detects token reuse and revokes token family.
- `GET/POST /api/staging/echo` — Bounded safe staging endpoint for owner-authorized load/HTTP sanity tests.
- `GET /api/catalog/ultra200?category=&q=` — Full 200-module ULTRA catalog (Categories `A..J`) with honest execution target bindings.
- `POST /api/tools/web-inspect` — Authenticated SSRF-safe HTTP/redirect/header/CSP/TLS inspector.
- `POST /api/tools/dns-lookup` — Authenticated SSRF-safe public DNS (`A`/`AAAA`/Reverse PTR) lookup rejecting loopback, private, and `.local`/`.internal` targets.
- `GET/POST /api/links`, `POST /api/links/{id}/check`, `DELETE /api/links/{id}`, `GET /api/links/export?format=csv|json` — Formula-injection-safe CSV & JSON exports.
- `GET/POST /api/keys`, `POST /api/keys/{id}/revoke` — SHA-256 hashed API keys (`key_once` displayed once).
- `GET/POST /api/watchtower/sources`, `PATCH /api/watchtower/sources/{id}/meta`, `POST /api/watchtower/sources/{id}/refresh|toggle`, `DELETE /api/watchtower/sources/{id}`, `DELETE /api/watchtower/all`, `GET /api/watchtower/export?format=md|json`.
- `GET /api/system/host-metrics`, `GET /api/system/runtimes` — Admin/localhost gated live OS telemetry and capability probe (CPU, RAM, disk, Docker/QEMU/X11/Termux/adb binary availability without faking VMs).
- `GET /api/admin/server-diagnostics` — Admin `monitoring.view` endpoint returning local port probes (`8787`, `8788`, `5900`, `11434`, `20128`), SQLite DB size & table row counts, Termux job queue snapshot, and recent `WARN`/`ALERT` audit entries.
- `GET /api/admin/role-presets`, `POST /api/admin/admins`, `POST /api/admin/emergency-lock`, `GET /api/admin/backup`, `POST /api/admin/backup/restore`.

---

## 7. Operations & Setup Guides (Sections 11.9–11.13)
- **9. Admin Setup Guide:** Run `python3 -m vuz_backend.cli --db data/vuz.db init-super-admin --username vuz_root` once (DB enforces single `super_admin`). Enable TOTP 2FA in `/admin`, use Role Presets (`operator_ops`, `catalog_moderator`, `security_auditor`) for delegated admins, and keep `Emergency Lock` ready for incident containment.
- **10. Local Server Setup Guide:** Bind `127.0.0.1:8787` locally. Copy the startup `X-Vuz-Session-Token` printed to terminal to unlock `/admin` or `/portal`. For remote VPS exposure, place behind Nginx/Caddy TLS with `VUZ_TRUST_PROXY=1`, `VUZ_COOKIE_SECURE=1`, and `VUZ_ALLOWED_ORIGINS=https://your-domain`.
- **11. Link & Key Provider Guide:** Manage owned links in `/api/links` and short-lived scoped keys in `/api/keys`. No automated CAPTCHA/get-key/ad-wall bypasses are permitted; external shortlink providers require user-supplied official API keys stored server-side.
- **12. Social OAuth/API & Public Feed Watchtower Guide:** Uses user-configured public RSS/Atom feeds with XXE blocking (`<!DOCTYPE` rejected) and SSRF IP validation. Private social accounts requiring platform OAuth apps need developer credentials registered in that provider's console and stored server-side.
- **13. Authorized Load Test Guide:** Target defaults to `/api/staging/echo` or explicit allowlisted HTTPS/localhost staging hosts. Requires checking the owner authorization checkbox, respects strict hard caps (`<= 10` workers, `<= 20 RPS`, `<= 30s`), provides live **EMERGENCY STOP**, and auto-trips Circuit Breaker on >=50% error rate or 5 consecutive transport failures.

---

## 8. Security Report & Acceptance Matrix (Sections 10, 11.14–11.15)
- **Security Controls Verified:** Zero plaintext API keys in DB (`SHA-256` + `key_once`), AES-256-GCM Keystore tokens on Android, double-submit CSRF + proxy-aware `Origin` checks, strict CSP (zero `innerHTML`/`outerHTML`, inline `style=`, inline `<script>`), formula-safe CSV export escaping, SSRF IP blocklist, XXE block (`<!DOCTYPE`/`<!ENTITY`), and non-destructive migrations.

| Feature / Domain | Related Modules / Files | Status | Verification & Actual Test Result | Remaining Limits / Required Access |
|---|---|---|---|---|
| Sync Versioning (`1.1.1`, `code 7`) | `gradle.properties`, `metadata.json`, `.github/scripts/*` | **Done** | `verify_version_sync.py` & `release_manifest_tool.py --self-test` passed (`exit 0`) | None |
| P0 Auth 401, Proxy TLS & Refresh Cookie | `vuz_backend/app.py`, `security.py`, `VuzServerClient.kt` | **Done** | `vuz-backend/tests` **35/35 OK** + `UltraModulesSecurityAndLoadTest` passed | External domain TLS certs require live VPS DNS |
| Web Admin/Portal Liquid Glass & CSP | `vuz-backend/web/*`, `test_web_admin_stage2.py` | **Done** | `test_csp_headers_and_zero_unsafe_dom_patterns` & RBAC/Lock/Restore tests **OK** | Live browser visual sign-off done via streaming/host browser when deployed |
| Termux CLI `vuz doctor` & AI Kit | `vuz_termux/cli.py`, `tools.py`, `backend_client.py`, `vuz_kit.py` | **Done** | `vuz-tool-termux/tests` **13/13 OK** (`test_doctor_command_and_auth_diagnostics`, etc.) | Termux:X11 & `9router` processes tested against local mock/available binaries; phone Termux requires `allow-external-apps=true` |
| Android Theme, Reduced Motion & Ultra Lab | `Theme.kt`, `AppPreferences.kt`, `SettingsScreen.kt`, `UltraModulesPanel.kt`, `DevFormatUtilities.kt` | **Done** | `:app:testDebugUnitTest :app:assembleDebug` (`direct` & `store`) **BUILD SUCCESSFUL** | No live ADB/emulator in build sandbox for physical touch/display tests |
| Links, API Keys & Public RSS Watchtower | `ultra_modules.py`, `UltraEcosystemClient.kt`, `DevFormatUtilities.kt` | **Done** | CRUD, SSRF rejection, XXE block, CSV/MD/JSON exports verified in unit tests | Third-party paid social APIs (Instagram/TikTok/X OAuth) need user OAuth app keys |
| Bounded Authorized Load Tester | `AuthorizedLoadTester.kt`, `portal.js`, `/api/staging/echo` | **Done** | Caps (`<=10W/20RPS/30s`), allowlist, Stop signal & Circuit Breaker unit-tested | External targets must belong to user allowlist |
| PC / Virtual Lab Hypervisor Control | `GET /api/system/runtimes` | **Partial (Honest Probe)** | Host runtime probe detects real binaries/OS metrics cleanly (`test_ultra_modules.py`) | Android unrooted devices lack KVM/QEMU hypervisor; VM launches require host backend or Termux/proot tooling |
| Signed Play Store Release Bundle | `.github/workflows/build-apk.yml` | **Blocked (CI Secrets)** | `store` debug APK built & manifest permission-stripped verified | Production `assembleRelease` requires CI keystore secrets (`STORE_PASSWORD`, `KEY_PASSWORD`) |

---

## 9. Release Notes & Rollback Guide (Sections 11.16–11.17)
- **Release Notes:** Full `v1.1.1` notes maintained in root `CHANGELOG.md`.
- **Rollback Guide:**
  1. **Backend Config / DB:** Restore prior SQLite snapshot (`python3 -m vuz_backend.cli --db vuz-backend/data/vuz.db restore-db --in backups/vuz.snap.db`) or revert Admin Remote Config via `/admin` -> Config History -> Rollback / `POST /api/admin/backup/restore`.
  2. **Android APK:** Publish a higher `versionCode` hotfix (`>= 8`) built from the previous release tag, preserving `VuzDatabase` schema compatibility (never downgrade `versionCode` over existing installs without uninstalling).
  3. **Incident Containment:** Toggle **Emergency Lock** (`POST /api/admin/emergency-lock` in `/admin`) to halt mutating sessions immediately while keeping `/api/health` and `/admin/emergency-lock` unlock operational for `super_admin`.
