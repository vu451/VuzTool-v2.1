package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.common.VuzErrorRegistry
import com.example.data.local.AppMode
import com.example.data.local.SystemSettingsState
import com.example.data.model.AppLanguage
import com.example.data.remote.BackendProbeResult
import com.example.data.remote.NetworkStatus
import com.example.security.DistributionPolicy
import com.example.tools.*
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupCenterSheet(
  language: AppLanguage,
  appMode: AppMode,
  settings: SystemSettingsState,
  networkStatus: NetworkStatus,
  backendProbe: BackendProbeResult?,
  hasGoogleSignIn: Boolean,
  onDismiss: () -> Unit,
  onNavigateSettings: () -> Unit,
  onOpenDevTab: (StudioTab) -> Unit,
  onShowBanner: (String) -> Unit,
  onAuditAction: (String, String, String) -> Unit = { _, _, _ -> },
) {
  val context = LocalContext.current
  var refreshTick by remember { mutableIntStateOf(0) }
  var expandedJargonIds by remember { mutableStateOf(emptySet<String>()) }

  val notifLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission(),
  ) { granted ->
    refreshTick += 1
    onShowBanner(
      if (granted) VuzStrings.t(language, "Đã bật quyền thông báo.", "Notification permission granted.")
      else VuzStrings.t(language, "Quyền thông báo chưa được cấp.", "Notification permission was denied."),
    )
  }

  val snapshot = remember(
    refreshTick,
    appMode,
    settings,
    networkStatus,
    backendProbe,
    hasGoogleSignIn,
  ) {
    SetupCenterEngine.collectSnapshot(
      context = context,
      appMode = appMode,
      settings = settings,
      networkStatus = networkStatus,
      backendProbe = backendProbe,
      hasGoogleSignIn = hasGoogleSignIn,
    )
  }

  fun handleFix(item: SetupCheckItem) {
    when (item.fixAction) {
      SetupFixAction.OPEN_SETTINGS -> {
        onDismiss()
        onNavigateSettings()
      }
      SetupFixAction.REQUEST_NOTIFICATIONS -> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
          refreshTick += 1
        }
      }
      SetupFixAction.OPEN_APP_PERMISSIONS -> {
        runCatching {
          context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
          )
        }
      }
      SetupFixAction.OPEN_DEV_TERMUX -> {
        onDismiss()
        onOpenDevTab(StudioTab.TERMUX_DOCTOR)
      }
      SetupFixAction.OPEN_DEV_X11 -> {
        onDismiss()
        onOpenDevTab(StudioTab.DESKTOP_X11)
      }
      SetupFixAction.OPEN_DEV_ECOSYSTEM -> {
        onDismiss()
        onOpenDevTab(StudioTab.ECOSYSTEM)
      }
      SetupFixAction.COPY_TERMUX_ALLOW_EXT -> {
        val cmd = "mkdir -p ~/.termux && grep -q '^allow-external-apps=true' ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps=true' >> ~/.termux/termux.properties && termux-reload-settings"
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("vztool_termux_setup", cmd))
        onAuditAction("setup_center", "Copied allow-external-apps setup command", "INFO")
        val launch = VuzKitManager.launchTermuxInteractiveIntent(context)
        if (launch != null) {
          onShowBanner(VuzStrings.t(language, "Đã chép lệnh bật allow-external-apps. Hãy dán vào Termux.", "Copied allow-external-apps command. Paste in Termux."))
          runCatching { context.startActivity(launch) }
        } else {
          onShowBanner(VuzStrings.t(language, "Đã sao chép lệnh cấu hình Termux.", "Copied Termux setup command."))
        }
      }
      SetupFixAction.NONE -> Unit
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    modifier = Modifier.testTag("setup_center_sheet"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
        .navigationBarsPadding(),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            VuzStrings.t(language, "Trung tâm Thiết lập & Kiểm tra", "Setup & Diagnostics Center"),
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
          )
          Text(
            VuzStrings.t(
              language,
              "Hoàn tất ${snapshot.passedCount}/${snapshot.totalCount} mục (${snapshot.completionPercent}%)",
              "Completed ${snapshot.passedCount}/${snapshot.totalCount} checks (${snapshot.completionPercent}%)",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = NeonCyan,
          )
        }
        NeonBadge(
          text = if (appMode == AppMode.DEVELOPER) "DEV" else VuzStrings.t(language, "CƠ BẢN", "BASIC"),
          color = if (appMode == AppMode.DEVELOPER) ElectricPurple else NeonCyan,
        )
      }

      LinearProgressIndicator(
        progress = { snapshot.completionPercent / 100f },
        color = if (snapshot.completionPercent >= 80) EmeraldSuccess else NeonCyan,
        trackColor = SurfaceBorder,
        modifier = Modifier.fillMaxWidth().height(6.dp),
      )

      LazyColumn(
        modifier = Modifier.weight(1f, fill = false).heightIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        items(snapshot.items, key = { it.id }) { item ->
          val accent = when (item.state) {
            SetupCheckState.PASS -> EmeraldSuccess
            SetupCheckState.WARN -> AmberWarning
            SetupCheckState.FAIL -> RoseDanger
          }
          val statusIcon = when (item.state) {
            SetupCheckState.PASS -> Icons.Filled.CheckCircle
            SetupCheckState.WARN -> Icons.Filled.Warning
            SetupCheckState.FAIL -> Icons.Filled.Error
          }
          val jargonOpen = item.id in expandedJargonIds

          CyberCard(accentColor = accent.copy(alpha = 0.55f)) {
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
                Icon(statusIcon, contentDescription = item.state.name, tint = accent, modifier = Modifier.size(20.dp))
                Text(
                  text = VuzStrings.t(language, item.titleVi, item.titleEn),
                  style = MaterialTheme.typography.titleSmall,
                  color = TextPrimary,
                  fontWeight = FontWeight.SemiBold,
                )
              }
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (item.jargon != null) {
                  IconButton(
                    onClick = {
                      expandedJargonIds = if (jargonOpen) expandedJargonIds - item.id else expandedJargonIds + item.id
                    },
                    modifier = Modifier.minimumInteractiveComponentSize().testTag("setup_jargon_${item.id}"),
                  ) {
                    Icon(
                      Icons.Filled.Info,
                      contentDescription = item.jargon.term,
                      tint = NeonCyan,
                      modifier = Modifier.size(18.dp),
                    )
                  }
                }
                NeonBadge(
                  text = buildString {
                    append(if (item.required) VuzStrings.t(language, "Bắt buộc", "Required") else VuzStrings.t(language, "Tùy chọn", "Optional"))
                    append(" • ~${item.estMinutes}p")
                  },
                  color = if (item.required) AmberWarning else TextMuted,
                )
              }
            }

            Spacer(Modifier.height(4.dp))
            Text(
              text = VuzStrings.t(language, item.reasonVi, item.reasonEn),
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )

            item.errorCode?.let { code ->
              SetupCenterEngine.errorHelpLine(code, language)?.let { help ->
                Spacer(Modifier.height(4.dp))
                Text(help, style = MaterialTheme.typography.labelSmall, color = accent)
              }
            }

            AnimatedVisibility(visible = jargonOpen && item.jargon != null) {
              item.jargon?.let { j ->
                Surface(
                  color = ObsidianBg,
                  shape = RoundedCornerShape(10.dp),
                  border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.4f)),
                  modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                ) {
                  Text(
                    text = "${j.term}: ${VuzStrings.t(language, j.explainVi, j.explainEn)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonCyan,
                    modifier = Modifier.padding(8.dp),
                  )
                }
              }
            }

            if (item.state != SetupCheckState.PASS && item.fixAction != SetupFixAction.NONE) {
              Spacer(Modifier.height(8.dp))
              FilledTonalButton(
                onClick = { handleFix(item) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("setup_fix_${item.id}"),
              ) {
                Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(VuzStrings.t(language, "Sửa giúp tôi", "Fix for me"))
              }
            }
          }
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
          onClick = { refreshTick += 1 },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("setup_center_recheck_button"),
        ) {
          Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(VuzStrings.t(language, "Kiểm tra lại", "Re-check"), maxLines = 1)
        }
        Button(
          onClick = {
            val report = VuzErrorRegistry.buildRedactedDiagnosticReport(
              appMode = appMode,
              channel = "${settings.updateChannel} (${DistributionPolicy.channel.id})",
              isOnline = networkStatus.isOnline,
              transportLabel = networkStatus.transportLabel,
              backendReachable = backendProbe?.reachable == true,
              lastErrorOrStatus = backendProbe?.detail.orEmpty(),
              checklistLines = snapshot.toSummaryLines(language),
            )
            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cb.setPrimaryClip(ClipData.newPlainText("vztool_diag_report", report))
            onShowBanner(VuzStrings.t(language, "Đã sao chép báo cáo chẩn đoán (đã ẩn khóa/bí mật).", "Copied redacted diagnostic report."))
          },
          modifier = Modifier.weight(1.2f).heightIn(min = 48.dp).testTag("setup_center_copy_report_button"),
        ) {
          Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(VuzStrings.t(language, "Chép báo cáo", "Copy Report"), maxLines = 1)
        }
      }

      TextButton(
        onClick = onDismiss,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("setup_center_later_button"),
      ) {
        Text(VuzStrings.t(language, "Để sau", "Later"), color = TextSecondary)
      }
      Spacer(Modifier.height(4.dp))
    }
  }
}
