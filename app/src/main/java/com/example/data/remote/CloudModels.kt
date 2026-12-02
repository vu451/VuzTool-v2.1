package com.example.data.remote

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfileDoc(
  @DocumentId val id: String = "",
  val userId: String = "",
  val displayName: String = "",
  val email: String? = null,
  val photoUrl: String? = null,
  val language: String = "VI",
  val dataSaverMode: Boolean = false,
  val autoSyncEnabled: Boolean = true,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
) {
  fun toCreateMap(): Map<String, Any> {
    val map = mutableMapOf<String, Any?>(
      "userId" to userId,
      "displayName" to displayName.take(80).ifBlank { "Vuz User" },
      "email" to email?.take(120),
      "photoUrl" to photoUrl?.take(500),
      "language" to if (language == "EN") "EN" else "VI",
      "dataSaverMode" to dataSaverMode,
      "autoSyncEnabled" to autoSyncEnabled,
      "createdAt" to FieldValue.serverTimestamp(),
      "updatedAt" to FieldValue.serverTimestamp(),
    )
    @Suppress("UNCHECKED_CAST")
    return map.filterValues { it != null } as Map<String, Any>
  }

  fun toUpdateMap(): Map<String, Any> {
    val map = mutableMapOf<String, Any?>(
      "displayName" to displayName.take(80).ifBlank { "Vuz User" },
      "email" to email?.take(120),
      "photoUrl" to photoUrl?.take(500),
      "language" to if (language == "EN") "EN" else "VI",
      "dataSaverMode" to dataSaverMode,
      "autoSyncEnabled" to autoSyncEnabled,
      "updatedAt" to FieldValue.serverTimestamp(),
    )
    @Suppress("UNCHECKED_CAST")
    return map.filterValues { it != null } as Map<String, Any>
  }
}

@Keep
@IgnoreExtraProperties
data class CloudNoteDoc(
  @DocumentId val id: String = "",
  val userId: String = "",
  val title: String = "",
  val content: String = "",
  val category: String = "GENERAL",
  val pinned: Boolean = false,
  val encrypted: Boolean = false,
  val archived: Boolean = false,
  val clientUpdatedAt: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
) {
  fun toCreateMap(): Map<String, Any> = mapOf(
    "userId" to userId,
    "title" to title.trim().take(120).ifBlank { "Untitled" },
    "content" to content.take(20000),
    "category" to category.take(40).ifBlank { "GENERAL" },
    "pinned" to pinned,
    "encrypted" to encrypted,
    "archived" to archived,
    "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp(),
  )

  fun toUpdateMap(): Map<String, Any> = mapOf(
    "title" to title.trim().take(120).ifBlank { "Untitled" },
    "content" to content.take(20000),
    "category" to category.take(40).ifBlank { "GENERAL" },
    "pinned" to pinned,
    "encrypted" to encrypted,
    "archived" to archived,
    "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
    "updatedAt" to FieldValue.serverTimestamp(),
  )
}

@Keep
@IgnoreExtraProperties
data class CloudTodoDoc(
  @DocumentId val id: String = "",
  val userId: String = "",
  val title: String = "",
  val note: String = "",
  val completed: Boolean = false,
  val priority: String = "MEDIUM",
  val dueAt: Long = 0L,
  val reminderAt: Long = 0L,
  val category: String = "PERSONAL",
  val clientUpdatedAt: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
) {
  fun toCreateMap(): Map<String, Any> = mapOf(
    "userId" to userId,
    "title" to title.trim().take(160).ifBlank { "Task" },
    "note" to note.take(1000),
    "completed" to completed,
    "priority" to if (priority in listOf("LOW", "MEDIUM", "HIGH")) priority else "MEDIUM",
    "dueAt" to dueAt.coerceAtLeast(0L),
    "reminderAt" to reminderAt.coerceAtLeast(0L),
    "category" to category.take(40).ifBlank { "PERSONAL" },
    "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp(),
  )

  fun toUpdateMap(): Map<String, Any> = mapOf(
    "title" to title.trim().take(160).ifBlank { "Task" },
    "note" to note.take(1000),
    "completed" to completed,
    "priority" to if (priority in listOf("LOW", "MEDIUM", "HIGH")) priority else "MEDIUM",
    "dueAt" to dueAt.coerceAtLeast(0L),
    "reminderAt" to reminderAt.coerceAtLeast(0L),
    "category" to category.take(40).ifBlank { "PERSONAL" },
    "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
    "updatedAt" to FieldValue.serverTimestamp(),
  )
}

@Keep
@IgnoreExtraProperties
data class CloudExpenseDoc(
  @DocumentId val id: String = "",
  val userId: String = "",
  val title: String = "",
  val amountVnd: Long = 0L,
  val entryType: String = "EXPENSE",
  val category: String = "OTHER",
  val note: String = "",
  val occurredAt: Long = 0L,
  val clientUpdatedAt: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
) {
  fun toCreateMap(): Map<String, Any> = mapOf(
    "userId" to userId,
    "title" to title.trim().take(120).ifBlank { "Entry" },
    "amountVnd" to amountVnd.coerceIn(0L, 1_000_000_000_000L),
    "entryType" to if (entryType == "INCOME") "INCOME" else "EXPENSE",
    "category" to category.take(40).ifBlank { "OTHER" },
    "note" to note.take(500),
    "occurredAt" to occurredAt.coerceAtLeast(0L),
    "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp(),
  )

  fun toUpdateMap(): Map<String, Any> = mapOf(
    "title" to title.trim().take(120).ifBlank { "Entry" },
    "amountVnd" to amountVnd.coerceIn(0L, 1_000_000_000_000L),
    "entryType" to if (entryType == "INCOME") "INCOME" else "EXPENSE",
    "category" to category.take(40).ifBlank { "OTHER" },
    "note" to note.take(500),
    "occurredAt" to occurredAt.coerceAtLeast(0L),
    "clientUpdatedAt" to clientUpdatedAt.coerceAtLeast(0L),
    "updatedAt" to FieldValue.serverTimestamp(),
  )
}

@Keep
@IgnoreExtraProperties
data class CloudToolHistoryDoc(
  @DocumentId val id: String = "",
  val userId: String = "",
  val toolId: String = "",
  val toolName: String = "",
  val category: String = "",
  val summary: String = "",
  val success: Boolean = true,
  val durationMs: Long = 0L,
  val ranAt: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
) {
  fun toCreateMap(): Map<String, Any> = mapOf(
    "userId" to userId,
    "toolId" to toolId.take(80).ifBlank { "unknown" },
    "toolName" to toolName.take(120).ifBlank { "Tool" },
    "category" to category.take(40).ifBlank { "general" },
    "summary" to summary.take(500),
    "success" to success,
    "durationMs" to durationMs.coerceAtLeast(0L),
    "ranAt" to ranAt.coerceAtLeast(0L),
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp(),
  )
}

@Keep
@IgnoreExtraProperties
data class CloudSettingsDoc(
  @DocumentId val id: String = "",
  val userId: String = "",
  val language: String = "VI",
  val dataSaverMode: Boolean = false,
  val autoSyncEnabled: Boolean = true,
  val monthlyBudgetVnd: Long = 5_000_000L,
  val pinnedToolIds: List<String> = emptyList(),
  val aiDefaultModel: String = "gemini-3.8-flash",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
) {
  fun toCreateMap(): Map<String, Any> = mapOf(
    "userId" to userId,
    "language" to if (language == "EN") "EN" else "VI",
    "dataSaverMode" to dataSaverMode,
    "autoSyncEnabled" to autoSyncEnabled,
    "monthlyBudgetVnd" to monthlyBudgetVnd.coerceIn(0L, 1_000_000_000_000L),
    "pinnedToolIds" to pinnedToolIds.take(20).map { it.take(80) },
    "aiDefaultModel" to aiDefaultModel.take(80).ifBlank { "gemini-3.8-flash" },
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp(),
  )

  fun toUpdateMap(): Map<String, Any> = mapOf(
    "language" to if (language == "EN") "EN" else "VI",
    "dataSaverMode" to dataSaverMode,
    "autoSyncEnabled" to autoSyncEnabled,
    "monthlyBudgetVnd" to monthlyBudgetVnd.coerceIn(0L, 1_000_000_000_000L),
    "pinnedToolIds" to pinnedToolIds.take(20).map { it.take(80) },
    "aiDefaultModel" to aiDefaultModel.take(80).ifBlank { "gemini-3.8-flash" },
    "updatedAt" to FieldValue.serverTimestamp(),
  )
}
