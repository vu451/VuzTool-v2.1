package com.example.tools

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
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
    val versionTag = inputData.getString(KEY_VERSION).orEmpty().replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "latest" }

    if (!SignedPluginManager.isAllowedHttpsUrl(downloadUrl)) {
      return Result.failure(workDataOf(KEY_ERROR to "OTA chỉ chấp nhận URL HTTPS chính thức."))
    }

    val tempFile = File(applicationContext.cacheDir, "ota_${versionTag}_${System.currentTimeMillis()}.apk.tmp")
    val targetDir = File(applicationContext.filesDir, "verified_ota").apply { mkdirs() }
    val finalFile = File(targetDir, "kimvu-$versionTag.apk")

    return try {
      val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
      val req = Request.Builder().url(downloadUrl).get().build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          tempFile.delete()
          return Result.failure(workDataOf(KEY_ERROR to "HTTP ${resp.code} khi tải APK OTA."))
        }
        val body = resp.body ?: run {
          tempFile.delete()
          return Result.failure(workDataOf(KEY_ERROR to "Dữ liệu APK OTA trống."))
        }
        val total = body.contentLength()
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        var downloaded = 0L
        var lastPct = -1

        body.byteStream().use { input ->
          FileOutputStream(tempFile).use { out ->
            while (true) {
              if (isStopped) {
                tempFile.delete()
                return Result.failure(workDataOf(KEY_ERROR to "Đã hủy tải bản cập nhật."))
              }
              val n = input.read(buf)
              if (n <= 0) break
              out.write(buf, 0, n)
              digest.update(buf, 0, n)
              downloaded += n
              val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 99) else 50
              if (pct != lastPct) {
                lastPct = pct
                setProgress(workDataOf(KEY_PROGRESS to pct, KEY_BYTES to downloaded))
              }
            }
          }
        }

        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
        if (expectedSha.isNotBlank() && actualSha != expectedSha) {
          tempFile.delete()
          return Result.failure(workDataOf(KEY_ERROR to "Lỗi SHA-256 OTA APK! Tệp đã tự xóa để bảo vệ thiết bị."))
        }

        if (finalFile.exists()) finalFile.delete()
        if (!tempFile.renameTo(finalFile)) {
          tempFile.copyTo(finalFile, overwrite = true)
          tempFile.delete()
        }

        val sigCheck = ApkInstallManager.verifyOtaApkMatchesRunningAppSignature(applicationContext, finalFile)
        if (!sigCheck.first) {
          finalFile.delete()
          return Result.failure(workDataOf(KEY_ERROR to sigCheck.second))
        }

        setProgress(workDataOf(KEY_PROGRESS to 100, KEY_BYTES to downloaded))
        Result.success(
          workDataOf(
            KEY_FILE_PATH to finalFile.absolutePath,
            KEY_ACTUAL_SHA256 to actualSha,
          )
        )
      }
    } catch (t: Throwable) {
      tempFile.delete()
      Result.failure(workDataOf(KEY_ERROR to (t.message ?: "Lỗi tải OTA")))
    }
  }

  companion object {
    const val KEY_URL = "url"
    const val KEY_EXPECTED_SHA256 = "expected_sha256"
    const val KEY_VERSION = "version"
    const val KEY_PROGRESS = "progress"
    const val KEY_BYTES = "bytes"
    const val KEY_FILE_PATH = "file_path"
    const val KEY_ACTUAL_SHA256 = "actual_sha256"
    const val KEY_ERROR = "error"
  }
}
