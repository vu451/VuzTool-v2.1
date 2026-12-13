package com.example.core.config

import androidx.compose.runtime.Immutable

@Immutable
data class FeatureFlagRule(
  val key: String,
  val enabled: Boolean = true,
  val killSwitch: Boolean = false,
  val minVersionCode: Int = 1,
  val rolloutPct: Int = 100,
  val target: String = "all",
  val region: String = "ALL",
  val description: String = "",
)

@Immutable
data class RemoteConfigState(
  val env: String = "production",
  val configVersion: Long = 0L,
  val issuedAt: Long = 0L,
  val developerModeAllowed: Boolean = true,
  val aiEnabled: Boolean = true,
  val defaultAiModel: String = "gemini-3.5-flash-lite",
  val freeAiDailyQuota: Int = 20,
  val blockedKeywords: List<String> = emptyList(),
  val maintenanceMessage: String = "",
  val featureFlags: Map<String, FeatureFlagRule> = emptyMap(),
  val signatureVerified: Boolean = false,
  val source: String = "SafeDefault",
) {
  companion object {
    val SAFE_DEFAULT = RemoteConfigState()
  }
}
