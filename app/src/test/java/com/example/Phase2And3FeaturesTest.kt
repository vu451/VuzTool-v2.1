package com.example

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.example.core.security.BotConnectorStore
import com.example.data.local.PluginEntity
import com.example.data.remote.BotWebhookClient
import com.example.security.CryptoVault
import com.example.tools.NetworkToolsExecutor
import com.example.tools.PluginStoreCatalog
import com.example.tools.ToolDefinitions
import com.example.tools.ToolEngine
import com.example.widget.VuzQuickWidgetProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase2And3FeaturesTest {

  private lateinit var server: MockWebServer
  private lateinit var okHttp: OkHttpClient

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    okHttp = OkHttpClient.Builder()
      .connectTimeout(5, TimeUnit.SECONDS)
      .readTimeout(5, TimeUnit.SECONDS)
      .build()
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  @Test
  fun pluginEngine_executesDeclarativeStorePacksAndEnforcesHttpsPolicy() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    assertTrue(PluginStoreCatalog.packs.size >= 6)

    // Production engine rejects HTTP plugins (Play-policy HTTPS enforcement)
    val prodEngine = ToolEngine(ctx, pluginHttp = okHttp, allowHttpInTests = false)
    val httpUrl = server.url("/status").toString()
    val insecurePlugin = PluginEntity(
      id = "insecure_test",
      name = "Insecure",
      version = "1.0.0",
      description = "",
      author = "test",
      category = "Network",
      sha256 = CryptoVault.sha256Hex("""{"action":"http_get_status","url":"$httpUrl"}"""),
      workflowJson = """{"action":"http_get_status","url":"$httpUrl"}""",
      permissionsCsv = "NETWORK",
      isTrusted = true,
      isEnabled = true,
    )
    val rejected = prodEngine.executePlugin(insecurePlugin, "")
    assertFalse(rejected.success)
    assertTrue(rejected.summary.contains("HTTPS", ignoreCase = true))

    // Test engine executes JSON pick, Security Headers audit, Multi-hash, and JWT decode
    val testEngine = ToolEngine(ctx, pluginHttp = okHttp, allowHttpInTests = true)
    fun pluginWithWorkflow(id: String, name: String = insecurePlugin.name, workflowJson: String) =
      insecurePlugin.copy(
        id = id,
        name = name,
        sha256 = CryptoVault.sha256Hex(workflowJson),
        workflowJson = workflowJson,
      )

    val jsonUrl = server.url("/repos/vuz/app/releases/latest").toString()
    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"tag_name":"v3.0.0","name":"Release 3.0","connection":{"isp":"Cloudflare"}}"""
      )
    )
    val jsonPickPlugin = pluginWithWorkflow(
      id = "json_pick",
      name = "JSON Pick",
      workflowJson = """{"action":"http_get_json_pick","url":"$jsonUrl","fields":["tag_name","connection.isp"]}""",
    )
    val pickRes = testEngine.executePlugin(jsonPickPlugin, "")
    assertTrue(pickRes.success)
    assertTrue(pickRes.rows.any { it.first == "tag_name" && it.second == "v3.0.0" })
    assertTrue(pickRes.rows.any { it.first == "connection.isp" && it.second == "Cloudflare" })

    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .addHeader("Strict-Transport-Security", "max-age=31536000")
        .addHeader("Content-Security-Policy", "default-src 'self'")
    )
    val auditRes = testEngine.executePlugin(
      pluginWithWorkflow(id = "hdr_audit", workflowJson = """{"action":"http_headers_audit","url":"$httpUrl"}"""),
      "",
    )
    assertTrue(auditRes.success)
    assertTrue(auditRes.summary.contains("2/6"))

    val hashRes = testEngine.executePlugin(
      pluginWithWorkflow(id = "multi_hash", workflowJson = """{"action":"multi_hash"}"""),
      "hello-vuz",
    )
    assertTrue(hashRes.success)
    assertTrue(hashRes.rows.any { it.first == "SHA-256" && it.second.length == 64 })
    assertTrue(hashRes.rows.any { it.first == "SHA-512" && it.second.length == 128 })

    val jwtPack = PluginStoreCatalog.findById("pack_jwt_decoder")!!
    val jwtRes = testEngine.executePlugin(
      pluginWithWorkflow(id = jwtPack.id, workflowJson = jwtPack.workflowJson),
      jwtPack.sampleInput,
    )
    assertTrue(jwtRes.success)
    assertTrue(jwtRes.rows.any { it.first == "Subject (sub)" && it.second == "vuz-tool" })
  }

  @Test
  fun botConnectorStore_and_botWebhookClient_encryptVerifySendAndRedactSecrets() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val store = BotConnectorStore(ctx)
    val secretToken = "123456:ABC-DEF-secret-token"
    store.saveTelegramConfig(secretToken, "987654321")
    store.saveWebhookUrl("https://hooks.example.com/services/abc/xyz")

    val summary = store.getSummary()
    assertTrue(summary.hasTelegramToken)
    assertFalse(summary.telegramTokenMask.contains(secretToken))
    assertEquals("987654321", summary.telegramChatId)
    assertTrue(summary.hasWebhookUrl)
    assertEquals(secretToken, store.getTelegramToken())

    val baseUrl = server.url("").toString().trimEnd('/')
    val client = BotWebhookClient(httpClient = okHttp, telegramApiBase = baseUrl)

    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"ok":true,"result":{"id":777,"first_name":"VuzBot","username":"vuz_alert_bot"}}"""
      )
    )
    val getMe = client.verifyTelegramBot(secretToken)
    assertTrue(getMe.success)
    assertTrue(getMe.message.contains("@vuz_alert_bot"))

    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"ok":true,"result":{"message_id":42}}"""
      )
    )
    val sendTg = client.sendTelegramMessage(secretToken, "987654321", "CPU 25%, RAM OK")
    assertTrue(sendTg.success)
    assertTrue(sendTg.message.contains("#42"))

    // Verify failure message never exposes raw bot token
    server.enqueue(
      MockResponse().setResponseCode(401).setBody(
        """{"ok":false,"description":"Unauthorized token $secretToken"}"""
      )
    )
    val err = client.verifyTelegramBot(secretToken)
    assertFalse(err.success)
    assertFalse(err.message.contains(secretToken))
    assertTrue(err.message.contains("REDACTED"))

    // Webhook HTTPS enforcement and MockWebServer localhost dispatch
    val badWh = client.sendWebhookAlert("http://evil.example.com/hook", "T", "M")
    assertFalse(badWh.success)

    server.enqueue(MockResponse().setResponseCode(204))
    val okWh = client.sendWebhookAlert(server.url("/webhook").toString(), "Vuz", "All good", allowLocalHttp = true)
    assertTrue(okWh.success)
  }

  @Test
  fun lanScannerRegistered_and_homeWidgetProviderManifestAndViewsReady() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    assertNotNull(ToolDefinitions.find("net_lan_scan"))

    val exec = NetworkToolsExecutor(ctx)
    val badSubnet = exec.execute("net_lan_scan", mapOf("subnet" to "invalid-cidr"))
    assertFalse(badSubnet.success)

    val views = VuzQuickWidgetProvider.buildRemoteViews(ctx)
    assertNotNull(views)
    val inflated = views.apply(ctx, FrameLayout(ctx))
    assertNotNull(inflated)

    val receivers = ctx.packageManager.queryBroadcastReceivers(
      Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).setPackage(ctx.packageName),
      PackageManager.GET_META_DATA,
    )
    val widgetReceiver = receivers.firstOrNull {
      it.activityInfo.name == VuzQuickWidgetProvider::class.java.name
    }
    assertNotNull(widgetReceiver)
    assertNotNull(widgetReceiver!!.activityInfo.metaData?.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER))
  }
}
