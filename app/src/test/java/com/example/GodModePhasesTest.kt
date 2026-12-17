package com.example

import android.net.Uri
import com.example.core.ai.AiComboRouter
import com.example.core.ai.AiModelAlias
import com.example.core.ai.AiRouterStrategy
import com.example.core.ai.CircuitBreakerState
import com.example.data.local.AiKeyConfigEntity
import com.example.data.model.AiProvider
import com.example.tools.SetupCenterEngine
import com.example.tools.SetupCheckState
import com.example.tools.ShadowHubEngine
import com.example.tools.VuzDeepLinkAction
import com.example.tools.VuzDeepLinkRouter
import com.example.tools.VuzDnsVpnService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GodModePhasesTest {

  @Before
  fun setUp() {
    AiComboRouter.resetForTesting()
    VuzDnsVpnService.setShadowBlockRules(emptySet(), emptySet())
  }

  @After
  fun tearDown() {
    AiComboRouter.resetForTesting()
    VuzDnsVpnService.setShadowBlockRules(emptySet(), emptySet())
  }

  @Test
  fun aiComboRouter_strategiesAliasesAndCircuitBreakerWork() {
    val configs = listOf(
      AiKeyConfigEntity(AiProvider.OPENAI.id, "enc_oa", "sk-...1", AiProvider.OPENAI.defaultBaseUrl, "gpt-4o", isDefault = true),
      AiKeyConfigEntity(AiProvider.GEMINI.id, "enc_gm", "AIza...2", AiProvider.GEMINI.defaultBaseUrl, "gemini-2.5-flash", isFallback = true),
      AiKeyConfigEntity(AiProvider.LOCAL.id, "", "", AiProvider.LOCAL.defaultBaseUrl, "llama3"),
    )

    // 1. LOCAL_ONLY alias returns strictly LOCAL
    val localOnly = AiComboRouter.rankComboCandidates(
      configs = configs,
      strategy = AiRouterStrategy.FAILOVER,
      alias = AiModelAlias.LOCAL_ONLY,
      hasKeyFor = { it.keyMask.isNotBlank() },
    )
    assertEquals(listOf(AiProvider.LOCAL.id), localOnly.map { it.providerId })

    // 2. COST_FIRST puts LOCAL before GEMINI before OPENAI
    val costRanked = AiComboRouter.rankComboCandidates(
      configs = configs,
      strategy = AiRouterStrategy.COST_FIRST,
      alias = AiModelAlias.FAST,
      hasKeyFor = { it.keyMask.isNotBlank() },
    )
    assertEquals(AiProvider.LOCAL.id, costRanked.first().providerId)
    assertEquals(AiProvider.OPENAI.id, costRanked.last().providerId)

    // 3. LATENCY_FIRST prefers lower EWMA latency
    AiComboRouter.recordSuccess(AiProvider.GEMINI.id, latencyMs = 120L, tokensUsed = 50L)
    AiComboRouter.recordSuccess(AiProvider.OPENAI.id, latencyMs = 950L, tokensUsed = 50L)
    val latencyRanked = AiComboRouter.rankComboCandidates(
      configs = configs,
      strategy = AiRouterStrategy.LATENCY_FIRST,
      alias = AiModelAlias.FAST,
      hasKeyFor = { it.keyMask.isNotBlank() },
    )
    assertEquals(AiProvider.GEMINI.id, latencyRanked.first().providerId)
    assertEquals(120L, AiComboRouter.snapshot(AiProvider.GEMINI.id).ewmaLatencyMs)

    // 4. 3 failures open the circuit breaker, skipping OPENAI until cooldown passes
    val t0 = 1_000_000L
    AiComboRouter.recordFailure(AiProvider.OPENAI.id, nowMs = t0, cooldownMs = 60_000L)
    AiComboRouter.recordFailure(AiProvider.OPENAI.id, nowMs = t0 + 100L, cooldownMs = 60_000L)
    AiComboRouter.recordFailure(AiProvider.OPENAI.id, nowMs = t0 + 200L, cooldownMs = 60_000L)
    assertEquals(CircuitBreakerState.OPEN, AiComboRouter.snapshot(AiProvider.OPENAI.id).circuitState(t0 + 5_000L))
    assertEquals(CircuitBreakerState.HALF_OPEN, AiComboRouter.snapshot(AiProvider.OPENAI.id).circuitState(t0 + 65_000L))

    val failoverOpen = AiComboRouter.rankComboCandidates(
      configs = configs,
      strategy = AiRouterStrategy.FAILOVER,
      alias = AiModelAlias.SMART,
      hasKeyFor = { it.keyMask.isNotBlank() },
      nowMs = t0 + 5_000L,
    )
    assertFalse(failoverOpen.any { it.providerId == AiProvider.OPENAI.id })

    // 5. ROUND_ROBIN rotates candidates across successive invocations
    val rr1 = AiComboRouter.rankComboCandidates(configs, AiRouterStrategy.ROUND_ROBIN, AiModelAlias.FAST, { it.keyMask.isNotBlank() }, t0 + 5_000L)
    val rr2 = AiComboRouter.rankComboCandidates(configs, AiRouterStrategy.ROUND_ROBIN, AiModelAlias.FAST, { it.keyMask.isNotBlank() }, t0 + 5_000L)
    assertTrue(rr1.size == 2 && rr2.size == 2)
    assertTrue(rr1.first().providerId != rr2.first().providerId)
  }

  @Test
  fun shadowHubEngine_parsesIniEnforcesKeystoreAndDryRuns() {
    val sample = ShadowHubEngine.parseIni(ShadowHubEngine.SAMPLE_INI_TEMPLATE)
    assertEquals("Vuz Cyber Profile", sample.name)
    assertEquals(3, sample.bots.size)
    assertTrue(sample.bots.all { !it.shellAllowed })
    assertTrue(sample.warnings.isEmpty())

    // Dry-run matches domain suffix, keyword, trigger, app, and FINAL
    val adHit = ShadowHubEngine.dryRun(sample, "sub.doubleclick.net")
    assertTrue(adHit.matched)
    assertEquals("BLOCK", adHit.resolvedAction)

    val triggerHit = ShadowHubEngine.dryRun(sample, "/ask explain kotlin")
    assertTrue(triggerHit.matched)
    assertEquals("ai:combo/thong-minh", triggerHit.resolvedAction)

    val finalHit = ShadowHubEngine.dryRun(sample, "clean-site.org")
    assertTrue(finalHit.matched)
    assertEquals("DIRECT", finalHit.resolvedAction)

    // DNS block extraction
    val (domains, keywords) = ShadowHubEngine.extractDnsBlockRules(sample)
    assertTrue("doubleclick.net" in domains)
    assertTrue("tracker" in keywords)

    // Raw secret & allow-shell warnings + diff
    val unsafeIni = """
      [Bot]
      leak-bot = telegram, token=123456:RAW_SECRET, allow-shell=true
      new-bot = webhook, url=https://example.com/hook, secret=@keystore:hook2
      [Rule]
      DOMAIN,bad.example.com,BLOCK
      FINAL,DIRECT
    """.trimIndent()
    val unsafeCfg = ShadowHubEngine.parseIni(unsafeIni)
    assertTrue(unsafeCfg.bots.first { it.id == "leak-bot" }.rawSecretWarning)
    assertFalse(unsafeCfg.bots.first { it.id == "leak-bot" }.shellAllowed)
    assertTrue(unsafeCfg.warnings.size >= 2)

    val diff = ShadowHubEngine.computeDiff(sample, unsafeCfg)
    assertTrue("new-bot" in diff.addedBots)
    assertTrue("tg-main" in diff.removedBots)
    assertTrue(diff.addedRulesCount > 0)

    // Malformed / garbage fuzz input never throws
    val fuzz = ShadowHubEngine.parseIni("[Unknown]\n=====\n[Bot]\nbad_line_without_equals\n[Rule]\nBROKEN")
    assertNotNull(fuzz)
    assertTrue(fuzz.warnings.isNotEmpty())
  }

  @Test
  fun vuzDeepLinkRouter_validatesPathsAndRejectsUnsafeUrls() {
    assertEquals(VuzDeepLinkAction.OpenTool("net_ping"), VuzDeepLinkRouter.parse(Uri.parse("vuz://tool/net_ping")))
    assertEquals(VuzDeepLinkAction.OpenSetupCenter, VuzDeepLinkRouter.parse(Uri.parse("vuz://setup")))
    assertEquals(VuzDeepLinkAction.OpenAiHub, VuzDeepLinkRouter.parse(Uri.parse("vuz://ai")))
    assertEquals(VuzDeepLinkAction.OpenShadowHub, VuzDeepLinkRouter.parse(Uri.parse("vuz://shadow")))

    val validImport = VuzDeepLinkRouter.parse(Uri.parse("vuz://import?url=https://example.com/vuz.ini&name=Test"))
    assertTrue(validImport is VuzDeepLinkAction.ConfirmImportConfig)

    val validLocalBot = VuzDeepLinkRouter.parse(Uri.parse("vuz://add-bot?name=Local9R&type=openai-compatible&url=http://127.0.0.1:20128/v1"))
    assertTrue(validLocalBot is VuzDeepLinkAction.ConfirmAddBot)

    // Reject path traversal IDs, non-vuz schemes, javascript:, file:, and SSRF LAN IPs
    assertNull(VuzDeepLinkRouter.parse(Uri.parse("vuz://tool/../etc/passwd")))
    assertNull(VuzDeepLinkRouter.parse(Uri.parse("http://example.com/tool/net_ping")))
    assertNull(VuzDeepLinkRouter.parse(Uri.parse("vuz://import?url=javascript:alert(1)")))
    assertNull(VuzDeepLinkRouter.parse(Uri.parse("vuz://import?url=file:///etc/hosts")))
    assertNull(VuzDeepLinkRouter.parse(Uri.parse("vuz://import?url=https://192.168.1.1/secret.ini")))
    assertNull(VuzDeepLinkRouter.parse(Uri.parse("vuz://import?url=https://169.254.169.254/latest")))
    assertNull(VuzDeepLinkRouter.parse(Uri.parse("vuz://add-bot?name=lan&type=webhook&url=http://10.0.0.5:8080")))
  }

  @Test
  fun setupCenterEngine_termuxSequenceCoversS1ThroughS7() {
    val unready = SetupCenterEngine.buildTermuxSetupSequence(
      termuxInstalled = false,
      termuxVersion = "",
      runCommandGranted = false,
      serviceResolvable = false,
      localServerReachable = false,
      localTokenConfigured = false,
      ignoringBatteryOptimizations = false,
      shizukuReady = false,
      androidSdk = 36,
    )
    assertEquals(listOf("S1", "S2", "S3", "S4", "S5", "S6", "S7"), unready.map { it.code })
    assertEquals(SetupCheckState.FAIL, unready.first { it.code == "S1" }.state)
    assertEquals(SetupCheckState.WARN, unready.first { it.code == "S6" }.state)
    assertTrue(unready.first { it.code == "S6" }.shizukuOptionalCommand.isNotBlank())

    val ready = SetupCenterEngine.buildTermuxSetupSequence(
      termuxInstalled = true,
      termuxVersion = "0.118.1",
      runCommandGranted = true,
      serviceResolvable = true,
      localServerReachable = true,
      localTokenConfigured = true,
      ignoringBatteryOptimizations = true,
      shizukuReady = true,
      androidSdk = 36,
    )
    assertTrue(ready.all { it.state == SetupCheckState.PASS })
  }

  @Test
  fun vuzDnsVpnService_extractsQnameAndBuildsNxDomain() {
    // Minimal DNS query packet for "ads.doubleclick.net"
    val qnameBytes = byteArrayOf(
      3, 'a'.code.toByte(), 'd'.code.toByte(), 's'.code.toByte(),
      11, 'd'.code.toByte(), 'o'.code.toByte(), 'u'.code.toByte(), 'b'.code.toByte(), 'l'.code.toByte(),
      'e'.code.toByte(), 'c'.code.toByte(), 'l'.code.toByte(), 'i'.code.toByte(), 'c'.code.toByte(), 'k'.code.toByte(),
      3, 'n'.code.toByte(), 'e'.code.toByte(), 't'.code.toByte(),
      0,
      0, 1, // QTYPE A
      0, 1, // QCLASS IN
    )
    val header = byteArrayOf(
      0x12, 0x34, // ID
      0x01, 0x00, // Standard query, RD=1
      0x00, 0x01, // QDCOUNT=1
      0x00, 0x00, // ANCOUNT=0
      0x00, 0x00, // NSCOUNT=0
      0x00, 0x00, // ARCOUNT=0
    )
    val packet = header + qnameBytes
    val qname = VuzDnsVpnService.extractDnsQname(packet)
    assertEquals("ads.doubleclick.net", qname)

    assertTrue(
      VuzDnsVpnService.shouldBlockDomain(
        qname = qname,
        domains = setOf("doubleclick.net"),
        keywords = setOf("tracker"),
      )
    )
    assertFalse(
      VuzDnsVpnService.shouldBlockDomain(
        qname = "api.github.com",
        domains = setOf("doubleclick.net"),
        keywords = setOf("tracker"),
      )
    )

    val nx = VuzDnsVpnService.buildNxDomainResponse(packet)
    assertNotNull(nx)
    assertEquals(0x12.toByte(), nx!![0])
    assertEquals(0x34.toByte(), nx[1])
    assertTrue((nx[2].toInt() and 0x80) != 0) // QR=1
    assertEquals(3, nx[3].toInt() and 0x0F)   // RCODE=3 (NXDOMAIN)
  }
}
