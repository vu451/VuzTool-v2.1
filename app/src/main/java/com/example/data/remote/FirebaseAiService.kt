package com.example.data.remote

import android.util.Log
import com.example.data.model.AiMode
import com.example.data.model.AppLanguage
import com.example.data.model.ToolDefinition
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

sealed interface FirebaseAiStreamEvent {
  data class Chunk(val accumulated: String) : FirebaseAiStreamEvent
  data class Done(val finalText: String) : FirebaseAiStreamEvent
  data class Error(val message: String) : FirebaseAiStreamEvent
}

class FirebaseAiService {
  private val flashModel by lazy {
    Firebase.ai.generativeModel("gemini-3.8-flash")
  }

  private val liteModel by lazy {
    Firebase.ai.generativeModel("gemini-3.5-flash-lite")
  }

  fun streamChat(
    modelName: String,
    mode: AiMode,
    language: AppLanguage,
    userPrompt: String,
    history: List<Pair<String, String>>,
    allowedTools: List<ToolDefinition>,
  ): Flow<FirebaseAiStreamEvent> = flow {
    val activeModel = when {
      modelName.contains("lite", ignoreCase = true) -> liteModel
      else -> flashModel
    }

    val toolCatalog = allowedTools.take(20).joinToString("\n") {
      "- ${it.id}: ${if (language == AppLanguage.VI) it.nameVi else it.nameEn}"
    }
    val systemPrefix = when (mode) {
      AiMode.CHAT ->
        "You are Vuz Tool Assistant. Answer clearly and practically in ${if (language == AppLanguage.VI) "Vietnamese" else "English"}."
      AiMode.TERMINAL ->
        "You are Vuz Terminal Assistant for Android/Termux. Output safe, non-destructive shell commands and concise explanations."
      AiMode.AGENT ->
        "You are Vuz Tool Agent. Available tools:\n$toolCatalog\nTo propose a tool, include TOOL_CALL: <tool_id> | <json_params> on its own line."
    }

    val historyText = history.takeLast(6).joinToString("\n") { (role, text) ->
      "${role.uppercase()}: ${text.take(600)}"
    }
    val fullPrompt = buildString {
      appendLine(systemPrefix)
      if (historyText.isNotBlank()) {
        appendLine("\nRecent context:\n$historyText")
      }
      appendLine("\nUSER REQUEST:\n$userPrompt")
    }

    val accumulated = StringBuilder()
    withTimeout(60_000L) {
      activeModel.generateContentStream(content { text(fullPrompt) }).collect { chunk ->
        val piece = chunk.text.orEmpty()
        if (piece.isNotEmpty()) {
          accumulated.append(piece)
          emit(FirebaseAiStreamEvent.Chunk(accumulated.toString()))
        }
      }
    }

    val result = accumulated.toString().trim()
    if (result.isNotEmpty()) {
      emit(FirebaseAiStreamEvent.Done(result))
    } else {
      emit(FirebaseAiStreamEvent.Error("Firebase AI returned an empty response."))
    }
  }.catch { e ->
    when (e) {
      is TimeoutCancellationException -> {
        Log.e(TAG, "Firebase AI timed out", e)
        emit(FirebaseAiStreamEvent.Error("Yêu cầu AI quá thời gian chờ (60s). Vui lòng thử lại."))
      }
      is CancellationException -> throw e
      else -> {
        Log.e(TAG, "Firebase AI generation failed", e)
        emit(
          FirebaseAiStreamEvent.Error(
            e.localizedMessage ?: "Firebase AI không phản hồi. Kiểm tra kết nối Internet hoặc App Check.",
          )
        )
      }
    }
  }

  private companion object {
    const val TAG = "FirebaseAiService"
  }
}
