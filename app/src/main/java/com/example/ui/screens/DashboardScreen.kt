package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.example.tools.HardwareTorchHelper
import com.example.tools.ToolDefinitions
import com.example.ui.components.*
import com.example.ui.theme.*
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class QuickShortcut(
  val groupKey: String,
  val titleVi: String,
  val titleEn: String,
  val icon: ImageVector,
  val accent: Color,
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
  onOpenDevStudio: (StudioTab?) -> Unit = {},
  availableUpdate: AppUpdateInfo? = null,
  onOpenUpdateDialog: () -> Unit = {},
) {
  val context = LocalContext.current
  var quickPrompt by remember { mutableStateOf("") }
  var selectedFeedFilter by remember { mutableStateOf("ALL") }
  val hasFlash = remember { HardwareTorchHelper.isFlashAvailable(context) }
  var quickTorchOn by remember { mutableStateOf(false) }
  val deviceHealth = remember { HardwareTorchHelper.readEverydayHealth(context) }

  DisposableEffect(Unit) {
    onDispose {
      if (quickTorchOn) HardwareTorchHelper.setTorch(context, false)
    }
  }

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

  val shortcuts = remember(onOpenPersonalTab, onOpenOnlineCenter, onOpenDevStudio, onNavigateAi) {
    listOf(
      QuickShortcut("DAILY", "Pomodoro", "Pomodoro", Icons.Filled.AvTimer, NeonCyan) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.POMODORO)
      },
      QuickShortcut("DAILY", "Két MK", "Vault", Icons.Filled.Key, ElectricPurple) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.VAULT)
      },
      QuickShortcut("DEV", "JSON/JWT", "JSON/JWT", Icons.Filled.DataObject, EmeraldSuccess) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.DEV_WORKBENCH)
      },
      QuickShortcut("DAILY", "Đèn & Bill", "Torch & Bill", Icons.Filled.FlashlightOn, NeonCyan) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.EVERYDAY)
      },
      QuickShortcut("DAILY", "Ghi chú", "Notes", Icons.Filled.EditNote, ElectricPurple) {
        onOpenPersonalTab(PersonalTab.NOTES, DailyUtilityTool.CALCULATOR)
      },
      QuickShortcut("DAILY", "Việc làm", "To-dos", Icons.Filled.Checklist, EmeraldSuccess) {
        onOpenPersonalTab(PersonalTab.TODOS, DailyUtilityTool.CALCULATOR)
      },
      QuickShortcut("DAILY", "Chi tiêu", "Budget", Icons.Filled.AccountBalanceWallet, AmberWarning) {
        onOpenPersonalTab(PersonalTab.EXPENSES, DailyUtilityTool.CALCULATOR)
      },
      QuickShortcut("DAILY", "Máy tính", "Calc", Icons.Filled.Calculate, NeonCyan) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.CALCULATOR)
      },
      QuickShortcut("DAILY", "Quét QR", "QR", Icons.Filled.QrCode2, ElectricPurple) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.QR)
      },
      QuickShortcut("DEV", "Code Studio", "Code IDE", Icons.Filled.Code, NeonCyan) {
        onOpenDevStudio(StudioTab.EDITOR)
      },
      QuickShortcut("DEV", "AI Copilot", "AI Hub", Icons.Filled.AutoAwesome, ElectricPurple) {
        onNavigateAi(null)
      },
      QuickShortcut("NET", "Mạng & Web", "Online", Icons.Filled.Public, EmeraldSuccess) {
        onOpenOnlineCenter()
      },
      QuickShortcut("SYS", "Phần cứng", "Hardware", Icons.Filled.Memory, AmberWarning) {
        onOpenDevStudio(StudioTab.HARDWARE)
      },
    )
  }

  val visibleShortcuts = remember(shortcuts, selectedFeedFilter) {
    if (selectedFeedFilter == "ALL") shortcuts else shortcuts.filter { it.groupKey == selectedFeedFilter }
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(vertical = 12.dp),
  ) {
    // 1. Autonova-Style Top Greeting & Status Header
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          modifier = Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Box(
            modifier = Modifier
              .size(44.dp)
              .clip(CircleShape)
              .background(
                Brush.linearGradient(listOf(ElectricPurple, NeonCyanDim))
              )
              .border(1.5.dp, NeonCyan.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = session.username.firstOrNull()?.uppercaseChar()?.toString() ?: "V",
              style = MaterialTheme.typography.titleMedium,
              color = TextPrimary,
              fontWeight = FontWeight.Bold,
            )
          }
          Column {
            Text(
              text = VuzStrings.t(language, "Chào, ${session.username}", "Hello, ${session.username}"),
              style = MaterialTheme.typography.titleLarge,
              color = TextPrimary,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              PulsingStatusDot(online = networkStatus.isOnline)
              Text(
                text = buildString {
                  append(if (networkStatus.isOnline) networkStatus.transportLabel else "OFFLINE")
                  append(" • Pin ${deviceHealth.batteryPercent}% • ${"%.1f".format(deviceHealth.freeStorageGb)}GB")
                },
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 1,
              )
            }
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          FilledTonalIconButton(
            onClick = { onOpenDevStudio(StudioTab.EDITOR) },
            colors = IconButtonDefaults.filledTonalIconButtonColors(
              containerColor = SurfaceElevated,
              contentColor = NeonCyan,
            ),
            modifier = Modifier.size(44.dp).testTag("dashboard_code_shortcut_btn"),
          ) {
            Icon(Icons.Filled.Terminal, contentDescription = "Code Studio", modifier = Modifier.size(20.dp))
          }
        }
      }
    }

    // 2. Unified Rounded Search & Quick AI Pill (Autonova middle screen)
    item {
      Surface(
        color = SurfaceDark,
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, SurfaceBorder),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedTextField(
            value = quickPrompt,
            onValueChange = { quickPrompt = it },
            placeholder = {
              Text(
                VuzStrings.t(language, "Hỏi AI hoặc gõ yêu cầu viết code...", "Ask AI or generate code..."),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            },
            leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ElectricPurple) },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
              focusedBorderColor = Color.Transparent,
              unfocusedBorderColor = Color.Transparent,
              focusedContainerColor = Color.Transparent,
              unfocusedContainerColor = Color.Transparent,
            ),
            modifier = Modifier.weight(1f).testTag("dashboard_quick_ai_input"),
          )
          FilledIconButton(
            onClick = {
              val q = quickPrompt.trim()
              quickPrompt = ""
              onNavigateAi(q.ifBlank { null })
            },
            modifier = Modifier.size(46.dp).testTag("dashboard_quick_ai_send"),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = ElectricPurple, contentColor = TextPrimary),
          ) {
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Open AI")
          }
        }
      }
    }

    // 3. Category Filter Chips (Autonova middle screen)
    item {
      val filters = listOf(
        "ALL" to VuzStrings.t(language, "Tất cả", "All"),
        "DAILY" to VuzStrings.t(language, "Đời sống", "Everyday"),
        "DEV" to VuzStrings.t(language, "AI & Code", "AI & Code"),
        "NET" to VuzStrings.t(language, "Mạng", "Network"),
        "SYS" to VuzStrings.t(language, "Phần cứng", "System"),
      )
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(filters) { (key, label) ->
          FilterChip(
            selected = selectedFeedFilter == key,
            onClick = { selectedFeedFilter = key },
            shape = RoundedCornerShape(50),
            label = { Text(label, fontWeight = if (selectedFeedFilter == key) FontWeight.Bold else FontWeight.Normal) },
          )
        }
      }
    }

    // 4. Update Available Banner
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

    // 5. Visual AI <-> Code Studio Workflow Card (Autonova Featured Node Pipeline)
    if (selectedFeedFilter == "ALL" || selectedFeedFilter == "DEV") {
      item {
        WorkflowPipelineCard(
          badge = VuzStrings.t(language, "Nổi bật • AI + Code", "Featured • AI + Code"),
          title = VuzStrings.t(language, "Kết nối Trợ lý AI ↔ Trình lập trình", "AI Copilot ↔ Code Studio Pipeline"),
          subtitle = VuzStrings.t(
            language,
            "Sinh code Python/Kotlin/JSON từ AI, mở thẳng vào Code Editor để chạy kiểm tra hoặc đẩy sang Termux.",
            "Generate scripts with AI, send directly to Code Studio for validation, or execute in Termux.",
          ),
          actionLabel = VuzStrings.t(language, "Mở Studio", "Explore"),
          leftIcon = Icons.Filled.AutoAwesome,
          centerIcon = Icons.Filled.Code,
          rightIcon = Icons.Filled.Terminal,
          onClick = { onOpenDevStudio(StudioTab.EDITOR) },
        )
      }
    }

    // 6. Everyday Quick Controls for Normal Users (Torch + Bill Splitter + Focus)
    if (selectedFeedFilter == "ALL" || selectedFeedFilter == "DAILY") {
      item {
        CyberCard(accentColor = if (quickTorchOn) NeonCyan else SurfaceBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = VuzStrings.t(language, "Tiện ích nhanh hằng ngày", "Everyday Quick Controls"),
              style = MaterialTheme.typography.titleSmall,
              color = TextPrimary,
              fontWeight = FontWeight.Bold,
            )
            TextButton(onClick = { onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.EVERYDAY) }) {
              Text(VuzStrings.t(language, "Mở thêm", "More"), color = NeonCyan)
            }
          }
          Spacer(Modifier.height(6.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
              onClick = {
                if (hasFlash) {
                  HardwareTorchHelper.setTorch(context, !quickTorchOn).onSuccess { quickTorchOn = it }
                }
              },
              enabled = hasFlash,
              colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = if (quickTorchOn) NeonCyan else SurfaceElevated,
                contentColor = if (quickTorchOn) ObsidianBg else TextPrimary,
              ),
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_torch_button"),
            ) {
              Icon(
                if (quickTorchOn) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
              )
              Spacer(Modifier.width(4.dp))
              Text(
                text = if (quickTorchOn) VuzStrings.t(language, "Tắt đèn", "Torch ON")
                else VuzStrings.t(language, "Đèn pin", "Torch"),
                maxLines = 1,
              )
            }
            FilledTonalButton(
              onClick = { onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.EVERYDAY) },
              colors = ButtonDefaults.filledTonalButtonColors(containerColor = SurfaceElevated, contentColor = ElectricPurple),
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
              Icon(Icons.Filled.ReceiptLong, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Chia bill", "Split Bill"), maxLines = 1)
            }
            FilledTonalButton(
              onClick = { onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.TIMER) },
              colors = ButtonDefaults.filledTonalButtonColors(containerColor = SurfaceElevated, contentColor = EmeraldSuccess),
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
              Icon(Icons.Filled.Timer, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Bấm giờ", "Timer"), maxLines = 1)
            }
          }
        }
      }
    }

    // 7. Compact Daily Metrics Row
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

    // 8. Quick Shortcuts Grid Strip
    item {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(visibleShortcuts) { sc ->
          Surface(
            modifier = Modifier
              .width(96.dp)
              .clickable(onClick = sc.onClick),
            color = SurfaceDark,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, SurfaceBorder),
          ) {
            Column(
              modifier = Modifier.padding(12.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Surface(
                shape = CircleShape,
                color = sc.accent.copy(alpha = 0.14f),
                modifier = Modifier.size(36.dp),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Icon(sc.icon, contentDescription = null, tint = sc.accent, modifier = Modifier.size(18.dp))
                }
              }
              Text(
                text = VuzStrings.t(language, sc.titleVi, sc.titleEn),
                style = MaterialTheme.typography.labelMedium,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }

    // Animated Notification Banner
    item {
      AnimatedVisibility(
        visible = unreadCount > 0 || (settings.latestPublishedVersion != com.example.BuildConfig.VERSION_NAME && !settings.updatePaused),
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

    // Pinned Tools (Updated count 74!)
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
          Text(VuzStrings.t(language, "Tất cả (${ToolDefinitions.allTools.size})", "All (${ToolDefinitions.allTools.size})"), color = NeonCyan)
        }
      }
      LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(favoriteTools, key = { it.id }) { tool ->
          Surface(
            modifier = Modifier
              .width(184.dp)
              .clickable { onOpenTool(tool) },
            color = SurfaceElevated,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, SurfaceBorder),
          ) {
            Column(modifier = Modifier.padding(14.dp)) {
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
              Spacer(Modifier.height(10.dp))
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
