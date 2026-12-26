package com.example.ui.screens

import android.app.ActivityManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.config.FeatureGate
import com.example.core.config.RemoteConfigState
import com.example.data.local.AppMode
import com.example.data.local.NotificationEntity
import com.example.data.local.SystemSettingsState
import com.example.data.local.ToolConfigEntity
import com.example.data.local.ToolHistoryEntity
import com.example.data.model.*
import com.example.data.remote.AppUpdateInfo
import com.example.data.remote.NetworkStatus
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.tools.AccessKeyManager
import com.example.tools.HardwareTorchHelper
import com.example.tools.ToolDefinitions
import com.example.ui.components.*
import com.example.ui.theme.*
import java.util.Locale

private data class PinnedHomeTile(
  val id: String,
  val titleVi: String,
  val titleEn: String,
  val icon: ImageVector,
  val accentRole: Int, // 0=primary, 1=secondary, 2=success, 3=warning
  val onClick: () -> Unit,
)

@Composable
fun DashboardScreen(
  session: AuthSessionState,
  language: AppLanguage,
  settings: SystemSettingsState,
  appMode: AppMode = AppMode.NORMAL,
  remoteConfig: RemoteConfigState = RemoteConfigState.SAFE_DEFAULT,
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
  activeAiLabel: String = "Gemini 3.5 Flash Lite",
  webWatchesCount: Int = 0,
  webWatchAlertsCount: Int = 0,
  onOpenWebWatch: () -> Unit = {},
  onOpenVuzBot: () -> Unit = onOpenOnlineCenter,
) {
  val context = LocalContext.current
  val vuzColors = LocalVuzColors.current
  val primary = MaterialTheme.colorScheme.primary
  val secondary = MaterialTheme.colorScheme.secondary
  val deviceHealth = remember(context) { HardwareTorchHelper.readEverydayHealth(context) }
  val ramSummary = remember(context) {
    runCatching {
      val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
      val mi = ActivityManager.MemoryInfo()
      am?.getMemoryInfo(mi)
      val availGb = mi.availMem / (1024.0 * 1024.0 * 1024.0)
      val totalGb = mi.totalMem / (1024.0 * 1024.0 * 1024.0)
      if (totalGb > 0.0) String.format(Locale.US, "%.1f/%.1f GB", availGb, totalGb) else "—"
    }.getOrDefault("—")
  }

  var quickPrompt by remember { mutableStateOf("") }
  val hasFlash = remember { HardwareTorchHelper.isFlashAvailable(context) }
  var quickTorchOn by remember { mutableStateOf(false) }

  DisposableEffect(Unit) {
    onDispose {
      if (quickTorchOn) HardwareTorchHelper.setTorch(context, false)
    }
  }

  val unreadCount = notifications.count { !it.isRead }
  val syncSummaryText = VuzFormatters.formatSyncTime(settings.lastCloudSyncAt, networkStatus.isOnline, language)
  val budgetLimit = settings.monthlyBudgetVnd.coerceAtLeast(1L)
  val budgetProgress = (monthExpenseVnd.toFloat() / budgetLimit.toFloat()).coerceIn(0f, 1f)
  val budgetOver = monthExpenseVnd > budgetLimit

  val pinnedTiles = remember(onOpenPersonalTab, onNavigateTools, onOpenOnlineCenter, onNavigateAi) {
    listOf(
      PinnedHomeTile("torch", "Đèn pin", "Torch", Icons.Filled.FlashlightOn, 0) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.EVERYDAY)
      },
      PinnedHomeTile("bill", "Chia bill", "Split Bill", Icons.AutoMirrored.Filled.ReceiptLong, 1) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.EVERYDAY)
      },
      PinnedHomeTile("timer", "Bấm giờ", "Timer", Icons.Filled.Timer, 2) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.TIMER)
      },
      PinnedHomeTile("pomodoro", "Tập trung", "Focus", Icons.Filled.AvTimer, 0) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.POMODORO)
      },
      PinnedHomeTile("notes", "Ghi chú", "Notes", Icons.Filled.EditNote, 1) {
        onOpenPersonalTab(PersonalTab.NOTES, DailyUtilityTool.CALCULATOR)
      },
      PinnedHomeTile("vault", "Két MK", "Vault", Icons.Filled.Lock, 3) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.VAULT)
      },
      PinnedHomeTile("qr", "Mã QR", "QR Code", Icons.Filled.QrCode2, 2) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.QR)
      },
      PinnedHomeTile("calc", "Máy tính", "Calc", Icons.Filled.Calculate, 0) {
        onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.CALCULATOR)
      },
    )
  }

  val favIds = remember(toolConfigs, settings.pinnedToolIdsCsv) {
    val pinned = settings.pinnedToolIdsCsv.split(",").filter { it.isNotBlank() }
    val dbFavs = toolConfigs.filter { it.isFavorite }.map { it.toolId }
    (dbFavs + pinned).toSet()
  }
  val availablePool = remember(appMode) {
    FeatureGate.visibleTools(ToolDefinitions.allTools, appMode)
  }
  val recommendedTools = remember(favIds, availablePool) {
    val list = availablePool.filter { it.id in favIds }
    if (list.isNotEmpty()) list.take(2) else availablePool.take(2)
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    contentPadding = PaddingValues(vertical = 16.dp),
  ) {
    // 1. Greeting + Avatar + Sync Timestamp
    item {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          modifier = Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Box(
            modifier = Modifier
              .size(48.dp)
              .clip(CircleShape)
              .background(Brush.linearGradient(listOf(primary, secondary)))
              .border(1.5.dp, primary.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = session.username.firstOrNull()?.uppercaseChar()?.toString() ?: "V",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onPrimary,
              fontWeight = FontWeight.Bold,
            )
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = VuzFormatters.greetingForNow(session.username, language),
              style = MaterialTheme.typography.titleLarge,
              color = MaterialTheme.colorScheme.onBackground,
              fontWeight = FontWeight.Bold,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = if (pendingSyncCount > 0) {
                "$syncSummaryText • ${VuzStrings.t(language, "$pendingSyncCount chờ đồng bộ", "$pendingSyncCount pending")}"
              } else {
                syncSummaryText
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        IconButton(
          onClick = onSyncNow,
          enabled = !isSyncing,
          modifier = Modifier.size(48.dp).testTag("home_sync_button"),
        ) {
          if (isSyncing) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = primary)
          } else {
            Icon(
              imageVector = Icons.Filled.Sync,
              contentDescription = VuzStrings.t(language, "Đồng bộ ngay", "Sync now"),
              tint = primary,
            )
          }
        }
      }
    }

    // 1b. Minimalist Key 24h & Quick Hub Bento Card
    item {
      val keyState by AccessKeyManager.state.collectAsStateWithLifecycle()
      CyberCard(
        accentColor = if (keyState.proActive) vuzColors.success else MaterialTheme.colorScheme.outline,
        modifier = Modifier.testTag("dashboard_key_bento_card"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = when {
                keyState.proActive -> VuzStrings.t(language, "Key Pro đang bật", "Pro Key Active")
                keyState.standardActive -> VuzStrings.t(language, "Key Thường đang bật", "Standard Key Active")
                else -> VuzStrings.t(language, "Key miễn phí 24h (Link4m)", "Free 24h Key (Link4m)")
              },
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = when {
                keyState.proActive -> VuzStrings.t(language, "Còn ${AccessKeyManager.formatRemaining(keyState.proRemainingMs)} · Tự đổi sau 24h", "${AccessKeyManager.formatRemaining(keyState.proRemainingMs)} left · 24h cycle")
                keyState.standardActive -> VuzStrings.t(language, "Còn ${AccessKeyManager.formatRemaining(keyState.standardRemainingMs)} · Mở thêm Pro khi cần", "${AccessKeyManager.formatRemaining(keyState.standardRemainingMs)} left · Add Pro anytime")
                else -> VuzStrings.t(language, "Nhập 1 lần, tự đổi mã sau 24 giờ", "Enter once, rotates every 24h")
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          FilledTonalButton(
            onClick = onNavigateLicenses,
            modifier = Modifier.heightIn(min = 48.dp).testTag("dashboard_get_key_button"),
          ) {
            Icon(Icons.Filled.VpnKey, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Get Key", "Get Key"), maxLines = 1)
          }
        }
        Spacer(Modifier.height(10.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
            onClick = { onOpenDevStudio(StudioTab.DESKTOP_X11) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_vm_panel_shortcut"),
            contentPadding = PaddingValues(horizontal = 10.dp),
          ) {
            Icon(Icons.Filled.DesktopWindows, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Máy ảo (VM)", "VM Panel"), maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          OutlinedButton(
            onClick = onNavigateTools,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_mod_hub_shortcut"),
            contentPadding = PaddingValues(horizontal = 10.dp),
          ) {
            Icon(Icons.Filled.Extension, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Game Mods", "Game Mods"), maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }
      }
    }

    // 2. Unified Quick AI Ask Bar
    item {
      Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(26.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedTextField(
            value = quickPrompt,
            onValueChange = { quickPrompt = it },
            placeholder = {
              Text(
                VuzStrings.t(language, "Hỏi trợ lý AI điều gì hôm nay...", "Ask AI assistant anything..."),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            },
            leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = secondary) },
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
            modifier = Modifier.size(48.dp).testTag("dashboard_quick_ai_send"),
            colors = IconButtonDefaults.filledIconButtonColors(
              containerColor = primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
          ) {
            Icon(
              Icons.AutoMirrored.Filled.ArrowForward,
              contentDescription = VuzStrings.t(language, "Hỏi AI", "Ask AI"),
            )
          }
        }
      }
    }

    // 2a. Device Telemetry + AI Hub & Web Watch Quick Cards
    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CyberCard(
          accentColor = primary.copy(alpha = 0.65f),
          modifier = Modifier
            .weight(1f)
            .clickable { onNavigateAi(null) }
            .testTag("dashboard_ai_telemetry_card"),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Filled.Memory, contentDescription = null, tint = primary, modifier = Modifier.size(16.dp))
            Text(
              text = VuzStrings.t(language, "Thiết bị & AI", "System & AI"),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.onSurface,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
            )
          }
          Spacer(Modifier.height(4.dp))
          Text(
            text = "${deviceHealth.batteryPercent}% ${if (deviceHealth.isCharging) "⚡" else "Pin"} • RAM $ramSummary",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = activeAiLabel,
            style = MaterialTheme.typography.labelSmall,
            color = primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        CyberCard(
          accentColor = if (webWatchAlertsCount > 0) vuzColors.success else secondary.copy(alpha = 0.65f),
          modifier = Modifier
            .weight(1f)
            .clickable { onOpenWebWatch() }
            .testTag("dashboard_webwatch_card"),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Filled.PriceCheck, contentDescription = null, tint = secondary, modifier = Modifier.size(16.dp))
            Text(
              text = VuzStrings.t(language, "Web Watch", "Web Watch"),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.onSurface,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
            )
          }
          Spacer(Modifier.height(4.dp))
          Text(
            text = VuzStrings.t(
              language,
              "$webWatchesCount theo dõi • $webWatchAlertsCount giảm giá",
              "$webWatchesCount watches • $webWatchAlertsCount alerts",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (appMode == AppMode.DEVELOPER) {
            Text(
              text = VuzStrings.t(language, "Mở Web Watch / Vuz Kit", "Open Web Watch"),
              style = MaterialTheme.typography.labelSmall,
              color = secondary,
              maxLines = 1,
            )
          } else {
            Text(
              text = VuzStrings.t(language, "Chạm để quản lý", "Tap to manage"),
              style = MaterialTheme.typography.labelSmall,
              color = secondary,
              maxLines = 1,
            )
          }
        }
      }
    }

    // 2b. Prominent VuzBot & Web Task Quick Entry (visible in Developer/Pro mode)
    if (appMode == AppMode.DEVELOPER) {
      item {
        CyberCard(
          accentColor = ElectricPurple.copy(alpha = 0.75f),
          modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenVuzBot() }
            .testTag("dashboard_vuzbot_card"),
        ) {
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
              Icon(Icons.Filled.SmartToy, contentDescription = null, tint = ElectricPurple, modifier = Modifier.size(22.dp))
              Column {
                Text(
                  text = VuzStrings.t(language, "VuzBot & Web Task (Tự động điền form)", "VuzBot & Web Task Automation"),
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.onSurface,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = VuzStrings.t(
                    language,
                    "Đưa link + mô tả việc (vd: tra điểm SBD) • Điều khiển Bot & Server local",
                    "Give a link + task prompt (e.g. score lookup) • Control Bot & local server",
                  ),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = ElectricPurple, modifier = Modifier.size(18.dp))
          }
        }
      }
    }

    // 2b. Remote Config Maintenance Notice (when configured by Admin)
    if (remoteConfig.maintenanceMessage.isNotBlank()) {
      item {
        CyberCard(
          accentColor = vuzColors.warning,
          modifier = Modifier.testTag("dashboard_maintenance_banner"),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(Icons.Filled.Info, contentDescription = null, tint = vuzColors.warning)
            Text(
              text = remoteConfig.maintenanceMessage,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
      }
    }

    // 3. Update Available Banner
    if (availableUpdate?.hasUpdate == true) {
      item {
        CyberCard(
          modifier = Modifier.clickable { onOpenUpdateDialog() }.testTag("dashboard_update_banner"),
          accentColor = primary,
        ) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              Icon(Icons.Filled.SystemUpdate, contentDescription = null, tint = primary)
              Column {
                Text(
                  text = VuzStrings.t(language, "Có bản cập nhật mới v${availableUpdate.latestVersion}", "Update v${availableUpdate.latestVersion} available"),
                  style = MaterialTheme.typography.titleSmall,
                  color = primary,
                  fontWeight = FontWeight.Bold,
                )
                Text(
                  text = VuzStrings.t(language, "Chạm để xem ghi chú & cài đặt", "Tap to view release notes"),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
            NeonBadge("UPDATE", vuzColors.success)
          }
        }
      }
    }

    // 4. "Hôm nay" (Today) Overview Card: Notes, Pending Tasks & Budget Progress
    item {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader(
          title = VuzStrings.t(language, "Hôm nay", "Today"),
          actionLabel = VuzStrings.t(language, "Mở sổ tay", "Open Daily"),
          onAction = { onOpenPersonalTab(PersonalTab.NOTES, DailyUtilityTool.CALCULATOR) },
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          StatCard(
            label = VuzStrings.t(language, "Việc cần làm", "Pending Tasks"),
            value = "$pendingTodosCount",
            supportingText = VuzStrings.t(language, "$notesCount ghi chú", "$notesCount notes"),
            accentColor = primary,
            modifier = Modifier.weight(1f),
            onClick = { onOpenPersonalTab(PersonalTab.TODOS, DailyUtilityTool.CALCULATOR) },
          )
          StatCard(
            label = VuzStrings.t(language, "Chi tiêu tháng", "Monthly Spend"),
            value = VuzFormatters.formatCompactVnd(monthExpenseVnd, language),
            supportingText = "${VuzStrings.t(language, "Hạn mức", "Budget")} ${VuzFormatters.formatVnd(settings.monthlyBudgetVnd)}",
            accentColor = if (budgetOver) vuzColors.danger else secondary,
            progressFraction = budgetProgress,
            modifier = Modifier.weight(1.35f),
            onClick = { onOpenPersonalTab(PersonalTab.EXPENSES, DailyUtilityTool.CALCULATOR) },
          )
        }
      }
    }

    // 5. Compact Quick Actions: Hardware Torch + Web & Network Security Shortcut
    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(
          onClick = {
            if (hasFlash) {
              HardwareTorchHelper.setTorch(context, !quickTorchOn).onSuccess { quickTorchOn = it }
            }
          },
          enabled = hasFlash,
          colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = if (quickTorchOn) primary else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (quickTorchOn) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
          ),
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_torch_button"),
        ) {
          Icon(
            if (quickTorchOn) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text = if (quickTorchOn) VuzStrings.t(language, "Tắt đèn pin", "Torch ON")
            else VuzStrings.t(language, "Đèn pin", "Flashlight"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        OutlinedButton(
          onClick = onOpenOnlineCenter,
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_online_sec_button"),
        ) {
          Icon(Icons.Filled.Shield, contentDescription = null, modifier = Modifier.size(18.dp), tint = secondary)
          Spacer(Modifier.width(6.dp))
          Text(
            VuzStrings.t(language, "Bảo mật & Mạng", "Web & Net Sec"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    // 6. 4-Column Pinned Tools Grid
    item {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader(
          title = VuzStrings.t(language, "Công cụ ghim", "Pinned Tools"),
          actionLabel = VuzStrings.t(language, "Tất cả", "See all"),
          onAction = onNavigateTools,
        )
        pinnedTiles.chunked(4).forEach { rowTiles ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            rowTiles.forEach { tile ->
              val accent = when (tile.accentRole) {
                1 -> secondary
                2 -> vuzColors.success
                3 -> vuzColors.warning
                else -> primary
              }
              ToolTile(
                label = VuzStrings.t(language, tile.titleVi, tile.titleEn),
                icon = tile.icon,
                accentColor = accent,
                onClick = tile.onClick,
                modifier = Modifier.weight(1f).testTag("home_tile_${tile.id}"),
              )
            }
          }
        }
      }
    }

    // 7. Unread Notification Banner (only when needed)
    if (unreadCount > 0) {
      item {
        AnimatedVisibility(
          visible = true,
          enter = fadeIn() + expandVertically(),
          exit = fadeOut() + shrinkVertically(),
        ) {
          val latest = notifications.firstOrNull()
          CyberCard(accentColor = secondary) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
              ) {
                Icon(Icons.Filled.NotificationsActive, contentDescription = null, tint = secondary)
                Text(
                  text = if (language == AppLanguage.VI) (latest?.titleVi ?: "Thông báo mới ($unreadCount)") else (latest?.titleEn ?: "Notifications ($unreadCount)"),
                  style = MaterialTheme.typography.titleSmall,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              TextButton(onClick = onMarkNotifsRead, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(VuzStrings.t(language, "Đã đọc", "Read"), color = primary)
              }
            }
          }
        }
      }
    }

    // 8. Smart Suggestions & Recent Activity
    item {
      SectionHeader(
        title = VuzStrings.t(language, "Gợi ý cho bạn", "Suggested"),
        actionLabel = VuzStrings.t(language, "Mở thêm", "Browse"),
        onAction = onNavigateTools,
      )
    }
    items(recommendedTools, key = { "rec_${it.id}" }) { tool ->
      CyberCard(
        modifier = Modifier.clickable { onOpenTool(tool) },
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text = if (language == AppLanguage.VI) tool.nameVi else tool.nameEn,
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = if (language == AppLanguage.VI) tool.descriptionVi else tool.descriptionEn,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Spacer(Modifier.width(8.dp))
          Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = null,
            tint = primary,
          )
        }
      }
    }

    item {
      SectionHeader(title = VuzStrings.t(language, "Hoạt động gần đây", "Recent Activity"))
    }
    if (recentHistory.isEmpty()) {
      item {
        EmptyState(
          icon = Icons.Filled.History,
          title = VuzStrings.t(language, "Chưa có hoạt động nào", "No recent activity"),
          message = VuzStrings.t(
            language,
            "Chạm vào một công cụ ở trên hoặc hỏi trợ lý AI để bắt đầu.",
            "Tap a tool above or ask the AI assistant to get started.",
          ),
          actionLabel = VuzStrings.t(language, "Khám phá công cụ", "Explore tools"),
          onAction = onNavigateTools,
        )
      }
    } else {
      items(recentHistory.take(4), key = { it.id }) { h ->
        CyberCard(modifier = Modifier.animateItem()) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                text = h.toolName,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = h.outputSummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Spacer(Modifier.width(8.dp))
            NeonBadge(
              text = "${h.durationMs}ms",
              color = if (h.success) vuzColors.success else vuzColors.danger,
            )
          }
        }
      }
    }
  }
}
