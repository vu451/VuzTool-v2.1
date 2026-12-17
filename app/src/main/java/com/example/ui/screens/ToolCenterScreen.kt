package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.config.FeatureGate
import com.example.data.local.AppMode
import com.example.data.local.PluginEntity
import com.example.data.local.SystemSettingsState
import com.example.data.local.ToolConfigEntity
import com.example.data.local.ToolHistoryEntity
import com.example.data.local.WebWatchEntity
import com.example.data.local.WorkflowRecipeEntity
import com.example.data.local.WorkflowRunEntity
import com.example.data.model.*
import com.example.tools.*
import com.example.ui.ToolRunUiState
import com.example.ui.components.*
import com.example.ui.theme.*

private enum class ToolCenterTab { TOOLS, ULTRA_200, WEB_WATCH, WORKFLOWS, PLUGINS, HISTORY, PERMISSIONS }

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
  isOnline: Boolean = true,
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
  webWatches: List<WebWatchEntity> = emptyList(),
  webWatchCheckingId: String? = null,
  initialTabWebWatch: Boolean = false,
  onConsumeInitialWebWatch: () -> Unit = {},
  onSaveWebWatch: (String, String, Long?, Int?) -> Unit = { _, _, _, _ -> },
  onCheckWebWatchNow: (String) -> Unit = {},
  onDeleteWebWatch: (String) -> Unit = {},
  onNavigateLicenses: () -> Unit = {},
  onShowBanner: (String) -> Unit = {},
  settings: SystemSettingsState = SystemSettingsState(),
  initialTabUltraLab: Boolean = false,
  initialUltraSection: UltraSection = UltraSection.CATALOG_200,
  onConsumeInitialUltraLab: () -> Unit = {},
  onOpenStudioTab: (StudioTab) -> Unit = {},
) {
  var subTab by rememberSaveable {
    mutableStateOf(
      when {
        initialTabUltraLab -> ToolCenterTab.ULTRA_200
        initialTabWebWatch -> ToolCenterTab.WEB_WATCH
        else -> ToolCenterTab.TOOLS
      }
    )
  }
  var searchQuery by rememberSaveable { mutableStateOf("") }
  var selectedCategory by rememberSaveable { mutableStateOf<ToolCategory?>(null) }
  var onlyFavorites by rememberSaveable { mutableStateOf(false) }

  var activeToolId by rememberSaveable { mutableStateOf<String?>(null) }
  var proLockToolId by rememberSaveable { mutableStateOf<String?>(null) }
  val activeTool = remember(activeToolId) { activeToolId?.let { ToolDefinitions.find(it) } }
  val proLockPromptTool = remember(proLockToolId) { proLockToolId?.let { ToolDefinitions.find(it) } }

  LaunchedEffect(appMode) {
    if (appMode == AppMode.NORMAL && subTab !in setOf(ToolCenterTab.TOOLS, ToolCenterTab.ULTRA_200, ToolCenterTab.WEB_WATCH)) {
      subTab = ToolCenterTab.TOOLS
    }
  }

  LaunchedEffect(initialTabWebWatch) {
    if (initialTabWebWatch) {
      subTab = ToolCenterTab.WEB_WATCH
      onConsumeInitialWebWatch()
    }
  }

  LaunchedEffect(initialTabUltraLab) {
    if (initialTabUltraLab) {
      subTab = ToolCenterTab.ULTRA_200
      onConsumeInitialUltraLab()
    }
  }

  LaunchedEffect(selectedToolToOpen) {
    if (selectedToolToOpen != null) {
      if (selectedToolToOpen.minTier != PlanType.FREE && !isProUser) {
        proLockToolId = selectedToolToOpen.id
      } else {
        activeToolId = selectedToolToOpen.id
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
  val recentTools = remember(history, baseTools) {
    val byId = baseTools.associateBy { it.id }
    history.asSequence().mapNotNull { byId[it.toolId] }.distinctBy { it.id }.take(6).toList()
  }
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
      val tabs = listOf(
        ToolCenterTab.TOOLS to VuzStrings.t(language, "$totalTools Công cụ", "$totalTools Tools"),
        ToolCenterTab.ULTRA_200 to "200+ ULTRA",
        ToolCenterTab.WEB_WATCH to VuzStrings.t(language, "Web Watch", "Web Watch"),
        ToolCenterTab.WORKFLOWS to VuzStrings.t(language, "Workflows", "Workflows"),
        ToolCenterTab.PLUGINS to VuzStrings.t(language, "Plugins", "Plugins"),
        ToolCenterTab.HISTORY to VuzStrings.t(language, "Lịch sử", "History"),
        ToolCenterTab.PERMISSIONS to VuzStrings.t(language, "Quyền", "Perms"),
      )
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        items(tabs, key = { it.first.name }) { (item, label) ->
          FilterChip(
            selected = subTab == item,
            onClick = { subTab = item },
            label = { Text(label, maxLines = 1) },
            modifier = Modifier.testTag("tool_tab_${item.name.lowercase()}"),
          )
        }
      }
      Spacer(Modifier.height(10.dp))
    } else {
      val tabs = listOf(
        ToolCenterTab.TOOLS to VuzStrings.t(language, "$totalTools Công cụ", "$totalTools Tools"),
        ToolCenterTab.ULTRA_200 to "200+ ULTRA",
        ToolCenterTab.WEB_WATCH to VuzStrings.t(language, "Săn Sale / Giá", "Web Watch"),
      )
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        tabs.forEachIndexed { idx, (item, label) ->
          SegmentedButton(
            selected = subTab == item,
            onClick = { subTab = item },
            shape = SegmentedButtonDefaults.itemShape(index = idx, count = tabs.size),
            label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
            modifier = Modifier.testTag("tool_tab_${item.name.lowercase()}"),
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
          if (recentTools.isNotEmpty() && searchQuery.isBlank() && selectedCategory == null && !onlyFavorites) {
            item(key = "recent_strip") {
              Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                  text = VuzStrings.t(language, "Dùng gần đây", "Recent Tools"),
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.primary,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  items(recentTools, key = { "rec_${it.id}" }) { rec ->
                    val isLocked = rec.minTier != PlanType.FREE && !isProUser
                    FilterChip(
                      selected = false,
                      onClick = {
                        if (isLocked) proLockToolId = rec.id else {
                          onClearResult()
                          activeToolId = rec.id
                        }
                      },
                      label = {
                        Text(
                          if (language == AppLanguage.VI) rec.nameVi else rec.nameEn,
                          maxLines = 1,
                        )
                      },
                    )
                  }
                }
              }
            }
          }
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
                  proLockToolId = tool.id
                } else {
                  onClearResult()
                  activeToolId = tool.id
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
                    contentDescription = VuzStrings.t(language, "Đánh dấu yêu thích", "Toggle favorite"),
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

      ToolCenterTab.ULTRA_200 -> LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
      ) {
        ultraLabItems(
          language = language,
          settings = settings,
          initialSection = initialUltraSection,
          onOpenTool = { tool ->
            if (tool.minTier != PlanType.FREE && !isProUser) {
              proLockToolId = tool.id
            } else {
              onClearResult()
              activeToolId = tool.id
            }
          },
          onOpenStudioTab = onOpenStudioTab,
        )
      }

      ToolCenterTab.WEB_WATCH -> WebWatchPanel(
        language = language,
        watches = webWatches,
        checkingId = webWatchCheckingId,
        onAddWatch = onSaveWebWatch,
        onCheckNow = onCheckWebWatchNow,
        onDelete = onDeleteWebWatch,
        onShowBanner = onShowBanner,
      )

      ToolCenterTab.WORKFLOWS -> WorkflowsPanel(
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

      ToolCenterTab.PLUGINS -> PluginStoreScreen(
        language = language,
        plugins = plugins,
        runState = runState,
        selectedThemePackId = selectedThemePackId,
        signedCatalog = signedCatalog,
        catalogSyncing = catalogSyncing,
        isOnline = isOnline,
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

      ToolCenterTab.PERMISSIONS -> PermissionCenterView(language = language)
    }
  }

  activeTool?.let { tool ->
    ToolRunnerDialog(
      tool = tool,
      language = language,
      runState = runState,
      onDismiss = { activeToolId = null; onClearResult() },
      onRun = { params -> onRunTool(tool.id, params) },
    )
  }

  proLockPromptTool?.let { locked ->
    AlertDialog(
      onDismissRequest = { proLockToolId = null },
      containerColor = SurfaceDark,
      title = {
        Text(VuzStrings.t(language, "Tính năng gói Vz Tool Pro", "Vz Tool Pro Feature"), color = ElectricPurple)
      },
      text = {
        Text(
          VuzStrings.t(
            language,
            "Công cụ '${locked.nameVi}' thuộc gói Vz Tool Pro. Nâng cấp theo tháng hoặc năm để mở khóa toàn bộ công cụ nâng cao (tối đa 2 thiết bị, dùng offline 7 ngày).",
            "'${locked.nameEn}' requires Vz Tool Pro. Upgrade monthly or yearly to unlock all Pro tools (up to 2 devices, 7-day offline grace).",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            proLockToolId = null
            onNavigateLicenses()
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(VuzStrings.t(language, "Xem gói Pro", "View Pro Plans"))
        }
      },
      dismissButton = {
        TextButton(onClick = { proLockToolId = null }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Đóng", "Close"))
        }
      },
    )
  }
}
