package com.example.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
      painter = painterResource(id = R.drawable.vuz_tool_icon),
      contentDescription = "Vuz Tool Logo",
      contentScale = ContentScale.Crop,
      modifier = Modifier
        .size(38.dp)
        .clip(RoundedCornerShape(10.dp))
        .border(1.dp, SurfaceBorder, RoundedCornerShape(10.dp)),
    )
    Column {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          text = "VUZ TOOL",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
        )
        NeonBadge(text = "v2.0", color = NeonCyan)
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
  OutlinedButton(
    onClick = onToggle,
    modifier = modifier
      .heightIn(min = 48.dp)
      .testTag("language_toggle_button"),
    border = BorderStroke(1.dp, SurfaceBorder),
    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
  ) {
    Icon(
      imageVector = Icons.Filled.Translate,
      contentDescription = "Switch Language",
      tint = NeonCyan,
      modifier = Modifier.size(16.dp),
    )
    Spacer(Modifier.width(5.dp))
    Text(
      text = language.label,
      style = MaterialTheme.typography.labelMedium,
      color = TextPrimary,
    )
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
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, accentColor.copy(alpha = if (accentColor == SurfaceBorder) 0.7f else 0.3f)),
    tonalElevation = 1.dp,
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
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
    color = color.copy(alpha = 0.12f),
    shape = RoundedCornerShape(6.dp),
    border = BorderStroke(1.dp, color.copy(alpha = 0.28f)),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = color,
      modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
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
    shape = RoundedCornerShape(12.dp),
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
