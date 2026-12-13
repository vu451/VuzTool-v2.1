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
    AiConversationEntity::class,
    AiPromptPresetEntity::class,
    AiMessageEntity::class,
    PluginEntity::class,
    NotificationEntity::class,
    AuditLogEntity::class,
    PersonalNoteEntity::class,
    PersonalTodoEntity::class,
    PersonalExpenseEntity::class,
    PomodoroSessionEntity::class,
    VaultEntryEntity::class,
    WorkflowRecipeEntity::class,
    WorkflowRunEntity::class,
    PluginGrantEntity::class,
    WebWatchEntity::class,
  ],
  version = 8,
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
  abstract fun pomodoroDao(): PomodoroDao
  abstract fun vaultDao(): VaultDao
  abstract fun workflowDao(): WorkflowDao
  abstract fun pluginGrantDao(): PluginGrantDao
  abstract fun webWatchDao(): WebWatchDao

  companion object {
    @Volatile private var instance: VuzDatabase? = null

    val MIGRATION_1_2 = object : Migration(1, 2) {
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

    val MIGRATION_3_4 = object : Migration(3, 4) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `ai_conversations` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `userId` INTEGER NOT NULL,
            `title` TEXT NOT NULL,
            `pinned` INTEGER NOT NULL,
            `presetId` INTEGER NOT NULL,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `ai_prompt_presets` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `nameVi` TEXT NOT NULL,
            `nameEn` TEXT NOT NULL,
            `systemPrompt` TEXT NOT NULL,
            `isCustom` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL
          )
          """.trimIndent()
        )
        val now = System.currentTimeMillis()
        db.execSQL(
          "INSERT OR IGNORE INTO `ai_conversations` (`id`, `userId`, `title`, `pinned`, `presetId`, `createdAt`, `updatedAt`) VALUES (1, 0, 'Cuộc trò chuyện chính', 0, 1, $now, $now)"
        )
        db.execSQL(
          "INSERT OR IGNORE INTO `ai_prompt_presets` (`id`, `nameVi`, `nameEn`, `systemPrompt`, `isCustom`, `updatedAt`) VALUES " +
            "(1, 'Mặc định', 'General', 'Bạn là trợ lý Kim Vũ AI thông minh, trả lời rõ ràng, chính xác và thực tế.', 0, $now)," +
            "(2, 'Lập trình', 'Coding', 'Bạn là kỹ sư phần mềm chuyên Android/Kotlin/Python/Web. Viết code sạch, có giải thích ngắn và ví dụ chạy được.', 0, $now)," +
            "(3, 'Dịch thuật', 'Translate', 'Dịch tự nhiên, chuẩn ngữ cảnh giữa Tiếng Việt và Tiếng Anh, giữ nguyên thuật ngữ kỹ thuật quan trọng.', 0, $now)," +
            "(4, 'Tóm tắt & Giải thích', 'Summarize', 'Tóm tắt ý chính bằng gạch đầu dòng súc tích và giải thích dễ hiểu cho người mới.', 0, $now)"
        )
        db.execSQL("ALTER TABLE `ai_messages` ADD COLUMN `conversationId` INTEGER NOT NULL DEFAULT 1")
      }
    }

    val MIGRATION_4_5 = object : Migration(4, 5) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `user_licenses` ADD COLUMN `boundDeviceHashesCsv` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `plugins` ADD COLUMN `pluginType` TEXT NOT NULL DEFAULT 'DECLARATIVE'")
        db.execSQL("ALTER TABLE `plugins` ADD COLUMN `status` TEXT NOT NULL DEFAULT 'INSTALLED'")
        db.execSQL("ALTER TABLE `plugins` ADD COLUMN `previousVersion` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `plugins` ADD COLUMN `previousWorkflowJson` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `plugins` ADD COLUMN `signerCertSha256` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `plugins` ADD COLUMN `permissionsCsv` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `plugins` ADD COLUMN `downloadUrl` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `plugins` ADD COLUMN `accentHex` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `plugins` ADD COLUMN `isRevoked` INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `pomodoro_sessions` (
            `id` TEXT NOT NULL PRIMARY KEY,
            `ownerKey` TEXT NOT NULL,
            `label` TEXT NOT NULL,
            `focusMinutes` INTEGER NOT NULL,
            `breakMinutes` INTEGER NOT NULL,
            `completedAt` INTEGER NOT NULL
          )
          """.trimIndent()
        )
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
      }
    }

    val MIGRATION_5_6 = object : Migration(5, 6) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `workflow_recipes` (
            `id` TEXT NOT NULL PRIMARY KEY,
            `ownerKey` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `description` TEXT NOT NULL,
            `triggerType` TEXT NOT NULL,
            `intervalMinutes` INTEGER NOT NULL,
            `stepsJson` TEXT NOT NULL,
            `isEnabled` INTEGER NOT NULL,
            `lastRunAt` INTEGER NOT NULL,
            `lastStatus` TEXT NOT NULL,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `workflow_runs` (
            `id` TEXT NOT NULL PRIMARY KEY,
            `recipeId` TEXT NOT NULL,
            `recipeName` TEXT NOT NULL,
            `triggerSource` TEXT NOT NULL,
            `status` TEXT NOT NULL,
            `currentStepIndex` INTEGER NOT NULL,
            `contextOutputsJson` TEXT NOT NULL,
            `pendingStepToolId` TEXT,
            `pendingStepReason` TEXT,
            `stepLogsJson` TEXT NOT NULL,
            `startedAt` INTEGER NOT NULL,
            `finishedAt` INTEGER
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `plugin_capability_grants` (
            `pluginId` TEXT NOT NULL,
            `version` TEXT NOT NULL,
            `grantedCapabilitiesCsv` TEXT NOT NULL,
            `approvedAt` INTEGER NOT NULL,
            `approvedBy` TEXT NOT NULL,
            PRIMARY KEY(`pluginId`, `version`)
          )
          """.trimIndent()
        )
      }
    }

    val MIGRATION_6_7 = object : Migration(6, 7) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `audit_logs` ADD COLUMN `prevHash` TEXT NOT NULL DEFAULT 'GENESIS'")
        db.execSQL("ALTER TABLE `audit_logs` ADD COLUMN `hash` TEXT NOT NULL DEFAULT ''")
      }
    }

    val MIGRATION_7_8 = object : Migration(7, 8) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `web_watches` (
            `id` TEXT NOT NULL PRIMARY KEY,
            `ownerKey` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `url` TEXT NOT NULL,
            `targetPriceVnd` INTEGER,
            `targetDropPct` INTEGER,
            `lastPriceVnd` INTEGER,
            `baselinePriceVnd` INTEGER,
            `currency` TEXT NOT NULL,
            `status` TEXT NOT NULL,
            `lastError` TEXT NOT NULL,
            `lastCheckedAt` INTEGER NOT NULL,
            `nextAllowedCheckAt` INTEGER NOT NULL,
            `backoffLevel` INTEGER NOT NULL,
            `createdAt` INTEGER NOT NULL
          )
          """.trimIndent()
        )
      }
    }

    fun getInstance(context: Context): VuzDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          VuzDatabase::class.java,
          "vuz_tool_core.db",
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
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
            offlineGraceHours = 168,
            promoText = "Cơ bản • Hạn mức Free hàng ngày",
            isActive = true,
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
            maxDeviceTransfers = 2,
            offlineGraceHours = 168,
            promoText = "Lưu trữ nội bộ",
            isActive = false,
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
            maxDeviceTransfers = 2,
            offlineGraceHours = 168,
            promoText = "Mở khóa toàn bộ • 2 thiết bị • Offline 7 ngày",
            isActive = true,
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
            maxDeviceTransfers = 2,
            offlineGraceHours = 168,
            promoText = "Tiết kiệm 27% • 2 thiết bị • Offline 7 ngày",
            isActive = true,
          )
        )
        licenseDao.upsertPlan(
          LicensePlanEntity(
            code = PlanType.LIFETIME.code,
            nameVi = "Trọn đời (Legacy)",
            nameEn = "Lifetime (Legacy)",
            priceVnd = 1_990_000,
            durationDays = 0,
            allowedCategoriesCsv = allCats,
            maxDeviceTransfers = 2,
            offlineGraceHours = 168,
            promoText = "Gói cũ",
            isActive = false,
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

      if (aiDao.countPromptPresets() == 0) {
        val now = System.currentTimeMillis()
        aiDao.upsertPromptPreset(
          AiPromptPresetEntity(
            id = 1L,
            nameVi = "Mặc định",
            nameEn = "General",
            systemPrompt = "Bạn là trợ lý Vz Tool AI thông minh, trả lời rõ ràng, chính xác và thực tế.",
            isCustom = false,
            updatedAt = now,
          )
        )
        aiDao.upsertPromptPreset(
          AiPromptPresetEntity(
            id = 2L,
            nameVi = "Lập trình",
            nameEn = "Coding",
            systemPrompt = "Bạn là kỹ sư phần mềm chuyên Android/Kotlin/Python/Web. Viết code sạch, có giải thích ngắn và ví dụ chạy được.",
            isCustom = false,
            updatedAt = now,
          )
        )
        aiDao.upsertPromptPreset(
          AiPromptPresetEntity(
            id = 3L,
            nameVi = "Dịch thuật",
            nameEn = "Translate",
            systemPrompt = "Dịch tự nhiên, chuẩn ngữ cảnh giữa Tiếng Việt và Tiếng Anh, giữ nguyên thuật ngữ kỹ thuật quan trọng.",
            isCustom = false,
            updatedAt = now,
          )
        )
        aiDao.upsertPromptPreset(
          AiPromptPresetEntity(
            id = 4L,
            nameVi = "Tóm tắt & Giải thích",
            nameEn = "Summarize",
            systemPrompt = "Tóm tắt ý chính bằng gạch đầu dòng súc tích và giải thích dễ hiểu cho người mới.",
            isCustom = false,
            updatedAt = now,
          )
        )
      }
      if (aiDao.findConversation(1L) == null) {
        val now = System.currentTimeMillis()
        aiDao.insertConversation(
          AiConversationEntity(
            id = 1L,
            userId = 0L,
            title = "Cuộc trò chuyện chính",
            pinned = false,
            presetId = 1L,
            createdAt = now,
            updatedAt = now,
          )
        )
      }

      val paymentDao = db.paymentDao()
      val sysDao = db.systemDao()
      val toolDao = db.toolDao()
      if (toolDao.findConfig("_seed_v1") == null) {
        toolDao.upsertConfig(ToolConfigEntity(toolId = "_seed_v1", isEnabled = true))
        paymentDao.upsertCampaign(
          CampaignEntity(
            name = "Chiến dịch Cộng đồng Vz Tool (Nhận Trial 3 ngày)",
            targetUrl = "https://github.com",
            stepsCount = 2,
            rewardPlanCode = PlanType.TRIAL.code,
            rewardDays = 3,
            cooldownHours = 24,
            isActive = true,
          )
        )
        val ver = com.example.BuildConfig.VERSION_NAME
        sysDao.insertNotification(
          NotificationEntity(
            titleVi = "Chào mừng đến với Vz Tool v$ver",
            titleEn = "Welcome to Vz Tool v$ver",
            bodyVi = "AI Hub, Công cụ hằng ngày, Dev Studio, Quét LAN & Widget màn hình chính đã sẵn sàng.",
            bodyEn = "AI Hub, Daily utilities, Dev Studio, LAN scanner & Home Widget are ready.",
            kind = "UPDATE",
            versionTag = ver,
          )
        )
      }
    }
  }
}
