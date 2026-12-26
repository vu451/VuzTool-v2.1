package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.AppLanguage
import com.example.tools.PrivilegeAndTermuxBridge
import com.example.tools.VuzAiErrorCategory
import com.example.tools.VuzV5Diagnostics
import com.example.tools.VuzV5ProbeSnapshot
import com.example.tools.VuzWebTemplate
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun VuzV5HubPanel(
  language: AppLanguage,
  onAuditAction: (String, String, String) -> Unit = { _, _, _ -> },
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val vuzColors = LocalVuzColors.current

  var probe by remember { mutableStateOf<VuzV5ProbeSnapshot?>(null) }
  var probing by remember { mutableStateOf(false) }
  var statusLine by remember { mutableStateOf<String?>(null) }

  var aiLogInput by rememberSaveable { mutableStateOf("") }
  var projectNameInput by rememberSaveable { mutableStateOf("my-vuz-web") }
  var selectedTemplate by rememberSaveable { mutableStateOf(VuzWebTemplate.SVELTE) }

  val diagnosis = remember(aiLogInput, probe) {
    VuzV5Diagnostics.diagnoseAiOutput(
      rawLog = aiLogInput,
      routerReachable = probe?.nineRouter?.reachable == true,
    )
  }

  val webCmdResult = remember(projectNameInput, selectedTemplate) {
    VuzV5Diagnostics.buildWebStudioCommand(projectNameInput, selectedTemplate)
  }

  fun refreshProbe(force: Boolean) {
    scope.launch {
      probing = true
      probe = withContext(Dispatchers.IO) {
        VuzV5Diagnostics.probeLocalStack(forceRefresh = force)
      }
      probing = false
    }
  }

  fun copyText(text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("vuz_cmd", text))
    Toast.makeText(
      context,
      VuzStrings.t(language, "Đã sao chép: $text", "Copied: $text"),
      Toast.LENGTH_SHORT,
    ).show()
  }

  fun dispatchVuz(label: String, args: List<String>, background: Boolean = false) {
    val cmdText = "vuz ${args.joinToString(" ")}"
    val (ok, msg) = PrivilegeAndTermuxBridge.launchTermuxCommand(
      context = context,
      executablePath = VuzV5Diagnostics.VUZ_BINARY_PATH,
      arguments = args.toTypedArray(),
      background = background,
      openTermuxOnFailure = false,
    )
    statusLine = if (ok) {
      VuzStrings.t(language, "Đã gửi tới Termux: $cmdText", "Sent to Termux: $cmdText")
    } else {
      msg
    }
    onAuditAction("vuz_v5_cmd", label, if (ok) "ok:$cmdText" else "blocked_or_missing:$cmdText")
  }

  fun openDashboard() {
    runCatching {
      val intent = Intent(Intent.ACTION_VIEW, Uri.parse(VuzV5Diagnostics.WEB_DASHBOARD_URL))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      context.startActivity(intent)
      onAuditAction("vuz_v5_ui", "open_dashboard", VuzV5Diagnostics.WEB_DASHBOARD_URL)
    }.onFailure {
      copyText(VuzV5Diagnostics.WEB_DASHBOARD_URL)
      statusLine = VuzStrings.t(
        language,
        "Không mở được trình duyệt. Đã chép ${VuzV5Diagnostics.WEB_DASHBOARD_URL}",
        "Could not open browser. Copied ${VuzV5Diagnostics.WEB_DASHBOARD_URL}",
      )
    }
  }

  LaunchedEffect(Unit) {
    refreshProbe(force = false)
  }

  CyberCard(
    accentColor = MaterialTheme.colorScheme.secondary,
    modifier = Modifier.testTag("vuz_v5_hub_panel"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f),
      ) {
        Icon(
          imageVector = Icons.Filled.AutoAwesome,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.secondary,
        )
        Column {
          Text(
            text = VuzStrings.t(language, "VUZ v5.1 Hub (AI & Web UI)", "VUZ v5.1 Hub (AI & Web UI)"),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "127.0.0.1:7979 · 9Router :20128 · --proot",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      IconButton(
        onClick = { refreshProbe(force = true) },
        enabled = !probing,
        modifier = Modifier.testTag("vuz_v5_refresh_probe_button"),
      ) {
        if (probing) {
          CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
          Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = VuzStrings.t(language, "Kiểm tra lại", "Refresh probes"),
            tint = MaterialTheme.colorScheme.primary,
          )
        }
      }
    }

    Spacer(Modifier.height(10.dp))

    // Live Loopback Status Badges
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val uiOk = probe?.webDashboard?.reachable == true
      val rtOk = probe?.nineRouter?.reachable == true
      NeonBadge(
        text = if (uiOk) "vuz ui :7979 ON (${probe?.webDashboard?.latencyMs ?: 0}ms)" else "vuz ui :7979 OFF",
        color = if (uiOk) vuzColors.success else vuzColors.warning,
      )
      NeonBadge(
        text = if (rtOk) "9Router :20128 ON" else "9Router :20128 OFF",
        color = if (rtOk) vuzColors.success else vuzColors.warning,
      )
    }

    Spacer(Modifier.height(10.dp))

    // Primary Web Dashboard & Diagnostics Actions
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Button(
        onClick = {
          if (probe?.webDashboard?.reachable == true) {
            openDashboard()
          } else {
            dispatchVuz("start_ui", listOf("ui"), background = false)
          }
        },
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 48.dp)
          .testTag("vuz_v5_open_ui_button"),
      ) {
        Icon(
          imageVector = if (probe?.webDashboard?.reachable == true) Icons.Filled.OpenInBrowser else Icons.Filled.PlayArrow,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
          text = if (probe?.webDashboard?.reachable == true) {
            VuzStrings.t(language, "Mở Web UI", "Open Web UI")
          } else {
            VuzStrings.t(language, "Chạy vuz ui", "Run vuz ui")
          },
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      OutlinedButton(
        onClick = { dispatchVuz("doctor_fix", listOf("doctor", "--fix"), background = false) },
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 48.dp)
          .testTag("vuz_v5_doctor_fix_button"),
      ) {
        Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("doctor --fix", maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }

    Spacer(Modifier.height(8.dp))

    // Quick AI & --proot Termux Controls
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      FilledTonalButton(
        onClick = { dispatchVuz("install_claude_proot", listOf("ai", "install", "claude", "--proot")) },
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_v5_install_claude_button"),
        contentPadding = PaddingValues(horizontal = 8.dp),
      ) {
        Text("Claude --proot", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      FilledTonalButton(
        onClick = { dispatchVuz("install_opencode_proot", listOf("ai", "install", "opencode", "--proot")) },
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_v5_install_opencode_button"),
        contentPadding = PaddingValues(horizontal = 8.dp),
      ) {
        Text("OpenCode --proot", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }

    Spacer(Modifier.height(6.dp))

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      OutlinedButton(
        onClick = { dispatchVuz("ai_on", listOf("ai", "on")) },
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_v5_ai_on_button"),
        contentPadding = PaddingValues(horizontal = 6.dp),
      ) {
        Text("ai on", style = MaterialTheme.typography.labelSmall, maxLines = 1)
      }
      OutlinedButton(
        onClick = { dispatchVuz("ai_test", listOf("ai", "test")) },
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_v5_ai_test_button"),
        contentPadding = PaddingValues(horizontal = 6.dp),
      ) {
        Text("ai test", style = MaterialTheme.typography.labelSmall, maxLines = 1)
      }
      OutlinedButton(
        onClick = { dispatchVuz("stop_all", listOf("stop-all")) },
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_v5_stop_all_button"),
        contentPadding = PaddingValues(horizontal = 6.dp),
      ) {
        Text("stop-all", style = MaterialTheme.typography.labelSmall, maxLines = 1, color = vuzColors.danger)
      }
    }

    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

    // 3-Category AI Stack Diagnostics
    Text(
      text = VuzStrings.t(language, "Chẩn đoán lỗi AI (3 nhóm)", "AI Stack Diagnostics (3 groups)"),
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
      value = aiLogInput,
      onValueChange = { aiLogInput = it },
      label = {
        Text(VuzStrings.t(language, "Dán dòng lỗi Termux/9Router (tùy chọn)", "Paste Termux/9Router error log (optional)"))
      },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().testTag("vuz_v5_ai_log_input"),
    )
    Spacer(Modifier.height(8.dp))
    val diagColor = when (diagnosis.category) {
      VuzAiErrorCategory.HEALTHY -> vuzColors.success
      VuzAiErrorCategory.ROUTER_UNREACHABLE -> vuzColors.warning
      VuzAiErrorCategory.BINARY_ARCH_OR_MISSING,
      VuzAiErrorCategory.KEY_OR_MODEL -> vuzColors.danger
    }
    Surface(
      shape = RoundedCornerShape(12.dp),
      color = diagColor.copy(alpha = 0.10f),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = VuzStrings.t(language, diagnosis.category.labelVi, diagnosis.category.labelEn),
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
          color = diagColor,
        )
        Text(
          text = VuzStrings.t(language, diagnosis.summaryVi, diagnosis.summaryEn),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = diagnosis.fixCommand,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          IconButton(
            onClick = { copyText(diagnosis.fixCommand) },
            modifier = Modifier.testTag("vuz_v5_copy_fix_button"),
          ) {
            Icon(
              Icons.Filled.ContentCopy,
              contentDescription = VuzStrings.t(language, "Chép lệnh sửa", "Copy fix command"),
              modifier = Modifier.size(18.dp),
            )
          }
          FilledTonalButton(
            onClick = { dispatchVuz("apply_fix", diagnosis.fixArgs) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("vuz_v5_run_fix_button"),
          ) {
            Text(VuzStrings.t(language, "Chạy", "Run"))
          }
        }
      }
    }

    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

    // Web Studio Template Builder (Svelte / Astro)
    Text(
      text = VuzStrings.t(language, "Web Studio — Mẫu mới (v5.1)", "Web Studio — New Template (v5.1)"),
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(Modifier.height(6.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedTextField(
        value = projectNameInput,
        onValueChange = { projectNameInput = it },
        label = { Text(VuzStrings.t(language, "Tên dự án", "Project slug")) },
        singleLine = true,
        modifier = Modifier.weight(1f).testTag("vuz_v5_web_slug_input"),
      )
      VuzWebTemplate.entries.forEach { tpl ->
        FilterChip(
          selected = selectedTemplate == tpl,
          onClick = { selectedTemplate = tpl },
          label = { Text(tpl.label, maxLines = 1) },
          modifier = Modifier.heightIn(min = 48.dp).testTag("vuz_v5_tpl_${tpl.code}"),
        )
      }
    }
    Spacer(Modifier.height(6.dp))
    val cmdPair = webCmdResult.getOrNull()
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = cmdPair?.first ?: VuzStrings.t(language, "Tên dự án không hợp lệ (a-z, 0-9, '-')", "Invalid slug (a-z, 0-9, '-')"),
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
        color = if (cmdPair != null) MaterialTheme.colorScheme.primary else vuzColors.danger,
        modifier = Modifier.weight(1f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      IconButton(
        onClick = { cmdPair?.let { copyText(it.first) } },
        enabled = cmdPair != null,
        modifier = Modifier.testTag("vuz_v5_copy_web_cmd_button"),
      ) {
        Icon(Icons.Filled.ContentCopy, contentDescription = VuzStrings.t(language, "Chép lệnh", "Copy command"), modifier = Modifier.size(18.dp))
      }
      OutlinedButton(
        onClick = { cmdPair?.let { dispatchVuz("web_new_${selectedTemplate.code}", it.second) } },
        enabled = cmdPair != null,
        modifier = Modifier.heightIn(min = 48.dp).testTag("vuz_v5_run_web_cmd_button"),
      ) {
        Text(VuzStrings.t(language, "Tạo", "Create"))
      }
    }

    AnimatedVisibility(visible = !statusLine.isNullOrBlank()) {
      Text(
        text = statusLine.orEmpty(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
      )
    }
  }
}
