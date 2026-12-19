package com.example.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.data.model.AppLanguage
import com.example.tools.VuzEmbeddedLocalServer
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.components.PulsingStatusDot
import com.example.ui.theme.*
import kotlinx.coroutines.delay

@Composable
fun LocalServerPanel(
  language: AppLanguage,
  onUseForLoadTest: (String) -> Unit = {},
) {
  val context = LocalContext.current
  val snap by VuzEmbeddedLocalServer.state.collectAsStateWithLifecycle()
  var revealToken by remember { mutableStateOf(false) }
  var statusNote by remember { mutableStateOf<String?>(null) }

  // Keep uptime ticking smoothly while running
  LaunchedEffect(snap.running) {
    if (!snap.running) revealToken = false
    while (snap.running) {
      delay(1500L)
      VuzEmbeddedLocalServer.refreshSnapshot()
    }
  }

  // Auto re-mask session token after 30s
  LaunchedEffect(revealToken) {
    if (revealToken) {
      delay(30_000L)
      revealToken = false
    }
  }

  fun copyText(label: String, text: String, sensitive: Boolean = false) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, text)
    if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      clip.description.extras = PersistableBundle().apply {
        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
      }
    }
    cm.setPrimaryClip(clip)
    statusNote = VuzStrings.t(language, "Đã sao chép $label.", "Copied $label.")
  }

  CyberCard(accentColor = if (snap.running) EmeraldSuccess else NeonCyan) {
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
        PulsingStatusDot(online = snap.running)
        Column {
          Text(
            VuzStrings.t(language, "Local Server Nội Bộ (Trong App)", "Built-in Local Server (In-App)"),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
          )
          Text(
            VuzStrings.t(
              language,
              "Không cần tải ZIP hay Termux • Chỉ chế độ User (không có Admin).",
              "No ZIP or Termux required • User-only mode (zero admin routes).",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
        }
      }
      NeonBadge(if (snap.running) "LIVE" else "OFF", if (snap.running) EmeraldSuccess else AmberWarning)
    }

    Spacer(Modifier.height(10.dp))

    // Start / Stop & Open Portal buttons
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      if (!snap.running) {
        Button(
          onClick = {
            val res = VuzEmbeddedLocalServer.start(versionName = BuildConfig.VERSION_NAME)
            statusNote = res.fold(
              onSuccess = { VuzStrings.t(language, "Đã bật Local Server tại ${it.baseUrl}", "Local Server live at ${it.baseUrl}") },
              onFailure = { VuzStrings.t(language, "Không thể bật server: ${it.message}", "Failed to start: ${it.message}") },
            )
          },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("local_server_start_btn"),
        ) {
          Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(VuzStrings.t(language, "Bật Local Server", "Start Server"), maxLines = 1)
        }
      } else {
        Button(
          onClick = {
            VuzEmbeddedLocalServer.stop()
            statusNote = VuzStrings.t(language, "Đã tắt Local Server.", "Local Server stopped.")
          },
          colors = ButtonDefaults.buttonColors(containerColor = RoseDanger, contentColor = TextPrimary),
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("local_server_stop_btn"),
        ) {
          Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(VuzStrings.t(language, "Tắt Server", "Stop Server"), maxLines = 1)
        }
        OutlinedButton(
          onClick = {
            runCatching {
              val intent = Intent(Intent.ACTION_VIEW, Uri.parse(snap.baseUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
              context.startActivity(intent)
            }
          },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("local_server_open_browser_btn"),
        ) {
          Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(VuzStrings.t(language, "Mở Web", "Open Web"), maxLines = 1)
        }
      }
    }

    if (snap.running) {
      Spacer(Modifier.height(10.dp))
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              snap.baseUrl,
              style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
              color = NeonCyan,
              modifier = Modifier.weight(1f),
            )
            IconButton(
              onClick = { copyText("URL", snap.baseUrl) },
              modifier = Modifier.testTag("local_server_copy_url_btn"),
            ) {
              Icon(Icons.Filled.ContentCopy, contentDescription = VuzStrings.t(language, "Chép URL", "Copy URL"), tint = NeonCyan, modifier = Modifier.size(18.dp))
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            MetricMiniBox(VuzStrings.t(language, "Hits", "Hits"), "${snap.totalRequests}", NeonCyan, Modifier.weight(1f))
            MetricMiniBox("RPS", "${snap.currentRps}", EmeraldSuccess, Modifier.weight(1f))
            MetricMiniBox(VuzStrings.t(language, "TB ms", "Avg ms"), "%.1f".format(snap.avgLatencyMs), ElectricPurple, Modifier.weight(1f))
            MetricMiniBox(VuzStrings.t(language, "Uptime", "Uptime"), "${snap.uptimeSeconds}s", AmberWarning, Modifier.weight(1f))
          }

          if (snap.rpsHistory.isNotEmpty()) {
            val samples = snap.rpsHistory
            val maxV = (samples.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
            Canvas(
              modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .background(SurfaceDark, RoundedCornerShape(6.dp))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
              val path = Path()
              samples.forEachIndexed { idx, value ->
                val x = if (samples.size <= 1) size.width else (idx.toFloat() / (samples.size - 1)) * size.width
                val y = size.height - ((value.toFloat() / maxV) * size.height)
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                drawCircle(color = EmeraldSuccess, radius = 2.5.dp.toPx(), center = Offset(x, y))
              }
              drawPath(path = path, color = NeonCyan, style = Stroke(width = 2.dp.toPx()))
            }
          }

          // Masked Session Token row
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            val tokenDisplay = if (revealToken) snap.sessionToken else "Token: ${snap.sessionToken.take(4)}••••••••${snap.sessionToken.takeLast(4)}"
            Text(
              tokenDisplay,
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
              color = TextSecondary,
              modifier = Modifier.weight(1f),
            )
            IconButton(
              onClick = { revealToken = !revealToken },
              modifier = Modifier.testTag("local_server_toggle_token_btn"),
            ) {
              Icon(
                if (revealToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                contentDescription = VuzStrings.t(language, "Ẩn/hiện Token", "Toggle Token"),
                tint = TextSecondary,
                modifier = Modifier.size(18.dp),
              )
            }
            IconButton(
              onClick = { copyText("Session Token", snap.sessionToken, sensitive = true) },
              modifier = Modifier.testTag("local_server_copy_token_btn"),
            ) {
              Icon(Icons.Filled.Key, contentDescription = VuzStrings.t(language, "Chép Token", "Copy Token"), tint = AmberWarning, modifier = Modifier.size(18.dp))
            }
          }

          OutlinedButton(
            onClick = { onUseForLoadTest("${snap.baseUrl}/api/health") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("local_server_test_load_btn"),
          ) {
            Icon(Icons.Filled.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Đem sang Load Test ngay (/api/health)", "Send to Load Test (/api/health)"), maxLines = 1)
          }
        }
      }
    }

    statusNote?.let { note ->
      Spacer(Modifier.height(6.dp))
      Text(note, style = MaterialTheme.typography.bodySmall, color = NeonCyan)
    }
  }
}

@Composable
private fun MetricMiniBox(label: String, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
  Surface(
    color = SurfaceDark,
    shape = RoundedCornerShape(8.dp),
    modifier = modifier,
  ) {
    Column(modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      Text(value, style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace), color = color, fontWeight = FontWeight.Bold)
      Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    }
  }
}
