package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Publish
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.PluginEntity
import com.example.data.model.AppLanguage
import com.example.security.DistributionPolicy
import com.example.tools.*
import com.example.ui.ToolRunUiState
import com.example.ui.components.*
import com.example.ui.theme.*
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginStoreScreen(
  language: AppLanguage,
  plugins: List<PluginEntity>,
  runState: ToolRunUiState,
  selectedThemePackId: String,
  signedCatalog: VerifiedPluginCatalog,
  catalogSyncing: Boolean,
  isOnline: Boolean = true,
  catalogError: String? = null,
  activeDownloadPluginId: String?,
  activeDownloadProgress: Int?,
  onInstallPlugin: (String, String, String, String) -> Unit,
  onInstallPack: (PluginStorePack) -> Unit,
  onToggleTrust: (PluginEntity) -> Unit,
  onRunPlugin: (PluginEntity, String) -> Unit,
  onDeletePlugin: (PluginEntity) -> Unit,
  onSyncCatalog: (String?) -> Unit,
  onInstallSignedPlugin: (SignedCatalogPlugin) -> Unit,
  onCancelPluginDownload: () -> Unit,
  onApplyThemePack: (String) -> Unit,
  onRollbackPlugin: (PluginEntity) -> Unit,
  onApproveCapabilities: (PluginEntity, Set<PluginCapability>) -> Unit,
  onShowBanner: (String) -> Unit,
  pendingVuzPkgInspect: VuzPkgInspectResult? = null,
  modBackups: Map<String, ModBackupRecord> = emptyMap(),
  onPickVuzPkgUri: (Uri) -> Unit = {},
  onConfirmInstallVuzPkg: (Boolean) -> Unit = {},
  onDismissPendingVuzPkg: () -> Unit = {},
  onSubmitCommunityPlugin: (String, String, String, String, String, String, String, String, String, List<String>) -> Unit = { _, _, _, _, _, _, _, _, _, _ -> },
  onRatePlugin: (String, Int, String) -> Unit = { _, _, _ -> },
  onReportPlugin: (String, String, String) -> Unit = { _, _, _ -> },
  onBackupAndApplyMod: (String, String, Uri, String, String, String) -> Unit = { _, _, _, _, _, _ -> },
  onRestoreModOriginal: (String, Uri?) -> Unit = { _, _ -> },
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  var storeTab by rememberSaveable { mutableStateOf("CATALOG") }
  var showAdd by rememberSaveable { mutableStateOf(false) }
  var showSubmitCommunity by rememberSaveable { mutableStateOf(false) }
  var ratingTargetPlugin by remember { mutableStateOf<SignedCatalogPlugin?>(null) }
  var reportTargetPlugin by remember { mutableStateOf<SignedCatalogPlugin?>(null) }
  var shareTargetPlugin by remember { mutableStateOf<SignedCatalogPlugin?>(null) }
  var capabilityReviewPlugin by remember { mutableStateOf<PluginEntity?>(null) }
  var showShizukuGuide by rememberSaveable { mutableStateOf(false) }
  var selectedTypeFilter by rememberSaveable { mutableStateOf("ALL") }
  var pluginId by remember { mutableStateOf("hello_status_probe") }
  var pluginName by remember { mutableStateOf("HTTPS Status Checker") }
  var pluginDesc by remember { mutableStateOf("Declarative HTTPS probe plugin (Play-safe, zero DCL)") }
  var workflowJson by remember { mutableStateOf("{\"action\":\"http_get_status\",\"url\":\"https://{{input}}\"}") }
  val pluginInputs = remember { mutableStateMapOf<String, String>() }
  var pendingWebApp by remember { mutableStateOf<Pair<String, String>?>(null) }
  var pendingPermConfirm by remember { mutableStateOf<SignedCatalogPlugin?>(null) }
  var showInstallApkRationale by remember { mutableStateOf(false) }

  var shizukuState by remember { mutableStateOf(ApkInstallManager.inspectShizukuState(context)) }
  val receiverStatus by ApkInstallManager.installStatus.collectAsState()
  LaunchedEffect(receiverStatus) {
    receiverStatus?.let { msg ->
      onShowBanner(msg)
      ApkInstallManager.updateInstallStatus(null)
    }
  }

  val installDeniedMsg = stringResource(R.string.perm_install_apk_denied)
  val storeRestrictedMsg = stringResource(R.string.channel_store_restricted)

  val localApkPicker = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri != null) {
      if (!ApkInstallManager.canInstallUnknownApps(context)) {
        showInstallApkRationale = true
      } else {
        val (_, msg) = ApkInstallManager.installUserPickedApk(context, uri)
        onShowBanner(msg)
      }
    }
  }

  val localVuzPkgPicker = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri != null) {
      onPickVuzPkgUri(uri)
    }
  }

  val installedIds = remember(plugins) { plugins.map { it.id }.toSet() }
  val typeFilters = remember(language) {
    listOf(
      "ALL" to VuzStrings.t(language, "Tất cả", "All"),
      "WEBAPP" to "WebApp",
      "THEME" to "Theme",
      "APK" to "APK",
      "DECLARATIVE" to "JSON Packs",
      "SCRIPT" to "Script",
    )
  }

  val visibleSignedItems = remember(signedCatalog, selectedTypeFilter) {
    if (selectedTypeFilter == "ALL") signedCatalog.plugins
    else signedCatalog.plugins.filter { it.pluginType.code == selectedTypeFilter }
  }
  val visibleDeclarativePacks = remember(selectedTypeFilter) {
    if (selectedTypeFilter == "ALL" || selectedTypeFilter == "DECLARATIVE") PluginStoreCatalog.packs
    else emptyList()
  }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(bottom = 24.dp),
  ) {
    item {
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        SegmentedButton(
          selected = storeTab == "CATALOG",
          onClick = { storeTab = "CATALOG" },
          shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
          modifier = Modifier.testTag("store_tab_catalog"),
        ) {
          Text(VuzStrings.t(language, "Kho Plugin & .vuzpkg", "Plugin Store"), maxLines = 1)
        }
        SegmentedButton(
          selected = storeTab == "MOD_HUB",
          onClick = { storeTab = "MOD_HUB" },
          shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
          modifier = Modifier.testTag("store_tab_modhub"),
        ) {
          Text(VuzStrings.t(language, "Mod Hub (An toàn)", "Mod Hub (Safe)"), maxLines = 1)
        }
      }
    }

    if (!isOnline) {
      item {
        OfflineCachedBanner(language = language, onRetry = { onSyncCatalog(null) })
      }
    }
    if (!catalogError.isNullOrBlank()) {
      item {
        ErrorState(
          title = VuzStrings.t(language, "Không thể đồng bộ Kho gói", "Catalog Sync Failed"),
          message = catalogError,
          retryLabel = VuzStrings.t(language, "Thử lại", "Retry"),
          onRetry = { onSyncCatalog(null) },
        )
      }
    }

    if (storeTab == "MOD_HUB") {
      item {
        ModHubSection(
          language = language,
          modBackups = modBackups,
          onBackupAndApply = onBackupAndApplyMod,
          onRestoreOriginal = onRestoreModOriginal,
          onShowBanner = onShowBanner,
        )
      }
    } else {

    // 1. Signed Catalog Header + Local APK Picker + Shizuku Status
    item {
      CyberCard(accentColor = NeonCyan) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = VuzStrings.t(language, "Kho Gói Ký Số Ed25519", "Ed25519 Signed Package Store"),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
          NeonBadge(
            if (signedCatalog.signatureVerified) "ED25519 OK" else "UNVERIFIED",
            if (signedCatalog.signatureVerified) EmeraldSuccess else RoseDanger,
          )
        }
        Spacer(Modifier.height(4.dp))
        Text(
          text = VuzStrings.t(
            language,
            "Hỗ trợ WebApp Sandbox, Theme đổi màu trực tiếp, APK tiện ích đã kiểm tra SHA-256 & gói JSON khai báo.",
            "Supports Sandboxed WebApps, live Themes, SHA-256 verified APKs, and declarative JSON packs.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          NeonBadge(
            text = if (shizukuState.permissionGranted) "Shizuku: READY"
            else if (shizukuState.binderAlive) "Shizuku: BIND OK"
            else "Installer: System",
            color = if (shizukuState.permissionGranted) EmeraldSuccess else AmberWarning,
          )
          Text(signedCatalog.source, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = { onSyncCatalog(null) },
            enabled = !catalogSyncing,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("sync_signed_catalog_button"),
          ) {
            Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(if (catalogSyncing) "..." else VuzStrings.t(language, "Đồng bộ Catalog", "Sync Catalog"), maxLines = 1)
          }
          OutlinedButton(
            onClick = { showShizukuGuide = !showShizukuGuide },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Shizuku & Gỡ lỗi", "Shizuku Guide"), maxLines = 1)
          }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = { localVuzPkgPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("pick_vuzpkg_button"),
          ) {
            Icon(Icons.Filled.Archive, contentDescription = null, modifier = Modifier.size(18.dp), tint = ElectricPurple)
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Cài .vuzpkg", "Install .vuzpkg"), maxLines = 1)
          }
          OutlinedButton(
            onClick = { showSubmitCommunity = true },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("submit_community_button"),
          ) {
            Icon(Icons.Filled.Publish, contentDescription = null, modifier = Modifier.size(18.dp), tint = NeonCyan)
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Gửi cộng đồng", "Submit Pack"), maxLines = 1)
          }
        }
        Spacer(Modifier.height(8.dp))
        if (DistributionPolicy.allowThirdPartyApkInstallers) {
          OutlinedButton(
            onClick = {
              if (!ApkInstallManager.canInstallUnknownApps(context)) {
                showInstallApkRationale = true
              } else {
                localApkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
              }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pick_local_apk_button"),
          ) {
            Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp), tint = NeonCyan)
            Spacer(Modifier.width(8.dp))
            Text(
              VuzStrings.t(language, "Chọn file APK trên máy (Xác nhận hệ thống)", "Pick Local APK (System Installer)"),
              maxLines = 1,
            )
          }
        } else {
          Text(
            text = storeRestrictedMsg,
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
          )
        }
        if (showShizukuGuide) {
          Spacer(Modifier.height(8.dp))
          Surface(color = ObsidianBg, shape = MaterialTheme.shapes.small) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              ApkInstallManager.wirelessDebuggingSteps(language).forEach { step ->
                Text(step, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
              }
              Spacer(Modifier.height(4.dp))
              OutlinedButton(
                onClick = {
                  PrivilegeAndTermuxBridge.requestShizukuPermission()
                  shizukuState = ApkInstallManager.inspectShizukuState(context)
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
              ) {
                Text(VuzStrings.t(language, "Yêu cầu quyền Shizuku", "Request Shizuku Permission"))
              }
            }
          }
        }
      }
    }

    // 2. Live Theme Switcher Bar
    item {
      CyberCard(accentColor = ElectricPurple) {
        Text(
          VuzStrings.t(language, "Giao diện Vz Tool (Đổi trực tiếp)", "Vz Tool Live Themes"),
          style = MaterialTheme.typography.titleSmall,
          color = TextPrimary,
          fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(VuzThemeRegistry.presets, key = { it.id }) { preset ->
            FilterChip(
              selected = selectedThemePackId == preset.id,
              onClick = { onApplyThemePack(preset.id) },
              label = { Text(if (language == AppLanguage.VI) preset.nameVi else preset.nameEn) },
            )
          }
        }
      }
    }

    // 3. Filter chips + custom plugin creator
    item {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(typeFilters) { (code, label) ->
          FilterChip(
            selected = selectedTypeFilter == code,
            onClick = { selectedTypeFilter = code },
            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
          )
        }
      }
      Spacer(Modifier.height(6.dp))
      OutlinedButton(
        onClick = { showAdd = !showAdd },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("toggle_custom_plugin_button"),
      ) {
        Icon(Icons.Filled.Extension, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(VuzStrings.t(language, "Tạo Plugin JSON tùy chỉnh", "Create Custom JSON Plugin"))
      }
      if (showAdd) {
        Spacer(Modifier.height(10.dp))
        CyberCard(accentColor = SurfaceBorder) {
          OutlinedTextField(value = pluginId, onValueChange = { pluginId = it }, label = { Text("Plugin ID") }, modifier = Modifier.fillMaxWidth())
          Spacer(Modifier.height(6.dp))
          OutlinedTextField(value = pluginName, onValueChange = { pluginName = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
          Spacer(Modifier.height(6.dp))
          OutlinedTextField(value = pluginDesc, onValueChange = { pluginDesc = it }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth())
          Spacer(Modifier.height(6.dp))
          OutlinedTextField(value = workflowJson, onValueChange = { workflowJson = it }, label = { Text("Workflow JSON") }, minLines = 2, modifier = Modifier.fillMaxWidth())
          Spacer(Modifier.height(8.dp))
          Button(
            onClick = { onInstallPlugin(pluginId, pluginName, pluginDesc, workflowJson); showAdd = false },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Lưu Plugin", "Save Plugin"))
          }
        }
      }
    }

    if (catalogSyncing && visibleSignedItems.isEmpty()) {
      item {
        SkeletonCardList(count = 3)
      }
    }

    // 4. Verified Signed Catalog Items
    if (visibleSignedItems.isEmpty() && visibleDeclarativePacks.isEmpty() && !catalogSyncing) {
      item {
        EmptyState(
          title = VuzStrings.t(language, "Không có gói nào phù hợp", "No matching packages"),
          message = VuzStrings.t(language, "Thử chọn bộ lọc Tất cả hoặc đồng bộ lại từ máy chủ.", "Switch filter to All or sync again."),
          actionLabel = VuzStrings.t(language, "Hiện tất cả", "Show All"),
          onAction = { selectedTypeFilter = "ALL" },
        )
      }
    }

    if (visibleSignedItems.isNotEmpty()) {
      item {
        Text(
          text = VuzStrings.t(language, "Danh mục đã ký Ed25519 (${visibleSignedItems.size})", "Ed25519 Signed Catalog (${visibleSignedItems.size})"),
          style = MaterialTheme.typography.titleSmall,
          color = NeonCyan,
        )
      }
      items(visibleSignedItems, key = { "signed_${it.id}" }) { item ->
        val isInstalled = item.id in installedIds
        val isDownloading = activeDownloadPluginId == item.id
        val isScriptNext = item.pluginType == VuzPluginType.SCRIPT
        CyberCard(accentColor = if (isScriptNext) AmberWarning else if (isInstalled) EmeraldSuccess else SurfaceBorder) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
              NeonBadge(if (language == AppLanguage.VI) item.pluginType.labelVi else item.pluginType.labelEn, ElectricPurple)
              NeonBadge("v${item.version}", NeonCyan)
              NeonBadge(
                item.trustLevel,
                when (item.trustLevel.uppercase()) {
                  "OFFICIAL" -> EmeraldSuccess
                  "VERIFIED_AUTHOR" -> NeonCyan
                  else -> AmberWarning
                },
              )
            }
            if (isScriptNext) {
              NeonBadge(VuzStrings.t(language, "CỔNG SAU", "NEXT GATE"), AmberWarning)
            } else if (isInstalled) {
              NeonBadge(VuzStrings.t(language, "ĐÃ CÀI", "INSTALLED"), EmeraldSuccess)
            }
          }
          Spacer(Modifier.height(6.dp))
          Text(if (language == AppLanguage.VI) item.nameVi else item.nameEn, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          Text(if (language == AppLanguage.VI) item.descriptionVi else item.descriptionEn, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
          Spacer(Modifier.height(4.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${item.author} • ${item.licenseType}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            if (item.ratingCount > 0) {
              Text("★ ${item.ratingAvg} (${item.ratingCount})", style = MaterialTheme.typography.labelSmall, color = AmberWarning)
            }
            if (item.installCount > 0) {
              Text("${item.installCount} cài", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            }
          }
          if (item.permissions.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text("Permissions: ${item.permissions.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = AmberWarning)
          }
          Text("SHA-256: ${item.sha256.take(24)}...", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          Spacer(Modifier.height(8.dp))

          if (isDownloading) {
            LinearProgressIndicator(
              progress = { (activeDownloadProgress ?: 0) / 100f },
              modifier = Modifier.fillMaxWidth(),
              color = NeonCyan,
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Text("${activeDownloadProgress ?: 0}%", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
              OutlinedButton(onClick = onCancelPluginDownload, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(VuzStrings.t(language, "Hủy tải", "Cancel Download"))
              }
            }
          } else {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
              val isStoreBlockedApk = item.pluginType == VuzPluginType.APK && !DistributionPolicy.allowThirdPartyApkInstallers
              Button(
                onClick = {
                  if (item.permissions.isNotEmpty()) {
                    pendingPermConfirm = item
                  } else {
                    onInstallSignedPlugin(item)
                  }
                },
                enabled = !isScriptNext && !isStoreBlockedApk,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("install_signed_${item.id}"),
              ) {
                Text(
                  when {
                    isScriptNext -> VuzStrings.t(language, "Mở ở cổng sau", "Next Gate")
                    isStoreBlockedApk -> VuzStrings.t(language, "Chỉ bản Direct APK", "Direct APK Only")
                    item.pluginType == VuzPluginType.APK -> VuzStrings.t(language, "Tải HTTPS & Cài APK", "Download & Install APK")
                    item.pluginType == VuzPluginType.THEME -> VuzStrings.t(language, "Cài & Áp dụng Theme", "Install & Apply Theme")
                    else -> VuzStrings.t(language, "Cài đặt", "Install")
                  },
                  maxLines = 1,
                )
              }
              if (item.pluginType == VuzPluginType.WEBAPP && item.webAppUrl.isNotBlank()) {
                OutlinedButton(
                  onClick = { pendingWebApp = item.nameVi to item.webAppUrl },
                  modifier = Modifier.heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Mở WebApp", "Open"), maxLines = 1)
                }
              }
              IconButton(
                onClick = { ratingTargetPlugin = item },
                modifier = Modifier.size(48.dp).testTag("rate_plugin_${item.id}"),
              ) {
                Icon(Icons.Filled.Star, contentDescription = "Rate package", tint = AmberWarning)
              }
              IconButton(
                onClick = { shareTargetPlugin = item },
                enabled = ModHubManager.canRedistribute(item.licenseType),
                modifier = Modifier.size(48.dp).testTag("share_plugin_${item.id}"),
              ) {
                Icon(Icons.Filled.Share, contentDescription = "Share package", tint = if (ModHubManager.canRedistribute(item.licenseType)) NeonCyan else TextMuted)
              }
              IconButton(
                onClick = { reportTargetPlugin = item },
                modifier = Modifier.size(48.dp).testTag("report_plugin_${item.id}"),
              ) {
                Icon(Icons.Filled.Flag, contentDescription = "Report package", tint = RoseDanger)
              }
            }
          }
        }
      }
    }

    // 5. Declarative Packs Section
    if (visibleDeclarativePacks.isNotEmpty()) {
      item {
        Text(
          text = VuzStrings.t(language, "Gói Tiện Ích JSON Đề Xuất (${visibleDeclarativePacks.size})", "Declarative Utility Packs (${visibleDeclarativePacks.size})"),
          style = MaterialTheme.typography.titleSmall,
          color = ElectricPurple,
        )
      }
      items(visibleDeclarativePacks, key = { "store_${it.id}" }) { pack ->
        val isInstalled = pack.id in installedIds
        CyberCard(accentColor = if (isInstalled) EmeraldSuccess.copy(alpha = 0.4f) else SurfaceBorder) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
              NeonBadge(pack.category, ElectricPurple)
              NeonBadge("v${pack.version}", NeonCyan)
            }
            if (isInstalled) {
              NeonBadge(VuzStrings.t(language, "ĐÃ CÀI", "INSTALLED"), EmeraldSuccess)
            }
          }
          Spacer(Modifier.height(6.dp))
          Text(if (language == AppLanguage.VI) pack.nameVi else pack.nameEn, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          Text(if (language == AppLanguage.VI) pack.descriptionVi else pack.descriptionEn, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
          Spacer(Modifier.height(8.dp))
          Button(
            onClick = { onInstallPack(pack) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("install_pack_${pack.id}"),
          ) {
            Icon(if (isInstalled) Icons.Filled.Refresh else Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
              if (isInstalled) VuzStrings.t(language, "Cài lại / Cập nhật gói", "Reinstall / Update Pack")
              else VuzStrings.t(language, "Cài đặt & Kích hoạt 1 chạm", "1-Tap Install & Enable")
            )
          }
        }
      }
    }

    if (plugins.isNotEmpty()) {
      item {
        Text(
          text = VuzStrings.t(language, "Plugin Đã Cài (${plugins.size})", "Installed Plugins (${plugins.size})"),
          style = MaterialTheme.typography.titleSmall,
          color = ElectricPurple,
        )
      }
    }

    items(plugins, key = { "inst_${it.id}" }) { p ->
      val packMeta = remember(p.id) { PluginStoreCatalog.findById(p.id) }
      val curInput = pluginInputs[p.id] ?: (packMeta?.sampleInput ?: "example.com")
      val type = VuzPluginType.fromCode(p.pluginType)
      CyberCard(accentColor = if (p.isRevoked) RoseDanger else if (p.isTrusted) EmeraldSuccess else AmberWarning) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(p.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary, modifier = Modifier.weight(1f))
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            NeonBadge(
              text = when {
                p.isRevoked -> "REVOKED"
                p.status == "NEXT_GATE" -> "CỔNG SAU"
                p.isTrusted -> "v${p.version}"
                else -> "UNTRUSTED"
              },
              color = if (p.isRevoked) RoseDanger else if (p.isTrusted) EmeraldSuccess else AmberWarning,
            )
            IconButton(
              onClick = { onDeletePlugin(p) },
              modifier = Modifier.size(48.dp).testTag("delete_plugin_${p.id}"),
            ) {
              Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete plugin", tint = RoseDanger)
            }
          }
        }
        Text(p.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Text("SHA-256: ${p.sha256.take(24)}...", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Spacer(Modifier.height(8.dp))

        if (type == VuzPluginType.DECLARATIVE) {
          OutlinedTextField(
            value = curInput,
            onValueChange = { pluginInputs[p.id] = it },
            label = {
              Text(
                if (language == AppLanguage.VI) (packMeta?.inputLabelVi ?: "Tham số {{input}}")
                else (packMeta?.inputLabelEn ?: "Parameter {{input}}")
              )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          Spacer(Modifier.height(8.dp))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = {
              if (!p.isTrusted) {
                capabilityReviewPlugin = p
              } else {
                onToggleTrust(p)
              }
            },
            enabled = !p.isRevoked,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(if (p.isTrusted) VuzStrings.t(language, "Tạm tắt", "Disable") else VuzStrings.t(language, "Tin cậy & Bật", "Trust & Enable"), maxLines = 1)
          }
          if (p.previousVersion.isNotBlank()) {
            OutlinedButton(
              onClick = { onRollbackPlugin(p) },
              modifier = Modifier.heightIn(min = 48.dp),
            ) {
              Text("Rollback v${p.previousVersion}", maxLines = 1)
            }
          }
          if (p.isTrusted && !p.isRevoked) {
            when (type) {
              VuzPluginType.WEBAPP -> {
                val webUrl = runCatching { JSONObject(p.workflowJson).optString("url", p.downloadUrl) }.getOrDefault(p.downloadUrl)
                Button(
                  onClick = { pendingWebApp = p.name to webUrl },
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Mở WebApp", "Launch"), maxLines = 1)
                }
              }
              VuzPluginType.THEME -> {
                val packId = runCatching { JSONObject(p.workflowJson).optString("theme_pack_id", p.id) }.getOrDefault(p.id)
                Button(
                  onClick = { onApplyThemePack(packId) },
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Áp dụng Theme", "Apply"), maxLines = 1)
                }
              }
              VuzPluginType.DECLARATIVE -> {
                Button(
                  onClick = { onRunPlugin(p, curInput) },
                  enabled = runState.runningToolId != p.id,
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("run_plugin_${p.id}"),
                ) {
                  Text(VuzStrings.t(language, "Chạy gói", "Run Pack"), maxLines = 1)
                }
              }
              else -> Unit
            }
          }
        }
      }
    }

    runState.lastResult?.let { res ->
      if (plugins.any { it.id == res.toolId }) {
        item {
          TerminalOutputBox(title = res.summary, lines = res.rows, rawOutput = res.rawOutput)
        }
      }
    }
    }
  }

  pendingVuzPkgInspect?.let { inspect ->
    VuzPkgInspectConfirmDialog(
      inspect = inspect,
      language = language,
      onConfirm = onConfirmInstallVuzPkg,
      onDismiss = onDismissPendingVuzPkg,
    )
  }

  if (showSubmitCommunity) {
    SubmitCommunityPluginDialog(
      language = language,
      onSubmit = onSubmitCommunityPlugin,
      onDismiss = { showSubmitCommunity = false },
    )
  }

  ratingTargetPlugin?.let { plugin ->
    RatePluginDialog(
      plugin = plugin,
      language = language,
      onSubmit = { stars, comment -> onRatePlugin(plugin.id, stars, comment) },
      onDismiss = { ratingTargetPlugin = null },
    )
  }

  reportTargetPlugin?.let { plugin ->
    ReportPluginDialog(
      plugin = plugin,
      language = language,
      onSubmit = { reason, details -> onReportPlugin(plugin.id, reason, details) },
      onDismiss = { reportTargetPlugin = null },
    )
  }

  shareTargetPlugin?.let { plugin ->
    SharePluginDialog(
      plugin = plugin,
      language = language,
      onCopied = onShowBanner,
      onDismiss = { shareTargetPlugin = null },
    )
  }

  pendingWebApp?.let { (title, url) ->
    SandboxedWebAppDialog(
      title = title,
      url = url,
      language = language,
      onDismiss = { pendingWebApp = null },
      onBlockedNavigation = onShowBanner,
    )
  }

  capabilityReviewPlugin?.let { plugin ->
    val declared = remember(plugin) { PluginCapability.parseCsv(plugin.permissionsCsv) }
    val selectedCaps = remember(plugin) { mutableStateMapOf<PluginCapability, Boolean>().apply { declared.forEach { put(it, true) } } }
    AlertDialog(
      onDismissRequest = { capabilityReviewPlugin = null },
      containerColor = SurfaceDark,
      title = {
        Text(
          VuzStrings.t(language, "Duyệt quyền Sandbox: ${plugin.name}", "Capability Review: ${plugin.name}"),
          color = NeonCyan,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            VuzStrings.t(
              language,
              "Phiên bản v${plugin.version} yêu cầu các quyền sau. Chỉ cấp những quyền bạn tin cậy:",
              "Version v${plugin.version} requests the following sandbox capabilities:",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          if (declared.isEmpty()) {
            Text(
              VuzStrings.t(language, "Không yêu cầu quyền nhạy cảm (Chỉ đọc/cục bộ).", "No restricted capabilities requested."),
              style = MaterialTheme.typography.bodySmall,
              color = EmeraldSuccess,
            )
          } else {
            declared.forEach { cap ->
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(Modifier.weight(1f)) {
                  Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (language == AppLanguage.VI) cap.labelVi else cap.labelEn, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    RiskBadge(risk = cap.risk, lang = language)
                  }
                  Text(if (language == AppLanguage.VI) cap.descVi else cap.descEn, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
                Checkbox(
                  checked = selectedCaps[cap] ?: false,
                  onCheckedChange = { selectedCaps[cap] = it },
                )
              }
            }
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            val granted = selectedCaps.filterValues { it }.keys.toSet()
            onApproveCapabilities(plugin, granted)
            capabilityReviewPlugin = null
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(VuzStrings.t(language, "Cấp quyền & Bật", "Approve & Enable"))
        }
      },
      dismissButton = {
        TextButton(onClick = { capabilityReviewPlugin = null }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }

  if (showInstallApkRationale) {
    AlertDialog(
      onDismissRequest = {
        showInstallApkRationale = false
        onShowBanner(installDeniedMsg)
      },
      containerColor = SurfaceDark,
      title = { Text(stringResource(R.string.perm_install_apk_title), color = NeonCyan) },
      text = {
        Text(
          stringResource(R.string.perm_install_apk_body),
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showInstallApkRationale = false
            runCatching {
              context.startActivity(ApkInstallManager.openUnknownAppSourcesSettingsIntent(context))
            }.onFailure { err ->
              com.example.security.VuzLogger.w("PluginStoreScreen", "Failed to open install unknown apps settings", err)
              onShowBanner(installDeniedMsg)
            }
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("install_apk_rationale_confirm"),
        ) {
          Text(stringResource(R.string.perm_open_settings))
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            showInstallApkRationale = false
            onShowBanner(installDeniedMsg)
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.perm_cancel))
        }
      },
    )
  }

  pendingPermConfirm?.let { item ->
    AlertDialog(
      onDismissRequest = { pendingPermConfirm = null },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Xác nhận quyền Plugin", "Confirm Plugin Permissions"), color = AmberWarning) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            VuzStrings.t(
              language,
              "Gói '${item.nameVi}' (từ ${item.author}) yêu cầu các quyền sau trước khi tải/cài đặt:",
              "'${item.nameEn}' (by ${item.author}) requires:",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
          )
          item.permissions.forEach { perm ->
            Text("• $perm", style = MaterialTheme.typography.labelMedium, color = NeonCyan)
          }
          if (item.pluginType == VuzPluginType.APK) {
            Text(
              VuzStrings.t(
                language,
                "Sau khi tải qua HTTPS, ứng dụng sẽ kiểm tra SHA-256 & chữ ký trước khi cài qua Shizuku hoặc PackageInstaller hệ thống.",
                "After HTTPS download, SHA-256 and signer cert will be verified before Shizuku or system PackageInstaller.",
              ),
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
            )
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            pendingPermConfirm = null
            onInstallSignedPlugin(item)
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(VuzStrings.t(language, "Đồng ý & Cài đặt", "Confirm & Install"))
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingPermConfirm = null }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}
