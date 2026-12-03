package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.security.SecureByokStore
import com.example.data.local.AiKeyConfigEntity
import com.example.data.local.VuzDatabase
import com.example.security.CryptoVault
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationAndByokTest {

  @Test
  fun roomMigration_2_to_3_preservesExistingAiMessagesAndAddsNewColumns() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "migration_test_v2_v3.db"
    ctx.deleteDatabase(dbName)

    val callback = object : SupportSQLiteOpenHelper.Callback(2) {
      override fun onCreate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `ai_messages` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `userId` INTEGER NOT NULL,
            `role` TEXT NOT NULL,
            `mode` TEXT NOT NULL,
            `content` TEXT NOT NULL,
            `providerUsed` TEXT NOT NULL,
            `tokensUsed` INTEGER NOT NULL,
            `proposedToolId` TEXT,
            `proposedParamsJson` TEXT,
            `toolExecuted` INTEGER NOT NULL,
            `timestamp` INTEGER NOT NULL
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          INSERT INTO `ai_messages` (`id`, `userId`, `role`, `mode`, `content`, `providerUsed`, `tokensUsed`, `proposedToolId`, `proposedParamsJson`, `toolExecuted`, `timestamp`)
          VALUES (1, 42, 'assistant', 'CHAT', 'Legacy message preserved', 'GEMINI', 99, NULL, NULL, 0, 1733000000000)
          """.trimIndent()
        )
      }

      override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(ctx)
        .name(dbName)
        .callback(callback)
        .build()
    )

    val db = helper.writableDatabase
    VuzDatabase.MIGRATION_2_3.migrate(db)

    db.query("SELECT id, userId, content, isError, errorCode, failedPrompt, switchedNotice FROM ai_messages WHERE id = 1").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1L, c.getLong(0))
      assertEquals(42L, c.getLong(1))
      assertEquals("Legacy message preserved", c.getString(2))
      assertEquals(0, c.getInt(3))
      assertEquals(0, c.getInt(4))
      assertTrue(c.isNull(5))
      assertTrue(c.isNull(6))
    }

    helper.close()
    ctx.deleteDatabase(dbName)
  }

  @Test
  fun secureByokStore_migratesLegacyRoomSecretAndClearsRoomCiphertext() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val store = SecureByokStore(ctx)
    val rawKey = "AIzaSyMigratedSecret12345"
    val encrypted = CryptoVault.encryptSecret(rawKey)
    val legacyCfg = AiKeyConfigEntity(
      providerId = "gemini",
      encryptedApiKey = encrypted,
      keyMask = CryptoVault.maskApiKey(rawKey),
      baseUrl = "https://generativelanguage.googleapis.com/v1beta",
      selectedModel = "gemini-2.5-flash",
      isDefault = true,
    )

    var clearedCfg: AiKeyConfigEntity? = null
    store.migrateLegacyRoomSecrets(listOf(legacyCfg)) { updated ->
      clearedCfg = updated
    }

    assertNotNull(clearedCfg)
    assertEquals("", clearedCfg?.encryptedApiKey)
    assertEquals(rawKey, store.getDecryptedSecret("gemini"))
    assertTrue(store.hasSecret("gemini"))
  }
}
