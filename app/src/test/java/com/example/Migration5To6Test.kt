package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.VuzDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Migration5To6Test {

  @Test
  fun migration5To6_createsWorkflowAndGrantTablesWithoutDataLoss() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "migration_test_v5_v6.db"
    ctx.deleteDatabase(dbName)

    val v5Callback = object : SupportSQLiteOpenHelper.Callback(5) {
      override fun onCreate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `vault_entries` (
            `id` TEXT NOT NULL PRIMARY KEY,
            `ownerKey` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `username` TEXT NOT NULL,
            `encryptedSecret` TEXT NOT NULL,
            `category` TEXT NOT NULL,
            `note` TEXT NOT NULL,
            `updatedAt` INTEGER NOT NULL
          )
          """.trimIndent()
        )
        db.execSQL(
          "INSERT INTO `vault_entries` VALUES ('v_old', 'alice', 'Legacy', 'u', 'enc', 'APP', '', 1733000000000)"
        )
      }

      override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(ctx)
        .name(dbName)
        .callback(v5Callback)
        .build()
    )
    val db = helper.writableDatabase
    VuzDatabase.MIGRATION_5_6.migrate(db)

    // Verify existing v5 row is intact
    db.query("SELECT id, title FROM vault_entries WHERE id = 'v_old'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("Legacy", c.getString(1))
    }

    // Verify new tables exist and accept inserts
    db.execSQL(
      "INSERT INTO workflow_recipes VALUES ('wf1', 'alice', 'Test', '', 'MANUAL', 60, '[]', 1, 0, 'IDLE', 1, 1)"
    )
    db.execSQL(
      "INSERT INTO workflow_runs VALUES ('run1', 'wf1', 'Test', 'MANUAL', 'COMPLETED', 0, '{}', NULL, NULL, '[]', 1, 2)"
    )
    db.execSQL(
      "INSERT INTO plugin_capability_grants VALUES ('p1', '1.0.0', 'NETWORK', 1, 'alice')"
    )

    db.query("SELECT COUNT(*) FROM workflow_recipes").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1, c.getInt(0))
    }
    db.query("SELECT COUNT(*) FROM plugin_capability_grants").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1, c.getInt(0))
    }

    db.close()
    ctx.deleteDatabase(dbName)
  }
}
