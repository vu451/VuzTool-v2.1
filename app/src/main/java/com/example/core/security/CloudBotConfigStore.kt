package com.example.core.security

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.security.CryptoVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.cloudBotConfigDataStore by preferencesDataStore(name = "vuz_cloud_bot_config")

enum class NotifyChannel(val labelVi: String, val labelEn: String) {
  CLOUD("Cloud Bot", "Cloud Bot"),
  TERMUX_LOCAL("Termux 8765", "Termux 8765"),
  BOTH("Cả hai", "Both"),
  OFF("Tắt", "Off");

  companion object {
    fun fromKey(raw: String?): NotifyChannel =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: TERMUX_LOCAL
  }
}

/**
 * Decrypted runtime configuration for Vz Cloud Bot (Cloudflare Worker, HTTPS-only).
 * Never persists a plain boolean Pro flag; [proUntilEpochSec] is encrypted via [CryptoVault]
 * and evaluated dynamically against current time via [isProActive].
 * Overrides [toString] so Bearer tokens never leak into logs or crash reports.
 */
data class CloudBotConfig(
  val baseUrl: String = "",
  val token: String = "",
  val deviceId: String = "",
  val deviceName: String = "",
  val scope: String = SCOPE_FULL,
  val model: String = "",
  val quotaUsed: Int = 0,
  val quotaLimit: Int = 40,
  val proUntilEpochSec: Long = 0L,
  val proShopEnabled: Boolean = false,
  val botUsername: String = "",
  val lastSyncedAtMs: Long = 0L,
  val notifyChannel: NotifyChannel = NotifyChannel.TERMUX_LOCAL,
) {
  val isPaired: Boolean
    get() = baseUrl.isNotBlank() && token.isNotBlank()

  val isProScopeOnly: Boolean
    get() = scope.equals(SCOPE_PRO, ignoreCase = true)

  fun isProActive(
    nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    graceSec: Long = DEFAULT_CLOCK_GRACE_SEC,
  ): Boolean = isPaired && proUntilEpochSec > 0L && (nowEpochSec - graceSec) < proUntilEpochSec

  override fun toString(): String =
    "CloudBotConfig(hasUrl=${baseUrl.isNotBlank()}, paired=$isPaired, deviceId=$deviceId, " +
      "scope=$scope, proUntil=$proUntilEpochSec, shop=$proShopEnabled, " +
      "model=$model, quota=$quotaUsed/$quotaLimit, channel=$notifyChannel)"

  companion object {
    const val SCOPE_FULL = "full"
    const val SCOPE_PRO = "pro"
    const val DEFAULT_CLOCK_GRACE_SEC = 60L

    fun normalizeHttpsUrl(raw: String): String {
      val trimmed = raw.trim().trimEnd('/')
      return if (trimmed.startsWith("https://", ignoreCase = true)) trimmed else ""
    }

    fun sanitizeBotUsername(raw: String): String =
      raw.trim().removePrefix("@").filter { it.isLetterOrDigit() || it == '_' }.take(32)

    fun sanitizePairingCode(raw: String): String =
      raw.filter { it.isDigit() }.take(8)

    fun formatPairingCode(raw: String): String {
      val digits = sanitizePairingCode(raw)
      return if (digits.length > 4) "${digits.substring(0, 4)}-${digits.substring(4)}" else digits
    }

    fun isProUntilActive(
      untilEpochSec: Long,
      nowEpochSec: Long = System.currentTimeMillis() / 1000L,
      graceSec: Long = DEFAULT_CLOCK_GRACE_SEC,
    ): Boolean = untilEpochSec > 0L && (nowEpochSec - graceSec) < untilEpochSec
  }
}

/**
 * Safe UI summary containing masked token metadata only (zero raw secrets).
 */
data class CloudBotSummary(
  val baseUrl: String = "",
  val isPaired: Boolean = false,
  val tokenMask: String = "",
  val deviceId: String = "",
  val deviceName: String = "",
  val scope: String = CloudBotConfig.SCOPE_FULL,
  val model: String = "",
  val quotaUsed: Int = 0,
  val quotaLimit: Int = 40,
  val proActive: Boolean = false,
  val proUntilEpochSec: Long = 0L,
  val proShopEnabled: Boolean = false,
  val botUsername: String = "",
  val lastSyncedAtMs: Long = 0L,
  val notifyChannel: NotifyChannel = NotifyChannel.TERMUX_LOCAL,
) {
  val isProScopeOnly: Boolean
    get() = scope.equals(CloudBotConfig.SCOPE_PRO, ignoreCase = true)
}

/**
 * Encrypted config store backed by [CryptoVault] (AndroidKeyStore AES-256-GCM) inside
 * app-private DataStore (`datastore/` is excluded from backup_rules.xml and
 * data_extraction_rules.xml, and `allowBackup="false"` is enabled).
 */
class CloudBotConfigStore(private val context: Context) {
  private val keyBaseUrl = stringPreferencesKey("cloud_bot_base_url")
  private val keyTokenEnc = stringPreferencesKey("cloud_bot_token_enc")
  private val keyTokenMask = stringPreferencesKey("cloud_bot_token_mask")
  private val keyDeviceId = stringPreferencesKey("cloud_bot_device_id")
  private val keyDeviceName = stringPreferencesKey("cloud_bot_device_name")
  private val keyScope = stringPreferencesKey("cloud_bot_scope")
  private val keyModel = stringPreferencesKey("cloud_bot_model")
  private val keyQuotaUsed = intPreferencesKey("cloud_bot_quota_used")
  private val keyQuotaLimit = intPreferencesKey("cloud_bot_quota_limit")
  private val keyProUntilEnc = stringPreferencesKey("cloud_bot_pro_until_enc")
  private val keyProShopEnabled = booleanPreferencesKey("cloud_bot_pro_shop_enabled")
  private val keyBotUsername = stringPreferencesKey("cloud_bot_username")
  private val keyLastSyncedAtMs = longPreferencesKey("cloud_bot_last_synced_ms")
  private val keyNotifyChannel = stringPreferencesKey("cloud_bot_notify_channel")

  private fun decryptUntil(enc: String?): Long {
    if (enc.isNullOrBlank()) return 0L
    return runCatching { CryptoVault.decryptSecret(enc).trim().toLongOrNull() ?: 0L }.getOrDefault(0L)
  }

  val summaryFlow: Flow<CloudBotSummary> = context.cloudBotConfigDataStore.data.map { prefs ->
    val url = prefs[keyBaseUrl].orEmpty()
    val hasToken = !prefs[keyTokenEnc].isNullOrBlank()
    val paired = url.isNotBlank() && hasToken
    val until = decryptUntil(prefs[keyProUntilEnc])
    val proActive = paired && CloudBotConfig.isProUntilActive(until)
    CloudBotSummary(
      baseUrl = url,
      isPaired = paired,
      tokenMask = prefs[keyTokenMask].orEmpty(),
      deviceId = prefs[keyDeviceId].orEmpty(),
      deviceName = prefs[keyDeviceName].orEmpty(),
      scope = prefs[keyScope].orEmpty().ifBlank { CloudBotConfig.SCOPE_FULL },
      model = prefs[keyModel].orEmpty(),
      quotaUsed = prefs[keyQuotaUsed] ?: 0,
      quotaLimit = prefs[keyQuotaLimit] ?: 40,
      proActive = proActive,
      proUntilEpochSec = if (paired) until else 0L,
      proShopEnabled = prefs[keyProShopEnabled] ?: false,
      botUsername = prefs[keyBotUsername].orEmpty(),
      lastSyncedAtMs = prefs[keyLastSyncedAtMs] ?: 0L,
      notifyChannel = NotifyChannel.fromKey(prefs[keyNotifyChannel]),
    )
  }

  suspend fun getSummary(): CloudBotSummary = summaryFlow.first()

  suspend fun getConfig(): CloudBotConfig {
    val prefs = context.cloudBotConfigDataStore.data.first()
    val encToken = prefs[keyTokenEnc].orEmpty()
    val token = if (encToken.isNotBlank()) CryptoVault.decryptSecret(encToken) else ""
    val until = decryptUntil(prefs[keyProUntilEnc])
    return CloudBotConfig(
      baseUrl = prefs[keyBaseUrl].orEmpty(),
      token = token,
      deviceId = prefs[keyDeviceId].orEmpty(),
      deviceName = prefs[keyDeviceName].orEmpty(),
      scope = prefs[keyScope].orEmpty().ifBlank { CloudBotConfig.SCOPE_FULL },
      model = prefs[keyModel].orEmpty(),
      quotaUsed = prefs[keyQuotaUsed] ?: 0,
      quotaLimit = prefs[keyQuotaLimit] ?: 40,
      proUntilEpochSec = if (token.isNotBlank()) until else 0L,
      proShopEnabled = prefs[keyProShopEnabled] ?: false,
      botUsername = prefs[keyBotUsername].orEmpty(),
      lastSyncedAtMs = prefs[keyLastSyncedAtMs] ?: 0L,
      notifyChannel = NotifyChannel.fromKey(prefs[keyNotifyChannel]),
    )
  }

  suspend fun saveBaseUrl(rawUrl: String) {
    val clean = rawUrl.trim().trimEnd('/')
    context.cloudBotConfigDataStore.edit { prefs ->
      prefs[keyBaseUrl] = clean
    }
  }

  suspend fun saveBotUsername(rawUsername: String) {
    val clean = CloudBotConfig.sanitizeBotUsername(rawUsername)
    context.cloudBotConfigDataStore.edit { prefs ->
      prefs[keyBotUsername] = clean
    }
  }

  suspend fun savePairedDevice(
    baseUrl: String,
    token: String,
    deviceId: String,
    deviceName: String,
    scope: String = CloudBotConfig.SCOPE_FULL,
  ) {
    val cleanUrl = baseUrl.trim().trimEnd('/')
    val cleanToken = token.trim()
    if (cleanUrl.isEmpty() || cleanToken.isEmpty()) return
    val normalizedScope = if (scope.equals(CloudBotConfig.SCOPE_PRO, ignoreCase = true)) {
      CloudBotConfig.SCOPE_PRO
    } else {
      CloudBotConfig.SCOPE_FULL
    }
    context.cloudBotConfigDataStore.edit { prefs ->
      prefs[keyBaseUrl] = cleanUrl
      prefs[keyTokenEnc] = CryptoVault.encryptSecret(cleanToken)
      prefs[keyTokenMask] = CryptoVault.maskApiKey(cleanToken)
      prefs[keyDeviceId] = deviceId.trim()
      prefs[keyDeviceName] = deviceName.trim()
      prefs[keyScope] = normalizedScope
    }
  }

  suspend fun updateMeSnapshot(
    deviceId: String,
    deviceName: String,
    scope: String = CloudBotConfig.SCOPE_FULL,
    model: String,
    quotaUsed: Int,
    quotaLimit: Int,
    proUntilEpochSec: Long = 0L,
    proShopEnabled: Boolean = false,
    syncedAtMs: Long = System.currentTimeMillis(),
  ) {
    val normalizedScope = if (scope.equals(CloudBotConfig.SCOPE_PRO, ignoreCase = true)) {
      CloudBotConfig.SCOPE_PRO
    } else {
      CloudBotConfig.SCOPE_FULL
    }
    context.cloudBotConfigDataStore.edit { prefs ->
      if (deviceId.isNotBlank()) prefs[keyDeviceId] = deviceId.trim()
      if (deviceName.isNotBlank()) prefs[keyDeviceName] = deviceName.trim()
      prefs[keyScope] = normalizedScope
      prefs[keyModel] = model.trim()
      prefs[keyQuotaUsed] = quotaUsed.coerceAtLeast(0)
      prefs[keyQuotaLimit] = quotaLimit.coerceAtLeast(1)
      // Store encrypted epoch seconds as source of truth (never plain boolean flag).
      val safeUntil = proUntilEpochSec.coerceAtLeast(0L)
      prefs[keyProUntilEnc] = CryptoVault.encryptSecret(safeUntil.toString())
      prefs[keyProShopEnabled] = proShopEnabled
      prefs[keyLastSyncedAtMs] = syncedAtMs
    }
  }

  suspend fun setNotifyChannel(channel: NotifyChannel) {
    context.cloudBotConfigDataStore.edit { prefs ->
      prefs[keyNotifyChannel] = channel.name
    }
  }

  /**
   * Clears device token, scope, and Pro expiry while preserving user's Base URL, bot username & channel preference.
   */
  suspend fun clearPairing() {
    context.cloudBotConfigDataStore.edit { prefs ->
      prefs.remove(keyTokenEnc)
      prefs.remove(keyTokenMask)
      prefs.remove(keyDeviceId)
      prefs.remove(keyDeviceName)
      prefs.remove(keyScope)
      prefs.remove(keyModel)
      prefs.remove(keyQuotaUsed)
      prefs.remove(keyQuotaLimit)
      prefs.remove(keyProUntilEnc)
      prefs.remove(keyProShopEnabled)
      prefs.remove(keyLastSyncedAtMs)
    }
  }

  suspend fun clearAll() {
    context.cloudBotConfigDataStore.edit { it.clear() }
  }
}
