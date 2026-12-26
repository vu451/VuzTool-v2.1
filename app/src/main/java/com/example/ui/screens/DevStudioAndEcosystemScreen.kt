package com.example.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.security.SecureByokStore
import com.example.data.model.AppLanguage
import com.example.data.model.RiskLevel
import com.example.data.remote.HostMetricsSnapshot
import com.example.data.remote.UltraEcosystemClient
import com.example.data.remote.VuzServerClient
import com.example.security.CryptoVault
import com.example.security.DistributionPolicy
import com.example.tools.*
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.components.TerminalOutputBox
import com.example.ui.components.VuzCliDiagnosticBanner
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class StudioTab(val labelVi: String, val labelEn: String) {
  ECOSYSTEM("Hệ sinh thái", "Ecosystem"),
  VUZ_KIT("Vuz Kit", "Vuz Kit"),
  TERMUX_DOCTOR("Termux", "Termux"),
  DESKTOP_X11("Desktop (X11)", "Desktop (X11)"),
  EDITOR("Code", "Code"),
  LOGCAT_API("Log/API", "Log/API"),
  APK_PRIVACY("APK/EXIF", "APK/EXIF"),
  HARDWARE("Phần cứng", "Hardware"),
}

@Composable
fun DevStudioAndEcosystemScreen(
  language: AppLanguage,
  onShowBanner: (String) -> Unit,
  isProUser: Boolean = false,
  localServerUrl: String = PrivilegeAndTermuxBridge.DEFAULT_LOCAL_SERVER_URL,
  localSessionToken: String = "",
  onNavigateLicenses: () -> Unit = {},
  initialTab: StudioTab? = null,
  prefillCode: String? = null,
  prefillCodeLang: String? = null,
  prefillFileName: String? = null,
  onConsumeStudioPrefill: () -> Unit = {},
  onAskAiWithContext: (prompt: String) -> Unit = {},
  onAuditBridgeCommand: (target: String, details: String, severity: String) -> Unit = { _, _, _ -> },
  onOpenSetupCenter: () -> Unit = {},
  onSaveLocalServerToken: (String) -> Unit = {},
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var activeTab by rememberSaveable { mutableStateOf(initialTab ?: StudioTab.ECOSYSTEM) }

  LaunchedEffect(initialTab, prefillCode) {
    if (initialTab != null) {
      activeTab = initialTab
    } else if (!prefillCode.isNullOrBlank()) {
      activeTab = StudioTab.EDITOR
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
  ) {
    Spacer(Modifier.height(8.dp))
    LazyRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      items(StudioTab.entries, key = { it.name }) { tab ->
        FilterChip(
          selected = activeTab == tab,
          onClick = { activeTab = tab },
          label = {
            Text(
              text = if (language == AppLanguage.VI) tab.labelVi else tab.labelEn,
              style = MaterialTheme.typography.labelMedium,
              maxLines = 1,
            )
          },
          modifier = Modifier.testTag("studio_tab_${tab.name.lowercase()}"),
        )
      }
      item {
        AssistChip(
          onClick = onOpenSetupCenter,
          leadingIcon = { Icon(Icons.Filled.Checklist, contentDescription = null, modifier = Modifier.size(16.dp), tint = NeonCyan) },
          label = { Text(VuzStrings.t(language, "Thiết lập", "Setup"), maxLines = 1) },
          modifier = Modifier.testTag("dev_setup_center_button"),
        )
      }
    }
    Spacer(Modifier.height(10.dp))

    when (activeTab) {
      StudioTab.ECOSYSTEM -> EcosystemPowerPanel(
        language = language,
        context = context,
        isProUser = isProUser,
        localServerUrl = localServerUrl,
        localSessionToken = localSessionToken,
        onNavigateLicenses = onNavigateLicenses,
        onShowBanner = onShowBanner,
        onAuditBridgeCommand = onAuditBridgeCommand,
        onSaveLocalServerToken = onSaveLocalServerToken,
      )
      StudioTab.VUZ_KIT -> VuzAiKitProPanel(
        language = language,
        context = context,
        isProUser = isProUser,
        localServerUrl = localServerUrl,
        localSessionToken = localSessionToken,
        onNavigateLicenses = onNavigateLicenses,
        onShowBanner = onShowBanner,
        onAuditBridgeCommand = onAuditBridgeCommand,
      )
      StudioTab.TERMUX_DOCTOR -> TermuxDoctorPanel(
        language = language,
        context = context,
        localServerUrl = localServerUrl,
        localSessionToken = localSessionToken,
        onShowBanner = onShowBanner,
        onAuditBridgeCommand = onAuditBridgeCommand,
      )
      StudioTab.DESKTOP_X11 -> TermuxX11DesktopPanel(
        language = language,
        context = context,
        localServerUrl = localServerUrl,
        localSessionToken = localSessionToken,
        onShowBanner = onShowBanner,
        onAuditBridgeCommand = onAuditBridgeCommand,
        isProUser = isProUser,
      )
      StudioTab.EDITOR -> MiniCodeEditorPanel(
        language = language,
        context = context,
        isProUser = isProUser,
        onNavigateLicenses = onNavigateLicenses,
        onShowBanner = onShowBanner,
        prefillCode = prefillCode,
        prefillCodeLang = prefillCodeLang,
        prefillFileName = prefillFileName,
        onConsumePrefill = onConsumeStudioPrefill,
        onAskAiWithContext = onAskAiWithContext,
        onAuditBridgeCommand = onAuditBridgeCommand,
      )
      StudioTab.LOGCAT_API -> LogcatAndApiTesterPanel(
        language = language,
        context = context,
        onShowBanner = onShowBanner,
        onAskAiWithContext = onAskAiWithContext,
      )
      StudioTab.APK_PRIVACY -> ApkAndExifPrivacyPanel(
        language = language,
        context = context,
        scope = scope,
        isProUser = isProUser,
        onNavigateLicenses = onNavigateLicenses,
        onShowBanner = onShowBanner,
      )
      StudioTab.HARDWARE -> HardwareDiagnosticsPanel(language = language, onShowBanner = onShowBanner)
    }
  }
}

@Composable
private fun EcosystemPowerPanel(
  language: AppLanguage,
  context: Context,
  isProUser: Boolean,
  localServerUrl: String,
  localSessionToken: String,
  onNavigateLicenses: () -> Unit,
  onShowBanner: (String) -> Unit,
  onAuditBridgeCommand: (String, String, String) -> Unit,
  onSaveLocalServerToken: (String) -> Unit = {},
) {
  var privSnap by remember { mutableStateOf(PrivilegeAndTermuxBridge.inspectPrivileges(context)) }
  val vpnState by VuzDnsVpnService.state.collectAsStateWithLifecycle()
  val hudState by FloatingHudService.state.collectAsStateWithLifecycle()
  var selectedDns by remember { mutableStateOf("1.1.1.1") }
  var customDns by remember { mutableStateOf("") }
  var hudOpacity by remember { mutableStateOf(hudState.opacity) }
  var termuxCmd by remember { mutableStateOf("vuz doctor --json") }
  var dispatchMode by remember { mutableStateOf(TermuxBridgeDispatchMode.AUTO) }
  var showTokenEditor by remember { mutableStateOf(false) }
  var tokenDraft by remember(localSessionToken) { mutableStateOf(localSessionToken) }
  var pendingVpnConsentIntent by remember { mutableStateOf<android.content.Intent?>(null) }
  var showOverlayRationale by remember { mutableStateOf(false) }
  var pendingTermuxConfirm by remember { mutableStateOf<Pair<String, AiRiskAssessment>?>(null) }
  val ecoScope = rememberCoroutineScope()
  val ecoClient = remember { UltraEcosystemClient() }
  val serverClient = remember { VuzServerClient() }
  val byokStore = remember(context) { SecureByokStore(context.applicationContext) }
  var hostSnapshot by remember { mutableStateOf<HostMetricsSnapshot?>(null) }
  var hostStatusMsg by remember { mutableStateOf<String?>(null) }
  var hostBusy by remember { mutableStateOf(false) }

  val vpnDeniedMsg = stringResource(R.string.perm_vpn_denied)
  val overlayDeniedMsg = stringResource(R.string.perm_overlay_denied)
  val storeRestrictedMsg = stringResource(R.string.channel_store_restricted)

  val vpnConsentLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.StartActivityForResult()
  ) { res ->
    if (res.resultCode == Activity.RESULT_OK) {
      val upstream = if (selectedDns == "custom") customDns.trim().ifBlank { "1.1.1.1" } else selectedDns
      val intent = android.content.Intent(context, VuzDnsVpnService::class.java).apply {
        action = VuzDnsVpnService.ACTION_START
        putExtra(VuzDnsVpnService.EXTRA_UPSTREAM_DNS, upstream)
      }
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
      onAuditBridgeCommand("dns_vpn", "VPN consent GRANTED, started upstream=$upstream", "INFO")
      onShowBanner("Local DNS VPN -> $upstream")
    } else {
      onAuditBridgeCommand("dns_vpn", "VPN consent DENIED by user", "WARN")
      onShowBanner(vpnDeniedMsg)
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(bottom = 16.dp),
  ) {
    // 1. 3-Tier Privilege Detection
    item {
      CyberCard(accentColor = NeonCyan) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(VuzStrings.t(language, "Tầng Quyền Vận Hành (3-Tier)", "3-Tier Privilege Matrix"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text(
              text = if (language == AppLanguage.VI) privSnap.activeTier.labelVi else privSnap.activeTier.labelEn,
              style = MaterialTheme.typography.labelMedium,
              color = NeonCyan,
            )
          }
          IconButton(onClick = { privSnap = PrivilegeAndTermuxBridge.inspectPrivileges(context) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.Refresh, contentDescription = "Refresh privileges", tint = NeonCyan)
          }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
          NeonBadge("Non-Root OK", EmeraldSuccess)
          NeonBadge(
            text = if (privSnap.shizukuPermissionGranted) "Shizuku: GRANTED" else if (privSnap.shizukuBinderAlive) "Shizuku: ALIVE" else "Shizuku: OFF",
            color = if (privSnap.shizukuPermissionGranted) EmeraldSuccess else AmberWarning,
          )
          NeonBadge("Root: ${if (privSnap.rootAvailable) "YES" else "NO"}", if (privSnap.rootAvailable) ElectricPurple else TextMuted)
          NeonBadge("Termux: ${if (privSnap.termuxInstalled) "OK" else "NO"}", if (privSnap.termuxInstalled) NeonCyan else TextMuted)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = {
              val ok = PrivilegeAndTermuxBridge.requestShizukuPermission()
              if (!ok) {
                onShowBanner(VuzStrings.t(language, "Hãy mở ứng dụng Shizuku và khởi chạy dịch vụ trước.", "Start the Shizuku service app first."))
              }
              privSnap = PrivilegeAndTermuxBridge.inspectPrivileges(context)
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("request_shizuku_button"),
          ) {
            Text("Shizuku", maxLines = 1)
          }
          OutlinedButton(
            onClick = {
              val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
              val cmds = PrivilegeAndTermuxBridge.adbGrantCommands(context.packageName).joinToString("\n")
              cm.setPrimaryClip(ClipData.newPlainText("vuz_adb_cmds", cmds))
              onShowBanner(VuzStrings.t(language, "Đã sao chép lệnh ADB grant.", "Copied ADB grant commands."))
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Chép lệnh ADB", "Copy ADB"), maxLines = 1)
          }
        }
      }
    }

    // 2. Non-Root Local DNS VPN Changer
    item {
      CyberCard(accentColor = ElectricPurple) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(VuzStrings.t(language, "Đổi DNS Cục Bộ (Local VpnService)", "Local DNS Changer (Non-Root VPN)"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          NeonBadge(
            text = if (vpnState.running) "ON • ${vpnState.queriesForwarded} req" else "OFF",
            color = if (vpnState.running) EmeraldSuccess else TextMuted,
          )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
          listOf("1.1.1.1" to "Cloudflare", "94.140.14.14" to "AdGuard", "8.8.8.8" to "Google", "9.9.9.9" to "Quad9", "custom" to "Custom").forEach { (ip, label) ->
            FilterChip(
              selected = selectedDns == ip,
              onClick = { selectedDns = ip },
              label = { Text("$label ($ip)", style = MaterialTheme.typography.labelSmall) },
            )
          }
        }
        if (selectedDns == "custom") {
          Spacer(Modifier.height(6.dp))
          OutlinedTextField(
            value = customDns,
            onValueChange = { customDns = it },
            label = { Text("Custom DNS IPv4") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = {
              if (!isProUser) {
                onShowBanner(VuzStrings.t(language, "Local DNS VPN yêu cầu Vz Tool Pro.", "Local DNS VPN requires Vz Tool Pro."))
                onNavigateLicenses()
                return@Button
              }
              val prep = VpnService.prepare(context)
              val upstream = if (selectedDns == "custom") customDns.trim().ifBlank { "1.1.1.1" } else selectedDns
              if (prep != null) {
                pendingVpnConsentIntent = prep
              } else {
                val intent = android.content.Intent(context, VuzDnsVpnService::class.java).apply {
                  action = VuzDnsVpnService.ACTION_START
                  putExtra(VuzDnsVpnService.EXTRA_UPSTREAM_DNS, upstream)
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                  context.startForegroundService(intent)
                } else {
                  context.startService(intent)
                }
                onShowBanner("Local DNS VPN -> $upstream")
              }
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dns_vpn_start_button"),
          ) {
            Text(
              if (isProUser) VuzStrings.t(language, "Bật DNS VPN", "Start DNS")
              else VuzStrings.t(language, "Mở khóa Pro (DNS VPN)", "Unlock Pro (DNS VPN)")
            )
          }
          OutlinedButton(
            onClick = { VuzDnsVpnService.stop(context) },
            enabled = vpnState.running,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Tắt VPN", "Stop"))
          }
        }
      }
    }

    // 3. Floating Telemetry HUD
    item {
      CyberCard(accentColor = SurfaceBorder) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(VuzStrings.t(language, "Cửa sổ nổi Telemetry HUD", "Floating Performance HUD"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          if (DistributionPolicy.allowOverlayHud) {
            NeonBadge(if (hudState.running) "ACTIVE" else "OFF", if (hudState.running) EmeraldSuccess else TextMuted)
          } else {
            NeonBadge("DIRECT ONLY", TextMuted)
          }
        }
        Spacer(Modifier.height(6.dp))
        if (!DistributionPolicy.allowOverlayHud) {
          Text(storeRestrictedMsg, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        } else {
          Text("Opacity: ${(hudOpacity * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          Slider(
            value = hudOpacity,
            onValueChange = {
              hudOpacity = it
              if (hudState.running) FloatingHudService.startOrUpdate(context, it)
            },
            valueRange = 0.25f..1.0f,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = {
                if (!isProUser) {
                  onShowBanner(VuzStrings.t(language, "Floating Telemetry HUD yêu cầu Vz Tool Pro.", "Floating HUD requires Vz Tool Pro."))
                  onNavigateLicenses()
                  return@Button
                }
                val hasOverlay = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                  android.provider.Settings.canDrawOverlays(context)
                } else true
                if (!hasOverlay) {
                  showOverlayRationale = true
                } else {
                  FloatingHudService.startOrUpdate(context, hudOpacity)
                  onAuditBridgeCommand("hud_overlay", "Floating Telemetry HUD started", "INFO")
                }
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("hud_start_button"),
            ) {
              Text(
                if (isProUser) VuzStrings.t(language, "Bật HUD", "Show HUD")
                else VuzStrings.t(language, "Mở khóa Pro (HUD)", "Unlock Pro (HUD)")
              )
            }
            OutlinedButton(
              onClick = {
                FloatingHudService.stop(context)
                onAuditBridgeCommand("hud_overlay", "Floating Telemetry HUD stopped", "INFO")
              },
              enabled = hudState.running,
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Tắt HUD", "Hide"))
            }
          }
        }
      }
    }

    // 4. Termux 2-Way Bridge
    item {
      val bridgeState by PrivilegeAndTermuxBridge.execState.collectAsStateWithLifecycle()
      CyberCard(accentColor = SurfaceBorder) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text("Termux Bridge (SSE / RUN_COMMAND)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          if (!DistributionPolicy.allowTermuxBridge) {
            NeonBadge("DIRECT ONLY", TextMuted)
          } else if (!isProUser) {
            NeonBadge("PRO", AmberWarning)
          } else {
            NeonBadge(
              if (localSessionToken.isBlank()) "RUN_CMD" else "SSE+CMD",
              if (localSessionToken.isBlank()) AmberWarning else EmeraldSuccess,
            )
          }
        }
        Spacer(Modifier.height(6.dp))
        if (!DistributionPolicy.allowTermuxBridge) {
          Text(storeRestrictedMsg, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        } else {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            TermuxBridgeDispatchMode.entries.forEach { mode ->
              FilterChip(
                selected = dispatchMode == mode,
                onClick = { dispatchMode = mode },
                label = {
                  Text(
                    when (mode) {
                      TermuxBridgeDispatchMode.AUTO -> "AUTO"
                      TermuxBridgeDispatchMode.RUN_COMMAND_ONLY -> "RUN_COMMAND"
                      TermuxBridgeDispatchMode.LOCAL_SSE_ONLY -> "LOCAL SSE"
                    },
                    style = MaterialTheme.typography.labelSmall,
                  )
                },
              )
            }
            AssistChip(
              onClick = { showTokenEditor = !showTokenEditor },
              label = {
                Text(
                  if (localSessionToken.isBlank()) VuzStrings.t(language, "Nhập Token 127.0.0.1", "Set Local Token")
                  else VuzStrings.t(language, "Token OK", "Token OK"),
                  style = MaterialTheme.typography.labelSmall,
                )
              },
            )
          }
          if (showTokenEditor) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              OutlinedTextField(
                value = tokenDraft,
                onValueChange = { tokenDraft = it },
                label = { Text("X-Vuz-Session-Token") },
                singleLine = true,
                modifier = Modifier.weight(1f),
              )
              FilledTonalButton(
                onClick = {
                  onSaveLocalServerToken(tokenDraft.trim())
                  showTokenEditor = false
                  onShowBanner(VuzStrings.t(language, "Đã lưu Local Session Token.", "Saved Local Session Token."))
                },
                modifier = Modifier.heightIn(min = 48.dp),
              ) {
                Text(VuzStrings.t(language, "Lưu", "Save"))
              }
            }
          }
          Spacer(Modifier.height(6.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            listOf("vuz doctor --json", "vuz --diag", "vuz --kit-status", "vuz --x11-status").forEach { preset ->
              AssistChip(
                onClick = { termuxCmd = preset },
                label = { Text(preset, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
              )
            }
          }
          Spacer(Modifier.height(6.dp))
          OutlinedTextField(
            value = termuxCmd,
            onValueChange = { termuxCmd = it },
            label = { Text(VuzStrings.t(language, "Lệnh Termux / Python CLI", "Termux / Python Command")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = {
                if (!isProUser) {
                  onShowBanner(VuzStrings.t(language, "Termux Bridge yêu cầu Vz Tool Pro.", "Termux Bridge requires Vz Tool Pro."))
                  onNavigateLicenses()
                  return@Button
                }
                val cleanCmd = termuxCmd.trim()
                if (cleanCmd.isNotEmpty()) {
                  val assessment = AiRiskGuard.assess(cleanCmd)
                  if (assessment.blocked) {
                    onAuditBridgeCommand("termux", "BLOCKED: ${cleanCmd.take(160)}", "ALERT")
                  }
                  pendingTermuxConfirm = cleanCmd to assessment
                }
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("termux_bridge_run_button"),
            ) {
              Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(
                if (isProUser) VuzStrings.t(language, "Chạy qua Termux Bridge", "Execute in Termux")
                else VuzStrings.t(language, "Nâng cấp Pro để chạy Termux Bridge", "Upgrade Pro for Termux Bridge"),
                maxLines = 1,
              )
            }
            if (bridgeState.running) {
              OutlinedButton(
                onClick = {
                  ecoScope.launch(Dispatchers.IO) {
                    PrivilegeAndTermuxBridge.stopActiveExecution(
                      localServerUrl = localServerUrl,
                      localSessionToken = localSessionToken,
                      deviceId = CryptoVault.computeDeviceId(context),
                    )
                  }
                },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseDanger),
                modifier = Modifier.heightIn(min = 48.dp),
              ) {
                Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
              }
            }
          }
          if (bridgeState.command.isNotBlank() || bridgeState.stdout.isNotBlank() || bridgeState.stderr.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            val outRaw = buildString {
              if (bridgeState.stdout.isNotBlank()) appendLine(bridgeState.stdout)
              if (bridgeState.stderr.isNotBlank()) {
                appendLine("--- stderr ---")
                appendLine(bridgeState.stderr)
              }
            }.trim()
            TerminalOutputBox(
              title = bridgeState.command.ifBlank { "Termux Bridge" },
              lines = listOfNotNull(
                bridgeState.channel?.let { "Channel" to if (language == AppLanguage.VI) it.labelVi else it.labelEn },
                "Status" to bridgeState.statusMessage,
                bridgeState.exitCode?.let { "Exit" to "$it" },
              ),
              rawOutput = outRaw.ifBlank { bridgeState.statusMessage },
            )
            Spacer(Modifier.height(8.dp))
            VuzCliDiagnosticBanner(
              language = language,
              context = context,
              execState = bridgeState,
              onShowBanner = onShowBanner,
              onAuditAction = onAuditBridgeCommand,
            )
          }
        }
      }
    }

    // 5. Companion Host OS Metrics & Auth 401 Probe
    item {
      CyberCard(accentColor = NeonCyan) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(
            VuzStrings.t(language, "Máy chủ Companion & Chẩn đoán 401", "Companion Host Telemetry & Auth Check"),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            modifier = Modifier.weight(1f),
          )
          NeonBadge("HOST OS", NeonCyan)
        }
        Spacer(Modifier.height(4.dp))
        Text("Backend: $localServerUrl", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = {
              ecoScope.launch {
                hostBusy = true
                val tok = runCatching { byokStore.getBackendAccessToken() }.getOrDefault("")
                ecoClient.fetchHostMetrics(localServerUrl, tok.ifBlank { null }, localSessionToken.ifBlank { null })
                  .onSuccess { snap ->
                    hostSnapshot = snap
                    hostStatusMsg = "${snap.hostname} • ${snap.cpuCount} CPU • RAM ${snap.memUsedMb.toInt()}/${snap.memTotalMb.toInt()} MB"
                  }
                  .onFailure { hostStatusMsg = it.message }
                hostBusy = false
              }
            },
            enabled = !hostBusy,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("eco_host_metrics_btn"),
          ) {
            Text(VuzStrings.t(language, "Đọc Host Metrics", "Host Metrics"), maxLines = 1)
          }
          OutlinedButton(
            onClick = {
              ecoScope.launch {
                hostBusy = true
                val tok = runCatching { byokStore.getBackendAccessToken() }.getOrDefault("")
                val rep = serverClient.diagnoseAuth401(
                  baseUrl = localServerUrl,
                  accessToken = tok.ifBlank { null },
                  localSessionToken = localSessionToken.ifBlank { null },
                )
                hostStatusMsg = "${rep.diagnosisCode} (${rep.errorCode}): ${rep.hints.firstOrNull().orEmpty()}"
                hostBusy = false
              }
            },
            enabled = !hostBusy,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("eco_auth_401_btn"),
          ) {
            Text(VuzStrings.t(language, "Check 401", "Check 401"), maxLines = 1)
          }
        }
        hostSnapshot?.let { snap ->
          Spacer(Modifier.height(6.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            NeonBadge("${snap.cpuCount} Cores", NeonCyan)
            if (snap.memTotalMb > 0) NeonBadge("RAM ${snap.memUsedMb.toInt()}/${snap.memTotalMb.toInt()}MB", ElectricPurple)
            if (snap.diskTotalGb > 0) NeonBadge("Disk ${snap.diskFreeGb.toInt()}/${snap.diskTotalGb.toInt()}GB", EmeraldSuccess)
          }
        }
        hostStatusMsg?.let { msg ->
          Spacer(Modifier.height(6.dp))
          Text(msg, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
        }
      }
    }
    if (!isProUser) {
      item {
        OutlinedButton(
          onClick = onNavigateLicenses,
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pro_upgrade_cta"),
        ) {
          Icon(Icons.Filled.WorkspacePremium, contentDescription = null, tint = AmberWarning)
          Spacer(Modifier.width(8.dp))
          Text(VuzStrings.t(language, "Nâng cấp Vz Tool Pro để mở khóa DNS VPN, HUD & Bridge", "Upgrade to Vz Tool Pro for DNS VPN, HUD & Bridge"))
        }
      }
    }
  }

  pendingVpnConsentIntent?.let { prepIntent ->
    AlertDialog(
      onDismissRequest = {
        pendingVpnConsentIntent = null
        onAuditBridgeCommand("dns_vpn", "VPN rationale cancelled", "WARN")
        onShowBanner(vpnDeniedMsg)
      },
      containerColor = SurfaceDark,
      title = { Text(stringResource(R.string.perm_vpn_title), color = NeonCyan) },
      text = {
        Text(
          stringResource(R.string.perm_vpn_body, selectedDns),
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            pendingVpnConsentIntent = null
            vpnConsentLauncher.launch(prepIntent)
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.perm_continue))
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            pendingVpnConsentIntent = null
            onAuditBridgeCommand("dns_vpn", "VPN rationale cancelled", "WARN")
            onShowBanner(vpnDeniedMsg)
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.perm_cancel))
        }
      },
    )
  }

  if (showOverlayRationale) {
    AlertDialog(
      onDismissRequest = {
        showOverlayRationale = false
        onAuditBridgeCommand("hud_permission", "Overlay permission rationale dismissed", "WARN")
        onShowBanner(overlayDeniedMsg)
      },
      containerColor = SurfaceDark,
      title = { Text(stringResource(R.string.perm_overlay_title), color = NeonCyan) },
      text = {
        Text(
          stringResource(R.string.perm_overlay_body),
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showOverlayRationale = false
            onAuditBridgeCommand("hud_permission", "Opened SYSTEM_ALERT_WINDOW settings after rationale", "INFO")
            context.startActivity(PrivilegeAndTermuxBridge.openOverlaySettingsIntent(context))
            onShowBanner(VuzStrings.t(language, "Hãy cấp quyền hiển thị trên ứng dụng khác.", "Grant Draw Over Other Apps permission."))
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.perm_open_settings))
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            showOverlayRationale = false
            onAuditBridgeCommand("hud_permission", "Overlay permission rationale cancelled", "WARN")
            onShowBanner(overlayDeniedMsg)
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.perm_cancel))
        }
      },
    )
  }

  val bridgeScope = rememberCoroutineScope()
  val bridgeExecState by PrivilegeAndTermuxBridge.execState.collectAsStateWithLifecycle()

  pendingTermuxConfirm?.let { (cmd, assessment) ->
    TermuxRiskConfirmDialog(
      language = language,
      command = cmd,
      assessment = assessment,
      onDismiss = { pendingTermuxConfirm = null },
      onProceed = {
        pendingTermuxConfirm = null
        bridgeScope.launch {
          val res = PrivilegeAndTermuxBridge.executeTermuxCommand(
            context = context,
            command = cmd,
            localServerUrl = localServerUrl,
            localSessionToken = localSessionToken,
            preferredChannel = dispatchMode,
            onAudit = onAuditBridgeCommand,
          )
          onShowBanner(res.statusMessage.ifBlank { "Termux Bridge: exit ${res.exitCode}" })
        }
      },
    )
  }
}

@Composable
private fun MiniCodeEditorPanel(
  language: AppLanguage,
  context: Context,
  isProUser: Boolean = false,
  onNavigateLicenses: () -> Unit = {},
  onShowBanner: (String) -> Unit,
  prefillCode: String? = null,
  prefillCodeLang: String? = null,
  prefillFileName: String? = null,
  onConsumePrefill: () -> Unit = {},
  onAskAiWithContext: (String) -> Unit = {},
  onAuditBridgeCommand: (String, String, String) -> Unit = { _, _, _ -> },
) {
  var codeLang by remember { mutableStateOf("Python") }
  var fileName by remember { mutableStateOf("vuz_script.py") }
  var code by remember {
    mutableStateOf(
      "# Vuz Tool Dev Studio\nimport json, hashlib\n\ndef check(name: str) -> dict:\n    digest = hashlib.sha256(name.encode()).hexdigest()\n    return {\"tool\": name, \"sha256\": digest[:16]}\n\nprint(json.dumps(check(\"vuz\"), indent=2))"
    )
  }
  var showHighlightPreview by remember { mutableStateOf(false) }
  var evalOutput by remember { mutableStateOf<String?>(null) }
  var pendingTermuxConfirm by remember { mutableStateOf<Pair<String, AiRiskAssessment>?>(null) }

  LaunchedEffect(prefillCode, prefillCodeLang, prefillFileName) {
    if (!prefillCode.isNullOrBlank()) {
      code = prefillCode
      if (!prefillCodeLang.isNullOrBlank()) codeLang = prefillCodeLang
      if (!prefillFileName.isNullOrBlank()) fileName = prefillFileName
      evalOutput = null
      onConsumePrefill()
    }
  }

  val exportLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("text/plain")
  ) { uri ->
    if (uri != null) {
      runCatching {
        context.contentResolver.openOutputStream(uri)?.use { it.write(code.toByteArray()) }
        onShowBanner(VuzStrings.t(language, "Đã xuất tệp mã nguồn.", "Exported source file."))
      }
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
      listOf("Python" to "script.py", "Bash" to "task.sh", "JSON" to "config.json", "Kotlin" to "Tool.kt").forEach { (l, defaultName) ->
        FilterChip(
          selected = codeLang == l,
          onClick = {
            codeLang = l
            fileName = defaultName
          },
          label = { Text(l) },
        )
      }
    }

    OutlinedTextField(
      value = fileName,
      onValueChange = { fileName = it },
      label = { Text(VuzStrings.t(language, "Tên tệp", "Filename")) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth(),
    )

    // Quick Symbol Bar
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
      listOf("{", "}", "[", "]", "(", ")", "\"\"", "=", ":", "/", "_").forEach { sym ->
        OutlinedButton(
          onClick = { code += sym },
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
          modifier = Modifier.height(36.dp),
        ) {
          Text(sym, fontFamily = FontFamily.Monospace)
        }
      }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Text("${code.lines().size} lines • ${code.length} chars", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      TextButton(onClick = { showHighlightPreview = !showHighlightPreview }) {
        Text(if (showHighlightPreview) "Edit Raw" else "Syntax Preview", color = NeonCyan)
      }
    }

    if (showHighlightPreview) {
      Surface(
        color = SurfaceDark,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, SurfaceBorder),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(10.dp)) {
          code.lines().forEachIndexed { idx, line ->
            Row {
              Text(
                text = "${idx + 1}".padStart(3, ' ') + " │ ",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = TextMuted,
              )
              Text(
                text = highlightSyntax(line),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
              )
            }
          }
        }
      }
    } else {
      OutlinedTextField(
        value = code,
        onValueChange = { code = it },
        minLines = 10,
        maxLines = 18,
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth().testTag("dev_studio_code_input"),
      )
    }

    // AI Code Assistant Connection Row
    Surface(
      color = SurfaceElevated,
      shape = RoundedCornerShape(14.dp),
      border = BorderStroke(1.dp, ElectricPurple.copy(alpha = 0.45f)),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ElectricPurple, modifier = Modifier.size(16.dp))
          Text(
            VuzStrings.t(language, "Kết nối Trợ lý AI cho đoạn code này", "AI Code Copilot"),
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          FilledTonalButton(
            onClick = {
              onAskAiWithContext(
                "Hãy tìm lỗi, tối ưu và trả về code $codeLang hoàn chỉnh trong ```${codeLang.lowercase()} ``` cho tệp $fileName:\n```${codeLang.lowercase()}\n$code\n```"
              )
            },
            modifier = Modifier.weight(1f).heightIn(min = 42.dp).testTag("studio_ai_fix_code_button"),
          ) {
            Text(VuzStrings.t(language, "AI Sửa / Tối ưu", "AI Fix"), maxLines = 1)
          }
          OutlinedButton(
            onClick = {
              onAskAiWithContext(
                "Giải thích ngắn gọn logic từng bước của đoạn code $codeLang này:\n```${codeLang.lowercase()}\n$code\n```"
              )
            },
            modifier = Modifier.weight(1f).heightIn(min = 42.dp).testTag("studio_ai_explain_code_button"),
          ) {
            Text(VuzStrings.t(language, "AI Giải thích", "AI Explain"), maxLines = 1)
          }
        }
      }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      Button(
        onClick = {
          evalOutput = AiCodeBridge.evaluateLocalSnippet(codeLang, code).fold(
            onSuccess = { it },
            onFailure = { "ERR: ${it.message}" },
          )
        },
        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("studio_eval_code_button"),
      ) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Chạy thử", "Run Check"), maxLines = 1)
      }
      OutlinedButton(
        onClick = {
          val uri = AdvancedAndroidTools.exportTextToSandboxUri(context, fileName, code)
          onShowBanner(if (uri != null) "Saved $fileName to sandbox" else "Save failed")
        },
        modifier = Modifier.heightIn(min = 48.dp),
      ) {
        Text(VuzStrings.t(language, "Lưu", "Save"))
      }
      OutlinedButton(
        onClick = {
          if (codeLang == "JSON") {
            runCatching {
              val t = code.trim()
              code = if (t.startsWith("[")) JSONArray(t).toString(2) else JSONObject(t).toString(2)
              onShowBanner("Formatted JSON")
            }.onFailure { onShowBanner("JSON Error: ${it.message}") }
          } else {
            exportLauncher.launch(fileName)
          }
        },
        modifier = Modifier.heightIn(min = 48.dp),
      ) {
        Text(if (codeLang == "JSON") "Format" else "Export")
      }
      FilledTonalButton(
        onClick = {
          if (!isProUser) {
            onShowBanner(VuzStrings.t(language, "Đẩy script sang Termux yêu cầu Vz Tool Pro.", "Termux Bridge requires Vz Tool Pro."))
            onNavigateLicenses()
            return@FilledTonalButton
          }
          val cmd = when (codeLang) {
            "Python" -> "python3 -c '" + code.replace("'", "'\\''") + "'"
            else -> code
          }
          val assessment = AiRiskGuard.assess(code)
          if (assessment.blocked) {
            onAuditBridgeCommand("termux_studio", "BLOCKED: ${cmd.take(160)}", "ALERT")
          }
          pendingTermuxConfirm = cmd to assessment
        },
        modifier = Modifier.heightIn(min = 48.dp),
      ) {
        Text(if (isProUser) "Termux" else "Termux (Pro)")
      }
    }

    evalOutput?.let { out ->
      TerminalOutputBox(
        title = "On-Device Sandbox ($codeLang)",
        lines = emptyList(),
        rawOutput = out,
      )
    }
    Spacer(Modifier.height(16.dp))
  }

  pendingTermuxConfirm?.let { (cmd, assessment) ->
    TermuxRiskConfirmDialog(
      language = language,
      command = cmd,
      assessment = assessment,
      onDismiss = { pendingTermuxConfirm = null },
      onProceed = {
        pendingTermuxConfirm = null
        val (_, msg) = PrivilegeAndTermuxBridge.launchTermuxCommand(context, arguments = arrayOf("-lc", cmd))
        onAuditBridgeCommand(
          "termux_studio",
          cmd.take(180),
          if (assessment.level == RiskLevel.HIGH) "WARN" else "INFO",
        )
        onShowBanner(msg)
      },
    )
  }
}

@Composable
private fun TermuxRiskConfirmDialog(
  language: AppLanguage,
  command: String,
  assessment: AiRiskAssessment,
  onDismiss: () -> Unit,
  onProceed: () -> Unit,
) {
  var twoStepChecked by remember(command) { mutableStateOf(false) }
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = {
      Text(
        text = if (assessment.blocked) {
          VuzStrings.t(language, "Termux: Lệnh bị AI Risk Guard chặn", "Termux: Blocked by AI Risk Guard")
        } else {
          VuzStrings.t(language, "Xác nhận chạy lệnh Termux (${assessment.level.labelVi})", "Confirm Termux Command (${assessment.level.labelEn})")
        },
        color = if (assessment.blocked || assessment.level == RiskLevel.HIGH) RoseDanger else AmberWarning,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = if (language == AppLanguage.VI) assessment.reasonVi else assessment.reasonEn,
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
        Surface(
          color = ObsidianBg,
          shape = RoundedCornerShape(8.dp),
          border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
          modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
        ) {
          Text(
            text = command,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = NeonCyan,
            modifier = Modifier.padding(10.dp),
          )
        }
        if (!assessment.blocked && assessment.requiresTwoStepConfirmation) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = twoStepChecked, onCheckedChange = { twoStepChecked = it })
            Text(
              text = VuzStrings.t(language, "Tôi đã kiểm tra nguyên văn lệnh và xác nhận chạy", "I reviewed the exact command and confirm"),
              style = MaterialTheme.typography.labelSmall,
              color = AmberWarning,
            )
          }
        }
      }
    },
    confirmButton = {
      if (!assessment.blocked) {
        Button(
          onClick = onProceed,
          enabled = !assessment.requiresTwoStepConfirmation || twoStepChecked,
          modifier = Modifier.heightIn(min = 48.dp).testTag("termux_risk_confirm_proceed_button"),
        ) {
          Text(VuzStrings.t(language, "Thực thi", "Execute"))
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(VuzStrings.t(language, "Hủy", "Cancel"))
      }
    },
  )
}

private fun highlightSyntax(line: String): AnnotatedString {
  val keywords = setOf("def", "class", "import", "from", "return", "if", "else", "for", "while", "fun", "val", "var", "true", "false")
  return buildAnnotatedString {
    val trimmed = line.trimStart()
    if (trimmed.startsWith("#") || trimmed.startsWith("//")) {
      withStyle(SpanStyle(color = Color(0xFF64748B))) { append(line) }
      return@buildAnnotatedString
    }
    val tokens = line.split(Regex("(?<=\\s)|(?=\\s)|(?=[(){}\\[\\]:,])|(?<=[(){}\\[\\]:,])"))
    tokens.forEach { tok ->
      val color = when {
        tok in keywords -> Color(0xFF7C3AED)
        tok.startsWith("\"") || tok.startsWith("'") -> Color(0xFF10B981)
        tok.toDoubleOrNull() != null -> Color(0xFFF59E0B)
        tok in setOf("{", "}", "(", ")", "[", "]") -> Color(0xFF00E5FF)
        else -> Color(0xFFF0F4F8)
      }
      withStyle(SpanStyle(color = color)) { append(tok) }
    }
  }
}

@Composable
private fun LogcatAndApiTesterPanel(
  language: AppLanguage,
  context: Context,
  onShowBanner: (String) -> Unit,
  onAskAiWithContext: (String) -> Unit = {},
) {
  var showApiTester by remember { mutableStateOf(false) }
  var logLevel by remember { mutableStateOf("I") }
  var logFilter by remember { mutableStateOf("") }
  var logLines by remember { mutableStateOf(AdvancedAndroidTools.readLogcatSnapshot("I", 120)) }

  var method by remember { mutableStateOf("GET") }
  var url by remember { mutableStateOf("http://127.0.0.1:8787/api/health") }
  var headers by remember { mutableStateOf("Accept: application/json") }
  var body by remember { mutableStateOf("") }
  var apiResult by remember { mutableStateOf<HttpTestResult?>(null) }
  val scope = rememberCoroutineScope()

  Column(modifier = Modifier.fillMaxSize()) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      FilterChip(selected = !showApiTester, onClick = { showApiTester = false }, label = { Text("Live Logcat") })
      FilterChip(selected = showApiTester, onClick = { showApiTester = true }, label = { Text("HTTP API Tester") })
    }
    Spacer(Modifier.height(8.dp))

    if (!showApiTester) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("V", "D", "I", "W", "E").forEach { lvl ->
          FilterChip(
            selected = logLevel == lvl,
            onClick = {
              logLevel = lvl
              logLines = AdvancedAndroidTools.readLogcatSnapshot(lvl, 120)
            },
            label = { Text(lvl) },
          )
        }
        Spacer(Modifier.weight(1f))
        IconButton(
          onClick = { logLines = AdvancedAndroidTools.readLogcatSnapshot(logLevel, 150) },
          modifier = Modifier.size(48.dp),
        ) {
          Icon(Icons.Filled.Refresh, contentDescription = "Refresh Logcat", tint = NeonCyan)
        }
        IconButton(
          onClick = {
            val snippet = logLines.takeLast(25).joinToString("\n")
            onAskAiWithContext("Phân tích nguyên nhân và cách sửa các dòng Logcat Android sau:\n```\n$snippet\n```")
          },
          modifier = Modifier.size(48.dp),
        ) {
          Icon(Icons.Filled.AutoAwesome, contentDescription = "AI Analyze Logcat", tint = NeonCyan)
        }
        IconButton(
          onClick = {
            val uri = AdvancedAndroidTools.exportTextToSandboxUri(context, "vuz_logcat_${System.currentTimeMillis()}.log", logLines.joinToString("\n"))
            if (uri != null) {
              context.startActivity(AdvancedAndroidTools.shareUriIntent(uri, "text/plain", "Export Logcat"))
            } else onShowBanner("Export failed")
          },
          modifier = Modifier.size(48.dp),
        ) {
          Icon(Icons.Filled.Share, contentDescription = "Export Logcat", tint = ElectricPurple)
        }
      }
      OutlinedTextField(
        value = logFilter,
        onValueChange = { logFilter = it },
        placeholder = { Text(VuzStrings.t(language, "Lọc theo từ khóa...", "Filter logs...")) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      Spacer(Modifier.height(6.dp))
      val filtered = remember(logLines, logFilter) {
        if (logFilter.isBlank()) logLines else logLines.filter { it.contains(logFilter, ignoreCase = true) }
      }
      LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(filtered) { line ->
          val col = when {
            line.contains(" E/") -> RoseDanger
            line.contains(" W/") -> AmberWarning
            line.contains(" I/") -> NeonCyan
            else -> TextSecondary
          }
          Text(line, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = col)
        }
      }
    } else {
      Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf("GET", "POST", "PUT", "DELETE").forEach { m ->
            FilterChip(selected = method == m, onClick = { method = m }, label = { Text(m) })
          }
        }
        OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = headers, onValueChange = { headers = it }, label = { Text("Headers (Key: Value)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        if (method != "GET" && method != "DELETE") {
          OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("JSON Body") }, minLines = 3, modifier = Modifier.fillMaxWidth())
        }
        Button(
          onClick = {
            scope.launch {
              apiResult = withContext(Dispatchers.IO) { AdvancedAndroidTools.runHttpRequest(method, url, headers, body) }
            }
          },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("api_tester_send_button"),
        ) {
          Text(VuzStrings.t(language, "Gửi Request", "Send Request"))
        }
        apiResult?.let { res ->
          TerminalOutputBox(
            title = if (res.error != null) "ERR: ${res.error}" else "HTTP ${res.statusCode} (${res.latencyMs}ms)",
            lines = res.headers.take(8),
            rawOutput = res.bodyPreview,
          )
          OutlinedButton(
            onClick = {
              onAskAiWithContext(
                "Phân tích HTTP response cho $method $url (Status ${res.statusCode}, Error=${res.error}):\n```json\n${res.bodyPreview.take(1200)}\n```"
              )
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
          ) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ElectricPurple, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Nhờ AI phân tích Response", "Analyze Response with AI"), color = ElectricPurple)
          }
        }
        Spacer(Modifier.height(16.dp))
      }
    }
  }
}

@Composable
private fun ApkAndExifPrivacyPanel(
  language: AppLanguage,
  context: Context,
  scope: kotlinx.coroutines.CoroutineScope,
  isProUser: Boolean = false,
  onNavigateLicenses: () -> Unit = {},
  onShowBanner: (String) -> Unit,
) {
  var apps by remember { mutableStateOf<List<InspectedApkInfo>>(emptyList()) }
  var appQuery by remember { mutableStateOf("") }
  var exifSummary by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
  var safSummary by remember { mutableStateOf<String?>(null) }
  var showApkChecker by remember { mutableStateOf(false) }

  if (showApkChecker) {
    com.example.ui.components.ApkCheckerDialog(
      language = language,
      onDismiss = { showApkChecker = false },
    )
  }

  LaunchedEffect(Unit) {
    apps = withContext(Dispatchers.IO) { AdvancedAndroidTools.listInstalledPackages(context, includeSystem = false) }
  }

  val photoPickerLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.PickVisualMedia()
  ) { uri ->
    if (uri != null) {
      scope.launch {
        withContext(Dispatchers.IO) {
          val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
          if (raw != null) {
            val summary = AdvancedAndroidTools.inspectJpegExifSummary(raw)
            runCatching {
              val (clean, removed) = AdvancedAndroidTools.stripJpegMetadata(raw)
              val outDir = java.io.File(context.filesDir, "vuz_exports").apply { mkdirs() }
              val outFile = java.io.File(outDir, "clean_${System.currentTimeMillis()}.jpg").apply { writeBytes(clean) }
              val cleanUri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
              withContext(Dispatchers.Main) {
                exifSummary = summary + ("Stripped Segments" to "$removed EXIF/GPS/XMP") + ("Saved" to outFile.name)
                context.startActivity(AdvancedAndroidTools.shareUriIntent(cleanUri, "image/jpeg", "Share Clean JPEG"))
              }
            }.onFailure { err ->
              withContext(Dispatchers.Main) {
                exifSummary = summary + ("Note" to (err.message ?: "Non-JPEG inspected"))
              }
            }
          }
        }
      }
    }
  }

  val safTreeLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocumentTree()
  ) { treeUri ->
    if (treeUri != null) {
      scope.launch {
        val (removed, scanned) = withContext(Dispatchers.IO) { AdvancedAndroidTools.cleanEmptySafSubfolders(context, treeUri) }
        safSummary = "Scanned $scanned entries • Removed $removed empty folder(s)"
        onShowBanner(safSummary!!)
      }
    }
  }

  val filteredApps = remember(apps, appQuery) {
    if (appQuery.isBlank()) apps else apps.filter {
      it.appName.contains(appQuery, true) || it.packageName.contains(appQuery, true)
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    contentPadding = PaddingValues(bottom = 16.dp),
  ) {
    item {
      CyberCard(accentColor = ElectricPurple) {
        Text(VuzStrings.t(language, "Xóa EXIF Ảnh, Kiểm tra APK & Dọn Thư Mục Rỗng", "Photo EXIF Stripper, APK Checker & SAF Cleaner"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = {
              photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("exif_photo_picker_button"),
          ) {
            Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Xóa EXIF ảnh", "Strip EXIF"), maxLines = 1)
          }
          OutlinedButton(
            onClick = { safTreeLauncher.launch(null) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("saf_clean_empty_button"),
          ) {
            Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Dọn thư mục", "Clean Empty"), maxLines = 1)
          }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
          onClick = { showApkChecker = true },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("dev_open_apk_checker_button"),
        ) {
          Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(VuzStrings.t(language, "Kiểm tra SHA-256 & Chữ ký File APK (.apk)", "Inspect APK SHA-256 & Signer Cert"))
        }
        safSummary?.let {
          Spacer(Modifier.height(6.dp))
          Text(it, style = MaterialTheme.typography.labelSmall, color = EmeraldSuccess)
        }
        if (exifSummary.isNotEmpty()) {
          Spacer(Modifier.height(8.dp))
          TerminalOutputBox("EXIF Privacy Report", exifSummary, "")
        }
      }
    }

    item {
      OutlinedTextField(
        value = appQuery,
        onValueChange = { appQuery = it },
        placeholder = { Text(VuzStrings.t(language, "Tìm APK (${apps.size} ứng dụng)...", "Search ${apps.size} user APKs...")) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
    }

    items(filteredApps.take(40), key = { it.packageName }) { app ->
      CyberCard(accentColor = SurfaceBorder) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(app.appName, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Text("${app.packageName} • v${app.versionName}", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
            Text("API ${app.targetSdk} (min ${app.minSdk}) • ${app.permissionsCount} perms • ${"%.1f".format(app.sizeMb)} MB", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Text("Cert SHA256: ${app.signingSha256.take(20)}...", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          }
          FilledTonalButton(
            onClick = {
              if (!isProUser) {
                onShowBanner(VuzStrings.t(language, "Trích xuất file APK yêu cầu Vz Tool Pro.", "APK extraction requires Vz Tool Pro."))
                onNavigateLicenses()
                return@FilledTonalButton
              }
              scope.launch {
                val res = withContext(Dispatchers.IO) { AdvancedAndroidTools.extractApkToShareUri(context, app) }
                res.fold(
                  onSuccess = { (file, uri) ->
                    context.startActivity(AdvancedAndroidTools.shareUriIntent(uri, "application/vnd.android.package-archive", "Export ${app.appName}"))
                    onShowBanner("Extracted ${file.name}")
                  },
                  onFailure = { onShowBanner("Extract failed: ${it.message}") },
                )
              }
            },
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(if (isProUser) "APK" else "PRO")
          }
        }
      }
    }
  }
}

@Composable
private fun TermuxDoctorPanel(
  language: AppLanguage,
  context: Context,
  localServerUrl: String,
  localSessionToken: String,
  onShowBanner: (String) -> Unit,
  onAuditBridgeCommand: (String, String, String) -> Unit,
) {
  val scope = rememberCoroutineScope()
  var report by remember { mutableStateOf<TermuxDoctorReport?>(null) }
  var checking by remember { mutableStateOf(false) }
  var fixTarget by remember { mutableStateOf<TermuxDoctorItem?>(null) }
  val execState by PrivilegeAndTermuxBridge.execState.collectAsStateWithLifecycle()

  fun refreshDoctor() {
    scope.launch {
      checking = true
      report = PrivilegeAndTermuxBridge.runTermuxDoctorChecks(
        context = context,
        localServerUrl = localServerUrl,
        localSessionToken = localSessionToken,
      )
      checking = false
    }
  }

  var showRunCmdRationale by remember { mutableStateOf(false) }
  val runCmdDeniedMsg = stringResource(R.string.perm_termux_denied)
  val storeRestrictedMsg = stringResource(R.string.channel_store_restricted)

  val runCmdPermissionLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission(),
  ) { granted ->
    onAuditBridgeCommand(
      "termux_permission",
      if (granted) "RUN_COMMAND permission GRANTED" else "RUN_COMMAND permission DENIED",
      if (granted) "INFO" else "WARN",
    )
    onShowBanner(
      if (granted) VuzStrings.t(language, "Đã cấp quyền RUN_COMMAND.", "RUN_COMMAND permission granted.")
      else runCmdDeniedMsg
    )
    refreshDoctor()
  }

  LaunchedEffect(Unit) {
    refreshDoctor()
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize().testTag("termux_doctor_panel"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    contentPadding = PaddingValues(bottom = 24.dp),
  ) {
    item {
      CyberCard(accentColor = NeonCyan) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              VuzStrings.t(language, "Termux Doctor — Kiểm tra cầu nối", "Termux Doctor — Bridge Health"),
              style = MaterialTheme.typography.titleMedium,
              color = TextPrimary,
              fontWeight = FontWeight.Bold,
            )
            Text(
              VuzStrings.t(
                language,
                "Kiểm tra tuần tự Termux, quyền RUN_COMMAND, allow-external-apps, Python, Server & Shizuku.",
                "Checks Termux, RUN_COMMAND permission, allow-external-apps, Python, Server & Shizuku.",
              ),
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
          }
          IconButton(onClick = { refreshDoctor() }, enabled = !checking) {
            Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = NeonCyan)
          }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
          listOf("vuz doctor --json", "vuz --diag", "vuz --kit-status", "vuz --x11-status").forEach { quickCmd ->
            AssistChip(
              onClick = {
                scope.launch {
                  val res = PrivilegeAndTermuxBridge.executeTermuxCommand(
                    context = context,
                    command = quickCmd,
                    localServerUrl = localServerUrl,
                    localSessionToken = localSessionToken,
                    onAudit = onAuditBridgeCommand,
                  )
                  onShowBanner(res.statusMessage)
                }
              },
              label = { Text(quickCmd, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = {
              scope.launch {
                val res = PrivilegeAndTermuxBridge.executeTermuxCommand(
                  context = context,
                  command = "vuz doctor --json",
                  localServerUrl = localServerUrl,
                  localSessionToken = localSessionToken,
                  onAudit = onAuditBridgeCommand,
                )
                onShowBanner(res.statusMessage)
              }
            },
            enabled = !execState.running,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("termux_doctor_diag_button"),
          ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Chạy chẩn đoán", "Run Diagnostics"))
          }
          if (execState.running) {
            OutlinedButton(
              onClick = {
                scope.launch(Dispatchers.IO) {
                  PrivilegeAndTermuxBridge.stopActiveExecution(
                    localServerUrl = localServerUrl,
                    localSessionToken = localSessionToken,
                    deviceId = CryptoVault.computeDeviceId(context),
                  )
                }
              },
              colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseDanger),
              modifier = Modifier.heightIn(min = 48.dp).testTag("termux_doctor_stop_button"),
            ) {
              Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Dừng", "Stop"))
            }
          }
        }
      }
    }

    if (checking && report == null) {
      item {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
      }
    }

    report?.let { doc ->
      items(doc.items, key = { it.id }) { item ->
        val badgeColor = when (item.status) {
          TermuxDoctorStatus.PASS -> EmeraldSuccess
          TermuxDoctorStatus.WARN -> AmberWarning
          TermuxDoctorStatus.FAIL -> RoseDanger
        }
        val badgeText = when (item.status) {
          TermuxDoctorStatus.PASS -> VuzStrings.t(language, "ĐẠT", "PASS")
          TermuxDoctorStatus.WARN -> VuzStrings.t(language, "CẢNH BÁO", "WARN")
          TermuxDoctorStatus.FAIL -> VuzStrings.t(language, "LỖI", "FAIL")
        }
        CyberCard(accentColor = badgeColor.copy(alpha = 0.45f)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = if (language == AppLanguage.VI) item.titleVi else item.titleEn,
              style = MaterialTheme.typography.titleSmall,
              color = TextPrimary,
              modifier = Modifier.weight(1f),
            )
            NeonBadge(badgeText, badgeColor)
          }
          Spacer(Modifier.height(4.dp))
          Text(
            text = if (language == AppLanguage.VI) item.detailVi else item.detailEn,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          if (item.status != TermuxDoctorStatus.PASS) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              FilledTonalButton(
                onClick = {
                  when {
                    item.canRequestRunCommandPermission -> {
                      if (!DistributionPolicy.allowTermuxBridge) {
                        onShowBanner(storeRestrictedMsg)
                      } else {
                        showRunCmdRationale = true
                      }
                    }
                    item.canRequestShizukuPermission -> {
                      val ok = PrivilegeAndTermuxBridge.requestShizukuPermission()
                      onShowBanner(
                        if (ok) VuzStrings.t(language, "Đã gửi yêu cầu quyền Shizuku.", "Requested Shizuku permission.")
                        else VuzStrings.t(language, "Shizuku chưa sẵn sàng.", "Shizuku unavailable.")
                      )
                      refreshDoctor()
                    }
                    else -> fixTarget = item
                  }
                },
                modifier = Modifier.heightIn(min = 44.dp),
              ) {
                Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(VuzStrings.t(language, "Sửa", "Fix"))
              }
            }
          }
        }
      }
    }

    if (execState.command.isNotBlank() || execState.stdout.isNotBlank() || execState.stderr.isNotBlank()) {
      item {
        val structuredLines = buildList {
          execState.channel?.let {
            add("Channel" to if (language == AppLanguage.VI) it.labelVi else it.labelEn)
          }
          add("Status" to execState.statusMessage)
          execState.exitCode?.let { add("Exit Code" to "$it") }
          if (execState.truncated) add("Output Cap" to "Truncated at ${PrivilegeAndTermuxBridge.MAX_OUTPUT_CHARS} chars")
        }
        val raw = buildString {
          if (execState.stdout.isNotBlank()) appendLine(execState.stdout)
          if (execState.stderr.isNotBlank()) {
            appendLine("--- stderr ---")
            appendLine(execState.stderr)
          }
        }.trim()
        TerminalOutputBox(
          title = execState.command.ifBlank { "vuz doctor --json" },
          lines = structuredLines,
          rawOutput = raw.ifBlank { execState.statusMessage },
        )
        Spacer(Modifier.height(8.dp))
        VuzCliDiagnosticBanner(
          language = language,
          context = context,
          execState = execState,
          onShowBanner = onShowBanner,
          onAuditAction = onAuditBridgeCommand,
        )
      }
    }
  }

  fixTarget?.let { target ->
    AlertDialog(
      onDismissRequest = { fixTarget = null },
      containerColor = SurfaceDark,
      title = {
        Text(
          if (language == AppLanguage.VI) target.titleVi else target.titleEn,
          color = NeonCyan,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            if (language == AppLanguage.VI) target.fixStepsVi else target.fixStepsEn,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
          )
          if (target.fixCommand.isNotBlank()) {
            Surface(
              color = ObsidianBg,
              shape = RoundedCornerShape(8.dp),
              border = BorderStroke(1.dp, SurfaceBorder),
            ) {
              Text(
                text = target.fixCommand,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = EmeraldSuccess,
                modifier = Modifier.padding(10.dp),
              )
            }
          }
        }
      },
      confirmButton = {
        if (target.fixCommand.isNotBlank()) {
          Button(
            onClick = {
              val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
              cb.setPrimaryClip(ClipData.newPlainText("termux_fix_cmd", target.fixCommand))
              onShowBanner(VuzStrings.t(language, "Đã sao chép lệnh sửa vào Clipboard.", "Copied fix command to clipboard."))
              fixTarget = null
            },
          ) {
            Text(VuzStrings.t(language, "Sao chép lệnh", "Copy Command"))
          }
        }
      },
      dismissButton = {
        TextButton(onClick = { fixTarget = null }) {
          Text(VuzStrings.t(language, "Đóng", "Close"))
        }
      },
    )
  }

  if (showRunCmdRationale) {
    AlertDialog(
      onDismissRequest = {
        showRunCmdRationale = false
        onAuditBridgeCommand("termux_permission", "RUN_COMMAND rationale dismissed", "WARN")
        onShowBanner(runCmdDeniedMsg)
      },
      containerColor = SurfaceDark,
      title = { Text(stringResource(R.string.perm_termux_title), color = NeonCyan) },
      text = {
        Text(
          stringResource(R.string.perm_termux_body),
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showRunCmdRationale = false
            runCmdPermissionLauncher.launch(PrivilegeAndTermuxBridge.PERMISSION_TERMUX_RUN_COMMAND)
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("termux_runcmd_rationale_confirm"),
        ) {
          Text(stringResource(R.string.perm_continue))
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            showRunCmdRationale = false
            onAuditBridgeCommand("termux_permission", "RUN_COMMAND rationale cancelled", "WARN")
            onShowBanner(runCmdDeniedMsg)
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.perm_cancel))
        }
      },
    )
  }
}
