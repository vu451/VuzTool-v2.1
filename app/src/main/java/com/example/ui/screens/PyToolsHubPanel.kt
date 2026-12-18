package com.example.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.SystemSettingsState
import com.example.data.model.AppLanguage
import com.example.security.DistributionPolicy
import com.example.tools.*
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets

@Composable
fun PyToolsHubPanel(
  language: AppLanguage,
  settings: SystemSettingsState,
  onOpenLoadTestTab: (() -> Unit)? = null,
  onAuditAction: (String, String, String) -> Unit = { _, _, _ -> },
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val pyBundle by VuzScriptManager.pyToolsState.collectAsStateWithLifecycle()
  var customTools by remember { mutableStateOf<List<CustomPyToolEntry>>(emptyList()) }
  var statusMessage by remember { mutableStateOf<String?>(null) }
  var nativeOutput by remember { mutableStateOf<String?>(null) }
  var probeHostInput by rememberSaveable { mutableStateOf("cloudflare.com") }

  var showCreateDialog by remember { mutableStateOf(false) }
  var newFileName by remember { mutableStateOf("my_helper.py") }
  var newScriptCode by remember {
    mutableStateOf(
      """#!/usr/bin/env python3
\"\"\"Custom Vuz Python utility script.\"\"\"
import argparse, json

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--target", default="127.0.0.1", help="Target host or value")
    p.add_argument("--json", action="store_true", help="Output JSON")
    args = p.parse_args()
    print(json.dumps({"ok": True, "target": args.target}))

if __name__ == "__main__":
    main()
""".trimIndent(),
    )
  }

  var previewTool by remember { mutableStateOf<Pair<String, String>?>(null) }

  fun reloadStores() {
    VuzScriptManager.refreshBundledMetadata(context)
    customTools = CustomPyToolStore.listCustomTools(context)
  }

  LaunchedEffect(Unit) {
    reloadStores()
  }

  val openDocLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) {
      val displayName = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
          if (c.moveToFirst()) c.getString(0) else null
        }
      }.getOrNull()
      CustomPyToolStore.importFromUri(context, uri, displayName).fold(
        onSuccess = { entry ->
          reloadStores()
          statusMessage = VuzStrings.t(
            language,
            "Đã thêm ${entry.filename} (SHA-256: ${entry.sha256.take(12)}...).",
            "Imported ${entry.filename} (SHA-256: ${entry.sha256.take(12)}...).",
          )
        },
        onFailure = { err ->
          statusMessage = err.message ?: "Import failed"
        },
      )
    }
  }

  CyberCard(accentColor = ElectricPurple) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
        Icon(Icons.Filled.Code, contentDescription = null, tint = ElectricPurple)
        Text(
          text = stringResource(R.string.py_tools_hub_title),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
        )
      }
      NeonBadge("${pyBundle.tools.size} + ${customTools.size} .PY", NeonCyan)
    }
    Spacer(Modifier.height(4.dp))
    Text(
      VuzStrings.t(
        language,
        "Bộ tool Python chuẩn hóa (LoadTest Ultra, NetProbe, SysWatchdog, HashVault) và kho nạp script .py cá nhân qua chọn tệp an toàn.",
        "Curated Python utilities (LoadTest Ultra, NetProbe, SysWatchdog, HashVault) plus zero-permission custom .py script library.",
      ),
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )
    Spacer(Modifier.height(8.dp))

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      Button(
        onClick = { openDocLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) },
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("py_tools_import_btn"),
      ) {
        Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.py_tools_import_btn), maxLines = 1)
      }
      FilledTonalButton(
        onClick = { showCreateDialog = true },
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("py_tools_create_btn"),
      ) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.py_tools_create_btn), maxLines = 1)
      }
    }

    if (DistributionPolicy.allowTermuxBridge) {
      Spacer(Modifier.height(6.dp))
      OutlinedButton(
        onClick = {
          val (_, msg) = PrivilegeAndTermuxBridge.dispatchVerifiedBundleUpdate(context, includePyTools = true, onAuditAction)
          statusMessage = msg
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("py_tools_sync_all_btn"),
      ) {
        Icon(Icons.Filled.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
          VuzStrings.t(
            language,
            "Đồng bộ tất cả sang Termux (vuz + VuzBot + 4 Py Tools)",
            "Sync All to Termux (vuz + VuzBot + 4 Py Tools)",
          ),
          maxLines = 1,
        )
      }
    }

    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
      value = probeHostInput,
      onValueChange = { probeHostInput = it },
      label = { Text(VuzStrings.t(language, "Host cho NetProbe (VD: cloudflare.com)", "Host for NetProbe (e.g. cloudflare.com)")) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth(),
    )

    Spacer(Modifier.height(10.dp))
    Text(
      VuzStrings.t(language, "1. Công cụ Python tích hợp (Kèm chạy Native trên App):", "1. Bundled Python Tools (With In-App Native Runner):"),
      style = MaterialTheme.typography.labelLarge,
      color = NeonCyan,
    )
    Spacer(Modifier.height(6.dp))

    pyBundle.tools.forEach { tool ->
      val synced = tool.filename in pyBundle.installedInTermuxNames
      Surface(
        color = SurfaceElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, SurfaceBorder),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("py_tool_card_${tool.id}"),
      ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
              Text("${tool.name} (${tool.filename})", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
              Text(
                if (language == AppLanguage.VI) tool.summaryVi else tool.summaryEn,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
              )
            }
            NeonBadge(if (synced) "SYNCED v${tool.version}" else "v${tool.version}", if (synced) EmeraldSuccess else NeonCyan)
          }
          Text(
            "SHA-256: ${tool.sha256.take(20)}...",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = TextMuted,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            FilledTonalButton(
              onClick = {
                when (tool.id) {
                  "lt_ultra" -> {
                    onOpenLoadTestTab?.invoke()
                    statusMessage = VuzStrings.t(language, "Đã mở LoadTest Ultra Studio trực quan bên trên.", "LoadTest Ultra visual Studio ready above.")
                  }
                  "net_probe" -> scope.launch {
                    val host = probeHostInput.trim().ifBlank { "cloudflare.com" }
                    val pf = LoadTestUltraEngine().runPreflightChecks(
                      UltraLoadConfig(
                        targetUrl = "https://$host/",
                        authorizedHostAllowlist = listOf(host),
                        ownerAuthorizationConfirmed = true,
                      ),
                    )
                    nativeOutput = "NetProbe Native -> $host\nDNS (${pf.dnsTimeMs}ms): ${pf.resolvedIps.joinToString(", ").ifBlank { pf.dnsError }}\n" +
                      "TLS: ${pf.tlsProtocol} (${pf.tlsDaysRemaining ?: "?"}d) ${pf.tlsIssuer}\nHEAD: HTTP ${pf.httpStatusCode} (${pf.ttfbMs}ms)"
                  }
                  "sys_watchdog" -> scope.launch {
                    val h = withContext(Dispatchers.IO) { HardwareTorchHelper.readEverydayHealth(context) }
                    val rt = Runtime.getRuntime()
                    val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
                    nativeOutput = "SysWatchdog Native\nBattery: ${h.batteryPercent}% (Charging=${h.isCharging})\n" +
                      "Storage Free: ${"%.2f".format(h.freeStorageGb)} GB / ${"%.2f".format(h.totalStorageGb)} GB\nJVM Heap Used: ${usedMb} MB"
                  }
                  "hash_vault" -> scope.launch {
                    val sb = StringBuilder("HashVault Native (Bundled + Custom .py)\n")
                    pyBundle.tools.forEach { t -> sb.appendLine("${t.sha256.take(12)}...  assets/${t.filename}") }
                    customTools.forEach { c -> sb.appendLine("${c.sha256.take(12)}...  custom/${c.filename} (${c.sizeBytes}B)") }
                    nativeOutput = sb.toString().trim()
                  }
                }
              },
              modifier = Modifier.heightIn(min = 48.dp).testTag("py_tool_run_native_${tool.id}"),
            ) {
              Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Chạy trên App", "Run in App"), maxLines = 1)
            }
            if (DistributionPolicy.allowTermuxBridge) {
              OutlinedButton(
                onClick = {
                  val bytes = runCatching {
                    context.assets.open("${VuzScriptManager.ASSET_PY_TOOLS_DIR}/${tool.filename}").use { it.readBytes() }
                  }.getOrNull()
                  if (bytes != null) {
                    val (_, msg) = PrivilegeAndTermuxBridge.dispatchVerifiedPyToolInstall(
                      context = context,
                      filename = tool.filename,
                      scriptBytes = bytes,
                      expectedSha256 = tool.sha256,
                      version = tool.version,
                      onAudit = onAuditAction,
                    )
                    statusMessage = msg
                  }
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("py_tool_install_${tool.id}"),
              ) {
                Text(VuzStrings.t(language, "Đẩy sang Termux", "Push to Termux"), maxLines = 1)
              }
            }
            TextButton(
              onClick = {
                val txt = runCatching {
                  context.assets.open("${VuzScriptManager.ASSET_PY_TOOLS_DIR}/${tool.filename}").bufferedReader().use { it.readText() }
                }.getOrDefault("")
                previewTool = tool.filename to txt.take(4000)
              },
              modifier = Modifier.heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Xem mã", "Source"), maxLines = 1)
            }
          }
        }
      }
    }

    if (customTools.isNotEmpty()) {
      Spacer(Modifier.height(10.dp))
      Text(
        VuzStrings.t(language, "2. Script Python của bạn (${customTools.size}):", "2. Your Custom .py Scripts (${customTools.size}):"),
        style = MaterialTheme.typography.labelLarge,
        color = ElectricPurple,
      )
      Spacer(Modifier.height(6.dp))
      customTools.forEach { entry ->
        Surface(
          color = SurfaceElevated,
          shape = RoundedCornerShape(10.dp),
          border = BorderStroke(1.dp, ElectricPurple.copy(alpha = 0.45f)),
          modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("custom_py_card_${entry.filename}"),
        ) {
          Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Text(entry.filename, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
              NeonBadge("${entry.sizeBytes}B", ElectricPurple)
            }
            Text(entry.summary, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            if (entry.parsedArgs.isNotEmpty()) {
              Text(
                "CLI Args: " + entry.parsedArgs.joinToString(", ") { it.flags },
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = NeonCyan,
              )
            }
            Text(
              "SHA-256: ${entry.sha256.take(16)}...",
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
              color = TextMuted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              if (DistributionPolicy.allowTermuxBridge) {
                OutlinedButton(
                  onClick = {
                    val bytes = CustomPyToolStore.readScriptBytes(context, entry.filename)
                    if (bytes != null) {
                      val (_, msg) = PrivilegeAndTermuxBridge.dispatchVerifiedPyToolInstall(
                        context = context,
                        filename = entry.filename,
                        scriptBytes = bytes,
                        expectedSha256 = entry.sha256,
                        onAudit = onAuditAction,
                      )
                      statusMessage = msg
                    }
                  },
                  modifier = Modifier.heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Đẩy Termux", "Push Termux"), maxLines = 1)
                }
              }
              TextButton(
                onClick = {
                  val txt = CustomPyToolStore.readScriptBytes(context, entry.filename)?.toString(StandardCharsets.UTF_8).orEmpty()
                  previewTool = entry.filename to txt.take(4000)
                },
                modifier = Modifier.heightIn(min = 48.dp),
              ) { Text(VuzStrings.t(language, "Xem", "View")) }
              IconButton(
                onClick = {
                  CustomPyToolStore.deleteCustomTool(context, entry.filename)
                  reloadStores()
                },
              ) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete ${entry.filename}", tint = RoseDanger)
              }
            }
          }
        }
      }
    }

    nativeOutput?.let { out ->
      Spacer(Modifier.height(8.dp))
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().testTag("py_tools_native_output"),
      ) {
        Text(
          text = out,
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
          color = EmeraldSuccess,
          modifier = Modifier.padding(10.dp),
        )
      }
    }

    statusMessage?.let { msg ->
      Spacer(Modifier.height(6.dp))
      Text(msg, style = MaterialTheme.typography.labelSmall, color = NeonCyan)
    }
  }

  if (showCreateDialog) {
    AlertDialog(
      onDismissRequest = { showCreateDialog = false },
      containerColor = SurfaceDark,
      title = { Text(stringResource(R.string.py_tools_create_btn), color = NeonCyan) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = newFileName,
            onValueChange = { newFileName = it },
            label = { Text("Filename (*.py)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("py_create_filename_input"),
          )
          OutlinedTextField(
            value = newScriptCode,
            onValueChange = { newScriptCode = it },
            label = { Text("Python 3 Source") },
            minLines = 6,
            maxLines = 10,
            modifier = Modifier.fillMaxWidth().testTag("py_create_code_input"),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            CustomPyToolStore.saveCustomScript(
              context = context,
              rawFilename = newFileName,
              bytes = newScriptCode.toByteArray(StandardCharsets.UTF_8),
            ).fold(
              onSuccess = { entry ->
                showCreateDialog = false
                reloadStores()
                statusMessage = VuzStrings.t(language, "Đã lưu ${entry.filename}", "Saved ${entry.filename}")
              },
              onFailure = { statusMessage = it.message },
            )
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("py_create_save_btn"),
        ) { Text(VuzStrings.t(language, "Lưu .py", "Save .py")) }
      },
      dismissButton = {
        TextButton(onClick = { showCreateDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }

  previewTool?.let { (fname, code) ->
    AlertDialog(
      onDismissRequest = { previewTool = null },
      containerColor = SurfaceDark,
      title = { Text(fname, color = NeonCyan) },
      text = {
        Surface(color = ObsidianBg, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
          Text(
            text = code,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = TextPrimary,
            modifier = Modifier.padding(10.dp),
          )
        }
      },
      confirmButton = {
        Button(onClick = { previewTool = null }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Đóng", "Close"))
        }
      },
    )
  }
}
