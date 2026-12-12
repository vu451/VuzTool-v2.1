package com.example.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AppLanguage
import com.example.tools.ModHubManager
import com.example.tools.SignedCatalogPlugin
import com.example.tools.VuzPkgInspectResult
import com.example.tools.VuzPkgTrustTier
import com.example.ui.theme.*

@Composable
fun VuzPkgInspectConfirmDialog(
  inspect: VuzPkgInspectResult,
  language: AppLanguage,
  onConfirm: (userConfirmedUnverified: Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  val m = inspect.manifest
  val isUnverified = inspect.trustTier == VuzPkgTrustTier.UNVERIFIED
  var riskAccepted by remember(inspect) { mutableStateOf(!isUnverified) }

  val tierColor = when (inspect.trustTier) {
    VuzPkgTrustTier.OFFICIAL -> NeonCyan
    VuzPkgTrustTier.VERIFIED_AUTHOR -> EmeraldSuccess
    VuzPkgTrustTier.UNVERIFIED -> RoseDanger
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(
          imageVector = if (isUnverified) Icons.Filled.WarningAmber else Icons.Filled.VerifiedUser,
          contentDescription = null,
          tint = tierColor,
        )
        Text(
          text = VuzStrings.t(language, "Kiểm tra gói .vuzpkg", "Inspect .vuzpkg Bundle"),
          color = tierColor,
        )
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          NeonBadge(
            text = if (language == AppLanguage.VI) inspect.trustTier.labelVi else inspect.trustTier.labelEn,
            color = tierColor,
          )
          NeonBadge(text = "v${m.version}", color = ElectricPurple)
          NeonBadge(text = m.license, color = TextSecondary)
        }
        Text("${m.name} (${m.id})", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
        Text(
          VuzStrings.t(
            language,
            "Tác giả: ${m.author} • ${m.files.size} tệp (${inspect.totalExtractedBytes / 1024} KB)",
            "Author: ${m.author} • ${m.files.size} files (${inspect.totalExtractedBytes / 1024} KB)",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        if (m.authorPublicKeyHex.isNotBlank()) {
          Text("Key: ${m.authorPublicKeyHex.take(16)}…", style = MaterialTheme.typography.labelSmall, color = EmeraldSuccess)
        }
        Text(
          text = if (m.permissions.isEmpty()) {
            VuzStrings.t(language, "Quyền yêu cầu: Không có quyền nhạy cảm.", "Requested permissions: None.")
          } else {
            VuzStrings.t(language, "Quyền yêu cầu: ${m.permissions.joinToString()}", "Requested permissions: ${m.permissions.joinToString()}")
          },
          style = MaterialTheme.typography.labelSmall,
          color = if (m.permissions.isEmpty()) EmeraldSuccess else AmberWarning,
        )
        Text("SHA-256: ${inspect.archiveSha256.take(24)}…", style = MaterialTheme.typography.labelSmall, color = TextMuted)

        if (isUnverified) {
          Surface(color = RoseDanger.copy(alpha = 0.14f), shape = MaterialTheme.shapes.small) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Text(
                VuzStrings.t(
                  language,
                  "CẢNH BÁO: Gói này KHÔNG có chữ ký Ed25519 hợp lệ. Gói sẽ bị khóa an toàn sau khi cài và không tự động chạy.",
                  "WARNING: Package lacks a valid Ed25519 signature. It will remain sandbox-locked after install and never auto-execute.",
                ),
                style = MaterialTheme.typography.labelSmall,
                color = RoseDanger,
              )
              Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                  checked = riskAccepted,
                  onCheckedChange = { riskAccepted = it },
                  modifier = Modifier.testTag("vuzpkg_unverified_ack"),
                )
                Text(
                  VuzStrings.t(language, "Tôi hiểu rủi ro & xác nhận cài đặt", "I understand the risk & confirm install"),
                  style = MaterialTheme.typography.labelSmall,
                  color = TextPrimary,
                )
              }
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(riskAccepted) },
        enabled = riskAccepted,
        modifier = Modifier.heightIn(min = 48.dp).testTag("vuzpkg_confirm_install"),
      ) {
        Text(VuzStrings.t(language, "Cài đặt .vuzpkg", "Install .vuzpkg"))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(VuzStrings.t(language, "Hủy", "Cancel"))
      }
    },
  )
}

@Composable
fun SubmitCommunityPluginDialog(
  language: AppLanguage,
  onSubmit: (
    id: String,
    name: String,
    version: String,
    description: String,
    category: String,
    pluginType: String,
    licenseType: String,
    sourceUrl: String,
    manifestJson: String,
    permissions: List<String>,
  ) -> Unit,
  onDismiss: () -> Unit,
) {
  var id by remember { mutableStateOf("community_probe_pack") }
  var name by remember { mutableStateOf("Community HTTPS Probe") }
  var version by remember { mutableStateOf("1.0.0") }
  var desc by remember { mutableStateOf("Open-source declarative HTTPS probe") }
  var selectedLicense by remember { mutableStateOf("MIT") }
  var sourceUrl by remember { mutableStateOf("https://github.com/example/vuz-plugin") }
  var manifestJson by remember { mutableStateOf("""{"action":"http_get_status","url":"https://{{input}}"}""") }
  val licenses = remember { ModHubManager.ALLOWED_REDISTRIBUTION_LICENSES.toList() }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = {
      Text(VuzStrings.t(language, "Gửi gói lên Kho Cộng Đồng", "Submit Community Package"), color = NeonCyan)
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          VuzStrings.t(
            language,
            "Gói gửi lên sẽ ở trạng thái PENDING cho tới khi Admin duyệt trên Web Admin.",
            "Submissions stay PENDING until approved by Web Admin.",
          ),
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
        )
        OutlinedTextField(value = id, onValueChange = { id = it }, label = { Text("Package ID (a-z0-9._-)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = version, onValueChange = { version = it }, label = { Text("Version") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("License:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(licenses) { lic ->
            FilterChip(
              selected = selectedLicense == lic,
              onClick = { selectedLicense = lic },
              label = { Text(lic, style = MaterialTheme.typography.labelSmall) },
            )
          }
        }
        OutlinedTextField(value = sourceUrl, onValueChange = { sourceUrl = it }, label = { Text("Source URL (HTTPS)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = manifestJson, onValueChange = { manifestJson = it }, label = { Text("Declarative JSON") }, minLines = 2, modifier = Modifier.fillMaxWidth())
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onSubmit(id, name, version, desc, "community", "DECLARATIVE", selectedLicense, sourceUrl, manifestJson, emptyList())
          onDismiss()
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("submit_community_confirm"),
      ) {
        Text(VuzStrings.t(language, "Gửi kiểm duyệt", "Submit for Review"))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(VuzStrings.t(language, "Đóng", "Close"))
      }
    },
  )
}

@Composable
fun RatePluginDialog(
  plugin: SignedCatalogPlugin,
  language: AppLanguage,
  onSubmit: (stars: Int, comment: String) -> Unit,
  onDismiss: () -> Unit,
) {
  var stars by remember { mutableStateOf(5) }
  var comment by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = { Text(VuzStrings.t(language, "Đánh giá: ${plugin.nameVi}", "Rate: ${plugin.nameEn}"), color = NeonCyan) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
          (1..5).forEach { s ->
            IconButton(
              onClick = { stars = s },
              modifier = Modifier.size(48.dp).testTag("rate_star_$s"),
            ) {
              Icon(
                imageVector = if (s <= stars) Icons.Filled.Star else Icons.Filled.StarOutline,
                contentDescription = "$s stars",
                tint = if (s <= stars) AmberWarning else TextMuted,
              )
            }
          }
        }
        OutlinedTextField(
          value = comment,
          onValueChange = { comment = it },
          label = { Text(VuzStrings.t(language, "Nhận xét (tùy chọn)", "Comment (optional)")) },
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onSubmit(stars, comment); onDismiss() },
        modifier = Modifier.heightIn(min = 48.dp),
      ) {
        Text(VuzStrings.t(language, "Gửi đánh giá", "Submit Rating"))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(VuzStrings.t(language, "Hủy", "Cancel"))
      }
    },
  )
}

@Composable
fun ReportPluginDialog(
  plugin: SignedCatalogPlugin,
  language: AppLanguage,
  onSubmit: (reason: String, details: String) -> Unit,
  onDismiss: () -> Unit,
) {
  val reasons = remember(language) {
    listOf(
      "MALICIOUS" to VuzStrings.t(language, "Độc hại / Lừa đảo", "Malicious / Phishing"),
      "COPYRIGHT" to VuzStrings.t(language, "Vi phạm bản quyền", "Copyright / DMCA"),
      "BROKEN" to VuzStrings.t(language, "Lỗi / Không hoạt động", "Broken / Crash"),
    )
  }
  var reason by remember { mutableStateOf("MALICIOUS") }
  var details by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = { Text(VuzStrings.t(language, "Báo cáo vi phạm", "Report Package"), color = RoseDanger) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(reasons) { (code, label) ->
            FilterChip(
              selected = reason == code,
              onClick = { reason = code },
              label = { Text(label, style = MaterialTheme.typography.labelSmall) },
            )
          }
        }
        OutlinedTextField(
          value = details,
          onValueChange = { details = it },
          label = { Text(VuzStrings.t(language, "Chi tiết thêm", "Details")) },
          minLines = 2,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onSubmit(reason, details); onDismiss() },
        modifier = Modifier.heightIn(min = 48.dp),
      ) {
        Text(VuzStrings.t(language, "Gửi báo cáo", "Submit Report"))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(VuzStrings.t(language, "Hủy", "Cancel"))
      }
    },
  )
}

@Composable
fun SharePluginDialog(
  plugin: SignedCatalogPlugin,
  language: AppLanguage,
  onCopied: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val clipboard = LocalClipboardManager.current
  val payloadRes = remember(plugin) {
    ModHubManager.buildSharePayload(
      modId = plugin.id,
      name = plugin.nameVi,
      version = plugin.version,
      author = plugin.author,
      license = plugin.licenseType,
      sourceUrl = plugin.sourceUrl,
    )
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = { Text(VuzStrings.t(language, "Chia sẻ gói (${plugin.licenseType})", "Share Package (${plugin.licenseType})"), color = NeonCyan) },
    text = {
      payloadRes.fold(
        onSuccess = { json ->
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              VuzStrings.t(language, "Liên kết chia sẻ & ghi công nguồn hợp lệ:", "Valid attribution & deep-link share payload:"),
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            Surface(color = ObsidianBg, shape = MaterialTheme.shapes.small) {
              Text(json, style = MaterialTheme.typography.labelSmall, color = EmeraldSuccess, modifier = Modifier.padding(10.dp))
            }
          }
        },
        onFailure = { err ->
          Text(err.message.orEmpty(), style = MaterialTheme.typography.bodySmall, color = RoseDanger)
        },
      )
    },
    confirmButton = {
      payloadRes.getOrNull()?.let { json ->
        Button(
          onClick = {
            clipboard.setText(AnnotatedString(json))
            onCopied(VuzStrings.t(language, "Đã sao chép liên kết chia sẻ gói.", "Copied package share payload."))
            onDismiss()
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(VuzStrings.t(language, "Sao chép", "Copy"))
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(VuzStrings.t(language, "Đóng", "Close"))
      }
    },
  )
}
