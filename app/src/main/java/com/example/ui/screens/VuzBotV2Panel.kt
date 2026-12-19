package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AppLanguage
import com.example.tools.*
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import kotlinx.coroutines.launch

/**
 * In-app VuzBot v2.0 Control Center integrated inside the Bot tab:
 * - Live Gateway /metrics status (version, schema v2, channels, RAG docs, plugins, AI usage)
 * - 7-Channel & AI Provider config.json (v2) generator strictly using @vault: secret references
 * - Prompt-Injection Shield scanner (mirrors Python vuzbot/security/injection.py)
 * - 5-field Cron scheduler expression validator with quick presets
 * - Termux v2 CLI command cheat sheet
 */
@Composable
fun VuzBotV2Panel(
  language: AppLanguage,
  gatewayUrl: String,
  onAuditAction: (String, String, String) -> Unit = { _, _, _ -> },
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var selectedChannels by remember { mutableStateOf(setOf("telegram", "zalo", "webchat")) }
  var selectedProvider by rememberSaveable { mutableStateOf("openai_compatible") }
  var enableTools by rememberSaveable { mutableStateOf(false) }
  var showConfigPreview by rememberSaveable { mutableStateOf(false) }
  var statusNote by remember { mutableStateOf<String?>(null) }

  var polling by remember { mutableStateOf(false) }
  var liveStatus by remember { mutableStateOf<VuzBotLiveStatus?>(null) }

  var scanInput by rememberSaveable { mutableStateOf("") }
  var scanReport by remember { mutableStateOf<InjectionScanReport?>(null) }

  var cronInput by rememberSaveable { mutableStateOf("*/15 * * * *") }
  val cronResult = remember(cronInput) { VuzBotV2Engine.validateCron(cronInput) }

  val generatedConfig = remember(selectedChannels, selectedProvider, enableTools) {
    VuzBotV2Engine.buildVuzBotV2ConfigJson(
      VuzBotV2ConfigOptions(
        channels = selectedChannels,
        providerType = selectedProvider,
        enableTools = enableTools,
      ),
    )
  }

  fun copyText(label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    statusNote = VuzStrings.t(language, "Đã sao chép $label.", "Copied $label.")
  }

  CyberCard(accentColor = NeonCyan) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f),
      ) {
        Icon(Icons.Filled.Hub, contentDescription = null, tint = NeonCyan)
        Text(
          VuzStrings.t(language, "VuzBot v2 Control Center", "VuzBot v2 Control Center"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
        )
      }
      NeonBadge("SCHEMA v2", EmeraldSuccess)
    }

    Spacer(Modifier.height(4.dp))
    Text(
      VuzStrings.t(
        language,
        "Điều phối 7 kênh, AI Router đa nhà cung cấp (@vault:), RAG offline FTS5, Cron, Plugin Ed25519 và lá chắn Prompt-Injection.",
        "Manage 7 channels, multi-provider AI Router (@vault:), offline FTS5 RAG, Cron, signed plugins, and Prompt-Injection Shield.",
      ),
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )

    Spacer(Modifier.height(10.dp))
    FilledTonalButton(
      onClick = {
        scope.launch {
          polling = true
          val st = VuzBotV2Engine.fetchLiveMetrics(gatewayUrl)
          liveStatus = st
          onAuditAction("vuzbot_v2_metrics", "ok=${st.ok} v=${st.version}", if (st.ok) "INFO" else "WARN")
          polling = false
        }
      },
      enabled = !polling,
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("vuzbot_v2_poll_metrics_btn"),
    ) {
      if (polling) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
      } else {
        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
      }
      Spacer(Modifier.width(6.dp))
      Text(VuzStrings.t(language, "Kiểm tra Gateway v2 trực tiếp (/metrics)", "Poll Live Gateway (/metrics)"))
    }

    liveStatus?.let { st ->
      Spacer(Modifier.height(8.dp))
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, (if (st.ok) EmeraldSuccess else AmberWarning).copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth().testTag("vuzbot_v2_metrics_card"),
      ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          if (st.ok) {
            Text(
              "ONLINE • v${st.version} (schema v${st.schemaVersion}) • ${st.uptimeSec}s",
              style = MaterialTheme.typography.labelMedium,
              color = EmeraldSuccess,
              fontWeight = FontWeight.Bold,
            )
            Text(
              "Kênh: ${st.channels.ifEmpty { listOf("(none)") }.joinToString(", ")} • RAG: ${st.ragDocs} • Plugins: ${st.pluginsLoaded}",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            Text(
              "AI hôm nay: ${st.tokensToday} tokens • $${String.format("%.4f", st.costTodayUsd)}",
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
              color = NeonCyan,
            )
          } else {
            Text(
              VuzStrings.t(
                language,
                "Chưa thấy Gateway đang chạy (${st.error}). Chạy 'vuzbot start' trong Termux.",
                "Gateway unreachable (${st.error}). Run 'vuzbot start' in Termux.",
              ),
              style = MaterialTheme.typography.bodySmall,
              color = AmberWarning,
            )
          }
        }
      }
    }

    Spacer(Modifier.height(12.dp))
    Text(
      VuzStrings.t(language, "1. Chọn kênh hoạt động (7 kênh)", "1. Active Channels (7 channels)"),
      style = MaterialTheme.typography.labelLarge,
      color = TextPrimary,
    )
    Spacer(Modifier.height(4.dp))
    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      VuzBotV2Engine.ALL_CHANNELS.forEach { (id, label) ->
        val selected = id in selectedChannels
        FilterChip(
          selected = selected,
          onClick = {
            selectedChannels = if (selected) selectedChannels - id else selectedChannels + id
          },
          label = { Text(label, maxLines = 1) },
          modifier = Modifier.heightIn(min = 48.dp).testTag("vuzbot_v2_ch_$id"),
        )
      }
    }

    Spacer(Modifier.height(10.dp))
    Text(
      VuzStrings.t(language, "2. AI Provider mặc định", "2. Primary AI Provider"),
      style = MaterialTheme.typography.labelLarge,
      color = TextPrimary,
    )
    Spacer(Modifier.height(4.dp))
    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      VuzBotV2Engine.AI_PROVIDERS.forEach { (id, label, _) ->
        FilterChip(
          selected = selectedProvider == id,
          onClick = { selectedProvider = id },
          label = { Text(label, maxLines = 1) },
          modifier = Modifier.heightIn(min = 48.dp).testTag("vuzbot_v2_ai_$id"),
        )
      }
    }

    Spacer(Modifier.height(8.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        VuzStrings.t(language, "Bật công cụ allowlist (tools.enabled)", "Enable allowlisted tools"),
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
        modifier = Modifier.weight(1f),
      )
      Switch(
        checked = enableTools,
        onCheckedChange = { enableTools = it },
        modifier = Modifier.testTag("vuzbot_v2_tools_switch"),
      )
    }

    Spacer(Modifier.height(8.dp))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(
        onClick = { copyText("config.json v2", generatedConfig) },
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuzbot_v2_copy_cfg_btn"),
      ) {
        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(VuzStrings.t(language, "Chép config v2", "Copy v2 Config"), maxLines = 1)
      }
      OutlinedButton(
        onClick = { showConfigPreview = !showConfigPreview },
        modifier = Modifier.heightIn(min = 48.dp).testTag("vuzbot_v2_toggle_cfg_btn"),
      ) {
        Text(if (showConfigPreview) VuzStrings.t(language, "Ẩn", "Hide") else VuzStrings.t(language, "Xem JSON", "Preview"))
      }
    }

    AnimatedVisibility(visible = showConfigPreview) {
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
      ) {
        Text(
          generatedConfig,
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
          color = TextSecondary,
          modifier = Modifier.padding(10.dp),
        )
      }
    }

    Spacer(Modifier.height(14.dp))
    HorizontalDivider(color = SurfaceElevated)
    Spacer(Modifier.height(10.dp))

    // Prompt-Injection Shield checker
    Text(
      VuzStrings.t(language, "3. Lá chắn Prompt-Injection", "3. Prompt-Injection Shield"),
      style = MaterialTheme.typography.labelLarge,
      color = TextPrimary,
    )
    Spacer(Modifier.height(4.dp))
    OutlinedTextField(
      value = scanInput,
      onValueChange = { scanInput = it },
      label = { Text(VuzStrings.t(language, "Dán văn bản web/email/log cần kiểm tra", "Paste untrusted web/email/log text")) },
      minLines = 2,
      maxLines = 3,
      modifier = Modifier.fillMaxWidth().testTag("vuzbot_v2_scan_input"),
    )
    Spacer(Modifier.height(6.dp))
    FilledTonalButton(
      onClick = {
        val rep = VuzBotV2Engine.scanPromptInjection(scanInput)
        scanReport = rep
        onAuditAction("vuzbot_v2_injection_scan", "level=${rep.level} score=${rep.score}", if (rep.safeForAi) "INFO" else "WARN")
      },
      enabled = scanInput.isNotBlank(),
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("vuzbot_v2_scan_btn"),
    ) {
      Icon(Icons.Filled.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(6.dp))
      Text(VuzStrings.t(language, "Quét an toàn trước khi đưa cho AI", "Scan Before Sending to AI"))
    }
    scanReport?.let { rep ->
      val badgeColor = when (rep.level) {
        "HIGH" -> RoseDanger
        "MEDIUM" -> AmberWarning
        "LOW" -> NeonCyan
        else -> EmeraldSuccess
      }
      Spacer(Modifier.height(6.dp))
      Surface(
        color = badgeColor.copy(alpha = 0.12f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().testTag("vuzbot_v2_scan_result"),
      ) {
        Row(
          modifier = Modifier.padding(10.dp).fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            if (rep.signals.isEmpty()) {
              VuzStrings.t(language, "An toàn — không thấy tín hiệu tấn công lệnh.", "Safe — no prompt-injection signals detected.")
            } else {
              "Tín hiệu: ${rep.signals.joinToString(", ")}"
            },
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
            modifier = Modifier.weight(1f),
          )
          NeonBadge("${rep.level} ${rep.score}", badgeColor)
        }
      }
    }

    Spacer(Modifier.height(14.dp))
    HorizontalDivider(color = SurfaceElevated)
    Spacer(Modifier.height(10.dp))

    // Cron validator
    Text(
      VuzStrings.t(language, "4. Kiểm tra lịch Cron (5 trường)", "4. Cron Expression Validator"),
      style = MaterialTheme.typography.labelLarge,
      color = TextPrimary,
    )
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
      listOf("*/15 * * * *", "0 8 * * *", "0 9 * * 1-5").forEach { preset ->
        AssistChip(
          onClick = { cronInput = preset },
          label = { Text(preset) },
          modifier = Modifier.heightIn(min = 48.dp),
        )
      }
    }
    OutlinedTextField(
      value = cronInput,
      onValueChange = { cronInput = it },
      label = { Text("phút giờ ngày tháng thứ") },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().testTag("vuzbot_v2_cron_input"),
    )
    Spacer(Modifier.height(4.dp))
    Text(
      cronResult.summary,
      style = MaterialTheme.typography.labelSmall,
      color = if (cronResult.valid) EmeraldSuccess else RoseDanger,
    )

    Spacer(Modifier.height(10.dp))
    OutlinedButton(
      onClick = {
        copyText(
          "Lệnh Termux v2",
          "python3 vuzbot.py init\npython3 vuzbot.py vault set telegram_token\npython3 vuzbot.py audit verify\npython3 vuzbot.py tui",
        )
      },
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("vuzbot_v2_copy_cli_btn"),
    ) {
      Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(6.dp))
      Text(VuzStrings.t(language, "Sao chép lệnh chạy VuzBot v2 trên Termux", "Copy Termux v2 CLI Commands"))
    }

    statusNote?.let { msg ->
      Spacer(Modifier.height(6.dp))
      Text(msg, style = MaterialTheme.typography.labelSmall, color = EmeraldSuccess)
    }
  }
}
