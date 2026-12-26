package com.example.core.security

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.security.CryptoVault
import kotlinx.coroutines.flow.first
import java.net.URI

private val Context.accessKeyPrefs by preferencesDataStore(name = "vuz_access_keys_24h")

enum class AccessKeyTier(val code: String) {
  STANDARD("standard"),
  PRO("pro"),
  ;

  companion object {
    fun fromCode(code: String?): AccessKeyTier =
      if (code.equals("pro", ignoreCase = true)) PRO else STANDARD
  }
}

data class AccessKeyConfig(
  val verifyServerUrl: String = "",
  val standardLink4mUrl: String = "",
  val proLink4mUrl: String = "",
  val gateEnabled: Boolean = false,
) {
  val isServerConfigured: Boolean
    get() = AccessKeyStore.isSafeHttpsUrl(verifyServerUrl)

  val isStandardLinkConfigured: Boolean
    get() = AccessKeyStore.isSafeHttpsUrl(standardLink4mUrl)

  val isProLinkConfigured: Boolean
    get() = AccessKeyStore.isSafeHttpsUrl(proLink4mUrl)

  val isGateFullyConfigured: Boolean
    get() = gateEnabled && isServerConfigured && isStandardLinkConfigured
}

data class AccessKeyGrant(
  val tier: AccessKeyTier,
  val cycleId: String = "",
  val activatedAtMs: Long = 0L,
  val expiresAtMs: Long = 0L,
  val keyHint: String = "",
) {
  fun isActive(nowMs: Long, maxSeenClockMs: Long): Boolean {
    if (expiresAtMs <= 0L) return false
    // Clock rollback protection (allow 60s skew)
    if (maxSeenClockMs > 0L && nowMs + AccessKeyStore.CLOCK_SKEW_TOLERANCE_MS < maxSeenClockMs) {
      return false
    }
    return nowMs < expiresAtMs
  }

  fun remainingMs(nowMs: Long, maxSeenClockMs: Long): Long {
    if (!isActive(nowMs, maxSeenClockMs)) return 0L
    return (expiresAtMs - nowMs).coerceAtLeast(0L)
  }
}

data class AccessKeySnapshot(
  val config: AccessKeyConfig = AccessKeyConfig(),
  val standardGrant: AccessKeyGrant? = null,
  val proGrant: AccessKeyGrant? = null,
  val maxSeenClockMs: Long = 0L,
)

/**
 * Encrypted AES-GCM storage for Link4m 24h access key grants & configuration.
 * Never persists raw keys in plaintext or editable boolean unlock flags.
 */
class AccessKeyStore(private val context: Context) {

  companion object {
    const val KEY_TTL_MS = 24L * 60L * 60L * 1000L
    const val CLOCK_SKEW_TOLERANCE_MS = 60_000L

    private val KEY_VERIFY_URL = stringPreferencesKey("verify_server_url")
    private val KEY_STD_LINK = stringPreferencesKey("std_link4m_url")
    private val KEY_PRO_LINK = stringPreferencesKey("pro_link4m_url")
    private val KEY_GATE_ENABLED = booleanPreferencesKey("gate_enabled")

    private val KEY_STD_ENC = stringPreferencesKey("std_grant_enc")
    private val KEY_PRO_ENC = stringPreferencesKey("pro_grant_enc")
    private val KEY_MAX_CLOCK = longPreferencesKey("max_seen_clock_ms")

    private val allowedTestHosts = setOf("127.0.0.1", "localhost")

    fun isSafeHttpsUrl(rawUrl: String, allowLoopbackHttp: Boolean = false): Boolean {
      val clean = rawUrl.trim()
      if (clean.isEmpty() || clean.length > 512) return false
      return runCatching {
        val uri = URI(clean)
        val scheme = uri.scheme?.lowercase() ?: return@runCatching false
        val host = uri.host?.lowercase() ?: return@runCatching false
        if (host.isBlank() || uri.userInfo != null) return@runCatching false
        when (scheme) {
          "https" -> true
          "http" -> allowLoopbackHttp && host in allowedTestHosts
          else -> false
        }
      }.getOrDefault(false)
    }

    fun redactKey(rawKey: String): String {
      val clean = rawKey.trim()
      if (clean.length <= 4) return "****"
      return "****-${clean.takeLast(4).uppercase()}"
    }

    private fun serializeGrant(g: AccessKeyGrant): String =
      listOf(
        g.tier.code,
        g.cycleId.replace("|", ""),
        g.activatedAtMs.toString(),
        g.expiresAtMs.toString(),
        g.keyHint.replace("|", ""),
      ).joinToString("|")

    private fun deserializeGrant(raw: String): AccessKeyGrant? {
      if (raw.isBlank()) return null
      val parts = raw.split("|")
      if (parts.size < 5) return null
      val activated = parts[2].toLongOrNull() ?: return null
      val expires = parts[3].toLongOrNull() ?: return null
      return AccessKeyGrant(
        tier = AccessKeyTier.fromCode(parts[0]),
        cycleId = parts[1],
        activatedAtMs = activated,
        expiresAtMs = expires,
        keyHint = parts[4],
      )
    }
  }

  suspend fun loadSnapshot(): AccessKeySnapshot {
    val p = context.accessKeyPrefs.data.first()
    val stdRaw = p[KEY_STD_ENC]?.let { runCatching { CryptoVault.decryptSecret(it) }.getOrNull() }.orEmpty()
    val proRaw = p[KEY_PRO_ENC]?.let { runCatching { CryptoVault.decryptSecret(it) }.getOrNull() }.orEmpty()
    return AccessKeySnapshot(
      config = AccessKeyConfig(
        verifyServerUrl = p[KEY_VERIFY_URL].orEmpty(),
        standardLink4mUrl = p[KEY_STD_LINK].orEmpty(),
        proLink4mUrl = p[KEY_PRO_LINK].orEmpty(),
        gateEnabled = p[KEY_GATE_ENABLED] ?: false,
      ),
      standardGrant = deserializeGrant(stdRaw),
      proGrant = deserializeGrant(proRaw),
      maxSeenClockMs = p[KEY_MAX_CLOCK] ?: 0L,
    )
  }

  suspend fun saveConfig(config: AccessKeyConfig): Result<Unit> {
    val srv = config.verifyServerUrl.trim().trimEnd('/')
    val stdLink = config.standardLink4mUrl.trim()
    val proLink = config.proLink4mUrl.trim()
    if (srv.isNotEmpty() && !isSafeHttpsUrl(srv)) {
      return Result.failure(IllegalArgumentException("Server URL phải bắt đầu bằng https://"))
    }
    if (stdLink.isNotEmpty() && !isSafeHttpsUrl(stdLink)) {
      return Result.failure(IllegalArgumentException("Link4m thường phải bắt đầu bằng https://"))
    }
    if (proLink.isNotEmpty() && !isSafeHttpsUrl(proLink)) {
      return Result.failure(IllegalArgumentException("Link4m Pro phải bắt đầu bằng https://"))
    }
    context.accessKeyPrefs.edit { p ->
      p[KEY_VERIFY_URL] = srv
      p[KEY_STD_LINK] = stdLink
      p[KEY_PRO_LINK] = proLink
      p[KEY_GATE_ENABLED] = config.gateEnabled
    }
    return Result.success(Unit)
  }

  suspend fun saveGrant(grant: AccessKeyGrant, nowMs: Long = System.currentTimeMillis()) {
    val safeExpires = grant.expiresAtMs.coerceAtMost(nowMs + KEY_TTL_MS + CLOCK_SKEW_TOLERANCE_MS)
    val clamped = grant.copy(expiresAtMs = safeExpires)
    val encrypted = CryptoVault.encryptSecret(serializeGrant(clamped))
    context.accessKeyPrefs.edit { p ->
      when (clamped.tier) {
        AccessKeyTier.STANDARD -> p[KEY_STD_ENC] = encrypted
        AccessKeyTier.PRO -> p[KEY_PRO_ENC] = encrypted
      }
      val prevMax = p[KEY_MAX_CLOCK] ?: 0L
      if (nowMs > prevMax) p[KEY_MAX_CLOCK] = nowMs
    }
  }

  suspend fun recordClock(nowMs: Long = System.currentTimeMillis()) {
    context.accessKeyPrefs.edit { p ->
      val prev = p[KEY_MAX_CLOCK] ?: 0L
      if (nowMs > prev) p[KEY_MAX_CLOCK] = nowMs
    }
  }

  suspend fun clearGrant(tier: AccessKeyTier) {
    context.accessKeyPrefs.edit { p ->
      when (tier) {
        AccessKeyTier.STANDARD -> p.remove(KEY_STD_ENC)
        AccessKeyTier.PRO -> p.remove(KEY_PRO_ENC)
      }
    }
  }

  suspend fun clearAllForTest() {
    context.accessKeyPrefs.edit { it.clear() }
  }
}
