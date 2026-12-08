package com.example.security

import android.content.Context
import android.content.Intent
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

private const val TAG = "AppCheckInit"

internal fun installPlatformAppCheckProvider(
  @Suppress("UNUSED_PARAMETER") context: Context,
  @Suppress("UNUSED_PARAMETER") intent: Intent?,
) {
  try {
    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
      PlayIntegrityAppCheckProviderFactory.getInstance()
    )
    VuzLogger.i(TAG, "PlayIntegrityAppCheckProviderFactory installed (release build).")
  } catch (e: Exception) {
    VuzLogger.e(TAG, "Failed to install PlayIntegrityAppCheckProviderFactory", e)
  }
}
