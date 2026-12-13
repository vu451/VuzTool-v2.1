package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.ai.GeminiModelInfo
import com.example.core.common.UiState
import com.example.data.local.AiConversationEntity
import com.example.data.local.AiKeyConfigEntity
import com.example.data.local.AiMessageEntity
import com.example.data.local.AiPromptPresetEntity
import com.example.data.model.AiProvider
import com.example.data.model.AppLanguage
import com.example.data.model.RiskLevel
import com.example.data.remote.AiDoctorReport
import com.example.data.remote.AiDoctorStepStatus
import com.example.tools.AiRiskAssessment
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import kotlinx.coroutines.delay

@Composable
internal fun AiErrorCard(
  language: AppLanguage,
  msg: AiMessageEntity,
  isSending: Boolean,
  onRetry: () -> Unit,
  onSwitchModel: () -> Unit,
  onCheckKey: () -> Unit,
  onRunAiDoctor: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val initialWait = remember(msg.id, msg.content, msg.errorCode) {
    if (msg.errorCode == 429) {
      Regex("""\((\d+)s\)""").find(msg.content)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 120) ?: 0
    } else {
      0
    }
  }
  var countdownSec by remember(msg.id, initialWait) { mutableIntStateOf(initialWait) }
  LaunchedEffect(msg.id, initialWait) {
    countdownSec = initialWait
    while (countdownSec > 0) {
      delay(1000L)
      countdownSec = (countdownSec - 1).coerceAtLeast(0)
    }
  }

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
          msg.errorCode == 429 && countdownSec > 0 -> "429 (${countdownSec}s)"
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
            enabled = !isSending && countdownSec == 0,
            colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
            contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_error_retry_button"),
          ) {
            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            val retryLabel = if (countdownSec > 0) {
              VuzStrings.t(language, "Chờ ${countdownSec}s", "Wait ${countdownSec}s")
            } else {
              VuzStrings.t(language, "Thử lại", "Retry")
            }
            Text(retryLabel, maxLines = 1, style = MaterialTheme.typography.labelSmall)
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
      OutlinedButton(
        onClick = onRunAiDoctor,
        contentPadding = PaddingValues(horizontal = 10.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai_error_doctor_button"),
      ) {
        Icon(Icons.Filled.HealthAndSafety, contentDescription = null, modifier = Modifier.size(16.dp), tint = NeonCyan)
        Spacer(Modifier.width(6.dp))
        Text(VuzStrings.t(language, "Chạy AI Doctor chẩn đoán", "Run AI Doctor Diagnostics"), style = MaterialTheme.typography.labelSmall, color = NeonCyan)
      }
    }
  }
}

@Composable
internal fun AiRiskConfirmDialog(
  language: AppLanguage,
  promptMsg: String,
  assessment: AiRiskAssessment,
  twoStepChecked: Boolean,
  onTwoStepChange: (Boolean) -> Unit,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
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
            Checkbox(checked = twoStepChecked, onCheckedChange = onTwoStepChange)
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
          onClick = onConfirm,
          enabled = !assessment.requiresTwoStepConfirmation || twoStepChecked,
        ) {
          Text(VuzStrings.t(language, "Tiếp tục", "Proceed"))
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(VuzStrings.t(language, "Đóng", "Cancel"))
      }
    },
  )
}

@Composable
internal fun AiConversationsDialog(
  language: AppLanguage,
  conversations: List<AiConversationEntity>,
  activeConversationId: Long,
  onSelect: (Long) -> Unit,
  onCreate: (String) -> Unit,
  onRename: (Long, String) -> Unit,
  onTogglePin: (AiConversationEntity) -> Unit,
  onDelete: (Long) -> Unit,
  onDismiss: () -> Unit,
) {
  var searchQuery by remember { mutableStateOf("") }
  var renamingTarget by remember { mutableStateOf<AiConversationEntity?>(null) }
  var renameText by remember { mutableStateOf("") }

  val filtered = remember(conversations, searchQuery) {
    if (searchQuery.isBlank()) conversations
    else conversations.filter { it.title.contains(searchQuery, ignoreCase = true) }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(VuzStrings.t(language, "Lịch sử hội thoại", "Conversations"), color = TextPrimary)
        FilledTonalButton(
          onClick = {
            onCreate(VuzStrings.t(language, "Cuộc trò chuyện mới", "New Chat"))
            onDismiss()
          },
          contentPadding = PaddingValues(horizontal = 10.dp),
          modifier = Modifier.heightIn(min = 40.dp).testTag("ai_new_chat_button"),
        ) {
          Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(VuzStrings.t(language, "Mới", "New"), style = MaterialTheme.typography.labelSmall)
        }
      }
    },
    text = {
      Column(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          placeholder = { Text(VuzStrings.t(language, "Tìm cuộc trò chuyện...", "Search chats...")) },
          leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f, fill = false)) {
          items(filtered, key = { it.id }) { conv ->
            val selected = conv.id == activeConversationId
            Surface(
              onClick = {
                onSelect(conv.id)
                onDismiss()
              },
              color = if (selected) ElectricPurple.copy(alpha = 0.2f) else ObsidianBg,
              shape = RoundedCornerShape(10.dp),
              border = BorderStroke(1.dp, if (selected) NeonCyan else SurfaceBorder),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = conv.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) NeonCyan else TextPrimary,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                  )
                }
                IconButton(onClick = { onTogglePin(conv) }, modifier = Modifier.size(36.dp)) {
                  Icon(
                    imageVector = Icons.Filled.PushPin,
                    contentDescription = "Pin",
                    tint = if (conv.pinned) AmberWarning else TextMuted,
                    modifier = Modifier.size(16.dp),
                  )
                }
                IconButton(
                  onClick = {
                    renamingTarget = conv
                    renameText = conv.title
                  },
                  modifier = Modifier.size(36.dp),
                ) {
                  Icon(Icons.Filled.Edit, contentDescription = "Rename", tint = TextSecondary, modifier = Modifier.size(16.dp))
                }
                if (conversations.size > 1) {
                  IconButton(onClick = { onDelete(conv.id) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete", tint = RoseDanger, modifier = Modifier.size(16.dp))
                  }
                }
              }
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) { Text(VuzStrings.t(language, "Đóng", "Close")) }
    },
  )

  renamingTarget?.let { target ->
    AlertDialog(
      onDismissRequest = { renamingTarget = null },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Đổi tên đoạn chat", "Rename Conversation"), color = TextPrimary) },
      text = {
        OutlinedTextField(
          value = renameText,
          onValueChange = { renameText = it },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        Button(
          onClick = {
            onRename(target.id, renameText)
            renamingTarget = null
          },
          enabled = renameText.isNotBlank(),
        ) {
          Text(VuzStrings.t(language, "Lưu", "Save"))
        }
      },
      dismissButton = {
        TextButton(onClick = { renamingTarget = null }) { Text(VuzStrings.t(language, "Hủy", "Cancel")) }
      },
    )
  }
}

@Composable
internal fun CustomPromptPresetDialog(
  language: AppLanguage,
  presets: List<AiPromptPresetEntity>,
  onSavePreset: (nameVi: String, nameEn: String, systemPrompt: String) -> Unit,
  onDeletePreset: (Long) -> Unit,
  onDismiss: () -> Unit,
) {
  var name by remember { mutableStateOf("") }
  var prompt by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = { Text(VuzStrings.t(language, "Vai trò & System Prompt", "System Prompt Presets"), color = TextPrimary) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text(VuzStrings.t(language, "Tên preset (vd: Chuyên gia SQL)", "Preset name")) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = prompt,
          onValueChange = { prompt = it },
          label = { Text(VuzStrings.t(language, "Chỉ dẫn hệ thống (System Prompt)", "System instruction")) },
          minLines = 3,
          maxLines = 5,
          modifier = Modifier.fillMaxWidth(),
        )
        val customPresets = presets.filter { it.isCustom }
        if (customPresets.isNotEmpty()) {
          HorizontalDivider(color = SurfaceBorder)
          Text(
            VuzStrings.t(language, "Preset đã tạo:", "Your custom presets:"),
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
          customPresets.forEach { p ->
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
              Text(
                text = if (language == AppLanguage.VI) p.nameVi else p.nameEn,
                style = MaterialTheme.typography.bodySmall,
                color = NeonCyan,
                modifier = Modifier.weight(1f),
              )
              IconButton(onClick = { onDeletePreset(p.id) }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete preset", tint = RoseDanger, modifier = Modifier.size(16.dp))
              }
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onSavePreset(name.trim(), name.trim(), prompt.trim())
          onDismiss()
        },
        enabled = name.isNotBlank() && prompt.isNotBlank(),
      ) {
        Text(VuzStrings.t(language, "Thêm Preset", "Save Preset"))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(VuzStrings.t(language, "Đóng", "Close")) }
    },
  )
}

@Composable
internal fun ByokSettingsDialog(
  language: AppLanguage,
  configs: List<AiKeyConfigEntity>,
  initialProvider: AiProvider = AiProvider.FIREBASE_AI,
  aiAdvancedMode: Boolean,
  onSetAiAdvancedMode: (Boolean) -> Unit,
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
        onSuggestDefaultGeminiModel(list)?.let { suggested -> model = suggested }
      }
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = { Text(VuzStrings.t(language, "Nhà cung cấp AI & BYOK", "AI Providers & BYOK"), color = TextPrimary) },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 490.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Surface(
          color = ObsidianBg,
          shape = RoundedCornerShape(10.dp),
          border = BorderStroke(1.dp, SurfaceBorder),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                VuzStrings.t(language, "Chế độ AI Nâng cao", "AI Advanced Mode"),
                style = MaterialTheme.typography.labelMedium,
                color = NeonCyan,
              )
              Text(
                VuzStrings.t(language, "Hiện tab Terminal & Agent gọi công cụ", "Show Terminal & Tool-calling Agent tabs"),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
              )
            }
            Switch(
              checked = aiAdvancedMode,
              onCheckedChange = onSetAiAdvancedMode,
              modifier = Modifier.testTag("ai_advanced_mode_switch"),
            )
          }
        }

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
              { Text("aistudio.google.com/apikey • BYOK không giới hạn lượt", style = MaterialTheme.typography.labelSmall, color = NeonCyan) }
            } else {
              { Text(VuzStrings.t(language, "Lưu mã hóa phần cứng (AES-GCM Keystore)", "Hardware-encrypted AES-GCM Keystore"), style = MaterialTheme.typography.labelSmall, color = TextSecondary) }
            },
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
            is UiState.Error -> Text(geminiModelsState.message, style = MaterialTheme.typography.labelSmall, color = RoseDanger)
            UiState.Empty -> Text(
              VuzStrings.t(
                language,
                "Nhập Gemini API Key rồi nhấn 'Tải danh sách model' để lấy danh sách khả dụng thực tế.",
                "Enter your Gemini API Key and tap Fetch Models to load live available models.",
              ),
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
            )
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

        if (selectedProvider == AiProvider.CUSTOM_OPENAI || selectedProvider == AiProvider.LOCAL) {
          val urlPresets = if (selectedProvider == AiProvider.CUSTOM_OPENAI) {
            listOf(
              "9Router (Vuz Kit)" to "http://127.0.0.1:20128/v1",
              "OpenRouter" to "https://openrouter.ai/api/v1",
              "Groq" to "https://api.groq.com/openai/v1",
              "OpenAI" to "https://api.openai.com/v1",
            )
          } else {
            listOf(
              "9Router (Vuz Kit)" to "http://127.0.0.1:20128/v1",
              "Ollama" to "http://127.0.0.1:11434/v1",
              "LM Studio" to "http://127.0.0.1:1234/v1",
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            urlPresets.forEach { (label, presetUrl) ->
              FilterChip(
                selected = baseUrl.trimEnd('/') == presetUrl,
                onClick = { baseUrl = presetUrl },
                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
              )
            }
          }
          OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("Base URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }

        OutlinedTextField(
          value = model,
          onValueChange = { model = it },
          label = { Text(VuzStrings.t(language, "Model ID (nhập tay hoặc chọn ở trên)", "Model ID (manual override)")) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("byok_model_id_input"),
        )

        val presets = when (selectedProvider) {
          AiProvider.FIREBASE_AI -> listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-argon")
          AiProvider.GEMINI -> emptyList()
          AiProvider.OPENAI -> listOf("gpt-4o-mini", "gpt-4o")
          AiProvider.CLAUDE -> listOf("claude-3-5-sonnet-latest", "claude-3-5-haiku-latest")
          AiProvider.DEEPSEEK -> listOf("deepseek-chat", "deepseek-reasoner")
          AiProvider.CUSTOM_OPENAI -> listOf("auto-code", "llama-3.3-70b-versatile", "openai/gpt-4o-mini", "deepseek/deepseek-chat")
          AiProvider.LOCAL -> listOf("auto-code", "llama3.2", "qwen2.5-coder")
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

@Composable
internal fun AiDoctorDialog(
  language: AppLanguage,
  isRunning: Boolean,
  report: AiDoctorReport?,
  onRerun: () -> Unit,
  onSwitchByok: () -> Unit,
  onSwitchNineRouter: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    icon = { Icon(Icons.Filled.HealthAndSafety, contentDescription = null, tint = NeonCyan) },
    title = {
      Text(
        VuzStrings.t(language, "AI Doctor • Chẩn đoán 6 bước", "AI Doctor • 6-Step Diagnostics"),
        color = TextPrimary,
      )
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (isRunning && report == null) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = NeonCyan)
            Text(
              VuzStrings.t(language, "Đang kiểm tra mạng, App Check, 9Router và gọi thử AI...", "Checking network, App Check, 9Router and live probe..."),
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
          }
        }
        if (isRunning && report != null) {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonCyan)
        }
        report?.let { r ->
          r.items.forEach { item ->
            val accent = when (item.status) {
              AiDoctorStepStatus.PASS -> EmeraldSuccess
              AiDoctorStepStatus.WARN -> AmberWarning
              AiDoctorStepStatus.FAIL -> RoseDanger
            }
            val statusIcon = when (item.status) {
              AiDoctorStepStatus.PASS -> Icons.Filled.CheckCircle
              AiDoctorStepStatus.WARN -> Icons.Filled.Warning
              AiDoctorStepStatus.FAIL -> Icons.Filled.Error
            }
            Surface(
              color = ObsidianBg,
              shape = RoundedCornerShape(10.dp),
              border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  Icon(statusIcon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                  Text(
                    text = if (language == AppLanguage.VI) item.titleVi else item.titleEn,
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                  )
                }
                Text(
                  text = if (language == AppLanguage.VI) item.detailVi else item.detailEn,
                  style = MaterialTheme.typography.bodySmall,
                  color = TextPrimary,
                )
                val hint = if (language == AppLanguage.VI) item.fixHintVi else item.fixHintEn
                if (hint.isNotBlank()) {
                  Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                  )
                }
              }
            }
          }

          Surface(
            color = NeonCyan.copy(alpha = 0.10f),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = if (language == AppLanguage.VI) r.recommendedActionVi else r.recommendedActionEn,
              style = MaterialTheme.typography.bodySmall,
              color = TextPrimary,
              modifier = Modifier.padding(10.dp),
            )
          }

          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = onSwitchByok,
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_doctor_switch_byok"),
              contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
              Text(VuzStrings.t(language, "Dùng BYOK", "Use BYOK"), style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(
              onClick = onSwitchNineRouter,
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_doctor_switch_9router"),
              contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
              Text("9Router", style = MaterialTheme.typography.labelSmall)
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = onRerun,
        enabled = !isRunning,
        modifier = Modifier.heightIn(min = 48.dp).testTag("ai_doctor_rerun_button"),
      ) {
        Text(VuzStrings.t(language, "Kiểm tra lại", "Re-run"))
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

