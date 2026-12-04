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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.GeminiModelInfo
import com.example.core.common.UiState
import com.example.data.local.AiConversationEntity
import com.example.data.local.AiKeyConfigEntity
import com.example.data.local.AiMessageEntity
import com.example.data.local.AiPromptPresetEntity
import com.example.data.local.AppPreferences
import com.example.data.model.AiMode
import com.example.data.model.AiProvider
import com.example.data.model.AppLanguage
import com.example.tools.AiCodeBridge
import com.example.tools.AiRiskAssessment
import com.example.tools.AiRiskGuard
import com.example.tools.ToolDefinitions
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.components.RiskBadge
import com.example.ui.theme.*
import java.util.Locale

@Composable
fun AiAssistantScreen(
  language: AppLanguage,
  aiConfigs: List<AiKeyConfigEntity>,
  messages: List<AiMessageEntity>,
  conversations: List<AiConversationEntity> = emptyList(),
  activeConversationId: Long = 1L,
  promptPresets: List<AiPromptPresetEntity> = emptyList(),
  aiAdvancedMode: Boolean = false,
  freeFirebaseDailyCount: Int = 0,
  isProUser: Boolean = false,
  isSending: Boolean,
  streamingText: String?,
  isOnline: Boolean,
  prefillPrompt: String?,
  onConsumePrefill: () -> Unit,
  onSendMessage: (AiMode, String) -> Unit,
  onRetryErrorMessage: (AiMessageEntity) -> Unit = {},
  onApproveAgentTool: (AiMessageEntity) -> Unit,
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
) {
  val context = LocalContext.current
  var mode by remember { mutableStateOf(AiMode.CHAT) }
  var input by remember { mutableStateOf("") }
  var showByokSheet by remember { mutableStateOf(false) }
  var showConversationsDialog by remember { mutableStateOf(false) }
  var showPresetDialog by remember { mutableStateOf(false) }
  var initialSheetProvider by remember { mutableStateOf(AiProvider.FIREBASE_AI) }
  var pendingRiskConfirm by remember { mutableStateOf<Pair<String, AiRiskAssessment>?>(null) }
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

  LaunchedEffect(aiAdvancedMode) {
    if (!aiAdvancedMode && mode != AiMode.CHAT) {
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

  val quickTemplates = listOf(
    VuzStrings.t(language, "Viết script Python:", "Write Python script:") to VuzStrings.t(language, "Viết Python", "Python Code"),
    VuzStrings.t(language, "Viết hàm Kotlin:", "Write Kotlin code:") to VuzStrings.t(language, "Viết Kotlin", "Kotlin Code"),
    VuzStrings.t(language, "Tóm tắt:", "Summarize:") to VuzStrings.t(language, "Tóm tắt", "Summarize"),
    VuzStrings.t(language, "Giải thích ngắn gọn:", "Explain briefly:") to VuzStrings.t(language, "Giải thích", "Explain"),
    VuzStrings.t(language, "Lập kế hoạch 5 bước:", "5-step plan:") to VuzStrings.t(language, "Kế hoạch", "Plan"),
  )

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

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
  ) {
    Spacer(Modifier.height(8.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = primaryProvider.displayName,
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            maxLines = 1,
          )
          val quotaBadge = when {
            primaryProvider == AiProvider.LOCAL -> "Local ∞"
            primaryProvider != AiProvider.FIREBASE_AI -> "BYOK ∞"
            isProUser -> "Pro ∞"
            else -> "Free ${(AppPreferences.FREE_FIREBASE_AI_DAILY_LIMIT - freeFirebaseDailyCount).coerceAtLeast(0)}/${AppPreferences.FREE_FIREBASE_AI_DAILY_LIMIT}"
          }
          val quotaColor = when {
            primaryProvider != AiProvider.FIREBASE_AI || isProUser -> EmeraldSuccess
            freeFirebaseDailyCount >= AppPreferences.FREE_FIREBASE_AI_DAILY_LIMIT -> RoseDanger
            freeFirebaseDailyCount >= 17 -> AmberWarning
            else -> NeonCyan
          }
          NeonBadge(text = quotaBadge, color = quotaColor)
        }
        Text(
          text = buildString {
            append(activeDefault?.selectedModel ?: primaryProvider.defaultModel)
            append(" • ")
            append(
              when {
                primaryProvider == AiProvider.LOCAL -> VuzStrings.t(language, "Ngoại tuyến", "Offline")
                !isOnline -> VuzStrings.t(language, "Cần mạng", "Needs net")
                primaryProvider == AiProvider.FIREBASE_AI -> VuzStrings.t(language, "Cần Internet", "Online")
                else -> "BYOK"
              }
            )
          },
          style = MaterialTheme.typography.labelSmall,
          color = NeonCyan,
          maxLines = 1,
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
          onClick = onOpenDevStudio,
          modifier = Modifier.heightIn(min = 48.dp).testTag("ai_header_open_studio_button"),
          contentPadding = PaddingValues(horizontal = 10.dp),
        ) {
          Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp), tint = NeonCyan)
          Spacer(Modifier.width(4.dp))
          Text("Code", color = NeonCyan)
        }
        OutlinedButton(
          onClick = {
            initialSheetProvider = primaryProvider
            showByokSheet = true
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("ai_byok_settings_button"),
          contentPadding = PaddingValues(horizontal = 10.dp),
        ) {
          Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp), tint = ElectricPurple)
          Spacer(Modifier.width(4.dp))
          Text("AI", color = ElectricPurple)
        }
        IconButton(
          onClick = {
            onExportMarkdown { md ->
              shareText(activeConversation?.title ?: "Kim Vũ AI", md)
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

    Spacer(Modifier.height(6.dp))
    // Multi-conversation switcher + New Chat
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedButton(
        onClick = { showConversationsDialog = true },
        modifier = Modifier.weight(1f).heightIn(min = 42.dp).testTag("ai_conversations_button"),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
      ) {
        Icon(Icons.Filled.Forum, contentDescription = null, modifier = Modifier.size(16.dp), tint = NeonCyan)
        Spacer(Modifier.width(6.dp))
        Text(
          text = activeConversation?.title ?: "Kim Vũ Chat",
          maxLines = 1,
          color = TextPrimary,
          modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = TextSecondary)
      }
      FilledTonalIconButton(
        onClick = { onCreateConversation(VuzStrings.t(language, "Cuộc trò chuyện mới", "New Chat")) },
        modifier = Modifier.size(42.dp).testTag("ai_quick_new_chat_button"),
      ) {
        Icon(Icons.Filled.AddComment, contentDescription = "New chat", tint = NeonCyan)
      }
    }

    if (aiAdvancedMode) {
      Spacer(Modifier.height(6.dp))
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().testTag("ai_mode_segmented_row")) {
        AiMode.entries.forEachIndexed { idx, m ->
          SegmentedButton(
            selected = mode == m,
            onClick = { mode = m },
            shape = SegmentedButtonDefaults.itemShape(index = idx, count = AiMode.entries.size),
            label = { Text(if (language == AppLanguage.VI) m.labelVi else m.labelEn) },
          )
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
              text = if (aiAdvancedMode) {
                VuzStrings.t(
                  language,
                  "Hỏi đáp, tóm tắt, viết code, hoặc dùng Terminal / Agent ở chế độ Nâng cao.",
                  "Ask questions, summarize, write code, or run tools via Advanced Terminal / Agent.",
                )
              } else {
                VuzStrings.t(
                  language,
                  "Xin chào! Hãy hỏi bất cứ điều gì hoặc chọn một vai trò ở trên. Bật Nâng cao trong mục AI để dùng Terminal & Agent.",
                  "Hello! Ask anything or pick a role preset above. Enable Advanced Mode in AI settings for Terminal & Agent.",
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
                  if (msg.tokensUsed > 0) {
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
                        imageVector = if (isSpeaking) Icons.Filled.StopCircle else Icons.Filled.VolumeUp,
                        contentDescription = "Read aloud",
                        tint = if (isSpeaking) NeonCyan else TextMuted,
                        modifier = Modifier.size(16.dp),
                      )
                    }
                    IconButton(
                      onClick = { shareText("Kim Vũ AI", msg.content) },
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

              if (!isUser) {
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

              if (!isUser && (msg.content.contains("App Check", ignoreCase = true) || msg.content.contains("API Key", ignoreCase = true))) {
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
              if (proposedId != null && !msg.toolExecuted) {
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

    if (input.isNotBlank()) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        RiskBadge(liveRisk.level, language)
        Text(
          text = "~${liveRisk.estimatedTokens} tok ($${"%.6f".format(liveRisk.estimatedUsd)})",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
        )
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .imePadding()
        .padding(bottom = 12.dp, top = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        placeholder = { Text(VuzStrings.t(language, "Nhập câu hỏi...", "Message...")) },
        trailingIcon = {
          IconButton(
            onClick = {
              val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (language == AppLanguage.VI) "vi-VN" else "en-US")
                putExtra(RecognizerIntent.EXTRA_PROMPT, VuzStrings.t(language, "Nói câu hỏi cho Kim Vũ...", "Speak to Kim Vũ..."))
              }
              runCatching { voiceLauncher.launch(speechIntent) }.onFailure {
                Toast.makeText(context, context.getString(R.string.ai_voice_unavailable), Toast.LENGTH_SHORT).show()
              }
            },
            modifier = Modifier.testTag("ai_voice_input_button"),
          ) {
            Icon(Icons.Filled.Mic, contentDescription = "Voice input", tint = NeonCyan)
          }
        },
        maxLines = 3,
        modifier = Modifier.weight(1f).testTag("ai_chat_input"),
      )
      FilledIconButton(
        onClick = {
          val msg = input
          val assessment = AiRiskGuard.assess(msg)
          if (assessment.blocked || assessment.requiresConfirmation) {
            twoStepChecked = false
            pendingRiskConfirm = msg to assessment
          } else {
            input = ""
            onSendMessage(mode, msg)
          }
        },
        enabled = !isSending && input.isNotBlank(),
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
        input = ""
        pendingRiskConfirm = null
        onSendMessage(mode, promptMsg)
      },
      onDismiss = { pendingRiskConfirm = null },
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
}
