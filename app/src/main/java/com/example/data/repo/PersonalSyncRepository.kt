package com.example.data.repo

import android.content.Context
import com.example.data.local.*
import com.example.data.model.*
import com.example.data.remote.*
import com.example.security.CryptoVault
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class PersonalSyncRepository(
  private val context: Context,
  private val db: VuzDatabase,
  private val prefs: AppPreferences,
) {
  val cloudSync: FirebaseSyncRepository = FirebaseSyncRepository(context)
  val syncEngine: SyncEngine = SyncEngine(db, prefs, cloudSync)
  val connectivity: ConnectivityObserver = ConnectivityObserver(context)

  private val dao = db.personalDao()

  fun observeNotes(ownerKey: String): Flow<List<PersonalNoteEntity>> = dao.observeNotes(ownerKey)
  fun observeTodos(ownerKey: String): Flow<List<PersonalTodoEntity>> = dao.observeTodos(ownerKey)
  fun observeExpenses(ownerKey: String): Flow<List<PersonalExpenseEntity>> = dao.observeExpenses(ownerKey)

  private fun isCloudOwner(ownerKey: String): Boolean = ownerKey.startsWith("cloud:")

  suspend fun saveNote(
    ownerKey: String,
    existingId: String?,
    title: String,
    rawContent: String,
    category: NoteCategory,
    pinned: Boolean,
    encrypted: Boolean,
  ): PersonalNoteEntity {
    val now = System.currentTimeMillis()
    val prev = if (!existingId.isNullOrBlank()) dao.findNote(existingId) else null
    val storedContent = if (encrypted) CryptoVault.encryptSecret(rawContent) else rawContent
    val entity = PersonalNoteEntity(
      id = prev?.id ?: UUID.randomUUID().toString(),
      ownerKey = ownerKey,
      title = title.trim().ifBlank { "Ghi chú mới" }.take(120),
      content = storedContent.take(20000),
      category = category.code,
      pinned = pinned,
      encrypted = encrypted,
      archived = prev?.archived ?: false,
      createdAt = prev?.createdAt ?: now,
      updatedAt = now,
      lastSyncedUpdatedAt = prev?.lastSyncedUpdatedAt ?: 0L,
      syncStatus = if (isCloudOwner(ownerKey)) SyncStatus.PENDING_UPSERT.code else SyncStatus.LOCAL_ONLY.code,
      conflictServerJson = null,
    )
    dao.upsertNote(entity)
    return entity
  }

  fun decodeNoteContent(note: PersonalNoteEntity): String {
    return if (note.encrypted) {
      CryptoVault.decryptSecret(note.content).ifBlank { note.content }
    } else {
      note.content
    }
  }

  suspend fun toggleNotePinned(note: PersonalNoteEntity) {
    val now = System.currentTimeMillis()
    dao.upsertNote(
      note.copy(
        pinned = !note.pinned,
        updatedAt = now,
        syncStatus = if (isCloudOwner(note.ownerKey)) SyncStatus.PENDING_UPSERT.code else SyncStatus.LOCAL_ONLY.code,
      )
    )
  }

  suspend fun deleteNote(note: PersonalNoteEntity) {
    if (isCloudOwner(note.ownerKey) && note.lastSyncedUpdatedAt > 0L) {
      dao.upsertNote(note.copy(syncStatus = SyncStatus.PENDING_DELETE.code, updatedAt = System.currentTimeMillis()))
    } else {
      dao.deleteNoteHard(note.id)
    }
  }

  suspend fun saveTodo(
    ownerKey: String,
    existingId: String?,
    title: String,
    note: String,
    priority: TodoPriority,
    dueAt: Long,
    reminderAt: Long,
    category: String,
  ): PersonalTodoEntity {
    val now = System.currentTimeMillis()
    val prev = if (!existingId.isNullOrBlank()) dao.findTodo(existingId) else null
    val entity = PersonalTodoEntity(
      id = prev?.id ?: UUID.randomUUID().toString(),
      ownerKey = ownerKey,
      title = title.trim().ifBlank { "Công việc" }.take(160),
      note = note.trim().take(1000),
      completed = prev?.completed ?: false,
      priority = priority.code,
      dueAt = dueAt.coerceAtLeast(0L),
      reminderAt = reminderAt.coerceAtLeast(0L),
      category = category.trim().ifBlank { "PERSONAL" }.take(40),
      createdAt = prev?.createdAt ?: now,
      updatedAt = now,
      lastSyncedUpdatedAt = prev?.lastSyncedUpdatedAt ?: 0L,
      syncStatus = if (isCloudOwner(ownerKey)) SyncStatus.PENDING_UPSERT.code else SyncStatus.LOCAL_ONLY.code,
    )
    dao.upsertTodo(entity)
    return entity
  }

  suspend fun toggleTodoCompleted(todo: PersonalTodoEntity) {
    val now = System.currentTimeMillis()
    dao.upsertTodo(
      todo.copy(
        completed = !todo.completed,
        updatedAt = now,
        syncStatus = if (isCloudOwner(todo.ownerKey)) SyncStatus.PENDING_UPSERT.code else SyncStatus.LOCAL_ONLY.code,
      )
    )
  }

  suspend fun deleteTodo(todo: PersonalTodoEntity) {
    if (isCloudOwner(todo.ownerKey) && todo.lastSyncedUpdatedAt > 0L) {
      dao.upsertTodo(todo.copy(syncStatus = SyncStatus.PENDING_DELETE.code, updatedAt = System.currentTimeMillis()))
    } else {
      dao.deleteTodoHard(todo.id)
    }
  }

  suspend fun saveExpense(
    ownerKey: String,
    existingId: String?,
    title: String,
    amountVnd: Long,
    entryType: ExpenseEntryType,
    category: ExpenseCategory,
    note: String,
    occurredAt: Long,
  ): PersonalExpenseEntity {
    val now = System.currentTimeMillis()
    val prev = if (!existingId.isNullOrBlank()) dao.findExpense(existingId) else null
    val entity = PersonalExpenseEntity(
      id = prev?.id ?: UUID.randomUUID().toString(),
      ownerKey = ownerKey,
      title = title.trim().ifBlank { category.labelVi }.take(120),
      amountVnd = amountVnd.coerceIn(0L, 1_000_000_000_000L),
      entryType = entryType.code,
      category = category.code,
      note = note.trim().take(500),
      occurredAt = occurredAt.coerceAtLeast(0L),
      createdAt = prev?.createdAt ?: now,
      updatedAt = now,
      lastSyncedUpdatedAt = prev?.lastSyncedUpdatedAt ?: 0L,
      syncStatus = if (isCloudOwner(ownerKey)) SyncStatus.PENDING_UPSERT.code else SyncStatus.LOCAL_ONLY.code,
    )
    dao.upsertExpense(entity)
    return entity
  }

  suspend fun deleteExpense(expense: PersonalExpenseEntity) {
    if (isCloudOwner(expense.ownerKey) && expense.lastSyncedUpdatedAt > 0L) {
      dao.upsertExpense(expense.copy(syncStatus = SyncStatus.PENDING_DELETE.code, updatedAt = System.currentTimeMillis()))
    } else {
      dao.deleteExpenseHard(expense.id)
    }
  }

  suspend fun syncNow(user: FirebaseUser): SyncRunSummary {
    return syncEngine.syncForUser(user)
  }

  suspend fun resolveNoteConflict(uid: String, note: PersonalNoteEntity, keepLocal: Boolean) {
    syncEngine.resolveNoteConflict(uid, note, keepLocal)
  }

  suspend fun exportPersonalJson(ownerKey: String): String {
    val notes = dao.getAllNotesOnce(ownerKey).filter { it.syncStatus != SyncStatus.PENDING_DELETE.code }
    val todos = dao.getAllTodosOnce(ownerKey).filter { it.syncStatus != SyncStatus.PENDING_DELETE.code }
    val expenses = dao.getAllExpensesOnce(ownerKey).filter { it.syncStatus != SyncStatus.PENDING_DELETE.code }
    return JSONObject().apply {
      put("exportedAt", System.currentTimeMillis())
      put("ownerKey", ownerKey)
      put("notes", JSONArray().apply {
        notes.forEach { n ->
          put(JSONObject().apply {
            put("id", n.id)
            put("title", n.title)
            put("content", decodeNoteContent(n))
            put("category", n.category)
            put("pinned", n.pinned)
            put("updatedAt", n.updatedAt)
          })
        }
      })
      put("todos", JSONArray().apply {
        todos.forEach { t ->
          put(JSONObject().apply {
            put("id", t.id)
            put("title", t.title)
            put("note", t.note)
            put("completed", t.completed)
            put("priority", t.priority)
            put("dueAt", t.dueAt)
          })
        }
      })
      put("expenses", JSONArray().apply {
        expenses.forEach { e ->
          put(JSONObject().apply {
            put("id", e.id)
            put("title", e.title)
            put("amountVnd", e.amountVnd)
            put("entryType", e.entryType)
            put("category", e.category)
            put("occurredAt", e.occurredAt)
          })
        }
      })
    }.toString(2)
  }

  suspend fun deleteAllPersonalData(ownerKey: String, firebaseUser: FirebaseUser?): Result<Unit> {
    dao.clearNotesForOwner(ownerKey)
    dao.clearTodosForOwner(ownerKey)
    dao.clearExpensesForOwner(ownerKey)
    db.pomodoroDao().deleteAllForOwner(ownerKey)
    db.vaultDao().deleteAllForOwner(ownerKey)
    if (firebaseUser != null && ownerKey == "cloud:${firebaseUser.uid}") {
      return cloudSync.deleteAllUserCloudData(firebaseUser.uid)
    }
    return Result.success(Unit)
  }
}
