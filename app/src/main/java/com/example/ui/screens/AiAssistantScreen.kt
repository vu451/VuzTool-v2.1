package com.example.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.AiComboRouter
import com.example.core.ai.AiModelAlias
import com.example.core.ai.AiRouterStrategy
import com.example.core.ai.CircuitBreakerState
import com.example.core.ai.GeminiModelInfo
import com.example.core.common.UiState
import com.example.core.config.RemoteConfigState
import com.example.data.local.AiConversationEntity
import com.example.data.local.AiKeyConfigEntity
import com.example.data.local.AiMessageEntity
import com.example.data.local.AiPromptPresetEntity
import com.example.data.local.AppMode
import com.example.data.local.AppPreferences
import com.example.data.model.AiMode
import com.example.data.model.AiProvider
import com.example.data.model.AppLanguage
import com.example.data.remote.AiDoctorReport
import com.example.tools.AgentModeEngine
import com.example.tools.AgentSessionLimits
import com.example.tools.AiCodeBridge
import com.example.tools.AiRiskAssessment
import com.example.tools.AiRiskGuard
import com.example.tools.ToolDefinitions
import com.example.ui.components.AgentPlanTimelineCard
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.components.RiskBadge
import com.example.ui.theme.*
import java.util.Locale

@Composable
fun AiAssistantScreen(
  language: AppLanguage,
  appMode: AppMode = AppMode.NORMAL,
  remoteConfig: RemoteConfigState = RemoteConfigState.SAFE_DEFAULT,
  aiConfigs: List<AiKeyConfigEntity>,
  messages: List<AiMessageEntity>,
  conversations: List<AiConversationEntity> = emptyList(),
  activeConversationId: Long = 1L,
  promptPresets: List<AiPromptPresetEntity> = emptyList(),
  aiAdvancedMode: Boolean = false,
  freeFirebaseDailyCount: Int = 0,
  isProUser: Boolean = false,
  isProTierEnabledForAgent: Boolean = isProUser,
  aiConsentAccepted: Boolean = false,
  onAcceptAiConsent: () -> Unit = {},
  isSending: Boolean,
  streamingText: String?,
  isOnline: Boolean,
  prefillPrompt: String?,
  onConsumePrefill: () -> Unit,
  onSendMessage: (AiMode, String) -> Unit,
  onRetryErrorMessage: (AiMessageEntity) -> Unit = {},
  onApproveAgentTool: (AiMessageEntity) -> Unit,
  onExecuteAgentStep: (AiMessageEntity, String, Boolean, Boolean) -> Unit = { _, _, _, _ -> },
  onAbortAgentPlan: (AiMessageEntity) -> Unit = {},
  onExportAgentEvidence: ((String) -> Unit) -> Unit = {},
  onClearChat: () -> Unit,
  onSelectConversation: (Long) -> Unit = {},
  onCreateConversation: (String) -> Unit = {},
  onRenameConversation: (Long, String) -> Unit = { _, _ -> },
  onTogglePinConversation: (AiConversationEntity) -> Unit = {},
  onDeleteConversation: (Long) -> Unit = {},
  onSelectPreset: (Long, Long) -> Unit = { _, _ -> },
  onSaveCustomPreset: (String, String, String) -> Unit = { _, _, _ -> },
  onDeleteCustomPreset: (Long) -> Unit = {},
  onExportMarkdown: ((String) -> Unit) -> Unit = {},
  onSetAiAdvancedMode: (Boolean) -> Unit = {},
  onSaveProvider: (AiProvider, String?, String, String, Boolean, Boolean) -> Unit,
  onTestProvider: (String) -> Unit,
  geminiModelsState: UiState<List<GeminiModelInfo>> = UiState.Empty,
  onFetchGeminiModels: (rawKey: String?, baseUrl: String?, forceRefresh: Boolean) -> Unit = { _, _, _ -> },
  onSuggestDefaultGeminiModel: (List<GeminiModelInfo>) -> String? = { it.firstOrNull()?.id },
  onOpenCodeInStudio: (code: String, codeLang: String, fileName: String) -> Unit = { _, _, _ -> },
  onOpenDevStudio: () -> Unit = {},
  isImeVisible: Boolean = false,
  aiDoctorReport: AiDoctorReport? = null,
  aiDoctorRunning: Boolean = false,
  onRunAiDoctor: () -> Unit = {},
  onDismissAiDoctor: () -> Unit = {},
  onQuickSwitchProvider: (AiProvider, String?, String?) -> Unit = { _, _, _ -> },
) {
  val context = LocalContext.current
  var mode by rememberSaveable { mutableStateOf(AiMode.CHAT) }
  var input by rememberSaveable { mutableStateOf("") }
  var showByokSheet by rememberSaveable { mutableStateOf(false) }
  var showAiDoctorDialog by rememberSaveable { mutableStateOf(false) }
  var showConversationsDialog by rememberSaveable { mutableStateOf(false) }
  var showPresetDialog by rememberSaveable { mutableStateOf(false) }
  var initialSheetProvider by rememberSaveable { mutableStateOf(AiProvider.FIREBASE_AI) }
  var comboStrategyName by rememberSaveable { mutableStateOf(AiRouterStrategy.FAILOVER.name) }
  var selectedAliasName by rememberSaveable { mutableStateOf(AiModelAlias.FAST.name) }
  var pendingRiskConfirm by remember { mutableStateOf<Pair<String, AiRiskAssessment>?>(null) }
  var pendingConsentPrompt by remember { mutableStateOf<String?>(null) }
  var twoStepChecked by remember { mutableStateOf(false) }
  var speakingMessageId by remember { mutableStateOf<Long?>(null) }
  var ttsReady by remember { mutableStateOf(false) }

  val ttsEngine = remember(context) {
    var instance: TextToSpeech? = null
    instance = TextToSpeech(context) { status ->
      ttsReady = (status == TextToSpeech.SUCCESS)
    }
    instance
  }
  DisposableEffect(ttsEngine) {
    onDispose {
      runCatching {
        ttsEngine.stop()
        ttsEngine.shutdown()
      }
    }
  }

  val voiceLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.StartActivityForResult()
  ) { result ->
    if (result.resultCode == Activity.RESULT_OK) {
      val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
      if (!spoken.isNullOrBlank()) {
        input = if (input.isBlank()) spoken else "$input $spoken"
      }
    }
  }

  LaunchedEffect(appMode, aiAdvancedMode) {
    if ((appMode == AppMode.NORMAL || !aiAdvancedMode) && mode != AiMode.CHAT) {
      mode = AiMode.CHAT
    }
  }

  LaunchedEffect(prefillPrompt) {
    if (!prefillPrompt.isNullOrBlank()) {
      input = prefillPrompt
      onConsumePrefill()
    }
  }

  val liveRisk = remember(input) { AiRiskGuard.assess(input.ifBlank { "safe" }) }
  val activeDefault = aiConfigs.firstOrNull { it.isDefault }
    ?: aiConfigs.firstOrNull { it.providerId == AiProvider.FIREBASE_AI.id }
  val primaryProvider = AiProvider.fromId(activeDefault?.providerId ?: AiProvider.FIREBASE_AI.id)
  val activeConversation = conversations.firstOrNull { it.id == activeConversationId }
  val activePresetId = activeConversation?.presetId ?: 1L
  val effectiveQuota = remoteConfig.freeAiDailyQuota.coerceAtLeast(0)
  val remainingQuota = (effectiveQuota - freeFirebaseDailyCount).coerceAtLeast(0)

  val quickTemplates = if (appMode == AppMode.NORMAL) {
    listOf(
      VuzStrings.t(language, "Tóm tắt văn bản:", "Summarize text:") to VuzStrings.t(language, "Tóm tắt", "Summarize"),
      VuzStrings.t(language, "Lập kế hoạch ngày:", "Plan my day:") to VuzStrings.t(language, "Kế hoạch ngày", "Daily Plan"),
      VuzStrings.t(language, "Viết email lịch sự:", "Write a polite email:") to VuzStrings.t(language, "Viết email", "Write Email"),
      VuzStrings.t(language, "Gợi ý chi tiêu tiết kiệm:", "Smart budget tips:") to VuzStrings.t(language, "Mẹo tiết kiệm", "Saving Tips"),
    )
  } else {
    listOf(
      VuzStrings.t(language, "Viết script Python:", "Write Python script:") to VuzStrings.t(language, "Viết Python", "Python Code"),
      VuzStrings.t(language, "Viết hàm Kotlin:", "Write Kotlin code:") to VuzStrings.t(language, "Viết Kotlin", "Kotlin Code"),
      VuzStrings.t(language, "Tóm tắt:", "Summarize:") to VuzStrings.t(language, "Tóm tắt", "Summarize"),
      VuzStrings.t(language, "Giải thích ngắn gọn:", "Explain briefly:") to VuzStrings.t(language, "Giải thích", "Explain"),
      VuzStrings.t(language, "Lập kế hoạch 5 bước:", "5-step plan:") to VuzStrings.t(language, "Kế hoạch", "Plan"),
    )
  }

  fun shareText(title: String, body: String) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
      type = "text/plain"
      putExtra(Intent.EXTRA_SUBJECT, title)
      putExtra(Intent.EXTRA_TEXT, body)
    }
    runCatching {
      context.startActivity(Intent.createChooser(sendIntent, title))
    }
  }

  val lastErrMsg = messages.lastOrNull { !it.role.equals("user", true) }?.takeIf { it.isError }
  val needsKey = primaryProvider != AiProvider.FIREBASE_AI &&
    primaryProvider != AiProvider.LOCAL &&
    activeDefault?.keyMask.isNullOrBlank()
  val isAppCheckWarn = lastErrMsg?.errorCode == 403 ||
    lastErrMsg?.content?.contains("App Check", ignoreCase = true) == true
  val providerStatusLabel = when {
    primaryProvider == AiProvider.LOCAL && activeDefault?.baseUrl?.contains("20128") == true -> "9Router"
    primaryProvider == AiProvider.LOCAL -> VuzStrings.t(language, "Ngoại tuyến", "Offline")
    isAppCheckWarn -> VuzStrings.t(language, "Lỗi App Check", "App Check Error")
    needsKey -> VuzStrings.t(language, "Cần khóa", "Needs key")
    !isOnline -> VuzStrings.t(language, "Ngoại tuyến", "Offline")
    else -> VuzStrings.t(language, "Sẵn sàng", "Ready")
  }
  val providerStatusColor = when {
    isAppCheckWarn || needsKey -> AmberWarning
    !isOnline && primaryProvider != AiProvider.LOCAL -> RoseDanger
    else -> EmeraldSuccess
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
  ) {
    Spacer(Modifier.height(if (isImeVisible) 2.dp else 8.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = if (appMode == AppMode.NORMAL) {
              VuzStrings.t(language, "Trợ lý Vz Tool", "Vz Tool Assistant")
            } else {
              primaryProvider.displayName
            },
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          val quotaBadge = when {
            primaryProvider == AiProvider.LOCAL && appMode == AppMode.DEVELOPER -> "Local ∞"
            primaryProvider != AiProvider.FIREBASE_AI && appMode == AppMode.DEVELOPER -> "BYOK ∞"
            isProUser -> "Pro ∞"
            appMode == AppMode.NORMAL -> VuzStrings.t(language, "$remainingQuota/$effectiveQuota lượt", "$remainingQuota/$effectiveQuota left")
            else -> "Free $remainingQuota/$effectiveQuota"
          }
          val quotaColor = when {
            isProUser || (appMode == AppMode.DEVELOPER && primaryProvider != AiProvider.FIREBASE_AI) -> EmeraldSuccess
            remainingQuota <= 0 -> RoseDanger
            remainingQuota <= 3 -> AmberWarning
            else -> NeonCyan
          }
          NeonBadge(text = quotaBadge, color = quotaColor)
        }
        val activeModel = activeDefault?.selectedModel ?: primaryProvider.defaultModel
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = "$activeModel • $providerStatusLabel",
            style = MaterialTheme.typography.labelSmall,
            color = providerStatusColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
          onClick = {
            showAiDoctorDialog = true
            onRunAiDoctor()
          },
          modifier = Modifier.size(48.dp).testTag("ai_doctor_button"),
        ) {
          Icon(Icons.Filled.HealthAndSafety, contentDescription = "AI Doctor", tint = NeonCyan)
        }
        if (appMode == AppMode.DEVELOPER) {
          OutlinedButton(
            onClick = onOpenDevStudio,
            modifier = Modifier.heightIn(min = 48.dp).testTag("ai_header_open_studio_button"),
            contentPadding = PaddingValues(horizontal = 8.dp),
          ) {
            Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp), tint = NeonCyan)
            Spacer(Modifier.width(3.dp))
            Text("Code", color = NeonCyan, maxLines = 1)
          }
          OutlinedButton(
            onClick = {
              initialSheetProvider = primaryProvider
              showByokSheet = true
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("ai_byok_settings_button"),
            contentPadding = PaddingValues(horizontal = 8.dp),
          ) {
            Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp), tint = ElectricPurple)
            Spacer(Modifier.width(3.dp))
            Text("AI", color = ElectricPurple, maxLines = 1)
          }
        } else {
          IconButton(
            onClick = {
              initialSheetProvider = AiProvider.GEMINI
              showByokSheet = true
            },
            modifier = Modifier.size(48.dp).testTag("ai_byok_settings_button"),
          ) {
            Icon(Icons.Filled.Tune, contentDescription = "AI Settings", tint = ElectricPurple)
          }
        }
        IconButton(
          onClick = {
            onExportMarkdown { md ->
              shareText(activeConversation?.title ?: "Vz Tool AI", md)
            }
          },
          modifier = Modifier.size(48.dp).testTag("ai_export_markdown_button"),
        ) {
          Icon(Icons.Filled.Share, contentDescription = "Export Markdown", tint = TextSecondary)
        }
        IconButton(onClick = onClearChat, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Filled.DeleteSweep, contentDescription = "Clear chat", tint = TextSecondary)
        }
      }
    }

    if (!isImeVisible) {
      Spacer(Modifier.height(6.dp))
      // Multi-conversation switcher + New Chat
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        OutlinedButton(
          onClick = { showConversationsDialog = true },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_conversations_button"),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        ) {
          Icon(Icons.Filled.Forum, contentDescription = null, modifier = Modifier.size(16.dp), tint = NeonCyan)
          Spacer(Modifier.width(6.dp))
          Text(
            text = activeConversation?.title ?: "Vz Tool Chat",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = TextPrimary,
            modifier = Modifier.weight(1f, fill = false),
          )
          Spacer(Modifier.width(4.dp))
          Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = TextSecondary)
        }
        FilledTonalIconButton(
          onClick = { onCreateConversation(VuzStrings.t(language, "Cuộc trò chuyện mới", "New Chat")) },
          modifier = Modifier.size(48.dp).testTag("ai_quick_new_chat_button"),
        ) {
          Icon(Icons.Filled.AddComment, contentDescription = "New chat", tint = NeonCyan)
        }
      }

      if (appMode == AppMode.DEVELOPER && aiAdvancedMode) {
        Spacer(Modifier.height(6.dp))
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().testTag("ai_mode_segmented_row")) {
          AiMode.entries.forEachIndexed { idx, m ->
            SegmentedButton(
              selected = mode == m,
              onClick = { mode = m },
              shape = SegmentedButtonDefaults.itemShape(index = idx, count = AiMode.entries.size),
              label = { Text(if (language == AppLanguage.VI) m.labelVi else m.labelEn, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
          }
        }
        if (mode == AiMode.AGENT && !isProTierEnabledForAgent) {
          Spacer(Modifier.height(6.dp))
          CyberCard(accentColor = AmberWarning, modifier = Modifier.testTag("agent_pro_gate_banner")) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Icon(Icons.Filled.Lock, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(18.dp))
              Text(
                text = stringResource(R.string.agent_pro_required),
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
              )
            }
          }
        }
      }

      if (promptPresets.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          items(promptPresets, key = { it.id }) { preset ->
            FilterChip(
              selected = activePresetId == preset.id,
              onClick = { onSelectPreset(activeConversationId, preset.id) },
              label = {
                Text(
                  if (language == AppLanguage.VI) preset.nameVi else preset.nameEn,
                  style = MaterialTheme.typography.labelSmall,
                )
              },
            )
          }
          item {
            AssistChip(
              onClick = { showPresetDialog = true },
              leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(14.dp)) },
              label = { Text(VuzStrings.t(language, "Preset", "Preset"), style = MaterialTheme.typography.labelSmall) },
            )
          }
        }
      }

      Spacer(Modifier.height(4.dp))
      LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(quickTemplates) { (promptPrefix, chipLabel) ->
          AssistChip(
            onClick = { input = if (input.isBlank()) "$promptPrefix " else "$promptPrefix $input" },
            label = { Text(chipLabel, style = MaterialTheme.typography.labelSmall) },
          )
        }
      }

      Spacer(Modifier.height(6.dp))
      val activeStrategy = remember(comboStrategyName) {
        runCatching { AiRouterStrategy.valueOf(comboStrategyName) }.getOrDefault(AiRouterStrategy.FAILOVER)
      }
      val activeAlias = remember(selectedAliasName) {
        runCatching { AiModelAlias.valueOf(selectedAliasName) }.getOrDefault(AiModelAlias.FAST)
      }
      val routerSnap = AiComboRouter.snapshot(primaryProvider.id)
      val circuitState = routerSnap.circuitState()
      val circuitColor = when (circuitState) {
        CircuitBreakerState.CLOSED -> EmeraldSuccess
        CircuitBreakerState.HALF_OPEN -> AmberWarning
        CircuitBreakerState.OPEN -> RoseDanger
      }
      Column(
        modifier = Modifier.fillMaxWidth().testTag("ai_combo_router_strip"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            NeonBadge(
              text = when (circuitState) {
                CircuitBreakerState.CLOSED -> if (routerSnap.ewmaLatencyMs > 0L) "OK • ${routerSnap.ewmaLatencyMs}ms" else "ROUTER OK"
                CircuitBreakerState.HALF_OPEN -> "PROBE"
                CircuitBreakerState.OPEN -> "COOLDOWN"
              },
              color = circuitColor,
            )
            if (routerSnap.totalCalls > 0L) {
              Text(
                text = "${routerSnap.totalCalls} calls • err ${routerSnap.errorRatePercent()}%",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
              )
            }
          }
          AssistChip(
            onClick = {
              val all = AiRouterStrategy.entries
              val next = all[(all.indexOf(activeStrategy) + 1) % all.size]
              comboStrategyName = next.name
            },
            label = {
              Text(
                text = if (language == AppLanguage.VI) activeStrategy.labelVi else activeStrategy.labelEn,
                style = MaterialTheme.typography.labelSmall,
              )
            },
            modifier = Modifier.testTag("ai_combo_strategy_chip"),
          )
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(AiModelAlias.entries, key = { it.alias }) { alias ->
            FilterChip(
              selected = activeAlias == alias,
              onClick = {
                selectedAliasName = alias.name
                comboStrategyName = alias.defaultStrategy.name
                val ranked = AiComboRouter.rankComboCandidates(
                  configs = aiConfigs,
                  strategy = alias.defaultStrategy,
                  alias = alias,
                  hasKeyFor = { it.encryptedApiKey.isNotBlank() || it.keyMask.isNotBlank() },
                )
                val targetProvider = ranked.firstOrNull()?.let { AiProvider.fromId(it.providerId) }
                  ?: if (alias.localOnly) AiProvider.LOCAL else primaryProvider
                onQuickSwitchProvider(targetProvider, null, null)
              },
              label = {
                Text(
                  text = "${alias.alias} • ${if (language == AppLanguage.VI) alias.labelVi else alias.labelEn}",
                  style = MaterialTheme.typography.labelSmall,
                )
              },
              modifier = Modifier.testTag("ai_alias_${alias.alias}"),
            )
          }
        }
      }
    }

    if (isAppCheckWarn && !isImeVisible) {
      Spacer(Modifier.height(6.dp))
      CyberCard(accentColor = AmberWarning, modifier = Modifier.testTag("ai_appcheck_guidance_banner")) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = VuzStrings.t(
              language,
              "Firebase AI đang bị chặn App Check trên bản cài này. Hãy chuyển sang BYOK hoặc 9Router (Local).",
              "Firebase AI is blocked by App Check on this build. Switch to BYOK or Local 9Router.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
          )
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = {
                showAiDoctorDialog = true
                onRunAiDoctor()
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
              Text("AI Doctor", style = MaterialTheme.typography.labelSmall)
            }
            Button(
              onClick = {
                initialSheetProvider = AiProvider.GEMINI
                showByokSheet = true
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Chuyển sang BYOK", "Switch BYOK"), style = MaterialTheme.typography.labelSmall)
            }
          }
        }
      }
    }

    if (!remoteConfig.aiEnabled) {
      Spacer(Modifier.height(6.dp))
      CyberCard(accentColor = AmberWarning, modifier = Modifier.testTag("ai_paused_banner")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Icon(Icons.Filled.PauseCircle, contentDescription = null, tint = AmberWarning)
          Text(
            text = remoteConfig.maintenanceMessage.ifBlank {
              VuzStrings.t(
                language,
                "Trợ lý AI đang tạm bảo trì theo cấu hình hệ thống. Vui lòng thử lại sau.",
                "AI Assistant is temporarily paused by system policy. Please try again later.",
              )
            },
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
          )
        }
      }
    }

    Spacer(Modifier.height(4.dp))
    LazyColumn(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      contentPadding = PaddingValues(vertical = 8.dp),
    ) {
      if (messages.isEmpty() && streamingText == null) {
        item {
          CyberCard(accentColor = SurfaceBorder) {
            Text(
              text = if (appMode == AppMode.DEVELOPER && aiAdvancedMode) {
                VuzStrings.t(
                  language,
                  "Hỏi đáp, tóm tắt, viết code, hoặc dùng Terminal / Agent ở chế độ Nâng cao.",
                  "Ask questions, summarize, write code, or run tools via Advanced Terminal / Agent.",
                )
              } else {
                VuzStrings.t(
                  language,
                  "Xin chào! Hãy đặt câu hỏi hoặc chạm một gợi ý phía trên để bắt đầu.",
                  "Hello! Ask anything or tap a quick suggestion above to start.",
                )
              },
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
          }
        }
      }

      items(messages, key = { it.id }) { msg ->
        val isUser = msg.role == "user"
        if (!isUser && msg.isError) {
          AiErrorCard(
            language = language,
            msg = msg,
            isSending = isSending,
            onRetry = { onRetryErrorMessage(msg) },
            onSwitchModel = {
              initialSheetProvider = if (msg.providerUsed.contains("Gemini", ignoreCase = true)) {
                AiProvider.GEMINI
              } else {
                primaryProvider
              }
              showByokSheet = true
            },
            onCheckKey = {
              initialSheetProvider = if (msg.providerUsed.contains("Gemini", ignoreCase = true)) {
                AiProvider.GEMINI
              } else {
                primaryProvider
              }
              showByokSheet = true
            },
            onRunAiDoctor = {
              showAiDoctorDialog = true
              onRunAiDoctor()
            },
            modifier = Modifier.animateItem(),
          )
        } else {
          Surface(
            modifier = Modifier.fillMaxWidth().animateItem(),
            color = if (isUser) SurfaceElevated else SurfaceDark,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, SurfaceBorder),
          ) {
            Column(modifier = Modifier.padding(12.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                NeonBadge(
                  text = if (isUser) "YOU" else msg.providerUsed.ifBlank { "AI" },
                  color = if (isUser) ElectricPurple else NeonCyan,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                  if (appMode == AppMode.DEVELOPER && msg.tokensUsed > 0) {
                    Text("${msg.tokensUsed} tok", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    Spacer(Modifier.width(4.dp))
                  }
                  if (!isUser) {
                    val isSpeaking = speakingMessageId == msg.id
                    IconButton(
                      onClick = {
                        if (isSpeaking) {
                          ttsEngine.stop()
                          speakingMessageId = null
                        } else if (ttsReady) {
                          ttsEngine.language = if (language == AppLanguage.VI) Locale.forLanguageTag("vi-VN") else Locale.US
                          ttsEngine.speak(msg.content.take(3500), TextToSpeech.QUEUE_FLUSH, null, "msg_${msg.id}")
                          speakingMessageId = msg.id
                        } else {
                          Toast.makeText(
                            context,
                            VuzStrings.t(language, "Thiết bị chưa bật TTS đọc giọng nói.", "Text-to-Speech unavailable."),
                            Toast.LENGTH_SHORT,
                          ).show()
                        }
                      },
                      modifier = Modifier.size(32.dp),
                    ) {
                      Icon(
                        imageVector = if (isSpeaking) Icons.Filled.StopCircle else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "Read aloud",
                        tint = if (isSpeaking) NeonCyan else TextMuted,
                        modifier = Modifier.size(16.dp),
                      )
                    }
                    IconButton(
                      onClick = { shareText("Vz Tool AI", msg.content) },
                      modifier = Modifier.size(32.dp),
                    ) {
                      Icon(Icons.Filled.Share, contentDescription = "Share reply", tint = TextMuted, modifier = Modifier.size(16.dp))
                    }
                  }
                  IconButton(
                    onClick = {
                      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                      cm.setPrimaryClip(ClipData.newPlainText("ai_msg", msg.content))
                      Toast.makeText(context, VuzStrings.t(language, "Đã sao chép", "Copied"), Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(32.dp),
                  ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy message", tint = TextMuted, modifier = Modifier.size(16.dp))
                  }
                }
              }

              msg.switchedNotice?.let { notice ->
                Spacer(Modifier.height(6.dp))
                Surface(
                  color = AmberWarning.copy(alpha = 0.14f),
                  shape = RoundedCornerShape(8.dp),
                  border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                  modifier = Modifier.fillMaxWidth().testTag("ai_model_switched_banner"),
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Icon(Icons.Filled.SwapHoriz, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(16.dp))
                    Text(notice, style = MaterialTheme.typography.labelSmall, color = AmberWarning)
                  }
                }
              }

              Spacer(Modifier.height(6.dp))
              Text(
                text = msg.content,
                style = if (msg.mode == AiMode.TERMINAL.name && !isUser) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyMedium,
                color = if (msg.mode == AiMode.TERMINAL.name && !isUser) EmeraldSuccess else TextPrimary,
              )

              if (!isUser && appMode == AppMode.DEVELOPER) {
                val codeBlocks = remember(msg.content) { AiCodeBridge.extractCodeBlocks(msg.content) }
                codeBlocks.forEachIndexed { bIdx, block ->
                  Spacer(Modifier.height(8.dp))
                  Surface(
                    color = ObsidianBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                  ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                      Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                      ) {
                        NeonBadge("${block.language} • ${block.suggestedFileName}", NeonCyan)
                        Text("${block.code.lines().size} lines", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                      }
                      Text(
                        text = block.code.lines().take(5).joinToString("\n"),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = TextSecondary,
                      )
                      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                          onClick = { onOpenCodeInStudio(block.code, block.language, block.suggestedFileName) },
                          colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
                          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_open_in_studio_button_$bIdx"),
                        ) {
                          Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                          Spacer(Modifier.width(4.dp))
                          Text(VuzStrings.t(language, "Mở trong Code Studio", "Open in Code Studio"), maxLines = 1)
                        }
                        OutlinedButton(
                          onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("ai_code", block.code))
                          },
                          modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                          Icon(Icons.Filled.ContentCopy, contentDescription = "Copy code", modifier = Modifier.size(16.dp))
                        }
                      }
                    }
                  }
                }
              }

              if (!isUser && appMode == AppMode.DEVELOPER && (msg.content.contains("App Check", ignoreCase = true) || msg.content.contains("API Key", ignoreCase = true))) {
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(
                  onClick = {
                    initialSheetProvider = AiProvider.GEMINI
                    showByokSheet = true
                  },
                  modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                  colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = NeonCyan.copy(alpha = 0.16f),
                    contentColor = NeonCyan,
                  ),
                ) {
                  Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(VuzStrings.t(language, "Cài Gemini API Key", "Set Gemini API Key"))
                }
              }

              val proposedId = msg.proposedToolId
              if (proposedId == "agent_plan" && !msg.proposedParamsJson.isNullOrBlank()) {
                val parsedPlan = remember(msg.proposedParamsJson) {
                  val rawJson = msg.proposedParamsJson.orEmpty()
                  val planJson = runCatching {
                    org.json.JSONObject(rawJson).optString("plan_json").ifBlank { rawJson }
                  }.getOrDefault(rawJson)
                  AgentModeEngine.deserializePlan(planJson)
                }
                if (parsedPlan != null) {
                  Spacer(Modifier.height(10.dp))
                  AgentPlanTimelineCard(
                    language = language,
                    plan = parsedPlan,
                    isExecuting = isSending,
                    onExecuteStep = { stepId, userConfirmed, strongConfirmed ->
                      onExecuteAgentStep(msg, stepId, userConfirmed, strongConfirmed)
                    },
                    onAbortPlan = { onAbortAgentPlan(msg) },
                    onExportEvidence = {
                      onExportAgentEvidence { md ->
                        shareText("Agent Evidence #${parsedPlan.planId}", md)
                      }
                    },
                  )
                }
              } else if (proposedId != null && !msg.toolExecuted) {
                val def = ToolDefinitions.find(proposedId)
                if (def != null) {
                  Spacer(Modifier.height(10.dp))
                  Surface(
                    color = ObsidianBg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.4f)),
                  ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Build, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(16.dp))
                        Text(
                          text = if (language == AppLanguage.VI) def.nameVi else def.nameEn,
                          style = MaterialTheme.typography.titleSmall,
                          color = TextPrimary,
                        )
                      }
                      Spacer(Modifier.height(4.dp))
                      RiskBadge(def.risk, language)
                      Spacer(Modifier.height(8.dp))
                      Button(
                        onClick = { onApproveAgentTool(msg) },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = ObsidianBg),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                      ) {
                        Text(VuzStrings.t(language, "Xác nhận chạy", "Run Tool"))
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }

      if (!streamingText.isNullOrBlank()) {
        item(key = "streaming_chunk") {
          Surface(
            modifier = Modifier.fillMaxWidth(),
            color = SurfaceDark,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.4f)),
          ) {
            Column(modifier = Modifier.padding(12.dp)) {
              NeonBadge(text = "LIVE", color = NeonCyan)
              Spacer(Modifier.height(6.dp))
              Text(text = streamingText, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            }
          }
        }
      }
    }

    AnimatedVisibility(visible = isSending, enter = fadeIn(), exit = fadeOut()) {
      Column {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonCyan)
        Spacer(Modifier.height(6.dp))
      }
    }

    if (appMode == AppMode.DEVELOPER && input.isNotBlank()) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        RiskBadge(liveRisk.level, language)
        Text(
          text = if (mode == AiMode.AGENT) {
            stringResource(R.string.agent_pre_run_estimate, liveRisk.estimatedTokens, liveRisk.estimatedUsd) +
              " / ${AgentSessionLimits().maxTokens}"
          } else {
            "~${liveRisk.estimatedTokens} tok ($${"%.6f".format(liveRisk.estimatedUsd)})"
          },
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
        )
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(bottom = if (isImeVisible) 6.dp else 12.dp, top = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        placeholder = { Text(VuzStrings.t(language, "Nhập câu hỏi...", "Message..."), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = {
          IconButton(
            onClick = {
              val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (language == AppLanguage.VI) "vi-VN" else "en-US")
                putExtra(RecognizerIntent.EXTRA_PROMPT, VuzStrings.t(language, "Nói câu hỏi cho Vz Tool...", "Speak to Vz Tool..."))
              }
              runCatching { voiceLauncher.launch(speechIntent) }.onFailure {
                Toast.makeText(context, context.getString(R.string.ai_voice_unavailable), Toast.LENGTH_SHORT).show()
              }
            },
            modifier = Modifier.size(48.dp).testTag("ai_voice_input_button"),
          ) {
            Icon(Icons.Filled.Mic, contentDescription = "Voice input", tint = NeonCyan)
          }
        },
        maxLines = 5,
        modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("ai_chat_input"),
      )
      FilledIconButton(
        onClick = {
          val msg = input
          val assessment = AiRiskGuard.assess(msg)
          if (mode == AiMode.AGENT) {
            val gate = AgentModeEngine.checkPreRunGate(
              aiConsentAccepted = aiConsentAccepted || primaryProvider == AiProvider.LOCAL,
              isProTierEnabled = isProTierEnabledForAgent,
              estimatedTokens = assessment.estimatedTokens,
              estimatedCostUsd = assessment.estimatedUsd,
            )
            if (!gate.allowed && !(!aiConsentAccepted && primaryProvider != AiProvider.LOCAL && isProTierEnabledForAgent)) {
              Toast.makeText(
                context,
                if (language == AppLanguage.VI) gate.reasonVi else gate.reasonEn,
                Toast.LENGTH_SHORT,
              ).show()
              return@FilledIconButton
            }
          }
          if (assessment.blocked || assessment.requiresConfirmation) {
            twoStepChecked = false
            pendingRiskConfirm = msg to assessment
          } else if (!aiConsentAccepted && primaryProvider != AiProvider.LOCAL) {
            pendingConsentPrompt = msg
          } else {
            input = ""
            onSendMessage(mode, msg)
          }
        },
        enabled = remoteConfig.aiEnabled && !isSending && input.isNotBlank() && (mode != AiMode.AGENT || isProTierEnabledForAgent),
        modifier = Modifier.size(52.dp).testTag("ai_chat_send"),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
      ) {
        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
      }
    }
  }

  pendingRiskConfirm?.let { (promptMsg, assessment) ->
    AiRiskConfirmDialog(
      language = language,
      promptMsg = promptMsg,
      assessment = assessment,
      twoStepChecked = twoStepChecked,
      onTwoStepChange = { twoStepChecked = it },
      onConfirm = {
        pendingRiskConfirm = null
        if (!aiConsentAccepted && primaryProvider != AiProvider.LOCAL) {
          pendingConsentPrompt = promptMsg
        } else {
          input = ""
          onSendMessage(mode, promptMsg)
        }
      },
      onDismiss = { pendingRiskConfirm = null },
    )
  }

  pendingConsentPrompt?.let { queuedPrompt ->
    AlertDialog(
      onDismissRequest = { pendingConsentPrompt = null },
      containerColor = MaterialTheme.colorScheme.surface,
      icon = { Icon(Icons.Filled.PrivacyTip, contentDescription = null, tint = NeonCyan) },
      title = {
        Text(
          VuzStrings.t(language, "Xác nhận gửi dữ liệu tới AI", "AI Data Processing Consent"),
          color = MaterialTheme.colorScheme.onSurface,
        )
      },
      text = {
        Text(
          text = VuzStrings.t(
            language,
            "Nội dung câu hỏi bạn nhập sẽ được gửi qua HTTPS tới nhà cung cấp AI đang chọn (${primaryProvider.displayName}) để tạo phản hồi.\n\n• Không nhập mật khẩu, số thẻ, OTP hoặc bí mật cá nhân.\n• Bạn có thể chuyển sang mô hình Local (ngoại tuyến) bất kỳ lúc nào trong phần Cài đặt AI.",
            "Your prompt will be sent over HTTPS to the selected AI provider (${primaryProvider.displayName}) to generate a reply.\n\n• Do not include passwords, card numbers, OTPs, or personal secrets.\n• You can switch to Local/offline AI anytime in AI settings.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            onAcceptAiConsent()
            pendingConsentPrompt = null
            input = ""
            onSendMessage(mode, queuedPrompt)
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("ai_consent_accept_button"),
        ) {
          Text(VuzStrings.t(language, "Đồng ý & Gửi", "Agree & Send"))
        }
      },
      dismissButton = {
        TextButton(
          onClick = { pendingConsentPrompt = null },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }

  if (showConversationsDialog) {
    AiConversationsDialog(
      language = language,
      conversations = conversations,
      activeConversationId = activeConversationId,
      onSelect = onSelectConversation,
      onCreate = onCreateConversation,
      onRename = onRenameConversation,
      onTogglePin = onTogglePinConversation,
      onDelete = onDeleteConversation,
      onDismiss = { showConversationsDialog = false },
    )
  }

  if (showPresetDialog) {
    CustomPromptPresetDialog(
      language = language,
      presets = promptPresets,
      onSavePreset = onSaveCustomPreset,
      onDeletePreset = onDeleteCustomPreset,
      onDismiss = { showPresetDialog = false },
    )
  }

  if (showByokSheet) {
    ByokSettingsDialog(
      language = language,
      configs = aiConfigs,
      initialProvider = initialSheetProvider,
      aiAdvancedMode = aiAdvancedMode,
      onSetAiAdvancedMode = onSetAiAdvancedMode,
      geminiModelsState = geminiModelsState,
      onFetchGeminiModels = onFetchGeminiModels,
      onSuggestDefaultGeminiModel = onSuggestDefaultGeminiModel,
      onDismiss = { showByokSheet = false },
      onSave = onSaveProvider,
      onTest = onTestProvider,
    )
  }

  if (showAiDoctorDialog) {
    AiDoctorDialog(
      language = language,
      isRunning = aiDoctorRunning,
      report = aiDoctorReport,
      onRerun = onRunAiDoctor,
      onSwitchByok = {
        showAiDoctorDialog = false
        onDismissAiDoctor()
        initialSheetProvider = AiProvider.GEMINI
        showByokSheet = true
      },
      onSwitchNineRouter = {
        onQuickSwitchProvider(AiProvider.LOCAL, "http://127.0.0.1:20128/v1", "auto-code")
        showAiDoctorDialog = false
        onDismissAiDoctor()
      },
      onDismiss = {
        showAiDoctorDialog = false
        onDismissAiDoctor()
      },
    )
  }
}
