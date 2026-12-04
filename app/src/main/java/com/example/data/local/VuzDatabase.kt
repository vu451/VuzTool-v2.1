package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.AiProvider
import com.example.data.model.PlanType
import com.example.data.model.ToolCategory

@Database(
  entities = [
    UserEntity::class,
    SessionEntity::class,
    LicensePlanEntity::class,
    UserLicenseEntity::class,
    ActivationCodeEntity::class,
    PaymentRequestEntity::class,
    CampaignEntity::class,
    ToolConfigEntity::class,
    ToolHistoryEntity::class,
    AiKeyConfigEntity::class,
    AiMessageEntity::class,
    PluginEntity::class,
    NotificationEntity::class,
    AuditLogEntity::class,
    PersonalNoteEntity::class,
    PersonalTodoEntity::class,
    PersonalExpenseEntity::class,
  ],
  version = 3,
  exportSchema = true,
)
abstract class VuzDatabase : RoomDatabase() {
  abstract fun userDao(): UserDao
  abstract fun sessionDao(): SessionDao
  abstract fun licenseDao(): LicenseDao
  abstract fun paymentDao(): PaymentDao
  abstract fun toolDao(): ToolDao
  abstract fun aiDao(): AiDao
  abstract fun systemDao(): SystemDao
  abstract fun personalDao(): PersonalDao

  companion object {
    @Volatile private var instance: VuzDatabase? = null

    private val MIGRATION_1_2 = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `personal_notes` (
            `id` TEXT NOT NULL PRIMARY KEY,
            `ownerKey` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `content` TEXT NOT NULL,
            `category` TEXT NOT NULL,
            `pinned` INTEGER NOT NULL,
            `encrypted` INTEGER NOT NULL,
            `archived` INTEGER NOT NULL,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            `lastSyncedUpdatedAt` INTEGER NOT NULL,
            `syncStatus` TEXT NOT NULL,
            `conflictServerJson` TEXT
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `personal_todos` (
            `id` TEXT NOT NULL PRIMARY KEY,
            `ownerKey` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `note` TEXT NOT NULL,
            `completed` INTEGER NOT NULL,
            `priority` TEXT NOT NULL,
            `dueAt` INTEGER NOT NULL,
            `reminderAt` INTEGER NOT NULL,
            `category` TEXT NOT NULL,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            `lastSyncedUpdatedAt` INTEGER NOT NULL,
            `syncStatus` TEXT NOT NULL,
            `conflictServerJson` TEXT
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `personal_expenses` (
            `id` TEXT NOT NULL PRIMARY KEY,
            `ownerKey` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `amountVnd` INTEGER NOT NULL,
            `entryType` TEXT NOT NULL,
            `category` TEXT NOT NULL,
            `note` TEXT NOT NULL,
            `occurredAt` INTEGER NOT NULL,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            `lastSyncedUpdatedAt` INTEGER NOT NULL,
            `syncStatus` TEXT NOT NULL,
            `conflictServerJson` TEXT
          )
          """.trimIndent()
        )
      }
    }

    val MIGRATION_2_3 = object : Migration(2, 3) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `ai_messages` ADD COLUMN `isError` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `ai_messages` ADD COLUMN `errorCode` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `ai_messages` ADD COLUMN `failedPrompt` TEXT")
        db.execSQL("ALTER TABLE `ai_messages` ADD COLUMN `switchedNotice` TEXT")
      }
    }

    fun getInstance(context: Context): VuzDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          VuzDatabase::class.java,
          "vuz_tool_core.db",
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3)
          .build()
          .also { instance = it }
      }
    }

    suspend fun seedDefaultsIfEmpty(db: VuzDatabase) {
      val licenseDao = db.licenseDao()
      if (licenseDao.findPlan(PlanType.FREE.code) == null) {
        val allCats = ToolCategory.entries.joinToString(",") { it.id }
        val freeCats = listOf(
          ToolCategory.NETWORK,
          ToolCategory.SYSTEM,
          ToolCategory.DEVELOPER,
          ToolCategory.FILE,
          ToolCategory.DIAGNOSTIC,
        ).joinToString(",") { it.id }

        licenseDao.upsertPlan(
          LicensePlanEntity(
            code = PlanType.FREE.code,
            nameVi = "Miễn phí",
            nameEn = "Free",
            priceVnd = 0,
            durationDays = 0,
            allowedCategoriesCsv = freeCats,
            maxDeviceTransfers = 1,
            offlineGraceHours = 24,
            promoText = "Cơ bản • 5 nhóm công cụ",
          )
        )
        licenseDao.upsertPlan(
          LicensePlanEntity(
            code = PlanType.TRIAL.code,
            nameVi = "Dùng thử 7 ngày",
            nameEn = "7-Day Trial",
            priceVnd = 0,
            durationDays = 7,
            allowedCategoriesCsv = allCats,
            maxDeviceTransfers = 1,
            offlineGraceHours = 48,
            promoText = "Mở toàn bộ 67 công cụ • 1 lần/tài khoản",
          )
        )
        licenseDao.upsertPlan(
          LicensePlanEntity(
            code = PlanType.MONTHLY.code,
            nameVi = "Pro Hàng tháng",
            nameEn = "Pro Monthly",
            priceVnd = 79_000,
            durationDays = 30,
            allowedCategoriesCsv = allCats,
            maxDeviceTransfers = 3,
            offlineGraceHours = 72,
            promoText = "Phổ biến • AI Agent & Bảo mật",
          )
        )
        licenseDao.upsertPlan(
          LicensePlanEntity(
            code = PlanType.YEARLY.code,
            nameVi = "Pro Hàng năm",
            nameEn = "Pro Yearly",
            priceVnd = 690_000,
            durationDays = 365,
            allowedCategoriesCsv = allCats,
            maxDeviceTransfers = 5,
            offlineGraceHours = 168,
            promoText = "Tiết kiệm 27%",
          )
        )
        licenseDao.upsertPlan(
          LicensePlanEntity(
            code = PlanType.LIFETIME.code,
            nameVi = "Trọn đời",
            nameEn = "Lifetime",
            priceVnd = 1_990_000,
            durationDays = 0,
            allowedCategoriesCsv = allCats,
            maxDeviceTransfers = 10,
            offlineGraceHours = 720,
            promoText = "Toàn quyền vĩnh viễn",
          )
        )
      }

      val aiDao = db.aiDao()
      AiProvider.entries.forEach { p ->
        if (aiDao.findConfig(p.id) == null) {
          aiDao.upsertConfig(
            AiKeyConfigEntity(
              providerId = p.id,
              encryptedApiKey = "",
              keyMask = "",
              baseUrl = p.defaultBaseUrl,
              selectedModel = p.defaultModel,
              isDefault = p == AiProvider.FIREBASE_AI,
              isFallback = p == AiProvider.LOCAL,
            )
          )
        }
      }

      val paymentDao = db.paymentDao()
      val sysDao = db.systemDao()
      val toolDao = db.toolDao()
      if (toolDao.findConfig("_seed_v1") == null) {
        toolDao.upsertConfig(ToolConfigEntity(toolId = "_seed_v1", isEnabled = true))
        paymentDao.upsertCampaign(
          CampaignEntity(
            name = "Chiến dịch Cộng đồng Vuz Hub (Nhận Trial 3 ngày)",
            targetUrl = "https://github.com",
            stepsCount = 2,
            rewardPlanCode = PlanType.TRIAL.code,
            rewardDays = 3,
            cooldownHours = 24,
            isActive = true,
          )
        )
        sysDao.insertNotification(
          NotificationEntity(
            titleVi = "Chào mừng đến với Vuz Tool v3.0",
            titleEn = "Welcome to Vuz Tool v3.0",
            bodyVi = "74 công cụ, Gemini model động, Kho Plugin khai báo, Quét LAN, Bot Telegram/Webhook & Widget màn hình chính đã sẵn sàng.",
            bodyEn = "74 tools, dynamic Gemini models, Declarative Plugin Store, LAN scanner, Telegram/Webhook bot & Home Widget are ready.",
            kind = "UPDATE",
            versionTag = "3.0.0",
          )
        )
      }
    }
  }
}
