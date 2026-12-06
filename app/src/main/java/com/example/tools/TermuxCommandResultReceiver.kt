package com.example.tools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Internal, non-exported BroadcastReceiver that receives execution results from
 * Termux RunCommandService via PendingIntent and verifies the per-request nonce.
 */
class TermuxCommandResultReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context?, intent: Intent?) {
    if (intent == null) return
    val nonce = intent.getStringExtra(EXTRA_BRIDGE_NONCE).orEmpty()
    if (!PrivilegeAndTermuxBridge.consumePendingNonce(nonce)) {
      return
    }
    val resultBundle = intent.getBundleExtra("result")
    val stdout = resultBundle?.getString("stdout").orEmpty()
    val stderr = resultBundle?.getString("stderr").orEmpty()
    val exitCode = resultBundle?.getInt("exitCode", -1) ?: -1
    val errCode = resultBundle?.getInt("err", 0) ?: 0
    val errMsg = resultBundle?.getString("errmsg").orEmpty()

    PrivilegeAndTermuxBridge.onTermuxPendingIntentResult(
      stdout = stdout,
      stderr = stderr,
      exitCode = exitCode,
      errCode = errCode,
      errMsg = errMsg,
    )
  }

  companion object {
    const val EXTRA_BRIDGE_NONCE = "com.aistudio.vuztool.kxmpzq.BRIDGE_NONCE"
  }
}
