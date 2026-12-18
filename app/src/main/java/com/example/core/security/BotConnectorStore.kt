package com.example.core.security

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.security.CryptoVault
import kotlinx.coroutines.flow.first

private val Context.botConnectorStore by preferencesDataStore(name = "vuz_bot_connectors")

data class BotConnectorSummary(
  val hasTelegramToken: Boolean = false,
  val telegramTokenMask: String = "",
  val telegramChatId: String = "",
  val hasWebhookUrl: Boolean = false,
  val webhookPreview: String = "",
  val vuzbotGatewayUrl: String = "http://127.0.0.1:8790",
  val hasVuzBotSecret: Boolean = false,
  val vuzbotSecretMask: String = "",
)

class BotConnectorStore(private val context: Context) {
  private val keyTgTokenEnc = stringPreferencesKey("tg_token_enc")
  private val keyTgTokenMask = stringPreferencesKey("tg_token_mask")
  private val keyTgChatId = stringPreferencesKey("tg_chat_id")
  private val keyWebhookEnc = stringPreferencesKey("webhook_url_enc")
  private val keyWebhookPreview = stringPreferencesKey("webhook_url_preview")
  private val keyVuzBotGatewayUrl = stringPreferencesKey("vuzbot_gateway_url")
  private val keyVuzBotSecretEnc = stringPreferencesKey("vuzbot_secret_enc")
  private val keyVuzBotSecretMask = stringPreferencesKey("vuzbot_secret_mask")

  suspend fun saveTelegramConfig(rawToken: String?, chatId: String) {
    val cleanToken = rawToken?.trim().orEmpty()
    val cleanChat = chatId.trim()
    context.botConnectorStore.edit { prefs ->
      if (cleanToken.isNotEmpty()) {
        prefs[keyTgTokenEnc] = CryptoVault.encryptSecret(cleanToken)
        prefs[keyTgTokenMask] = CryptoVault.maskApiKey(cleanToken)
      }
      prefs[keyTgChatId] = cleanChat
    }
  }

  suspend fun clearTelegramToken() {
    context.botConnectorStore.edit { prefs ->
      prefs.remove(keyTgTokenEnc)
      prefs.remove(keyTgTokenMask)
    }
  }

  suspend fun saveWebhookUrl(rawUrl: String) {
    val clean = rawUrl.trim()
    context.botConnectorStore.edit { prefs ->
      if (clean.isEmpty()) {
        prefs.remove(keyWebhookEnc)
        prefs.remove(keyWebhookPreview)
      } else {
        prefs[keyWebhookEnc] = CryptoVault.encryptSecret(clean)
        prefs[keyWebhookPreview] = clean.substringBefore("?").take(36) + if (clean.length > 36) "•••" else ""
      }
    }
  }

  suspend fun saveVuzBotConfig(gatewayUrl: String, rawSecret: String?) {
    val cleanUrl = gatewayUrl.trim().ifBlank { "http://127.0.0.1:8790" }
    val cleanSecret = rawSecret?.trim().orEmpty()
    context.botConnectorStore.edit { prefs ->
      prefs[keyVuzBotGatewayUrl] = cleanUrl
      if (cleanSecret.isNotEmpty()) {
        prefs[keyVuzBotSecretEnc] = CryptoVault.encryptSecret(cleanSecret)
        prefs[keyVuzBotSecretMask] = CryptoVault.maskApiKey(cleanSecret)
      }
    }
  }

  suspend fun clearVuzBotSecret() {
    context.botConnectorStore.edit { prefs ->
      prefs.remove(keyVuzBotSecretEnc)
      prefs.remove(keyVuzBotSecretMask)
    }
  }

  suspend fun getTelegramToken(): String {
    val enc = context.botConnectorStore.data.first()[keyTgTokenEnc].orEmpty()
    return CryptoVault.decryptSecret(enc)
  }

  suspend fun getTelegramChatId(): String {
    return context.botConnectorStore.data.first()[keyTgChatId].orEmpty()
  }

  suspend fun getWebhookUrl(): String {
    val enc = context.botConnectorStore.data.first()[keyWebhookEnc].orEmpty()
    return CryptoVault.decryptSecret(enc)
  }

  suspend fun getVuzBotGatewayUrl(): String {
    return context.botConnectorStore.data.first()[keyVuzBotGatewayUrl]
      ?.trim()
      ?.ifBlank { "http://127.0.0.1:8790" }
      ?: "http://127.0.0.1:8790"
  }

  suspend fun getVuzBotSecret(): String {
    val enc = context.botConnectorStore.data.first()[keyVuzBotSecretEnc].orEmpty()
    return CryptoVault.decryptSecret(enc)
  }

  suspend fun getSummary(): BotConnectorSummary {
    val prefs = context.botConnectorStore.data.first()
    val hasTg = !prefs[keyTgTokenEnc].isNullOrBlank()
    val hasWh = !prefs[keyWebhookEnc].isNullOrBlank()
    val hasVbSec = !prefs[keyVuzBotSecretEnc].isNullOrBlank()
    return BotConnectorSummary(
      hasTelegramToken = hasTg,
      telegramTokenMask = prefs[keyTgTokenMask].orEmpty(),
      telegramChatId = prefs[keyTgChatId].orEmpty(),
      hasWebhookUrl = hasWh,
      webhookPreview = prefs[keyWebhookPreview].orEmpty(),
      vuzbotGatewayUrl = prefs[keyVuzBotGatewayUrl]?.trim()?.ifBlank { "http://127.0.0.1:8790" } ?: "http://127.0.0.1:8790",
      hasVuzBotSecret = hasVbSec,
      vuzbotSecretMask = prefs[keyVuzBotSecretMask].orEmpty(),
    )
  }

  suspend fun clearAll() {
    context.botConnectorStore.edit { it.clear() }
  }
}
