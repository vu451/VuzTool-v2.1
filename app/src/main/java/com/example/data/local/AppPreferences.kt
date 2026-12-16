package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.BuildConfig
import com.example.data.model.AppLanguage
import com.example.security.CryptoVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.LocalDate

private val Context.vuzPrefs by preferencesDataStore(name = "vuz_tool_prefs")

enum class AppMode(val code: String) {
  NORMAL("normal"),
  DEVELOPER("developer");

  companion object {
    fun fromCode(code: String?): AppMode =
      entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: NORMAL
  }
}

data class SystemSettingsState(
  val language: AppLanguage = AppLanguage.VI,
  val currentSessionToken: String = "",
  val backendUrl: String = "http://127.0.0.1:8787",
  val bankName: String = "Vietcombank",
  val bankAccountNo: String = "1029384756",
  val bankAccountHolder: String = "VZ TOOL ECOSYSTEM",
  val offlineGraceHoursDefault: Int = 168,
  val latestPublishedVersion: String = BuildConfig.VERSION_NAME,
  val updateChannel: String = "Stable",
  val updatePaused: Boolean = false,
  val updateReleaseNotes: String = "v${BuildConfig.VERSION_NAME} — Vz Tool: AI Hub, Vuz Kit Pro, Web Watch & Tiện ích đa năng",
  val notificationsEnabled: Boolean = true,
  val onboardingCompleted: Boolean = false,
  val guestOfflineActive: Boolean = false,
  val dataSaverMode: Boolean = false,
  val autoSyncEnabled: Boolean = true,
  val dynamicColorEnabled: Boolean = false,
  val aiAdvancedMode: Boolean = false,
  val aiCloudSyncEnabled: Boolean = false,
  val aiFirebaseDailyCount: Int = 0,
  val aiFirebaseDailyDate: String = "",
  val selectedAiConversationId: Long = 1L,
  val monthlyBudgetVnd: Long = 5_000_000L,
  val lastCloudSyncAt: Long = 0L,
  val pinnedToolIdsCsv: String = "daily_qr_gen,daily_calc,net_public_ip,sys_device_info",
  val clipboardHistoryRaw: String = "",
  val maxSeenClockMs: Long = 0L,
  val selectedThemePackId: String = "default_obsidian",
  val selectedThemeMode: String = "dark",
  val dismissedUpdateVersionCode: Long = 0L,
  val aiConsentAccepted: Boolean = false,
  val appMode: AppMode = AppMode.NORMAL,
  val remoteConfigPayloadJson: String = "",
  val remoteConfigSignatureB64: String = "",
  val remoteConfigVersion: Long = 0L,
  val remoteConfigLastSyncAt: Long = 0L,
  val trustedBackendPublicKeyHex: String = "",
  val localServerToken: String = "",
  val appLockEnabled: Boolean = false,
  val appLockPinConfigured: Boolean = false,
  val appLockTimeoutMinutes: Int = 5,
  val appLockLastBackgroundAtMs: Long = 0L,
  val shareSessionTainted: Boolean = false,
  val reducedMotionEnabled: Boolean = false,
)

data class StoredLicenseEnvelope(
  val payloadB64: String,
  val signatureB64: String,
  val publicKeyHex: String,
)

class AppPreferences(private val context: Context) {
  companion object {
    const val FREE_FIREBASE_AI_DAILY_LIMIT = 20
  }

  private object Keys {
    val LANGUAGE = stringPreferencesKey("language")
    val SESSION_TOKEN = stringPreferencesKey("session_token")
    val BACKEND_URL = stringPreferencesKey("backend_url")
    val BANK_NAME = stringPreferencesKey("bank_name")
    val BANK_ACC = stringPreferencesKey("bank_acc")
    val BANK_HOLDER = stringPreferencesKey("bank_holder")
    val OFFLINE_GRACE = intPreferencesKey("offline_grace_hours")
    val LATEST_VER = stringPreferencesKey("latest_version")
    val UPDATE_CHANNEL = stringPreferencesKey("update_channel")
    val UPDATE_PAUSED = booleanPreferencesKey("update_paused")
    val UPDATE_NOTES = stringPreferencesKey("update_notes")
    val NOTIF_ENABLED = booleanPreferencesKey("notif_enabled")
    val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
    val GUEST_OFFLINE = booleanPreferencesKey("guest_offline")
    val DATA_SAVER = booleanPreferencesKey("data_saver_mode")
    val AUTO_SYNC = booleanPreferencesKey("auto_sync_enabled")
    val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color_enabled")
    val AI_ADVANCED_MODE = booleanPreferencesKey("ai_advanced_mode")
    val AI_CLOUD_SYNC = booleanPreferencesKey("ai_cloud_sync_enabled")
    val AI_FB_DAILY_COUNT = intPreferencesKey("ai_fb_daily_count")
    val AI_FB_DAILY_DATE = stringPreferencesKey("ai_fb_daily_date")
    val SELECTED_AI_CONV_ID = longPreferencesKey("selected_ai_conv_id")
    val MONTHLY_BUDGET = longPreferencesKey("monthly_budget_vnd")
    val LAST_SYNC_AT = longPreferencesKey("last_cloud_sync_at")
    val PINNED_TOOLS = stringPreferencesKey("pinned_tool_ids")
    val CLIPBOARD_HIST = stringPreferencesKey("clipboard_history_raw")
    val MAX_SEEN_CLOCK_MS = longPreferencesKey("max_seen_clock_ms")
    val SELECTED_THEME_PACK_ID = stringPreferencesKey("selected_theme_pack_id")
    val SELECTED_THEME_MODE = stringPreferencesKey("selected_theme_mode")
    val DISMISSED_UPDATE_CODE = longPreferencesKey("dismissed_update_version_code")
    val AI_CONSENT_ACCEPTED = booleanPreferencesKey("ai_consent_accepted")
    val APP_MODE = stringPreferencesKey("app_mode")
    val REMOTE_CFG_PAYLOAD = stringPreferencesKey("remote_config_payload_b64")
    val REMOTE_CFG_SIG = stringPreferencesKey("remote_config_signature_b64")
    val REMOTE_CFG_VER = longPreferencesKey("remote_config_version")
    val REMOTE_CFG_SYNC_AT = longPreferencesKey("remote_config_last_sync_at")
    val TRUSTED_BACKEND_PUB_HEX = stringPreferencesKey("trusted_backend_public_key_hex")
    val LOCAL_SERVER_TOKEN_ENC = stringPreferencesKey("local_server_token_enc")
    val APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
    val APP_LOCK_PIN_HASH = stringPreferencesKey("app_lock_pin_hash")
    val APP_LOCK_TIMEOUT_MINS = intPreferencesKey("app_lock_timeout_mins")
    val APP_LOCK_LAST_BG_MS = longPreferencesKey("app_lock_last_bg_ms")
    val SHARE_SESSION_TAINTED = booleanPreferencesKey("share_session_tainted")
    val LIC_ENV_PAYLOAD_ENC = stringPreferencesKey("lic_env_payload_enc")
    val LIC_ENV_SIG_ENC = stringPreferencesKey("lic_env_sig_enc")
    val LIC_ENV_PUB = stringPreferencesKey("lic_env_pub")
    val REDUCED_MOTION = booleanPreferencesKey("reduced_motion_enabled")
  }

  val settingsFlow: Flow<SystemSettingsState> = context.vuzPrefs.data.map { p ->
    val langCode = p[Keys.LANGUAGE] ?: AppLanguage.VI.code
    val today = LocalDate.now().toString()
    val storedDate = p[Keys.AI_FB_DAILY_DATE] ?: ""
    val storedCount = if (storedDate == today) (p[Keys.AI_FB_DAILY_COUNT] ?: 0) else 0
    SystemSettingsState(
      language = if (langCode == AppLanguage.EN.code) AppLanguage.EN else AppLanguage.VI,
      currentSessionToken = p[Keys.SESSION_TOKEN] ?: "",
      backendUrl = p[Keys.BACKEND_URL] ?: "http://127.0.0.1:8787",
      bankName = p[Keys.BANK_NAME] ?: "Vietcombank",
      bankAccountNo = p[Keys.BANK_ACC] ?: "1029384756",
      bankAccountHolder = p[Keys.BANK_HOLDER] ?: "VZ TOOL ECOSYSTEM",
      offlineGraceHoursDefault = p[Keys.OFFLINE_GRACE] ?: 168,
      latestPublishedVersion = p[Keys.LATEST_VER] ?: BuildConfig.VERSION_NAME,
      updateChannel = p[Keys.UPDATE_CHANNEL] ?: "Stable",
      updatePaused = p[Keys.UPDATE_PAUSED] ?: false,
      updateReleaseNotes = p[Keys.UPDATE_NOTES] ?: "v${BuildConfig.VERSION_NAME} — Vz Tool: AI Hub, Vuz Kit Pro, Web Watch & Tiện ích đa năng",
      notificationsEnabled = p[Keys.NOTIF_ENABLED] ?: true,
      onboardingCompleted = p[Keys.ONBOARDING_DONE] ?: false,
      guestOfflineActive = p[Keys.GUEST_OFFLINE] ?: false,
      dataSaverMode = p[Keys.DATA_SAVER] ?: false,
      autoSyncEnabled = p[Keys.AUTO_SYNC] ?: true,
      dynamicColorEnabled = p[Keys.DYNAMIC_COLOR] ?: false,
      aiAdvancedMode = p[Keys.AI_ADVANCED_MODE] ?: false,
      aiCloudSyncEnabled = p[Keys.AI_CLOUD_SYNC] ?: false,
      aiFirebaseDailyCount = storedCount,
      aiFirebaseDailyDate = today,
      selectedAiConversationId = p[Keys.SELECTED_AI_CONV_ID] ?: 1L,
      monthlyBudgetVnd = p[Keys.MONTHLY_BUDGET] ?: 5_000_000L,
      lastCloudSyncAt = p[Keys.LAST_SYNC_AT] ?: 0L,
      pinnedToolIdsCsv = p[Keys.PINNED_TOOLS] ?: "daily_qr_gen,daily_calc,net_public_ip,sys_device_info",
      clipboardHistoryRaw = p[Keys.CLIPBOARD_HIST] ?: "",
      maxSeenClockMs = p[Keys.MAX_SEEN_CLOCK_MS] ?: 0L,
      selectedThemePackId = p[Keys.SELECTED_THEME_PACK_ID] ?: "default_obsidian",
      selectedThemeMode = p[Keys.SELECTED_THEME_MODE] ?: "dark",
      dismissedUpdateVersionCode = p[Keys.DISMISSED_UPDATE_CODE] ?: 0L,
      aiConsentAccepted = p[Keys.AI_CONSENT_ACCEPTED] ?: false,
      appMode = AppMode.fromCode(p[Keys.APP_MODE]),
      remoteConfigPayloadJson = p[Keys.REMOTE_CFG_PAYLOAD] ?: "",
      remoteConfigSignatureB64 = p[Keys.REMOTE_CFG_SIG] ?: "",
      remoteConfigVersion = p[Keys.REMOTE_CFG_VER] ?: 0L,
      remoteConfigLastSyncAt = p[Keys.REMOTE_CFG_SYNC_AT] ?: 0L,
      trustedBackendPublicKeyHex = p[Keys.TRUSTED_BACKEND_PUB_HEX] ?: "",
      localServerToken = CryptoVault.decryptSecret(p[Keys.LOCAL_SERVER_TOKEN_ENC] ?: ""),
      appLockEnabled = p[Keys.APP_LOCK_ENABLED] ?: false,
      appLockPinConfigured = !p[Keys.APP_LOCK_PIN_HASH].isNullOrBlank(),
      appLockTimeoutMinutes = (p[Keys.APP_LOCK_TIMEOUT_MINS] ?: 5).coerceIn(0, 60),
      appLockLastBackgroundAtMs = p[Keys.APP_LOCK_LAST_BG_MS] ?: 0L,
      shareSessionTainted = p[Keys.SHARE_SESSION_TAINTED] ?: false,
      reducedMotionEnabled = p[Keys.REDUCED_MOTION] ?: false,
    )
  }

  suspend fun setLanguage(language: AppLanguage) {
    context.vuzPrefs.edit { it[Keys.LANGUAGE] = language.code }
  }

  suspend fun setSessionToken(token: String) {
    context.vuzPrefs.edit { it[Keys.SESSION_TOKEN] = token }
  }

  suspend fun setOnboardingCompleted(done: Boolean) {
    context.vuzPrefs.edit { it[Keys.ONBOARDING_DONE] = done }
  }

  suspend fun setGuestOfflineActive(active: Boolean) {
    context.vuzPrefs.edit { it[Keys.GUEST_OFFLINE] = active }
  }

  suspend fun setDataSaverMode(enabled: Boolean) {
    context.vuzPrefs.edit { it[Keys.DATA_SAVER] = enabled }
  }

  suspend fun setAutoSyncEnabled(enabled: Boolean) {
    context.vuzPrefs.edit { it[Keys.AUTO_SYNC] = enabled }
  }

  suspend fun setDynamicColorEnabled(enabled: Boolean) {
    context.vuzPrefs.edit { it[Keys.DYNAMIC_COLOR] = enabled }
  }

  suspend fun setReducedMotionEnabled(enabled: Boolean) {
    context.vuzPrefs.edit { it[Keys.REDUCED_MOTION] = enabled }
  }

  suspend fun setAiAdvancedMode(enabled: Boolean) {
    context.vuzPrefs.edit { it[Keys.AI_ADVANCED_MODE] = enabled }
  }

  suspend fun setAiCloudSyncEnabled(enabled: Boolean) {
    context.vuzPrefs.edit { it[Keys.AI_CLOUD_SYNC] = enabled }
  }

  suspend fun setSelectedAiConversationId(convId: Long) {
    context.vuzPrefs.edit { it[Keys.SELECTED_AI_CONV_ID] = convId.coerceAtLeast(1L) }
  }

  suspend fun getRemainingFreeFirebaseQuota(todayDate: String = LocalDate.now().toString()): Int {
    val prefs = context.vuzPrefs.data.first()
    val date = prefs[Keys.AI_FB_DAILY_DATE] ?: ""
    val count = if (date == todayDate) (prefs[Keys.AI_FB_DAILY_COUNT] ?: 0) else 0
    return (FREE_FIREBASE_AI_DAILY_LIMIT - count).coerceAtLeast(0)
  }

  /**
   * Enforces 20 messages/day for Free users on Firebase AI (no BYOK key).
   * Returns Pair(allowed, remainingAfter).
   */
  suspend fun tryConsumeFirebaseAiQuota(
    isProUser: Boolean,
    todayDate: String = LocalDate.now().toString(),
    dailyLimitOverride: Int = FREE_FIREBASE_AI_DAILY_LIMIT,
  ): Pair<Boolean, Int> {
    if (isProUser) return true to Int.MAX_VALUE
    val effectiveLimit = dailyLimitOverride.coerceAtLeast(0)
    var allowed = false
    var remaining = 0
    context.vuzPrefs.edit { prefs ->
      val prevDate = prefs[Keys.AI_FB_DAILY_DATE] ?: ""
      val current = if (prevDate == todayDate) (prefs[Keys.AI_FB_DAILY_COUNT] ?: 0) else 0
      if (current < effectiveLimit) {
        val next = current + 1
        prefs[Keys.AI_FB_DAILY_DATE] = todayDate
        prefs[Keys.AI_FB_DAILY_COUNT] = next
        allowed = true
        remaining = (effectiveLimit - next).coerceAtLeast(0)
      } else {
        prefs[Keys.AI_FB_DAILY_DATE] = todayDate
        prefs[Keys.AI_FB_DAILY_COUNT] = current
        allowed = false
        remaining = 0
      }
    }
    return allowed to remaining
  }

  suspend fun setMonthlyBudgetVnd(amount: Long) {
    context.vuzPrefs.edit { it[Keys.MONTHLY_BUDGET] = amount.coerceAtLeast(0L) }
  }

  suspend fun setLastCloudSyncAt(ts: Long) {
    context.vuzPrefs.edit { it[Keys.LAST_SYNC_AT] = ts }
  }

  suspend fun setPinnedToolIds(ids: List<String>) {
    context.vuzPrefs.edit { it[Keys.PINNED_TOOLS] = ids.distinct().take(20).joinToString(",") }
  }

  suspend fun appendClipboardHistory(entry: String) {
    val clean = entry.trim().take(500)
    if (clean.isBlank()) return
    context.vuzPrefs.edit { prefs ->
      val current = (prefs[Keys.CLIPBOARD_HIST] ?: "")
        .split("\u001E")
        .filter { it.isNotBlank() && it != clean }
      val next = (listOf(clean) + current).take(15)
      prefs[Keys.CLIPBOARD_HIST] = next.joinToString("\u001E")
    }
  }

  suspend fun clearClipboardHistory() {
    context.vuzPrefs.edit { it[Keys.CLIPBOARD_HIST] = "" }
  }

  suspend fun setBackendUrl(url: String) {
    context.vuzPrefs.edit { it[Keys.BACKEND_URL] = url.trim() }
  }

  suspend fun updateBankInfo(bankName: String, accNo: String, holder: String) {
    context.vuzPrefs.edit {
      it[Keys.BANK_NAME] = bankName.trim()
      it[Keys.BANK_ACC] = accNo.trim()
      it[Keys.BANK_HOLDER] = holder.trim()
    }
  }

  suspend fun setOfflineGraceDefault(hours: Int) {
    context.vuzPrefs.edit { it[Keys.OFFLINE_GRACE] = hours.coerceIn(1, 720) }
  }

  suspend fun publishUpdateRelease(version: String, channel: String, notes: String, paused: Boolean) {
    context.vuzPrefs.edit {
      it[Keys.LATEST_VER] = version.trim()
      it[Keys.UPDATE_CHANNEL] = channel
      it[Keys.UPDATE_NOTES] = notes
      it[Keys.UPDATE_PAUSED] = paused
    }
  }

  suspend fun setNotificationsEnabled(enabled: Boolean) {
    context.vuzPrefs.edit { it[Keys.NOTIF_ENABLED] = enabled }
  }

  suspend fun recordMonotonicClock(nowMs: Long = System.currentTimeMillis()) {
    context.vuzPrefs.edit { prefs ->
      val prev = prefs[Keys.MAX_SEEN_CLOCK_MS] ?: 0L
      if (nowMs > prev) prefs[Keys.MAX_SEEN_CLOCK_MS] = nowMs
    }
  }

  suspend fun setSelectedThemePackId(packId: String) {
    context.vuzPrefs.edit { it[Keys.SELECTED_THEME_PACK_ID] = packId.ifBlank { "default_obsidian" } }
  }

  suspend fun setThemeMode(mode: String) {
    context.vuzPrefs.edit { it[Keys.SELECTED_THEME_MODE] = mode.ifBlank { "dark" } }
  }

  suspend fun setDismissedUpdateVersionCode(versionCode: Long) {
    context.vuzPrefs.edit { it[Keys.DISMISSED_UPDATE_CODE] = versionCode.coerceAtLeast(0L) }
  }

  suspend fun setAiConsentAccepted(accepted: Boolean) {
    context.vuzPrefs.edit { it[Keys.AI_CONSENT_ACCEPTED] = accepted }
  }

  suspend fun setAppMode(mode: AppMode) {
    context.vuzPrefs.edit { it[Keys.APP_MODE] = mode.code }
  }

  suspend fun setTrustedBackendPublicKeyHex(hex: String) {
    context.vuzPrefs.edit { it[Keys.TRUSTED_BACKEND_PUB_HEX] = hex.trim() }
  }

  suspend fun setLocalServerToken(rawToken: String) {
    val clean = rawToken.trim()
    context.vuzPrefs.edit { prefs ->
      if (clean.isEmpty()) {
        prefs.remove(Keys.LOCAL_SERVER_TOKEN_ENC)
      } else {
        prefs[Keys.LOCAL_SERVER_TOKEN_ENC] = CryptoVault.encryptSecret(clean)
      }
    }
  }

  suspend fun saveVerifiedRemoteConfig(
    payloadB64: String,
    signatureB64: String,
    configVersion: Long,
    syncedAt: Long,
  ) {
    context.vuzPrefs.edit {
      it[Keys.REMOTE_CFG_PAYLOAD] = payloadB64
      it[Keys.REMOTE_CFG_SIG] = signatureB64
      it[Keys.REMOTE_CFG_VER] = configVersion
      it[Keys.REMOTE_CFG_SYNC_AT] = syncedAt
    }
  }

  suspend fun setAppLockPin(rawPin: String): Boolean {
    val clean = rawPin.trim()
    if (!Regex("""^\d{4,12}$""").matches(clean)) return false
    val hash = CryptoVault.hashPassword(clean)
    context.vuzPrefs.edit {
      it[Keys.APP_LOCK_PIN_HASH] = hash
      it[Keys.APP_LOCK_ENABLED] = true
    }
    return true
  }

  suspend fun verifyAppLockPin(rawPin: String): Boolean {
    val clean = rawPin.trim()
    if (clean.isEmpty()) return false
    val hash = context.vuzPrefs.data.first()[Keys.APP_LOCK_PIN_HASH].orEmpty()
    if (hash.isBlank()) return false
    return CryptoVault.verifyPassword(clean, hash)
  }

  suspend fun isAppLockActive(): Boolean {
    val prefs = context.vuzPrefs.data.first()
    return (prefs[Keys.APP_LOCK_ENABLED] == true) && !prefs[Keys.APP_LOCK_PIN_HASH].isNullOrBlank()
  }

  suspend fun clearAppLockPin() {
    context.vuzPrefs.edit {
      it.remove(Keys.APP_LOCK_PIN_HASH)
      it[Keys.APP_LOCK_ENABLED] = false
    }
  }

  suspend fun setAppLockEnabled(enabled: Boolean) {
    context.vuzPrefs.edit { prefs ->
      if (!enabled || !prefs[Keys.APP_LOCK_PIN_HASH].isNullOrBlank()) {
        prefs[Keys.APP_LOCK_ENABLED] = enabled
      }
    }
  }

  suspend fun setAppLockTimeoutMinutes(minutes: Int) {
    context.vuzPrefs.edit { it[Keys.APP_LOCK_TIMEOUT_MINS] = minutes.coerceIn(0, 60) }
  }

  suspend fun markAppBackgrounded(ts: Long = System.currentTimeMillis()) {
    context.vuzPrefs.edit { it[Keys.APP_LOCK_LAST_BG_MS] = ts }
  }

  suspend fun setShareSessionTainted(tainted: Boolean) {
    context.vuzPrefs.edit { it[Keys.SHARE_SESSION_TAINTED] = tainted }
  }

  suspend fun saveVerifiedLicenseEnvelope(
    payloadB64: String,
    signatureB64: String,
    publicKeyHex: String,
  ) {
    context.vuzPrefs.edit {
      it[Keys.LIC_ENV_PAYLOAD_ENC] = CryptoVault.encryptSecret(payloadB64.trim())
      it[Keys.LIC_ENV_SIG_ENC] = CryptoVault.encryptSecret(signatureB64.trim())
      it[Keys.LIC_ENV_PUB] = publicKeyHex.trim()
    }
  }

  suspend fun getVerifiedLicenseEnvelope(): StoredLicenseEnvelope? {
    val p = context.vuzPrefs.data.first()
    val payloadEnc = p[Keys.LIC_ENV_PAYLOAD_ENC].orEmpty()
    val sigEnc = p[Keys.LIC_ENV_SIG_ENC].orEmpty()
    val pub = p[Keys.LIC_ENV_PUB].orEmpty()
    if (payloadEnc.isBlank() || sigEnc.isBlank() || pub.isBlank()) return null
    val payload = CryptoVault.decryptSecret(payloadEnc)
    val sig = CryptoVault.decryptSecret(sigEnc)
    if (payload.isBlank() || sig.isBlank()) return null
    return StoredLicenseEnvelope(payloadB64 = payload, signatureB64 = sig, publicKeyHex = pub)
  }

  suspend fun clearVerifiedLicenseEnvelope() {
    context.vuzPrefs.edit {
      it.remove(Keys.LIC_ENV_PAYLOAD_ENC)
      it.remove(Keys.LIC_ENV_SIG_ENC)
      it.remove(Keys.LIC_ENV_PUB)
    }
  }

  suspend fun clearAllPreferences() {
    context.vuzPrefs.edit { it.clear() }
  }
}
