package com.example

import com.example.data.local.PluginEntity
import com.example.security.CryptoVault
import com.example.tools.ModHubManager
import com.example.tools.VuzPkgFileEntry
import com.example.tools.VuzPkgManager
import com.example.tools.VuzPkgManifest
import com.example.tools.VuzPkgTrustTier
import com.example.tools.VuzPluginType
import com.google.crypto.tink.subtle.Ed25519Sign
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage5VuzPkgModHubTest {

  @get:Rule
  val tmpDir = TemporaryFolder()

  private fun buildVuzPkgZip(
    entries: Map<String, ByteArray>,
  ): ByteArray {
    val bos = ByteArrayOutputStream()
    ZipOutputStream(bos).use { zos ->
      entries.forEach { (name, data) ->
        zos.putNextEntry(ZipEntry(name))
        zos.write(data)
        zos.closeEntry()
      }
    }
    return bos.toByteArray()
  }

  private fun makeSignedPackageBytes(
    id: String = "net_probe_pack",
    version: String = "1.2.0",
    minAppVersion: String = "1.0.0",
    authorKeyPair: Ed25519Sign.KeyPair? = Ed25519Sign.KeyPair.newKeyPair(),
    officialKeyPair: Ed25519Sign.KeyPair? = null,
    extraTamperedFileSha: String? = null,
  ): Pair<ByteArray, String> {
    val payloadContent = """{"action":"http_get_status","url":"https://{{input}}"}""".toByteArray(StandardCharsets.UTF_8)
    val fileSha = extraTamperedFileSha ?: CryptoVault.sha256Bytes(payloadContent)
    val authorHex = authorKeyPair?.publicKey?.joinToString("") { "%02x".format(it) }.orEmpty()
    val officialHex = officialKeyPair?.publicKey?.joinToString("") { "%02x".format(it) }.orEmpty()

    val manifestModel = VuzPkgManifest(
      id = id,
      name = "Probe Pack",
      version = version,
      author = "Kim Vu Dev",
      category = "Network",
      description = "Safe probe pack",
      minAppVersion = minAppVersion,
      permissions = emptyList(),
      entrypoints = listOf("pack/probe.json"),
      files = listOf(VuzPkgFileEntry("pack/probe.json", fileSha, payloadContent.size.toLong())),
      license = "MIT",
      sourceUrl = "https://github.com/vu451/VuzTool-v2.1",
      signatureEd25519B64 = "",
      authorPublicKeyHex = authorHex,
      pluginType = VuzPluginType.DECLARATIVE,
      workflowJson = """{"action":"http_get_status","url":"https://{{input}}"}""",
    )

    val signingBytes = VuzPkgManager.canonicalManifestSigningBytes(manifestModel)
    val signingPriv = officialKeyPair?.privateKey ?: authorKeyPair?.privateKey
    val sigB64 = if (signingPriv != null) {
      val sig = Ed25519Sign(signingPriv).sign(signingBytes)
      Base64.getUrlEncoder().withoutPadding().encodeToString(sig)
    } else ""

    val manifestJson = JSONObject()
      .put("id", manifestModel.id)
      .put("name", manifestModel.name)
      .put("version", manifestModel.version)
      .put("author", manifestModel.author)
      .put("category", manifestModel.category)
      .put("description", manifestModel.description)
      .put("min_app_version", manifestModel.minAppVersion)
      .put("permissions", JSONArray(manifestModel.permissions))
      .put("entrypoints", JSONArray(manifestModel.entrypoints))
      .put("license", manifestModel.license)
      .put("source_url", manifestModel.sourceUrl)
      .put("plugin_type", manifestModel.pluginType.code)
      .put("workflow_json", manifestModel.workflowJson)
      .put("author_public_key_hex", authorHex)
      .put("signature_ed25519_b64", sigB64)
      .put(
        "files",
        JSONArray().put(
          JSONObject()
            .put("path", "pack/probe.json")
            .put("sha256", fileSha)
            .put("size_bytes", payloadContent.size)
        )
      )
      .toString()

    val zip = buildVuzPkgZip(
      mapOf(
        "manifest.json" to manifestJson.toByteArray(StandardCharsets.UTF_8),
        "pack/probe.json" to payloadContent,
      )
    )
    return zip to officialHex
  }

  @Test
  fun officialAndVerifiedAuthorSignaturesClassifyCorrectlyAndInstallSafely() {
    val officialKp = Ed25519Sign.KeyPair.newKeyPair()
    val (officialZip, officialHex) = makeSignedPackageBytes(
      id = "official_pack",
      authorKeyPair = null,
      officialKeyPair = officialKp,
    )
    val resOfficial = VuzPkgManager.parseAndInspectBytes(
      archiveBytes = officialZip,
      officialPublicKeyHex = officialHex,
      currentAppVersion = "3.0.0",
    ).getOrThrow()
    assertEquals(VuzPkgTrustTier.OFFICIAL, resOfficial.trustTier)

    val entity = VuzPkgManager.installToStorageAndBuildEntity(
      filesDir = tmpDir.root,
      inspect = resOfficial,
      existing = null,
      userConfirmedUnverified = false,
    ).getOrThrow()
    assertTrue(entity.isTrusted)
    assertTrue(File(tmpDir.root, "vuzpkg/official_pack/1.2.0/pack/probe.json").exists())

    val authorKp = Ed25519Sign.KeyPair.newKeyPair()
    val (authorZip, _) = makeSignedPackageBytes(
      id = "author_pack",
      authorKeyPair = authorKp,
      officialKeyPair = null,
    )
    val resAuthor = VuzPkgManager.parseAndInspectBytes(
      archiveBytes = authorZip,
      officialPublicKeyHex = officialHex,
      currentAppVersion = "3.0.0",
    ).getOrThrow()
    assertEquals(VuzPkgTrustTier.VERIFIED_AUTHOR, resAuthor.trustTier)
  }

  @Test
  fun unverifiedBundleRequiresConfirmationAndStaysSandboxLocked() {
    val (unsignedZip, _) = makeSignedPackageBytes(
      id = "unsigned_pack",
      authorKeyPair = null,
      officialKeyPair = null,
    )
    val inspect = VuzPkgManager.parseAndInspectBytes(
      archiveBytes = unsignedZip,
      currentAppVersion = "3.0.0",
    ).getOrThrow()
    assertEquals(VuzPkgTrustTier.UNVERIFIED, inspect.trustTier)

    val blocked = VuzPkgManager.installToStorageAndBuildEntity(
      filesDir = tmpDir.root,
      inspect = inspect,
      existing = null,
      userConfirmedUnverified = false,
    )
    assertTrue(blocked.isFailure)

    val installed = VuzPkgManager.installToStorageAndBuildEntity(
      filesDir = tmpDir.root,
      inspect = inspect,
      existing = null,
      userConfirmedUnverified = true,
    ).getOrThrow()
    assertFalse(installed.isTrusted)
    assertFalse(installed.isEnabled)
    assertEquals("UNVERIFIED_LOCKED", installed.status)
  }

  @Test
  fun rejectsZipSlipAndZipBombAndShaMismatchAndMinVersion() {
    // 1. Zip-Slip
    val slipZip = buildVuzPkgZip(mapOf("../../evil.sh" to "echo pwn".toByteArray()))
    val slipRes = VuzPkgManager.parseAndInspectBytes(slipZip, currentAppVersion = "3.0.0")
    assertTrue(slipRes.isFailure)
    assertTrue(slipRes.exceptionOrNull()?.message.orEmpty().contains("traversal", ignoreCase = true))

    // 2. Zip bomb (too many entries > 100)
    val bombEntries = (1..105).associate { "f$it.txt" to byteArrayOf(1) }
    val bombRes = VuzPkgManager.parseAndInspectBytes(buildVuzPkgZip(bombEntries), currentAppVersion = "3.0.0")
    assertTrue(bombRes.isFailure)

    // 3. File SHA-256 mismatch
    val (tamperedShaZip, _) = makeSignedPackageBytes(extraTamperedFileSha = "0".repeat(64))
    val shaRes = VuzPkgManager.parseAndInspectBytes(tamperedShaZip, currentAppVersion = "3.0.0")
    assertTrue(shaRes.isFailure)
    assertTrue(shaRes.exceptionOrNull()?.message.orEmpty().contains("SHA-256 mismatch", ignoreCase = true))

    // 4. min_app_version too high
    val (futureZip, _) = makeSignedPackageBytes(minAppVersion = "9.9.9")
    assertTrue(VuzPkgManager.parseAndInspectBytes(futureZip, currentAppVersion = "3.0.0").isFailure)
  }

  @Test
  fun rejectsDowngradeAndAuthorIdSpoofing() {
    val authorA = Ed25519Sign.KeyPair.newKeyPair()
    val authorB = Ed25519Sign.KeyPair.newKeyPair()
    val (zipA, _) = makeSignedPackageBytes(id = "shared_pack", version = "2.0.0", authorKeyPair = authorA)
    val inspectA = VuzPkgManager.parseAndInspectBytes(zipA, currentAppVersion = "3.0.0").getOrThrow()
    val installedA = VuzPkgManager.installToStorageAndBuildEntity(
      filesDir = tmpDir.root,
      inspect = inspectA,
      existing = null,
      userConfirmedUnverified = false,
    ).getOrThrow()

    // Anti-downgrade (1.5.0 < 2.0.0)
    val (zipOld, _) = makeSignedPackageBytes(id = "shared_pack", version = "1.5.0", authorKeyPair = authorA)
    val inspectOld = VuzPkgManager.parseAndInspectBytes(zipOld, currentAppVersion = "3.0.0").getOrThrow()
    val downgrade = VuzPkgManager.installToStorageAndBuildEntity(
      filesDir = tmpDir.root,
      inspect = inspectOld,
      existing = installedA,
      userConfirmedUnverified = false,
    )
    assertTrue(downgrade.isFailure)

    // ID spoofing (same/newer version 2.1.0 signed by authorB)
    val (zipSpoof, _) = makeSignedPackageBytes(id = "shared_pack", version = "2.1.0", authorKeyPair = authorB)
    val inspectSpoof = VuzPkgManager.parseAndInspectBytes(zipSpoof, currentAppVersion = "3.0.0").getOrThrow()
    val spoof = VuzPkgManager.installToStorageAndBuildEntity(
      filesDir = tmpDir.root,
      inspect = inspectSpoof,
      existing = installedA,
      userConfirmedUnverified = false,
    )
    assertTrue(spoof.isFailure)
    assertTrue(spoof.exceptionOrNull()?.message.orEmpty().contains("giả mạo", ignoreCase = true))
  }

  @Test
  fun modHubRejectsDisallowedPayloadsAndVerifiesBackupRestoreAndLicenseSharing() {
    val badExt = ModHubManager.validateModSubmission("Native Patch", "MIT", "https://example.com", "{}", "libil2cpp.so")
    assertFalse(badExt.valid)

    val badKeyword = ModHubManager.validateModSubmission("Frida Bypass Helper", "MIT", "https://example.com", "bypass anti-cheat", "cfg.json")
    assertFalse(badKeyword.valid)

    val okMod = ModHubManager.validateModSubmission("Obsidian Theme", "MIT", "https://github.com/vu451/VuzTool-v2.1", """{"theme":"dark"}""", "theme.json")
    assertTrue(okMod.valid)
    assertTrue(okMod.redistributable)

    assertTrue(ModHubManager.buildSharePayload("mod1", "Obsidian", "1.0.0", "dev", "Apache-2.0", "https://github.com/vu451/VuzTool-v2.1").isSuccess)
    assertTrue(ModHubManager.buildSharePayload("mod1", "Closed", "1.0.0", "dev", "PERSONAL_ONLY", "").isFailure)

    // Backup & Restore fidelity + tamper detection
    val originalBytes = "original_config_line=1\n".toByteArray(StandardCharsets.UTF_8)
    val rec = ModHubManager.backupOriginalBytes(tmpDir.root, "mod1", "HUD Config", originalBytes, "content://saf/doc/1").getOrThrow()
    val (_, restoredBytes) = ModHubManager.readVerifiedBackupBytes(tmpDir.root, "mod1").getOrThrow()
    assertArrayEquals(originalBytes, restoredBytes)

    // Tamper backup file -> SHA-256 verification blocks restore
    File(rec.backupFilePath).writeBytes("corrupted".toByteArray())
    assertTrue(ModHubManager.readVerifiedBackupBytes(tmpDir.root, "mod1").isFailure)
  }
}
