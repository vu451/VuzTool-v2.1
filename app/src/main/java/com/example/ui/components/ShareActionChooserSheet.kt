package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AppLanguage
import com.example.tools.ShareActionDispatcher
import com.example.tools.ShareSecretScanResult
import com.example.tools.SharedPayload
import com.example.ui.theme.LocalVuzColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareActionChooserSheet(
  payload: SharedPayload,
  language: AppLanguage,
  onDismiss: () -> Unit,
  onAnalyzeLog: (SharedPayload) -> Unit,
  onExplainError: (SharedPayload) -> Unit,
  onCreateNote: (SharedPayload) -> Unit,
) {
  val context = LocalContext.current
  val colors = LocalVuzColors.current
  var scanResult by remember(payload) { mutableStateOf<ShareSecretScanResult?>(null) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surface,
    modifier = Modifier.testTag("share_action_chooser_sheet"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
        .padding(bottom = 24.dp)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.share_chooser_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = stringResource(R.string.share_chooser_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        NeonBadge(
          text = payload.kind.name,
          color = MaterialTheme.colorScheme.primary,
        )
      }

      Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          if (payload.subject.isNotBlank()) {
            Text(
              text = payload.subject,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.primary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          if (payload.text.isNotBlank()) {
            Text(
              text = scanResult?.redactedPreview ?: payload.text.take(400),
              style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 6,
              overflow = TextOverflow.Ellipsis,
            )
          }
          if (payload.imageUris.isNotEmpty()) {
            NeonBadge(
              text = stringResource(R.string.share_images_count, payload.imageUris.size),
              color = MaterialTheme.colorScheme.secondary,
            )
          }
          if (payload.truncated) {
            Text(
              text = stringResource(R.string.share_payload_truncated),
              style = MaterialTheme.typography.labelSmall,
              color = colors.warning,
            )
          }
        }
      }

      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ShareActionRow(
          icon = Icons.Filled.Analytics,
          title = stringResource(R.string.share_action_analyze_log),
          subtitle = stringResource(R.string.share_action_analyze_log_desc),
          onClick = { onAnalyzeLog(payload) },
          tag = "share_act_analyze_log",
        )
        ShareActionRow(
          icon = Icons.Filled.BugReport,
          title = stringResource(R.string.share_action_explain_error),
          subtitle = stringResource(R.string.share_action_explain_error_desc),
          onClick = { onExplainError(payload) },
          tag = "share_act_explain_error",
        )
        ShareActionRow(
          icon = Icons.AutoMirrored.Filled.NoteAdd,
          title = stringResource(R.string.share_action_create_note),
          subtitle = stringResource(R.string.share_action_create_note_desc),
          onClick = { onCreateNote(payload) },
          tag = "share_act_create_note",
        )
        ShareActionRow(
          icon = Icons.Filled.Security,
          title = stringResource(R.string.share_action_scan_secrets),
          subtitle = stringResource(R.string.share_action_scan_secrets_desc),
          onClick = { scanResult = ShareActionDispatcher.scanSecrets(context, payload) },
          tag = "share_act_scan_secrets",
        )
      }

      scanResult?.let { res ->
        TerminalOutputBox(
          title = res.summary,
          lines = res.findings,
          rawOutput = if (res.hasSecrets) {
            stringResource(R.string.share_secrets_redacted_notice)
          } else {
            ""
          },
        )
      }

      TextButton(
        onClick = onDismiss,
        modifier = Modifier.align(Alignment.End),
      ) {
        Text(stringResource(R.string.common_close))
      }
    }
  }
}

@Composable
private fun ShareActionRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  onClick: () -> Unit,
  tag: String,
) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
    modifier = Modifier
      .fillMaxWidth()
      .testTag(tag),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(22.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Icon(
        imageVector = Icons.Filled.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
