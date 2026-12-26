package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.R
import com.example.core.config.RemoteConfigState
import com.example.data.local.AppMode
import com.example.data.local.SystemSettingsState
import com.example.data.model.AppLanguage
import com.example.data.model.AuthSessionState
import com.example.data.remote.BackendProbeResult
import com.example.data.remote.NetworkStatus
import com.example.security.DistributionPolicy
import com.example.tools.CacheCleanupInfo
import com.example.tools.FloatingHudService
import com.example.tools.VuzDnsVpnService
import com.example.ui.components.AccessKeySettingsSection
import com.example.ui.components.CyberCard
import com.example.ui.components.LanguageToggleButton
import com.example.ui.components.NeonBadge
import com.example.ui.components.ThemeStudioSection
import com.example.ui.theme.*

@Composable
fun SettingsScreen(
  session: AuthSessionState,
  language: AppLanguage,
  settings: SystemSettingsState,
  appMode: AppMode = AppMode.NORMAL,
  remoteConfig: RemoteConfigState = RemoteConfigState.SAFE_DEFAULT,
  networkStatus: NetworkStatus,
  cacheInfo: CacheCleanupInfo,
  pendingSyncCount: Int,
  hasFirebaseUser: Boolean,
  hasLocalSession: Boolean,
  backendProbe: BackendProbeResult?,
  onToggleLanguage: () -> Unit,
  onSetDynamicColor: (Boolean) -> Unit = {},
  onSetReducedMotion: (Boolean) -> Unit = {},
  onSetThemeMode: (String) -> Unit = {},
  onSetAiAdvancedMode: (Boolean) -> Unit = {},
  onSetAiCloudSync: (Boolean) -> Unit = {},
  onSetDataSaver: (Boolean) -> Unit,
  onSetAutoSync: (Boolean) -> Unit,
  onClearCache: () -> Unit,
  onExportPersonalUri: (Uri) -> Unit,
  onDeleteAllPersonalData: () -> Unit,
  onDeleteAccountAndAllData: () -> Unit = {},
  onProbeBackend: (String) -> Unit,
  onSaveLocalServerToken: (String) -> Unit = {},
  onCheckBackendOta: (String, String, (String) -> Unit) -> Unit = { _, _, cb -> cb("v${BuildConfig.VERSION_NAME} (Local)") },
  onUnlockDeveloperMode: () -> Unit = {},
  onDisableDeveloperMode: () -> Unit = {},
  onSyncRemoteConfig: () -> Unit = {},
  onPinHomeWidget: () -> Unit = {},
  onExportE2EBackup: (String, Boolean, (String) -> Unit) -> Unit = { _, _, _ -> },
  onImportE2EBackup: (String, String) -> Unit = { _, _ -> },
  onConfigureAppLockPin: (String, (Boolean) -> Unit) -> Unit = { _, cb -> cb(false) },
  onDisableAppLock: () -> Unit = {},
  onSetAppLockTimeout: (Int) -> Unit = {},
  onSignOutGoogle: () -> Unit,
  onLogout: () -> Unit,
  onOpenSetupCenter: () -> Unit = {},
  onOpenAccessKeys: () -> Unit = {},
) {
  val context = LocalContext.current
  var backendUrl by remember(settings.backendUrl) { mutableStateOf(settings.backendUrl) }
  var serverSessionToken by remember(settings.localServerToken) { mutableStateOf(settings.localServerToken) }
  var showAiCloudSyncConsent by remember { mutableStateOf(false) }
  var updateCheckMessage by remember { mutableStateOf<String?>(null) }
  var versionTapCount by remember { mutableIntStateOf(0) }
  var showDeleteConfirm by remember { mutableStateOf(false) }
  var showDeleteAccountConfirm by remember { mutableStateOf(false) }
  var deleteAccountTypedConfirm by remember { mutableStateOf("") }
  var showFirebaseGuide by remember { mutableStateOf(false) }
  var showLegalDialog by remember { mutableStateOf(false) }
  var legalInitialTab by remember { mutableStateOf(LegalTab.TERMS) }
  var showAppLockPinDialog by remember { mutableStateOf(false) }
  var newPinInput by remember { mutableStateOf("") }
  var pinDialogError by remember { mutableStateOf(false) }
  val vpnState by VuzDnsVpnService.state.collectAsState()
  val hudState by FloatingHudService.state.collectAsState()
  val cameraGranted = remember(context) {
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
  }
  val notifGranted = remember(context) {
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
  }

  val exportLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/json")
  ) { uri ->
    if (uri != null) {
      onExportPersonalUri(uri)
    }
  }
  var e2ePassword by remember { mutableStateOf("") }
  var includeApiKeys by remember { mutableStateOf(false) }
  var pendingE2EJson by remember { mutableStateOf<String?>(null) }

  val e2eCreateLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/json")
  ) { uri ->
    val payload = pendingE2EJson
    if (uri != null && payload != null) {
      runCatching {
        context.contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray()) }
      }
    }
    pendingE2EJson = null
  }
  val e2eOpenLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri != null) {
      val text = runCatching {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
      }.getOrNull()
      if (!text.isNullOrBlank()) {
        onImportE2EBackup(text, e2ePassword)
      }
    }
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(vertical = 12.dp),
  ) {
    item {
      CyberCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(VuzStrings.t(language, "Ngôn ngữ", "Language"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
          LanguageToggleButton(language = language, onToggle = onToggleLanguage)
        }
        Spacer(Modifier.height(10.dp))
        Text(VuzStrings.t(language, "Chế độ giao diện", "Appearance Mode"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          VuzThemeMode.entries.forEach { mode ->
            val selected = settings.selectedThemeMode.equals(mode.code, ignoreCase = true)
            FilterChip(
              selected = selected,
              onClick = { onSetThemeMode(mode.code) },
              label = { Text(VuzStrings.t(language, mode.labelVi, mode.labelEn), maxLines = 1) },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("theme_mode_${mode.code}"),
            )
          }
        }
        Spacer(Modifier.height(6.dp))
        Row(
          Modifier.fillMaxWidth().heightIn(min = 48.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(VuzStrings.t(language, "Màu động (Material You)", "Dynamic Color (Material You)"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
          Switch(
            checked = settings.dynamicColorEnabled,
            onCheckedChange = onSetDynamicColor,
            modifier = Modifier.testTag("settings_dynamic_color_switch"),
          )
        }
        Spacer(Modifier.height(4.dp))
        Row(
          Modifier.fillMaxWidth().heightIn(min = 48.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_reduced_motion), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
              VuzStrings.t(language, "Giảm hiệu ứng chuyển cảnh để mượt và tiết kiệm pin hơn", "Minimize transitions and visual motion"),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = settings.reducedMotionEnabled,
            onCheckedChange = onSetReducedMotion,
            modifier = Modifier.testTag("settings_reduced_motion_switch"),
          )
        }
        HorizontalDivider(
          modifier = Modifier.padding(vertical = 10.dp),
          color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
        )
        ThemeStudioSection(language = language)
      }
    }

    item {
      AccessKeySettingsSection(
        language = language,
        onOpenKeyScreen = onOpenAccessKeys,
      )
    }

    item {
      CyberCard(accentColor = NeonCyan.copy(alpha = 0.6f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              VuzStrings.t(language, "Trung tâm Thiết lập & Sửa lỗi", "Setup & Diagnostics Center"),
              style = MaterialTheme.typography.titleMedium,
              color = TextPrimary,
            )
            Text(
              VuzStrings.t(language, "Kiểm tra nhanh kết nối, quyền, PIN và chép báo cáo đã ẩn khóa.", "Check connectivity, permissions, PIN & copy redacted diagnostics."),
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
            )
          }
          FilledTonalButton(
            onClick = onOpenSetupCenter,
            modifier = Modifier.heightIn(min = 48.dp).testTag("settings_setup_center_button"),
          ) {
            Icon(Icons.Filled.Checklist, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Mở", "Open"))
          }
        }
      }
    }

    item {
      CyberCard(accentColor = NeonCyan.copy(alpha = 0.5f)) {
        Text(VuzStrings.t(language, "Trợ lý AI & Đồng bộ", "AI & Cloud Sync"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(6.dp))
        if (appMode == AppMode.DEVELOPER) {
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
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(VuzStrings.t(language, "Đồng bộ lịch sử AI", "Sync AI History"), style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text(VuzStrings.t(language, "Sao lưu hội thoại AI sang Ghi chú Cloud", "Back up AI chats to Cloud-synced Notes"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          }
          Switch(
            checked = settings.aiCloudSyncEnabled,
            onCheckedChange = { wantEnable ->
              if (wantEnable && !settings.aiCloudSyncEnabled) {
                showAiCloudSyncConsent = true
              } else {
                onSetAiCloudSync(wantEnable)
              }
            },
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
            onClick = { exportLauncher.launch("vz_tool_export_${System.currentTimeMillis()}.json") },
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
            Text(VuzStrings.t(language, "Xóa dữ liệu", "Wipe Data"), maxLines = 1)
          }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
          onClick = {
            deleteAccountTypedConfirm = ""
            showDeleteAccountConfirm = true
          },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("delete_account_and_data_button"),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseDanger),
        ) {
          Icon(Icons.Filled.PersonRemove, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(
            VuzStrings.t(language, "Xóa tài khoản & toàn bộ dữ liệu", "Delete Account & All Data"),
            maxLines = 1,
          )
        }
      }
    }

    item {
      CyberCard(accentColor = if (settings.appLockEnabled && settings.appLockPinConfigured) EmeraldSuccess else AmberWarning) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            VuzStrings.t(language, "Khóa Ứng Dụng (App Lock PIN)", "App Lock Security (PIN)"),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
          NeonBadge(
            text = if (settings.appLockEnabled && settings.appLockPinConfigured) {
              VuzStrings.t(language, "BẬT", "ON")
            } else {
              VuzStrings.t(language, "TẮT", "OFF")
            },
            color = if (settings.appLockEnabled && settings.appLockPinConfigured) EmeraldSuccess else TextMuted,
          )
        }
        Spacer(Modifier.height(4.dp))
        Text(
          VuzStrings.t(
            language,
            "Bảo vệ toàn bộ Workspace, Két mật khẩu, deep link vuztool://bridge và Widget khi rời ứng dụng.",
            "Locks Workspace, Vault, external vuztool://bridge links, and Todo Widgets when backgrounded.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          Button(
            onClick = {
              newPinInput = ""
              pinDialogError = false
              showAppLockPinDialog = true
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("settings_configure_pin_button"),
          ) {
            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
              if (settings.appLockPinConfigured) VuzStrings.t(language, "Đổi PIN", "Change PIN")
              else VuzStrings.t(language, "Đặt mã PIN", "Set PIN"),
              maxLines = 1,
            )
          }
          if (settings.appLockEnabled || settings.appLockPinConfigured) {
            OutlinedButton(
              onClick = onDisableAppLock,
              colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberWarning),
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("settings_disable_app_lock_button"),
            ) {
              Text(VuzStrings.t(language, "Tắt khóa", "Disable"), maxLines = 1)
            }
          }
        }
        if (settings.appLockEnabled && settings.appLockPinConfigured) {
          Spacer(Modifier.height(8.dp))
          Text(
            VuzStrings.t(language, "Tự động khóa sau khi thu nền:", "Auto-lock delay on background:"),
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
          Spacer(Modifier.height(4.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(0, 1, 5, 15).forEach { mins ->
              FilterChip(
                selected = settings.appLockTimeoutMinutes == mins,
                onClick = { onSetAppLockTimeout(mins) },
                label = {
                  Text(
                    if (mins == 0) VuzStrings.t(language, "Ngay", "Now") else "${mins}m",
                    maxLines = 1,
                  )
                },
                modifier = Modifier.weight(1f).heightIn(min = 44.dp).testTag("app_lock_timeout_$mins"),
              )
            }
          }
        }
      }
    }

    item {
      CyberCard(accentColor = SurfaceBorder) {
        Text(VuzStrings.t(language, "Quyền & Tắt nhanh dịch vụ nền", "Permissions & Quick-Off"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(
            "Camera: ${if (cameraGranted) VuzStrings.t(language, "Đã cấp", "Granted") else VuzStrings.t(language, "Chưa cấp", "Denied")} • " +
              "Thông báo: ${if (notifGranted) VuzStrings.t(language, "Bật", "On") else VuzStrings.t(language, "Tắt", "Off")}",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            modifier = Modifier.weight(1f),
          )
          TextButton(
            onClick = {
              runCatching {
                context.startActivity(
                  Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
              }
            },
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Cài đặt", "App Info"))
          }
        }
        if (vpnState.running || hudState.running) {
          Spacer(Modifier.height(6.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            if (vpnState.running) {
              OutlinedButton(
                onClick = { VuzDnsVpnService.stop(context) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberWarning),
              ) {
                Text(VuzStrings.t(language, "Tắt nhanh VPN", "Stop VPN"), maxLines = 1)
              }
            }
            if (hudState.running) {
              OutlinedButton(
                onClick = { FloatingHudService.stop(context) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberWarning),
              ) {
                Text(VuzStrings.t(language, "Tắt nhanh HUD", "Hide HUD"), maxLines = 1)
              }
            }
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
      CyberCard(accentColor = ElectricPurple) {
        Text(
          VuzStrings.t(language, "Sao lưu E2E (Argon2id + AES-256-GCM)", "E2E Encrypted Backup (Argon2id + AES-256-GCM)"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          VuzStrings.t(
            language,
            "Đóng gói Vault, Ghi chú, Việc cần làm, Cài đặt & AI Presets thành tệp .vuzbak mã hóa đầu-cuối.",
            "Bundle Vault, Notes, To-dos, App Settings & AI Presets into an E2E encrypted .vuzbak archive.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
          value = e2ePassword,
          onValueChange = { e2ePassword = it },
          label = { Text(VuzStrings.t(language, "Mật khẩu E2E (>= 8 ký tự)", "E2E Password (>= 8 chars)")) },
          visualTransformation = PasswordVisualTransformation(),
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            VuzStrings.t(language, "Bao gồm API Keys (Include API Keys)", "Include API Keys"),
            style = MaterialTheme.typography.bodySmall,
            color = if (includeApiKeys) AmberWarning else TextSecondary,
          )
          Switch(checked = includeApiKeys, onCheckedChange = { includeApiKeys = it })
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = {
              onExportE2EBackup(e2ePassword, includeApiKeys) { encrypted ->
                pendingE2EJson = encrypted
                e2eCreateLauncher.launch("vuztool-e2e-backup.vuzbak")
              }
            },
            enabled = e2ePassword.length >= 8,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Xuất E2E", "Export E2E"))
          }
          OutlinedButton(
            onClick = { e2eOpenLauncher.launch(arrayOf("*/*")) },
            enabled = e2ePassword.isNotBlank(),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Nhập E2E", "Import E2E"))
          }
        }
      }
    }

    item {
      CyberCard(accentColor = if (appMode == AppMode.DEVELOPER) AmberWarning else SurfaceBorder) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = if (appMode == AppMode.DEVELOPER) {
              VuzStrings.t(language, "Phiên bản & Nhà phát triển", "About & Developer Mode")
            } else {
              VuzStrings.t(language, "Thông tin phiên bản", "App Version & Updates")
            },
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
          if (appMode == AppMode.DEVELOPER) {
            NeonBadge("DEV ON", AmberWarning)
          }
        }
        Spacer(Modifier.height(4.dp))
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clickable {
              if (appMode == AppMode.NORMAL) {
                versionTapCount += 1
                if (versionTapCount >= 7) {
                  versionTapCount = 0
                  onUnlockDeveloperMode()
                } else if (versionTapCount >= 3) {
                  val left = 7 - versionTapCount
                  Toast.makeText(
                    context,
                    VuzStrings.t(
                      language,
                      "Còn $left lần chạm để bật Chế độ nhà phát triển",
                      "$left taps left to unlock Developer Mode",
                    ),
                    Toast.LENGTH_SHORT,
                  ).show()
                }
              }
            }
            .padding(vertical = 8.dp)
            .testTag("settings_version_tap_row"),
        ) {
          Text(
            text = "Vz Tool v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
            style = MaterialTheme.typography.bodyMedium,
            color = NeonCyan,
          )
          Text(
            text = if (appMode == AppMode.DEVELOPER) {
              "Channel: ${settings.updateChannel} (${DistributionPolicy.channel.id}) • Remote Config v${remoteConfig.configVersion} (${remoteConfig.source})"
            } else {
              VuzStrings.t(
                language,
                "Kênh ${settings.updateChannel} • Chạm 7 lần để mở tùy chọn nâng cao",
                "${settings.updateChannel} channel • Tap 7x for advanced options",
              )
            },
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = {
              if (DistributionPolicy.allowSelfOtaUpdates) {
                onCheckBackendOta(backendUrl, settings.updateChannel) { msg ->
                  updateCheckMessage = msg
                }
              } else {
                updateCheckMessage = VuzStrings.t(
                  language,
                  "Phiên bản Store tự động cập nhật qua Google Play.",
                  "Store edition updates automatically via Google Play.",
                )
              }
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(
              if (DistributionPolicy.allowSelfOtaUpdates) VuzStrings.t(language, "Kiểm tra cập nhật", "Check Updates")
              else "Google Play",
              maxLines = 1,
            )
          }
          if (appMode == AppMode.DEVELOPER) {
            OutlinedButton(
              onClick = { showFirebaseGuide = true },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
              Text("Firebase", maxLines = 1)
            }
          }
        }
        if (appMode == AppMode.DEVELOPER) {
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
              onClick = onSyncRemoteConfig,
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("settings_sync_remote_config_button"),
            ) {
              Icon(Icons.Filled.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Đồng bộ Config", "Sync Config"), maxLines = 1)
            }
            FilledTonalButton(
              onClick = onDisableDeveloperMode,
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("settings_disable_dev_mode_button"),
              colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
              ),
            ) {
              Icon(Icons.Filled.DeveloperMode, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Tắt Dev Mode", "Turn Off Dev"), maxLines = 1)
            }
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
            "Ghim bảng phím tắt Vz Tool (AI Chat, QR, Code Studio, Mạng & LAN) ra màn hình chính Android.",
            "Pin Vz Tool quick shortcuts (AI Chat, QR, Code Studio, Network & LAN) to your Android Home screen.",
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

    if (appMode == AppMode.DEVELOPER) {
      item {
        CyberCard(accentColor = SurfaceBorder) {
          Text("Vz Tool Server (Termux)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          Spacer(Modifier.height(6.dp))
          OutlinedTextField(
            value = backendUrl,
            onValueChange = { backendUrl = it },
            label = { Text("URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          Spacer(Modifier.height(6.dp))
          OutlinedTextField(
            value = serverSessionToken,
            onValueChange = { serverSessionToken = it },
            label = { Text(stringResource(R.string.settings_server_session_token)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().testTag("settings_server_session_token_input"),
          )
          Spacer(Modifier.height(8.dp))
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
              onSaveLocalServerToken(serverSessionToken)
              onProbeBackend(backendUrl)
            }) {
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

  if (showAiCloudSyncConsent) {
    AlertDialog(
      onDismissRequest = { showAiCloudSyncConsent = false },
      containerColor = SurfaceDark,
      title = { Text(stringResource(R.string.settings_ai_cloud_sync_consent_title), color = NeonCyan) },
      text = {
        Text(
          stringResource(R.string.settings_ai_cloud_sync_consent_body),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showAiCloudSyncConsent = false
            onSetAiCloudSync(true)
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.settings_ai_cloud_sync_consent_confirm))
        }
      },
      dismissButton = {
        TextButton(
          onClick = { showAiCloudSyncConsent = false },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.settings_ai_cloud_sync_consent_cancel))
        }
      },
    )
  }

  if (showDeleteConfirm) {
    AlertDialog(
      onDismissRequest = { showDeleteConfirm = false },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Xóa toàn bộ dữ liệu?", "Wipe All Data?"), color = RoseDanger) },
      text = {
        Text(
          VuzStrings.t(language, "Xóa toàn bộ ghi chú, công việc, chi tiêu, Pomodoro và Két mật khẩu của tài khoản này.", "Deletes all personal notes, to-dos, expenses, Pomodoro logs, and Vault entries for this account."),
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

  if (showDeleteAccountConfirm) {
    val confirmReady = deleteAccountTypedConfirm.trim().uppercase() in setOf("XOA", "XÓA", "DELETE")
    AlertDialog(
      onDismissRequest = { showDeleteAccountConfirm = false },
      containerColor = SurfaceDark,
      title = {
        Text(
          VuzStrings.t(language, "Xóa vĩnh viễn tài khoản & dữ liệu?", "Permanently Delete Account & Data?"),
          color = RoseDanger,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            VuzStrings.t(
              language,
              "Hành động này không thể hoàn tác: sẽ xóa tài khoản Google/Local, toàn bộ dữ liệu trên Firestore, Room SQLite, khóa BYOK/Bot và Két mật khẩu.\n\nNhập \"XOA\" (hoặc \"DELETE\") để xác nhận:",
              "This permanently deletes your Firebase/Local account, Firestore cloud data, Room SQLite database, encrypted BYOK/Bot keys, and Password Vault.\n\nType \"DELETE\" (or \"XOA\") to confirm:",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          OutlinedTextField(
            value = deleteAccountTypedConfirm,
            onValueChange = { deleteAccountTypedConfirm = it },
            label = { Text(VuzStrings.t(language, "Nhập XOA hoặc DELETE", "Type DELETE or XOA")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("delete_account_confirm_input"),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            showDeleteAccountConfirm = false
            onDeleteAccountAndAllData()
          },
          enabled = confirmReady,
          colors = ButtonDefaults.buttonColors(containerColor = RoseDanger),
          modifier = Modifier.heightIn(min = 48.dp).testTag("delete_account_confirm_button"),
        ) {
          Text(VuzStrings.t(language, "Xóa vĩnh viễn", "Delete Forever"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteAccountConfirm = false }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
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

  if (showAppLockPinDialog) {
    AlertDialog(
      onDismissRequest = { showAppLockPinDialog = false },
      containerColor = SurfaceDark,
      title = {
        Text(
          VuzStrings.t(language, "Thiết lập mã PIN Khóa ứng dụng", "Configure App Lock PIN"),
          color = NeonCyan,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            VuzStrings.t(
              language,
              "Nhập 4 đến 12 chữ số. Mã PIN được băm PBKDF2-SHA256 kèm salt ngẫu nhiên.",
              "Enter 4 to 12 digits. PIN is salted & hashed with PBKDF2-SHA256.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          OutlinedTextField(
            value = newPinInput,
            onValueChange = { raw ->
              newPinInput = raw.filter { it.isDigit() }.take(12)
              pinDialogError = false
            },
            label = { Text(VuzStrings.t(language, "Mã PIN (4–12 chữ số)", "PIN (4–12 digits)")) },
            singleLine = true,
            isError = pinDialogError,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().testTag("settings_pin_input"),
          )
          if (pinDialogError) {
            Text(
              VuzStrings.t(language, "PIN phải gồm 4–12 chữ số.", "PIN must be 4–12 digits."),
              style = MaterialTheme.typography.labelSmall,
              color = RoseDanger,
            )
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            onConfigureAppLockPin(newPinInput) { ok ->
              if (ok) {
                showAppLockPinDialog = false
                newPinInput = ""
              } else {
                pinDialogError = true
              }
            }
          },
          enabled = newPinInput.length >= 4,
          modifier = Modifier.heightIn(min = 48.dp).testTag("settings_pin_save_button"),
        ) {
          Text(VuzStrings.t(language, "Lưu PIN", "Save PIN"))
        }
      },
      dismissButton = {
        TextButton(
          onClick = { showAppLockPinDialog = false },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}
