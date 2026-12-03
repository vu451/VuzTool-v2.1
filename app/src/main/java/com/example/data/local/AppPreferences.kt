package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AppLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.vuzPrefs by preferencesDataStore(name = "vuz_tool_prefs")

data class SystemSettingsState(
  val language: AppLanguage = AppLanguage.VI,
  val currentSessionToken: String = "",
  val backendUrl: String = "http://127.0.0.1:8787",
  val bankName: String = "Vietcombank",
  val bankAccountNo: String = "1029384756",
  val bankAccountHolder: String = "VUZ HUB ECOSYSTEM",
  val offlineGraceHoursDefault: Int = 72,
  val latestPublishedVersion: String = "3.0.0",
  val updateChannel: String = "Stable",
  val updatePaused: Boolean = false,
  val updateReleaseNotes: String = "v3.0.0 — Dynamic Gemini Models, Tink Ed25519 & Security Hardening",
  val notificationsEnabled: Boolean = true,
  val onboardingCompleted: Boolean = false,
  val guestOfflineActive: Boolean = false,
  val dataSaverMode: Boolean = false,
  val autoSyncEnabled: Boolean = true,
  val monthlyBudgetVnd: Long = 5_000_000L,
  val lastCloudSyncAt: Long = 0L,
  val pinnedToolIdsCsv: String = "daily_qr_gen,daily_calc,net_public_ip,sys_device_info",
  val clipboardHistoryRaw: String = "",
  val maxSeenClockMs: Long = 0L,
)

class AppPreferences(private val context: Context) {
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
    val MONTHLY_BUDGET = longPreferencesKey("monthly_budget_vnd")
    val LAST_SYNC_AT = longPreferencesKey("last_cloud_sync_at")
    val PINNED_TOOLS = stringPreferencesKey("pinned_tool_ids")
    val CLIPBOARD_HIST = stringPreferencesKey("clipboard_history_raw")
    val MAX_SEEN_CLOCK_MS = longPreferencesKey("max_seen_clock_ms")
  }

  val settingsFlow: Flow<SystemSettingsState> = context.vuzPrefs.data.map { p ->
    val langCode = p[Keys.LANGUAGE] ?: AppLanguage.VI.code
    SystemSettingsState(
      language = if (langCode == AppLanguage.EN.code) AppLanguage.EN else AppLanguage.VI,
      currentSessionToken = p[Keys.SESSION_TOKEN] ?: "",
      backendUrl = p[Keys.BACKEND_URL] ?: "http://127.0.0.1:8787",
      bankName = p[Keys.BANK_NAME] ?: "Vietcombank",
      bankAccountNo = p[Keys.BANK_ACC] ?: "1029384756",
      bankAccountHolder = p[Keys.BANK_HOLDER] ?: "VUZ HUB ECOSYSTEM",
      offlineGraceHoursDefault = p[Keys.OFFLINE_GRACE] ?: 72,
      latestPublishedVersion = p[Keys.LATEST_VER] ?: "3.0.0",
      updateChannel = p[Keys.UPDATE_CHANNEL] ?: "Stable",
      updatePaused = p[Keys.UPDATE_PAUSED] ?: false,
      updateReleaseNotes = p[Keys.UPDATE_NOTES] ?: "v3.0.0 — Dynamic Gemini Models, Tink Ed25519 & Security Hardening",
      notificationsEnabled = p[Keys.NOTIF_ENABLED] ?: true,
      onboardingCompleted = p[Keys.ONBOARDING_DONE] ?: false,
      guestOfflineActive = p[Keys.GUEST_OFFLINE] ?: false,
      dataSaverMode = p[Keys.DATA_SAVER] ?: false,
      autoSyncEnabled = p[Keys.AUTO_SYNC] ?: true,
      monthlyBudgetVnd = p[Keys.MONTHLY_BUDGET] ?: 5_000_000L,
      lastCloudSyncAt = p[Keys.LAST_SYNC_AT] ?: 0L,
      pinnedToolIdsCsv = p[Keys.PINNED_TOOLS] ?: "daily_qr_gen,daily_calc,net_public_ip,sys_device_info",
      clipboardHistoryRaw = p[Keys.CLIPBOARD_HIST] ?: "",
      maxSeenClockMs = p[Keys.MAX_SEEN_CLOCK_MS] ?: 0L,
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
}
