package com.example.security

import android.content.Context
import android.content.Intent
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "AppCheckInit"

data class AppCheckDiagResult(
  val ok: Boolean,
  val providerLabel: String,
  val tokenPreview: String,
  val messageVi: String,
  val messageEn: String,
)

fun configureAppCheck(context: Context, intent: Intent?) {
  try {
    if (FirebaseApp.getApps(context).isEmpty()) {
      FirebaseApp.initializeApp(context)
    }
    installPlatformAppCheckProvider(context, intent)
  } catch (e: Exception) {
    VuzLogger.e(TAG, "Failed to initialize Firebase App Check", e)
  }
}

suspend fun inspectAppCheckToken(
  context: Context,
  forceRefresh: Boolean = false,
): AppCheckDiagResult {
  return try {
    if (FirebaseApp.getApps(context).isEmpty()) {
      FirebaseApp.initializeApp(context)
    }
    val resId = context.resources.getIdentifier("recaptcha_site_key", "string", context.packageName)
    val hasRecaptchaKey = resId != 0 && runCatching { context.getString(resId).trim() }
      .getOrDefault("").let { it.isNotEmpty() && !it.startsWith("YOUR_") }
    val providerLabel = when {
      BuildConfig.DEBUG -> "DebugAppCheckProvider"
      hasRecaptchaKey -> "RecaptchaEnterpriseProvider"
      else -> "PlayIntegrityProvider (${BuildConfig.DISTRIBUTION_CHANNEL})"
    }

    val tokenResult = withTimeoutOrNull(6_000L) {
      FirebaseAppCheck.getInstance().getAppCheckToken(forceRefresh).await()
    }
    if (tokenResult == null) {
      return AppCheckDiagResult(
        ok = false,
        providerLabel = providerLabel,
        tokenPreview = "",
        messageVi = "Quá thời gian lấy App Check token (6s) qua $providerLabel. Kiểm tra mạng hoặc đăng ký App Check trong Firebase Console.",
        messageEn = "Timed out fetching App Check token (6s) via $providerLabel. Check connectivity or Firebase Console App Check setup.",
      )
    }
    val rawToken = tokenResult.token
    if (rawToken.isBlank()) {
      AppCheckDiagResult(
        ok = false,
        providerLabel = providerLabel,
        tokenPreview = "",
        messageVi = "App Check trả về token rỗng ($providerLabel). Hãy kiểm tra cấu hình debug token hoặc reCAPTCHA/Play Integrity.",
        messageEn = "App Check returned an empty token ($providerLabel). Verify debug token or reCAPTCHA/Play Integrity setup.",
      )
    } else {
      val preview = if (rawToken.length > 16) "${rawToken.take(8)}…${rawToken.takeLast(6)} (${rawToken.length}c)" else "${rawToken.length}c"
      AppCheckDiagResult(
        ok = true,
        providerLabel = providerLabel,
        tokenPreview = preview,
        messageVi = "Lấy App Check token thành công ($providerLabel • $preview).",
        messageEn = "App Check token acquired ($providerLabel • $preview).",
      )
    }
  } catch (e: Exception) {
    val detail = e.localizedMessage ?: e.javaClass.simpleName
    VuzLogger.w(TAG, "App Check token check failed: $detail", e)
    AppCheckDiagResult(
      ok = false,
      providerLabel = if (BuildConfig.DEBUG) "DebugAppCheckProvider" else "ReleaseAppCheckProvider",
      tokenPreview = "",
      messageVi = "Lỗi App Check: $detail. Nếu đang dùng APK Debug hoặc Direct APK, hãy đăng ký debug token / reCAPTCHA site key hoặc chuyển sang BYOK / 9Router.",
      messageEn = "App Check failed: $detail. Register debug token / reCAPTCHA site key or switch to BYOK / 9Router.",
    )
  }
}
