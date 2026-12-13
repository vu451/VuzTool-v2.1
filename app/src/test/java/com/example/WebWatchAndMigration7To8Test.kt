package com.example

import android.content.Context
import android.content.Intent
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.VuzDatabase
import com.example.data.local.WebWatchEntity
import com.example.tools.WebWatchManager
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WebWatchAndMigration7To8Test {

  private lateinit var server: MockWebServer
  private lateinit var client: OkHttpClient

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    client = OkHttpClient.Builder()
      .connectTimeout(5, TimeUnit.SECONDS)
      .readTimeout(5, TimeUnit.SECONDS)
      .build()
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  @Test
  fun migration7To8_createsWebWatchesTableWithoutDataLoss(): Unit = runBlocking<Unit> {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "migration_7_to_8_test.db"
    ctx.deleteDatabase(dbName)

    // Create a clean v7 database by building v7 schema manually from entities via VuzDatabase migrations 1..6
    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(ctx)
        .name(dbName)
        .callback(object : SupportSQLiteOpenHelper.Callback(1) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `users` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `username` TEXT NOT NULL, `pwHash` TEXT NOT NULL, `role` TEXT NOT NULL, `permissionsCsv` TEXT NOT NULL, `isLocked` INTEGER NOT NULL, `failedAttempts` INTEGER NOT NULL, `lockoutUntil` INTEGER NOT NULL, `recoveryHashesCsv` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_users_username` ON `users` (`username`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `sessions` (`token` TEXT NOT NULL, `userId` INTEGER NOT NULL, `username` TEXT NOT NULL, `deviceId` TEXT NOT NULL, `deviceName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `expiresAt` INTEGER NOT NULL, `isRevoked` INTEGER NOT NULL, PRIMARY KEY(`token`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `license_plans` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `code` TEXT NOT NULL, `nameVi` TEXT NOT NULL, `nameEn` TEXT NOT NULL, `priceVnd` INTEGER NOT NULL, `durationDays` INTEGER NOT NULL, `allowedCategoriesCsv` TEXT NOT NULL, `maxDeviceTransfers` INTEGER NOT NULL, `offlineGraceHours` INTEGER NOT NULL, `promoText` TEXT NOT NULL, `isActive` INTEGER NOT NULL)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_license_plans_code` ON `license_plans` (`code`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `user_licenses` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `userId` INTEGER NOT NULL, `planCode` TEXT NOT NULL, `deviceId` TEXT NOT NULL, `transferCount` INTEGER NOT NULL, `transferWindowStart` INTEGER NOT NULL, `activatedAt` INTEGER NOT NULL, `expiresAt` INTEGER, `lastVerifiedAt` INTEGER NOT NULL, `offlineGraceUntil` INTEGER NOT NULL, `signatureHmac` TEXT NOT NULL, `isRevoked` INTEGER NOT NULL, `anomalyFlag` INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `activation_codes` (`codeHash` TEXT NOT NULL, `codePreview` TEXT NOT NULL, `planCode` TEXT NOT NULL, `durationDays` INTEGER NOT NULL, `createdBy` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `usedBy` TEXT, `usedAt` INTEGER, `isRevoked` INTEGER NOT NULL, PRIMARY KEY(`codeHash`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `payment_requests` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `userId` INTEGER NOT NULL, `username` TEXT NOT NULL, `planCode` TEXT NOT NULL, `amountVnd` INTEGER NOT NULL, `method` TEXT NOT NULL, `transferRef` TEXT NOT NULL, `campaignId` INTEGER, `status` TEXT NOT NULL, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `resolvedBy` TEXT, `resolvedAt` INTEGER)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `campaigns` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `targetUrl` TEXT NOT NULL, `stepsCount` INTEGER NOT NULL, `rewardPlanCode` TEXT NOT NULL, `rewardDays` INTEGER NOT NULL, `cooldownHours` INTEGER NOT NULL, `isActive` INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `tool_configs` (`toolId` TEXT NOT NULL, `isEnabled` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `minTierOverride` TEXT, `runCount` INTEGER NOT NULL, `lastRunAt` INTEGER NOT NULL, PRIMARY KEY(`toolId`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `tool_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `userId` INTEGER NOT NULL, `toolId` TEXT NOT NULL, `toolName` TEXT NOT NULL, `category` TEXT NOT NULL, `paramsJson` TEXT NOT NULL, `outputSummary` TEXT NOT NULL, `rawOutput` TEXT NOT NULL, `success` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `ai_key_configs` (`providerId` TEXT NOT NULL, `encryptedApiKey` TEXT NOT NULL, `keyMask` TEXT NOT NULL, `baseUrl` TEXT NOT NULL, `selectedModel` TEXT NOT NULL, `isDefault` INTEGER NOT NULL, `isFallback` INTEGER NOT NULL, `promptTokens` INTEGER NOT NULL, `completionTokens` INTEGER NOT NULL, `totalRequests` INTEGER NOT NULL, `lastTestedAt` INTEGER NOT NULL, `testStatus` TEXT NOT NULL, PRIMARY KEY(`providerId`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `ai_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `userId` INTEGER NOT NULL, `role` TEXT NOT NULL, `mode` TEXT NOT NULL, `content` TEXT NOT NULL, `providerUsed` TEXT NOT NULL, `tokensUsed` INTEGER NOT NULL, `proposedToolId` TEXT, `proposedParamsJson` TEXT, `toolExecuted` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `plugins` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `version` TEXT NOT NULL, `description` TEXT NOT NULL, `author` TEXT NOT NULL, `category` TEXT NOT NULL, `sha256` TEXT NOT NULL, `workflowJson` TEXT NOT NULL, `isTrusted` INTEGER NOT NULL, `isEnabled` INTEGER NOT NULL, `installedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `notifications` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `titleVi` TEXT NOT NULL, `titleEn` TEXT NOT NULL, `bodyVi` TEXT NOT NULL, `bodyEn` TEXT NOT NULL, `kind` TEXT NOT NULL, `versionTag` TEXT, `isRead` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `audit_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, `actor` TEXT NOT NULL, `action` TEXT NOT NULL, `target` TEXT NOT NULL, `details` TEXT NOT NULL, `severity` TEXT NOT NULL)")
            db.execSQL("INSERT INTO `users` (`id`, `username`, `pwHash`, `role`, `permissionsCsv`, `isLocked`, `failedAttempts`, `lockoutUntil`, `recoveryHashesCsv`, `createdAt`) VALUES (1, 'v7_survivor', 'scrypt\$ok', 'user', '', 0, 0, 0, '', 1700000000000)")
          }
          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        })
        .build()
    )
    helper.writableDatabase.apply {
      VuzDatabase.MIGRATION_1_2.migrate(this)
      VuzDatabase.MIGRATION_2_3.migrate(this)
      VuzDatabase.MIGRATION_3_4.migrate(this)
      VuzDatabase.MIGRATION_4_5.migrate(this)
      VuzDatabase.MIGRATION_5_6.migrate(this)
      VuzDatabase.MIGRATION_6_7.migrate(this)
      version = 7
      close()
    }

    val roomDb = Room.databaseBuilder(ctx, VuzDatabase::class.java, dbName)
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

    assertNotNull(roomDb.userDao().findByUsername("v7_survivor"))
    val item = WebWatchEntity(
      id = "ww_1",
      ownerKey = "guest",
      title = "SSD NVMe 1TB",
      url = "https://example.com/ssd",
      targetPriceVnd = 1_500_000L,
    )
    roomDb.webWatchDao().upsert(item)
    val saved = roomDb.webWatchDao().findById("ww_1")
    assertNotNull(saved)
    assertEquals("SSD NVMe 1TB", saved?.title)

    roomDb.close()
    ctx.deleteDatabase(dbName)
  }

  @Test
  fun ssrfUrlValidation_robotsTxt_and_priceExtractionWorkCorrectly() {
    assertFalse(WebWatchManager.validatePublicWebUrl("http://127.0.0.1:8787").first)
    assertFalse(WebWatchManager.validatePublicWebUrl("http://localhost/admin").first)
    assertFalse(WebWatchManager.validatePublicWebUrl("http://192.168.1.1").first)
    assertFalse(WebWatchManager.validatePublicWebUrl("http://10.0.0.1/internal").first)
    assertFalse(WebWatchManager.validatePublicWebUrl("http://169.254.169.254/latest").first)
    assertFalse(WebWatchManager.validatePublicWebUrl("file:///etc/passwd").first)
    assertTrue(WebWatchManager.validatePublicWebUrl("https://shop.example.com/p/123").first)

    val robots = """
      User-agent: *
      Disallow: /checkout/
      Allow: /checkout/help
    """.trimIndent()
    assertFalse(WebWatchManager.isPathAllowedByRobotsTxt(robots, "/checkout/cart"))
    assertTrue(WebWatchManager.isPathAllowedByRobotsTxt(robots, "/checkout/help"))
    assertTrue(WebWatchManager.isPathAllowedByRobotsTxt(robots, "/product/mouse"))

    assertEquals(1_250_000L, WebWatchManager.extractPriceVnd("""<html><meta property="og:price:amount" content="1250000"></html>"""))
    assertEquals(890_000L, WebWatchManager.extractPriceVnd("""<html><body><span>Giá ưu đãi: 890.000đ</span></body></html>"""))
    assertEquals(499_000L, WebWatchManager.extractPriceVnd("""<html><body><div>499k</div></body></html>"""))

    assertNotNull(WebWatchManager.buildOpenToBuyIntent("https://shop.example.com/item"))
    assertEquals(Intent.ACTION_VIEW, WebWatchManager.buildOpenToBuyIntent("https://shop.example.com/item")?.action)
    assertNull(WebWatchManager.buildOpenToBuyIntent("http://127.0.0.1/local"))
  }

  @Test
  fun checkWatch_enforcesRobotsCooldown429BackoffBotBlockAndAlert(): Unit = runBlocking<Unit> {
    val baseWatch = WebWatchEntity(
      id = "ww_test",
      title = "Tai nghe Studio",
      url = server.url("/product/headphones").toString(),
      targetPriceVnd = 1_000_000L,
    )

    // 1. Cooldown active -> refuses network call
    val cooled = WebWatchManager.checkWatch(
      watch = baseWatch.copy(nextAllowedCheckAt = 2_000_000L),
      nowMs = 1_500_000L,
      client = client,
      allowLoopbackForTest = true,
    )
    assertEquals(0, server.requestCount)
    assertFalse(cooled.priceAlertTriggered)

    // 2. robots.txt disallow -> STATUS_ROBOTS_DISALLOWED
    server.enqueue(MockResponse().setResponseCode(200).setBody("User-agent: *\nDisallow: /product/"))
    val disallowed = WebWatchManager.checkWatch(
      watch = baseWatch,
      nowMs = 10_000_000L,
      client = client,
      allowLoopbackForTest = true,
    )
    assertEquals(WebWatchManager.STATUS_ROBOTS_DISALLOWED, disallowed.updated.status)

    // 3. HTTP 429 -> STATUS_RATE_LIMITED + exponential backoff
    server.enqueue(MockResponse().setResponseCode(200).setBody("User-agent: *\nAllow: /"))
    server.enqueue(MockResponse().setResponseCode(429).setBody("Too many requests"))
    val rateLimited = WebWatchManager.checkWatch(
      watch = baseWatch,
      nowMs = 20_000_000L,
      client = client,
      allowLoopbackForTest = true,
    )
    assertEquals(WebWatchManager.STATUS_RATE_LIMITED, rateLimited.updated.status)
    assertEquals(1, rateLimited.updated.backoffLevel)
    assertTrue(rateLimited.updated.nextAllowedCheckAt >= 20_000_000L + WebWatchManager.MIN_CHECK_INTERVAL_MS * 2)

    // 4. Bot challenge -> STATUS_BOT_BLOCKED
    server.enqueue(MockResponse().setResponseCode(200).setBody("User-agent: *\nAllow: /"))
    server.enqueue(MockResponse().setResponseCode(200).setBody("<html><title>Attention Required! | Cloudflare</title><div class='cf-turnstile'></div></html>"))
    val botBlocked = WebWatchManager.checkWatch(
      watch = baseWatch,
      nowMs = 30_000_000L,
      client = client,
      allowLoopbackForTest = true,
    )
    assertEquals(WebWatchManager.STATUS_BOT_BLOCKED, botBlocked.updated.status)
    assertTrue(botBlocked.messageVi.contains("Trang chặn bot"))

    // 5. Price <= targetPriceVnd -> STATUS_ALERT & priceAlertTriggered=true
    server.enqueue(MockResponse().setResponseCode(200).setBody("User-agent: *\nAllow: /"))
    server.enqueue(MockResponse().setResponseCode(200).setBody("<html><body><h1>Tai nghe</h1><p>Giá sốc 950.000 đ</p></body></html>"))
    val alerted = WebWatchManager.checkWatch(
      watch = baseWatch,
      nowMs = 40_000_000L,
      client = client,
      allowLoopbackForTest = true,
    )
    assertTrue(alerted.priceAlertTriggered)
    assertEquals(WebWatchManager.STATUS_ALERT, alerted.updated.status)
    assertEquals(950_000L, alerted.updated.lastPriceVnd)
  }
}
