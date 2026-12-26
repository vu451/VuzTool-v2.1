package com.example.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AppLanguage
import com.example.tools.AccessKeyManager
import com.example.ui.theme.LocalVuzColors
import com.example.ui.theme.VuzStrings

@Composable
fun AccessKeySettingsSection(
  language: AppLanguage,
  onOpenKeyScreen: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val keyState by AccessKeyManager.state.collectAsStateWithLifecycle()
  val vuzColors = LocalVuzColors.current

  LaunchedEffect(Unit) {
    AccessKeyManager.refresh(context)
  }

  CyberCard(
    accentColor = if (keyState.proActive) vuzColors.success else MaterialTheme.colorScheme.primary,
    modifier = modifier,
  ) {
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
        Icon(
          imageVector = Icons.Filled.VpnKey,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
        )
        Column {
          Text(
            text = VuzStrings.t(language, "Key 24h (Link4m)", "24h Access Key (Link4m)"),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = VuzStrings.t(
              language,
              "Mở app & mở tính năng nâng cao theo chu kỳ 24 giờ.",
              "Unlock app & advanced tools on a 24h rotating cycle.",
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      FilledTonalButton(
        onClick = onOpenKeyScreen,
        modifier = Modifier.heightIn(min = 48.dp).testTag("settings_open_access_key_button"),
      ) {
        Text(VuzStrings.t(language, "Quản lý", "Manage"))
      }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      NeonBadge(
        text = if (keyState.standardActive) {
          "App · ${AccessKeyManager.formatRemaining(keyState.standardRemainingMs)}"
        } else {
          VuzStrings.t(language, "Key Thường: Chưa nhập", "Std Key: None")
        },
        color = if (keyState.standardActive) vuzColors.success else vuzColors.warning,
      )
      NeonBadge(
        text = if (keyState.proActive) {
          "Pro · ${AccessKeyManager.formatRemaining(keyState.proRemainingMs)}"
        } else {
          VuzStrings.t(language, "Key Pro: Chưa nhập", "Pro Key: None")
        },
        color = if (keyState.proActive) vuzColors.success else MaterialTheme.colorScheme.secondary,
      )
    }
  }
}
