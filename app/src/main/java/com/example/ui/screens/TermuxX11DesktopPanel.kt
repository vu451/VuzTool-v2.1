package com.example.ui.screens

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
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
fun TermuxX11DesktopPanel(
  language: AppLanguage,
  context: Context,
  localServerUrl: String,
  localSessionToken: String,
  onShowBanner: (String) -> Unit,
  onAuditBridgeCommand: (String, String, String) -> Unit,
  isProUser: Boolean = false,
) {
  val scope = rememberCoroutineScope()
  val execState by PrivilegeAndTermuxBridge.execState.collectAsStateWithLifecycle()
  var x11Snapshot by remember { mutableStateOf(TermuxX11Manager.inspectDesktopEnvironment(context)) }
  var selectedProfile by remember { mutableStateOf(TermuxX11Manager.profiles[1]) }
  var customPresets by remember { mutableStateOf(TermuxX11Manager.loadCustomPresets(context)) }
  var showAddPresetDialog by remember { mutableStateOf(false) }
  var showTroubleshooting by remember { mutableStateOf(false) }
  var pendingConfirmAction by remember { mutableStateOf<Triple<String, X11LaunchPlan, Boolean>?>(null) } // (label, plan, launchX11After)

  val storeRestrictedMsg = stringResource(R.string.channel_store_restricted)

  fun dispatchVerifiedPlan(plan: X11LaunchPlan, openX11After: Boolean) {
    if (!TermuxX11Manager.verifyPlanIntegrity(plan)) {
      onAuditBridgeCommand("termux_x11", "Blocked/hash-mismatch plan: ${plan.title}", "ALERT")
      onShowBanner(VuzStrings.t(language, plan.policyDecision.reasonVi, plan.policyDecision.reasonEn))
      return
    }
    if (!DistributionPolicy.allowTermuxBridge) {
      onShowBanner(storeRestrictedMsg)
      return
    }
    scope.launch {
      if (openX11After) {
        val (_, x11Msg) = TermuxX11Manager.openTermuxX11Activity(context)
        TermuxX11Manager.profiles.firstOrNull { it.id == plan.profileId }?.let {
          VmWorkspaceManager.recordSessionStarted(it)
        }
        onShowBanner(x11Msg)
      } else if (plan.profileId == "stop_x11") {
        VmWorkspaceManager.stopAllSessions()
      }
      val res = PrivilegeAndTermuxBridge.executeTermuxCommand(
        context = context,
        command = plan.command,
        localServerUrl = localServerUrl,
        localSessionToken = localSessionToken,
        timeoutSec = PrivilegeAndTermuxBridge.MAX_TIMEOUT_SEC,
        onAudit = onAuditBridgeCommand,
      )
      onAuditBridgeCommand("termux_x11", "${plan.title} sha256=${plan.scriptSha256.take(12)} exit=${res.exitCode}", "INFO")
      onShowBanner(res.statusMessage)
    }
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .testTag("termux_x11_desktop_panel"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(bottom = 24.dp),
  ) {
    // 0. Unified VM Panel (RAM/CPU budgets, Free vs Pro 24h session cap, quick launch)
    item {
      VmWorkspacePanel(
        language = language,
        context = context,
        isProUser = isProUser,
        execRunning = execState.running,
        onShowBanner = onShowBanner,
        onRequestStartProfile = { profile ->
          selectedProfile = profile
          val plan = TermuxX11Manager.buildVerifiedLaunchPlan(profile)
          pendingConfirmAction = Triple(
            VuzStrings.t(language, "Khởi chạy VM (${profile.nameVi})", "Start VM (${profile.nameEn})"),
            plan,
            true,
          )
        },
        onRequestStopAll = {
          val cmd = TermuxX11Manager.buildStopDesktopCommand()
          val plan = X11LaunchPlan(
            profileId = "stop_x11",
            title = "Stop & Cleanup Desktop X11",
            command = cmd,
            scriptSha256 = TermuxX11Manager.sha256Hex(cmd),
            policyDecision = PolicyEngine.evaluate(PolicyRequest(cmd)),
          )
          pendingConfirmAction = Triple(
            VuzStrings.t(language, "Dừng tiến trình X11 & Dọn dẹp", "Stop & Cleanup X11 Processes"),
            plan,
            false,
          )
        },
      )
    }

    // 1. Desktop (X11) Hero Controls + Open / Stop
    item {
      CyberCard(accentColor = NeonCyan) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = VuzStrings.t(language, "Desktop Linux trên Termux:X11", "Termux:X11 Desktop Studio"),
              style = MaterialTheme.typography.titleMedium,
              color = TextPrimary,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = VuzStrings.t(
                language,
                "Cài XFCE4 / LXQt / code-server với kiểm duyệt PolicyEngine & kiểm tra SHA-256.",
                "Install & launch XFCE4 / LXQt / code-server with PolicyEngine & SHA-256 integrity checks.",
              ),
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
          }
          IconButton(
            onClick = { x11Snapshot = TermuxX11Manager.inspectDesktopEnvironment(context) },
            modifier = Modifier.size(48.dp).testTag("x11_refresh_doctor_button"),
          ) {
            Icon(Icons.Filled.Refresh, contentDescription = "Refresh X11 Doctor", tint = NeonCyan)
          }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          NeonBadge("ABI: ${x11Snapshot.primaryAbi}", NeonCyan)
          NeonBadge("${x11Snapshot.freeStorageMb} MB free", if (x11Snapshot.freeStorageMb >= TermuxX11Manager.MIN_RECOMMENDED_FREE_MB) EmeraldSuccess else AmberWarning)
          NeonBadge(if (x11Snapshot.termuxX11Installed) "X11: OK" else "X11: MISSING", if (x11Snapshot.termuxX11Installed) EmeraldSuccess else RoseDanger)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = {
              val plan = TermuxX11Manager.buildVerifiedLaunchPlan(selectedProfile)
              pendingConfirmAction = Triple(
                VuzStrings.t(language, "Mở Desktop (${selectedProfile.nameVi})", "Open Desktop (${selectedProfile.nameEn})"),
                plan,
                true,
              )
            },
            enabled = !execState.running,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("x11_open_desktop_button"),
          ) {
            Icon(Icons.Filled.DesktopWindows, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Mở Desktop", "Open Desktop"), maxLines = 1)
          }
          OutlinedButton(
            onClick = {
              val cmd = TermuxX11Manager.buildStopDesktopCommand()
              val plan = X11LaunchPlan(
                profileId = "stop_x11",
                title = "Stop & Cleanup Desktop X11",
                command = cmd,
                scriptSha256 = TermuxX11Manager.sha256Hex(cmd),
                policyDecision = PolicyEngine.evaluate(PolicyRequest(cmd)),
              )
              scope.launch(Dispatchers.IO) {
                PrivilegeAndTermuxBridge.stopActiveExecution(
                  localServerUrl = localServerUrl,
                  localSessionToken = localSessionToken,
                  deviceId = CryptoVault.computeDeviceId(context),
                )
              }
              pendingConfirmAction = Triple(
                VuzStrings.t(language, "Dừng tiến trình X11 & Dọn dẹp", "Stop & Cleanup X11 Processes"),
                plan,
                false,
              )
            },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseDanger),
            modifier = Modifier.heightIn(min = 48.dp).testTag("x11_stop_cleanup_button"),
          ) {
            Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Dừng & Dọn", "Stop & Clean"), maxLines = 1)
          }
        }
      }
    }

    // 2. Extended Doctor for Termux & Termux:X11 + "Fix for me"
    item {
      CyberCard(accentColor = ElectricPurple) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = VuzStrings.t(language, "X11 Doctor Mở Rộng", "Extended X11 Doctor"),
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
          )
          FilledTonalButton(
            onClick = {
              val cmd = TermuxX11Manager.buildFixExternalAppsCommand()
              val plan = X11LaunchPlan(
                profileId = "fix_external_apps",
                title = "Fix allow-external-apps=true",
                command = cmd,
                scriptSha256 = TermuxX11Manager.sha256Hex(cmd),
                policyDecision = PolicyEngine.evaluate(PolicyRequest(cmd)),
              )
              pendingConfirmAction = Triple(
                VuzStrings.t(language, "Tự động sửa allow-external-apps", "Fix allow-external-apps for me"),
                plan,
                false,
              )
            },
            modifier = Modifier.heightIn(min = 44.dp).testTag("x11_fix_for_me_button"),
          ) {
            Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Sửa giúp tôi", "Fix for me"))
          }
        }
        Spacer(Modifier.height(8.dp))
        x11Snapshot.items.forEach { item ->
          val badgeCol = when (item.status) {
            TermuxDoctorStatus.PASS -> EmeraldSuccess
            TermuxDoctorStatus.WARN -> AmberWarning
            TermuxDoctorStatus.FAIL -> RoseDanger
          }
          Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(if (language == AppLanguage.VI) item.titleVi else item.titleEn, style = MaterialTheme.typography.labelMedium, color = TextPrimary)
              Text(if (language == AppLanguage.VI) item.detailVi else item.detailEn, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            }
            Spacer(Modifier.width(8.dp))
            if (item.status != TermuxDoctorStatus.PASS && item.fixCommand.startsWith("https://")) {
              TextButton(
                onClick = { TermuxX11Manager.openExternalReleasePage(context, item.fixCommand) },
              ) {
                Text(VuzStrings.t(language, "Tải APK", "Get APK"), color = NeonCyan)
              }
            } else {
              NeonBadge(item.status.name, badgeCol)
            }
          }
        }
      }
    }

    // 3. Running Progress / Terminal Output
    if (execState.running || execState.command.isNotBlank()) {
      item {
        CyberCard(accentColor = NeonCyan.copy(alpha = 0.45f)) {
          if (execState.running) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonCyan)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Text(execState.statusMessage, style = MaterialTheme.typography.labelSmall, color = NeonCyan)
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
                modifier = Modifier.heightIn(min = 44.dp),
              ) {
                Text(VuzStrings.t(language, "Hủy tiến trình", "Cancel"))
              }
            }
            Spacer(Modifier.height(6.dp))
          }
          TerminalOutputBox(
            title = execState.command.take(48),
            lines = listOf("Status" to execState.statusMessage, "Exit" to (execState.exitCode?.toString() ?: "running")),
            rawOutput = (execState.stdout + "\n" + execState.stderr).trim().ifBlank { execState.statusMessage },
          )
          Spacer(Modifier.height(8.dp))
          VuzCliDiagnosticBanner(
            language = language,
            context = context,
            execState = execState,
            onShowBanner = onShowBanner,
            onAuditAction = onAuditBridgeCommand,
          )
        }
      }
    }

    // 4. Desktop & Dev Toolchain Profile Installer (Size + ETA + Confirm)
    item {
      Text(
        text = VuzStrings.t(language, "Bộ cài Profile Desktop & Dev (${TermuxX11Manager.profiles.size})", "Desktop & Toolchain Profiles (${TermuxX11Manager.profiles.size})"),
        style = MaterialTheme.typography.titleSmall,
        color = NeonCyan,
      )
    }
    items(TermuxX11Manager.profiles, key = { it.id }) { profile ->
      val isSelected = selectedProfile.id == profile.id
      CyberCard(accentColor = if (isSelected) NeonCyan else SurfaceBorder) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = if (language == AppLanguage.VI) profile.nameVi else profile.nameEn,
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NeonBadge("~${profile.estimatedSizeMb} MB", ElectricPurple)
            NeonBadge("~${profile.estimatedEtaMin} min", AmberWarning)
          }
        }
        Spacer(Modifier.height(4.dp))
        Text(if (language == AppLanguage.VI) profile.descVi else profile.descEn, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Text(profile.packagesLabel, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = { selectedProfile = profile },
            modifier = Modifier.heightIn(min = 44.dp),
          ) {
            Text(if (isSelected) VuzStrings.t(language, "Đang chọn", "Selected") else VuzStrings.t(language, "Chọn mở", "Select"))
          }
          Button(
            onClick = {
              val plan = TermuxX11Manager.buildVerifiedInstallPlan(profile)
              pendingConfirmAction = Triple(
                VuzStrings.t(language, "Cài đặt ${profile.nameVi}", "Install ${profile.nameEn}"),
                plan,
                false,
              )
            },
            enabled = !execState.running,
            modifier = Modifier.weight(1f).heightIn(min = 44.dp).testTag("x11_install_${profile.id}"),
          ) {
            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Cài đặt (~${profile.estimatedSizeMb} MB)", "Install (~${profile.estimatedSizeMb} MB)"), maxLines = 1)
          }
        }
      }
    }

    // 5. Built-in + Custom Presets Launcher
    item {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = VuzStrings.t(language, "Preset Khởi Chạy Nhanh", "Quick Presets Launcher"),
          style = MaterialTheme.typography.titleSmall,
          color = ElectricPurple,
        )
        TextButton(
          onClick = { showAddPresetDialog = true },
          modifier = Modifier.testTag("x11_add_preset_button"),
        ) {
          Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(VuzStrings.t(language, "Thêm Preset", "Add Preset"))
        }
      }
    }
    val allPresets = TermuxX11Manager.builtInPresets + customPresets
    items(allPresets, key = { it.id }) { preset ->
      CyberCard(accentColor = if (preset.isCustom) AmberWarning.copy(alpha = 0.6f) else SurfaceBorder) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(if (language == AppLanguage.VI) preset.titleVi else preset.titleEn, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(if (language == AppLanguage.VI) preset.descVi else preset.descEn, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Text(preset.command, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = NeonCyanDim)
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            if (preset.isCustom) {
              IconButton(onClick = { customPresets = TermuxX11Manager.deleteCustomPreset(context, preset.id) }) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete preset", tint = RoseDanger)
              }
            }
            FilledTonalButton(
              onClick = {
                val decision = PolicyEngine.evaluate(PolicyRequest(preset.command, fromUntrustedSource = preset.isCustom))
                val plan = X11LaunchPlan(
                  profileId = preset.id,
                  title = if (language == AppLanguage.VI) preset.titleVi else preset.titleEn,
                  command = preset.command,
                  scriptSha256 = TermuxX11Manager.sha256Hex(preset.command),
                  policyDecision = decision,
                )
                pendingConfirmAction = Triple(plan.title, plan, preset.command.contains("termux-x11"))
              },
              modifier = Modifier.heightIn(min = 44.dp),
            ) {
              Text(VuzStrings.t(language, "Chạy", "Run"))
            }
          }
        }
      }
    }

    // 6. Error Remediation Guide
    item {
      OutlinedButton(
        onClick = { showTroubleshooting = !showTroubleshooting },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
      ) {
        Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(VuzStrings.t(language, "Khắc phục lỗi thường gặp (OOM / Signal 9 / Play Store)", "X11 Troubleshooting Guide"))
      }
      if (showTroubleshooting) {
        Spacer(Modifier.height(8.dp))
        CyberCard(accentColor = AmberWarning) {
          TermuxX11Manager.remediationHints(language).forEach { (title, hint) ->
            Text(title, style = MaterialTheme.typography.labelMedium, color = AmberWarning, fontWeight = FontWeight.SemiBold)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(6.dp))
          }
        }
      }
    }
  }

  pendingConfirmAction?.let { (label, plan, launchX11After) ->
    val blocked = plan.policyDecision.blocked
    AlertDialog(
      onDismissRequest = { pendingConfirmAction = null },
      containerColor = SurfaceDark,
      title = {
        Text(
          text = if (blocked) VuzStrings.t(language, "Bị PolicyEngine Chặn", "Blocked by PolicyEngine") else label,
          color = if (blocked) RoseDanger else NeonCyan,
        )
      },
      text = {
        Column(
          modifier = Modifier.verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = if (language == AppLanguage.VI) plan.policyDecision.reasonVi else plan.policyDecision.reasonEn,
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
              text = plan.command,
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
              color = NeonCyan,
              modifier = Modifier.padding(10.dp),
            )
          }
          Text(
            text = "SHA-256: ${plan.scriptSha256}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = TextMuted,
          )
        }
      },
      confirmButton = {
        if (!blocked) {
          Button(
            onClick = {
              pendingConfirmAction = null
              dispatchVerifiedPlan(plan, launchX11After)
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("x11_confirm_execute_button"),
          ) {
            Text(VuzStrings.t(language, "Xác nhận & Chạy", "Confirm & Run"))
          }
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingConfirmAction = null }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Đóng", "Close"))
        }
      },
    )
  }

  if (showAddPresetDialog) {
    var presetTitle by remember { mutableStateOf("") }
    var presetCmd by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
      onDismissRequest = { showAddPresetDialog = false },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Tạo Preset An Toàn", "Create Safe Custom Preset"), color = NeonCyan) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = VuzStrings.t(
              language,
              "Mọi preset đều được kiểm duyệt mặc định từ chối (PolicyEngine Allowlist).",
              "Every custom preset is validated strictly against PolicyEngine default-deny allowlist.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          OutlinedTextField(
            value = presetTitle,
            onValueChange = { presetTitle = it; errorMsg = null },
            label = { Text(VuzStrings.t(language, "Tên Preset", "Preset Name")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("x11_preset_title_input"),
          )
          OutlinedTextField(
            value = presetCmd,
            onValueChange = { presetCmd = it; errorMsg = null },
            label = { Text(VuzStrings.t(language, "Lệnh Termux (Allowlist)", "Termux Command (Allowlisted)")) },
            minLines = 2,
            modifier = Modifier.fillMaxWidth().testTag("x11_preset_command_input"),
          )
          errorMsg?.let { err ->
            Text(err, style = MaterialTheme.typography.labelSmall, color = RoseDanger)
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            TermuxX11Manager.saveCustomPreset(context, presetTitle, presetCmd, language).fold(
              onSuccess = {
                customPresets = TermuxX11Manager.loadCustomPresets(context)
                showAddPresetDialog = false
                onShowBanner(VuzStrings.t(language, "Đã lưu preset mới.", "Custom preset saved."))
              },
              onFailure = { err ->
                errorMsg = err.message
              },
            )
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("x11_preset_save_button"),
        ) {
          Text(VuzStrings.t(language, "Kiểm duyệt & Lưu", "Validate & Save"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showAddPresetDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}
