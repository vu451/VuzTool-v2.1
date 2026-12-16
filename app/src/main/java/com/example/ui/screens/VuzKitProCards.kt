package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AppLanguage
import com.example.tools.NineRouterDiagnosticReport
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*

@Composable
internal fun NineRouterDiagnosticCard(
  language: AppLanguage,
  report: NineRouterDiagnosticReport?,
  testing: Boolean,
  apiKeyHint: String,
  onApiKeyHintChange: (String) -> Unit,
  onRunEndpointTest: () -> Unit,
  onAutoDetectKey: () -> Unit,
) {
  CyberCard(accentColor = ElectricPurple.copy(alpha = 0.7f)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          VuzStrings.t(language, "Chẩn đoán 9Router (4 Endpoint)", "9Router 4-Endpoint Diagnostic"),
          style = MaterialTheme.typography.titleSmall,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
        )
        Text(
          VuzStrings.t(
            language,
            "Kiểm tra OpenAI /v1/models, /v1/chat/completions, Claude /v1/messages & Gemini.",
            "Probes OpenAI models/chat, Claude messages & Gemini generateContent.",
          ),
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
        )
      }
      if (report != null) {
        NeonBadge(
          text = if (report.ok) "4/4 OK" else "CHECK",
          color = if (report.ok) EmeraldSuccess else AmberWarning,
        )
      }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
      value = apiKeyHint,
      onValueChange = onApiKeyHintChange,
      label = { Text(VuzStrings.t(language, "ROUTER_KEY tạm để test (tùy chọn)", "Optional ROUTER_KEY for probe")) },
      singleLine = true,
      textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
      modifier = Modifier.fillMaxWidth().testTag("vuz_kit_router_key_input"),
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      Button(
        onClick = onRunEndpointTest,
        enabled = !testing,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_kit_test_endpoints_button"),
      ) {
        if (testing) {
          CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ObsidianBg)
        } else {
          Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(6.dp))
        Text(VuzStrings.t(language, "Test 4 Endpoint", "Test 4 Endpoints"), maxLines = 1)
      }
      OutlinedButton(
        onClick = onAutoDetectKey,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("vuz_kit_detect_key_button"),
      ) {
        Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Tự dò Key", "Auto-Detect Key"), maxLines = 1)
      }
    }

    if (report != null) {
      Spacer(Modifier.height(10.dp))
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        report.endpoints.forEachIndexed { idx, ep ->
          val tone = if (ep.ok) EmeraldSuccess else RoseDanger
          Surface(
            color = ObsidianBg,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, tone.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth().testTag("vuz_kit_ep_$idx"),
          ) {
            Column(modifier = Modifier.padding(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = "${if (ep.ok) "✔" else "✖"} ${ep.label}",
                  style = MaterialTheme.typography.labelMedium,
                  color = TextPrimary,
                  modifier = Modifier.weight(1f),
                )
                NeonBadge(
                  text = if (ep.statusCode > 0) "${ep.statusCode} • ${ep.latencyMs}ms" else "OFF",
                  color = tone,
                )
              }
              if (!ep.ok && ep.detail.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(ep.detail, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
              }
            }
          }
        }
        Surface(
          color = if (report.ok) EmeraldSuccess.copy(alpha = 0.12f) else AmberWarning.copy(alpha = 0.12f),
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = report.diagnosis,
            style = MaterialTheme.typography.bodySmall,
            color = if (report.ok) EmeraldSuccess else AmberWarning,
            modifier = Modifier.padding(10.dp),
          )
        }
      }
    }
  }
}

@Composable
internal fun VuzKitVxControllerCard(
  language: AppLanguage,
  onRunVxCommand: (String) -> Unit,
) {
  CyberCard(accentColor = NeonCyan.copy(alpha = 0.65f)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          VuzStrings.t(language, "Điều khiển nhanh X11 & VS Code (vx)", "Quick X11 & VS Code Controller (vx)"),
          style = MaterialTheme.typography.titleSmall,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
        )
        Text(
          VuzStrings.t(
            language,
            "Mọi lệnh đi qua Policy Engine, hộp thoại xác nhận và audit log.",
            "Every action goes through Policy Engine, user confirmation & audit log.",
          ),
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
        )
      }
      NeonBadge(text = "v${com.example.BuildConfig.VERSION_NAME}", color = NeonCyan)
    }
    Spacer(Modifier.height(10.dp))

    val rows = listOf(
      listOf(
        "vx start" to VuzStrings.t(language, "Bật XFCE", "vx start"),
        "vx dev" to VuzStrings.t(language, "Dev Mode", "vx dev"),
        "vx code" to VuzStrings.t(language, "VS Code", "vx code"),
      ),
      listOf(
        "vx vnc" to VuzStrings.t(language, "Bật VNC", "vx vnc"),
        "vx doctor" to VuzStrings.t(language, "Doctor", "vx doctor"),
        "vx stop" to VuzStrings.t(language, "Tắt X11", "vx stop"),
      ),
      listOf(
        "vx fix" to VuzStrings.t(language, "Sửa X11 Lock", "vx fix"),
        "vx fix-claude" to VuzStrings.t(language, "Sửa Claude proot", "vx fix-claude"),
      ),
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      rows.forEach { btnRow ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          btnRow.forEach { (cmd, label) ->
            OutlinedButton(
              onClick = { onRunVxCommand(cmd) },
              contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("vuz_kit_${cmd.replace(' ', '_').replace('-', '_')}_button"),
            ) {
              Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
          }
        }
      }
    }
  }
}
