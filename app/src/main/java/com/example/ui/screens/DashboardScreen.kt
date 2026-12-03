package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.NotificationEntity
import com.example.data.local.SystemSettingsState
import com.example.data.local.ToolConfigEntity
import com.example.data.local.ToolHistoryEntity
import com.example.data.model.*
import com.example.data.remote.AppUpdateInfo
import com.example.data.remote.NetworkStatus
import com.example.tools.ToolDefinitions
import com.example.ui.components.*
import com.example.ui.theme.*
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class QuickShortcut(
  val titleVi: String,
  val titleEn: String,
  val icon: ImageVector,
  val onClick: () -> Unit,
)

@Composable
fun DashboardScreen(
  session: AuthSessionState,
  language: AppLanguage,
  settings: SystemSettingsState,
  license: LicenseStatusSummary?,
  networkStatus: NetworkStatus,
  pendingSyncCount: Int,
  isSyncing: Boolean,
  notesCount: Int,
  pendingTodosCount: Int,
  monthExpenseVnd: Long,
  toolConfigs: List<ToolConfigEntity>,
  recentHistory: List<ToolHistoryEntity>,
  notifications: List<NotificationEntity>,
  onOpenPersonalTab: (PersonalTab, DailyUtilityTool) -> Unit,
  onOpenOnlineCenter: () -> Unit,
  onSyncNow: () -> Unit,
  onNavigateTools: () -> Unit,
  onNavigateAi: (String?) -> Unit,
  onNavigateLicenses: () -> Unit,
  onOpenTool: (ToolDefinition) -> Unit,
  onRefreshLicense: () -> Unit,
  onTransferDevice: () -> Unit,
  onMarkNotifsRead: () -> Unit,
  onOpenDevStudio: () -> Unit = {},
  availableUpdate: AppUpdateInfo? = null,
  onOpenUpdateDialog: () -> Unit = {},
) {
  var quickPrompt by remember { mutableStateOf("") }
  val favIds = remember(toolConfigs, settings.pinnedToolIdsCsv) {
    val pinned = settings.pinnedToolIdsCsv.split(",").filter { it.isNotBlank() }
    val dbFavs = toolConfigs.filter { it.isFavorite }.map { it.toolId }
    (dbFavs + pinned).toSet()
  }
  val favoriteTools = remember(favIds) {
    val list = ToolDefinitions.allTools.filter { it.id in favIds }
    if (list.isNotEmpty()) list else ToolDefinitions.allTools.take(6)
  }
  val unreadCount = notifications.count { !it.isRead }
  val dateFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }
  val vndFmt = remember { NumberFormat.getNumberInstance(Locale.US) }

  val categoryUsage = remember(recentHistory, language) {
    ToolCategory.entries.take(5).map { cat ->
      val label = if (language == AppLanguage.VI) cat.labelVi else cat.labelEn
      label to recentHistory.count { it.category == cat.id }
    }
  }

  val shortcuts = remember(onOpenPersonalTab, onOpenOnlineCenter) {
    listOf(
      QuickShortcut("Ghi chú", "Notes", Icons.Filled.EditNote) {
        onOpenPersonalTab(PersonalTab.NOTES, DailyUtilityTool.CALCULATOR)
      },
      QuickShortcut("Việc làm", "To-dos", Icons.Filled.Checklist) {
        onOpenPersonalTab(PersonalTab.TODOS, DailyUtilityTool.CALCULATOR)
      },
      QuickShortcut("Chi tiêu", "Budget", Icons.Filled.AccountBalanceWallet) {
        onOpenPersonalTab(PersonalTab.EXPENSES, DailyUtilityTool.CALCULATOR)
      },
      QuickShortcut("Máy tính", "Calc", Icons.Filled.Calculate) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.CALCULATOR)
      },
      QuickShortcut("Quét QR", "QR", Icons.Filled.QrCode2) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.QR)
      },
      QuickShortcut("Online", "Online", Icons.Filled.Public) {
        onOpenOnlineCenter()
      },
      QuickShortcut("Dev Studio", "Studio", Icons.Filled.Terminal) {
        onOpenDevStudio()
      },
    )
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(vertical = 12.dp),
  ) {
    // Compact Hero Header
    item {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(126.dp)
          .clip(RoundedCornerShape(16.dp)),
      ) {
        Image(
          painter = painterResource(id = R.drawable.img_vuz_hero),
          contentDescription = "Vuz Tool",
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg.copy(alpha = 0.56f))
            .padding(14.dp),
        ) {
          Row(
            modifier = Modifier.align(Alignment.TopEnd),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            PulsingStatusDot(online = networkStatus.isOnline)
            NeonBadge(
              text = if (networkStatus.isOnline) networkStatus.transportLabel else "OFFLINE",
              color = if (networkStatus.isOnline) EmeraldSuccess else AmberWarning,
            )
            if (pendingSyncCount > 0) {
              NeonBadge(text = "$pendingSyncCount", color = NeonCyan)
            }
          }
          Column(modifier = Modifier.align(Alignment.BottomStart)) {
            Text(
              text = VuzStrings.t(language, "Chào, ${session.username}", "Hi, ${session.username}"),
              style = MaterialTheme.typography.headlineSmall,
              color = TextPrimary,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = VuzStrings.t(language, "Tiện ích cá nhân • 73 Công cụ", "Daily Organizer • 73 Tools"),
              style = MaterialTheme.typography.labelMedium,
              color = TextSecondary,
            )
          }
        }
      }
    }

    if (availableUpdate?.hasUpdate == true) {
      item {
        CyberCard(
          modifier = Modifier.clickable { onOpenUpdateDialog() }.testTag("dashboard_update_banner"),
          accentColor = NeonCyan,
        ) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              Icon(Icons.Filled.SystemUpdate, contentDescription = null, tint = NeonCyan)
              Column {
                Text(
                  text = VuzStrings.t(language, "Cập nhật mới v${availableUpdate.latestVersion}", "Update v${availableUpdate.latestVersion} Ready"),
                  style = MaterialTheme.typography.titleSmall,
                  color = NeonCyan,
                  fontWeight = FontWeight.Bold,
                )
                Text(
                  text = VuzStrings.t(language, "Nhấn để xem chi tiết & cập nhật ngay", "Tap to view notes & update now"),
                  style = MaterialTheme.typography.labelSmall,
                  color = TextSecondary,
                )
              }
            }
            NeonBadge("UPDATE", EmeraldSuccess)
          }
        }
      }
    }

    // Today Metrics Row
    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CyberCard(
          modifier = Modifier.weight(1f).clickable { onOpenPersonalTab(PersonalTab.TODOS, DailyUtilityTool.CALCULATOR) },
          accentColor = SurfaceBorder,
        ) {
          Text(VuzStrings.t(language, "Việc", "Tasks"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          Text("$pendingTodosCount", style = MaterialTheme.typography.headlineSmall, color = NeonCyan, fontWeight = FontWeight.Bold)
          Text(VuzStrings.t(language, "$notesCount ghi chú", "$notesCount notes"), style = MaterialTheme.typography.labelSmall, color = TextMuted)
        }
        CyberCard(
          modifier = Modifier.weight(1f).clickable { onOpenPersonalTab(PersonalTab.EXPENSES, DailyUtilityTool.CALCULATOR) },
          accentColor = SurfaceBorder,
        ) {
          Text(VuzStrings.t(language, "Đã chi", "Spent"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          Text(
            text = "${vndFmt.format(monthExpenseVnd / 1000)}K",
            style = MaterialTheme.typography.headlineSmall,
            color = ElectricPurple,
            fontWeight = FontWeight.Bold,
          )
          Text("/ ${vndFmt.format(settings.monthlyBudgetVnd / 1000)}K", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        }
        CyberCard(
          modifier = Modifier.weight(1f).clickable { onSyncNow() },
          accentColor = SurfaceBorder,
        ) {
          Text("Sync", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          Text(
            text = if (isSyncing) "..." else if (pendingSyncCount == 0) "OK" else "$pendingSyncCount",
            style = MaterialTheme.typography.headlineSmall,
            color = if (pendingSyncCount == 0) EmeraldSuccess else AmberWarning,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = if (networkStatus.isOnline) VuzStrings.t(language, "Đồng bộ", "Sync now") else "Offline",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
          )
        }
      }
    }

    // Quick Shortcuts
    item {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(shortcuts) { sc ->
          Surface(
            modifier = Modifier
              .width(96.dp)
              .clickable(onClick = sc.onClick),
            color = SurfaceDark,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, SurfaceBorder),
          ) {
            Column(
              modifier = Modifier.padding(10.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Icon(sc.icon, contentDescription = null, tint = NeonCyan)
              Text(
                text = VuzStrings.t(language, sc.titleVi, sc.titleEn),
                style = MaterialTheme.typography.labelMedium,
                color = TextPrimary,
                maxLines = 1,
              )
            }
          }
        }
      }
    }

    // Animated Notification Banner
    item {
      AnimatedVisibility(
        visible = unreadCount > 0 || (settings.latestPublishedVersion != "2.0.0" && !settings.updatePaused),
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
      ) {
        val latest = notifications.firstOrNull()
        CyberCard(accentColor = ElectricPurple) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
              Icon(Icons.Filled.NotificationsActive, contentDescription = null, tint = ElectricPurple)
              Text(
                text = if (language == AppLanguage.VI) (latest?.titleVi ?: "Thông báo mới ($unreadCount)") else (latest?.titleEn ?: "Notifications ($unreadCount)"),
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            TextButton(onClick = onMarkNotifsRead) {
              Text(VuzStrings.t(language, "Đã đọc", "Read"), color = NeonCyan)
            }
          }
        }
      }
    }

    // Quick AI Input
    item {
      CyberCard(accentColor = SurfaceBorder) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedTextField(
            value = quickPrompt,
            onValueChange = { quickPrompt = it },
            placeholder = { Text(VuzStrings.t(language, "Hỏi nhanh Trợ lý AI...", "Ask AI Assistant...")) },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("dashboard_quick_ai_input"),
          )
          FilledIconButton(
            onClick = {
              val q = quickPrompt.trim()
              quickPrompt = ""
              onNavigateAi(q.ifBlank { null })
            },
            modifier = Modifier.size(52.dp).testTag("dashboard_quick_ai_send"),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
          ) {
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Open AI")
          }
        }
      }
    }

    // Local License Card
    if (session.sessionToken != "workspace") {
      item {
        CyberCard(accentColor = SurfaceBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = if (language == AppLanguage.VI) (license?.planNameVi ?: "Miễn phí") else (license?.planNameEn ?: "Free"),
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
              )
              val expText = license?.expiresAt?.let { dateFmt.format(Date(it)) } ?: VuzStrings.t(language, "Không giới hạn", "Unlimited")
              Text(text = expText, style = MaterialTheme.typography.labelSmall, color = NeonCyan)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
              NeonBadge(
                text = if (license?.isActive == true) "ACTIVE" else "EXPIRED",
                color = if (license?.isActive == true) EmeraldSuccess else RoseDanger,
              )
              OutlinedButton(onClick = onNavigateLicenses, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(VuzStrings.t(language, "Gói", "Plans"))
              }
            }
          }
        }
      }
    }

    // Pinned Tools
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = VuzStrings.t(language, "Công cụ ghim", "Pinned Tools"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
        TextButton(onClick = onNavigateTools) {
          Text(VuzStrings.t(language, "Tất cả (67)", "All (67)"), color = NeonCyan)
        }
      }
      LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(favoriteTools, key = { it.id }) { tool ->
          Surface(
            modifier = Modifier
              .width(180.dp)
              .clickable { onOpenTool(tool) },
            color = SurfaceElevated,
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
                  text = if (language == AppLanguage.VI) tool.category.labelVi else tool.category.labelEn,
                  color = NeonCyan,
                )
                RiskBadge(risk = tool.risk, lang = language)
              }
              Spacer(Modifier.height(8.dp))
              Text(
                text = if (language == AppLanguage.VI) tool.nameVi else tool.nameEn,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }

    item {
      CyberBarChart(
        title = VuzStrings.t(language, "Lượt chạy theo nhóm", "Runs by Category"),
        entries = categoryUsage,
      )
    }

    item {
      Text(
        text = VuzStrings.t(language, "Gần đây", "Recent"),
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )
    }
    if (recentHistory.isEmpty()) {
      item {
        CyberCard {
          Text(
            text = VuzStrings.t(language, "Chưa có hoạt động nào.", "No recent activity yet."),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
        }
      }
    } else {
      items(recentHistory.take(5), key = { it.id }) { h ->
        CyberCard(
          modifier = Modifier.animateItem(),
          accentColor = SurfaceBorder,
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(text = h.toolName, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
              Text(text = h.outputSummary, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            NeonBadge(text = "${h.durationMs}ms", color = if (h.success) EmeraldSuccess else RoseDanger)
          }
        }
      }
    }
  }
}
