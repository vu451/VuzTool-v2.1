package com.example.tools

import android.content.Context
import com.example.core.security.LocalBotConfigStore
import com.example.data.remote.LocalBotClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Fire-and-forget Telegram alert helper routed through the loopback VzBot Local Server (`127.0.0.1`).
 *
 * - Never blocks caller threads (runs on dedicated SupervisorJob + Dispatchers.IO scope).
 * - Swallows all exceptions so notifications can never break diagnostics or OTA workers.
 * - Deduplicates identical messages for >= 30 seconds to prevent alert spam.
 * - Only dispatches when the user explicitly enables Telegram alerts in the Bot tab.
 */
object TelegramNotifier {
  const val DEFAULT_THROTTLE_MS = 30_000L

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val lastSentMap = ConcurrentHashMap<String, Long>()
  private val client = LocalBotClient()

  fun shouldSend(
    message: String,
    nowMs: Long = System.currentTimeMillis(),
    throttleMs: Long = DEFAULT_THROTTLE_MS,
  ): Boolean {
    val key = message.trim().take(240)
    if (key.isEmpty()) return false
    val prev = lastSentMap[key]
    if (prev != null && (nowMs - prev) < throttleMs) {
      return false
    }
    lastSentMap[key] = nowMs
    if (lastSentMap.size > 128) {
      val cutoff = nowMs - throttleMs
      lastSentMap.entries.removeIf { it.value < cutoff }
    }
    return true
  }

  fun clearThrottleCacheForTest() {
    lastSentMap.clear()
  }

  fun notify(context: Context, text: String) {
    val clean = text.trim()
    if (clean.isEmpty()) return
    val appCtx = context.applicationContext ?: context
    scope.launch {
      runCatching {
        val cfg = LocalBotConfigStore(appCtx).getConfig()
        if (!cfg.telegramAlertsEnabled || cfg.localApiSecret.isBlank()) return@runCatching
        if (!shouldSend(clean)) return@runCatching
        client.notify(
          port = cfg.localPort,
          secret = cfg.localApiSecret,
          text = clean,
        )
      }
    }
  }
}
