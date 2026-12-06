package com.example.ui.screens

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AppLanguage
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*

@Composable
fun HardwareDiagnosticsPanel(
  language: AppLanguage,
  onShowBanner: (String) -> Unit,
) {
  val context = LocalContext.current
  var showColorTest by remember { mutableStateOf(false) }
  var colorTestIndex by remember { mutableIntStateOf(0) }
  val testColors = remember {
    listOf(
      Color.Red to "RED #FF0000",
      Color.Green to "GREEN #00FF00",
      Color.Blue to "BLUE #0000FF",
      Color.White to "WHITE #FFFFFF",
      Color.Black to "OLED BLACK #000000",
    )
  }

  val touchStrokes = remember { mutableStateListOf<List<Offset>>() }
  var activeStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }

  var accelText by remember { mutableStateOf("--") }
  var gyroText by remember { mutableStateOf("--") }
  var magText by remember { mutableStateOf("--") }
  var lightText by remember { mutableStateOf("--") }
  var sensorActive by remember { mutableStateOf(true) }

  DisposableEffect(sensorActive) {
    val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    if (!sensorActive || sm == null) {
      onDispose { }
    } else {
      val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
          when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER ->
              accelText = "X=%.2f Y=%.2f Z=%.2f m/s²".format(event.values[0], event.values[1], event.values[2])
            Sensor.TYPE_GYROSCOPE ->
              gyroText = "X=%.2f Y=%.2f Z=%.2f rad/s".format(event.values[0], event.values[1], event.values[2])
            Sensor.TYPE_MAGNETIC_FIELD ->
              magText = "X=%.1f Y=%.1f Z=%.1f µT".format(event.values[0], event.values[1], event.values[2])
            Sensor.TYPE_LIGHT ->
              lightText = "%.1f lux".format(event.values[0])
          }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
      }
      listOf(
        Sensor.TYPE_ACCELEROMETER,
        Sensor.TYPE_GYROSCOPE,
        Sensor.TYPE_MAGNETIC_FIELD,
        Sensor.TYPE_LIGHT,
      ).forEach { type ->
        sm.getDefaultSensor(type)?.let { s ->
          sm.registerListener(listener, s, SensorManager.SENSOR_DELAY_UI)
        }
      }
      onDispose {
        sm.unregisterListener(listener)
      }
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // 1. Display, Vibration & Speaker Test
    CyberCard(accentColor = NeonCyan) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(VuzStrings.t(language, "Kiểm tra Màn hình, Rung & Loa", "Display, Haptics & Speaker"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        NeonBadge("OFFLINE", EmeraldSuccess)
      }
      Spacer(Modifier.height(10.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = { colorTestIndex = 0; showColorTest = true },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("diag_deadpixel_button"),
        ) {
          Icon(Icons.Filled.Palette, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(VuzStrings.t(language, "Điểm ảnh", "Pixels"), maxLines = 1)
        }
        OutlinedButton(
          onClick = {
            runCatching {
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(220, VibrationEffect.DEFAULT_AMPLITUDE))
              } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                  v.vibrate(VibrationEffect.createOneShot(220, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                  @Suppress("DEPRECATION")
                  v.vibrate(220)
                }
              }
              onShowBanner(VuzStrings.t(language, "Đã kích hoạt rung kiểm tra (220ms).", "Triggered 220ms haptic vibration test."))
            }.onFailure {
              onShowBanner(VuzStrings.t(language, "Thiết bị không hỗ trợ rung.", "Vibration not supported."))
            }
          },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("diag_vibrate_button"),
        ) {
          Icon(Icons.Filled.Vibration, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(VuzStrings.t(language, "Rung", "Vibrate"), maxLines = 1)
        }
        OutlinedButton(
          onClick = {
            runCatching {
              val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 85)
              tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 350)
              onShowBanner(VuzStrings.t(language, "Đã phát âm kiểm tra qua loa.", "Played speaker beep test."))
            }.onFailure {
              onShowBanner("Audio test error: ${it.message}")
            }
          },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("diag_speaker_button"),
        ) {
          Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(VuzStrings.t(language, "Loa", "Speaker"), maxLines = 1)
        }
      }
    }

    // 2. Touch Digitizer Canvas Test
    CyberCard(accentColor = ElectricPurple) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(VuzStrings.t(language, "Kiểm tra Cảm ứng Màn hình", "Touch Digitizer Test Pad"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        TextButton(onClick = { touchStrokes.clear(); activeStroke = emptyList() }) {
          Text(VuzStrings.t(language, "Xóa nét", "Clear"), color = NeonCyan)
        }
      }
      Text(
        VuzStrings.t(language, "Vuốt khắp khung bên dưới để kiểm tra điểm liệt cảm ứng.", "Draw across the pad to verify touch response."),
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
      Spacer(Modifier.height(8.dp))
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, SurfaceBorder),
        modifier = Modifier
          .fillMaxWidth()
          .height(180.dp)
          .clip(RoundedCornerShape(12.dp)),
      ) {
        Canvas(
          modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
              detectDragGestures(
                onDragStart = { start -> activeStroke = listOf(start) },
                onDrag = { change, _ ->
                  change.consume()
                  activeStroke = activeStroke + change.position
                },
                onDragEnd = {
                  if (activeStroke.isNotEmpty()) {
                    touchStrokes.add(activeStroke)
                    activeStroke = emptyList()
                  }
                },
              )
            },
        ) {
          val all = touchStrokes + listOf(activeStroke)
          all.forEach { pts ->
            if (pts.size > 1) {
              val path = Path().apply {
                moveTo(pts.first().x, pts.first().y)
                pts.drop(1).forEach { lineTo(it.x, it.y) }
              }
              drawPath(path, color = NeonCyan, style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
          }
        }
      }
    }

    // 3. Live Hardware Sensors
    CyberCard(accentColor = SurfaceBorder) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(VuzStrings.t(language, "Cảm biến Phần cứng Thời gian thực", "Real-Time Hardware Sensors"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Switch(checked = sensorActive, onCheckedChange = { sensorActive = it })
      }
      Spacer(Modifier.height(8.dp))
      val rows = listOf(
        "Accelerometer" to accelText,
        "Gyroscope" to gyroText,
        "Magnetometer" to magText,
        "Ambient Light" to lightText,
      )
      rows.forEach { (label, valText) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
          Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          Text(valText, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = NeonCyan)
        }
      }
    }
    Spacer(Modifier.height(16.dp))
  }

  if (showColorTest) {
    val (bgColor, label) = testColors[colorTestIndex % testColors.size]
    Dialog(
      onDismissRequest = { showColorTest = false },
      properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(bgColor)
          .clickable {
            if (colorTestIndex + 1 >= testColors.size) {
              showColorTest = false
            } else {
              colorTestIndex++
            }
          },
        contentAlignment = Alignment.BottomCenter,
      ) {
        Surface(
          color = Color.Black.copy(alpha = 0.6f),
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier.padding(24.dp),
        ) {
          Text(
            text = "$label — ${VuzStrings.t(language, "Chạm để đổi màu / đóng", "Tap to cycle / close")}",
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
          )
        }
      }
    }
  }
}
