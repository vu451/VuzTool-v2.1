package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.local.SystemSettingsState
import com.example.data.model.AppLanguage
import com.example.data.model.AuthSessionState
import com.example.data.remote.BackendProbeResult
import com.example.data.remote.NetworkStatus
import com.example.tools.CacheCleanupInfo
import com.example.ui.components.CyberCard
import com.example.ui.components.LanguageToggleButton
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*

@Composable
fun SettingsScreen(
  session: AuthSessionState,
  language: AppLanguage,
  settings: SystemSettingsState,
  networkStatus: NetworkStatus,
  cacheInfo: CacheCleanupInfo,
  pendingSyncCount: Int,
  hasFirebaseUser: Boolean,
  hasLocalSession: Boolean,
  backendProbe: BackendProbeResult?,
  onToggleLanguage: () -> Unit,
  onSetDynamicColor: (Boolean) -> Unit = {},
  onSetAiAdvancedMode: (Boolean) -> Unit = {},
  onSetAiCloudSync: (Boolean) -> Unit = {},
  onSetDataSaver: (Boolean) -> Unit,
  onSetAutoSync: (Boolean) -> Unit,
  onClearCache: () -> Unit,
  onExportPersonalUri: (Uri) -> Unit,
  onDeleteAllPersonalData: () -> Unit,
  onProbeBackend: (String) -> Unit,
  onCheckBackendOta: (String, String, (String) -> Unit) -> Unit = { _, _, cb -> cb("v${BuildConfig.VERSION_NAME} (Local)") },
  onPinHomeWidget: () -> Unit = {},
  onSignOutGoogle: () -> Unit,
  onLogout: () -> Unit,
) {
  var backendUrl by remember(settings.backendUrl) { mutableStateOf(settings.backendUrl) }
  var updateCheckMessage by remember { mutableStateOf<String?>(null) }
  var showDeleteConfirm by remember { mutableStateOf(false) }
  var showFirebaseGuide by remember { mutableStateOf(false) }
  var showLegalDialog by remember { mutableStateOf(false) }
  var legalInitialTab by remember { mutableStateOf(LegalTab.TERMS) }

  val exportLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/json")
  ) { uri ->
    if (uri != null) {
      onExportPersonalUri(uri)
    }
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(vertical = 12.dp),
  ) {
    item {
      CyberCard(accentColor = SurfaceBorder) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(VuzStrings.t(language, "Ngôn ngữ", "Language"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          LanguageToggleButton(language = language, onToggle = onToggleLanguage)
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(VuzStrings.t(language, "Màu động (Material You)", "Dynamic Color (Material You)"), style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
          Switch(
            checked = settings.dynamicColorEnabled,
            onCheckedChange = onSetDynamicColor,
            modifier = Modifier.testTag("settings_dynamic_color_switch"),
          )
        }
      }
    }

    item {
      CyberCard(accentColor = NeonCyan.copy(alpha = 0.5f)) {
        Text(VuzStrings.t(language, "AI Hub & Đồng bộ", "AI Hub & Sync"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(VuzStrings.t(language, "Chế độ AI Nâng cao", "AI Advanced Mode"), style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text(VuzStrings.t(language, "Bật tab Terminal & Agent gọi công cụ", "Show Terminal & Tool-calling Agent tabs"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          }
          Switch(
            checked = settings.aiAdvancedMode,
            onCheckedChange = onSetAiAdvancedMode,
            modifier = Modifier.testTag("settings_ai_advanced_switch"),
          )
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(VuzStrings.t(language, "Đồng bộ lịch sử AI", "Sync AI History"), style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text(VuzStrings.t(language, "Sao lưu hội thoại AI sang Ghi chú Cloud", "Back up AI chats to Cloud-synced Notes"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          }
          Switch(
            checked = settings.aiCloudSyncEnabled,
            onCheckedChange = onSetAiCloudSync,
            modifier = Modifier.testTag("settings_ai_cloud_sync_switch"),
          )
        }
      }
    }

    item {
      CyberCard(accentColor = SurfaceBorder) {
        Text(VuzStrings.t(language, "Đồng bộ & Dữ liệu", "Sync & Data"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(VuzStrings.t(language, "Tự động đồng bộ", "Auto-sync"), style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
          Switch(checked = settings.autoSyncEnabled, onCheckedChange = onSetAutoSync)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(VuzStrings.t(language, "Tiết kiệm dữ liệu (4G/5G)", "Data Saver"), style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
          Switch(checked = settings.dataSaverMode, onCheckedChange = onSetDataSaver)
        }
        Spacer(Modifier.height(4.dp))
        NeonBadge(
          text = if (networkStatus.isOnline) "${networkStatus.transportLabel} • Pending: $pendingSyncCount" else "OFFLINE • Pending: $pendingSyncCount",
          color = if (networkStatus.isOnline) EmeraldSuccess else AmberWarning,
        )
      }
    }

    item {
      CyberCard(accentColor = SurfaceBorder) {
        Text(VuzStrings.t(language, "Quyền riêng tư & Sao lưu", "Privacy & Backup"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
          text = VuzStrings.t(
            language,
            "Lưu cục bộ bằng Room & Vault AES-GCM. Không quảng cáo.",
            "Local Room & AES-GCM Vault storage. Zero ads.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = { exportLauncher.launch("kim_vu_export_${System.currentTimeMillis()}.json") },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("export_personal_json_button"),
          ) {
            Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Xuất JSON", "Export"), maxLines = 1)
          }
          OutlinedButton(
            onClick = { showDeleteConfirm = true },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("delete_all_personal_data_button"),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseDanger),
          ) {
            Icon(Icons.Filled.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Xóa hết", "Wipe"), maxLines = 1)
          }
        }
      }
    }

    item {
      CyberCard(accentColor = SurfaceBorder) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(VuzStrings.t(language, "Bộ nhớ đệm", "App Cache"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            val kb = (cacheInfo.cacheBytes / 1024L).coerceAtLeast(0L)
            Text("${cacheInfo.cacheFilesCount} files • $kb KB", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
          }
          FilledTonalButton(
            onClick = onClearCache,
            modifier = Modifier.heightIn(min = 48.dp).testTag("clear_app_cache_button"),
          ) {
            Text(VuzStrings.t(language, "Dọn Cache", "Clear"))
          }
        }
      }
    }

    item {
      CyberCard(accentColor = SurfaceBorder) {
        Text(VuzStrings.t(language, "Phiên bản & Firebase", "Version & Firebase"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(4.dp))
        Text("v${BuildConfig.VERSION_NAME} • ${settings.updateChannel}", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = {
              onCheckBackendOta(backendUrl, settings.updateChannel) { msg ->
                updateCheckMessage = msg
              }
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Cập nhật", "Update"), maxLines = 1)
          }
          OutlinedButton(
            onClick = { showFirebaseGuide = true },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text("Firebase", maxLines = 1)
          }
        }
        updateCheckMessage?.let {
          Spacer(Modifier.height(6.dp))
          Text(it, style = MaterialTheme.typography.bodySmall, color = EmeraldSuccess)
        }
      }
    }

    item {
      CyberCard(accentColor = ElectricPurple.copy(alpha = 0.6f)) {
        Text(VuzStrings.t(language, "Widget Màn Hình Chính", "Home Screen Quick Widget"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
          VuzStrings.t(
            language,
            "Ghim bảng phím tắt Kim Vũ (AI Chat, QR, Code Studio, Mạng & LAN) ra màn hình chính Android.",
            "Pin Kim Vũ quick shortcuts (AI Chat, QR, Code Studio, Network & LAN) to your Android Home screen.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Button(
          onClick = onPinHomeWidget,
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pin_home_widget_button"),
        ) {
          Icon(Icons.Filled.Widgets, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text(VuzStrings.t(language, "Ghim Widget Màn Hình Chính", "Pin Quick-Launch Widget"))
        }
      }
    }

    item {
      CyberCard(accentColor = NeonCyan.copy(alpha = 0.45f)) {
        Text(VuzStrings.t(language, "Pháp lý & Hỗ trợ ($KIM_VU_SUPPORT_EMAIL)", "Legal & Support ($KIM_VU_SUPPORT_EMAIL)"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
          VuzStrings.t(
            language,
            "Điều khoản sử dụng, Chính sách quyền riêng tư, Hoàn tiền và liên hệ hỗ trợ trực tiếp.",
            "Terms of Use, Privacy Policy, Refund Policy, and direct email support.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = { legalInitialTab = LegalTab.TERMS; showLegalDialog = true },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("settings_legal_terms_button"),
          ) {
            Text(VuzStrings.t(language, "Điều khoản", "Terms"), maxLines = 1)
          }
          OutlinedButton(
            onClick = { legalInitialTab = LegalTab.PRIVACY; showLegalDialog = true },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Riêng tư", "Privacy"), maxLines = 1)
          }
          FilledTonalButton(
            onClick = { legalInitialTab = LegalTab.SUPPORT; showLegalDialog = true },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("settings_legal_support_button"),
          ) {
            Text(VuzStrings.t(language, "Hỗ trợ", "Support"), maxLines = 1)
          }
        }
      }
    }

    item {
      CyberCard(accentColor = SurfaceBorder) {
        Text("Kim Vũ Server (Termux)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
          value = backendUrl,
          onValueChange = { backendUrl = it },
          label = { Text("URL") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Button(onClick = { onProbeBackend(backendUrl) }) {
            Text(VuzStrings.t(language, "Kiểm tra", "Ping"))
          }
          backendProbe?.let { p ->
            NeonBadge(
              text = if (p.reachable) "OK (${p.latencyMs}ms)" else "OFFLINE",
              color = if (p.reachable) EmeraldSuccess else AmberWarning,
            )
          }
        }
      }
    }

    if (hasFirebaseUser) {
      item {
        OutlinedButton(
          onClick = onSignOutGoogle,
          colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberWarning),
          modifier = Modifier.fillMaxWidth().height(50.dp),
        ) {
          Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
          Spacer(Modifier.width(8.dp))
          Text(VuzStrings.t(language, "Đăng xuất Google", "Sign Out Google"))
        }
      }
    }

    if (hasLocalSession) {
      item {
        Button(
          onClick = onLogout,
          colors = ButtonDefaults.buttonColors(containerColor = VuzRed),
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("logout_button"),
        ) {
          Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
          Spacer(Modifier.width(8.dp))
          Text(VuzStrings.t(language, "Đăng xuất Local (${session.username})", "Sign Out Local"))
        }
      }
    }
  }

  if (showDeleteConfirm) {
    AlertDialog(
      onDismissRequest = { showDeleteConfirm = false },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Xóa toàn bộ dữ liệu?", "Wipe All Data?"), color = RoseDanger) },
      text = {
        Text(
          VuzStrings.t(language, "Xóa toàn bộ ghi chú, công việc và chi tiêu cá nhân.", "Deletes all personal notes, to-dos, and expenses."),
          color = TextSecondary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            onDeleteAllPersonalData()
            showDeleteConfirm = false
          },
          colors = ButtonDefaults.buttonColors(containerColor = RoseDanger),
        ) {
          Text(VuzStrings.t(language, "Xóa", "Delete"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteConfirm = false }) { Text(VuzStrings.t(language, "Hủy", "Cancel")) }
      },
    )
  }

  if (showFirebaseGuide) {
    AlertDialog(
      onDismissRequest = { showFirebaseGuide = false },
      containerColor = SurfaceDark,
      title = { Text("Firebase Setup", color = NeonCyan) },
      text = {
        Column(modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            VuzStrings.t(
              language,
              "• Auth: Bật Google Sign-In + thêm SHA-1/SHA-256.\n• Firestore: Phân quyền theo UID.\n• AI Logic & App Check: Tích hợp sẵn.\n• Xem chi tiết trong FIREBASE_SETUP.md.",
              "• Auth: Enable Google Sign-In + SHA-1/SHA-256.\n• Firestore: Strict UID-scoped rules.\n• AI Logic & App Check: Built-in.\n• Full details in FIREBASE_SETUP.md.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
          )
        }
      },
      confirmButton = {
        Button(onClick = { showFirebaseGuide = false }) { Text(VuzStrings.t(language, "Đóng", "Close")) }
      },
    )
  }

  if (showLegalDialog) {
    LegalAndSupportDialog(
      language = language,
      initialTab = legalInitialTab,
      onDismiss = { showLegalDialog = false },
    )
  }
}
