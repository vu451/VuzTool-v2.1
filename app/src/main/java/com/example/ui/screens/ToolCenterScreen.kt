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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.local.PluginEntity
import com.example.data.local.ToolConfigEntity
import com.example.data.local.ToolHistoryEntity
import com.example.data.model.*
import com.example.tools.PluginStoreCatalog
import com.example.tools.PluginStorePack
import com.example.tools.ToolDefinitions
import com.example.ui.ToolRunUiState
import com.example.ui.components.*
import com.example.ui.theme.*

private enum class ToolCenterTab { TOOLS, PLUGINS, HISTORY, PERMISSIONS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolCenterScreen(
  language: AppLanguage,
  toolConfigs: List<ToolConfigEntity>,
  history: List<ToolHistoryEntity>,
  plugins: List<PluginEntity>,
  runState: ToolRunUiState,
  selectedToolToOpen: ToolDefinition?,
  initialCategory: ToolCategory? = null,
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
) {
  var subTab by remember { mutableStateOf(ToolCenterTab.TOOLS) }
  var searchQuery by remember { mutableStateOf("") }
  var selectedCategory by remember { mutableStateOf<ToolCategory?>(null) }
  var onlyFavorites by remember { mutableStateOf(false) }

  var activeTool by remember { mutableStateOf<ToolDefinition?>(null) }
  LaunchedEffect(selectedToolToOpen) {
    if (selectedToolToOpen != null) {
      activeTool = selectedToolToOpen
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

  val configMap = remember(toolConfigs) { toolConfigs.associateBy { it.toolId } }
  val filteredTools = remember(searchQuery, selectedCategory, onlyFavorites, configMap, language) {
    ToolDefinitions.allTools.filter { tool ->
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
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
  ) {
    Spacer(Modifier.height(8.dp))
    val totalTools = ToolDefinitions.allTools.size
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
      val tabs = listOf(
        ToolCenterTab.TOOLS to VuzStrings.t(language, "$totalTools Công cụ", "$totalTools Tools"),
        ToolCenterTab.PLUGINS to VuzStrings.t(language, "Plugin Store", "Plugin Store"),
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
          placeholder = { Text(VuzStrings.t(language, "Tìm trong $totalTools công cụ...", "Search $totalTools tools...")) },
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
          items(ToolCategory.entries) { cat ->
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
          items(filteredTools, key = { it.id }) { tool ->
            val cfg = configMap[tool.id]
            val enabled = cfg?.isEnabled ?: true
            val isFav = cfg?.isFavorite ?: false
            CyberCard(
              modifier = Modifier.clickable(enabled = enabled) {
                onClearResult()
                activeTool = tool
              },
              accentColor = if (!enabled) TextMuted else SurfaceBorder,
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
                  RiskBadge(risk = tool.risk, lang = language)
                  if (tool.minTier != PlanType.FREE) {
                    NeonBadge(text = tool.minTier.code, color = ElectricPurple)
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

      ToolCenterTab.PLUGINS -> {
        PluginManagerView(
          language = language,
          plugins = plugins,
          runState = runState,
          onInstallPlugin = onInstallPlugin,
          onInstallPack = onInstallPluginPack,
          onToggleTrust = onTogglePluginTrust,
          onRunPlugin = onRunPlugin,
          onDeletePlugin = onDeletePlugin,
        )
      }

      ToolCenterTab.HISTORY -> {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
          if (history.isEmpty()) {
            item {
              CyberCard {
                Text(VuzStrings.t(language, "Chưa có lịch sử thực thi công cụ.", "No tool execution history yet."), color = TextSecondary)
              }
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
  onInstallPlugin: (String, String, String, String) -> Unit,
  onInstallPack: (PluginStorePack) -> Unit,
  onToggleTrust: (PluginEntity) -> Unit,
  onRunPlugin: (PluginEntity, String) -> Unit,
  onDeletePlugin: (PluginEntity) -> Unit,
) {
  var showAdd by remember { mutableStateOf(false) }
  var selectedStoreCategory by remember { mutableStateOf("ALL") }
  var pluginId by remember { mutableStateOf("hello_status_probe") }
  var pluginName by remember { mutableStateOf("HTTPS Status Checker") }
  var pluginDesc by remember { mutableStateOf("Declarative HTTPS probe plugin (Play-safe, zero DCL)") }
  var workflowJson by remember { mutableStateOf("{\"action\":\"http_get_status\",\"url\":\"https://{{input}}\"}") }
  val pluginInputs = remember { mutableStateMapOf<String, String>() }
  val installedIds = remember(plugins) { plugins.map { it.id }.toSet() }
  val storeCategories = remember { listOf("ALL", "Developer", "Security", "Network", "Webhook") }
  val visiblePacks = remember(selectedStoreCategory) {
    if (selectedStoreCategory == "ALL") PluginStoreCatalog.packs
    else PluginStoreCatalog.packs.filter { it.category == selectedStoreCategory }
  }

  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
    item {
      CyberCard(accentColor = ElectricPurple) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = VuzStrings.t(language, "Kho Plugin Khai Báo (Play-Safe)", "Declarative Plugin Store (Play-Safe)"),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
          NeonBadge("SHA-256", NeonCyan)
        }
        Spacer(Modifier.height(4.dp))
        Text(
          text = VuzStrings.t(
            language,
            "Cài các gói mini-app & pipeline JSON an toàn (không nạp mã .dex/.so ngoài). Tự động kiểm tra toàn vẹn SHA-256 trước khi chạy.",
            "Install safe declarative JSON utility packs (zero external .dex/.so loading). SHA-256 verified before execution.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Spacer(Modifier.height(10.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(storeCategories) { cat ->
            FilterChip(
              selected = selectedStoreCategory == cat,
              onClick = { selectedStoreCategory = cat },
              label = { Text(if (cat == "ALL") VuzStrings.t(language, "Tất cả", "All") else cat, style = MaterialTheme.typography.labelSmall) },
            )
          }
        }
        Spacer(Modifier.height(8.dp))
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

    // Store Catalog Section
    item {
      Text(
        text = VuzStrings.t(language, "Gói Tiện Ích Đề Xuất (${visiblePacks.size})", "Featured Store Packs (${visiblePacks.size})"),
        style = MaterialTheme.typography.titleSmall,
        color = NeonCyan,
      )
    }

    items(visiblePacks, key = { "store_${it.id}" }) { pack ->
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
        Text(
          text = if (language == AppLanguage.VI) pack.nameVi else pack.nameEn,
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
        Text(
          text = if (language == AppLanguage.VI) pack.descriptionVi else pack.descriptionEn,
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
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
      CyberCard(accentColor = if (p.isTrusted) EmeraldSuccess else AmberWarning) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(p.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary, modifier = Modifier.weight(1f))
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            NeonBadge(if (p.isTrusted) "TRUSTED" else "UNTRUSTED", if (p.isTrusted) EmeraldSuccess else AmberWarning)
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = { onToggleTrust(p) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(if (p.isTrusted) VuzStrings.t(language, "Tạm tắt", "Disable") else VuzStrings.t(language, "Tin cậy & Bật", "Trust & Enable"), maxLines = 1)
          }
          if (p.isTrusted) {
            Button(
              onClick = { onRunPlugin(p, curInput) },
              enabled = runState.runningToolId != p.id,
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("run_plugin_${p.id}"),
            ) {
              Text(VuzStrings.t(language, "Chạy gói", "Run Pack"), maxLines = 1)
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
          "Vuz Tool chỉ yêu cầu quyền Internet, Trạng thái mạng và Thông báo khi bạn bật. Không đọc bộ nhớ chung trái phép.",
          "Vuz Tool requests only Internet, Network State, and optional Notifications. Zero broad storage permissions.",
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
