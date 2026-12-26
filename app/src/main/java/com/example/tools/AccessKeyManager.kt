package com.example.tools

import android.content.Context
import com.example.core.security.AccessKeyConfig
import com.example.core.security.AccessKeyGrant
import com.example.core.security.AccessKeySnapshot
import com.example.core.security.AccessKeyStore
import com.example.core.security.AccessKeyTier
import com.example.data.remote.AccessKeyClient
import com.example.data.remote.AccessKeyVerifyResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AccessKeyUiState(
  val loaded: Boolean = false,
  val config: AccessKeyConfig = AccessKeyConfig(),
  val standardActive: Boolean = false,
  val proActive: Boolean = false,
  val standardRemainingMs: Long = 0L,
  val proRemainingMs: Long = 0L,
  val standardHint: String = "",
  val proHint: String = "",
  val standardCycleId: String = "",
  val proCycleId: String = "",
  val clockTampered: Boolean = false,
) {
  /**
   * True only when the owner enabled the 24h Link4m gate AND configured the HTTPS server
   * + Standard Link4m URL, and the user does not currently hold a valid 24h Standard key.
   */
  val gateRequiredAndLocked: Boolean
    get() = loaded && config.isGateFullyConfigured && !standardActive
}

/**
 * Single source of truth for Link4m 24h Standard (app access) & Pro (advanced tools) keys.
 * Automatically re-locks after 24 hours or upon clock rollback.
 */
object AccessKeyManager {
  private val defaultClient = AccessKeyClient()
  private val _state = MutableStateFlow(AccessKeyUiState())
  val state: StateFlow<AccessKeyUiState> = _state.asStateFlow()

  fun evaluateSnapshot(
    snapshot: AccessKeySnapshot,
    nowMs: Long = System.currentTimeMillis(),
  ): AccessKeyUiState {
    val clockTampered = snapshot.maxSeenClockMs > 0L &&
      nowMs + AccessKeyStore.CLOCK_SKEW_TOLERANCE_MS < snapshot.maxSeenClockMs
    val std = snapshot.standardGrant
    val pro = snapshot.proGrant
    val stdActive = std?.isActive(nowMs, snapshot.maxSeenClockMs) == true
    val proActive = pro?.isActive(nowMs, snapshot.maxSeenClockMs) == true
    return AccessKeyUiState(
      loaded = true,
      config = snapshot.config,
      standardActive = stdActive,
      proActive = proActive,
      standardRemainingMs = std?.remainingMs(nowMs, snapshot.maxSeenClockMs) ?: 0L,
      proRemainingMs = pro?.remainingMs(nowMs, snapshot.maxSeenClockMs) ?: 0L,
      standardHint = if (stdActive) std?.keyHint.orEmpty() else "",
      proHint = if (proActive) pro?.keyHint.orEmpty() else "",
      standardCycleId = if (stdActive) std?.cycleId.orEmpty() else "",
      proCycleId = if (proActive) pro?.cycleId.orEmpty() else "",
      clockTampered = clockTampered,
    )
  }

  fun formatRemaining(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalMinutes = ms / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return "%02d:%02d".format(hours, minutes)
  }

  suspend fun refresh(context: Context, nowMs: Long = System.currentTimeMillis()): AccessKeyUiState {
    val store = AccessKeyStore(context.applicationContext ?: context)
    val snap = store.loadSnapshot()
    // Only advance monotonic clock when not rolled back
    if (nowMs >= snap.maxSeenClockMs) {
      store.recordClock(nowMs)
    }
    val next = evaluateSnapshot(snap, nowMs)
    _state.value = next
    return next
  }

  suspend fun saveConfig(
    context: Context,
    config: AccessKeyConfig,
  ): Result<AccessKeyUiState> {
    val store = AccessKeyStore(context.applicationContext ?: context)
    return store.saveConfig(config).map {
      refresh(context)
    }
  }

  suspend fun activateKey(
    context: Context,
    rawKey: String,
    tier: AccessKeyTier,
    deviceId: String = "",
    client: AccessKeyClient = defaultClient,
    nowMs: Long = System.currentTimeMillis(),
  ): AccessKeyVerifyResponse {
    val appCtx = context.applicationContext ?: context
    val store = AccessKeyStore(appCtx)
    val snap = store.loadSnapshot()
    if (!snap.config.isServerConfigured && client === defaultClient) {
      return AccessKeyVerifyResponse(
        ok = false,
        tier = tier,
        errorMessage = "Chưa cấu hình URL máy chủ xác minh key (https://).",
      )
    }
    val resp = client.verifyKey(
      serverBaseUrl = snap.config.verifyServerUrl,
      rawKey = rawKey,
      tier = tier,
      deviceId = deviceId,
    )
    if (resp.ok) {
      // A Pro 24h key unlocks Pro tools; also save Standard grant if server returned standard.
      val grant = AccessKeyGrant(
        tier = resp.tier,
        cycleId = resp.cycleId,
        activatedAtMs = nowMs,
        expiresAtMs = resp.expiresAtMs,
        keyHint = AccessKeyStore.redactKey(rawKey),
      )
      store.saveGrant(grant, nowMs)
      refresh(appCtx, nowMs)
    }
    return resp
  }

  suspend fun revoke(context: Context, tier: AccessKeyTier): AccessKeyUiState {
    val appCtx = context.applicationContext ?: context
    AccessKeyStore(appCtx).clearGrant(tier)
    return refresh(appCtx)
  }
}
