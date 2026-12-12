package com.example.data.repo

import android.content.Context
import android.net.Uri
import com.example.core.security.SecureByokStore
import com.example.data.local.AppPreferences
import com.example.data.local.PluginEntity
import com.example.data.local.VuzDatabase
import com.example.data.model.AuthSessionState
import com.example.data.remote.VuzServerClient
import com.example.security.CryptoVault
import com.example.tools.ModBackupRecord
import com.example.tools.ModHubManager
import com.example.tools.PluginStorePack
import com.example.tools.SignedCatalogPlugin
import com.example.tools.SignedPluginManager
import com.example.tools.VuzPkgInspectResult
import com.example.tools.VuzPkgManager
import com.example.tools.VuzPkgTrustTier
import com.example.tools.VuzPluginType
import kotlinx.coroutines.flow.first
import org.json.JSONObject

class RepositoryPluginOtaHelper(
  private val context: Context,
  private val db: VuzDatabase,
  private val prefs: AppPreferences,
  private val byokStore: SecureByokStore,
  private val serverClient: VuzServerClient,
  private val deviceId: String,
  private val auditFn: suspend (actor: String, action: String, target: String, details: String, severity: String) -> Unit,
  private val withAutoRefreshFn: suspend (baseUrl: String, initialAccess: String, deviceSecret: String, call: suspend (String) -> Result<JSONObject>) -> Result<JSONObject>,
) {

  suspend fun installPlugin(
    actor: AuthSessionState,
    id: String,
    name: String,
    desc: String,
    workflowJson: String,
  ): Result<Unit> {
    val cleanId = id.trim().lowercase().replace(Regex("[^a-z0-9._-]"), "_")
    if (cleanId.isBlank() || name.isBlank()) {
      return Result.failure(IllegalArgumentException("Plugin ID and name required"))
    }
    val sha = CryptoVault.sha256Hex(workflowJson)
    db.systemDao().upsertPlugin(
      PluginEntity(
        id = cleanId,
        name = name.trim(),
        version = "1.0.0",
        description = desc.trim(),
        author = actor.username,
        category = "custom",
        sha256 = sha,
        workflowJson = workflowJson,
        isTrusted = false,
        isEnabled = false,
      )
    )
    auditFn(actor.username, "plugin.install", cleanId, "SHA256=${sha.take(12)} (untrusted)", "INFO")
    return Result.success(Unit)
  }

  suspend fun setPluginTrust(actor: AuthSessionState, plugin: PluginEntity, trust: Boolean): Result<Unit> {
    val actualHash = CryptoVault.sha256Hex(plugin.workflowJson)
    if (actualHash != plugin.sha256) {
      auditFn(actor.username, "plugin.hash_mismatch", plugin.id, "Integrity mismatch!", "ALERT")
      return Result.failure(SecurityException("Plugin đã bị sửa đổi (SHA-256 mismatch)."))
    }
    db.systemDao().upsertPlugin(plugin.copy(isTrusted = trust, isEnabled = trust))
    auditFn(actor.username, if (trust) "plugin.trust" else "plugin.untrust", plugin.id, "SHA256 verified", "INFO")
    return Result.success(Unit)
  }

  suspend fun installPluginStorePack(actor: AuthSessionState, pack: PluginStorePack): Result<Unit> {
    val sha = CryptoVault.sha256Hex(pack.workflowJson)
    db.systemDao().upsertPlugin(
      PluginEntity(
        id = pack.id,
        name = pack.nameVi,
        version = pack.version,
        description = pack.descriptionVi,
        author = pack.author,
        category = pack.category,
        sha256 = sha,
        workflowJson = pack.workflowJson,
        isTrusted = true,
        isEnabled = true,
      )
    )
    auditFn(actor.username, "plugin.store_install", pack.id, "SHA256=${sha.take(12)}", "INFO")
    return Result.success(Unit)
  }

  suspend fun installSignedCatalogPlugin(
    actor: AuthSessionState,
    item: SignedCatalogPlugin,
  ): Result<PluginEntity> {
    if (item.id.isBlank()) return Result.failure(IllegalArgumentException("Plugin ID không hợp lệ."))
    val existing = db.systemDao().findPlugin(item.id)
    if (existing != null && VuzServerClient.compareVersions(item.version, existing.version) < 0) {
      return Result.failure(SecurityException("Chặn hạ cấp plugin: v${item.version} < v${existing.version}"))
    }
    val entity = SignedPluginManager.toPluginEntity(item, existing)
    db.systemDao().upsertPlugin(entity)
    if (item.pluginType == VuzPluginType.THEME) {
      prefs.setSelectedThemePackId(item.themePackId)
    }
    auditFn(actor.username, "plugin.signed_install", item.id, "Type=${item.pluginType.code}, v=${item.version}", "INFO")
    recordPluginInstallHitBestEffort(item.id)
    return Result.success(entity)
  }

  fun inspectVuzPkgUri(uri: Uri): Result<VuzPkgInspectResult> =
    VuzPkgManager.parseAndInspectUri(context, uri)

  suspend fun installInspectedVuzPkg(
    actor: AuthSessionState,
    inspect: VuzPkgInspectResult,
    userConfirmedUnverified: Boolean,
  ): Result<PluginEntity> {
    val existing = db.systemDao().findPlugin(inspect.manifest.id)
    val built = VuzPkgManager.installToStorageAndBuildEntity(
      filesDir = context.filesDir,
      inspect = inspect,
      existing = existing,
      userConfirmedUnverified = userConfirmedUnverified,
    )
    built.onFailure { err ->
      auditFn(actor.username, "vuzpkg.install_blocked", inspect.manifest.id, err.message.orEmpty().take(180), "ALERT")
    }
    val entity = built.getOrElse { return Result.failure(it) }
    db.systemDao().upsertPlugin(entity)
    val sev = if (inspect.trustTier == VuzPkgTrustTier.UNVERIFIED) "WARN" else "INFO"
    auditFn(
      actor.username,
      "vuzpkg.install",
      entity.id,
      "v=${entity.version}, tier=${inspect.trustTier.code}, files=${inspect.manifest.files.size}",
      sev,
    )
    return Result.success(entity)
  }

  suspend fun rollbackPlugin(actor: AuthSessionState, plugin: PluginEntity): Result<Unit> {
    if (plugin.previousVersion.isBlank() || plugin.previousWorkflowJson.isBlank()) {
      return Result.failure(IllegalStateException("Chưa có phiên bản trước đó để khôi phục (rollback)."))
    }
    val restoredSha = CryptoVault.sha256Hex(plugin.previousWorkflowJson)
    db.systemDao().upsertPlugin(
      plugin.copy(
        version = plugin.previousVersion,
        workflowJson = plugin.previousWorkflowJson,
        sha256 = restoredSha,
        previousVersion = "",
        previousWorkflowJson = "",
        status = "ROLLED_BACK",
        isRevoked = false,
      )
    )
    auditFn(actor.username, "plugin.rollback", plugin.id, "Restored v${plugin.previousVersion}", "INFO")
    return Result.success(Unit)
  }

  suspend fun applyPluginKillSwitch(revokedIds: Set<String>) {
    if (revokedIds.isEmpty()) return
    val current = db.systemDao().observePlugins().first()
    current.filter { it.id in revokedIds && !it.isRevoked }.forEach { p ->
      db.systemDao().upsertPlugin(
        p.copy(isRevoked = true, isEnabled = false, isTrusted = false, status = "REVOKED")
      )
      auditFn("system", "plugin.kill_switch", p.id, "Revoked by signed catalog", "ALERT")
    }
  }

  suspend fun deletePlugin(actor: AuthSessionState, pluginId: String) {
    VuzPkgManager.deletePackageStorage(context.filesDir, pluginId)
    db.systemDao().deletePlugin(pluginId)
    auditFn(actor.username, "plugin.delete", pluginId, "Removed plugin & storage", "INFO")
  }

  suspend fun submitCommunityPlugin(
    actor: AuthSessionState,
    id: String,
    name: String,
    version: String,
    description: String,
    category: String,
    pluginType: String,
    licenseType: String,
    sourceUrl: String,
    manifestJson: String,
    permissions: List<String>,
  ): Result<JSONObject> {
    val validation = ModHubManager.validateModSubmission(
      name = name,
      license = licenseType,
      sourceUrl = sourceUrl,
      payloadText = "$description\n$manifestJson",
      fileNameHint = id,
    )
    if (!validation.valid) {
      auditFn(actor.username, "community_plugin.rejected", id, validation.reasonEn, "WARN")
      return Result.failure(SecurityException(validation.reasonVi))
    }
    val baseUrl = prefs.settingsFlow.first().backendUrl.trimEnd('/')
    val accessToken = byokStore.getBackendAccessToken()
    val deviceSecret = byokStore.getBackendDeviceSecret()
    if (baseUrl.isBlank() || accessToken.isBlank()) {
      return Result.failure(IllegalStateException("Vui lòng liên kết tài khoản Backend trong Hồ sơ để gửi gói cộng đồng."))
    }
    val res = withAutoRefreshFn(baseUrl, accessToken, deviceSecret) { tok ->
      serverClient.submitCommunityPlugin(
        baseUrl = baseUrl,
        accessToken = tok,
        deviceSecret = deviceSecret.ifBlank { null },
        deviceId = deviceId,
        id = id,
        name = name,
        version = version,
        description = description,
        category = category,
        pluginType = pluginType,
        licenseType = licenseType,
        sourceUrl = sourceUrl,
        manifestJson = manifestJson,
        permissions = permissions,
      )
    }
    res.onSuccess {
      auditFn(actor.username, "community_plugin.submit", id, "v=$version, license=$licenseType", "INFO")
    }
    return res
  }

  suspend fun rateCatalogPlugin(
    actor: AuthSessionState,
    pluginId: String,
    rating: Int,
    comment: String,
  ): Result<JSONObject> {
    val baseUrl = prefs.settingsFlow.first().backendUrl.trimEnd('/')
    val accessToken = byokStore.getBackendAccessToken()
    val deviceSecret = byokStore.getBackendDeviceSecret()
    if (baseUrl.isBlank() || accessToken.isBlank()) {
      return Result.failure(IllegalStateException("Cần đăng nhập Backend để đánh giá plugin."))
    }
    val res = withAutoRefreshFn(baseUrl, accessToken, deviceSecret) { tok ->
      serverClient.ratePlugin(baseUrl, tok, deviceSecret.ifBlank { null }, deviceId, pluginId, rating, comment)
    }
    res.onSuccess {
      auditFn(actor.username, "community_plugin.rate", pluginId, "stars=$rating", "INFO")
    }
    return res
  }

  suspend fun reportCatalogPlugin(
    actor: AuthSessionState,
    pluginId: String,
    reason: String,
    details: String,
  ): Result<JSONObject> {
    val baseUrl = prefs.settingsFlow.first().backendUrl.trimEnd('/')
    val accessToken = byokStore.getBackendAccessToken()
    val deviceSecret = byokStore.getBackendDeviceSecret()
    if (baseUrl.isBlank() || accessToken.isBlank()) {
      return Result.failure(IllegalStateException("Cần đăng nhập Backend để báo cáo vi phạm."))
    }
    val res = withAutoRefreshFn(baseUrl, accessToken, deviceSecret) { tok ->
      serverClient.reportPluginAbuse(baseUrl, tok, deviceSecret.ifBlank { null }, deviceId, pluginId, reason, details)
    }
    res.onSuccess {
      auditFn(actor.username, "community_plugin.report", pluginId, "reason=$reason", "WARN")
    }
    return res
  }

  suspend fun backupAndApplyModConfig(
    actor: AuthSessionState,
    modId: String,
    displayName: String,
    targetUri: Uri,
    configContent: String,
    license: String,
    sourceUrl: String,
  ): Result<ModBackupRecord> {
    val check = ModHubManager.validateModSubmission(
      name = displayName,
      license = license,
      sourceUrl = sourceUrl,
      payloadText = configContent,
      fileNameHint = targetUri.lastPathSegment.orEmpty(),
    )
    if (!check.valid) {
      auditFn(actor.username, "modhub.rejected", modId, check.reasonEn, "ALERT")
      return Result.failure(SecurityException(check.reasonVi))
    }
    val res = ModHubManager.backupAndApplyToUri(
      context = context,
      modId = modId,
      displayName = displayName,
      targetUri = targetUri,
      replacementBytes = configContent.toByteArray(Charsets.UTF_8),
    )
    res.onSuccess { rec ->
      auditFn(actor.username, "modhub.apply_with_backup", modId, "backupSha=${rec.originalSha256.take(12)}", "INFO")
    }
    return res
  }

  suspend fun restoreModOriginal(
    actor: AuthSessionState,
    modId: String,
    overrideUri: Uri? = null,
  ): Result<ModBackupRecord> {
    val res = ModHubManager.restoreOriginalToUri(context, modId, overrideUri)
    res.onSuccess { rec ->
      auditFn(actor.username, "modhub.restore_original", modId, "sha=${rec.originalSha256.take(12)}", "INFO")
    }
    return res
  }

  fun listModBackups(): Map<String, ModBackupRecord> = ModHubManager.listBackups(context.filesDir)

  private suspend fun recordPluginInstallHitBestEffort(pluginId: String) {
    runCatching {
      val baseUrl = prefs.settingsFlow.first().backendUrl.trimEnd('/')
      val accessToken = byokStore.getBackendAccessToken()
      val deviceSecret = byokStore.getBackendDeviceSecret()
      if (baseUrl.isNotBlank() && accessToken.isNotBlank()) {
        withAutoRefreshFn(baseUrl, accessToken, deviceSecret) { tok ->
          serverClient.recordPluginInstallHit(baseUrl, tok, deviceSecret.ifBlank { null }, deviceId, pluginId)
        }
      }
    }
  }
}
