package com.example

import com.example.data.local.AppPreferences
import com.example.data.model.AppLanguage
import com.example.data.remote.ManagedLinkItem
import com.example.data.remote.VuzServerClient
import com.example.data.remote.WatchFeedPost
import com.example.data.remote.WatchSourceItem
import com.example.tools.AuthorizedLoadTester
import com.example.tools.DevFormatUtilities
import com.example.tools.LoadTestConfig
import com.example.tools.NetworkToolsExecutor
import com.example.tools.Ultra200Catalog
import com.example.tools.UltraCategory
import com.example.tools.WebSecurityInspector
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UltraModulesSecurityAndLoadTest {
  private lateinit var server: MockWebServer

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  @Test
  fun diagnoseAuth401_reportsLocalTokenRequiredAndMapsToVz1002() = runBlocking {
    server.enqueue(
      MockResponse()
        .setResponseCode(401)
        .setBody("""{"code":"LOCAL_TOKEN_REQUIRED","error":"Local token required","hints":["Copy X-Vuz-Session-Token"]}"""),
    )
    val client = VuzServerClient(OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build())
    val baseUrl = server.url("/").toString().trimEnd('/')
    val rep = client.diagnoseAuth401(baseUrl = baseUrl, accessToken = null, localSessionToken = null)
    assertFalse(rep.ok)
    assertEquals(401, rep.httpStatus)
    assertEquals("LOCAL_TOKEN_REQUIRED", rep.diagnosisCode)
    assertEquals("VZ-1002", rep.errorCode)
    assertTrue(rep.hints.any { it.contains("X-Vuz-Session-Token") })
  }

  @Test
  fun diagnoseAuth401_detectsClockSkewAndValidToken() = runBlocking {
    val skewEpoch = (System.currentTimeMillis() / 1000L) - 600L
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .setBody(
          """{"ok":true,"diagnosis_code":"AUTH_OK","server_epoch_sec":$skewEpoch,"token_present":true,"token_valid":true,"token_expired":false,"hints":[]}""",
        ),
    )
    val client = VuzServerClient(OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build())
    val rep = client.diagnoseAuth401(
      baseUrl = server.url("/").toString().trimEnd('/'),
      accessToken = "header.payload.sig",
      localSessionToken = "tok123",
    )
    assertTrue(rep.ok)
    assertEquals("AUTH_OK", rep.diagnosisCode)
    assertTrue((rep.clockSkewSec ?: 0L) >= 590L)
    assertTrue(rep.hints.any { it.contains("clock", ignoreCase = true) })
  }

  @Test
  fun webSecurityInspector_blocksPrivateIpSsrf() = runBlocking {
    val inspector = WebSecurityInspector()
    val rep = inspector.inspect("http://169.254.169.254/latest/meta-data/", allowLoopbackForTest = false)
    assertFalse(rep.ok)
    assertEquals(0, rep.score)
    assertTrue(rep.findings.any { it.headerName == "URL-Validation" && it.status == "FAIL" })
  }

  @Test
  fun webSecurityInspector_recordsRedirectChainAndScoresHeaders() = runBlocking {
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        return when (request.path) {
          "/start" -> MockResponse()
            .setResponseCode(302)
            .addHeader("Location", "/final")
          "/final" -> MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "text/html")
            .addHeader("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'")
            .addHeader("X-Frame-Options", "DENY")
            .addHeader("X-Content-Type-Options", "nosniff")
            .addHeader("Referrer-Policy", "no-referrer")
            .addHeader("Permissions-Policy", "camera=(), microphone=()")
            .addHeader("Access-Control-Allow-Origin", "*")
            .addHeader("Access-Control-Allow-Credentials", "true")
            .setBody("<html><body>OK</body></html>")
          else -> MockResponse().setResponseCode(404)
        }
      }
    }
    val inspector = WebSecurityInspector()
    val report = inspector.inspect(server.url("/start").toString(), allowLoopbackForTest = true)
    assertTrue(report.ok)
    assertEquals(200, report.finalStatusCode)
    assertEquals(1, report.redirectChain.size)
    assertEquals(302, report.redirectChain.first().statusCode)
    assertTrue(report.findings.any { it.headerName == "Content-Security-Policy" && it.status == "PASS" })
    assertTrue(report.findings.any { it.headerName == "CORS-Policy" && it.status == "FAIL" })
    assertTrue(report.toMarkdownReport(AppLanguage.EN).contains("Redirect Chain"))
    assertTrue(report.toJsonString().contains("redirect_chain"))
  }

  @Test
  fun loadTester_enforcesOwnerConfirmationAllowlistAndClamping() = runBlocking {
    val tester = AuthorizedLoadTester()
    val rejectedOwner = tester.run(
      LoadTestConfig(
        targetUrl = server.url("/ping").toString(),
        authorizedHostAllowlist = listOf("localhost", "127.0.0.1"),
        ownerAuthorizationConfirmed = false,
      ),
    )
    assertFalse(rejectedOwner.ok)
    assertEquals("VALIDATION_REJECTED", rejectedOwner.stopReason)

    val rejectedHost = tester.run(
      LoadTestConfig(
        targetUrl = server.url("/ping").toString(),
        authorizedHostAllowlist = listOf("other.example.com"),
        ownerAuthorizationConfirmed = true,
      ),
    )
    assertFalse(rejectedHost.ok)
    assertEquals("VALIDATION_REJECTED", rejectedHost.stopReason)

    assertEquals(10, AuthorizedLoadTester.clampConcurrency(999))
    assertEquals(20, AuthorizedLoadTester.clampRps(500))
    assertEquals(30, AuthorizedLoadTester.clampDurationSec(3600))
  }

  @Test
  fun loadTester_tripsCircuitBreakerOn5xxAndRespectsEmergencyStop() = runBlocking {
    val count = AtomicInteger(0)
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val n = count.incrementAndGet()
        return if (request.path == "/fail") {
          MockResponse().setResponseCode(503).setBody("unavailable")
        } else {
          MockResponse().setResponseCode(200).setBody("ok-$n")
        }
      }
    }
    val tester = AuthorizedLoadTester()
    val failRes = tester.run(
      LoadTestConfig(
        targetUrl = server.url("/fail").toString(),
        authorizedHostAllowlist = listOf("localhost", "127.0.0.1"),
        ownerAuthorizationConfirmed = true,
        concurrency = 2,
        requestsPerSecond = 20,
        durationSeconds = 5,
      ),
    )
    assertTrue(failRes.stoppedEarly)
    assertTrue(failRes.stopReason.startsWith("CIRCUIT_BREAKER_"))
    assertTrue(failRes.status5xx >= 5)

    val stopSignal = AtomicBoolean(false)
    val okRes = tester.run(
      config = LoadTestConfig(
        targetUrl = server.url("/ok").toString(),
        authorizedHostAllowlist = listOf("localhost", "127.0.0.1"),
        ownerAuthorizationConfirmed = true,
        concurrency = 2,
        requestsPerSecond = 10,
        durationSeconds = 5,
      ),
      stopSignal = stopSignal,
      onProgress = { prog ->
        if (prog.completedRequests >= 3) {
          stopSignal.set(true)
        }
      },
    )
    assertTrue(okRes.stoppedEarly)
    assertEquals("USER_EMERGENCY_STOP", okRes.stopReason)
    assertTrue(okRes.status2xx >= 3)
  }

  @Test
  fun devFormatUtilities_handlesJsonXxeSafeXmlJwtSha256AndCsvInjection() {
    val prettyJson = DevFormatUtilities.formatJson("""{"z":1,"a":true}""", pretty = true).getOrThrow()
    assertTrue(prettyJson.contains("\n"))
    assertEquals("""{"z":1,"a":true}""", DevFormatUtilities.formatJson("""{ "z": 1, "a": true }""", pretty = false).getOrThrow())

    val xxeBlocked = DevFormatUtilities.formatXmlSafe("""<!DOCTYPE foo [<!ENTITY bar "baz">]><root>&bar;</root>""")
    assertTrue(xxeBlocked.isFailure)
    val safeXml = DevFormatUtilities.formatXmlSafe("<root><item>ok</item></root>").getOrThrow()
    assertTrue(safeXml.contains("<item>ok</item>"))

    val enc = DevFormatUtilities.urlEncode("vuz tool+1")
    assertEquals("vuz tool+1", DevFormatUtilities.urlDecode(enc).getOrThrow())

    val h = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"alg":"HS256"}""".toByteArray())
    val p = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"sub":"vuz_root","role":"super_admin"}""".toByteArray())
    val decodedJwt = DevFormatUtilities.decodeJwt("$h.$p.sig").getOrThrow()
    assertTrue(decodedJwt.contains("vuz_root"))
    assertTrue(decodedJwt.contains("\"has_signature\": true"))

    assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", DevFormatUtilities.sha256Hex("hello"))

    val csv = DevFormatUtilities.exportLinksCsv(
      listOf(
        ManagedLinkItem(1L, "=cmd", "https://example.com", "camp", "android", "ACTIVE", 200, ""),
      ),
    )
    assertTrue(csv.contains("\"'=cmd\""))

    val md = DevFormatUtilities.exportWatchtowerMarkdown(
      listOf(
        WatchSourceItem(
          id = 1L,
          platform = "github",
          handleOrLabel = "VuzTool",
          feedUrl = "https://github.com/vu451/VuzTool-v2.1/releases.atom",
          keywords = listOf("v1.1.1"),
          isPaused = false,
          lastStatus = "OK",
          lastError = "",
          items = listOf(WatchFeedPost("Release v1.1.1", "https://github.com/vu451/VuzTool-v2.1/releases", "2026-12-16", emptyList())),
        ),
      ),
    )
    assertTrue(md.contains("Release v1.1.1"))
    assertTrue(DevFormatUtilities.exportWatchtowerJson(emptyList()).contains("\"sources\""))
  }

  @Test
  fun appPreferences_persistsReducedMotionFlag() = runBlocking {
    val prefs = AppPreferences(RuntimeEnvironment.getApplication())
    assertFalse(prefs.settingsFlow.first().reducedMotionEnabled)
    prefs.setReducedMotionEnabled(true)
    assertTrue(prefs.settingsFlow.first().reducedMotionEnabled)
    prefs.setReducedMotionEnabled(false)
    assertFalse(prefs.settingsFlow.first().reducedMotionEnabled)
  }

  @Test
  fun ultra200Catalog_containsAll200UniqueItemsAcross10Categories() {
    val all = Ultra200Catalog.allFeatures
    assertEquals(200, all.size)
    assertEquals((1..200).toList(), all.map { it.number })
    UltraCategory.entries.forEach { cat ->
      assertEquals(20, all.count { it.category == cat })
    }
    val dnsResults = Ultra200Catalog.search("DNS", null)
    assertTrue(dnsResults.any { it.number == 17 })
    assertEquals(20, Ultra200Catalog.search("", UltraCategory.E_SANDBOX).size)
  }

  @Test
  fun devFormatUtilities_handlesBase64RegexTimestampEntropyUuidAndJsonDiff() {
    val b64 = DevFormatUtilities.base64Encode("Vuz Ultra 1.1.1", urlSafe = true)
    assertFalse(b64.contains("="))
    assertEquals("Vuz Ultra 1.1.1", DevFormatUtilities.base64Decode(b64).getOrThrow())

    val regexOut = DevFormatUtilities.testRegex("\\d+", "v1.1.1 build 7").getOrThrow()
    assertTrue(regexOut.contains("\"match_count\": 4"))

    val tsOut = DevFormatUtilities.convertTimestamp("1700000000").getOrThrow()
    assertTrue(tsOut.contains("2023-11-14"))

    val entropyOut = DevFormatUtilities.scorePasswordEntropy("Vuz#Ultra2026!Secure")
    assertTrue(entropyOut.contains("VERY_STRONG"))

    val uuid = DevFormatUtilities.generateUuidV4()
    assertEquals(36, uuid.length)

    val diff = DevFormatUtilities.diffJsonKeys("""{"a":1,"b":2}""", """{"b":3,"c":4}""").getOrThrow()
    assertTrue(diff.contains("\"c\""))
    assertTrue(diff.contains("\"a\""))
    assertTrue(diff.contains("\"b\""))
  }

  @Test
  fun webSecurityInspector_detectsCorsReflectionOptionsTraceSriTabnabbingAndRobotsExposure() = runBlocking {
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        if (request.method == "OPTIONS") {
          return MockResponse()
            .setResponseCode(204)
            .addHeader("Allow", "GET, HEAD, OPTIONS, TRACE")
        }
        return when (request.path) {
          "/robots.txt" -> MockResponse()
            .setResponseCode(200)
            .setBody("User-agent: *\nDisallow: /admin\nDisallow: /.env\n")
          "/.well-known/security.txt" -> MockResponse()
            .setResponseCode(200)
            .setBody("Contact: mailto:security@vuztool.test\nExpires: 2027-12-31T00:00:00Z\n")
          "/audit" -> {
            val origin = request.getHeader("Origin")
            val resp = MockResponse()
              .setResponseCode(200)
              .addHeader("Content-Type", "text/html")
              .addHeader("Server", "Apache/2.4.52 (Ubuntu)")
              .setBody(
                """
                <html>
                  <head><script src="https://cdn.example.com/app.js"></script></head>
                  <body><a href="https://ext.example.com" target="_blank">External</a></body>
                </html>
                """.trimIndent(),
              )
            if (origin == "https://untrusted-probe.example") {
              resp.addHeader("Access-Control-Allow-Origin", origin)
              resp.addHeader("Access-Control-Allow-Credentials", "true")
            }
            resp
          }
          else -> MockResponse().setResponseCode(404)
        }
      }
    }

    val inspector = WebSecurityInspector()
    val rep = inspector.inspect(server.url("/audit").toString(), allowLoopbackForTest = true)
    assertTrue(rep.ok)
    val byHeader = rep.findings.associateBy { it.headerName }
    assertEquals("FAIL", byHeader["CORS-Origin-Reflection"]?.status)
    assertEquals("WARN", byHeader["HTTP-Methods-OPTIONS"]?.status)
    assertEquals("WARN", byHeader["Server-Version-Leak"]?.status)
    assertEquals("WARN", byHeader["Subresource-Integrity"]?.status)
    assertEquals("WARN", byHeader["Reverse-Tabnabbing"]?.status)
    assertEquals("PASS", byHeader["Security-Txt"]?.status)
    assertEquals("WARN", byHeader["Robots-Sensitive-Paths"]?.status)
    assertTrue(rep.remediationHintsEn.isNotEmpty())
    assertTrue(rep.hardeningSnippet.contains("server_tokens off;"))
    assertTrue(rep.toMarkdownReport(AppLanguage.EN).contains("Remediation & Hardening"))
    assertTrue(rep.toJsonString().contains("cors_reflected"))
  }

  @Test
  fun networkToolsExecutor_domainSecReconParsesSpfDmarcCaaAndMxViaDoh() {
    val stubClient = OkHttpClient.Builder()
      .addInterceptor(
        Interceptor { chain ->
          val url = chain.request().url.toString()
          val bodyJson = when {
            url.contains("_dmarc.example.com") && url.contains("type=TXT") ->
              """{"Status":0,"Answer":[{"data":"\"v=DMARC1; p=reject; rua=mailto:dmarc@example.com\""}]}"""
            url.contains("name=example.com") && url.contains("type=TXT") ->
              """{"Status":0,"Answer":[{"data":"\"v=spf1 include:_spf.example.com -all\""}]}"""
            url.contains("name=example.com") && url.contains("type=CAA") ->
              """{"Status":0,"Answer":[{"data":"0 issue \"letsencrypt.org\""}]}"""
            url.contains("name=example.com") && url.contains("type=MX") ->
              """{"Status":0,"Answer":[{"data":"10 mail.example.com."}]}"""
            else -> """{"Status":0}"""
          }
          Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(bodyJson.toResponseBody("application/dns-json".toMediaType()))
            .build()
        },
      )
      .build()

    val executor = NetworkToolsExecutor(RuntimeEnvironment.getApplication(), stubClient)
    val res = executor.execute("net_domain_sec_recon", mapOf("domain" to "https://example.com/path"))
    assertTrue(res.success)
    val rows = res.rows.toMap()
    assertEquals("example.com", rows["Domain"])
    assertTrue(rows["SPF (Email Auth)"].orEmpty().contains("Strict SPF (-all)"))
    assertTrue(rows["DMARC (_dmarc)"].orEmpty().contains("Enforced DMARC"))
    assertTrue(rows["CAA (Cert Auth)"].orEmpty().contains("letsencrypt.org"))
    assertTrue(rows["MX Records"].orEmpty().contains("mail.example.com"))
  }
}
