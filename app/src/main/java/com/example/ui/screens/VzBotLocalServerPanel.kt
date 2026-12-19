package com.example.ui.screens

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.model.AppLanguage
import com.example.tools.PrivilegeAndTermuxBridge
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import java.util.Locale

/**
 * Control panel for the new `termux_server/vzbot_server.py` Local API + Telegram Bot (port 8765).
 * Runs completely independently from legacy VuzBot gateway (port 8790) and preserves Dark Minimalist M3 theme.
 */
@Composable
fun VzBotLocalServerPanel(
  language: AppLanguage,
  onAuditAction: (String, String, String) -> Unit = { _, _, _ -> },
) {
  val context = LocalContext.current
  val app = context.applicationContext as Application
  val vm: VzBotLocalServerViewModel = viewModel(
    factory = object : ViewModelProvider.AndroidViewModelFactory(app) {},
  )
  val state by vm.state.collectAsStateWithLifecycle()

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val obs = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) vm.refreshPermissions()
    }
    lifecycleOwner.lifecycle.addObserver(obs)
    onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
  }

  val runCmdLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission(),
  ) { granted ->
    onAuditAction("vzbot_local_perm_req", if (granted) "GRANTED" else "DENIED", if (granted) "INFO" else "WARN")
    vm.onRunCommandPermissionResult(granted)
  }

  var showToken by remember { mutableStateOf(false) }
  var showSecret by remember { mutableStateOf(false) }
  var showSetupGuide by remember { mutableStateOf(false) }
  var localNote by remember { mutableStateOf<String?>(null) }

  val badgeColor = when (state.badge) {
    LocalBotBadgeState.ONLINE -> EmeraldSuccess
    LocalBotBadgeState.NO_TERMUX_PERM -> AmberWarning
    LocalBotBadgeState.INVALID_SECRET -> RoseDanger
    LocalBotBadgeState.OFFLINE -> TextMuted
  }
  val badgeText = if (language == AppLanguage.VI) state.badge.labelVi else state.badge.labelEn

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
        Icon(Icons.Filled.Dns, contentDescription = null, tint = NeonCyan)
        Column {
          Text(
            VuzStrings.t(language, "VzBot Local Server (Telegram)", "VzBot Local Server (Telegram)"),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
          )
          Text(
            "127.0.0.1:${state.portInput.ifBlank { "8765" }} · tmux: vzbot",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = TextMuted,
          )
        }
      }
      NeonBadge(badgeText, badgeColor)
    }

    if (!state.termuxInstalled || !state.termuxPermGranted) {
      Spacer(Modifier.height(8.dp))
      Surface(
        color = AmberWarning.copy(alpha = 0.12f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            if (!state.termuxInstalled) {
              VuzStrings.t(
                language,
                "Chưa cài Termux trên máy. Bạn vẫn bấm 'Lấy ID' để kiểm tra Bot Token trước; để chạy server trên máy hãy cài Termux từ GitHub/F-Droid.",
                "Termux is not installed. You can still tap 'Get ID' to verify your Bot Token; install Termux from GitHub/F-Droid to run the local server.",
              )
            } else {
              VuzStrings.t(
                language,
                "Termux đã cài nhưng chưa cấp quyền RUN_COMMAND. Bấm 'Cấp quyền' bên dưới, rồi chép lệnh bật allow-external-apps=true dán vào Termux.",
                "Termux is installed, but RUN_COMMAND is not granted. Tap 'Grant' below, then copy & run allow-external-apps=true in Termux.",
              )
            },
            style = MaterialTheme.typography.labelSmall,
            color = AmberWarning,
          )
          if (state.termuxInstalled) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
              FilledTonalButton(
                onClick = { runCmdLauncher.launch(PrivilegeAndTermuxBridge.PERMISSION_TERMUX_RUN_COMMAND) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vzbot_local_grant_perm_btn"),
              ) {
                Text(VuzStrings.t(language, "Cấp quyền", "Grant"), maxLines = 1)
              }
              OutlinedButton(
                onClick = {
                  val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                  )
                  runCatching { context.startActivity(intent) }
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vzbot_local_app_settings_btn"),
              ) {
                Text(VuzStrings.t(language, "Cài đặt", "Settings"), maxLines = 1)
              }
            }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = {
                val cmd = "mkdir -p ~/.termux && grep -qxF 'allow-external-apps=true' ~/.termux/termux.properties || echo 'allow-external-apps=true' >> ~/.termux/termux.properties && termux-reload-settings"
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Termux External Apps", cmd))
                localNote = VuzStrings.t(language, "Đã chép lệnh bật allow-external-apps=true. Dán vào Termux để chạy.", "Copied allow-external-apps command. Paste into Termux.")
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vzbot_local_copy_ext_btn"),
            ) {
              Text(VuzStrings.t(language, "Chép lệnh quyền", "Copy Fix"), maxLines = 1)
            }
            TextButton(
              onClick = { showSetupGuide = true },
              modifier = Modifier.heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Hướng dẫn", "Guide"), maxLines = 1)
            }
          }
        }
      }
    }

    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      OutlinedTextField(
        value = "127.0.0.1",
        onValueChange = {},
        readOnly = true,
        label = { Text("Host") },
        singleLine = true,
        modifier = Modifier.weight(1.3f).testTag("vzbot_local_host_field"),
      )
      OutlinedTextField(
        value = state.portInput,
        onValueChange = vm::onPortChange,
        label = { Text("Port") },
        singleLine = true,
        modifier = Modifier.weight(1f).testTag("vzbot_local_port_input"),
      )
    }

    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
      value = state.tokenInput,
      onValueChange = vm::onTokenChange,
      label = {
        Text(
          if (state.summary.hasBotToken) {
            VuzStrings.t(language, "Bot Token (${state.summary.botTokenMask})", "Bot Token (${state.summary.botTokenMask})")
          } else {
            VuzStrings.t(language, "Telegram Bot Token (từ @BotFather)", "Telegram Bot Token (@BotFather)")
          },
        )
      },
      visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
      trailingIcon = {
        IconButton(onClick = { showToken = !showToken }) {
          Icon(
            if (showToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
            contentDescription = VuzStrings.t(language, "Hiện/ẩn token", "Toggle token"),
          )
        }
      },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().testTag("vzbot_local_token_input"),
    )

    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
      OutlinedTextField(
        value = state.chatIdsInput,
        onValueChange = vm::onChatIdsChange,
        label = { Text(VuzStrings.t(language, "Allowed Chat ID (cách bởi dấu phẩy)", "Allowed Chat ID (comma-separated)")) },
        placeholder = { Text("123456789") },
        singleLine = true,
        modifier = Modifier.weight(1f).testTag("vzbot_local_chatids_input"),
      )
      FilledTonalButton(
        onClick = {
          localNote = null
          vm.fetchTelegramChatId(onAuditAction)
        },
        enabled = !state.busy,
        modifier = Modifier.heightIn(min = 48.dp).testTag("vzbot_local_detect_chatid_btn"),
      ) {
        Text(VuzStrings.t(language, "Lấy ID", "Get ID"), maxLines = 1)
      }
    }

    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
      OutlinedTextField(
        value = state.secretInput,
        onValueChange = vm::onSecretChange,
        label = {
          Text(
            if (state.summary.hasLocalApiSecret) {
              "Local API Secret (${state.summary.localApiSecretMask})"
            } else {
              "Local API Secret (≥16)"
            },
          )
        },
        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
          IconButton(onClick = { showSecret = !showSecret }) {
            Icon(
              if (showSecret) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
              contentDescription = VuzStrings.t(language, "Hiện/ẩn secret", "Toggle secret"),
            )
          }
        },
        singleLine = true,
        modifier = Modifier.weight(1f).testTag("vzbot_local_secret_input"),
      )
      FilledTonalButton(
        onClick = { vm.generateAndPushSecret(onAuditAction) },
        enabled = !state.busy,
        modifier = Modifier.heightIn(min = 48.dp).testTag("vzbot_local_gen_secret_btn"),
      ) {
        Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Tạo", "Gen"), maxLines = 1)
      }
    }

    Spacer(Modifier.height(6.dp))
    Row(
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        VuzStrings.t(language, "Gửi cảnh báo Telegram (chẩn đoán & OTA)", "Send Telegram alerts (diag & OTA)"),
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
        modifier = Modifier.weight(1f),
      )
      Switch(
        checked = state.alertsEnabled,
        onCheckedChange = vm::onToggleAlerts,
        modifier = Modifier.testTag("vzbot_local_alerts_switch"),
      )
    }

    // Server Control Buttons
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      Button(
        onClick = { vm.startServer(onAuditAction) },
        enabled = !state.busy,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vzbot_local_start_btn"),
      ) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Bật Server", "Start"), maxLines = 1)
      }
      OutlinedButton(
        onClick = { vm.stopServer(onAuditAction) },
        enabled = !state.busy,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vzbot_local_stop_btn"),
      ) {
        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Tắt Server", "Stop"), maxLines = 1)
      }
    }

    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      OutlinedButton(
        onClick = vm::checkConnection,
        enabled = !state.busy,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vzbot_local_check_btn"),
      ) {
        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Kiểm tra", "Check"), maxLines = 1)
      }
      FilledTonalButton(
        onClick = { vm.syncConfig(onAuditAction) },
        enabled = !state.busy,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vzbot_local_sync_btn"),
      ) {
        Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Đồng bộ", "Sync"), maxLines = 1)
      }
    }

    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
      OutlinedButton(
        onClick = { vm.sendTestMessage(dryRun = true, onAuditAction) },
        enabled = !state.busy,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vzbot_local_dryrun_btn"),
      ) {
        Text(VuzStrings.t(language, "Thử dry_run", "Dry-run"), maxLines = 1)
      }
      FilledTonalButton(
        onClick = { vm.sendTestMessage(dryRun = false, onAuditAction) },
        enabled = !state.busy,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vzbot_local_send_test_btn"),
      ) {
        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Gửi tin thử", "Test Send"), maxLines = 1)
      }
    }

    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
      OutlinedButton(
        onClick = vm::loadLogs,
        enabled = !state.busy,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vzbot_local_logs_btn"),
      ) {
        Text(VuzStrings.t(language, "Xem log", "Logs"), maxLines = 1)
      }
      OutlinedButton(
        onClick = vm::runDiagnostics,
        enabled = !state.busy,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vzbot_local_diag_btn"),
      ) {
        Text(VuzStrings.t(language, "Chẩn đoán", "Diag"), maxLines = 1)
      }
      OutlinedButton(
        onClick = { showSetupGuide = !showSetupGuide },
        modifier = Modifier.heightIn(min = 48.dp).testTag("vzbot_local_guide_btn"),
      ) {
        Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = VuzStrings.t(language, "Hướng dẫn cài đặt", "Setup guide"), modifier = Modifier.size(18.dp))
      }
    }

    if (state.busy) {
      Spacer(Modifier.height(6.dp))
      LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonCyan)
    }

    val statusText = localNote ?: state.message
    if (statusText.isNotBlank()) {
      Spacer(Modifier.height(6.dp))
      Text(
        statusText,
        style = MaterialTheme.typography.labelSmall,
        color = if (localNote == null && state.messageIsError) RoseDanger else EmeraldSuccess,
      )
    }

    // Live /status resource telemetry cards
    state.status?.let { st ->
      Spacer(Modifier.height(8.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        MetricMiniCard(
          label = "RAM",
          value = st.ram?.let { "${"%.0f".format(Locale.US, it.usedPercent)}%" } ?: "n/a",
          sub = st.ram?.let { "${it.availableMb}MB free" } ?: "",
          modifier = Modifier.weight(1f),
        )
        MetricMiniCard(
          label = VuzStrings.t(language, "Ổ đĩa", "Disk"),
          value = st.disk?.let { "${"%.1f".format(Locale.US, it.freeGb)}G" } ?: "n/a",
          sub = st.disk?.let { "${"%.0f".format(Locale.US, it.usedPercent)}% used" } ?: "",
          modifier = Modifier.weight(1f),
        )
        MetricMiniCard(
          label = VuzStrings.t(language, "Pin", "Battery"),
          value = if (st.battery.available && st.battery.percentage != null) "${st.battery.percentage}%" else "n/a",
          sub = if (st.router9.reachable) "9R OK" else "9R OFF",
          modifier = Modifier.weight(1f),
        )
      }
    }

    if (state.diagReport.isNotBlank()) {
      Spacer(Modifier.height(8.dp))
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, ElectricPurple.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          state.diagReport,
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
          color = TextPrimary,
          modifier = Modifier.padding(10.dp),
        )
      }
    }

    if (state.logs.isNotEmpty()) {
      Spacer(Modifier.height(8.dp))
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, SurfaceBorder),
        modifier = Modifier.fillMaxWidth().testTag("vzbot_local_logs_box"),
      ) {
        Text(
          state.logs.takeLast(20).joinToString("\n"),
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
          color = TextSecondary,
          modifier = Modifier.padding(10.dp),
        )
      }
    }

    if (showSetupGuide) {
      Spacer(Modifier.height(8.dp))
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            VuzStrings.t(language, "Cài nhanh VzBot Server (5 bước)", "Quick VzBot Setup (5 steps)"),
            style = MaterialTheme.typography.labelLarge,
            color = NeonCyan,
          )
          Text(
            VuzStrings.t(
              language,
              "1. Dán Bot Token (từ @BotFather) → mở Telegram nhắn /start cho bot → quay lại bấm 'Lấy ID' (tự kiểm tra token & điền Chat ID).\n" +
                "2. Cài Termux (GitHub/F-Droid), bấm 'Cấp quyền' ở khung vàng (hoặc 'Cài đặt' → Quyền → chạy lệnh Termux).\n" +
                "3. Bấm 'Chép lệnh quyền' → dán vào Termux chạy để bật allow-external-apps=true.\n" +
                "4. Trong Termux, cài server: pkg install python tmux && bash termux_server/install.sh (nếu chưa có thư mục termux_server trên Termux, chép file vzbot_server.py + install.sh từ repo vào).\n" +
                "5. Bấm 'Bật Server' → 'Đồng bộ' → 'Thử dry_run' → 'Gửi tin thử'.\n" +
                "Mẹo: Chưa cài Termux? Bạn vẫn có thể cuộn xuống mục Telegram Bot phía dưới để kiểm tra/gửi tin trực tiếp.",
              "1. Paste Bot Token (@BotFather) → send /start to your bot on Telegram → tap 'Get ID' here to verify & auto-fill Chat ID.\n" +
                "2. Install Termux (GitHub/F-Droid), tap 'Grant' above (or App Settings → Permissions → Termux).\n" +
                "3. Tap 'Copy Fix' → paste & run in Termux to enable allow-external-apps=true.\n" +
                "4. In Termux: pkg install python tmux && bash termux_server/install.sh (copy termux_server/ from repo if not present).\n" +
                "5. Tap 'Start' → 'Sync' → 'Dry-run' → 'Test Send'.\n" +
                "Tip: No Termux yet? Scroll down to the direct Telegram Bot card below to test/send directly.",
            ),
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
        }
      }
    }
  }
}

@Composable
private fun MetricMiniCard(
  label: String,
  value: String,
  sub: String,
  modifier: Modifier = Modifier,
) {
  Surface(
    color = ObsidianBg,
    shape = RoundedCornerShape(10.dp),
    border = BorderStroke(1.dp, SurfaceBorder),
    modifier = modifier,
  ) {
    Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
      Text(value, style = MaterialTheme.typography.titleSmall, color = NeonCyan, fontWeight = FontWeight.Bold)
      if (sub.isNotBlank()) {
        Text(sub, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1)
      }
    }
  }
}
