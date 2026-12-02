package com.example.data.remote

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

sealed interface CloudUpsertOutcome {
  data object Synced : CloudUpsertOutcome
  data class Conflict(val serverNote: CloudNoteDoc? = null, val serverTodo: CloudTodoDoc? = null, val serverExpense: CloudExpenseDoc? = null) : CloudUpsertOutcome
}

class FirebaseSyncRepository(
  private val dbProvider: () -> FirebaseFirestore?,
  private val authProvider: () -> FirebaseAuth? = {
    runCatching {
      FirebaseApp.getInstance()
      Firebase.auth
    }.getOrNull()
  },
) {
  constructor(
    db: FirebaseFirestore,
    auth: FirebaseAuth = Firebase.auth,
  ) : this({ db }, { auth })

  constructor(context: Context) : this(
    dbProvider = {
      runCatching {
        FirebaseApp.getInstance()
        val resId = context.applicationContext.resources.getIdentifier(
          "firestore_database_id",
          "string",
          context.applicationContext.packageName,
        )
        if (resId != 0) {
          FirebaseFirestore.getInstance(context.applicationContext.getString(resId))
        } else {
          FirebaseFirestore.getInstance()
        }
      }.getOrNull()
    }
  )

  private val db: FirebaseFirestore
    get() = dbProvider()
      ?: throw IllegalStateException("Firebase chưa được cấu hình trong bản build này (thiếu google-services.json).")

  private val auth: FirebaseAuth
    get() = authProvider()
      ?: throw IllegalStateException("Firebase Auth chưa được cấu hình trong bản build này.")

  private fun requireSignedInUid(expectedUid: String): String {
    val activeUid = auth.currentUser?.uid
      ?: throw IllegalStateException("Cần đăng nhập Google để đồng bộ đám mây.")
    check(activeUid == expectedUid && expectedUid.isNotBlank()) {
      "Tài khoản Google đã thay đổi; từ chối ghi chéo tài khoản."
    }
    return activeUid
  }

  suspend fun ensureUserProfile(
    uid: String,
    displayName: String,
    email: String?,
    photoUrl: String?,
    language: String,
    dataSaverMode: Boolean,
    autoSyncEnabled: Boolean,
  ): Result<Unit> {
    val path = "users/$uid"
    return try {
      requireSignedInUid(uid)
      val ref = db.collection("users").document(uid)
      val snap = ref.get().await()
      val model = UserProfileDoc(
        userId = uid,
        displayName = displayName,
        email = email,
        photoUrl = photoUrl,
        language = language,
        dataSaverMode = dataSaverMode,
        autoSyncEnabled = autoSyncEnabled,
      )
      if (!snap.exists()) {
        ref.set(model.toCreateMap()).await()
      } else {
        ref.update(model.toUpdateMap()).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  suspend fun fetchUserProfile(uid: String): Result<UserProfileDoc?> {
    val path = "users/$uid"
    return try {
      requireSignedInUid(uid)
      val snap = db.collection("users").document(uid).get().await()
      val profile = snap.toObject(UserProfileDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
      Result.success(profile)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.GET, path)
      Result.failure(e)
    }
  }

  suspend fun upsertNote(uid: String, docId: String, note: CloudNoteDoc, forceOverwrite: Boolean = false, knownServerUpdatedAt: Long = 0L): Result<CloudUpsertOutcome> {
    val path = "users/$uid/notes/$docId"
    return try {
      requireSignedInUid(uid)
      require(docId.isNotBlank()) { "Note ID required" }
      val ref = db.collection("users").document(uid).collection("notes").document(docId)
      val snap = ref.get().await()
      if (!snap.exists()) {
        ref.set(note.copy(userId = uid).toCreateMap()).await()
        Result.success(CloudUpsertOutcome.Synced)
      } else {
        val remoteUpdated = snap.getLong("clientUpdatedAt") ?: 0L
        if (!forceOverwrite && knownServerUpdatedAt > 0L && remoteUpdated > knownServerUpdatedAt) {
          val server = snap.toObject(CloudNoteDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          return Result.success(CloudUpsertOutcome.Conflict(serverNote = server))
        }
        ref.update(note.toUpdateMap()).await()
        Result.success(CloudUpsertOutcome.Synced)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  suspend fun fetchNotes(uid: String): Result<List<CloudNoteDoc>> {
    val path = "users/$uid/notes"
    return try {
      requireSignedInUid(uid)
      val snap = db.collection("users").document(uid).collection("notes").get().await()
      Result.success(snap.toObjects(CloudNoteDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, path)
      Result.failure(e)
    }
  }

  suspend fun deleteNote(uid: String, docId: String): Result<Unit> {
    val path = "users/$uid/notes/$docId"
    return try {
      requireSignedInUid(uid)
      db.collection("users").document(uid).collection("notes").document(docId).delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, path)
      Result.failure(e)
    }
  }

  suspend fun upsertTodo(uid: String, docId: String, todo: CloudTodoDoc, forceOverwrite: Boolean = false, knownServerUpdatedAt: Long = 0L): Result<CloudUpsertOutcome> {
    val path = "users/$uid/todos/$docId"
    return try {
      requireSignedInUid(uid)
      require(docId.isNotBlank()) { "Todo ID required" }
      val ref = db.collection("users").document(uid).collection("todos").document(docId)
      val snap = ref.get().await()
      if (!snap.exists()) {
        ref.set(todo.copy(userId = uid).toCreateMap()).await()
        Result.success(CloudUpsertOutcome.Synced)
      } else {
        val remoteUpdated = snap.getLong("clientUpdatedAt") ?: 0L
        if (!forceOverwrite && knownServerUpdatedAt > 0L && remoteUpdated > knownServerUpdatedAt) {
          val server = snap.toObject(CloudTodoDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          return Result.success(CloudUpsertOutcome.Conflict(serverTodo = server))
        }
        ref.update(todo.toUpdateMap()).await()
        Result.success(CloudUpsertOutcome.Synced)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  suspend fun fetchTodos(uid: String): Result<List<CloudTodoDoc>> {
    val path = "users/$uid/todos"
    return try {
      requireSignedInUid(uid)
      val snap = db.collection("users").document(uid).collection("todos").get().await()
      Result.success(snap.toObjects(CloudTodoDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, path)
      Result.failure(e)
    }
  }

  suspend fun deleteTodo(uid: String, docId: String): Result<Unit> {
    val path = "users/$uid/todos/$docId"
    return try {
      requireSignedInUid(uid)
      db.collection("users").document(uid).collection("todos").document(docId).delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, path)
      Result.failure(e)
    }
  }

  suspend fun upsertExpense(uid: String, docId: String, expense: CloudExpenseDoc, forceOverwrite: Boolean = false, knownServerUpdatedAt: Long = 0L): Result<CloudUpsertOutcome> {
    val path = "users/$uid/expenses/$docId"
    return try {
      requireSignedInUid(uid)
      require(docId.isNotBlank()) { "Expense ID required" }
      val ref = db.collection("users").document(uid).collection("expenses").document(docId)
      val snap = ref.get().await()
      if (!snap.exists()) {
        ref.set(expense.copy(userId = uid).toCreateMap()).await()
        Result.success(CloudUpsertOutcome.Synced)
      } else {
        val remoteUpdated = snap.getLong("clientUpdatedAt") ?: 0L
        if (!forceOverwrite && knownServerUpdatedAt > 0L && remoteUpdated > knownServerUpdatedAt) {
          val server = snap.toObject(CloudExpenseDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          return Result.success(CloudUpsertOutcome.Conflict(serverExpense = server))
        }
        ref.update(expense.toUpdateMap()).await()
        Result.success(CloudUpsertOutcome.Synced)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  suspend fun fetchExpenses(uid: String): Result<List<CloudExpenseDoc>> {
    val path = "users/$uid/expenses"
    return try {
      requireSignedInUid(uid)
      val snap = db.collection("users").document(uid).collection("expenses").get().await()
      Result.success(snap.toObjects(CloudExpenseDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, path)
      Result.failure(e)
    }
  }

  suspend fun deleteExpense(uid: String, docId: String): Result<Unit> {
    val path = "users/$uid/expenses/$docId"
    return try {
      requireSignedInUid(uid)
      db.collection("users").document(uid).collection("expenses").document(docId).delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, path)
      Result.failure(e)
    }
  }

  suspend fun pushToolHistory(uid: String, docId: String, doc: CloudToolHistoryDoc): Result<Unit> {
    val path = "users/$uid/tool_history/$docId"
    return try {
      requireSignedInUid(uid)
      val ref = db.collection("users").document(uid).collection("tool_history").document(docId)
      if (!ref.get().await().exists()) {
        ref.set(doc.copy(userId = uid).toCreateMap()).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  suspend fun upsertSettings(uid: String, settings: CloudSettingsDoc): Result<Unit> {
    val path = "users/$uid/settings/preferences"
    return try {
      requireSignedInUid(uid)
      val ref = db.collection("users").document(uid).collection("settings").document("preferences")
      if (!ref.get().await().exists()) {
        ref.set(settings.copy(userId = uid).toCreateMap()).await()
      } else {
        ref.update(settings.toUpdateMap()).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  suspend fun fetchSettings(uid: String): Result<CloudSettingsDoc?> {
    val path = "users/$uid/settings/preferences"
    return try {
      requireSignedInUid(uid)
      val snap = db.collection("users").document(uid).collection("settings").document("preferences").get().await()
      Result.success(snap.toObject(CloudSettingsDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.GET, path)
      Result.failure(e)
    }
  }

  suspend fun deleteAllUserCloudData(uid: String): Result<Unit> {
    val path = "users/$uid"
    return try {
      requireSignedInUid(uid)
      val userDoc = db.collection("users").document(uid)
      listOf("notes", "todos", "expenses", "tool_history").forEach { sub ->
        val snaps = userDoc.collection(sub).get().await()
        for (doc in snaps.documents) {
          doc.reference.delete().await()
        }
      }
      userDoc.collection("settings").document("preferences").delete().await()
      userDoc.delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, path)
      Result.failure(e)
    }
  }
}
