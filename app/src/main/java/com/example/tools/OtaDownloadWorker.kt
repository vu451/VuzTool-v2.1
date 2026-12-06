package com.example.tools

import android.content.Context
import android.os.StatFs
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class OtaDownloadWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val downloadUrl = inputData.getString(KEY_URL).orEmpty().trim()
    val expectedSha = inputData.getString(KEY_EXPECTED_SHA256).orEmpty().trim().lowercase()
    val expectedSize = inputData.getLong(KEY_EXPECTED_SIZE, 0L).coerceAtLeast(0L)
    val versionTag = inputData.getString(KEY_VERSION).orEmpty()
      .replace(Regex("[^a-zA-Z0-9._-]"), "_")
      .ifBlank { "latest" }

    return executeOtaTransfer(
      context = applicationContext,
      downloadUrl = downloadUrl,
      expectedSha = expectedSha,
      expectedSize = expectedSize,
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

  private fun computeSha256(file: File): String = computeFileSha256(file)

  companion object {
    suspend fun executeOtaTransfer(
      context: Context,
      downloadUrl: String,
      expectedSha: String,
      expectedSize: Long,
      versionTag: String,
      isCancelled: () -> Boolean = { false },
      allowLoopbackForTest: Boolean = false,
      onProgress: suspend (pct: Int, bytes: Long, total: Long, stage: String) -> Unit = { _, _, _, _ -> },
    ): Result {
      val allowedHttps = SignedPluginManager.isAllowedHttpsUrl(downloadUrl)
      val allowedTestHttp = allowLoopbackForTest &&
        (downloadUrl.startsWith("http://127.0.0.1") || downloadUrl.startsWith("http://localhost"))
      if (!allowedHttps && !allowedTestHttp) {
        return failResult(ERR_INVALID_URL, "OTA chỉ chấp nhận URL HTTPS chính thức.")
      }

      val targetDir = File(context.filesDir, "verified_ota").apply { mkdirs() }
      val partFile = File(context.cacheDir, "ota_${versionTag}.apk.part")
      val finalFile = File(targetDir, "kimvu-$versionTag.apk")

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
          "Bộ nhớ trống không đủ ($availMb MB khả dụng, cần ít nhất $needMb MB). Hãy dọn bộ nhớ rồi thử lại.",
        )
      }

      return try {
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        val client = OkHttpClient.Builder()
          .connectTimeout(15, TimeUnit.SECONDS)
          .readTimeout(90, TimeUnit.SECONDS)
          .build()

        val reqBuilder = Request.Builder().url(downloadUrl).get()
        if (existingBytes > 0L) {
          reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
          if (!resp.isSuccessful && resp.code != 206) {
            if (resp.code == 416) partFile.delete()
            return failResult(ERR_HTTP, "Máy chủ trả về mã HTTP ${resp.code} khi tải bản cập nhật.")
          }
          val body = resp.body ?: run {
            partFile.delete()
            return failResult(ERR_NETWORK, "Dữ liệu APK OTA trống.")
          }

          val appendMode = resp.code == 206 && existingBytes > 0L
          if (!appendMode && partFile.exists()) {
            partFile.delete()
          }

          val baseOffset = if (appendMode) existingBytes else 0L
          val remainingLen = body.contentLength()
          val total = if (remainingLen > 0L) baseOffset + remainingLen else expectedSize
          val buf = ByteArray(16 * 1024)
          var downloaded = baseOffset
          var lastPct = -1

          onProgress(0, downloaded, total, STAGE_DOWNLOADING)

          body.byteStream().use { input ->
            FileOutputStream(partFile, appendMode).use { out ->
              while (true) {
                if (isCancelled()) {
                  return failResult(ERR_CANCELLED, "Đã tạm dừng tải bản cập nhật.")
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

          val actualSha = computeFileSha256(partFile)
          if (expectedSha.isNotBlank() && actualSha != expectedSha) {
            partFile.delete()
            return failResult(
              ERR_SHA256_MISMATCH,
              "Mã kiểm tra SHA-256 không khớp! Tệp đã tự xóa để đảm bảo an toàn thiết bị.",
            )
          }

          if (finalFile.exists()) finalFile.delete()
          if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
          }

          val sigCheck = ApkInstallManager.checkOtaSignature(context, finalFile)
          if (!sigCheck.ok) {
            finalFile.delete()
            return Result.failure(
              workDataOf(
                KEY_ERROR to sigCheck.reason,
                KEY_ERROR_CODE to if (sigCheck.mismatchDetected) ERR_SIGNATURE_MISMATCH else ERR_SIGNATURE_INVALID,
                KEY_RUNNING_SIGNER to sigCheck.runningSignerSha256,
                KEY_OTA_SIGNER to sigCheck.otaSignerSha256,
              ),
            )
          }

          Result.success(
            workDataOf(
              KEY_FILE_PATH to finalFile.absolutePath,
              KEY_ACTUAL_SHA256 to actualSha,
              KEY_BYTES to downloaded,
            ),
          )
        }
      } catch (t: Throwable) {
        failResult(ERR_NETWORK, "Lỗi kết nối khi tải OTA: ${t.message ?: "Mất mạng"}")
      }
    }

    private fun computeFileSha256(file: File): String {
      val digest = MessageDigest.getInstance("SHA-256")
      val buf = ByteArray(16 * 1024)
      FileInputStream(file).use { input ->
        while (true) {
          val n = input.read(buf)
          if (n <= 0) break
          digest.update(buf, 0, n)
        }
      }
      return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun failResult(code: String, message: String): Result =
      Result.failure(workDataOf(KEY_ERROR_CODE to code, KEY_ERROR to message))

    const val KEY_URL = "url"
    const val KEY_EXPECTED_SHA256 = "expected_sha256"
    const val KEY_EXPECTED_SIZE = "expected_size"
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
  }
}
