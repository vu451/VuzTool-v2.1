# Hướng Dẫn Cấu Hình Firebase Cho Vuz Tool / Firebase Setup Guide

Tài liệu này mô tả các bước kiểm tra và quản trị Firebase Backend cho **Vuz Tool** (`com.aistudio.vuztool.kxmpzq`).

## 1. Tài nguyên đã được cấu hình sẵn trong mã nguồn
- **Firebase Project ID**: `gen-lang-client-0206972881`
- **Firestore Database ID**: `ai-studio-android-vuztool-9d3b86d3-61c9-41c8-a492-f940d3d76fd4`
- **Config Files**:
  - `app/google-services.json`
  - `app/src/main/res/values/firebase_applet_config.xml`
  - `firebase-blueprint.json` & `firestore.rules`

## 2. Xác thực Google (Firebase Authentication)
1. Mở [Firebase Console](https://console.firebase.google.com/) -> chọn project `gen-lang-client-0206972881`.
2. Vào **Authentication > Sign-in method**, đảm bảo **Google** đang bật (`Enabled`).
3. Vào **Project Settings > General > Your apps**, xác nhận Android app package `com.aistudio.vuztool.kxmpzq` đã có đủ **SHA-1** và **SHA-256** (cả bản debug và bản release keystore khi phát hành Google Play).
4. Trong app, đăng nhập dùng `androidx.credentials.CredentialManager` (`GetSignInWithGoogleOption`). Không sử dụng `signInAnonymously()` hay đăng nhập giả.

## 3. Cloud Firestore & Bảo mật theo UID (`firestore.rules`)
Dữ liệu đám mây được phân tách theo cấu trúc:
- `userProfiles/{userId}`
- `userNotes/{userId}/items/{noteId}`
- `userTodos/{userId}/items/{todoId}`
- `userExpenses/{userId}/items/{expenseId}`
- `userToolHistory/{userId}/items/{entryId}`
- `userSettings/{userId}/items/{settingId}`

Mọi rule kiểm tra `request.auth.uid == userId` và xác thực kiểu dữ liệu/giới hạn độ dài. Không dùng rule mở công khai (`allow read, write: if true`).

## 4. Firebase AI Logic & App Check
- `configureAppCheck(this, intent)` được gọi đầu tiên trong `MainActivity.onCreate()`.
- Debug builds dùng `DebugAppCheckProviderFactory`; Release builds dùng `RecaptchaAppCheckProviderFactory` với `R.string.recaptcha_site_key`.
- Trợ lý AI sử dụng `Firebase.ai.generativeModel("gemini-3.8-flash")` qua Firebase AI Logic — **không nhúng API Key bí mật vào APK**.

## 5. Mở rộng tùy chọn (FCM / Cloud Storage)
- Nếu muốn nhận thông báo đẩy từ xa, thêm Firebase Cloud Messaging (`firebase-messaging`) và xin quyền `POST_NOTIFICATIONS` trên Android 13+.
- Nếu muốn đồng bộ tệp đính kèm lớn lên Cloud Storage, bật Firebase Storage trong Console và áp dụng Storage Security Rules theo `request.auth.uid == userId`.
