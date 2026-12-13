package com.example

import com.example.data.local.AiKeyConfigEntity
import com.example.data.model.AiProvider
import com.example.data.model.AppLanguage
import com.example.data.remote.FirebaseAiService
import com.example.data.repo.VuzRepository
import com.google.firebase.ai.type.ThinkingLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class FirebaseAiServiceAndDoctorTest {

  @Test
  fun buildStructuredContents_mergesConsecutiveTurns_stripsLeadingAndTrailingModel() {
    val history = listOf(
      "model" to "Orphan greeting",
      "user" to "First question",
      "user" to "Follow-up detail",
      "assistant" to "Model part 1",
      "model" to "Model part 2",
    )

    val turns = FirebaseAiService.buildStructuredContents(history = history, userPrompt = "Next user prompt")
    assertEquals(3, turns.size)
    assertEquals("user", turns.first().first)
    assertTrue(turns[0].second.contains("First question"))
    assertTrue(turns[0].second.contains("Follow-up detail"))
    assertEquals("model", turns[1].first)
    assertTrue(turns[1].second.contains("Model part 1"))
    assertTrue(turns[1].second.contains("Model part 2"))
    assertEquals("user", turns.last().first)
    assertEquals("Next user prompt", turns.last().second)

    // When userPrompt is blank and history ends with model, trailing model turn must be stripped
    val stripped = FirebaseAiService.buildStructuredContents(
      history = listOf("user" to "Hi", "assistant" to "Hello"),
      userPrompt = "",
    )
    assertEquals(listOf("user" to "Hi"), stripped)
  }

  @Test
  fun thinkingLevelForModel_allowsMinimalOnlyOnFlashLite() {
    assertEquals(ThinkingLevel.MINIMAL, FirebaseAiService.thinkingLevelForModel("gemini-3.5-flash-lite"))
    assertEquals(ThinkingLevel.MINIMAL, FirebaseAiService.thinkingLevelForModel("  GEMINI-3.5-FLASH-LITE "))
    assertEquals(ThinkingLevel.LOW, FirebaseAiService.thinkingLevelForModel("gemini-4-hydrogen"))
    assertEquals(ThinkingLevel.LOW, FirebaseAiService.thinkingLevelForModel("gemini-3.8-flash"))
    assertEquals(ThinkingLevel.LOW, FirebaseAiService.thinkingLevelForModel("gemini-4-argon"))
  }

  @Test
  fun mapExceptionToError_mapsAllHttpAndNetworkCasesActionably() {
    val e400 = FirebaseAiService.mapExceptionToError(IllegalArgumentException("400 INVALID_ARGUMENT bad field"), AppLanguage.VI)
    assertEquals(400, e400.httpCode)
    assertFalse(e400.isAuthOrAppCheck)

    val e401 = FirebaseAiService.mapExceptionToError(RuntimeException("401 UNAUTHENTICATED api key not valid"), AppLanguage.EN)
    assertEquals(401, e401.httpCode)
    assertTrue(e401.isAuthOrAppCheck)

    val eAppCheck = FirebaseAiService.mapExceptionToError(RuntimeException("403 App Check token is invalid"), AppLanguage.VI)
    assertEquals(403, eAppCheck.httpCode)
    assertTrue(eAppCheck.isAuthOrAppCheck)
    assertTrue(eAppCheck.message.contains("App Check"))

    val e404 = FirebaseAiService.mapExceptionToError(RuntimeException("404 NOT_FOUND model missing"), AppLanguage.EN)
    assertEquals(404, e404.httpCode)
    assertTrue(e404.message.contains("gemini-3.5-flash-lite"))

    val e429 = FirebaseAiService.mapExceptionToError(RuntimeException("429 RESOURCE_EXHAUSTED quota limit"), AppLanguage.VI)
    assertEquals(429, e429.httpCode)

    val e503 = FirebaseAiService.mapExceptionToError(RuntimeException("503 Service unavailable"), AppLanguage.EN)
    assertEquals(503, e503.httpCode)

    val eTimeout = FirebaseAiService.mapExceptionToError(SocketTimeoutException("Read timed out"), AppLanguage.VI)
    assertEquals(-1, eTimeout.httpCode)

    val eOffline = FirebaseAiService.mapExceptionToError(IOException("Unable to resolve host"), AppLanguage.EN)
    assertEquals(-1, eOffline.httpCode)
  }

  @Test
  fun resolveFallbackProviderOrder_prioritizesConfiguredByokBeforeReachableLocal() {
    val firebase = AiKeyConfigEntity(
      providerId = AiProvider.FIREBASE_AI.id,
      encryptedApiKey = "",
      keyMask = "",
      baseUrl = AiProvider.FIREBASE_AI.defaultBaseUrl,
      selectedModel = AiProvider.FIREBASE_AI.defaultModel,
      isDefault = true,
    )
    val gemini = AiKeyConfigEntity(
      providerId = AiProvider.GEMINI.id,
      encryptedApiKey = "",
      keyMask = "AIza•••1",
      baseUrl = AiProvider.GEMINI.defaultBaseUrl,
      selectedModel = AiProvider.GEMINI.defaultModel,
    )
    val openai = AiKeyConfigEntity(
      providerId = AiProvider.OPENAI.id,
      encryptedApiKey = "",
      keyMask = "",
      baseUrl = AiProvider.OPENAI.defaultBaseUrl,
      selectedModel = AiProvider.OPENAI.defaultModel,
    )
    val local = AiKeyConfigEntity(
      providerId = AiProvider.LOCAL.id,
      encryptedApiKey = "",
      keyMask = "",
      baseUrl = VuzRepository.NINE_ROUTER_BASE_URL,
      selectedModel = "auto-code",
      isFallback = true,
    )
    val all = listOf(firebase, gemini, openai, local)

    val orderWithLocal = VuzRepository.resolveFallbackProviderOrder(
      primary = firebase,
      allConfigs = all,
      hasKeyFor = { it.keyMask.isNotBlank() },
      localEndpointReachable = true,
      explicitFallback = local,
    )
    assertEquals(listOf(AiProvider.GEMINI.id, AiProvider.LOCAL.id), orderWithLocal.map { it.providerId })

    val orderOfflineLocal = VuzRepository.resolveFallbackProviderOrder(
      primary = firebase,
      allConfigs = all,
      hasKeyFor = { it.keyMask.isNotBlank() },
      localEndpointReachable = false,
      explicitFallback = null,
    )
    assertEquals(listOf(AiProvider.GEMINI.id), orderOfflineLocal.map { it.providerId })
  }
}
