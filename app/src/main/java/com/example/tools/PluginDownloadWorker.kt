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

class PluginDownloadWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val pluginId = inputData.getString(KEY_PLUGIN_ID).orEmpty().trim()
    val downloadUrl = inputData.getString(KEY_URL).orEmpty().trim()
    val expectedSha = HashVerifier.normalizeSha256(inputData.getString(KEY_EXPECTED_SHA256))
    val fileExt = inputData.getString(KEY_EXT).orEmpty().ifBlank { "bin" }

    if (pluginId.isBlank() || !SignedPluginManager.isAllowedHttpsUrl(downloadUrl)) {
      return Result.failure(workDataOf(KEY_ERROR to "Chỉ cho phép tải plugin qua HTTPS hợp lệ."))
    }
    if (inputData.getString(KEY_EXPECTED_SHA256)?.isNotBlank() == true && !HashVerifier.isValidSha256Hex(expectedSha)) {
      return Result.failure(workDataOf(KEY_ERROR to "Mã SHA-256 kỳ vọng của gói không đúng định dạng 64 ký tự hex."))
    }

    val safeName = pluginId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    val tempFile = File(applicationContext.cacheDir, "dl_${safeName}_${System.currentTimeMillis()}.tmp")
    val targetDir = File(applicationContext.filesDir, "verified_plugins").apply { mkdirs() }
    val finalFile = File(targetDir, "$safeName.$fileExt")

    return try {
      val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()
      val req = Request.Builder().url(downloadUrl).get().build()
      client.newCall(req).execute().use { resp ->
        val finalUrl = resp.request.url.toString()
        if (!SignedPluginManager.isAllowedHttpsUrl(finalUrl)) {
          tempFile.delete()
          return Result.failure(workDataOf(KEY_ERROR to "URL sau chuyển hướng không thuộc HTTPS hợp lệ."))
        }
        if (!resp.isSuccessful) {
          tempFile.delete()
          return Result.failure(workDataOf(KEY_ERROR to "HTTP ${resp.code} khi tải plugin."))
        }
        val body = resp.body ?: run {
          tempFile.delete()
          return Result.failure(workDataOf(KEY_ERROR to "Phản hồi tải xuống trống."))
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
                return Result.failure(workDataOf(KEY_ERROR to "Đã hủy tải xuống."))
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
        if (expectedSha.isNotBlank() && !HashVerifier.verifySha256(actualSha, expectedSha)) {
          tempFile.delete()
          return Result.failure(
            workDataOf(
              KEY_ERROR to "SHA-256 không khớp! Kỳ vọng ${expectedSha.take(16)}..., thực tế ${actualSha.take(16)}...",
              KEY_ACTUAL_SHA256 to actualSha,
            )
          )
        }

        if (finalFile.exists()) finalFile.delete()
        if (!tempFile.renameTo(finalFile)) {
          tempFile.copyTo(finalFile, overwrite = true)
          tempFile.delete()
        }
        setProgress(workDataOf(KEY_PROGRESS to 100, KEY_BYTES to downloaded))
        Result.success(
          workDataOf(
            KEY_FILE_PATH to finalFile.absolutePath,
            KEY_ACTUAL_SHA256 to actualSha,
            KEY_BYTES to downloaded,
          )
        )
      }
    } catch (t: Throwable) {
      tempFile.delete()
      Result.failure(workDataOf(KEY_ERROR to (t.message ?: "Lỗi tải plugin")))
    }
  }

  companion object {
    const val KEY_PLUGIN_ID = "plugin_id"
    const val KEY_URL = "url"
    const val KEY_EXPECTED_SHA256 = "expected_sha256"
    const val KEY_EXT = "file_ext"
    const val KEY_PROGRESS = "progress"
    const val KEY_BYTES = "bytes"
    const val KEY_FILE_PATH = "file_path"
    const val KEY_ACTUAL_SHA256 = "actual_sha256"
    const val KEY_ERROR = "error"
  }
}
