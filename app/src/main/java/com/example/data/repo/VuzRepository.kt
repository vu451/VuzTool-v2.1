package com.example.data.repo

import android.content.Context
import android.os.Build
import com.example.R
import com.example.core.ai.GeminiModelInfo
import com.example.core.ai.GeminiModelRepository
import com.example.core.common.UiState
import com.example.core.security.BotConnectorStore
import com.example.core.security.SecureByokStore
import com.example.data.local.*
import com.example.data.model.*
import com.example.data.remote.AiCompletionResponse
import com.example.data.remote.AiProviderClient
import com.example.data.remote.BotWebhookClient
import com.example.data.remote.FirebaseAiService
import com.example.data.remote.FirebaseAiStreamEvent
import com.example.data.remote.VuzServerClient
import com.example.security.CryptoVault
import com.example.security.Ed25519Verifier
import com.example.tools.ToolDefinitions
import com.example.tools.ToolEngine
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

class VuzRepository(private val context: Context) {
  val db: VuzDatabase = VuzDatabase.getInstance(context)
  val prefs: AppPreferences = AppPreferences(context)
  val byokStore: SecureByokStore = SecureByokStore(context)
  val botConnectorStore: BotConnectorStore = BotConnectorStore(context)
  val botWebhookClient: BotWebhookClient = BotWebhookClient()
  val geminiModelRepo: GeminiModelRepository = GeminiModelRepository(context)
  val toolEngine: ToolEngine = ToolEngine(context)
  val aiClient: AiProviderClient = AiProviderClient(modelRepo = geminiModelRepo)
  val firebaseAi: FirebaseAiService = FirebaseAiService()
  val serverClient: VuzServerClient = VuzServerClient()
  val personalRepo: PersonalSyncRepository = PersonalSyncRepository(context, db, prefs)

  val deviceId: String by lazy { CryptoVault.computeDeviceId(context) }
  val deviceHash: String by lazy { CryptoVault.sha256Hex(deviceId) }

  @Volatile private var proEntitlementCache: Triple<Long, Boolean, Long>? = null // (userId, isPro, cachedAtMs)
  @Volatile private var proCacheFingerprint: String = ""

  private val reservedUsernames = setOf("root", "system", "administrator", "null", "undefined")
  private val usernameRegex = Regex("^[A-Za-z0-9_.]{3,32}$")

  companion object {
    @Volatile private var instance: VuzRepository? = null
    fun shared(context: Context): VuzRepository =
      instance ?: synchronized(this) {
        instance ?: VuzRepository(context.applicationContext).also { instance = it }
      }
  }

  suspend fun initialize() {
    VuzDatabase.seedDefaultsIfEmpty(db)
    val configs = db.aiDao().observeConfigs().first()
    byokStore.migrateLegacyRoomSecrets(configs) { cleared ->
      db.aiDao().upsertConfig(cleared)
    }
    prefs.recordMonotonicClock()
  }

  // ==================== OBSERVERS ====================
  fun observeSettings(): Flow<SystemSettingsState> = prefs.settingsFlow
  fun observeSuperAdminCount(): Flow<Int> = db.userDao().observeSuperAdminCount()
  fun observeAllUsers(): Flow<List<UserEntity>> = db.userDao().observeAll()
  fun observeActiveSessions(): Flow<List<SessionEntity>> = db.sessionDao().observeActiveSessions()
  fun observePlans(): Flow<List<LicensePlanEntity>> = db.licenseDao().observePlans()
  fun observeAllLicenses(): Flow<List<UserLicenseEntity>> = db.licenseDao().observeAllLicenses()
  fun observeUserLicense(userId: Long): Flow<UserLicenseEntity?> = db.licenseDao().observeLatestLicense(userId)
  fun observeUserLicenseHistory(userId: Long): Flow<List<UserLicenseEntity>> = db.licenseDao().observeLicenseHistory(userId)
  fun observeCodes(): Flow<List<ActivationCodeEntity>> = db.paymentDao().observeCodes()
  fun observeAllPayments(): Flow<List<PaymentRequestEntity>> = db.paymentDao().observeAllPayments()
  fun observeUserPayments(userId: Long): Flow<List<PaymentRequestEntity>> = db.paymentDao().observeUserPayments(userId)
  fun observeCampaigns(): Flow<List<CampaignEntity>> = db.paymentDao().observeCampaigns()
  fun observeToolConfigs(): Flow<List<ToolConfigEntity>> = db.toolDao().observeConfigs()
  fun observeToolHistory(userId: Long): Flow<List<ToolHistoryEntity>> = db.toolDao().observeUserHistory(userId)
  fun observeAllToolHistory(): Flow<List<ToolHistoryEntity>> = db.toolDao().observeAllHistory()
  fun observeAiConfigs(): Flow<List<AiKeyConfigEntity>> = db.aiDao().observeConfigs()
  fun observeAiMessages(userId: Long): Flow<List<AiMessageEntity>> = db.aiDao().observeMessages(userId)
  fun observeAiMessagesByConversation(conversationId: Long): Flow<List<AiMessageEntity>> =
    db.aiDao().observeMessagesByConversation(conversationId)
  fun observeAiConversations(userId: Long): Flow<List<AiConversationEntity>> =
    db.aiDao().observeConversations(userId)
  fun observeAiPromptPresets(): Flow<List<AiPromptPresetEntity>> = db.aiDao().observePromptPresets()
  fun observePlugins(): Flow<List<PluginEntity>> = db.systemDao().observePlugins()
  fun observeNotifications(): Flow<List<NotificationEntity>> = db.systemDao().observeNotifications()
  fun observeAuditLogs(): Flow<List<AuditLogEntity>> = db.systemDao().observeAuditLogs()

  // ==================== AUTH & RBAC ====================
  suspend fun restoreSession(): AuthSessionState? {
    val token = prefs.settingsFlow.first().currentSessionToken
    if (token.isBlank()) return null
    val session = db.sessionDao().findActiveByToken(token) ?: return null
    if (session.expiresAt < System.currentTimeMillis()) {
      db.sessionDao().revokeToken(token)
      prefs.setSessionToken("")
      return null
    }
    val user = db.userDao().findById(session.userId) ?: return null
    if (user.isLocked) {
      db.sessionDao().revokeToken(token)
      prefs.setSessionToken("")
      return null
    }
    return toAuthState(user, session.token)
  }

  suspend fun createInitialSuperAdmin(usernameRaw: String, password: String): Result<Pair<AuthSessionState, List<String>>> {
    val username = usernameRaw.trim()
    if (!usernameRegex.matches(username) || username.lowercase() in reservedUsernames) {
      return Result.failure(IllegalArgumentException("Tên đăng nhập 3-32 ký tự (chữ/số/_ .) và không dùng tên hệ thống."))
    }
    CryptoVault.passwordProblem(password, username)?.let {
      return Result.failure(IllegalArgumentException(it))
    }
    // Enforce strictly ONE Super Admin
    if (db.userDao().countSuperAdmins() > 0) {
      audit("system", "superadmin.blocked_duplicate", username, "Attempted second Super Admin", "ALERT")
      return Result.failure(IllegalStateException("Hệ thống chỉ cho phép duy nhất 1 Super Admin."))
    }
    val recoveryCodes = CryptoVault.generateRecoveryCodes(4)
    val recoveryHashes = recoveryCodes.joinToString(",") { CryptoVault.hashRecoveryCode(it) }
    val allPerms = AdminPermission.entries.joinToString(",") { it.key }
    val user = UserEntity(
      username = username,
      pwHash = CryptoVault.hashPassword(password),
      role = UserRole.SUPER_ADMIN.dbValue,
      permissionsCsv = allPerms,
      recoveryHashesCsv = recoveryHashes,
    )
    val userId = db.userDao().insert(user)
    grantLicenseInternal(userId, PlanType.LIFETIME.code, "system_bootstrap")
    val session = createSession(user.copy(id = userId))
    audit(username, "superadmin.create", username, "Initial Super Admin bootstrapped", "INFO")
    return Result.success(session to recoveryCodes)
  }

  suspend fun registerFreeUser(usernameRaw: String, password: String): Result<Pair<AuthSessionState, List<String>>> {
    val username = usernameRaw.trim()
    if (!usernameRegex.matches(username) || username.lowercase() in reservedUsernames) {
      return Result.failure(IllegalArgumentException("Tên đăng nhập 3-32 ký tự (chữ/số/_ .) và không dùng tên hệ thống."))
    }
    CryptoVault.passwordProblem(password, username)?.let {
      return Result.failure(IllegalArgumentException(it))
    }
    if (db.userDao().findByUsername(username) != null) {
      return Result.failure(IllegalArgumentException("Tên người dùng đã tồn tại."))
    }
    val recoveryCodes = CryptoVault.generateRecoveryCodes(4)
    val user = UserEntity(
      username = username,
      pwHash = CryptoVault.hashPassword(password),
      role = UserRole.USER.dbValue,
      permissionsCsv = "",
      recoveryHashesCsv = recoveryCodes.joinToString(",") { CryptoVault.hashRecoveryCode(it) },
    )
    val userId = db.userDao().insert(user)
    grantLicenseInternal(userId, PlanType.FREE.code, "self_register")
    val session = createSession(user.copy(id = userId))
    audit(username, "user.register", username, "Self-registered Free account", "INFO")
    return Result.success(session to recoveryCodes)
  }

  suspend fun login(usernameRaw: String, password: String): Result<AuthSessionState> {
    val username = usernameRaw.trim()
    val user = db.userDao().findByUsername(username)
      ?: return Result.failure(IllegalArgumentException("Sai tên đăng nhập hoặc mật khẩu."))

    if (user.isLocked) {
      audit(username, "auth.login_blocked_locked", username, "Account locked", "WARN")
      return Result.failure(IllegalStateException("Tài khoản đã bị khóa bởi quản trị viên."))
    }
    val now = System.currentTimeMillis()
    if (user.lockoutUntil > now) {
      val remainSec = ((user.lockoutUntil - now) / 1000L).coerceAtLeast(1)
      return Result.failure(IllegalStateException("Tạm khóa đăng nhập do nhập sai nhiều lần. Thử lại sau ${remainSec}s."))
    }
    if (!CryptoVault.verifyPassword(password, user.pwHash)) {
      val attempts = user.failedAttempts + 1
      val lockUntil = if (attempts >= 5) now + 60_000L else 0L
      db.userDao().update(user.copy(failedAttempts = attempts, lockoutUntil = lockUntil))
      audit(username, "auth.login_failed", username, "Attempt #$attempts", if (attempts >= 5) "ALERT" else "WARN")
      return Result.failure(IllegalArgumentException("Sai tên đăng nhập hoặc mật khẩu ($attempts/5)."))
    }

    val updatedPwHash = if (CryptoVault.needsPasswordRehash(user.pwHash)) {
      audit(username, "auth.password_rehash", username, "Migrated legacy pwHash to scrypt", "INFO")
      CryptoVault.hashPassword(password)
    } else {
      user.pwHash
    }
    db.userDao().update(user.copy(pwHash = updatedPwHash, failedAttempts = 0, lockoutUntil = 0L))
    val session = createSession(user.copy(pwHash = updatedPwHash))
    audit(username, "auth.login", username, "Device $deviceId", "INFO")
    return Result.success(session)
  }

  suspend fun recoverPassword(usernameRaw: String, recoveryCodeRaw: String, newPassword: String): Result<Unit> {
    val username = usernameRaw.trim()
    val user = db.userDao().findByUsername(username)
      ?: return Result.failure(IllegalArgumentException("Không tìm thấy tài khoản."))
    CryptoVault.passwordProblem(newPassword, username)?.let {
      return Result.failure(IllegalArgumentException(it))
    }
    val existingHashes = user.recoveryHashesCsv.split(",").filter { it.isNotBlank() }.toMutableList()
    val matchedHash = existingHashes.firstOrNull { CryptoVault.verifyRecoveryCode(recoveryCodeRaw, it) }
    if (matchedHash == null) {
      audit(username, "auth.recovery_failed", username, "Invalid recovery code", "WARN")
      return Result.failure(IllegalArgumentException("Mã khôi phục không hợp lệ hoặc đã dùng."))
    }
    existingHashes.remove(matchedHash)
    db.userDao().update(
      user.copy(
        pwHash = CryptoVault.hashPassword(newPassword),
        recoveryHashesCsv = existingHashes.joinToString(","),
        failedAttempts = 0,
        lockoutUntil = 0L,
      )
    )
    db.sessionDao().revokeUserSessions(user.id)
    audit(username, "auth.recovery_success", username, "Password reset via one-time code", "INFO")
    return Result.success(Unit)
  }

  suspend fun logout(session: AuthSessionState) {
    db.sessionDao().revokeToken(session.sessionToken)
    prefs.setSessionToken("")
    audit(session.username, "auth.logout", session.username, "Session closed", "INFO")
  }

  private suspend fun createSession(user: UserEntity): AuthSessionState {
    val token = CryptoVault.generateToken(32)
    val now = System.currentTimeMillis()
    val entity = SessionEntity(
      token = token,
      userId = user.id,
      username = user.username,
      deviceId = deviceId,
      deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
      createdAt = now,
      expiresAt = now + 14L * 86_400_000L,
    )
    db.sessionDao().insert(entity)
    prefs.setSessionToken(token)
    return toAuthState(user, token)
  }

  private fun toAuthState(user: UserEntity, token: String): AuthSessionState {
    val role = UserRole.fromDb(user.role)
    val perms = if (role == UserRole.SUPER_ADMIN) {
      AdminPermission.entries.toSet()
    } else if (role == UserRole.ADMIN) {
      user.permissionsCsv.split(",").mapNotNull { key ->
        AdminPermission.entries.firstOrNull { it.key == key.trim() }
      }.toSet()
    } else {
      emptySet()
    }
    return AuthSessionState(user.id, user.username, role, perms, token, deviceId)
  }

  // ==================== ADMIN RBAC GUARDED ACTIONS ====================
  suspend fun createAdmin(
    actor: AuthSessionState,
    usernameRaw: String,
    password: String,
    permissions: Set<AdminPermission>,
  ): Result<Unit> {
    if (actor.role != UserRole.SUPER_ADMIN) {
      audit(actor.username, "rbac.denied_create_admin", usernameRaw, "Non-super-admin attempted admin creation", "ALERT")
      return Result.failure(SecurityException("Chỉ Super Admin mới có quyền tạo Admin."))
    }
    val username = usernameRaw.trim()
    if (!usernameRegex.matches(username) || username.lowercase() in reservedUsernames) {
      return Result.failure(IllegalArgumentException("Tên đăng nhập không hợp lệ."))
    }
    CryptoVault.passwordProblem(password, username)?.let {
      return Result.failure(IllegalArgumentException(it))
    }
    if (db.userDao().findByUsername(username) != null) {
      return Result.failure(IllegalArgumentException("Tên người dùng đã tồn tại."))
    }
    val recovery = CryptoVault.generateRecoveryCodes(4).joinToString(",") { CryptoVault.hashRecoveryCode(it) }
    val entity = UserEntity(
      username = username,
      pwHash = CryptoVault.hashPassword(password),
      role = UserRole.ADMIN.dbValue,
      permissionsCsv = permissions.joinToString(",") { it.key },
      recoveryHashesCsv = recovery,
    )
    val id = db.userDao().insert(entity)
    grantLicenseInternal(id, PlanType.LIFETIME.code, actor.username)
    audit(actor.username, "admin.create", username, "Perms=${permissions.map { it.key }}", "INFO")
    return Result.success(Unit)
  }

  suspend fun setUserLocked(actor: AuthSessionState, targetUserId: Long, locked: Boolean): Result<Unit> {
    if (!hasPerm(actor, AdminPermission.USERS_MANAGE)) return denied(actor, "users.lock")
    val target = db.userDao().findById(targetUserId) ?: return Result.failure(IllegalArgumentException("User not found"))
    val targetRole = UserRole.fromDb(target.role)
    if (targetRole == UserRole.SUPER_ADMIN) return Result.failure(SecurityException("Không thể khóa Super Admin."))
    if (targetRole == UserRole.ADMIN && actor.role != UserRole.SUPER_ADMIN) {
      return Result.failure(SecurityException("Admin thường không được tác động Admin khác."))
    }
    db.userDao().update(target.copy(isLocked = locked))
    if (locked) db.sessionDao().revokeUserSessions(target.id)
    audit(actor.username, if (locked) "user.lock" else "user.unlock", target.username, "Updated lock=$locked", "WARN")
    return Result.success(Unit)
  }

  suspend fun updateAdminPermissions(
    actor: AuthSessionState,
    targetUserId: Long,
    permissions: Set<AdminPermission>,
  ): Result<Unit> {
    if (actor.role != UserRole.SUPER_ADMIN) return denied(actor, "admin.perms")
    val target = db.userDao().findById(targetUserId) ?: return Result.failure(IllegalArgumentException("User not found"))
    if (UserRole.fromDb(target.role) != UserRole.ADMIN) {
      return Result.failure(IllegalArgumentException("Chỉ phân quyền cho tài khoản Admin."))
    }
    db.userDao().update(target.copy(permissionsCsv = permissions.joinToString(",") { it.key }))
    audit(actor.username, "admin.perms_update", target.username, permissions.joinToString(",") { it.key }, "INFO")
    return Result.success(Unit)
  }

  suspend fun revokeSession(actor: AuthSessionState, token: String): Result<Unit> {
    if (!hasPerm(actor, AdminPermission.USERS_MANAGE)) return denied(actor, "session.revoke")
    db.sessionDao().revokeToken(token)
    audit(actor.username, "session.revoke", token.take(10), "Session revoked", "WARN")
    return Result.success(Unit)
  }

  // ==================== LICENSING & DEVICE BINDING (MAX 2 DEVICES, 7D OFFLINE) ====================
  private fun parseBoundHashes(csv: String, legacyDeviceId: String): List<String> {
    val parsed = csv.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct().take(2)
    if (parsed.isNotEmpty()) return parsed
    return if (legacyDeviceId.isNotBlank() && legacyDeviceId != "UNBOUND") listOf(CryptoVault.sha256Hex(legacyDeviceId)) else emptyList()
  }

  /**
   * Short-TTL (<60s) verified Pro check backing Pro tools & features.
   * Requires a cryptographically verified Ed25519 envelope bound to this device (max 2 devices),
   * within 7-day offline grace, and with monotonic clock anti-rollback check.
   */
  suspend fun isProFeatureUnlocked(userId: Long): Boolean {
    val now = System.currentTimeMillis()
    val s = prefs.settingsFlow.first()
    val env = prefs.getVerifiedLicenseEnvelope()
    val fp = "${env?.payloadB64.orEmpty()}|${env?.signatureB64.orEmpty()}|${s.trustedBackendPublicKeyHex}|${s.maxSeenClockMs}"
    val cached = proEntitlementCache
    if (cached != null && cached.first == userId && proCacheFingerprint == fp && now - cached.third < 60_000L) {
      return cached.second
    }
    val summary = evaluateLicense(userId)
    val unlocked = summary.isActive &&
      summary.planCode != PlanType.FREE.code &&
      !summary.anomalyDetected &&
      CryptoVault.verifyLicensePayload(
        "pro-cache|$userId|${summary.planCode}|$deviceHash|${summary.expiresAt ?: 0L}|${summary.offlineGraceUntil}",
        summary.verificationDigest,
      )
    val afterSettings = prefs.settingsFlow.first()
    proCacheFingerprint = "${env?.payloadB64.orEmpty()}|${env?.signatureB64.orEmpty()}|${afterSettings.trustedBackendPublicKeyHex}|${afterSettings.maxSeenClockMs}"
    proEntitlementCache = Triple(userId, unlocked, now)
    return unlocked
  }

  suspend fun evaluateLicense(userId: Long): LicenseStatusSummary {
    val freePlan = db.licenseDao().findPlan(PlanType.FREE.code)
    val lic = db.licenseDao().getActiveLicenseForUser(userId)
    val s = prefs.settingsFlow.first()
    val now = System.currentTimeMillis()
    val clockRollback = s.maxSeenClockMs > now + 86_400_000L
    if (!clockRollback) {
      prefs.recordMonotonicClock(now)
    }

    val env = prefs.getVerifiedLicenseEnvelope()
    if (env != null) {
      val pubKey = env.publicKeyHex.ifBlank { s.trustedBackendPublicKeyHex }
      val keyMismatch = s.trustedBackendPublicKeyHex.isNotBlank() &&
        !pubKey.equals(s.trustedBackendPublicKeyHex, ignoreCase = true)
      val verified = if (keyMismatch) {
        Ed25519Verifier.VerifiedLicenseEnvelope(false, "Untrusted backend Ed25519 public key")
      } else {
        Ed25519Verifier.verifySignedEnvelope(
          payloadB64 = env.payloadB64,
          signatureB64 = env.signatureB64,
          publicKeyHex = pubKey,
          maxSeenClockMs = s.maxSeenClockMs,
          currentDeviceHash = deviceHash,
          nowMs = now,
        )
      }

      if (!verified.valid) {
        audit(
          "system",
          if (clockRollback) "license.clock_rollback" else "license.ed25519_invalid",
          "user:$userId",
          verified.reason,
          "ALERT",
        )
        proEntitlementCache = null
        return LicenseStatusSummary(
          planCode = PlanType.FREE.code,
          planNameVi = freePlan?.nameVi ?: "Miễn phí",
          planNameEn = freePlan?.nameEn ?: "Free",
          isActive = true,
          isOfflineGraceValid = false,
          deviceBound = false,
          deviceId = deviceId,
          expiresAt = null,
          offlineGraceUntil = Long.MAX_VALUE,
          transferCount = verified.deviceHashes.size,
          maxTransfers = 2,
          anomalyDetected = true,
          allowedCategories = parseCategories(freePlan?.allowedCategoriesCsv),
          boundDeviceHashes = verified.deviceHashes,
          maxDevices = Ed25519Verifier.MAX_DEVICES_PER_LICENSE,
        )
      }

      if (verified.planCode == PlanType.FREE.code) {
        proEntitlementCache = null
        return LicenseStatusSummary(
          planCode = PlanType.FREE.code,
          planNameVi = freePlan?.nameVi ?: "Miễn phí",
          planNameEn = freePlan?.nameEn ?: "Free",
          isActive = true,
          isOfflineGraceValid = true,
          deviceBound = verified.deviceHashes.isEmpty() || deviceHash in verified.deviceHashes,
          deviceId = verified.deviceId.ifBlank { deviceId },
          expiresAt = null,
          offlineGraceUntil = Long.MAX_VALUE,
          transferCount = verified.deviceHashes.size,
          maxTransfers = 2,
          anomalyDetected = false,
          allowedCategories = parseCategories(freePlan?.allowedCategoriesCsv),
          boundDeviceHashes = verified.deviceHashes,
          maxDevices = Ed25519Verifier.MAX_DEVICES_PER_LICENSE,
        )
      }

      val plan = db.licenseDao().findPlan(verified.planCode) ?: freePlan
      val digest = CryptoVault.signLicensePayload(
        "pro-cache|$userId|${verified.planCode}|$deviceHash|${verified.expiresAt ?: 0L}|${verified.offlineGraceUntil}"
      )
      return LicenseStatusSummary(
        planCode = verified.planCode,
        planNameVi = plan?.nameVi ?: verified.planCode,
        planNameEn = plan?.nameEn ?: verified.planCode,
        isActive = true,
        isOfflineGraceValid = true,
        deviceBound = true,
        deviceId = verified.deviceId.ifBlank { deviceId },
        expiresAt = verified.expiresAt,
        offlineGraceUntil = verified.offlineGraceUntil,
        transferCount = verified.deviceHashes.size.coerceAtLeast(1),
        maxTransfers = (plan?.maxDeviceTransfers ?: 2).coerceAtMost(2),
        anomalyDetected = false,
        allowedCategories = parseCategories(plan?.allowedCategoriesCsv),
        boundDeviceHashes = verified.deviceHashes.ifEmpty { listOf(deviceHash) },
        maxDevices = Ed25519Verifier.MAX_DEVICES_PER_LICENSE,
        verificationDigest = digest,
      )
    }

    // No Ed25519 signed envelope present: local Room Pro rows cannot unlock Pro features
    val suspiciousRoomPro = lic != null && !lic.isRevoked && lic.planCode != PlanType.FREE.code
    if (suspiciousRoomPro) {
      db.licenseDao().revokeActiveForUser(userId)
      audit(
        "system",
        "license.room_bypass_ignored",
        "user:$userId",
        "Ignored unsigned Room ${lic?.planCode} row without Ed25519 envelope",
        "ALERT",
      )
    } else if (clockRollback) {
      audit("system", "license.clock_rollback", "user:$userId", "Device clock rolled back >24h", "ALERT")
    }
    proEntitlementCache = null
    return LicenseStatusSummary(
      planCode = PlanType.FREE.code,
      planNameVi = freePlan?.nameVi ?: "Miễn phí",
      planNameEn = freePlan?.nameEn ?: "Free",
      isActive = true,
      isOfflineGraceValid = !clockRollback,
      deviceBound = false,
      deviceId = deviceId,
      expiresAt = null,
      offlineGraceUntil = Long.MAX_VALUE,
      transferCount = 0,
      maxTransfers = 1,
      anomalyDetected = suspiciousRoomPro || clockRollback,
      allowedCategories = parseCategories(freePlan?.allowedCategoriesCsv),
      boundDeviceHashes = emptyList(),
      maxDevices = Ed25519Verifier.MAX_DEVICES_PER_LICENSE,
    )
  }

  suspend fun verifySignedLicenseEnvelope(
    payloadB64: String,
    signatureB64: String,
    publicKeyHex: String,
  ): Ed25519Verifier.VerifiedLicenseEnvelope {
    val now = System.currentTimeMillis()
    val maxSeen = prefs.settingsFlow.first().maxSeenClockMs
    val result = Ed25519Verifier.verifySignedEnvelope(
      payloadB64 = payloadB64,
      signatureB64 = signatureB64,
      publicKeyHex = publicKeyHex,
      maxSeenClockMs = maxSeen,
      currentDeviceHash = deviceHash,
      nowMs = now,
    )
    if (result.valid) {
      prefs.recordMonotonicClock(now)
    } else if (result.reason.contains("rollback", ignoreCase = true)) {
      audit("system", "license.ed25519_rollback", "device:$deviceId", result.reason, "ALERT")
    }
    return result
  }

  suspend fun linkOrLoginBackend(
    usernameRaw: String,
    password: String,
    registerIfMissing: Boolean = false,
    localUserId: Long = 0L,
    urlOverride: String? = null,
  ): Result<LicenseStatusSummary> {
    val username = usernameRaw.trim()
    if (username.isBlank() || password.isBlank()) {
      return Result.failure(IllegalArgumentException("Vui lòng nhập đầy đủ tên đăng nhập và mật khẩu Backend."))
    }
    val rawUrl = (urlOverride ?: prefs.settingsFlow.first().backendUrl).trim().trimEnd('/')
    if (rawUrl.isBlank()) {
      return Result.failure(IllegalArgumentException("Chưa cấu hình URL Backend."))
    }
    if (urlOverride != null) {
      prefs.setBackendUrl(rawUrl)
    }

    val health = serverClient.probeHealth(rawUrl, prefs.settingsFlow.first().localServerToken)
    if (health.reachable && health.ed25519PublicKeyHex.length == 64) {
      prefs.setTrustedBackendPublicKeyHex(health.ed25519PublicKeyHex)
    }

    var authRes = serverClient.remoteLogin(rawUrl, username, password, deviceId)
    if (authRes.isFailure && registerIfMissing) {
      authRes = serverClient.remoteRegister(rawUrl, username, password, deviceId)
    }
    val json = authRes.getOrElse { return Result.failure(it) }
    val accessToken = json.optString("access_token", "").trim()
    val refreshToken = json.optString("refresh_token", "").trim()
    val deviceSecret = json.optString("device_hmac_secret", "").trim()
    val userObj = json.optJSONObject("user")
    val resolvedName = userObj?.optString("username", username)?.ifBlank { username } ?: username

    if (accessToken.isBlank()) {
      return Result.failure(IllegalStateException("Backend không trả về access_token hợp lệ."))
    }
    byokStore.saveBackendSession(
      username = resolvedName,
      accessToken = accessToken,
      refreshToken = refreshToken,
      deviceSecret = deviceSecret,
    )

    val envObj = json.optJSONObject("license_envelope")
    if (envObj != null) {
      applyBackendLicenseEnvelope(
        envObj = envObj,
        baseUrl = rawUrl,
        accessToken = accessToken,
        deviceSecret = deviceSecret,
      )
    }
    audit(resolvedName, "backend.link", rawUrl, "Linked backend account for Pro license sync", "INFO")
    return Result.success(evaluateLicense(localUserId))
  }

  suspend fun syncLicenseFromBackend(
    localUserId: Long = 0L,
    urlOverride: String? = null,
  ): Result<LicenseStatusSummary> {
    val s = prefs.settingsFlow.first()
    val baseUrl = (urlOverride ?: s.backendUrl).trim().trimEnd('/')
    val accessToken = byokStore.getBackendAccessToken()
    val deviceSecret = byokStore.getBackendDeviceSecret()
    if (baseUrl.isBlank() || accessToken.isBlank()) {
      return Result.failure(IllegalStateException("Chưa liên kết tài khoản Backend để đồng bộ Pro."))
    }

    val meRes = withBackendAutoRefresh(baseUrl, accessToken, deviceSecret) { tok ->
      serverClient.fetchMeOnline(baseUrl, tok, deviceSecret.ifBlank { null }, deviceId)
    }
    val meJson = meRes.getOrElse { return Result.failure(it) }

    // Sync payment statuses from Web Admin into Room
    val paymentsArr = meJson.optJSONArray("payments")
    if (paymentsArr != null) {
      val actorName = meJson.optJSONObject("user")?.optString("username", "")?.ifBlank { "backend" } ?: "backend"
      for (i in 0 until paymentsArr.length()) {
        val p = paymentsArr.optJSONObject(i) ?: continue
        val ref = p.optString("transfer_ref", "").trim()
        if (ref.isBlank()) continue
        val status = p.optString("status", "PENDING").uppercase()
        val note = p.optString("note", "")
        val resolvedAt = if (p.has("resolved_at") && !p.isNull("resolved_at")) p.optLong("resolved_at") else null
        val existing = db.paymentDao().findByTransferRef(ref)
        if (existing != null) {
          db.paymentDao().updatePayment(
            existing.copy(
              status = status,
              note = note.ifBlank { existing.note },
              resolvedBy = if (status != "PENDING") "web_admin" else existing.resolvedBy,
              resolvedAt = resolvedAt ?: if (status != "PENDING") System.currentTimeMillis() else existing.resolvedAt,
            )
          )
        } else {
          db.paymentDao().insertPayment(
            PaymentRequestEntity(
              userId = localUserId,
              username = actorName,
              planCode = p.optString("plan_code", PlanType.MONTHLY.code),
              amountVnd = p.optLong("amount_vnd", 0L),
              method = p.optString("method", "BANK_TRANSFER"),
              transferRef = ref,
              status = status,
              note = note,
              createdAt = p.optLong("created_at", System.currentTimeMillis()),
              resolvedBy = if (status != "PENDING") "web_admin" else null,
              resolvedAt = resolvedAt,
            )
          )
        }
      }
    }

    val latestAccess = byokStore.getBackendAccessToken().ifBlank { accessToken }
    val envObj = meJson.optJSONObject("license_envelope")
    if (envObj != null) {
      applyBackendLicenseEnvelope(
        envObj = envObj,
        baseUrl = baseUrl,
        accessToken = latestAccess,
        deviceSecret = deviceSecret,
      )
    }

    return Result.success(evaluateLicense(localUserId))
  }

  private suspend fun applyBackendLicenseEnvelope(
    envObj: JSONObject,
    baseUrl: String,
    accessToken: String,
    deviceSecret: String,
  ) {
    var activeEnv = envObj
    var payloadB64 = activeEnv.optString("payload_b64", "").trim()
    var sigB64 = activeEnv.optString("signature_ed25519_b64", "").trim()
    var pubHex = activeEnv.optString("public_key_hex", "").trim()
    if (payloadB64.isBlank() || sigB64.isBlank()) return

    val decoded = runCatching {
      JSONObject(String(Ed25519Verifier.decodeBase64Url(payloadB64), java.nio.charset.StandardCharsets.UTF_8))
    }.getOrNull()
    val planCode = decoded?.optString("plan_code", PlanType.FREE.code) ?: PlanType.FREE.code
    val hashesArr = decoded?.optJSONArray("device_hashes")
    val boundHashes = buildList {
      if (hashesArr != null) {
        for (i in 0 until hashesArr.length()) {
          val h = hashesArr.optString(i, "").trim()
          if (h.isNotBlank()) add(h)
        }
      }
    }

    // If admin approved Pro while this device hash isn't bound yet, attempt device bind/transfer automatically
    if (planCode != PlanType.FREE.code && deviceHash !in boundHashes) {
      val transferRes = withBackendAutoRefresh(baseUrl, accessToken, deviceSecret) { tok ->
        serverClient.transferLicenseOnline(baseUrl, tok, deviceSecret.ifBlank { null }, deviceId)
      }
      transferRes.getOrNull()?.optJSONObject("license_envelope")?.let { transferred ->
        activeEnv = transferred
        payloadB64 = activeEnv.optString("payload_b64", payloadB64).trim()
        sigB64 = activeEnv.optString("signature_ed25519_b64", sigB64).trim()
        pubHex = activeEnv.optString("public_key_hex", pubHex).trim()
      }
    }

    if (pubHex.length == 64 && prefs.settingsFlow.first().trustedBackendPublicKeyHex.isBlank()) {
      prefs.setTrustedBackendPublicKeyHex(pubHex)
    }
    val effectivePub = pubHex.ifBlank { prefs.settingsFlow.first().trustedBackendPublicKeyHex }
    if (effectivePub.length == 64) {
      prefs.saveVerifiedLicenseEnvelope(payloadB64, sigB64, effectivePub)
    }
    proEntitlementCache = null
  }

  private suspend fun <T> withBackendAutoRefresh(
    baseUrl: String,
    initialAccessToken: String,
    deviceSecret: String,
    call: suspend (accessToken: String) -> Result<T>,
  ): Result<T> {
    val first = call(initialAccessToken)
    if (first.isSuccess) return first
    val msg = first.exceptionOrNull()?.message.orEmpty()
    if (!msg.contains("HTTP 401")) return first
    val refreshToken = byokStore.getBackendRefreshToken()
    if (refreshToken.isBlank()) return first
    val refreshed = serverClient.refreshTokenOnline(baseUrl, refreshToken, deviceId).getOrNull() ?: return first
    val newAccess = refreshed.optString("access_token", "").trim()
    val newRefresh = refreshed.optString("refresh_token", refreshToken).trim()
    if (newAccess.isBlank()) return first
    byokStore.updateBackendTokens(newAccess, newRefresh)
    return call(newAccess)
  }

  suspend fun unlinkBackendSession() {
    byokStore.clearBackendSession()
    prefs.clearVerifiedLicenseEnvelope()
    proEntitlementCache = null
  }

  suspend fun transferLicenseToThisDevice(session: AuthSessionState): Result<Unit> {
    val s = prefs.settingsFlow.first()
    val baseUrl = s.backendUrl.trim().trimEnd('/')
    val accessToken = byokStore.getBackendAccessToken()
    val deviceSecret = byokStore.getBackendDeviceSecret()
    if (baseUrl.isBlank() || accessToken.isBlank()) {
      return Result.failure(IllegalStateException("Vui lòng liên kết tài khoản Backend trước khi chuyển thiết bị."))
    }
    val res = withBackendAutoRefresh(baseUrl, accessToken, deviceSecret) { tok ->
      serverClient.transferLicenseOnline(baseUrl, tok, deviceSecret.ifBlank { null }, deviceId)
    }
    val json = res.getOrElse { return Result.failure(it) }
    val envObj = json.optJSONObject("license_envelope")
    if (envObj != null) {
      applyBackendLicenseEnvelope(envObj, baseUrl, accessToken, deviceSecret)
    }
    audit(session.username, "license.device_bind", deviceId, "Synced device transfer from backend", "INFO")
    return Result.success(Unit)
  }

  suspend fun refreshOfflineGrace(session: AuthSessionState): Result<Unit> {
    return syncLicenseFromBackend(session.userId).map { }
  }

  suspend fun adminResetDeviceBinding(actor: AuthSessionState, targetUserId: Long): Result<Unit> {
    if (!hasPerm(actor, AdminPermission.LICENSES_MANAGE)) return denied(actor, "license.reset_device")
    val lic = db.licenseDao().getActiveLicenseForUser(targetUserId)
      ?: return Result.failure(IllegalArgumentException("Người dùng chưa có giấy phép."))
    val payload = licensePayload(lic.userId, lic.planCode, deviceId, lic.expiresAt, lic.offlineGraceUntil, deviceHash)
    db.licenseDao().updateLicense(
      lic.copy(
        deviceId = deviceId,
        boundDeviceHashesCsv = deviceHash,
        transferCount = 1,
        anomalyFlag = false,
        signatureHmac = CryptoVault.signLicensePayload(payload),
      )
    )
    proEntitlementCache = null
    audit(actor.username, "license.reset_device", "user:$targetUserId", "Reset transfer count & 2-device binding", "INFO")
    return Result.success(Unit)
  }

  suspend fun adminGrantOrRevokeLicense(
    actor: AuthSessionState,
    targetUserId: Long,
    planCode: String?,
  ): Result<Unit> {
    audit(
      actor.username,
      "license.local_grant_blocked",
      "user:$targetUserId",
      "Blocked client-side license grant/revoke (${planCode ?: "REVOKE"}); must use signed Web Admin API",
      "ALERT",
    )
    return Result.failure(
      SecurityException("Không cho phép cấp/thu hồi Pro cục bộ; chỉ Backend ký Ed25519 mới có hiệu lực.")
    )
  }

  suspend fun savePlan(actor: AuthSessionState, plan: LicensePlanEntity): Result<Unit> {
    if (actor.role != UserRole.SUPER_ADMIN) return denied(actor, "plan.edit")
    db.licenseDao().upsertPlan(plan)
    audit(actor.username, "plan.update", plan.code, "Price=${plan.priceVnd}, Days=${plan.durationDays}, Grace=${plan.offlineGraceHours}h", "INFO")
    return Result.success(Unit)
  }

  // ==================== PAYMENTS, CODES & LINK CAMPAIGNS ====================
  suspend fun generateActivationCode(actor: AuthSessionState, planCode: String, durationDays: Int): Result<String> {
    audit(
      actor.username,
      "code.local_mint_blocked",
      planCode,
      "Blocked client-side activation code generation; use Backend Admin API",
      "ALERT",
    )
    return Result.failure(
      SecurityException("Không cho phép tạo mã kích hoạt cục bộ; vui lòng tạo trên Web Admin Backend.")
    )
  }

  suspend fun redeemActivationCode(session: AuthSessionState, rawCode: String): Result<String> {
    val normalized = rawCode.trim().uppercase()
    if (normalized.isBlank()) {
      return Result.failure(IllegalArgumentException("Vui lòng nhập mã kích hoạt."))
    }
    val baseUrl = prefs.settingsFlow.first().backendUrl.trim().trimEnd('/')
    val accessToken = byokStore.getBackendAccessToken()
    val deviceSecret = byokStore.getBackendDeviceSecret()
    if (baseUrl.isBlank() || accessToken.isBlank()) {
      audit(
        session.username,
        "code.offline_redeem_blocked",
        normalized.take(8),
        "Blocked offline activation code redemption without linked backend session",
        "ALERT",
      )
      return Result.failure(
        SecurityException("Không hỗ trợ kích hoạt mã ngoại tuyến; vui lòng kết nối tài khoản Backend để xác thực trực tuyến.")
      )
    }

    val redeemRes = withBackendAutoRefresh(baseUrl, accessToken, deviceSecret) { tok ->
      serverClient.redeemCodeOnline(baseUrl, tok, deviceSecret.ifBlank { null }, deviceId, normalized)
    }
    val json = redeemRes.getOrElse { return Result.failure(it) }
    val latestAccess = byokStore.getBackendAccessToken().ifBlank { accessToken }
    json.optJSONObject("license_envelope")?.let { envObj ->
      applyBackendLicenseEnvelope(envObj, baseUrl, latestAccess, deviceSecret)
    }
    val planCode = json.optString("plan_code", PlanType.MONTHLY.code)
    audit(session.username, "code.redeem_online", planCode, normalized.take(8) + "••••", "INFO")
    return Result.success("Kích hoạt thành công gói $planCode qua Backend!")
  }

  suspend fun submitBankTransferRequest(session: AuthSessionState, planCode: String): Result<PaymentRequestEntity> =
    submitPaymentRequest(session, planCode, "BANK_TRANSFER")

  suspend fun submitPaymentRequest(
    session: AuthSessionState,
    planCode: String,
    method: String = "BANK_TRANSFER",
  ): Result<PaymentRequestEntity> {
    val plan = db.licenseDao().findPlan(planCode)
      ?: return Result.failure(IllegalArgumentException("Gói không tồn tại."))
    val normMethod = if (method.uppercase() == "MOMO") "MOMO" else "BANK_TRANSFER"

    val s = prefs.settingsFlow.first()
    val baseUrl = s.backendUrl.trim().trimEnd('/')
    val accessToken = byokStore.getBackendAccessToken()
    val deviceSecret = byokStore.getBackendDeviceSecret()

    if (baseUrl.isNotBlank() && accessToken.isNotBlank()) {
      val serverRes = withBackendAutoRefresh(baseUrl, accessToken, deviceSecret) { tok ->
        serverClient.submitPaymentRequest(baseUrl, tok, deviceSecret.ifBlank { null }, deviceId, plan.code, normMethod)
      }
      if (serverRes.isSuccess) {
        val j = serverRes.getOrThrow()
        val ref = j.optString("transfer_ref", "").trim()
        val req = PaymentRequestEntity(
          userId = session.userId,
          username = session.username,
          planCode = j.optString("plan_code", plan.code),
          amountVnd = j.optLong("amount_vnd", plan.priceVnd),
          method = j.optString("method", normMethod),
          transferRef = ref,
          status = j.optString("status", "PENDING"),
          note = j.optString("note", "Pending Web Admin"),
          createdAt = j.optLong("created_at", System.currentTimeMillis()),
        )
        val id = db.paymentDao().insertPayment(req)
        audit(session.username, "payment.request_online", ref, "Method=$normMethod, Plan=${plan.code}", "INFO")
        return Result.success(req.copy(id = id))
      }
    }

    val prefix = if (normMethod == "MOMO") "MOMO" else "VUZ"
    val ref = "$prefix-${session.username.uppercase().take(6)}-${CryptoVault.generateToken(3).uppercase().take(5)}"
    val note = if (normMethod == "MOMO") {
      "Ghi nhận thanh toán Momo — chờ Admin đối chiếu trên Web Admin."
    } else {
      "Chuyển khoản VietQR — chờ Admin đối chiếu sao kê trên Web Admin."
    }
    val req = PaymentRequestEntity(
      userId = session.userId,
      username = session.username,
      planCode = plan.code,
      amountVnd = plan.priceVnd,
      method = normMethod,
      transferRef = ref,
      status = "PENDING",
      note = note,
    )
    val id = db.paymentDao().insertPayment(req)
    audit(session.username, "payment.request", ref, "Method=$normMethod, Plan=${plan.code}, Amount=${plan.priceVnd}", "INFO")
    return Result.success(req.copy(id = id))
  }

  suspend fun claimLinkCampaign(session: AuthSessionState, campaign: CampaignEntity, verificationCode: String): Result<String> {
    if (!campaign.isActive) return Result.failure(IllegalStateException("Chiến dịch đang tạm dừng."))
    val sinceMs = System.currentTimeMillis() - campaign.cooldownHours * 3_600_000L
    if (db.paymentDao().findRecentCampaignClaim(session.userId, campaign.id, sinceMs) != null) {
      audit(session.username, "campaign.cooldown_hit", campaign.name, "Anti-spam cooldown active", "WARN")
      return Result.failure(IllegalStateException("Bạn đã nhận thưởng chiến dịch này gần đây. Thử lại sau ${campaign.cooldownHours}h."))
    }
    val ref = "LNK-${campaign.id}-${verificationCode.trim().take(12).ifBlank { CryptoVault.generateToken(3).uppercase() }}"
    db.paymentDao().insertPayment(
      PaymentRequestEntity(
        userId = session.userId,
        username = session.username,
        planCode = campaign.rewardPlanCode,
        amountVnd = 0L,
        method = "LINK_CAMPAIGN",
        transferRef = ref,
        campaignId = campaign.id,
        status = "PENDING",
        note = "Chờ Admin / Webhook xác minh vượt liên kết (${campaign.stepsCount} bước).",
      )
    )
    audit(session.username, "campaign.claim", campaign.name, ref, "INFO")
    return Result.success("Đã gửi yêu cầu xác minh ($ref). Quản trị viên sẽ duyệt sau khi đối chiếu.")
  }

  suspend fun resolvePayment(actor: AuthSessionState, paymentId: Long, approve: Boolean): Result<Unit> {
    if (!hasPerm(actor, AdminPermission.PAYMENTS_CONFIRM)) return denied(actor, "payment.resolve")
    val list = db.paymentDao().observeAllPayments().first()
    val req = list.firstOrNull { it.id == paymentId } ?: return Result.failure(IllegalArgumentException("Không tìm thấy giao dịch."))
    if (req.status != "PENDING") return Result.failure(IllegalStateException("Giao dịch đã được xử lý."))
    val now = System.currentTimeMillis()
    db.paymentDao().updatePayment(
      req.copy(
        status = if (approve) "APPROVED" else "REJECTED",
        resolvedBy = actor.username,
        resolvedAt = now,
      )
    )
    if (approve) {
      grantLicenseInternal(req.userId, req.planCode, "payment:${req.transferRef}")
    }
    audit(actor.username, if (approve) "payment.approve" else "payment.reject", req.transferRef, "User=${req.username}, Plan=${req.planCode}", "INFO")
    return Result.success(Unit)
  }

  suspend fun saveCampaign(actor: AuthSessionState, campaign: CampaignEntity): Result<Unit> {
    if (actor.role != UserRole.SUPER_ADMIN) return denied(actor, "campaign.edit")
    db.paymentDao().upsertCampaign(campaign)
    audit(actor.username, "campaign.save", campaign.name, "Reward=${campaign.rewardPlanCode}", "INFO")
    return Result.success(Unit)
  }

  // ==================== TOOLS & PLUGINS ====================
  suspend fun runTool(
    session: AuthSessionState,
    toolId: String,
    params: Map<String, String>,
  ): ToolExecutionResult {
    val def = ToolDefinitions.find(toolId)
      ?: return ToolExecutionResult(toolId, false, "Tool không tồn tại: $toolId")
    val cfg = db.toolDao().findConfig(toolId)
    if (cfg != null && !cfg.isEnabled) {
      return ToolExecutionResult(toolId, false, "Công cụ đã bị quản trị viên tạm tắt.")
    }
    val lic = evaluateLicense(session.userId)
    if (def.minTier != PlanType.FREE && !isProFeatureUnlocked(session.userId)) {
      return ToolExecutionResult(toolId, false, "Công cụ thuộc gói Kim Vũ Pro (${def.minTier.code}). Nâng cấp Pro để mở khóa.")
    }
    if (def.category !in lic.allowedCategories) {
      return ToolExecutionResult(toolId, false, "Gói hiện tại (${lic.planCode}) không bao gồm nhóm ${def.category.labelVi}.")
    }

    val res = toolEngine.executeTool(toolId, params) { prompt ->
      val aiResp = sendAiPrompt(session, AiMode.CHAT, prompt, saveToChat = false)
      aiResp.text
    }

    val newCount = (cfg?.runCount ?: 0) + 1
    db.toolDao().upsertConfig(
      (cfg ?: ToolConfigEntity(toolId = toolId)).copy(runCount = newCount, lastRunAt = System.currentTimeMillis())
    )
    // Never store secret tool inputs (like passwords or TOTP secrets) in history
    val safeParams = params.filterKeys { k ->
      def.params.none { it.key == k && it.isSecret }
    }
    db.toolDao().insertHistory(
      ToolHistoryEntity(
        userId = session.userId,
        toolId = def.id,
        toolName = def.nameVi,
        category = def.category.id,
        paramsJson = JSONObject(safeParams).toString(),
        outputSummary = res.summary,
        rawOutput = if (def.aiCallable) res.rawOutput.take(2500) else "(output hidden from log for privacy)",
        success = res.success,
        durationMs = res.durationMs,
      )
    )
    return res
  }

  suspend fun toggleFavoriteTool(toolId: String) {
    val cur = db.toolDao().findConfig(toolId) ?: ToolConfigEntity(toolId = toolId)
    db.toolDao().upsertConfig(cur.copy(isFavorite = !cur.isFavorite))
  }

  suspend fun setToolEnabled(actor: AuthSessionState, toolId: String, enabled: Boolean): Result<Unit> {
    if (!hasPerm(actor, AdminPermission.TOOLS_MANAGE)) return denied(actor, "tool.toggle")
    val cur = db.toolDao().findConfig(toolId) ?: ToolConfigEntity(toolId = toolId)
    db.toolDao().upsertConfig(cur.copy(isEnabled = enabled))
    audit(actor.username, "tool.toggle", toolId, "enabled=$enabled", "INFO")
    return Result.success(Unit)
  }

  suspend fun installPlugin(actor: AuthSessionState, id: String, name: String, desc: String, workflowJson: String): Result<Unit> {
    val cleanId = id.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_")
    require(cleanId.isNotBlank() && name.isNotBlank()) { "Plugin ID and name required" }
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
    audit(actor.username, "plugin.install", cleanId, "SHA256=${sha.take(12)} (untrusted)", "INFO")
    return Result.success(Unit)
  }

  suspend fun setPluginTrust(actor: AuthSessionState, plugin: PluginEntity, trust: Boolean): Result<Unit> {
    val actualHash = CryptoVault.sha256Hex(plugin.workflowJson)
    if (actualHash != plugin.sha256) {
      audit(actor.username, "plugin.hash_mismatch", plugin.id, "Integrity mismatch!", "ALERT")
      return Result.failure(SecurityException("Plugin đã bị sửa đổi (SHA-256 mismatch)."))
    }
    db.systemDao().upsertPlugin(plugin.copy(isTrusted = trust, isEnabled = trust))
    audit(actor.username, if (trust) "plugin.trust" else "plugin.untrust", plugin.id, "SHA256 verified", "INFO")
    return Result.success(Unit)
  }

  suspend fun installPluginStorePack(actor: AuthSessionState, pack: com.example.tools.PluginStorePack): Result<Unit> {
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
    audit(actor.username, "plugin.store_install", pack.id, "SHA256=${sha.take(12)}", "INFO")
    return Result.success(Unit)
  }

  suspend fun installSignedCatalogPlugin(
    actor: AuthSessionState,
    item: com.example.tools.SignedCatalogPlugin,
  ): Result<PluginEntity> {
    if (item.id.isBlank()) return Result.failure(IllegalArgumentException("Plugin ID không hợp lệ."))
    val existing = db.systemDao().findPlugin(item.id)
    val entity = com.example.tools.SignedPluginManager.toPluginEntity(item, existing)
    db.systemDao().upsertPlugin(entity)
    if (item.pluginType == com.example.tools.VuzPluginType.THEME) {
      prefs.setSelectedThemePackId(item.themePackId)
    }
    audit(actor.username, "plugin.signed_install", item.id, "Type=${item.pluginType.code}, v=${item.version}", "INFO")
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
    audit(actor.username, "plugin.rollback", plugin.id, "Restored v${plugin.previousVersion}", "INFO")
    return Result.success(Unit)
  }

  suspend fun applyPluginKillSwitch(revokedIds: Set<String>) {
    if (revokedIds.isEmpty()) return
    val current = db.systemDao().observePlugins().first()
    current.filter { it.id in revokedIds && !it.isRevoked }.forEach { p ->
      db.systemDao().upsertPlugin(
        p.copy(isRevoked = true, isEnabled = false, isTrusted = false, status = "REVOKED")
      )
      audit("system", "plugin.kill_switch", p.id, "Revoked by signed catalog", "ALERT")
    }
  }

  suspend fun deletePlugin(actor: AuthSessionState, pluginId: String) {
    db.systemDao().deletePlugin(pluginId)
    audit(actor.username, "plugin.delete", pluginId, "Removed plugin", "INFO")
  }

  // ==================== AI ASSISTANT & BYOK ====================
  private suspend fun hydrateSecret(cfg: AiKeyConfigEntity): AiKeyConfigEntity {
    val enc = byokStore.getEncryptedSecret(cfg.providerId).ifBlank { cfg.encryptedApiKey }
    return cfg.copy(encryptedApiKey = enc)
  }

  suspend fun fetchGeminiModels(
    rawApiKeyOverride: String? = null,
    baseUrlOverride: String? = null,
    forceRefresh: Boolean = false,
  ): UiState<List<GeminiModelInfo>> {
    val cfg = db.aiDao().findConfig(AiProvider.GEMINI.id)
    val key = rawApiKeyOverride?.trim()?.takeIf { it.isNotBlank() }
      ?: byokStore.getDecryptedSecret(AiProvider.GEMINI.id).ifBlank {
        cfg?.encryptedApiKey?.let { CryptoVault.decryptSecret(it) }.orEmpty()
      }
    val base = baseUrlOverride?.trim()?.takeIf { it.isNotBlank() }
      ?: cfg?.baseUrl?.takeIf { it.isNotBlank() }
      ?: AiProvider.GEMINI.defaultBaseUrl
    return geminiModelRepo.fetchModels(apiKey = key, baseUrl = base, forceRefresh = forceRefresh)
  }

  suspend fun saveAiProviderConfig(
    actor: AuthSessionState,
    provider: AiProvider,
    rawApiKey: String?,
    model: String,
    baseUrl: String,
    setDefault: Boolean,
    setFallback: Boolean,
  ): Result<Unit> {
    val urlErr = aiClient.validateBaseUrl(provider, baseUrl)
    if (urlErr != null) return Result.failure(IllegalArgumentException(urlErr))
    val cur = db.aiDao().findConfig(provider.id) ?: AiKeyConfigEntity(
      providerId = provider.id,
      encryptedApiKey = "",
      keyMask = "",
      baseUrl = provider.defaultBaseUrl,
      selectedModel = provider.defaultModel,
    )
    if (rawApiKey != null) {
      byokStore.saveSecret(provider.id, rawApiKey)
    }
    val mask = if (rawApiKey == null) cur.keyMask else CryptoVault.maskApiKey(rawApiKey)
    val cleanModel = if (provider == AiProvider.GEMINI) {
      geminiModelRepo.normalizeModelId(model).ifBlank { provider.defaultModel }
    } else {
      model.trim().ifBlank { provider.defaultModel }
    }
    db.aiDao().upsertConfig(
      cur.copy(
        encryptedApiKey = "",
        keyMask = mask,
        selectedModel = cleanModel,
        baseUrl = baseUrl.trim().ifBlank { provider.defaultBaseUrl },
      )
    )
    if (setDefault) {
      db.aiDao().setDefaultProvider(provider.id)
      if (cur.isFallback && !setFallback) {
        db.aiDao().setFallbackProvider(if (provider == AiProvider.LOCAL) AiProvider.GEMINI.id else AiProvider.LOCAL.id)
      }
    }
    if (setFallback && !setDefault) {
      db.aiDao().setFallbackProvider(provider.id)
    }
    // Never log raw API key!
    audit(actor.username, "ai.config_update", provider.id, "Model=$cleanModel, Default=$setDefault", "INFO")
    return Result.success(Unit)
  }

  suspend fun testAiProvider(providerId: String): Pair<Boolean, String> {
    val cfg = db.aiDao().findConfig(providerId) ?: return false to "Not found"
    val (ok, msg) = aiClient.testConnection(hydrateSecret(cfg))
    db.aiDao().upsertConfig(cfg.copy(encryptedApiKey = "", lastTestedAt = System.currentTimeMillis(), testStatus = msg.take(120)))
    return ok to msg
  }

  suspend fun ensureConversationExists(userId: Long, conversationId: Long): Long {
    val existing = db.aiDao().findConversation(conversationId)
    if (existing != null) return existing.id
    val now = System.currentTimeMillis()
    val inserted = db.aiDao().insertConversation(
      AiConversationEntity(
        id = if (conversationId == 1L) 1L else 0L,
        userId = userId,
        title = "Kim Vũ Chat",
        presetId = 1L,
        createdAt = now,
        updatedAt = now,
      )
    )
    return if (inserted > 0L) inserted else 1L
  }

  suspend fun createAiConversation(userId: Long, title: String, presetId: Long = 1L): Long {
    val now = System.currentTimeMillis()
    val id = db.aiDao().insertConversation(
      AiConversationEntity(
        userId = userId,
        title = title.trim().ifBlank { "Cuộc trò chuyện mới" },
        presetId = presetId,
        createdAt = now,
        updatedAt = now,
      )
    )
    prefs.setSelectedAiConversationId(id)
    return id
  }

  suspend fun renameAiConversation(conversationId: Long, title: String) {
    val clean = title.trim()
    if (clean.isNotBlank()) {
      db.aiDao().updateConversationTitle(conversationId, clean.take(64), System.currentTimeMillis())
    }
  }

  suspend fun togglePinAiConversation(conv: AiConversationEntity) {
    db.aiDao().setConversationPinned(conv.id, !conv.pinned, System.currentTimeMillis())
  }

  suspend fun selectAiConversationPreset(conversationId: Long, presetId: Long) {
    db.aiDao().setConversationPreset(conversationId, presetId, System.currentTimeMillis())
  }

  suspend fun deleteAiConversation(userId: Long, conversationId: Long): Long {
    db.aiDao().clearMessagesForConversation(conversationId)
    db.aiDao().deleteConversationById(conversationId)
    val remaining = db.aiDao().observeConversations(userId).first()
    val nextId = remaining.firstOrNull()?.id ?: createAiConversation(userId, "Kim Vũ Chat", 1L)
    prefs.setSelectedAiConversationId(nextId)
    return nextId
  }

  suspend fun clearAiConversationMessages(conversationId: Long) {
    db.aiDao().clearMessagesForConversation(conversationId)
    db.aiDao().touchConversation(conversationId, System.currentTimeMillis())
  }

  suspend fun saveCustomPromptPreset(id: Long = 0L, nameVi: String, nameEn: String, systemPrompt: String): Long {
    val cleanVi = nameVi.trim().ifBlank { "Tùy chỉnh" }
    val cleanEn = nameEn.trim().ifBlank { cleanVi }
    val cleanSys = systemPrompt.trim()
    require(cleanSys.isNotBlank()) { "System prompt cannot be blank" }
    return db.aiDao().upsertPromptPreset(
      AiPromptPresetEntity(
        id = id,
        nameVi = cleanVi,
        nameEn = cleanEn,
        systemPrompt = cleanSys,
        isCustom = true,
        updatedAt = System.currentTimeMillis(),
      )
    )
  }

  suspend fun deleteCustomPromptPreset(id: Long) {
    db.aiDao().deleteCustomPromptPreset(id)
  }

  suspend fun exportAiConversationMarkdown(conversationId: Long): String {
    val conv = db.aiDao().findConversation(conversationId)
    val msgs = db.aiDao().getMessagesByConversationOnce(conversationId)
    return buildString {
      appendLine("# ${conv?.title ?: "Kim Vũ AI Chat"}")
      appendLine()
      msgs.forEach { m ->
        val roleLabel = if (m.role == "user") "You" else m.providerUsed.ifBlank { "Kim Vũ AI" }
        appendLine("## $roleLabel (${m.mode})")
        appendLine()
        appendLine(m.content)
        appendLine()
      }
    }
  }

  suspend fun syncAiConversationToNotesIfEnabled(ownerKey: String, conversationId: Long) {
    val cfg = prefs.settingsFlow.first()
    if (!cfg.aiCloudSyncEnabled) return
    val conv = db.aiDao().findConversation(conversationId) ?: return
    val msgs = db.aiDao().getMessagesByConversationOnce(conversationId)
    if (msgs.isEmpty()) return
    val markdown = exportAiConversationMarkdown(conversationId).take(12_000)
    val title = "[AI] ${conv.title}".take(80)
    val existing = db.personalDao().getAllNotesOnce(ownerKey).firstOrNull { it.title == title }
    personalRepo.saveNote(
      ownerKey = ownerKey,
      existingId = existing?.id,
      title = title,
      rawContent = markdown,
      category = NoteCategory.GENERAL,
      pinned = conv.pinned,
      encrypted = false,
    )
  }

  suspend fun retryFailedAiMessage(
    session: AuthSessionState,
    failedMsg: AiMessageEntity,
    ownerKey: String? = null,
    onStreamingChunk: ((String) -> Unit)? = null,
  ): AiCompletionResponse {
    val prompt = failedMsg.failedPrompt?.takeIf { it.isNotBlank() }
      ?: return AiCompletionResponse(false, "Không có nội dung prompt để thử lại.", AiProvider.GEMINI)
    val mode = runCatching { AiMode.valueOf(failedMsg.mode) }.getOrDefault(AiMode.CHAT)
    val convId = failedMsg.conversationId.coerceAtLeast(1L)
    db.aiDao().deleteMessageById(failedMsg.id)
    return sendAiPrompt(
      session = session,
      mode = mode,
      userText = prompt,
      conversationId = convId,
      saveToChat = true,
      insertUserMessage = false,
      ownerKey = ownerKey,
      onStreamingChunk = onStreamingChunk,
    )
  }

  suspend fun sendAiPrompt(
    session: AuthSessionState,
    mode: AiMode,
    userText: String,
    conversationId: Long = 1L,
    saveToChat: Boolean = true,
    insertUserMessage: Boolean = true,
    ownerKey: String? = null,
    freeAiDailyQuotaOverride: Int = AppPreferences.FREE_FIREBASE_AI_DAILY_LIMIT,
    onStreamingChunk: ((String) -> Unit)? = null,
  ): AiCompletionResponse {
    val currentSettings = prefs.settingsFlow.first()
    val lang = currentSettings.language
    val activeConvId = if (saveToChat) ensureConversationExists(session.userId, conversationId) else conversationId
    val conv = db.aiDao().findConversation(activeConvId)
    val preset = conv?.presetId?.let { db.aiDao().findPromptPreset(it) }
    val presetPrompt = preset?.systemPrompt?.takeIf { it.isNotBlank() }

    if (saveToChat && insertUserMessage) {
      db.aiDao().insertMessage(
        AiMessageEntity(
          userId = session.userId,
          conversationId = activeConvId,
          role = "user",
          mode = mode.name,
          content = userText,
        )
      )
      val existingCount = db.aiDao().getMessagesByConversationOnce(activeConvId).size
      val currentTitle = conv?.title.orEmpty()
      if (existingCount <= 1 && (currentTitle == "Kim Vũ Chat" || currentTitle == "Cuộc trò chuyện mới" || currentTitle.startsWith("New Chat"))) {
        val autoTitle = userText.trim().lineSequence().firstOrNull().orEmpty().take(42).ifBlank { "Kim Vũ Chat" }
        db.aiDao().updateConversationTitle(activeConvId, autoTitle, System.currentTimeMillis())
      } else {
        db.aiDao().touchConversation(activeConvId, System.currentTimeMillis())
      }
    }

    val risk = com.example.tools.AiRiskGuard.assess(userText)
    if (risk.blocked) {
      val msg = if (lang == AppLanguage.VI) risk.reasonVi else risk.reasonEn

      if (saveToChat) {
        db.aiDao().insertMessage(
          AiMessageEntity(
            userId = session.userId,
            conversationId = activeConvId,
            role = "assistant",
            mode = mode.name,
            content = msg,
            providerUsed = "AiRiskGuard",
            isError = true,
            errorCode = 403,
          )
        )
      }
      audit(session.username, "ai.risk_blocked", mode.name, "CRITICAL pattern blocked", "ALERT")
      return AiCompletionResponse(false, msg, AiProvider.LOCAL)
    }

    val configs = db.aiDao().observeConfigs().first()
    val primary = configs.firstOrNull { it.isDefault }
      ?: configs.firstOrNull { it.providerId == AiProvider.FIREBASE_AI.id }
      ?: configs.first { it.providerId == AiProvider.LOCAL.id }
    val fallback = configs.firstOrNull { it.isFallback && it.providerId != primary.providerId }

    if (!currentSettings.aiConsentAccepted && primary.providerId != AiProvider.LOCAL.id) {
      val consentErr = runCatching { context.getString(R.string.ai_consent_required_error) }
        .getOrElse { "Vui lòng xác nhận đồng ý gửi dữ liệu tới AI trước khi sử dụng công cụ AI đám mây." }
      return AiCompletionResponse(false, consentErr, AiProvider.fromId(primary.providerId), isAuthError = false)
    }

    val history = db.aiDao().getMessagesByConversationOnce(activeConvId)
      .filter { it.role != "system" && !it.isError }
      .takeLast(8)
      .map { it.role to it.content }

    val lic = evaluateLicense(session.userId)
    val isProUser = lic.planCode != PlanType.FREE.code && lic.isActive
    val allowedTools = ToolDefinitions.allTools.filter { it.aiCallable && it.category in lic.allowedCategories }

    suspend fun runConfig(cfg: AiKeyConfigEntity): AiCompletionResponse {
      val provider = AiProvider.fromId(cfg.providerId)
      if (provider != AiProvider.FIREBASE_AI) {
        return aiClient.complete(
          config = hydrateSecret(cfg),
          mode = mode,
          language = lang,
          userMessage = userText,
          history = history,
          availableTools = allowedTools,
          systemPromptOverride = presetPrompt,
          onStreamingChunk = onStreamingChunk,
        )
      }

      val effectiveQuota = freeAiDailyQuotaOverride.coerceAtLeast(0)
      val (quotaAllowed, _) = prefs.tryConsumeFirebaseAiQuota(
        isProUser = isProUser,
        dailyLimitOverride = effectiveQuota,
      )
      if (!quotaAllowed) {
        val quotaMsg = runCatching {
          context.getString(R.string.ai_free_quota_exhausted, effectiveQuota)
        }.getOrElse {
          "Đã hết $effectiveQuota lượt AI miễn phí hôm nay."
        }
        return AiCompletionResponse(
          success = false,
          text = quotaMsg,
          providerUsed = AiProvider.FIREBASE_AI,
          isRetryableError = false,
          httpCode = 429,
        )
      }

      var finalResp: AiCompletionResponse? = null
      firebaseAi.streamChat(
        modelName = cfg.selectedModel,
        mode = mode,
        language = lang,
        userPrompt = userText,
        history = history,
        allowedTools = allowedTools,
        systemPromptOverride = presetPrompt,
      ).collect { ev ->
        when (ev) {
          is FirebaseAiStreamEvent.Chunk -> onStreamingChunk?.invoke(ev.accumulated)
          is FirebaseAiStreamEvent.Done -> {
            finalResp = AiCompletionResponse(
              success = true,
              text = ev.finalText,
              providerUsed = AiProvider.FIREBASE_AI,
              promptTokens = (userText.length / 4).toLong().coerceAtLeast(1),
              completionTokens = (ev.finalText.length / 4).toLong().coerceAtLeast(1),
              switchedFromModel = ev.switchedFromModel,
              switchedToModel = if (ev.switchedFromModel != null) ev.modelUsed else null,
            )
          }
          is FirebaseAiStreamEvent.Error -> {
            finalResp = AiCompletionResponse(
              success = false,
              text = ev.message,
              providerUsed = AiProvider.FIREBASE_AI,
              isAuthError = ev.isAuthOrAppCheck,
              isRetryableError = !ev.isAuthOrAppCheck && ev.httpCode != 400,
              httpCode = ev.httpCode,
            )
          }
        }
      }
      return finalResp ?: AiCompletionResponse(false, "Firebase AI không phản hồi.", AiProvider.FIREBASE_AI, isRetryableError = true)
    }

    var response = runConfig(primary)
    var usedCfg = primary

    // Brief retry once on transient non-Gemini provider errors (Gemini/Firebase AI already handle internal retries/failover)
    if (!response.success &&
      response.isRetryableError &&
      !response.isAuthError &&
      primary.providerId != AiProvider.FIREBASE_AI.id &&
      primary.providerId != AiProvider.GEMINI.id
    ) {
      kotlinx.coroutines.delay(600)
      response = runConfig(primary)
    }

    // If Firebase AI App Check is rejected on sideloaded debug APK, try configured BYOK key first
    if (!response.success && primary.providerId == AiProvider.FIREBASE_AI.id && response.isAuthError) {
      val configuredByok = configs.firstOrNull {
        it.providerId != AiProvider.FIREBASE_AI.id &&
          it.providerId != AiProvider.LOCAL.id &&
          (it.keyMask.isNotBlank() || byokStore.hasSecret(it.providerId) || it.encryptedApiKey.isNotBlank())
      }
      if (configuredByok != null) {
        val byokResp = runConfig(configuredByok)
        if (byokResp.success) {
          response = byokResp
          usedCfg = configuredByok
        }
      } else {
        response = response.copy(
          text = if (lang == AppLanguage.VI) {
            "Firebase AI chưa xác thực được App Check trên bản APK cài ngoài. Hãy nhấn 'Cài Gemini API Key' hoặc chọn Local / Ollama."
          } else {
            "Firebase AI App Check is unverified on sideloaded APKs. Tap 'Set Gemini API Key' or switch to Local / Ollama."
          }
        )
      }
    }

    // Automatic fallback ONLY on retryable provider errors (429/5xx/network), NEVER on invalid auth key or daily free limit
    if (!response.success && response.isRetryableError && !response.isAuthError && fallback != null) {
      val fbResp = runConfig(fallback)
      if (fbResp.success) {
        val primaryErr = response.text
        response = fbResp.copy(
          text = "[${primary.providerId.uppercase()} (${primaryErr.take(80)}) -> Dự phòng ${fbResp.providerUsed.displayName}]\n${fbResp.text}"
        )
        usedCfg = fallback
      }
    }

    var switchedNotice: String? = null
    if (response.switchedToModel != null && response.switchedFromModel != null) {
      if (usedCfg.providerId != AiProvider.FIREBASE_AI.id) {
        usedCfg = usedCfg.copy(selectedModel = response.switchedToModel)
        db.aiDao().upsertConfig(usedCfg.copy(encryptedApiKey = ""))
      }
      switchedNotice = if (lang == AppLanguage.VI) {
        "Model '${response.switchedFromModel}' tạm bận/không khả dụng, đã tự chuyển sang '${response.switchedToModel}'."
      } else {
        "Model '${response.switchedFromModel}' unavailable/busy, switched automatically to '${response.switchedToModel}'."
      }
      audit(session.username, "ai.model_autoswitch", usedCfg.providerId, "${response.switchedFromModel} -> ${response.switchedToModel}", "INFO")
    }

    if (response.success) {
      db.aiDao().upsertConfig(
        usedCfg.copy(
          encryptedApiKey = "",
          promptTokens = usedCfg.promptTokens + response.promptTokens,
          completionTokens = usedCfg.completionTokens + response.completionTokens,
          totalRequests = usedCfg.totalRequests + 1,
        )
      )
    }

    if (mode == AiMode.AGENT && response.success && response.proposedToolId != "agent_plan") {
      val parsedPlan = com.example.tools.AgentModeEngine.parseAndValidatePlan(userText, response.text)
      if (parsedPlan.isSuccess) {
        response = response.copy(
          proposedToolId = "agent_plan",
          proposedToolParams = mapOf(
            "plan_json" to com.example.tools.AgentModeEngine.serializePlan(parsedPlan.getOrThrow())
          ),
        )
      }
    }

    if (saveToChat) {
      val paramsJson = if (response.proposedToolParams.isNotEmpty()) JSONObject(response.proposedToolParams).toString() else null
      db.aiDao().insertMessage(
        AiMessageEntity(
          userId = session.userId,
          conversationId = activeConvId,
          role = "assistant",
          mode = mode.name,
          content = response.text,
          providerUsed = response.providerUsed.displayName,
          tokensUsed = response.promptTokens + response.completionTokens,
          proposedToolId = response.proposedToolId,
          proposedParamsJson = paramsJson,
          isError = !response.success,
          errorCode = response.httpCode,
          failedPrompt = if (!response.success) userText else null,
          switchedNotice = switchedNotice,
        )
      )
      db.aiDao().touchConversation(activeConvId, System.currentTimeMillis())
      if (response.success && !ownerKey.isNullOrBlank()) {
        runCatching { syncAiConversationToNotesIfEnabled(ownerKey, activeConvId) }
      }
    }
    return response
  }

  suspend fun executeApprovedAgentTool(session: AuthSessionState, message: AiMessageEntity): ToolExecutionResult {
    val toolId = message.proposedToolId ?: return ToolExecutionResult("unknown", false, "No tool proposed")
    val params = runCatching {
      val obj = JSONObject(message.proposedParamsJson ?: "{}")
      buildMap { obj.keys().forEach { k -> put(k, obj.optString(k)) } }
    }.getOrDefault(emptyMap())
    val res = runTool(session, toolId, params)
    db.aiDao().updateMessage(message.copy(toolExecuted = true))
    db.aiDao().insertMessage(
      AiMessageEntity(
        userId = session.userId,
        conversationId = message.conversationId.coerceAtLeast(1L),
        role = "assistant",
        mode = AiMode.AGENT.name,
        content = "[Tool Result: $toolId]\n${res.summary}\n${res.rawOutput.take(1200)}",
        providerUsed = "ToolEngine",
      )
    )
    audit(session.username, "ai.agent_tool_run", toolId, "success=${res.success}", "INFO")
    return res
  }

  suspend fun executeAgentPlanStep(
    session: AuthSessionState,
    message: AiMessageEntity,
    stepId: String,
    userConfirmed: Boolean = false,
    strongConfirmed: Boolean = false,
  ): com.example.tools.AgentPlan? {
    val rawParams = message.proposedParamsJson ?: return null
    val planJson = runCatching { JSONObject(rawParams).optString("plan_json").ifBlank { rawParams } }
      .getOrDefault(rawParams)
    var plan = com.example.tools.AgentModeEngine.deserializePlan(planJson) ?: return null
    if (plan.aborted) return plan

    val stepIdx = plan.steps.indexOfFirst { it.id == stepId }
    if (stepIdx < 0) return plan
    val step = plan.steps[stepIdx]
    val spec = com.example.tools.AgentToolRegistry.findTool(step.tool) ?: return plan

    val decision = com.example.tools.AgentModeEngine.evaluateStepPolicy(
      spec = spec,
      params = step.params,
      sessionTainted = plan.sessionTainted,
    )
    if (decision.blocked && !strongConfirmed) {
      val updatedStep = step.copy(
        effectiveTier = decision.tier,
        status = com.example.tools.AgentStepStatus.BLOCKED,
        policyReasonVi = decision.reasonVi,
        policyReasonEn = decision.reasonEn,
      )
      plan = updatePlanStepAndChain(plan, stepIdx, updatedStep, session.username, "ai.agent_step_blocked", step.tool, "ALERT")
      saveUpdatedAgentPlan(message, plan)
      return plan
    }
    if (decision.requiresStrongConfirm && !strongConfirmed) return plan
    if (decision.requiresApproval && !userConfirmed) return plan

    val startedAt = System.currentTimeMillis()
    val cfg = prefs.settingsFlow.first()
    val workspaceDir = java.io.File(context.filesDir, "agent_workspace").apply { mkdirs() }
    val result = runAgentToolStep(
      step = step,
      workspaceDir = workspaceDir,
      localServerUrl = cfg.backendUrl,
      localSessionToken = cfg.localServerToken,
    )
    val duration = System.currentTimeMillis() - startedAt
    val (verified, verifyNote) = com.example.tools.AgentModeEngine.verifyStepOutcome(
      step = step,
      exitCode = result.exitCode,
      stdout = result.stdout,
      stderr = result.stderr,
    )
    val safeStdout = if (result.untrustedOutput && result.stdout.isNotBlank()) {
      com.example.tools.AgentModeEngine.wrapUntrustedData(step.tool, result.stdout)
    } else {
      result.stdout
    }
    val updatedStep = step.copy(
      effectiveTier = decision.tier,
      status = if (verified && result.success) com.example.tools.AgentStepStatus.VERIFIED else com.example.tools.AgentStepStatus.FAILED,
      stdout = safeStdout.take(2000),
      stderr = result.stderr.take(1000),
      exitCode = result.exitCode,
      diffPreview = result.diffPreview,
      verified = verified,
      verificationNote = verifyNote,
      durationMs = duration,
    )
    plan = updatePlanStepAndChain(
      plan = plan,
      stepIdx = stepIdx,
      updatedStep = updatedStep,
      actor = session.username,
      action = "ai.agent_step_exec",
      target = "${step.tool}:${step.id}",
      severity = if (verified) "INFO" else "WARN",
    )
    if (step.producesUntrustedData || result.untrustedOutput) {
      plan = com.example.tools.AgentModeEngine.applySessionTaint(plan)
    }
    saveUpdatedAgentPlan(message, plan)
    return plan
  }

  suspend fun abortAgentPlan(session: AuthSessionState, message: AiMessageEntity): com.example.tools.AgentPlan? {
    com.example.tools.PrivilegeAndTermuxBridge.stopActiveExecution(
      localServerUrl = prefs.settingsFlow.first().backendUrl,
      localSessionToken = prefs.settingsFlow.first().localServerToken,
    )
    val rawParams = message.proposedParamsJson ?: return null
    val planJson = runCatching { JSONObject(rawParams).optString("plan_json").ifBlank { rawParams } }
      .getOrDefault(rawParams)
    var plan = com.example.tools.AgentModeEngine.deserializePlan(planJson) ?: return null
    val updatedSteps = plan.steps.map { s ->
      if (s.status == com.example.tools.AgentStepStatus.PENDING ||
        s.status == com.example.tools.AgentStepStatus.AWAITING_APPROVAL ||
        s.status == com.example.tools.AgentStepStatus.AWAITING_STRONG_CONFIRM ||
        s.status == com.example.tools.AgentStepStatus.RUNNING
      ) {
        s.copy(status = com.example.tools.AgentStepStatus.SKIPPED, verificationNote = "Aborted by user")
      } else {
        s
      }
    }
    val prevHash = plan.evidenceHeadHash
    val ts = System.currentTimeMillis()
    val canonical = com.example.tools.AgentModeEngine.canonicalAuditData(ts, session.username, "ai.agent_abort", plan.planId, "Aborted by user")
    val nextHash = com.example.tools.AgentModeEngine.computeChainedHash(prevHash, canonical)
    plan = plan.copy(aborted = true, steps = updatedSteps, evidenceHeadHash = nextHash)
    audit(session.username, "ai.agent_abort", plan.planId, "Aborted by user [chain=$nextHash prev=$prevHash]", "WARN")
    saveUpdatedAgentPlan(message.copy(toolExecuted = true), plan)
    return plan
  }

  suspend fun exportAgentEvidenceMarkdown(conversationId: Long): String {
    val baseMarkdown = exportAiConversationMarkdown(conversationId)
    val msgs = db.aiDao().getMessagesByConversationOnce(conversationId)
    val planMsg = msgs.lastOrNull { it.proposedToolId == "agent_plan" && !it.proposedParamsJson.isNullOrBlank() }
      ?: return baseMarkdown
    val rawParams = planMsg.proposedParamsJson ?: return baseMarkdown
    val planJson = runCatching { JSONObject(rawParams).optString("plan_json").ifBlank { rawParams } }
      .getOrDefault(rawParams)
    val plan = com.example.tools.AgentModeEngine.deserializePlan(planJson) ?: return baseMarkdown
    val auditLogs = db.systemDao().observeAuditLogs().first()
      .filter { it.action.startsWith("ai.agent_") }
      .reversed()
    val chainRecords = mutableListOf<com.example.tools.ChainedAuditRecord>()
    var prev = com.example.tools.AgentModeEngine.GENESIS_HASH
    auditLogs.forEach { log ->
      val canonical = com.example.tools.AgentModeEngine.canonicalAuditData(log.timestamp, log.actor, log.action, log.target, log.details)
      val hash = com.example.tools.AgentModeEngine.computeChainedHash(prev, canonical)
      chainRecords.add(
        com.example.tools.ChainedAuditRecord(
          timestamp = log.timestamp,
          actor = log.actor,
          action = log.action,
          target = log.target,
          details = log.details,
          prevHash = prev,
          hash = hash,
        )
      )
      prev = hash
    }
    return com.example.tools.AgentModeEngine.buildEvidenceMarkdown(plan, baseMarkdown, chainRecords)
  }

  private suspend fun updatePlanStepAndChain(
    plan: com.example.tools.AgentPlan,
    stepIdx: Int,
    updatedStep: com.example.tools.AgentPlanStep,
    actor: String,
    action: String,
    target: String,
    severity: String,
  ): com.example.tools.AgentPlan {
    val steps = plan.steps.toMutableList().apply { set(stepIdx, updatedStep) }
    val ts = System.currentTimeMillis()
    val details = "status=${updatedStep.status.name} exit=${updatedStep.exitCode} verified=${updatedStep.verified}"
    val canonical = com.example.tools.AgentModeEngine.canonicalAuditData(ts, actor, action, target, details)
    val nextHash = com.example.tools.AgentModeEngine.computeChainedHash(plan.evidenceHeadHash, canonical)
    audit(actor, action, target, "$details [chain=$nextHash prev=${plan.evidenceHeadHash}]", severity)
    return plan.copy(steps = steps, evidenceHeadHash = nextHash)
  }

  private suspend fun saveUpdatedAgentPlan(
    message: AiMessageEntity,
    plan: com.example.tools.AgentPlan,
  ) {
    val allFinished = plan.aborted || plan.steps.all {
      it.status == com.example.tools.AgentStepStatus.VERIFIED ||
        it.status == com.example.tools.AgentStepStatus.FAILED ||
        it.status == com.example.tools.AgentStepStatus.BLOCKED ||
        it.status == com.example.tools.AgentStepStatus.SKIPPED
    }
    val wrappedJson = JSONObject().put("plan_json", com.example.tools.AgentModeEngine.serializePlan(plan)).toString()
    db.aiDao().updateMessage(
      message.copy(
        proposedParamsJson = wrappedJson,
        toolExecuted = allFinished,
      )
    )
  }

  private suspend fun runAgentToolStep(
    step: com.example.tools.AgentPlanStep,
    workspaceDir: java.io.File,
    localServerUrl: String,
    localSessionToken: String,
  ): com.example.tools.AgentToolResult {
    return when (step.tool) {
      "workspace_shell" -> {
        val cmd = step.params["command"].orEmpty().trim()
        val state = com.example.tools.PrivilegeAndTermuxBridge.executeTermuxCommand(
          context = context,
          command = cmd,
          localServerUrl = localServerUrl,
          localSessionToken = localSessionToken,
        )
        com.example.tools.AgentToolResult(
          success = (state.exitCode ?: 1) == 0,
          stdout = state.stdout,
          stderr = state.stderr,
          exitCode = state.exitCode,
          untrustedOutput = true,
        )
      }
      "network_diagnostics" -> {
        val op = step.params["op"].orEmpty().lowercase()
        val target = step.params["target"].orEmpty().trim()
        val cmd = when (op) {
          "ping" -> "ping -c 3 $target"
          "dig" -> "dig +short $target"
          else -> "traceroute -m 10 $target"
        }
        val state = com.example.tools.PrivilegeAndTermuxBridge.executeTermuxCommand(
          context = context,
          command = cmd,
          localServerUrl = localServerUrl,
          localSessionToken = localSessionToken,
        )
        com.example.tools.AgentToolResult(
          success = (state.exitCode ?: 1) == 0,
          stdout = state.stdout,
          stderr = state.stderr,
          exitCode = state.exitCode,
          untrustedOutput = true,
        )
      }
      "workspace_file_read" -> {
        val relPath = step.params["path"].orEmpty().trim().trimStart('/')
        val targetFile = java.io.File(workspaceDir, relPath).canonicalFile
        if (!targetFile.path.startsWith(workspaceDir.canonicalPath)) {
          com.example.tools.AgentToolResult(false, stderr = "Path traversal blocked", exitCode = 126)
        } else if (!targetFile.exists()) {
          com.example.tools.AgentToolResult(false, stderr = "File not found: $relPath", exitCode = 1)
        } else {
          com.example.tools.AgentToolResult(
            success = true,
            stdout = targetFile.readText().take(8000),
            exitCode = 0,
            untrustedOutput = true,
          )
        }
      }
      "workspace_file_write" -> {
        val relPath = step.params["path"].orEmpty().trim().trimStart('/')
        val content = step.params["content"].orEmpty()
        val targetFile = java.io.File(workspaceDir, relPath).canonicalFile
        if (!targetFile.path.startsWith(workspaceDir.canonicalPath)) {
          com.example.tools.AgentToolResult(false, stderr = "Path traversal blocked", exitCode = 126)
        } else {
          val oldContent = if (targetFile.exists()) targetFile.readText() else ""
          targetFile.parentFile?.mkdirs()
          targetFile.writeText(content)
          val diff = "--- a/$relPath\n+++ b/$relPath\n-${oldContent.take(300)}\n+${content.take(300)}"
          com.example.tools.AgentToolResult(
            success = true,
            stdout = "Wrote ${content.length} chars to $relPath",
            exitCode = 0,
            diffPreview = diff,
          )
        }
      }
      "http_request" -> {
        val url = step.params["url"].orEmpty().trim()
        if (!com.example.tools.AgentToolRegistry.isAllowlistedHttpUrl(url)) {
          com.example.tools.AgentToolResult(false, stderr = "Domain not allowlisted", exitCode = 126)
        } else {
          runCatching {
            val client = okhttp3.OkHttpClient.Builder()
              .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
              .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
              .build()
            val req = okhttp3.Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
              com.example.tools.AgentToolResult(
                success = resp.isSuccessful,
                stdout = resp.body?.string().orEmpty().take(4000),
                exitCode = if (resp.isSuccessful) 0 else resp.code,
                untrustedOutput = true,
              )
            }
          }.getOrElse { e ->
            com.example.tools.AgentToolResult(false, stderr = e.message.orEmpty(), exitCode = 1)
          }
        }
      }
      "internal_utility" -> {
        val op = step.params["op"].orEmpty().lowercase()
        val input = step.params["input"].orEmpty()
        val out = when (op) {
          "json_format" -> runCatching { JSONObject(input).toString(2) }.getOrElse { "Invalid JSON: ${it.message}" }
          "base64_decode" -> runCatching { String(java.util.Base64.getDecoder().decode(input)) }.getOrElse { "Invalid Base64" }
          else -> "Utility '$op' executed (${input.length} chars)"
        }
        com.example.tools.AgentToolResult(success = true, stdout = out, exitCode = 0)
      }
      else -> com.example.tools.AgentToolResult(false, stderr = "Unsupported tool: ${step.tool}", exitCode = 1)
    }
  }

  // ==================== NOTIFICATIONS, UPDATES, BACKUP ====================
  suspend fun broadcastNotification(
    actor: AuthSessionState,
    titleVi: String,
    titleEn: String,
    bodyVi: String,
    bodyEn: String,
    kind: String,
    versionTag: String? = null,
  ): Result<Unit> {
    if (!hasPerm(actor, AdminPermission.NOTIFICATIONS_MANAGE)) return denied(actor, "notif.send")
    db.systemDao().insertNotification(
      NotificationEntity(
        titleVi = titleVi,
        titleEn = titleEn.ifBlank { titleVi },
        bodyVi = bodyVi,
        bodyEn = bodyEn.ifBlank { bodyVi },
        kind = kind,
        versionTag = versionTag,
      )
    )
    audit(actor.username, "notification.broadcast", kind, titleVi, "INFO")
    return Result.success(Unit)
  }

  suspend fun exportEncryptedBackup(actor: AuthSessionState, passphrase: String): Result<String> {
    if (passphrase.length < 8) return Result.failure(IllegalArgumentException("Mật khẩu sao lưu phải >= 8 ký tự."))
    val plans = db.licenseDao().observePlans().first()
    val campaigns = db.paymentDao().observeCampaigns().first()
    val payload = JSONObject().apply {
      put("exportedAt", System.currentTimeMillis())
      put("exportedBy", actor.username)
      put("plans", JSONArray().apply {
        plans.forEach { p ->
          put(JSONObject().put("code", p.code).put("priceVnd", p.priceVnd).put("durationDays", p.durationDays).put("offlineGraceHours", p.offlineGraceHours))
        }
      })
      put("campaignsCount", campaigns.size)
    }.toString()
    val encrypted = CryptoVault.encryptWithPassphrase(payload, passphrase)
    audit(actor.username, "backup.export", "encrypted_vuzbak", "Exported ${plans.size} plans", "INFO")
    return Result.success(encrypted)
  }

  suspend fun restoreEncryptedBackup(actor: AuthSessionState, encryptedJson: String, passphrase: String): Result<String> {
    if (actor.role != UserRole.SUPER_ADMIN) {
      return denied(actor, "backup.restore_plans")
    }
    val plain = CryptoVault.decryptWithPassphrase(encryptedJson, passphrase)
      ?: return Result.failure(IllegalArgumentException("Giải mã thất bại (sai mật khẩu hoặc tệp hỏng)."))
    val obj = JSONObject(plain)
    val plansArr = obj.optJSONArray("plans") ?: JSONArray()
    var restored = 0
    for (i in 0 until plansArr.length()) {
      val item = plansArr.getJSONObject(i)
      val existing = db.licenseDao().findPlan(item.getString("code"))
      if (existing != null) {
        db.licenseDao().upsertPlan(
          existing.copy(
            priceVnd = item.optLong("priceVnd", existing.priceVnd),
            durationDays = item.optInt("durationDays", existing.durationDays),
            offlineGraceHours = item.optInt("offlineGraceHours", existing.offlineGraceHours),
          )
        )
        restored++
      }
    }
    audit(actor.username, "backup.restore", "encrypted_vuzbak", "Restored $restored plan configs", "WARN")
    return Result.success("Khôi phục thành công $restored cấu hình gói từ bản sao lưu mã hóa.")
  }

  // ==================== POMODORO & ENCRYPTED VAULT ====================
  fun observePomodoroSessions(ownerKey: String): Flow<List<PomodoroSessionEntity>> =
    db.pomodoroDao().observeAll(ownerKey)

  suspend fun savePomodoroSession(ownerKey: String, label: String, focusMinutes: Int, breakMinutes: Int) {
    db.pomodoroDao().insert(
      PomodoroSessionEntity(
        id = "pomo_${System.currentTimeMillis()}_${CryptoVault.generateToken(3)}",
        ownerKey = ownerKey,
        label = label.trim().ifBlank { "Focus" },
        focusMinutes = focusMinutes.coerceIn(1, 180),
        breakMinutes = breakMinutes.coerceIn(1, 60),
      )
    )
  }

  fun observeVaultEntries(ownerKey: String): Flow<List<VaultEntryEntity>> =
    db.vaultDao().observeForOwner(ownerKey)

  suspend fun saveVaultEntry(
    ownerKey: String,
    existingId: String?,
    title: String,
    username: String,
    rawSecret: String,
    category: String,
    note: String,
    isProUser: Boolean,
  ): Result<Unit> {
    if (existingId.isNullOrBlank() && !isProUser && db.vaultDao().countForOwner(ownerKey) >= 5) {
      return Result.failure(IllegalStateException("Gói Free giới hạn tối đa 5 mục Két mật khẩu. Nâng cấp Pro để lưu không giới hạn."))
    }
    require(title.isNotBlank() && rawSecret.isNotBlank()) { "Tiêu đề và mật khẩu không được trống." }
    val id = existingId ?: "vault_${System.currentTimeMillis()}_${CryptoVault.generateToken(4)}"
    val enc = CryptoVault.encryptSecret(rawSecret)
    db.vaultDao().upsert(
      VaultEntryEntity(
        id = id,
        ownerKey = ownerKey,
        title = title.trim(),
        username = username.trim(),
        encryptedSecret = enc,
        category = category.uppercase().ifBlank { "APP" },
        note = note.trim(),
        updatedAt = System.currentTimeMillis(),
      )
    )
    audit("vault", "vault.save", title.trim(), "AES-256-GCM encrypted entry", "INFO")
    return Result.success(Unit)
  }

  fun decryptVaultSecret(entry: VaultEntryEntity): String = CryptoVault.decryptSecret(entry.encryptedSecret)

  suspend fun deleteVaultEntry(id: String) {
    db.vaultDao().delete(id)
    audit("vault", "vault.delete", id.take(16), "Deleted vault entry", "INFO")
  }

  /**
   * Permanent in-app Account & All Data deletion (Google Play Data Safety & VN Decree 13/2023).
   * Wipes Room tables, Keystore-encrypted BYOK/Bot stores, DataStore prefs, Firestore user subtree,
   * and deletes the Firebase Auth account when signed in.
   */
  suspend fun deleteAccountAndAllData(
    ownerKey: String,
    localSession: AuthSessionState?,
    firebaseUser: FirebaseUser?,
  ): Result<String> {
    var cloudNotice: String? = null
    if (firebaseUser != null) {
      val cloudDel = personalRepo.cloudSync.deleteAllUserCloudData(firebaseUser.uid)
      if (cloudDel.isFailure) {
        cloudNotice = cloudDel.exceptionOrNull()?.message
      }
      runCatching {
        firebaseUser.delete().await()
      }.onFailure { err ->
        if (err is FirebaseAuthRecentLoginRequiredException) {
          cloudNotice = "Cần đăng nhập lại gần đây để xóa hoàn toàn tài khoản Firebase Auth (dữ liệu trên thiết bị & Firestore đã được xóa)."
        } else if (cloudNotice == null) {
          cloudNotice = err.localizedMessage
        }
      }
    }

    // Clear personal records across active owner + guest bucket
    listOf(ownerKey, "guest").distinct().forEach { key ->
      db.personalDao().clearNotesForOwner(key)
      db.personalDao().clearTodosForOwner(key)
      db.personalDao().clearExpensesForOwner(key)
      db.pomodoroDao().deleteAllForOwner(key)
      db.vaultDao().deleteAllForOwner(key)
    }

    // Clear BYOK / Bot encrypted stores and AI/Tool history
    byokStore.clearAll()
    botConnectorStore.clearAll()
    db.aiDao().clearAllKeyMetadata()

    val uidList = listOfNotNull(localSession?.userId, 0L).distinct()
    uidList.forEach { uid ->
      db.aiDao().clearMessages(uid)
      db.aiDao().clearConversationsForUser(uid)
      db.toolDao().clearHistory(uid)
    }

    if (localSession != null && localSession.userId > 0L) {
      db.sessionDao().deleteUserSessions(localSession.userId)
      db.licenseDao().deleteUserLicenses(localSession.userId)
      db.paymentDao().deleteUserPayments(localSession.userId)
      db.userDao().deleteById(localSession.userId)
    }

    proEntitlementCache = null
    prefs.clearAllPreferences()

    return if (cloudNotice.isNullOrBlank()) {
      Result.success("Đã xóa hoàn toàn tài khoản và toàn bộ dữ liệu cá nhân.")
    } else {
      Result.success("Đã xóa toàn bộ dữ liệu cục bộ. Lưu ý đám mây: $cloudNotice")
    }
  }

  // ==================== INTERNAL HELPERS ====================
  private suspend fun grantLicenseInternal(
    userId: Long,
    planCode: String,
    actor: String,
    overrideDays: Int? = null,
  ) {
    val plan = db.licenseDao().findPlan(planCode) ?: return
    val current = db.licenseDao().getActiveLicenseForUser(userId)
    val now = System.currentTimeMillis()
    val days = overrideDays ?: plan.durationDays

    val baseStart = if (current != null && current.expiresAt != null && current.expiresAt > now && current.planCode == plan.code) {
      current.expiresAt
    } else {
      now
    }
    val expiresAt = if (days <= 0) null else baseStart + days * 86_400_000L
    val graceHours = plan.offlineGraceHours.coerceIn(1, 168)
    val graceUntil = now + graceHours * 3_600_000L

    db.licenseDao().revokeActiveForUser(userId)
    val targetDevice = current?.deviceId ?: deviceId
    val existingHashes = current?.let { parseBoundHashes(it.boundDeviceHashesCsv, it.deviceId) }.orEmpty()
    val mergedHashes = (existingHashes + deviceHash).distinct().take(Ed25519Verifier.MAX_DEVICES_PER_LICENSE)
    val hashesCsv = mergedHashes.joinToString(",")
    val payload = licensePayload(userId, plan.code, targetDevice, expiresAt, graceUntil, hashesCsv)
    db.licenseDao().insertLicense(
      UserLicenseEntity(
        userId = userId,
        planCode = plan.code,
        deviceId = targetDevice,
        boundDeviceHashesCsv = hashesCsv,
        transferCount = mergedHashes.size,
        activatedAt = now,
        expiresAt = expiresAt,
        lastVerifiedAt = now,
        offlineGraceUntil = graceUntil,
        signatureHmac = CryptoVault.signLicensePayload(payload),
      )
    )
    proEntitlementCache = null
    audit(actor, "license.grant", "user:$userId", "Plan=${plan.code}, Days=$days, Devices=${mergedHashes.size}/2", "INFO")
  }

  private fun licensePayload(
    userId: Long,
    planCode: String,
    devId: String,
    expiresAt: Long?,
    graceUntil: Long,
    hashesCsv: String = "",
  ): String = "$userId|$planCode|$devId|${expiresAt ?: 0L}|$graceUntil|$hashesCsv"

  private fun legacyLicensePayload(
    userId: Long,
    planCode: String,
    devId: String,
    expiresAt: Long?,
    graceUntil: Long,
  ): String = "$userId|$planCode|$devId|${expiresAt ?: 0L}|$graceUntil"

  private fun parseCategories(csv: String?): Set<ToolCategory> {
    if (csv.isNullOrBlank()) return ToolCategory.entries.toSet()
    return csv.split(",").mapNotNull { id ->
      ToolCategory.entries.firstOrNull { it.id == id.trim() }
    }.toSet()
  }

  private fun hasPerm(actor: AuthSessionState, perm: AdminPermission): Boolean {
    return actor.role == UserRole.SUPER_ADMIN || (actor.role == UserRole.ADMIN && perm in actor.permissions)
  }

  private suspend fun <T> denied(actor: AuthSessionState, action: String): Result<T> {
    audit(actor.username, "rbac.denied", action, "Role=${actor.role.dbValue}", "ALERT")
    return Result.failure(SecurityException("Không đủ quyền thực hiện: $action"))
  }

  suspend fun audit(actor: String, action: String, target: String, details: String, severity: String) {
    val prevHash = db.systemDao().getLatestAuditLog()?.hash?.takeIf { it.isNotBlank() }
      ?: com.example.tools.AgentModeEngine.GENESIS_HASH
    val ts = System.currentTimeMillis()
    val canonical = com.example.tools.AgentModeEngine.canonicalAuditData(ts, actor, action, target, details)
    val hash = com.example.tools.AgentModeEngine.computeChainedHash(prevHash, canonical)
    db.systemDao().insertAudit(
      AuditLogEntity(
        timestamp = ts,
        actor = actor,
        action = action,
        target = target,
        details = details,
        severity = severity,
        prevHash = prevHash,
        hash = hash,
      )
    )
  }
}
