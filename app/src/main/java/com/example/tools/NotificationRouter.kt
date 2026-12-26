package com.example.tools

import android.content.Context
import com.example.core.security.CloudBotConfigStore
import com.example.core.security.NotifyChannel
import com.example.data.remote.CloudBotClient
import com.example.data.remote.CloudErrorKind
import com.example.data.remote.CloudResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Central notification router choosing between Vz Cloud Bot (`/api/notify`),
 * Termux Local Server (`127.0.0.1:8765/notify`), both, or off.
 *
 * - Runs fire-and-forget on [Dispatchers.IO].
 * - Swallows all exceptions so callers (diagnostics / OTA workers) never fail.
 * - Deduplicates identical messages for >= 30 seconds per channel.
 * - Clears paired Cloud token automatically if the server returns 401 (revoked).
 */
object NotificationRouter {
  const val DEFAULT_THROTTLE_MS = 30_000L

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val cloudLastSent = ConcurrentHashMap<String, Long>()
  private val cloudClient = CloudBotClient()

  fun shouldSendCloud(
    message: String,
    nowMs: Long = System.currentTimeMillis(),
    throttleMs: Long = DEFAULT_THROTTLE_MS,
  ): Boolean {
    val key = message.trim().take(240)
    if (key.isEmpty()) return false
    val prev = cloudLastSent[key]
    if (prev != null && (nowMs - prev) < throttleMs) return false
    cloudLastSent[key] = nowMs
    if (cloudLastSent.size > 128) {
      val cutoff = nowMs - throttleMs
      cloudLastSent.entries.removeIf { it.value < cutoff }
    }
    return true
  }

  fun clearThrottleCacheForTest() {
    cloudLastSent.clear()
    TelegramNotifier.clearThrottleCacheForTest()
  }

  fun resolveTargets(channel: NotifyChannel): Pair<Boolean, Boolean> = when (channel) {
    NotifyChannel.CLOUD -> true to false
    NotifyChannel.TERMUX_LOCAL -> false to true
    NotifyChannel.BOTH -> true to true
    NotifyChannel.OFF -> false to false
  }

  fun notify(context: Context, text: String) {
    val clean = text.trim()
    if (clean.isEmpty()) return
    val appCtx = context.applicationContext ?: context
    scope.launch {
      runCatching {
        val store = CloudBotConfigStore(appCtx)
        val cloudCfg = store.getConfig()
        val (sendCloud, sendTermux) = resolveTargets(cloudCfg.notifyChannel)

        if (sendTermux) {
          TelegramNotifier.notify(appCtx, clean)
        }
        if (sendCloud && cloudCfg.isPaired && !cloudCfg.isProScopeOnly && shouldSendCloud(clean)) {
          val res = cloudClient.notify(cloudCfg.baseUrl, cloudCfg.token, clean)
          if (res is CloudResult.Error && res.kind == CloudErrorKind.UNAUTHORIZED) {
            store.clearPairing()
          }
        }
      }
    }
  }
}
