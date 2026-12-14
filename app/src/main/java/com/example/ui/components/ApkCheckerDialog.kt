package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AppLanguage
import com.example.tools.ApkInstallManager
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun ApkCheckerDialog(
  language: AppLanguage,
  defaultExpectedSha: String = "",
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var expectedSha by remember(defaultExpectedSha) { mutableStateOf(defaultExpectedSha) }
  var pickedUri by remember { mutableStateOf<Uri?>(null) }
  var report by remember { mutableStateOf<ApkInstallManager.ApkInspectionReport?>(null) }
  var scanning by remember { mutableStateOf(false) }
  var copiedSha by remember { mutableStateOf(false) }

  fun runInspection(uri: Uri, expected: String) {
    scope.launch {
      scanning = true
      val res = withContext(Dispatchers.IO) {
        ApkInstallManager.inspectUserPickedApk(
          context = context,
          contentUri = uri,
          expectedShaRaw = expected,
        )
      }
      report = res
      scanning = false
    }
  }

  val picker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) {
      pickedUri = uri
      runInspection(uri, expectedSha)
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surface,
    icon = {
      Icon(
        imageVector = Icons.Filled.VerifiedUser,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
      )
    },
    title = {
      Text(
        text = VuzStrings.t(language, "Kiểm tra toàn vẹn APK", "APK Integrity Checker"),
        fontWeight = FontWeight.Bold,
      )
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
          text = VuzStrings.t(
            language,
            "Chọn file .apk đã tải về để kiểm tra SHA-256, chữ ký nhà phát hành và khả năng cài đè trước khi cài đặt.",
            "Select a downloaded .apk file to inspect its SHA-256, publisher certificate, and upgrade compatibility before installing.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
          value = expectedSha,
          onValueChange = { expectedSha = it },
          label = {
            Text(
              VuzStrings.t(
                language,
                "SHA-256 kỳ vọng (tùy chọn, từ trang tải/SHA256SUMS)",
                "Expected SHA-256 (optional, from download page/SHA256SUMS)",
              ),
            )
          },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("apk_checker_expected_sha_input"),
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(
            onClick = {
              picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*"))
            },
            enabled = !scanning,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("apk_checker_pick_button"),
          ) {
            Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Chọn file APK", "Pick APK File"))
          }
          if (pickedUri != null) {
            OutlinedButton(
              onClick = { pickedUri?.let { runInspection(it, expectedSha) } },
              enabled = !scanning,
              modifier = Modifier.heightIn(min = 48.dp).testTag("apk_checker_recheck_button"),
            ) {
              Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "So sánh", "Recheck"))
            }
          }
        }

        if (scanning) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(
              text = VuzStrings.t(language, "Đang tính SHA-256 & đọc chứng chỉ...", "Computing SHA-256 & reading certificate..."),
              style = MaterialTheme.typography.bodySmall,
            )
          }
        }

        report?.let { rep ->
          if (!rep.ok) {
            Surface(color = RoseDanger.copy(alpha = 0.14f), shape = MaterialTheme.shapes.small) {
              Text(
                text = rep.error,
                style = MaterialTheme.typography.bodySmall,
                color = RoseDanger,
                modifier = Modifier.fillMaxWidth().padding(10.dp),
              )
            }
          } else {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                val mb = String.format(Locale.US, "%.2f MB", rep.sizeBytes / (1024.0 * 1024.0))
                Text(
                  text = "${rep.fileName} ($mb)",
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.SemiBold,
                )
                if (rep.packageName.isNotBlank()) {
                  Text(
                    text = "${rep.packageName} • v${rep.versionName} (code ${rep.versionCode})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                  )
                }

                when (rep.matchesExpectedSha) {
                  true -> StatusLine(
                    ok = true,
                    text = VuzStrings.t(language, "KHỚP 100% SHA-256 kỳ vọng — tệp nguyên vẹn.", "EXACT SHA-256 MATCH — file is authentic."),
                  )
                  false -> StatusLine(
                    ok = false,
                    text = VuzStrings.t(
                      language,
                      "CẢNH BÁO [VZ-3002]: SHA-256 KHÔNG KHỚP! Có thể tải lỗi hoặc tệp bị sửa đổi.",
                      "WARNING [VZ-3002]: SHA-256 MISMATCH! Download may be corrupted or tampered.",
                    ),
                  )
                  null -> Unit
                }

                when (rep.matchesRunningCert) {
                  true -> StatusLine(
                    ok = true,
                    text = VuzStrings.t(language, "Chữ ký khớp bản đang cài — cài đè trực tiếp được.", "Signer cert matches installed app — in-place update OK."),
                  )
                  false -> StatusLine(
                    ok = false,
                    text = VuzStrings.t(
                      language,
                      "Chữ ký KHÁC bản đang cài ([VZ-3003]) — cần sao lưu và gỡ bản cũ trước.",
                      "Signer cert DIFFERS from installed app ([VZ-3003]) — backup and uninstall first.",
                    ),
                  )
                  null -> Unit
                }

                Text(
                  text = "SHA-256:\n${rep.sha256}",
                  style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (rep.signerCertSha256.isNotBlank()) {
                  Text(
                    text = "Signer Cert SHA-256:\n${rep.signerCertSha256}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Text(
                  text = "CLI: ${rep.sha256sumCommand}",
                  style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  TextButton(
                    onClick = {
                      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                      cm.setPrimaryClip(ClipData.newPlainText("vztool_checked_sha256", rep.sha256))
                      copiedSha = true
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                  ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (copiedSha) VuzStrings.t(language, "Đã sao chép ✓", "Copied ✓") else VuzStrings.t(language, "Sao chép SHA", "Copy SHA"))
                  }
                }
              }
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = onDismiss,
        modifier = Modifier.heightIn(min = 48.dp).testTag("apk_checker_close_button"),
      ) {
        Text(VuzStrings.t(language, "Đóng", "Close"))
      }
    },
  )
}

@Composable
private fun StatusLine(ok: Boolean, text: String) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Icon(
      imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.Error,
      contentDescription = null,
      tint = if (ok) EmeraldSuccess else RoseDanger,
      modifier = Modifier.size(16.dp),
    )
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = if (ok) EmeraldSuccess else RoseDanger,
      fontWeight = FontWeight.Medium,
    )
  }
}
