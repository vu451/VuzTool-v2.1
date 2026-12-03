package com.example.data.remote

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.security.MessageDigest

object GoogleAuthHelper {
  private const val TAG = "VuzGoogleAuth"

  private fun safeAuth(): FirebaseAuth? =
    runCatching {
      FirebaseApp.getInstance()
      Firebase.auth
    }.getOrNull()

  private fun resolveWebClientId(context: Context): String? {
    val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
    if (resId == 0) return null
    return runCatching { context.getString(resId) }.getOrNull()?.takeIf { it.isNotBlank() }
  }

  private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }

  @Suppress("DEPRECATION")
  fun signingSha1(context: Context): String? = runCatching {
    val pm = context.packageManager
    val sigBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
      info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
    } else {
      val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
      info.signatures?.firstOrNull()?.toByteArray()
    } ?: return null
    val digest = MessageDigest.getInstance("SHA-1").digest(sigBytes)
    digest.joinToString(":") { "%02X".format(it) }
  }.getOrNull()

  fun currentUser(): FirebaseUser? = safeAuth()?.currentUser

  suspend fun attemptAutoSignIn(context: Context): FirebaseUser? {
    val auth = safeAuth() ?: return null
    auth.currentUser?.let { return it }
    val clientId = resolveWebClientId(context) ?: return null

    val credentialManager = CredentialManager.create(context)
    val googleIdOption = GetGoogleIdOption.Builder()
      .setFilterByAuthorizedAccounts(true)
      .setServerClientId(clientId)
      .setAutoSelectEnabled(true)
      .build()
    val request = GetCredentialRequest.Builder()
      .addCredentialOption(googleIdOption)
      .build()

    return try {
      val cred = credentialManager.getCredential(context, request).credential
      if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
        val result = auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
        result.user
      } else null
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.d(TAG, "Silent auto sign-in skipped: ${e.message}")
      null
    }
  }

  suspend fun signInInteractive(
    activityContext: Context,
    useOneTapFallback: Boolean = false,
  ): Result<FirebaseUser> {
    val auth = safeAuth()
      ?: return Result.failure(IllegalStateException("Firebase chưa được cấu hình trong bản APK này (thiếu google-services.json)."))
    val clientId = resolveWebClientId(activityContext)
      ?: return Result.failure(IllegalStateException("Google Sign-In chưa được cấu hình (thiếu default_web_client_id)."))
    val activity = activityContext.findActivity()
      ?: return Result.failure(IllegalStateException("Cần Activity context để mở Google Sign-In."))

    val credentialManager = CredentialManager.create(activity)
    val option = if (useOneTapFallback) {
      GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(false)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(false)
        .build()
    } else {
      GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    }
    val request = GetCredentialRequest.Builder()
      .addCredentialOption(option)
      .build()

    return try {
      val cred = credentialManager.getCredential(activity, request).credential
      if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
        val authResult = auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
        val user = authResult.user
          ?: return Result.failure(IllegalStateException("Không lấy được thông tin tài khoản Google."))
        Result.success(user)
      } else {
        Result.failure(IllegalArgumentException("Loại thông tin xác thực không hợp lệ."))
      }
    } catch (e: GetCredentialCancellationException) {
      Log.w(TAG, "Google Sign-In cancelled or dismissed: ${e.message}", e)
      Result.failure(CancelledAuthException(e.message, signingSha1(activity)))
    } catch (e: NoCredentialException) {
      Log.w(TAG, "No Google credential available: ${e.message}", e)
      Result.failure(
        IllegalStateException(
          "Không tìm thấy tài khoản Google khả dụng trên máy (${e.message ?: "NoCredential"})."
        )
      )
    } catch (e: GetCredentialException) {
      Log.e(TAG, "CredentialManager error (${e.type}): ${e.message}", e)
      val sha1 = signingSha1(activity)
      Result.failure(
        IllegalStateException(
          "Lỗi Google Sign-In [${e.type.substringAfterLast('.')}]: ${e.message ?: "Không xác định"}" +
            (if (!sha1.isNullOrBlank()) "\nSHA-1 APK: $sha1" else "")
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Google Sign-In failed", e)
      Result.failure(e)
    }
  }

  suspend fun signInWithEmail(email: String, password: String): Result<FirebaseUser> {
    val auth = safeAuth()
      ?: return Result.failure(IllegalStateException("Firebase chưa được cấu hình trong bản APK này (thiếu google-services.json)."))
    val cleanEmail = email.trim()
    if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
      return Result.failure(IllegalArgumentException("Địa chỉ Email không hợp lệ."))
    }
    if (password.length < 6) {
      return Result.failure(IllegalArgumentException("Mật khẩu Firebase cần tối thiểu 6 ký tự."))
    }
    return try {
      val res = auth.signInWithEmailAndPassword(cleanEmail, password).await()
      val user = res.user ?: return Result.failure(IllegalStateException("Không lấy được tài khoản Firebase."))
      Result.success(user)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(IllegalStateException(e.localizedMessage ?: "Đăng nhập Email thất bại."))
    }
  }

  suspend fun registerWithEmail(email: String, password: String): Result<FirebaseUser> {
    val auth = safeAuth()
      ?: return Result.failure(IllegalStateException("Firebase chưa được cấu hình trong bản APK này (thiếu google-services.json)."))
    val cleanEmail = email.trim()
    if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
      return Result.failure(IllegalArgumentException("Địa chỉ Email không hợp lệ."))
    }
    if (password.length < 6) {
      return Result.failure(IllegalArgumentException("Mật khẩu Firebase cần tối thiểu 6 ký tự."))
    }
    return try {
      val res = auth.createUserWithEmailAndPassword(cleanEmail, password).await()
      val user = res.user ?: return Result.failure(IllegalStateException("Không tạo được tài khoản Firebase."))
      Result.success(user)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(IllegalStateException(e.localizedMessage ?: "Đăng ký Email thất bại."))
    }
  }

  fun signOut(context: Context, scope: CoroutineScope, onComplete: () -> Unit = {}) {
    val credentialManager = CredentialManager.create(context.applicationContext)
    scope.launch {
      withContext(NonCancellable) {
        try {
          credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (e: Exception) {
          Log.w(TAG, "Failed to clear credential state: ${e.message}")
        } finally {
          safeAuth()?.signOut()
          onComplete()
        }
      }
    }
  }
}

class CancelledAuthException(
  val detail: String? = null,
  val apkSha1: String? = null,
) : Exception(detail ?: "Sign-In cancelled")
