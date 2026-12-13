package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
  tableName = "users",
  indices = [Index(value = ["username"], unique = true)],
)
data class UserEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val username: String,
  val pwHash: String,
  val role: String, // "user", "admin", "super_admin"
  val permissionsCsv: String = "",
  val isLocked: Boolean = false,
  val failedAttempts: Int = 0,
  val lockoutUntil: Long = 0L,
  val recoveryHashesCsv: String = "",
  val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "sessions")
data class SessionEntity(
  @PrimaryKey val token: String,
  val userId: Long,
  val username: String,
  val deviceId: String,
  val deviceName: String,
  val createdAt: Long,
  val expiresAt: Long,
  val isRevoked: Boolean = false,
)

@Entity(
  tableName = "license_plans",
  indices = [Index(value = ["code"], unique = true)],
)
data class LicensePlanEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val code: String,
  val nameVi: String,
  val nameEn: String,
  val priceVnd: Long,
  val durationDays: Int, // 0 = lifetime/unlimited
  val allowedCategoriesCsv: String,
  val maxDeviceTransfers: Int = 3,
  val offlineGraceHours: Int = 72,
  val promoText: String = "",
  val isActive: Boolean = true,
)

@Entity(tableName = "user_licenses")
data class UserLicenseEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: Long,
  val planCode: String,
  val deviceId: String,
  val boundDeviceHashesCsv: String = "",
  val transferCount: Int = 0,
  val transferWindowStart: Long = System.currentTimeMillis(),
  val activatedAt: Long = System.currentTimeMillis(),
  val expiresAt: Long?, // null for FREE or LIFETIME
  val lastVerifiedAt: Long = System.currentTimeMillis(),
  val offlineGraceUntil: Long,
  val signatureHmac: String,
  val isRevoked: Boolean = false,
  val anomalyFlag: Boolean = false,
)

@Entity(tableName = "activation_codes")
data class ActivationCodeEntity(
  @PrimaryKey val codeHash: String,
  val codePreview: String,
  val planCode: String,
  val durationDays: Int,
  val createdBy: String,
  val createdAt: Long = System.currentTimeMillis(),
  val usedBy: String? = null,
  val usedAt: Long? = null,
  val isRevoked: Boolean = false,
)

@Entity(tableName = "payment_requests")
data class PaymentRequestEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: Long,
  val username: String,
  val planCode: String,
  val amountVnd: Long,
  val method: String, // "BANK_TRANSFER", "LINK_CAMPAIGN", "ACTIVATION_CODE"
  val transferRef: String,
  val campaignId: Long? = null,
  val status: String, // "PENDING", "APPROVED", "REJECTED"
  val note: String = "",
  val createdAt: Long = System.currentTimeMillis(),
  val resolvedBy: String? = null,
  val resolvedAt: Long? = null,
)

@Entity(tableName = "campaigns")
data class CampaignEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val name: String,
  val targetUrl: String,
  val stepsCount: Int = 2,
  val rewardPlanCode: String = "TRIAL",
  val rewardDays: Int = 3,
  val cooldownHours: Int = 24,
  val isActive: Boolean = true,
)

@Entity(tableName = "tool_configs")
data class ToolConfigEntity(
  @PrimaryKey val toolId: String,
  val isEnabled: Boolean = true,
  val isFavorite: Boolean = false,
  val minTierOverride: String? = null,
  val runCount: Int = 0,
  val lastRunAt: Long = 0L,
)

@Entity(tableName = "tool_history")
data class ToolHistoryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: Long,
  val toolId: String,
  val toolName: String,
  val category: String,
  val paramsJson: String,
  val outputSummary: String,
  val rawOutput: String,
  val success: Boolean,
  val durationMs: Long,
  val timestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "ai_key_configs")
data class AiKeyConfigEntity(
  @PrimaryKey val providerId: String,
  val encryptedApiKey: String,
  val keyMask: String,
  val baseUrl: String,
  val selectedModel: String,
  val isDefault: Boolean = false,
  val isFallback: Boolean = false,
  val promptTokens: Long = 0L,
  val completionTokens: Long = 0L,
  val totalRequests: Long = 0L,
  val lastTestedAt: Long = 0L,
  val testStatus: String = "",
)

@Entity(tableName = "ai_conversations")
data class AiConversationEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: Long,
  val title: String,
  val pinned: Boolean = false,
  val presetId: Long = 1L,
  val createdAt: Long = System.currentTimeMillis(),
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "ai_prompt_presets")
data class AiPromptPresetEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val nameVi: String,
  val nameEn: String,
  val systemPrompt: String,
  val isCustom: Boolean = false,
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "ai_messages")
data class AiMessageEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val userId: Long,
  val role: String, // "user", "assistant", "system"
  val mode: String, // "CHAT", "TERMINAL", "AGENT"
  val content: String,
  val providerUsed: String = "",
  val tokensUsed: Long = 0L,
  val proposedToolId: String? = null,
  val proposedParamsJson: String? = null,
  val toolExecuted: Boolean = false,
  val timestamp: Long = System.currentTimeMillis(),
  val isError: Boolean = false,
  val errorCode: Int = 0,
  val failedPrompt: String? = null,
  val switchedNotice: String? = null,
  val conversationId: Long = 1L,
)

@Entity(tableName = "plugins")
data class PluginEntity(
  @PrimaryKey val id: String,
  val name: String,
  val version: String,
  val description: String,
  val author: String,
  val category: String,
  val sha256: String,
  val workflowJson: String, // Declarative HTTP/JSON pipeline (Play-policy compliant, zero DCL)
  val isTrusted: Boolean = false,
  val isEnabled: Boolean = false,
  val installedAt: Long = System.currentTimeMillis(),
  val pluginType: String = "DECLARATIVE", // "DECLARATIVE", "WEBAPP", "THEME", "APK", "SCRIPT"
  val status: String = "INSTALLED", // "INSTALLED", "REVOKED", "PENDING"
  val previousVersion: String = "",
  val previousWorkflowJson: String = "",
  val signerCertSha256: String = "",
  val permissionsCsv: String = "",
  val downloadUrl: String = "",
  val accentHex: String = "",
  val isRevoked: Boolean = false,
)

@Entity(tableName = "notifications")
data class NotificationEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val titleVi: String,
  val titleEn: String,
  val bodyVi: String,
  val bodyEn: String,
  val kind: String = "INFO", // "INFO", "UPDATE", "SECURITY", "PROMO"
  val versionTag: String? = null,
  val isRead: Boolean = false,
  val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val timestamp: Long = System.currentTimeMillis(),
  val actor: String,
  val action: String,
  val target: String,
  val details: String,
  val severity: String = "INFO", // "INFO", "WARN", "ALERT"
  val prevHash: String = "GENESIS",
  val hash: String = "",
)

@Entity(tableName = "personal_notes")
data class PersonalNoteEntity(
  @PrimaryKey val id: String,
  val ownerKey: String,
  val title: String,
  val content: String,
  val category: String = "GENERAL",
  val pinned: Boolean = false,
  val encrypted: Boolean = false,
  val archived: Boolean = false,
  val createdAt: Long = System.currentTimeMillis(),
  val updatedAt: Long = System.currentTimeMillis(),
  val lastSyncedUpdatedAt: Long = 0L,
  val syncStatus: String = "LOCAL_ONLY",
  val conflictServerJson: String? = null,
)

@Entity(tableName = "personal_todos")
data class PersonalTodoEntity(
  @PrimaryKey val id: String,
  val ownerKey: String,
  val title: String,
  val note: String = "",
  val completed: Boolean = false,
  val priority: String = "MEDIUM",
  val dueAt: Long = 0L,
  val reminderAt: Long = 0L,
  val category: String = "PERSONAL",
  val createdAt: Long = System.currentTimeMillis(),
  val updatedAt: Long = System.currentTimeMillis(),
  val lastSyncedUpdatedAt: Long = 0L,
  val syncStatus: String = "LOCAL_ONLY",
  val conflictServerJson: String? = null,
)

@Entity(tableName = "personal_expenses")
data class PersonalExpenseEntity(
  @PrimaryKey val id: String,
  val ownerKey: String,
  val title: String,
  val amountVnd: Long,
  val entryType: String = "EXPENSE",
  val category: String = "OTHER",
  val note: String = "",
  val occurredAt: Long = System.currentTimeMillis(),
  val createdAt: Long = System.currentTimeMillis(),
  val updatedAt: Long = System.currentTimeMillis(),
  val lastSyncedUpdatedAt: Long = 0L,
  val syncStatus: String = "LOCAL_ONLY",
  val conflictServerJson: String? = null,
)

@Entity(tableName = "pomodoro_sessions")
data class PomodoroSessionEntity(
  @PrimaryKey val id: String,
  val ownerKey: String,
  val label: String,
  val focusMinutes: Int,
  val breakMinutes: Int,
  val completedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "vault_entries")
data class VaultEntryEntity(
  @PrimaryKey val id: String,
  val ownerKey: String,
  val title: String,
  val username: String,
  val encryptedSecret: String,
  val category: String = "APP", // "WEB", "APP", "BANK", "OTHER"
  val note: String = "",
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "workflow_recipes")
data class WorkflowRecipeEntity(
  @PrimaryKey val id: String,
  val ownerKey: String,
  val name: String,
  val description: String = "",
  val triggerType: String = "MANUAL", // "MANUAL", "SCHEDULED", "CHARGING", "WIFI_CHANGE", "APP_LAUNCH"
  val intervalMinutes: Int = 60,
  val stepsJson: String = "[]",
  val isEnabled: Boolean = true,
  val lastRunAt: Long = 0L,
  val lastStatus: String = "IDLE",
  val createdAt: Long = System.currentTimeMillis(),
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "workflow_runs")
data class WorkflowRunEntity(
  @PrimaryKey val id: String,
  val recipeId: String,
  val recipeName: String,
  val triggerSource: String,
  val status: String, // "RUNNING", "COMPLETED", "FAILED", "SUSPENDED_APPROVAL", "REJECTED"
  val currentStepIndex: Int = 0,
  val contextOutputsJson: String = "{}",
  val pendingStepToolId: String? = null,
  val pendingStepReason: String? = null,
  val stepLogsJson: String = "[]",
  val startedAt: Long = System.currentTimeMillis(),
  val finishedAt: Long? = null,
)

@Entity(
  tableName = "plugin_capability_grants",
  primaryKeys = ["pluginId", "version"],
)
data class PluginGrantEntity(
  val pluginId: String,
  val version: String,
  val grantedCapabilitiesCsv: String,
  val approvedAt: Long = System.currentTimeMillis(),
  val approvedBy: String = "",
)

@Entity(tableName = "web_watches")
data class WebWatchEntity(
  @PrimaryKey val id: String,
  val ownerKey: String = "guest",
  val title: String,
  val url: String,
  val targetPriceVnd: Long? = null,
  val targetDropPct: Int? = null,
  val lastPriceVnd: Long? = null,
  val baselinePriceVnd: Long? = null,
  val currency: String = "VND",
  val status: String = "ACTIVE", // ACTIVE, ALERT, BOT_BLOCKED, ROBOTS_DISALLOWED, RATE_LIMITED, ERROR
  val lastError: String = "",
  val lastCheckedAt: Long = 0L,
  val nextAllowedCheckAt: Long = 0L,
  val backoffLevel: Int = 0,
  val createdAt: Long = System.currentTimeMillis(),
)
