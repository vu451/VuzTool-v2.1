package com.example.data.remote

import android.content.Context
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONArray
import org.json.JSONObject

data class SelectedApkAsset(
  val name: String,
  val downloadUrl: String,
  val sha256: String,
  val sizeBytes: Long,
)

data class UpdateManifest(
  val versionCode: Long,
  val versionName: String,
  val mandatory: Boolean,
  val minVersionCode: Long,
  val releaseNotesVi: String,
  val releaseNotesEn: String,
  val sha256: String,
  val apkUrl: String,
  val sizeBytes: Long,
  val minSdk: Int,
  val signerCertSha256: String = "",
)

object VersionComparator {

  fun JSONObject.optCleanString(key: String, default: String = ""): String {
    if (!has(key) || isNull(key)) return default
    val raw = opt(key) ?: return default
    if (raw == JSONObject.NULL) return default
    val s = raw.toString().trim()
    if (s.isEmpty() || s.equals("null", ignoreCase = true) || s.equals("undefined", ignoreCase = true)) {
      return default
    }
    return s
  }

  fun sanitizeReleaseNotes(raw: String?): String {
    val cleaned = raw?.trim().orEmpty()
    if (cleaned.isEmpty() ||
      cleaned.equals("null", ignoreCase = true) ||
      cleaned.equals("undefined", ignoreCase = true) ||
      cleaned.equals("none", ignoreCase = true)
    ) {
      return ""
    }
    return cleaned
  }

  fun extractBuildNumberFromTag(tag: String): Long? {
    val clean = tag.trim().removePrefix("v").removePrefix("V")
    val match = Regex("""[-_+.](\d+)$""").find(clean) ?: return null
    return match.groupValues.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L }
  }

  fun isUpdateAvailable(
    candidateVersionCode: Long,
    runningVersionCode: Long,
    candidateVersionName: String,
    runningVersionName: String,
    isPaused: Boolean = false,
  ): Boolean {
    if (isPaused) return false
    if (candidateVersionCode > 0L && runningVersionCode > 0L) {
      return candidateVersionCode > runningVersionCode
    }
    return VuzServerClient.compareVersions(candidateVersionName, runningVersionName) > 0
  }

  fun getRunningVersionCode(context: Context): Long =
    runCatching {
      val pm = context.packageManager
      val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(
          context.packageName,
          android.content.pm.PackageManager.PackageInfoFlags.of(0L),
        )
      } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(context.packageName, 0)
      }
      PackageInfoCompat.getLongVersionCode(pkgInfo)
    }.getOrDefault(0L)

  fun parseUpdateJson(
    rawJson: String,
    supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
  ): UpdateManifest? = runCatching {
    val obj = JSONObject(rawJson)
    val versionCode = obj.optLong("versionCode", 0L)
      .takeIf { it > 0L } ?: obj.optLong("version_code", 0L)
    val versionName = obj.optCleanString("versionName")
      .ifBlank { obj.optCleanString("version_name") }
      .ifBlank { obj.optCleanString("version", "1.0.0") }
    val mandatory = obj.optBoolean("mandatory", false) || obj.optInt("mandatory", 0) == 1
    val minVersionCode = obj.optLong("minVersionCode", 1L)
      .takeIf { it > 0L } ?: obj.optLong("min_version_code", 1L)
    val notesVi = sanitizeReleaseNotes(
      obj.optCleanString("releaseNotesVi").ifBlank { obj.optCleanString("release_notes_vi") }
        .ifBlank { obj.optCleanString("releaseNotes").ifBlank { obj.optCleanString("release_notes") } },
    )
    val notesEn = sanitizeReleaseNotes(
      obj.optCleanString("releaseNotesEn").ifBlank { obj.optCleanString("release_notes_en") }
        .ifBlank { notesVi },
    )
    var apkUrl = obj.optCleanString("apkUrl").ifBlank { obj.optCleanString("apk_url") }
    var sha256 = com.example.tools.HashVerifier.normalizeSha256(
      obj.optCleanString("sha256").ifBlank { obj.optCleanString("apk_sha256") },
    )
    var signerCertSha256 = com.example.tools.HashVerifier.normalizeSha256(
      obj.optCleanString("signerCertSha256").ifBlank { obj.optCleanString("signer_cert_sha256") },
    )
    var sizeBytes = obj.optLong("sizeBytes", 0L).takeIf { it > 0L } ?: obj.optLong("size_bytes", 0L)
    val minSdk = obj.optInt("minSdk", 26).takeIf { it > 0 } ?: 26

    val assetsObj = obj.optJSONObject("assets")
    if (assetsObj != null) {
      val searchOrder = (supportedAbis + listOf("universal")).distinct()
      var matchedAsset: JSONObject? = null
      for (abi in searchOrder) {
        val candidate = assetsObj.optJSONObject(abi)
        if (candidate != null && candidate.optCleanString("url").isNotBlank()) {
          matchedAsset = candidate
          break
        }
      }
      if (matchedAsset != null) {
        apkUrl = matchedAsset.optCleanString("url", apkUrl)
        val aSha = com.example.tools.HashVerifier.normalizeSha256(matchedAsset.optCleanString("sha256"))
        if (aSha.isNotBlank()) sha256 = aSha
        val aSigner = com.example.tools.HashVerifier.normalizeSha256(
          matchedAsset.optCleanString("signerCertSha256").ifBlank { matchedAsset.optCleanString("signer_cert_sha256") },
        )
        if (aSigner.isNotBlank()) signerCertSha256 = aSigner
        val aSize = matchedAsset.optLong("sizeBytes", 0L)
        if (aSize > 0L) sizeBytes = aSize
      }
    }

    UpdateManifest(
      versionCode = versionCode,
      versionName = versionName,
      mandatory = mandatory,
      minVersionCode = minVersionCode.coerceAtLeast(1L),
      releaseNotesVi = notesVi,
      releaseNotesEn = notesEn,
      sha256 = sha256,
      apkUrl = apkUrl,
      sizeBytes = sizeBytes.coerceAtLeast(0L),
      minSdk = minSdk,
      signerCertSha256 = signerCertSha256,
    )
  }.getOrNull()

  fun selectBestApkAsset(
    assets: JSONArray?,
    supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
  ): SelectedApkAsset? {
    if (assets == null || assets.length() == 0) return null
    val parsed = buildList {
      for (i in 0 until assets.length()) {
        val a = assets.optJSONObject(i) ?: continue
        val name = a.optCleanString("name")
        if (!name.endsWith(".apk", ignoreCase = true)) continue
        val url = a.optCleanString("browser_download_url")
        if (url.isBlank()) continue
        val sha = com.example.tools.HashVerifier.normalizeSha256(
          a.optCleanString("digest").removePrefix("sha256:"),
        )
        val size = a.optLong("size", 0L).coerceAtLeast(0L)
        add(SelectedApkAsset(name = name, downloadUrl = url, sha256 = sha, sizeBytes = size))
      }
    }
    if (parsed.isEmpty()) return null

    fun score(asset: SelectedApkAsset): Int {
      val lname = asset.name.lowercase()
      var s = 0
      // Prefer signed release APKs over debug APKs
      if ("release" in lname && "unsigned" !in lname) s += 1000
      else if ("debug" in lname) s -= 2000
      // ABI priority
      var abiMatched = false
      supportedAbis.forEachIndexed { idx, abi ->
        if (!abiMatched && abi.lowercase() in lname) {
          s += (500 - idx * 50)
          abiMatched = true
        }
      }
      if (!abiMatched && "universal" in lname) s += 200
      return s
    }

    return parsed.maxByOrNull { score(it) }
  }

  fun parseSha256FromSumsText(rawSums: String, targetFileName: String): String {
    if (rawSums.isBlank() || targetFileName.isBlank()) return ""
    val lines = rawSums.lineSequence()
    for (line in lines) {
      val trimmed = line.trim()
      if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
      val parts = trimmed.split(Regex("\\s+"), limit = 2)
      if (parts.size == 2) {
        val hash = com.example.tools.HashVerifier.normalizeSha256(parts[0])
        val file = parts[1].trim().removePrefix("*").substringAfterLast('/')
        if (file.equals(targetFileName, ignoreCase = true) &&
          com.example.tools.HashVerifier.isValidSha256Hex(hash)
        ) {
          return hash
        }
      }
    }
    return ""
  }
}
