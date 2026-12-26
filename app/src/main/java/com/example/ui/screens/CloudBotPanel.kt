package com.example.ui.screens

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.core.security.CloudBotConfig
import com.example.core.security.NotifyChannel
import com.example.data.model.AppLanguage
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatEpochDdMmYyyy(epochSec: Long): String {
  if (epochSec <= 0L) return ""
  val fmt = SimpleDateFormat("dd/MM/yyyy", Locale.US)
  return fmt.format(Date(epochSec * 1000L))
}

/**
 * Unified **Vz Cloud Bot** panel (Cloudflare Worker v2, HTTPS-only, 8-digit pairing code)
 * supporting both `scope:"pro"` (Pro unlock & Bot Shop bridge) and `scope:"full"` (AI chat & alerts).
 */
@Composable
fun CloudBotPanel(
  language: AppLanguage,
  onAuditAction: (String, String, String) -> Unit = { _, _, _ -> },
) {
  val context = LocalContext.current
  val app = context.applicationContext as Application
  val vm: CloudBotViewModel = viewModel(
    factory = object : ViewModelProvider.AndroidViewModelFactory(app) {},
  )
  val state by vm.state.collectAsStateWithLifecycle()

  var showAskAi by remember { mutableStateOf(false) }
  var showUnpairConfirm by remember { mutableStateOf(false) }
  var showGuide by remember { mutableStateOf(false) }

  val isProScope = state.summary.isProScopeOnly
  val proActive = state.summary.proActive
  val proDateLabel = remember(state.summary.proUntilEpochSec) {
    formatEpochDdMmYyyy(state.summary.proUntilEpochSec)
  }

  CyberCard(accentColor = ElectricPurple) {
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
        Icon(Icons.Filled.Cloud, contentDescription = null, tint = NeonCyan)
        Column {
          Text(
            VuzStrings.t(language, "Vz Cloud Bot & Pro", "Vz Cloud Bot & Pro"),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
          )
          Text(
            VuzStrings.t(
              language,
              "HTTPS · mã 8 số · độc lập với Termux 8765",
              "HTTPS · 8-digit code · independent from Termux 8765",
            ),
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
          )
        }
      }
      NeonBadge(
        if (state.summary.isPaired) {
          if (proActive) "👑 PRO" else VuzStrings.t(language, "Đã ghép", "Paired")
        } else {
          VuzStrings.t(language, "Chưa ghép", "Unpaired")
        },
        if (proActive) AmberWarning else if (state.summary.isPaired) EmeraldSuccess else TextMuted,
      )
    }

    Spacer(Modifier.height(8.dp))

    if (!state.summary.isPaired) {
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          stringResource(R.string.cloud_pro_steps_guide),
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
          modifier = Modifier.padding(10.dp),
        )
      }
      Spacer(Modifier.height(8.dp))

      OutlinedTextField(
        value = state.baseUrlInput,
        onValueChange = vm::onBaseUrlChange,
        label = { Text(VuzStrings.t(language, "Cloud Base URL (chỉ https://)", "Cloud Base URL (https:// only)")) },
        placeholder = { Text("https://vz-bot.xxx.workers.dev") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth().testTag("cloud_bot_url_input"),
      )

      Spacer(Modifier.height(6.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
          value = state.pairingCodeInput,
          onValueChange = vm::onPairingCodeChange,
          label = { Text(VuzStrings.t(language, "Mã ghép đôi", "Pairing code")) },
          placeholder = { Text("1234-5678") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
          modifier = Modifier.weight(1f).testTag("cloud_bot_code_input"),
        )
        OutlinedTextField(
          value = state.deviceNameInput,
          onValueChange = vm::onDeviceNameChange,
          label = { Text(VuzStrings.t(language, "Tên thiết bị", "Device name")) },
          singleLine = true,
          modifier = Modifier.weight(1f).testTag("cloud_bot_device_input"),
        )
      }

      Spacer(Modifier.height(6.dp))
      OutlinedTextField(
        value = state.botUsernameInput,
        onValueChange = vm::onBotUsernameChange,
        label = { Text(stringResource(R.string.cloud_pro_bot_username_label)) },
        placeholder = { Text("my_vuz_bot") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("cloud_bot_username_input"),
      )

      Spacer(Modifier.height(8.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Button(
          onClick = { vm.claimPairing(onAuditAction) },
          enabled = !state.busy,
          modifier = Modifier.weight(1.5f).heightIn(min = 48.dp).testTag("cloud_bot_pair_btn"),
        ) {
          Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.cloud_pro_activate_cta), maxLines = 1)
        }
        OutlinedButton(
          onClick = vm::checkHealth,
          enabled = !state.busy,
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cloud_bot_health_btn"),
        ) {
          Text(VuzStrings.t(language, "Kiểm tra", "Check"), maxLines = 1)
        }
      }
    } else {
      // Paired Pro + Device card
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (proActive) AmberWarning.copy(alpha = 0.6f) else EmeraldSuccess.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
              if (proActive && proDateLabel.isNotBlank()) {
                "👑 ${stringResource(R.string.cloud_pro_badge_active, proDateLabel)}"
              } else {
                stringResource(R.string.cloud_pro_badge_inactive)
              },
              style = MaterialTheme.typography.titleSmall,
              color = if (proActive) AmberWarning else TextSecondary,
              fontWeight = FontWeight.Bold,
            )
            NeonBadge(if (isProScope) "PRO ONLY" else "FULL", if (isProScope) AmberWarning else NeonCyan)
          }

          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
              "${state.summary.deviceName.ifBlank { "Thiết bị" }} [${state.summary.deviceId.ifBlank { "---" }}]",
              style = MaterialTheme.typography.labelMedium,
              color = TextPrimary,
            )
            Text(
              state.summary.tokenMask.ifBlank { "vz_••••" },
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
              color = TextMuted,
            )
          }

          if (isProScope) {
            Text(
              stringResource(R.string.cloud_pro_scope_only_note),
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted,
            )
          } else {
            Text(
              "Model: ${state.summary.model.ifBlank { "openrouter/free" }}",
              style = MaterialTheme.typography.labelSmall,
              color = NeonCyan,
            )
            val used = state.summary.quotaUsed
            val limit = state.summary.quotaLimit.coerceAtLeast(1)
            val remaining = (limit - used).coerceAtLeast(0)
            Text(
              VuzStrings.t(language, "Hạn mức AI hôm nay: $used/$limit (còn $remaining)", "AI quota today: $used/$limit ($remaining left)"),
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
            )
            LinearProgressIndicator(
              progress = { (used.toFloat() / limit.toFloat()).coerceIn(0f, 1f) },
              modifier = Modifier.fillMaxWidth().height(6.dp),
              color = if (remaining <= 5) AmberWarning else ElectricPurple,
              trackColor = SurfaceBorder,
            )
          }
        }
      }

      Spacer(Modifier.height(8.dp))
      if (!isProScope) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
          Button(
            onClick = { showAskAi = !showAskAi },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cloud_bot_toggle_ai_btn"),
          ) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Hỏi AI", "Ask AI"), maxLines = 1)
          }
          FilledTonalButton(
            onClick = { vm.sendTestNotify(onAuditAction) },
            enabled = !state.busy,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cloud_bot_notify_test_btn"),
          ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Gửi thử", "Test"), maxLines = 1)
          }
        }
        Spacer(Modifier.height(6.dp))
      }

      // Only show "Mở bot để mua" when server reports shop=true AND user configured bot username.
      val cleanBotUser = CloudBotConfig.sanitizeBotUsername(state.summary.botUsername)
      if (state.summary.proShopEnabled && cleanBotUser.isNotBlank()) {
        FilledTonalButton(
          onClick = {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/$cleanBotUser"))
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
          },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("cloud_pro_open_shop_btn"),
        ) {
          Icon(Icons.Filled.ShoppingBag, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.cloud_pro_open_bot_shop), maxLines = 1)
        }
        Spacer(Modifier.height(6.dp))
      }

      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
          onClick = vm::refreshMe,
          enabled = !state.busy,
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cloud_bot_refresh_btn"),
        ) {
          Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(stringResource(R.string.cloud_pro_refresh_status), maxLines = 1)
        }
        OutlinedButton(
          onClick = { showUnpairConfirm = true },
          enabled = !state.busy,
          modifier = Modifier.weight(0.8f).heightIn(min = 48.dp).testTag("cloud_bot_unpair_btn"),
        ) {
          Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp), tint = RoseDanger)
          Spacer(Modifier.width(4.dp))
          Text(stringResource(R.string.cloud_pro_unpair), maxLines = 1, color = RoseDanger)
        }
      }
    }

    // Unified Notification Channel Router selector (only relevant when not pro-only scope)
    if (!state.summary.isPaired || !isProScope) {
      Spacer(Modifier.height(8.dp))
      Text(
        VuzStrings.t(language, "Kênh gửi cảnh báo tự động (chẩn đoán & OTA)", "Auto alert routing (diagnostics & OTA)"),
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
      )
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        NotifyChannel.entries.forEach { ch ->
          FilterChip(
            selected = state.summary.notifyChannel == ch,
            onClick = { vm.setNotifyChannel(ch, onAuditAction) },
            label = { Text(if (language == AppLanguage.VI) ch.labelVi else ch.labelEn, maxLines = 1) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("notify_channel_${ch.name.lowercase()}"),
          )
        }
      }
    }

    if (state.busy) {
      Spacer(Modifier.height(6.dp))
      LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ElectricPurple)
    }

    if (state.message.isNotBlank()) {
      Spacer(Modifier.height(6.dp))
      Text(
        state.message,
        style = MaterialTheme.typography.labelSmall,
        color = if (state.messageIsError) RoseDanger else EmeraldSuccess,
      )
    }

    // Embedded Hỏi AI Chat Section (only for scope:"full")
    if (state.summary.isPaired && !isProScope && showAskAi) {
      Spacer(Modifier.height(10.dp))
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, ElectricPurple.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().testTag("cloud_bot_ai_chat_card"),
      ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            val left = (state.summary.quotaLimit - state.summary.quotaUsed).coerceAtLeast(0)
            Text(
              VuzStrings.t(language, "Hỏi AI (còn $left lượt hôm nay)", "Ask AI ($left left today)"),
              style = MaterialTheme.typography.labelLarge,
              color = ElectricPurple,
              fontWeight = FontWeight.Bold,
            )
            if (state.chatMessages.isNotEmpty()) {
              TextButton(onClick = vm::clearChat, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(VuzStrings.t(language, "Xóa chat", "Clear"))
              }
            }
          }

          if (state.chatMessages.isEmpty()) {
            Text(
              VuzStrings.t(language, "Nhập câu hỏi bên dưới để trò chuyện với Vz Cloud AI.", "Type a question below to chat with Vz Cloud AI."),
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted,
            )
          } else {
            state.chatMessages.takeLast(8).forEach { msg ->
              Surface(
                color = when {
                  msg.isUser -> ElectricPurple.copy(alpha = 0.22f)
                  msg.isError -> RoseDanger.copy(alpha = 0.14f)
                  else -> SurfaceBorder.copy(alpha = 0.45f)
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text(
                  "${if (msg.isUser) "Bạn: " else "AI: "}${msg.text}",
                  style = MaterialTheme.typography.bodySmall,
                  color = if (msg.isError) RoseDanger else TextPrimary,
                  modifier = Modifier.padding(8.dp),
                )
              }
            }
          }

          if (state.askingAi) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonCyan)
          }

          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
              value = state.chatInput,
              onValueChange = vm::onChatInputChange,
              placeholder = { Text(VuzStrings.t(language, "Hỏi gì đó...", "Ask something...")) },
              singleLine = false,
              maxLines = 3,
              enabled = !state.askingAi,
              modifier = Modifier.weight(1f).testTag("cloud_bot_ai_input"),
            )
            FilledTonalIconButton(
              onClick = { vm.sendAskAi(onAuditAction) },
              enabled = !state.askingAi && state.chatInput.isNotBlank(),
              modifier = Modifier.size(48.dp).testTag("cloud_bot_ai_send_btn"),
            ) {
              Icon(Icons.AutoMirrored.Filled.Send, contentDescription = VuzStrings.t(language, "Gửi câu hỏi AI", "Send AI prompt"))
            }
          }
        }
      }
    }

    if (showGuide) {
      Spacer(Modifier.height(8.dp))
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          stringResource(R.string.cloud_pro_steps_guide),
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
          modifier = Modifier.padding(10.dp),
        )
      }
    }
  }

  if (showUnpairConfirm) {
    AlertDialog(
      onDismissRequest = { showUnpairConfirm = false },
      title = { Text(stringResource(R.string.cloud_pro_unpair)) },
      text = {
        Text(
          VuzStrings.t(
            language,
            "Token thiết bị sẽ bị thu hồi trên Worker và xóa khỏi kho bảo mật của app.",
            "The device token will be revoked on the Worker and deleted from local encrypted storage.",
          ),
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showUnpairConfirm = false
            vm.unpair(onAuditAction)
          },
          modifier = Modifier.testTag("cloud_bot_unpair_confirm_btn"),
        ) {
          Text(stringResource(R.string.cloud_pro_unpair), color = RoseDanger)
        }
      },
      dismissButton = {
        TextButton(onClick = { showUnpairConfirm = false }) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}
