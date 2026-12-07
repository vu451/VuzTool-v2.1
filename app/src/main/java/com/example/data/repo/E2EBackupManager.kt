package com.example.data.repo

import com.example.data.local.AiPromptPresetEntity
import com.example.data.local.AppMode
import com.example.data.local.AppPreferences
import com.example.data.local.AuditLogEntity
import com.example.data.local.PersonalNoteEntity
import com.example.data.local.PersonalTodoEntity
import com.example.data.local.VaultEntryEntity
import com.example.data.local.VuzDatabase
import com.example.data.model.AppLanguage
import com.example.security.Argon2ParamsSpec
import com.example.security.CryptoVault
import com.example.security.E2EBackupCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class E2EBackupSummary(
  val formatVersion: Int,
  val vaultCount: Int,
  val notesCount: Int,
  val todosCount: Int,
  val presetsCount: Int,
  val apiKeysCount: Int,
  val settingsRestored: Boolean,
)

/**
 * Self-contained E2E encrypted backup manager bundling Vault, Notes, To-dos,
 * App Settings, AI Presets, and (opt-in only) API keys.
 */
class E2EBackupManager(
  private val db: VuzDatabase,
  private val prefs: AppPreferences? = null,
) {

  suspend fun exportArchive(
    ownerKey: String,
    actor: String,
    password: String,
    includeApiKeys: Boolean = false,
    argon2Params: Argon2ParamsSpec = Argon2ParamsSpec(),
  ): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      require(password.length >= 8) { "Mật khẩu sao lưu phải có ít nhất 8 ký tự / Backup password must be >= 8 chars" }

      val vault = db.vaultDao().observeForOwner(ownerKey).first()
      val notes = db.personalDao().observeNotes(ownerKey).first()
      val todos = db.personalDao().observeTodos(ownerKey).first()
      val presets = db.aiDao().observePromptPresets().first().filter { it.isCustom }
      val settings = prefs?.settingsFlow?.first()

      val payload = JSONObject().apply {
        put("archiveVersion", E2EBackupCrypto.FORMAT_VERSION)
        put("exportedAt", System.currentTimeMillis())
        put("exportedBy", actor)
        put("ownerKey", ownerKey)
        put("includeApiKeys", includeApiKeys)

        put("vault", JSONArray().apply {
          vault.forEach { v ->
            val plainSecret = CryptoVault.decryptSecret(v.encryptedSecret).ifBlank { v.encryptedSecret }
            put(
              JSONObject().apply {
                put("id", v.id)
                put("title", v.title)
                put("username", v.username)
                put("secret", plainSecret)
                put("category", v.category)
                put("note", v.note)
                put("updatedAt", v.updatedAt)
              }
            )
          }
        })

        put("notes", JSONArray().apply {
          notes.forEach { n ->
            val plainContent = if (n.encrypted) {
              CryptoVault.decryptSecret(n.content).ifBlank { n.content }
            } else n.content
            put(
              JSONObject().apply {
                put("id", n.id)
                put("title", n.title)
                put("content", plainContent)
                put("category", n.category)
                put("pinned", n.pinned)
                put("encrypted", n.encrypted)
                put("archived", n.archived)
                put("createdAt", n.createdAt)
                put("updatedAt", n.updatedAt)
              }
            )
          }
        })

        put("todos", JSONArray().apply {
          todos.forEach { t ->
            put(
              JSONObject().apply {
                put("id", t.id)
                put("title", t.title)
                put("note", t.note)
                put("completed", t.completed)
                put("priority", t.priority)
                put("dueAt", t.dueAt)
                put("reminderAt", t.reminderAt)
                put("category", t.category)
                put("createdAt", t.createdAt)
                put("updatedAt", t.updatedAt)
              }
            )
          }
        })

        put("aiPresets", JSONArray().apply {
          presets.forEach { p ->
            put(
              JSONObject().apply {
                put("id", p.id)
                put("nameVi", p.nameVi)
                put("nameEn", p.nameEn)
                put("systemPrompt", p.systemPrompt)
                put("updatedAt", p.updatedAt)
              }
            )
          }
        })

        if (settings != null) {
          put(
            "appSettings",
            JSONObject().apply {
              put("language", settings.language.code)
              put("dataSaverMode", settings.dataSaverMode)
              put("dynamicColorEnabled", settings.dynamicColorEnabled)
              put("notificationsEnabled", settings.notificationsEnabled)
              put("selectedThemePackId", settings.selectedThemePackId)
              put("selectedThemeMode", settings.selectedThemeMode)
              put("pinnedToolIdsCsv", settings.pinnedToolIdsCsv)
              put("appMode", settings.appMode.code)
              put("monthlyBudgetVnd", settings.monthlyBudgetVnd)
            }
          )
        }

        if (includeApiKeys) {
          val configs = db.aiDao().observeConfigs().first()
          put("apiKeys", JSONArray().apply {
            configs.forEach { c ->
              val rawKey = CryptoVault.decryptSecret(c.encryptedApiKey)
              if (rawKey.isNotBlank()) {
                put(
                  JSONObject().apply {
                    put("providerId", c.providerId)
                    put("apiKey", rawKey)
                    put("baseUrl", c.baseUrl)
                    put("selectedModel", c.selectedModel)
                    put("isDefault", c.isDefault)
                    put("isFallback", c.isFallback)
                  }
                )
              }
            }
          })
        }
      }.toString()

      val encrypted = E2EBackupCrypto.encrypt(payload, password, argon2Params)
      db.systemDao().insertAuditLog(
        AuditLogEntity(
          actor = actor,
          action = "backup.e2e_export",
          target = ownerKey,
          details = "Exported vault=${vault.size}, notes=${notes.size}, todos=${todos.size}, presets=${presets.size}, includeApiKeys=$includeApiKeys",
          severity = if (includeApiKeys) "WARN" else "INFO",
        )
      )
      encrypted
    }
  }

  suspend fun importArchive(
    ownerKey: String,
    actor: String,
    envelopeJson: String,
    password: String,
  ): Result<E2EBackupSummary> = withContext(Dispatchers.IO) {
    runCatching {
      val rootObj = runCatching { JSONObject(envelopeJson) }.getOrNull()
        ?: throw IllegalArgumentException("Tệp sao lưu không phải JSON hợp lệ / Invalid backup JSON")

      val plainJson = when {
        rootObj.optString("magic", "") == E2EBackupCrypto.MAGIC -> {
          E2EBackupCrypto.decrypt(envelopeJson, password)
        }
        rootObj.optString("format", "") == "vuztool-backup-v1" -> {
          CryptoVault.decryptWithPassphrase(envelopeJson, password)
            ?: throw SecurityException("Giải mã v1 thất bại (sai mật khẩu hoặc dữ liệu hỏng)")
        }
        else -> throw IllegalArgumentException("Định dạng sao lưu không được hỗ trợ")
      }

      val data = JSONObject(plainJson)
      val archiveVersion = data.optInt("archiveVersion", 1)

      var vaultCount = 0
      val vaultArr = data.optJSONArray("vault") ?: JSONArray()
      for (i in 0 until vaultArr.length()) {
        val v = vaultArr.getJSONObject(i)
        val rawSecret = v.optString("secret", "")
        db.vaultDao().upsert(
          VaultEntryEntity(
            id = v.getString("id"),
            ownerKey = ownerKey,
            title = v.optString("title", "Entry"),
            username = v.optString("username", ""),
            encryptedSecret = CryptoVault.encryptSecret(rawSecret),
            category = v.optString("category", "APP"),
            note = v.optString("note", ""),
            updatedAt = v.optLong("updatedAt", System.currentTimeMillis()),
          )
        )
        vaultCount++
      }

      var notesCount = 0
      val notesArr = data.optJSONArray("notes") ?: JSONArray()
      for (i in 0 until notesArr.length()) {
        val n = notesArr.getJSONObject(i)
        val enc = n.optBoolean("encrypted", false)
        val rawContent = n.optString("content", "")
        db.personalDao().upsertNote(
          PersonalNoteEntity(
            id = n.getString("id"),
            ownerKey = ownerKey,
            title = n.optString("title", ""),
            content = if (enc) CryptoVault.encryptSecret(rawContent) else rawContent,
            category = n.optString("category", "GENERAL"),
            pinned = n.optBoolean("pinned", false),
            encrypted = enc,
            archived = n.optBoolean("archived", false),
            createdAt = n.optLong("createdAt", System.currentTimeMillis()),
            updatedAt = n.optLong("updatedAt", System.currentTimeMillis()),
          )
        )
        notesCount++
      }

      var todosCount = 0
      val todosArr = data.optJSONArray("todos") ?: JSONArray()
      for (i in 0 until todosArr.length()) {
        val t = todosArr.getJSONObject(i)
        db.personalDao().upsertTodo(
          PersonalTodoEntity(
            id = t.getString("id"),
            ownerKey = ownerKey,
            title = t.optString("title", ""),
            note = t.optString("note", ""),
            completed = t.optBoolean("completed", false),
            priority = t.optString("priority", "MEDIUM"),
            dueAt = t.optLong("dueAt", 0L),
            reminderAt = t.optLong("reminderAt", 0L),
            category = t.optString("category", "PERSONAL"),
            createdAt = t.optLong("createdAt", System.currentTimeMillis()),
            updatedAt = t.optLong("updatedAt", System.currentTimeMillis()),
          )
        )
        todosCount++
      }

      var presetsCount = 0
      val presetsArr = data.optJSONArray("aiPresets") ?: JSONArray()
      for (i in 0 until presetsArr.length()) {
        val p = presetsArr.getJSONObject(i)
        db.aiDao().upsertPromptPreset(
          AiPromptPresetEntity(
            id = p.optLong("id", 0L),
            nameVi = p.optString("nameVi", "Custom"),
            nameEn = p.optString("nameEn", "Custom"),
            systemPrompt = p.optString("systemPrompt", ""),
            isCustom = true,
            updatedAt = p.optLong("updatedAt", System.currentTimeMillis()),
          )
        )
        presetsCount++
      }

      var settingsRestored = false
      val settingsObj = data.optJSONObject("appSettings")
      if (settingsObj != null && prefs != null) {
        val lang = if (settingsObj.optString("language", "vi") == "en") AppLanguage.EN else AppLanguage.VI
        prefs.setLanguage(lang)
        prefs.setNotificationsEnabled(settingsObj.optBoolean("notificationsEnabled", true))
        prefs.setSelectedThemePackId(settingsObj.optString("selectedThemePackId", "default_obsidian"))
        prefs.setThemeMode(settingsObj.optString("selectedThemeMode", "dark"))
        prefs.setAppMode(AppMode.fromCode(settingsObj.optString("appMode", "normal")))
        val pinnedCsv = settingsObj.optString("pinnedToolIdsCsv", "")
        if (pinnedCsv.isNotBlank()) {
          prefs.setPinnedToolIds(pinnedCsv.split(",").filter { it.isNotBlank() })
        }
        settingsRestored = true
      }

      var apiKeysCount = 0
      val keysArr = data.optJSONArray("apiKeys") ?: JSONArray()
      for (i in 0 until keysArr.length()) {
        val k = keysArr.getJSONObject(i)
        val providerId = k.optString("providerId", "")
        val rawKey = k.optString("apiKey", "")
        if (providerId.isNotBlank() && rawKey.isNotBlank()) {
          val existing = db.aiDao().findConfig(providerId)
          if (existing != null) {
            db.aiDao().upsertConfig(
              existing.copy(
                encryptedApiKey = CryptoVault.encryptSecret(rawKey),
                keyMask = CryptoVault.maskApiKey(rawKey),
                baseUrl = k.optString("baseUrl", existing.baseUrl),
                selectedModel = k.optString("selectedModel", existing.selectedModel),
                isDefault = k.optBoolean("isDefault", existing.isDefault),
                isFallback = k.optBoolean("isFallback", existing.isFallback),
              )
            )
            apiKeysCount++
          }
        }
      }

      db.systemDao().insertAuditLog(
        AuditLogEntity(
          actor = actor,
          action = "backup.e2e_import",
          target = ownerKey,
          details = "Imported v$archiveVersion: vault=$vaultCount, notes=$notesCount, todos=$todosCount, presets=$presetsCount, apiKeys=$apiKeysCount",
          severity = "WARN",
        )
      )

      E2EBackupSummary(
        formatVersion = archiveVersion,
        vaultCount = vaultCount,
        notesCount = notesCount,
        todosCount = todosCount,
        presetsCount = presetsCount,
        apiKeysCount = apiKeysCount,
        settingsRestored = settingsRestored,
      )
    }
  }
}
