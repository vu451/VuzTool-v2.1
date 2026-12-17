package com.example.tools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Internal, non-exported BroadcastReceiver that receives execution results from
 * Termux RunCommandService via PendingIntent and verifies the per-request nonce.
 */
internal data class ParsedTermuxCallbackResult(
  val stdout: String,
  val stderr: String,
  val exitCode: Int,
  val errCode: Int,
  val errMsg: String,
)

class TermuxCommandResultReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context?, intent: Intent?) {
    if (intent == null) return
    val nonce = intent.getStringExtra(EXTRA_BRIDGE_NONCE).orEmpty()
    if (!PrivilegeAndTermuxBridge.consumePendingNonce(nonce)) {
      return
    }
    val parsed = extractResult(intent)
    PrivilegeAndTermuxBridge.onTermuxPendingIntentResult(
      stdout = parsed.stdout,
      stderr = parsed.stderr,
      exitCode = parsed.exitCode,
      errCode = parsed.errCode,
      errMsg = parsed.errMsg,
    )
  }

  companion object {
    const val EXTRA_BRIDGE_NONCE = "com.aistudio.vuztool.kxmpzq.BRIDGE_NONCE"

    internal fun extractResult(intent: Intent): ParsedTermuxCallbackResult {
      val resultBundle = intent.getBundleExtra("result")
      val stdout = resultBundle?.getString("stdout")
        ?: intent.getStringExtra("stdout")
        ?: ""
      val stderr = resultBundle?.getString("stderr")
        ?: intent.getStringExtra("stderr")
        ?: ""
      val exitCode = when {
        resultBundle != null && resultBundle.containsKey("exitCode") -> resultBundle.getInt("exitCode", -1)
        intent.hasExtra("exitCode") -> intent.getIntExtra("exitCode", -1)
        else -> -1
      }
      val errCode = when {
        resultBundle != null && resultBundle.containsKey("err") -> resultBundle.getInt("err", 0)
        intent.hasExtra("err") -> intent.getIntExtra("err", 0)
        else -> 0
      }
      val errMsg = resultBundle?.getString("errmsg")
        ?: intent.getStringExtra("errmsg")
        ?: ""
      return ParsedTermuxCallbackResult(
        stdout = stdout,
        stderr = stderr,
        exitCode = exitCode,
        errCode = errCode,
        errMsg = errMsg,
      )
    }
  }
}
