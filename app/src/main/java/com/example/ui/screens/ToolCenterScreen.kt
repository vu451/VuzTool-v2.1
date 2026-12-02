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
  onTogglePluginTrust: (PluginEntity) -> Unit,
  onRunPlugin: (PluginEntity, String) -> Unit,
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
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
      val tabs = listOf(
        ToolCenterTab.TOOLS to VuzStrings.t(language, "67 Công cụ", "67 Tools"),
        ToolCenterTab.PLUGINS to "Plugins",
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
          placeholder = { Text(VuzStrings.t(language, "Tìm trong 67 công cụ...", "Search 67 tools...")) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("tool_search_input"),
        )
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          item {
            FilterChip(
              selected = selectedCategory == null && !onlyFavorites,
              onClick = { selectedCategory = null; onlyFavorites = false },
              label = { Text(VuzStrings.t(language, "Tất cả (67)", "All (67)")) },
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
          onToggleTrust = onTogglePluginTrust,
          onRunPlugin = onRunPlugin,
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
  onToggleTrust: (PluginEntity) -> Unit,
  onRunPlugin: (PluginEntity, String) -> Unit,
) {
  var showAdd by remember { mutableStateOf(false) }
  var pluginId by remember { mutableStateOf("hello_status_probe") }
  var pluginName by remember { mutableStateOf("HTTPS Status Checker") }
  var pluginDesc by remember { mutableStateOf("Declarative HTTPS probe plugin (Play-safe, zero DCL)") }
  var workflowJson by remember { mutableStateOf("{\"action\":\"http_get_status\",\"url\":\"https://{{input}}\"}") }
  var testInput by remember { mutableStateOf("example.com") }

  LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
    item {
      CyberCard(accentColor = ElectricPurple) {
        Text(
          text = VuzStrings.t(language, "Trình quản lý Plugin an toàn (SHA-256)", "Safe Declarative Plugin Manager (SHA-256)"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          text = VuzStrings.t(
            language,
            "Plugin dùng quy trình JSON khai báo (không tải mã thực thi ngoài .dex/.so). Bắt buộc xác minh SHA-256 trước khi chạy.",
            "Plugins use declarative JSON workflows (no external executable code loading). SHA-256 trust approval required before execution.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Spacer(Modifier.height(10.dp))
        Button(onClick = { showAdd = !showAdd }) {
          Icon(Icons.Filled.Extension, contentDescription = null)
          Spacer(Modifier.width(8.dp))
          Text(VuzStrings.t(language, "Thêm Plugin mới", "Install Declarative Plugin"))
        }
        if (showAdd) {
          Spacer(Modifier.height(10.dp))
          OutlinedTextField(value = pluginId, onValueChange = { pluginId = it }, label = { Text("Plugin ID") }, modifier = Modifier.fillMaxWidth())
          Spacer(Modifier.height(6.dp))
          OutlinedTextField(value = pluginName, onValueChange = { pluginName = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
          Spacer(Modifier.height(6.dp))
          OutlinedTextField(value = pluginDesc, onValueChange = { pluginDesc = it }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth())
          Spacer(Modifier.height(6.dp))
          OutlinedTextField(value = workflowJson, onValueChange = { workflowJson = it }, label = { Text("Workflow JSON") }, modifier = Modifier.fillMaxWidth())
          Spacer(Modifier.height(8.dp))
          Button(onClick = { onInstallPlugin(pluginId, pluginName, pluginDesc, workflowJson); showAdd = false }) {
            Text(VuzStrings.t(language, "Lưu Plugin", "Save Plugin"))
          }
        }
      }
    }

    items(plugins, key = { it.id }) { p ->
      CyberCard(accentColor = if (p.isTrusted) EmeraldSuccess else AmberWarning) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(p.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          NeonBadge(if (p.isTrusted) "TRUSTED" else "UNTRUSTED", if (p.isTrusted) EmeraldSuccess else AmberWarning)
        }
        Text(p.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Text("SHA-256: ${p.sha256.take(24)}...", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(onClick = { onToggleTrust(p) }) {
            Text(if (p.isTrusted) VuzStrings.t(language, "Gỡ tin cậy", "Revoke Trust") else VuzStrings.t(language, "Tin cậy & Bật", "Trust & Enable"))
          }
          if (p.isTrusted) {
            Button(onClick = { onRunPlugin(p, testInput) }) {
              Text(VuzStrings.t(language, "Chạy thử", "Run"))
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
