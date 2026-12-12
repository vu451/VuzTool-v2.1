package com.example

import android.content.Context
import android.content.res.Configuration
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.security.DistributionChannel
import com.example.security.DistributionPolicy
import com.example.security.VuzLogger
import com.example.tools.ApkInstallManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage1FoundationTest {

  @Test
  fun buildConfig_matchesSynchronizedV3Baseline() {
    assertEquals("3.0.0", BuildConfig.VERSION_NAME)
    assertTrue("VERSION_CODE should be >= 5", BuildConfig.VERSION_CODE >= 5)
    assertTrue(
      "DISTRIBUTION_CHANNEL must be direct or store",
      BuildConfig.DISTRIBUTION_CHANNEL in setOf("direct", "store"),
    )
  }

  @Test
  fun distributionPolicy_gatesOverlayAndTermuxOnStoreChannel() {
    assertTrue(DistributionPolicy.allowSelfOtaUpdatesFor(DistributionChannel.DIRECT))
    assertTrue(DistributionPolicy.allowThirdPartyApkInstallersFor(DistributionChannel.DIRECT))
    assertTrue(DistributionPolicy.allowOverlayHudFor(DistributionChannel.DIRECT))
    assertTrue(DistributionPolicy.allowTermuxBridgeFor(DistributionChannel.DIRECT))

    assertFalse(DistributionPolicy.allowSelfOtaUpdatesFor(DistributionChannel.STORE))
    assertFalse(DistributionPolicy.allowThirdPartyApkInstallersFor(DistributionChannel.STORE))
    assertFalse(DistributionPolicy.allowOverlayHudFor(DistributionChannel.STORE))
    assertFalse(DistributionPolicy.allowTermuxBridgeFor(DistributionChannel.STORE))
  }

  @Test
  fun apkInstallManager_buildsPackageScopedUnknownSourcesIntent_andRejectsMissingApk() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val intent = ApkInstallManager.openUnknownAppSourcesSettingsIntent(context)
    assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
    assertEquals("package:${context.packageName}", intent.dataString)

    val missing = File(context.cacheDir, "does_not_exist_vuz_3.apk")
    val (ok, msg) = ApkInstallManager.installApkViaPackageInstaller(context, missing)
    assertFalse(ok)
    assertTrue(msg.isNotBlank())
  }

  @Test
  fun backupAndDataExtractionRules_excludeSensitiveDomains() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val backupEntries = collectXmlExcludes(context, R.xml.backup_rules)
    val extractEntries = collectXmlExcludes(context, R.xml.data_extraction_rules)

    listOf("database:.", "sharedpref:.", "file:datastore", "file:vault").forEach { expected ->
      assertTrue("backup_rules.xml missing $expected ($backupEntries)", expected in backupEntries)
    }
    listOf("database:.", "sharedpref:.", "file:datastore/", "file:vault/").forEach { expected ->
      assertTrue("data_extraction_rules.xml missing $expected ($extractEntries)", expected in extractEntries)
    }
  }

  @Test
  fun permissionRationaleStrings_existAndDifferBetweenViAndEn() {
    val base = ApplicationProvider.getApplicationContext<Context>()
    val viConfig = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag("vi")) }
    val enConfig = Configuration(base.resources.configuration).apply { setLocale(Locale.ENGLISH) }
    val viContext = base.createConfigurationContext(viConfig)
    val enContext = base.createConfigurationContext(enConfig)

    val stringIds = listOf(
      R.string.perm_install_apk_title,
      R.string.perm_install_apk_body,
      R.string.perm_install_apk_denied,
      R.string.perm_overlay_title,
      R.string.perm_overlay_body,
      R.string.perm_overlay_denied,
      R.string.perm_termux_title,
      R.string.perm_termux_body,
      R.string.perm_termux_denied,
      R.string.perm_vpn_title,
      R.string.perm_vpn_body,
      R.string.perm_vpn_denied,
      R.string.perm_open_settings,
      R.string.perm_continue,
      R.string.perm_cancel,
      R.string.channel_store_restricted,
      R.string.widget_todo_locked,
    )

    stringIds.forEach { resId ->
      val vi = viContext.getString(resId)
      val en = enContext.getString(resId)
      assertTrue("VI string blank for $resId", vi.isNotBlank())
      assertTrue("EN string blank for $resId", en.isNotBlank())
      assertFalse("Expected localized EN vs VI string for $resId (got '$vi')", vi == en)
    }
  }

  @Test
  fun vuzLogger_redactsSensitiveHeadersAndTokens() {
    val raw = "Authorization: Bearer secret_jwt_token_12345 X-Vuz-Session-Token=vuz_tok_abcdef123456 user@example.com"
    val clean = VuzLogger.redact(raw)
    assertFalse(clean.contains("secret_jwt_token_12345"))
    assertFalse(clean.contains("vuz_tok_abcdef123456"))
    assertFalse(clean.contains("user@example.com"))
    assertTrue(clean.contains("[REDACTED"))
  }

  private fun collectXmlExcludes(context: Context, xmlResId: Int): Set<String> {
    val found = linkedSetOf<String>()
    val parser = context.resources.getXml(xmlResId)
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      if (event == XmlPullParser.START_TAG && parser.name == "exclude") {
        val domain = parser.getAttributeValue(null, "domain").orEmpty()
        val path = parser.getAttributeValue(null, "path").orEmpty()
        found.add("$domain:$path")
      }
      event = parser.next()
    }
    return found
  }
}
