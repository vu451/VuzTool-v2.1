# VZ TOOL ULTRA — v1.0.0 Architecture, Security & Audit Dossier

> **Version:** `1.0.0` (`versionCode = 6` — monotonic increment kept above prior builds so existing devices can upgrade cleanly)
> **Scope:** Unified cross-platform developer, security inspection, telemetry, and server-companion toolkit spanning **Android (Kotlin + Jetpack Compose)**, **Web Admin / User Portal (`vuz-backend`)**, and **Termux CLI Kit (`vuz-tool-termux`)**.

---

## 1. Executive Summary & Scope Boundaries
VZ TOOL ULTRA (`v1.0.0`) delivers a verified dark-frosted **Liquid Glass** experience across Android and the Web Admin/Portal, repairs **P0 HTTP 401 / HTTPS diagnostics**, and adds real, lawful engineering utilities:
- **Included & Verified:** Auth 401 & TLS/Skew self-diagnostics, Live Host OS Metrics, Web Security & Header/CSP Inspector, Owner-Authorized Bounded HTTP Load Tester with Emergency Stop & Circuit Breaker, Managed Links & Scoped API Keys, and Public RSS/Atom Social Watchtower with full-purge deletion.
- **Explicitly Excluded (Lawful / Technical Guardrails):** Unrooted VM hypervisor faking, anti-bot/CAPTCHA/get-key bypasses, credential stuffing or automated social posting bots, and unbounded HTTP flood/DDoS modes are excluded by architecture and policy.

## 2. System Architecture Diagram
```
+---------------------------+        HTTPS / TLS + Bearer + X-Vuz-Session-Token        +------------------------------+
|  Android App (Compose M3) | <--------------------------------------------------------> | vuz-backend (Python stdlib)  |
|  - Liquid Glass Dark Theme|     + Ed25519 Signed Remote Config & License Envelopes     | - SQLite WAL (db.py)         |
|  - WebSecurityInspector   |     + /api/diagnostics/auth, /api/system/host-metrics      | - Web Admin & User Portal    |
|  - AuthorizedLoadTester   |     + /api/links, /api/keys, /api/watchtower/*             | - Ed25519 + TOTP + HashChain |
|  - UltraLabDashboard      |                                                            +------------------------------+
+-------------+-------------+
              |  RUN_COMMAND (User-confirmed + RiskGuard + AuditLog)
              v
+---------------------------+
| Termux CLI Kit (1.0.0)    |
| vuz-tool doctor / runner  |
+---------------------------+
```

## 3. Feature Specification & Acceptance Matrix

| Module | Status | Notes & Evidence |
|---|---|---|
| Version Sync (`v1.0.0`, code `6`) | **Done** | Verified via `verify_version_sync.py` & `release_manifest_tool.py --self-test` |
| P0 Auth 401 & HTTPS Diagnostics | **Done** | `GET /api/diagnostics/auth` + `VuzServerClient.diagnoseAuth401` + UI cards & unit tests |
| VisionOS Liquid Glass UI (Web & Android) | **Done** | Frosted CSS tokens + Material 3 `Color.kt`/`CyberComponents.kt` preserving WCAG contrast |
| Live Host OS Metrics (CPU/RAM/Disk/Ports) | **Done** | `GET /api/system/host-metrics` (stdlib OS + `/proc/meminfo` + loopback probe); Admin/localhost gated |
| Web Security & Header/CSP Inspector | **Done** | Redirect chain (no bypass), TLS/cert days, HSTS/CSP/XFO/CORS/Cookie scoring + MD/JSON export |
| Authorized Bounded Load Tester | **Done** | Requires owner confirmation + allowlist + clamped `<=10W / 20RPS / 30s` + Stop + Circuit Breaker |
| Managed Links & Scoped API Keys | **Done** | `/api/links` SSRF guard + status/redirect check; `/api/keys` stores SHA-256 hash only (`key_once`) |
| Social Watchtower (RSS/Atom Public Feeds) | **Done** | XXE-safe XML parser (`<!DOCTYPE` blocked) + keyword matching + Delete All Purge |
| On-Device Hardware & Termux:X11 Verification | **Blocked (No Emulator/Device)** | Environment lacks connected physical Android hardware & Termux:X11 display server |
| Release Play/Signing APK (`assembleRelease`) | **Blocked (CI Secrets)** | Requires GitHub CI keystore secrets (`STORE_PASSWORD`, `KEY_PASSWORD`) |

## 4. UI/UX Liquid Glass Design System
- **Palette:** Deep cosmic canvas `#070B16`, frosted elevated surface `#0D1424` / `rgba(13,20,36,0.86)`, hairline specular borders `rgba(255,255,255,0.13)`, primary `#69A7FF`, secondary `#A78BFA`, semantic Emerald `#42D6A4` / Amber `#FFBF69` / Rose `#FF647C`.
- **Accessibility & Contrast:** Preserves `>= 7.0:1` primary text contrast and `>= 4.5:1` secondary/accent contrast (validated by `Stage3UiContrastFormattingTest`), plus `48.dp` minimum touch targets and `prefers-reduced-motion: reduce` support on Web.
- **Performance:** Android uses lightweight gradient specular borders instead of GPU-heavy `RenderEffect` blur shaders on scrolling cards.

## 5. Security Architecture & Zero-Trust Controls
- **No Plaintext Secrets:** Issued API keys are hashed with SHA-256 before persistence (`issued_api_keys.key_hash`) and shown once (`key_once`); Android credentials remain AES-256-GCM encrypted in `SecureByokStore`.
- **SSRF & XXE Protection:** All outbound backend probes (`validate_public_http_url`) and Android link/security inspectors (`WebWatchManager.validatePublicWebUrl`) reject private/RFC1918/CGNAT/loopback/metadata IPs (except explicit test overrides). RSS/Atom ingestion blocks `<!DOCTYPE`/`<!ENTITY` payloads before XML parsing.
- **CSP Hygiene:** Web Admin & Portal forbid `innerHTML`/`outerHTML`, inline `<script>`, and inline `style=` attributes (`test_web_admin_stage2.py`).

## 6. HTTP 401 & HTTPS Root-Cause Diagnostic Protocol
1. **`VZ-4003` (Transport / URL / TLS):** Non-HTTPS remote origin or untrusted/expired TLS certificate.
2. **`VZ-1002` (Local Token Missing/Expired):** `vuz_server.py` running in local-token mode without `X-Vuz-Session-Token` header or cookie.
3. **`VZ-1003` (Bearer / Signature / Clock Skew):** Missing or expired Bearer JWT, unauthenticated device secret mismatch, or device clock skewed beyond ±300s (`server_epoch_sec` compared automatically).
4. **Reverse Proxy Hint:** Checks `X-Forwarded-Proto` when TLS terminates at Nginx/Caddy/Cloudflare.

## 7. Data Models & Persistence
- Backend SQLite tables added cleanly via `CREATE TABLE IF NOT EXISTS` in `vuz_backend/db.py`:
  - `managed_links`: owner-scoped slugs, `target_url`, `campaign`, `source_tag`, `last_status`, `last_http_code`, `redirect_target`.
  - `issued_api_keys`: `key_hash`, `key_preview`, `scope`, `usage_limit`, `usage_count`, `expires_at`, `is_revoked`.
  - `social_watch_sources`: `platform`, `handle_or_label`, `feed_url`, `keywords_json`, `items_json`, `is_paused`.
- Android Room `VuzDatabase` schema left unmodified to preserve 100% upgrade compatibility without destructive migrations.

## 8. API & CLI Contracts
- `GET /api/diagnostics/auth` -> diagnostic status, `server_epoch_sec`, HTTPS proxy state, non-secret header presence.
- `GET /api/system/host-metrics` -> hostname, platform, CPU cores, load avg, RAM MB, disk GB, active local ports `[8787, 8788, 5900, ...]`.
- `GET/POST /api/links`, `POST /api/links/{id}/check`, `DELETE /api/links/{id}`.
- `GET/POST /api/keys`, `POST /api/keys/{id}/revoke`.
- `GET/POST /api/watchtower/sources`, `POST /api/watchtower/sources/{id}/refresh|toggle`, `DELETE /api/watchtower/sources/{id}`, `DELETE /api/watchtower/all`.

## 9. Web Admin & Termux Setup Guide
- **Web Backend & Local Unlock:** Run `cd vuz-backend && python3 -m vuz_backend.server` -> check terminal for URL and `X-Vuz-Session-Token` -> unlock in Admin/Portal or paste into Android Settings.
- **Termux Kit Doctor:** `pip install -e ./vuz-tool-termux && vuz-tool doctor`.

## 10. Anti-Abuse & Privacy Commitments
- Load Tester requires explicit owner checkbox + host allowlist + clamped limits (`<= 10 workers`, `<= 20 RPS`, `<= 30s`) + live Emergency Stop + automatic Circuit Breaker on 50% error rate or 5 consecutive failures.
- Social Watchtower ingests only explicit user-supplied public RSS/Atom feeds and offers one-click **Delete All** purge (`DELETE /api/watchtower/all`).

## 11. Build, CI & Verification Commands
```bash
python3 .github/scripts/verify_version_sync.py
python3 .github/scripts/release_manifest_tool.py --self-test
python3 -m unittest discover -s vuz-backend/tests -v
python3 -m unittest discover -s vuz-tool-termux/tests -v
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon --max-workers=2 --no-configuration-cache
./gradlew :app:assembleDebug -PdistributionChannel=store --no-daemon --max-workers=2 --no-configuration-cache
```
