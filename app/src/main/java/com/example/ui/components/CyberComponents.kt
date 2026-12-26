package com.example.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AppLanguage
import com.example.data.model.RiskLevel
import com.example.ui.theme.*

@Composable
fun VuzLogoHeader(
  modifier: Modifier = Modifier,
  subtitle: String? = null,
) {
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Image(
      painter = painterResource(id = R.drawable.vuz_gear_v_emblem_1796297154308),
      contentDescription = "Vz Tool Emblem",
      contentScale = ContentScale.Crop,
      modifier = Modifier
        .size(38.dp)
        .clip(RoundedCornerShape(11.dp))
        .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f), RoundedCornerShape(11.dp)),
    )
    Column {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          text = "VZ TOOL",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
          fontWeight = FontWeight.Bold,
        )
        NeonBadge(text = "v${com.example.BuildConfig.VERSION_NAME}", color = MaterialTheme.colorScheme.primary)
      }
      if (!subtitle.isNullOrBlank()) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
fun PulsingStatusDot(
  online: Boolean,
  modifier: Modifier = Modifier,
) {
  val vuzColors = LocalVuzColors.current
  val reduceMotion = rememberReduceMotion()
  val color = if (online) vuzColors.success else vuzColors.warning
  val pulseAlpha = if (online && !reduceMotion) {
    val transition = rememberInfiniteTransition(label = "status_pulse")
    transition.animateFloat(
      initialValue = 0.45f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(
        animation = tween(1100, easing = FastOutSlowInEasing),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "dot_alpha",
    ).value
  } else {
    0.95f
  }
  Box(
    modifier = modifier
      .size(8.dp)
      .alpha(pulseAlpha)
      .clip(CircleShape)
      .background(color),
  )
}

@Composable
fun LanguageToggleButton(
  language: AppLanguage,
  onToggle: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onToggle,
    modifier = modifier
      .heightIn(min = 48.dp)
      .testTag("language_toggle_button"),
    shape = RoundedCornerShape(50),
    color = MaterialTheme.colorScheme.surfaceVariant,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Icon(
        imageVector = Icons.Filled.Translate,
        contentDescription = VuzStrings.t(language, "Đổi ngôn ngữ", "Switch Language"),
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = language.label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.SemiBold,
      )
    }
  }
}

@Composable
fun AutonovaGradientPillButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  isLoading: Boolean = false,
  leadingIcon: ImageVector? = null,
) {
  val pillShape = RoundedCornerShape(50)
  val brush = if (enabled) {
    Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary))
  } else {
    Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surfaceVariant))
  }
  val contentTint = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
  Surface(
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = 54.dp)
      .clip(pillShape)
      .background(brush)
      .clickable(enabled = enabled && !isLoading, onClick = onClick),
    color = Color.Transparent,
    shape = pillShape,
    border = BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 18.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.weight(1f),
      ) {
        if (leadingIcon != null) {
          Icon(
            imageVector = leadingIcon,
            contentDescription = null,
            tint = contentTint,
            modifier = Modifier.size(20.dp),
          )
        }
        Text(
          text = text,
          style = MaterialTheme.typography.titleSmall,
          color = contentTint,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.size(38.dp),
      ) {
        Box(contentAlignment = Alignment.Center) {
          if (isLoading) {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.primary,
            )
          } else {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowForward,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
fun WorkflowPipelineCard(
  badge: String,
  title: String,
  subtitle: String,
  actionLabel: String,
  leftIcon: ImageVector,
  centerIcon: ImageVector,
  rightIcon: ImageVector,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val vuzColors = LocalVuzColors.current
  val primary = MaterialTheme.colorScheme.primary
  val secondary = MaterialTheme.colorScheme.secondary
  Surface(
    onClick = onClick,
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(22.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        NeonBadge(text = badge, color = secondary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(actionLabel, style = MaterialTheme.typography.labelMedium, color = primary, fontWeight = FontWeight.SemiBold)
          Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = primary, modifier = Modifier.size(15.dp))
        }
      }
      Spacer(Modifier.height(12.dp))
      Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp, horizontal = 18.dp),
          contentAlignment = Alignment.Center,
        ) {
          Canvas(modifier = Modifier.fillMaxWidth().height(2.dp)) {
            drawLine(
              brush = Brush.horizontalGradient(listOf(secondary, primary, secondary)),
              start = Offset(0f, size.height / 2f),
              end = Offset(size.width, size.height / 2f),
              strokeWidth = 2.dp.toPx(),
              pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f),
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.size(40.dp)) {
              Box(contentAlignment = Alignment.Center) {
                Icon(leftIcon, contentDescription = null, tint = secondary, modifier = Modifier.size(20.dp))
              }
            }
            Surface(shape = CircleShape, color = primary.copy(alpha = 0.16f), border = BorderStroke(1.5.dp, primary), modifier = Modifier.size(50.dp)) {
              Box(contentAlignment = Alignment.Center) {
                Icon(centerIcon, contentDescription = null, tint = primary, modifier = Modifier.size(26.dp))
              }
            }
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), modifier = Modifier.size(40.dp)) {
              Box(contentAlignment = Alignment.Center) {
                Icon(rightIcon, contentDescription = null, tint = vuzColors.success, modifier = Modifier.size(20.dp))
              }
            }
          }
        }
      }
      Spacer(Modifier.height(12.dp))
      Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
      Spacer(Modifier.height(2.dp))
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable
fun CyberCard(
  modifier: Modifier = Modifier,
  accentColor: Color = Color.Unspecified,
  content: @Composable ColumnScope.() -> Unit,
) {
  val vuzColors = LocalVuzColors.current
  val styleTokens = LocalVuzStyle.current
  val reduceMotion = rememberReduceMotion()
  val outline = MaterialTheme.colorScheme.outline
  val primary = MaterialTheme.colorScheme.primary
  val resolvedAccent = if (accentColor == Color.Unspecified || accentColor == SurfaceBorder) outline else accentColor
  val hasCustomAccent = resolvedAccent != outline
  val borderTopAlpha = if (hasCustomAccent) styleTokens.borderAlpha.coerceAtLeast(0.45f) else styleTokens.borderAlpha
  val borderBrush = if (vuzColors.isDark && !hasCustomAccent) {
    Brush.verticalGradient(
      listOf(
        primary.copy(alpha = (borderTopAlpha * 0.65f).coerceIn(0.08f, 0.7f)),
        outline.copy(alpha = (borderTopAlpha + 0.45f).coerceIn(0.35f, 0.95f)),
      ),
    )
  } else {
    Brush.verticalGradient(
      listOf(
        resolvedAccent.copy(alpha = borderTopAlpha.coerceIn(0.25f, 0.90f)),
        resolvedAccent.copy(alpha = (borderTopAlpha * 0.45f).coerceIn(0.15f, 0.60f)),
      ),
    )
  }
  val glassFill = if (vuzColors.isDark && styleTokens.glassHighlightAlpha > 0f) {
    Brush.verticalGradient(
      listOf(
        Color.White.copy(alpha = styleTokens.glassHighlightAlpha),
        Color.Transparent,
      ),
    )
  } else {
    Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
  }
  val sizingModifier = if (reduceMotion) {
    modifier.fillMaxWidth()
  } else {
    modifier
      .fillMaxWidth()
      .animateContentSize(animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
  }
  Surface(
    modifier = sizingModifier,
    color = MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(styleTokens.cornerRadiusDp.dp),
    border = BorderStroke(styleTokens.cardBorderWidthDp.dp, borderBrush),
    tonalElevation = styleTokens.tonalElevationDp.dp,
  ) {
    Column(
      modifier = Modifier
        .background(glassFill)
        .padding(styleTokens.cardPaddingDp.dp),
      content = content,
    )
  }
}

@Composable
fun NeonBadge(
  text: String,
  color: Color,
  modifier: Modifier = Modifier,
) {
  val vuzColors = LocalVuzColors.current
  val bgAlpha = if (vuzColors.isDark) 0.14f else 0.12f
  val borderAlpha = if (vuzColors.isDark) 0.36f else 0.40f
  Surface(
    modifier = modifier.semantics(mergeDescendants = true) {},
    color = color.copy(alpha = bgAlpha),
    shape = RoundedCornerShape(50),
    border = BorderStroke(1.dp, color.copy(alpha = borderAlpha)),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = color,
      fontWeight = FontWeight.SemiBold,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
fun RiskBadge(risk: RiskLevel, lang: AppLanguage) {
  val vuzColors = LocalVuzColors.current
  val color = when (risk) {
    RiskLevel.SAFE -> vuzColors.success
    RiskLevel.LOW -> MaterialTheme.colorScheme.primary
    RiskLevel.MEDIUM -> vuzColors.warning
    RiskLevel.HIGH, RiskLevel.CRITICAL -> vuzColors.danger
  }
  val label = if (lang == AppLanguage.VI) risk.labelVi else risk.labelEn
  NeonBadge(text = label, color = color)
}

@Composable
fun CyberBarChart(
  title: String,
  entries: List<Pair<String, Int>>,
  modifier: Modifier = Modifier,
  barColor: Color = Color.Unspecified,
) {
  var revealed by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) { revealed = true }
  val animProgress by animateFloatAsState(
    targetValue = if (revealed) 1f else 0f,
    animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessLow),
    label = "bar_chart_reveal",
  )
  val resolvedBarColor = if (barColor == Color.Unspecified) MaterialTheme.colorScheme.primary else barColor
  val secondaryColor = MaterialTheme.colorScheme.secondary

  CyberCard(modifier = modifier) {
    Text(text = title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    Spacer(Modifier.height(10.dp))
    val maxVal = (entries.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)
    Canvas(
      modifier = Modifier
        .fillMaxWidth()
        .height(104.dp),
    ) {
      if (entries.isEmpty()) return@Canvas
      val count = entries.size
      val spacing = 12.dp.toPx()
      val barWidth = ((size.width - spacing * (count + 1)) / count).coerceAtLeast(8f)
      entries.forEachIndexed { idx, (_, value) ->
        val ratio = (value.toFloat() / maxVal.toFloat()) * animProgress
        val barH = (size.height * ratio).coerceAtLeast(6f)
        val x = spacing + idx * (barWidth + spacing)
        val y = size.height - barH
        drawRoundRect(
          brush = Brush.verticalGradient(listOf(resolvedBarColor, secondaryColor)),
          topLeft = Offset(x, y),
          size = Size(barWidth, barH),
          cornerRadius = CornerRadius(6f, 6f),
        )
      }
    }
    Spacer(Modifier.height(8.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
      entries.forEach { (label, value) ->
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text(text = "$value", style = MaterialTheme.typography.labelSmall, color = resolvedBarColor)
          Text(
            text = label.take(7),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
fun TerminalOutputBox(
  title: String,
  lines: List<Pair<String, String>>,
  rawOutput: String,
  modifier: Modifier = Modifier,
) {
  val vuzColors = LocalVuzColors.current
  Surface(
    modifier = modifier
      .fillMaxWidth()
      .animateContentSize(animationSpec = spring(dampingRatio = 0.85f)),
    color = vuzColors.terminalBg,
    shape = RoundedCornerShape(14.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(VuzRed))
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(AmberWarning))
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(EmeraldSuccess))
        Spacer(Modifier.width(4.dp))
        Text(text = title, style = MaterialTheme.typography.labelSmall, color = NeonCyan)
      }
      if (lines.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        lines.forEach { (k, v) ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 3.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = k,
              style = MaterialTheme.typography.labelSmall,
              color = DarkTextSecondary,
              modifier = Modifier.weight(0.42f),
            )
            Text(
              text = v,
              style = MaterialTheme.typography.labelSmall,
              color = DarkTextPrimary,
              modifier = Modifier.weight(0.58f),
            )
          }
          HorizontalDivider(color = DarkBorder.copy(alpha = 0.45f))
        }
      }
      if (rawOutput.isNotBlank()) {
        Spacer(Modifier.height(10.dp))
        Text(
          text = rawOutput,
          style = MaterialTheme.typography.labelSmall,
          color = EmeraldSuccess,
        )
      }
    }
  }
}

@Composable
fun GearVAnimatedEmblem(modifier: Modifier = Modifier) {
  val reduceMotion = rememberReduceMotion()
  val glowAlpha = if (reduceMotion) {
    0.7f
  } else {
    val inf = rememberInfiniteTransition(label = "gear_v_pulse")
    inf.animateFloat(
      initialValue = 0.35f,
      targetValue = 0.85f,
      animationSpec = infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
      label = "glow_alpha",
    ).value
  }
  Box(
    modifier = modifier
      .size(88.dp)
      .clip(RoundedCornerShape(22.dp))
      .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = glowAlpha), RoundedCornerShape(22.dp)),
    contentAlignment = Alignment.Center,
  ) {
    Image(
      painter = painterResource(id = R.drawable.vuz_gear_v_emblem_1796297154308),
      contentDescription = "Vz Tool Gear+V Emblem",
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxSize(),
    )
  }
}

@Composable
fun TelemetrySparkline(
  title: String,
  values: List<Float>,
  unit: String,
  modifier: Modifier = Modifier,
  lineColor: Color = Color.Unspecified,
) {
  val resolvedLine = if (lineColor == Color.Unspecified) MaterialTheme.colorScheme.primary else lineColor
  CyberCard(modifier = modifier) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
      val latest = values.lastOrNull() ?: 0f
      NeonBadge(text = "${"%.1f".format(latest)}$unit", color = resolvedLine)
    }
    Spacer(Modifier.height(8.dp))
    Canvas(modifier = Modifier.fillMaxWidth().height(54.dp)) {
      if (values.size < 2) return@Canvas
      val minV = values.minOrNull() ?: 0f
      val maxV = (values.maxOrNull() ?: 1f).coerceAtLeast(minV + 1f)
      val stepX = size.width / (values.size - 1).coerceAtLeast(1)
      val pts = values.mapIndexed { idx, v ->
        val norm = (v - minV) / (maxV - minV)
        Offset(idx * stepX, size.height - norm * (size.height - 8f) - 4f)
      }
      for (i in 0 until pts.size - 1) {
        drawLine(
          color = resolvedLine,
          start = pts[i],
          end = pts[i + 1],
          strokeWidth = 3f,
        )
      }
    }
  }
}
