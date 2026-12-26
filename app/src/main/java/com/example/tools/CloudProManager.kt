package com.example.tools

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.core.security.CloudBotConfig
import com.example.core.security.CloudBotConfigStore
import com.example.data.remote.CloudBotClient
import com.example.data.remote.CloudErrorKind
import com.example.data.remote.CloudResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

data class CloudProState(
  val paired: Boolean = false,
  val scope: String = CloudBotConfig.SCOPE_FULL,
  val active: Boolean = false,
  val untilEpochSec: Long = 0L,
  val shopEnabled: Boolean = false,
  val botUsername: String = "",
  val deviceName: String = "",
  val deviceId: String = "",
  val lastSyncedAtMs: Long = 0L,
  val fromOfflineCache: Boolean = false,
)

/**
 * Single source of truth for Cloud Bot Pro unlock state across the app.
 *
 * Security invariants:
 * - Never persists an editable boolean Pro flag; evaluates `active` dynamically from
 *   [CryptoVault]-encrypted `until` epoch seconds returned by the server (`/api/me`).
 * - While offline, honors cached `until` until it expires (then locks automatically).
 * - On HTTP 401, clears pairing token and revokes Cloud Pro immediately.
 */
object CloudProManager {
  private const val UNIQUE_WORK_NAME = "vz_cloud_pro_refresh_6h"
  private val client = CloudBotClient()

  private val _state = MutableStateFlow(CloudProState())
  val state: StateFlow<CloudProState> = _state.asStateFlow()

  fun computeStateFromSummary(
    paired: Boolean,
    scope: String,
    untilEpochSec: Long,
    shopEnabled: Boolean,
    botUsername: String,
    deviceName: String,
    deviceId: String,
    lastSyncedAtMs: Long,
    fromOfflineCache: Boolean,
    nowEpochSec: Long = System.currentTimeMillis() / 1000L,
  ): CloudProState {
    val active = paired && CloudBotConfig.isProUntilActive(untilEpochSec, nowEpochSec)
    return CloudProState(
      paired = paired,
      scope = scope,
      active = active,
      untilEpochSec = if (paired) untilEpochSec else 0L,
      shopEnabled = shopEnabled,
      botUsername = botUsername,
      deviceName = deviceName,
      deviceId = deviceId,
      lastSyncedAtMs = lastSyncedAtMs,
      fromOfflineCache = fromOfflineCache,
    )
  }

  suspend fun refreshFromStorage(context: Context): CloudProState {
    val sum = CloudBotConfigStore(context.applicationContext ?: context).getSummary()
    val next = computeStateFromSummary(
      paired = sum.isPaired,
      scope = sum.scope,
      untilEpochSec = sum.proUntilEpochSec,
      shopEnabled = sum.proShopEnabled,
      botUsername = sum.botUsername,
      deviceName = sum.deviceName,
      deviceId = sum.deviceId,
      lastSyncedAtMs = sum.lastSyncedAtMs,
      fromOfflineCache = true,
    )
    _state.value = next
    return next
  }

  suspend fun refreshFromServer(
    context: Context,
    overrideClient: CloudBotClient = client,
    maxAttempts: Int = 1,
  ): CloudResult<CloudProState> {
    val appCtx = context.applicationContext ?: context
    val store = CloudBotConfigStore(appCtx)
    val cfg = store.getConfig()
    if (!cfg.isPaired) {
      val unpaired = CloudProState(botUsername = cfg.botUsername)
      _state.value = unpaired
      return CloudResult.Success(unpaired)
    }
    val res = if (maxAttempts > 1) {
      overrideClient.fetchMeWithRetry(cfg.baseUrl, cfg.token, maxAttempts = maxAttempts, delayMs = 2000L)
    } else {
      overrideClient.me(cfg.baseUrl, cfg.token)
    }
    return when (res) {
      is CloudResult.Success -> {
        val me = res.data
        // Treat server `until` as source of truth; if server omits `until` while `active==false`, store 0.
        val resolvedUntil = if (me.pro.untilEpochSec > 0L) me.pro.untilEpochSec else 0L
        val nowMs = System.currentTimeMillis()
        store.updateMeSnapshot(
          deviceId = me.deviceId,
          deviceName = me.deviceName,
          scope = me.deviceScope,
          model = me.model,
          quotaUsed = me.quotaUsed,
          quotaLimit = me.quotaLimit,
          proUntilEpochSec = resolvedUntil,
          proShopEnabled = me.pro.shopEnabled,
          syncedAtMs = nowMs,
        )
        val next = computeStateFromSummary(
          paired = true,
          scope = me.deviceScope,
          untilEpochSec = resolvedUntil,
          shopEnabled = me.pro.shopEnabled,
          botUsername = cfg.botUsername,
          deviceName = me.deviceName,
          deviceId = me.deviceId,
          lastSyncedAtMs = nowMs,
          fromOfflineCache = false,
          nowEpochSec = nowMs / 1000L,
        )
        _state.value = next
        CloudResult.Success(next)
      }
      is CloudResult.Error -> {
        if (res.kind == CloudErrorKind.UNAUTHORIZED) {
          store.clearPairing()
          val revoked = CloudProState(botUsername = cfg.botUsername)
          _state.value = revoked
        } else {
          // Offline / timeout / 5xx: preserve encrypted cached `until` (auto-locks if expired).
          refreshFromStorage(appCtx)
        }
        res
      }
    }
  }

  fun schedulePeriodicRefresh(context: Context) {
    runCatching {
      val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()
      val request = PeriodicWorkRequestBuilder<CloudProRefreshWorker>(6, TimeUnit.HOURS)
        .setConstraints(constraints)
        .build()
      WorkManager.getInstance(context.applicationContext ?: context)
        .enqueueUniquePeriodicWork(
          UNIQUE_WORK_NAME,
          ExistingPeriodicWorkPolicy.KEEP,
          request,
        )
    }
  }
}

class CloudProRefreshWorker(
  appContext: Context,
  workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {
  override suspend fun doWork(): Result {
    return when (CloudProManager.refreshFromServer(applicationContext)) {
      is CloudResult.Success -> Result.success()
      is CloudResult.Error -> Result.retry()
    }
  }
}
