package com.example.core.security

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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
 * Overrides [toString] so Bearer tokens never leak into logs or crash reports.
 */
data class CloudBotConfig(
  val baseUrl: String = "",
  val token: String = "",
  val deviceId: String = "",
  val deviceName: String = "",
  val model: String = "",
  val quotaUsed: Int = 0,
  val quotaLimit: Int = 40,
  val notifyChannel: NotifyChannel = NotifyChannel.TERMUX_LOCAL,
) {
  val isPaired: Boolean
    get() = baseUrl.isNotBlank() && token.isNotBlank()

  override fun toString(): String =
    "CloudBotConfig(hasUrl=${baseUrl.isNotBlank()}, paired=$isPaired, deviceId=$deviceId, " +
      "model=$model, quota=$quotaUsed/$quotaLimit, channel=$notifyChannel)"

  companion object {
    fun normalizeHttpsUrl(raw: String): String {
      val trimmed = raw.trim().trimEnd('/')
      return if (trimmed.startsWith("https://", ignoreCase = true)) trimmed else ""
    }

    fun sanitizePairingCode(raw: String): String =
      raw.filter { it.isDigit() }.take(8)

    fun formatPairingCode(raw: String): String {
      val digits = sanitizePairingCode(raw)
      return if (digits.length > 4) "${digits.substring(0, 4)}-${digits.substring(4)}" else digits
    }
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
  val model: String = "",
  val quotaUsed: Int = 0,
  val quotaLimit: Int = 40,
  val notifyChannel: NotifyChannel = NotifyChannel.TERMUX_LOCAL,
)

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
  private val keyModel = stringPreferencesKey("cloud_bot_model")
  private val keyQuotaUsed = intPreferencesKey("cloud_bot_quota_used")
  private val keyQuotaLimit = intPreferencesKey("cloud_bot_quota_limit")
  private val keyNotifyChannel = stringPreferencesKey("cloud_bot_notify_channel")

  val summaryFlow: Flow<CloudBotSummary> = context.cloudBotConfigDataStore.data.map { prefs ->
    val url = prefs[keyBaseUrl].orEmpty()
    val hasToken = !prefs[keyTokenEnc].isNullOrBlank()
    CloudBotSummary(
      baseUrl = url,
      isPaired = url.isNotBlank() && hasToken,
      tokenMask = prefs[keyTokenMask].orEmpty(),
      deviceId = prefs[keyDeviceId].orEmpty(),
      deviceName = prefs[keyDeviceName].orEmpty(),
      model = prefs[keyModel].orEmpty(),
      quotaUsed = prefs[keyQuotaUsed] ?: 0,
      quotaLimit = prefs[keyQuotaLimit] ?: 40,
      notifyChannel = NotifyChannel.fromKey(prefs[keyNotifyChannel]),
    )
  }

  suspend fun getSummary(): CloudBotSummary = summaryFlow.first()

  suspend fun getConfig(): CloudBotConfig {
    val prefs = context.cloudBotConfigDataStore.data.first()
    val encToken = prefs[keyTokenEnc].orEmpty()
    val token = if (encToken.isNotBlank()) CryptoVault.decryptSecret(encToken) else ""
    return CloudBotConfig(
      baseUrl = prefs[keyBaseUrl].orEmpty(),
      token = token,
      deviceId = prefs[keyDeviceId].orEmpty(),
      deviceName = prefs[keyDeviceName].orEmpty(),
      model = prefs[keyModel].orEmpty(),
      quotaUsed = prefs[keyQuotaUsed] ?: 0,
      quotaLimit = prefs[keyQuotaLimit] ?: 40,
      notifyChannel = NotifyChannel.fromKey(prefs[keyNotifyChannel]),
    )
  }

  suspend fun saveBaseUrl(rawUrl: String) {
    val clean = rawUrl.trim().trimEnd('/')
    context.cloudBotConfigDataStore.edit { prefs ->
      prefs[keyBaseUrl] = clean
    }
  }

  suspend fun savePairedDevice(
    baseUrl: String,
    token: String,
    deviceId: String,
    deviceName: String,
  ) {
    val cleanUrl = baseUrl.trim().trimEnd('/')
    val cleanToken = token.trim()
    if (cleanUrl.isEmpty() || cleanToken.isEmpty()) return
    context.cloudBotConfigDataStore.edit { prefs ->
      prefs[keyBaseUrl] = cleanUrl
      prefs[keyTokenEnc] = CryptoVault.encryptSecret(cleanToken)
      prefs[keyTokenMask] = CryptoVault.maskApiKey(cleanToken)
      prefs[keyDeviceId] = deviceId.trim()
      prefs[keyDeviceName] = deviceName.trim()
    }
  }

  suspend fun updateMeSnapshot(
    deviceId: String,
    deviceName: String,
    model: String,
    quotaUsed: Int,
    quotaLimit: Int,
  ) {
    context.cloudBotConfigDataStore.edit { prefs ->
      if (deviceId.isNotBlank()) prefs[keyDeviceId] = deviceId.trim()
      if (deviceName.isNotBlank()) prefs[keyDeviceName] = deviceName.trim()
      prefs[keyModel] = model.trim()
      prefs[keyQuotaUsed] = quotaUsed.coerceAtLeast(0)
      prefs[keyQuotaLimit] = quotaLimit.coerceAtLeast(1)
    }
  }

  suspend fun setNotifyChannel(channel: NotifyChannel) {
    context.cloudBotConfigDataStore.edit { prefs ->
      prefs[keyNotifyChannel] = channel.name
    }
  }

  /**
   * Clears device token and pairing metadata while preserving user's Base URL & channel preference.
   */
  suspend fun clearPairing() {
    context.cloudBotConfigDataStore.edit { prefs ->
      prefs.remove(keyTokenEnc)
      prefs.remove(keyTokenMask)
      prefs.remove(keyDeviceId)
      prefs.remove(keyDeviceName)
      prefs.remove(keyModel)
      prefs.remove(keyQuotaUsed)
      prefs.remove(keyQuotaLimit)
    }
  }

  suspend fun clearAll() {
    context.cloudBotConfigDataStore.edit { it.clear() }
  }
}
