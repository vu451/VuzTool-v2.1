# Changelog — Vuz Tool v2.1.0 Ecosystem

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
2. **Backend Deployment:** Bootstrap the sole Super Admin via `python3 -m vuz_backend.cli init-superadmin` before exposing `vuz-backend` externally behind HTTPS/TLS.
3. **Device Bridges:** Install Termux (`com.termux`) with `allow-external-apps=true` for Termux Bridge, and Shizuku (`moe.shizuku.privileged.api`) for ADB-level tier elevation without root.
