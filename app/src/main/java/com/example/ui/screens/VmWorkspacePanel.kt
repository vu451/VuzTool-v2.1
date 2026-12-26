package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WarningAmber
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
import com.example.tools.*
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*

@Composable
fun VmWorkspacePanel(
  language: AppLanguage,
  context: Context,
  isProUser: Boolean,
  execRunning: Boolean,
  onShowBanner: (String) -> Unit,
  onRequestStartProfile: (X11DesktopProfile) -> Unit,
  onRequestStopAll: () -> Unit,
) {
  val vmState by VmWorkspaceManager.state.collectAsStateWithLifecycle()
  val maxSessions = VmWorkspaceManager.maxSessionsForTier(isProUser)

  LaunchedEffect(context) {
    VmWorkspaceManager.refreshMemoryStats(context)
  }

  CyberCard(
    modifier = Modifier.testTag("vm_workspace_panel"),
    accentColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.Memory,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = VuzStrings.t(language, "VM Panel (Máy ảo / Desktop)", "VM Panel (Virtual Workspace)"),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
          )
        }
        Spacer(Modifier.height(2.dp))
        Text(
          text = VuzStrings.t(
            language,
            "Ước tính RAM/CPU theo profile Termux:X11 • Chế độ ${if (isProUser) "Key Pro 24h" else "Free"} (${vmState.activeCount}/$maxSessions phiên).",
            "RAM/CPU budget per Termux:X11 profile • ${if (isProUser) "24h Pro Key" else "Free"} (${vmState.activeCount}/$maxSessions active).",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      IconButton(
        onClick = { VmWorkspaceManager.refreshMemoryStats(context) },
        modifier = Modifier
          .size(48.dp)
          .testTag("vm_refresh_ram_button"),
      ) {
        Icon(
          imageVector = Icons.Filled.Refresh,
          contentDescription = VuzStrings.t(language, "Cập nhật RAM", "Refresh RAM"),
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      NeonBadge(
        text = if (vmState.availableRamMb > 0L) {
          "RAM ${vmState.availableRamMb}/${vmState.totalRamMb} MB"
        } else {
          "RAM N/A"
        },
        color = MaterialTheme.colorScheme.secondary,
      )
      NeonBadge(
        text = "${vmState.activeCount}/$maxSessions ${VuzStrings.t(language, "phiên", "sessions")}",
        color = if (vmState.activeCount >= maxSessions) AmberWarning else EmeraldSuccess,
      )
      if (vmState.reservedRamMb > 0) {
        NeonBadge("~${vmState.reservedRamMb} MB reserved", ElectricPurple)
      }
    }

    val runningSessions = vmState.sessions.filter { it.status == VmSessionStatus.RUNNING }
    if (runningSessions.isNotEmpty()) {
      Spacer(Modifier.height(10.dp))
      runningSessions.forEach { session ->
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
          border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = session.title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text = "~${session.estimatedRamMb} MB RAM • ${session.estimatedCpuCores} vCPU",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            TextButton(
              onClick = {
                VmWorkspaceManager.stopSession(session.sessionId)
                onRequestStopAll()
              },
              modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("vm_stop_session_${session.profileId}"),
            ) {
              Icon(Icons.Filled.Stop, contentDescription = null, tint = RoseDanger, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Dừng", "Stop"), color = RoseDanger)
            }
          }
        }
      }
    }

    Spacer(Modifier.height(10.dp))
    val quickProfiles = TermuxX11Manager.profiles.take(4)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      quickProfiles.forEach { profile ->
        val est = VmWorkspaceManager.estimateProfileResources(profile)
        val decision = VmWorkspaceManager.canStartSession(
          profileId = profile.id,
          isProUser = isProUser,
          availableRamMb = vmState.availableRamMb,
          currentSessions = vmState.sessions,
        )
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(
            0.75.dp,
            if (decision.lowRamWarning) AmberWarning.copy(alpha = 0.6f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
          ),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = if (language == AppLanguage.VI) est.labelVi else est.labelEn,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
              )
              Text(
                text = "~${est.estimatedRamMb} MB • ${est.estimatedCpuCores} vCPU",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            if (decision.lowRamWarning) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Icon(
                  imageVector = Icons.Filled.WarningAmber,
                  contentDescription = null,
                  tint = AmberWarning,
                  modifier = Modifier.size(14.dp),
                )
                Text(
                  text = if (language == AppLanguage.VI) decision.reasonVi else decision.reasonEn,
                  style = MaterialTheme.typography.labelSmall,
                  color = AmberWarning,
                )
              }
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              FilledTonalButton(
                onClick = {
                  if (!decision.allowed) {
                    onShowBanner(if (language == AppLanguage.VI) decision.reasonVi else decision.reasonEn)
                  } else {
                    onRequestStartProfile(profile)
                  }
                },
                enabled = !execRunning,
                modifier = Modifier
                  .weight(1f)
                  .heightIn(min = 48.dp)
                  .testTag("vm_start_${profile.id}"),
              ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(VuzStrings.t(language, "Khởi chạy", "Start"), maxLines = 1)
              }
              OutlinedButton(
                onClick = {
                  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                  cm?.setPrimaryClip(ClipData.newPlainText("vuz_vm_cmd", profile.launchCommand))
                  onShowBanner(VuzStrings.t(language, "Đã sao chép lệnh khởi chạy.", "Copied launch command."))
                },
                modifier = Modifier
                  .heightIn(min = 48.dp)
                  .testTag("vm_copy_${profile.id}"),
              ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = VuzStrings.t(language, "Chép lệnh", "Copy command"), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(VuzStrings.t(language, "Chép", "Copy"), maxLines = 1)
              }
            }
          }
        }
      }
    }
  }
}
