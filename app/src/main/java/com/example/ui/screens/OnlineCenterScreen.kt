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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.security.BotConnectorSummary
import com.example.data.local.SystemSettingsState
import com.example.data.model.AppLanguage
import com.example.data.remote.NetworkStatus
import com.example.data.remote.VuzBotMetricsSnapshot
import com.example.security.DistributionPolicy
import com.example.tools.HardwareTorchHelper
import com.example.tools.NetworkDoctorReport
import com.example.tools.NetworkToolsExecutor
import com.example.tools.OnlineSpeedAndWebTools
import com.example.tools.PrivilegeAndTermuxBridge
import com.example.tools.SpeedTestResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.ui.BotChatTurn
import com.example.ui.ToolRunUiState
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.TerminalOutputBox
import com.example.ui.theme.*
import org.json.JSONArray
import org.json.JSONObject

enum class OnlineSubTab(val labelVi: String, val labelEn: String) {
  NET_TOOLS("Mạng", "Net"),
  SERVER_KEYS("Server & Key", "Server & Key"),
  LAN_SCANNER("LAN", "LAN"),
  BOT_WEBHOOK("🤖 Bot", "🤖 Bot"),
  LOADTEST_PY("Load & Py", "Load & Py"),
  ULTRA_LAB("Ultra", "Ultra"),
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
  vuzBotMetrics: VuzBotMetricsSnapshot? = null,
  botChatMessages: List<BotChatTurn> = emptyList(),
  initialSubTab: OnlineSubTab = OnlineSubTab.NET_TOOLS,
  openTabRequestNonce: Int = 0,
  onLoadBotSummary: () -> Unit = {},
  onSaveBotConfig: (telegramToken: String?, chatId: String, webhookUrl: String?) -> Unit = { _, _, _ -> },
  onClearTelegramToken: () -> Unit = {},
  onVerifyTelegramBot: (tokenOverride: String?) -> Unit = {},
  onSendTelegramAlert: (message: String, tokenOverride: String?, chatIdOverride: String?) -> Unit = { _, _, _ -> },
  onSendWebhookAlert: (title: String, message: String, urlOverride: String?) -> Unit = { _, _, _ -> },
  onSaveVuzBotConfig: (gatewayUrl: String, secret: String?) -> Unit = { _, _ -> },
  onClearVuzBotSecret: () -> Unit = {},
  onTestVuzBotGateway: (gatewayUrlOverride: String?) -> Unit = {},
  onSendVuzBotNotify: (text: String, gatewayUrlOverride: String?, secretOverride: String?) -> Unit = { _, _, _ -> },
  onAskVuzBotHook: (userId: String, text: String, gatewayUrlOverride: String?, secretOverride: String?) -> Unit = { _, _, _, _ -> },
  onClearBotChat: () -> Unit = {},
  onAuditBridge: (String, String, String) -> Unit = { _, _, _ -> },
  onRunSpeedTest: () -> Unit,
  onRunNetworkTool: (String, Map<String, String>) -> Unit,
) {
  val context = LocalContext.current
  val netScope = rememberCoroutineScope()
  var netDoctorRunning by remember { mutableStateOf(false) }
  var netDoctorReport by remember { mutableStateOf<NetworkDoctorReport?>(null) }
  var activeSubTab by rememberSaveable { mutableStateOf(initialSubTab) }
  LaunchedEffect(openTabRequestNonce) {
    if (openTabRequestNonce > 0) activeSubTab = initialSubTab
  }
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

  var vuzGatewayInput by remember(botSummary.vuzbotGatewayUrl) {
    mutableStateOf(botSummary.vuzbotGatewayUrl.ifBlank { "http://127.0.0.1:8790" })
  }
  var vuzSecretInput by remember { mutableStateOf("") }
  var showVuzSecret by remember { mutableStateOf(false) }
  var vuzChatInput by rememberSaveable { mutableStateOf("") }
  var vuzBotTermuxStatus by remember { mutableStateOf<String?>(null) }

  var cfgPort by rememberSaveable { mutableStateOf("8790") }
  var cfgProvider by rememberSaveable { mutableStateOf("openai") }
  var cfgEnableTelegram by rememberSaveable { mutableStateOf(false) }
  var cfgEnableTools by rememberSaveable { mutableStateOf(true) }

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
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      OnlineSubTab.entries.forEach { tab ->
        FilterChip(
          selected = activeSubTab == tab,
          onClick = { activeSubTab = tab },
          label = {
            Text(
              text = if (language == AppLanguage.VI) tab.labelVi else tab.labelEn,
              style = MaterialTheme.typography.labelMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("online_tab_${tab.name.lowercase()}"),
        )
      }
    }
    Spacer(Modifier.height(10.dp))

    LazyColumn(
      modifier = Modifier.fillMaxSize().testTag("online_center_list"),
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
                    onClick = { onRunNetworkTool("net_domain_sec_recon", mapOf("domain" to targetDomain)) },
                    enabled = networkStatus.isOnline,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("net_tool_spf_dmarc_btn"),
                  ) {
                    Text("SPF/DMARC", maxLines = 1)
                  }
                  FilledTonalButton(
                    onClick = { onRunNetworkTool("net_doh_lookup", mapOf("domain" to targetDomain, "type" to "CAA")) },
                    enabled = networkStatus.isOnline,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("net_tool_caa_btn"),
                  ) {
                    Text("CAA", maxLines = 1)
                  }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            VuzV5HubPanel(
              language = language,
              onAuditAction = onAuditBridge,
            )
          }
          item {
            CloudBotPanel(
              language = language,
              onAuditAction = onAuditBridge,
            )
          }
          item {
            VzBotLocalServerPanel(
              language = language,
              onAuditAction = onAuditBridge,
            )
          }
          item {
            VuzBotWebTaskPanel(
              language = language,
              onAuditAction = onAuditBridge,
              onSendResultToBot = { summary -> onSendVuzBotNotify(summary, null, null) },
            )
          }
          item {
            VuzBotV2Panel(
              language = language,
              gatewayUrl = botSummary.vuzbotGatewayUrl,
              onAuditAction = onAuditBridge,
            )
          }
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

          item {
            CyberCard(accentColor = NeonCyan) {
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
                  Icon(Icons.Filled.SmartToy, contentDescription = null, tint = NeonCyan)
                  Text(
                    text = stringResource(R.string.vuzbot_control_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                  )
                }
                NeonBadge(
                  text = if (botSummary.hasVuzBotSecret) "HMAC: ${botSummary.vuzbotSecretMask}" else "HMAC: Not Set",
                  color = if (botSummary.hasVuzBotSecret) EmeraldSuccess else AmberWarning,
                )
              }
              Spacer(Modifier.height(6.dp))
              Text(
                text = stringResource(R.string.vuzbot_control_desc),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
              )
              Spacer(Modifier.height(10.dp))
              OutlinedTextField(
                value = vuzGatewayInput,
                onValueChange = { vuzGatewayInput = it },
                label = { Text(stringResource(R.string.vuzbot_gateway_url_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("vuzbot_gateway_url_input"),
              )
              Spacer(Modifier.height(8.dp))
              OutlinedTextField(
                value = vuzSecretInput,
                onValueChange = { vuzSecretInput = it },
                label = { Text(stringResource(R.string.vuzbot_secret_label)) },
                visualTransformation = if (showVuzSecret) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                  IconButton(onClick = { showVuzSecret = !showVuzSecret }) {
                    Icon(
                      if (showVuzSecret) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                      contentDescription = VuzStrings.t(language, "Ẩn/hiện HMAC Secret", "Toggle HMAC secret"),
                    )
                  }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("vuzbot_secret_input"),
              )
              Spacer(Modifier.height(10.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                  onClick = {
                    onSaveVuzBotConfig(vuzGatewayInput, vuzSecretInput.takeIf { it.isNotBlank() })
                    vuzSecretInput = ""
                  },
                  enabled = !botBusy,
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuzbot_save_config_btn"),
                ) {
                  Text(VuzStrings.t(language, "Lưu Gateway", "Save Gateway"), maxLines = 1)
                }
                OutlinedButton(
                  onClick = { onTestVuzBotGateway(vuzGatewayInput.takeIf { it.isNotBlank() }) },
                  enabled = !botBusy,
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuzbot_test_gateway_btn"),
                ) {
                  Text(VuzStrings.t(language, "Kiểm tra", "Health & Metrics"), maxLines = 1)
                }
              }
              Spacer(Modifier.height(8.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(
                  onClick = {
                    onSendVuzBotNotify(
                      alertText,
                      vuzGatewayInput.takeIf { it.isNotBlank() },
                      vuzSecretInput.takeIf { it.isNotBlank() },
                    )
                  },
                  enabled = !botBusy,
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuzbot_notify_send_btn"),
                ) {
                  Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(stringResource(R.string.vuzbot_notify_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (botSummary.hasVuzBotSecret) {
                  TextButton(
                    onClick = onClearVuzBotSecret,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("vuzbot_clear_secret_btn"),
                  ) {
                    Text(VuzStrings.t(language, "Xóa Secret", "Clear Secret"), color = RoseDanger)
                  }
                }
              }
              vuzBotMetrics?.let { m ->
                Spacer(Modifier.height(10.dp))
                Surface(
                  color = SurfaceElevated,
                  shape = RoundedCornerShape(10.dp),
                  border = BorderStroke(1.dp, (if (m.ok) EmeraldSuccess else AmberWarning).copy(alpha = 0.45f)),
                  modifier = Modifier.fillMaxWidth().testTag("vuzbot_metrics_card"),
                ) {
                  Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                      NeonBadge(if (m.ok) "v${m.version.ifBlank { "1.2.0" }} LIVE" else "METRICS ERR", if (m.ok) EmeraldSuccess else RoseDanger)
                      NeonBadge("Up ${m.uptimeSec}s", NeonCyan)
                      NeonBadge("In:${m.messagesIn} Out:${m.messagesOut}", ElectricPurple)
                      NeonBadge("Tools:${m.toolsRun}", AmberWarning)
                    }
                    Text(
                      text = "LLM calls: ${m.llmCalls} (err ${m.llmErrors}) • Pending confirms: ${m.confirmsPending} • Rate-limited: ${m.rateLimitedUsers}",
                      style = MaterialTheme.typography.labelSmall,
                      color = TextPrimary,
                    )
                    if (m.activeChannels.isNotEmpty()) {
                      Text(
                        text = "Channels: ${m.activeChannels.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan,
                      )
                    }
                  }
                }
              }
            }
          }

          item {
            CyberCard(accentColor = ElectricPurple) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  Icon(Icons.Filled.Forum, contentDescription = null, tint = ElectricPurple)
                  Text(stringResource(R.string.vuzbot_chat_console_title), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                }
                if (botChatMessages.isNotEmpty()) {
                  TextButton(
                    onClick = onClearBotChat,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("vuzbot_chat_clear_btn"),
                  ) {
                    Text(VuzStrings.t(language, "Xóa log", "Clear"), color = TextSecondary)
                  }
                }
              }
              Spacer(Modifier.height(6.dp))
              Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
              ) {
                listOf("/status", "/stats", "/whoami", "/tools", "/help", "/clear").forEach { quickCmd ->
                  AssistChip(
                    onClick = {
                      onAskVuzBotHook(
                        "android_owner",
                        quickCmd,
                        vuzGatewayInput.takeIf { it.isNotBlank() },
                        vuzSecretInput.takeIf { it.isNotBlank() },
                      )
                    },
                    label = { Text(quickCmd) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("vuzbot_quick_${quickCmd.removePrefix("/")}"),
                  )
                }
              }
              if (botChatMessages.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                  botChatMessages.takeLast(10).forEach { msg ->
                    Surface(
                      color = if (msg.isUser) NeonCyan.copy(alpha = 0.14f) else SurfaceElevated,
                      shape = RoundedCornerShape(10.dp),
                      border = BorderStroke(1.dp, if (msg.isUser) NeonCyan.copy(alpha = 0.45f) else SurfaceBorder),
                      modifier = Modifier.fillMaxWidth(),
                    ) {
                      Text(
                        text = (if (msg.isUser) "You: " else "VuzBot: ") + msg.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                        modifier = Modifier.padding(10.dp),
                      )
                    }
                  }
                }
              }
              Spacer(Modifier.height(8.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                  value = vuzChatInput,
                  onValueChange = { vuzChatInput = it },
                  label = { Text(stringResource(R.string.vuzbot_chat_hint)) },
                  singleLine = true,
                  modifier = Modifier.weight(1f).testTag("vuzbot_chat_input"),
                )
                Button(
                  onClick = {
                    val clean = vuzChatInput.trim()
                    if (clean.isNotEmpty()) {
                      onAskVuzBotHook(
                        "android_owner",
                        clean,
                        vuzGatewayInput.takeIf { it.isNotBlank() },
                        vuzSecretInput.takeIf { it.isNotBlank() },
                      )
                      vuzChatInput = ""
                    }
                  },
                  enabled = !botBusy && vuzChatInput.isNotBlank(),
                  modifier = Modifier.heightIn(min = 48.dp).testTag("vuzbot_chat_send_btn"),
                ) {
                  Icon(Icons.AutoMirrored.Filled.Send, contentDescription = VuzStrings.t(language, "Gửi tới VuzBot", "Send to VuzBot"))
                }
              }
            }
          }

          item {
            val generatedConfigJson = remember(cfgPort, cfgProvider, cfgEnableTelegram, cfgEnableTools) {
              val portNum = cfgPort.toIntOrNull()?.coerceIn(1024, 65535) ?: 8790
              val root = JSONObject().apply {
                put("version", "1.2.0")
                put("llm", JSONObject().apply {
                  put("provider", cfgProvider)
                  put("api_key_env", "VUZBOT_LLM_API_KEY")
                })
                put("webhook", JSONObject().apply {
                  put("host", "127.0.0.1")
                  put("port", portNum)
                  put("secret_env", "VUZBOT_HMAC_SECRET")
                  put("max_skew_sec", 300)
                })
                put("telegram", JSONObject().apply {
                  put("enabled", cfgEnableTelegram)
                  put("bot_token_env", "VUZBOT_TG_TOKEN")
                })
                put("tools", JSONObject().apply {
                  put("enabled", cfgEnableTools)
                  put("commands", JSONArray(listOf("vuz_status", "net_probe", "sys_watchdog", "hash_vault", "lt_ultra")))
                })
              }
              root.toString(2)
            }

            CyberCard(accentColor = SurfaceBorder) {
              Text(stringResource(R.string.vuzbot_config_builder_title), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              Spacer(Modifier.height(6.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                  value = cfgPort,
                  onValueChange = { cfgPort = it.filter { ch -> ch.isDigit() }.take(5) },
                  label = { Text("Webhook Port") },
                  singleLine = true,
                  modifier = Modifier.weight(1f).testTag("vuzbot_cfg_port_input"),
                )
                OutlinedTextField(
                  value = cfgProvider,
                  onValueChange = { cfgProvider = it.trim() },
                  label = { Text("LLM Provider") },
                  singleLine = true,
                  modifier = Modifier.weight(1f),
                )
              }
              Spacer(Modifier.height(4.dp))
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Checkbox(checked = cfgEnableTelegram, onCheckedChange = { cfgEnableTelegram = it })
                  Text("Telegram", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Checkbox(checked = cfgEnableTools, onCheckedChange = { cfgEnableTools = it })
                  Text("Safe Tools", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                }
              }
              Surface(color = SurfaceElevated, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                  text = generatedConfigJson,
                  style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                  color = NeonCyan,
                  modifier = Modifier.padding(10.dp),
                )
              }
              Spacer(Modifier.height(8.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                  onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("vuzbot_config.json", generatedConfigJson))
                    vuzBotTermuxStatus = VuzStrings.t(language, "Đã sao chép config.json vào Clipboard.", "Copied config.json to clipboard.")
                  },
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuzbot_copy_config_btn"),
                ) {
                  Text(VuzStrings.t(language, "Chép config.json", "Copy config.json"), maxLines = 1)
                }
                OutlinedButton(
                  onClick = {
                    runCatching {
                      val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_SUBJECT, "vuzbot config.json")
                        putExtra(Intent.EXTRA_TEXT, generatedConfigJson)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                      }
                      context.startActivity(Intent.createChooser(intent, "vuzbot config.json"))
                    }
                  },
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuzbot_share_config_btn"),
                ) {
                  Text(VuzStrings.t(language, "Chia sẻ", "Share"), maxLines = 1)
                }
              }

              if (DistributionPolicy.allowTermuxBridge) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = SurfaceBorder)
                Text(stringResource(R.string.vuzbot_termux_actions_title), style = MaterialTheme.typography.labelLarge, color = NeonCyan)
                Spacer(Modifier.height(6.dp))
                Button(
                  onClick = {
                    val (_, msg) = PrivilegeAndTermuxBridge.dispatchVerifiedVuzBotUpdate(context, onAuditBridge)
                    vuzBotTermuxStatus = msg
                  },
                  modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("vuzbot_termux_update_btn"),
                ) {
                  Icon(Icons.Filled.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(8.dp))
                  Text(VuzStrings.t(language, "Cập nhật VuzBot (SHA-256)", "Update VuzBot (SHA-256)"))
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                  listOf(
                    Triple("Init", "--bot-init", "vuzbot_termux_init_btn"),
                    Triple("Start", "--bot-start", "vuzbot_termux_start_btn"),
                    Triple("Stop", "--bot-stop", "vuzbot_termux_stop_btn"),
                  ).forEach { (label, flag, tag) ->
                    FilledTonalButton(
                      onClick = {
                        netScope.launch {
                          val (ok, msg) = PrivilegeAndTermuxBridge.launchTermuxCommand(
                            context = context,
                            executablePath = "/data/data/com.termux/files/usr/bin/bash",
                            arguments = arrayOf("-lc", "vuz $flag"),
                            background = true,
                          )
                          onAuditBridge("vuzbot_termux", "vuz $flag ok=$ok", if (ok) "INFO" else "WARN")
                          vuzBotTermuxStatus = msg
                        }
                      },
                      modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(tag),
                    ) {
                      Text(label, maxLines = 1)
                    }
                  }
                }
              }

              vuzBotTermuxStatus?.let { msg ->
                Spacer(Modifier.height(8.dp))
                Text(msg, style = MaterialTheme.typography.bodySmall, color = NeonCyan)
              }
            }
          }
        }

        OnlineSubTab.SERVER_KEYS -> {
          item {
            LocalServerPanel(
              language = language,
              onUseForLoadTest = { activeSubTab = OnlineSubTab.LOADTEST_PY },
            )
          }
          item {
            ApiKeyVaultPanel(
              language = language,
              onAuditAction = onAuditBridge,
            )
          }
        }

        OnlineSubTab.LOADTEST_PY -> {
          item {
            LoadTestUltraPanel(
              language = language,
              onPushToVuzBot = { summary -> onSendVuzBotNotify(summary, null, null) },
            )
          }
          item {
            PyToolsHubPanel(
              language = language,
              settings = settings,
              onAuditAction = onAuditBridge,
            )
          }
        }

        OnlineSubTab.ULTRA_LAB -> {
          ultraLabItems(language = language, settings = settings)
        }
      }
    }
  }
}
