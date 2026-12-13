package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface UserDao {
  @Query("SELECT * FROM users ORDER BY createdAt ASC")
  fun observeAll(): Flow<List<UserEntity>>

  @Query("SELECT * FROM users WHERE username = :username LIMIT 1")
  suspend fun findByUsername(username: String): UserEntity?

  @Query("SELECT * FROM users WHERE id = :id LIMIT 1")
  suspend fun findById(id: Long): UserEntity?

  @Query("SELECT COUNT(*) FROM users WHERE role = 'super_admin'")
  suspend fun countSuperAdmins(): Int

  @Query("SELECT COUNT(*) FROM users WHERE role = 'super_admin'")
  fun observeSuperAdminCount(): Flow<Int>

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insert(user: UserEntity): Long

  @Update
  suspend fun update(user: UserEntity)

  @Query("DELETE FROM users WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface SessionDao {
  @Query("SELECT * FROM sessions WHERE isRevoked = 0 ORDER BY createdAt DESC")
  fun observeActiveSessions(): Flow<List<SessionEntity>>

  @Query("SELECT * FROM sessions WHERE token = :token AND isRevoked = 0 LIMIT 1")
  suspend fun findActiveByToken(token: String): SessionEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(session: SessionEntity)

  @Query("UPDATE sessions SET isRevoked = 1 WHERE token = :token")
  suspend fun revokeToken(token: String)

  @Query("UPDATE sessions SET isRevoked = 1 WHERE userId = :userId")
  suspend fun revokeUserSessions(userId: Long)

  @Query("DELETE FROM sessions WHERE userId = :userId")
  suspend fun deleteUserSessions(userId: Long)
}

@Dao
interface LicenseDao {
  @Query("SELECT * FROM license_plans ORDER BY priceVnd ASC")
  fun observePlans(): Flow<List<LicensePlanEntity>>

  @Query("SELECT * FROM license_plans WHERE code = :code LIMIT 1")
  suspend fun findPlan(code: String): LicensePlanEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertPlan(plan: LicensePlanEntity)

  @Query("SELECT * FROM user_licenses WHERE userId = :userId AND isRevoked = 0 ORDER BY activatedAt DESC LIMIT 1")
  fun observeLatestLicense(userId: Long): Flow<UserLicenseEntity?>

  @Query("SELECT * FROM user_licenses WHERE userId = :userId ORDER BY activatedAt DESC")
  fun observeLicenseHistory(userId: Long): Flow<List<UserLicenseEntity>>

  @Query("SELECT * FROM user_licenses ORDER BY activatedAt DESC")
  fun observeAllLicenses(): Flow<List<UserLicenseEntity>>

  @Query("SELECT * FROM user_licenses WHERE userId = :userId AND isRevoked = 0 ORDER BY activatedAt DESC LIMIT 1")
  suspend fun getActiveLicenseForUser(userId: Long): UserLicenseEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertLicense(lic: UserLicenseEntity): Long

  @Update
  suspend fun updateLicense(lic: UserLicenseEntity)

  @Query("UPDATE user_licenses SET isRevoked = 1 WHERE userId = :userId AND isRevoked = 0")
  suspend fun revokeActiveForUser(userId: Long)

  @Query("DELETE FROM user_licenses WHERE userId = :userId")
  suspend fun deleteUserLicenses(userId: Long)
}

@Dao
interface PaymentDao {
  @Query("SELECT * FROM activation_codes ORDER BY createdAt DESC")
  fun observeCodes(): Flow<List<ActivationCodeEntity>>

  @Query("SELECT * FROM activation_codes WHERE codeHash = :hash LIMIT 1")
  suspend fun findCode(hash: String): ActivationCodeEntity?

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insertCode(code: ActivationCodeEntity)

  @Update
  suspend fun updateCode(code: ActivationCodeEntity)

  @Query("SELECT * FROM payment_requests ORDER BY createdAt DESC")
  fun observeAllPayments(): Flow<List<PaymentRequestEntity>>

  @Query("SELECT * FROM payment_requests WHERE userId = :userId ORDER BY createdAt DESC")
  fun observeUserPayments(userId: Long): Flow<List<PaymentRequestEntity>>

  @Query("SELECT * FROM payment_requests WHERE transferRef = :ref LIMIT 1")
  suspend fun findByTransferRef(ref: String): PaymentRequestEntity?

  @Query("SELECT * FROM payment_requests WHERE userId = :userId AND campaignId = :campaignId AND createdAt > :sinceMs LIMIT 1")
  suspend fun findRecentCampaignClaim(userId: Long, campaignId: Long, sinceMs: Long): PaymentRequestEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertPayment(req: PaymentRequestEntity): Long

  @Update
  suspend fun updatePayment(req: PaymentRequestEntity)

  @Query("SELECT * FROM campaigns ORDER BY id ASC")
  fun observeCampaigns(): Flow<List<CampaignEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertCampaign(campaign: CampaignEntity): Long

  @Query("DELETE FROM payment_requests WHERE userId = :userId")
  suspend fun deleteUserPayments(userId: Long)
}

@Dao
interface ToolDao {
  @Query("SELECT * FROM tool_configs")
  fun observeConfigs(): Flow<List<ToolConfigEntity>>

  @Query("SELECT * FROM tool_configs WHERE toolId = :toolId LIMIT 1")
  suspend fun findConfig(toolId: String): ToolConfigEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertConfig(config: ToolConfigEntity)

  @Query("SELECT * FROM tool_history WHERE userId = :userId ORDER BY timestamp DESC LIMIT 100")
  fun observeUserHistory(userId: Long): Flow<List<ToolHistoryEntity>>

  @Query("SELECT * FROM tool_history ORDER BY timestamp DESC LIMIT 200")
  fun observeAllHistory(): Flow<List<ToolHistoryEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertHistory(entry: ToolHistoryEntity)

  @Query("DELETE FROM tool_history WHERE userId = :userId")
  suspend fun clearHistory(userId: Long)
}

@Dao
interface AiDao {
  @Query("SELECT * FROM ai_key_configs ORDER BY providerId ASC")
  fun observeConfigs(): Flow<List<AiKeyConfigEntity>>

  @Query("SELECT * FROM ai_key_configs WHERE providerId = :providerId LIMIT 1")
  suspend fun findConfig(providerId: String): AiKeyConfigEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertConfig(config: AiKeyConfigEntity)

  @Query("DELETE FROM ai_key_configs WHERE providerId = :providerId")
  suspend fun deleteConfig(providerId: String)

  @Query("UPDATE ai_key_configs SET isDefault = (providerId = :providerId)")
  suspend fun setDefaultProvider(providerId: String)

  @Query("UPDATE ai_key_configs SET isFallback = (providerId = :providerId)")
  suspend fun setFallbackProvider(providerId: String)

  @Query("SELECT * FROM ai_messages WHERE userId = :userId ORDER BY timestamp ASC")
  fun observeMessages(userId: Long): Flow<List<AiMessageEntity>>

  @Query("SELECT * FROM ai_messages WHERE conversationId = :conversationId ORDER BY timestamp ASC")
  fun observeMessagesByConversation(conversationId: Long): Flow<List<AiMessageEntity>>

  @Query("SELECT * FROM ai_messages WHERE conversationId = :conversationId ORDER BY timestamp ASC")
  suspend fun getMessagesByConversationOnce(conversationId: Long): List<AiMessageEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertMessage(msg: AiMessageEntity): Long

  @Update
  suspend fun updateMessage(msg: AiMessageEntity)

  @Query("DELETE FROM ai_messages WHERE id = :id")
  suspend fun deleteMessageById(id: Long)

  @Query("DELETE FROM ai_messages WHERE userId = :userId")
  suspend fun clearMessages(userId: Long)

  @Query("DELETE FROM ai_messages WHERE conversationId = :conversationId")
  suspend fun clearMessagesForConversation(conversationId: Long)

  @Query("SELECT * FROM ai_conversations WHERE userId = :userId OR userId = 0 ORDER BY pinned DESC, updatedAt DESC")
  fun observeConversations(userId: Long): Flow<List<AiConversationEntity>>

  @Query("SELECT * FROM ai_conversations WHERE id = :id LIMIT 1")
  suspend fun findConversation(id: Long): AiConversationEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertConversation(conv: AiConversationEntity): Long

  @Query("UPDATE ai_conversations SET title = :title, updatedAt = :updatedAt WHERE id = :id")
  suspend fun updateConversationTitle(id: Long, title: String, updatedAt: Long)

  @Query("UPDATE ai_conversations SET pinned = :pinned, updatedAt = :updatedAt WHERE id = :id")
  suspend fun setConversationPinned(id: Long, pinned: Boolean, updatedAt: Long)

  @Query("UPDATE ai_conversations SET presetId = :presetId, updatedAt = :updatedAt WHERE id = :id")
  suspend fun setConversationPreset(id: Long, presetId: Long, updatedAt: Long)

  @Query("UPDATE ai_conversations SET updatedAt = :updatedAt WHERE id = :id")
  suspend fun touchConversation(id: Long, updatedAt: Long)

  @Query("DELETE FROM ai_conversations WHERE id = :id")
  suspend fun deleteConversationById(id: Long)

  @Query("DELETE FROM ai_conversations WHERE userId = :userId")
  suspend fun clearConversationsForUser(userId: Long)

  @Query("UPDATE ai_key_configs SET keyMask = '', testStatus = ''")
  suspend fun clearAllKeyMetadata()

  @Query("SELECT * FROM ai_prompt_presets ORDER BY isCustom ASC, id ASC")
  fun observePromptPresets(): Flow<List<AiPromptPresetEntity>>

  @Query("SELECT * FROM ai_prompt_presets WHERE id = :id LIMIT 1")
  suspend fun findPromptPreset(id: Long): AiPromptPresetEntity?

  @Query("SELECT COUNT(*) FROM ai_prompt_presets")
  suspend fun countPromptPresets(): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertPromptPreset(preset: AiPromptPresetEntity): Long

  @Query("DELETE FROM ai_prompt_presets WHERE id = :id AND isCustom = 1")
  suspend fun deleteCustomPromptPreset(id: Long)
}

@Dao
interface SystemDao {
  @Query("SELECT * FROM plugins ORDER BY installedAt DESC")
  fun observePlugins(): Flow<List<PluginEntity>>

  @Query("SELECT * FROM plugins WHERE id = :id LIMIT 1")
  suspend fun findPlugin(id: String): PluginEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertPlugin(plugin: PluginEntity)

  @Query("DELETE FROM plugins WHERE id = :id")
  suspend fun deletePlugin(id: String)

  @Query("SELECT * FROM notifications ORDER BY createdAt DESC")
  fun observeNotifications(): Flow<List<NotificationEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertNotification(notification: NotificationEntity)

  @Query("UPDATE notifications SET isRead = 1")
  suspend fun markAllRead()

  @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC LIMIT 300")
  fun observeAuditLogs(): Flow<List<AuditLogEntity>>

  @Query("SELECT * FROM audit_logs ORDER BY id DESC LIMIT 1")
  suspend fun getLatestAuditLog(): AuditLogEntity?

  @Query("SELECT * FROM audit_logs WHERE timestamp >= :sinceMs ORDER BY id ASC")
  suspend fun getAuditLogsSince(sinceMs: Long): List<AuditLogEntity>

  @Query("SELECT * FROM audit_logs ORDER BY id ASC LIMIT :limit")
  suspend fun getAuditLogsOrdered(limit: Int = 200): List<AuditLogEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertAudit(log: AuditLogEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertAuditLog(log: AuditLogEntity)
}

@Dao
interface PersonalDao {
  // Notes
  @Query("SELECT * FROM personal_notes WHERE ownerKey = :ownerKey AND syncStatus != 'PENDING_DELETE' ORDER BY pinned DESC, updatedAt DESC")
  fun observeNotes(ownerKey: String): Flow<List<PersonalNoteEntity>>

  @Query("SELECT * FROM personal_notes WHERE ownerKey = :ownerKey")
  suspend fun getAllNotesOnce(ownerKey: String): List<PersonalNoteEntity>

  @Query("SELECT * FROM personal_notes WHERE id = :id LIMIT 1")
  suspend fun findNote(id: String): PersonalNoteEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertNote(note: PersonalNoteEntity)

  @Query("DELETE FROM personal_notes WHERE id = :id")
  suspend fun deleteNoteHard(id: String)

  @Query("DELETE FROM personal_notes WHERE ownerKey = :ownerKey")
  suspend fun clearNotesForOwner(ownerKey: String)

  @Query("UPDATE personal_notes SET ownerKey = :newOwner, syncStatus = 'PENDING_UPSERT' WHERE ownerKey = 'guest'")
  suspend fun migrateGuestNotesTo(newOwner: String)

  // Todos
  @Query("SELECT * FROM personal_todos WHERE ownerKey = :ownerKey AND syncStatus != 'PENDING_DELETE' ORDER BY completed ASC, dueAt ASC, updatedAt DESC")
  fun observeTodos(ownerKey: String): Flow<List<PersonalTodoEntity>>

  @Query("SELECT * FROM personal_todos WHERE ownerKey = :ownerKey")
  suspend fun getAllTodosOnce(ownerKey: String): List<PersonalTodoEntity>

  @Query("SELECT * FROM personal_todos WHERE id = :id LIMIT 1")
  suspend fun findTodo(id: String): PersonalTodoEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertTodo(todo: PersonalTodoEntity)

  @Query("DELETE FROM personal_todos WHERE id = :id")
  suspend fun deleteTodoHard(id: String)

  @Query("DELETE FROM personal_todos WHERE ownerKey = :ownerKey")
  suspend fun clearTodosForOwner(ownerKey: String)

  @Query("UPDATE personal_todos SET ownerKey = :newOwner, syncStatus = 'PENDING_UPSERT' WHERE ownerKey = 'guest'")
  suspend fun migrateGuestTodosTo(newOwner: String)

  // Expenses
  @Query("SELECT * FROM personal_expenses WHERE ownerKey = :ownerKey AND syncStatus != 'PENDING_DELETE' ORDER BY occurredAt DESC")
  fun observeExpenses(ownerKey: String): Flow<List<PersonalExpenseEntity>>

  @Query("SELECT * FROM personal_expenses WHERE ownerKey = :ownerKey")
  suspend fun getAllExpensesOnce(ownerKey: String): List<PersonalExpenseEntity>

  @Query("SELECT * FROM personal_expenses WHERE id = :id LIMIT 1")
  suspend fun findExpense(id: String): PersonalExpenseEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertExpense(expense: PersonalExpenseEntity)

  @Query("DELETE FROM personal_expenses WHERE id = :id")
  suspend fun deleteExpenseHard(id: String)

  @Query("DELETE FROM personal_expenses WHERE ownerKey = :ownerKey")
  suspend fun clearExpensesForOwner(ownerKey: String)

  @Query("UPDATE personal_expenses SET ownerKey = :newOwner, syncStatus = 'PENDING_UPSERT' WHERE ownerKey = 'guest'")
  suspend fun migrateGuestExpensesTo(newOwner: String)
}

@Dao
interface PomodoroDao {
  @Query("SELECT * FROM pomodoro_sessions WHERE ownerKey = :ownerKey ORDER BY completedAt DESC")
  fun observeAll(ownerKey: String): Flow<List<PomodoroSessionEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(session: PomodoroSessionEntity)

  @Query("DELETE FROM pomodoro_sessions WHERE ownerKey = :ownerKey")
  suspend fun deleteAllForOwner(ownerKey: String)
}

@Dao
interface VaultDao {
  @Query("SELECT * FROM vault_entries WHERE ownerKey = :ownerKey ORDER BY updatedAt DESC")
  fun observeForOwner(ownerKey: String): Flow<List<VaultEntryEntity>>

  @Query("SELECT COUNT(*) FROM vault_entries WHERE ownerKey = :ownerKey")
  suspend fun countForOwner(ownerKey: String): Int

  @Query("SELECT * FROM vault_entries WHERE id = :id LIMIT 1")
  suspend fun find(id: String): VaultEntryEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entry: VaultEntryEntity)

  @Query("DELETE FROM vault_entries WHERE id = :id")
  suspend fun delete(id: String)

  @Query("DELETE FROM vault_entries WHERE ownerKey = :ownerKey")
  suspend fun deleteAllForOwner(ownerKey: String)
}

@Dao
interface WorkflowDao {
  @Query("SELECT * FROM workflow_recipes WHERE ownerKey = :ownerKey ORDER BY updatedAt DESC")
  fun observeRecipes(ownerKey: String): Flow<List<WorkflowRecipeEntity>>

  @Query("SELECT * FROM workflow_recipes WHERE isEnabled = 1 AND triggerType = :triggerType")
  suspend fun findEnabledByTrigger(triggerType: String): List<WorkflowRecipeEntity>

  @Query("SELECT * FROM workflow_recipes WHERE id = :id LIMIT 1")
  suspend fun findRecipe(id: String): WorkflowRecipeEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertRecipe(recipe: WorkflowRecipeEntity)

  @Query("DELETE FROM workflow_recipes WHERE id = :id")
  suspend fun deleteRecipe(id: String)

  @Query("SELECT * FROM workflow_runs ORDER BY startedAt DESC LIMIT 50")
  fun observeRuns(): Flow<List<WorkflowRunEntity>>

  @Query("SELECT * FROM workflow_runs WHERE status = 'SUSPENDED_APPROVAL' ORDER BY startedAt DESC")
  fun observePendingApprovals(): Flow<List<WorkflowRunEntity>>

  @Query("SELECT * FROM workflow_runs WHERE id = :id LIMIT 1")
  suspend fun findRun(id: String): WorkflowRunEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertRun(run: WorkflowRunEntity)
}

@Dao
interface PluginGrantDao {
  @Query("SELECT * FROM plugin_capability_grants WHERE pluginId = :pluginId AND version = :version LIMIT 1")
  suspend fun findGrant(pluginId: String, version: String): PluginGrantEntity?

  @Query("SELECT * FROM plugin_capability_grants ORDER BY approvedAt DESC")
  fun observeAllGrants(): Flow<List<PluginGrantEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertGrant(grant: PluginGrantEntity)

  @Query("DELETE FROM plugin_capability_grants WHERE pluginId = :pluginId")
  suspend fun revokeAllForPlugin(pluginId: String)
}

@Dao
interface WebWatchDao {
  @Query("SELECT * FROM web_watches WHERE ownerKey = :ownerKey ORDER BY createdAt DESC")
  fun observeForOwner(ownerKey: String): Flow<List<WebWatchEntity>>

  @Query("SELECT * FROM web_watches WHERE ownerKey = :ownerKey ORDER BY createdAt DESC")
  suspend fun getAllOnce(ownerKey: String): List<WebWatchEntity>

  @Query("SELECT * FROM web_watches WHERE id = :id LIMIT 1")
  suspend fun findById(id: String): WebWatchEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(watch: WebWatchEntity)

  @Query("DELETE FROM web_watches WHERE id = :id")
  suspend fun deleteById(id: String)

  @Query("DELETE FROM web_watches WHERE ownerKey = :ownerKey")
  suspend fun deleteAllForOwner(ownerKey: String)
}
