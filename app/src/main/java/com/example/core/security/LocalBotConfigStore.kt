package com.example.core.security

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.security.CryptoVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.SecureRandom
import java.util.Base64

private val Context.localBotConfigDataStore by preferencesDataStore(name = "vuz_local_bot_config")

/**
 * Decrypted runtime configuration for VzBot Local Server (`127.0.0.1:8765`).
 * Overrides [toString] so tokens/secrets never leak into Logcat or crash dumps.
 */
data class LocalBotConfig(
  val botToken: String = "",
  val allowedChatIds: String = "",
  val localPort: Int = DEFAULT_PORT,
  val localApiSecret: String = "",
  val telegramAlertsEnabled: Boolean = false,
) {
  override fun toString(): String =
    "LocalBotConfig(port=$localPort, hasToken=${botToken.isNotBlank()}, " +
      "hasSecret=${localApiSecret.isNotBlank()}, chatIdsCount=${allowedChatIds.split(',', ';', ' ').count { it.isNotBlank() }}, " +
      "alertsEnabled=$telegramAlertsEnabled)"

  companion object {
    const val DEFAULT_PORT = 8765
    val RESERVED_PORTS = setOf(20128)
    const val MIN_SECRET_LEN = 16

    fun sanitizePort(port: Int): Int =
      if (port in 1024..65535 && port !in RESERVED_PORTS) port else DEFAULT_PORT

    fun isValidPort(port: Int): Boolean =
      port in 1024..65535 && port !in RESERVED_PORTS

    fun generateSecureSecret(bytesCount: Int = 32): String {
      val buf = ByteArray(bytesCount.coerceAtLeast(24))
      SecureRandom().nextBytes(buf)
      return Base64.getUrlEncoder().withoutPadding().encodeToString(buf)
    }
  }
}

/**
 * Safe UI-facing summary without raw secrets or tokens.
 */
data class LocalBotConfigSummary(
  val hasBotToken: Boolean = false,
  val botTokenMask: String = "",
  val allowedChatIds: String = "",
  val localPort: Int = LocalBotConfig.DEFAULT_PORT,
  val hasLocalApiSecret: Boolean = false,
  val localApiSecretMask: String = "",
  val telegramAlertsEnabled: Boolean = false,
)

/**
 * Encrypted config store backed by [CryptoVault] (AndroidKeyStore AES-256-GCM) inside
 * app-private DataStore (`datastore/` is excluded by both backup_rules.xml and
 * data_extraction_rules.xml, and `android:allowBackup="false"` is enabled).
 */
class LocalBotConfigStore(private val context: Context) {
  private val keyBotTokenEnc = stringPreferencesKey("local_bot_token_enc")
  private val keyBotTokenMask = stringPreferencesKey("local_bot_token_mask")
  private val keyAllowedChatIds = stringPreferencesKey("local_bot_allowed_chat_ids")
  private val keyLocalPort = intPreferencesKey("local_bot_port")
  private val keySecretEnc = stringPreferencesKey("local_bot_secret_enc")
  private val keySecretMask = stringPreferencesKey("local_bot_secret_mask")
  private val keyAlertsEnabled = booleanPreferencesKey("local_bot_alerts_enabled")

  val summaryFlow: Flow<LocalBotConfigSummary> = context.localBotConfigDataStore.data.map { prefs ->
    LocalBotConfigSummary(
      hasBotToken = !prefs[keyBotTokenEnc].isNullOrBlank(),
      botTokenMask = prefs[keyBotTokenMask].orEmpty(),
      allowedChatIds = prefs[keyAllowedChatIds].orEmpty(),
      localPort = LocalBotConfig.sanitizePort(prefs[keyLocalPort] ?: LocalBotConfig.DEFAULT_PORT),
      hasLocalApiSecret = !prefs[keySecretEnc].isNullOrBlank(),
      localApiSecretMask = prefs[keySecretMask].orEmpty(),
      telegramAlertsEnabled = prefs[keyAlertsEnabled] ?: false,
    )
  }

  suspend fun getSummary(): LocalBotConfigSummary = summaryFlow.first()

  suspend fun getConfig(): LocalBotConfig {
    val prefs = context.localBotConfigDataStore.data.first()
    val encToken = prefs[keyBotTokenEnc].orEmpty()
    val encSecret = prefs[keySecretEnc].orEmpty()
    return LocalBotConfig(
      botToken = if (encToken.isNotBlank()) CryptoVault.decryptSecret(encToken) else "",
      allowedChatIds = prefs[keyAllowedChatIds].orEmpty(),
      localPort = LocalBotConfig.sanitizePort(prefs[keyLocalPort] ?: LocalBotConfig.DEFAULT_PORT),
      localApiSecret = if (encSecret.isNotBlank()) CryptoVault.decryptSecret(encSecret) else "",
      telegramAlertsEnabled = prefs[keyAlertsEnabled] ?: false,
    )
  }

  suspend fun saveConfig(
    botToken: String? = null,
    allowedChatIds: String? = null,
    localPort: Int? = null,
    localApiSecret: String? = null,
    telegramAlertsEnabled: Boolean? = null,
  ) {
    context.localBotConfigDataStore.edit { prefs ->
      if (botToken != null) {
        val clean = botToken.trim()
        if (clean.isNotEmpty()) {
          prefs[keyBotTokenEnc] = CryptoVault.encryptSecret(clean)
          prefs[keyBotTokenMask] = CryptoVault.maskApiKey(clean)
        }
      }
      if (allowedChatIds != null) {
        prefs[keyAllowedChatIds] = allowedChatIds.trim()
      }
      if (localPort != null && LocalBotConfig.isValidPort(localPort)) {
        prefs[keyLocalPort] = localPort
      }
      if (localApiSecret != null) {
        val clean = localApiSecret.trim()
        if (clean.isNotEmpty()) {
          prefs[keySecretEnc] = CryptoVault.encryptSecret(clean)
          prefs[keySecretMask] = CryptoVault.maskApiKey(clean)
        }
      }
      if (telegramAlertsEnabled != null) {
        prefs[keyAlertsEnabled] = telegramAlertsEnabled
      }
    }
  }

  suspend fun generateAndSaveSecret(): String {
    val generated = LocalBotConfig.generateSecureSecret(32)
    saveConfig(localApiSecret = generated)
    return generated
  }

  suspend fun clearBotToken() {
    context.localBotConfigDataStore.edit { prefs ->
      prefs.remove(keyBotTokenEnc)
      prefs.remove(keyBotTokenMask)
    }
  }

  suspend fun clearSecret() {
    context.localBotConfigDataStore.edit { prefs ->
      prefs.remove(keySecretEnc)
      prefs.remove(keySecretMask)
    }
  }

  suspend fun clearAll() {
    context.localBotConfigDataStore.edit { it.clear() }
  }
}
