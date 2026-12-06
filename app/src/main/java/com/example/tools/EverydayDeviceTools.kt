package com.example.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.model.AppLanguage
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Locale

data class EverydayHealthSnapshot(
  val batteryPercent: Int,
  val isCharging: Boolean,
  val freeStorageGb: Double,
  val totalStorageGb: Double,
)

object HardwareTorchHelper {
  fun isFlashAvailable(context: Context): Boolean {
    return runCatching {
      context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
    }.getOrDefault(false)
  }

  fun setTorch(context: Context, enabled: Boolean): Result<Boolean> = runCatching {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
      error("Yêu cầu Android 6+ để điều khiển đèn Flash.")
    }
    val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val cameraId = cm.cameraIdList.firstOrNull { id ->
      val chars = cm.getCameraCharacteristics(id)
      val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
      val lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
      hasFlash && lensFacing == CameraCharacteristics.LENS_FACING_BACK
    } ?: cm.cameraIdList.firstOrNull { id ->
      cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
    } ?: error("Thiết bị không có đèn flash khả dụng.")

    cm.setTorchMode(cameraId, enabled)
    enabled
  }

  fun readEverydayHealth(context: Context): EverydayHealthSnapshot {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
    val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

    val stat = StatFs(Environment.getDataDirectory().path)
    val availBytes = stat.availableBytes.toDouble()
    val totalBytes = stat.totalBytes.toDouble()
    val gb = 1024.0 * 1024.0 * 1024.0
    return EverydayHealthSnapshot(
      batteryPercent = pct,
      isCharging = charging,
      freeStorageGb = availBytes / gb,
      totalStorageGb = totalBytes / gb,
    )
  }
}

@Composable
fun EverydayLifeUtilityCard(
  language: AppLanguage,
  onShowBanner: (String) -> Unit = {},
) {
  val context = LocalContext.current
  val hasFlash = remember { HardwareTorchHelper.isFlashAvailable(context) }
  var torchOn by remember { mutableStateOf(false) }
  var sosActive by remember { mutableStateOf(false) }
  var healthSnap by remember { mutableStateOf(HardwareTorchHelper.readEverydayHealth(context)) }

  var billRaw by remember { mutableStateOf("350000") }
  var discountRaw by remember { mutableStateOf("10") }
  var tipRaw by remember { mutableStateOf("0") }
  var peopleCount by remember { mutableIntStateOf(2) }
  val numFmt = remember { NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN")) }

  LaunchedEffect(sosActive) {
    if (!sosActive) return@LaunchedEffect
    var blink = true
    while (sosActive) {
      val res = HardwareTorchHelper.setTorch(context, blink)
      if (res.isFailure) {
        sosActive = false
        torchOn = false
        break
      }
      torchOn = blink
      blink = !blink
      delay(350L)
    }
    HardwareTorchHelper.setTorch(context, false)
    torchOn = false
  }

  DisposableEffect(Unit) {
    onDispose {
      if (torchOn || sosActive) {
        HardwareTorchHelper.setTorch(context, false)
      }
    }
  }

  val splitSummary = remember(billRaw, discountRaw, tipRaw, peopleCount) {
    AiCodeBridge.calculateBillSplit(
      amount = billRaw.toDoubleOrNull() ?: 0.0,
      discountPercent = discountRaw.toDoubleOrNull() ?: 0.0,
      tipPercent = tipRaw.toDoubleOrNull() ?: 0.0,
      peopleCount = peopleCount,
    )
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    // 1. Flashlight & Quick Device Health
    CyberCard(accentColor = if (torchOn) NeonCyan else SurfaceBorder) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Icon(
            imageVector = if (torchOn) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff,
            contentDescription = null,
            tint = if (torchOn) NeonCyan else TextSecondary,
          )
          Column {
            Text(
              text = VuzStrings.t(language, "Đèn pin & Tình trạng máy", "Flashlight & Device Quick Check"),
              style = MaterialTheme.typography.titleMedium,
              color = TextPrimary,
            )
            Text(
              text = VuzStrings.t(
                language,
                "Pin ${healthSnap.batteryPercent}%${if (healthSnap.isCharging) " (Đang sạc)" else ""} • Trống ${"%.1f".format(healthSnap.freeStorageGb)} GB",
                "Battery ${healthSnap.batteryPercent}%${if (healthSnap.isCharging) " (Charging)" else ""} • ${"%.1f".format(healthSnap.freeStorageGb)} GB Free",
              ),
              style = MaterialTheme.typography.labelSmall,
              color = NeonCyan,
            )
          }
        }
        IconButton(
          onClick = { healthSnap = HardwareTorchHelper.readEverydayHealth(context) },
          modifier = Modifier.size(40.dp),
        ) {
          Icon(Icons.Filled.Refresh, contentDescription = "Refresh status", tint = TextSecondary)
        }
      }

      Spacer(Modifier.height(10.dp))
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = {
            sosActive = false
            val target = !torchOn
            HardwareTorchHelper.setTorch(context, target).fold(
              onSuccess = { torchOn = it },
              onFailure = { onShowBanner(it.message ?: "Flash unavailable") },
            )
          },
          enabled = hasFlash,
          colors = ButtonDefaults.buttonColors(
            containerColor = if (torchOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (torchOn) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
          ),
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("everyday_torch_toggle_button"),
        ) {
          Icon(
            imageVector = if (torchOn) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text = when {
              !hasFlash -> VuzStrings.t(language, "Không có Flash", "No Flash")
              torchOn -> VuzStrings.t(language, "Tắt đèn pin", "Turn Off")
              else -> VuzStrings.t(language, "Bật đèn pin", "Turn On")
            },
          )
        }
        OutlinedButton(
          onClick = { sosActive = !sosActive },
          enabled = hasFlash,
          border = BorderStroke(1.dp, if (sosActive) RoseDanger else SurfaceBorder),
          modifier = Modifier.heightIn(min = 48.dp).testTag("everyday_sos_toggle_button"),
        ) {
          Text(
            text = if (sosActive) "SOS ON" else "SOS",
            color = if (sosActive) RoseDanger else AmberWarning,
            fontWeight = FontWeight.Bold,
          )
        }
      }
    }

    // 2. Everyday Bill Splitter, Discount & Tip Calculator
    CyberCard(accentColor = ElectricPurple.copy(alpha = 0.45f)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null, tint = ElectricPurple)
          Text(
            text = VuzStrings.t(language, "Chia hóa đơn & Giảm giá", "Bill Splitter & Discount"),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
        }
        NeonBadge("${splitSummary.peopleCount} " + VuzStrings.t(language, "người", "ppl"), ElectricPurple)
      }

      Spacer(Modifier.height(10.dp))
      OutlinedTextField(
        value = billRaw,
        onValueChange = { billRaw = it.filter { ch -> ch.isDigit() || ch == '.' } },
        label = { Text(VuzStrings.t(language, "Tổng tiền gốc", "Original Amount")) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("bill_amount_input"),
      )
      Spacer(Modifier.height(8.dp))
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = discountRaw,
          onValueChange = { discountRaw = it.filter { ch -> ch.isDigit() || ch == '.' } },
          label = { Text(VuzStrings.t(language, "Giảm (%)", "Discount %")) },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
          value = tipRaw,
          onValueChange = { tipRaw = it.filter { ch -> ch.isDigit() || ch == '.' } },
          label = { Text(VuzStrings.t(language, "Thuế/Tip (%)", "Tax/Tip %")) },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          modifier = Modifier.weight(1f),
        )
      }
      Spacer(Modifier.height(8.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = VuzStrings.t(language, "Số người chia:", "Split between:"),
          style = MaterialTheme.typography.labelMedium,
          color = TextSecondary,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          FilledTonalIconButton(
            onClick = { if (peopleCount > 1) peopleCount-- },
            modifier = Modifier.size(40.dp),
          ) {
            Icon(Icons.Filled.Remove, contentDescription = "Decrease people")
          }
          Text("$peopleCount", style = MaterialTheme.typography.titleMedium, color = NeonCyan, fontWeight = FontWeight.Bold)
          FilledTonalIconButton(
            onClick = { if (peopleCount < 99) peopleCount++ },
            modifier = Modifier.size(40.dp),
          ) {
            Icon(Icons.Filled.Add, contentDescription = "Increase people")
          }
        }
      }

      Spacer(Modifier.height(10.dp))
      Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(14.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = VuzStrings.t(language, "Mỗi người trả", "Per Person"),
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
            )
            Text(
              text = "${numFmt.format(splitSummary.perPerson.toLong())} đ",
              style = MaterialTheme.typography.headlineSmall,
              color = NeonCyan,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = VuzStrings.t(
                language,
                "Tổng cuối: ${numFmt.format(splitSummary.finalTotal.toLong())}đ (Giảm ${numFmt.format(splitSummary.discountAmount.toLong())}đ)",
                "Final total: ${numFmt.format(splitSummary.finalTotal.toLong())} (Saved ${numFmt.format(splitSummary.discountAmount.toLong())})",
              ),
              style = MaterialTheme.typography.labelSmall,
              color = EmeraldSuccess,
            )
          }
          IconButton(
            onClick = {
              val summaryText = "Tổng: ${numFmt.format(splitSummary.finalTotal.toLong())}đ | ${splitSummary.peopleCount} người -> ${numFmt.format(splitSummary.perPerson.toLong())}đ/người"
              val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
              cm.setPrimaryClip(ClipData.newPlainText("vuz_bill_split", summaryText))
              onShowBanner(VuzStrings.t(language, "Đã sao chép kết quả chia hóa đơn.", "Copied bill split summary."))
            },
            modifier = Modifier.size(48.dp),
          ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy split summary", tint = NeonCyan)
          }
        }
      }
    }
  }
}
