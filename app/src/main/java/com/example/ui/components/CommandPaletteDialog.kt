package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Note
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.model.AppLanguage

@Composable
fun CommandPaletteDialog(
  items: List<CommandPaletteItem>,
  language: AppLanguage,
  onDismiss: () -> Unit,
  onSelect: (CommandPaletteItem) -> Unit,
) {
  var query by remember { mutableStateOf("") }
  var selectedKind by remember { mutableStateOf<CommandPaletteKind?>(null) }
  val focusRequester = remember { FocusRequester() }

  val results = remember(items, query, selectedKind) {
    CommandPaletteEngine.search(items, query, selectedKind, limit = 30)
  }

  LaunchedEffect(Unit) {
    runCatching { focusRequester.requestFocus() }
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      shape = RoundedCornerShape(22.dp),
      color = MaterialTheme.colorScheme.surface,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      tonalElevation = 6.dp,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 24.dp)
        .widthIn(max = 560.dp)
        .heightIn(max = 580.dp)
        .testTag("command_palette_dialog")
        .onPreviewKeyEvent { event ->
          if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
            onDismiss()
            true
          } else if (event.type == KeyEventType.KeyDown && event.key == Key.Enter && results.isNotEmpty()) {
            onSelect(results.first())
            true
          } else {
            false
          }
        },
    ) {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          placeholder = { Text(stringResource(R.string.command_palette_hint)) },
          leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
          trailingIcon = {
            if (query.isNotEmpty()) {
              IconButton(onClick = { query = "" }) {
                Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.common_clear))
              }
            }
          },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .testTag("command_palette_input"),
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          item {
            FilterChip(
              selected = selectedKind == null,
              onClick = { selectedKind = null },
              label = { Text(stringResource(R.string.command_palette_filter_all)) },
            )
          }
          val filters = listOf(
            CommandPaletteKind.ACTION to R.string.command_palette_filter_actions,
            CommandPaletteKind.TOOL to R.string.command_palette_filter_tools,
            CommandPaletteKind.WORKFLOW to R.string.command_palette_filter_workflows,
            CommandPaletteKind.NOTE to R.string.command_palette_filter_notes,
          )
          items(filters) { (kind, strId) ->
            FilterChip(
              selected = selectedKind == kind,
              onClick = { selectedKind = if (selectedKind == kind) null else kind },
              label = { Text(stringResource(strId)) },
            )
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

        if (results.isEmpty()) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 32.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = stringResource(R.string.command_palette_empty),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        } else {
          LazyColumn(
            modifier = Modifier
              .fillMaxWidth()
              .weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            items(results, key = { it.id }) { item ->
              CommandPaletteRow(
                item = item,
                onClick = { onSelect(item) },
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CommandPaletteRow(
  item: CommandPaletteItem,
  onClick: () -> Unit,
) {
  val (icon, badgeLabel, badgeColor) = when (item.kind) {
    CommandPaletteKind.ACTION -> Triple(
      Icons.Filled.Bolt,
      stringResource(R.string.command_palette_kind_action),
      MaterialTheme.colorScheme.primary,
    )
    CommandPaletteKind.TOOL -> Triple(
      Icons.Filled.Build,
      stringResource(R.string.command_palette_kind_tool),
      MaterialTheme.colorScheme.secondary,
    )
    CommandPaletteKind.WORKFLOW -> Triple(
      Icons.Filled.AccountTree,
      stringResource(R.string.command_palette_kind_workflow),
      MaterialTheme.colorScheme.tertiary,
    )
    CommandPaletteKind.NOTE -> Triple(
      Icons.AutoMirrored.Filled.Note,
      stringResource(R.string.command_palette_kind_note),
      MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }

  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
    modifier = Modifier
      .fillMaxWidth()
      .testTag("cp_item_${item.id}"),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = badgeColor,
        modifier = Modifier.size(20.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = item.title,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = item.subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      NeonBadge(text = badgeLabel, color = badgeColor)
    }
  }
}
