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
import java.time.Instant
import java.time.ZoneOffset

data class AccessKeyAbuseSnapshot(
  val dayKey: String = "",
  val failedAttempts: Int = 0,
  val cooldownUntilMs: Long = 0L,
)

/**
 * Pure Kotlin anti-abuse rate limiter for Link4m 24h key verification:
 * - 30s cooldown after 3 consecutive failed attempts
 * - Max 10 verification failures per UTC day before temporary lockout
 */
object AccessKeyAbuseGuard {
  const val COOLDOWN_THRESHOLD = 3
  const val COOLDOWN_MS = 30_000L
  const val MAX_DAILY_FAILURES = 10

  fun utcDayKey(nowMs: Long = System.currentTimeMillis()): String =
    Instant.ofEpochMilli(nowMs).atOffset(ZoneOffset.UTC).toLocalDate().toString()

  fun checkAllowed(snap: AccessKeyAbuseSnapshot, nowMs: Long): Pair<Boolean, String> {
    val today = utcDayKey(nowMs)
    if (snap.dayKey != today) return true to ""
    if (snap.failedAttempts >= MAX_DAILY_FAILURES) {
      return false to "Đã vượt giới hạn $MAX_DAILY_FAILURES lần thử sai hôm nay. Vui lòng thử lại sau 00:00 UTC."
    }
    if (nowMs < snap.cooldownUntilMs) {
      val secs = ((snap.cooldownUntilMs - nowMs) / 1000L).coerceAtLeast(1L)
      return false to "Vui lòng đợi ${secs}s trước khi thử nhập key lại."
    }
    return true to ""
  }

  fun onFailure(snap: AccessKeyAbuseSnapshot, nowMs: Long): AccessKeyAbuseSnapshot {
    val today = utcDayKey(nowMs)
    val baseCount = if (snap.dayKey == today) snap.failedAttempts else 0
    val nextCount = baseCount + 1
    val nextCooldown = if (nextCount >= COOLDOWN_THRESHOLD) nowMs + COOLDOWN_MS else 0L
    return AccessKeyAbuseSnapshot(
      dayKey = today,
      failedAttempts = nextCount,
      cooldownUntilMs = nextCooldown,
    )
  }

  fun onSuccess(nowMs: Long): AccessKeyAbuseSnapshot =
    AccessKeyAbuseSnapshot(dayKey = utcDayKey(nowMs), failedAttempts = 0, cooldownUntilMs = 0L)
}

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
 * Automatically re-locks after 24 hours or upon clock rollback, with anti-spam cooldowns.
 */
object AccessKeyManager {
  private val defaultClient = AccessKeyClient()
  private val _state = MutableStateFlow(AccessKeyUiState())
  val state: StateFlow<AccessKeyUiState> = _state.asStateFlow()

  @Volatile
  private var abuseState = AccessKeyAbuseSnapshot()

  fun resetAbuseGuardForTest() {
    abuseState = AccessKeyAbuseSnapshot()
  }

  fun evaluateSnapshot(
    snapshot: AccessKeySnapshot,
    nowMs: Long = System.currentTimeMillis(),
  ): AccessKeyUiState {
    val clockTampered = snapshot.maxSeenClockMs > 0L &&
      nowMs + AccessKeyStore.CLOCK_SKEW_TOLERANCE_MS < snapshot.maxSeenClockMs
    val std = snapshot.standardGrant
    val pro = snapshot.proGrant
    val stdActive = std != null && std.isActive(nowMs, snapshot.maxSeenClockMs)
    val proActive = pro != null && pro.isActive(nowMs, snapshot.maxSeenClockMs)
    return AccessKeyUiState(
      loaded = true,
      config = snapshot.config,
      standardActive = stdActive,
      proActive = proActive,
      standardRemainingMs = if (std != null) std.remainingMs(nowMs, snapshot.maxSeenClockMs) else 0L,
      proRemainingMs = if (pro != null) pro.remainingMs(nowMs, snapshot.maxSeenClockMs) else 0L,
      standardHint = if (stdActive) std.keyHint else "",
      proHint = if (proActive) pro.keyHint else "",
      standardCycleId = if (stdActive) std.cycleId else "",
      proCycleId = if (proActive) pro.cycleId else "",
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
    val (allowed, reason) = AccessKeyAbuseGuard.checkAllowed(abuseState, nowMs)
    if (!allowed) {
      return AccessKeyVerifyResponse(ok = false, tier = tier, errorMessage = reason)
    }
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
      abuseState = AccessKeyAbuseGuard.onSuccess(nowMs)
      val grant = AccessKeyGrant(
        tier = resp.tier,
        cycleId = resp.cycleId,
        activatedAtMs = nowMs,
        expiresAtMs = resp.expiresAtMs,
        keyHint = AccessKeyStore.redactKey(rawKey),
      )
      store.saveGrant(grant, nowMs)
      refresh(appCtx, nowMs)
    } else {
      abuseState = AccessKeyAbuseGuard.onFailure(abuseState, nowMs)
    }
    return resp
  }

  suspend fun revoke(context: Context, tier: AccessKeyTier): AccessKeyUiState {
    val appCtx = context.applicationContext ?: context
    AccessKeyStore(appCtx).clearGrant(tier)
    return refresh(appCtx)
  }
}
