package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.VuzDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomMigrationFullHistoryTest {

  private fun createV1Schema(db: SupportSQLiteDatabase) {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `users` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `username` TEXT NOT NULL, `pwHash` TEXT NOT NULL, `role` TEXT NOT NULL, `permissionsCsv` TEXT NOT NULL, `isLocked` INTEGER NOT NULL, `failedAttempts` INTEGER NOT NULL, `lockoutUntil` INTEGER NOT NULL, `recoveryHashesCsv` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
    )
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_users_username` ON `users` (`username`)")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `sessions` (`token` TEXT NOT NULL, `userId` INTEGER NOT NULL, `username` TEXT NOT NULL, `deviceId` TEXT NOT NULL, `deviceName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `expiresAt` INTEGER NOT NULL, `isRevoked` INTEGER NOT NULL, PRIMARY KEY(`token`))"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `license_plans` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `code` TEXT NOT NULL, `nameVi` TEXT NOT NULL, `nameEn` TEXT NOT NULL, `priceVnd` INTEGER NOT NULL, `durationDays` INTEGER NOT NULL, `allowedCategoriesCsv` TEXT NOT NULL, `maxDeviceTransfers` INTEGER NOT NULL, `offlineGraceHours` INTEGER NOT NULL, `promoText` TEXT NOT NULL, `isActive` INTEGER NOT NULL)"
    )
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_license_plans_code` ON `license_plans` (`code`)")
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `user_licenses` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `userId` INTEGER NOT NULL, `planCode` TEXT NOT NULL, `deviceId` TEXT NOT NULL, `transferCount` INTEGER NOT NULL, `transferWindowStart` INTEGER NOT NULL, `activatedAt` INTEGER NOT NULL, `expiresAt` INTEGER, `lastVerifiedAt` INTEGER NOT NULL, `offlineGraceUntil` INTEGER NOT NULL, `signatureHmac` TEXT NOT NULL, `isRevoked` INTEGER NOT NULL, `anomalyFlag` INTEGER NOT NULL)"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `activation_codes` (`codeHash` TEXT NOT NULL, `codePreview` TEXT NOT NULL, `planCode` TEXT NOT NULL, `durationDays` INTEGER NOT NULL, `createdBy` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `usedBy` TEXT, `usedAt` INTEGER, `isRevoked` INTEGER NOT NULL, PRIMARY KEY(`codeHash`))"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `payment_requests` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `userId` INTEGER NOT NULL, `username` TEXT NOT NULL, `planCode` TEXT NOT NULL, `amountVnd` INTEGER NOT NULL, `method` TEXT NOT NULL, `transferRef` TEXT NOT NULL, `campaignId` INTEGER, `status` TEXT NOT NULL, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `resolvedBy` TEXT, `resolvedAt` INTEGER)"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `campaigns` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `targetUrl` TEXT NOT NULL, `stepsCount` INTEGER NOT NULL, `rewardPlanCode` TEXT NOT NULL, `rewardDays` INTEGER NOT NULL, `cooldownHours` INTEGER NOT NULL, `isActive` INTEGER NOT NULL)"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `tool_configs` (`toolId` TEXT NOT NULL, `isEnabled` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `minTierOverride` TEXT, `runCount` INTEGER NOT NULL, `lastRunAt` INTEGER NOT NULL, PRIMARY KEY(`toolId`))"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `tool_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `userId` INTEGER NOT NULL, `toolId` TEXT NOT NULL, `toolName` TEXT NOT NULL, `category` TEXT NOT NULL, `paramsJson` TEXT NOT NULL, `outputSummary` TEXT NOT NULL, `rawOutput` TEXT NOT NULL, `success` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL)"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `ai_key_configs` (`providerId` TEXT NOT NULL, `encryptedApiKey` TEXT NOT NULL, `keyMask` TEXT NOT NULL, `baseUrl` TEXT NOT NULL, `selectedModel` TEXT NOT NULL, `isDefault` INTEGER NOT NULL, `isFallback` INTEGER NOT NULL, `promptTokens` INTEGER NOT NULL, `completionTokens` INTEGER NOT NULL, `totalRequests` INTEGER NOT NULL, `lastTestedAt` INTEGER NOT NULL, `testStatus` TEXT NOT NULL, PRIMARY KEY(`providerId`))"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `ai_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `userId` INTEGER NOT NULL, `role` TEXT NOT NULL, `mode` TEXT NOT NULL, `content` TEXT NOT NULL, `providerUsed` TEXT NOT NULL, `tokensUsed` INTEGER NOT NULL, `proposedToolId` TEXT, `proposedParamsJson` TEXT, `toolExecuted` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL)"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `plugins` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `version` TEXT NOT NULL, `description` TEXT NOT NULL, `author` TEXT NOT NULL, `category` TEXT NOT NULL, `sha256` TEXT NOT NULL, `workflowJson` TEXT NOT NULL, `isTrusted` INTEGER NOT NULL, `isEnabled` INTEGER NOT NULL, `installedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `notifications` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `titleVi` TEXT NOT NULL, `titleEn` TEXT NOT NULL, `bodyVi` TEXT NOT NULL, `bodyEn` TEXT NOT NULL, `kind` TEXT NOT NULL, `versionTag` TEXT, `isRead` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `audit_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, `actor` TEXT NOT NULL, `action` TEXT NOT NULL, `target` TEXT NOT NULL, `details` TEXT NOT NULL, `severity` TEXT NOT NULL)"
    )
  }

  @Test
  fun migration1To7_preservesAllData_andOpensWithRoomSchemaVerification(): Unit = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "migration_full_1_to_7.db"
    ctx.deleteDatabase(dbName)

    val callback = object : SupportSQLiteOpenHelper.Callback(1) {
      override fun onCreate(db: SupportSQLiteDatabase) {
        createV1Schema(db)
        db.execSQL(
          "INSERT INTO `users` (`id`, `username`, `pwHash`, `role`, `permissionsCsv`, `isLocked`, `failedAttempts`, `lockoutUntil`, `recoveryHashesCsv`, `createdAt`) VALUES (1, 'v1_user', 'scrypt\$hash', 'user', '', 0, 0, 0, '', 1700000000000)"
        )
        db.execSQL(
          "INSERT INTO `ai_messages` (`id`, `userId`, `role`, `mode`, `content`, `providerUsed`, `tokensUsed`, `proposedToolId`, `proposedParamsJson`, `toolExecuted`, `timestamp`) VALUES (1, 1, 'user', 'CHAT', 'Legacy v1 message', 'gemini', 12, NULL, NULL, 0, 1700000000000)"
        )
        db.execSQL(
          "INSERT INTO `audit_logs` (`id`, `timestamp`, `actor`, `action`, `target`, `details`, `severity`) VALUES (1, 1700000000000, 'v1_user', 'boot', 'app', 'v1 boot log', 'INFO')"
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
    val rawDb = helper.writableDatabase
    rawDb.version = 1
    rawDb.close()

    val migratedRoomDb = Room.databaseBuilder(ctx, VuzDatabase::class.java, dbName)
      .addMigrations(
        VuzDatabase.MIGRATION_1_2,
        VuzDatabase.MIGRATION_2_3,
        VuzDatabase.MIGRATION_3_4,
        VuzDatabase.MIGRATION_4_5,
        VuzDatabase.MIGRATION_5_6,
        VuzDatabase.MIGRATION_6_7,
        VuzDatabase.MIGRATION_7_8,
      )
      .allowMainThreadQueries()
      .build()

    // Trigger Room open + schema validation against v8
    val user = migratedRoomDb.userDao().findByUsername("v1_user")
    assertNotNull(user)
    assertEquals("v1_user", user?.username)

    val logs = migratedRoomDb.systemDao().getAuditLogsOrdered()
    assertEquals(1, logs.size)
    assertEquals("v1 boot log", logs[0].details)
    assertEquals("GENESIS", logs[0].prevHash)
    assertEquals("", logs[0].hash)

    assertEquals(0, migratedRoomDb.webWatchDao().getAllOnce("guest").size)

    migratedRoomDb.close()
    assertTrue(ctx.deleteDatabase(dbName))
  }
}
