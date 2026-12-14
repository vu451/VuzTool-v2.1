package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.BuildConfig
import com.example.data.model.AppLanguage
import com.example.data.remote.AppUpdateInfo
import com.example.security.ClipboardSafetyHelper
import com.example.ui.theme.*
import java.util.Locale

sealed interface OtaUiState {
  data object Idle : OtaUiState
  data class Downloading(val progressPct: Int, val downloadedBytes: Long, val totalBytes: Long) : OtaUiState
  data object Verifying : OtaUiState
  data object Installing : OtaUiState
  data class SignatureMismatch(
    val message: String,
    val runningSignerSha256: String,
    val otaSignerSha256: String,
  ) : OtaUiState
  data class Failed(val errorCode: String, val message: String) : OtaUiState
}

@Composable
fun AppUpdateDialog(
  update: AppUpdateInfo,
  otaUiState: OtaUiState,
  language: AppLanguage,
  onStartDownload: (AppUpdateInfo) -> Unit,
  onCancelDownload: () -> Unit,
  onDismissLater: (AppUpdateInfo) -> Unit,
  onOpenMigrationWizard: () -> Unit,
  onOpenApkChecker: (expectedSha: String) -> Unit = {},
  onDismissFailure: () -> Unit,
) {
  val context = LocalContext.current
  val currentCode = update.currentVersionCode.takeIf { it > 0L } ?: BuildConfig.VERSION_CODE.toLong()
  val isForced = update.mandatory || (currentCode in 1L until update.minVersionCode.toLong())
  var showTechDetails by remember { mutableStateOf(false) }

  val localizedNotes = remember(update, language) {
    if (language == AppLanguage.EN && update.releaseNotesEn.isNotBlank()) {
      update.releaseNotesEn
    } else {
      update.releaseNotes
    }
  }
  val isBusy = otaUiState is OtaUiState.Downloading ||
    otaUiState is OtaUiState.Verifying ||
    otaUiState is OtaUiState.Installing

  AlertDialog(
    onDismissRequest = { if (!isForced && !isBusy) onDismissLater(update) },
    properties = DialogProperties(
      dismissOnBackPress = !isForced && !isBusy,
      dismissOnClickOutside = !isForced && !isBusy,
    ),
    containerColor = MaterialTheme.colorScheme.surface,
    icon = {
      Icon(
        imageVector = if (isForced) Icons.Filled.SystemSecurityUpdateWarning else Icons.Filled.SystemUpdate,
        contentDescription = null,
        tint = if (isForced) AmberWarning else MaterialTheme.colorScheme.primary,
      )
    },
    title = {
      Text(
        text = if (isForced) {
          VuzStrings.t(language, "Bắt buộc cập nhật v${update.latestVersion}", "Mandatory Update: v${update.latestVersion}")
        } else {
          VuzStrings.t(language, "Có bản cập nhật mới v${update.latestVersion}", "Update Available: v${update.latestVersion}")
        },
        color = if (isForced) AmberWarning else MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 420.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        val codeText = if (update.latestVersionCode > 0L) " (build ${update.latestVersionCode})" else ""
        val sizeText = if (update.sizeBytes > 0L) {
          val mb = update.sizeBytes / (1024.0 * 1024.0)
          String.format(Locale.US, " • %.1f MB", mb)
        } else ""

        Text(
          text = VuzStrings.t(
            language,
            "Đang dùng: v${update.currentVersion} (code $currentCode) → Mới: v${update.latestVersion}$codeText$sizeText",
            "Current: v${update.currentVersion} (code $currentCode) → Latest: v${update.latestVersion}$codeText$sizeText",
          ),
          style = MaterialTheme.typography.labelLarge,
          color = EmeraldSuccess,
        )

        if (isForced) {
          Surface(
            color = AmberWarning.copy(alpha = 0.12f),
            shape = MaterialTheme.shapes.small,
          ) {
            Text(
              text = VuzStrings.t(
                language,
                "Phiên bản hiện tại thấp hơn mức tối thiểu (${update.minVersionCode}). Vui lòng cập nhật để tiếp tục sử dụng.",
                "Current build is below required minimum (${update.minVersionCode}). Please update to continue.",
              ),
              style = MaterialTheme.typography.bodySmall,
              color = AmberWarning,
              modifier = Modifier.padding(10.dp),
            )
          }
        }

        if (localizedNotes.isNotBlank()) {
          Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.medium,
          ) {
            Text(
              text = localizedNotes,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
          }
        }

        when (otaUiState) {
          is OtaUiState.Downloading -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              LinearProgressIndicator(
                progress = { (otaUiState.progressPct.coerceIn(0, 100)) / 100f },
                modifier = Modifier.fillMaxWidth(),
              )
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                val mbDown = String.format(Locale.US, "%.1f MB", otaUiState.downloadedBytes / (1024.0 * 1024.0))
                val mbTotal = if (otaUiState.totalBytes > 0L) {
                  String.format(Locale.US, " / %.1f MB", otaUiState.totalBytes / (1024.0 * 1024.0))
                } else ""
                Text(
                  text = VuzStrings.t(
                    language,
                    "Đang tải: ${otaUiState.progressPct}% ($mbDown$mbTotal)",
                    "Downloading: ${otaUiState.progressPct}% ($mbDown$mbTotal)",
                  ),
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.primary,
                )
                TextButton(
                  onClick = onCancelDownload,
                  modifier = Modifier.heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Tạm dừng", "Cancel"), color = RoseDanger)
                }
              }
            }
          }
          OtaUiState.Verifying -> {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
              Text(
                text = VuzStrings.t(language, "Đang xác minh SHA-256 & chữ ký APK...", "Verifying SHA-256 & APK signature..."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
              )
            }
          }
          OtaUiState.Installing -> {
            Text(
              text = VuzStrings.t(language, "Đang mở trình cài đặt Android...", "Opening Android PackageInstaller..."),
              style = MaterialTheme.typography.bodySmall,
              color = EmeraldSuccess,
            )
          }
          is OtaUiState.Failed -> {
            Surface(
              color = RoseDanger.copy(alpha = 0.14f),
              shape = MaterialTheme.shapes.small,
            ) {
              Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                  text = otaUiState.message,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurface,
                )
                if (otaUiState.errorCode == "INSTALL_PERMISSION" && com.example.security.DistributionPolicy.allowSelfOtaUpdates) {
                  Button(
                    onClick = {
                      runCatching {
                        context.startActivity(com.example.tools.ApkInstallManager.openUnknownAppSourcesSettingsIntent(context))
                      }.onFailure { err ->
                        com.example.security.VuzLogger.w("UpdateDialog", "Failed to open install unknown apps settings", err)
                      }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ota_open_install_settings_button"),
                  ) {
                    Text(androidx.compose.ui.res.stringResource(com.example.R.string.perm_open_settings))
                  }
                }
                if (otaUiState.errorCode == com.example.tools.OtaDownloadWorker.ERR_SHA256_MISMATCH) {
                  OutlinedButton(
                    onClick = { onOpenApkChecker(update.sha256) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ota_open_apk_checker_button"),
                  ) {
                    Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(VuzStrings.t(language, "Mở trình kiểm tra file APK", "Open APK Checker"))
                  }
                }
                TextButton(
                  onClick = {
                    onDismissFailure()
                    onStartDownload(update)
                  },
                  modifier = Modifier.heightIn(min = 48.dp),
                ) {
                  Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(VuzStrings.t(language, "Thử tải lại", "Retry Download"))
                }
              }
            }
          }
          is OtaUiState.SignatureMismatch -> {
            Surface(
              color = AmberWarning.copy(alpha = 0.15f),
              shape = MaterialTheme.shapes.small,
            ) {
              Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                  text = otaUiState.message,
                  style = MaterialTheme.typography.bodySmall,
                  color = AmberWarning,
                )
                Button(
                  onClick = onOpenMigrationWizard,
                  modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Mở hướng dẫn chuyển đổi 4 bước", "Open 4-Step Migration Guide"))
                }
              }
            }
          }
          OtaUiState.Idle -> Unit
        }

        if (update.sha256.isNotBlank() || update.source.isNotBlank()) {
          TextButton(
            onClick = { showTechDetails = !showTechDetails },
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Icon(
              imageVector = if (showTechDetails) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
              text = VuzStrings.t(language, "Chi tiết kỹ thuật", "Technical details"),
              style = MaterialTheme.typography.labelMedium,
            )
          }
          AnimatedVisibility(visible = showTechDetails) {
            Surface(
              color = MaterialTheme.colorScheme.surfaceVariant,
              shape = MaterialTheme.shapes.small,
            ) {
              Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                  text = "${VuzStrings.t(language, "Nguồn", "Source")}: ${update.source} • minSdk ${update.minSdk}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (update.sha256.isNotBlank()) {
                  Text(
                    text = "SHA-256: ${update.sha256}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  if (update.signerCertSha256.isNotBlank()) {
                    Text(
                      text = "Signer Cert: ${update.signerCertSha256}",
                      style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  TextButton(
                    onClick = {
                      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                      cm.setPrimaryClip(ClipData.newPlainText("vztool_apk_sha256", update.sha256))
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                  ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(VuzStrings.t(language, "Sao chép SHA-256", "Copy SHA-256"))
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
        onClick = {
          if (update.downloadUrl.endsWith(".apk", ignoreCase = true) && update.downloadUrl.startsWith("https://")) {
            onStartDownload(update)
          } else {
            runCatching {
              context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releasePageUrl)))
            }
            if (!isForced) onDismissLater(update)
          }
        },
        enabled = !isBusy,
        modifier = Modifier.heightIn(min = 48.dp).testTag("in_app_update_now_button"),
      ) {
        Text(VuzStrings.t(language, "Tải & Cài đặt ngay", "Download & Install"))
      }
    },
    dismissButton = {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(
          onClick = {
            runCatching {
              context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releasePageUrl)))
            }
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text("GitHub")
        }
        if (!isForced && !isBusy) {
          TextButton(
            onClick = { onDismissLater(update) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("in_app_update_later_button"),
          ) {
            Text(VuzStrings.t(language, "Để sau", "Later"))
          }
        }
      }
    },
  )
}

@Composable
fun SignatureMigrationDialog(
  language: AppLanguage,
  releaseUrl: String,
  runningSignerSha: String,
  otaSignerSha: String,
  onExportEncryptedBackup: (passphrase: String, onReady: (String) -> Unit) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  var passphrase by remember { mutableStateOf("") }
  var showPass by remember { mutableStateOf(false) }
  var exportedPayload by remember { mutableStateOf<String?>(null) }
  var copiedDone by remember { mutableStateOf(false) }

  SensitiveScreenEffect(enabled = true)

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surface,
    icon = { Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = AmberWarning) },
    title = {
      Text(
        text = VuzStrings.t(
          language,
          "Chuyển từ bản Thử nghiệm sang Chính thức",
          "Upgrade From Debug to Release Signature",
        ),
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
            "Android không cho cài đè khi bản hiện tại (chữ ký Debug) khác chữ ký bản Release chính thức. Hãy làm theo 4 bước sau để không mất dữ liệu:",
            "Android blocks in-place updates when a Debug-signed build transitions to an official Release key. Follow these 4 steps to keep all data safe:",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              text = VuzStrings.t(language, "Bước 1: Sao lưu dữ liệu mã hóa", "Step 1: Export Encrypted Backup"),
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            OutlinedTextField(
              value = passphrase,
              onValueChange = { passphrase = it },
              label = { Text(VuzStrings.t(language, "Mật khẩu bảo vệ sao lưu (tối thiểu 6 ký tự)", "Backup passphrase (min 6 chars)")) },
              singleLine = true,
              visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
              trailingIcon = {
                IconButton(onClick = { showPass = !showPass }) {
                  Icon(if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = null)
                }
              },
              modifier = Modifier.fillMaxWidth().testTag("migration_passphrase_input"),
            )
            Button(
              onClick = {
                if (passphrase.trim().length >= 6) {
                  onExportEncryptedBackup(passphrase.trim()) { json ->
                    exportedPayload = json
                  }
                }
              },
              enabled = passphrase.trim().length >= 6,
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("migration_export_btn"),
            ) {
              Icon(Icons.Filled.Download, contentDescription = null)
              Spacer(Modifier.width(8.dp))
              Text(VuzStrings.t(language, "Tạo bản sao lưu ngay", "Export Backup Now"))
            }
            exportedPayload?.let { payload ->
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                  onClick = {
                    ClipboardSafetyHelper.copySensitive(context, "vztool_encrypted_backup", payload, clearAfterMs = 60_000L)
                    copiedDone = true
                  },
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                  Text(if (copiedDone) VuzStrings.t(language, "Đã sao chép ✓", "Copied ✓") else VuzStrings.t(language, "Sao chép", "Copy"))
                }
                OutlinedButton(
                  onClick = {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                      type = "text/plain"
                      putExtra(Intent.EXTRA_SUBJECT, "Vz Tool Encrypted Backup")
                      putExtra(Intent.EXTRA_TEXT, payload)
                    }
                    runCatching {
                      context.startActivity(Intent.createChooser(shareIntent, "Vz Tool Backup"))
                    }
                  },
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Lưu/Chia sẻ", "Save/Share"))
                }
              }
            }
          }
        }

        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = VuzStrings.t(language, "Bước 2: Gỡ phiên bản cũ khỏi máy", "Step 2: Uninstall Old Debug Build"),
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            OutlinedButton(
              onClick = {
                val uninstallIntent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${context.packageName}"))
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val settingsIntent = Intent(
                  Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                  Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(uninstallIntent) }
                  .onFailure { runCatching { context.startActivity(settingsIntent) } }
              },
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
              Icon(Icons.Filled.DeleteOutline, contentDescription = null)
              Spacer(Modifier.width(8.dp))
              Text(VuzStrings.t(language, "Mở gỡ cài đặt Vz Tool cũ", "Uninstall Old Vz Tool"))
            }
          }
        }

        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = VuzStrings.t(language, "Bước 3: Tải & cài bản Release chính thức", "Step 3: Install Official Release APK"),
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            OutlinedButton(
              onClick = {
                runCatching {
                  context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
              },
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
              Icon(Icons.Filled.OpenInBrowser, contentDescription = null)
              Spacer(Modifier.width(8.dp))
              Text(VuzStrings.t(language, "Mở trang tải GitHub Release", "Open GitHub Release"))
            }
          }
        }

        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text = VuzStrings.t(language, "Bước 4: Khôi phục dữ liệu", "Step 4: Restore Your Backup"),
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = VuzStrings.t(
                language,
                "Sau khi cài bản mới, vào Hồ sơ → Sao lưu & Khôi phục, dán tệp sao lưu và nhập mật khẩu Bước 1.",
                "After installing the release APK, open Profile → Backup & Restore, paste the backup and enter your Step 1 passphrase.",
              ),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        if (runningSignerSha.isNotBlank() && otaSignerSha.isNotBlank()) {
          Text(
            text = "Current: ${runningSignerSha.take(12)}… ≠ New: ${otaSignerSha.take(12)}…",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    },
    confirmButton = {
      Button(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(VuzStrings.t(language, "Đóng", "Close"))
      }
    },
  )
}
