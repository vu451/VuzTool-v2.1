package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.config.FeatureGate
import com.example.data.local.AppMode
import com.example.data.local.PluginEntity
import com.example.data.local.ToolConfigEntity
import com.example.data.local.ToolHistoryEntity
import com.example.data.local.WorkflowRecipeEntity
import com.example.data.local.WorkflowRunEntity
import com.example.data.model.*
import com.example.security.DistributionPolicy
import com.example.tools.*
import com.example.ui.ToolRunUiState
import com.example.ui.components.*
import com.example.ui.theme.*
import org.json.JSONObject

private enum class ToolCenterTab { TOOLS, WORKFLOWS, PLUGINS, HISTORY, PERMISSIONS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolCenterScreen(
  language: AppLanguage,
  appMode: AppMode = AppMode.NORMAL,
  toolConfigs: List<ToolConfigEntity>,
  history: List<ToolHistoryEntity>,
  plugins: List<PluginEntity>,
  runState: ToolRunUiState,
  selectedToolToOpen: ToolDefinition?,
  initialCategory: ToolCategory? = null,
  isProUser: Boolean = false,
  selectedThemePackId: String = "default_obsidian",
  signedCatalog: VerifiedPluginCatalog = SignedPluginManager.loadBuiltInVerifiedCatalog(),
  catalogSyncing: Boolean = false,
  activeDownloadPluginId: String? = null,
  activeDownloadProgress: Int? = null,
  onConsumeInitialCategory: () -> Unit = {},
  onClearSelectedTool: () -> Unit,
  onRunTool: (String, Map<String, String>) -> Unit,
  onClearResult: () -> Unit,
  onToggleFavorite: (String) -> Unit,
  onInstallPlugin: (String, String, String, String) -> Unit,
  onInstallPluginPack: (PluginStorePack) -> Unit = {},
  onTogglePluginTrust: (PluginEntity) -> Unit,
  onRunPlugin: (PluginEntity, String) -> Unit,
  onDeletePlugin: (PluginEntity) -> Unit = {},
  onSyncCatalog: (String?) -> Unit = {},
  onInstallSignedPlugin: (SignedCatalogPlugin) -> Unit = {},
  onCancelPluginDownload: () -> Unit = {},
  onApplyThemePack: (String) -> Unit = {},
  onRollbackPlugin: (PluginEntity) -> Unit = {},
  onApprovePluginCapabilities: (PluginEntity, Set<PluginCapability>) -> Unit = { _, _ -> },
  workflowRecipes: List<WorkflowRecipeEntity> = emptyList(),
  workflowRuns: List<WorkflowRunEntity> = emptyList(),
  pendingWorkflowApprovals: List<WorkflowRunEntity> = emptyList(),
  onSaveWorkflowRecipe: (String?, String, String, WorkflowTrigger, Int, List<WorkflowStep>) -> Unit = { _, _, _, _, _, _ -> },
  onToggleWorkflowRecipe: (WorkflowRecipeEntity) -> Unit = {},
  onDeleteWorkflowRecipe: (WorkflowRecipeEntity) -> Unit = {},
  onRunWorkflowNow: (WorkflowRecipeEntity) -> Unit = {},
  onApproveWorkflowRun: (String) -> Unit = {},
  onRejectWorkflowRun: (String) -> Unit = {},
  onNavigateLicenses: () -> Unit = {},
  onShowBanner: (String) -> Unit = {},
) {
  var subTab by remember { mutableStateOf(ToolCenterTab.TOOLS) }
  var searchQuery by remember { mutableStateOf("") }
  var selectedCategory by remember { mutableStateOf<ToolCategory?>(null) }
  var onlyFavorites by remember { mutableStateOf(false) }

  var activeTool by remember { mutableStateOf<ToolDefinition?>(null) }
  var proLockPromptTool by remember { mutableStateOf<ToolDefinition?>(null) }

  LaunchedEffect(appMode) {
    if (appMode == AppMode.NORMAL && subTab != ToolCenterTab.TOOLS) {
      subTab = ToolCenterTab.TOOLS
    }
  }

  LaunchedEffect(selectedToolToOpen) {
    if (selectedToolToOpen != null) {
      if (selectedToolToOpen.minTier != PlanType.FREE && !isProUser) {
        proLockPromptTool = selectedToolToOpen
      } else {
        activeTool = selectedToolToOpen
      }
      onClearSelectedTool()
    }
  }
  LaunchedEffect(initialCategory) {
    if (initialCategory != null) {
      subTab = ToolCenterTab.TOOLS
      selectedCategory = initialCategory
      onConsumeInitialCategory()
    }
  }

  val baseTools = remember(appMode) { FeatureGate.visibleTools(ToolDefinitions.allTools, appMode) }
  val visibleCategories = remember(baseTools) {
    ToolCategory.entries.filter { cat -> baseTools.any { it.category == cat } }
  }
  val configMap = remember(toolConfigs) { toolConfigs.associateBy { it.toolId } }
  val filteredTools = remember(baseTools, searchQuery, selectedCategory, onlyFavorites, configMap, language) {
    baseTools.filter { tool ->
      val cfg = configMap[tool.id]
      val matchesCat = selectedCategory == null || tool.category == selectedCategory
      val matchesFav = !onlyFavorites || (cfg?.isFavorite == true)
      val q = searchQuery.trim().lowercase()
      val matchesQ = q.isBlank() ||
        tool.nameVi.lowercase().contains(q) ||
        tool.nameEn.lowercase().contains(q) ||
        tool.id.lowercase().contains(q) ||
        tool.descriptionVi.lowercase().contains(q)
      matchesCat && matchesFav && matchesQ
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .padding(horizontal = 16.dp),
  ) {
    Spacer(Modifier.height(8.dp))
    val totalTools = baseTools.size
    if (appMode == AppMode.DEVELOPER) {
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        val tabs = listOf(
          ToolCenterTab.TOOLS to VuzStrings.t(language, "$totalTools Công cụ", "$totalTools Tools"),
          ToolCenterTab.WORKFLOWS to VuzStrings.t(language, "Workflows", "Workflows"),
          ToolCenterTab.PLUGINS to VuzStrings.t(language, "Plugins", "Plugins"),
          ToolCenterTab.HISTORY to VuzStrings.t(language, "Lịch sử", "History"),
          ToolCenterTab.PERMISSIONS to VuzStrings.t(language, "Quyền", "Perms"),
        )
        tabs.forEachIndexed { idx, (item, label) ->
          SegmentedButton(
            selected = subTab == item,
            onClick = { subTab = item },
            shape = SegmentedButtonDefaults.itemShape(index = idx, count = tabs.size),
            label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
          )
        }
      }
      Spacer(Modifier.height(10.dp))
    }

    when (subTab) {
      ToolCenterTab.TOOLS -> {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = NeonCyan) },
          trailingIcon = {
            if (searchQuery.isNotEmpty()) {
              IconButton(onClick = { searchQuery = "" }) {
                Icon(Icons.Filled.Clear, contentDescription = "Clear search")
              }
            }
          },
          placeholder = {
            Text(
              if (appMode == AppMode.NORMAL) {
                VuzStrings.t(language, "Tìm trong $totalTools công cụ thiết yếu...", "Search $totalTools essential tools...")
              } else {
                VuzStrings.t(language, "Tìm trong $totalTools công cụ...", "Search $totalTools tools...")
              },
            )
          },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("tool_search_input"),
        )
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          item {
            FilterChip(
              selected = selectedCategory == null && !onlyFavorites,
              onClick = { selectedCategory = null; onlyFavorites = false },
              label = { Text(VuzStrings.t(language, "Tất cả ($totalTools)", "All ($totalTools)")) },
            )
          }
          item {
            FilterChip(
              selected = onlyFavorites,
              onClick = { onlyFavorites = !onlyFavorites },
              leadingIcon = { Icon(Icons.Filled.Star, contentDescription = null, modifier = Modifier.size(16.dp), tint = AmberWarning) },
              label = { Text(VuzStrings.t(language, "Yêu thích", "Favorites")) },
            )
          }
          items(visibleCategories) { cat ->
            FilterChip(
              selected = selectedCategory == cat,
              onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
              label = { Text(if (language == AppLanguage.VI) cat.labelVi else cat.labelEn) },
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(
          verticalArrangement = Arrangement.spacedBy(10.dp),
          contentPadding = PaddingValues(bottom = 20.dp),
        ) {
          if (filteredTools.isEmpty()) {
            item {
              EmptyState(
                icon = Icons.Filled.SearchOff,
                title = VuzStrings.t(language, "Không tìm thấy công cụ", "No matching tools"),
                message = VuzStrings.t(
                  language,
                  "Thử từ khóa khác hoặc đặt lại bộ lọc danh mục.",
                  "Try another keyword or clear your category filter.",
                ),
                actionLabel = VuzStrings.t(language, "Xóa bộ lọc", "Clear filters"),
                onAction = {
                  searchQuery = ""
                  selectedCategory = null
                  onlyFavorites = false
                },
              )
            }
          }
          items(filteredTools, key = { it.id }) { tool ->
            val cfg = configMap[tool.id]
            val enabled = cfg?.isEnabled ?: true
            val isFav = cfg?.isFavorite ?: false
            val isLocked = tool.minTier != PlanType.FREE && !isProUser
            CyberCard(
              modifier = Modifier.clickable(enabled = enabled) {
                if (isLocked) {
                  proLockPromptTool = tool
                } else {
                  onClearResult()
                  activeTool = tool
                }
              },
              accentColor = if (!enabled) TextMuted else if (isLocked) ElectricPurple else SurfaceBorder,
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                  NeonBadge(
                    text = if (language == AppLanguage.VI) tool.category.labelVi else tool.category.labelEn,
                    color = NeonCyan,
                  )
                  if (appMode == AppMode.DEVELOPER) {
                    RiskBadge(risk = tool.risk, lang = language)
                    if (tool.minTier != PlanType.FREE) {
                      NeonBadge(
                        text = if (isLocked) "PRO 🔒" else "PRO",
                        color = ElectricPurple,
                      )
                    }
                  }
                  if (!enabled) {
                    NeonBadge(text = "DISABLED", color = RoseDanger)
                  }
                }
                IconButton(
                  onClick = { onToggleFavorite(tool.id) },
                  modifier = Modifier.size(48.dp),
                ) {
                  Icon(
                    imageVector = if (isFav) Icons.Filled.Star else Icons.Filled.StarOutline,
                    contentDescription = "Favorite",
                    tint = if (isFav) AmberWarning else TextMuted,
                  )
                }
              }
              Text(
                text = if (language == AppLanguage.VI) tool.nameVi else tool.nameEn,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) TextPrimary else TextMuted,
              )
              Spacer(Modifier.height(4.dp))
              Text(
                text = if (language == AppLanguage.VI) tool.descriptionVi else tool.descriptionEn,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
              )
              if (appMode == AppMode.DEVELOPER) {
                Spacer(Modifier.height(6.dp))
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(text = tool.id, style = MaterialTheme.typography.labelSmall, color = TextMuted)
                  Text(
                    text = "${cfg?.runCount ?: 0} ${VuzStrings.t(language, "lượt chạy", "runs")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonCyanDim,
                  )
                }
              }
            }
          }
        }
      }

      ToolCenterTab.WORKFLOWS -> {
        WorkflowsPanel(
          language = language,
          recipes = workflowRecipes,
          runs = workflowRuns,
          pendingApprovals = pendingWorkflowApprovals,
          availableTools = baseTools,
          onSaveRecipe = onSaveWorkflowRecipe,
          onToggleRecipe = onToggleWorkflowRecipe,
          onDeleteRecipe = onDeleteWorkflowRecipe,
          onRunNow = onRunWorkflowNow,
          onApproveRun = onApproveWorkflowRun,
          onRejectRun = onRejectWorkflowRun,
        )
      }

      ToolCenterTab.PLUGINS -> {
        PluginManagerView(
          language = language,
          plugins = plugins,
          runState = runState,
          selectedThemePackId = selectedThemePackId,
          signedCatalog = signedCatalog,
          catalogSyncing = catalogSyncing,
          activeDownloadPluginId = activeDownloadPluginId,
          activeDownloadProgress = activeDownloadProgress,
          onInstallPlugin = onInstallPlugin,
          onInstallPack = onInstallPluginPack,
          onToggleTrust = onTogglePluginTrust,
          onRunPlugin = onRunPlugin,
          onDeletePlugin = onDeletePlugin,
          onSyncCatalog = onSyncCatalog,
          onInstallSignedPlugin = onInstallSignedPlugin,
          onCancelPluginDownload = onCancelPluginDownload,
          onApplyThemePack = onApplyThemePack,
          onRollbackPlugin = onRollbackPlugin,
          onApproveCapabilities = onApprovePluginCapabilities,
          onShowBanner = onShowBanner,
        )
      }

      ToolCenterTab.HISTORY -> {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
          if (history.isEmpty()) {
            item {
              EmptyState(
                icon = Icons.Filled.History,
                title = VuzStrings.t(language, "Chưa có lịch sử chạy", "No execution history"),
                message = VuzStrings.t(
                  language,
                  "Các công cụ bạn chạy sẽ được lưu tóm tắt tại đây.",
                  "Tools you run will appear here for quick reference.",
                ),
              )
            }
          } else {
            items(history, key = { it.id }) { h ->
              CyberCard(accentColor = if (h.success) EmeraldSuccess else RoseDanger) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                  Text(h.toolName, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                  NeonBadge("${h.durationMs}ms", if (h.success) EmeraldSuccess else RoseDanger)
                }
                Spacer(Modifier.height(4.dp))
                Text(h.outputSummary, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                if (h.rawOutput.isNotBlank()) {
                  Spacer(Modifier.height(6.dp))
                  Text(h.rawOutput.take(260), style = MaterialTheme.typography.labelSmall, color = EmeraldSuccess)
                }
              }
            }
          }
        }
      }

      ToolCenterTab.PERMISSIONS -> {
        PermissionCenterView(language = language)
      }
    }
  }

  activeTool?.let { tool ->
    ToolRunnerDialog(
      tool = tool,
      language = language,
      runState = runState,
      onDismiss = { activeTool = null; onClearResult() },
      onRun = { params -> onRunTool(tool.id, params) },
    )
  }

  proLockPromptTool?.let { locked ->
    AlertDialog(
      onDismissRequest = { proLockPromptTool = null },
      containerColor = SurfaceDark,
      title = {
        Text(VuzStrings.t(language, "Tính năng gói Kim Vũ Pro", "Kim Vũ Pro Feature"), color = ElectricPurple)
      },
      text = {
        Text(
          VuzStrings.t(
            language,
            "Công cụ '${locked.nameVi}' thuộc gói Kim Vũ Pro. Nâng cấp theo tháng hoặc năm để mở khóa toàn bộ công cụ nâng cao (tối đa 2 thiết bị, dùng offline 7 ngày).",
            "'${locked.nameEn}' requires Kim Vu Pro. Upgrade monthly or yearly to unlock all Pro tools (up to 2 devices, 7-day offline grace).",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(onClick = {
          proLockPromptTool = null
          onNavigateLicenses()
        }) {
          Text(VuzStrings.t(language, "Xem gói Pro", "View Pro Plans"))
        }
      },
      dismissButton = {
        TextButton(onClick = { proLockPromptTool = null }) {
          Text(VuzStrings.t(language, "Đóng", "Close"))
        }
      },
    )
  }
}

@Composable
private fun ToolRunnerDialog(
  tool: ToolDefinition,
  language: AppLanguage,
  runState: ToolRunUiState,
  onDismiss: () -> Unit,
  onRun: (Map<String, String>) -> Unit,
) {
  val context = LocalContext.current
  val paramValues = remember(tool.id) {
    mutableStateMapOf<String, String>().apply {
      tool.params.forEach { put(it.key, it.defaultValue) }
    }
  }
  var confirmRiskDialog by remember { mutableStateOf(false) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = {
      Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          RiskBadge(tool.risk, language)
          NeonBadge(tool.minTier.code, ElectricPurple)
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = if (language == AppLanguage.VI) tool.nameVi else tool.nameEn,
          style = MaterialTheme.typography.titleLarge,
          color = TextPrimary,
        )
      }
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 460.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = if (language == AppLanguage.VI) tool.descriptionVi else tool.descriptionEn,
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        tool.params.forEach { spec ->
          OutlinedTextField(
            value = paramValues[spec.key].orEmpty(),
            onValueChange = { paramValues[spec.key] = it },
            label = { Text(if (language == AppLanguage.VI) spec.labelVi else spec.labelEn) },
            placeholder = { Text(spec.placeholder) },
            visualTransformation = if (spec.isSecret) PasswordVisualTransformation() else VisualTransformation.None,
            singleLine = false,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
          )
        }
        if (runState.runningToolId == tool.id) {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonCyan)
        }
        runState.lastResult?.takeIf { it.toolId == tool.id }?.let { res ->
          TerminalOutputBox(
            title = "${res.summary} (${res.durationMs}ms)",
            lines = res.rows,
            rawOutput = res.rawOutput,
          )
          OutlinedButton(
            onClick = {
              val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
              val text = (res.rows.joinToString("\n") { "${it.first}: ${it.second}" } + "\n" + res.rawOutput).trim()
              cm.setPrimaryClip(ClipData.newPlainText("vuz_tool_result", text))
            },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Sao chép kết quả", "Copy Result"))
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (tool.risk in setOf(RiskLevel.MEDIUM, RiskLevel.HIGH, RiskLevel.CRITICAL)) {
            confirmRiskDialog = true
          } else {
            onRun(paramValues.toMap())
          }
        },
        enabled = runState.runningToolId == null,
        modifier = Modifier.testTag("run_tool_confirm_button"),
      ) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Thực thi", "Execute"))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(VuzStrings.t(language, "Đóng", "Close"))
      }
    },
  )

  if (confirmRiskDialog) {
    AlertDialog(
      onDismissRequest = { confirmRiskDialog = false },
      containerColor = SurfaceElevated,
      title = { Text(VuzStrings.t(language, "Xác nhận an toàn", "Safety Confirmation"), color = AmberWarning) },
      text = {
        Text(
          VuzStrings.t(
            language,
            "Công cụ này có mức rủi ro ${tool.risk.labelVi}. Chỉ thực thi trên hệ thống hoặc dữ liệu bạn sở hữu hoặc được ủy quyền.",
            "This tool is rated ${tool.risk.labelEn} risk. Run only on systems or data you own or are authorized to test.",
          ),
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            confirmRiskDialog = false
            onRun(paramValues.toMap())
          },
          colors = ButtonDefaults.buttonColors(containerColor = VuzRed),
        ) {
          Text(VuzStrings.t(language, "Xác nhận chạy", "Confirm & Run"))
        }
      },
      dismissButton = {
        TextButton(onClick = { confirmRiskDialog = false }) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}

@Composable
private fun PluginManagerView(
  language: AppLanguage,
  plugins: List<PluginEntity>,
  runState: ToolRunUiState,
  selectedThemePackId: String,
  signedCatalog: VerifiedPluginCatalog,
  catalogSyncing: Boolean,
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
) {
  val context = LocalContext.current
  var showAdd by remember { mutableStateOf(false) }
  var capabilityReviewPlugin by remember { mutableStateOf<PluginEntity?>(null) }
  var showShizukuGuide by remember { mutableStateOf(false) }
  var selectedTypeFilter by remember { mutableStateOf("ALL") }
  var pluginId by remember { mutableStateOf("hello_status_probe") }
  var pluginName by remember { mutableStateOf("HTTPS Status Checker") }
  var pluginDesc by remember { mutableStateOf("Declarative HTTPS probe plugin (Play-safe, zero DCL)") }
  var workflowJson by remember { mutableStateOf("{\"action\":\"http_get_status\",\"url\":\"https://{{input}}\"}") }
  val pluginInputs = remember { mutableStateMapOf<String, String>() }
  var pendingWebApp by remember { mutableStateOf<Pair<String, String>?>(null) }
  var pendingPermConfirm by remember { mutableStateOf<SignedCatalogPlugin?>(null) }

  var shizukuState by remember { mutableStateOf(ApkInstallManager.inspectShizukuState(context)) }
  val receiverStatus by ApkInstallManager.installStatus.collectAsState()
  LaunchedEffect(receiverStatus) {
    receiverStatus?.let { msg ->
      onShowBanner(msg)
      ApkInstallManager.updateInstallStatus(null)
    }
  }

  val localApkPicker = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri != null) {
      val (_, msg) = ApkInstallManager.installUserPickedApk(context, uri)
      onShowBanner(msg)
    }
  }

  val installedIds = remember(plugins) { plugins.map { it.id }.toSet() }
  val typeFilters = remember {
    listOf(
      "ALL" to "Tất cả",
      "WEBAPP" to "WebApp",
      "THEME" to "Theme",
      "APK" to "APK Tiện ích",
      "DECLARATIVE" to "JSON Packs",
      "SCRIPT" to "Script (Cổng sau)",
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

  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
    // 1. Signed Catalog Header + Local APK Picker + Shizuku Status
    item {
      CyberCard(accentColor = NeonCyan) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = VuzStrings.t(language, "Kho Plugin Ký Ed25519", "Ed25519 Signed Plugin Store"),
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
            "v1 kích hoạt WebApp Sandbox, Theme đổi màu trực tiếp, APK tiện ích sạch (Termux/Shizuku/Obtainium) & 6 gói JSON. Script sẽ mở ở cổng sau.",
            "v1 activates Sandboxed WebApps, live Themes, verified clean APKs (Termux/Shizuku/Obtainium), and 6 JSON packs. Script runner unlocks next gate.",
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
            Text(if (catalogSyncing) "..." else VuzStrings.t(language, "Đồng bộ GitHub/Server", "Sync Catalog"), maxLines = 1)
          }
          OutlinedButton(
            onClick = { showShizukuGuide = !showShizukuGuide },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Shizuku & Gỡ lỗi", "Shizuku Guide"), maxLines = 1)
          }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
          onClick = { localApkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*")) },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pick_local_apk_button"),
        ) {
          Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp), tint = NeonCyan)
          Spacer(Modifier.width(8.dp))
          Text(
            VuzStrings.t(language, "Chọn file APK trên máy (Xác nhận hệ thống)", "Pick Local APK (System Installer)"),
            maxLines = 1,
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
                modifier = Modifier.fillMaxWidth(),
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
          VuzStrings.t(language, "Giao diện Kim Vũ (Đổi trực tiếp)", "Kim Vu Live Themes"),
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

    // 4. Verified Signed Catalog Items (WebApp, Theme, APK Utility, Next-Gate Script)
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
              OutlinedButton(onClick = onCancelPluginDownload) {
                Text(VuzStrings.t(language, "Hủy tải", "Cancel Download"))
              }
            }
          } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
        Button(onClick = {
          val granted = selectedCaps.filterValues { it }.keys.toSet()
          onApproveCapabilities(plugin, granted)
          capabilityReviewPlugin = null
        }) {
          Text(VuzStrings.t(language, "Cấp quyền & Bật", "Approve & Enable"))
        }
      },
      dismissButton = {
        TextButton(onClick = { capabilityReviewPlugin = null }) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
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
        Button(onClick = {
          pendingPermConfirm = null
          onInstallSignedPlugin(item)
        }) {
          Text(VuzStrings.t(language, "Đồng ý & Cài đặt", "Confirm & Install"))
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingPermConfirm = null }) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}

@Composable
private fun PermissionCenterView(language: AppLanguage) {
  val context = LocalContext.current
  var notifGranted by remember {
    mutableStateOf(
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
      } else true
    )
  }
  val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    notifGranted = granted
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    CyberCard(accentColor = NeonCyan) {
      Text(VuzStrings.t(language, "Trung tâm Quyền tối thiểu (Least-Privilege)", "Least-Privilege Permission Center"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
      Spacer(Modifier.height(6.dp))
      Text(
        VuzStrings.t(
          language,
          "Kim Vũ chỉ yêu cầu quyền Internet, Trạng thái mạng, Cài đặt gói khi người dùng chọn APK và Thông báo khi bạn bật. Không đọc bộ nhớ chung trái phép.",
          "Kim Vu requests only Internet, Network State, on-demand package install confirmation, and optional Notifications. Zero broad storage permissions.",
        ),
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
      Spacer(Modifier.height(10.dp))
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("INTERNET / ACCESS_NETWORK_STATE", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
        NeonBadge("GRANTED", EmeraldSuccess)
      }
      Spacer(Modifier.height(8.dp))
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("POST_NOTIFICATIONS (Android 13+)", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
        if (notifGranted) {
          NeonBadge("GRANTED", EmeraldSuccess)
        } else {
          OutlinedButton(onClick = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
              launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
          }) {
            Text(VuzStrings.t(language, "Cấp quyền", "Grant"))
          }
        }
      }
    }
  }
}

@Composable
private fun WorkflowsPanel(
  language: AppLanguage,
  recipes: List<WorkflowRecipeEntity>,
  runs: List<WorkflowRunEntity>,
  pendingApprovals: List<WorkflowRunEntity>,
  availableTools: List<ToolDefinition>,
  onSaveRecipe: (String?, String, String, WorkflowTrigger, Int, List<WorkflowStep>) -> Unit,
  onToggleRecipe: (WorkflowRecipeEntity) -> Unit,
  onDeleteRecipe: (WorkflowRecipeEntity) -> Unit,
  onRunNow: (WorkflowRecipeEntity) -> Unit,
  onApproveRun: (String) -> Unit,
  onRejectRun: (String) -> Unit,
) {
  var showCreateDialog by remember { mutableStateOf(false) }

  LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
    if (pendingApprovals.isNotEmpty()) {
      item {
        Text(
          VuzStrings.t(language, "Chờ phê duyệt bảo mật (T2+)", "Pending Security Approvals (T2+)"),
          style = MaterialTheme.typography.titleMedium,
          color = AmberWarning,
        )
      }
      items(pendingApprovals, key = { it.id }) { run ->
        CyberCard(accentColor = AmberWarning) {
          Text(run.recipeName, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
          Text(
            "${run.pendingStepToolId ?: "-"} • ${run.pendingStepReason ?: ""}",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onApproveRun(run.id) }, modifier = Modifier.weight(1f)) {
              Text(VuzStrings.t(language, "Phê duyệt & Chạy tiếp", "Approve & Resume"))
            }
            OutlinedButton(onClick = { onRejectRun(run.id) }, modifier = Modifier.weight(1f)) {
              Text(VuzStrings.t(language, "Từ chối", "Reject"), color = RoseDanger)
            }
          }
        }
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          VuzStrings.t(language, "Quy trình tự động (${recipes.size})", "Workflow Recipes (${recipes.size})"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
        Button(onClick = { showCreateDialog = true }) {
          Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(4.dp))
          Text(VuzStrings.t(language, "Tạo mới", "New Recipe"))
        }
      }
    }

    if (recipes.isEmpty()) {
      item {
        EmptyState(
          icon = Icons.Filled.AutoAwesome,
          title = VuzStrings.t(language, "Chưa có Workflow nào", "No Workflow Recipes"),
          message = VuzStrings.t(
            language,
            "Kết hợp nhiều công cụ theo lịch trình, sạc pin, Wi-Fi hoặc mở ứng dụng.",
            "Chain multiple tools on schedule, charging, Wi-Fi change, or app launch.",
          ),
        )
      }
    } else {
      items(recipes, key = { it.id }) { recipe ->
        val steps = remember(recipe.stepsJson) { WorkflowCodec.decodeSteps(recipe.stepsJson) }
        val trigger = WorkflowTrigger.fromCode(recipe.triggerType)
        CyberCard(accentColor = if (recipe.isEnabled) NeonCyan else SurfaceBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(Modifier.weight(1f)) {
              Text(recipe.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              Text(
                "${if (language == AppLanguage.VI) trigger.labelVi else trigger.labelEn} • ${steps.size} steps • ${recipe.lastStatus}",
                style = MaterialTheme.typography.labelSmall,
                color = NeonCyan,
              )
            }
            Switch(checked = recipe.isEnabled, onCheckedChange = { onToggleRecipe(recipe) })
          }
          if (recipe.description.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(recipe.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
          }
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onRunNow(recipe) }, modifier = Modifier.weight(1f)) {
              Text(VuzStrings.t(language, "Chạy ngay", "Run Now"))
            }
            OutlinedButton(onClick = { onDeleteRecipe(recipe) }) {
              Text(VuzStrings.t(language, "Xóa", "Delete"), color = RoseDanger)
            }
          }
        }
      }
    }

    if (runs.isNotEmpty()) {
      item {
        Text(
          VuzStrings.t(language, "Nhật ký chạy gần đây", "Recent Workflow Runs"),
          style = MaterialTheme.typography.titleSmall,
          color = TextSecondary,
        )
      }
      items(runs.take(10), key = { it.id }) { run ->
        CyberCard {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(run.recipeName, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            NeonBadge(
              run.status,
              when (run.status) {
                "COMPLETED" -> EmeraldSuccess
                "SUSPENDED_APPROVAL" -> AmberWarning
                "FAILED", "REJECTED" -> RoseDanger
                else -> NeonCyan
              },
            )
          }
          Text("Trigger: ${run.triggerSource} • Step ${run.currentStepIndex}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
      }
    }
  }

  if (showCreateDialog) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var selectedTrigger by remember { mutableStateOf(WorkflowTrigger.MANUAL) }
    var intervalMin by remember { mutableStateOf("60") }
    var step1Tool by remember { mutableStateOf(availableTools.firstOrNull()?.id ?: "net_public_ip") }
    var step2Tool by remember { mutableStateOf(availableTools.getOrNull(1)?.id ?: "sec_hash_gen") }
    var includeStep2 by remember { mutableStateOf(true) }

    AlertDialog(
      onDismissRequest = { showCreateDialog = false },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Tạo Workflow Recipe", "New Workflow Recipe"), color = NeonCyan) },
      text = {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(VuzStrings.t(language, "Tên quy trình", "Recipe Name")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = desc,
            onValueChange = { desc = it },
            label = { Text(VuzStrings.t(language, "Mô tả", "Description")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          Text(VuzStrings.t(language, "Kích hoạt (Trigger)", "Trigger"), style = MaterialTheme.typography.labelMedium, color = TextSecondary)
          LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(WorkflowTrigger.entries) { trig ->
              FilterChip(
                selected = selectedTrigger == trig,
                onClick = { selectedTrigger = trig },
                label = { Text(if (language == AppLanguage.VI) trig.labelVi else trig.labelEn) },
              )
            }
          }
          if (selectedTrigger == WorkflowTrigger.SCHEDULED) {
            OutlinedTextField(
              value = intervalMin,
              onValueChange = { intervalMin = it.filter(Char::isDigit) },
              label = { Text(VuzStrings.t(language, "Chu kỳ (phút, >=15)", "Interval (minutes, >=15)")) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
          }
          OutlinedTextField(
            value = step1Tool,
            onValueChange = { step1Tool = it },
            label = { Text(VuzStrings.t(language, "Bước 1: Tool ID", "Step 1: Tool ID")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = includeStep2, onCheckedChange = { includeStep2 = it })
            Text(VuzStrings.t(language, "Nối tiếp Bước 2 (nhận {{prev.output}})", "Chain Step 2 (uses {{prev.output}})"), style = MaterialTheme.typography.bodySmall, color = TextPrimary)
          }
          if (includeStep2) {
            OutlinedTextField(
              value = step2Tool,
              onValueChange = { step2Tool = it },
              label = { Text(VuzStrings.t(language, "Bước 2: Tool ID", "Step 2: Tool ID")) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
      },
      confirmButton = {
        Button(onClick = {
          val steps = buildList {
            add(WorkflowStep(toolId = step1Tool.trim(), outputKey = "step_0"))
            if (includeStep2 && step2Tool.isNotBlank()) {
              add(WorkflowStep(toolId = step2Tool.trim(), params = mapOf("input" to "{{prev.output}}"), outputKey = "step_1"))
            }
          }
          onSaveRecipe(null, name, desc, selectedTrigger, intervalMin.toIntOrNull() ?: 60, steps)
          showCreateDialog = false
        }) {
          Text(VuzStrings.t(language, "Lưu", "Save"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showCreateDialog = false }) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}
