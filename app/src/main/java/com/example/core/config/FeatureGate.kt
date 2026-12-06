package com.example.core.config

import com.example.data.local.AppMode
import com.example.data.model.ToolDefinition
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Runtime feature gating combining local AppMode (Normal vs Developer),
 * Ed25519-verified RemoteConfigState, kill switches, version floors, targeting, and SHA-256 rollout %.
 */
object FeatureGate {
  /**
   * Everyday tools curated for Normal Mode (strictly <= 12, free of dev/root/VPN jargon).
   * Every ID is verified against ToolDefinitions.allTools.
   */
  val NORMAL_MODE_TOOL_IDS: Set<String> = setOf(
    "sys_device_info",
    "sys_battery_health",
    "sys_storage_analyzer",
    "net_connectivity_state",
    "net_public_ip",
    "priv_random_password",
    "sec_password_audit",
    "priv_redact_pii",
    "file_text_stats",
    "dev_epoch_converter",
  )

  fun visibleTools(allTools: List<ToolDefinition>, mode: AppMode): List<ToolDefinition> {
    if (mode == AppMode.DEVELOPER) return allTools
    return allTools.filter { it.id in NORMAL_MODE_TOOL_IDS }
  }

  fun rolloutBucket(seed: String, flagKey: String): Int {
    val input = "${seed.ifBlank { "guest" }}:$flagKey"
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
    val unsigned = ((digest[0].toInt() and 0xFF) shl 8) or (digest[1].toInt() and 0xFF)
    return unsigned % 100
  }

  fun isFlagEnabled(
    config: RemoteConfigState,
    flagKey: String,
    versionCode: Long,
    isProUser: Boolean,
    distributionChannel: String,
    region: String = "VN",
    rolloutSeed: String = "",
    defaultWhenMissing: Boolean = true,
  ): Boolean {
    val rule = config.featureFlags[flagKey] ?: return defaultWhenMissing
    if (rule.killSwitch || !rule.enabled) return false
    if (versionCode > 0L && versionCode < rule.minVersionCode.toLong()) return false

    val target = rule.target.trim().lowercase()
    val targetMatches = when (target) {
      "", "all" -> true
      "pro" -> isProUser
      "free" -> !isProUser
      "direct" -> distributionChannel.equals("direct", ignoreCase = true)
      "store" -> distributionChannel.equals("store", ignoreCase = true)
      else -> true
    }
    if (!targetMatches) return false

    val ruleRegion = rule.region.trim().uppercase()
    if (ruleRegion.isNotEmpty() && ruleRegion != "ALL" && !ruleRegion.equals(region, ignoreCase = true)) {
      return false
    }

    val pct = rule.rolloutPct.coerceIn(0, 100)
    if (pct >= 100) return true
    if (pct <= 0) return false
    return rolloutBucket(rolloutSeed, flagKey) < pct
  }

  fun canUnlockDeveloperMode(
    config: RemoteConfigState,
    versionCode: Long,
    isProUser: Boolean,
    distributionChannel: String,
    rolloutSeed: String,
  ): Boolean {
    if (!config.developerModeAllowed) return false
    return isFlagEnabled(
      config = config,
      flagKey = "developer_mode_unlock",
      versionCode = versionCode,
      isProUser = isProUser,
      distributionChannel = distributionChannel,
      rolloutSeed = rolloutSeed,
      defaultWhenMissing = true,
    )
  }

  fun isAgentModeEnabled(
    config: RemoteConfigState,
    versionCode: Long,
    isProUser: Boolean,
    distributionChannel: String,
    rolloutSeed: String = "",
    proTierOverride: Boolean? = null,
  ): Boolean {
    val effectivePro = proTierOverride ?: isProUser
    return effectivePro && isFlagEnabled(
      config = config,
      flagKey = "agent_mode_enabled",
      versionCode = versionCode,
      isProUser = effectivePro,
      distributionChannel = distributionChannel,
      rolloutSeed = rolloutSeed,
      defaultWhenMissing = true,
    )
  }
}
