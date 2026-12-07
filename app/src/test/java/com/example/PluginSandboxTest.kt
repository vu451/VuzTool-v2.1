package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PluginEntity
import com.example.data.local.VuzDatabase
import com.example.tools.PluginCapability
import com.example.tools.PluginSandboxEnforcer
import com.example.tools.ToolEngine
import com.google.crypto.tink.subtle.Ed25519Sign
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PluginSandboxTest {

  private lateinit var db: VuzDatabase
  private lateinit var ctx: Context

  @Before
  fun setUp() {
    ctx = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(ctx, VuzDatabase::class.java)
      .allowMainThreadQueries()
      .build()
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun ed25519Signature_rejectsTamperedCapabilities() {
    val keyPair = Ed25519Sign.KeyPair.newKeyPair()
    val signer = Ed25519Sign(keyPair.privateKey)
    val pubHex = keyPair.publicKey.joinToString("") { "%02x".format(it) }

    val canonicalPayload = JSONObject().apply {
      put("id", "sample_net_plugin")
      put("name", "Sample Net Plugin")
      put("version", "1.0.0")
      put("plugin_type", "DECLARATIVE")
      put("capabilities", JSONArray(listOf("NETWORK")))
      put("manifest_json", """{"action":"http_get_status","url":"https://example.com"}""")
    }.toString()

    val sigBytes = signer.sign(canonicalPayload.toByteArray(StandardCharsets.UTF_8))
    val payloadB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(canonicalPayload.toByteArray(StandardCharsets.UTF_8))
    val sigB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(sigBytes)

    val validEnvelope = JSONObject().apply {
      put("payload_b64", payloadB64)
      put("signature_b64", sigB64)
    }.toString()

    val ok = PluginSandboxEnforcer.verifySignedManifestEnvelope(validEnvelope, pubHex)
    assertTrue(ok.isSuccess)
    assertEquals(setOf(PluginCapability.NETWORK), ok.getOrThrow().capabilities)

    // Tamper with capabilities by adding TERMUX without re-signing
    val tamperedPayload = JSONObject(canonicalPayload).apply {
      put("capabilities", JSONArray(listOf("NETWORK", "TERMUX")))
    }.toString()
    val tamperedB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(tamperedPayload.toByteArray(StandardCharsets.UTF_8))
    val tamperedEnvelope = JSONObject().apply {
      put("payload_b64", tamperedB64)
      put("signature_b64", sigB64)
    }.toString()

    val rejected = PluginSandboxEnforcer.verifySignedManifestEnvelope(tamperedEnvelope, pubHex)
    assertTrue("Tampering capabilities must invalidate Ed25519 signature", rejected.isFailure)
  }

  @Test
  fun runtimeSandbox_blocksUndeclaredAndUnapprovedCapabilitiesAndLogsAudit() = runBlocking {
    val pluginNoNet = PluginEntity(
      id = "plugin_no_net",
      name = "Local Only Plugin",
      version = "1.0.0",
      description = "Only local hash",
      author = "Test",
      category = "custom",
      sha256 = "abc",
      workflowJson = """{"action":"http_get_status","url":"https://example.com"}""",
      isTrusted = true,
      isEnabled = true,
      permissionsCsv = "", // Does NOT declare NETWORK
    )

    val toolEngine = ToolEngine(ctx)
    val res1 = toolEngine.executePlugin(
      plugin = pluginNoNet,
      input = "example.com",
      grantDao = db.pluginGrantDao(),
      systemDao = db.systemDao(),
    )
    assertFalse(res1.success)
    assertTrue(res1.summary.contains("undeclared capability NETWORK", ignoreCase = true))

    // Declared NETWORK, but NOT yet approved by user for v1.0.0
    val pluginDeclaredUnapproved = pluginNoNet.copy(
      id = "plugin_unapproved",
      permissionsCsv = "NETWORK",
    )
    val res2 = toolEngine.executePlugin(
      plugin = pluginDeclaredUnapproved,
      input = "example.com",
      grantDao = db.pluginGrantDao(),
      systemDao = db.systemDao(),
    )
    assertFalse(res2.success)
    assertTrue(res2.summary.contains("unapproved capability NETWORK", ignoreCase = true))

    // Check audit logs recorded sandbox denials
    val logs = db.systemDao().observeAuditLogs().first()
    assertTrue(logs.any { it.action == "plugin.sandbox_denied" && it.target.contains("NETWORK") })

    // Approve capability for v1.0.0 -> checkAndEnforce passes
    PluginSandboxEnforcer.saveGrant(db.pluginGrantDao(), pluginDeclaredUnapproved, setOf(PluginCapability.NETWORK), "alice")
    val check = PluginSandboxEnforcer.checkAndEnforce(
      plugin = pluginDeclaredUnapproved,
      required = PluginCapability.NETWORK,
      grantDao = db.pluginGrantDao(),
      systemDao = db.systemDao(),
    )
    assertTrue(check.allowed)
  }
}
