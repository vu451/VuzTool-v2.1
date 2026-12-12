# VuzTool (Kim Vũ) — Commercial Release & Staged Rollout Checklist

## 1. Distribution Profiles (`DIRECT` vs `STORE`)
- **Direct GitHub Release Build (default)**:
  ```bash
  ./gradlew :app:assembleRelease -PdistributionChannel=direct
  ```
  - Includes self-update GitHub OTA (`update.json` + SHA-256 + signer cert verification), `REQUEST_INSTALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, and `com.termux.permission.RUN_COMMAND` with rationale & audit logging.
- **Google Play Store Build**:
  ```bash
  ./gradlew :app:bundleRelease -PdistributionChannel=store -PdisableAbiSplits=true
  ```
  - Sets `BuildConfig.DISTRIBUTION_CHANNEL = "store"`, strips `REQUEST_INSTALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, and `RUN_COMMAND` via `StripStoreSensitivePermissionsTask`, and disables in-app APK sideloading to comply with Play Developer Program policies.

## 2. Signing, Keystore Continuity & Secrets Security
- Release Keystore (`my-upload-key.jks`, alias `upload`) stored outside git (`KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD` in GitHub Secrets).
- CI runs `apksigner verify --print-certs` on every generated release APK before publishing GitHub Release.
- Never delete or rotate release signing keys without Play App Signing key upgrade plan; SHA-256 fingerprint registered in Firebase Project Settings for Google Sign-In + App Check (`PlayIntegrity` in release, debug provider stripped).
- Verify version sync across Android, Backend, Termux & Changelog: `python3 .github/scripts/verify_version_sync.py`.

## 3. Code Shrinking, Room Migrations & Mapping Archival
- Release build runs R8 (`isMinifyEnabled = true`, `isShrinkResources = true`) with keep rules for Glance, BouncyCastle, Room, Moshi, Tink, and Firebase.
- Archive `app/build/outputs/mapping/release/mapping.txt` with every tagged release (`v*`) for crash de-obfuscation.
- Verify `VuzDatabase` has explicit `MIGRATION_1_2`..`MIGRATION_6_7`, updated schema export under `app/schemas/`, and zero `fallbackToDestructiveMigration()` calls.

## 4. Security, `.vuzpkg`, Termux:X11 & Privacy Verification
- All remote endpoints require HTTPS (`BACKEND_CERT_PINS` supported); only local loopback (`127.0.0.1`, `localhost`) permits cleartext in release.
- Password Vault requires Biometric/Device Credential, enables `FLAG_SECURE`, and auto-clears clipboard after 30 seconds.
- `.vuzpkg` packages enforce Zip-Bomb/Zip-Slip guards, per-file SHA-256, `min_app_version`, anti-downgrade, and explicit user confirmation on `UNVERIFIED` packages (no auto-exec).
- Mod Hub blocks `.apk`/`.dex`/`.so`/`.jar`/anti-cheat markers, gates community sharing to approved open licenses, and maintains SHA-256 verified SAF backups for 1-tap restore.
- AI prompts require explicit user privacy consent before first send.
- In-app **Delete Account & All Data** wipes local Room DB, DataStore prefs, Keystore BYOK entries, Firestore subcollections, and Firebase Auth account.
- Privacy Policy, Terms of Use, Refund Policy & VN Decree 13/2023/ND-CP summary accessible from Onboarding, Auth, Settings, and Profile (`SUPPORT_EMAIL` BuildConfig / `support@vuztool.example`).

## 5. Backend Pre-Upgrade & Staged Rollout Strategy
1. **Backend Backup & Verify**: Run `python3 -m vuz_backend.cli backup-db --out backups/pre_release.db` and `python3 -m unittest discover -s vuz-backend/tests -v` before deploying backend updates.
2. **Internal Test**: 100% pass of `verify_version_sync.py`, `vuz-backend/tests`, `vuz-tool-termux/tests`, `:app:testDebugUnitTest`, `:app:lintDebug`, and `:app:assembleRelease`.
3. **Stage 1 (5% Rollout / 24h)**: Monitor ANR < 0.47%, Crash-free sessions >= 99.5%, OTA `update.json` & `SHA256SUMS.txt` telemetry.
4. **Stage 2 (20% Rollout / 48h)**: Verify memory/battery stability and `v2.1 → 3.0.0` lossless upgrade on Android 8–15 devices.
5. **Stage 3 (50% → 100% Rollout)**: Full production promotion; keep previous build SHA-256, `restore-db` snapshot, and remote config snapshot ready for 1-click rollback.
