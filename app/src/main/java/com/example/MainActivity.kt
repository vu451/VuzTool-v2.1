package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.model.*
import com.example.security.configureAppCheck
import com.example.tools.PrivilegeAndTermuxBridge
import com.example.tools.ReminderNotifier
import com.example.ui.PersonalSyncViewModel
import com.example.ui.VuzViewModel
import com.example.ui.components.GearVAnimatedEmblem
import com.example.ui.components.LanguageToggleButton
import com.example.ui.components.NeonBadge
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.VuzLogoHeader
import com.example.ui.screens.*
import com.example.ui.theme.*
import com.example.widget.VuzQuickWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private enum class MainDestination(val route: String, val icon: ImageVector, val showInBar: Boolean) {
  HOME("dashboard", Icons.Filled.Dashboard, true),
  PERSONAL("personal", Icons.Filled.Widgets, true),
  TOOLS("tools", Icons.Filled.Build, true),
  AI("ai_hub", Icons.Filled.AutoAwesome, true),
  PROFILE("profile", Icons.Filled.AccountCircle, true),
  DEV_STUDIO("dev_studio", Icons.Filled.Terminal, false),
  CATEGORIES("categories", Icons.Filled.Category, false),
  ONLINE("online_center", Icons.Filled.Public, false),
  SETTINGS("settings", Icons.Filled.Settings, false),
  LICENSES("licenses", Icons.Filled.VerifiedUser, false),
  ADMIN("admin", Icons.Filled.AdminPanelSettings, false),
}

class MainActivity : ComponentActivity() {
  private val widgetDestState = MutableStateFlow<String?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    VuzStrings.init(this)
    configureAppCheck(this, intent)
    ReminderNotifier.ensureChannel(this)
    val bridgePayload = PrivilegeAndTermuxBridge.parseBridgeDeepLink(intent?.data)
    widgetDestState.value = intent?.getStringExtra(VuzQuickWidgetProvider.EXTRA_VUZ_DEST)
    enableEdgeToEdge()
    setContent {
      val rootVm: VuzViewModel = viewModel()
      val rootSettings by rootVm.settings.collectAsStateWithLifecycle()
      VuzToolTheme(dynamicColor = rootSettings.dynamicColorEnabled) {
        val pendingWidgetDest by widgetDestState.collectAsStateWithLifecycle()
        VuzToolApp(
          vm = rootVm,
          initialBridgePayload = bridgePayload,
          widgetDestination = pendingWidgetDest,
          onConsumeWidgetDestination = { widgetDestState.value = null },
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    intent.getStringExtra(VuzQuickWidgetProvider.EXTRA_VUZ_DEST)?.let {
      widgetDestState.value = it
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VuzToolApp(
  vm: VuzViewModel = viewModel(),
  syncVm: PersonalSyncViewModel = viewModel(),
  initialBridgePayload: String? = null,
  widgetDestination: String? = null,
  onConsumeWidgetDestination: () -> Unit = {},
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
  val toolRunState by vm.toolRunState.collectAsStateWithLifecycle()
  val backendProbe by vm.backendProbe.collectAsStateWithLifecycle()
  val availableUpdate by vm.availableUpdate.collectAsStateWithLifecycle()
  val updateDialogVisible by vm.updateDialogVisible.collectAsStateWithLifecycle()
  val botSummary by vm.botSummary.collectAsStateWithLifecycle()
  val botActionStatus by vm.botActionStatus.collectAsStateWithLifecycle()
  val botBusy by vm.botBusy.collectAsStateWithLifecycle()

  val allUsers by vm.allUsers.collectAsStateWithLifecycle()
  val activeSessions by vm.activeSessions.collectAsStateWithLifecycle()
  val allPayments by vm.allPayments.collectAsStateWithLifecycle()
  val allCodes by vm.allCodes.collectAsStateWithLifecycle()
  val auditLogs by vm.auditLogs.collectAsStateWithLifecycle()
  val allToolHistory by vm.allToolHistory.collectAsStateWithLifecycle()

  LaunchedEffect(session?.username) {
    syncVm.bindLocalUsername(session?.username)
  }
  LaunchedEffect(initialBridgePayload) {
    if (!initialBridgePayload.isNullOrBlank()) {
      vm.postBanner("Termux Bridge: $initialBridgePayload")
    }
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
  var currentDest by remember { mutableStateOf(MainDestination.HOME) }
  var pendingToolOpen by remember { mutableStateOf<ToolDefinition?>(null) }
  var pendingToolCategory by remember { mutableStateOf<ToolCategory?>(null) }
  var pendingAiPrompt by remember { mutableStateOf<String?>(null) }
  var pendingStudioTab by remember { mutableStateOf<StudioTab?>(null) }
  var pendingStudioCode by remember { mutableStateOf<String?>(null) }
  var pendingStudioLang by remember { mutableStateOf<String?>(null) }
  var pendingStudioFile by remember { mutableStateOf<String?>(null) }
  var personalTab by remember { mutableStateOf(PersonalTab.NOTES) }
  var personalUtility by remember { mutableStateOf(DailyUtilityTool.EVERYDAY) }
  var showGuideDialog by remember { mutableStateOf(false) }

  val isWorkspaceEntered = !isBooting && settings.onboardingCompleted &&
    (session != null || firebaseUser != null || settings.guestOfflineActive)

  LaunchedEffect(isWorkspaceEntered, networkStatus.isOnline) {
    if (isWorkspaceEntered && networkStatus.isOnline) {
      vm.checkForAppUpdate(silent = true)
    }
  }

  LaunchedEffect(isWorkspaceEntered, widgetDestination) {
    val destKey = widgetDestination
    if (isWorkspaceEntered && !destKey.isNullOrBlank()) {
      when (destKey) {
        VuzQuickWidgetProvider.DEST_AI -> currentDest = MainDestination.AI
        VuzQuickWidgetProvider.DEST_DAILY_QR -> {
          personalTab = PersonalTab.UTILITIES
          personalUtility = DailyUtilityTool.QR
          currentDest = MainDestination.PERSONAL
        }
        VuzQuickWidgetProvider.DEST_CODE_STUDIO -> {
          pendingStudioTab = StudioTab.EDITOR
          currentDest = MainDestination.DEV_STUDIO
        }
        VuzQuickWidgetProvider.DEST_ONLINE_LAN -> currentDest = MainDestination.ONLINE
        else -> currentDest = MainDestination.HOME
      }
      onConsumeWidgetDestination()
    }
  }

  if (isWorkspaceEntered && currentDest != MainDestination.HOME) {
    BackHandler { currentDest = MainDestination.HOME }
  }

  Scaffold(
    containerColor = ObsidianBg,
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    contentWindowInsets = WindowInsets.safeDrawing,
  ) { innerPadding ->
    val rootStage = when {
      isBooting -> "boot"
      !settings.onboardingCompleted -> "onboarding"
      !isWorkspaceEntered -> "auth"
      else -> "workspace"
    }

    AnimatedContent(
      targetState = rootStage,
      transitionSpec = {
        fadeIn(tween(240)) togetherWith fadeOut(tween(180))
      },
      label = "root_stage_anim",
      modifier = Modifier.fillMaxSize(),
    ) { stage ->
      when (stage) {
        "boot" -> Box(
          modifier = Modifier.fillMaxSize().padding(innerPadding).background(ObsidianBg),
          contentAlignment = Alignment.Center,
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            GearVAnimatedEmblem()
            VuzLogoHeader()
            CircularProgressIndicator(color = NeonCyan)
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

    val barDestinations = remember { MainDestination.entries.filter { it.showInBar } }
    val drawerDestinations = remember(session?.role) {
      buildList {
        add(MainDestination.HOME)
        add(MainDestination.PERSONAL)
        add(MainDestination.DEV_STUDIO)
        add(MainDestination.ONLINE)
        add(MainDestination.CATEGORIES)
        add(MainDestination.TOOLS)
        add(MainDestination.AI)
        add(MainDestination.PROFILE)
        if (session != null) {
          add(MainDestination.LICENSES)
          if (session!!.role != UserRole.USER) {
            add(MainDestination.ADMIN)
          }
        }
        add(MainDestination.SETTINGS)
      }
    }

    fun destLabel(d: MainDestination): String = when (d) {
      MainDestination.HOME -> VuzStrings.navHome(language)
      MainDestination.PERSONAL -> VuzStrings.navDaily(language)
      MainDestination.TOOLS -> VuzStrings.navTools(language)
      MainDestination.AI -> VuzStrings.navAi(language)
      MainDestination.PROFILE -> VuzStrings.navProfile(language)
      MainDestination.DEV_STUDIO -> VuzStrings.navDevStudio(language)
      MainDestination.CATEGORIES -> VuzStrings.navCategories(language)
      MainDestination.ONLINE -> VuzStrings.navOnline(language)
      MainDestination.LICENSES -> VuzStrings.navLicenses(language)
      MainDestination.ADMIN -> VuzStrings.navAdmin(language)
      MainDestination.SETTINGS -> VuzStrings.navSettings(language)
    }

    val drawerState = rememberDrawerState(DrawerValue.Closed)

    ModalNavigationDrawer(
      drawerState = drawerState,
      drawerContent = {
        ModalDrawerSheet(drawerContainerColor = SurfaceDark) {
          Spacer(Modifier.height(16.dp))
          Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            VuzLogoHeader(subtitle = "${activeSession.username} • ${if (networkStatus.isOnline) "ONLINE" else "OFFLINE"}")
          }
          Spacer(Modifier.height(14.dp))
          HorizontalDivider(color = SurfaceBorder)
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
          .background(ObsidianBg),
      ) {
        val useRail = maxWidth >= 600.dp
        Row(modifier = Modifier.fillMaxSize()) {
          if (useRail) {
            NavigationRail(containerColor = SurfaceDark) {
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
            // Top Header Bar
            Surface(color = SurfaceDark, tonalElevation = 2.dp) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Row(
                  modifier = Modifier.weight(1f),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  IconButton(
                    onClick = { scope.launch { drawerState.open() } },
                    modifier = Modifier.size(48.dp).testTag("open_drawer_button"),
                  ) {
                    Icon(Icons.Filled.Menu, contentDescription = "Menu", tint = NeonCyan)
                  }
                  VuzLogoHeader(
                    subtitle = "${activeSession.username} • ${if (firebaseUser != null) "Cloud" else "Local"}",
                  )
                }
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  PulsingStatusDot(online = networkStatus.isOnline)
                  NeonBadge(
                    text = if (networkStatus.isOnline) "ON" else "OFF",
                    color = if (networkStatus.isOnline) EmeraldSuccess else AmberWarning,
                  )
                  IconButton(
                    onClick = { showGuideDialog = true },
                    modifier = Modifier.size(48.dp).testTag("hdsd_guide_button"),
                  ) {
                    Icon(
                      imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                      contentDescription = VuzStrings.t(language, "Hướng dẫn", "Guide"),
                      tint = NeonCyan,
                    )
                  }
                  LanguageToggleButton(language = language, onToggle = vm::toggleLanguage)
                }
              }
            }

            AnimatedContent(
              targetState = currentDest,
              transitionSpec = {
                (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 16 }) togetherWith
                  (fadeOut(tween(160)) + slideOutHorizontally(tween(160)) { -it / 24 })
              },
              label = "main_nav_anim",
              modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { dest ->
              when (dest) {
                MainDestination.HOME -> DashboardScreen(
                  session = activeSession,
                  language = language,
                  settings = settings,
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
                )

                MainDestination.DEV_STUDIO -> DevStudioAndEcosystemScreen(
                  language = language,
                  onShowBanner = vm::postBanner,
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
                  onShowBanner = vm::postBanner,
                )

                MainDestination.TOOLS -> ToolCenterScreen(
                  language = language,
                  toolConfigs = toolConfigs,
                  history = userHistory,
                  plugins = plugins,
                  runState = toolRunState,
                  selectedToolToOpen = pendingToolOpen,
                  initialCategory = pendingToolCategory,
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
                )

                MainDestination.AI -> AiAssistantScreen(
                  language = language,
                  aiConfigs = aiConfigs,
                  messages = aiMessages,
                  conversations = aiConversations,
                  activeConversationId = activeConversationId,
                  promptPresets = aiPromptPresets,
                  aiAdvancedMode = settings.aiAdvancedMode,
                  freeFirebaseDailyCount = settings.aiFirebaseDailyCount,
                  isProUser = (license?.planCode != PlanType.FREE.code && license?.isActive == true) || activeSession.role != UserRole.USER,
                  isSending = aiSending,
                  streamingText = streamingAiText,
                  isOnline = networkStatus.isOnline,
                  prefillPrompt = pendingAiPrompt,
                  onConsumePrefill = { pendingAiPrompt = null },
                  onSendMessage = vm::sendAiMessage,
                  onRetryErrorMessage = vm::retryAiMessage,
                  onApproveAgentTool = vm::approveAgentTool,
                  onClearChat = vm::clearAiChat,
                  onSelectConversation = vm::selectAiConversation,
                  onCreateConversation = { title -> vm.createAiConversation(title) },
                  onRenameConversation = vm::renameAiConversation,
                  onTogglePinConversation = vm::togglePinAiConversation,
                  onDeleteConversation = vm::deleteAiConversation,
                  onSelectPreset = vm::selectAiConversationPreset,
                  onSaveCustomPreset = { nVi, nEn, sys -> vm.saveCustomPromptPreset(0L, nVi, nEn, sys) },
                  onDeleteCustomPreset = vm::deleteCustomPromptPreset,
                  onExportMarkdown = vm::exportActiveAiMarkdown,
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
                  onLoadBotSummary = vm::loadBotSummary,
                  onSaveBotConfig = vm::saveBotConfig,
                  onClearTelegramToken = vm::clearTelegramToken,
                  onVerifyTelegramBot = vm::verifyTelegramBot,
                  onSendTelegramAlert = vm::sendTelegramAlert,
                  onSendWebhookAlert = vm::sendWebhookAlert,
                  onRunSpeedTest = syncVm::runSpeedTest,
                  onRunNetworkTool = vm::runTool,
                )

                MainDestination.LICENSES -> LicensePaymentScreen(
                  session = activeSession,
                  language = language,
                  settings = settings,
                  license = license,
                  plans = plans,
                  campaigns = campaigns,
                  payments = userPayments,
                  licenseHistory = userLicenseHistory,
                  onRedeemCode = vm::redeemCode,
                  onRequestBankTransfer = vm::requestBankTransfer,
                  onClaimCampaign = vm::claimCampaign,
                  onRefreshLicense = vm::refreshLicense,
                  onTransferDevice = vm::transferDevice,
                )

                MainDestination.ADMIN -> AdminCenterScreen(
                  session = activeSession,
                  language = language,
                  settings = settings,
                  users = allUsers,
                  sessions = activeSessions,
                  payments = allPayments,
                  codes = allCodes,
                  plans = plans,
                  toolConfigs = toolConfigs,
                  auditLogs = auditLogs,
                  allHistory = allToolHistory,
                  backendProbe = backendProbe,
                  onCreateAdmin = vm::createAdmin,
                  onToggleUserLock = vm::toggleUserLock,
                  onResetDevice = vm::resetDeviceBinding,
                  onGrantPlan = vm::grantUserPlan,
                  onResolvePayment = vm::resolvePayment,
                  onGenerateCode = vm::generateCode,
                  onUpdatePlan = vm::updatePlan,
                  onToggleToolEnabled = vm::toggleToolEnabled,
                  onPublishUpdate = vm::publishUpdate,
                  onBroadcastNotif = vm::broadcastNotification,
                  onRevokeSession = vm::revokeSession,
                  onProbeBackend = vm::probeBackend,
                  onExportBackup = vm::exportBackup,
                  onRestoreBackup = vm::restoreBackup,
                )

                MainDestination.SETTINGS -> SettingsScreen(
                  session = activeSession,
                  language = language,
                  settings = settings,
                  networkStatus = networkStatus,
                  cacheInfo = cacheInfo,
                  pendingSyncCount = pendingSyncCount,
                  hasFirebaseUser = firebaseUser != null,
                  hasLocalSession = session != null,
                  backendProbe = backendProbe,
                  onToggleLanguage = vm::toggleLanguage,
                  onSetDynamicColor = vm::setDynamicColorEnabled,
                  onSetAiAdvancedMode = vm::setAiAdvancedMode,
                  onSetAiCloudSync = vm::setAiCloudSyncEnabled,
                  onSetDataSaver = syncVm::setDataSaverMode,
                  onSetAutoSync = syncVm::setAutoSyncEnabled,
                  onClearCache = syncVm::clearAppCache,
                  onExportPersonalUri = syncVm::exportPersonalDataToUri,
                  onDeleteAllPersonalData = syncVm::deleteAllPersonalData,
                  onProbeBackend = vm::probeBackend,
                  onCheckBackendOta = vm::checkBackendOta,
                  onPinHomeWidget = {
                    val (_, msg) = VuzQuickWidgetProvider.requestPinQuickWidget(context)
                    vm.postBanner(msg)
                  },
                  onSignOutGoogle = { syncVm.signOutGoogle(context) },
                  onLogout = vm::logout,
                )
              }
            }

            if (!useRail) {
              Surface(
                color = SurfaceDark,
                tonalElevation = 4.dp,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, SurfaceBorder.copy(alpha = 0.7f)),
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
                        selectedIconColor = NeonCyan,
                        selectedTextColor = NeonCyan,
                        indicatorColor = ElectricPurple.copy(alpha = 0.24f),
                        unselectedIconColor = TextSecondary,
                        unselectedTextColor = TextMuted,
                      ),
                      icon = { Icon(d.icon, contentDescription = destLabel(d)) },
                      label = { Text(destLabel(d), maxLines = 1, style = MaterialTheme.typography.labelSmall) },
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
          val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
          cm.setPrimaryClip(ClipData.newPlainText("vuz_recovery_codes", codes.joinToString("\n")))
          vm.dismissRecoveryCodes()
        }) {
          Text(VuzStrings.t(language, "Sao chép & Đóng", "Copy & Close"))
        }
      },
    )
  }

  if (showGuideDialog) {
    AlertDialog(
      onDismissRequest = { showGuideDialog = false },
      containerColor = SurfaceDark,
      title = {
        Text(
          VuzStrings.t(language, "Hướng Dẫn Sử Dụng Kim Vũ", "Kim Vũ User Guide"),
          color = NeonCyan,
        )
      },
      text = {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 460.dp)
            .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            VuzStrings.t(
              language,
              "• Hằng ngày: Ghi chú (có khóa AES-GCM), Việc làm & Lịch nhắc, Thu/chi, Máy tính, Đổi đơn vị, Bấm giờ, QR.\n• Đồng bộ Cloud: Dữ liệu lưu máy trước; đăng nhập Google hoặc Email tại Tài khoản để đồng bộ Firestore.\n• Trợ lý AI: Dùng Firebase AI khi có mạng (Free 20 lượt/ngày), Local/Ollama hoặc nhập khóa BYOK (bảo vệ 5 cấp Risk Guard).\n• Menu trái: Mở Dev Studio & Kiểm tra Phần cứng, Trung tâm Online, Danh mục 74 công cụ và Cài đặt sao lưu.",
              "• Daily: Notes (AES-GCM lock), To-dos & Calendar, Budget, Calc, Units, Timer, QR.\n• Cloud Sync: Offline-first storage; link Google or Email in Profile for Firestore sync.\n• AI Hub: Firebase AI online (Free 20/day), Local/Ollama, or unlimited BYOK keys (5-level Risk Guard).\n• Drawer Menu: Access Dev Studio & Hardware Diag, Online Center, 74 Pro Tools, and Backup Settings.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
          )
        }
      },
      confirmButton = {
        Button(onClick = { showGuideDialog = false }) {
          Text(VuzStrings.t(language, "Đã hiểu", "Got it"))
        }
      },
    )
  }

  if (updateDialogVisible && availableUpdate?.hasUpdate == true) {
    val upd = availableUpdate!!
    AlertDialog(
      onDismissRequest = vm::dismissUpdateDialog,
      containerColor = SurfaceDark,
      title = {
        Text(
          VuzStrings.t(language, "Có bản cập nhật mới v${upd.latestVersion}", "Update Available: v${upd.latestVersion}"),
          color = NeonCyan,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            VuzStrings.t(
              language,
              "Hiện tại: v${upd.currentVersion} → Mới nhất: v${upd.latestVersion} (${upd.source})",
              "Current: v${upd.currentVersion} → Latest: v${upd.latestVersion} (${upd.source})",
            ),
            style = MaterialTheme.typography.labelMedium,
            color = EmeraldSuccess,
          )
          if (upd.releaseNotes.isNotBlank()) {
            Text(
              text = upd.releaseNotes,
              style = MaterialTheme.typography.bodySmall,
              color = TextPrimary,
              modifier = Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()),
            )
          }
          if (upd.sha256.isNotBlank()) {
            Text(
              text = "SHA-256: ${upd.sha256.take(24)}...",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
            )
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            if (upd.sha256.isNotBlank()) {
              val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
              cm.setPrimaryClip(ClipData.newPlainText("vuz_apk_sha256", upd.sha256))
            }
            val openUrl = upd.downloadUrl.ifBlank { upd.releasePageUrl }
            runCatching {
              context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(openUrl)))
            }
            vm.dismissUpdateDialog()
          },
          modifier = Modifier.testTag("in_app_update_now_button"),
        ) {
          Text(VuzStrings.t(language, "Cập nhật ngay", "Update Now"))
        }
      },
      dismissButton = {
        TextButton(onClick = vm::dismissUpdateDialog) {
          Text(VuzStrings.t(language, "Để sau", "Later"))
        }
      },
    )
  }
}
