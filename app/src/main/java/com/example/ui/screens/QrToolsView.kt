package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.model.AppLanguage
import com.example.tools.QrUtility
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import java.util.concurrent.Executors

@Composable
fun QrToolsCard(
  language: AppLanguage,
  onSaveToClipboard: (String) -> Unit,
) {
  val context = LocalContext.current
  var isGenerateMode by remember { mutableStateOf(true) }
  var isWifiQr by remember { mutableStateOf(false) }
  var qrInput by remember { mutableStateOf("https://github.com") }
  var wifiSsid by remember { mutableStateOf("") }
  var wifiPass by remember { mutableStateOf("") }

  var decodedResult by remember { mutableStateOf<String?>(null) }
  var cameraActive by remember { mutableStateOf(false) }
  var hasCameraPerm by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    )
  }
  var permDeniedMessage by remember { mutableStateOf<String?>(null) }
  var showCameraRationale by remember { mutableStateOf(false) }

  val cameraPermLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission()
  ) { granted ->
    hasCameraPerm = granted
    if (granted) {
      cameraActive = true
      permDeniedMessage = null
    } else {
      permDeniedMessage = VuzStrings.t(
        language,
        "Bạn đã từ chối quyền Camera. Bạn vẫn có thể quét QR từ ảnh trong thư viện.",
        "Camera permission denied. You can still scan QR codes from an image.",
      )
    }
  }

  val photoPickerLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.PickVisualMedia()
  ) { uri: Uri? ->
    if (uri != null) {
      runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
          BitmapFactory.decodeStream(stream)?.let { bmp ->
            decodedResult = QrUtility.decodeQrFromBitmap(bmp)
              ?: VuzStrings.t(language, "Không tìm thấy mã QR trong ảnh này.", "No QR code found in this image.")
          }
        }
      }
    }
  }

  val payload = remember(isWifiQr, qrInput, wifiSsid, wifiPass) {
    if (isWifiQr) QrUtility.buildWifiPayload(wifiSsid, wifiPass) else qrInput
  }
  val qrBitmap = remember(payload) { QrUtility.generateQrBitmap(payload, 512) }

  CyberCard(accentColor = NeonCyan) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Icon(Icons.Filled.QrCode2, contentDescription = null, tint = NeonCyan)
      Text(
        text = VuzStrings.t(language, "Tạo & Quét mã QR", "QR Generator & Scanner"),
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )
    }
    Spacer(Modifier.height(10.dp))

    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
      SegmentedButton(
        selected = isGenerateMode,
        onClick = { isGenerateMode = true; cameraActive = false },
        shape = SegmentedButtonDefaults.itemShape(0, 2),
        label = { Text(VuzStrings.t(language, "Tạo QR", "Generate QR")) },
      )
      SegmentedButton(
        selected = !isGenerateMode,
        onClick = { isGenerateMode = false },
        shape = SegmentedButtonDefaults.itemShape(1, 2),
        label = { Text(VuzStrings.t(language, "Quét QR", "Scan QR")) },
      )
    }

    Spacer(Modifier.height(12.dp))
    if (isGenerateMode) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
          selected = !isWifiQr,
          onClick = { isWifiQr = false },
          label = { Text(VuzStrings.t(language, "Văn bản / URL", "Text / URL")) },
        )
        FilterChip(
          selected = isWifiQr,
          onClick = { isWifiQr = true },
          label = { Text("Wi-Fi QR") },
        )
      }
      Spacer(Modifier.height(8.dp))
      if (isWifiQr) {
        OutlinedTextField(
          value = wifiSsid,
          onValueChange = { wifiSsid = it },
          label = { Text("Wi-Fi SSID") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
          value = wifiPass,
          onValueChange = { wifiPass = it },
          label = { Text("Wi-Fi Password") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      } else {
        OutlinedTextField(
          value = qrInput,
          onValueChange = { qrInput = it },
          label = { Text(VuzStrings.t(language, "Nội dung tạo QR", "QR Payload")) },
          maxLines = 3,
          modifier = Modifier.fillMaxWidth().testTag("qr_payload_input"),
        )
      }

      if (qrBitmap != null) {
        Spacer(Modifier.height(14.dp))
        Box(
          modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .size(190.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .padding(8.dp),
          contentAlignment = Alignment.Center,
        ) {
          Image(
            bitmap = qrBitmap.asImageBitmap(),
            contentDescription = "Generated QR Code",
            modifier = Modifier.fillMaxSize(),
          )
        }
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = {
              val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
              cm.setPrimaryClip(ClipData.newPlainText("vuz_qr", payload))
              onSaveToClipboard(payload)
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Chép nội dung", "Copy Text"), maxLines = 1)
          }
          Button(
            onClick = {
              val uri = QrUtility.saveQrToCacheUri(context, qrBitmap)
              if (uri != null) {
                val share = Intent(Intent.ACTION_SEND).apply {
                  type = "image/png"
                  putExtra(Intent.EXTRA_STREAM, uri)
                  addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(share, VuzStrings.t(language, "Chia sẻ ảnh QR", "Share QR Image")))
              }
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Chia sẻ ảnh", "Share PNG"), maxLines = 1)
          }
        }
      }
    } else {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = {
            if (hasCameraPerm) {
              cameraActive = !cameraActive
            } else {
              showCameraRationale = true
            }
          },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("qr_camera_scan_button"),
        ) {
          Icon(
            if (cameraActive) Icons.Filled.VideocamOff else Icons.Filled.QrCodeScanner,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(
            if (cameraActive) VuzStrings.t(language, "Tắt Camera", "Stop Camera")
            else VuzStrings.t(language, "Quét Camera", "Live Camera"),
            maxLines = 1,
          )
        }
        OutlinedButton(
          onClick = {
            cameraActive = false
            photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
          },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("qr_gallery_scan_button"),
        ) {
          Icon(Icons.Filled.ImageSearch, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(VuzStrings.t(language, "Từ ảnh", "From Photo"), maxLines = 1)
        }
      }

      permDeniedMessage?.let { msg ->
        Spacer(Modifier.height(8.dp))
        Text(msg, style = MaterialTheme.typography.bodySmall, color = AmberWarning)
      }

      if (cameraActive && hasCameraPerm) {
        Spacer(Modifier.height(10.dp))
        CameraQrPreviewBox(
          onQrDetected = { text ->
            decodedResult = text
            cameraActive = false
          },
        )
      }

      decodedResult?.let { res ->
        Spacer(Modifier.height(12.dp))
        Surface(
          color = ObsidianBg,
          shape = RoundedCornerShape(12.dp),
          border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NeonBadge(text = VuzStrings.t(language, "KẾT QUẢ QUÉT QR", "DECODED QR"), color = EmeraldSuccess)
            Text(res, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(
                onClick = {
                  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                  cm.setPrimaryClip(ClipData.newPlainText("vuz_qr_scan", res))
                  onSaveToClipboard(res)
                },
                modifier = Modifier.heightIn(min = 48.dp),
              ) {
                Text(VuzStrings.t(language, "Sao chép", "Copy"))
              }
              if (res.startsWith("http://", ignoreCase = true) || res.startsWith("https://", ignoreCase = true)) {
                Button(
                  onClick = {
                    runCatching {
                      context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(res)))
                    }
                  },
                  modifier = Modifier.heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Mở liên kết", "Open URL"))
                }
              }
            }
          }
        }
      }
    }
  }

  if (showCameraRationale) {
    AlertDialog(
      onDismissRequest = { showCameraRationale = false },
      containerColor = SurfaceDark,
      title = {
        Text(VuzStrings.t(language, "Quyền Camera để quét QR", "Camera Permission for QR"), color = NeonCyan)
      },
      text = {
        Text(
          VuzStrings.t(
            language,
            "Vuz Tool chỉ dùng Camera trực tiếp trên thiết bị để giải mã QR theo thời gian thực và không ghi hay tải hình ảnh lên máy chủ. Bạn cũng có thể chọn 'Từ ảnh' không cần quyền.",
            "Vuz Tool only uses Camera on-device to decode QR codes in real time without recording or uploading video. You can also scan from Photo without Camera permission.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showCameraRationale = false
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(VuzStrings.t(language, "Cấp quyền Camera", "Allow Camera"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showCameraRationale = false }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Đóng", "Cancel"))
        }
      },
    )
  }
}

@Composable
private fun CameraQrPreviewBox(
  onQrDetected: (String) -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
  val previewView = remember { PreviewView(context) }

  DisposableEffect(lifecycleOwner) {
    val providerFuture = ProcessCameraProvider.getInstance(context)
    var boundProvider: ProcessCameraProvider? = null
    val listener = Runnable {
      runCatching {
        val cameraProvider = providerFuture.get()
        boundProvider = cameraProvider
        val preview = Preview.Builder().build().also {
          it.setSurfaceProvider(previewView.surfaceProvider)
        }
        val resolutionSelector = androidx.camera.core.resolutionselector.ResolutionSelector.Builder()
          .setResolutionStrategy(
            androidx.camera.core.resolutionselector.ResolutionStrategy(
              Size(640, 480),
              androidx.camera.core.resolutionselector.ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
            )
          )
          .build()
        val analysis = ImageAnalysis.Builder()
          .setResolutionSelector(resolutionSelector)
          .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
          .build()
        analysis.setAnalyzer(cameraExecutor) { imageProxy ->
          try {
            val plane = imageProxy.planes.firstOrNull()
            if (plane != null) {
              val buf = plane.buffer
              val bytes = ByteArray(buf.remaining())
              buf.get(bytes)
              val decoded = QrUtility.decodeQrFromYuv(bytes, imageProxy.width, imageProxy.height)
              if (!decoded.isNullOrBlank()) {
                ContextCompat.getMainExecutor(context).execute {
                  onQrDetected(decoded)
                }
              }
            }
          } finally {
            imageProxy.close()
          }
        }
        cameraProvider.unbindAll()
        cameraProvider.bindToLifecycle(
          lifecycleOwner,
          CameraSelector.DEFAULT_BACK_CAMERA,
          preview,
          analysis,
        )
      }
    }
    providerFuture.addListener(listener, ContextCompat.getMainExecutor(context))
    onDispose {
      runCatching { boundProvider?.unbindAll() }
      cameraExecutor.shutdown()
    }
  }

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(220.dp)
      .clip(RoundedCornerShape(14.dp))
      .background(ObsidianBg),
  ) {
    AndroidView(
      factory = { previewView },
      modifier = Modifier.fillMaxSize(),
    )
  }
}
