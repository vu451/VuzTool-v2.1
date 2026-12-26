package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AppLanguage
import com.example.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun ThemeStudioSection(
  language: AppLanguage,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val styleFlow = remember(context) { NextGenStyleStore.flow(context) }
  val styleState by styleFlow.collectAsStateWithLifecycle(initialValue = NextGenStyleState())
  val activeStyle = styleState.style
  val custom = styleState.customHybrid
  val tokens = LocalVuzStyle.current
  val vuzColors = LocalVuzColors.current

  Column(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f),
      ) {
        Icon(
          imageVector = Icons.Filled.Palette,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = VuzStrings.t(language, "Phong cách Next-Gen (6 kiểu)", "Next-Gen Styles (6 presets)"),
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
      TextButton(
        onClick = { scope.launch { NextGenStyleStore.resetToDefault(context) } },
        modifier = Modifier.heightIn(min = 48.dp).testTag("theme_studio_reset_button"),
      ) {
        Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Mặc định", "Reset"))
      }
    }

    Text(
      text = VuzStrings.t(language, activeStyle.subtitleVi, activeStyle.subtitleEn),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))

    // 6-Style Horizontal Selector (instant zero-restart switch)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      VuzDesignStyle.entries.forEach { style ->
        val selected = activeStyle == style
        FilterChip(
          selected = selected,
          onClick = { scope.launch { NextGenStyleStore.setStyle(context, style) } },
          label = {
            Text(
              text = VuzStrings.t(language, style.labelVi, style.labelEn),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("style_chip_${style.code}"),
        )
      }
    }

    Spacer(Modifier.height(8.dp))

    // UI Density Toggle (Compact / Comfortable — 4dp scale)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = VuzStrings.t(language, "Mật độ:", "Density:"),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      UiDensity.entries.forEach { d ->
        FilterChip(
          selected = styleState.density == d,
          onClick = { scope.launch { NextGenStyleStore.setDensity(context, d) } },
          label = { Text(VuzStrings.t(language, d.labelVi, d.labelEn), maxLines = 1) },
          modifier = Modifier.heightIn(min = 48.dp).testTag("density_chip_${d.code}"),
        )
      }
    }

    Spacer(Modifier.height(8.dp))

    // Live Preview Card reflecting active style tokens instantly
    val previewShape = RoundedCornerShape(tokens.cornerRadiusDp.dp)
    val previewBorderBrush = Brush.verticalGradient(
      listOf(
        MaterialTheme.colorScheme.primary.copy(alpha = tokens.borderAlpha.coerceIn(0.18f, 0.9f)),
        MaterialTheme.colorScheme.outline.copy(alpha = 0.75f),
      ),
    )
    Surface(
      shape = previewShape,
      color = MaterialTheme.colorScheme.surfaceVariant,
      border = BorderStroke(tokens.cardBorderWidthDp.dp, previewBorderBrush),
      tonalElevation = tokens.tonalElevationDp.dp,
      modifier = Modifier.fillMaxWidth().testTag("theme_studio_live_preview"),
    ) {
      Column(
        modifier = Modifier
          .background(
            Brush.verticalGradient(
              listOf(
                Color.White.copy(alpha = if (vuzColors.isDark) tokens.glassHighlightAlpha else 0f),
                Color.Transparent,
              ),
            ),
          )
          .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = VuzStrings.t(language, "Xem trước trực tiếp", "Live Preview"),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "${tokens.cornerRadiusDp}dp · ${if (tokens.useMonospace) "MONO" else "SANS"}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          NeonBadge("OK", vuzColors.success)
          NeonBadge("WARN", vuzColors.warning)
          NeonBadge("ERR", vuzColors.danger)
        }
        Text(
          text = "$ vuz doctor --fix  # 127.0.0.1:7979",
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
          color = MaterialTheme.colorScheme.primary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    // Custom Hybrid Controls (Style F)
    AnimatedVisibility(visible = activeStyle == VuzDesignStyle.CUSTOM_HYBRID) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 12.dp)
          .testTag("theme_studio_custom_controls"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = VuzStrings.t(language, "Màu nhấn (Accent)", "Accent Color"),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          HybridAccentPresets.forEach { preset ->
            val selected = custom.accentId == preset.id
            Box(
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(40.dp)
                .clip(CircleShape)
                .background(preset.primary)
                .border(
                  width = if (selected) 2.5.dp else 1.dp,
                  color = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                  shape = CircleShape,
                )
                .clickable(role = Role.RadioButton) {
                  scope.launch {
                    NextGenStyleStore.updateCustomHybrid(context, custom.copy(accentId = preset.id))
                  }
                }
                .testTag("custom_accent_${preset.id}"),
              contentAlignment = Alignment.Center,
            ) {
              if (selected) {
                Icon(
                  imageVector = Icons.Filled.Check,
                  contentDescription = preset.label,
                  tint = preset.onPrimary,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }

        Column {
          Text(
            text = VuzStrings.t(
              language,
              "Bo góc thẻ: ${custom.cornerRadiusDp}dp",
              "Corner radius: ${custom.cornerRadiusDp}dp",
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Slider(
            value = custom.cornerRadiusDp.toFloat(),
            onValueChange = { v ->
              scope.launch {
                NextGenStyleStore.updateCustomHybrid(context, custom.copy(cornerRadiusDp = v.toInt()))
              }
            },
            valueRange = 4f..28f,
            modifier = Modifier.testTag("custom_corner_slider"),
          )
        }

        Column {
          Text(
            text = VuzStrings.t(
              language,
              "Độ kính nổi: ${(custom.glassAlpha * 100).toInt()}%",
              "Glass highlight: ${(custom.glassAlpha * 100).toInt()}%",
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Slider(
            value = custom.glassAlpha,
            onValueChange = { v ->
              scope.launch {
                NextGenStyleStore.updateCustomHybrid(context, custom.copy(glassAlpha = v))
              }
            },
            valueRange = 0f..0.18f,
            modifier = Modifier.testTag("custom_glass_slider"),
          )
        }

        Column {
          Text(
            text = VuzStrings.t(
              language,
              "Cường độ viền sáng: ${(custom.borderAlpha * 100).toInt()}%",
              "Border glow: ${(custom.borderAlpha * 100).toInt()}%",
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Slider(
            value = custom.borderAlpha,
            onValueChange = { v ->
              scope.launch {
                NextGenStyleStore.updateCustomHybrid(context, custom.copy(borderAlpha = v))
              }
            },
            valueRange = 0.10f..0.90f,
            modifier = Modifier.testTag("custom_border_slider"),
          )
        }

        Text(
          text = VuzStrings.t(language, "Cường độ hiệu ứng", "Animation Intensity"),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          AnimationIntensity.entries.forEach { intensity ->
            FilterChip(
              selected = custom.animIntensity == intensity,
              onClick = {
                scope.launch {
                  NextGenStyleStore.updateCustomHybrid(context, custom.copy(animIntensity = intensity))
                }
              },
              label = { Text(VuzStrings.t(language, intensity.labelVi, intensity.labelEn), maxLines = 1) },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("custom_anim_${intensity.code}"),
            )
          }
        }
      }
    }
  }
}
