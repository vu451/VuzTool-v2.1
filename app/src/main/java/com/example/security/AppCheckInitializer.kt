package com.example.security

import android.content.Context
import android.content.Intent
import com.google.firebase.FirebaseApp

private const val TAG = "AppCheckInit"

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
