package com.example.tools

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

enum class VuzCliSyncStatus {
  UP_TO_DATE,
  OUTDATED,
  MISSING,
  UNVERIFIED,
}

enum class VuzCliFailureKind {
  OUTDATED_VUZ,
  MISSING_VUZ,
  OUTDATED_OR_MISSING_BOT,
  EXTERNAL_APPS_OR_PERMISSION,
  MISSING_PYTHON,
  CRLF_OR_PERMISSION_DENIED,
  PORT_OR_CONNECTION_REFUSED,
  TIMEOUT,
  NETWORK_OR_PKG,
}

data class BundledVuzAsset(
  val packageName: String,
  val version: String,
  val sha256: String,
  val targetPath: String,
  val scriptBytes: ByteArray,
  val executable: Boolean = true,
)

data class BundledPyToolEntry(
  val id: String,
  val name: String,
  val filename: String,
  val version: String,
  val sha256: String,
  val targetPath: String,
  val summaryVi: String,
  val summaryEn: String,
  val sampleArgs: String,
)

data class VuzCliStatusSnapshot(
  val bundledVersion: String = VuzScriptManager.FALLBACK_BUNDLED_VERSION,
  val bundledSha256: String = "",
  val installedVersion: String? = null,
  val syncStatus: VuzCliSyncStatus = VuzCliSyncStatus.UNVERIFIED,
  val lastCheckedAtMs: Long = 0L,
  val lastDetail: String = "",
)

data class VuzBotStatusSnapshot(
  val bundledVersion: String = VuzScriptManager.FALLBACK_BUNDLED_BOT_VERSION,
  val bundledSha256: String = "",
  val installedVersion: String? = null,
  val syncStatus: VuzCliSyncStatus = VuzCliSyncStatus.UNVERIFIED,
  val lastCheckedAtMs: Long = 0L,
  val lastDetail: String = "",
)

data class PyToolsBundleSnapshot(
  val tools: List<BundledPyToolEntry> = emptyList(),
  val verifiedCount: Int = 0,
  val installedInTermuxNames: Set<String> = emptySet(),
  val lastDetail: String = "",
)

data class VuzCliErrorDiagnosis(
  val kind: VuzCliFailureKind,
  val failingToken: String,
  val titleVi: String,
  val titleEn: String,
  val messageVi: String,
  val messageEn: String,
  val fixLabelVi: String,
  val fixLabelEn: String,
)

/**
 * Manages the app-bundled `vuz` CLI, `vuzbot` v1.2.0 daemon, and bundled `py_tools`
 * assets with SHA-256 verification, version comparison, multi-file atomic installer,
 * and plain-Vietnamese error diagnostics with 1-tap repair actions.
 */
object VuzScriptManager {

  const val ASSET_SCRIPT_PATH = "vuz"
  const val ASSET_META_PATH = "vuz_meta.json"
  const val TARGET_VUZ_PATH = "/data/data/com.termux/files/usr/bin/vuz"
  const val FALLBACK_BUNDLED_VERSION = "1.1.1"

  const val ASSET_BOT_PATH = "vuzbot.py"
  const val ASSET_BOT_META_PATH = "vuzbot_meta.json"
  const val TARGET_BOT_PATH = "/data/data/com.termux/files/usr/bin/vuzbot"
  const val FALLBACK_BUNDLED_BOT_VERSION = "1.2.0"

  const val ASSET_PY_TOOLS_MANIFEST = "py_tools_manifest.json"
  const val ASSET_PY_TOOLS_DIR = "py_tools"
  const val TARGET_PY_TOOLS_DIR = "\$HOME/.vuztool/py_tools"

  private val _statusState = MutableStateFlow(VuzCliStatusSnapshot())
  val statusState: StateFlow<VuzCliStatusSnapshot> = _statusState.asStateFlow()

  private val _botStatusState = MutableStateFlow(VuzBotStatusSnapshot())
  val botStatusState: StateFlow<VuzBotStatusSnapshot> = _botStatusState.asStateFlow()

  private val _pyToolsState = MutableStateFlow(PyToolsBundleSnapshot())
  val pyToolsState: StateFlow<PyToolsBundleSnapshot> = _pyToolsState.asStateFlow()

  private val semverRegex = Regex("""(\d+\.\d+(?:\.\d+)?)""")
  private val invalidArgRegex = Regex(
    """(?:lenh khong hop le|lệnh không hợp lệ|unrecognized arguments?|invalid option|unknown option|no such option)\s*:?\s*['"]?(--?[a-z0-9_-]+)?['"]?""",
    RegexOption.IGNORE_CASE,
  )

  fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { "%02x".format(it) }
  }

  fun loadAndVerifyBundledAsset(context: Context): Result<BundledVuzAsset> {
    return runCatching {
      val metaText = context.assets.open(ASSET_META_PATH).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
      val meta = JSONObject(metaText)
      val pkg = meta.optString("package", "vuz-tool-termux").trim()
      val version = meta.optString("version", "").trim()
      val expectedSha = meta.optString("sha256", "").trim().lowercase()
      val targetPath = meta.optString("target_path", TARGET_VUZ_PATH).trim()

      require(version.isNotEmpty()) { "Missing version in $ASSET_META_PATH" }
      require(expectedSha.length == 64 && expectedSha.all { it in '0'..'9' || it in 'a'..'f' }) {
        "Invalid SHA-256 format in $ASSET_META_PATH"
      }
      require(targetPath == TARGET_VUZ_PATH) { "Unexpected target_path in $ASSET_META_PATH: $targetPath" }

      val bytes = context.assets.open(ASSET_SCRIPT_PATH).use { it.readBytes() }
      val actualSha = sha256Hex(bytes).lowercase()
      if (actualSha != expectedSha) {
        throw SecurityException("Bundled vuz asset SHA-256 mismatch: expected=$expectedSha actual=$actualSha")
      }

      val cur = _statusState.value
      val recomputedSync = if (cur.installedVersion != null) {
        if (compareSemver(cur.installedVersion, version) < 0) VuzCliSyncStatus.OUTDATED else VuzCliSyncStatus.UP_TO_DATE
      } else {
        cur.syncStatus
      }
      _statusState.value = cur.copy(
        bundledVersion = version,
        bundledSha256 = expectedSha,
        syncStatus = recomputedSync,
      )

      BundledVuzAsset(
        packageName = pkg,
        version = version,
        sha256 = expectedSha,
        targetPath = targetPath,
        scriptBytes = bytes,
      )
    }
  }

  fun loadAndVerifyBundledBotAsset(context: Context): Result<BundledVuzAsset> {
    return runCatching {
      val metaText = context.assets.open(ASSET_BOT_META_PATH).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
      val meta = JSONObject(metaText)
      val pkg = meta.optString("package", "vuzbot").trim()
      val version = meta.optString("version", "").trim()
      val expectedSha = meta.optString("sha256", "").trim().lowercase()
      val targetPath = meta.optString("target_path", TARGET_BOT_PATH).trim()

      require(version.isNotEmpty()) { "Missing version in $ASSET_BOT_META_PATH" }
      require(expectedSha.length == 64 && expectedSha.all { it in '0'..'9' || it in 'a'..'f' }) {
        "Invalid SHA-256 format in $ASSET_BOT_META_PATH"
      }
      require(targetPath == TARGET_BOT_PATH) { "Unexpected target_path in $ASSET_BOT_META_PATH: $targetPath" }

      val bytes = context.assets.open(ASSET_BOT_PATH).use { it.readBytes() }
      val actualSha = sha256Hex(bytes).lowercase()
      if (actualSha != expectedSha) {
        throw SecurityException("Bundled vuzbot asset SHA-256 mismatch: expected=$expectedSha actual=$actualSha")
      }

      val cur = _botStatusState.value
      val recomputedSync = if (cur.installedVersion != null) {
        if (compareSemver(cur.installedVersion, version) < 0) VuzCliSyncStatus.OUTDATED else VuzCliSyncStatus.UP_TO_DATE
      } else {
        cur.syncStatus
      }
      _botStatusState.value = cur.copy(
        bundledVersion = version,
        bundledSha256 = expectedSha,
        syncStatus = recomputedSync,
      )

      BundledVuzAsset(
        packageName = pkg,
        version = version,
        sha256 = expectedSha,
        targetPath = targetPath,
        scriptBytes = bytes,
      )
    }
  }

  fun loadAndVerifyBundledPyTools(context: Context): Result<List<Pair<BundledPyToolEntry, BundledVuzAsset>>> {
    return runCatching {
      val manifestText = context.assets.open(ASSET_PY_TOOLS_MANIFEST)
        .bufferedReader(StandardCharsets.UTF_8)
        .use { it.readText() }
      val root = JSONObject(manifestText)
      val arr = root.optJSONArray("tools") ?: JSONArray()
      val out = mutableListOf<Pair<BundledPyToolEntry, BundledVuzAsset>>()
      val entries = mutableListOf<BundledPyToolEntry>()

      for (i in 0 until arr.length()) {
        val obj = arr.getJSONObject(i)
        val fn = obj.getString("filename").trim()
        require(Regex("""^[a-zA-Z0-9._-]+\.py$""").matches(fn)) { "Invalid py tool filename: $fn" }
        val expectedSha = obj.getString("sha256").trim().lowercase()
        require(expectedSha.length == 64 && expectedSha.all { it in '0'..'9' || it in 'a'..'f' }) {
          "Invalid SHA-256 for $fn"
        }
        val bytes = context.assets.open("$ASSET_PY_TOOLS_DIR/$fn").use { it.readBytes() }
        val actualSha = sha256Hex(bytes).lowercase()
        if (actualSha != expectedSha) {
          throw SecurityException("Bundled py tool $fn SHA-256 mismatch: expected=$expectedSha actual=$actualSha")
        }
        val targetPath = obj.optString("target_path", "$TARGET_PY_TOOLS_DIR/$fn").trim()
        val entry = BundledPyToolEntry(
          id = obj.optString("id", fn.removeSuffix(".py")),
          name = obj.optString("name", fn),
          filename = fn,
          version = obj.optString("version", "1.0.0"),
          sha256 = expectedSha,
          targetPath = targetPath,
          summaryVi = obj.optString("summary_vi", ""),
          summaryEn = obj.optString("summary_en", ""),
          sampleArgs = obj.optString("sample_args", "--help"),
        )
        entries.add(entry)
        out.add(
          entry to BundledVuzAsset(
            packageName = entry.id,
            version = entry.version,
            sha256 = expectedSha,
            targetPath = targetPath,
            scriptBytes = bytes,
            executable = true,
          ),
        )
      }

      _pyToolsState.value = _pyToolsState.value.copy(
        tools = entries,
        verifiedCount = out.size,
      )
      out
    }
  }

  fun refreshBundledMetadata(context: Context): VuzCliStatusSnapshot {
    loadAndVerifyBundledAsset(context)
    loadAndVerifyBundledBotAsset(context)
    loadAndVerifyBundledPyTools(context)
    return _statusState.value
  }

  fun compareSemver(a: String, b: String): Int {
    val pa = a.trim().removePrefix("v").split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val pb = b.trim().removePrefix("v").split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val n = maxOf(pa.size, pb.size)
    for (i in 0 until n) {
      val va = pa.getOrElse(i) { 0 }
      val vb = pb.getOrElse(i) { 0 }
      if (va != vb) return va.compareTo(vb)
    }
    return 0
  }

  fun needsUpdate(installedVersion: String?, bundledVersion: String): Boolean {
    if (installedVersion.isNullOrBlank()) return true
    return compareSemver(installedVersion, bundledVersion) < 0
  }

  fun parseInstalledVersion(stdout: String, stderr: String = "", exitCode: Int? = null): Pair<String?, VuzCliSyncStatus> {
    val bundled = _statusState.value.bundledVersion.ifBlank { FALLBACK_BUNDLED_VERSION }
    return parseToolVersionInternal(stdout, stderr, exitCode, bundled, "vuz")
  }

  fun parseInstalledBotVersion(stdout: String, stderr: String = "", exitCode: Int? = null): Pair<String?, VuzCliSyncStatus> {
    val bundled = _botStatusState.value.bundledVersion.ifBlank { FALLBACK_BUNDLED_BOT_VERSION }
    return parseToolVersionInternal(stdout, stderr, exitCode, bundled, "vuzbot")
  }

  private fun parseToolVersionInternal(
    stdout: String,
    stderr: String,
    exitCode: Int?,
    bundledVersion: String,
    binaryName: String,
  ): Pair<String?, VuzCliSyncStatus> {
    val combined = "$stdout\n$stderr".trim()
    val lower = combined.lowercase()
    if (exitCode == 127 ||
      lower.contains("$binaryName: not found") ||
      lower.contains("$binaryName: command not found") ||
      lower.contains("vuzbot_not_installed") ||
      lower.contains("no such file or directory")
    ) {
      return null to VuzCliSyncStatus.MISSING
    }
    if (invalidArgRegex.containsMatchIn(combined)) {
      return extractVersionString(stdout) to VuzCliSyncStatus.OUTDATED
    }
    val ver = extractVersionString(stdout)
    if (ver != null) {
      val status = if (compareSemver(ver, bundledVersion) < 0) VuzCliSyncStatus.OUTDATED else VuzCliSyncStatus.UP_TO_DATE
      return ver to status
    }
    return null to VuzCliSyncStatus.UNVERIFIED
  }

  private fun extractVersionString(stdout: String): String? {
    val trimmed = stdout.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("{")) {
      val obj = runCatching { JSONObject(trimmed) }.getOrNull()
      val v = obj?.optString("version", "")?.trim().orEmpty()
      if (v.isNotEmpty()) return semverRegex.find(v)?.groupValues?.getOrNull(1) ?: v
    }
    val cliMatch = Regex("""(?:vuz(?:-tool-termux)?|vuzbot)\s+v?(\d+\.\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE).find(trimmed)
    if (cliMatch != null) return cliMatch.groupValues[1]
    val firstLine = trimmed.lines().firstOrNull()?.trim().orEmpty()
    if (Regex("""^v?\d+\.\d+(?:\.\d+)?$""").matches(firstLine)) {
      return firstLine.removePrefix("v")
    }
    return null
  }

  fun observeBridgeExecResult(command: String, stdout: String, stderr: String, exitCode: Int?) {
    val cmdLower = command.trim().lowercase()
    val combined = "$stdout\n$stderr".trim()

    // Check if single or multi SHA-256 installer succeeded
    if (stdout.trim().startsWith("{")) {
      val obj = runCatching { JSONObject(stdout.trim()) }.getOrNull()
      if (obj != null && obj.optBoolean("ok", false)) {
        if (obj.has("items")) {
          val arr = obj.optJSONArray("items") ?: JSONArray()
          val pyNames = _pyToolsState.value.installedInTermuxNames.toMutableSet()
          for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val p = item.optString("path")
            val ver = item.optString("version")
            when {
              p == TARGET_VUZ_PATH -> {
                val b = _statusState.value.bundledVersion.ifBlank { FALLBACK_BUNDLED_VERSION }
                _statusState.value = _statusState.value.copy(
                  installedVersion = ver.ifBlank { b },
                  syncStatus = if (compareSemver(ver.ifBlank { b }, b) < 0) VuzCliSyncStatus.OUTDATED else VuzCliSyncStatus.UP_TO_DATE,
                  lastCheckedAtMs = System.currentTimeMillis(),
                  lastDetail = "Cập nhật SHA-256 thành công v${ver.ifBlank { b }}",
                )
              }
              p == TARGET_BOT_PATH -> {
                val b = _botStatusState.value.bundledVersion.ifBlank { FALLBACK_BUNDLED_BOT_VERSION }
                _botStatusState.value = _botStatusState.value.copy(
                  installedVersion = ver.ifBlank { b },
                  syncStatus = if (compareSemver(ver.ifBlank { b }, b) < 0) VuzCliSyncStatus.OUTDATED else VuzCliSyncStatus.UP_TO_DATE,
                  lastCheckedAtMs = System.currentTimeMillis(),
                  lastDetail = "Cập nhật VuzBot SHA-256 thành công v${ver.ifBlank { b }}",
                )
              }
              p.endsWith(".py") -> {
                pyNames.add(p.substringAfterLast('/'))
              }
            }
          }
          if (pyNames != _pyToolsState.value.installedInTermuxNames) {
            _pyToolsState.value = _pyToolsState.value.copy(
              installedInTermuxNames = pyNames,
              lastDetail = "Đã đồng bộ ${pyNames.size} py_tools qua SHA-256",
            )
          }
          return
        }
        if (obj.has("sha256") && obj.optString("path") == TARGET_VUZ_PATH) {
          val ver = obj.optString("version", _statusState.value.bundledVersion).ifBlank { FALLBACK_BUNDLED_VERSION }
          val bundled = _statusState.value.bundledVersion.ifBlank { FALLBACK_BUNDLED_VERSION }
          _statusState.value = _statusState.value.copy(
            installedVersion = ver,
            syncStatus = if (compareSemver(ver, bundled) < 0) VuzCliSyncStatus.OUTDATED else VuzCliSyncStatus.UP_TO_DATE,
            lastCheckedAtMs = System.currentTimeMillis(),
            lastDetail = "Cập nhật SHA-256 thành công v$ver",
          )
          return
        }
        if (obj.has("sha256") && obj.optString("path") == TARGET_BOT_PATH) {
          val ver = obj.optString("version", _botStatusState.value.bundledVersion).ifBlank { FALLBACK_BUNDLED_BOT_VERSION }
          val bundled = _botStatusState.value.bundledVersion.ifBlank { FALLBACK_BUNDLED_BOT_VERSION }
          _botStatusState.value = _botStatusState.value.copy(
            installedVersion = ver,
            syncStatus = if (compareSemver(ver, bundled) < 0) VuzCliSyncStatus.OUTDATED else VuzCliSyncStatus.UP_TO_DATE,
            lastCheckedAtMs = System.currentTimeMillis(),
            lastDetail = "Cập nhật VuzBot SHA-256 thành công v$ver",
          )
          return
        }
        if (obj.optBoolean("ok", false) && obj.has("tools")) {
          val arr = obj.optJSONArray("tools") ?: JSONArray()
          val found = mutableSetOf<String>()
          for (i in 0 until arr.length()) {
            val name = arr.optJSONObject(i)?.optString("name").orEmpty()
            if (name.endsWith(".py")) found.add(name)
          }
          _pyToolsState.value = _pyToolsState.value.copy(
            installedInTermuxNames = found,
            lastDetail = "Termux có ${found.size} công cụ Python",
          )
          return
        }
      }
    }

    if (cmdLower.contains("--bot-") || cmdLower.startsWith("vuzbot") || combined.lowercase().contains("vuzbot_not_installed")) {
      val (ver, status) = parseInstalledBotVersion(stdout, stderr, exitCode)
      if (ver != null || status == VuzCliSyncStatus.MISSING || status == VuzCliSyncStatus.OUTDATED) {
        _botStatusState.value = _botStatusState.value.copy(
          installedVersion = ver,
          syncStatus = status,
          lastCheckedAtMs = System.currentTimeMillis(),
          lastDetail = combined.lines().firstOrNull { it.isNotBlank() }.orEmpty().take(120),
        )
      }
      if (!invalidArgRegex.containsMatchIn(combined)) return
    }

    if (cmdLower.startsWith("vuz") || invalidArgRegex.containsMatchIn(combined) || combined.lowercase().contains("vuz: not found")) {
      val (ver, status) = parseInstalledVersion(stdout, stderr, exitCode)
      if (ver != null || status == VuzCliSyncStatus.MISSING || status == VuzCliSyncStatus.OUTDATED) {
        _statusState.value = _statusState.value.copy(
          installedVersion = ver,
          syncStatus = status,
          lastCheckedAtMs = System.currentTimeMillis(),
          lastDetail = combined.lines().firstOrNull { it.isNotBlank() }.orEmpty().take(120),
        )
      }
    }
  }

  fun setStatusForTesting(snapshot: VuzCliStatusSnapshot) {
    _statusState.value = snapshot
  }

  fun setBotStatusForTesting(snapshot: VuzBotStatusSnapshot) {
    _botStatusState.value = snapshot
  }

  fun resetStatusForTesting() {
    _statusState.value = VuzCliStatusSnapshot()
    _botStatusState.value = VuzBotStatusSnapshot()
    _pyToolsState.value = PyToolsBundleSnapshot()
  }

  /**
   * Builds a Python 3 stdin installer that verifies SHA-256 in Kotlin AND recomputes SHA-256
   * inside Termux before atomically writing [targetPath]. Never writes target on mismatch.
   */
  fun buildVerifiedInstallerStdin(
    scriptBytes: ByteArray,
    expectedSha256: String,
    expectedVersion: String,
    targetPath: String = TARGET_VUZ_PATH,
  ): Result<String> {
    val cleanExpected = expectedSha256.trim().lowercase()
    if (cleanExpected.length != 64 || !cleanExpected.all { it in '0'..'9' || it in 'a'..'f' }) {
      return Result.failure(IllegalArgumentException("Invalid expected SHA-256 digest"))
    }
    val actualSha = sha256Hex(scriptBytes).lowercase()
    if (actualSha != cleanExpected) {
      return Result.failure(
        SecurityException("Refused update: bundled asset SHA-256 mismatch (expected=$cleanExpected actual=$actualSha)"),
      )
    }
    val b64 = Base64.getEncoder().encodeToString(scriptBytes)
    val safeVersion = expectedVersion.replace("\"", "").trim().ifBlank { FALLBACK_BUNDLED_VERSION }
    val safeTarget = targetPath.replace("\"", "").trim()
    val installer = """
      import base64, hashlib, json, os, sys
      EXPECTED_SHA = "$cleanExpected"
      EXPECTED_VER = "$safeVersion"
      TARGET = os.path.expandvars(os.path.expanduser("$safeTarget"))
      PAYLOAD_B64 = "$b64"
      raw = base64.b64decode(PAYLOAD_B64)
      actual = hashlib.sha256(raw).hexdigest().lower()
      if actual != EXPECTED_SHA:
          print(json.dumps({"ok": False, "error": "SHA256_MISMATCH", "expected": EXPECTED_SHA, "actual": actual}), file=sys.stderr)
          sys.exit(3)
      parent = os.path.dirname(TARGET)
      os.makedirs(parent, exist_ok=True)
      tmp = os.path.join(parent, f".vuz.tmp.{os.getpid()}")
      with open(tmp, "wb") as f:
          f.write(raw)
      os.chmod(tmp, 0o755)
      os.replace(tmp, TARGET)
      print(json.dumps({"ok": True, "version": EXPECTED_VER, "sha256": actual, "path": TARGET}))
    """.trimIndent() + "\n"
    return Result.success(installer)
  }

  /**
   * Builds a multi-file atomic STDIN installer for updating `vuz`, `vuzbot`, and `py_tools`
   * in a single RUN_COMMAND execution. Validates EVERY item's SHA-256 before writing ANY file.
   */
  fun buildVerifiedMultiInstallerStdin(items: List<BundledVuzAsset>): Result<String> {
    if (items.isEmpty()) return Result.failure(IllegalArgumentException("No assets supplied"))
    val pyEntries = mutableListOf<String>()
    for (item in items) {
      val cleanExpected = item.sha256.trim().lowercase()
      if (cleanExpected.length != 64 || !cleanExpected.all { it in '0'..'9' || it in 'a'..'f' }) {
        return Result.failure(IllegalArgumentException("Invalid SHA-256 for ${item.packageName}"))
      }
      val actual = sha256Hex(item.scriptBytes).lowercase()
      if (actual != cleanExpected) {
        return Result.failure(SecurityException("SHA-256 mismatch for ${item.packageName}"))
      }
      val nameB64 = Base64.getEncoder().encodeToString(item.packageName.toByteArray(StandardCharsets.UTF_8))
      val verB64 = Base64.getEncoder().encodeToString(item.version.toByteArray(StandardCharsets.UTF_8))
      val targetB64 = Base64.getEncoder().encodeToString(item.targetPath.toByteArray(StandardCharsets.UTF_8))
      val payloadB64 = Base64.getEncoder().encodeToString(item.scriptBytes)
      val mode = if (item.executable) 493 else 420 // 0o755 vs 0o644
      pyEntries.add(
        """{"name": base64.b64decode("$nameB64").decode("utf-8"), "version": base64.b64decode("$verB64").decode("utf-8"), "sha256": "$cleanExpected", "target": base64.b64decode("$targetB64").decode("utf-8"), "b64": "$payloadB64", "mode": $mode}""",
      )
    }
    val installer = """
      import base64, hashlib, json, os, sys
      ITEMS = [${pyEntries.joinToString(", ")}]
      decoded = []
      for item in ITEMS:
          raw = base64.b64decode(item["b64"])
          actual = hashlib.sha256(raw).hexdigest().lower()
          if actual != item["sha256"]:
              print(json.dumps({"ok": False, "error": "SHA256_MISMATCH", "name": item["name"], "expected": item["sha256"], "actual": actual}), file=sys.stderr)
              sys.exit(3)
          target = os.path.expandvars(os.path.expanduser(item["target"]))
          decoded.append((item, raw, actual, target))
      results = []
      for item, raw, actual, target in decoded:
          parent = os.path.dirname(target)
          os.makedirs(parent, exist_ok=True)
          tmp = os.path.join(parent, f".vuz.tmp.{os.getpid()}.{os.path.basename(target)}")
          with open(tmp, "wb") as f:
              f.write(raw)
          os.chmod(tmp, int(item.get("mode", 0o755)))
          os.replace(tmp, target)
          results.append({"name": item["name"], "version": item["version"], "sha256": actual, "path": target})
      print(json.dumps({"ok": True, "count": len(results), "items": results}))
    """.trimIndent() + "\n"
    return Result.success(installer)
  }

  /**
   * Produces a plain-Vietnamese + English user-facing diagnosis with 1-tap fix label whenever
   * Termux execution fails because `vuz` or `vuzbot` is outdated, missing, or blocked.
   */
  fun diagnoseCliFailure(
    command: String,
    stdout: String,
    stderr: String,
    exitCode: Int?,
  ): VuzCliErrorDiagnosis? {
    val combined = "$stderr\n$stdout".trim()
    if (combined.isBlank() && (exitCode == null || exitCode == 0)) return null
    val lower = combined.lowercase()
    val cmdLower = command.trim().lowercase()

    // 0. Missing VuzBot
    if (lower.contains("vuzbot_not_installed") ||
      lower.contains("vuzbot: not found") ||
      (cmdLower.startsWith("vuzbot") && (exitCode == 127 || lower.contains("not found")))
    ) {
      val botVer = _botStatusState.value.bundledVersion.ifBlank { FALLBACK_BUNDLED_BOT_VERSION }
      return VuzCliErrorDiagnosis(
        kind = VuzCliFailureKind.OUTDATED_OR_MISSING_BOT,
        failingToken = "vuzbot",
        titleVi = "Chưa cài hoặc cũ VuzBot trong Termux",
        titleEn = "VuzBot is missing or outdated in Termux",
        messageVi = "Không tìm thấy VuzBot (/data/data/com.termux/files/usr/bin/vuzbot). Nhấn nút sửa để cài bản v$botVer có xác thực SHA-256.",
        messageEn = "VuzBot is missing in Termux. Tap Fix to install v$botVer with SHA-256 verification.",
        fixLabelVi = "Cài VuzBot ngay (v$botVer)",
        fixLabelEn = "Install VuzBot (v$botVer)",
      )
    }

    // 1. Outdated `vuz` rejecting new options
    val argMatch = invalidArgRegex.find(combined)
    if (argMatch != null) {
      val token = argMatch.groupValues.getOrNull(1).orEmpty().ifBlank {
        command.trim().split(Regex("\\s+")).firstOrNull { it.startsWith("--") }.orEmpty()
      }
      val bundledVer = _statusState.value.bundledVersion.ifBlank { FALLBACK_BUNDLED_VERSION }
      return VuzCliErrorDiagnosis(
        kind = VuzCliFailureKind.OUTDATED_VUZ,
        failingToken = token,
        titleVi = "Script vuz trong Termux đã cũ",
        titleEn = "Termux vuz script is outdated",
        messageVi = buildString {
          append("Termux báo lệnh không hợp lệ")
          if (token.isNotBlank()) append(" ($token)")
          append(" vì file /data/data/com.termux/files/usr/bin/vuz đang là bản cũ. ")
          append("Nhấn nút sửa để cập nhật lên bản v$bundledVer (kiểm tra SHA-256 tự động).")
        },
        messageEn = buildString {
          append("Termux rejected ")
          append(token.ifBlank { "the CLI option" })
          append(" because /data/data/com.termux/files/usr/bin/vuz is outdated. ")
          append("Tap Fix to update to v$bundledVer with SHA-256 verification.")
        },
        fixLabelVi = "Cập nhật vuz ngay (v$bundledVer)",
        fixLabelEn = "Update vuz Now (v$bundledVer)",
      )
    }

    // 1.5. Missing Python 3 (must precede generic exitCode == 127 check)
    if (lower.contains("python3: not found") ||
      lower.contains("python3: command not found") ||
      lower.contains("no such file or directory: '/data/data/com.termux/files/usr/bin/python3'") ||
      lower.contains("no module named")
    ) {
      return VuzCliErrorDiagnosis(
        kind = VuzCliFailureKind.MISSING_PYTHON,
        failingToken = "python3",
        titleVi = "Termux thiếu Python 3 hoặc gói phụ thuộc",
        titleEn = "Python 3 is missing in Termux",
        messageVi = "Mở Termux và chạy lệnh cài Python 3 (`pkg update -y && pkg install -y python`) rồi thử lại.",
        messageEn = "Open Termux and install Python 3 (`pkg update -y && pkg install -y python`), then retry.",
        fixLabelVi = "Cài Python 3 qua Termux",
        fixLabelEn = "Install Python 3 in Termux",
      )
    }

    // 2. Missing `vuz` binary
    if (exitCode == 127 ||
      lower.contains("vuz: not found") ||
      lower.contains("vuz: command not found") ||
      (cmdLower.startsWith("vuz") && (lower.contains("not found") || lower.contains("no such file")))
    ) {
      val bundledVer = _statusState.value.bundledVersion.ifBlank { FALLBACK_BUNDLED_VERSION }
      return VuzCliErrorDiagnosis(
        kind = VuzCliFailureKind.MISSING_VUZ,
        failingToken = "vuz",
        titleVi = "Chưa cài lệnh vuz trong Termux",
        titleEn = "Termux vuz script not installed",
        messageVi = "Không tìm thấy lệnh 'vuz' trong Termux (/data/data/com.termux/files/usr/bin/vuz). Nhấn nút bên dưới để cài bản v$bundledVer (xác thực SHA-256).",
        messageEn = "The 'vuz' CLI is missing in Termux (/data/data/com.termux/files/usr/bin/vuz). Tap below to install v$bundledVer with SHA-256 verification.",
        fixLabelVi = "Cài đặt vuz ngay (v$bundledVer)",
        fixLabelEn = "Install vuz Now (v$bundledVer)",
      )
    }

    // 3. allow-external-apps=true or RUN_COMMAND permission failure
    if (lower.contains("allow-external-apps") || lower.contains("run_command")) {
      return VuzCliErrorDiagnosis(
        kind = VuzCliFailureKind.EXTERNAL_APPS_OR_PERMISSION,
        failingToken = "allow-external-apps",
        titleVi = "Termux chưa cho phép nhận lệnh từ app ngoài",
        titleEn = "Termux blocked external app command",
        messageVi = "Cần bật allow-external-apps=true trong ~/.termux/termux.properties và cấp quyền RUN_COMMAND cho Vz Tool. Hoặc sao chép lệnh sửa 1 dòng dán vào Termux.",
        messageEn = "Enable allow-external-apps=true in ~/.termux/termux.properties and grant RUN_COMMAND permission, or paste the 1-line fix command in Termux.",
        fixLabelVi = "Mở Setup Center để sửa",
        fixLabelEn = "Open Setup Center to Fix",
      )
    }

    // 5. CRLF bad interpreter / Permission denied
    if (lower.contains("bad interpreter") ||
      lower.contains("^m") ||
      (lower.contains("permission denied") && (cmdLower.contains("vuz") || cmdLower.contains(".py")))
    ) {
      return VuzCliErrorDiagnosis(
        kind = VuzCliFailureKind.CRLF_OR_PERMISSION_DENIED,
        failingToken = "chmod/crlf",
        titleVi = "Lỗi quyền chạy hoặc ký tự xuống dòng CRLF",
        titleEn = "Executable permission or CRLF line-ending error",
        messageVi = "File script bị mất quyền thực thi hoặc dính ký tự Windows (\\r\\n). Nhấn nút sửa để ghi đè bản chuẩn LF và chmod +x.",
        messageEn = "The script lost execute permission or has CRLF endings. Tap Fix to reinstall clean LF bytes with chmod +x.",
        fixLabelVi = "Sửa quyền & cài lại vuz",
        fixLabelEn = "Repair & Reinstall vuz",
      )
    }

    // 6. Local server / gateway connection refused
    if (lower.contains("connection refused") || lower.contains("econnrefused") || lower.contains("failed to connect")) {
      return VuzCliErrorDiagnosis(
        kind = VuzCliFailureKind.PORT_OR_CONNECTION_REFUSED,
        failingToken = "127.0.0.1",
        titleVi = "Không kết nối được server cục bộ",
        titleEn = "Local server connection refused",
        messageVi = "Dịch vụ ở cổng mục tiêu chưa chạy. Bạn có thể bật ngay Local Server tích hợp sẵn trong app (không cần Termux!) hoặc khởi động VuzBot.",
        messageEn = "Target loopback service is offline. You can start the built-in in-app Local Server (no Termux needed!) or launch VuzBot.",
        fixLabelVi = "Mở Setup / Server",
        fixLabelEn = "Open Setup / Server",
      )
    }

    // 7. Command timeout / killed
    if (exitCode == 124 || exitCode == 137 || lower.contains("timed out") || lower.contains("timeout")) {
      return VuzCliErrorDiagnosis(
        kind = VuzCliFailureKind.TIMEOUT,
        failingToken = "timeout",
        titleVi = "Lệnh Termux bị quá thời gian hoặc bị Android tắt",
        titleEn = "Termux command timed out or was killed",
        messageVi = "Tắt tối ưu pin (Battery Unrestricted) cho Termux & Vz Tool để Android không đóng tiến trình nền.",
        messageEn = "Set Battery optimization to Unrestricted for Termux and Vz Tool so Android stops killing background jobs.",
        fixLabelVi = "Mở Setup Center",
        fixLabelEn = "Open Setup Center",
      )
    }

    // 8. Network / apt / dpkg lock issues
    if (lower.contains("could not resolve host") || lower.contains("dpkg was interrupted") || lower.contains("unable to lock")) {
      return VuzCliErrorDiagnosis(
        kind = VuzCliFailureKind.NETWORK_OR_PKG,
        failingToken = "pkg/network",
        titleVi = "Lỗi mạng hoặc khóa gói pkg/dpkg trong Termux",
        titleEn = "Termux network or dpkg lock error",
        messageVi = "Kiểm tra mạng Internet, hoặc sao chép lệnh sửa `dpkg --configure -a && pkg update -y` dán vào Termux.",
        messageEn = "Check your internet connection, or paste `dpkg --configure -a && pkg update -y` into Termux.",
        fixLabelVi = "Xem hướng dẫn sửa",
        fixLabelEn = "View Repair Steps",
      )
    }

    return null
  }

  /**
   * Copy-pasteable 1-line command for Termux that safely enables `allow-external-apps=true`
   * without clobbering existing properties, reloads Termux settings, and ensures Python 3 exists.
   */
  fun oneLineTermuxBootstrapCommand(): String =
    "mkdir -p ~/.termux ~/.vuztool/py_tools && (grep -qxF 'allow-external-apps=true' ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps=true' >> ~/.termux/termux.properties) && termux-reload-settings && (command -v python3 >/dev/null 2>&1 || (pkg update -y && pkg install -y python)) && python3 --version && echo 'VUZ_TERMUX_READY'"

  /**
   * One-line copyable fix command tailored to a specific [VuzCliFailureKind].
   */
  fun copyableFixCommandFor(kind: VuzCliFailureKind): String = when (kind) {
    VuzCliFailureKind.EXTERNAL_APPS_OR_PERMISSION -> oneLineTermuxBootstrapCommand()
    VuzCliFailureKind.MISSING_PYTHON -> "pkg update -y && pkg install -y python && python3 --version"
    VuzCliFailureKind.CRLF_OR_PERMISSION_DENIED -> "chmod +x /data/data/com.termux/files/usr/bin/vuz /data/data/com.termux/files/usr/bin/vuzbot 2>/dev/null; ls -l /data/data/com.termux/files/usr/bin/vuz"
    VuzCliFailureKind.NETWORK_OR_PKG -> "dpkg --configure -a && pkg update -y"
    VuzCliFailureKind.PORT_OR_CONNECTION_REFUSED -> "vuz --bot-status --json || echo 'Start built-in Local Server inside Vz Tool app'"
    VuzCliFailureKind.TIMEOUT -> "termux-wake-lock && echo 'Wake lock enabled'"
    else -> oneLineTermuxBootstrapCommand()
  }

  /**
   * Safe one-shot JSON health check command inspecting python3, vuz, vuzbot, py_tools, and properties.
   */
  fun buildFullHealthCheckCommand(): String =
    "python3 -c 'import json,os,shutil; p=os.path.expanduser(\"~/.termux/termux.properties\"); txt=open(p).read() if os.path.exists(p) else \"\"; d=os.path.expanduser(\"~/.vuztool/py_tools\"); print(json.dumps({\"ok\":True,\"python\":shutil.which(\"python3\") is not None,\"vuz\":shutil.which(\"vuz\") is not None,\"vuzbot\":shutil.which(\"vuzbot\") is not None,\"allow_external_apps\":\"allow-external-apps=true\" in txt,\"py_tools\":sorted(os.listdir(d)) if os.path.isdir(d) else []}))'"

  /**
   * Generates a Base64-safe Python 3 STDIN script that upserts a single exported variable inside
   * `~/.vuztool/env.sh` with strict `0600` permissions — keeping raw secrets out of argv & shell history.
   */
  fun buildTermuxEnvExportStdin(envVarName: String, rawSecret: String): Result<String> {
    val cleanName = envVarName.trim().uppercase()
    if (!Regex("""^[A-Z][A-Z0-9_]{1,48}$""").matches(cleanName)) {
      return Result.failure(IllegalArgumentException("Invalid env var name: $envVarName"))
    }
    if (rawSecret.isBlank()) {
      return Result.failure(IllegalArgumentException("Secret value is empty"))
    }
    val valB64 = Base64.getEncoder().encodeToString(rawSecret.toByteArray(StandardCharsets.UTF_8))
    val script = """
      import base64, json, os, shlex
      key = "$cleanName"
      val = base64.b64decode("$valB64").decode("utf-8")
      env_dir = os.path.expanduser("~/.vuztool")
      os.makedirs(env_dir, mode=0o700, exist_ok=True)
      env_path = os.path.join(env_dir, "env.sh")
      lines = []
      if os.path.exists(env_path):
          with open(env_path, "r", encoding="utf-8") as f:
              lines = [ln for ln in f.read().splitlines() if not ln.startswith(f"export {key}=")]
      lines.append(f"export {key}={shlex.quote(val)}")
      tmp = env_path + f".tmp.{os.getpid()}"
      fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
      with os.fdopen(fd, "w", encoding="utf-8") as f:
          f.write("\n".join(lines) + "\n")
      os.chmod(tmp, 0o600)
      os.replace(tmp, env_path)
      print(json.dumps({"ok": True, "env_var": key, "path": env_path, "mode": "0600"}))
    """.trimIndent() + "\n"
    return Result.success(script)
  }
}
