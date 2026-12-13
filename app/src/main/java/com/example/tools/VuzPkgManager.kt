package com.example.tools

import android.content.Context
import android.net.Uri
import com.example.BuildConfig
import com.example.data.local.PluginEntity
import com.example.data.remote.VuzServerClient
import com.example.security.CryptoVault
import com.example.security.Ed25519Verifier
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

enum class VuzPkgTrustTier(val code: String, val labelVi: String, val labelEn: String) {
  OFFICIAL("OFFICIAL", "Chính thức (Official)", "Official"),
  VERIFIED_AUTHOR("VERIFIED_AUTHOR", "Tác giả đã ký (Verified)", "Verified Author"),
  UNVERIFIED("UNVERIFIED", "Chưa xác minh (Rủi ro)", "Unverified (Caution)"),
  ;

  companion object {
    fun fromCode(code: String): VuzPkgTrustTier =
      entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: UNVERIFIED
  }
}

data class VuzPkgFileEntry(
  val path: String,
  val sha256: String,
  val sizeBytes: Long = 0L,
)

data class VuzPkgManifest(
  val id: String,
  val name: String,
  val version: String,
  val author: String,
  val category: String,
  val description: String,
  val minAppVersion: String,
  val permissions: List<String>,
  val entrypoints: List<String>,
  val files: List<VuzPkgFileEntry>,
  val license: String,
  val sourceUrl: String,
  val signatureEd25519B64: String,
  val authorPublicKeyHex: String,
  val pluginType: VuzPluginType,
  val workflowJson: String,
)

data class VuzPkgInspectResult(
  val manifest: VuzPkgManifest,
  val trustTier: VuzPkgTrustTier,
  val archiveSha256: String,
  val totalExtractedBytes: Long,
  val extractedFiles: Map<String, ByteArray>,
)

object VuzPkgManager {

  const val MAX_ENTRIES = 100
  const val MAX_SINGLE_FILE_BYTES = 10L * 1024L * 1024L
  const val MAX_TOTAL_EXTRACTED_BYTES = 25L * 1024L * 1024L
  const val MAX_ARCHIVE_BYTES = 25L * 1024L * 1024L
  const val MAX_COMPRESSION_RATIO = 50L
  private val ID_REGEX = Regex("^[a-z0-9._-]{3,64}$")
  private val HEX64_REGEX = Regex("^[0-9a-f]{64}$")

  /**
   * Normalizes and strictly validates a ZIP entry path against Zip-Slip / traversal.
   */
  fun sanitizeRelativeEntryPath(rawName: String): Result<String> {
    if (rawName.isBlank()) return Result.failure(SecurityException("Empty archive entry name"))
    if (rawName.contains('\u0000') || rawName.contains('\\')) {
      return Result.failure(SecurityException("Unsafe path character in archive entry: $rawName"))
    }
    if (rawName.startsWith("/") || rawName.contains(":")) {
      return Result.failure(SecurityException("Absolute/drive path forbidden in .vuzpkg: $rawName"))
    }
    val segments = rawName.split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return Result.failure(SecurityException("Invalid empty path"))
    for (seg in segments) {
      if (seg == "." || seg == "..") {
        return Result.failure(SecurityException("Path traversal ('..') blocked in .vuzpkg: $rawName"))
      }
      if (seg.any { it.isISOControl() }) {
        return Result.failure(SecurityException("Control character blocked in path: $rawName"))
      }
    }
    return Result.success(segments.joinToString("/"))
  }

  /**
   * Canonical deterministic JSON bytes used when verifying Ed25519 signatures over `manifest.json`.
   */
  fun canonicalManifestSigningBytes(manifest: VuzPkgManifest): ByteArray {
    val filesArr = JSONArray().apply {
      manifest.files.sortedBy { it.path }.forEach { f ->
        put(
          JSONObject()
            .put("path", f.path)
            .put("sha256", f.sha256.lowercase())
            .put("size_bytes", f.sizeBytes)
        )
      }
    }
    val obj = JSONObject()
      .put("author", manifest.author)
      .put("author_public_key_hex", manifest.authorPublicKeyHex.lowercase())
      .put("category", manifest.category)
      .put("entrypoints", JSONArray(manifest.entrypoints))
      .put("files", filesArr)
      .put("id", manifest.id)
      .put("license", manifest.license)
      .put("min_app_version", manifest.minAppVersion)
      .put("name", manifest.name)
      .put("permissions", JSONArray(manifest.permissions))
      .put("plugin_type", manifest.pluginType.code)
      .put("source_url", manifest.sourceUrl)
      .put("version", manifest.version)
    return obj.toString().toByteArray(StandardCharsets.UTF_8)
  }

  fun parseAndInspectUri(
    context: Context,
    uri: Uri,
    officialPublicKeyHex: String = SignedPluginManager.DEFAULT_CATALOG_PUBLIC_KEY_HEX,
    currentAppVersion: String = BuildConfig.VERSION_NAME,
  ): Result<VuzPkgInspectResult> = runCatching {
    val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
      readBoundedBytes(stream, MAX_ARCHIVE_BYTES, "Archive exceeds 25 MiB limit")
    } ?: error("Không thể đọc tệp .vuzpkg từ bộ nhớ.")
    parseAndInspectBytes(
      archiveBytes = rawBytes,
      officialPublicKeyHex = officialPublicKeyHex,
      currentAppVersion = currentAppVersion,
    ).getOrThrow()
  }

  fun parseAndInspectBytes(
    archiveBytes: ByteArray,
    officialPublicKeyHex: String = SignedPluginManager.DEFAULT_CATALOG_PUBLIC_KEY_HEX,
    currentAppVersion: String = BuildConfig.VERSION_NAME,
  ): Result<VuzPkgInspectResult> = runCatching {
    require(archiveBytes.isNotEmpty()) { "Tệp .vuzpkg rỗng." }
    require(archiveBytes.size.toLong() <= MAX_ARCHIVE_BYTES) {
      "Kích thước gói .vuzpkg vượt giới hạn 25 MiB."
    }

    val archiveSha = CryptoVault.sha256Bytes(archiveBytes)
    val extracted = linkedMapOf<String, ByteArray>()
    var entryCount = 0
    var totalExtracted = 0L

    ZipInputStream(archiveBytes.inputStream()).use { zis ->
      while (true) {
        val entry: ZipEntry = zis.nextEntry ?: break
        entryCount++
        if (entryCount > MAX_ENTRIES) {
          throw SecurityException("Quá giới hạn $MAX_ENTRIES tệp trong .vuzpkg (Zip bomb guard).")
        }
        if (entry.isDirectory) {
          zis.closeEntry()
          continue
        }
        val safePath = sanitizeRelativeEntryPath(entry.name).getOrThrow()
        if (extracted.containsKey(safePath)) {
          throw SecurityException("Trùng đường dẫn tệp trong .vuzpkg: $safePath")
        }

        val buf = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var entryBytes = 0L
        while (true) {
          val read = zis.read(buf)
          if (read <= 0) break
          entryBytes += read
          totalExtracted += read
          if (entryBytes > MAX_SINGLE_FILE_BYTES) {
            throw SecurityException("Tệp '$safePath' vượt quá giới hạn 10 MiB.")
          }
          if (totalExtracted > MAX_TOTAL_EXTRACTED_BYTES) {
            throw SecurityException("Tổng dung lượng giải nén .vuzpkg vượt giới hạn 25 MiB (Zip bomb guard).")
          }
          out.write(buf, 0, read)
        }
        if (totalExtracted > 64 * 1024 && archiveBytes.isNotEmpty()) {
          val ratio = totalExtracted / archiveBytes.size.toLong().coerceAtLeast(1L)
          if (ratio > MAX_COMPRESSION_RATIO) {
            throw SecurityException("Tỷ lệ nén bất thường (${ratio}x > ${MAX_COMPRESSION_RATIO}x), chặn Zip bomb.")
          }
        }
        extracted[safePath] = out.toByteArray()
        zis.closeEntry()
      }
    }

    val manifestBytes = extracted["manifest.json"]
      ?: throw IllegalArgumentException("Thiếu tệp manifest.json ở thư mục gốc .vuzpkg.")
    val manifestObj = JSONObject(String(manifestBytes, StandardCharsets.UTF_8))

    val id = manifestObj.optString("id", "").trim().lowercase()
    require(ID_REGEX.matches(id)) { "ID plugin không hợp lệ (3-64 ký tự a-z, 0-9, ., _, -)." }
    val name = manifestObj.optString("name", "").trim()
    require(name.isNotBlank()) { "Thiếu tên gói trong manifest.json." }
    val version = manifestObj.optString("version", "").trim()
    require(version.isNotBlank()) { "Thiếu version trong manifest.json." }
    val minAppVer = manifestObj.optString("min_app_version", "1.0.0").trim().ifBlank { "1.0.0" }
    if (VuzServerClient.compareVersions(currentAppVersion, minAppVer) < 0) {
      throw IllegalStateException(
        "Gói yêu cầu Vz Tool v$minAppVer trở lên (hiện tại v$currentAppVersion)."
      )
    }

    val permissions = parseStringList(
      manifestObj.optJSONArray("permissions") ?: manifestObj.optJSONArray("capabilities")
    )
    val entrypoints = parseStringList(manifestObj.optJSONArray("entrypoints")).ifEmpty {
      listOfNotNull(manifestObj.optString("entrypoint", "").trim().takeIf { it.isNotBlank() })
    }
    entrypoints.forEach { ep ->
      if (!ep.startsWith("https://", ignoreCase = true)) {
        sanitizeRelativeEntryPath(ep).getOrThrow()
      }
    }

    val filesJson = manifestObj.optJSONArray("files")
      ?: throw IllegalArgumentException("Thiếu danh sách files và SHA-256 trong manifest.json.")
    val declaredFiles = mutableListOf<VuzPkgFileEntry>()
    for (i in 0 until filesJson.length()) {
      val fObj = filesJson.optJSONObject(i)
        ?: throw IllegalArgumentException("Phần tử files[$i] không hợp lệ.")
      val fPath = sanitizeRelativeEntryPath(fObj.optString("path", "")).getOrThrow()
      val fSha = fObj.optString("sha256", "").trim().lowercase()
      require(HEX64_REGEX.matches(fSha)) { "SHA-256 không hợp lệ cho tệp '$fPath'." }
      val fSize = fObj.optLong("size_bytes", -1L)
      val actualBytes = extracted[fPath]
        ?: throw SecurityException("Thiếu tệp đã khai báo trong .vuzpkg: $fPath")
      if (fSize >= 0L && actualBytes.size.toLong() != fSize) {
        throw SecurityException("Kích thước tệp '$fPath' không khớp manifest ($fSize != ${actualBytes.size}).")
      }
      val actualSha = CryptoVault.sha256Bytes(actualBytes)
      if (!MessageDigest.isEqual(
          actualSha.toByteArray(StandardCharsets.US_ASCII),
          fSha.toByteArray(StandardCharsets.US_ASCII),
        )
      ) {
        throw SecurityException("SHA-256 mismatch cho tệp '$fPath' (có thể đã bị sửa đổi).")
      }
      declaredFiles.add(VuzPkgFileEntry(path = fPath, sha256 = fSha, sizeBytes = actualBytes.size.toLong()))
    }

    // Reject undeclared extra payload files so nothing can hide outside manifest.files
    val allowedPaths = declaredFiles.map { it.path }.toSet() + "manifest.json"
    val extraPaths = extracted.keys.filter { it !in allowedPaths }
    if (extraPaths.isNotEmpty()) {
      throw SecurityException("Phát hiện tệp chưa khai báo trong manifest: ${extraPaths.joinToString()}")
    }

    val rawWorkflow = manifestObj.optString("workflow_json", "").ifBlank {
      manifestObj.optJSONObject("workflow")?.toString() ?: JSONObject().apply {
        put("action", if (manifestObj.optString("plugin_type").equals("THEME", true)) "apply_theme" else "vuzpkg_bundle")
        put("package_id", id)
        put("entrypoints", JSONArray(entrypoints))
      }.toString()
    }

    val manifest = VuzPkgManifest(
      id = id,
      name = name.take(80),
      version = version.take(32),
      author = manifestObj.optString("author", "Community").trim().take(64).ifBlank { "Community" },
      category = manifestObj.optString("category", "Bundle").trim().take(32).ifBlank { "Bundle" },
      description = manifestObj.optString("description", "").trim().take(400),
      minAppVersion = minAppVer,
      permissions = permissions,
      entrypoints = entrypoints,
      files = declaredFiles,
      license = manifestObj.optString("license", "UNSPECIFIED").trim().take(40).ifBlank { "UNSPECIFIED" },
      sourceUrl = manifestObj.optString("source_url", "").trim().take(240),
      signatureEd25519B64 = manifestObj.optString("signature_ed25519_b64", "").trim(),
      authorPublicKeyHex = manifestObj.optString("author_public_key_hex", "").trim().lowercase(),
      pluginType = VuzPluginType.fromCode(manifestObj.optString("plugin_type", "DECLARATIVE")),
      workflowJson = rawWorkflow,
    )

    val trustTier = verifyTrustTier(manifest, officialPublicKeyHex)
    VuzPkgInspectResult(
      manifest = manifest,
      trustTier = trustTier,
      archiveSha256 = archiveSha,
      totalExtractedBytes = totalExtracted,
      extractedFiles = extracted,
    )
  }

  fun verifyTrustTier(
    manifest: VuzPkgManifest,
    officialPublicKeyHex: String = SignedPluginManager.DEFAULT_CATALOG_PUBLIC_KEY_HEX,
  ): VuzPkgTrustTier {
    val sigB64 = manifest.signatureEd25519B64
    if (sigB64.isBlank()) return VuzPkgTrustTier.UNVERIFIED
    val sigBytes = runCatching { Ed25519Verifier.decodeBase64Url(sigB64) }.getOrNull() ?: return VuzPkgTrustTier.UNVERIFIED
    val payloadBytes = canonicalManifestSigningBytes(manifest)

    val cleanOfficial = officialPublicKeyHex.trim().lowercase()
    if (HEX64_REGEX.matches(cleanOfficial)) {
      val pubBytes = runCatching { Ed25519Verifier.hexToBytes(cleanOfficial) }.getOrNull()
      if (pubBytes != null && Ed25519Verifier.verify(pubBytes, payloadBytes, sigBytes)) {
        return VuzPkgTrustTier.OFFICIAL
      }
    }

    val authorHex = manifest.authorPublicKeyHex.trim().lowercase()
    if (HEX64_REGEX.matches(authorHex)) {
      val authorPub = runCatching { Ed25519Verifier.hexToBytes(authorHex) }.getOrNull()
      if (authorPub != null && Ed25519Verifier.verify(authorPub, payloadBytes, sigBytes)) {
        return VuzPkgTrustTier.VERIFIED_AUTHOR
      }
    }
    return VuzPkgTrustTier.UNVERIFIED
  }

  fun validateAgainstInstalled(
    manifest: VuzPkgManifest,
    trustTier: VuzPkgTrustTier,
    existing: PluginEntity?,
  ): Result<Unit> {
    if (existing == null) return Result.success(Unit)
    if (VuzServerClient.compareVersions(manifest.version, existing.version) < 0) {
      return Result.failure(
        SecurityException(
          "Chặn hạ cấp (Anti-downgrade): v${manifest.version} < bản đã cài v${existing.version}."
        )
      )
    }
    val existingSignerKey = extractStoredSignerKey(existing)
    val incomingKey = when (trustTier) {
      VuzPkgTrustTier.OFFICIAL -> SignedPluginManager.DEFAULT_CATALOG_PUBLIC_KEY_HEX
      VuzPkgTrustTier.VERIFIED_AUTHOR -> manifest.authorPublicKeyHex
      VuzPkgTrustTier.UNVERIFIED -> ""
    }
    if (existingSignerKey.isNotBlank() && !existingSignerKey.equals(incomingKey, ignoreCase = true)) {
      return Result.failure(
        SecurityException(
          "Chặn giả mạo ID '${manifest.id}': khóa tác giả mới không khớp khóa đã cài."
        )
      )
    }
    return Result.success(Unit)
  }

  fun extractStoredSignerKey(entity: PluginEntity): String {
    val fromMeta = runCatching {
      JSONObject(entity.workflowJson).optJSONObject("_vuzpkg")?.optString("signer_key_hex", "")
    }.getOrNull().orEmpty().trim().lowercase()
    if (fromMeta.isNotBlank()) return fromMeta
    return entity.signerCertSha256.trim().lowercase()
  }

  /**
   * Installs inspected `.vuzpkg` files cleanly under `filesDir/vuzpkg/<id>/<version>/`
   * without auto-executing any entrypoint. Unverified packages always remain untrusted & disabled
   * until explicitly enabled via Sandbox capability review.
   */
  fun installToStorageAndBuildEntity(
    filesDir: File,
    inspect: VuzPkgInspectResult,
    existing: PluginEntity?,
    userConfirmedUnverified: Boolean,
  ): Result<PluginEntity> = runCatching {
    val m = inspect.manifest
    if (inspect.trustTier == VuzPkgTrustTier.UNVERIFIED && !userConfirmedUnverified) {
      throw SecurityException("Gói chưa ký Ed25519 (${m.id}) cần người dùng xác nhận cảnh báo rủi ro.")
    }
    validateAgainstInstalled(m, inspect.trustTier, existing).getOrThrow()

    val pkgRoot = File(filesDir, "vuzpkg/${m.id}")
    val verDir = File(pkgRoot, m.version).apply { mkdirs() }
    val canonicalVerRoot = verDir.canonicalPath

    inspect.extractedFiles.forEach { (relPath, content) ->
      val safeRel = sanitizeRelativeEntryPath(relPath).getOrThrow()
      val target = File(verDir, safeRel).canonicalFile
      if (!target.path.startsWith(canonicalVerRoot + File.separator)) {
        throw SecurityException("Canonical path escape blocked: $safeRel")
      }
      target.parentFile?.mkdirs()
      target.writeBytes(content)
    }

    val signerKey = when (inspect.trustTier) {
      VuzPkgTrustTier.OFFICIAL -> SignedPluginManager.DEFAULT_CATALOG_PUBLIC_KEY_HEX
      VuzPkgTrustTier.VERIFIED_AUTHOR -> m.authorPublicKeyHex
      VuzPkgTrustTier.UNVERIFIED -> ""
    }

    val wrappedWorkflow = wrapWorkflowWithVuzPkgMeta(m, inspect.trustTier, inspect.archiveSha256, signerKey, verDir.absolutePath)
    val workflowSha = CryptoVault.sha256Hex(wrappedWorkflow)

    val keepPrevVer = if (existing != null && existing.version != m.version) existing.version else existing?.previousVersion.orEmpty()
    val keepPrevWorkflow = if (existing != null && existing.workflowJson != wrappedWorkflow) existing.workflowJson else existing?.previousWorkflowJson.orEmpty()

    // Never auto-exec on install; UNVERIFIED packages stay locked/untrusted until explicit sandbox review.
    val allowDefaultTrust = inspect.trustTier != VuzPkgTrustTier.UNVERIFIED && m.permissions.isEmpty() && m.pluginType != VuzPluginType.SCRIPT

    PluginEntity(
      id = m.id,
      name = m.name,
      version = m.version,
      description = m.description.ifBlank { "${inspect.trustTier.labelVi} • ${m.license}" },
      author = m.author,
      category = m.category,
      sha256 = workflowSha,
      workflowJson = wrappedWorkflow,
      isTrusted = allowDefaultTrust,
      isEnabled = allowDefaultTrust,
      pluginType = m.pluginType.code,
      status = when {
        inspect.trustTier == VuzPkgTrustTier.UNVERIFIED -> "UNVERIFIED_LOCKED"
        allowDefaultTrust -> "VUZPKG_INSTALLED"
        else -> "AWAITING_SANDBOX_GRANT"
      },
      previousVersion = keepPrevVer,
      previousWorkflowJson = keepPrevWorkflow,
      signerCertSha256 = signerKey,
      permissionsCsv = m.permissions.joinToString(","),
      downloadUrl = m.sourceUrl,
      accentHex = if (inspect.trustTier == VuzPkgTrustTier.OFFICIAL) "#00F0FF" else if (inspect.trustTier == VuzPkgTrustTier.VERIFIED_AUTHOR) "#10B981" else "#F59E0B",
      isRevoked = false,
    )
  }

  fun deletePackageStorage(filesDir: File, pluginId: String) {
    val cleanId = pluginId.trim().lowercase()
    if (!ID_REGEX.matches(cleanId)) return
    val dir = File(filesDir, "vuzpkg/$cleanId")
    if (dir.exists()) {
      dir.deleteRecursively()
    }
  }

  private fun wrapWorkflowWithVuzPkgMeta(
    m: VuzPkgManifest,
    tier: VuzPkgTrustTier,
    archiveSha: String,
    signerKey: String,
    installDir: String,
  ): String {
    val base = runCatching { JSONObject(m.workflowJson) }.getOrElse { JSONObject() }
    val meta = JSONObject()
      .put("format", "vuzpkg/1")
      .put("trust_tier", tier.code)
      .put("archive_sha256", archiveSha)
      .put("signer_key_hex", signerKey)
      .put("license", m.license)
      .put("source_url", m.sourceUrl)
      .put("entrypoints", JSONArray(m.entrypoints))
      .put("file_count", m.files.size)
      .put("install_dir", installDir)
    base.put("_vuzpkg", meta)
    return base.toString()
  }

  private fun parseStringList(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return buildList {
      for (i in 0 until arr.length()) {
        val v = arr.optString(i, "").trim()
        if (v.isNotBlank()) add(v)
      }
    }
  }

  private fun readBoundedBytes(stream: InputStream, maxBytes: Long, errorMsg: String): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0L
    while (true) {
      val n = stream.read(buf)
      if (n <= 0) break
      total += n
      if (total > maxBytes) throw SecurityException(errorMsg)
      out.write(buf, 0, n)
    }
    return out.toByteArray()
  }
}
