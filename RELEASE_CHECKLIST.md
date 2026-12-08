# VuzTool (Kim Vũ) — Commercial Release & Staged Rollout Checklist

## 1. Distribution Profiles (`DIRECT` vs `STORE`)
- **Direct GitHub Release Build (default)**:
  ```bash
  gradle :app:assembleRelease :app:bundleRelease
  ```
  - Includes self-update GitHub OTA (`update.json` + SHA-256 + signer cert verification).
- **Google Play Store Build**:
  ```bash
  gradle :app:bundleRelease -PdistributionChannel=store
  ```
  - Automatically sets `BuildConfig.DISTRIBUTION_CHANNEL = "store"`, disabling in-app self-OTA APK sideloading and third-party APK installers to comply with Play Developer Program policies.

## 2. Signing & Secrets Security
- Release Keystore (`my-upload-key.jks`, alias `upload`) stored outside git (`KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD` in GitHub Secrets).
- Never delete or rotate release signing keys without Play App Signing key upgrade plan; SHA-256 fingerprint registered in Firebase Project Settings for Google Sign-In + App Check.
- Play App Check provider uses `PlayIntegrity` strictly in release; `debugImplementation` App Check debug provider is stripped from release.

## 3. Code Shrinking & Mapping Archival
- Release build runs R8 (`isMinifyEnabled = true`, `isShrinkResources = true`).
- Archive `app/build/outputs/mapping/release/mapping.txt` with every tagged release (`v*`) for crash de-obfuscation.

## 4. Security & Privacy Verification
- All remote endpoints require HTTPS; only local on-device loopback (`127.0.0.1`, `localhost`) permits cleartext in release.
- Password Vault requires Biometric/Device Credential, enables `FLAG_SECURE`, and auto-clears clipboard after 30 seconds.
- AI prompts prompt explicit user privacy consent before first send.
- In-app **Delete Account & All Data** wipes local Room DB, DataStore prefs, Keystore BYOK entries, Firestore subcollections, and Firebase Auth account.
- Privacy Policy, Terms of Use, Refund Policy & VN Decree 13/2023/ND-CP summary accessible from Onboarding, Auth, Settings, and Profile (`SUPPORT_EMAIL` BuildConfig / `support@vuztool.example`).

## 5. Staged Rollout Strategy
1. **Internal Test**: 100% pass of `:app:testDebugUnitTest`, `:app:lintDebug`, and backend `unittest`.
2. **Stage 1 (5% Rollout / 24h)**: Monitor ANR < 0.47%, Crash-free sessions >= 99.5%, OTA update.json telemetry.
3. **Stage 2 (20% Rollout / 48h)**: Verify memory/battery stability on Android 8–15 devices.
4. **Stage 3 (50% → 100% Rollout)**: Full production promotion; keep previous build SHA-256 & remote config snapshot ready for 1-click rollback.
