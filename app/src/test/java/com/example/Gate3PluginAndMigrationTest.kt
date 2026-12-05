package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.VuzDatabase
import com.example.tools.ApkInstallManager
import com.example.tools.SignedPluginManager
import com.example.tools.VuzPluginType
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Gate3PluginAndMigrationTest {

  @Test
  fun signedPluginCatalog_verifiesEmbeddedEd25519_rejectsTamper_andEnforcesKillSwitch() {
    val catalog = SignedPluginManager.loadBuiltInVerifiedCatalog()
    assertTrue(catalog.signatureVerified)
    assertTrue(catalog.plugins.any { it.pluginType == VuzPluginType.WEBAPP })
    assertTrue(catalog.plugins.any { it.pluginType == VuzPluginType.THEME && it.id == "theme_cyber_sakura" })
    assertTrue(catalog.plugins.any { it.pluginType == VuzPluginType.APK && it.id == "apk_termux" })
    assertTrue(catalog.plugins.any { it.pluginType == VuzPluginType.APK && it.id == "apk_shizuku" })
    assertTrue(catalog.plugins.any { it.pluginType == VuzPluginType.APK && it.id == "apk_obtainium" })
    assertTrue(catalog.plugins.any { it.pluginType == VuzPluginType.SCRIPT && it.id == "script_gate_next" })

    // Tamper envelope signature -> must reject
    val tampered = SignedPluginManager.builtInEnvelopeJson()
      .replace("\"signature_b64\":\"", "\"signature_b64\":\"AAAA")
    assertTrue(SignedPluginManager.verifyAndParseCatalog(tampered).isFailure)

    // Verify Shizuku catalog gate deletes APK file if SHA-256 does not match catalog
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val termux = catalog.plugins.first { it.id == "apk_termux" }
    val fakeApk = File(ctx.cacheDir, "fake_termux_test.apk").apply {
      writeText("corrupted-apk-bytes")
    }
    val badCheck = ApkInstallManager.verifyCatalogApkArtifact(ctx, fakeApk, termux)
    assertFalse(badCheck.ok)
    assertFalse(fakeApk.exists()) // Auto-deleted on hash mismatch

    // Revoked ID kill-switch blocks install verification immediately
    val revokedApk = File(ctx.cacheDir, "revoked_test.apk").apply { writeText("abc") }
    val killCheck = ApkInstallManager.verifyCatalogApkArtifact(ctx, revokedApk, termux, revokedIds = setOf("apk_termux"))
    assertFalse(killCheck.ok)
    assertTrue(killCheck.reason.contains("Kill Switch", ignoreCase = true))
    revokedApk.delete()
  }

  @Test
  fun roomMigration4To5_upgradesSchemaWithoutDataLoss() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "migration_4_5_test_${System.currentTimeMillis()}.db"
    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(ctx)
        .name(dbName)
        .callback(object : SupportSQLiteOpenHelper.Callback(4) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL(
              """
              CREATE TABLE IF NOT EXISTS `user_licenses` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `userId` INTEGER NOT NULL,
                `planCode` TEXT NOT NULL,
                `deviceId` TEXT NOT NULL,
                `transferCount` INTEGER NOT NULL,
                `activatedAt` INTEGER NOT NULL,
                `expiresAt` INTEGER,
                `lastVerifiedAt` INTEGER NOT NULL,
                `offlineGraceUntil` INTEGER NOT NULL,
                `isRevoked` INTEGER NOT NULL,
                `anomalyFlag` INTEGER NOT NULL,
                `signatureHmac` TEXT NOT NULL
              )
              """.trimIndent()
            )
            db.execSQL(
              """
              CREATE TABLE IF NOT EXISTS `plugins` (
                `id` TEXT NOT NULL PRIMARY KEY,
                `name` TEXT NOT NULL,
                `version` TEXT NOT NULL,
                `description` TEXT NOT NULL,
                `author` TEXT NOT NULL,
                `category` TEXT NOT NULL,
                `sha256` TEXT NOT NULL,
                `workflowJson` TEXT NOT NULL,
                `isTrusted` INTEGER NOT NULL,
                `isEnabled` INTEGER NOT NULL,
                `installedAt` INTEGER NOT NULL
              )
              """.trimIndent()
            )
            db.execSQL(
              "INSERT INTO `user_licenses` (`userId`,`planCode`,`deviceId`,`transferCount`,`activatedAt`,`expiresAt`,`lastVerifiedAt`,`offlineGraceUntil`,`isRevoked`,`anomalyFlag`,`signatureHmac`) VALUES (7,'MONTHLY','DEV-1',1,1000,2000,1000,1500,0,0,'sig')"
            )
            db.execSQL(
              "INSERT INTO `plugins` (`id`,`name`,`version`,`description`,`author`,`category`,`sha256`,`workflowJson`,`isTrusted`,`isEnabled`,`installedAt`) VALUES ('p1','Legacy Plugin','1.0.0','desc','vuz','Net','sha','{}',1,1,1000)"
            )
          }

          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        })
        .build()
    )

    val db = helper.writableDatabase
    VuzDatabase.MIGRATION_4_5.migrate(db)

    // Verify v4 rows survived & new columns were populated with safe defaults
    db.query("SELECT planCode, boundDeviceHashesCsv FROM user_licenses WHERE userId = 7").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("MONTHLY", c.getString(0))
      assertEquals("", c.getString(1))
    }
    db.query("SELECT pluginType, status, isRevoked FROM plugins WHERE id = 'p1'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("DECLARATIVE", c.getString(0))
      assertEquals("INSTALLED", c.getString(1))
      assertEquals(0, c.getInt(2))
    }

    // Verify new v5 tables accept writes cleanly
    db.execSQL("INSERT INTO `pomodoro_sessions` (`id`,`ownerKey`,`label`,`focusMinutes`,`breakMinutes`,`completedAt`) VALUES ('pm1','guest','Focus',25,5,9999)")
    db.execSQL("INSERT INTO `vault_entries` (`id`,`ownerKey`,`title`,`username`,`encryptedSecret`,`category`,`note`,`updatedAt`) VALUES ('v1','guest','GitHub','kimvu','v1:iv:ct','WEB','',9999)")
    db.query("SELECT COUNT(*) FROM pomodoro_sessions").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1, c.getInt(0))
    }
    db.query("SELECT COUNT(*) FROM vault_entries").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1, c.getInt(0))
    }
    helper.close()
    ctx.deleteDatabase(dbName)
  }
}
