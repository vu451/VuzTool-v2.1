package com.example.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.security.AccessKeyConfig
import com.example.core.security.AccessKeyStore
import com.example.core.security.AccessKeyTier
import com.example.data.model.AppLanguage
import com.example.tools.AccessKeyManager
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import kotlinx.coroutines.launch

/**
 * Replaces the old paid Pro screen with the Link4m 24-hour rotating Access Key flow:
 * - Standard Key (24h): unlocks app access
 * - Pro Key (24h): unlocks advanced tools
 * Zero hardcoded secrets or in-app ad SDKs.
 */
@Composable
fun AccessKeyGateScreen(
  language: AppLanguage,
  deviceId: String = "",
  isStartupGate: Boolean = false,
  onOpenSettings: (() -> Unit)? = null,
  onUnlocked: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val keyState by AccessKeyManager.state.collectAsStateWithLifecycle()
  val vuzColors = LocalVuzColors.current

  var stdKeyInput by rememberSaveable { mutableStateOf("") }
  var proKeyInput by rememberSaveable { mutableStateOf("") }
  var busyTier by remember { mutableStateOf<AccessKeyTier?>(null) }
  var feedbackMsg by remember { mutableStateOf<String?>(null) }
  var feedbackError by remember { mutableStateOf(false) }

  var showOwnerConfig by remember { mutableStateOf(!keyState.config.isServerConfigured) }
  var srvUrlInput by remember(keyState.config.verifyServerUrl) { mutableStateOf(keyState.config.verifyServerUrl) }
  var stdLinkInput by remember(keyState.config.standardLink4mUrl) { mutableStateOf(keyState.config.standardLink4mUrl) }
  var proLinkInput by remember(keyState.config.proLink4mUrl) { mutableStateOf(keyState.config.proLink4mUrl) }
  var gateToggle by remember(keyState.config.gateEnabled) { mutableStateOf(keyState.config.gateEnabled) }

  LaunchedEffect(Unit) {
    AccessKeyManager.refresh(context)
  }

  fun pasteFromClipboard(onValue: (String) -> Unit) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val text = cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
    if (text.isNotEmpty()) {
      onValue(text)
    } else {
      Toast.makeText(
        context,
        VuzStrings.t(language, "Clipboard đang trống", "Clipboard is empty"),
        Toast.LENGTH_SHORT,
      ).show()
    }
  }

  fun openSafeLink(url: String, label: String) {
    if (!AccessKeyStore.isSafeHttpsUrl(url)) {
      feedbackError = true
      feedbackMsg = VuzStrings.t(
        language,
        "Chưa cấu hình $label hợp lệ (phải dùng https://).",
        "$label is not configured with a valid https:// URL.",
      )
      return
    }
    runCatching {
      val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url.trim()))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      context.startActivity(intent)
    }.onFailure {
      feedbackError = true
      feedbackMsg = VuzStrings.t(
        language,
        "Không mở được trình duyệt để vượt link.",
        "Could not open browser for shortlink.",
      )
    }
  }

  fun submitKey(tier: AccessKeyTier, rawKey: String) {
    val clean = rawKey.trim()
    if (clean.isEmpty()) {
      feedbackError = true
      feedbackMsg = VuzStrings.t(language, "Vui lòng nhập key.", "Please enter a key.")
      return
    }
    scope.launch {
      busyTier = tier
      feedbackMsg = null
      val res = AccessKeyManager.activateKey(
        context = context,
        rawKey = clean,
        tier = tier,
        deviceId = deviceId,
      )
      busyTier = null
      if (res.ok) {
        feedbackError = false
        feedbackMsg = if (tier == AccessKeyTier.PRO) {
          VuzStrings.t(language, "Đã mở khóa Key Pro 24 giờ!", "Pro 24h key activated!")
        } else {
          VuzStrings.t(language, "Đã mở khóa Key Thường 24 giờ!", "Standard 24h key activated!")
        }
        if (tier == AccessKeyTier.STANDARD) stdKeyInput = "" else proKeyInput = ""
        if (isStartupGate && tier == AccessKeyTier.STANDARD) onUnlocked()
      } else {
        feedbackError = true
        feedbackMsg = res.errorMessage
      }
    }
  }

  LazyColumn(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .padding(horizontal = 16.dp)
      .testTag("access_key_gate_screen"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(vertical = 16.dp),
  ) {
    item {
      CyberCard(accentColor = MaterialTheme.colorScheme.primary) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.VpnKey,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp),
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = if (isStartupGate) {
                VuzStrings.t(language, "Xác thực Key 24h (Link4m)", "24h Access Key (Link4m)")
              } else {
                VuzStrings.t(language, "Key Mở Khóa 24 Giờ (Link4m)", "24h Unlock Keys (Link4m)")
              },
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = VuzStrings.t(
                language,
                "Đã bỏ gói Pro trả phí. Chỉ nhập 1 lần, key tự đổi sau mỗi 24 giờ.",
                "Paid Pro removed. Enter once per 24h rotating cycle.",
              ),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          // Circular 24h countdown ring
          val activeMs = maxOf(keyState.proRemainingMs, keyState.standardRemainingMs)
          val progress = (activeMs.toFloat() / (24f * 3600_000f)).coerceIn(0f, 1f)
          val ringColor = if (activeMs > 0L) vuzColors.success else MaterialTheme.colorScheme.outline
          Box(
            modifier = Modifier.size(56.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(
              progress = { if (activeMs > 0L) progress else 0.08f },
              modifier = Modifier.fillMaxSize(),
              color = ringColor,
              trackColor = MaterialTheme.colorScheme.surfaceVariant,
              strokeWidth = 4.dp,
            )
            Text(
              text = if (activeMs > 0L) AccessKeyManager.formatRemaining(activeMs) else "24h",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              color = if (activeMs > 0L) vuzColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        if (keyState.config.isServerConfigured) {
          Spacer(Modifier.height(8.dp))
          TextButton(
            onClick = { openSafeLink("${keyState.config.verifyServerUrl.trimEnd('/')}/getkey", "Trang web Get Key") },
            modifier = Modifier.heightIn(min = 48.dp).testTag("open_web_getkey_portal_button"),
          ) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Mở trang web Get Key (/getkey)", "Open Web Get Key (/getkey)"))
          }
        }
        if (keyState.clockTampered) {
          Spacer(Modifier.height(8.dp))
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = vuzColors.danger.copy(alpha = 0.14f),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = VuzStrings.t(
                language,
                "Phát hiện đồng hồ thiết bị bị chỉnh lùi. Vui lòng đồng bộ giờ tự động và nhập lại key.",
                "Device clock rollback detected. Sync automatic time and re-enter your key.",
              ),
              style = MaterialTheme.typography.labelSmall,
              color = vuzColors.danger,
              modifier = Modifier.padding(10.dp),
            )
          }
        }
      }
    }

    // Feedback Banner
    if (!feedbackMsg.isNullOrBlank()) {
      item {
        val tone = if (feedbackError) vuzColors.danger else vuzColors.success
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = tone.copy(alpha = 0.12f),
          modifier = Modifier.fillMaxWidth().testTag("access_key_feedback_banner"),
        ) {
          Text(
            text = feedbackMsg.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = tone,
            modifier = Modifier.padding(12.dp),
          )
        }
      }
    }

    // Card 1: Standard 24h Key (Open App)
    item {
      CyberCard(accentColor = if (keyState.standardActive) vuzColors.success else MaterialTheme.colorScheme.secondary) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = VuzStrings.t(language, "1. Key Thường (Mở ứng dụng)", "1. Standard Key (App Access)"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
          )
          NeonBadge(
            text = if (keyState.standardActive) {
              "ON · ${AccessKeyManager.formatRemaining(keyState.standardRemainingMs)}"
            } else {
              VuzStrings.t(language, "Chưa kích hoạt", "Locked")
            },
            color = if (keyState.standardActive) vuzColors.success else vuzColors.warning,
          )
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = if (keyState.standardActive) {
            VuzStrings.t(
              language,
              "Đang hoạt động (${keyState.standardHint}) • Tự đổi sau 24h.",
              "Active (${keyState.standardHint}) • Rotates after 24h.",
            )
          } else {
            VuzStrings.t(
              language,
              "Vượt link thường Link4m để lấy key mở ứng dụng trong 24 giờ.",
              "Complete the standard Link4m shortlink to get your 24h app key.",
            )
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
          onClick = { openSafeLink(keyState.config.standardLink4mUrl, "Link4m thường") },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("link4m_standard_button"),
        ) {
          Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text(VuzStrings.t(language, "Vượt Link4m lấy Key Thường", "Get Standard Key (Link4m)"))
        }
        Spacer(Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedTextField(
            value = stdKeyInput,
            onValueChange = { stdKeyInput = it },
            label = { Text(VuzStrings.t(language, "Nhập Key Thường (VZ-...)", "Enter Standard Key (VZ-...)")) },
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
            trailingIcon = {
              IconButton(onClick = { pasteFromClipboard { stdKeyInput = it } }) {
                Icon(Icons.Filled.ContentPaste, contentDescription = VuzStrings.t(language, "Dán", "Paste"))
              }
            },
            modifier = Modifier.weight(1f).testTag("standard_key_input"),
          )
          Button(
            onClick = { submitKey(AccessKeyTier.STANDARD, stdKeyInput) },
            enabled = busyTier == null,
            modifier = Modifier.heightIn(min = 52.dp).testTag("activate_standard_key_button"),
          ) {
            if (busyTier == AccessKeyTier.STANDARD) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
              Text(VuzStrings.t(language, "Mở", "Unlock"))
            }
          }
        }
      }
    }

    // Card 2: Pro 24h Key (Advanced Features)
    item {
      CyberCard(accentColor = if (keyState.proActive) vuzColors.success else vuzColors.warning) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = VuzStrings.t(language, "2. Key Pro (Tính năng nâng cao)", "2. Pro Key (Advanced Tools)"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
          )
          NeonBadge(
            text = if (keyState.proActive) {
              "PRO · ${AccessKeyManager.formatRemaining(keyState.proRemainingMs)}"
            } else {
              VuzStrings.t(language, "Tùy chọn", "Optional")
            },
            color = if (keyState.proActive) vuzColors.success else vuzColors.warning,
          )
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = if (keyState.proActive) {
            VuzStrings.t(
              language,
              "Đang mở toàn bộ tính năng nâng cao (${keyState.proHint}).",
              "All advanced tools unlocked (${keyState.proHint}).",
            )
          } else {
            VuzStrings.t(
              language,
              "Muốn dùng thêm công cụ nâng cao (DNS VPN, HUD, Vault không giới hạn, Termux Bridge), hãy vượt thêm link Pro Link4m.",
              "To unlock advanced tools (DNS VPN, HUD, unlimited Vault, Termux Bridge), complete the Pro Link4m link.",
            )
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
          onClick = { openSafeLink(keyState.config.proLink4mUrl, "Link4m Pro") },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("link4m_pro_button"),
        ) {
          Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text(VuzStrings.t(language, "Vượt Link4m lấy Key Pro", "Get Pro Key (Link4m)"))
        }
        Spacer(Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedTextField(
            value = proKeyInput,
            onValueChange = { proKeyInput = it },
            label = { Text(VuzStrings.t(language, "Nhập Key Pro (VZP-...)", "Enter Pro Key (VZP-...)")) },
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
            trailingIcon = {
              IconButton(onClick = { pasteFromClipboard { proKeyInput = it } }) {
                Icon(Icons.Filled.ContentPaste, contentDescription = VuzStrings.t(language, "Dán", "Paste"))
              }
            },
            modifier = Modifier.weight(1f).testTag("pro_key_input"),
          )
          Button(
            onClick = { submitKey(AccessKeyTier.PRO, proKeyInput) },
            enabled = busyTier == null,
            modifier = Modifier.heightIn(min = 52.dp).testTag("activate_pro_key_button"),
          ) {
            if (busyTier == AccessKeyTier.PRO) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
              Text(VuzStrings.t(language, "Mở Pro", "Unlock"))
            }
          }
        }
      }
    }

    // Owner Configuration Card (no hardcoded secrets in APK)
    item {
      CyberCard(accentColor = MaterialTheme.colorScheme.outline) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = VuzStrings.t(language, "Cấu hình Link4m & Server xác minh", "Link4m & Verify Server Setup"),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          TextButton(
            onClick = { showOwnerConfig = !showOwnerConfig },
            modifier = Modifier.heightIn(min = 48.dp).testTag("toggle_owner_key_config"),
          ) {
            Text(if (showOwnerConfig) VuzStrings.t(language, "Ẩn", "Hide") else VuzStrings.t(language, "Cài đặt", "Edit"))
          }
        }
        AnimatedVisibility(visible = showOwnerConfig) {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = srvUrlInput,
              onValueChange = { srvUrlInput = it },
              label = { Text("Worker / Server URL (https://...)") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("owner_verify_server_input"),
            )
            OutlinedTextField(
              value = stdLinkInput,
              onValueChange = { stdLinkInput = it },
              label = { Text(VuzStrings.t(language, "Link4m Key Thường (https://...)", "Standard Link4m URL (https://...)")) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("owner_std_link4m_input"),
            )
            OutlinedTextField(
              value = proLinkInput,
              onValueChange = { proLinkInput = it },
              label = { Text(VuzStrings.t(language, "Link4m Key Pro (https://...)", "Pro Link4m URL (https://...)")) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("owner_pro_link4m_input"),
            )
            Row(
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                VuzStrings.t(language, "Bắt buộc nhập Key Thường khi mở app", "Require Standard Key on launch"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
              )
              Switch(
                checked = gateToggle,
                onCheckedChange = { gateToggle = it },
                modifier = Modifier.testTag("owner_gate_enabled_switch"),
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              FilledTonalButton(
                onClick = {
                  scope.launch {
                    val saved = AccessKeyManager.saveConfig(
                      context,
                      AccessKeyConfig(
                        verifyServerUrl = srvUrlInput,
                        standardLink4mUrl = stdLinkInput,
                        proLink4mUrl = proLinkInput,
                        gateEnabled = gateToggle,
                      ),
                    )
                    saved.onSuccess {
                      feedbackError = false
                      feedbackMsg = VuzStrings.t(language, "Đã lưu cấu hình Link4m 24h.", "Saved Link4m 24h config.")
                    }.onFailure { err ->
                      feedbackError = true
                      feedbackMsg = err.message ?: "URL không hợp lệ"
                    }
                  }
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("owner_save_key_config_button"),
              ) {
                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(VuzStrings.t(language, "Lưu cấu hình", "Save Config"))
              }
              if (onOpenSettings != null) {
                OutlinedButton(
                  onClick = onOpenSettings,
                  modifier = Modifier.heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Cài đặt", "Settings"))
                }
              }
            }
          }
        }
      }
    }
  }
}
