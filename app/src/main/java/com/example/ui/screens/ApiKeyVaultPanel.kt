package com.example.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.security.ApiKeyEntrySummary
import com.example.core.security.ApiKeyProvider
import com.example.core.security.ApiKeyVaultStore
import com.example.data.model.AppLanguage
import com.example.security.DistributionPolicy
import com.example.tools.PrivilegeAndTermuxBridge
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ApiKeyVaultPanel(
  language: AppLanguage,
  onAuditAction: (String, String, String) -> Unit = { _, _, _ -> },
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val store = remember(context) { ApiKeyVaultStore(context.applicationContext) }

  var entries by remember { mutableStateOf<List<ApiKeyEntrySummary>>(emptyList()) }
  var filterProvider by remember { mutableStateOf<ApiKeyProvider?>(null) }
  var searchQuery by remember { mutableStateOf("") }
  var statusMessage by remember { mutableStateOf<String?>(null) }

  var revealedId by remember { mutableStateOf<String?>(null) }
  var revealedSecret by remember { mutableStateOf("") }

  var editorOpen by remember { mutableStateOf(false) }
  var editingEntry by remember { mutableStateOf<ApiKeyEntrySummary?>(null) }
  var pendingDelete by remember { mutableStateOf<ApiKeyEntrySummary?>(null) }
  var pendingTermuxSync by remember { mutableStateOf<ApiKeyEntrySummary?>(null) }

  fun reload() {
    scope.launch {
      entries = store.listEntries()
    }
  }

  LaunchedEffect(Unit) { reload() }

  // Auto re-mask any revealed secret after 30s
  LaunchedEffect(revealedId) {
    if (revealedId != null) {
      delay(30_000L)
      revealedId = null
      revealedSecret = ""
    }
  }

  val filtered = remember(entries, filterProvider, searchQuery) {
    val q = searchQuery.trim().lowercase()
    entries.filter { e ->
      (filterProvider == null || e.provider == filterProvider) &&
        (q.isEmpty() || e.label.lowercase().contains(q) || e.envVarName.lowercase().contains(q) || e.provider.label.lowercase().contains(q))
    }
  }

  fun copySensitive(label: String, secret: String, sensitive: Boolean = true) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, secret)
    if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      clip.description.extras = PersistableBundle().apply {
        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
      }
    }
    cm.setPrimaryClip(clip)
    statusMessage = VuzStrings.t(language, "Đã sao chép $label vào Clipboard.", "Copied $label to clipboard.")
  }

  CyberCard(accentColor = ElectricPurple) {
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
        Icon(Icons.Filled.Key, contentDescription = null, tint = ElectricPurple)
        Column {
          Text(
            VuzStrings.t(language, "Két Lưu Trữ API Key (AES-256-GCM)", "API Key Vault (AES-256-GCM)"),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
          )
          Text(
            VuzStrings.t(
              language,
              "Mã hóa phần cứng Android Keystore • Tự che sau 30 giây.",
              "Hardware-backed Android Keystore encryption • Auto-masks after 30s.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
        }
      }
      NeonBadge("${entries.size} KEY", ElectricPurple)
    }

    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      Button(
        onClick = {
          editingEntry = null
          editorOpen = true
        },
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("api_vault_add_btn"),
      ) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(VuzStrings.t(language, "Thêm API Key", "Add Key"), maxLines = 1)
      }
      OutlinedButton(
        onClick = {
          scope.launch {
            val masked = store.exportMaskedInventoryJson()
            copySensitive("API Key Inventory (Masked)", masked, sensitive = false)
            statusMessage = VuzStrings.t(language, "Đã chép danh mục JSON (đã che key thô).", "Copied masked inventory JSON (zero raw keys).")
          }
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("api_vault_export_masked_btn"),
      ) {
        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Xuất", "Export"), maxLines = 1)
      }
    }

    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
      value = searchQuery,
      onValueChange = { searchQuery = it },
      singleLine = true,
      leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
      label = { Text(VuzStrings.t(language, "Tìm tên key / biến môi trường", "Search label / env var")) },
      modifier = Modifier.fillMaxWidth().testTag("api_vault_search_input"),
    )

    Spacer(Modifier.height(6.dp))
    Row(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier.horizontalScroll(rememberScrollState()),
    ) {
      FilterChip(
        selected = filterProvider == null,
        onClick = { filterProvider = null },
        label = { Text(VuzStrings.t(language, "Tất cả", "All")) },
        modifier = Modifier.heightIn(min = 48.dp),
      )
      ApiKeyProvider.entries.forEach { p ->
        FilterChip(
          selected = filterProvider == p,
          onClick = { filterProvider = if (filterProvider == p) null else p },
          label = { Text(p.name, maxLines = 1) },
          modifier = Modifier.heightIn(min = 48.dp),
        )
      }
    }

    statusMessage?.let { msg ->
      Spacer(Modifier.height(6.dp))
      Text(msg, style = MaterialTheme.typography.bodySmall, color = NeonCyan)
    }

    Spacer(Modifier.height(8.dp))
    if (filtered.isEmpty()) {
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(Icons.Filled.VpnKey, contentDescription = null, tint = TextMuted, modifier = Modifier.size(28.dp))
          Text(
            VuzStrings.t(language, "Chưa có API key nào phù hợp.", "No API keys saved yet."),
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
          )
        }
      }
    } else {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        filtered.forEach { entry ->
          val isRevealed = revealedId == entry.id
          val rotationDue = entry.isRotationDue()
          Surface(
            color = ObsidianBg,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, if (rotationDue) AmberWarning.copy(alpha = 0.6f) else SurfaceBorder),
            modifier = Modifier.fillMaxWidth().testTag("api_vault_item_${entry.envVarName.lowercase()}"),
          ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(entry.label, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
                  Text(
                    "${entry.provider.label} • ${entry.envVarName}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = NeonCyan,
                  )
                }
                if (rotationDue) {
                  NeonBadge(VuzStrings.t(language, "NÊN ĐỔI", "ROTATE"), AmberWarning)
                }
              }
              Text(
                text = if (isRevealed) revealedSecret else entry.maskedKey,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = if (isRevealed) EmeraldSuccess else TextSecondary,
              )
              if (entry.baseUrl.isNotBlank()) {
                Text(entry.baseUrl, style = MaterialTheme.typography.labelSmall, color = TextMuted)
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                IconButton(
                  onClick = {
                    if (isRevealed) {
                      revealedId = null
                      revealedSecret = ""
                    } else {
                      scope.launch {
                        revealedSecret = store.revealSecret(entry.id)
                        revealedId = entry.id
                      }
                    }
                  },
                ) {
                  Icon(
                    if (isRevealed) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = VuzStrings.t(language, "Ẩn/hiện key", "Toggle reveal"),
                    tint = TextSecondary,
                    modifier = Modifier.size(18.dp),
                  )
                }
                IconButton(
                  onClick = {
                    scope.launch {
                      val raw = store.revealSecret(entry.id)
                      if (raw.isNotEmpty()) copySensitive(entry.label, raw, sensitive = true)
                    }
                  },
                ) {
                  Icon(Icons.Filled.ContentCopy, contentDescription = VuzStrings.t(language, "Sao chép key", "Copy key"), tint = NeonCyan, modifier = Modifier.size(18.dp))
                }
                if (DistributionPolicy.allowTermuxBridge) {
                  IconButton(onClick = { pendingTermuxSync = entry }) {
                    Icon(Icons.Filled.Terminal, contentDescription = VuzStrings.t(language, "Đẩy sang Termux", "Sync to Termux"), tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                  }
                }
                IconButton(onClick = {
                  editingEntry = entry
                  editorOpen = true
                }) {
                  Icon(Icons.Filled.Edit, contentDescription = VuzStrings.t(language, "Sửa key", "Edit key"), tint = AmberWarning, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { pendingDelete = entry }) {
                  Icon(Icons.Filled.DeleteOutline, contentDescription = VuzStrings.t(language, "Xóa key", "Delete key"), tint = RoseDanger, modifier = Modifier.size(18.dp))
                }
              }
            }
          }
        }
      }
    }
  }

  if (editorOpen) {
    ApiKeyEditorDialog(
      language = language,
      existing = editingEntry,
      onDismiss = { editorOpen = false },
      onSave = { label, provider, envVar, secret, baseUrl, note, rotateDays ->
        scope.launch {
          val res = store.upsertEntry(
            id = editingEntry?.id,
            label = label,
            provider = provider,
            envVarName = envVar,
            rawSecret = secret.ifBlank { null },
            baseUrl = baseUrl,
            note = note,
            rotateDays = rotateDays,
          )
          res.fold(
            onSuccess = {
              editorOpen = false
              statusMessage = VuzStrings.t(language, "Đã lưu mã hóa ${it.label}.", "Saved encrypted ${it.label}.")
              onAuditAction("api_key_vault_save", "Saved key entry ${it.envVarName} (redacted)", "INFO")
              reload()
            },
            onFailure = {
              statusMessage = it.message ?: "Error"
            },
          )
        }
      },
    )
  }

  pendingDelete?.let { target ->
    AlertDialog(
      onDismissRequest = { pendingDelete = null },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Xóa API Key?", "Delete API Key?"), color = RoseDanger) },
      text = {
        Text(
          VuzStrings.t(language, "Xóa vĩnh viễn '${target.label}' (${target.envVarName}) khỏi két mã hóa?", "Permanently delete '${target.label}' (${target.envVarName})?"),
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            pendingDelete = null
            scope.launch {
              store.deleteEntry(target.id)
              if (revealedId == target.id) {
                revealedId = null
                revealedSecret = ""
              }
              onAuditAction("api_key_vault_delete", "Deleted key entry ${target.envVarName}", "WARN")
              reload()
            }
          },
          colors = ButtonDefaults.buttonColors(containerColor = RoseDanger),
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(VuzStrings.t(language, "Xóa", "Delete"))
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingDelete = null }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }

  pendingTermuxSync?.let { target ->
    AlertDialog(
      onDismissRequest = { pendingTermuxSync = null },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Đồng bộ sang Termux env.sh?", "Sync to Termux env.sh?"), color = NeonCyan) },
      text = {
        Text(
          VuzStrings.t(
            language,
            "Ghi biến ${target.envVarName} vào ~/.vuztool/env.sh với quyền chmod 600 qua STDIN Base64 (không lộ trên dòng lệnh hay lịch sử shell).",
            "Write ${target.envVarName} into ~/.vuztool/env.sh with chmod 600 via Base64 STDIN (never exposed in argv or shell history).",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            pendingTermuxSync = null
            scope.launch {
              val raw = store.revealSecret(target.id)
              if (raw.isNotEmpty()) {
                val (_, msg) = PrivilegeAndTermuxBridge.dispatchVerifiedEnvKeySync(context, target.envVarName, raw, onAuditAction)
                statusMessage = msg
              }
            }
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(VuzStrings.t(language, "Đồng bộ", "Sync Now"))
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingTermuxSync = null }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}

@Composable
private fun ApiKeyEditorDialog(
  language: AppLanguage,
  existing: ApiKeyEntrySummary?,
  onDismiss: () -> Unit,
  onSave: (label: String, provider: ApiKeyProvider, envVar: String, secret: String, baseUrl: String, note: String, rotateDays: Int) -> Unit,
) {
  var provider by remember { mutableStateOf(existing?.provider ?: ApiKeyProvider.OPENAI) }
  var label by remember { mutableStateOf(existing?.label.orEmpty()) }
  var envVar by remember { mutableStateOf(existing?.envVarName ?: provider.defaultEnvVar) }
  var secret by remember { mutableStateOf("") }
  var showSecret by remember { mutableStateOf(false) }
  var baseUrl by remember { mutableStateOf(existing?.baseUrl ?: provider.defaultBaseUrl) }
  var note by remember { mutableStateOf(existing?.note.orEmpty()) }
  var rotateDaysText by remember { mutableStateOf((existing?.rotateDays ?: 90).toString()) }
  val hint = remember(provider, secret) {
    if (secret.isNotBlank()) ApiKeyVaultStore.checkKeyFormatHint(provider, secret) else null
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = {
      Text(
        if (existing == null) VuzStrings.t(language, "Thêm API Key mới", "Add API Key")
        else VuzStrings.t(language, "Cập nhật API Key", "Edit API Key"),
        color = NeonCyan,
      )
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
          ApiKeyProvider.entries.forEach { p ->
            FilterChip(
              selected = provider == p,
              onClick = {
                provider = p
                if (existing == null) {
                  envVar = p.defaultEnvVar
                  baseUrl = p.defaultBaseUrl
                }
              },
              label = { Text(p.name, maxLines = 1) },
              modifier = Modifier.heightIn(min = 48.dp),
            )
          }
        }
        OutlinedTextField(
          value = label,
          onValueChange = { label = it },
          singleLine = true,
          label = { Text(VuzStrings.t(language, "Tên hiển thị (vd: OpenAI Cá nhân)", "Label")) },
          modifier = Modifier.fillMaxWidth().testTag("api_vault_editor_label"),
        )
        OutlinedTextField(
          value = envVar,
          onValueChange = { envVar = it.uppercase() },
          singleLine = true,
          label = { Text(VuzStrings.t(language, "Biến môi trường (vd: OPENAI_API_KEY)", "Env Var Name")) },
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = secret,
          onValueChange = { secret = it },
          singleLine = true,
          visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
          trailingIcon = {
            IconButton(onClick = { showSecret = !showSecret }) {
              Icon(if (showSecret) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = "Toggle key visibility")
            }
          },
          label = {
            Text(
              if (existing == null) VuzStrings.t(language, "Giá trị API Key", "API Key Value")
              else VuzStrings.t(language, "Key mới (bỏ trống để giữ cũ)", "New key (blank keeps current)"),
            )
          },
          modifier = Modifier.fillMaxWidth().testTag("api_vault_editor_secret"),
        )
        if (hint != null) {
          Text(hint, style = MaterialTheme.typography.labelSmall, color = AmberWarning)
        }
        OutlinedTextField(
          value = baseUrl,
          onValueChange = { baseUrl = it },
          singleLine = true,
          label = { Text("Base URL (https://...)") },
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = rotateDaysText,
          onValueChange = { rotateDaysText = it.filter(Char::isDigit).take(3) },
          singleLine = true,
          label = { Text(VuzStrings.t(language, "Nhắc đổi key sau (ngày, 0 = tắt)", "Rotation reminder (days)")) },
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = note,
          onValueChange = { note = it },
          maxLines = 2,
          label = { Text(VuzStrings.t(language, "Ghi chú", "Note")) },
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onSave(label, provider, envVar, secret, baseUrl, note, rotateDaysText.toIntOrNull() ?: 90)
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("api_vault_editor_save_btn"),
      ) {
        Text(VuzStrings.t(language, "Lưu mã hóa", "Save Encrypted"))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(VuzStrings.t(language, "Hủy", "Cancel"))
      }
    },
  )
}
