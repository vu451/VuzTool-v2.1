package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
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
import com.example.data.local.WorkflowRecipeEntity
import com.example.data.local.WorkflowRunEntity
import com.example.data.model.*
import com.example.tools.WorkflowCodec
import com.example.tools.WorkflowStep
import com.example.tools.WorkflowTrigger
import com.example.ui.ToolRunUiState
import com.example.ui.components.CyberCard
import com.example.ui.components.EmptyState
import com.example.ui.components.NeonBadge
import com.example.ui.components.RiskBadge
import com.example.ui.components.TerminalOutputBox
import com.example.ui.theme.*

@Composable
internal fun ToolRunnerDialog(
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
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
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
        modifier = Modifier.heightIn(min = 48.dp).testTag("run_tool_confirm_button"),
      ) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Thực thi", "Execute"))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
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
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(VuzStrings.t(language, "Xác nhận chạy", "Confirm & Run"))
        }
      },
      dismissButton = {
        TextButton(onClick = { confirmRiskDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}

@Composable
internal fun PermissionCenterView(language: AppLanguage) {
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
      Text(
        VuzStrings.t(language, "Trung tâm Quyền tối thiểu (Least-Privilege)", "Least-Privilege Permission Center"),
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )
      Spacer(Modifier.height(6.dp))
      Text(
        VuzStrings.t(
          language,
          "Vz Tool chỉ yêu cầu quyền Internet, Trạng thái mạng, Cài đặt gói khi người dùng chọn APK và Thông báo khi bạn bật. Không đọc bộ nhớ chung trái phép.",
          "Vz Tool requests only Internet, Network State, on-demand package install confirmation, and optional Notifications. Zero broad storage permissions.",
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
          OutlinedButton(
            onClick = {
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
              }
            },
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Cấp quyền", "Grant"))
          }
        }
      }
    }
  }
}

@Composable
internal fun WorkflowsPanel(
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
            Button(onClick = { onApproveRun(run.id) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
              Text(VuzStrings.t(language, "Phê duyệt & Chạy tiếp", "Approve & Resume"))
            }
            OutlinedButton(onClick = { onRejectRun(run.id) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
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
        Button(onClick = { showCreateDialog = true }, modifier = Modifier.heightIn(min = 48.dp)) {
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
            Button(onClick = { onRunNow(recipe) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
              Text(VuzStrings.t(language, "Chạy ngay", "Run Now"))
            }
            OutlinedButton(onClick = { onDeleteRecipe(recipe) }, modifier = Modifier.heightIn(min = 48.dp)) {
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
        Button(
          onClick = {
            val steps = buildList {
              add(WorkflowStep(toolId = step1Tool.trim(), outputKey = "step_0"))
              if (includeStep2 && step2Tool.isNotBlank()) {
                add(WorkflowStep(toolId = step2Tool.trim(), params = mapOf("input" to "{{prev.output}}"), outputKey = "step_1"))
              }
            }
            onSaveRecipe(null, name, desc, selectedTrigger, intervalMin.toIntOrNull() ?: 60, steps)
            showCreateDialog = false
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(VuzStrings.t(language, "Lưu", "Save"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showCreateDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}
