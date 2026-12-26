package com.example.tools

import android.content.Context
import android.net.Uri
import com.example.security.CryptoVault
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets

data class ModValidationResult(
  val valid: Boolean,
  val reasonVi: String,
  val reasonEn: String,
  val redistributable: Boolean,
)

data class ModBackupRecord(
  val modId: String,
  val displayName: String,
  val targetUriString: String,
  val originalSha256: String,
  val sizeBytes: Long,
  val backedUpAtMs: Long,
  val backupFilePath: String,
)

/**
 * Categories permitted in Vuz Tool Game Mods Hub (cosmetic & QoL only).
 * NOTE: This system strictly DOES NOT support third-party game memory injection,
 * anti-cheat bypasses, auto-aim, DRM cracks, or APK binary patching.
 */
enum class GameModCategory(val code: String, val labelVi: String, val labelEn: String) {
  THEME("theme", "Theme / Skin", "Theme / Skin"),
  HUD("hud", "HUD Thông số", "HUD Overlay"),
  MACRO("macro", "Phím tắt / Macro", "User Macro"),
  SAVE_TOOL("save_tool", "Save Tool (SAF)", "Save Tool (SAF)"),
}

/**
 * Policy-safe Mod Hub for user-owned config/theme/resource bundles & cosmetic Game Mods.
 * Strictly prohibits binary patches, memory-injection, anti-cheat bypasses, cracked APKs,
 * and closed-license redistribution. Enforces SHA-256 verified SAF backup before overwriting.
 */
object ModHubManager {

  val ALLOWED_GAME_MOD_CATEGORIES: Set<GameModCategory> = GameModCategory.entries.toSet()

  val ALLOWED_REDISTRIBUTION_LICENSES = setOf(
    "MIT",
    "Apache-2.0",
    "GPL-3.0",
    "BSD-3-Clause",
    "CC-BY-4.0",
  )

  private val DISALLOWED_EXTENSIONS = setOf(
    "apk", "dex", "so", "jar", "exe", "dll", "elf", "bin", "dylib", "oat", "vdex",
  )

  private val DISALLOWED_KEYWORDS = listOf(
    "anti-cheat", "anticheat", "bypass", "il2cpp", "frida", "gameguardian",
    "cheatengine", "libil2cpp", "xposed", "lsposed", "modmenu", "aimbot",
    "wallhack", "crack", "keygen", "drm_patch",
  )

  private val MOD_ID_REGEX = Regex("^[a-z0-9._-]{2,64}$")

  fun canRedistribute(license: String): Boolean =
    ALLOWED_REDISTRIBUTION_LICENSES.any { it.equals(license.trim(), ignoreCase = true) }

  fun validateModSubmission(
    name: String,
    license: String,
    sourceUrl: String,
    payloadText: String,
    fileNameHint: String = "",
  ): ModValidationResult {
    if (name.trim().length < 2) {
      return ModValidationResult(
        valid = false,
        reasonVi = "Tên gói mod phải có ít nhất 2 ký tự.",
        reasonEn = "Mod pack name must be at least 2 characters.",
        redistributable = false,
      )
    }
    val cleanUrl = sourceUrl.trim()
    if (cleanUrl.isNotBlank() && !cleanUrl.startsWith("https://", ignoreCase = true)) {
      return ModValidationResult(
        valid = false,
        reasonVi = "Source URL phải dùng HTTPS công khai.",
        reasonEn = "Source URL must use HTTPS.",
        redistributable = false,
      )
    }
    val ext = fileNameHint.trim().substringAfterLast('.', "").lowercase()
    if (ext.isNotBlank() && ext in DISALLOWED_EXTENSIONS) {
      return ModValidationResult(
        valid = false,
        reasonVi = "Từ chối tệp nhị phân/thực thi '.$ext'. Mod Hub chỉ hỗ trợ config/theme/resource pack văn bản hoặc .vuzpkg.",
        reasonEn = "Rejected binary/executable '.$ext'. Mod Hub only supports config/theme/resource packs.",
        redistributable = false,
      )
    }
    val combined = "$name\n$payloadText\n$fileNameHint".lowercase()
    val hit = DISALLOWED_KEYWORDS.firstOrNull { it in combined }
    if (hit != null) {
      return ModValidationResult(
        valid = false,
        reasonVi = "Vi phạm chính sách Mod Hub (từ khóa bị cấm: '$hit'). Không hỗ trợ bypass anti-cheat hay chỉnh sửa nhị phân.",
        reasonEn = "Mod Hub policy violation (prohibited marker: '$hit'). Anti-cheat bypass or binary patching is forbidden.",
        redistributable = false,
      )
    }
    val isOpenLicense = canRedistribute(license)
    return ModValidationResult(
      valid = true,
      reasonVi = if (isOpenLicense) "Hợp lệ & được phép chia sẻ ($license)." else "Hợp lệ cho dùng cá nhân (chưa khai báo giấy phép mở nên khóa chia sẻ).",
      reasonEn = if (isOpenLicense) "Valid & redistributable ($license)." else "Valid for local personal use only (sharing disabled without open license).",
      redistributable = isOpenLicense,
    )
  }

  fun buildSharePayload(
    modId: String,
    name: String,
    version: String,
    author: String,
    license: String,
    sourceUrl: String,
  ): Result<String> {
    if (!canRedistribute(license)) {
      return Result.failure(
        SecurityException(
          "Không thể chia sẻ gói có giấy phép '$license'. Chỉ hỗ trợ chia sẻ với ${ALLOWED_REDISTRIBUTION_LICENSES.joinToString()}."
        )
      )
    }
    val obj = JSONObject()
      .put("type", "vuztool_mod_share")
      .put("id", modId)
      .put("name", name)
      .put("version", version)
      .put("author", author)
      .put("license", license.trim())
      .put("source_url", sourceUrl.trim())
      .put("deep_link", "vuztool://bridge?action=open_store&tab=modhub&id=${Uri.encode(modId)}")
    return Result.success(obj.toString(2))
  }

  /**
   * Backs up raw bytes of an original target document into `filesDir/mod_backups/<modId>/`
   * before overwriting.
   */
  fun backupOriginalBytes(
    filesDir: File,
    modId: String,
    displayName: String,
    originalBytes: ByteArray,
    targetUriString: String = "",
  ): Result<ModBackupRecord> = runCatching {
    val cleanId = modId.trim().lowercase()
    require(MOD_ID_REGEX.matches(cleanId)) { "Invalid mod ID for backup: $modId" }
    val dir = File(filesDir, "mod_backups/$cleanId").apply { mkdirs() }
    val backupFile = File(dir, "original.bak")
    backupFile.writeBytes(originalBytes)
    val sha = CryptoVault.sha256Bytes(originalBytes)
    val now = System.currentTimeMillis()
    val record = ModBackupRecord(
      modId = cleanId,
      displayName = displayName.ifBlank { cleanId },
      targetUriString = targetUriString,
      originalSha256 = sha,
      sizeBytes = originalBytes.size.toLong(),
      backedUpAtMs = now,
      backupFilePath = backupFile.absolutePath,
    )
    val metaObj = JSONObject()
      .put("mod_id", record.modId)
      .put("display_name", record.displayName)
      .put("target_uri", record.targetUriString)
      .put("original_sha256", record.originalSha256)
      .put("size_bytes", record.sizeBytes)
      .put("backed_up_at_ms", record.backedUpAtMs)
      .put("backup_file_path", record.backupFilePath)
    File(dir, "meta.json").writeText(metaObj.toString(2), StandardCharsets.UTF_8)
    record
  }

  fun readBackupRecord(filesDir: File, modId: String): ModBackupRecord? {
    val cleanId = modId.trim().lowercase()
    if (!MOD_ID_REGEX.matches(cleanId)) return null
    val metaFile = File(filesDir, "mod_backups/$cleanId/meta.json")
    if (!metaFile.exists()) return null
    return runCatching {
      val o = JSONObject(metaFile.readText(StandardCharsets.UTF_8))
      ModBackupRecord(
        modId = o.getString("mod_id"),
        displayName = o.optString("display_name", cleanId),
        targetUriString = o.optString("target_uri", ""),
        originalSha256 = o.getString("original_sha256"),
        sizeBytes = o.optLong("size_bytes", 0L),
        backedUpAtMs = o.optLong("backed_up_at_ms", 0L),
        backupFilePath = o.getString("backup_file_path"),
      )
    }.getOrNull()
  }

  fun listBackups(filesDir: File): Map<String, ModBackupRecord> {
    val root = File(filesDir, "mod_backups")
    if (!root.exists() || !root.isDirectory) return emptyMap()
    val result = linkedMapOf<String, ModBackupRecord>()
    root.listFiles()?.forEach { child ->
      if (child.isDirectory) {
        readBackupRecord(filesDir, child.name)?.let { rec ->
          if (File(rec.backupFilePath).exists()) {
            result[rec.modId] = rec
          }
        }
      }
    }
    return result
  }

  /**
   * Reads & verifies the backed-up original bytes via SHA-256 before restoring.
   */
  fun readVerifiedBackupBytes(filesDir: File, modId: String): Result<Pair<ModBackupRecord, ByteArray>> = runCatching {
    val rec = readBackupRecord(filesDir, modId)
      ?: throw IllegalStateException("Chưa có bản sao lưu gốc cho gói '$modId'.")
    val bakFile = File(rec.backupFilePath)
    require(bakFile.exists()) { "Tệp sao lưu gốc không còn tồn tại." }
    val bytes = bakFile.readBytes()
    val actualSha = CryptoVault.sha256Bytes(bytes)
    if (!actualSha.equals(rec.originalSha256, ignoreCase = true)) {
      throw SecurityException("Tệp sao lưu gốc bị hỏng (SHA-256 mismatch), hủy khôi phục để bảo vệ dữ liệu.")
    }
    rec to bytes
  }

  fun backupAndApplyToUri(
    context: Context,
    modId: String,
    displayName: String,
    targetUri: Uri,
    replacementBytes: ByteArray,
  ): Result<ModBackupRecord> = runCatching {
    val originalBytes = context.contentResolver.openInputStream(targetUri)?.use { stream ->
      val out = ByteArrayOutputStream()
      val buf = ByteArray(8192)
      var total = 0L
      while (true) {
        val n = stream.read(buf)
        if (n <= 0) break
        total += n
        if (total > 16L * 1024L * 1024L) throw SecurityException("Tệp đích vượt quá giới hạn 16 MiB.")
        out.write(buf, 0, n)
      }
      out.toByteArray()
    } ?: throw IllegalStateException("Không thể đọc tệp đích qua SAF.")

    val backup = backupOriginalBytes(
      filesDir = context.filesDir,
      modId = modId,
      displayName = displayName,
      originalBytes = originalBytes,
      targetUriString = targetUri.toString(),
    ).getOrThrow()

    context.contentResolver.openOutputStream(targetUri, "wt")?.use { os ->
      os.write(replacementBytes)
      os.flush()
    } ?: throw IllegalStateException("Không thể ghi cấu hình mod vào tệp SAF đã chọn.")
    backup
  }

  fun restoreOriginalToUri(
    context: Context,
    modId: String,
    overrideUri: Uri? = null,
  ): Result<ModBackupRecord> = runCatching {
    val (rec, originalBytes) = readVerifiedBackupBytes(context.filesDir, modId).getOrThrow()
    val targetUri = overrideUri ?: Uri.parse(rec.targetUriString)
    require(targetUri.toString().isNotBlank()) { "Không có URI tệp gốc để khôi phục." }
    context.contentResolver.openOutputStream(targetUri, "wt")?.use { os ->
      os.write(originalBytes)
      os.flush()
    } ?: throw IllegalStateException("Không thể ghi lại bản gốc vào tệp SAF.")
    rec
  }
}
