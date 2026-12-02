package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.SystemSettingsState
import com.example.data.model.AppLanguage
import com.example.data.remote.NetworkStatus
import com.example.tools.OnlineSpeedAndWebTools
import com.example.tools.SpeedTestResult
import com.example.ui.ToolRunUiState
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.TerminalOutputBox
import com.example.ui.theme.*

@Composable
fun OnlineCenterScreen(
  language: AppLanguage,
  networkStatus: NetworkStatus,
  settings: SystemSettingsState,
  speedTestRunning: Boolean,
  speedTestResult: SpeedTestResult?,
  toolRunState: ToolRunUiState,
  onRunSpeedTest: () -> Unit,
  onRunNetworkTool: (String, Map<String, String>) -> Unit,
) {
  val context = LocalContext.current
  var hostInput by remember { mutableStateOf("cloudflare.com") }
  var urlInput by remember { mutableStateOf("https://example.com/?utm_source=social&fbclid=demo123") }
  val cleanedUrl = remember(urlInput) { OnlineSpeedAndWebTools.sanitizeTrackingUrl(urlInput) }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(vertical = 12.dp),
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
            Text(
              text = if (networkStatus.isOnline) networkStatus.transportLabel else VuzStrings.t(language, "Ngoại tuyến", "Offline"),
              style = MaterialTheme.typography.titleMedium,
              color = TextPrimary,
            )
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
        }

        if (toolRunState.runningToolId != null) {
          Spacer(Modifier.height(10.dp))
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonCyan)
        }
        AnimatedVisibility(
          visible = toolRunState.lastResult != null,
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
}
