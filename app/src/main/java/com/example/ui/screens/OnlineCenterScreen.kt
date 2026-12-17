package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.security.BotConnectorSummary
import com.example.data.local.SystemSettingsState
import com.example.data.model.AppLanguage
import com.example.data.remote.NetworkStatus
import com.example.tools.HardwareTorchHelper
import com.example.tools.NetworkDoctorReport
import com.example.tools.NetworkToolsExecutor
import com.example.tools.OnlineSpeedAndWebTools
import com.example.tools.SpeedTestResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.ui.ToolRunUiState
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.TerminalOutputBox
import com.example.ui.theme.*

private enum class OnlineSubTab(val labelVi: String, val labelEn: String) {
  NET_TOOLS("Mạng & Tốc độ", "Speed & Net"),
  LAN_SCANNER("Quét LAN", "LAN Scan"),
  BOT_WEBHOOK("Bot & Webhook", "Bot & Webhook"),
  ULTRA_LAB("Ultra Lab", "Ultra Lab"),
}

@Composable
fun OnlineCenterScreen(
  language: AppLanguage,
  networkStatus: NetworkStatus,
  settings: SystemSettingsState,
  speedTestRunning: Boolean,
  speedTestResult: SpeedTestResult?,
  toolRunState: ToolRunUiState,
  botSummary: BotConnectorSummary = BotConnectorSummary(),
  botActionStatus: String? = null,
  botBusy: Boolean = false,
  onLoadBotSummary: () -> Unit = {},
  onSaveBotConfig: (telegramToken: String?, chatId: String, webhookUrl: String?) -> Unit = { _, _, _ -> },
  onClearTelegramToken: () -> Unit = {},
  onVerifyTelegramBot: (tokenOverride: String?) -> Unit = {},
  onSendTelegramAlert: (message: String, tokenOverride: String?, chatIdOverride: String?) -> Unit = { _, _, _ -> },
  onSendWebhookAlert: (title: String, message: String, urlOverride: String?) -> Unit = { _, _, _ -> },
  onRunSpeedTest: () -> Unit,
  onRunNetworkTool: (String, Map<String, String>) -> Unit,
) {
  val context = LocalContext.current
  val netScope = rememberCoroutineScope()
  var netDoctorRunning by remember { mutableStateOf(false) }
  var netDoctorReport by remember { mutableStateOf<NetworkDoctorReport?>(null) }
  var activeSubTab by rememberSaveable { mutableStateOf(OnlineSubTab.NET_TOOLS) }
  var hostInput by rememberSaveable { mutableStateOf("cloudflare.com") }
  var urlInput by rememberSaveable { mutableStateOf("https://example.com/?utm_source=social&fbclid=demo123") }
  val cleanedUrl = remember(urlInput) { OnlineSpeedAndWebTools.sanitizeTrackingUrl(urlInput) }

  val detectedLocalIp = remember { NetworkToolsExecutor.detectActiveIpv4() }
  val defaultSubnet = remember(detectedLocalIp) {
    detectedLocalIp?.split(".")?.take(3)?.joinToString(".").orEmpty()
  }
  var lanSubnetInput by remember(defaultSubnet) { mutableStateOf(defaultSubnet) }

  var tgTokenInput by remember { mutableStateOf("") }
  var showTgToken by remember { mutableStateOf(false) }
  var tgChatIdInput by remember(botSummary.telegramChatId) { mutableStateOf(botSummary.telegramChatId) }
  var webhookUrlInput by remember { mutableStateOf("") }
  var alertText by remember { mutableStateOf("Vz Tool v${com.example.BuildConfig.VERSION_NAME}: Mạng & hệ thống hoạt động ổn định.") }

  LaunchedEffect(activeSubTab) {
    if (activeSubTab == OnlineSubTab.BOT_WEBHOOK) {
      onLoadBotSummary()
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
      OnlineSubTab.entries.forEachIndexed { idx, tab ->
        SegmentedButton(
          selected = activeSubTab == tab,
          onClick = { activeSubTab = tab },
          shape = SegmentedButtonDefaults.itemShape(index = idx, count = OnlineSubTab.entries.size),
          label = {
            Text(
              text = if (language == AppLanguage.VI) tab.labelVi else tab.labelEn,
              style = MaterialTheme.typography.labelSmall,
              maxLines = 1,
            )
          },
          modifier = Modifier.testTag("online_tab_${tab.name.lowercase()}"),
        )
      }
    }
    Spacer(Modifier.height(10.dp))

    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      contentPadding = PaddingValues(bottom = 20.dp),
    ) {
      item {
        CyberCard(accentColor = SurfaceBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              PulsingStatusDot(online = networkStatus.isOnline)
              Column {
                Text(
                  text = if (networkStatus.isOnline) networkStatus.transportLabel else VuzStrings.t(language, "Ngoại tuyến", "Offline"),
                  style = MaterialTheme.typography.titleMedium,
                  color = TextPrimary,
                )
                if (!detectedLocalIp.isNullOrBlank()) {
                  Text("LAN IP: $detectedLocalIp", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
                }
              }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              if (settings.dataSaverMode && networkStatus.isMetered) {
                NeonBadge(text = "DATA SAVER", color = AmberWarning)
              }
              NeonBadge(
                text = if (networkStatus.isOnline) "ONLINE" else "OFFLINE",
                color = if (networkStatus.isOnline) EmeraldSuccess else AmberWarning,
              )
            }
          }
        }
      }

      when (activeSubTab) {
        OnlineSubTab.NET_TOOLS -> {
          item {
            CyberCard(accentColor = NeonCyan) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  Icon(Icons.Filled.MedicalServices, contentDescription = null, tint = NeonCyan)
                  Text(
                    VuzStrings.t(language, "Network Doctor (Chẩn đoán 1 chạm)", "Network Doctor (One-Tap)"),
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                  )
                }
                if (netDoctorRunning) {
                  CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = NeonCyan)
                }
              }
              Spacer(Modifier.height(6.dp))
              Text(
                VuzStrings.t(
                  language,
                  "Kiểm tra kết nối, DNS, độ trễ, IP công khai (ipify/ipwho/Cloudflare), tốc độ tải & Captive Portal.",
                  "Checks connectivity, DNS, latency, public IP (ipify/ipwho/Cloudflare), download speed & captive portal.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
              )
              Spacer(Modifier.height(10.dp))
              Button(
                onClick = {
                  netScope.launch {
                    netDoctorRunning = true
                    netDoctorReport = withContext(Dispatchers.IO) {
                      NetworkToolsExecutor(context).runNetworkDoctor(includeSpeedTest = true)
                    }
                    netDoctorRunning = false
                  }
                },
                enabled = !netDoctorRunning,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("network_doctor_run_button"),
              ) {
                Icon(Icons.Filled.HealthAndSafety, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                  if (netDoctorRunning) VuzStrings.t(language, "Đang chẩn đoán mạng...", "Running Network Doctor...")
                  else VuzStrings.t(language, "Chạy Network Doctor", "Run Network Doctor")
                )
              }
              netDoctorReport?.let { doc ->
                Spacer(Modifier.height(10.dp))
                TerminalOutputBox(
                  title = VuzStrings.t(language, "Kết quả Network Doctor", "Network Doctor Report"),
                  lines = listOf(
                    VuzStrings.t(language, "1. Kết nối" , "1. Connectivity") to "${if (doc.hasNetwork) "OK" else "OFFLINE"} (${doc.transports}, validated=${doc.validatedInternet})",
                    VuzStrings.t(language, "2. DNS phản hồi", "2. DNS") to doc.dnsDetail,
                    VuzStrings.t(language, "3. Độ trễ (1.1.1.1)", "3. Latency") to if (doc.latencyMs >= 0) "${doc.latencyMs} ms" else "Timeout",
                    VuzStrings.t(language, "4. IP công khai", "4. Public IP") to "${doc.publicIp} (${doc.ispInfo})",
                    "Cloudflare Trace" to doc.cloudflareTrace,
                    VuzStrings.t(language, "5. Tốc độ tải", "5. Download") to "${"%.2f".format(doc.downloadMbps)} Mbps",
                    VuzStrings.t(language, "6. Captive Portal", "6. Captive Portal") to doc.captivePortalDetail,
                  ),
                  rawOutput = buildString {
                    appendLine(if (language == AppLanguage.VI) doc.summaryVi else doc.summaryEn)
                    appendLine()
                    appendLine(VuzStrings.t(language, "Đề xuất xử lý (không tự đổi cài đặt):", "Recommended actions (no auto-changes):"))
                    val recs = if (language == AppLanguage.VI) doc.recommendationsVi else doc.recommendationsEn
                    recs.forEachIndexed { idx, r -> appendLine("${idx + 1}. $r") }
                  }.trim(),
                )
              }
            }
          }

          item {
            CyberCard(accentColor = SurfaceBorder) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Speed, contentDescription = null, tint = NeonCyan)
                Text(VuzStrings.t(language, "Đo tốc độ mạng", "Speed Test"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              }
              Spacer(Modifier.height(10.dp))
              Button(
                onClick = onRunSpeedTest,
                enabled = networkStatus.isOnline && !speedTestRunning,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("run_speed_test_button"),
              ) {
                if (speedTestRunning) {
                  CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ObsidianBg)
                  Spacer(Modifier.width(8.dp))
                  Text(VuzStrings.t(language, "Đang đo...", "Testing..."))
                } else {
                  Icon(Icons.Filled.NetworkCheck, contentDescription = null)
                  Spacer(Modifier.width(8.dp))
                  Text(VuzStrings.t(language, "Bắt đầu đo (~1.5 MB)", "Run Speed Test (~1.5 MB)"))
                }
              }
              AnimatedVisibility(
                visible = speedTestResult != null,
                enter = fadeIn() + expandVertically(),
              ) {
                speedTestResult?.let { res ->
                  Column {
                    Spacer(Modifier.height(10.dp))
                    TerminalOutputBox(
                      title = "Speed Test",
                      lines = listOf(
                        "Download" to "${"%.2f".format(res.downloadMbps)} Mbps",
                        "Ping" to "${res.latencyMs} ms",
                        "Duration" to "${res.durationMs} ms",
                      ),
                      rawOutput = res.message,
                    )
                  }
                }
              }
            }
          }

          item {
            CyberCard(accentColor = SurfaceBorder) {
              Text(
                text = VuzStrings.t(language, "Tra cứu Mạng & SSL", "IP, DNS, HTTP & SSL"),
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
              )
              Spacer(Modifier.height(8.dp))
              OutlinedTextField(
                value = hostInput,
                onValueChange = { hostInput = it },
                label = { Text(VuzStrings.t(language, "Tên miền", "Domain")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
              Spacer(Modifier.height(10.dp))
              val targetDomain = hostInput.trim().ifBlank { "example.com" }
              val targetUrl = if (targetDomain.startsWith("http")) targetDomain else "https://$targetDomain"
              Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  FilledTonalButton(
                    onClick = { onRunNetworkTool("net_public_ip", emptyMap()) },
                    enabled = networkStatus.isOnline,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                  ) {
                    Text("IP", maxLines = 1)
                  }
                  FilledTonalButton(
                    onClick = { onRunNetworkTool("net_dns_lookup", mapOf("host" to targetDomain)) },
                    enabled = networkStatus.isOnline,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                  ) {
                    Text("DNS", maxLines = 1)
                  }
                  FilledTonalButton(
                    onClick = { onRunNetworkTool("net_tls_cert", mapOf("host" to targetDomain)) },
                    enabled = networkStatus.isOnline,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                  ) {
                    Text("SSL", maxLines = 1)
                  }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  FilledTonalButton(
                    onClick = { onRunNetworkTool("net_http_headers", mapOf("url" to targetUrl)) },
                    enabled = networkStatus.isOnline,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                  ) {
                    Text("HTTP", maxLines = 1)
                  }
                  FilledTonalButton(
                    onClick = { onRunNetworkTool("net_rdap_whois", mapOf("domain" to targetDomain)) },
                    enabled = networkStatus.isOnline,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                  ) {
                    Text("WHOIS", maxLines = 1)
                  }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  FilledTonalButton(
                    onClick = { onRunNetworkTool("net_doh_lookup", mapOf("domain" to targetDomain, "type" to "A")) },
                    enabled = networkStatus.isOnline,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                  ) {
                    Text("DoH DNS", maxLines = 1)
                  }
                  FilledTonalButton(
                    onClick = { onRunNetworkTool("net_link_gateway_diag", mapOf("host" to targetDomain)) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                  ) {
                    Text("Gateway", maxLines = 1)
                  }
                  FilledTonalButton(
                    onClick = { onRunNetworkTool("net_captive_http_probe", emptyMap()) },
                    enabled = networkStatus.isOnline,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                  ) {
                    Text("204 Portal", maxLines = 1)
                  }
                }
              }

              if (toolRunState.runningToolId != null && toolRunState.runningToolId != "net_lan_scan") {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonCyan)
              }
              AnimatedVisibility(
                visible = toolRunState.lastResult != null && toolRunState.lastResult.toolId != "net_lan_scan",
                enter = fadeIn() + expandVertically(),
              ) {
                toolRunState.lastResult?.let { r ->
                  Column {
                    Spacer(Modifier.height(10.dp))
                    TerminalOutputBox(title = r.toolId, lines = r.rows, rawOutput = r.rawOutput)
                  }
                }
              }
            }
          }

          item {
            CyberCard(accentColor = SurfaceBorder) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.CleaningServices, contentDescription = null, tint = EmeraldSuccess)
                Text(VuzStrings.t(language, "Làm sạch URL", "URL Cleaner"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              }
              Spacer(Modifier.height(8.dp))
              OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                label = { Text("URL") },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth(),
              )
              Spacer(Modifier.height(8.dp))
              Text(cleanedUrl, style = MaterialTheme.typography.bodySmall, color = EmeraldSuccess, fontWeight = FontWeight.Medium)
              Spacer(Modifier.height(8.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                  onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("clean_url", cleanedUrl))
                  },
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Chép", "Copy"))
                }
                if (cleanedUrl.startsWith("http")) {
                  Button(
                    onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cleanedUrl))) } },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                  ) {
                    Text(VuzStrings.t(language, "Mở", "Open"))
                  }
                }
              }
            }
          }
        }

        OnlineSubTab.LAN_SCANNER -> {
          item {
            CyberCard(accentColor = NeonCyan) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Router, contentDescription = null, tint = NeonCyan)
                Text(VuzStrings.t(language, "Quét Thiết Bị & Cổng LAN (/24)", "LAN Device & Port Scanner (/24)"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              }
              Spacer(Modifier.height(4.dp))
              Text(
                VuzStrings.t(
                  language,
                  "Quét song song 254 IP trong mạng LAN/Wi-Fi để tìm router, NAS, camera, PC và các cổng mở (22, 53, 80, 443, 445, 554, 8080).",
                  "Scan all 254 local subnet IPs in parallel to find active hosts and open service ports (22, 53, 80, 443, 445, 554, 8080).",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
              )
              Spacer(Modifier.height(10.dp))
              OutlinedTextField(
                value = lanSubnetInput,
                onValueChange = { lanSubnetInput = it },
                label = { Text(VuzStrings.t(language, "Tiền tố Subnet /24 (VD: 192.168.1)", "Subnet Prefix /24 (e.g. 192.168.1)")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("lan_subnet_input"),
              )
              Spacer(Modifier.height(10.dp))
              Button(
                onClick = { onRunNetworkTool("net_lan_scan", mapOf("subnet" to lanSubnetInput.trim())) },
                enabled = toolRunState.runningToolId != "net_lan_scan",
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("run_lan_scan_button"),
              ) {
                if (toolRunState.runningToolId == "net_lan_scan") {
                  CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ObsidianBg)
                  Spacer(Modifier.width(8.dp))
                  Text(VuzStrings.t(language, "Đang quét 254 IP...", "Scanning 254 IPs..."))
                } else {
                  Icon(Icons.Filled.Radar, contentDescription = null)
                  Spacer(Modifier.width(8.dp))
                  Text(VuzStrings.t(language, "Bắt đầu Quét Mạng LAN", "Scan Local Network"))
                }
              }

              AnimatedVisibility(
                visible = toolRunState.lastResult?.toolId == "net_lan_scan",
                enter = fadeIn() + expandVertically(),
              ) {
                toolRunState.lastResult?.let { res ->
                  Column {
                    Spacer(Modifier.height(12.dp))
                    TerminalOutputBox(title = res.summary, lines = res.rows, rawOutput = res.rawOutput)
                  }
                }
              }
            }
          }
        }

        OnlineSubTab.BOT_WEBHOOK -> {
          item {
            CyberCard(accentColor = ElectricPurple) {
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                  Text(VuzStrings.t(language, "Kết nối Bot Telegram & Webhook", "Telegram Bot & HTTPS Webhook"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                }
                NeonBadge("AES-GCM", EmeraldSuccess)
              }
              Spacer(Modifier.height(6.dp))
              Text(
                VuzStrings.t(
                  language,
                  "Token & Webhook URL được mã hóa cục bộ bằng AndroidKeyStore AES-256-GCM. Không bao giờ ghi token thô ra nhật ký.",
                  "Bot tokens and Webhook URLs are encrypted locally via AndroidKeyStore AES-256-GCM and never logged.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
              )
              Spacer(Modifier.height(10.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NeonBadge(
                  text = if (botSummary.hasTelegramToken) "TG: ${botSummary.telegramTokenMask}" else "TG: Not Set",
                  color = if (botSummary.hasTelegramToken) EmeraldSuccess else TextMuted,
                )
                NeonBadge(
                  text = if (botSummary.hasWebhookUrl) "Webhook: Saved" else "Webhook: Not Set",
                  color = if (botSummary.hasWebhookUrl) NeonCyan else TextMuted,
                )
              }
              Spacer(Modifier.height(10.dp))
              OutlinedTextField(
                value = tgTokenInput,
                onValueChange = { tgTokenInput = it },
                label = { Text(VuzStrings.t(language, "Telegram Bot Token (để trống nếu giữ nguyên)", "Telegram Bot Token (blank keeps saved)")) },
                visualTransformation = if (showTgToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                  IconButton(onClick = { showTgToken = !showTgToken }) {
                    Icon(if (showTgToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = "Toggle token visibility")
                  }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("telegram_token_input"),
              )
              Spacer(Modifier.height(8.dp))
              OutlinedTextField(
                value = tgChatIdInput,
                onValueChange = { tgChatIdInput = it },
                label = { Text(VuzStrings.t(language, "Telegram Chat ID / @channel", "Telegram Chat ID / @channel")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("telegram_chat_id_input"),
              )
              Spacer(Modifier.height(8.dp))
              OutlinedTextField(
                value = webhookUrlInput,
                onValueChange = { webhookUrlInput = it },
                label = { Text(VuzStrings.t(language, "Webhook HTTPS URL (Discord/Slack/Custom)", "Webhook HTTPS URL (Discord/Slack/Custom)")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("webhook_url_input"),
              )
              Spacer(Modifier.height(10.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                  onClick = {
                    onSaveBotConfig(
                      tgTokenInput.takeIf { it.isNotBlank() },
                      tgChatIdInput,
                      webhookUrlInput.takeIf { it.isNotBlank() },
                    )
                    tgTokenInput = ""
                  },
                  enabled = !botBusy,
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("save_bot_config_button"),
                ) {
                  Text(VuzStrings.t(language, "Lưu mã hóa", "Save Encrypted"), maxLines = 1)
                }
                OutlinedButton(
                  onClick = { onVerifyTelegramBot(tgTokenInput.takeIf { it.isNotBlank() }) },
                  enabled = !botBusy,
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("verify_telegram_bot_button"),
                ) {
                  Text(VuzStrings.t(language, "Kiểm tra Bot", "Test Bot"), maxLines = 1)
                }
              }
              if (botSummary.hasTelegramToken) {
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onClearTelegramToken, modifier = Modifier.heightIn(min = 44.dp)) {
                  Text(VuzStrings.t(language, "Xóa Token Telegram đã lưu", "Clear Saved Telegram Token"), color = RoseDanger)
                }
              }
            }
          }

          item {
            CyberCard(accentColor = SurfaceBorder) {
              Text(VuzStrings.t(language, "Gửi Cảnh Báo / Báo Cáo Nhanh", "Send Alert / Telemetry Dispatch"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              Spacer(Modifier.height(8.dp))
              OutlinedTextField(
                value = alertText,
                onValueChange = { alertText = it },
                label = { Text(VuzStrings.t(language, "Nội dung thông báo", "Alert Message")) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().testTag("bot_alert_message_input"),
              )
              Spacer(Modifier.height(8.dp))
              OutlinedButton(
                onClick = {
                  val health = HardwareTorchHelper.readEverydayHealth(context)
                  val ip = NetworkToolsExecutor.detectActiveIpv4() ?: "offline"
                  val chargingTag = if (health.isCharging) "⚡" else ""
                  val freeGb = String.format(java.util.Locale.US, "%.1f", health.freeStorageGb)
                  val totalGb = String.format(java.util.Locale.US, "%.1f", health.totalStorageGb)
                  alertText = "Vuz Tool Report\n• Network: ${networkStatus.transportLabel} ($ip)\n• Battery: ${health.batteryPercent}% $chargingTag\n• Storage Free: $freeGb GB / $totalGb GB"
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
              ) {
                Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(VuzStrings.t(language, "Chèn báo cáo Pin / Bộ nhớ / IP hiện tại", "Fill Live Battery / Storage / IP Report"))
              }
              Spacer(Modifier.height(8.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                  onClick = {
                    onSendTelegramAlert(
                      alertText,
                      tgTokenInput.takeIf { it.isNotBlank() },
                      tgChatIdInput.takeIf { it.isNotBlank() },
                    )
                  },
                  enabled = !botBusy,
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("send_telegram_alert_button"),
                ) {
                  Text(VuzStrings.t(language, "Gửi Telegram", "Send Telegram"), maxLines = 1)
                }
                FilledTonalButton(
                  onClick = {
                    onSendWebhookAlert(
                      "Vuz Tool v${com.example.BuildConfig.VERSION_NAME} Alert",
                      alertText,
                      webhookUrlInput.takeIf { it.isNotBlank() },
                    )
                  },
                  enabled = !botBusy,
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("send_webhook_alert_button"),
                ) {
                  Text(VuzStrings.t(language, "Gửi Webhook", "Send Webhook"), maxLines = 1)
                }
              }
              if (!botActionStatus.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Surface(
                  color = SurfaceElevated,
                  shape = RoundedCornerShape(10.dp),
                  border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.4f)),
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Text(
                    text = botActionStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimary,
                    modifier = Modifier.padding(10.dp),
                  )
                }
              }
            }
          }
        }

        OnlineSubTab.ULTRA_LAB -> {
          ultraLabItems(language = language, settings = settings)
        }
      }
    }
  }
}
