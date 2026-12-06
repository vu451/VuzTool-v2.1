package com.example.security

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object ClipboardSafetyHelper {
  const val DEFAULT_AUTO_CLEAR_MS = 30_000L

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  @Volatile private var clearJob: Job? = null

  fun copySensitive(
    context: Context,
    label: String,
    secret: String,
    clearAfterMs: Long = DEFAULT_AUTO_CLEAR_MS,
    onAutoCleared: (() -> Unit)? = null,
  ) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, secret)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      val extras = PersistableBundle().apply {
        val sensitiveKey = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          ClipDescription.EXTRA_IS_SENSITIVE
        } else {
          "android.content.extra.IS_SENSITIVE"
        }
        putBoolean(sensitiveKey, true)
      }
      clip.description.extras = extras
    }
    cm.setPrimaryClip(clip)

    clearJob?.cancel()
    if (clearAfterMs > 0L) {
      clearJob = scope.launch {
        delay(clearAfterMs)
        val currentText = runCatching {
          cm.primaryClip?.getItemAt(0)?.text?.toString()
        }.getOrNull()
        if (currentText == secret) {
          clearNow(context)
          onAutoCleared?.invoke()
        }
      }
    }
  }

  fun clearNow(context: Context) {
    clearJob?.cancel()
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      runCatching { cm.clearPrimaryClip() }.onFailure {
        cm.setPrimaryClip(ClipData.newPlainText("", ""))
      }
    } else {
      cm.setPrimaryClip(ClipData.newPlainText("", ""))
    }
  }
}
