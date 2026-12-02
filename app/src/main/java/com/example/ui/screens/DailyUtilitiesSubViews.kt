package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.AppLanguage
import com.example.tools.DailyMathAndUnitEngine
import com.example.tools.ReminderNotifier
import com.example.tools.UnitCategory
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import kotlinx.coroutines.delay

@Composable
fun CalculatorUtilityCard(language: AppLanguage) {
  val context = LocalContext.current
  var expression by remember { mutableStateOf("") }
  var resultText by remember { mutableStateOf("0") }
  var errorText by remember { mutableStateOf<String?>(null) }
  var useDegrees by remember { mutableStateOf(true) }
  var history by remember { mutableStateOf(listOf<Pair<String, String>>()) }

  fun evaluateNow() {
    if (expression.isBlank()) {
      resultText = "0"
      errorText = null
      return
    }
    DailyMathAndUnitEngine.evaluateExpression(expression, useDegrees).fold(
      onSuccess = { v ->
        val formatted = DailyMathAndUnitEngine.formatNumber(v)
        resultText = formatted
        errorText = null
        history = (listOf(expression to formatted) + history).take(8)
      },
      onFailure = { e ->
        errorText = e.localizedMessage ?: "Biểu thức không hợp lệ"
      },
    )
  }

  CyberCard(accentColor = SurfaceBorder) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.Calculate, contentDescription = null, tint = NeonCyan)
        Text(
          text = VuzStrings.t(language, "Máy tính", "Calculator"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
      }
      FilterChip(
        selected = useDegrees,
        onClick = { useDegrees = !useDegrees },
        label = { Text(if (useDegrees) "DEG" else "RAD") },
      )
    }

    Spacer(Modifier.height(10.dp))
    Surface(
      color = ObsidianBg,
      shape = RoundedCornerShape(12.dp),
      border = BorderStroke(1.dp, SurfaceBorder),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.End) {
        OutlinedTextField(
          value = expression,
          onValueChange = { expression = it; errorText = null },
          placeholder = { Text("2*(15+5) + sqrt(144)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("calc_expression_input"),
        )
        Spacer(Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(
            onClick = {
              val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
              cm.setPrimaryClip(ClipData.newPlainText("vuz_calc", resultText))
            },
            modifier = Modifier.size(48.dp),
          ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy result", tint = TextSecondary)
          }
          Text(
            text = "= $resultText",
            style = MaterialTheme.typography.headlineMedium,
            color = NeonCyan,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        errorText?.let {
          Text(it, style = MaterialTheme.typography.labelSmall, color = RoseDanger)
        }
      }
    }

    Spacer(Modifier.height(10.dp))
    val sciRow = listOf("sqrt(", "sin(", "cos(", "tan(", "log(", "^", "pi", "(")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      items(sciRow) { token ->
        AssistChip(
          onClick = { expression += token },
          label = { Text(token, style = MaterialTheme.typography.labelSmall) },
        )
      }
    }
    Spacer(Modifier.height(8.dp))

    val rows = listOf(
      listOf("C", "(", ")", "÷"),
      listOf("7", "8", "9", "×"),
      listOf("4", "5", "6", "-"),
      listOf("1", "2", "3", "+"),
      listOf("0", ".", "⌫", "="),
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      rows.forEach { row ->
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          row.forEach { key ->
            val isEq = key == "="
            val isOp = key in listOf("C", "⌫", "÷", "×", "-", "+", "(", ")")
            FilledTonalButton(
              onClick = {
                when (key) {
                  "C" -> { expression = ""; resultText = "0"; errorText = null }
                  "⌫" -> if (expression.isNotEmpty()) expression = expression.dropLast(1)
                  "=" -> evaluateNow()
                  else -> expression += key
                }
              },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .then(if (isEq) Modifier.testTag("calc_equals_button") else Modifier),
              colors = when {
                isEq -> ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg)
                isOp -> ButtonDefaults.filledTonalButtonColors(containerColor = SurfaceElevated, contentColor = ElectricPurple)
                else -> ButtonDefaults.filledTonalButtonColors(containerColor = SurfaceElevated, contentColor = TextPrimary)
              },
              contentPadding = PaddingValues(0.dp),
            ) {
              Text(key, style = MaterialTheme.typography.titleMedium)
            }
          }
        }
      }
    }

    if (history.isNotEmpty()) {
      Spacer(Modifier.height(10.dp))
      Text(VuzStrings.t(language, "Lịch sử tính gần đây", "Recent Calculations"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      Spacer(Modifier.height(4.dp))
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(history) { (expr, ans) ->
          AssistChip(
            onClick = { expression = expr; resultText = ans },
            label = { Text("$expr = $ans", maxLines = 1) },
          )
        }
      }
    }
  }
}

@Composable
fun UnitConverterUtilityCard(language: AppLanguage) {
  val context = LocalContext.current
  var category by remember { mutableStateOf(UnitCategory.LENGTH) }
  val units = remember(category) { DailyMathAndUnitEngine.unitsFor(category) }
  var fromId by remember(category) { mutableStateOf(units.firstOrNull()?.id ?: "") }
  var toId by remember(category) { mutableStateOf(units.getOrNull(1)?.id ?: units.firstOrNull()?.id ?: "") }
  var inputRaw by remember { mutableStateOf("1") }

  val numeric = inputRaw.toDoubleOrNull() ?: 0.0
  val converted = remember(category, numeric, fromId, toId) {
    DailyMathAndUnitEngine.formatNumber(DailyMathAndUnitEngine.convertUnit(category, numeric, fromId, toId))
  }

  CyberCard(accentColor = SurfaceBorder) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Icon(Icons.Filled.SwapHoriz, contentDescription = null, tint = ElectricPurple)
      Text(
        text = VuzStrings.t(language, "Đổi đơn vị", "Unit Converter"),
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )
    }
    Spacer(Modifier.height(10.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      items(UnitCategory.entries) { cat ->
        FilterChip(
          selected = category == cat,
          onClick = { category = cat },
          label = { Text(if (language == AppLanguage.VI) cat.labelVi else cat.labelEn) },
        )
      }
    }
    Spacer(Modifier.height(10.dp))
    OutlinedTextField(
      value = inputRaw,
      onValueChange = { inputRaw = it },
      label = { Text(VuzStrings.t(language, "Giá trị nhập", "Input Value")) },
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
      singleLine = true,
      modifier = Modifier.fillMaxWidth().testTag("unit_input_field"),
    )
    Spacer(Modifier.height(8.dp))
    Text(VuzStrings.t(language, "Từ đơn vị", "From Unit"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      items(units, key = { "from_${it.id}" }) { opt ->
        FilterChip(selected = fromId == opt.id, onClick = { fromId = opt.id }, label = { Text(opt.label) })
      }
    }
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
      Text(VuzStrings.t(language, "Sang đơn vị", "To Unit"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      TextButton(onClick = {
        val tmp = fromId
        fromId = toId
        toId = tmp
      }) {
        Icon(Icons.Filled.SwapVert, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Đảo chiều", "Swap"), color = NeonCyan)
      }
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      items(units, key = { "to_${it.id}" }) { opt ->
        FilterChip(selected = toId == opt.id, onClick = { toId = opt.id }, label = { Text(opt.label) })
      }
    }
    Spacer(Modifier.height(10.dp))
    Surface(
      color = ObsidianBg,
      shape = RoundedCornerShape(12.dp),
      border = BorderStroke(1.dp, SurfaceBorder),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.padding(14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Text(VuzStrings.t(language, "Kết quả", "Result"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          Text(
            text = "$converted ${units.firstOrNull { it.id == toId }?.label ?: ""}",
            style = MaterialTheme.typography.headlineSmall,
            color = ElectricPurple,
            fontWeight = FontWeight.Bold,
          )
        }
        IconButton(
          onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("vuz_unit", converted))
          },
          modifier = Modifier.size(48.dp),
        ) {
          Icon(Icons.Filled.ContentCopy, contentDescription = "Copy converted", tint = NeonCyan)
        }
      }
    }
  }
}

@Composable
fun TimerAndStopwatchCard(language: AppLanguage) {
  val context = LocalContext.current
  var isStopwatch by remember { mutableStateOf(true) }

  // Stopwatch state
  var swRunning by remember { mutableStateOf(false) }
  var swElapsedMs by remember { mutableLongStateOf(0L) }
  var swLaps by remember { mutableStateOf(listOf<Long>()) }

  // Countdown state
  var cdTotalSec by remember { mutableIntStateOf(25 * 60) }
  var cdRemainingSec by remember { mutableIntStateOf(25 * 60) }
  var cdRunning by remember { mutableStateOf(false) }

  val notifPermLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission()
  ) { }

  LaunchedEffect(swRunning) {
    var lastTick = System.currentTimeMillis()
    while (swRunning) {
      delay(100L)
      val now = System.currentTimeMillis()
      swElapsedMs += (now - lastTick)
      lastTick = now
    }
  }

  LaunchedEffect(cdRunning) {
    while (cdRunning && cdRemainingSec > 0) {
      delay(1000L)
      cdRemainingSec--
      if (cdRemainingSec == 0) {
        cdRunning = false
        ReminderNotifier.postLocalAlert(
          context = context,
          id = 7001,
          title = VuzStrings.t(language, "Hết giờ đếm ngược!", "Countdown Finished!"),
          body = VuzStrings.t(language, "Bộ đếm thời gian Vuz Tool đã hoàn tất.", "Your Vuz Tool timer has completed."),
        )
      }
    }
  }

  fun formatStopwatch(ms: Long): String {
    val totalSec = ms / 1000
    val min = totalSec / 60
    val sec = totalSec % 60
    val tenths = (ms % 1000) / 100
    return "%02d:%02d.%d".format(min, sec, tenths)
  }

  fun formatCountdown(sec: Int): String {
    val m = sec / 60
    val s = sec % 60
    return "%02d:%02d".format(m, s)
  }

  CyberCard(accentColor = SurfaceBorder) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.Timer, contentDescription = null, tint = EmeraldSuccess)
        Text(VuzStrings.t(language, "Bấm giờ & Đếm ngược", "Stopwatch & Timer"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
      }
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
        !ReminderNotifier.hasNotificationPermission(context)
      ) {
        TextButton(onClick = { notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
          Text(VuzStrings.t(language, "Thông báo", "Alerts"), color = AmberWarning)
        }
      }
    }

    Spacer(Modifier.height(10.dp))
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
      SegmentedButton(
        selected = isStopwatch,
        onClick = { isStopwatch = true },
        shape = SegmentedButtonDefaults.itemShape(0, 2),
        label = { Text(VuzStrings.t(language, "Bấm giờ", "Stopwatch")) },
      )
      SegmentedButton(
        selected = !isStopwatch,
        onClick = { isStopwatch = false },
        shape = SegmentedButtonDefaults.itemShape(1, 2),
        label = { Text(VuzStrings.t(language, "Đếm ngược", "Countdown")) },
      )
    }

    Spacer(Modifier.height(14.dp))
    AnimatedContent(
      targetState = isStopwatch,
      transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
      label = "timer_mode_anim",
    ) { stopwatchMode ->
      Column(modifier = Modifier.fillMaxWidth()) {
        if (stopwatchMode) {
          Text(
            text = formatStopwatch(swElapsedMs),
            style = MaterialTheme.typography.displaySmall,
            color = NeonCyan,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterHorizontally),
          )
          Spacer(Modifier.height(12.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = { swRunning = !swRunning },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
              colors = ButtonDefaults.buttonColors(
                containerColor = if (swRunning) AmberWarning else EmeraldSuccess,
                contentColor = ObsidianBg,
              ),
            ) {
              Text(if (swRunning) VuzStrings.t(language, "Tạm dừng", "Pause") else VuzStrings.t(language, "Bắt đầu", "Start"))
            }
            OutlinedButton(
              onClick = { if (swElapsedMs > 0L) swLaps = (listOf(swElapsedMs) + swLaps).take(8) },
              modifier = Modifier.heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Vòng", "Lap"))
            }
            OutlinedButton(
              onClick = { swRunning = false; swElapsedMs = 0L; swLaps = emptyList() },
              modifier = Modifier.heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Đặt lại", "Reset"))
            }
          }
          if (swLaps.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            swLaps.forEachIndexed { idx, lap ->
              Text(
                text = "#${swLaps.size - idx}: ${formatStopwatch(lap)}",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
              )
            }
          }
        } else {
          val targetCdRatio = if (cdTotalSec > 0) cdRemainingSec.toFloat() / cdTotalSec.toFloat() else 0f
          val animatedCdRatio by animateFloatAsState(targetValue = targetCdRatio, animationSpec = tween(250), label = "cd_prog")
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1, 5, 15, 25, 45).forEach { mins ->
              FilterChip(
                selected = cdTotalSec == mins * 60,
                onClick = {
                  cdRunning = false
                  cdTotalSec = mins * 60
                  cdRemainingSec = mins * 60
                },
                label = { Text("${mins}m") },
              )
            }
          }
          Spacer(Modifier.height(10.dp))
          Text(
            text = formatCountdown(cdRemainingSec),
            style = MaterialTheme.typography.displaySmall,
            color = EmeraldSuccess,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterHorizontally),
          )
          Spacer(Modifier.height(8.dp))
          LinearProgressIndicator(
            progress = { animatedCdRatio },
            modifier = Modifier.fillMaxWidth(),
            color = EmeraldSuccess,
            trackColor = SurfaceBorder,
          )
          Spacer(Modifier.height(12.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = {
                if (cdRemainingSec == 0) cdRemainingSec = cdTotalSec
                cdRunning = !cdRunning
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
              colors = ButtonDefaults.buttonColors(
                containerColor = if (cdRunning) AmberWarning else EmeraldSuccess,
                contentColor = ObsidianBg,
              ),
            ) {
              Text(if (cdRunning) VuzStrings.t(language, "Tạm dừng", "Pause") else VuzStrings.t(language, "Bắt đầu", "Start"))
            }
            OutlinedButton(
              onClick = { cdRunning = false; cdRemainingSec = cdTotalSec },
              modifier = Modifier.heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Đặt lại", "Reset"))
            }
          }
        }
      }
    }
  }
}

@Composable
fun ClipboardAndShareCard(
  language: AppLanguage,
  clipboardHistoryRaw: String,
  onSaveSnippet: (String) -> Unit,
  onClearHistory: () -> Unit,
) {
  val context = LocalContext.current
  val snippets = remember(clipboardHistoryRaw) {
    clipboardHistoryRaw.split("\u001E").filter { it.isNotBlank() }
  }
  var draftText by remember { mutableStateOf("") }

  CyberCard(accentColor = SurfaceBorder) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.ContentPaste, contentDescription = null, tint = AmberWarning)
        Text(
          text = VuzStrings.t(language, "Clipboard & Chia sẻ", "Clipboard & Share"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
      }
      if (snippets.isNotEmpty()) {
        TextButton(onClick = onClearHistory) {
          Text(VuzStrings.t(language, "Xóa hết", "Clear"), color = RoseDanger)
        }
      }
    }

    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
      value = draftText,
      onValueChange = { draftText = it },
      label = { Text(VuzStrings.t(language, "Văn bản / Liên kết", "Text / Link to save or share")) },
      maxLines = 3,
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(8.dp))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedButton(
        onClick = {
          val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
          val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
          if (clip.isNotBlank()) {
            draftText = clip
            onSaveSnippet(clip)
          }
        },
        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
      ) {
        Icon(Icons.Filled.ContentPasteGo, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Dán & Lưu", "Paste & Save"), maxLines = 1)
      }
      Button(
        onClick = {
          if (draftText.isNotBlank()) {
            onSaveSnippet(draftText)
            val send = Intent(Intent.ACTION_SEND).apply {
              type = "text/plain"
              putExtra(Intent.EXTRA_TEXT, draftText)
            }
            context.startActivity(Intent.createChooser(send, VuzStrings.t(language, "Chia sẻ nội dung", "Share Text")))
          }
        },
        enabled = draftText.isNotBlank(),
        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
      ) {
        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Chia sẻ", "Share"), maxLines = 1)
      }
    }

    if (snippets.isNotEmpty()) {
      Spacer(Modifier.height(10.dp))
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        snippets.take(6).forEach { snippet ->
          Surface(
            color = ObsidianBg,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, SurfaceBorder),
            modifier = Modifier
              .fillMaxWidth()
              .clickable {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("vuz_clip", snippet))
                draftText = snippet
              },
          ) {
            Row(
              modifier = Modifier.padding(10.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = snippet,
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
              Spacer(Modifier.width(8.dp))
              NeonBadge(text = VuzStrings.t(language, "Chạm để chép", "Tap to copy"), color = NeonCyan)
            }
          }
        }
      }
    }
  }
}
