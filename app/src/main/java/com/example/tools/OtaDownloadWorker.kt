package com.example.tools

import android.content.Context
import android.os.StatFs
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class OtaDownloadWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val downloadUrl = inputData.getString(KEY_URL).orEmpty().trim()
    val expectedSha = HashVerifier.normalizeSha256(inputData.getString(KEY_EXPECTED_SHA256))
    val expectedSize = inputData.getLong(KEY_EXPECTED_SIZE, 0L).coerceAtLeast(0L)
    val expectedVersionCode = inputData.getLong(KEY_EXPECTED_VERSION_CODE, 0L).coerceAtLeast(0L)
    val expectedSignerSha = HashVerifier.normalizeSha256(inputData.getString(KEY_EXPECTED_SIGNER_SHA256))
    val versionTag = inputData.getString(KEY_VERSION).orEmpty()
      .replace(Regex("[^a-zA-Z0-9._-]"), "_")
      .ifBlank { "latest" }

    return executeOtaTransfer(
      context = applicationContext,
      downloadUrl = downloadUrl,
      expectedSha = expectedSha,
      expectedSize = expectedSize,
      expectedVersionCode = expectedVersionCode,
      expectedSignerSha = expectedSignerSha,
      versionTag = versionTag,
      isCancelled = { isStopped },
      onProgress = { pct, bytes, total, stage ->
        setProgress(
          workDataOf(
            KEY_STAGE to stage,
            KEY_PROGRESS to pct,
            KEY_BYTES to bytes,
            KEY_TOTAL_BYTES to total,
          ),
        )
      },
    )
  }

  companion object {
    fun buildPartFileName(versionTag: String, expectedVersionCode: Long, expectedSha: String): String {
      val cleanVer = versionTag.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "latest" }
      val cleanSha = HashVerifier.normalizeSha256(expectedSha).take(12).ifBlank { "unhashed" }
      val vcPart = if (expectedVersionCode > 0L) "vc$expectedVersionCode" else "vc0"
      return "ota_${cleanVer}_${vcPart}_${cleanSha}.apk.part"
    }

    fun pruneOrphanPartFiles(cacheDir: File, keepPartFileName: String) {
      val files = cacheDir.listFiles() ?: return
      for (f in files) {
        if (f.isFile && f.name.startsWith("ota_") && f.name.endsWith(".apk.part") && f.name != keepPartFileName) {
          runCatching { f.delete() }
        }
      }
    }

    private fun isAllowedTransferUrl(url: String, allowLoopbackForTest: Boolean): Boolean {
      if (SignedPluginManager.isAllowedHttpsUrl(url)) return true
      return allowLoopbackForTest &&
        (url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost"))
    }

    suspend fun executeOtaTransfer(
      context: Context,
      downloadUrl: String,
      expectedSha: String,
      expectedSize: Long,
      expectedVersionCode: Long = 0L,
      expectedSignerSha: String = "",
      versionTag: String,
      isCancelled: () -> Boolean = { false },
      allowLoopbackForTest: Boolean = false,
      onProgress: suspend (pct: Int, bytes: Long, total: Long, stage: String) -> Unit = { _, _, _, _ -> },
    ): Result {
      if (!isAllowedTransferUrl(downloadUrl, allowLoopbackForTest)) {
        return failResult(
          ERR_INVALID_URL,
          "[VZ-3001] Liên kết cập nhật không phải HTTPS hợp lệ. Hãy mở trang GitHub Releases chính thức.",
        )
      }

      val normalizedExpectedSha = HashVerifier.normalizeSha256(expectedSha)
      if (expectedSha.isNotBlank() && !HashVerifier.isValidSha256Hex(normalizedExpectedSha)) {
        return failResult(
          ERR_SHA256_MISMATCH,
          "[VZ-3002] Mã SHA-256 trong manifest cập nhật bị lỗi định dạng. Hãy thử làm mới nguồn OTA.",
        )
      }
      val normalizedExpectedSigner = HashVerifier.normalizeSha256(expectedSignerSha)

      val targetDir = File(context.filesDir, "verified_ota").apply { mkdirs() }
      val partFileName = buildPartFileName(versionTag, expectedVersionCode, normalizedExpectedSha)
      val partFile = File(context.cacheDir, partFileName)
      pruneOrphanPartFiles(context.cacheDir, partFileName)
      val finalFile = File(targetDir, "vztool-$versionTag.apk")

      val requiredBytes = (if (expectedSize > 0L) expectedSize else 40L * 1024L * 1024L) + (12L * 1024L * 1024L)
      val stat = runCatching { StatFs(targetDir.absolutePath) }.getOrNull()
      val availableBytes = when {
        stat != null && stat.blockCountLong > 0L -> stat.availableBytes
        targetDir.usableSpace > 0L -> targetDir.usableSpace
        else -> Long.MAX_VALUE
      }
      if (availableBytes < requiredBytes) {
        val needMb = (requiredBytes / (1024L * 1024L)).coerceAtLeast(1L)
        val availMb = (availableBytes / (1024L * 1024L)).coerceAtLeast(0L)
        return failResult(
          ERR_INSUFFICIENT_SPACE,
          "[VZ-3005] Bộ nhớ trống không đủ ($availMb MB khả dụng, cần ít nhất $needMb MB). Hãy dọn bộ nhớ rồi thử lại.",
        )
      }

      return try {
        val client = OkHttpClient.Builder()
          .connectTimeout(15, TimeUnit.SECONDS)
          .readTimeout(90, TimeUnit.SECONDS)
          .followRedirects(true)
          .followSslRedirects(true)
          .build()

        var attempts = 0
        var forceFresh = false
        var actualSha = ""
        var totalBytesDownloaded = 0L

        while (attempts < 2) {
          attempts += 1
          if (forceFresh && partFile.exists()) {
            partFile.delete()
          }
          val existingBytes = if (!forceFresh && partFile.exists()) partFile.length() else 0L
          val reqBuilder = Request.Builder()
            .url(downloadUrl)
            .header("User-Agent", "VzTool-Android-OTA")
            .get()
          if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
          }

          var needCleanRetry = false
          var abortResult: Result? = null

          client.newCall(reqBuilder.build()).execute().use { resp ->
            val redirectedUrl = resp.request.url.toString()
            if (!isAllowedTransferUrl(redirectedUrl, allowLoopbackForTest)) {
              partFile.delete()
              abortResult = failResult(
                ERR_INVALID_URL,
                "[VZ-3001] Máy chủ chuyển hướng tới liên kết không an toàn (${resp.request.url.host}). Đã chặn để bảo vệ thiết bị.",
              )
              return@use
            }

            if (!resp.isSuccessful && resp.code != 206) {
              if (resp.code == 416) {
                partFile.delete()
                if (attempts == 1) {
                  forceFresh = true
                  needCleanRetry = true
                  return@use
                }
              }
              abortResult = failResult(
                ERR_HTTP,
                "[VZ-3006] Máy chủ trả về mã HTTP ${resp.code} khi tải bản cập nhật. Vui lòng thử lại sau.",
              )
              return@use
            }

            val body = resp.body
            if (body == null) {
              partFile.delete()
              abortResult = failResult(ERR_NETWORK, "[VZ-3006] Dữ liệu APK OTA từ máy chủ bị trống.")
              return@use
            }

            val rangeInfo = HashVerifier.parseContentRange(resp.header("Content-Range"))
            val validResume = resp.code == 206 &&
              existingBytes > 0L &&
              rangeInfo != null &&
              rangeInfo.start == existingBytes
            if (!validResume && partFile.exists()) {
              partFile.delete()
            }

            val baseOffset = if (validResume) existingBytes else 0L
            val remainingLen = body.contentLength()
            val total = when {
              validResume && rangeInfo.total != null -> rangeInfo.total
              remainingLen > 0L -> baseOffset + remainingLen
              else -> expectedSize
            }
            val buf = ByteArray(16 * 1024)
            var downloaded = baseOffset
            var lastPct = -1

            onProgress(0, downloaded, total, STAGE_DOWNLOADING)

            body.byteStream().use { input ->
              FileOutputStream(partFile, validResume).use { out ->
                while (true) {
                  if (isCancelled()) {
                    abortResult = failResult(ERR_CANCELLED, "Đã tạm dừng tải bản cập nhật.")
                    return@use
                  }
                  val n = input.read(buf)
                  if (n <= 0) break
                  out.write(buf, 0, n)
                  downloaded += n
                  val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 99) else 50
                  if (pct != lastPct) {
                    lastPct = pct
                    onProgress(pct, downloaded, total, STAGE_DOWNLOADING)
                  }
                }
              }
            }

            onProgress(100, downloaded, total, STAGE_VERIFYING)

            actualSha = HashVerifier.computeFileSha256(partFile)
            totalBytesDownloaded = downloaded
            val shaOk = normalizedExpectedSha.isBlank() || HashVerifier.verifySha256(actualSha, normalizedExpectedSha)
            val sizeOk = expectedSize <= 0L || partFile.length() == expectedSize
            if (!shaOk || !sizeOk) {
              partFile.delete()
              if (attempts == 1 && validResume) {
                forceFresh = true
                needCleanRetry = true
              } else {
                abortResult = failResult(
                  ERR_SHA256_MISMATCH,
                  "[VZ-3002] Tệp tải về bị hỏng hoặc không khớp SHA-256 dù đã thử tải lại từ đầu (Kỳ vọng ${normalizedExpectedSha.take(12)}…, thực tế ${actualSha.take(12)}…). Hãy dùng công cụ Kiểm tra APK hoặc tải lại từ trang chính thức.",
                )
              }
            }
          }

          abortResult?.let { return it }
          if (!needCleanRetry) break
        }

        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
          partFile.copyTo(finalFile, overwrite = true)
          partFile.delete()
        }

        val sigCheck = ApkInstallManager.checkOtaSignature(
          context = context,
          otaApkFile = finalFile,
          expectedSignerSha256 = normalizedExpectedSigner,
        )
        if (!sigCheck.ok) {
          finalFile.delete()
          val errCode = when {
            sigCheck.downgradeDetected -> ERR_DOWNGRADE
            sigCheck.mismatchDetected -> ERR_SIGNATURE_MISMATCH
            else -> ERR_SIGNATURE_INVALID
          }
          return Result.failure(
            workDataOf(
              KEY_ERROR to sigCheck.reason,
              KEY_ERROR_CODE to errCode,
              KEY_RUNNING_SIGNER to sigCheck.runningSignerSha256,
              KEY_OTA_SIGNER to sigCheck.otaSignerSha256,
            ),
          )
        }

        NotificationRouter.notify(context, "✅ Vuz Tool OTA: Tải & xác thực xong v$versionTag")
        Result.success(
          workDataOf(
            KEY_FILE_PATH to finalFile.absolutePath,
            KEY_ACTUAL_SHA256 to actualSha,
            KEY_BYTES to totalBytesDownloaded,
          ),
        )
      } catch (t: Throwable) {
        NotificationRouter.notify(context, "⚠️ Vuz Tool OTA lỗi v$versionTag: ${t.javaClass.simpleName}")
        failResult(ERR_NETWORK, "[VZ-3006] Lỗi kết nối khi tải OTA: ${t.message ?: "Mất mạng"}")
      }
    }

    private fun failResult(code: String, message: String): Result =
      Result.failure(workDataOf(KEY_ERROR_CODE to code, KEY_ERROR to message))

    const val KEY_URL = "url"
    const val KEY_EXPECTED_SHA256 = "expected_sha256"
    const val KEY_EXPECTED_SIZE = "expected_size"
    const val KEY_EXPECTED_VERSION_CODE = "expected_version_code"
    const val KEY_EXPECTED_SIGNER_SHA256 = "expected_signer_sha256"
    const val KEY_VERSION = "version"
    const val KEY_STAGE = "stage"
    const val KEY_PROGRESS = "progress"
    const val KEY_BYTES = "bytes"
    const val KEY_TOTAL_BYTES = "total_bytes"
    const val KEY_FILE_PATH = "file_path"
    const val KEY_ACTUAL_SHA256 = "actual_sha256"
    const val KEY_ERROR = "error"
    const val KEY_ERROR_CODE = "error_code"
    const val KEY_RUNNING_SIGNER = "running_signer"
    const val KEY_OTA_SIGNER = "ota_signer"

    const val STAGE_DOWNLOADING = "DOWNLOADING"
    const val STAGE_VERIFYING = "VERIFYING"

    const val ERR_INVALID_URL = "INVALID_URL"
    const val ERR_INSUFFICIENT_SPACE = "INSUFFICIENT_SPACE"
    const val ERR_HTTP = "HTTP_ERROR"
    const val ERR_NETWORK = "NETWORK_ERROR"
    const val ERR_CANCELLED = "CANCELLED"
    const val ERR_SHA256_MISMATCH = "SHA256_MISMATCH"
    const val ERR_SIGNATURE_MISMATCH = "SIGNATURE_MISMATCH"
    const val ERR_SIGNATURE_INVALID = "SIGNATURE_INVALID"
    const val ERR_DOWNGRADE = "DOWNGRADE_BLOCKED"
  }
}
