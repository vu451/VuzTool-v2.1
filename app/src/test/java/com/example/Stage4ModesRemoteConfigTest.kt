package com.example

import com.example.core.config.FeatureFlagRule
import com.example.core.config.FeatureGate
import com.example.core.config.RemoteConfigRepository
import com.example.core.config.RemoteConfigState
import com.example.data.local.AppMode
import com.example.data.model.AppLanguage
import com.example.tools.ToolDefinitions
import com.google.crypto.tink.subtle.Ed25519Sign
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage4ModesRemoteConfigTest {

  private fun b64Url(bytes: ByteArray): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

  private fun ByteArray.toHex(): String =
    joinToString("") { "%02x".format(it) }

  private fun signEnvelope(
    keyPair: Ed25519Sign.KeyPair,
    payloadJson: JSONObject,
  ): String {
    val raw = payloadJson.toString().toByteArray(StandardCharsets.UTF_8)
    val sig = Ed25519Sign(keyPair.privateKey).sign(raw)
    return JSONObject()
      .put("payload_b64", b64Url(raw))
      .put("signature_b64", b64Url(sig))
      .put("public_key_hex", keyPair.publicKey.toHex())
      .toString()
  }

  @Test
  fun appMode_defaults_to_normal_when_null_or_unknown() {
    assertEquals(AppMode.NORMAL, AppMode.fromCode(null))
    assertEquals(AppMode.NORMAL, AppMode.fromCode(""))
    assertEquals(AppMode.NORMAL, AppMode.fromCode("unknown_mode"))
    assertEquals(AppMode.DEVELOPER, AppMode.fromCode("developer"))
    assertEquals(AppMode.DEVELOPER, AppMode.fromCode("DEVELOPER"))
  }

  @Test
  fun featureGate_curates_at_most_12_valid_tools_for_normal_mode_and_preserves_74_in_dev_mode() {
    val all = ToolDefinitions.allTools
    assertEquals(74, all.size)
    assertTrue(FeatureGate.NORMAL_MODE_TOOL_IDS.size <= 12)

    val allIds = all.map { it.id }.toSet()
    FeatureGate.NORMAL_MODE_TOOL_IDS.forEach { curatedId ->
      assertTrue("Missing tool ID in registry: $curatedId", curatedId in allIds)
    }

    val normalVisible = FeatureGate.visibleTools(all, AppMode.NORMAL)
    assertTrue(normalVisible.isNotEmpty())
    assertTrue(normalVisible.size <= 12)
    assertEquals(FeatureGate.NORMAL_MODE_TOOL_IDS.size, normalVisible.size)

    val devVisible = FeatureGate.visibleTools(all, AppMode.DEVELOPER)
    assertEquals(74, devVisible.size)
  }

  @Test
  fun remoteConfig_verifies_ed25519_envelope_and_blocks_tampering_and_rollback() {
    val kp = Ed25519Sign.KeyPair.newKeyPair()
    val pubHex = kp.publicKey.toHex()

    val payloadV5 = JSONObject()
      .put("env", "production")
      .put("config_version", 5L)
      .put("issued_at", 1700000000L)
      .put("developer_mode_allowed", false)
      .put("ai_enabled", true)
      .put("default_ai_model", "gemini-2.5-flash")
      .put("free_ai_daily_quota", 15)
      .put("blocked_keywords", JSONArray(listOf("forbidden_secret", "exploit_payload")))
      .put("maintenance_message", "Scheduled update tonight")
      .put(
        "feature_flags",
        JSONObject().put(
          "developer_mode_unlock",
          JSONObject()
            .put("enabled", true)
            .put("kill_switch", false)
            .put("min_version_code", 1)
            .put("rollout_pct", 100)
            .put("target", "all")
            .put("region", "ALL"),
        ),
      )

    val envelopeV5 = signEnvelope(kp, payloadV5)
    val verified = RemoteConfigRepository.verifySignedConfigEnvelope(
      envelopeJson = envelopeV5,
      trustedPublicKeyHex = pubHex,
      cachedVersion = 4L,
    )
    assertTrue(verified.isSuccess)
    val state = verified.getOrThrow()
    assertTrue(state.signatureVerified)
    assertEquals(5L, state.configVersion)
    assertFalse(state.developerModeAllowed)
    assertEquals(15, state.freeAiDailyQuota)
    assertEquals("Scheduled update tonight", state.maintenanceMessage)
    assertEquals(listOf("forbidden_secret", "exploit_payload"), state.blockedKeywords)

    // Tampered payload_b64 must fail cryptographic verification
    val tampered = JSONObject(envelopeV5).apply {
      val altered = JSONObject(payloadV5.toString()).put("free_ai_daily_quota", 9999)
      put("payload_b64", b64Url(altered.toString().toByteArray(StandardCharsets.UTF_8)))
    }.toString()
    assertTrue(
      RemoteConfigRepository.verifySignedConfigEnvelope(
        envelopeJson = tampered,
        trustedPublicKeyHex = pubHex,
        cachedVersion = 0L,
      ).isFailure,
    )

    // Rollback (remote v5 < cached v6) must be rejected
    val rollbackResult = RemoteConfigRepository.verifySignedConfigEnvelope(
      envelopeJson = envelopeV5,
      trustedPublicKeyHex = pubHex,
      cachedVersion = 6L,
    )
    assertTrue(rollbackResult.isFailure)
    assertTrue(rollbackResult.exceptionOrNull()?.message?.contains("rollback", ignoreCase = true) == true)

    // Mismatched pinned key must fail
    val wrongKp = Ed25519Sign.KeyPair.newKeyPair()
    assertTrue(
      RemoteConfigRepository.verifySignedConfigEnvelope(
        envelopeJson = envelopeV5,
        trustedPublicKeyHex = wrongKp.publicKey.toHex(),
        cachedVersion = 0L,
      ).isFailure,
    )
  }

  @Test
  fun featureGate_enforces_killSwitch_minVersion_target_region_and_deterministic_rollout() {
    val cfg = RemoteConfigState(
      developerModeAllowed = true,
      featureFlags = mapOf(
        "killed_flag" to FeatureFlagRule("killed_flag", enabled = true, killSwitch = true),
        "min_ver_flag" to FeatureFlagRule("min_ver_flag", enabled = true, minVersionCode = 50),
        "pro_only" to FeatureFlagRule("pro_only", enabled = true, target = "pro"),
        "direct_only" to FeatureFlagRule("direct_only", enabled = true, target = "direct"),
        "store_only" to FeatureFlagRule("store_only", enabled = true, target = "store"),
        "vn_only" to FeatureFlagRule("vn_only", enabled = true, region = "VN"),
        "canary_half" to FeatureFlagRule("canary_half", enabled = true, rolloutPct = 50),
        "developer_mode_unlock" to FeatureFlagRule("developer_mode_unlock", enabled = true, killSwitch = false),
      ),
    )

    assertFalse(FeatureGate.isFlagEnabled(cfg, "killed_flag", 100L, true, "direct"))
    assertFalse(FeatureGate.isFlagEnabled(cfg, "min_ver_flag", 49L, true, "direct"))
    assertTrue(FeatureGate.isFlagEnabled(cfg, "min_ver_flag", 50L, true, "direct"))
    assertFalse(FeatureGate.isFlagEnabled(cfg, "pro_only", 10L, false, "direct"))
    assertTrue(FeatureGate.isFlagEnabled(cfg, "pro_only", 10L, true, "direct"))
    assertTrue(FeatureGate.isFlagEnabled(cfg, "direct_only", 10L, false, "direct"))
    assertFalse(FeatureGate.isFlagEnabled(cfg, "direct_only", 10L, false, "store"))
    assertTrue(FeatureGate.isFlagEnabled(cfg, "store_only", 10L, false, "store"))
    assertFalse(FeatureGate.isFlagEnabled(cfg, "vn_only", 10L, false, "direct", region = "US"))
    assertTrue(FeatureGate.isFlagEnabled(cfg, "vn_only", 10L, false, "direct", region = "VN"))

    val bucketA1 = FeatureGate.rolloutBucket("user_alpha", "canary_half")
    val bucketA2 = FeatureGate.rolloutBucket("user_alpha", "canary_half")
    assertEquals(bucketA1, bucketA2)
    assertTrue(bucketA1 in 0..99)
    assertEquals(
      bucketA1 < 50,
      FeatureGate.isFlagEnabled(cfg, "canary_half", 10L, false, "direct", rolloutSeed = "user_alpha"),
    )

    assertTrue(FeatureGate.canUnlockDeveloperMode(cfg, 10L, false, "direct", "user_alpha"))
    val lockedByPolicy = cfg.copy(developerModeAllowed = false)
    assertFalse(FeatureGate.canUnlockDeveloperMode(lockedByPolicy, 10L, true, "direct", "user_alpha"))
    val lockedByFlag = cfg.copy(
      featureFlags = cfg.featureFlags + ("developer_mode_unlock" to FeatureFlagRule("developer_mode_unlock", killSwitch = true)),
    )
    assertFalse(FeatureGate.canUnlockDeveloperMode(lockedByFlag, 10L, true, "direct", "user_alpha"))
  }

  @Test
  fun remoteConfig_checkAiPromptAllowed_blocks_paused_ai_and_restricted_keywords() {
    val paused = RemoteConfigState(aiEnabled = false)
    val resPaused = RemoteConfigRepository.checkAiPromptAllowed(paused, "Hello", AppLanguage.EN)
    assertFalse(resPaused.first)
    assertNotNull(resPaused.second)

    val withKeywords = RemoteConfigState(
      aiEnabled = true,
      blockedKeywords = listOf("bad_token", "bypass_check"),
    )
    val resBlocked = RemoteConfigRepository.checkAiPromptAllowed(withKeywords, "Please use BAD_TOKEN now", AppLanguage.VI)
    assertFalse(resBlocked.first)
    assertNotNull(resBlocked.second)

    val resAllowed = RemoteConfigRepository.checkAiPromptAllowed(withKeywords, "Summarize my day", AppLanguage.EN)
    assertTrue(resAllowed.first)
    assertNull(resAllowed.second)
  }
}
