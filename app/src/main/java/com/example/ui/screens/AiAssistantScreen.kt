package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.ai.GeminiModelInfo
import com.example.core.common.UiState
import com.example.data.local.AiKeyConfigEntity
import com.example.data.local.AiMessageEntity
import com.example.data.model.AiMode
import com.example.data.model.AiProvider
import com.example.data.model.AppLanguage
import com.example.data.model.RiskLevel
import com.example.tools.AiCodeBridge
import com.example.tools.AiRiskAssessment
import com.example.tools.AiRiskGuard
import com.example.tools.ToolDefinitions
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.components.RiskBadge
import com.example.ui.theme.*

@Composable
fun AiAssistantScreen(
  language: AppLanguage,
  aiConfigs: List<AiKeyConfigEntity>,
  messages: List<AiMessageEntity>,
  isSending: Boolean,
  streamingText: String?,
  isOnline: Boolean,
  prefillPrompt: String?,
  onConsumePrefill: () -> Unit,
  onSendMessage: (AiMode, String) -> Unit,
  onRetryErrorMessage: (AiMessageEntity) -> Unit = {},
  onApproveAgentTool: (AiMessageEntity) -> Unit,
  onClearChat: () -> Unit,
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
  var initialSheetProvider by remember { mutableStateOf(AiProvider.FIREBASE_AI) }
  var pendingRiskConfirm by remember { mutableStateOf<Pair<String, AiRiskAssessment>?>(null) }
  var twoStepChecked by remember { mutableStateOf(false) }
  val liveRisk = remember(input) { AiRiskGuard.assess(input.ifBlank { "safe" }) }

  LaunchedEffect(prefillPrompt) {
    if (!prefillPrompt.isNullOrBlank()) {
      input = prefillPrompt
      onConsumePrefill()
    }
  }

  val activeDefault = aiConfigs.firstOrNull { it.isDefault }
    ?: aiConfigs.firstOrNull { it.providerId == AiProvider.FIREBASE_AI.id }
  val primaryProvider = AiProvider.fromId(activeDefault?.providerId ?: AiProvider.FIREBASE_AI.id)

  val quickTemplates = listOf(
    VuzStrings.t(language, "Viết script Python:", "Write Python script:") to VuzStrings.t(language, "Viết Python", "Python Code"),
    VuzStrings.t(language, "Viết hàm Kotlin:", "Write Kotlin code:") to VuzStrings.t(language, "Viết Kotlin", "Kotlin Code"),
    VuzStrings.t(language, "Tóm tắt:", "Summarize:") to VuzStrings.t(language, "Tóm tắt", "Summarize"),
    VuzStrings.t(language, "Giải thích ngắn gọn:", "Explain briefly:") to VuzStrings.t(language, "Giải thích", "Explain"),
    VuzStrings.t(language, "Lập kế hoạch 5 bước:", "5-step plan:") to VuzStrings.t(language, "Kế hoạch", "Plan"),
  )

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
        Text(
          text = primaryProvider.displayName,
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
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
        IconButton(onClick = onClearChat, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Filled.DeleteSweep, contentDescription = "Clear chat", tint = TextSecondary)
        }
      }
    }

    Spacer(Modifier.height(8.dp))
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
      AiMode.entries.forEachIndexed { idx, m ->
        SegmentedButton(
          selected = mode == m,
          onClick = { mode = m },
          shape = SegmentedButtonDefaults.itemShape(index = idx, count = AiMode.entries.size),
          label = { Text(if (language == AppLanguage.VI) m.labelVi else m.labelEn) },
        )
      }
    }

    Spacer(Modifier.height(6.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      items(quickTemplates) { (promptPrefix, chipLabel) ->
        AssistChip(
          onClick = { input = if (input.isBlank()) "$promptPrefix " else "$promptPrefix $input" },
          label = { Text(chipLabel, style = MaterialTheme.typography.labelSmall) },
        )
      }
    }

    Spacer(Modifier.height(6.dp))
    LazyColumn(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      contentPadding = PaddingValues(vertical = 8.dp),
    ) {
      if (messages.isEmpty() && streamingText == null) {
        item {
          CyberCard(accentColor = SurfaceBorder) {
            Text(
              text = VuzStrings.t(
                language,
                "Hỏi đáp, tóm tắt, lập kế hoạch hoặc chạy công cụ qua Agent.",
                "Ask questions, summarize, plan, or run tools via Agent.",
              ),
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
                if (msg.tokensUsed > 0) {
                  Text("${msg.tokensUsed} tok", style = MaterialTheme.typography.labelSmall, color = TextMuted)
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
    AlertDialog(
      onDismissRequest = { pendingRiskConfirm = null },
      containerColor = SurfaceDark,
      title = {
        Text(
          text = if (assessment.blocked) {
            VuzStrings.t(language, "Bị chặn bởi AI Risk Guard", "Blocked by AI Risk Guard")
          } else {
            VuzStrings.t(language, "Xác nhận rủi ro (${assessment.level.labelVi})", "Confirm Risk (${assessment.level.labelEn})")
          },
          color = if (assessment.blocked || assessment.level == RiskLevel.HIGH) RoseDanger else AmberWarning,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = if (language == AppLanguage.VI) assessment.reasonVi else assessment.reasonEn,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
          )
          Surface(
            color = ObsidianBg,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, SurfaceBorder),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = promptMsg,
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
              color = NeonCyan,
              modifier = Modifier.padding(8.dp),
            )
          }
          Text(
            text = "~${assessment.estimatedTokens} tokens • Est. $${"%.6f".format(assessment.estimatedUsd)}",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
          if (!assessment.blocked && assessment.requiresTwoStepConfirmation) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Checkbox(checked = twoStepChecked, onCheckedChange = { twoStepChecked = it })
              Text(
                text = VuzStrings.t(language, "Tôi hiểu tác động hệ thống và xác nhận bước 2", "I understand system impact (2-step confirm)"),
                style = MaterialTheme.typography.labelSmall,
                color = AmberWarning,
              )
            }
          }
        }
      },
      confirmButton = {
        if (!assessment.blocked) {
          Button(
            onClick = {
              input = ""
              pendingRiskConfirm = null
              onSendMessage(mode, promptMsg)
            },
            enabled = !assessment.requiresTwoStepConfirmation || twoStepChecked,
          ) {
            Text(VuzStrings.t(language, "Tiếp tục", "Proceed"))
          }
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingRiskConfirm = null }) {
          Text(VuzStrings.t(language, "Đóng", "Cancel"))
        }
      },
    )
  }

  if (showByokSheet) {
    ByokSettingsDialog(
      language = language,
      configs = aiConfigs,
      initialProvider = initialSheetProvider,
      geminiModelsState = geminiModelsState,
      onFetchGeminiModels = onFetchGeminiModels,
      onSuggestDefaultGeminiModel = onSuggestDefaultGeminiModel,
      onDismiss = { showByokSheet = false },
      onSave = onSaveProvider,
      onTest = onTestProvider,
    )
  }
}

@Composable
private fun AiErrorCard(
  language: AppLanguage,
  msg: AiMessageEntity,
  isSending: Boolean,
  onRetry: () -> Unit,
  onSwitchModel: () -> Unit,
  onCheckKey: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.fillMaxWidth().testTag("ai_error_card"),
    color = RoseDanger.copy(alpha = 0.10f),
    shape = RoundedCornerShape(14.dp),
    border = BorderStroke(1.dp, RoseDanger.copy(alpha = 0.55f)),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = RoseDanger, modifier = Modifier.size(18.dp))
          Text(
            text = msg.providerUsed.ifBlank { "AI Error" },
            style = MaterialTheme.typography.labelMedium,
            color = RoseDanger,
            fontWeight = FontWeight.Bold,
          )
        }
        val codeLabel = when {
          msg.errorCode == -1 -> "OFFLINE"
          msg.errorCode > 0 -> "HTTP ${msg.errorCode}"
          else -> "ERROR"
        }
        NeonBadge(text = codeLabel, color = RoseDanger)
      }

      Text(
        text = msg.content,
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
      )

      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!msg.failedPrompt.isNullOrBlank()) {
          Button(
            onClick = onRetry,
            enabled = !isSending,
            colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
            contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_error_retry_button"),
          ) {
            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Thử lại", "Retry"), maxLines = 1, style = MaterialTheme.typography.labelSmall)
          }
        }
        OutlinedButton(
          onClick = onSwitchModel,
          contentPadding = PaddingValues(horizontal = 8.dp),
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_error_switch_model_button"),
        ) {
          Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(VuzStrings.t(language, "Đổi model", "Model"), maxLines = 1, style = MaterialTheme.typography.labelSmall)
        }
        OutlinedButton(
          onClick = onCheckKey,
          contentPadding = PaddingValues(horizontal = 8.dp),
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_error_check_key_button"),
        ) {
          Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(VuzStrings.t(language, "Kiểm tra key", "Key"), maxLines = 1, style = MaterialTheme.typography.labelSmall)
        }
      }
    }
  }
}

@Composable
private fun ByokSettingsDialog(
  language: AppLanguage,
  configs: List<AiKeyConfigEntity>,
  initialProvider: AiProvider = AiProvider.FIREBASE_AI,
  geminiModelsState: UiState<List<GeminiModelInfo>>,
  onFetchGeminiModels: (rawKey: String?, baseUrl: String?, forceRefresh: Boolean) -> Unit,
  onSuggestDefaultGeminiModel: (List<GeminiModelInfo>) -> String?,
  onDismiss: () -> Unit,
  onSave: (AiProvider, String?, String, String, Boolean, Boolean) -> Unit,
  onTest: (String) -> Unit,
) {
  var selectedProvider by remember(initialProvider) { mutableStateOf(initialProvider) }
  val cfg = configs.firstOrNull { it.providerId == selectedProvider.id }

  var newApiKey by remember(selectedProvider) { mutableStateOf("") }
  var model by remember(selectedProvider, cfg) { mutableStateOf(cfg?.selectedModel ?: selectedProvider.defaultModel) }
  var baseUrl by remember(selectedProvider, cfg) { mutableStateOf(cfg?.baseUrl ?: selectedProvider.defaultBaseUrl) }
  var setDefault by remember(selectedProvider, cfg) { mutableStateOf(cfg?.isDefault ?: false) }
  var setFallback by remember(selectedProvider, cfg) { mutableStateOf(cfg?.isFallback ?: false) }
  var showKey by remember { mutableStateOf(false) }

  LaunchedEffect(selectedProvider) {
    if (selectedProvider == AiProvider.GEMINI && (!cfg?.keyMask.isNullOrBlank() || newApiKey.isNotBlank())) {
      onFetchGeminiModels(newApiKey.takeIf { it.isNotBlank() }, baseUrl, false)
    }
  }

  LaunchedEffect(geminiModelsState, selectedProvider) {
    if (selectedProvider == AiProvider.GEMINI && geminiModelsState is UiState.Content) {
      val list = geminiModelsState.data
      if (list.isNotEmpty() && list.none { it.id == model.trim() }) {
        onSuggestDefaultGeminiModel(list)?.let { suggested ->
          model = suggested
        }
      }
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = { Text(VuzStrings.t(language, "Nhà cung cấp AI", "AI Provider"), color = TextPrimary) },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 480.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          AiProvider.entries.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              pair.forEach { p ->
                val pCfg = configs.firstOrNull { it.providerId == p.id }
                FilterChip(
                  selected = selectedProvider == p,
                  onClick = { selectedProvider = p },
                  label = {
                    val mark = if (pCfg?.isDefault == true) "★ " else ""
                    Text("$mark${p.displayName}", maxLines = 1)
                  },
                  modifier = Modifier.weight(1f),
                )
              }
            }
          }
        }

        if (selectedProvider != AiProvider.LOCAL && selectedProvider != AiProvider.FIREBASE_AI) {
          OutlinedTextField(
            value = newApiKey,
            onValueChange = {
              newApiKey = it
              if (it.isNotBlank() && !setDefault) {
                setDefault = true
                setFallback = false
              }
            },
            label = {
              val maskNote = cfg?.keyMask?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
              Text(VuzStrings.t(language, "API Key (Keystore)$maskNote", "API Key$maskNote"))
            },
            supportingText = if (selectedProvider == AiProvider.GEMINI) {
              { Text("aistudio.google.com/apikey", style = MaterialTheme.typography.labelSmall, color = NeonCyan) }
            } else null,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
              IconButton(onClick = { showKey = !showKey }) {
                Icon(if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = "Toggle key")
              }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("byok_api_key_input"),
          )
        }

        if (selectedProvider == AiProvider.GEMINI) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = VuzStrings.t(language, "Model động từ Google API", "Live Gemini Models"),
              style = MaterialTheme.typography.labelMedium,
              color = NeonCyan,
            )
            OutlinedButton(
              onClick = { onFetchGeminiModels(newApiKey.takeIf { it.isNotBlank() }, baseUrl, true) },
              contentPadding = PaddingValues(horizontal = 10.dp),
              modifier = Modifier.heightIn(min = 40.dp).testTag("fetch_gemini_models_button"),
            ) {
              Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Tải danh sách model", "Fetch Models"), style = MaterialTheme.typography.labelSmall)
            }
          }

          when (geminiModelsState) {
            UiState.Loading -> {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = NeonCyan)
                Text(VuzStrings.t(language, "Đang tải từ v1beta/models...", "Fetching v1beta/models..."), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
              }
            }
            is UiState.Error -> {
              Text(geminiModelsState.message, style = MaterialTheme.typography.labelSmall, color = RoseDanger)
            }
            UiState.Empty -> {
              Text(
                VuzStrings.t(
                  language,
                  "Nhập Gemini API Key rồi nhấn 'Tải danh sách model' để lấy danh sách khả dụng thực tế.",
                  "Enter your Gemini API Key and tap Fetch Models to load live available models.",
                ),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
              )
            }
            is UiState.Content -> {
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                geminiModelsState.data.forEach { gm ->
                  FilterChip(
                    selected = model == gm.id,
                    onClick = { model = gm.id },
                    label = { Text(gm.id, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                  )
                }
              }
            }
          }
        }

        OutlinedTextField(
          value = model,
          onValueChange = { model = it },
          label = { Text(VuzStrings.t(language, "Model ID (nhập tay hoặc chọn ở trên)", "Model ID (manual override)")) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("byok_model_id_input"),
        )

        val presets = when (selectedProvider) {
          AiProvider.FIREBASE_AI -> listOf("gemini-3.8-flash", "gemini-3.5-flash-lite")
          AiProvider.GEMINI -> emptyList()
          AiProvider.OPENAI -> listOf("gpt-4o-mini", "gpt-4o")
          AiProvider.CLAUDE -> listOf("claude-3-5-sonnet-latest", "claude-3-5-haiku-latest")
          AiProvider.DEEPSEEK -> listOf("deepseek-chat", "deepseek-reasoner")
          AiProvider.CUSTOM_OPENAI -> listOf("gpt-4o-mini", "llama-3.3-70b-versatile")
          AiProvider.LOCAL -> listOf("llama3.2", "qwen2.5-coder")
        }
        if (presets.isNotEmpty()) {
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            presets.forEach { preset ->
              FilterChip(
                selected = model == preset,
                onClick = { model = preset },
                label = { Text(preset, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
              )
            }
          }
        }

        if (selectedProvider == AiProvider.CUSTOM_OPENAI || selectedProvider == AiProvider.LOCAL) {
          OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("Base URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
          Checkbox(
            checked = setDefault,
            onCheckedChange = {
              setDefault = it
              if (it) setFallback = false
            },
          )
          Text(VuzStrings.t(language, "Mặc định", "Default"), color = TextPrimary)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Checkbox(
            checked = setFallback,
            onCheckedChange = {
              setFallback = it
              if (it) setDefault = false
            },
          )
          Text(VuzStrings.t(language, "Dự phòng", "Fallback"), color = TextPrimary)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = { onTest(selectedProvider.id) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Kiểm tra", "Test"))
          }
          if (selectedProvider != AiProvider.LOCAL && selectedProvider != AiProvider.FIREBASE_AI && !cfg?.keyMask.isNullOrBlank()) {
            OutlinedButton(
              onClick = {
                onSave(selectedProvider, "", model, baseUrl, setDefault, setFallback)
                newApiKey = ""
              },
              colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseDanger),
              modifier = Modifier.heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Xóa Key", "Delete"))
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onSave(
            selectedProvider,
            if (newApiKey.isBlank()) null else newApiKey,
            model,
            baseUrl,
            setDefault,
            setFallback,
          )
          newApiKey = ""
          onDismiss()
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("byok_save_button"),
      ) {
        Text(VuzStrings.t(language, "Lưu", "Save"))
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.heightIn(min = 48.dp),
      ) {
        Text(VuzStrings.t(language, "Đóng", "Close"))
      }
    },
  )
}
