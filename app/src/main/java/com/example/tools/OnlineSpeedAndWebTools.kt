package com.example.tools

import android.content.Context
import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit

data class SpeedTestResult(
  val success: Boolean,
  val downloadMbps: Double,
  val latencyMs: Long,
  val bytesTransferred: Long,
  val durationMs: Long,
  val message: String,
)

data class CacheCleanupInfo(
  val cacheFilesCount: Int,
  val cacheBytes: Long,
)

object OnlineSpeedAndWebTools {

  private val speedClient = OkHttpClient.Builder()
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .build()

  fun sanitizeTrackingUrl(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
    val query = uri.rawQuery ?: return trimmed
    val trackingKeys = setOf(
      "fbclid", "gclid", "dclid", "msclkid", "igshid", "mc_cid", "mc_eid", "si", "ref_src",
    )
    val kept = query.split("&").filter { pair ->
      val key = pair.substringBefore("=").lowercase()
      key.isNotBlank() && !key.startsWith("utm_") && key !in trackingKeys
    }
    val rebuiltQuery = if (kept.isEmpty()) null else kept.joinToString("&")
    return runCatching {
      URI(uri.scheme, uri.authority, uri.path, rebuiltQuery, uri.fragment).toString()
    }.getOrDefault(trimmed)
  }

  fun runDownloadSpeedTest(bytesToFetch: Long = 1_500_000L): SpeedTestResult {
    return runCatching {
      val pingStart = System.nanoTime()
      val pingReq = Request.Builder().url("https://www.cloudflare.com/cdn-cgi/trace").get().build()
      speedClient.newCall(pingReq).execute().use { it.body?.string() }
      val latencyMs = ((System.nanoTime() - pingStart) / 1_000_000L).coerceAtLeast(1L)

      val url = "https://speed.cloudflare.com/__down?bytes=$bytesToFetch"
      val dlReq = Request.Builder().url(url).get().build()
      val dlStart = System.nanoTime()
      var totalRead = 0L
      speedClient.newCall(dlReq).execute().use { resp ->
        if (!resp.isSuccessful) {
          return SpeedTestResult(
            success = false,
            downloadMbps = 0.0,
            latencyMs = latencyMs,
            bytesTransferred = 0L,
            durationMs = 0L,
            message = "HTTP ${resp.code} từ máy chủ đo tốc độ.",
          )
        }
        val stream = resp.body?.byteStream() ?: error("Empty response stream")
        val buf = ByteArray(16 * 1024)
        while (true) {
          val n = stream.read(buf)
          if (n <= 0) break
          totalRead += n
        }
      }
      val durationMs = ((System.nanoTime() - dlStart) / 1_000_000L).coerceAtLeast(1L)
      val mbps = (totalRead * 8.0) / (durationMs / 1000.0) / 1_000_000.0
      SpeedTestResult(
        success = true,
        downloadMbps = mbps,
        latencyMs = latencyMs,
        bytesTransferred = totalRead,
        durationMs = durationMs,
        message = "${"%.2f".format(mbps)} Mbps • Ping ${latencyMs}ms",
      )
    }.getOrElse { e ->
      SpeedTestResult(
        success = false,
        downloadMbps = 0.0,
        latencyMs = 0L,
        bytesTransferred = 0L,
        durationMs = 0L,
        message = "Lỗi đo tốc độ: ${e.message}",
      )
    }
  }

  fun inspectAppCache(context: Context): CacheCleanupInfo {
    var count = 0
    var bytes = 0L
    fun walk(dir: File?) {
      if (dir == null || !dir.exists()) return
      dir.listFiles()?.forEach { f ->
        if (f.isDirectory) walk(f)
        else {
          count++
          bytes += f.length()
        }
      }
    }
    walk(context.cacheDir)
    walk(context.externalCacheDir)
    return CacheCleanupInfo(count, bytes)
  }

  fun clearAppCache(context: Context): CacheCleanupInfo {
    fun purge(dir: File?) {
      if (dir == null || !dir.exists()) return
      dir.listFiles()?.forEach { f ->
        if (f.isDirectory) purge(f)
        f.delete()
      }
    }
    purge(context.cacheDir)
    purge(context.externalCacheDir)
    return inspectAppCache(context)
  }

  fun writeTextExportToUri(context: Context, uri: Uri, content: String): Result<Unit> = runCatching {
    val out = context.contentResolver.openOutputStream(uri) ?: error("Cannot open output stream")
    out.use { stream ->
      stream.write(content.toByteArray(Charsets.UTF_8))
      stream.flush()
    }
  }
}
