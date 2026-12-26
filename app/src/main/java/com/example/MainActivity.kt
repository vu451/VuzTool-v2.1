package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.BuildConfig
import com.example.core.config.RemoteConfigState
import com.example.data.local.AppMode
import com.example.data.model.*
import com.example.security.ClipboardSafetyHelper
import com.example.security.configureAppCheck
import androidx.lifecycle.lifecycleScope
import com.example.tools.BridgeDeepLinkRequest
import com.example.tools.AccessKeyManager
import com.example.tools.CloudProManager
import com.example.tools.PrivilegeAndTermuxBridge
import kotlinx.coroutines.launch
import com.example.tools.ReminderNotifier
import com.example.tools.ShareActionDispatcher
import com.example.tools.ShareIntentParser
import com.example.tools.SharedPayload
import com.example.tools.ToolDefinitions
import com.example.tools.VuzDeepLinkAction
import com.example.tools.VuzDeepLinkRouter
import com.example.ui.PersonalSyncViewModel
import com.example.ui.VuzViewModel
import com.example.ui.components.ApkCheckerDialog
import com.example.ui.components.AppTopBar
import com.example.ui.components.AppUpdateDialog
import com.example.ui.components.CommandPaletteActions
import com.example.ui.components.CommandPaletteDialog
import com.example.ui.components.CommandPaletteEngine
import com.example.ui.components.CommandPaletteTarget
import com.example.ui.components.GearVAnimatedEmblem
import com.example.ui.components.LanguageToggleButton
import com.example.ui.components.NeonBadge
import com.example.ui.components.OtaUiState
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.QuickGuideDialog
import com.example.ui.components.SensitiveScreenEffect
import com.example.ui.components.ShareActionChooserSheet
import com.example.ui.components.SignatureMigrationDialog
import com.example.ui.components.VuzFormatters
import com.example.ui.components.VuzLogoHeader
import com.example.ui.screens.*
import com.example.ui.theme.*
import com.example.widget.VuzQuickWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private enum class MainDestination(val route: String, val icon: ImageVector, val showInBar: Boolean) {
  HOME("dashboard", Icons.Filled.Home, true),
  PERSONAL("personal", Icons.Filled.Widgets, false),
  TOOLS("tools", Icons.Filled.Build, true),
  AI("ai_hub", Icons.Filled.AutoAwesome, true),
  STORE("store", Icons.Filled.Storefront, true),
  PROFILE("profile", Icons.Filled.AccountCircle, true),
  DEV_STUDIO("dev_studio", Icons.Filled.Terminal, false),
  CATEGORIES("categories", Icons.Filled.Category, false),
  ONLINE("online_center", Icons.Filled.Public, false),
  SETTINGS("settings", Icons.Filled.Settings, false),
  LICENSES("licenses", Icons.Filled.VerifiedUser, false),
}

class MainActivity : FragmentActivity() {
  private val widgetDestState = MutableStateFlow<String?>(null)
  private val sharedPayloadState = MutableStateFlow<SharedPayload?>(null)
  private val bridgeRequestState = MutableStateFlow<BridgeDeepLinkRequest?>(null)
  private val vuzDeepLinkState = MutableStateFlow<VuzDeepLinkAction?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    VuzStrings.init(this)
    configureAppCheck(this, intent)
    ReminderNotifier.ensureChannel(this)
    CloudProManager.schedulePeriodicRefresh(this)
    lifecycleScope.launch {
      AccessKeyManager.refresh(this@MainActivity)
      CloudProManager.refreshFromStorage(this@MainActivity)
      CloudProManager.refreshFromServer(this@MainActivity)
    }
    bridgeRequestState.value = PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(intent?.data)
    vuzDeepLinkState.value = VuzDeepLinkRouter.parse(intent?.data)
    widgetDestState.value = intent?.getStringExtra(VuzQuickWidgetProvider.EXTRA_VUZ_DEST)
    sharedPayloadState.value = ShareIntentParser.parse(intent, contentResolver)
    enableEdgeToEdge()
    setContent {
      val rootVm: VuzViewModel = viewModel()
      val rootSettings by rootVm.settings.collectAsStateWithLifecycle()
      val styleFlow = remember { com.example.ui.theme.NextGenStyleStore.flow(this@MainActivity) }
      val nextGenStyle by styleFlow.collectAsStateWithLifecycle(initialValue = com.example.ui.theme.NextGenStyleState())
      VuzToolTheme(
        dynamicColor = rootSettings.dynamicColorEnabled,
        themePackId = rootSettings.selectedThemePackId,
        themeMode = rootSettings.selectedThemeMode,
        reducedMotion = rootSettings.reducedMotionEnabled,
        designStyle = nextGenStyle.style,
        density = nextGenStyle.density,
        customHybrid = nextGenStyle.customHybrid,
      ) {
        val pendingWidgetDest by widgetDestState.collectAsStateWithLifecycle()
        val pendingSharedPayload by sharedPayloadState.collectAsStateWithLifecycle()
        val pendingBridgeRequest by bridgeRequestState.collectAsStateWithLifecycle()
        val pendingVuzDeepLink by vuzDeepLinkState.collectAsStateWithLifecycle()
        VuzToolApp(
          vm = rootVm,
          bridgeRequest = pendingBridgeRequest,
          onConsumeBridgeRequest = { bridgeRequestState.value = null },
          vuzDeepLinkAction = pendingVuzDeepLink,
          onConsumeVuzDeepLink = { vuzDeepLinkState.value = null },
          widgetDestination = pendingWidgetDest,
          onConsumeWidgetDestination = { widgetDestState.value = null },
          sharedPayload = pendingSharedPayload,
          onConsumeSharedPayload = { sharedPayloadState.value = null },
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    PrivilegeAndTermuxBridge.parseBridgeDeepLinkRequest(intent.data)?.let {
      bridgeRequestState.value = it
    }
    VuzDeepLinkRouter.parse(intent.data)?.let {
      vuzDeepLinkState.value = it
    }
    intent.getStringExtra(VuzQuickWidgetProvider.EXTRA_VUZ_DEST)?.let {
      widgetDestState.value = it
    }
    ShareIntentParser.parse(intent, contentResolver)?.let {
      sharedPayloadState.value = it
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VuzToolApp(
  vm: VuzViewModel = viewModel(),
  syncVm: PersonalSyncViewModel = viewModel(),
  initialBridgePayload: String? = null,
  bridgeRequest: BridgeDeepLinkRequest? = null,
  onConsumeBridgeRequest: () -> Unit = {},
  vuzDeepLinkAction: VuzDeepLinkAction? = null,
  onConsumeVuzDeepLink: () -> Unit = {},
  widgetDestination: String? = null,
  onConsumeWidgetDestination: () -> Unit = {},
  sharedPayload: SharedPayload? = null,
  onConsumeSharedPayload: () -> Unit = {},
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val isBooting by vm.isBooting.collectAsStateWithLifecycle()
  val session by vm.session.collectAsStateWithLifecycle()
  val firebaseUser by syncVm.firebaseUser.collectAsStateWithLifecycle()
  val settings by vm.settings.collectAsStateWithLifecycle()
  val superAdminCount by vm.superAdminCount.collectAsStateWithLifecycle()
  val license by vm.licenseSummary.collectAsStateWithLifecycle()
  val banner by vm.statusBanner.collectAsStateWithLifecycle()
  val syncBanner by syncVm.messageBanner.collectAsStateWithLifecycle()
  val recoveryCodes by vm.recoveryCodesOnce.collectAsStateWithLifecycle()

  val networkStatus by syncVm.networkStatus.collectAsStateWithLifecycle()
  val notes by syncVm.notes.collectAsStateWithLifecycle()
  val conflictNotes by syncVm.conflictNotes.collectAsStateWithLifecycle()
  val todos by syncVm.todos.collectAsStateWithLifecycle()
  val expenses by syncVm.expenses.collectAsStateWithLifecycle()
  val pendingSyncCount by syncVm.pendingSyncCount.collectAsStateWithLifecycle()
  val isSyncing by syncVm.isSyncing.collectAsStateWithLifecycle()
  val lastSyncSummary by syncVm.lastSyncSummary.collectAsStateWithLifecycle()
  val googleAuthInProgress by syncVm.googleAuthInProgress.collectAsStateWithLifecycle()
  val googleAuthStatus by syncVm.googleAuthStatus.collectAsStateWithLifecycle()
  val speedTestRunning by syncVm.speedTestRunning.collectAsStateWithLifecycle()
  val speedTestResult by syncVm.speedTestResult.collectAsStateWithLifecycle()
  val cacheInfo by syncVm.cacheInfo.collectAsStateWithLifecycle()

  val plans by vm.plans.collectAsStateWithLifecycle()
  val toolConfigs by vm.toolConfigs.collectAsStateWithLifecycle()
  val aiConfigs by vm.aiConfigs.collectAsStateWithLifecycle()
  val plugins by vm.plugins.collectAsStateWithLifecycle()
  val workflowRecipes by vm.workflowRecipes.collectAsStateWithLifecycle()
  val workflowRuns by vm.workflowRuns.collectAsStateWithLifecycle()
  val pendingWorkflowApprovals by vm.pendingWorkflowApprovals.collectAsStateWithLifecycle()

  LaunchedEffect(Unit) {
    vm.triggerAppLaunchWorkflows()
  }
  val notifications by vm.notifications.collectAsStateWithLifecycle()
  val campaigns by vm.campaigns.collectAsStateWithLifecycle()
  val userHistory by vm.userToolHistory.collectAsStateWithLifecycle()
  val userPayments by vm.userPayments.collectAsStateWithLifecycle()
  val userLicenseHistory by vm.userLicenseHistory.collectAsStateWithLifecycle()
  val aiConversations by vm.aiConversations.collectAsStateWithLifecycle()
  val aiPromptPresets by vm.aiPromptPresets.collectAsStateWithLifecycle()
  val activeConversationId by vm.activeConversationId.collectAsStateWithLifecycle()
  val aiMessages by vm.aiMessages.collectAsStateWithLifecycle()
  val aiSending by vm.aiSending.collectAsStateWithLifecycle()
  val streamingAiText by vm.streamingAiText.collectAsStateWithLifecycle()
  val geminiModelsState by vm.geminiModelsState.collectAsStateWithLifecycle()
  val aiDoctorReport by vm.aiDoctorReport.collectAsStateWithLifecycle()
  val aiDoctorRunning by vm.aiDoctorRunning.collectAsStateWithLifecycle()
  val toolRunState by vm.toolRunState.collectAsStateWithLifecycle()
  val backendProbe by vm.backendProbe.collectAsStateWithLifecycle()
  val availableUpdate by vm.availableUpdate.collectAsStateWithLifecycle()
  val updateDialogVisible by vm.updateDialogVisible.collectAsStateWithLifecycle()
  val botSummary by vm.botSummary.collectAsStateWithLifecycle()
  val botActionStatus by vm.botActionStatus.collectAsStateWithLifecycle()
  val botBusy by vm.botBusy.collectAsStateWithLifecycle()
  val vuzBotMetrics by vm.vuzBotMetrics.collectAsStateWithLifecycle()
  val botChatMessages by vm.botChatMessages.collectAsStateWithLifecycle()
  val pomodoroSessions by vm.pomodoroSessions.collectAsStateWithLifecycle()
  val vaultEntries by vm.vaultEntries.collectAsStateWithLifecycle()
  val signedCatalog by vm.signedCatalog.collectAsStateWithLifecycle()
  val catalogSyncing by vm.catalogSyncing.collectAsStateWithLifecycle()
  val catalogError by vm.catalogError.collectAsStateWithLifecycle()
  val pendingVuzPkgInspect by vm.pendingVuzPkgInspect.collectAsStateWithLifecycle()
  val modBackups by vm.modBackups.collectAsStateWithLifecycle()
  val activeDownloadPluginId by vm.activeDownloadPluginId.collectAsStateWithLifecycle()
  val activeDownloadProgress by vm.activeDownloadProgress.collectAsStateWithLifecycle()
  val otaUiState by vm.otaUiState.collectAsStateWithLifecycle()
  val signatureMigrationVisible by vm.signatureMigrationVisible.collectAsStateWithLifecycle()
  val remoteConfig by vm.remoteConfigState.collectAsStateWithLifecycle()
  val appLocked by vm.appLocked.collectAsStateWithLifecycle()
  val webWatches by vm.webWatches.collectAsStateWithLifecycle()
  val webWatchCheckingId by vm.webWatchCheckingId.collectAsStateWithLifecycle()
  val backendUsername by vm.backendUsername.collectAsStateWithLifecycle()
  val licenseSyncing by vm.licenseSyncing.collectAsStateWithLifecycle()
  val appMode = settings.appMode
  var apkCheckerExpectedSha by rememberSaveable { mutableStateOf<String?>(null) }
  var showSetupCenterSheet by rememberSaveable { mutableStateOf(false) }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_STOP -> vm.onAppBackgrounded()
        Lifecycle.Event.ON_START -> vm.checkAppLockOnResume()
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(session?.username) {
    syncVm.bindLocalUsername(session?.username)
  }

  val snackbarHostState = remember { SnackbarHostState() }
  LaunchedEffect(banner) {
    val msg = banner
    if (!msg.isNullOrBlank()) {
      snackbarHostState.showSnackbar(msg)
      vm.clearBanner()
    }
  }
  LaunchedEffect(syncBanner) {
    val msg = syncBanner
    if (!msg.isNullOrBlank()) {
      snackbarHostState.showSnackbar(msg)
      syncVm.clearMessage()
    }
  }

  val language = settings.language
  var currentDest by rememberSaveable(
    stateSaver = Saver(
      save = { it.route },
      restore = { r -> MainDestination.entries.firstOrNull { it.route == r } ?: MainDestination.HOME },
    ),
  ) { mutableStateOf(MainDestination.HOME) }
  var pendingToolOpen by remember { mutableStateOf<ToolDefinition?>(null) }
  var pendingToolCategory by rememberSaveable { mutableStateOf<ToolCategory?>(null) }
  var pendingToolWebWatch by rememberSaveable { mutableStateOf(false) }
  var pendingToolUltraLab by rememberSaveable { mutableStateOf(false) }
  var pendingToolUltraSection by rememberSaveable { mutableStateOf(UltraSection.CATALOG_200) }
  var requestedOnlineTab by rememberSaveable { mutableStateOf(OnlineSubTab.NET_TOOLS) }
  var onlineTabNonce by rememberSaveable { mutableIntStateOf(0) }
  var pendingAiPrompt by rememberSaveable { mutableStateOf<String?>(null) }
  var pendingStudioTab by rememberSaveable { mutableStateOf<StudioTab?>(null) }
  var pendingStudioCode by rememberSaveable { mutableStateOf<String?>(null) }
  var pendingStudioLang by rememberSaveable { mutableStateOf<String?>(null) }
  var pendingStudioFile by rememberSaveable { mutableStateOf<String?>(null) }
  var personalTab by rememberSaveable { mutableStateOf(PersonalTab.NOTES) }
  var personalUtility by rememberSaveable { mutableStateOf(DailyUtilityTool.EVERYDAY) }
  var showGuideDialog by rememberSaveable { mutableStateOf(false) }
  var showCommandPalette by rememberSaveable { mutableStateOf(false) }

  val isWorkspaceEntered = !isBooting && settings.onboardingCompleted &&
    (session != null || firebaseUser != null || settings.guestOfflineActive)

  LaunchedEffect(isWorkspaceEntered, networkStatus.isOnline) {
    if (isWorkspaceEntered && networkStatus.isOnline) {
      vm.checkForAppUpdate(silent = true)
    }
  }

  LaunchedEffect(appMode, currentDest) {
    if (appMode == AppMode.NORMAL && currentDest in setOf(MainDestination.DEV_STUDIO, MainDestination.ONLINE, MainDestination.CATEGORIES)) {
      currentDest = MainDestination.HOME
    }
  }

  LaunchedEffect(isWorkspaceEntered, vuzDeepLinkAction) {
    val action = vuzDeepLinkAction ?: return@LaunchedEffect
    if (!isWorkspaceEntered) return@LaunchedEffect
    when (action) {
      is VuzDeepLinkAction.OpenTool -> {
        val def = ToolDefinitions.find(action.toolId)
        if (def != null) {
          pendingToolOpen = def
          currentDest = MainDestination.TOOLS
        } else {
          vm.postBanner(VuzStrings.t(language, "Không tìm thấy công cụ: ${action.toolId}", "Tool not found: ${action.toolId}"))
        }
        onConsumeVuzDeepLink()
      }
      VuzDeepLinkAction.OpenSetupCenter -> {
        showSetupCenterSheet = true
        onConsumeVuzDeepLink()
      }
      VuzDeepLinkAction.OpenAiHub -> {
        currentDest = MainDestination.AI
        onConsumeVuzDeepLink()
      }
      VuzDeepLinkAction.OpenShadowHub -> {
        pendingToolUltraSection = UltraSection.SHADOW_HUB
        pendingToolUltraLab = true
        currentDest = MainDestination.TOOLS
        onConsumeVuzDeepLink()
      }
      is VuzDeepLinkAction.ConfirmImportConfig, is VuzDeepLinkAction.ConfirmAddBot -> {
        // Rendered inside confirmation AlertDialog below
      }
    }
  }

  LaunchedEffect(isWorkspaceEntered, widgetDestination, appMode) {
    val destKey = widgetDestination
    if (isWorkspaceEntered && !destKey.isNullOrBlank()) {
      when (destKey) {
        VuzQuickWidgetProvider.DEST_AI -> currentDest = MainDestination.AI
        VuzQuickWidgetProvider.DEST_DAILY_QR -> {
          personalTab = PersonalTab.UTILITIES
          personalUtility = DailyUtilityTool.QR
          currentDest = MainDestination.PERSONAL
        }
        VuzQuickWidgetProvider.DEST_TODOS -> {
          personalTab = PersonalTab.TODOS
          currentDest = MainDestination.PERSONAL
        }
        VuzQuickWidgetProvider.DEST_POMODORO -> {
          personalTab = PersonalTab.UTILITIES
          personalUtility = DailyUtilityTool.POMODORO
          currentDest = MainDestination.PERSONAL
        }
        VuzQuickWidgetProvider.DEST_CODE_STUDIO -> {
          if (appMode == AppMode.DEVELOPER) {
            pendingStudioTab = StudioTab.EDITOR
            currentDest = MainDestination.DEV_STUDIO
          } else {
            currentDest = MainDestination.HOME
            vm.postBanner(VuzStrings.t(language, "Bật Chế độ nhà phát triển trong Cài đặt để mở Code Studio.", "Enable Developer Mode in Settings to open Code Studio."))
          }
        }
        VuzQuickWidgetProvider.DEST_ONLINE_LAN -> {
          if (appMode == AppMode.DEVELOPER) {
            currentDest = MainDestination.ONLINE
          } else {
            currentDest = MainDestination.HOME
            vm.postBanner(VuzStrings.t(language, "Bật Chế độ nhà phát triển trong Cài đặt để mở Trung tâm Mạng.", "Enable Developer Mode in Settings to open Network Center."))
          }
        }
        else -> currentDest = MainDestination.HOME
      }
      onConsumeWidgetDestination()
    }
  }

  if (isWorkspaceEntered && currentDest != MainDestination.HOME) {
    BackHandler { currentDest = MainDestination.HOME }
  }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    snackbarHost = {
      SnackbarHost(hostState = snackbarHostState) { data ->
        Snackbar(
          snackbarData = data,
          containerColor = MaterialTheme.colorScheme.inverseSurface,
          contentColor = MaterialTheme.colorScheme.inverseOnSurface,
          actionColor = MaterialTheme.colorScheme.inversePrimary,
          shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        )
      }
    },
    contentWindowInsets = WindowInsets.safeDrawing,
  ) { innerPadding ->
    val accessKeyState by AccessKeyManager.state.collectAsStateWithLifecycle()
    val rootStage = when {
      isBooting -> "boot"
      !settings.onboardingCompleted -> "onboarding"
      !isWorkspaceEntered -> "auth"
      accessKeyState.gateRequiredAndLocked -> "access_key_gate"
      else -> "workspace"
    }

    val reduceMotion = com.example.ui.components.rememberReduceMotion()
    AnimatedContent(
      targetState = rootStage,
      transitionSpec = {
        if (reduceMotion) {
          fadeIn(tween(0)) togetherWith fadeOut(tween(0))
        } else {
          fadeIn(tween(240)) togetherWith fadeOut(tween(180))
        }
      },
      label = "root_stage_anim",
      modifier = Modifier.fillMaxSize(),
    ) { stage ->
      when (stage) {
        "boot" -> Box(
          modifier = Modifier.fillMaxSize().padding(innerPadding).background(MaterialTheme.colorScheme.background),
          contentAlignment = Alignment.Center,
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            GearVAnimatedEmblem()
            VuzLogoHeader()
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
          }
        }

        "onboarding" -> OnboardingScreen(
          language = language,
          onToggleLanguage = vm::toggleLanguage,
          onFinish = vm::completeOnboarding,
          modifier = Modifier.padding(innerPadding),
        )

        "auth" -> AuthScreen(
          language = language,
          superAdminExists = superAdminCount > 0,
          googleAuthInProgress = googleAuthInProgress,
          googleAuthStatus = googleAuthStatus,
          onToggleLanguage = vm::toggleLanguage,
          onGoogleSignIn = { syncVm.signInWithGoogle(context) },
          onGoogleOneTapSignIn = { syncVm.signInWithGoogle(context, useOneTapFallback = true) },
          onDismissAuthStatus = syncVm::clearGoogleAuthStatus,
          onEmailSignIn = syncVm::signInWithEmail,
          onEmailRegister = syncVm::registerWithEmail,
          onContinueOffline = vm::enterGuestOfflineMode,
          onCreateSuperAdmin = vm::createSuperAdmin,
          onLogin = vm::login,
          onRegisterFree = vm::registerFreeUser,
          onRecover = vm::recoverPassword,
          modifier = Modifier.padding(innerPadding),
        )

        "access_key_gate" -> com.example.ui.screens.AccessKeyGateScreen(
          language = language,
          deviceId = vm.repo.deviceId,
          isStartupGate = true,
          modifier = Modifier.padding(innerPadding),
        )

        else -> {

    val activeSession = session ?: AuthSessionState(
      userId = 0L,
      username = firebaseUser?.displayName?.takeIf { it.isNotBlank() }
        ?: firebaseUser?.email?.substringBefore("@")
        ?: VuzStrings.t(language, "Khách", "Guest"),
      role = UserRole.USER,
      permissions = emptySet(),
      sessionToken = "workspace",
      deviceId = vm.repo.deviceId,
    )
    val cloudProState by CloudProManager.state.collectAsStateWithLifecycle()
    val appLifecycleOwner = LocalLifecycleOwner.current
    val appCtx = LocalContext.current
    val proRefreshScope = rememberCoroutineScope()
    DisposableEffect(appLifecycleOwner) {
      val obs = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
          proRefreshScope.launch {
            AccessKeyManager.refresh(appCtx)
            CloudProManager.refreshFromStorage(appCtx)
            CloudProManager.refreshFromServer(appCtx)
          }
        }
      }
      appLifecycleOwner.lifecycle.addObserver(obs)
      onDispose { appLifecycleOwner.lifecycle.removeObserver(obs) }
    }
    // Paid Pro removed: advanced features unlock via 24h Link4m Pro Key.
    val isProUser = accessKeyState.proActive

    val barDestinations = remember(appMode) {
      if (appMode == AppMode.DEVELOPER) {
        listOf(MainDestination.HOME, MainDestination.TOOLS, MainDestination.DEV_STUDIO, MainDestination.STORE, MainDestination.PROFILE)
      } else {
        listOf(MainDestination.HOME, MainDestination.TOOLS, MainDestination.AI, MainDestination.STORE, MainDestination.PROFILE)
      }
    }
    val drawerDestinations = remember(session?.username, appMode) {
      buildList {
        add(MainDestination.HOME)
        add(MainDestination.PERSONAL)
        if (appMode == AppMode.DEVELOPER) {
          add(MainDestination.DEV_STUDIO)
          add(MainDestination.ONLINE)
          add(MainDestination.CATEGORIES)
        }
        add(MainDestination.TOOLS)
        add(MainDestination.STORE)
        add(MainDestination.AI)
        add(MainDestination.PROFILE)
        add(MainDestination.LICENSES)
        add(MainDestination.SETTINGS)
      }
    }

    fun destLabel(d: MainDestination): String = when (d) {
      MainDestination.HOME -> VuzStrings.navHome(language)
      MainDestination.PERSONAL -> VuzStrings.navDaily(language)
      MainDestination.TOOLS -> VuzStrings.navTools(language)
      MainDestination.AI -> VuzStrings.navAi(language)
      MainDestination.STORE -> VuzStrings.navStore(language)
      MainDestination.PROFILE -> VuzStrings.navProfile(language)
      MainDestination.DEV_STUDIO -> VuzStrings.navDevStudio(language)
      MainDestination.CATEGORIES -> VuzStrings.navCategories(language)
      MainDestination.ONLINE -> VuzStrings.navOnline(language)
      MainDestination.LICENSES -> VuzStrings.navLicenses(language)
      MainDestination.SETTINGS -> VuzStrings.navSettings(language)
    }

    val drawerState = rememberDrawerState(DrawerValue.Closed)

    ModalNavigationDrawer(
      drawerState = drawerState,
      drawerContent = {
        ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.surface) {
          Spacer(Modifier.height(16.dp))
          Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            VuzLogoHeader(subtitle = "${activeSession.username} • ${VuzFormatters.formatSyncTime(settings.lastCloudSyncAt, networkStatus.isOnline, language)}")
          }
          Spacer(Modifier.height(14.dp))
          HorizontalDivider(color = MaterialTheme.colorScheme.outline)
          Spacer(Modifier.height(8.dp))
          drawerDestinations.forEach { d ->
            NavigationDrawerItem(
              selected = currentDest == d,
              onClick = {
                currentDest = d
                scope.launch { drawerState.close() }
              },
              icon = { Icon(d.icon, contentDescription = null) },
              label = { Text(destLabel(d)) },
              modifier = Modifier.padding(horizontal = 12.dp),
            )
          }
        }
      },
    ) {
      BoxWithConstraints(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding)
          .background(MaterialTheme.colorScheme.background)
          .onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown &&
              (event.isCtrlPressed || event.isMetaPressed) &&
              event.key == Key.K
            ) {
              showCommandPalette = true
              true
            } else {
              false
            }
          },
      ) {
        val useRail = maxWidth >= 600.dp
        val density = LocalDensity.current
        val isImeVisible = WindowInsets.ime.getBottom(density) > 0
        Row(modifier = Modifier.fillMaxSize()) {
          if (useRail) {
            NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
              Spacer(Modifier.height(12.dp))
              barDestinations.forEach { d ->
                NavigationRailItem(
                  selected = currentDest == d,
                  onClick = { currentDest = d },
                  icon = { Icon(d.icon, contentDescription = destLabel(d)) },
                  label = { Text(destLabel(d), maxLines = 1) },
                  modifier = Modifier.testTag("nav_${d.route}"),
                )
              }
            }
          }

          Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            // Decluttered Top App Bar with plain sync status
            AppTopBar(
              title = stringResource(R.string.app_name),
              syncText = VuzFormatters.formatSyncTime(settings.lastCloudSyncAt, networkStatus.isOnline, language),
              isOnline = networkStatus.isOnline,
              language = language,
              onOpenMenu = { scope.launch { drawerState.open() } },
              onOpenGuide = { showGuideDialog = true },
              onToggleLanguage = vm::toggleLanguage,
              onOpenCommandPalette = { showCommandPalette = true },
            )

            if (appMode == AppMode.DEVELOPER && !isImeVisible) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 14.dp, vertical = 2.dp)
                  .testTag("developer_mode_active_banner"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Surface(
                  color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                  shape = androidx.compose.foundation.shape.CircleShape,
                  modifier = Modifier.weight(1f, fill = false),
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Filled.DeveloperMode,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.onErrorContainer,
                      modifier = Modifier.size(14.dp),
                    )
                    Text(
                      text = stringResource(R.string.dev_mode_banner),
                      style = MaterialTheme.typography.labelMedium,
                      color = MaterialTheme.colorScheme.onErrorContainer,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
                Spacer(Modifier.width(8.dp))
                TextButton(
                  onClick = vm::disableDeveloperMode,
                  contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                  modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("developer_mode_turn_off_button"),
                ) {
                  Text(
                    text = stringResource(R.string.dev_mode_turn_off),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                  )
                }
              }
            }

            AnimatedContent(
              targetState = currentDest,
              transitionSpec = {
                if (reduceMotion) {
                  fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                  (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 16 }) togetherWith
                    (fadeOut(tween(160)) + slideOutHorizontally(tween(160)) { -it / 24 })
                }
              },
              label = "main_nav_anim",
              modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { dest ->
              when (dest) {
                MainDestination.HOME -> DashboardScreen(
                  session = activeSession,
                  language = language,
                  settings = settings,
                  appMode = appMode,
                  remoteConfig = remoteConfig,
                  license = license,
                  networkStatus = networkStatus,
                  pendingSyncCount = pendingSyncCount,
                  isSyncing = isSyncing,
                  notesCount = notes.size,
                  pendingTodosCount = todos.count { !it.completed },
                  monthExpenseVnd = expenses.filter { it.entryType == ExpenseEntryType.EXPENSE.code }.sumOf { it.amountVnd },
                  toolConfigs = toolConfigs,
                  recentHistory = userHistory,
                  notifications = notifications,
                  onOpenPersonalTab = { tab, util ->
                    personalTab = tab
                    personalUtility = util
                    currentDest = MainDestination.PERSONAL
                  },
                  onOpenOnlineCenter = { currentDest = MainDestination.ONLINE },
                  onOpenVuzBot = {
                    requestedOnlineTab = OnlineSubTab.BOT_WEBHOOK
                    onlineTabNonce += 1
                    currentDest = MainDestination.ONLINE
                  },
                  onSyncNow = { syncVm.triggerSync(silent = false) },
                  onNavigateTools = { currentDest = MainDestination.TOOLS },
                  onNavigateAi = { prompt ->
                    pendingAiPrompt = prompt
                    currentDest = MainDestination.AI
                  },
                  onNavigateLicenses = { currentDest = MainDestination.LICENSES },
                  onOpenTool = { tool ->
                    pendingToolOpen = tool
                    currentDest = MainDestination.TOOLS
                  },
                  onRefreshLicense = vm::refreshLicense,
                  onTransferDevice = vm::transferDevice,
                  onMarkNotifsRead = vm::markNotificationsRead,
                  onOpenDevStudio = { tab ->
                    pendingStudioTab = tab
                    currentDest = MainDestination.DEV_STUDIO
                  },
                  availableUpdate = availableUpdate,
                  onOpenUpdateDialog = vm::showUpdateDialog,
                  activeAiLabel = aiConfigs.firstOrNull { it.isDefault }?.selectedModel ?: "Gemini 3.5 Flash Lite",
                  webWatchesCount = webWatches.size,
                  webWatchAlertsCount = webWatches.count { it.status == com.example.tools.WebWatchManager.STATUS_ALERT },
                  onOpenWebWatch = {
                    pendingToolWebWatch = true
                    currentDest = MainDestination.TOOLS
                  },
                )

                MainDestination.DEV_STUDIO -> DevStudioAndEcosystemScreen(
                  language = language,
                  onShowBanner = vm::postBanner,
                  isProUser = isProUser,
                  localServerUrl = settings.backendUrl,
                  localSessionToken = settings.localServerToken,
                  onNavigateLicenses = { currentDest = MainDestination.LICENSES },
                  initialTab = pendingStudioTab,
                  prefillCode = pendingStudioCode,
                  prefillCodeLang = pendingStudioLang,
                  prefillFileName = pendingStudioFile,
                  onConsumeStudioPrefill = {
                    pendingStudioTab = null
                    pendingStudioCode = null
                    pendingStudioLang = null
                    pendingStudioFile = null
                  },
                  onAskAiWithContext = { prompt ->
                    pendingAiPrompt = prompt
                    currentDest = MainDestination.AI
                  },
                  onAuditBridgeCommand = vm::auditBridgeCommand,
                  onOpenSetupCenter = { showSetupCenterSheet = true },
                  onSaveLocalServerToken = vm::setLocalServerToken,
                )

                MainDestination.PERSONAL -> PersonalScreen(
                  language = language,
                  settings = settings,
                  notes = notes,
                  conflictNotes = conflictNotes,
                  todos = todos,
                  expenses = expenses,
                  initialTab = personalTab,
                  initialUtility = personalUtility,
                  isProUser = isProUser,
                  pomodoroSessions = pomodoroSessions,
                  vaultEntries = vaultEntries,
                  onSaveNote = syncVm::saveNote,
                  decodeNote = syncVm::decodeNote,
                  onToggleNotePin = syncVm::toggleNotePin,
                  onDeleteNote = syncVm::deleteNote,
                  onResolveConflict = syncVm::resolveNoteConflict,
                  onSaveTodo = syncVm::saveTodo,
                  onToggleTodoDone = syncVm::toggleTodoDone,
                  onDeleteTodo = syncVm::deleteTodo,
                  onSaveExpense = syncVm::saveExpense,
                  onDeleteExpense = syncVm::deleteExpense,
                  onSetMonthlyBudget = syncVm::setMonthlyBudget,
                  onSaveClipboardSnippet = syncVm::saveClipboardSnippet,
                  onClearClipboardHistory = syncVm::clearClipboardHistory,
                  onRecordPomodoro = vm::recordPomodoroSession,
                  onSaveVaultEntry = vm::saveVaultEntry,
                  decryptVaultSecret = vm::decryptVaultSecret,
                  onDeleteVaultEntry = vm::deleteVaultEntry,
                  onNavigateLicenses = { currentDest = MainDestination.LICENSES },
                  onShowBanner = vm::postBanner,
                )

                MainDestination.TOOLS -> ToolCenterScreen(
                  language = language,
                  appMode = appMode,
                  toolConfigs = toolConfigs,
                  history = userHistory,
                  plugins = plugins,
                  runState = toolRunState,
                  selectedToolToOpen = pendingToolOpen,
                  initialCategory = pendingToolCategory,
                  isProUser = isProUser,
                  selectedThemePackId = settings.selectedThemePackId,
                  signedCatalog = signedCatalog,
                  catalogSyncing = catalogSyncing,
                  isOnline = networkStatus.isOnline,
                  activeDownloadPluginId = activeDownloadPluginId,
                  activeDownloadProgress = activeDownloadProgress,
                  onConsumeInitialCategory = { pendingToolCategory = null },
                  onClearSelectedTool = { pendingToolOpen = null },
                  onRunTool = vm::runTool,
                  onClearResult = vm::clearToolResult,
                  onToggleFavorite = vm::toggleFavorite,
                  onInstallPlugin = vm::installPlugin,
                  onInstallPluginPack = vm::installPluginPack,
                  onTogglePluginTrust = vm::togglePluginTrust,
                  onRunPlugin = vm::runPlugin,
                  onDeletePlugin = vm::deletePlugin,
                  onSyncCatalog = vm::syncSignedPluginCatalog,
                  onInstallSignedPlugin = vm::installSignedCatalogPlugin,
                  onCancelPluginDownload = vm::cancelActivePluginDownload,
                  onApplyThemePack = vm::setSelectedThemePack,
                  onRollbackPlugin = vm::rollbackPlugin,
                  onApprovePluginCapabilities = vm::approvePluginCapabilitiesAndEnable,
                  workflowRecipes = workflowRecipes,
                  workflowRuns = workflowRuns,
                  pendingWorkflowApprovals = pendingWorkflowApprovals,
                  onSaveWorkflowRecipe = vm::saveWorkflowRecipe,
                  onToggleWorkflowRecipe = vm::toggleWorkflowRecipe,
                  onDeleteWorkflowRecipe = vm::deleteWorkflowRecipe,
                  onRunWorkflowNow = vm::runWorkflowNow,
                  onApproveWorkflowRun = vm::approveWorkflowRun,
                  onRejectWorkflowRun = vm::rejectWorkflowRun,
                  webWatches = webWatches,
                  webWatchCheckingId = webWatchCheckingId,
                  initialTabWebWatch = pendingToolWebWatch,
                  onConsumeInitialWebWatch = { pendingToolWebWatch = false },
                  onSaveWebWatch = vm::saveWebWatch,
                  onCheckWebWatchNow = vm::checkWebWatchNow,
                  onDeleteWebWatch = vm::deleteWebWatch,
                  onNavigateLicenses = { currentDest = MainDestination.LICENSES },
                  onShowBanner = vm::postBanner,
                  settings = settings,
                  initialTabUltraLab = pendingToolUltraLab,
                  initialUltraSection = pendingToolUltraSection,
                  onConsumeInitialUltraLab = { pendingToolUltraLab = false },
                  onOpenStudioTab = { tab ->
                    pendingStudioTab = tab
                    currentDest = MainDestination.DEV_STUDIO
                  },
                )

                MainDestination.STORE -> Box(
                  modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(horizontal = 16.dp),
                ) {
                  PluginStoreScreen(
                    language = language,
                    plugins = plugins,
                    runState = toolRunState,
                    selectedThemePackId = settings.selectedThemePackId,
                    signedCatalog = signedCatalog,
                    catalogSyncing = catalogSyncing,
                    isOnline = networkStatus.isOnline,
                    catalogError = catalogError,
                    activeDownloadPluginId = activeDownloadPluginId,
                    activeDownloadProgress = activeDownloadProgress,
                    onInstallPlugin = vm::installPlugin,
                    onInstallPack = vm::installPluginPack,
                    onToggleTrust = vm::togglePluginTrust,
                    onRunPlugin = vm::runPlugin,
                    onDeletePlugin = vm::deletePlugin,
                    onSyncCatalog = vm::syncSignedPluginCatalog,
                    onInstallSignedPlugin = vm::installSignedCatalogPlugin,
                    onCancelPluginDownload = vm::cancelActivePluginDownload,
                    onApplyThemePack = vm::setSelectedThemePack,
                    onRollbackPlugin = vm::rollbackPlugin,
                    onApproveCapabilities = vm::approvePluginCapabilitiesAndEnable,
                    onShowBanner = vm::postBanner,
                    pendingVuzPkgInspect = pendingVuzPkgInspect,
                    modBackups = modBackups,
                    onPickVuzPkgUri = vm::inspectVuzPkgUri,
                    onConfirmInstallVuzPkg = vm::confirmInstallPendingVuzPkg,
                    onDismissPendingVuzPkg = vm::dismissPendingVuzPkg,
                    onSubmitCommunityPlugin = vm::submitCommunityPlugin,
                    onRatePlugin = vm::rateCatalogPlugin,
                    onReportPlugin = vm::reportCatalogPlugin,
                    onBackupAndApplyMod = vm::backupAndApplyModConfig,
                    onRestoreModOriginal = vm::restoreModOriginal,
                  )
                }

                MainDestination.AI -> AiAssistantScreen(
                  language = language,
                  appMode = appMode,
                  remoteConfig = remoteConfig,
                  aiConfigs = aiConfigs,
                  messages = aiMessages,
                  conversations = aiConversations,
                  activeConversationId = activeConversationId,
                  promptPresets = aiPromptPresets,
                  aiAdvancedMode = settings.aiAdvancedMode,
                  freeFirebaseDailyCount = settings.aiFirebaseDailyCount,
                  isProUser = isProUser,
                  isProTierEnabledForAgent = vm.isProTierEnabledForAgent(),
                  aiConsentAccepted = settings.aiConsentAccepted,
                  onAcceptAiConsent = vm::acceptAiConsent,
                  isSending = aiSending,
                  streamingText = streamingAiText,
                  isOnline = networkStatus.isOnline,
                  prefillPrompt = pendingAiPrompt,
                  onConsumePrefill = { pendingAiPrompt = null },
                  onSendMessage = vm::sendAiMessage,
                  onRetryErrorMessage = vm::retryAiMessage,
                  onApproveAgentTool = vm::approveAgentTool,
                  onExecuteAgentStep = vm::executeAgentStep,
                  onAbortAgentPlan = vm::abortAgentExecution,
                  onExportAgentEvidence = vm::exportAgentEvidenceMarkdown,
                  onClearChat = vm::clearAiChat,
                  onSelectConversation = vm::selectAiConversation,
                  onCreateConversation = { title -> vm.createAiConversation(title) },
                  onRenameConversation = vm::renameAiConversation,
                  onTogglePinConversation = vm::togglePinAiConversation,
                  onDeleteConversation = vm::deleteAiConversation,
                  onSelectPreset = vm::selectAiConversationPreset,
                  onSaveCustomPreset = { nVi, nEn, sys -> vm.saveCustomPromptPreset(0L, nVi, nEn, sys) },
                  onDeleteCustomPreset = vm::deleteCustomPromptPreset,
                  onExportMarkdown = vm::exportAgentEvidenceMarkdown,
                  onSetAiAdvancedMode = vm::setAiAdvancedMode,
                  onSaveProvider = vm::saveAiProvider,
                  onTestProvider = vm::testAiProvider,
                  geminiModelsState = geminiModelsState,
                  onFetchGeminiModels = vm::loadGeminiModels,
                  onSuggestDefaultGeminiModel = vm::selectSuggestedDefaultGeminiModel,
                  onOpenCodeInStudio = { code, codeLang, fileName ->
                    pendingStudioTab = StudioTab.EDITOR
                    pendingStudioCode = code
                    pendingStudioLang = codeLang
                    pendingStudioFile = fileName
                    currentDest = MainDestination.DEV_STUDIO
                  },
                  onOpenDevStudio = {
                    pendingStudioTab = StudioTab.EDITOR
                    currentDest = MainDestination.DEV_STUDIO
                  },
                  isImeVisible = isImeVisible,
                  aiDoctorReport = aiDoctorReport,
                  aiDoctorRunning = aiDoctorRunning,
                  onRunAiDoctor = vm::runAiDoctor,
                  onDismissAiDoctor = vm::dismissAiDoctor,
                  onQuickSwitchProvider = vm::quickSwitchAiProvider,
                )

                MainDestination.PROFILE -> key(firebaseUser?.uid) {
                  ProfileScreen(
                    language = language,
                    firebaseUser = firebaseUser,
                    localSession = session,
                    license = license,
                    networkStatus = networkStatus,
                    settings = settings,
                    pendingSyncCount = pendingSyncCount,
                    isSyncing = isSyncing,
                    lastSyncSummary = lastSyncSummary,
                    googleAuthInProgress = googleAuthInProgress,
                    googleAuthStatus = googleAuthStatus,
                    onSignInGoogle = { syncVm.signInWithGoogle(context) },
                    onSignInGoogleOneTap = { syncVm.signInWithGoogle(context, useOneTapFallback = true) },
                    onSignOutGoogle = { syncVm.signOutGoogle(context) },
                    onSyncNow = { syncVm.triggerSync(silent = false) },
                    onSwitchToLocalAuth = { vm.leaveGuestToAuth() },
                    onNavigateSettings = { currentDest = MainDestination.SETTINGS },
                    onNavigateLicenses = { currentDest = MainDestination.LICENSES },
                    onOpenSetupCenter = { showSetupCenterSheet = true },
                  )
                }

                MainDestination.CATEGORIES -> CategoriesScreen(
                  language = language,
                  onOpenPersonalTab = { tab, util ->
                    personalTab = tab
                    personalUtility = util
                    currentDest = MainDestination.PERSONAL
                  },
                  onOpenOnlineCenter = { currentDest = MainDestination.ONLINE },
                  onOpenToolCategory = { cat ->
                    pendingToolCategory = cat
                    currentDest = MainDestination.TOOLS
                  },
                )

                MainDestination.ONLINE -> OnlineCenterScreen(
                  language = language,
                  networkStatus = networkStatus,
                  settings = settings,
                  speedTestRunning = speedTestRunning,
                  speedTestResult = speedTestResult,
                  toolRunState = toolRunState,
                  botSummary = botSummary,
                  botActionStatus = botActionStatus,
                  botBusy = botBusy,
                  vuzBotMetrics = vuzBotMetrics,
                  botChatMessages = botChatMessages,
                  initialSubTab = requestedOnlineTab,
                  openTabRequestNonce = onlineTabNonce,
                  onLoadBotSummary = vm::loadBotSummary,
                  onSaveBotConfig = vm::saveBotConfig,
                  onClearTelegramToken = vm::clearTelegramToken,
                  onVerifyTelegramBot = vm::verifyTelegramBot,
                  onSendTelegramAlert = vm::sendTelegramAlert,
                  onSendWebhookAlert = vm::sendWebhookAlert,
                  onSaveVuzBotConfig = vm::saveVuzBotConfig,
                  onClearVuzBotSecret = vm::clearVuzBotSecret,
                  onTestVuzBotGateway = vm::testVuzBotGateway,
                  onSendVuzBotNotify = vm::sendVuzBotNotify,
                  onAskVuzBotHook = vm::askVuzBotHook,
                  onClearBotChat = vm::clearBotChatConsole,
                  onAuditBridge = vm::auditBridgeCommand,
                  onRunSpeedTest = syncVm::runSpeedTest,
                  onRunNetworkTool = vm::runTool,
                )

                MainDestination.LICENSES -> com.example.ui.screens.AccessKeyGateScreen(
                  language = language,
                  deviceId = vm.repo.deviceId,
                  isStartupGate = false,
                  onOpenSettings = { currentDest = MainDestination.SETTINGS },
                )

                MainDestination.SETTINGS -> SettingsScreen(
                  session = activeSession,
                  language = language,
                  settings = settings,
                  appMode = appMode,
                  remoteConfig = remoteConfig,
                  networkStatus = networkStatus,
                  cacheInfo = cacheInfo,
                  pendingSyncCount = pendingSyncCount,
                  hasFirebaseUser = firebaseUser != null,
                  hasLocalSession = session != null,
                  backendProbe = backendProbe,
                  onToggleLanguage = vm::toggleLanguage,
                  onSetDynamicColor = vm::setDynamicColorEnabled,
                  onSetReducedMotion = vm::setReducedMotionEnabled,
                  onSetThemeMode = vm::setThemeMode,
                  onSetAiAdvancedMode = vm::setAiAdvancedMode,
                  onSetAiCloudSync = vm::setAiCloudSyncEnabled,
                  onSetDataSaver = syncVm::setDataSaverMode,
                  onSetAutoSync = syncVm::setAutoSyncEnabled,
                  onClearCache = syncVm::clearAppCache,
                  onExportPersonalUri = syncVm::exportPersonalDataToUri,
                  onDeleteAllPersonalData = syncVm::deleteAllPersonalData,
                  onDeleteAccountAndAllData = {
                    syncVm.deleteAccountAndAllData(context, session) {
                      vm.resetAfterAccountDeletion()
                    }
                  },
                  onProbeBackend = vm::probeBackend,
                  onSaveLocalServerToken = vm::setLocalServerToken,
                  onCheckBackendOta = vm::checkBackendOta,
                  onUnlockDeveloperMode = vm::tryUnlockDeveloperMode,
                  onDisableDeveloperMode = vm::disableDeveloperMode,
                  onSyncRemoteConfig = { vm.syncRemoteConfig(silent = false) },
                  onPinHomeWidget = {
                    val (_, msg) = VuzQuickWidgetProvider.requestPinQuickWidget(context)
                    vm.postBanner(msg)
                  },
                  onExportE2EBackup = vm::exportPersonalE2EBackup,
                  onImportE2EBackup = vm::importPersonalE2EBackup,
                  onConfigureAppLockPin = vm::configureAppLockPin,
                  onDisableAppLock = vm::disableAppLock,
                  onSetAppLockTimeout = vm::setAppLockTimeout,
                  onSignOutGoogle = { syncVm.signOutGoogle(context) },
                  onLogout = vm::logout,
                  onOpenSetupCenter = { showSetupCenterSheet = true },
                  onOpenAccessKeys = { currentDest = MainDestination.LICENSES },
                )
              }
            }

            if (!useRail && !isImeVisible) {
              Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
              ) {
                NavigationBar(
                  containerColor = androidx.compose.ui.graphics.Color.Transparent,
                  windowInsets = WindowInsets(0, 0, 0, 0),
                ) {
                  barDestinations.forEach { d ->
                    NavigationBarItem(
                      selected = currentDest == d,
                      onClick = { currentDest = d },
                      colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                      ),
                      icon = { Icon(d.icon, contentDescription = destLabel(d)) },
                      label = {
                        Text(
                          text = destLabel(d),
                          maxLines = 1,
                          softWrap = false,
                          overflow = TextOverflow.Ellipsis,
                          style = MaterialTheme.typography.labelMedium,
                        )
                      },
                      modifier = Modifier.testTag("nav_${d.route}"),
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
        }
      }
    }
  }

  recoveryCodes?.let { codes ->
    SensitiveScreenEffect(enabled = true)
    AlertDialog(
      onDismissRequest = vm::dismissRecoveryCodes,
      containerColor = SurfaceDark,
      title = {
        Text(
          VuzStrings.t(language, "Lưu Mã Khôi Phục Một Lần", "Save One-Time Recovery Codes"),
          color = AmberWarning,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            VuzStrings.t(
              language,
              "Hãy lưu các mã này ở nơi an toàn. Chỉ hiển thị một lần duy nhất (chỉ bản băm SHA-256 được lưu trong hệ thống):",
              "Store these codes safely. Shown once only (only SHA-256 hashes are stored):",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          codes.forEach { c ->
            Text(text = c, style = MaterialTheme.typography.titleMedium, color = NeonCyan)
          }
        }
      },
      confirmButton = {
        Button(onClick = {
          ClipboardSafetyHelper.copySensitive(context, "vuz_recovery_codes", codes.joinToString("\n"), clearAfterMs = 60_000L)
          vm.dismissRecoveryCodes()
        }) {
          Text(VuzStrings.t(language, "Sao chép & Đóng", "Copy & Close"))
        }
      },
    )
  }

  if (showGuideDialog) {
    QuickGuideDialog(
      language = language,
      supportEmail = KIM_VU_SUPPORT_EMAIL,
      onDismiss = { showGuideDialog = false },
      onOpenTools = { currentDest = MainDestination.TOOLS },
      onOpenOnlineSecurity = { currentDest = MainDestination.ONLINE },
      onOpenSetupCenter = { showSetupCenterSheet = true },
    )
  }

  if (updateDialogVisible && availableUpdate?.hasUpdate == true) {
    AppUpdateDialog(
      update = availableUpdate!!,
      otaUiState = otaUiState,
      language = language,
      onStartDownload = vm::startOtaDownloadAndInstall,
      onCancelDownload = vm::cancelOtaDownload,
      onDismissLater = vm::dismissUpdateDialog,
      onOpenMigrationWizard = vm::openSignatureMigrationWizard,
      onOpenApkChecker = { expectedSha -> apkCheckerExpectedSha = expectedSha },
      onDismissFailure = vm::dismissOtaFailure,
    )
  }

  apkCheckerExpectedSha?.let { defaultSha ->
    ApkCheckerDialog(
      language = language,
      defaultExpectedSha = defaultSha,
      onDismiss = { apkCheckerExpectedSha = null },
    )
  }

  if (isWorkspaceEntered && !appLocked && showCommandPalette) {
    val paletteItems = remember(language, appMode, workflowRecipes, notes) {
      CommandPaletteEngine.buildIndex(
        language = language,
        appMode = appMode,
        tools = ToolDefinitions.allTools,
        workflows = workflowRecipes,
        notes = notes,
      )
    }
    CommandPaletteDialog(
      items = paletteItems,
      language = language,
      onDismiss = { showCommandPalette = false },
      onSelect = { item ->
        showCommandPalette = false
        when (val target = item.target) {
          is CommandPaletteTarget.OpenTool -> {
            pendingToolOpen = ToolDefinitions.find(target.toolId)
            currentDest = MainDestination.TOOLS
          }
          is CommandPaletteTarget.RunWorkflow -> {
            workflowRecipes.firstOrNull { it.id == target.recipeId }?.let { recipe ->
              vm.runWorkflowNow(recipe)
              currentDest = MainDestination.TOOLS
            }
          }
          is CommandPaletteTarget.OpenNote -> {
            personalTab = PersonalTab.NOTES
            currentDest = MainDestination.PERSONAL
          }
          is CommandPaletteTarget.QuickAction -> when (target.actionId) {
            CommandPaletteActions.NEW_NOTE -> {
              personalTab = PersonalTab.NOTES
              currentDest = MainDestination.PERSONAL
            }
            CommandPaletteActions.SCAN_SECRETS -> {
              pendingToolOpen = ToolDefinitions.find("sec_secret_scanner")
              currentDest = MainDestination.TOOLS
            }
            CommandPaletteActions.E2E_BACKUP -> {
              currentDest = MainDestination.SETTINGS
            }
            CommandPaletteActions.AGENT_MODE -> {
              vm.setAiAdvancedMode(true)
              currentDest = MainDestination.AI
            }
            CommandPaletteActions.NEW_TODO -> {
              personalTab = PersonalTab.TODOS
              currentDest = MainDestination.PERSONAL
            }
            CommandPaletteActions.POMODORO -> {
              personalTab = PersonalTab.UTILITIES
              personalUtility = DailyUtilityTool.POMODORO
              currentDest = MainDestination.PERSONAL
            }
            CommandPaletteActions.NETWORK_DOCTOR -> {
              if (appMode == AppMode.DEVELOPER) {
                currentDest = MainDestination.ONLINE
              } else {
                pendingToolOpen = ToolDefinitions.find("net_connectivity_state")
                currentDest = MainDestination.TOOLS
              }
            }
            CommandPaletteActions.OPEN_STORE -> {
              currentDest = MainDestination.STORE
            }
            CommandPaletteActions.OPEN_SETUP -> {
              showSetupCenterSheet = true
            }
            CommandPaletteActions.OPEN_SHADOW_HUB -> {
              pendingToolUltraSection = UltraSection.SHADOW_HUB
              pendingToolUltraLab = true
              currentDest = MainDestination.TOOLS
            }
            CommandPaletteActions.OPEN_MOD_HUB -> {
              currentDest = MainDestination.STORE
            }
            CommandPaletteActions.OPEN_VM_PANEL -> {
              pendingStudioTab = StudioTab.DESKTOP_X11
              currentDest = MainDestination.DEV_STUDIO
            }
            CommandPaletteActions.OPEN_GET_KEY -> {
              currentDest = MainDestination.LICENSES
            }
          }
        }
      },
    )
  }

  if (isWorkspaceEntered && !appLocked && sharedPayload != null) {
    ShareActionChooserSheet(
      payload = sharedPayload,
      language = language,
      onDismiss = onConsumeSharedPayload,
      onAnalyzeLog = { payload ->
        pendingAiPrompt = ShareActionDispatcher.buildAnalyzeLogPrompt(payload, language)
        currentDest = MainDestination.AI
        onConsumeSharedPayload()
      },
      onExplainError = { payload ->
        pendingAiPrompt = ShareActionDispatcher.buildExplainErrorPrompt(payload, language)
        currentDest = MainDestination.AI
        onConsumeSharedPayload()
      },
      onCreateNote = { payload ->
        syncVm.saveNote(
          existingId = null,
          title = payload.effectiveTitle(VuzStrings.t(language, "Ghi chú chia sẻ", "Shared Note")),
          content = payload.text,
          category = NoteCategory.GENERAL,
          pinned = false,
          encrypted = false,
        )
        personalTab = PersonalTab.NOTES
        currentDest = MainDestination.PERSONAL
        onConsumeSharedPayload()
      },
    )
  }

  if (isWorkspaceEntered && !appLocked && bridgeRequest != null) {
    val req = bridgeRequest
    AlertDialog(
      onDismissRequest = onConsumeBridgeRequest,
      containerColor = SurfaceDark,
      title = {
        Text(
          VuzStrings.t(language, "Xác nhận liên kết Bridge ngoài", "Confirm External Bridge Link"),
          color = AmberWarning,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            VuzStrings.t(
              language,
              "Một ứng dụng/trang web ngoài đã gửi yêu cầu vuztool://bridge. Hãy kiểm tra trước khi thực hiện:",
              "An external app/page triggered vuztool://bridge. Review before continuing:",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          Text(
            text = "Action: ${req.action}",
            style = MaterialTheme.typography.titleSmall,
            color = NeonCyan,
          )
          if (req.target.isNotBlank()) {
            Text(
              text = "Target: ${req.target}",
              style = MaterialTheme.typography.labelMedium,
              color = TextPrimary,
            )
          }
          if (req.summary.isNotBlank()) {
            Text(
              text = req.summary,
              style = MaterialTheme.typography.bodySmall,
              color = TextPrimary,
            )
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            vm.auditBridgeCommand("bridge_deeplink_confirmed", "${req.action}:${req.target}".take(160), "INFO")
            when (req.action) {
              "open_termux_doctor", "termux_diagnostics" -> {
                if (appMode == AppMode.DEVELOPER) {
                  pendingStudioTab = StudioTab.TERMUX_DOCTOR
                  currentDest = MainDestination.DEV_STUDIO
                } else {
                  vm.postBanner(
                    VuzStrings.t(
                      language,
                      "Bật Chế độ nhà phát triển trong Cài đặt để mở Termux Doctor.",
                      "Enable Developer Mode in Settings to open Termux Doctor.",
                    )
                  )
                }
              }
              "open_network_doctor" -> {
                if (appMode == AppMode.DEVELOPER) {
                  currentDest = MainDestination.ONLINE
                } else {
                  pendingToolOpen = ToolDefinitions.find("net_connectivity_state")
                  currentDest = MainDestination.TOOLS
                }
              }
              "open_ultra_hub" -> {
                pendingToolUltraLab = true
                currentDest = MainDestination.TOOLS
              }
            }
            onConsumeBridgeRequest()
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("bridge_deeplink_confirm_button"),
        ) {
          Text(VuzStrings.t(language, "Xác nhận mở", "Confirm & Open"))
        }
      },
      dismissButton = {
        TextButton(
          onClick = onConsumeBridgeRequest,
          modifier = Modifier.heightIn(min = 48.dp).testTag("bridge_deeplink_cancel_button"),
        ) {
          Text(VuzStrings.t(language, "Từ chối", "Decline"))
        }
      },
    )
  }

  if (isWorkspaceEntered && !appLocked && vuzDeepLinkAction != null) {
    when (vuzDeepLinkAction) {
      is VuzDeepLinkAction.ConfirmImportConfig -> {
        AlertDialog(
          onDismissRequest = onConsumeVuzDeepLink,
          containerColor = SurfaceDark,
          title = {
            Text(
              VuzStrings.t(language, "Xác nhận nhập cấu hình vuz://", "Confirm vuz:// Config Import"),
              color = NeonCyan,
            )
          },
          text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(
                VuzStrings.t(
                  language,
                  "Một liên kết ngoài yêu cầu mở trang nhập cấu hình Shadow Hub / Plugin. Kiểm tra nguồn trước khi mở:",
                  "An external link requested opening the Shadow Hub / Plugin import screen. Verify the source:",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
              )
              if (vuzDeepLinkAction.displayName.isNotBlank()) {
                Text(vuzDeepLinkAction.displayName, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
              }
              Text(vuzDeepLinkAction.sourceUrl, style = MaterialTheme.typography.labelMedium, color = AmberWarning)
            }
          },
          confirmButton = {
            Button(
              onClick = {
                vm.auditBridgeCommand("vuz_deeplink_import", vuzDeepLinkAction.sourceUrl.take(160), "INFO")
                currentDest = MainDestination.STORE
                onConsumeVuzDeepLink()
              },
              modifier = Modifier.heightIn(min = 48.dp).testTag("vuz_deeplink_confirm_button"),
            ) {
              Text(VuzStrings.t(language, "Mở xem trước", "Open Preview"))
            }
          },
          dismissButton = {
            TextButton(onClick = onConsumeVuzDeepLink, modifier = Modifier.heightIn(min = 48.dp)) {
              Text(VuzStrings.t(language, "Hủy", "Cancel"))
            }
          },
        )
      }
      is VuzDeepLinkAction.ConfirmAddBot -> {
        AlertDialog(
          onDismissRequest = onConsumeVuzDeepLink,
          containerColor = SurfaceDark,
          title = {
            Text(
              VuzStrings.t(language, "Xác nhận thêm Bot qua vuz://", "Confirm vuz:// Add Bot"),
              color = NeonCyan,
            )
          },
          text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Text(
                VuzStrings.t(
                  language,
                  "Liên kết ngoài yêu cầu mở cấu hình Bot (${vuzDeepLinkAction.botType}). Không tự động bật quyền shell.",
                  "External link requested configuring a Bot (${vuzDeepLinkAction.botType}). Shell execution stays disabled by default.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
              )
              Text("Bot: ${vuzDeepLinkAction.name}", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
              if (vuzDeepLinkAction.endpointUrl.isNotBlank()) {
                Text(vuzDeepLinkAction.endpointUrl, style = MaterialTheme.typography.labelSmall, color = AmberWarning)
              }
            }
          },
          confirmButton = {
            Button(
              onClick = {
                vm.auditBridgeCommand("vuz_deeplink_add_bot", "${vuzDeepLinkAction.name}:${vuzDeepLinkAction.botType}", "INFO")
                if (appMode == AppMode.DEVELOPER) {
                  currentDest = MainDestination.ONLINE
                } else {
                  pendingToolUltraLab = true
                  currentDest = MainDestination.TOOLS
                }
                onConsumeVuzDeepLink()
              },
              modifier = Modifier.heightIn(min = 48.dp).testTag("vuz_deeplink_addbot_confirm_button"),
            ) {
              Text(VuzStrings.t(language, "Mở cấu hình Bot", "Open Bot Config"))
            }
          },
          dismissButton = {
            TextButton(onClick = onConsumeVuzDeepLink, modifier = Modifier.heightIn(min = 48.dp)) {
              Text(VuzStrings.t(language, "Từ chối", "Decline"))
            }
          },
        )
      }
      else -> Unit
    }
  }

  if (appLocked) {
    var pinInput by rememberSaveable { mutableStateOf("") }
    var pinError by rememberSaveable { mutableStateOf(false) }
    Dialog(
      onDismissRequest = {},
      properties = DialogProperties(
        dismissOnBackPress = false,
        dismissOnClickOutside = false,
        usePlatformDefaultWidth = false,
      ),
    ) {
      SensitiveScreenEffect(enabled = true)
      Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
      ) {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          Icon(
            imageVector = Icons.Filled.Lock,
            contentDescription = VuzStrings.t(language, "Ứng dụng đang khóa", "App Locked"),
            tint = NeonCyan,
            modifier = Modifier.size(56.dp),
          )
          Spacer(Modifier.height(14.dp))
          Text(
            text = VuzStrings.t(language, "Vz Tool đang khóa", "Vz Tool Locked"),
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
          )
          Spacer(Modifier.height(6.dp))
          Text(
            text = VuzStrings.t(
              language,
              "Nhập mã PIN để tiếp tục truy cập dữ liệu cá nhân và các cầu nối hệ thống.",
              "Enter your App Lock PIN to unlock personal data and bridge controls.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          Spacer(Modifier.height(16.dp))
          OutlinedTextField(
            value = pinInput,
            onValueChange = { raw ->
              pinInput = raw.filter { it.isDigit() }.take(12)
              pinError = false
            },
            label = { Text(VuzStrings.t(language, "Mã PIN (4–12 chữ số)", "App PIN (4–12 digits)")) },
            singleLine = true,
            isError = pinError,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().widthIn(max = 360.dp).testTag("app_lock_pin_input"),
          )
          if (pinError) {
            Spacer(Modifier.height(6.dp))
            Text(
              text = VuzStrings.t(language, "Mã PIN không đúng.", "Incorrect PIN."),
              style = MaterialTheme.typography.labelMedium,
              color = RoseDanger,
            )
          }
          Spacer(Modifier.height(14.dp))
          Button(
            onClick = {
              vm.unlockAppWithPin(pinInput) { ok ->
                if (!ok) {
                  pinError = true
                  pinInput = ""
                }
              }
            },
            enabled = pinInput.length >= 4,
            modifier = Modifier.fillMaxWidth().widthIn(max = 360.dp).heightIn(min = 48.dp).testTag("app_lock_unlock_button"),
          ) {
            Text(VuzStrings.t(language, "Mở khóa", "Unlock"))
          }
        }
      }
    }
  }

  if (signatureMigrationVisible) {
    val mismatch = otaUiState as? OtaUiState.SignatureMismatch
    SignatureMigrationDialog(
      language = language,
      releaseUrl = availableUpdate?.releasePageUrl ?: "https://github.com/vu451/VuzTool-v2.1/releases/latest",
      runningSignerSha = mismatch?.runningSignerSha256.orEmpty(),
      otaSignerSha = mismatch?.otaSignerSha256.orEmpty(),
      onExportEncryptedBackup = vm::exportBackup,
      onDismiss = vm::dismissSignatureMigrationWizard,
    )
  }

  if (showSetupCenterSheet) {
    SetupCenterSheet(
      language = language,
      appMode = appMode,
      settings = settings,
      networkStatus = networkStatus,
      backendProbe = backendProbe,
      hasGoogleSignIn = firebaseUser != null,
      onDismiss = { showSetupCenterSheet = false },
      onNavigateSettings = { currentDest = MainDestination.SETTINGS },
      onOpenDevTab = { studioTab ->
        pendingStudioTab = studioTab
        currentDest = MainDestination.DEV_STUDIO
      },
      onShowBanner = vm::postBanner,
      onAuditAction = vm::auditBridgeCommand,
    )
  }
}
