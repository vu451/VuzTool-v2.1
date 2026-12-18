package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.core.ai.GeminiModelInfo
import com.example.core.common.UiState
import com.example.core.config.FeatureGate
import com.example.core.config.RemoteConfigRepository
import com.example.core.config.RemoteConfigState
import com.example.core.config.RemoteConfigWorker
import com.example.core.security.BotConnectorSummary
import com.example.data.local.*
import com.example.data.model.*
import com.example.data.remote.AiDoctorReport
import com.example.data.remote.AppUpdateInfo
import com.example.data.remote.BackendProbeResult
import com.example.data.remote.GoogleAuthHelper
import com.example.data.remote.VersionComparator
import com.example.data.remote.VuzBotMetricsSnapshot
import com.example.data.repo.E2EBackupManager
import com.example.data.repo.VuzRepository
import com.example.security.DistributionPolicy
import com.example.ui.theme.VuzStrings
import com.example.tools.AndroidWorkflowApprovalNotifier
import com.example.tools.ApkInstallManager
import com.example.tools.ModBackupRecord
import com.example.tools.OtaDownloadWorker
import com.example.tools.PluginCapability
import com.example.tools.PluginDownloadWorker
import com.example.tools.PluginSandboxEnforcer
import com.example.tools.SignedCatalogPlugin
import com.example.tools.SignedPluginManager
import com.example.tools.VerifiedPluginCatalog
import com.example.tools.VuzPkgInspectResult
import com.example.tools.VuzPluginType
import com.example.tools.WorkflowCodec
import com.example.tools.WorkflowEngine
import com.example.tools.WorkflowSchedulerWorker
import com.example.tools.WorkflowStep
import com.example.tools.WorkflowTrigger
import com.example.ui.components.OtaUiState
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class ToolRunUiState(
  val runningToolId: String? = null,
  val lastResult: ToolExecutionResult? = null,
)

data class BotChatTurn(
  val id: Long = System.nanoTime(),
  val isUser: Boolean,
  val text: String,
  val timestampMs: Long = System.currentTimeMillis(),
)

class VuzViewModel(application: Application) : AndroidViewModel(application) {
  val repo = VuzRepository.shared(application)

  private val _session = MutableStateFlow<AuthSessionState?>(null)
  val session: StateFlow<AuthSessionState?> = _session.asStateFlow()

  private val _isBooting = MutableStateFlow(true)
  val isBooting: StateFlow<Boolean> = _isBooting.asStateFlow()

  private val _licenseSummary = MutableStateFlow<LicenseStatusSummary?>(null)
  val licenseSummary: StateFlow<LicenseStatusSummary?> = _licenseSummary.asStateFlow()

  private val _statusBanner = MutableStateFlow<String?>(null)
  val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

  private val _recoveryCodesOnce = MutableStateFlow<List<String>?>(null)
  val recoveryCodesOnce: StateFlow<List<String>?> = _recoveryCodesOnce.asStateFlow()

  private val _toolRunState = MutableStateFlow(ToolRunUiState())
  val toolRunState: StateFlow<ToolRunUiState> = _toolRunState.asStateFlow()

  private val _aiSending = MutableStateFlow(false)
  val aiSending: StateFlow<Boolean> = _aiSending.asStateFlow()

  private val _streamingAiText = MutableStateFlow<String?>(null)
  val streamingAiText: StateFlow<String?> = _streamingAiText.asStateFlow()

  private val _geminiModelsState = MutableStateFlow<UiState<List<GeminiModelInfo>>>(UiState.Empty)
  val geminiModelsState: StateFlow<UiState<List<GeminiModelInfo>>> = _geminiModelsState.asStateFlow()

  private val _aiDoctorReport = MutableStateFlow<AiDoctorReport?>(null)
  val aiDoctorReport: StateFlow<AiDoctorReport?> = _aiDoctorReport.asStateFlow()

  private val _aiDoctorRunning = MutableStateFlow(false)
  val aiDoctorRunning: StateFlow<Boolean> = _aiDoctorRunning.asStateFlow()

  private val _backendProbe = MutableStateFlow<BackendProbeResult?>(null)
  val backendProbe: StateFlow<BackendProbeResult?> = _backendProbe.asStateFlow()

  private val _availableUpdate = MutableStateFlow<AppUpdateInfo?>(null)
  val availableUpdate: StateFlow<AppUpdateInfo?> = _availableUpdate.asStateFlow()

  private val _updateDialogVisible = MutableStateFlow(false)
  val updateDialogVisible: StateFlow<Boolean> = _updateDialogVisible.asStateFlow()

  private val _checkingUpdate = MutableStateFlow(false)
  val checkingUpdate: StateFlow<Boolean> = _checkingUpdate.asStateFlow()

  private val _botSummary = MutableStateFlow(BotConnectorSummary())
  val botSummary: StateFlow<BotConnectorSummary> = _botSummary.asStateFlow()

  private val _botActionStatus = MutableStateFlow<String?>(null)
  val botActionStatus: StateFlow<String?> = _botActionStatus.asStateFlow()

  private val _botBusy = MutableStateFlow(false)
  val botBusy: StateFlow<Boolean> = _botBusy.asStateFlow()

  private val _vuzBotMetrics = MutableStateFlow<VuzBotMetricsSnapshot?>(null)
  val vuzBotMetrics: StateFlow<VuzBotMetricsSnapshot?> = _vuzBotMetrics.asStateFlow()

  private val _botChatMessages = MutableStateFlow<List<BotChatTurn>>(emptyList())
  val botChatMessages: StateFlow<List<BotChatTurn>> = _botChatMessages.asStateFlow()

  private val _signedCatalog = MutableStateFlow(SignedPluginManager.loadBuiltInVerifiedCatalog())
  val signedCatalog: StateFlow<VerifiedPluginCatalog> = _signedCatalog.asStateFlow()

  private val _catalogSyncing = MutableStateFlow(false)
  val catalogSyncing: StateFlow<Boolean> = _catalogSyncing.asStateFlow()

  private val _catalogError = MutableStateFlow<String?>(null)
  val catalogError: StateFlow<String?> = _catalogError.asStateFlow()

  private val _pendingVuzPkgInspect = MutableStateFlow<VuzPkgInspectResult?>(null)
  val pendingVuzPkgInspect: StateFlow<VuzPkgInspectResult?> = _pendingVuzPkgInspect.asStateFlow()

  private val _modBackups = MutableStateFlow<Map<String, ModBackupRecord>>(repo.listModBackups())
  val modBackups: StateFlow<Map<String, ModBackupRecord>> = _modBackups.asStateFlow()

  private val _activeDownloadWorkId = MutableStateFlow<UUID?>(null)
  private val _activeDownloadPluginId = MutableStateFlow<String?>(null)
  val activeDownloadPluginId: StateFlow<String?> = _activeDownloadPluginId.asStateFlow()

  private val _activeDownloadProgress = MutableStateFlow<Int?>(null)
  val activeDownloadProgress: StateFlow<Int?> = _activeDownloadProgress.asStateFlow()

  private val _downloadedPluginPaths = MutableStateFlow<Map<String, String>>(emptyMap())
  val downloadedPluginPaths: StateFlow<Map<String, String>> = _downloadedPluginPaths.asStateFlow()

  private val _otaWorkId = MutableStateFlow<UUID?>(null)
  private val _otaDownloadProgress = MutableStateFlow<Int?>(null)
  val otaDownloadProgress: StateFlow<Int?> = _otaDownloadProgress.asStateFlow()

  private val _otaUiState = MutableStateFlow<OtaUiState>(OtaUiState.Idle)
  val otaUiState: StateFlow<OtaUiState> = _otaUiState.asStateFlow()

  private val _signatureMigrationVisible = MutableStateFlow(false)
  val signatureMigrationVisible: StateFlow<Boolean> = _signatureMigrationVisible.asStateFlow()

  private val _remoteConfigState = MutableStateFlow(RemoteConfigState.SAFE_DEFAULT)
  val remoteConfigState: StateFlow<RemoteConfigState> = _remoteConfigState.asStateFlow()

  private val _appLocked = MutableStateFlow(false)
  val appLocked: StateFlow<Boolean> = _appLocked.asStateFlow()

  private val _webWatchCheckingId = MutableStateFlow<String?>(null)
  val webWatchCheckingId: StateFlow<String?> = _webWatchCheckingId.asStateFlow()

  private val _backendUsername = MutableStateFlow("")
  val backendUsername: StateFlow<String> = _backendUsername.asStateFlow()

  private val _licenseSyncing = MutableStateFlow(false)
  val licenseSyncing: StateFlow<Boolean> = _licenseSyncing.asStateFlow()

  private var autoUpdateChecked = false

  val settings: StateFlow<SystemSettingsState> = repo.observeSettings()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SystemSettingsState())

  val superAdminCount: StateFlow<Int> = repo.observeSuperAdminCount()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1)

  val plans: StateFlow<List<LicensePlanEntity>> = repo.observePlans()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val toolConfigs: StateFlow<List<ToolConfigEntity>> = repo.observeToolConfigs()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val aiConfigs: StateFlow<List<AiKeyConfigEntity>> = repo.observeAiConfigs()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val plugins: StateFlow<List<PluginEntity>> = repo.observePlugins()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val notifications: StateFlow<List<NotificationEntity>> = repo.observeNotifications()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val campaigns: StateFlow<List<CampaignEntity>> = repo.observeCampaigns()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allUsers: StateFlow<List<UserEntity>> = repo.observeAllUsers()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val activeSessions: StateFlow<List<SessionEntity>> = repo.observeActiveSessions()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allPayments: StateFlow<List<PaymentRequestEntity>> = repo.observeAllPayments()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allCodes: StateFlow<List<ActivationCodeEntity>> = repo.observeCodes()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val auditLogs: StateFlow<List<AuditLogEntity>> = repo.observeAuditLogs()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allToolHistory: StateFlow<List<ToolHistoryEntity>> = repo.observeAllToolHistory()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allLicenses: StateFlow<List<UserLicenseEntity>> = repo.observeAllLicenses()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val workflowRuns: StateFlow<List<WorkflowRunEntity>> = repo.db.workflowDao().observeRuns()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val pendingWorkflowApprovals: StateFlow<List<WorkflowRunEntity>> = repo.db.workflowDao().observePendingApprovals()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val pluginGrants: StateFlow<List<PluginGrantEntity>> = repo.db.pluginGrantDao().observeAllGrants()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  private val workflowEngine by lazy {
    WorkflowEngine(
      db = repo.db,
      approvalNotifier = AndroidWorkflowApprovalNotifier(getApplication()),
      toolRunner = { toolId, params -> repo.toolEngine.executeTool(toolId, params) },
    )
  }

  private val e2eBackupManager by lazy {
    E2EBackupManager(db = repo.db, prefs = repo.prefs)
  }

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val userToolHistory: StateFlow<List<ToolHistoryEntity>> = _session
    .flatMapLatest { s -> repo.observeToolHistory(s?.userId ?: 0L) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val userPayments: StateFlow<List<PaymentRequestEntity>> = _session
    .flatMapLatest { s -> if (s == null) flowOf(emptyList()) else repo.observeUserPayments(s.userId) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val userLicenseHistory: StateFlow<List<UserLicenseEntity>> = _session
    .flatMapLatest { s -> if (s == null) flowOf(emptyList()) else repo.observeUserLicenseHistory(s.userId) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val aiConversations: StateFlow<List<AiConversationEntity>> = _session
    .flatMapLatest { s -> repo.observeAiConversations(s?.userId ?: 0L) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val aiPromptPresets: StateFlow<List<AiPromptPresetEntity>> = repo.observeAiPromptPresets()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val activeConversationId: StateFlow<Long> = settings
    .map { it.selectedAiConversationId.coerceAtLeast(1L) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1L)

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val aiMessages: StateFlow<List<AiMessageEntity>> = activeConversationId
    .flatMapLatest { convId -> repo.observeAiMessagesByConversation(convId) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val pomodoroSessions: StateFlow<List<PomodoroSessionEntity>> = _session
    .flatMapLatest { repo.observePomodoroSessions(currentPersonalOwnerKey()) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val vaultEntries: StateFlow<List<VaultEntryEntity>> = _session
    .flatMapLatest { repo.observeVaultEntries(currentPersonalOwnerKey()) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  init {
    viewModelScope.launch {
      repo.initialize()
      val initialSettings = repo.observeSettings().first()
      val cachedRc = RemoteConfigRepository.loadCachedState(
        payloadB64OrEnvelope = initialSettings.remoteConfigPayloadJson,
        signatureB64 = initialSettings.remoteConfigSignatureB64,
        trustedPublicKeyHex = initialSettings.trustedBackendPublicKeyHex,
        cachedVersion = initialSettings.remoteConfigVersion,
      )
      _remoteConfigState.value = cachedRc
      if (!cachedRc.developerModeAllowed && initialSettings.appMode == AppMode.DEVELOPER) {
        repo.prefs.setAppMode(AppMode.NORMAL)
      }
      val restored = repo.restoreSession()
      _session.value = restored
      if (restored != null) {
        repo.ensureConversationExists(restored.userId, initialSettings.selectedAiConversationId)
        _licenseSummary.value = repo.evaluateLicense(restored.userId)
      } else {
        GoogleAuthHelper.attemptAutoSignIn(application)
        repo.ensureConversationExists(0L, initialSettings.selectedAiConversationId)
        _licenseSummary.value = repo.evaluateLicense(0L)
      }
      _backendUsername.value = repo.byokStore.getBackendUsername()
      _appLocked.value = repo.prefs.isAppLockActive()
      _isBooting.value = false
      RemoteConfigWorker.schedulePeriodicSync(application)
      syncRemoteConfig(silent = true)
      if (_backendUsername.value.isNotBlank()) {
        syncLicenseFromBackend(silent = true)
      }
    }
  }

  fun clearBanner() { _statusBanner.value = null }
  fun dismissRecoveryCodes() { _recoveryCodesOnce.value = null }
  fun clearToolResult() { _toolRunState.value = ToolRunUiState() }

  fun completeOnboarding(chosenMode: AppMode? = null) {
    viewModelScope.launch {
      if (chosenMode == AppMode.DEVELOPER) {
        val curSession = effectiveWorkspaceSession()
        val lic = _licenseSummary.value
        val isPro = lic?.planCode != PlanType.FREE.code && lic?.isActive == true
        val runtimeCode = VersionComparator.getRunningVersionCode(getApplication())
          .takeIf { it > 0L } ?: BuildConfig.VERSION_CODE.toLong()
        val canUnlock = FeatureGate.canUnlockDeveloperMode(
          config = _remoteConfigState.value,
          versionCode = runtimeCode,
          isProUser = isPro,
          distributionChannel = DistributionPolicy.channel.id,
          rolloutSeed = curSession.username,
        )
        repo.prefs.setAppMode(if (canUnlock) AppMode.DEVELOPER else AppMode.NORMAL)
      } else if (chosenMode == AppMode.NORMAL) {
        repo.prefs.setAppMode(AppMode.NORMAL)
      }
      repo.prefs.setOnboardingCompleted(true)
    }
  }

  fun enterGuestOfflineMode() {
    viewModelScope.launch {
      repo.prefs.setGuestOfflineActive(true)
      if (_licenseSummary.value == null) {
        _licenseSummary.value = repo.evaluateLicense(0L)
      }
    }
  }

  fun leaveGuestToAuth() {
    viewModelScope.launch { repo.prefs.setGuestOfflineActive(false) }
  }

  private fun effectiveWorkspaceSession(): AuthSessionState {
    _session.value?.let { return it }
    val fbUser = runCatching {
      FirebaseApp.getInstance()
      Firebase.auth.currentUser
    }.getOrNull()
    val label = fbUser?.displayName?.takeIf { it.isNotBlank() } ?: fbUser?.email ?: "Guest"
    return AuthSessionState(
      userId = 0L,
      username = label,
      role = UserRole.USER,
      permissions = emptySet(),
      sessionToken = "workspace",
      deviceId = repo.deviceId,
    )
  }

  fun toggleLanguage() {
    viewModelScope.launch {
      val next = if (settings.value.language == AppLanguage.VI) AppLanguage.EN else AppLanguage.VI
      repo.prefs.setLanguage(next)
    }
  }

  fun createSuperAdmin(username: String, password: String) {
    viewModelScope.launch {
      repo.createInitialSuperAdmin(username, password).fold(
        onSuccess = { (s, codes) ->
          _session.value = s
          _recoveryCodesOnce.value = codes
          _licenseSummary.value = repo.evaluateLicense(s.userId)
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun registerFreeUser(username: String, password: String) {
    viewModelScope.launch {
      repo.registerFreeUser(username, password).fold(
        onSuccess = { (s, codes) ->
          _session.value = s
          _recoveryCodesOnce.value = codes
          _licenseSummary.value = repo.evaluateLicense(s.userId)
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun login(username: String, password: String) {
    viewModelScope.launch {
      repo.login(username, password).fold(
        onSuccess = { s ->
          _session.value = s
          _licenseSummary.value = repo.evaluateLicense(s.userId)
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun recoverPassword(username: String, code: String, newPw: String, onDone: () -> Unit) {
    viewModelScope.launch {
      repo.recoverPassword(username, code, newPw).fold(
        onSuccess = {
          _statusBanner.value = "Đặt lại mật khẩu thành công. Hãy đăng nhập lại."
          onDone()
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun logout() {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.logout(cur)
      _session.value = null
      _licenseSummary.value = null
    }
  }

  fun refreshLicense() {
    val cur = effectiveWorkspaceSession()
    if (_backendUsername.value.isNotBlank()) {
      syncLicenseFromBackend(silent = false)
      return
    }
    viewModelScope.launch {
      repo.refreshOfflineGrace(cur).fold(
        onSuccess = {
          _licenseSummary.value = repo.evaluateLicense(cur.userId)
          _statusBanner.value = "Đã đồng bộ giấy phép từ Backend."
        },
        onFailure = {
          _licenseSummary.value = repo.evaluateLicense(cur.userId)
          _statusBanner.value = it.message ?: "Vui lòng kết nối tài khoản Backend để đồng bộ Pro."
        },
      )
    }
  }

  fun transferDevice() {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      _licenseSyncing.value = true
      repo.transferLicenseToThisDevice(cur).fold(
        onSuccess = {
          _licenseSummary.value = repo.evaluateLicense(cur.userId)
          _statusBanner.value = "Đã chuyển giấy phép sang thiết bị này."
        },
        onFailure = { _statusBanner.value = it.message },
      )
      _licenseSyncing.value = false
    }
  }

  fun connectBackendAndSyncLicense(
    url: String,
    username: String,
    password: String,
    registerMode: Boolean,
  ) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      _licenseSyncing.value = true
      repo.linkOrLoginBackend(
        usernameRaw = username,
        password = password,
        registerIfMissing = registerMode,
        localUserId = cur.userId,
        urlOverride = url,
      ).fold(
        onSuccess = { summary ->
          _backendUsername.value = repo.byokStore.getBackendUsername()
          _licenseSummary.value = summary
          _statusBanner.value = "Đã liên kết Backend & đồng bộ gói ${summary.planCode}."
        },
        onFailure = { err ->
          _statusBanner.value = err.message ?: "Lỗi kết nối Backend"
        },
      )
      _licenseSyncing.value = false
    }
  }

  fun syncLicenseFromBackend(silent: Boolean = false) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      _licenseSyncing.value = true
      repo.syncLicenseFromBackend(localUserId = cur.userId).fold(
        onSuccess = { summary ->
          _licenseSummary.value = summary
          if (!silent) {
            _statusBanner.value = "Đã đồng bộ trạng thái Pro: ${summary.planCode}."
          }
        },
        onFailure = { err ->
          if (!silent) {
            _statusBanner.value = err.message ?: "Không đồng bộ được với Backend."
          }
        },
      )
      _licenseSyncing.value = false
    }
  }

  fun disconnectBackend() {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.unlinkBackendSession()
      _backendUsername.value = ""
      _licenseSummary.value = repo.evaluateLicense(cur.userId)
      _statusBanner.value = "Đã ngắt liên kết tài khoản Backend."
    }
  }

  fun unlockAppWithPin(pin: String, onResult: (Boolean) -> Unit = {}) {
    viewModelScope.launch {
      val ok = repo.prefs.verifyAppLockPin(pin)
      if (ok) {
        _appLocked.value = false
      }
      onResult(ok)
    }
  }

  fun configureAppLockPin(pin: String, onResult: (Boolean) -> Unit = {}) {
    viewModelScope.launch {
      val ok = repo.prefs.setAppLockPin(pin)
      _statusBanner.value = if (ok) {
        "Đã bật khóa ứng dụng bằng PIN."
      } else {
        "PIN phải gồm 4–12 chữ số."
      }
      onResult(ok)
    }
  }

  fun disableAppLock() {
    viewModelScope.launch {
      repo.prefs.clearAppLockPin()
      _appLocked.value = false
      _statusBanner.value = "Đã tắt khóa ứng dụng."
    }
  }

  fun setAppLockTimeout(minutes: Int) {
    viewModelScope.launch {
      repo.prefs.setAppLockTimeoutMinutes(minutes)
    }
  }

  fun onAppBackgrounded() {
    viewModelScope.launch {
      if (repo.prefs.isAppLockActive()) {
        repo.prefs.markAppBackgrounded(System.currentTimeMillis())
      }
    }
  }

  fun checkAppLockOnResume() {
    viewModelScope.launch {
      val s = repo.observeSettings().first()
      if (s.appLockEnabled && s.appLockPinConfigured) {
        val elapsedMs = System.currentTimeMillis() - s.appLockLastBackgroundAtMs
        val timeoutMs = s.appLockTimeoutMinutes * 60_000L
        if (s.appLockLastBackgroundAtMs > 0L && elapsedMs >= timeoutMs) {
          _appLocked.value = true
        }
      }
    }
  }

  fun runTool(toolId: String, params: Map<String, String>) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      _toolRunState.value = ToolRunUiState(runningToolId = toolId)
      val res = repo.runTool(cur, toolId, params)
      _toolRunState.value = ToolRunUiState(runningToolId = null, lastResult = res)
    }
  }

  fun toggleFavorite(toolId: String) {
    viewModelScope.launch { repo.toggleFavoriteTool(toolId) }
  }

  private fun currentPersonalOwnerKey(): String {
    val fbUid = runCatching {
      FirebaseApp.getInstance()
      Firebase.auth.currentUser?.uid
    }.getOrNull()
    val localUser = _session.value?.username
    return when {
      !fbUid.isNullOrBlank() -> "cloud:$fbUid"
      !localUser.isNullOrBlank() -> "local:$localUser"
      else -> "guest"
    }
  }

  fun setDynamicColorEnabled(enabled: Boolean) {
    viewModelScope.launch { repo.prefs.setDynamicColorEnabled(enabled) }
  }

  fun setReducedMotionEnabled(enabled: Boolean) {
    viewModelScope.launch { repo.prefs.setReducedMotionEnabled(enabled) }
  }

  fun setSelectedThemePack(packId: String) {
    viewModelScope.launch {
      repo.prefs.setSelectedThemePackId(packId)
      _statusBanner.value = "Đã áp dụng gói giao diện: $packId"
    }
  }

  fun setThemeMode(mode: String) {
    viewModelScope.launch {
      repo.prefs.setThemeMode(mode)
    }
  }

  fun recordPomodoroSession(label: String, focusMinutes: Int, breakMinutes: Int) {
    val owner = currentPersonalOwnerKey()
    viewModelScope.launch {
      repo.savePomodoroSession(owner, label, focusMinutes, breakMinutes)
      _statusBanner.value = "Hoàn tất phiên Pomodoro ($focusMinutes phút)!"
    }
  }

  fun saveVaultEntry(
    existingId: String?,
    title: String,
    username: String,
    rawSecret: String,
    category: String,
    note: String,
  ) {
    val owner = currentPersonalOwnerKey()
    val userId = _session.value?.userId ?: 0L
    viewModelScope.launch {
      val pro = repo.isProFeatureUnlocked(userId)
      repo.saveVaultEntry(owner, existingId, title, username, rawSecret, category, note, isProUser = pro).fold(
        onSuccess = { _statusBanner.value = "Đã mã hóa & lưu vào Két mật khẩu." },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun decryptVaultSecret(entry: VaultEntryEntity): String = repo.decryptVaultSecret(entry)

  fun deleteVaultEntry(id: String) {
    viewModelScope.launch {
      repo.deleteVaultEntry(id)
      _statusBanner.value = "Đã xóa mục khỏi Két mật khẩu."
    }
  }

  fun setAiAdvancedMode(enabled: Boolean) {
    viewModelScope.launch { repo.prefs.setAiAdvancedMode(enabled) }
  }

  fun setAiCloudSyncEnabled(enabled: Boolean) {
    viewModelScope.launch { repo.prefs.setAiCloudSyncEnabled(enabled) }
  }

  fun acceptAiConsent() {
    viewModelScope.launch { repo.prefs.setAiConsentAccepted(true) }
  }

  fun resetAfterAccountDeletion() {
    _session.value = null
    _licenseSummary.value = null
    _availableUpdate.value = null
    _updateDialogVisible.value = false
  }

  fun selectAiConversation(convId: Long) {
    viewModelScope.launch { repo.prefs.setSelectedAiConversationId(convId) }
  }

  fun createAiConversation(title: String = "", presetId: Long = 1L) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      val cleanTitle = title.trim().ifBlank {
        if (settings.value.language == AppLanguage.VI) "Cuộc trò chuyện mới" else "New Chat"
      }
      repo.createAiConversation(cur.userId, cleanTitle, presetId)
    }
  }

  fun renameAiConversation(convId: Long, title: String) {
    viewModelScope.launch { repo.renameAiConversation(convId, title) }
  }

  fun togglePinAiConversation(conv: AiConversationEntity) {
    viewModelScope.launch { repo.togglePinAiConversation(conv) }
  }

  fun selectAiConversationPreset(convId: Long, presetId: Long) {
    viewModelScope.launch { repo.selectAiConversationPreset(convId, presetId) }
  }

  fun deleteAiConversation(convId: Long) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.deleteAiConversation(cur.userId, convId)
    }
  }

  fun saveCustomPromptPreset(id: Long = 0L, nameVi: String, nameEn: String, systemPrompt: String) {
    viewModelScope.launch {
      runCatching {
        val savedId = repo.saveCustomPromptPreset(id, nameVi, nameEn, systemPrompt)
        repo.selectAiConversationPreset(activeConversationId.value, savedId)
      }.onFailure { _statusBanner.value = it.message }
    }
  }

  fun deleteCustomPromptPreset(id: Long) {
    viewModelScope.launch { repo.deleteCustomPromptPreset(id) }
  }

  fun exportActiveAiMarkdown(onReady: (String) -> Unit) {
    viewModelScope.launch {
      onReady(repo.exportAiConversationMarkdown(activeConversationId.value))
    }
  }

  fun exportAgentEvidenceMarkdown(onReady: (String) -> Unit) {
    viewModelScope.launch {
      onReady(repo.exportAgentEvidenceMarkdown(activeConversationId.value))
    }
  }

  fun isProTierEnabledForAgent(proTierOverride: Boolean? = null): Boolean {
    val cur = effectiveWorkspaceSession()
    val lic = _licenseSummary.value
    val isPro = lic?.planCode != PlanType.FREE.code && lic?.isActive == true
    val runtimeCode = VersionComparator.getRunningVersionCode(getApplication())
      .takeIf { it > 0L } ?: BuildConfig.VERSION_CODE.toLong()
    return FeatureGate.isAgentModeEnabled(
      config = _remoteConfigState.value,
      versionCode = runtimeCode,
      isProUser = isPro,
      distributionChannel = DistributionPolicy.channel.id,
      rolloutSeed = cur.username,
      proTierOverride = proTierOverride,
    )
  }

  fun executeAgentStep(
    message: AiMessageEntity,
    stepId: String,
    userConfirmed: Boolean = false,
    strongConfirmed: Boolean = false,
  ) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      _aiSending.value = true
      repo.executeAgentPlanStep(cur, message, stepId, userConfirmed, strongConfirmed)
      _aiSending.value = false
    }
  }

  fun abortAgentExecution(message: AiMessageEntity) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.abortAgentPlan(cur, message)
      _aiSending.value = false
    }
  }

  fun sendAiMessage(mode: AiMode, text: String) {
    val cur = effectiveWorkspaceSession()
    if (text.isBlank()) return
    val lang = settings.value.language
    val (allowed, denyReason) = RemoteConfigRepository.checkAiPromptAllowed(_remoteConfigState.value, text, lang)
    if (!allowed) {
      _statusBanner.value = denyReason
      return
    }
    val effectiveMode = if (settings.value.appMode == AppMode.NORMAL) AiMode.CHAT else mode
    if (effectiveMode == AiMode.AGENT) {
      val estTokens = (text.trim().length / 4).coerceAtLeast(1)
      val estUsd = estTokens * 0.00000015
      val gate = com.example.tools.AgentModeEngine.checkPreRunGate(
        aiConsentAccepted = settings.value.aiConsentAccepted ||
          aiConfigs.value.firstOrNull { it.isDefault }?.providerId == AiProvider.LOCAL.id,
        isProTierEnabled = isProTierEnabledForAgent(),
        estimatedTokens = estTokens,
        estimatedCostUsd = estUsd,
      )
      if (!gate.allowed) {
        _statusBanner.value = if (lang == AppLanguage.VI) gate.reasonVi else gate.reasonEn
        return
      }
    }
    val quotaLimit = _remoteConfigState.value.freeAiDailyQuota
    val convId = activeConversationId.value
    val owner = currentPersonalOwnerKey()
    viewModelScope.launch {
      _aiSending.value = true
      _streamingAiText.value = null
      repo.sendAiPrompt(
        session = cur,
        mode = effectiveMode,
        userText = text.trim(),
        conversationId = convId,
        ownerKey = owner,
        freeAiDailyQuotaOverride = quotaLimit,
      ) { chunk ->
        _streamingAiText.value = chunk
      }
      _streamingAiText.value = null
      _aiSending.value = false
    }
  }

  fun retryAiMessage(failedMsg: AiMessageEntity) {
    val cur = effectiveWorkspaceSession()
    val owner = currentPersonalOwnerKey()
    viewModelScope.launch {
      _aiSending.value = true
      _streamingAiText.value = null
      repo.retryFailedAiMessage(cur, failedMsg, ownerKey = owner) { chunk ->
        _streamingAiText.value = chunk
      }
      _streamingAiText.value = null
      _aiSending.value = false
    }
  }

  fun loadGeminiModels(
    rawApiKeyOverride: String? = null,
    baseUrlOverride: String? = null,
    forceRefresh: Boolean = false,
  ) {
    viewModelScope.launch {
      _geminiModelsState.value = UiState.Loading
      _geminiModelsState.value = repo.fetchGeminiModels(
        rawApiKeyOverride = rawApiKeyOverride,
        baseUrlOverride = baseUrlOverride,
        forceRefresh = forceRefresh,
      )
    }
  }

  fun selectSuggestedDefaultGeminiModel(models: List<GeminiModelInfo>): String? =
    repo.geminiModelRepo.selectDefaultFlashModel(models)

  fun auditBridgeCommand(target: String, details: String, severity: String = "INFO") {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.audit(cur.username, "bridge.termux_exec", target, details, severity)
    }
  }

  fun approveAgentTool(message: AiMessageEntity) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      _aiSending.value = true
      repo.executeApprovedAgentTool(cur, message)
      _aiSending.value = false
    }
  }

  fun clearAiChat() {
    val convId = activeConversationId.value
    viewModelScope.launch { repo.clearAiConversationMessages(convId) }
  }

  fun saveAiProvider(
    provider: AiProvider,
    rawKey: String?,
    model: String,
    baseUrl: String,
    setDefault: Boolean,
    setFallback: Boolean,
  ) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.saveAiProviderConfig(cur, provider, rawKey, model, baseUrl, setDefault, setFallback).fold(
        onSuccess = {
          _statusBanner.value = "Đã lưu cấu hình ${provider.displayName} (mã hóa Keystore)."
          if (provider == AiProvider.GEMINI && !rawKey.isNullOrBlank()) {
            loadGeminiModels(rawApiKeyOverride = rawKey, baseUrlOverride = baseUrl, forceRefresh = true)
          }
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun testAiProvider(providerId: String) {
    viewModelScope.launch {
      val (ok, msg) = repo.testAiProvider(providerId)
      _statusBanner.value = if (ok) "OK: $msg" else "Lỗi: $msg"
    }
  }

  fun runAiDoctor() {
    if (_aiDoctorRunning.value) return
    val lang = settings.value.language
    viewModelScope.launch {
      _aiDoctorRunning.value = true
      runCatching { repo.runAiDoctor(lang) }
        .onSuccess { _aiDoctorReport.value = it }
        .onFailure {
          _statusBanner.value = VuzStrings.t(
            lang,
            "AI Doctor gặp lỗi: ${it.localizedMessage ?: "Unknown"}",
            "AI Doctor failed: ${it.localizedMessage ?: "Unknown"}",
          )
        }
      _aiDoctorRunning.value = false
    }
  }

  fun dismissAiDoctor() {
    _aiDoctorReport.value = null
  }

  fun quickSwitchAiProvider(
    provider: AiProvider,
    baseUrlOverride: String? = null,
    modelOverride: String? = null,
  ) {
    val cur = effectiveWorkspaceSession()
    val lang = settings.value.language
    viewModelScope.launch {
      repo.quickSwitchAiProvider(cur, provider, baseUrlOverride, modelOverride).fold(
        onSuccess = { label ->
          _statusBanner.value = VuzStrings.t(lang, "Đã chuyển sang $label", "Switched to $label")
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun redeemCode(code: String) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.redeemActivationCode(cur, code).fold(
        onSuccess = {
          _licenseSummary.value = repo.evaluateLicense(cur.userId)
          _statusBanner.value = it
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun requestBankTransfer(planCode: String) = requestPayment(planCode, "BANK_TRANSFER")

  fun requestPayment(planCode: String, method: String = "BANK_TRANSFER") {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.submitPaymentRequest(cur, planCode, method).fold(
        onSuccess = { req ->
          val label = if (req.method == "MOMO") "Momo" else "VietQR"
          _statusBanner.value = "Đã tạo mã $label ${req.transferRef}. Admin sẽ đối chiếu & duyệt qua Web Admin."
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun claimCampaign(campaign: CampaignEntity, verificationCode: String) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.claimLinkCampaign(cur, campaign, verificationCode).fold(
        onSuccess = { _statusBanner.value = it },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun postBanner(msg: String) {
    _statusBanner.value = msg
  }

  fun probeBackend(url: String, sessionToken: String? = null) {
    viewModelScope.launch {
      repo.prefs.setBackendUrl(url)
      if (sessionToken != null) {
        repo.prefs.setLocalServerToken(sessionToken)
      }
      val effectiveToken = sessionToken?.trim() ?: settings.value.localServerToken
      val res = repo.serverClient.probeHealth(url, effectiveToken)
      _backendProbe.value = res
      if (res.reachable && res.ed25519PublicKeyHex.length == 64) {
        repo.prefs.setTrustedBackendPublicKeyHex(res.ed25519PublicKeyHex)
        syncRemoteConfig(silent = true)
      }
    }
  }

  fun setLocalServerToken(token: String) {
    viewModelScope.launch { repo.prefs.setLocalServerToken(token) }
  }

  fun syncRemoteConfig(silent: Boolean = false) {
    viewModelScope.launch {
      val curSettings = settings.value
      if (curSettings.backendUrl.isBlank()) return@launch
      val uname = _session.value?.username.orEmpty()
      RemoteConfigRepository.syncRemoteConfig(
        prefs = repo.prefs,
        serverClient = repo.serverClient,
        backendUrl = curSettings.backendUrl,
        username = uname,
      ).fold(
        onSuccess = { verified ->
          _remoteConfigState.value = verified
          if (!silent) {
            _statusBanner.value = VuzStrings.t(
              curSettings.language,
              "Đã đồng bộ cấu hình từ xa (v${verified.configVersion}).",
              "Remote config synced (v${verified.configVersion}).",
            )
          }
        },
        onFailure = { err ->
          if (!silent) {
            _statusBanner.value = VuzStrings.t(
              curSettings.language,
              "Đang dùng cấu hình an toàn cục bộ (${err.message ?: "Offline"}).",
              "Using safe cached config (${err.message ?: "Offline"}).",
            )
          }
        },
      )
    }
  }

  fun tryUnlockDeveloperMode() {
    viewModelScope.launch {
      val curSettings = settings.value
      val lang = curSettings.language
      val curSession = effectiveWorkspaceSession()
      val lic = _licenseSummary.value
      val isPro = lic?.planCode != PlanType.FREE.code && lic?.isActive == true
      val runtimeCode = VersionComparator.getRunningVersionCode(getApplication())
        .takeIf { it > 0L } ?: BuildConfig.VERSION_CODE.toLong()
      val canUnlock = FeatureGate.canUnlockDeveloperMode(
        config = _remoteConfigState.value,
        versionCode = runtimeCode,
        isProUser = isPro,
        distributionChannel = DistributionPolicy.channel.id,
        rolloutSeed = curSession.username,
      )
      if (!canUnlock) {
        _statusBanner.value = VuzStrings.t(
          lang,
          "Chế độ nhà phát triển đang bị khóa theo chính sách quản trị.",
          "Developer Mode is restricted by administrator policy.",
        )
        return@launch
      }
      repo.prefs.setAppMode(AppMode.DEVELOPER)
      repo.audit(curSession.username, "dev_mode.unlock", curSession.deviceId, "Unlocked via 7x About tap", "INFO")
      _statusBanner.value = VuzStrings.t(
        lang,
        "Đã bật Chế độ nhà phát triển. Có thể tắt lại bất kỳ lúc nào.",
        "Developer Mode enabled. You can turn it off anytime.",
      )
    }
  }

  fun disableDeveloperMode() {
    viewModelScope.launch {
      val lang = settings.value.language
      val curSession = effectiveWorkspaceSession()
      repo.prefs.setAppMode(AppMode.NORMAL)
      repo.prefs.setAiAdvancedMode(false)
      repo.audit(curSession.username, "dev_mode.disable", curSession.deviceId, "Switched back to Normal Mode", "INFO")
      _statusBanner.value = VuzStrings.t(
        lang,
        "Đã quay về Chế độ người dùng chuẩn.",
        "Switched back to Normal Mode.",
      )
    }
  }

  fun dismissUpdateDialog(upd: AppUpdateInfo? = _availableUpdate.value) {
    _updateDialogVisible.value = false
    val codeToDismiss = upd?.latestVersionCode ?: 0L
    if (codeToDismiss > 0L && upd?.mandatory != true) {
      viewModelScope.launch {
        repo.prefs.setDismissedUpdateVersionCode(codeToDismiss)
      }
    }
  }

  fun dismissOtaFailure() {
    _otaUiState.value = OtaUiState.Idle
  }

  fun openSignatureMigrationWizard() {
    _signatureMigrationVisible.value = true
  }

  fun dismissSignatureMigrationWizard() {
    _signatureMigrationVisible.value = false
  }

  fun showUpdateDialog() {
    if (_availableUpdate.value?.hasUpdate == true) {
      _updateDialogVisible.value = true
    }
  }

  fun startOtaDownloadAndInstall(upd: AppUpdateInfo) {
    val app = getApplication<Application>()
    if (!DistributionPolicy.allowSelfOtaUpdates) {
      _otaUiState.value = OtaUiState.Failed(
        "STORE_POLICY",
        "Phiên bản Google Play cập nhật trực tiếp qua Google Play Store.",
      )
      _statusBanner.value = "Cập nhật qua Google Play Store."
      return
    }
    if (!SignedPluginManager.isAllowedHttpsUrl(upd.downloadUrl) || !upd.downloadUrl.endsWith(".apk", ignoreCase = true)) {
      _otaUiState.value = OtaUiState.Failed(
        OtaDownloadWorker.ERR_INVALID_URL,
        "Liên kết OTA không trỏ tới tệp .apk HTTPS hợp lệ — hãy mở trang GitHub Releases.",
      )
      _statusBanner.value = "Liên kết OTA không trỏ tới tệp .apk HTTPS hợp lệ."
      return
    }
    val data = Data.Builder()
      .putString(OtaDownloadWorker.KEY_URL, upd.downloadUrl)
      .putString(OtaDownloadWorker.KEY_EXPECTED_SHA256, upd.sha256)
      .putLong(OtaDownloadWorker.KEY_EXPECTED_SIZE, upd.sizeBytes)
      .putLong(OtaDownloadWorker.KEY_EXPECTED_VERSION_CODE, upd.latestVersionCode)
      .putString(OtaDownloadWorker.KEY_EXPECTED_SIGNER_SHA256, upd.signerCertSha256)
      .putString(OtaDownloadWorker.KEY_VERSION, upd.latestVersion)
      .build()
    val req = OneTimeWorkRequestBuilder<OtaDownloadWorker>()
      .setInputData(data)
      .build()
    val wm = WorkManager.getInstance(app)
    _otaWorkId.value = req.id
    _otaDownloadProgress.value = 0
    _otaUiState.value = OtaUiState.Downloading(0, 0L, upd.sizeBytes)
    wm.enqueue(req)

    viewModelScope.launch {
      wm.getWorkInfoByIdFlow(req.id).collect { info ->
        if (info == null) return@collect
        when (info.state) {
          WorkInfo.State.RUNNING -> {
            val pct = info.progress.getInt(OtaDownloadWorker.KEY_PROGRESS, 0)
            val bytes = info.progress.getLong(OtaDownloadWorker.KEY_BYTES, 0L)
            val total = info.progress.getLong(OtaDownloadWorker.KEY_TOTAL_BYTES, upd.sizeBytes)
            val stage = info.progress.getString(OtaDownloadWorker.KEY_STAGE)
            _otaDownloadProgress.value = pct
            _otaUiState.value = if (stage == OtaDownloadWorker.STAGE_VERIFYING) {
              OtaUiState.Verifying
            } else {
              OtaUiState.Downloading(pct, bytes, total)
            }
          }
          WorkInfo.State.SUCCEEDED -> {
            val path = info.outputData.getString(OtaDownloadWorker.KEY_FILE_PATH).orEmpty()
            _otaDownloadProgress.value = null
            _otaWorkId.value = null
            if (path.isNotBlank()) {
              _otaUiState.value = OtaUiState.Installing
              val (started, msg) = ApkInstallManager.installApkViaPackageInstaller(app, File(path))
              _otaUiState.value = if (started) OtaUiState.Idle else OtaUiState.Failed("INSTALL_PERMISSION", msg)
              _statusBanner.value = msg
            } else {
              _otaUiState.value = OtaUiState.Idle
            }
          }
          WorkInfo.State.FAILED -> {
            val err = info.outputData.getString(OtaDownloadWorker.KEY_ERROR) ?: "Lỗi tải bản cập nhật OTA."
            val errCode = info.outputData.getString(OtaDownloadWorker.KEY_ERROR_CODE).orEmpty()
            _otaDownloadProgress.value = null
            _otaWorkId.value = null
            if (errCode == OtaDownloadWorker.ERR_SIGNATURE_MISMATCH) {
              val runSigner = info.outputData.getString(OtaDownloadWorker.KEY_RUNNING_SIGNER).orEmpty()
              val otaSigner = info.outputData.getString(OtaDownloadWorker.KEY_OTA_SIGNER).orEmpty()
              _otaUiState.value = OtaUiState.SignatureMismatch(err, runSigner, otaSigner)
              _signatureMigrationVisible.value = true
            } else {
              _otaUiState.value = OtaUiState.Failed(errCode, err)
            }
            _statusBanner.value = err
          }
          WorkInfo.State.CANCELLED -> {
            val err = info.outputData.getString(OtaDownloadWorker.KEY_ERROR)
            _otaDownloadProgress.value = null
            _otaWorkId.value = null
            _otaUiState.value = OtaUiState.Idle
            _statusBanner.value = err ?: "Đã tạm dừng tải bản cập nhật OTA."
          }
          else -> Unit
        }
      }
    }
  }

  fun cancelOtaDownload() {
    val id = _otaWorkId.value ?: return
    WorkManager.getInstance(getApplication()).cancelWorkById(id)
    _otaDownloadProgress.value = null
    _otaWorkId.value = null
    _otaUiState.value = OtaUiState.Idle
  }

  fun checkForAppUpdate(
    silent: Boolean = false,
    urlOverride: String? = null,
    channelOverride: String? = null,
    onResult: ((String) -> Unit)? = null,
  ) {
    if (!DistributionPolicy.allowSelfOtaUpdates) {
      if (!silent) {
        onResult?.invoke("Bản phân phối Store nhận cập nhật tự động qua Google Play.")
      }
      return
    }
    if (_checkingUpdate.value) return
    if (silent && autoUpdateChecked) return
    viewModelScope.launch {
      _checkingUpdate.value = true
      if (silent) autoUpdateChecked = true
      val url = urlOverride ?: settings.value.backendUrl
      val channel = channelOverride ?: settings.value.updateChannel
      val currentVer = BuildConfig.VERSION_NAME
      val runtimeCode = VersionComparator.getRunningVersionCode(getApplication())
      val currentCode = runtimeCode.takeIf { it > 0L } ?: BuildConfig.VERSION_CODE.toLong()
      repo.serverClient.checkForAppUpdate(url, channel, currentVer, currentVersionCode = currentCode).fold(
        onSuccess = { info ->
          _availableUpdate.value = info
          if (info.hasUpdate) {
            repo.prefs.publishUpdateRelease(info.latestVersion, info.source, info.releaseNotes, info.isPaused)
            val dismissedCode = settings.value.dismissedUpdateVersionCode
            val isDismissedForThisBuild = silent && !info.mandatory &&
              info.latestVersionCode > 0L && info.latestVersionCode <= dismissedCode
            if (!isDismissedForThisBuild) {
              _updateDialogVisible.value = true
            }
            onResult?.invoke("Phiên bản mới v${info.latestVersion} (${info.source}) đã sẵn sàng!")
          } else {
            _updateDialogVisible.value = false
            if (!silent) {
              onResult?.invoke("Bạn đang dùng bản mới nhất v$currentVer (code $currentCode).")
            }
          }
        },
        onFailure = { err ->
          if (!silent) {
            onResult?.invoke("Không kiểm tra được cập nhật: ${err.message ?: "Offline"}")
          }
        },
      )
      _checkingUpdate.value = false
    }
  }

  fun checkBackendOta(url: String, channel: String, onResult: (String) -> Unit) {
    checkForAppUpdate(silent = false, urlOverride = url, channelOverride = channel, onResult = onResult)
  }

  fun installPlugin(id: String, name: String, desc: String, workflowJson: String) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.installPlugin(cur, id, name, desc, workflowJson).fold(
        onSuccess = { _statusBanner.value = "Đã cài plugin $name (chờ tin cậy SHA-256)." },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun togglePluginTrust(plugin: PluginEntity) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.setPluginTrust(cur, plugin, !plugin.isTrusted).fold(
        onSuccess = { _statusBanner.value = if (!plugin.isTrusted) "Đã tin cậy & bật ${plugin.name}" else "Đã tắt ${plugin.name}" },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun runPlugin(plugin: PluginEntity, input: String) {
    viewModelScope.launch {
      _toolRunState.value = ToolRunUiState(runningToolId = plugin.id)
      val res = repo.toolEngine.executePlugin(
        plugin = plugin,
        input = input,
        grantDao = repo.db.pluginGrantDao(),
        systemDao = repo.db.systemDao(),
      )
      _toolRunState.value = ToolRunUiState(runningToolId = null, lastResult = res)
    }
  }

  fun approvePluginCapabilitiesAndEnable(plugin: PluginEntity, granted: Set<PluginCapability>) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      PluginSandboxEnforcer.saveGrant(repo.db.pluginGrantDao(), plugin, granted, cur.username)
      repo.setPluginTrust(cur, plugin, true).fold(
        onSuccess = {
          _statusBanner.value = "Đã cấp quyền (${granted.joinToString { it.code }}) & bật ${plugin.name}."
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun installPluginPack(pack: com.example.tools.PluginStorePack) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.installPluginStorePack(cur, pack).fold(
        onSuccess = { _statusBanner.value = "Đã cài & kích hoạt gói ${pack.nameVi}." },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun deletePlugin(plugin: PluginEntity) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.deletePlugin(cur, plugin.id)
      _statusBanner.value = "Đã gỡ plugin ${plugin.name}."
    }
  }

  fun syncSignedPluginCatalog(remoteUrlOverride: String? = null) {
    if (_catalogSyncing.value) return
    viewModelScope.launch {
      _catalogSyncing.value = true
      _catalogError.value = null
      val backendUrl = settings.value.backendUrl.trimEnd('/')
      val candidateUrl = remoteUrlOverride?.trim()?.takeIf { it.isNotBlank() }
        ?: "$backendUrl/api/plugins/catalog"
      val res = repo.serverClient.fetchSignedPluginCatalogJson(candidateUrl)
      if (res.isSuccess) {
        val raw = res.getOrThrow()
        val pubHex = runCatching { org.json.JSONObject(raw).optString("public_key_hex", "") }
          .getOrDefault("")
          .ifBlank { SignedPluginManager.DEFAULT_CATALOG_PUBLIC_KEY_HEX }
        SignedPluginManager.verifyAndParseCatalog(raw, pubHex, "Remote Signed Catalog").fold(
          onSuccess = { verified ->
            _signedCatalog.value = verified
            repo.applyPluginKillSwitch(verified.revokedIds)
            _statusBanner.value = "Đã xác minh chữ ký Ed25519 (${verified.plugins.size} gói)."
          },
          onFailure = {
            _catalogError.value = it.message ?: "Chữ ký danh mục không hợp lệ."
            _statusBanner.value = "Chữ ký danh mục từ xa không hợp lệ — giữ danh mục đã ký cục bộ."
          },
        )
      } else {
        val local = SignedPluginManager.loadBuiltInVerifiedCatalog()
        _signedCatalog.value = local
        _statusBanner.value = "Đang dùng danh mục Ed25519 ngoại tuyến (${local.plugins.size} gói)."
      }
      _catalogSyncing.value = false
    }
  }

  fun inspectVuzPkgUri(uri: Uri) {
    viewModelScope.launch {
      repo.inspectVuzPkgUri(uri).fold(
        onSuccess = { _pendingVuzPkgInspect.value = it },
        onFailure = { _statusBanner.value = it.message ?: "Gói .vuzpkg không hợp lệ." },
      )
    }
  }

  fun dismissPendingVuzPkg() {
    _pendingVuzPkgInspect.value = null
  }

  fun confirmInstallPendingVuzPkg(userConfirmedUnverified: Boolean) {
    val inspect = _pendingVuzPkgInspect.value ?: return
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.installInspectedVuzPkg(cur, inspect, userConfirmedUnverified).fold(
        onSuccess = { installed ->
          _pendingVuzPkgInspect.value = null
          _statusBanner.value = if (installed.isTrusted) {
            "Đã cài .vuzpkg '${installed.name}' v${installed.version} (${inspect.trustTier.labelVi})."
          } else {
            "Đã cài .vuzpkg '${installed.name}' ở trạng thái bị khóa an toàn. Hãy duyệt quyền Sandbox trước khi chạy."
          }
        },
        onFailure = { err ->
          _pendingVuzPkgInspect.value = null
          _statusBanner.value = err.message ?: "Không thể cài .vuzpkg."
        },
      )
    }
  }

  fun submitCommunityPlugin(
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
  ) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.submitCommunityPlugin(
        cur, id, name, version, description, category, pluginType, licenseType, sourceUrl, manifestJson, permissions
      ).fold(
        onSuccess = {
          _statusBanner.value = "Đã gửi gói '$name' vào hàng đợi kiểm duyệt Web Admin (PENDING)."
        },
        onFailure = { _statusBanner.value = it.message ?: "Gửi plugin thất bại." },
      )
    }
  }

  fun rateCatalogPlugin(pluginId: String, rating: Int, comment: String) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.rateCatalogPlugin(cur, pluginId, rating, comment).fold(
        onSuccess = { json ->
          val avg = json.optDouble("rating_avg", rating.toDouble())
          val cnt = json.optInt("rating_count", 1)
          _statusBanner.value = "Đã gửi đánh giá $rating★ (TB $avg★ / $cnt lượt)."
          syncSignedPluginCatalog()
        },
        onFailure = { _statusBanner.value = it.message ?: "Không thể gửi đánh giá." },
      )
    }
  }

  fun reportCatalogPlugin(pluginId: String, reason: String, details: String) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.reportCatalogPlugin(cur, pluginId, reason, details).fold(
        onSuccess = { json ->
          val rid = json.optInt("report_id", 0)
          _statusBanner.value = "Đã gửi báo cáo #$rid tới Admin để xử lý."
        },
        onFailure = { _statusBanner.value = it.message ?: "Không thể gửi báo cáo." },
      )
    }
  }

  fun backupAndApplyModConfig(
    modId: String,
    displayName: String,
    targetUri: Uri,
    configContent: String,
    license: String,
    sourceUrl: String,
  ) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.backupAndApplyModConfig(cur, modId, displayName, targetUri, configContent, license, sourceUrl).fold(
        onSuccess = { rec ->
          _modBackups.value = repo.listModBackups()
          _statusBanner.value = "Đã sao lưu gốc (${rec.originalSha256.take(10)}…) & áp dụng '$displayName'."
        },
        onFailure = { _statusBanner.value = it.message ?: "Áp dụng gói Mod thất bại." },
      )
    }
  }

  fun restoreModOriginal(modId: String, overrideUri: Uri? = null) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.restoreModOriginal(cur, modId, overrideUri).fold(
        onSuccess = { rec ->
          _modBackups.value = repo.listModBackups()
          _statusBanner.value = "Đã khôi phục nguyên bản '${rec.displayName}' (SHA-256 đã xác thực)."
        },
        onFailure = { _statusBanner.value = it.message ?: "Khôi phục bản gốc thất bại." },
      )
    }
  }

  fun installSignedCatalogPlugin(item: SignedCatalogPlugin) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      if (item.pluginType == VuzPluginType.SCRIPT) {
        _statusBanner.value = "Nhóm Script sẽ mở ở cổng tiếp theo (v1 kích hoạt WebApp, Theme & APK tiện ích)."
        return@launch
      }
      if (item.id in _signedCatalog.value.revokedIds) {
        _statusBanner.value = "Gói ${item.id} đã bị thu hồi bởi Kill Switch."
        return@launch
      }
      repo.installSignedCatalogPlugin(cur, item).fold(
        onSuccess = {
          when (item.pluginType) {
            VuzPluginType.THEME -> _statusBanner.value = "Đã cài & áp dụng giao diện ${item.nameVi}."
            VuzPluginType.WEBAPP -> _statusBanner.value = "Đã cài WebApp Sandbox ${item.nameVi}."
            VuzPluginType.APK -> startCatalogApkDownloadAndInstall(item)
            else -> _statusBanner.value = "Đã cài gói ${item.nameVi}."
          }
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun startCatalogApkDownloadAndInstall(item: SignedCatalogPlugin) {
    val app = getApplication<Application>()
    if (!DistributionPolicy.allowThirdPartyApkInstallers) {
      _statusBanner.value = "Bản Google Play chỉ hỗ trợ WebApp Sandbox & Theme (không cài APK ngoài)."
      return
    }
    if (!SignedPluginManager.isAllowedHttpsUrl(item.downloadUrl)) {
      _statusBanner.value = "URL tải APK phải dùng HTTPS."
      return
    }
    val data = Data.Builder()
      .putString(PluginDownloadWorker.KEY_PLUGIN_ID, item.id)
      .putString(PluginDownloadWorker.KEY_URL, item.downloadUrl)
      .putString(PluginDownloadWorker.KEY_EXPECTED_SHA256, item.sha256)
      .putString(PluginDownloadWorker.KEY_EXT, "apk")
      .build()
    val req = OneTimeWorkRequestBuilder<PluginDownloadWorker>()
      .setInputData(data)
      .build()
    val wm = WorkManager.getInstance(app)
    _activeDownloadWorkId.value = req.id
    _activeDownloadPluginId.value = item.id
    _activeDownloadProgress.value = 0
    wm.enqueue(req)

    viewModelScope.launch {
      wm.getWorkInfoByIdFlow(req.id).collect { info ->
        if (info == null) return@collect
        when (info.state) {
          WorkInfo.State.RUNNING -> {
            _activeDownloadProgress.value = info.progress.getInt(PluginDownloadWorker.KEY_PROGRESS, 0)
          }
          WorkInfo.State.SUCCEEDED -> {
            val path = info.outputData.getString(PluginDownloadWorker.KEY_FILE_PATH).orEmpty()
            _activeDownloadProgress.value = null
            _activeDownloadPluginId.value = null
            _activeDownloadWorkId.value = null
            if (path.isNotBlank()) {
              _downloadedPluginPaths.value = _downloadedPluginPaths.value + (item.id to path)
              val (_, msg) = ApkInstallManager.installCatalogApk(
                context = app,
                apkFile = File(path),
                catalogItem = item,
                revokedIds = _signedCatalog.value.revokedIds,
              )
              _statusBanner.value = msg
            }
          }
          WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> {
            val err = info.outputData.getString(PluginDownloadWorker.KEY_ERROR)
            _activeDownloadProgress.value = null
            _activeDownloadPluginId.value = null
            _activeDownloadWorkId.value = null
            _statusBanner.value = err ?: "Đã hủy tải ${item.nameVi}."
          }
          else -> Unit
        }
      }
    }
  }

  fun cancelActivePluginDownload() {
    val id = _activeDownloadWorkId.value ?: return
    WorkManager.getInstance(getApplication()).cancelWorkById(id)
    _activeDownloadProgress.value = null
    _activeDownloadPluginId.value = null
    _activeDownloadWorkId.value = null
  }

  fun rollbackPlugin(plugin: PluginEntity) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.rollbackPlugin(cur, plugin).fold(
        onSuccess = { _statusBanner.value = "Đã khôi phục ${plugin.name} về bản trước." },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  // ==================== ADMIN ACTIONS ====================
  fun createAdmin(username: String, password: String, perms: Set<AdminPermission>) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.createAdmin(cur, username, password, perms).fold(
        onSuccess = { _statusBanner.value = "Đã tạo Admin $username." },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun toggleUserLock(user: UserEntity) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.setUserLocked(cur, user.id, !user.isLocked).fold(
        onSuccess = { _statusBanner.value = "Đã cập nhật trạng thái ${user.username}." },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun resolvePayment(id: Long, approve: Boolean) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.resolvePayment(cur, id, approve).fold(
        onSuccess = {
          _licenseSummary.value = repo.evaluateLicense(cur.userId)
          _statusBanner.value = if (approve) "Đã duyệt & cấp giấy phép." else "Đã từ chối giao dịch."
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun generateCode(planCode: String, days: Int, onCode: (String) -> Unit) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.generateActivationCode(cur, planCode, days).fold(
        onSuccess = {
          onCode(it)
          _statusBanner.value = "Đã tạo mã kích hoạt: $it"
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun resetDeviceBinding(userId: Long) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.adminResetDeviceBinding(cur, userId).fold(
        onSuccess = { _statusBanner.value = "Đã đặt lại ràng buộc thiết bị." },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun grantUserPlan(userId: Long, planCode: String?) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.adminGrantOrRevokeLicense(cur, userId, planCode).fold(
        onSuccess = {
          if (userId == cur.userId) _licenseSummary.value = repo.evaluateLicense(cur.userId)
          _statusBanner.value = if (planCode == null) "Đã thu hồi giấy phép." else "Đã cấp gói $planCode."
        },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun updatePlan(plan: LicensePlanEntity) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.savePlan(cur, plan).fold(
        onSuccess = { _statusBanner.value = "Đã cập nhật gói ${plan.code}." },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun toggleToolEnabled(toolId: String, enabled: Boolean) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.setToolEnabled(cur, toolId, enabled).fold(
        onSuccess = {},
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun broadcastNotification(titleVi: String, bodyVi: String, kind: String) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.broadcastNotification(cur, titleVi, titleVi, bodyVi, bodyVi, kind).fold(
        onSuccess = { _statusBanner.value = "Đã phát thông báo tới hệ thống." },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun markNotificationsRead() {
    viewModelScope.launch { repo.db.systemDao().markAllRead() }
  }

  fun publishUpdate(version: String, channel: String, notes: String, paused: Boolean) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.prefs.publishUpdateRelease(version, channel, notes, paused)
      repo.broadcastNotification(
        cur,
        "Bản cập nhật $version ($channel)",
        "Update $version ($channel)",
        notes,
        notes,
        "UPDATE",
        version,
      )
      _statusBanner.value = if (paused) "Đã tạm dừng phát hành $version." else "Đã phát hành $version ($channel)."
    }
  }

  fun revokeSession(token: String) {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.revokeSession(cur, token).fold(
        onSuccess = { _statusBanner.value = "Đã thu hồi phiên đăng nhập." },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun exportBackup(passphrase: String, onEncrypted: (String) -> Unit) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.exportEncryptedBackup(cur, passphrase).fold(
        onSuccess = { onEncrypted(it) },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun restoreBackup(encryptedJson: String, passphrase: String) {
    val cur = effectiveWorkspaceSession()
    viewModelScope.launch {
      repo.restoreEncryptedBackup(cur, encryptedJson, passphrase).fold(
        onSuccess = { _statusBanner.value = it },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  // ==================== BOT & WEBHOOK CONNECTORS ====================
  fun loadBotSummary() {
    viewModelScope.launch {
      _botSummary.value = repo.botConnectorStore.getSummary()
    }
  }

  fun saveBotConfig(telegramToken: String?, chatId: String, webhookUrl: String?) {
    viewModelScope.launch {
      repo.botConnectorStore.saveTelegramConfig(telegramToken, chatId)
      if (webhookUrl != null) {
        repo.botConnectorStore.saveWebhookUrl(webhookUrl)
      }
      _botSummary.value = repo.botConnectorStore.getSummary()
      _botActionStatus.value = "Đã lưu cấu hình Bot / Webhook (mã hóa AES-GCM)."
    }
  }

  fun clearTelegramToken() {
    viewModelScope.launch {
      repo.botConnectorStore.clearTelegramToken()
      _botSummary.value = repo.botConnectorStore.getSummary()
      _botActionStatus.value = "Đã xóa Telegram Bot Token."
    }
  }

  fun verifyTelegramBot(tokenOverride: String? = null) {
    viewModelScope.launch {
      _botBusy.value = true
      val token = tokenOverride?.trim()?.takeIf { it.isNotBlank() }
        ?: repo.botConnectorStore.getTelegramToken()
      val res = repo.botWebhookClient.verifyTelegramBot(token)
      _botActionStatus.value = res.message
      _botBusy.value = false
    }
  }

  fun sendTelegramAlert(message: String, tokenOverride: String? = null, chatIdOverride: String? = null) {
    viewModelScope.launch {
      _botBusy.value = true
      val token = tokenOverride?.trim()?.takeIf { it.isNotBlank() }
        ?: repo.botConnectorStore.getTelegramToken()
      val chatId = chatIdOverride?.trim()?.takeIf { it.isNotBlank() }
        ?: repo.botConnectorStore.getTelegramChatId()
      val res = repo.botWebhookClient.sendTelegramMessage(token, chatId, message)
      _botActionStatus.value = res.message
      _botBusy.value = false
    }
  }

  fun sendWebhookAlert(title: String, message: String, urlOverride: String? = null) {
    viewModelScope.launch {
      _botBusy.value = true
      val url = urlOverride?.trim()?.takeIf { it.isNotBlank() }
        ?: repo.botConnectorStore.getWebhookUrl()
      val res = repo.botWebhookClient.sendWebhookAlert(url, title, message)
      _botActionStatus.value = res.message
      _botBusy.value = false
    }
  }

  fun saveVuzBotConfig(gatewayUrl: String, secret: String?) {
    viewModelScope.launch {
      repo.botConnectorStore.saveVuzBotConfig(gatewayUrl, secret)
      _botSummary.value = repo.botConnectorStore.getSummary()
      _botActionStatus.value = "Đã lưu cấu hình VuzBot Gateway (mã hóa AES-GCM)."
    }
  }

  fun clearVuzBotSecret() {
    viewModelScope.launch {
      repo.botConnectorStore.clearVuzBotSecret()
      _botSummary.value = repo.botConnectorStore.getSummary()
      _botActionStatus.value = "Đã xóa VuzBot HMAC Secret."
    }
  }

  fun testVuzBotGateway(gatewayUrlOverride: String? = null) {
    viewModelScope.launch {
      _botBusy.value = true
      val url = gatewayUrlOverride?.trim()?.takeIf { it.isNotBlank() }
        ?: repo.botConnectorStore.getVuzBotGatewayUrl()
      val health = repo.botWebhookClient.probeVuzBotHealth(url)
      if (health.success) {
        val metrics = repo.botWebhookClient.fetchVuzBotMetrics(url)
        _vuzBotMetrics.value = metrics
      }
      _botActionStatus.value = if (health.detail.isNotBlank()) "${health.message} (${health.detail})" else health.message
      _botBusy.value = false
    }
  }

  fun sendVuzBotNotify(text: String, gatewayUrlOverride: String? = null, secretOverride: String? = null) {
    viewModelScope.launch {
      _botBusy.value = true
      val url = gatewayUrlOverride?.trim()?.takeIf { it.isNotBlank() }
        ?: repo.botConnectorStore.getVuzBotGatewayUrl()
      val secret = secretOverride?.trim()?.takeIf { it.isNotBlank() }
        ?: repo.botConnectorStore.getVuzBotSecret()
      val res = repo.botWebhookClient.sendVuzBotNotify(url, secret, text)
      _botActionStatus.value = res.message
      _botBusy.value = false
    }
  }

  fun askVuzBotHook(
    userId: String,
    text: String,
    gatewayUrlOverride: String? = null,
    secretOverride: String? = null,
  ) {
    val clean = text.trim()
    if (clean.isEmpty()) return
    viewModelScope.launch {
      _botBusy.value = true
      _botChatMessages.value = (_botChatMessages.value + BotChatTurn(isUser = true, text = clean)).takeLast(40)
      val url = gatewayUrlOverride?.trim()?.takeIf { it.isNotBlank() }
        ?: repo.botConnectorStore.getVuzBotGatewayUrl()
      val secret = secretOverride?.trim()?.takeIf { it.isNotBlank() }
        ?: repo.botConnectorStore.getVuzBotSecret()
      val res = repo.botWebhookClient.askVuzBotHook(url, secret, userId, clean)
      _botChatMessages.value = (_botChatMessages.value + BotChatTurn(isUser = false, text = res.message)).takeLast(40)
      _botActionStatus.value = if (res.success) "VuzBot đã phản hồi." else res.message
      _botBusy.value = false
    }
  }

  fun clearBotChatConsole() {
    _botChatMessages.value = emptyList()
  }

  // ==================== WORKFLOWS & RECIPES ====================
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val workflowRecipes: StateFlow<List<WorkflowRecipeEntity>> =
    _session.flatMapLatest { s ->
      val ownerKey = s?.username?.ifBlank { "guest" } ?: "guest"
      repo.db.workflowDao().observeRecipes(ownerKey)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  fun saveWorkflowRecipe(
    id: String?,
    name: String,
    description: String,
    trigger: WorkflowTrigger,
    intervalMinutes: Int,
    steps: List<WorkflowStep>,
  ) {
    val ownerKey = effectiveWorkspaceSession().username.ifBlank { "guest" }
    viewModelScope.launch {
      val now = System.currentTimeMillis()
      val existing = if (!id.isNullOrBlank()) repo.db.workflowDao().findRecipe(id) else null
      val entity = WorkflowRecipeEntity(
        id = existing?.id ?: "wf_${now}_${java.util.UUID.randomUUID().toString().take(6)}",
        ownerKey = ownerKey,
        name = name.trim().ifBlank { "Workflow" },
        description = description.trim(),
        triggerType = trigger.code,
        intervalMinutes = intervalMinutes.coerceAtLeast(15),
        stepsJson = WorkflowCodec.encodeSteps(steps),
        isEnabled = existing?.isEnabled ?: true,
        lastRunAt = existing?.lastRunAt ?: 0L,
        lastStatus = existing?.lastStatus ?: "IDLE",
        createdAt = existing?.createdAt ?: now,
        updatedAt = now,
      )
      repo.db.workflowDao().upsertRecipe(entity)
      WorkflowSchedulerWorker.syncRecipeSchedule(getApplication(), entity)
      _statusBanner.value = "Đã lưu workflow ${entity.name}."
    }
  }

  fun toggleWorkflowRecipe(recipe: WorkflowRecipeEntity) {
    viewModelScope.launch {
      val updated = recipe.copy(isEnabled = !recipe.isEnabled, updatedAt = System.currentTimeMillis())
      repo.db.workflowDao().upsertRecipe(updated)
      WorkflowSchedulerWorker.syncRecipeSchedule(getApplication(), updated)
    }
  }

  fun deleteWorkflowRecipe(recipe: WorkflowRecipeEntity) {
    viewModelScope.launch {
      WorkflowSchedulerWorker.cancelRecipeSchedule(getApplication(), recipe.id)
      repo.db.workflowDao().deleteRecipe(recipe.id)
    }
  }

  fun runWorkflowNow(recipe: WorkflowRecipeEntity) {
    val actor = effectiveWorkspaceSession().username
    viewModelScope.launch {
      val run = workflowEngine.executeRecipe(
        recipe = recipe,
        triggerSource = "MANUAL",
        isBackground = false,
        actor = actor,
      )
      _statusBanner.value = "Workflow '${recipe.name}': ${run.status}"
    }
  }

  fun approveWorkflowRun(runId: String) {
    val actor = effectiveWorkspaceSession().username
    viewModelScope.launch {
      val res = workflowEngine.approveAndResume(runId, actor)
      if (res != null) {
        _statusBanner.value = "Workflow '${res.recipeName}': ${res.status}"
      }
    }
  }

  fun rejectWorkflowRun(runId: String) {
    val actor = effectiveWorkspaceSession().username
    viewModelScope.launch {
      val res = workflowEngine.rejectSuspendedRun(runId, actor)
      if (res != null) {
        _statusBanner.value = "Đã từ chối workflow '${res.recipeName}'."
      }
    }
  }

  fun triggerAppLaunchWorkflows() {
    val actor = effectiveWorkspaceSession().username
    viewModelScope.launch {
      val recipes = repo.db.workflowDao().findEnabledByTrigger(WorkflowTrigger.APP_LAUNCH.code)
      recipes.forEach { rec ->
        workflowEngine.executeRecipe(
          recipe = rec,
          triggerSource = WorkflowTrigger.APP_LAUNCH.code,
          isBackground = true,
          actor = "app_launch:$actor",
        )
      }
    }
  }

  // ==================== E2E ENCRYPTED BACKUP (ARGON2ID + AES-GCM) ====================
  fun exportPersonalE2EBackup(
    password: String,
    includeApiKeys: Boolean,
    onEncrypted: (String) -> Unit,
  ) {
    val cur = effectiveWorkspaceSession()
    val ownerKey = cur.username.ifBlank { "guest" }
    viewModelScope.launch {
      e2eBackupManager.exportArchive(
        ownerKey = ownerKey,
        actor = cur.username,
        password = password,
        includeApiKeys = includeApiKeys,
      ).fold(
        onSuccess = { onEncrypted(it) },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun importPersonalE2EBackup(envelopeJson: String, password: String) {
    val cur = effectiveWorkspaceSession()
    val ownerKey = cur.username.ifBlank { "guest" }
    viewModelScope.launch {
      e2eBackupManager.importArchive(
        ownerKey = ownerKey,
        actor = cur.username,
        envelopeJson = envelopeJson,
        password = password,
      ).fold(
        onSuccess = { s ->
          _statusBanner.value = "Khôi phục E2E thành công: Vault=${s.vaultCount}, Notes=${s.notesCount}, Todos=${s.todosCount}, Presets=${s.presetsCount}, Keys=${s.apiKeysCount}"
        },
        onFailure = { _statusBanner.value = "Lỗi khôi phục E2E: ${it.message}" },
      )
    }
  }

  // ==================== WEB WATCH & SALE HUNTER ====================
  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  val webWatches: StateFlow<List<WebWatchEntity>> =
    _session.flatMapLatest { s ->
      val ownerKey = s?.username?.ifBlank { "guest" } ?: "guest"
      repo.observeWebWatches(ownerKey)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  fun saveWebWatch(title: String, url: String, targetPriceVnd: Long?, targetDropPct: Int?) {
    val ownerKey = effectiveWorkspaceSession().username.ifBlank { "guest" }
    viewModelScope.launch {
      repo.saveWebWatch(ownerKey, title, url, targetPriceVnd, targetDropPct).fold(
        onSuccess = { w ->
          _statusBanner.value = "Đã thêm theo dõi giá: ${w.title}."
        },
        onFailure = { _statusBanner.value = it.message ?: "Không thể lưu theo dõi giá." },
      )
    }
  }

  fun checkWebWatchNow(watchId: String) {
    viewModelScope.launch {
      _webWatchCheckingId.value = watchId
      repo.checkWebWatchNow(watchId, getApplication()).fold(
        onSuccess = { outcome ->
          val lang = settings.value.language
          _statusBanner.value = if (lang == AppLanguage.VI) outcome.messageVi else outcome.messageEn
        },
        onFailure = { _statusBanner.value = it.message ?: "Kiểm tra giá thất bại." },
      )
      _webWatchCheckingId.value = null
    }
  }

  fun deleteWebWatch(watchId: String) {
    viewModelScope.launch {
      repo.deleteWebWatch(watchId)
      _statusBanner.value = "Đã xóa mục theo dõi giá."
    }
  }
}
