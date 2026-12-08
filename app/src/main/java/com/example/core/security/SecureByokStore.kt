package com.example.core.security

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.local.AiKeyConfigEntity
import com.example.security.CryptoVault
import kotlinx.coroutines.flow.first

private val Context.byokSecureStore by preferencesDataStore(name = "vuz_byok_secure")

/**
 * Stores BYOK API keys encrypted with AndroidKeyStore AES-256-GCM inside a dedicated
 * DataStore instead of leaving ciphertext columns inside Room SQLite tables.
 */
class SecureByokStore(private val context: Context) {

  private fun secretKey(providerId: String) = stringPreferencesKey("byok_cipher_$providerId")

  suspend fun saveSecret(providerId: String, rawApiKey: String) {
    val clean = rawApiKey.trim()
    context.byokSecureStore.edit { prefs ->
      if (clean.isEmpty()) {
        prefs.remove(secretKey(providerId))
      } else {
        prefs[secretKey(providerId)] = CryptoVault.encryptSecret(clean)
      }
    }
  }

  suspend fun saveEncryptedSecret(providerId: String, encryptedCiphertext: String) {
    context.byokSecureStore.edit { prefs ->
      if (encryptedCiphertext.isBlank()) {
        prefs.remove(secretKey(providerId))
      } else {
        prefs[secretKey(providerId)] = encryptedCiphertext
      }
    }
  }

  suspend fun getEncryptedSecret(providerId: String): String {
    return context.byokSecureStore.data.first()[secretKey(providerId)].orEmpty()
  }

  suspend fun getDecryptedSecret(providerId: String): String {
    val enc = getEncryptedSecret(providerId)
    if (enc.isBlank()) return ""
    return CryptoVault.decryptSecret(enc)
  }

  suspend fun hasSecret(providerId: String): Boolean {
    return getEncryptedSecret(providerId).isNotBlank()
  }

  suspend fun migrateLegacyRoomSecrets(
    configs: List<AiKeyConfigEntity>,
    onClearRoomCiphertext: suspend (AiKeyConfigEntity) -> Unit,
  ) {
    for (cfg in configs) {
      if (cfg.encryptedApiKey.isNotBlank()) {
        if (!hasSecret(cfg.providerId)) {
          saveEncryptedSecret(cfg.providerId, cfg.encryptedApiKey)
        }
        onClearRoomCiphertext(cfg.copy(encryptedApiKey = ""))
      }
    }
  }

  suspend fun saveBackendSession(
    username: String,
    accessToken: String,
    refreshToken: String,
    deviceSecret: String,
  ) {
    context.byokSecureStore.edit { prefs ->
      prefs[stringPreferencesKey("backend_username")] = username.trim()
      prefs[stringPreferencesKey("backend_access_token")] = CryptoVault.encryptSecret(accessToken)
      prefs[stringPreferencesKey("backend_refresh_token")] = CryptoVault.encryptSecret(refreshToken)
      if (deviceSecret.isNotBlank()) {
        prefs[stringPreferencesKey("backend_device_secret")] = CryptoVault.encryptSecret(deviceSecret)
      }
    }
  }

  suspend fun updateBackendTokens(accessToken: String, refreshToken: String) {
    context.byokSecureStore.edit { prefs ->
      prefs[stringPreferencesKey("backend_access_token")] = CryptoVault.encryptSecret(accessToken)
      prefs[stringPreferencesKey("backend_refresh_token")] = CryptoVault.encryptSecret(refreshToken)
    }
  }

  suspend fun getBackendUsername(): String =
    context.byokSecureStore.data.first()[stringPreferencesKey("backend_username")].orEmpty()

  suspend fun getBackendAccessToken(): String {
    val enc = context.byokSecureStore.data.first()[stringPreferencesKey("backend_access_token")].orEmpty()
    return if (enc.isBlank()) "" else CryptoVault.decryptSecret(enc)
  }

  suspend fun getBackendRefreshToken(): String {
    val enc = context.byokSecureStore.data.first()[stringPreferencesKey("backend_refresh_token")].orEmpty()
    return if (enc.isBlank()) "" else CryptoVault.decryptSecret(enc)
  }

  suspend fun getBackendDeviceSecret(): String {
    val enc = context.byokSecureStore.data.first()[stringPreferencesKey("backend_device_secret")].orEmpty()
    return if (enc.isBlank()) "" else CryptoVault.decryptSecret(enc)
  }

  suspend fun clearBackendSession() {
    context.byokSecureStore.edit { prefs ->
      prefs.remove(stringPreferencesKey("backend_username"))
      prefs.remove(stringPreferencesKey("backend_access_token"))
      prefs.remove(stringPreferencesKey("backend_refresh_token"))
      prefs.remove(stringPreferencesKey("backend_device_secret"))
    }
  }

  suspend fun clearAll() {
    context.byokSecureStore.edit { it.clear() }
  }
}
