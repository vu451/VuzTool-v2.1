package com.example.core.config

import com.example.data.local.AppMode
import com.example.data.local.AppPreferences
import com.example.data.model.AppLanguage
import com.example.data.remote.VuzServerClient
import com.example.security.Ed25519Verifier
import com.example.ui.theme.VuzStrings
import kotlinx.coroutines.flow.first
import org.json.JSONObject

object RemoteConfigRepository {

  /**
   * Verifies an Ed25519-signed envelope `{ "payload_b64": "...", "signature_b64": "...", "public_key_hex": "..." }`
   * from `/api/config/remote`, rejecting tampered signatures and older versions (anti-rollback).
   */
  fun verifySignedConfigEnvelope(
    envelopeJson: String,
    trustedPublicKeyHex: String,
    cachedVersion: Long,
    sourceLabel: String = "Remote Signed Config",
  ): Result<RemoteConfigState> = runCatching {
    val outer = JSONObject(envelopeJson)
    val embeddedKey = outer.optString("public_key_hex", "").trim()
    val effectiveKey = trustedPublicKeyHex.trim().ifBlank { embeddedKey }
    require(effectiveKey.length == 64) { "Invalid Ed25519 public key" }
    if (trustedPublicKeyHex.trim().length == 64 && embeddedKey.length == 64) {
      require(trustedPublicKeyHex.trim().equals(embeddedKey, ignoreCase = true)) {
        "Public key mismatch against pinned backend key"
      }
    }
    val payloadJson = Ed25519Verifier.verifySignedJsonEnvelope(envelopeJson, effectiveKey).getOrThrow()
    val parsed = parsePayloadJson(payloadJson, verified = true, source = sourceLabel)
    require(parsed.configVersion >= cachedVersion) {
      "Config rollback blocked (remote v${parsed.configVersion} < cached v$cachedVersion)"
    }
    parsed
  }

  fun parsePayloadJson(
    json: JSONObject,
    verified: Boolean,
    source: String,
  ): RemoteConfigState {
    val kwList = buildList {
      val arr = json.optJSONArray("blocked_keywords")
      if (arr != null) {
        for (i in 0 until arr.length()) {
          val s = arr.optString(i, "").trim()
          if (s.isNotBlank()) add(s)
        }
      }
    }
    val flagsObj = json.optJSONObject("feature_flags")
    val flagsMap = buildMap {
      if (flagsObj != null) {
        flagsObj.keys().forEach { key ->
          val item = flagsObj.optJSONObject(key)
          if (item != null) {
            put(
              key,
              FeatureFlagRule(
                key = key,
                enabled = item.optBoolean("enabled", true),
                killSwitch = item.optBoolean("kill_switch", false),
                minVersionCode = item.optInt("min_version_code", 1).coerceAtLeast(1),
                rolloutPct = item.optInt("rollout_pct", 100).coerceIn(0, 100),
                target = item.optString("target", "all").ifBlank { "all" },
                region = item.optString("region", "ALL").ifBlank { "ALL" },
                description = item.optString("description", ""),
              ),
            )
          }
        }
      }
    }
    return RemoteConfigState(
      env = json.optString("env", "production").ifBlank { "production" },
      configVersion = json.optLong("config_version", 0L).coerceAtLeast(0L),
      issuedAt = json.optLong("issued_at", 0L),
      developerModeAllowed = json.optBoolean("developer_mode_allowed", true),
      aiEnabled = json.optBoolean("ai_enabled", true),
      defaultAiModel = json.optString("default_ai_model", "gemini-3.5-flash-lite").ifBlank { "gemini-3.5-flash-lite" },
      freeAiDailyQuota = json.optInt("free_ai_daily_quota", AppPreferences.FREE_FIREBASE_AI_DAILY_LIMIT).coerceIn(0, 5000),
      blockedKeywords = kwList,
      maintenanceMessage = json.optString("maintenance_message", "").trim(),
      featureFlags = flagsMap,
      signatureVerified = verified,
      source = source,
    )
  }

  fun loadCachedState(
    payloadB64OrEnvelope: String,
    signatureB64: String,
    trustedPublicKeyHex: String,
    cachedVersion: Long,
  ): RemoteConfigState {
    if (payloadB64OrEnvelope.isBlank()) return RemoteConfigState.SAFE_DEFAULT
    if (signatureB64.isNotBlank() && trustedPublicKeyHex.length == 64) {
      val envelope = JSONObject()
        .put("payload_b64", payloadB64OrEnvelope)
        .put("signature_b64", signatureB64)
        .put("public_key_hex", trustedPublicKeyHex)
        .toString()
      verifySignedConfigEnvelope(envelope, trustedPublicKeyHex, 0L, sourceLabel = "Cached Verified")
        .getOrNull()
        ?.let { return it }
    }
    // Fallback decode if trusted key was not pinned yet during offline first run
    return runCatching {
      val raw = Ed25519Verifier.decodeBase64Url(payloadB64OrEnvelope)
      val obj = JSONObject(String(raw, Charsets.UTF_8))
      parsePayloadJson(obj, verified = false, source = "Cached").copy(
        configVersion = maxOf(obj.optLong("config_version", 0L), cachedVersion),
      )
    }.getOrElse { RemoteConfigState.SAFE_DEFAULT }
  }

  suspend fun syncRemoteConfig(
    prefs: AppPreferences,
    serverClient: VuzServerClient,
    backendUrl: String,
    username: String,
  ): Result<RemoteConfigState> {
    val curSettings = prefs.settingsFlow.first()
    var pinnedKey = curSettings.trustedBackendPublicKeyHex.trim()
    if (pinnedKey.length != 64) {
      val probe = serverClient.probeHealth(backendUrl, curSettings.localServerToken)
      if (probe.reachable && probe.ed25519PublicKeyHex.length == 64) {
        pinnedKey = probe.ed25519PublicKeyHex
        prefs.setTrustedBackendPublicKeyHex(pinnedKey)
      }
    }
    val rawEnvelope = serverClient.fetchRemoteConfigJson(
      baseUrl = backendUrl,
      env = "production",
      username = username,
      localSessionToken = curSettings.localServerToken,
    )
      .getOrElse { return Result.failure(it) }
    val verified = verifySignedConfigEnvelope(
      envelopeJson = rawEnvelope,
      trustedPublicKeyHex = pinnedKey,
      cachedVersion = curSettings.remoteConfigVersion,
    ).getOrElse { return Result.failure(it) }

    val outer = JSONObject(rawEnvelope)
    val payloadB64 = outer.optString("payload_b64", "")
    val sigB64 = outer.optString("signature_b64", "")
    val pubHex = pinnedKey.ifBlank { outer.optString("public_key_hex", "") }
    if (pubHex.length == 64 && curSettings.trustedBackendPublicKeyHex.isBlank()) {
      prefs.setTrustedBackendPublicKeyHex(pubHex)
    }
    prefs.saveVerifiedRemoteConfig(
      payloadB64 = payloadB64,
      signatureB64 = sigB64,
      configVersion = verified.configVersion,
      syncedAt = System.currentTimeMillis(),
    )
    if (!verified.developerModeAllowed && curSettings.appMode == AppMode.DEVELOPER) {
      prefs.setAppMode(AppMode.NORMAL)
    }
    return Result.success(verified)
  }

  fun checkAiPromptAllowed(
    config: RemoteConfigState,
    prompt: String,
    language: AppLanguage,
  ): Pair<Boolean, String?> {
    if (!config.aiEnabled) {
      return false to VuzStrings.t(
        language,
        "Trợ lý AI đang tạm dừng theo cấu hình hệ thống. Vui lòng thử lại sau.",
        "AI Assistant is temporarily paused by system policy. Please try again later.",
      )
    }
    val lower = prompt.lowercase()
    val hit = config.blockedKeywords.firstOrNull { kw ->
      kw.isNotBlank() && lower.contains(kw.lowercase())
    }
    if (hit != null) {
      return false to VuzStrings.t(
        language,
        "Câu hỏi chứa từ khóa bị giới hạn theo chính sách an toàn.",
        "Your prompt contains a restricted keyword under safety policy.",
      )
    }
    return true to null
  }
}
