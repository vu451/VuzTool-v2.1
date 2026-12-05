package com.example

import com.example.core.ai.GeminiModelRepository
import com.example.core.common.UiState
import com.example.data.local.AiKeyConfigEntity
import com.example.data.model.AiMode
import com.example.data.model.AiProvider
import com.example.data.model.AppLanguage
import com.example.data.remote.AiProviderClient
import com.example.security.CryptoVault
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GeminiModelAndAiClientTest {

  private lateinit var server: MockWebServer
  private lateinit var okHttp: OkHttpClient

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    okHttp = OkHttpClient.Builder()
      .connectTimeout(5, TimeUnit.SECONDS)
      .readTimeout(5, TimeUnit.SECONDS)
      .build()
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  @Test
  fun fetchModels_usesHeaderKey_paginates_filtersGenerateContent_normalizesAndCaches() = runBlocking {
    val page1 = """
      {
        "models": [
          {
            "name": "models/embedding-001",
            "displayName": "Embedding",
            "supportedGenerationMethods": ["embedContent"]
          },
          {
            "name": "models/gemini-2.5-flash\u200B ",
            "displayName": "Gemini 2.5 Flash",
            "supportedGenerationMethods": ["generateContent", "countTokens"]
          }
        ],
        "nextPageToken": "page2"
      }
    """.trimIndent()
    val page2 = """
      {
        "models": [
          {
            "name": "models/gemini-2.5-pro",
            "displayName": "Gemini 2.5 Pro",
            "supportedGenerationMethods": ["generateContent"]
          },
          {
            "name": "models/gemini-3.0-flash",
            "displayName": "Gemini 3.0 Flash",
            "supportedGenerationMethods": ["generateContent"]
          }
        ]
      }
    """.trimIndent()
    server.enqueue(MockResponse().setResponseCode(200).setBody(page1))
    server.enqueue(MockResponse().setResponseCode(200).setBody(page2))

    var nowMs = 1_000_000L
    val repo = GeminiModelRepository(context = null, httpClient = okHttp, clockMs = { nowMs })
    val base = server.url("/v1beta").toString().trimEnd('/')

    val state = repo.fetchModels("AIzaTestKey123", baseUrl = base)
    assertTrue(state is UiState.Content)
    val models = (state as UiState.Content).data

    // Only generateContent models kept, embedding excluded, invisible chars & models/ stripped
    assertEquals(3, models.size)
    assertTrue(models.none { it.id == "embedding-001" })
    assertTrue(models.any { it.id == "gemini-2.5-flash" })
    assertEquals("gemini-3.0-flash", repo.selectDefaultFlashModel(models))

    // Verify API key was sent ONLY in header, never query param
    val req1 = server.takeRequest()
    val req2 = server.takeRequest()
    assertEquals("AIzaTestKey123", req1.getHeader("x-goog-api-key"))
    assertFalse(req1.path.orEmpty().contains("key="))
    assertTrue(req2.path.orEmpty().contains("pageToken=page2"))

    // Within 6h TTL, fetchModels hits cache without network call
    val cached = repo.fetchModels("AIzaTestKey123", baseUrl = base)
    assertTrue(cached is UiState.Content)
    assertEquals(2, server.requestCount)

    // After 6h TTL expires, forceRefresh/TTL fetches again
    nowMs += GeminiModelRepository.CACHE_TTL_MS + 1000L
    server.enqueue(MockResponse().setResponseCode(200).setBody(page2))
    val refreshed = repo.fetchModels("AIzaTestKey123", baseUrl = base)
    assertTrue(refreshed is UiState.Content)
    assertEquals(3, server.requestCount)
  }

  @Test
  fun geminiComplete_handlesSseStreaming() = runBlocking {
    val sseBody = """
      data: {"candidates":[{"content":{"parts":[{"text":"Xin chào "}]}}]}

      data: {"candidates":[{"content":{"parts":[{"text":"từ Vuz Tool!"}]}}],"usageMetadata":{"promptTokenCount":12,"candidatesTokenCount":8}}

      data: [DONE]

    """.trimIndent()
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "text/event-stream")
        .setBody(sseBody)
    )

    val repo = GeminiModelRepository(context = null, httpClient = okHttp)
    val client = AiProviderClient(httpClient = okHttp, modelRepo = repo, backoffDelaysMs = listOf(10L, 20L))
    val base = server.url("/v1beta").toString().trimEnd('/')
    val cfg = AiKeyConfigEntity(
      providerId = AiProvider.GEMINI.id,
      encryptedApiKey = CryptoVault.encryptSecret("AIzaStreamTest"),
      keyMask = "AIza••••Test",
      baseUrl = base,
      selectedModel = "models/gemini-2.5-flash",
      isDefault = true,
    )

    val chunks = mutableListOf<String>()
    val resp = client.complete(
      config = cfg,
      mode = AiMode.CHAT,
      language = AppLanguage.VI,
      userMessage = "hello",
      history = emptyList(),
      availableTools = emptyList(),
      onStreamingChunk = { chunks.add(it) },
    )

    assertTrue(resp.success)
    assertEquals("Xin chào từ Vuz Tool!", resp.text)
    assertEquals(12L, resp.promptTokens)
    assertEquals(8L, resp.completionTokens)
    assertEquals(listOf("Xin chào ", "Xin chào từ Vuz Tool!"), chunks)

    val req = server.takeRequest()
    assertTrue(req.path.orEmpty().endsWith("/models/gemini-2.5-flash:streamGenerateContent?alt=sse"))
    assertEquals("AIzaStreamTest", req.getHeader("x-goog-api-key"))
  }

  @Test
  fun geminiComplete_autoSwitchesOn404_and_retries5xxAnd429() = runBlocking {
    val repo = GeminiModelRepository(context = null, httpClient = okHttp)
    val client = AiProviderClient(httpClient = okHttp, modelRepo = repo, backoffDelaysMs = listOf(10L, 20L))
    val base = server.url("/v1beta").toString().trimEnd('/')
    val cfg = AiKeyConfigEntity(
      providerId = AiProvider.GEMINI.id,
      encryptedApiKey = CryptoVault.encryptSecret("AIzaRetryKey"),
      keyMask = "AIza••••Key",
      baseUrl = base,
      selectedModel = "gemini-legacy-001",
      isDefault = true,
    )

    // 1) Initial 404 -> modelRepo fetches active list -> retries with selected flash model
    server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"Model not found"}}"""))
    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"models":[{"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]}]}"""
      )
    )
    server.enqueue(
      MockResponse().setResponseCode(200).setBody(
        """{"candidates":[{"content":{"parts":[{"text":"Recovered reply"}]}}]}"""
      )
    )

    val switchedResp = client.complete(cfg, AiMode.CHAT, AppLanguage.VI, "ping", emptyList(), emptyList())
    assertTrue(switchedResp.success)
    assertEquals("Recovered reply", switchedResp.text)
    assertEquals("gemini-legacy-001", switchedResp.switchedFromModel)
    assertEquals("gemini-2.5-flash", switchedResp.switchedToModel)

    // 2) 503 x2 followed by 200 (exponential backoff)
    val cfgStable = cfg.copy(selectedModel = "gemini-2.5-flash")
    server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"Overloaded"}}"""))
    server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"Overloaded"}}"""))
    server.enqueue(MockResponse().setResponseCode(200).setBody("""{"candidates":[{"content":{"parts":[{"text":"After 503"}]}}]}"""))

    val retried503 = client.complete(cfgStable, AiMode.CHAT, AppLanguage.VI, "hi", emptyList(), emptyList())
    assertTrue(retried503.success)
    assertEquals("After 503", retried503.text)

    // 3) 429 with Retry-After: 1 waits and succeeds
    server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "1").setBody("""{"error":{"message":"Quota"}}"""))
    server.enqueue(MockResponse().setResponseCode(200).setBody("""{"candidates":[{"content":{"parts":[{"text":"After 429"}]}}]}"""))
    val retried429 = client.complete(cfgStable, AiMode.CHAT, AppLanguage.VI, "hi", emptyList(), emptyList())
    assertTrue(retried429.success)
    assertEquals("After 429", retried429.text)

    // 4) 403 maps cleanly as auth error
    server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":{"message":"API not enabled"}}"""))
    val authErr = client.complete(cfgStable, AiMode.CHAT, AppLanguage.VI, "hi", emptyList(), emptyList())
    assertFalse(authErr.success)
    assertTrue(authErr.isAuthError)
    assertEquals(403, authErr.httpCode)
  }

  @Test
  fun geminiComplete_networkErrorMapsToOfflineCode() = runBlocking {
    val base = server.url("/v1beta").toString().trimEnd('/')
    server.shutdown() // Force IOException / connection refused

    val repo = GeminiModelRepository(context = null, httpClient = okHttp)
    val client = AiProviderClient(httpClient = okHttp, modelRepo = repo, backoffDelaysMs = listOf(10L))
    val cfg = AiKeyConfigEntity(
      providerId = AiProvider.GEMINI.id,
      encryptedApiKey = CryptoVault.encryptSecret("AIzaOfflineTest"),
      keyMask = "AIza••••Test",
      baseUrl = base,
      selectedModel = "gemini-2.5-flash",
      isDefault = true,
    )

    val err = client.complete(cfg, AiMode.CHAT, AppLanguage.VI, "offline?", emptyList(), emptyList())
    assertFalse(err.success)
    assertEquals(-1, err.httpCode)
    assertTrue(err.isRetryableError)
  }

  @Test
  fun geminiComplete_exposesRetryAfterSecOnLong429_and_forwardsSystemPromptOverride() = runBlocking {
    server.enqueue(
      MockResponse()
        .setResponseCode(429)
        .addHeader("Retry-After", "30")
        .setBody("""{"error":{"message":"Quota exceeded"}}""")
    )
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .setBody("""{"candidates":[{"content":{"parts":[{"text":"Custom persona reply"}]}}]}""")
    )

    val repo = GeminiModelRepository(context = null, httpClient = okHttp)
    val client = AiProviderClient(httpClient = okHttp, modelRepo = repo, backoffDelaysMs = listOf(10L))
    val base = server.url("/v1beta").toString().trimEnd('/')
    val cfg = AiKeyConfigEntity(
      providerId = AiProvider.GEMINI.id,
      encryptedApiKey = CryptoVault.encryptSecret("AIzaPersonaKey"),
      keyMask = "AIza••••Key",
      baseUrl = base,
      selectedModel = "gemini-2.5-flash",
      isDefault = true,
    )

    val rateErr = client.complete(cfg, AiMode.CHAT, AppLanguage.VI, "hi", emptyList(), emptyList())
    assertFalse(rateErr.success)
    assertEquals(429, rateErr.httpCode)
    assertEquals(30, rateErr.retryAfterSec)
    server.takeRequest()

    val customOk = client.complete(
      config = cfg,
      mode = AiMode.CHAT,
      language = AppLanguage.VI,
      userMessage = "Xin chào",
      history = emptyList(),
      availableTools = emptyList(),
      systemPromptOverride = "Ban la Chuyen gia SQL Kim Vu",
    )
    assertTrue(customOk.success)
    val reqBody = server.takeRequest().body.readUtf8()
    assertTrue(reqBody.contains("Ban la Chuyen gia SQL Kim Vu"))
  }
}
