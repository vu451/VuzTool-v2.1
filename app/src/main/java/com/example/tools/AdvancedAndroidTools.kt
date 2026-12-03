package com.example.tools

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import com.example.data.model.ToolExecutionResult
import com.example.security.CryptoVault
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class InspectedApkInfo(
  val packageName: String,
  val appName: String,
  val versionName: String,
  val versionCode: Long,
  val targetSdk: Int,
  val minSdk: Int,
  val sourceApkPath: String,
  val sizeMb: Double,
  val permissionsCount: Int,
  val permissionsPreview: List<String>,
  val signingSha256: String,
  val isSystemApp: Boolean,
)

data class HttpTestResult(
  val statusCode: Int,
  val latencyMs: Long,
  val headers: List<Pair<String, String>>,
  val bodyPreview: String,
  val error: String? = null,
)

/**
 * Advanced native Android tools added for Vuz Tool v2.1.0 Ecosystem:
 * - Per-core CPU frequency & Battery mA wattage telemetry
 * - StorageStatsManager storage breakdown
 * - Live Logcat reader & export
 * - APK Inspector & FileProvider Extractor
 * - Mini HTTP API Tester
 * - Lossless JPEG EXIF/APP segment privacy stripper
 * - SAF empty-folder & sandbox cache scanner
 */
object AdvancedAndroidTools {

  private val httpClient = OkHttpClient.Builder()
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(12, TimeUnit.SECONDS)
    .build()

  fun hardwareTelemetry(context: Context): ToolExecutionResult {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val batIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val currentUa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
    val currentMa = currentUa / 1000.0
    val voltMv = batIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
    val watts = kotlin.math.abs(currentMa * voltMv / 1_000_000.0)
    val tempC = (batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0

    val cores = Runtime.getRuntime().availableProcessors()
    val coreFreqs = (0 until cores).map { idx ->
      val f = File("/sys/devices/system/cpu/cpu$idx/cpufreq/scaling_cur_freq")
      val mhz = runCatching { f.readText().trim().toLong() / 1000L }.getOrNull()
      "CPU$idx" to if (mhz != null) "$mhz MHz" else "idle/restricted"
    }

    var storageNote = "StatFs fallback"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      runCatching {
        val ssm = context.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
        val total = ssm.getTotalBytes(StorageManager.UUID_DEFAULT) / (1024.0 * 1024.0 * 1024.0)
        val free = ssm.getFreeBytes(StorageManager.UUID_DEFAULT) / (1024.0 * 1024.0 * 1024.0)
        storageNote = "${"%.2f".format(free)} GB free / ${"%.2f".format(total)} GB"
      }
    }

    val rows = buildList {
      add("Battery Current" to "${"%.1f".format(currentMa)} mA")
      add("Battery Power" to "${"%.2f".format(watts)} W @ $voltMv mV")
      add("Battery Temp" to "${"%.1f".format(tempC)} °C")
      add("StorageStats (API 26+)" to storageNote)
      addAll(coreFreqs)
    }
    return ToolExecutionResult(
      toolId = "sys_hardware_telemetry",
      success = true,
      summary = "${cores} cores • ${"%.1f".format(currentMa)} mA • ${"%.1f".format(tempC)}°C",
      rows = rows,
    )
  }

  fun readLogcatSnapshot(levelFilter: String = "V", maxLines: Int = 200): List<String> {
    val filterSpec = when (levelFilter.uppercase()) {
      "E", "W", "I", "D", "V" -> "*:${levelFilter.uppercase()}"
      else -> "*:V"
    }
    return runCatching {
      val proc = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "$maxLines", filterSpec)
        .redirectErrorStream(true)
        .start()
      val lines = proc.inputStream.bufferedReader().readLines()
      proc.waitFor()
      lines
    }.getOrElse { listOf("Logcat unavailable: ${it.message}") }
  }

  fun exportTextToSandboxUri(context: Context, filename: String, content: String): Uri? {
    return runCatching {
      val cleanName = filename.replace(Regex("[^A-Za-z0-9._-]"), "_")
      val dir = File(context.filesDir, "vuz_exports").apply { mkdirs() }
      val file = File(dir, cleanName).apply { writeText(content) }
      FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()
  }

  fun listInstalledPackages(context: Context, includeSystem: Boolean = false): List<InspectedApkInfo> {
    val pm = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES
    } else {
      @Suppress("DEPRECATION")
      PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNATURES
    }
    val pkgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
    } else {
      @Suppress("DEPRECATION")
      pm.getInstalledPackages(flags)
    }
    return pkgs.mapNotNull { pi ->
      val ai = pi.applicationInfo ?: return@mapNotNull null
      val isSys = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
      if (!includeSystem && isSys) return@mapNotNull null
      val apkFile = File(ai.sourceDir)
      val sizeMb = apkFile.length() / (1024.0 * 1024.0)
      val verCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else {
        @Suppress("DEPRECATION") pi.versionCode.toLong()
      }
      val minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) ai.minSdkVersion else 24
      val sigBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        pi.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
      } else {
        @Suppress("DEPRECATION")
        pi.signatures?.firstOrNull()?.toByteArray()
      }
      val sigSha = if (sigBytes != null) CryptoVault.sha256Bytes(sigBytes) else "N/A"
      val perms = pi.requestedPermissions?.toList().orEmpty()
      InspectedApkInfo(
        packageName = pi.packageName,
        appName = ai.loadLabel(pm).toString(),
        versionName = pi.versionName ?: "1.0",
        versionCode = verCode,
        targetSdk = ai.targetSdkVersion,
        minSdk = minSdk,
        sourceApkPath = ai.sourceDir,
        sizeMb = sizeMb,
        permissionsCount = perms.size,
        permissionsPreview = perms.take(15),
        signingSha256 = sigSha,
        isSystemApp = isSys,
      )
    }.sortedBy { it.appName.lowercase() }
  }

  fun extractApkToShareUri(context: Context, apkInfo: InspectedApkInfo): Result<Pair<File, Uri>> {
    return runCatching {
      val src = File(apkInfo.sourceApkPath)
      require(src.exists() && src.canRead()) { "Cannot read base.apk at ${src.path}" }
      val outDir = File(context.filesDir, "vuz_exports").apply { mkdirs() }
      val safePkg = apkInfo.packageName.replace(Regex("[^A-Za-z0-9._-]"), "_")
      val outFile = File(outDir, "${safePkg}_v${apkInfo.versionName}.apk")
      src.inputStream().use { input ->
        outFile.outputStream().use { output ->
          input.copyTo(output, bufferSize = 65536)
        }
      }
      val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
      outFile to uri
    }
  }

  fun shareUriIntent(uri: Uri, mimeType: String, title: String): Intent {
    return Intent.createChooser(
      Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      },
      title,
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }

  fun runHttpRequest(
    method: String,
    url: String,
    headersText: String,
    bodyText: String,
  ): HttpTestResult {
    val t0 = System.currentTimeMillis()
    return runCatching {
      val reqBuilder = Request.Builder().url(url.trim())
      headersText.lines().forEach { line ->
        val idx = line.indexOf(':')
        if (idx > 0) {
          reqBuilder.addHeader(line.substring(0, idx).trim(), line.substring(idx + 1).trim())
        }
      }
      val cleanMethod = method.uppercase().ifBlank { "GET" }
      val body = if (cleanMethod in setOf("POST", "PUT", "PATCH")) {
        bodyText.toRequestBody("application/json; charset=utf-8".toMediaType())
      } else null
      reqBuilder.method(cleanMethod, body)
      httpClient.newCall(reqBuilder.build()).execute().use { resp ->
        val dt = System.currentTimeMillis() - t0
        val hdrs = resp.headers.toMultimap().entries.map { it.key to it.value.joinToString(", ") }
        HttpTestResult(
          statusCode = resp.code,
          latencyMs = dt,
          headers = hdrs,
          bodyPreview = resp.body?.string().orEmpty().take(4096),
        )
      }
    }.getOrElse { err ->
      HttpTestResult(0, System.currentTimeMillis() - t0, emptyList(), "", err.message)
    }
  }

  /**
   * Pure-Kotlin lossless JPEG APP1..APP15 & COM metadata stripper (removes EXIF, GPS, camera tags).
   */
  fun stripJpegMetadata(jpegBytes: ByteArray): Pair<ByteArray, Int> {
    require(jpegBytes.size >= 4 && jpegBytes[0] == 0xFF.toByte() && jpegBytes[1] == 0xD8.toByte()) {
      "Selected image is not a JPEG (SOI 0xFFD8 missing)"
    }
    val out = ByteArrayOutputStream()
    out.write(0xFF)
    out.write(0xD8)
    var idx = 2
    var strippedCount = 0
    val n = jpegBytes.size
    while (idx < n) {
      if (jpegBytes[idx] != 0xFF.toByte()) {
        out.write(jpegBytes, idx, n - idx)
        break
      }
      while (idx < n && jpegBytes[idx] == 0xFF.toByte()) idx++
      if (idx >= n) break
      val marker = jpegBytes[idx].toInt() and 0xFF
      idx++
      if (marker == 0xD9) {
        out.write(0xFF)
        out.write(0xD9)
        break
      }
      if (marker == 0xDA) {
        out.write(0xFF)
        out.write(0xDA)
        out.write(jpegBytes, idx, n - idx)
        break
      }
      if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD7) {
        out.write(0xFF)
        out.write(marker)
        continue
      }
      if (idx + 2 > n) break
      val segLen = ((jpegBytes[idx].toInt() and 0xFF) shl 8) or (jpegBytes[idx + 1].toInt() and 0xFF)
      val segEnd = idx + segLen
      require(segLen >= 2 && segEnd <= n) { "Malformed JPEG segment length" }
      if (marker in 0xE1..0xEF || marker == 0xFE) {
        strippedCount++
      } else {
        out.write(0xFF)
        out.write(marker)
        out.write(jpegBytes, idx, segLen)
      }
      idx = segEnd
    }
    return out.toByteArray() to strippedCount
  }

  fun inspectJpegExifSummary(jpegBytes: ByteArray): List<Pair<String, String>> {
    val sizeKb = jpegBytes.size / 1024.0
    val hasSoi = jpegBytes.size >= 2 && jpegBytes[0] == 0xFF.toByte() && jpegBytes[1] == 0xD8.toByte()
    val rawAscii = String(jpegBytes.take(8192).toByteArray(), Charsets.ISO_8859_1)
    val hasExif = rawAscii.contains("Exif")
    val hasXmp = rawAscii.contains("http://ns.adobe.com/xap", ignoreCase = true)
    val hasGps = rawAscii.contains("GPS")
    return listOf(
      "Format" to if (hasSoi) "JPEG (SOI Valid)" else "Non-JPEG (${jpegBytes.size} bytes)",
      "Size" to "${"%.1f".format(sizeKb)} KB",
      "EXIF Tag Present" to hasExif.toString(),
      "XMP Metadata Present" to hasXmp.toString(),
      "GPS Marker Hint" to hasGps.toString(),
      "SHA-256" to CryptoVault.sha256Bytes(jpegBytes).take(24) + "...",
    )
  }

  /**
   * Recursively scans SAF folder URI (granted via OpenDocumentTree) for empty directories & .tmp/.log files.
   */
  fun cleanEmptySafSubfolders(context: Context, treeUri: Uri): Pair<Int, Int> {
    var emptyRemoved = 0
    var scanned = 0
    val docId = DocumentsContract.getTreeDocumentId(treeUri)
    fun scanDir(parentDocId: String): Boolean {
      val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
      val childDirs = mutableListOf<String>()
      var hasFiles = false
      context.contentResolver.query(
        childrenUri,
        arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE),
        null,
        null,
        null,
      )?.use { cursor ->
        val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
        while (cursor.moveToNext()) {
          scanned++
          val cId = cursor.getString(idCol)
          val mime = cursor.getString(mimeCol)
          if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
            childDirs.add(cId)
          } else {
            hasFiles = true
          }
        }
      }
      var anySubKept = false
      for (subId in childDirs) {
        val subEmpty = scanDir(subId)
        if (subEmpty) {
          val subUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, subId)
          val deleted = runCatching { DocumentsContract.deleteDocument(context.contentResolver, subUri) }.getOrDefault(false)
          if (deleted) emptyRemoved++ else anySubKept = true
        } else {
          anySubKept = true
        }
      }
      return !hasFiles && !anySubKept
    }
    runCatching { scanDir(docId) }
    return emptyRemoved to scanned
  }
}
