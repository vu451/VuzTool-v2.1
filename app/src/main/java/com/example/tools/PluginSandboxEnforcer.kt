package com.example.tools

import com.example.data.local.AuditLogEntity
import com.example.data.local.PluginEntity
import com.example.data.local.PluginGrantDao
import com.example.data.local.PluginGrantEntity
import com.example.data.local.SystemDao
import com.example.data.model.RiskLevel
import com.example.security.Ed25519Verifier
import org.json.JSONArray
import org.json.JSONObject

enum class PluginCapability(
  val code: String,
  val risk: RiskLevel,
  val labelVi: String,
  val labelEn: String,
  val descVi: String,
  val descEn: String,
) {
  NETWORK(
    code = "NETWORK",
    risk = RiskLevel.MEDIUM,
    labelVi = "Truy cập mạng (HTTPS)",
    labelEn = "Network Access (HTTPS)",
    descVi = "Cho phép plugin gửi yêu cầu HTTPS hoặc webhook ra ngoài.",
    descEn = "Allows the plugin to make outbound HTTPS or webhook requests.",
  ),
  FILESYSTEM(
    code = "FILESYSTEM",
    risk = RiskLevel.HIGH,
    labelVi = "Hệ thống tệp",
    labelEn = "Filesystem Access",
    descVi = "Cho phép plugin đọc/ghi tệp trong không gian làm việc.",
    descEn = "Allows the plugin to read/write files in the workspace.",
  ),
  TERMUX(
    code = "TERMUX",
    risk = RiskLevel.HIGH,
    labelVi = "Cầu nối Termux",
    labelEn = "Termux Bridge",
    descVi = "Cho phép plugin gửi lệnh tới môi trường Termux.",
    descEn = "Allows the plugin to dispatch commands to Termux.",
  ),
  OVERLAY(
    code = "OVERLAY",
    risk = RiskLevel.HIGH,
    labelVi = "Lớp phủ màn hình (Overlay)",
    labelEn = "Screen Overlay",
    descVi = "Cho phép plugin hiển thị cửa sổ nổi trên màn hình.",
    descEn = "Allows the plugin to display floating HUD overlays.",
  );

  companion object {
    fun fromCode(raw: String): PluginCapability? {
      return when (raw.trim().uppercase()) {
        "NETWORK", "INTERNET" -> NETWORK
        "FILESYSTEM", "FILE", "STORAGE" -> FILESYSTEM
        "TERMUX" -> TERMUX
        "OVERLAY", "SYSTEM_ALERT_WINDOW" -> OVERLAY
        else -> null
      }
    }

    fun parseCsv(csv: String): Set<PluginCapability> {
      if (csv.isBlank()) return emptySet()
      return csv.split(",").mapNotNull { fromCode(it) }.toSet()
    }

    fun toCsv(caps: Collection<PluginCapability>): String =
      caps.map { it.code }.distinct().sorted().joinToString(",")
  }
}

data class SignedPluginManifest(
  val id: String,
  val name: String,
  val version: String,
  val pluginType: VuzPluginType,
  val capabilities: Set<PluginCapability>,
  val workflowJson: String,
)

data class SandboxCheckResult(
  val allowed: Boolean,
  val reason: String,
)

/**
 * Verifies Ed25519-signed capability manifests and enforces runtime capability checks
 * against both the plugin's declared manifest and user-approved per-version grants.
 */
object PluginSandboxEnforcer {

  fun requiredCapabilityForAction(action: String): PluginCapability? {
    return when (action.trim().lowercase()) {
      "http_get_status", "http_get_json_pick", "http_headers_audit", "webhook_post_json", "open_sandbox_webapp" ->
        PluginCapability.NETWORK
      "file_read", "file_write", "apk_install" ->
        PluginCapability.FILESYSTEM
      "termux_run", "termux_command" ->
        PluginCapability.TERMUX
      "overlay_show", "floating_hud" ->
        PluginCapability.OVERLAY
      else -> null
    }
  }

  /**
   * Verifies a standalone Ed25519-signed plugin manifest envelope.
   * Because `capabilities` is inside the signed canonical JSON payload, any tampering
   * with the capability list invalidates the Ed25519 signature.
   */
  fun verifySignedManifestEnvelope(
    envelopeJson: String,
    publicKeyHex: String = SignedPluginManager.DEFAULT_CATALOG_PUBLIC_KEY_HEX,
  ): Result<SignedPluginManifest> {
    return Ed25519Verifier.verifySignedJsonEnvelope(envelopeJson, publicKeyHex).mapCatching { obj ->
      val id = obj.optString("id", "").trim()
      require(id.isNotBlank()) { "Plugin manifest missing id" }
      val version = obj.optString("version", "1.0.0").trim()
      val capsArr = obj.optJSONArray("capabilities") ?: obj.optJSONArray("permissions") ?: JSONArray()
      val caps = buildSet {
        for (i in 0 until capsArr.length()) {
          PluginCapability.fromCode(capsArr.optString(i, ""))?.let { add(it) }
        }
      }
      SignedPluginManifest(
        id = id,
        name = obj.optString("name", id),
        version = version,
        pluginType = VuzPluginType.fromCode(obj.optString("plugin_type", "DECLARATIVE")),
        capabilities = caps,
        workflowJson = obj.optString("manifest_json", obj.optString("workflow_json", "{}")),
      )
    }
  }

  /**
   * Enforces that [plugin] is trusted, enabled, not revoked, declares [required],
   * and (when [grantDao] is provided) has a matching user-approved grant for [plugin.version].
   */
  suspend fun checkAndEnforce(
    plugin: PluginEntity,
    required: PluginCapability?,
    grantDao: PluginGrantDao? = null,
    systemDao: SystemDao? = null,
    actor: String = "plugin:${plugin.id}",
  ): SandboxCheckResult {
    if (plugin.isRevoked || plugin.status.equals("REVOKED", ignoreCase = true)) {
      logDenied(systemDao, actor, plugin.id, "Plugin is revoked")
      return SandboxCheckResult(false, "Plugin '${plugin.id}' has been revoked.")
    }
    if (!plugin.isTrusted || !plugin.isEnabled) {
      logDenied(systemDao, actor, plugin.id, "Plugin is not trusted/enabled")
      return SandboxCheckResult(false, "Plugin '${plugin.id}' must be trusted and enabled.")
    }
    if (required == null) {
      return SandboxCheckResult(true, "No restricted capability required.")
    }

    val declared = PluginCapability.parseCsv(plugin.permissionsCsv)
    if (required !in declared) {
      val msg = "Blocked undeclared capability ${required.code} for plugin '${plugin.id}' (declared: ${declared.map { it.code }})"
      logDenied(systemDao, actor, "${plugin.id}:${required.code}", msg)
      return SandboxCheckResult(false, msg)
    }

    if (grantDao != null) {
      val grant = grantDao.findGrant(plugin.id, plugin.version)
      val granted = grant?.let { PluginCapability.parseCsv(it.grantedCapabilitiesCsv) } ?: emptySet()
      if (required !in granted) {
        val msg = "Blocked unapproved capability ${required.code} for plugin '${plugin.id}' v${plugin.version}"
        logDenied(systemDao, actor, "${plugin.id}:${required.code}", msg)
        return SandboxCheckResult(false, msg)
      }
    }

    return SandboxCheckResult(true, "Capability ${required.code} granted.")
  }

  suspend fun saveGrant(
    grantDao: PluginGrantDao,
    plugin: PluginEntity,
    capabilities: Set<PluginCapability>,
    approvedBy: String,
  ) {
    grantDao.upsertGrant(
      PluginGrantEntity(
        pluginId = plugin.id,
        version = plugin.version,
        grantedCapabilitiesCsv = PluginCapability.toCsv(capabilities),
        approvedAt = System.currentTimeMillis(),
        approvedBy = approvedBy,
      )
    )
  }

  private suspend fun logDenied(systemDao: SystemDao?, actor: String, target: String, details: String) {
    systemDao?.insertAuditLog(
      AuditLogEntity(
        actor = actor,
        action = "plugin.sandbox_denied",
        target = target,
        details = details,
        severity = "ALERT",
      )
    )
  }
}
