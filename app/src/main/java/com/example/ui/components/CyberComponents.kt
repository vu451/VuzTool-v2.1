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
      contentDescription = "Kim Vũ Emblem",
      contentScale = ContentScale.Crop,
      modifier = Modifier
        .size(38.dp)
        .clip(RoundedCornerShape(11.dp))
        .border(1.dp, ElectricPurple.copy(alpha = 0.65f), RoundedCornerShape(11.dp)),
    )
    Column {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          text = "KIM VŨ",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
        )
        NeonBadge(text = "v${com.example.BuildConfig.VERSION_NAME}", color = NeonCyan)
      }
      if (!subtitle.isNullOrBlank()) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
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
  val color = if (online) EmeraldSuccess else AmberWarning
  val transition = rememberInfiniteTransition(label = "status_pulse")
  val pulseAlpha by transition.animateFloat(
    initialValue = 0.45f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
      animation = tween(1100, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "dot_alpha",
  )
  Box(
    modifier = modifier
      .size(8.dp)
      .alpha(if (online) pulseAlpha else 0.9f)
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
      .heightIn(min = 42.dp)
      .testTag("language_toggle_button"),
    shape = RoundedCornerShape(50),
    color = SurfaceElevated,
    border = BorderStroke(1.dp, SurfaceBorder),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Icon(
        imageVector = Icons.Filled.Translate,
        contentDescription = "Switch Language",
        tint = NeonCyan,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = language.label,
        style = MaterialTheme.typography.labelMedium,
        color = TextPrimary,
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
    Brush.horizontalGradient(listOf(ElectricPurple, ElectricPurpleDim.copy(alpha = 0.95f), NeonCyanDim))
  } else {
    Brush.horizontalGradient(listOf(SurfaceElevated, SurfaceElevated))
  }
  Surface(
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = 54.dp)
      .clip(pillShape)
      .background(brush)
      .clickable(enabled = enabled && !isLoading, onClick = onClick),
    color = Color.Transparent,
    shape = pillShape,
    border = BorderStroke(1.dp, if (enabled) NeonCyan.copy(alpha = 0.45f) else SurfaceBorder),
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
            tint = TextPrimary,
            modifier = Modifier.size(20.dp),
          )
        }
        Text(
          text = text,
          style = MaterialTheme.typography.titleSmall,
          color = if (enabled) TextPrimary else TextMuted,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Surface(
        shape = CircleShape,
        color = TextPrimary,
        modifier = Modifier.size(38.dp),
      ) {
        Box(contentAlignment = Alignment.Center) {
          if (isLoading) {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              strokeWidth = 2.dp,
              color = ElectricPurpleDim,
            )
          } else {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowForward,
              contentDescription = null,
              tint = ObsidianBg,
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
  Surface(
    onClick = onClick,
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(22.dp),
    color = SurfaceDark,
    border = BorderStroke(1.dp, ElectricPurple.copy(alpha = 0.4f)),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        NeonBadge(text = badge, color = ElectricPurple)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(actionLabel, style = MaterialTheme.typography.labelMedium, color = NeonCyan, fontWeight = FontWeight.SemiBold)
          Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(15.dp))
        }
      }
      Spacer(Modifier.height(12.dp))
      Surface(
        color = VioletDeep.copy(alpha = 0.65f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, SurfaceBorder),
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
              brush = Brush.horizontalGradient(listOf(ElectricPurple, NeonCyan, ElectricPurple)),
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
            Surface(shape = CircleShape, color = SurfaceElevated, border = BorderStroke(1.dp, SurfaceBorder), modifier = Modifier.size(40.dp)) {
              Box(contentAlignment = Alignment.Center) {
                Icon(leftIcon, contentDescription = null, tint = ElectricPurple, modifier = Modifier.size(20.dp))
              }
            }
            Surface(shape = CircleShape, color = NeonCyan.copy(alpha = 0.16f), border = BorderStroke(1.5.dp, NeonCyan), modifier = Modifier.size(50.dp)) {
              Box(contentAlignment = Alignment.Center) {
                Icon(centerIcon, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(26.dp))
              }
            }
            Surface(shape = CircleShape, color = SurfaceElevated, border = BorderStroke(1.dp, SurfaceBorder), modifier = Modifier.size(40.dp)) {
              Box(contentAlignment = Alignment.Center) {
                Icon(rightIcon, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(20.dp))
              }
            }
          }
        }
      }
      Spacer(Modifier.height(12.dp))
      Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
      Spacer(Modifier.height(2.dp))
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
  }
}

@Composable
fun CyberCard(
  modifier: Modifier = Modifier,
  accentColor: Color = SurfaceBorder,
  content: @Composable ColumnScope.() -> Unit,
) {
  Surface(
    modifier = modifier
      .fillMaxWidth()
      .animateContentSize(animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)),
    color = SurfaceDark,
    shape = RoundedCornerShape(20.dp),
    border = BorderStroke(1.dp, accentColor.copy(alpha = if (accentColor == SurfaceBorder) 0.72f else 0.36f)),
    tonalElevation = 1.dp,
  ) {
    Column(
      modifier = Modifier.padding(15.dp),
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
  Surface(
    modifier = modifier,
    color = color.copy(alpha = 0.14f),
    shape = RoundedCornerShape(50),
    border = BorderStroke(1.dp, color.copy(alpha = 0.34f)),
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
  val color = when (risk) {
    RiskLevel.SAFE -> EmeraldSuccess
    RiskLevel.LOW -> NeonCyan
    RiskLevel.MEDIUM -> AmberWarning
    RiskLevel.HIGH, RiskLevel.CRITICAL -> RoseDanger
  }
  val label = if (lang == AppLanguage.VI) risk.labelVi else risk.labelEn
  NeonBadge(text = label, color = color)
}

@Composable
fun CyberBarChart(
  title: String,
  entries: List<Pair<String, Int>>,
  modifier: Modifier = Modifier,
  barColor: Color = NeonCyan,
) {
  var revealed by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) { revealed = true }
  val animProgress by animateFloatAsState(
    targetValue = if (revealed) 1f else 0f,
    animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessLow),
    label = "bar_chart_reveal",
  )

  CyberCard(modifier = modifier, accentColor = SurfaceBorder) {
    Text(text = title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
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
          brush = Brush.verticalGradient(listOf(barColor, ElectricPurple)),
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
          Text(text = "$value", style = MaterialTheme.typography.labelSmall, color = barColor)
          Text(
            text = label.take(7),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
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
  Surface(
    modifier = modifier
      .fillMaxWidth()
      .animateContentSize(animationSpec = spring(dampingRatio = 0.85f)),
    color = ObsidianBg,
    shape = RoundedCornerShape(14.dp),
    border = BorderStroke(1.dp, SurfaceBorder),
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
              color = TextSecondary,
              modifier = Modifier.weight(0.42f),
            )
            Text(
              text = v,
              style = MaterialTheme.typography.labelSmall,
              color = TextPrimary,
              modifier = Modifier.weight(0.58f),
            )
          }
          HorizontalDivider(color = SurfaceBorder.copy(alpha = 0.4f))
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
  val inf = rememberInfiniteTransition(label = "gear_v_pulse")
  val glowAlpha by inf.animateFloat(
    initialValue = 0.35f,
    targetValue = 0.85f,
    animationSpec = infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
    label = "glow_alpha",
  )
  Box(
    modifier = modifier
      .size(88.dp)
      .clip(RoundedCornerShape(22.dp))
      .border(2.dp, NeonCyan.copy(alpha = glowAlpha), RoundedCornerShape(22.dp)),
    contentAlignment = Alignment.Center,
  ) {
    Image(
      painter = painterResource(id = R.drawable.vuz_gear_v_emblem_1796297154308),
      contentDescription = "Kim Vũ Gear+V Emblem",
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
  lineColor: Color = NeonCyan,
) {
  CyberCard(modifier = modifier, accentColor = SurfaceBorder) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(title, style = MaterialTheme.typography.labelMedium, color = TextPrimary)
      val latest = values.lastOrNull() ?: 0f
      NeonBadge(text = "${"%.1f".format(latest)}$unit", color = lineColor)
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
          color = lineColor,
          start = pts[i],
          end = pts[i + 1],
          strokeWidth = 3f,
        )
      }
    }
  }
}
