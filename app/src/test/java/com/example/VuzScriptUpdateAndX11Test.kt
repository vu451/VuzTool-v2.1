package com.example

import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.AppLanguage
import com.example.tools.PolicyEngine
import com.example.tools.PolicyRequest
import com.example.tools.PolicyTier
import com.example.tools.PrivilegeAndTermuxBridge
import com.example.tools.TermuxExecState
import com.example.tools.TermuxX11Manager
import com.example.tools.VuzCliFailureKind
import com.example.tools.VuzCliStatusSnapshot
import com.example.tools.VuzCliSyncStatus
import com.example.tools.VuzScriptManager
import com.example.ui.components.VuzCliDiagnosticBanner
import com.example.ui.components.VuzCliVersionCard
import com.example.ui.theme.VuzToolTheme
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VuzScriptUpdateAndX11Test {

  @get:Rule
  val composeRule = createComposeRule()

  @Before
  fun setUp() {
    VuzScriptManager.resetStatusForTesting()
  }

  @After
  fun tearDown() {
    VuzScriptManager.resetStatusForTesting()
  }

  @Test
  fun bundledVuzAsset_loadsVerifiesSha256AndRejectsTamperedDigest() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val asset = VuzScriptManager.loadAndVerifyBundledAsset(ctx).getOrThrow()

    assertEquals(BuildConfig.VERSION_NAME, asset.version)
    assertEquals(VuzScriptManager.TARGET_VUZ_PATH, asset.targetPath)
    assertEquals(asset.sha256, VuzScriptManager.sha256Hex(asset.scriptBytes))
    assertTrue(asset.scriptBytes.isNotEmpty())

    val okStdin = VuzScriptManager.buildVerifiedInstallerStdin(
      scriptBytes = asset.scriptBytes,
      expectedSha256 = asset.sha256,
      expectedVersion = asset.version,
    )
    assertTrue(okStdin.isSuccess)
    val pyCode = okStdin.getOrThrow()
    assertTrue(pyCode.contains("EXPECTED_SHA = \"${asset.sha256}\""))
    assertTrue(pyCode.contains("SHA256_MISMATCH"))
    assertTrue(pyCode.contains("sys.exit(3)"))

    // Mismatched SHA-256 must abort before generating installer payload
    val tampered = VuzScriptManager.buildVerifiedInstallerStdin(
      scriptBytes = asset.scriptBytes,
      expectedSha256 = "0".repeat(64),
      expectedVersion = asset.version,
    )
    assertTrue(tampered.isFailure)
    assertTrue(tampered.exceptionOrNull() is SecurityException)
  }

  @Test
  fun versionComparisonAndParsing_handlesMissingOutdatedAndSynced() {
    assertTrue(VuzScriptManager.needsUpdate(null, "1.1.1"))
    assertTrue(VuzScriptManager.needsUpdate("", "1.1.1"))
    assertTrue(VuzScriptManager.needsUpdate("1.0.0", "1.1.1"))
    assertTrue(VuzScriptManager.needsUpdate("1.1.0", "1.1.1"))
    assertFalse(VuzScriptManager.needsUpdate("1.1.1", "1.1.1"))
    assertFalse(VuzScriptManager.needsUpdate("1.2.0", "1.1.1"))

    val missing = VuzScriptManager.parseInstalledVersion("", "bash: vuz: not found", 127)
    assertNull(missing.first)
    assertEquals(VuzCliSyncStatus.MISSING, missing.second)

    val outdatedCli = VuzScriptManager.parseInstalledVersion("vuz-tool-termux 1.0.0", "", 0)
    assertEquals("1.0.0", outdatedCli.first)
    assertEquals(VuzCliSyncStatus.OUTDATED, outdatedCli.second)

    val upToDateJson = VuzScriptManager.parseInstalledVersion("""{"ok":true,"version":"1.1.1"}""", "", 0)
    assertEquals("1.1.1", upToDateJson.first)
    assertEquals(VuzCliSyncStatus.UP_TO_DATE, upToDateJson.second)

    val rejectedOpt = VuzScriptManager.parseInstalledVersion("", "Lenh khong hop le: '--x11-stop'", 2)
    assertEquals(VuzCliSyncStatus.OUTDATED, rejectedOpt.second)
  }

  @Test
  fun diagnoseCliFailure_returnsClearVietnameseMessagesAndFixButtons() {
    val outdated = VuzScriptManager.diagnoseCliFailure(
      command = "vuz --x11-stop --json",
      stdout = "",
      stderr = "Lenh khong hop le: '--x11-stop'",
      exitCode = 2,
    )
    assertNotNull(outdated)
    assertEquals(VuzCliFailureKind.OUTDATED_VUZ, outdated!!.kind)
    assertTrue(outdated.messageVi.contains("--x11-stop"))
    assertTrue(outdated.messageVi.contains("bản cũ"))
    assertTrue(outdated.fixLabelVi.contains("Cập nhật vuz"))

    val missing = VuzScriptManager.diagnoseCliFailure(
      command = "vuz --bridge-ping",
      stdout = "",
      stderr = "bash: vuz: command not found",
      exitCode = 127,
    )
    assertNotNull(missing)
    assertEquals(VuzCliFailureKind.MISSING_VUZ, missing!!.kind)
    assertTrue(missing.messageVi.contains("Không tìm thấy"))
    assertTrue(missing.fixLabelVi.contains("Cài đặt vuz"))

    val extApps = VuzScriptManager.diagnoseCliFailure(
      command = "vuz --x11-status",
      stdout = "",
      stderr = "allow-external-apps is not set to true in termux.properties",
      exitCode = 1,
    )
    assertNotNull(extApps)
    assertEquals(VuzCliFailureKind.EXTERNAL_APPS_OR_PERMISSION, extApps!!.kind)
    assertTrue(extApps.fixLabelVi.contains("Setup Center"))

    val cleanOk = VuzScriptManager.diagnoseCliFailure(
      command = "vuz --x11-status --json",
      stdout = """{"ok":true}""",
      stderr = "",
      exitCode = 0,
    )
    assertNull(cleanOk)
  }

  @Test
  fun dispatchVerifiedVuzScriptUpdate_validatesPermissionAndBuildsRunCommandIntent() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val shadowPm = Shadows.shadowOf(app.packageManager)

    // 1. Termux not installed -> rejected
    val noTermux = PrivilegeAndTermuxBridge.dispatchVerifiedVuzScriptUpdate(app)
    assertFalse(noTermux.first)
    assertTrue(noTermux.second.contains("Termux"))

    // 2. Termux installed without RUN_COMMAND -> rejected
    shadowPm.installPackage(
      PackageInfo().apply {
        packageName = "com.termux"
        versionName = "0.118.0"
      },
    )
    val noPerm = PrivilegeAndTermuxBridge.dispatchVerifiedVuzScriptUpdate(app)
    assertFalse(noPerm.first)
    assertTrue(noPerm.second.contains("RUN_COMMAND"))

    // 3. Grant RUN_COMMAND -> builds verified RUN_COMMAND python3 stdin updater Intent
    Shadows.shadowOf(app).grantPermissions(PrivilegeAndTermuxBridge.PERMISSION_TERMUX_RUN_COMMAND)
    val asset = VuzScriptManager.loadAndVerifyBundledAsset(app).getOrThrow()
    val stdin = VuzScriptManager.buildVerifiedInstallerStdin(
      scriptBytes = asset.scriptBytes,
      expectedSha256 = asset.sha256,
      expectedVersion = asset.version,
    ).getOrThrow()

    val intent = PrivilegeAndTermuxBridge.buildVerifiedVuzUpdateIntent(
      context = app,
      asset = asset,
      installerStdin = stdin,
      nonce = "testnonce1234",
    )
    assertEquals("com.termux.RUN_COMMAND", intent.action)
    assertEquals("/data/data/com.termux/files/usr/bin/python3", intent.getStringExtra("com.termux.RUN_COMMAND_PATH"))
    assertEquals(listOf("-"), intent.getStringArrayExtra("com.termux.RUN_COMMAND_ARGUMENTS")?.toList())
    assertTrue(intent.getBooleanExtra("com.termux.RUN_COMMAND_BACKGROUND", false))
    assertEquals(stdin, intent.getStringExtra("com.termux.RUN_COMMAND_STDIN"))

    val ok = PrivilegeAndTermuxBridge.dispatchVerifiedVuzScriptUpdate(app)
    assertTrue(ok.first)
    assertTrue(ok.second.contains(asset.version))
  }

  @Test
  fun observeBridgeExecResult_tracksOutdatedAndSuccessfulVerifiedUpdate() {
    VuzScriptManager.observeBridgeExecResult(
      command = "vuz --x11-stop --json",
      stdout = "",
      stderr = "Lenh khong hop le: '--x11-stop'",
      exitCode = 2,
    )
    assertEquals(VuzCliSyncStatus.OUTDATED, VuzScriptManager.statusState.value.syncStatus)

    VuzScriptManager.observeBridgeExecResult(
      command = "vuz-update v1.1.1",
      stdout = """{"ok":true,"version":"1.1.1","sha256":"abc","path":"/data/data/com.termux/files/usr/bin/vuz"}""",
      stderr = "",
      exitCode = 0,
    )
    assertEquals("1.1.1", VuzScriptManager.statusState.value.installedVersion)
    assertEquals(VuzCliSyncStatus.UP_TO_DATE, VuzScriptManager.statusState.value.syncStatus)
  }

  @Test
  fun allX11AndCliCommands_passPolicyEngine_andBundledAssetExecutesValidJson() {
    val t0Commands = listOf(
      "vuz --x11-status",
      "vuz --x11-status --json",
      "vuz --bridge-ping",
      "vuz --bridge-ping --json",
      "vuz --version",
      "vuz --version --json",
      "vuz help",
      "vuz --kit-status --json",
    )
    t0Commands.forEach { cmd ->
      val dec = PolicyEngine.evaluate(PolicyRequest(cmd))
      assertFalse("Expected allowed for $cmd: ${dec.reasonEn}", dec.blocked)
      assertEquals("Expected T0 for $cmd", PolicyTier.T0_READ_ONLY, dec.tier)
    }

    val t2Commands = listOf(
      TermuxX11Manager.buildStopDesktopCommand(),          // vuz --x11-stop --json
      TermuxX11Manager.buildFixExternalAppsCommand(),      // vuz --x11-enable-external --json
      "vuz --enable-external-apps",
      "vuz --kit-start --json",
      "vuz --kit-stop --json",
    )
    t2Commands.forEach { cmd ->
      val dec = PolicyEngine.evaluate(PolicyRequest(cmd))
      assertFalse("Expected allowed for $cmd: ${dec.reasonEn}", dec.blocked)
      assertEquals("Expected T2 for $cmd", PolicyTier.T2_APPROVAL_REQUIRED, dec.tier)
      assertTrue(dec.requiresApproval)
    }

    // End-to-end execution check against bundled `assets/vuz` and SHA-256 stdin installer if python3 is present
    val assetFile = File("src/main/assets/vuz").takeIf { it.exists() }
      ?: File("app/src/main/assets/vuz").takeIf { it.exists() }
    if (assetFile != null && isPython3Available()) {
      val tmpHome = Files.createTempDirectory("vuz_x11_home_").toFile()
      try {
        // 1. --version & --version --json
        val verRes = runPythonCli(assetFile, tmpHome, "--version")
        assertEquals(0, verRes.first)
        assertTrue(verRes.second.contains("1.1.1"))

        val verJson = JSONObject(runPythonCli(assetFile, tmpHome, "--version", "--json").second)
        assertTrue(verJson.getBoolean("ok"))
        assertEquals("1.1.1", verJson.getString("version"))

        // 2. help
        val helpRes = runPythonCli(assetFile, tmpHome, "help")
        assertEquals(0, helpRes.first)
        assertTrue(helpRes.second.contains("--x11-status"))
        assertTrue(helpRes.second.contains("--x11-stop"))

        // 3. --x11-status --json
        val x11Status = runPythonCli(assetFile, tmpHome, "--x11-status", "--json")
        assertEquals(0, x11Status.first)
        val statusObj = JSONObject(x11Status.second)
        assertTrue(statusObj.getBoolean("ok"))
        assertTrue(statusObj.has("allow_external_apps"))

        // 4. --x11-enable-external --json
        val x11Ext = runPythonCli(assetFile, tmpHome, "--x11-enable-external", "--json")
        assertEquals(0, x11Ext.first)
        val extObj = JSONObject(x11Ext.second)
        assertTrue(extObj.getBoolean("ok"))
        assertTrue(extObj.getBoolean("allow_external_apps"))
        val propsFile = File(tmpHome, ".termux/termux.properties")
        assertTrue(propsFile.exists())
        assertTrue(propsFile.readText().contains("allow-external-apps=true"))

        // 5. --enable-external-apps alias
        val extAlias = runPythonCli(assetFile, tmpHome, "--enable-external-apps", "--json")
        assertEquals(0, extAlias.first)
        assertTrue(JSONObject(extAlias.second).getBoolean("ok"))

        // 6. --x11-stop --json
        val x11Stop = runPythonCli(assetFile, tmpHome, "--x11-stop", "--json")
        assertEquals(0, x11Stop.first)
        val stopObj = JSONObject(x11Stop.second)
        assertTrue(stopObj.getBoolean("ok"))
        assertTrue(stopObj.has("stopped_processes"))

        // 7. --bridge-ping --json
        val pingRes = runPythonCli(assetFile, tmpHome, "--bridge-ping", "--json")
        assertEquals(0, pingRes.first)
        val pingObj = JSONObject(pingRes.second)
        assertTrue(pingObj.getBoolean("ok"))
        assertEquals("pong", pingObj.getString("ping"))

        // 8. Invalid command returns exit code 2
        val badRes = runPythonCli(assetFile, tmpHome, "--nonexistent-x11-flag")
        assertEquals(2, badRes.first)

        // 9. Python installer refuses to write target if SHA-256 inside script does not match
        val targetOut = File(tmpHome, "bin/vuz")
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val asset = VuzScriptManager.loadAndVerifyBundledAsset(ctx).getOrThrow()
        val validInstaller = VuzScriptManager.buildVerifiedInstallerStdin(
          scriptBytes = asset.scriptBytes,
          expectedSha256 = asset.sha256,
          expectedVersion = asset.version,
          targetPath = targetOut.absolutePath,
        ).getOrThrow()
        val badShaInstaller = validInstaller.replace("EXPECTED_SHA = \"${asset.sha256}\"", "EXPECTED_SHA = \"${"f".repeat(64)}\"")
        val rejectedProc = ProcessBuilder("python3", "-").apply {
          environment()["HOME"] = tmpHome.absolutePath
        }.start()
        rejectedProc.outputStream.bufferedWriter().use { it.write(badShaInstaller) }
        val rejectedCode = rejectedProc.waitFor()
        assertEquals(3, rejectedCode)
        assertFalse("File must NOT be written when SHA-256 mismatches", targetOut.exists())

        val acceptedProc = ProcessBuilder("python3", "-").apply {
          environment()["HOME"] = tmpHome.absolutePath
        }.start()
        acceptedProc.outputStream.bufferedWriter().use { it.write(validInstaller) }
        val acceptedCode = acceptedProc.waitFor()
        assertEquals(0, acceptedCode)
        assertTrue("File should be written when SHA-256 matches", targetOut.exists())
        assertEquals(asset.sha256, VuzScriptManager.sha256Hex(targetOut.readBytes()))
      } finally {
        tmpHome.deleteRecursively()
      }
    }
  }

  @Test
  @Config(qualifiers = "vi")
  fun ui_setupCenterCardAndErrorBanner_showUpdateVuzAndVietnameseFixButton() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    VuzScriptManager.setStatusForTesting(
      VuzCliStatusSnapshot(
        bundledVersion = "1.1.1",
        bundledSha256 = "a".repeat(64),
        installedVersion = "1.0.0",
        syncStatus = VuzCliSyncStatus.OUTDATED,
      ),
    )

    composeRule.setContent {
      VuzToolTheme {
        androidx.compose.foundation.layout.Column {
          VuzCliVersionCard(
            language = AppLanguage.VI,
            context = ctx,
            onShowBanner = {},
          )
          VuzCliDiagnosticBanner(
            language = AppLanguage.VI,
            context = ctx,
            execState = TermuxExecState(
              command = "vuz --x11-stop --json",
              stderr = "Lenh khong hop le: '--x11-stop'",
              exitCode = 2,
            ),
            onShowBanner = {},
          )
        }
      }
    }

    composeRule.onNodeWithTag("setup_center_update_vuz_button").assertIsDisplayed()
    composeRule.onNodeWithText("Cập nhật vuz").assertIsDisplayed()
    composeRule.onNodeWithTag("vuz_cli_error_diagnosis_card").assertIsDisplayed()
    composeRule.onNodeWithTag("vuz_cli_one_tap_fix_button").assertIsDisplayed()
    composeRule.onNodeWithTag("vuz_cli_one_tap_fix_button").performClick()
    composeRule.onNodeWithTag("vuz_cli_confirm_update_button").assertIsDisplayed()
  }

  private fun isPython3Available(): Boolean {
    return runCatching {
      val p = ProcessBuilder("python3", "--version").start()
      p.waitFor() == 0
    }.getOrDefault(false)
  }

  private fun runPythonCli(script: File, homeDir: File, vararg args: String): Pair<Int, String> {
    val cmd = listOf("python3", script.absolutePath) + args.toList()
    val proc = ProcessBuilder(cmd).apply {
      environment()["HOME"] = homeDir.absolutePath
      redirectErrorStream(true)
    }.start()
    val out = proc.inputStream.bufferedReader().use { it.readText() }.trim()
    val code = proc.waitFor()
    return code to out
  }
}
