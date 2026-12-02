package com.example.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import java.io.FileOutputStream

object QrUtility {

  fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap? {
    val clean = content.trim()
    if (clean.isEmpty()) return null
    return runCatching {
      val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.MARGIN to 2,
      )
      val matrix = QRCodeWriter().encode(clean, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
      val pixels = IntArray(sizePx * sizePx)
      for (y in 0 until sizePx) {
        val offset = y * sizePx
        for (x in 0 until sizePx) {
          pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
        }
      }
      Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
      }
    }.getOrNull()
  }

  fun decodeQrFromBitmap(bitmap: Bitmap): String? {
    return runCatching {
      val w = bitmap.width
      val h = bitmap.height
      val pixels = IntArray(w * h)
      bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
      val source = RGBLuminanceSource(w, h, pixels)
      val binaryBitmap = BinaryBitmap(HybridBinarizer(source))
      MultiFormatReader().decode(binaryBitmap).text
    }.getOrNull()
  }

  fun decodeQrFromYuv(yuvBytes: ByteArray, width: Int, height: Int): String? {
    return runCatching {
      val source = PlanarYUVLuminanceSource(
        yuvBytes,
        width,
        height,
        0,
        0,
        width,
        height,
        false,
      )
      val binaryBitmap = BinaryBitmap(HybridBinarizer(source))
      MultiFormatReader().decode(binaryBitmap).text
    }.getOrNull()
  }

  fun saveQrToCacheUri(context: Context, bitmap: Bitmap): Uri? {
    return runCatching {
      val dir = File(context.cacheDir, "qr_exports").apply { mkdirs() }
      val outFile = File(dir, "vuz_qr_${System.currentTimeMillis()}.png")
      FileOutputStream(outFile).use { fos ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
      }
      FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
    }.getOrNull()
  }

  fun buildWifiPayload(ssid: String, password: String, authType: String = "WPA"): String {
    fun esc(v: String) = v.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:")
    return "WIFI:T:$authType;S:${esc(ssid.trim())};P:${esc(password)};;"
  }
}
