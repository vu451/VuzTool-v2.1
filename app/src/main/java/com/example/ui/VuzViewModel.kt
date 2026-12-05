package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.core.ai.GeminiModelInfo
import com.example.core.common.UiState
import com.example.core.security.BotConnectorSummary
import com.example.data.local.*
import com.example.data.model.*
import com.example.data.remote.AppUpdateInfo
import com.example.data.remote.BackendProbeResult
import com.example.data.remote.GoogleAuthHelper
import com.example.data.repo.VuzRepository
import com.example.tools.ApkInstallManager
import com.example.tools.OtaDownloadWorker
import com.example.tools.PluginDownloadWorker
import com.example.tools.SignedCatalogPlugin
import com.example.tools.SignedPluginManager
import com.example.tools.VerifiedPluginCatalog
import com.example.tools.VuzPluginType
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

  private val _signedCatalog = MutableStateFlow(SignedPluginManager.loadBuiltInVerifiedCatalog())
  val signedCatalog: StateFlow<VerifiedPluginCatalog> = _signedCatalog.asStateFlow()

  private val _catalogSyncing = MutableStateFlow(false)
  val catalogSyncing: StateFlow<Boolean> = _catalogSyncing.asStateFlow()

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
      val restored = repo.restoreSession()
      _session.value = restored
      if (restored != null) {
        repo.ensureConversationExists(restored.userId, settings.value.selectedAiConversationId)
        _licenseSummary.value = repo.evaluateLicense(restored.userId)
      } else {
        GoogleAuthHelper.attemptAutoSignIn(application)
        repo.ensureConversationExists(0L, settings.value.selectedAiConversationId)
        _licenseSummary.value = repo.evaluateLicense(0L)
      }
      _isBooting.value = false
    }
  }

  fun clearBanner() { _statusBanner.value = null }
  fun dismissRecoveryCodes() { _recoveryCodesOnce.value = null }
  fun clearToolResult() { _toolRunState.value = ToolRunUiState() }

  fun completeOnboarding() {
    viewModelScope.launch { repo.prefs.setOnboardingCompleted(true) }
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
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.refreshOfflineGrace(cur)
      _licenseSummary.value = repo.evaluateLicense(cur.userId)
      _statusBanner.value = "Đã đồng bộ & làm mới thời hạn ngoại tuyến."
    }
  }

  fun transferDevice() {
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.transferLicenseToThisDevice(cur).fold(
        onSuccess = {
          _licenseSummary.value = repo.evaluateLicense(cur.userId)
          _statusBanner.value = "Đã chuyển giấy phép sang thiết bị này."
        },
        onFailure = { _statusBanner.value = it.message },
      )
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

  fun setSelectedThemePack(packId: String) {
    viewModelScope.launch {
      repo.prefs.setSelectedThemePackId(packId)
      _statusBanner.value = "Đã áp dụng gói giao diện: $packId"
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
      val pro = repo.isProFeatureUnlocked(userId) || (_session.value?.role != null && _session.value?.role != UserRole.USER)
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

  fun sendAiMessage(mode: AiMode, text: String) {
    val cur = effectiveWorkspaceSession()
    if (text.isBlank()) return
    val convId = activeConversationId.value
    val owner = currentPersonalOwnerKey()
    viewModelScope.launch {
      _aiSending.value = true
      _streamingAiText.value = null
      repo.sendAiPrompt(
        session = cur,
        mode = mode,
        userText = text.trim(),
        conversationId = convId,
        ownerKey = owner,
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

  fun probeBackend(url: String) {
    viewModelScope.launch {
      repo.prefs.setBackendUrl(url)
      _backendProbe.value = repo.serverClient.probeHealth(url)
    }
  }

  fun dismissUpdateDialog() {
    _updateDialogVisible.value = false
  }

  fun showUpdateDialog() {
    if (_availableUpdate.value?.hasUpdate == true) {
      _updateDialogVisible.value = true
    }
  }

  fun startOtaDownloadAndInstall(upd: AppUpdateInfo) {
    val app = getApplication<Application>()
    if (!SignedPluginManager.isAllowedHttpsUrl(upd.downloadUrl) || !upd.downloadUrl.endsWith(".apk", ignoreCase = true)) {
      _statusBanner.value = "Liên kết OTA không trỏ tới tệp .apk HTTPS hợp lệ — hãy mở trang GitHub Releases."
      return
    }
    val data = Data.Builder()
      .putString(OtaDownloadWorker.KEY_URL, upd.downloadUrl)
      .putString(OtaDownloadWorker.KEY_EXPECTED_SHA256, upd.sha256)
      .putString(OtaDownloadWorker.KEY_VERSION, upd.latestVersion)
      .build()
    val req = OneTimeWorkRequestBuilder<OtaDownloadWorker>()
      .setInputData(data)
      .build()
    val wm = WorkManager.getInstance(app)
    _otaWorkId.value = req.id
    _otaDownloadProgress.value = 0
    wm.enqueue(req)

    viewModelScope.launch {
      wm.getWorkInfoByIdFlow(req.id).collect { info ->
        if (info == null) return@collect
        when (info.state) {
          WorkInfo.State.RUNNING -> {
            _otaDownloadProgress.value = info.progress.getInt(OtaDownloadWorker.KEY_PROGRESS, 0)
          }
          WorkInfo.State.SUCCEEDED -> {
            val path = info.outputData.getString(OtaDownloadWorker.KEY_FILE_PATH).orEmpty()
            _otaDownloadProgress.value = null
            _otaWorkId.value = null
            if (path.isNotBlank()) {
              val (_, msg) = ApkInstallManager.installApkViaPackageInstaller(app, File(path))
              _statusBanner.value = msg
            }
          }
          WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> {
            val err = info.outputData.getString(OtaDownloadWorker.KEY_ERROR)
            _otaDownloadProgress.value = null
            _otaWorkId.value = null
            _statusBanner.value = err ?: "Đã hủy tải bản cập nhật OTA."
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
  }

  fun checkForAppUpdate(
    silent: Boolean = false,
    urlOverride: String? = null,
    channelOverride: String? = null,
    onResult: ((String) -> Unit)? = null,
  ) {
    if (_checkingUpdate.value) return
    if (silent && autoUpdateChecked) return
    viewModelScope.launch {
      _checkingUpdate.value = true
      if (silent) autoUpdateChecked = true
      val url = urlOverride ?: settings.value.backendUrl
      val channel = channelOverride ?: settings.value.updateChannel
      val currentVer = BuildConfig.VERSION_NAME
      repo.serverClient.checkForAppUpdate(url, channel, currentVer).fold(
        onSuccess = { info ->
          _availableUpdate.value = info
          if (info.hasUpdate) {
            repo.prefs.publishUpdateRelease(info.latestVersion, info.source, info.releaseNotes, info.isPaused)
            _updateDialogVisible.value = true
            onResult?.invoke("Phiên bản mới v${info.latestVersion} (${info.source}) đã sẵn sàng!")
          } else if (!silent) {
            onResult?.invoke("Bạn đang dùng bản mới nhất v$currentVer (${info.source}: v${info.latestVersion}).")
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
      val res = repo.toolEngine.executePlugin(plugin, input)
      _toolRunState.value = ToolRunUiState(runningToolId = null, lastResult = res)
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
    val cur = _session.value ?: return
    viewModelScope.launch {
      repo.exportEncryptedBackup(cur, passphrase).fold(
        onSuccess = { onEncrypted(it) },
        onFailure = { _statusBanner.value = it.message },
      )
    }
  }

  fun restoreBackup(encryptedJson: String, passphrase: String) {
    val cur = _session.value ?: return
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
}
