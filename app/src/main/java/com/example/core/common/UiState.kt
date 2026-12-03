package com.example.core.common

/**
 * Canonical MVVM UI State contract across Vuz Tool v3.0 screens and repositories.
 */
sealed interface UiState<out T> {
  data object Loading : UiState<Nothing>
  data object Empty : UiState<Nothing>
  data class Error(
    val message: String,
    val httpCode: Int = 0,
    val retryable: Boolean = true,
  ) : UiState<Nothing>

  data class Content<out T>(val data: T) : UiState<T>
}
