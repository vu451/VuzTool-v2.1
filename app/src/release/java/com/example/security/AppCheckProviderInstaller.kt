package com.example.security

import android.content.Context
import android.content.Intent
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

internal fun installPlatformAppCheckProvider(
  context: Context,
  @Suppress("UNUSED_PARAMETER") intent: Intent?,
) {
  try {
    val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
    val siteKey = if (resId != 0) context.getString(resId).trim() else ""
    if (siteKey.isNotEmpty() && !siteKey.startsWith("YOUR_")) {
      FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        RecaptchaAppCheckProviderFactory.getInstance(siteKey),
      )
      VuzLogger.i(TAG, "RecaptchaAppCheckProviderFactory installed (release build).")
    } else {
      FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        PlayIntegrityAppCheckProviderFactory.getInstance(),
      )
      VuzLogger.i(TAG, "PlayIntegrityAppCheckProviderFactory installed (release build).")
    }
  } catch (e: Exception) {
    VuzLogger.e(TAG, "Failed to install release App Check provider", e)
  }
}
