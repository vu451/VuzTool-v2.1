package com.example.data.repo

import com.example.data.local.*
import com.example.data.model.SyncStatus
import com.example.data.remote.*
import com.example.security.CryptoVault
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.flow.first
import org.json.JSONObject

data class SyncRunSummary(
  val success: Boolean,
  val uploadedCount: Int = 0,
  val downloadedCount: Int = 0,
  val conflictCount: Int = 0,
  val message: String = "",
)

class SyncEngine(
  private val db: VuzDatabase,
  private val prefs: AppPreferences,
  private val cloud: FirebaseSyncRepository,
) {
  private val personalDao = db.personalDao()

  suspend fun syncForUser(user: FirebaseUser): SyncRunSummary {
    val uid = user.uid
    val ownerKey = "cloud:$uid"
    var uploaded = 0
    var downloaded = 0
    var conflicts = 0

    // Migrate any offline guest data into this cloud workspace before pushing
    personalDao.migrateGuestNotesTo(ownerKey)
    personalDao.migrateGuestTodosTo(ownerKey)
    personalDao.migrateGuestExpensesTo(ownerKey)

    val settings = prefs.settingsFlow.first()

    // Ensure UserProfile exists/updated in Firestore
    val profileRes = cloud.ensureUserProfile(
      uid = uid,
      displayName = user.displayName?.takeIf { it.isNotBlank() } ?: user.email?.substringBefore("@") ?: "Vuz User",
      email = user.email,
      photoUrl = user.photoUrl?.toString(),
      language = settings.language.name,
      dataSaverMode = settings.dataSaverMode,
      autoSyncEnabled = settings.autoSyncEnabled,
    )
    if (profileRes.isFailure) {
      return SyncRunSummary(
        success = false,
        message = profileRes.exceptionOrNull()?.localizedMessage ?: "Không thể kết nối hồ sơ đám mây.",
      )
    }

    // 1. Push local pending Notes
    val localNotes = personalDao.getAllNotesOnce(ownerKey)
    for (n in localNotes) {
      when (n.syncStatus) {
        SyncStatus.PENDING_DELETE.code -> {
          val del = cloud.deleteNote(uid, n.id)
          if (del.isSuccess) {
            personalDao.deleteNoteHard(n.id)
            uploaded++
          }
        }
        SyncStatus.PENDING_UPSERT.code -> {
          val cloudContent = if (n.encrypted) n.content else n.content
          val doc = CloudNoteDoc(
            userId = uid,
            title = n.title,
            content = cloudContent,
            category = n.category,
            pinned = n.pinned,
            encrypted = n.encrypted,
            archived = n.archived,
            clientUpdatedAt = n.updatedAt,
          )
          val res = cloud.upsertNote(uid, n.id, doc, knownServerUpdatedAt = n.lastSyncedUpdatedAt)
          res.onSuccess { outcome ->
            when (outcome) {
              CloudUpsertOutcome.Synced -> {
                personalDao.upsertNote(
                  n.copy(
                    lastSyncedUpdatedAt = n.updatedAt,
                    syncStatus = SyncStatus.SYNCED.code,
                    conflictServerJson = null,
                  )
                )
                uploaded++
              }
              is CloudUpsertOutcome.Conflict -> {
                val srv = outcome.serverNote
                val conflictJson = if (srv != null) {
                  JSONObject().apply {
                    put("title", srv.title)
                    put("content", srv.content)
                    put("category", srv.category)
                    put("pinned", srv.pinned)
                    put("clientUpdatedAt", srv.clientUpdatedAt)
                  }.toString()
                } else null
                personalDao.upsertNote(
                  n.copy(syncStatus = SyncStatus.CONFLICT.code, conflictServerJson = conflictJson)
                )
                conflicts++
              }
            }
          }
        }
      }
    }

    // Pull Notes from Firestore
    cloud.fetchNotes(uid).onSuccess { remoteNotes ->
      val localById = personalDao.getAllNotesOnce(ownerKey).associateBy { it.id }
      for (r in remoteNotes) {
        val local = localById[r.id]
        if (local == null) {
          personalDao.upsertNote(
            PersonalNoteEntity(
              id = r.id,
              ownerKey = ownerKey,
              title = r.title,
              content = r.content,
              category = r.category,
              pinned = r.pinned,
              encrypted = r.encrypted,
              archived = r.archived,
              createdAt = r.createdAt?.toDate()?.time ?: r.clientUpdatedAt,
              updatedAt = r.clientUpdatedAt,
              lastSyncedUpdatedAt = r.clientUpdatedAt,
              syncStatus = SyncStatus.SYNCED.code,
            )
          )
          downloaded++
        } else if (local.syncStatus == SyncStatus.SYNCED.code && r.clientUpdatedAt > local.updatedAt) {
          personalDao.upsertNote(
            local.copy(
              title = r.title,
              content = r.content,
              category = r.category,
              pinned = r.pinned,
              encrypted = r.encrypted,
              archived = r.archived,
              updatedAt = r.clientUpdatedAt,
              lastSyncedUpdatedAt = r.clientUpdatedAt,
              syncStatus = SyncStatus.SYNCED.code,
            )
          )
          downloaded++
        }
      }
    }

    // 2. Push local pending Todos
    val localTodos = personalDao.getAllTodosOnce(ownerKey)
    for (t in localTodos) {
      when (t.syncStatus) {
        SyncStatus.PENDING_DELETE.code -> {
          if (cloud.deleteTodo(uid, t.id).isSuccess) {
            personalDao.deleteTodoHard(t.id)
            uploaded++
          }
        }
        SyncStatus.PENDING_UPSERT.code -> {
          val doc = CloudTodoDoc(
            userId = uid,
            title = t.title,
            note = t.note,
            completed = t.completed,
            priority = t.priority,
            dueAt = t.dueAt,
            reminderAt = t.reminderAt,
            category = t.category,
            clientUpdatedAt = t.updatedAt,
          )
          cloud.upsertTodo(uid, t.id, doc, knownServerUpdatedAt = t.lastSyncedUpdatedAt).onSuccess { outcome ->
            when (outcome) {
              CloudUpsertOutcome.Synced -> {
                personalDao.upsertTodo(
                  t.copy(lastSyncedUpdatedAt = t.updatedAt, syncStatus = SyncStatus.SYNCED.code, conflictServerJson = null)
                )
                uploaded++
              }
              is CloudUpsertOutcome.Conflict -> {
                val srv = outcome.serverTodo
                val conflictJson = srv?.let {
                  JSONObject().put("title", it.title).put("note", it.note).put("completed", it.completed).put("clientUpdatedAt", it.clientUpdatedAt).toString()
                }
                personalDao.upsertTodo(t.copy(syncStatus = SyncStatus.CONFLICT.code, conflictServerJson = conflictJson))
                conflicts++
              }
            }
          }
        }
      }
    }

    // Pull Todos
    cloud.fetchTodos(uid).onSuccess { remoteTodos ->
      val localById = personalDao.getAllTodosOnce(ownerKey).associateBy { it.id }
      for (r in remoteTodos) {
        val local = localById[r.id]
        if (local == null) {
          personalDao.upsertTodo(
            PersonalTodoEntity(
              id = r.id,
              ownerKey = ownerKey,
              title = r.title,
              note = r.note,
              completed = r.completed,
              priority = r.priority,
              dueAt = r.dueAt,
              reminderAt = r.reminderAt,
              category = r.category,
              createdAt = r.createdAt?.toDate()?.time ?: r.clientUpdatedAt,
              updatedAt = r.clientUpdatedAt,
              lastSyncedUpdatedAt = r.clientUpdatedAt,
              syncStatus = SyncStatus.SYNCED.code,
            )
          )
          downloaded++
        } else if (local.syncStatus == SyncStatus.SYNCED.code && r.clientUpdatedAt > local.updatedAt) {
          personalDao.upsertTodo(
            local.copy(
              title = r.title,
              note = r.note,
              completed = r.completed,
              priority = r.priority,
              dueAt = r.dueAt,
              reminderAt = r.reminderAt,
              category = r.category,
              updatedAt = r.clientUpdatedAt,
              lastSyncedUpdatedAt = r.clientUpdatedAt,
              syncStatus = SyncStatus.SYNCED.code,
            )
          )
          downloaded++
        }
      }
    }

    // 3. Push local pending Expenses
    val localExpenses = personalDao.getAllExpensesOnce(ownerKey)
    for (e in localExpenses) {
      when (e.syncStatus) {
        SyncStatus.PENDING_DELETE.code -> {
          if (cloud.deleteExpense(uid, e.id).isSuccess) {
            personalDao.deleteExpenseHard(e.id)
            uploaded++
          }
        }
        SyncStatus.PENDING_UPSERT.code -> {
          val doc = CloudExpenseDoc(
            userId = uid,
            title = e.title,
            amountVnd = e.amountVnd,
            entryType = e.entryType,
            category = e.category,
            note = e.note,
            occurredAt = e.occurredAt,
            clientUpdatedAt = e.updatedAt,
          )
          cloud.upsertExpense(uid, e.id, doc, knownServerUpdatedAt = e.lastSyncedUpdatedAt).onSuccess { outcome ->
            when (outcome) {
              CloudUpsertOutcome.Synced -> {
                personalDao.upsertExpense(
                  e.copy(lastSyncedUpdatedAt = e.updatedAt, syncStatus = SyncStatus.SYNCED.code, conflictServerJson = null)
                )
                uploaded++
              }
              is CloudUpsertOutcome.Conflict -> {
                conflicts++
                personalDao.upsertExpense(e.copy(syncStatus = SyncStatus.CONFLICT.code))
              }
            }
          }
        }
      }
    }

    // Pull Expenses
    cloud.fetchExpenses(uid).onSuccess { remoteExpenses ->
      val localById = personalDao.getAllExpensesOnce(ownerKey).associateBy { it.id }
      for (r in remoteExpenses) {
        val local = localById[r.id]
        if (local == null) {
          personalDao.upsertExpense(
            PersonalExpenseEntity(
              id = r.id,
              ownerKey = ownerKey,
              title = r.title,
              amountVnd = r.amountVnd,
              entryType = r.entryType,
              category = r.category,
              note = r.note,
              occurredAt = r.occurredAt,
              createdAt = r.createdAt?.toDate()?.time ?: r.clientUpdatedAt,
              updatedAt = r.clientUpdatedAt,
              lastSyncedUpdatedAt = r.clientUpdatedAt,
              syncStatus = SyncStatus.SYNCED.code,
            )
          )
          downloaded++
        } else if (local.syncStatus == SyncStatus.SYNCED.code && r.clientUpdatedAt > local.updatedAt) {
          personalDao.upsertExpense(
            local.copy(
              title = r.title,
              amountVnd = r.amountVnd,
              entryType = r.entryType,
              category = r.category,
              note = r.note,
              occurredAt = r.occurredAt,
              updatedAt = r.clientUpdatedAt,
              lastSyncedUpdatedAt = r.clientUpdatedAt,
              syncStatus = SyncStatus.SYNCED.code,
            )
          )
          downloaded++
        }
      }
    }

    // 4. Push Cloud Settings snapshot
    cloud.upsertSettings(
      uid,
      CloudSettingsDoc(
        userId = uid,
        language = settings.language.name,
        dataSaverMode = settings.dataSaverMode,
        autoSyncEnabled = settings.autoSyncEnabled,
        monthlyBudgetVnd = settings.monthlyBudgetVnd,
        pinnedToolIds = settings.pinnedToolIdsCsv.split(",").filter { it.isNotBlank() }.take(20),
        aiDefaultModel = "gemini-3.8-flash",
      ),
    )

    prefs.setLastCloudSyncAt(System.currentTimeMillis())
    return SyncRunSummary(
      success = true,
      uploadedCount = uploaded,
      downloadedCount = downloaded,
      conflictCount = conflicts,
      message = "Đã đồng bộ: +$uploaded tải lên, +$downloaded tải về" + if (conflicts > 0) " ($conflicts xung đột)" else "",
    )
  }

  suspend fun resolveNoteConflict(uid: String, note: PersonalNoteEntity, keepLocal: Boolean) {
    if (keepLocal) {
      val doc = CloudNoteDoc(
        userId = uid,
        title = note.title,
        content = note.content,
        category = note.category,
        pinned = note.pinned,
        encrypted = note.encrypted,
        archived = note.archived,
        clientUpdatedAt = System.currentTimeMillis(),
      )
      cloud.upsertNote(uid, note.id, doc, forceOverwrite = true).onSuccess {
        personalDao.upsertNote(
          note.copy(
            updatedAt = doc.clientUpdatedAt,
            lastSyncedUpdatedAt = doc.clientUpdatedAt,
            syncStatus = SyncStatus.SYNCED.code,
            conflictServerJson = null,
          )
        )
      }
    } else {
      val srvJson = note.conflictServerJson ?: return
      val obj = runCatching { JSONObject(srvJson) }.getOrNull() ?: return
      val srvUpdated = obj.optLong("clientUpdatedAt", System.currentTimeMillis())
      personalDao.upsertNote(
        note.copy(
          title = obj.optString("title", note.title),
          content = obj.optString("content", note.content),
          category = obj.optString("category", note.category),
          pinned = obj.optBoolean("pinned", note.pinned),
          updatedAt = srvUpdated,
          lastSyncedUpdatedAt = srvUpdated,
          syncStatus = SyncStatus.SYNCED.code,
          conflictServerJson = null,
        )
      )
    }
  }

  fun encryptVaultContent(plain: String): String = CryptoVault.encryptSecret(plain)
  fun decryptVaultContent(cipher: String): String = CryptoVault.decryptSecret(cipher)
}
