package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Warning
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
import com.example.security.DistributionPolicy
import com.example.tools.*
import com.example.ui.theme.*

private enum class BundleUpdateScope {
  VUZ_ONLY,
  BOT_ONLY,
  FULL_BUNDLE,
}

/**
 * Setup Center card comparing installed Termux `vuz`, `vuzbot` v1.2.0, and bundled `py_tools`
 * versions against APK assets, exposing Check, Update vuz, Update Bot, and Update All (SHA-256).
 */
@Composable
fun VuzCliVersionCard(
  language: AppLanguage,
  context: Context,
  onShowBanner: (String) -> Unit,
  onAuditAction: (String, String, String) -> Unit = { _, _, _ -> },
) {
  val cliStatus by VuzScriptManager.statusState.collectAsStateWithLifecycle()
  val botStatus by VuzScriptManager.botStatusState.collectAsStateWithLifecycle()
  val pyBundle by VuzScriptManager.pyToolsState.collectAsStateWithLifecycle()
  var pendingConfirmScope by remember { mutableStateOf<BundleUpdateScope?>(null) }

  LaunchedEffect(Unit) {
    VuzScriptManager.refreshBundledMetadata(context)
  }

  val needsVuzUpdate = cliStatus.syncStatus != VuzCliSyncStatus.UP_TO_DATE
  val needsBotUpdate = botStatus.syncStatus != VuzCliSyncStatus.UP_TO_DATE
  val accent = when (cliStatus.syncStatus) {
    VuzCliSyncStatus.UP_TO_DATE -> EmeraldSuccess
    VuzCliSyncStatus.OUTDATED, VuzCliSyncStatus.MISSING -> RoseDanger
    VuzCliSyncStatus.UNVERIFIED -> AmberWarning
  }
  val statusText = when (cliStatus.syncStatus) {
    VuzCliSyncStatus.UP_TO_DATE -> stringResource(R.string.vuz_cli_up_to_date, cliStatus.bundledVersion)
    VuzCliSyncStatus.OUTDATED -> stringResource(
      R.string.vuz_cli_outdated,
      cliStatus.installedVersion ?: "?",
      cliStatus.bundledVersion,
    )
    VuzCliSyncStatus.MISSING -> stringResource(R.string.vuz_cli_missing, cliStatus.bundledVersion)
    VuzCliSyncStatus.UNVERIFIED -> stringResource(R.string.vuz_cli_unverified, cliStatus.bundledVersion)
  }
  val botStatusText = when (botStatus.syncStatus) {
    VuzCliSyncStatus.UP_TO_DATE -> stringResource(R.string.vuzbot_up_to_date, botStatus.bundledVersion)
    VuzCliSyncStatus.OUTDATED -> stringResource(
      R.string.vuzbot_outdated,
      botStatus.installedVersion ?: "?",
      botStatus.bundledVersion,
    )
    VuzCliSyncStatus.MISSING -> stringResource(R.string.vuzbot_missing, botStatus.bundledVersion)
    VuzCliSyncStatus.UNVERIFIED -> stringResource(R.string.vuzbot_unverified, botStatus.bundledVersion)
  }

  CyberCard(accentColor = accent.copy(alpha = 0.65f)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = if (cliStatus.syncStatus == VuzCliSyncStatus.UP_TO_DATE) Icons.Filled.CheckCircle else Icons.Filled.SystemUpdate,
          contentDescription = stringResource(R.string.vuz_cli_card_title),
          tint = accent,
          modifier = Modifier.size(20.dp),
        )
        Column {
          Text(
            text = stringResource(R.string.vuz_cli_card_title),
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = statusText,
            style = MaterialTheme.typography.bodySmall,
            color = accent,
          )
        }
      }
      NeonBadge("v${cliStatus.bundledVersion}", NeonCyan)
    }

    Spacer(Modifier.height(6.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
        Icon(Icons.Filled.SmartToy, contentDescription = null, tint = ElectricPurple, modifier = Modifier.size(16.dp))
        Text(botStatusText, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
      }
      NeonBadge("Bot v${botStatus.bundledVersion} • ${pyBundle.tools.size} Py", ElectricPurple)
    }

    if (cliStatus.bundledSha256.isNotBlank()) {
      Spacer(Modifier.height(4.dp))
      Text(
        text = "vuz SHA-256: ${cliStatus.bundledSha256.take(12)}... • bot: ${botStatus.bundledSha256.take(12)}...",
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
        color = TextMuted,
      )
    }

    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      OutlinedButton(
        onClick = {
          val (_, msg) = PrivilegeAndTermuxBridge.probeInstalledVuzVersion(context, onAuditAction)
          PrivilegeAndTermuxBridge.probeInstalledVuzBotVersion(context, onAuditAction)
          onShowBanner(msg)
        },
        enabled = DistributionPolicy.allowTermuxBridge,
        modifier = Modifier.heightIn(min = 48.dp).testTag("setup_center_check_vuz_button"),
      ) {
        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.vuz_cli_check_button), maxLines = 1)
      }
      if (needsVuzUpdate) {
        Button(
          onClick = { pendingConfirmScope = BundleUpdateScope.VUZ_ONLY },
          enabled = DistributionPolicy.allowTermuxBridge,
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("setup_center_update_vuz_button"),
        ) {
          Icon(Icons.Filled.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.vuz_cli_update_button), maxLines = 1)
        }
      }
    }

    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      if (needsBotUpdate) {
        FilledTonalButton(
          onClick = { pendingConfirmScope = BundleUpdateScope.BOT_ONLY },
          enabled = DistributionPolicy.allowTermuxBridge,
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("setup_center_update_bot_button"),
        ) {
          Icon(Icons.Filled.SmartToy, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(stringResource(R.string.vuzbot_update_button), maxLines = 1)
        }
      }
      FilledTonalButton(
        onClick = { pendingConfirmScope = BundleUpdateScope.FULL_BUNDLE },
        enabled = DistributionPolicy.allowTermuxBridge,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("setup_center_update_bundle_button"),
      ) {
        Text(stringResource(R.string.vuz_bundle_update_button), maxLines = 1)
      }
      OutlinedButton(
        onClick = {
          val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
          cm.setPrimaryClip(ClipData.newPlainText("Termux 1-line Fix", VuzScriptManager.oneLineTermuxBootstrapCommand()))
          onShowBanner(
            VuzStrings.t(
              language,
              "Đã chép lệnh cài/sửa Termux 1 dòng. Mở Termux, dán & nhấn Enter!",
              "Copied 1-line Termux setup command. Paste into Termux and press Enter!",
            ),
          )
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("setup_center_copy_bootstrap_btn"),
      ) {
        Icon(
          Icons.Filled.ContentCopy,
          contentDescription = VuzStrings.t(language, "Chép lệnh sửa 1 dòng", "Copy 1-Line Fix"),
          modifier = Modifier.size(16.dp),
        )
      }
    }
  }

  pendingConfirmScope?.let { scopeChoice ->
    val (targetLabel, verLabel, shaLabel) = when (scopeChoice) {
      BundleUpdateScope.VUZ_ONLY -> Triple(VuzScriptManager.TARGET_VUZ_PATH, cliStatus.bundledVersion, cliStatus.bundledSha256)
      BundleUpdateScope.BOT_ONLY -> Triple(VuzScriptManager.TARGET_BOT_PATH, botStatus.bundledVersion, botStatus.bundledSha256)
      BundleUpdateScope.FULL_BUNDLE -> Triple(
        "vuz + vuzbot + ~/.vuztool/py_tools/ (${pyBundle.tools.size} Py)",
        "${cliStatus.bundledVersion} / Bot ${botStatus.bundledVersion}",
        cliStatus.bundledSha256,
      )
    }
    VuzCliUpdateConfirmDialog(
      language = language,
      targetPathLabel = targetLabel,
      bundledVersion = verLabel,
      bundledSha256 = shaLabel,
      onDismiss = { pendingConfirmScope = null },
      onConfirm = {
        pendingConfirmScope = null
        val (_, msg) = when (scopeChoice) {
          BundleUpdateScope.VUZ_ONLY -> PrivilegeAndTermuxBridge.dispatchVerifiedVuzScriptUpdate(context, onAuditAction)
          BundleUpdateScope.BOT_ONLY -> PrivilegeAndTermuxBridge.dispatchVerifiedVuzBotUpdate(context, onAuditAction)
          BundleUpdateScope.FULL_BUNDLE -> PrivilegeAndTermuxBridge.dispatchVerifiedBundleUpdate(context, includePyTools = true, onAuditAction)
        }
        onShowBanner(msg)
      },
    )
  }
}

/**
 * Plain-Vietnamese + English error banner with 1-tap repair button when Termux execution
 * fails due to an outdated or missing `vuz` / `vuzbot` script.
 */
@Composable
fun VuzCliDiagnosticBanner(
  language: AppLanguage,
  context: Context,
  execState: TermuxExecState,
  onShowBanner: (String) -> Unit,
  onAuditAction: (String, String, String) -> Unit = { _, _, _ -> },
  onOpenSetupCenter: (() -> Unit)? = null,
) {
  val diagnosis = remember(execState.command, execState.stdout, execState.stderr, execState.exitCode) {
    VuzScriptManager.diagnoseCliFailure(
      command = execState.command,
      stdout = execState.stdout,
      stderr = execState.stderr,
      exitCode = execState.exitCode,
    )
  } ?: return

  val cliStatus by VuzScriptManager.statusState.collectAsStateWithLifecycle()
  val botStatus by VuzScriptManager.botStatusState.collectAsStateWithLifecycle()
  var showUpdateConfirm by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    VuzScriptManager.refreshBundledMetadata(context)
  }

  CyberCard(accentColor = RoseDanger.copy(alpha = 0.8f)) {
    Row(
      modifier = Modifier.fillMaxWidth().testTag("vuz_cli_error_diagnosis_card"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(Icons.Filled.Warning, contentDescription = null, tint = RoseDanger, modifier = Modifier.size(20.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = VuzStrings.t(language, diagnosis.titleVi, diagnosis.titleEn),
          style = MaterialTheme.typography.titleSmall,
          color = RoseDanger,
          fontWeight = FontWeight.Bold,
        )
        Text(
          text = VuzStrings.t(language, diagnosis.messageVi, diagnosis.messageEn),
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      Button(
        onClick = {
          val needsSetupCenter = diagnosis.kind in setOf(
            VuzCliFailureKind.EXTERNAL_APPS_OR_PERMISSION,
            VuzCliFailureKind.PORT_OR_CONNECTION_REFUSED,
            VuzCliFailureKind.TIMEOUT,
            VuzCliFailureKind.NETWORK_OR_PKG,
            VuzCliFailureKind.MISSING_PYTHON,
          )
          if (needsSetupCenter && onOpenSetupCenter != null) {
            onOpenSetupCenter()
          } else if (needsSetupCenter) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Termux Fix", VuzScriptManager.copyableFixCommandFor(diagnosis.kind)))
            onShowBanner(VuzStrings.t(language, "Đã chép lệnh sửa. Dán vào Termux để khắc phục.", "Copied fix command. Paste in Termux."))
          } else {
            showUpdateConfirm = true
          }
        },
        colors = ButtonDefaults.buttonColors(containerColor = AmberWarning, contentColor = ObsidianBg),
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_cli_one_tap_fix_button"),
      ) {
        Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(VuzStrings.t(language, diagnosis.fixLabelVi, diagnosis.fixLabelEn), fontWeight = FontWeight.SemiBold, maxLines = 1)
      }
      OutlinedButton(
        onClick = {
          val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
          cm.setPrimaryClip(ClipData.newPlainText("Termux Fix", VuzScriptManager.copyableFixCommandFor(diagnosis.kind)))
          onShowBanner(VuzStrings.t(language, "Đã chép lệnh sửa Termux vào Clipboard.", "Copied Termux fix command."))
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("vuz_cli_copy_fix_button"),
      ) {
        Icon(Icons.Filled.ContentCopy, contentDescription = VuzStrings.t(language, "Chép lệnh sửa", "Copy fix"), modifier = Modifier.size(16.dp))
      }
    }
  }

  if (showUpdateConfirm) {
    val isBotFix = diagnosis.kind == VuzCliFailureKind.OUTDATED_OR_MISSING_BOT
    VuzCliUpdateConfirmDialog(
      language = language,
      targetPathLabel = if (isBotFix) VuzScriptManager.TARGET_BOT_PATH else VuzScriptManager.TARGET_VUZ_PATH,
      bundledVersion = if (isBotFix) botStatus.bundledVersion else cliStatus.bundledVersion,
      bundledSha256 = if (isBotFix) botStatus.bundledSha256 else cliStatus.bundledSha256,
      onDismiss = { showUpdateConfirm = false },
      onConfirm = {
        showUpdateConfirm = false
        val (_, msg) = if (isBotFix) {
          PrivilegeAndTermuxBridge.dispatchVerifiedVuzBotUpdate(context, onAuditAction)
        } else {
          PrivilegeAndTermuxBridge.dispatchVerifiedVuzScriptUpdate(context, onAuditAction)
        }
        onShowBanner(msg)
      },
    )
  }
}

@Composable
private fun VuzCliUpdateConfirmDialog(
  language: AppLanguage,
  targetPathLabel: String = VuzScriptManager.TARGET_VUZ_PATH,
  bundledVersion: String,
  bundledSha256: String,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = {
      Text(
        text = stringResource(R.string.vuz_cli_confirm_title),
        color = NeonCyan,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = stringResource(
            R.string.vuz_cli_confirm_body,
            targetPathLabel,
            bundledVersion,
            bundledSha256.take(16).ifBlank { "verified" },
          ),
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
            text = "Target: $targetPathLabel\nSHA-256: $bundledSha256",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = EmeraldSuccess,
            modifier = Modifier.padding(10.dp),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        modifier = Modifier.heightIn(min = 48.dp).testTag("vuz_cli_confirm_update_button"),
      ) {
        Text(stringResource(R.string.vuz_cli_confirm_ok))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(VuzStrings.t(language, "Hủy", "Cancel"))
      }
    },
  )
}
