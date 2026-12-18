package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AppLanguage
import com.example.security.CryptoVault
import com.example.security.DistributionPolicy
import com.example.tools.*
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.components.TerminalOutputBox
import com.example.ui.components.VuzCliDiagnosticBanner
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
internal fun VuzAiKitProPanel(
  language: AppLanguage,
  context: Context,
  isProUser: Boolean,
  localServerUrl: String,
  localSessionToken: String,
  onNavigateLicenses: () -> Unit,
  onShowBanner: (String) -> Unit,
  onAuditBridgeCommand: (String, String, String) -> Unit,
) {
  val scope = rememberCoroutineScope()
  val execState by PrivilegeAndTermuxBridge.execState.collectAsStateWithLifecycle()

  var routerStatus by remember { mutableStateOf<NineRouterStatus?>(null) }
  var probingRouter by remember { mutableStateOf(false) }
  var endpointReport by remember { mutableStateOf<NineRouterDiagnosticReport?>(null) }
  var testingEndpoints by remember { mutableStateOf(false) }
  var routerKeyProbeInput by remember { mutableStateOf("") }
  var selectedProfile by remember { mutableStateOf(VuzTokenProfile.ULTRA_SAVE) }
  var consoleCmd by remember { mutableStateOf("vuz --kit-status --json") }
  var commandHistory by remember { mutableStateOf(listOf("vuz --kit-status --json", "vuz --diag --json", "vuz --kit-pack .")) }
  var historyIdx by remember { mutableIntStateOf(0) }
  var consoleTab by remember { mutableIntStateOf(0) } // 0 = Output, 1 = Jobs
  var jobsList by remember { mutableStateOf<List<LocalJobSummary>>(emptyList()) }
  var loadingJobs by remember { mutableStateOf(false) }
  var pendingConfirm by remember { mutableStateOf<Pair<String, AiRiskAssessment>?>(null) }

  fun runEndpointTest() {
    scope.launch {
      testingEndpoints = true
      val model = routerStatus?.models?.firstOrNull() ?: "auto-code"
      endpointReport = VuzKitManager.testNineRouterEndpoints(
        apiKey = routerKeyProbeInput,
        model = model,
      )
      testingEndpoints = false
    }
  }

  fun refreshRouter() {
    scope.launch {
      probingRouter = true
      routerStatus = VuzKitManager.probeNineRouter()
      probingRouter = false
    }
  }

  fun refreshJobs() {
    scope.launch {
      loadingJobs = true
      VuzKitManager.fetchLocalJobs(context, localServerUrl, localSessionToken)
        .onSuccess { jobsList = it }
      loadingJobs = false
    }
  }

  fun requestCommandConfirm(cmd: String) {
    val clean = cmd.trim()
    if (clean.isEmpty()) return
    if (!DistributionPolicy.allowTermuxBridge) {
      onShowBanner(VuzStrings.t(language, "Kênh Store không hỗ trợ thực thi Termux.", "Store channel disables Termux execution."))
      return
    }
    if (!isProUser && clean.startsWith("npm ") || (!isProUser && clean.startsWith("proot-distro"))) {
      onShowBanner(VuzStrings.t(language, "Cài đặt agent CLI qua Bridge yêu cầu Vz Tool Pro.", "CLI Bridge install requires Vz Tool Pro."))
      onNavigateLicenses()
      return
    }
    val assessment = AiRiskGuard.assess(clean)
    if (assessment.blocked) {
      onAuditBridgeCommand("vuz_kit", "BLOCKED: ${clean.take(160)}", "ALERT")
    }
    pendingConfirm = clean to assessment
  }

  LaunchedEffect(Unit) {
    refreshRouter()
    refreshJobs()
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize().testTag("vuz_kit_pro_panel"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(bottom = 24.dp),
  ) {
    // 1. 9Router Supervisor Card
    item {
      CyberCard(accentColor = NeonCyan) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              "VUZ AI KIT PRO v${com.example.BuildConfig.VERSION_NAME} • 9Router & X11",
              style = MaterialTheme.typography.titleMedium,
              color = TextPrimary,
              fontWeight = FontWeight.Bold,
            )
            val statusText = routerStatus?.statusMessage
              ?: VuzStrings.t(language, "Đang kiểm tra 127.0.0.1:20128...", "Probing 127.0.0.1:20128...")
            Text(statusText, style = MaterialTheme.typography.bodySmall, color = NeonCyan)
          }
          val badgeColor = when {
            routerStatus?.reachable == true && routerStatus?.authenticated == true -> EmeraldSuccess
            routerStatus?.reachable == true -> AmberWarning
            else -> TextMuted
          }
          NeonBadge(
            text = when {
              routerStatus?.reachable == true -> "ON"
              probingRouter -> "..."
              else -> "OFF"
            },
            color = badgeColor,
          )
        }

        if (!routerStatus?.models.isNullOrEmpty()) {
          Spacer(Modifier.height(6.dp))
          Text(
            "Models: ${routerStatus!!.models.take(4).joinToString(", ")}",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          Button(
            onClick = { requestCommandConfirm("vuz --kit-start") },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_kit_9on_button"),
          ) {
            Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("9on", maxLines = 1)
          }
          OutlinedButton(
            onClick = { requestCommandConfirm("vuz --kit-stop") },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_kit_9off_button"),
          ) {
            Text("9off", maxLines = 1)
          }
          FilledTonalIconButton(
            onClick = { refreshRouter() },
            enabled = !probingRouter,
            modifier = Modifier.size(48.dp).testTag("vuz_kit_refresh_button"),
          ) {
            Icon(Icons.Filled.Refresh, contentDescription = "Refresh 9Router")
          }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(
          onClick = {
            val intent = VuzKitManager.launchTermuxInteractiveIntent(context)
            if (intent != null) {
              onAuditBridgeCommand("vuz_kit", "Launched Termux app for interactive Vuz AI Kit TUI", "INFO")
              context.startActivity(intent)
            } else {
              onShowBanner(VuzStrings.t(language, "Chưa cài Termux (com.termux).", "Termux (com.termux) not installed."))
            }
          },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("vuz_kit_open_termux_button"),
        ) {
          Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(VuzStrings.t(language, "Mở Termux (chạy: vuz --kit)", "Open Termux (run: vuz --kit)"), maxLines = 1)
        }
      }
    }

    // 1b. 4-Endpoint 9Router Diagnostic & Auto-Detect Key (v3.1)
    item {
      NineRouterDiagnosticCard(
        language = language,
        report = endpointReport,
        testing = testingEndpoints,
        apiKeyHint = routerKeyProbeInput,
        onApiKeyHintChange = { routerKeyProbeInput = it },
        onRunEndpointTest = { runEndpointTest() },
        onAutoDetectKey = { requestCommandConfirm("vuz --kit-detect-key --json") },
      )
    }

    // 1c. Quick vx Controller (X11 / VS Code / VNC / Doctor)
    item {
      VuzKitVxControllerCard(
        language = language,
        onRunVxCommand = { vxCmd -> requestCommandConfirm(vxCmd) },
      )
    }

    // 2. Token Profile Card
    item {
      CyberCard(accentColor = ElectricPurple) {
        Text(
          VuzStrings.t(language, "Cấu hình Tiết kiệm Token", "Token Saving Profiles"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
          VuzTokenProfile.entries.forEach { prof ->
            FilterChip(
              selected = selectedProfile == prof,
              onClick = { selectedProfile = prof },
              label = { Text(if (language == AppLanguage.VI) prof.labelVi else prof.labelEn, maxLines = 1) },
              modifier = Modifier.testTag("vuz_kit_profile_${prof.id}"),
            )
          }
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = if (language == AppLanguage.VI) selectedProfile.descVi else selectedProfile.descEn,
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = { requestCommandConfirm("vuz --kit-profile ${selectedProfile.id}") },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_kit_apply_profile_button"),
          ) {
            Text(VuzStrings.t(language, "Áp dụng Profile", "Apply Profile"), maxLines = 1)
          }
          OutlinedButton(
            onClick = { requestCommandConfirm("vuz --kit-pack .") },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_kit_pack_context_button"),
          ) {
            Text(VuzStrings.t(language, "Đóng gói Code", "Context Pack"), maxLines = 1)
          }
        }
      }
    }

    // 3. Interactive Job Console + Special Keys Toolbar
    item {
      CyberCard(accentColor = SurfaceBorder) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            VuzStrings.t(language, "Console Tác vụ & Phím Đặc biệt", "Job Console & Special Keys"),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = consoleTab == 0, onClick = { consoleTab = 0 }, label = { Text("Output") })
            FilterChip(
              selected = consoleTab == 1,
              onClick = {
                consoleTab = 1
                refreshJobs()
              },
              label = { Text("Jobs (${jobsList.size})") },
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
          value = consoleCmd,
          onValueChange = { consoleCmd = it },
          label = { Text(VuzStrings.t(language, "Lệnh Termux / Vuz Kit", "Termux / Vuz Kit Command")) },
          singleLine = true,
          textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
          modifier = Modifier.fillMaxWidth().testTag("vuz_kit_console_input"),
        )
        Spacer(Modifier.height(6.dp))
        // Special keys toolbar (no GPLv3 terminal library needed)
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
          val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
          listOf<Pair<String, () -> Unit>>(
            "Ctrl-C" to {
              if (execState.running) {
                scope.launch(Dispatchers.IO) {
                  PrivilegeAndTermuxBridge.stopActiveExecution(
                    localServerUrl = localServerUrl,
                    localSessionToken = localSessionToken,
                    deviceId = CryptoVault.computeDeviceId(context),
                  )
                }
              } else {
                consoleCmd = ""
              }
            },
            "Esc" to { consoleCmd = "" },
            "Tab" to { consoleCmd = VuzKitManager.formatSpecialKeyHint(consoleCmd, "TAB") },
            "↑" to {
              if (commandHistory.isNotEmpty()) {
                historyIdx = (historyIdx + 1).coerceAtMost(commandHistory.lastIndex)
                consoleCmd = commandHistory[historyIdx]
              }
            },
            "↓" to {
              if (commandHistory.isNotEmpty()) {
                historyIdx = (historyIdx - 1).coerceAtLeast(0)
                consoleCmd = commandHistory[historyIdx]
              }
            },
            "Copy" to {
              val text = execState.stdout.ifBlank { consoleCmd }
              cb.setPrimaryClip(ClipData.newPlainText("vuz_console", text))
              onShowBanner(VuzStrings.t(language, "Đã sao chép output.", "Copied to clipboard."))
            },
            "Paste" to {
              val clipText = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
              if (clipText.isNotBlank()) consoleCmd += clipText.lines().first().take(160)
            },
          ).forEach { (label, action) ->
            OutlinedButton(
              onClick = action,
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
              modifier = Modifier.heightIn(min = 40.dp).testTag("vuz_kit_key_${label.lowercase()}"),
            ) {
              Text(label, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace))
            }
          }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = {
              val c = consoleCmd.trim()
              if (c.isNotEmpty()) {
                commandHistory = (listOf(c) + commandHistory).distinct().take(12)
                historyIdx = 0
                requestCommandConfirm(c)
              }
            },
            enabled = !execState.running,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_kit_console_run_button"),
          ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Chạy lệnh", "Run"), maxLines = 1)
          }
          if (execState.running) {
            OutlinedButton(
              onClick = {
                scope.launch(Dispatchers.IO) {
                  PrivilegeAndTermuxBridge.stopActiveExecution(
                    localServerUrl = localServerUrl,
                    localSessionToken = localSessionToken,
                    deviceId = CryptoVault.computeDeviceId(context),
                  )
                }
              },
              colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseDanger),
              modifier = Modifier.heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Dừng", "Stop"))
            }
          }
        }
        Spacer(Modifier.height(8.dp))
        if (consoleTab == 0) {
          val outRaw = buildString {
            if (execState.stdout.isNotBlank()) appendLine(execState.stdout)
            if (execState.stderr.isNotBlank()) {
              appendLine("--- stderr ---")
              appendLine(execState.stderr)
            }
          }.trim()
          TerminalOutputBox(
            title = execState.command.ifBlank { "Vuz Kit Console" },
            lines = listOfNotNull(
              execState.statusMessage.takeIf { it.isNotBlank() }?.let { "Status" to it },
              execState.exitCode?.let { "Exit" to "$it" },
            ),
            rawOutput = outRaw.ifBlank {
              VuzStrings.t(language, "Chưa có output. Chạy lệnh hoặc mở Termux.", "No output yet. Run a command or open Termux.")
            },
          )
          Spacer(Modifier.height(8.dp))
          VuzCliDiagnosticBanner(
            language = language,
            context = context,
            execState = execState,
            onShowBanner = onShowBanner,
            onAuditAction = onAuditBridgeCommand,
          )
        } else {
          if (loadingJobs) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          } else if (jobsList.isEmpty()) {
            Text(
              VuzStrings.t(language, "Không có job nào trên Local Server (127.0.0.1:8787).", "No active/recent jobs on Local Server."),
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
          } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              jobsList.take(8).forEach { job ->
                Surface(
                  color = ObsidianBg,
                  shape = RoundedCornerShape(10.dp),
                  border = BorderStroke(1.dp, SurfaceBorder),
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Column(modifier = Modifier.weight(1f)) {
                      Text(job.command, style = MaterialTheme.typography.labelMedium, color = TextPrimary, maxLines = 1)
                      Text("${job.jobId} • ${job.status} (exit ${job.exitCode ?: "..."})", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                    if (job.status == "running") {
                      TextButton(
                        onClick = {
                          scope.launch {
                            VuzKitManager.stopLocalJob(context, job.jobId, localServerUrl, localSessionToken)
                            refreshJobs()
                          }
                        },
                      ) {
                        Text("Stop", color = RoseDanger)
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

    // 4. CLI Feasibility Matrix
    item {
      Text(
        VuzStrings.t(language, "Ma trận Khả thi Agent CLI trên Android", "Android Agent CLI Feasibility Matrix"),
        style = MaterialTheme.typography.titleSmall,
        color = NeonCyan,
        fontWeight = FontWeight.Bold,
      )
    }

    items(VuzKitManager.CLI_FEASIBILITY_MATRIX, key = { it.cmd }) { cli ->
      val badgeColor = when (cli.runtime) {
        CliRuntimeTarget.TERMUX_NATIVE -> EmeraldSuccess
        CliRuntimeTarget.HYBRID -> NeonCyan
        CliRuntimeTarget.PROOT_ARM64 -> AmberWarning
      }
      CyberCard(accentColor = badgeColor.copy(alpha = 0.4f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("${cli.displayName} (${cli.cmd})", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
          NeonBadge(if (language == AppLanguage.VI) cli.runtime.labelVi else cli.runtime.labelEn, badgeColor)
        }
        Spacer(Modifier.height(4.dp))
        Text(
          text = if (language == AppLanguage.VI) cli.summaryVi else cli.summaryEn,
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Text(
          text = "RAM ≥ ${cli.minRamGb} GB • ${cli.diskNote}",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = {
              val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
              cb.setPrimaryClip(ClipData.newPlainText("cli_install_${cli.cmd}", cli.installCmd))
              onShowBanner(VuzStrings.t(language, "Đã sao chép lệnh cài ${cli.cmd}.", "Copied install command for ${cli.cmd}."))
            },
            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
          ) {
            Text(VuzStrings.t(language, "Chép lệnh cài", "Copy Install"), maxLines = 1)
          }
          FilledTonalButton(
            onClick = { requestCommandConfirm("which ${cli.cmd}") },
            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
          ) {
            Text(VuzStrings.t(language, "Kiểm tra", "Check"), maxLines = 1)
          }
        }
      }
    }
  }

  pendingConfirm?.let { (cmd, assessment) ->
    AlertDialog(
      onDismissRequest = { pendingConfirm = null },
      containerColor = SurfaceDark,
      title = {
        Text(
          if (assessment.blocked) VuzStrings.t(language, "Bị chặn bởi Policy Engine", "Blocked by Policy Engine")
          else VuzStrings.t(language, "Xác nhận chạy lệnh Vuz Kit", "Confirm Vuz Kit Command"),
          color = if (assessment.blocked) RoseDanger else NeonCyan,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            if (language == AppLanguage.VI) assessment.reasonVi else assessment.reasonEn,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
          )
          Surface(color = ObsidianBg, shape = RoundedCornerShape(8.dp)) {
            Text(
              cmd,
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
              color = NeonCyan,
              modifier = Modifier.padding(10.dp),
            )
          }
        }
      },
      confirmButton = {
        if (!assessment.blocked) {
          Button(
            onClick = {
              pendingConfirm = null
              scope.launch {
                val res = PrivilegeAndTermuxBridge.executeTermuxCommand(
                  context = context,
                  command = cmd,
                  localServerUrl = localServerUrl,
                  localSessionToken = localSessionToken,
                  onAudit = onAuditBridgeCommand,
                )
                onShowBanner(res.statusMessage)
                refreshRouter()
                refreshJobs()
              }
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("vuz_kit_confirm_execute_button"),
          ) {
            Text(VuzStrings.t(language, "Thực thi", "Execute"))
          }
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingConfirm = null }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}
