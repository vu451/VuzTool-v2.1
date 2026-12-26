package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.tools.PolicyEngine
import com.example.tools.PolicyRequest
import com.example.tools.VuzAiErrorCategory
import com.example.tools.VuzV5Diagnostics
import com.example.tools.VuzWebTemplate
import com.example.ui.theme.AnimationIntensity
import com.example.ui.theme.ContrastUtils
import com.example.ui.theme.CustomHybridThemeConfig
import com.example.ui.theme.NextGenStyleStore
import com.example.ui.theme.VuzColorSchemes
import com.example.ui.theme.VuzDesignStyle
import com.example.ui.theme.buildColorSchemeForStyle
import com.example.ui.theme.buildTypographyForStyle
import com.example.ui.theme.resolveStyleTokens
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NextGenRedesignAndVuzV5Test {

  private lateinit var mockUiServer: MockWebServer
  private lateinit var mockRouterServer: MockWebServer

  @Before
  fun setUp() {
    VuzV5Diagnostics.clearCache()
    mockUiServer = MockWebServer()
    mockRouterServer = MockWebServer()
    mockUiServer.start()
    mockRouterServer.start()
  }

  @After
  fun tearDown() {
    mockUiServer.shutdown()
    mockRouterServer.shutdown()
    VuzV5Diagnostics.clearCache()
  }

  @Test
  fun allSixDesignStylesMeetWcagAaContrastInDarkAndLight() {
    assertEquals(6, VuzDesignStyle.entries.size)
    VuzDesignStyle.entries.forEach { style ->
      val dark = buildColorSchemeForStyle(
        style = style,
        isDark = true,
        isAmoled = false,
        baseDarkScheme = VuzColorSchemes.dark,
        lightScheme = VuzColorSchemes.light,
      )
      val light = buildColorSchemeForStyle(
        style = style,
        isDark = false,
        isAmoled = false,
        baseDarkScheme = VuzColorSchemes.dark,
        lightScheme = VuzColorSchemes.light,
      )
      assertTrue(
        "Dark onBackground contrast failed for $style",
        ContrastUtils.contrastRatio(dark.onBackground, dark.background) >= 4.5,
      )
      assertTrue(
        "Dark onSurface contrast failed for $style",
        ContrastUtils.contrastRatio(dark.onSurface, dark.surface) >= 4.5,
      )
      assertTrue(
        "Light onBackground contrast failed for $style",
        ContrastUtils.contrastRatio(light.onBackground, light.background) >= 4.5,
      )
      assertTrue(
        "Light onSurface contrast failed for $style",
        ContrastUtils.contrastRatio(light.onSurface, light.surface) >= 4.5,
      )
    }
  }

  @Test
  fun styleTokensAndTypographyDifferAsDesigned() {
    val glass = resolveStyleTokens(VuzDesignStyle.CYBER_LIQUID_GLASS)
    val minimal = resolveStyleTokens(VuzDesignStyle.PREMIUM_MINIMAL)
    val tech = resolveStyleTokens(VuzDesignStyle.CYBER_TECH)
    val term = resolveStyleTokens(VuzDesignStyle.TERMINAL_PRO)
    val expressive = resolveStyleTokens(VuzDesignStyle.MATERIAL_EXPRESSIVE)
    val custom = resolveStyleTokens(
      VuzDesignStyle.CUSTOM_HYBRID,
      CustomHybridThemeConfig(cornerRadiusDp = 99, glassAlpha = 0.9f, borderAlpha = 2.0f, animIntensity = AnimationIntensity.OFF),
    )

    assertTrue(glass.glassHighlightAlpha > minimal.glassHighlightAlpha)
    assertTrue(tech.cornerRadiusDp <= 10)
    assertTrue(expressive.cornerRadiusDp >= 20)
    assertTrue(term.useMonospace)
    assertFalse(glass.useMonospace)

    // Verify Terminal Pro switches typography family to monospace
    assertNotEquals(
      buildTypographyForStyle(VuzDesignStyle.CYBER_LIQUID_GLASS).bodyMedium.fontFamily,
      buildTypographyForStyle(VuzDesignStyle.TERMINAL_PRO).bodyMedium.fontFamily,
    )

    // Verify custom hybrid clamps bounds safely
    assertEquals(28, custom.cornerRadiusDp)
    assertEquals(0.18f, custom.glassHighlightAlpha, 0.0001f)
    assertEquals(0.90f, custom.borderAlpha, 0.0001f)
    assertEquals(AnimationIntensity.OFF, custom.animIntensity)
  }

  @Test
  fun styleStorePersistsAndResetsCleanly() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    NextGenStyleStore.resetToDefault(context)

    val initial = NextGenStyleStore.flow(context).first()
    assertEquals(VuzDesignStyle.CYBER_LIQUID_GLASS, initial.style)

    NextGenStyleStore.updateCustomHybrid(
      context,
      CustomHybridThemeConfig(
        accentId = "emerald",
        cornerRadiusDp = 12,
        glassAlpha = 0.14f,
        borderAlpha = 0.72f,
        animIntensity = AnimationIntensity.SUBTLE,
      ),
    )
    val updated = NextGenStyleStore.flow(context).first()
    assertEquals(VuzDesignStyle.CUSTOM_HYBRID, updated.style)
    assertEquals("emerald", updated.customHybrid.accentId)
    assertEquals(12, updated.customHybrid.cornerRadiusDp)
    assertEquals(AnimationIntensity.SUBTLE, updated.customHybrid.animIntensity)

    NextGenStyleStore.resetToDefault(context)
    val afterReset = NextGenStyleStore.flow(context).first()
    assertEquals(VuzDesignStyle.CYBER_LIQUID_GLASS, afterReset.style)
    assertEquals("electric_blue", afterReset.customHybrid.accentId)
  }

  @Test
  fun loopbackGuardRejectsExternalUrls() {
    assertTrue(VuzV5Diagnostics.isLoopbackUrl("http://127.0.0.1:7979/"))
    assertTrue(VuzV5Diagnostics.isLoopbackUrl("http://localhost:20128/"))
    assertFalse(VuzV5Diagnostics.isLoopbackUrl("http://example.com/"))
    assertFalse(VuzV5Diagnostics.isLoopbackUrl("http://192.168.1.10:7979/"))
    assertFalse(VuzV5Diagnostics.isLoopbackUrl("file:///etc/passwd"))

    val blocked = VuzV5Diagnostics.probeEndpoint("http://example.com:7979/")
    assertFalse(blocked.reachable)
    assertTrue(blocked.error.contains("non-loopback", ignoreCase = true))
  }

  @Test
  fun probeLocalStackUsesMockLoopbackAndRespectsCacheTtl() {
    mockUiServer.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
    mockRouterServer.enqueue(MockResponse().setResponseCode(200).setBody("{\"ok\":true}"))
    val uiUrl = mockUiServer.url("/").toString()
    val routerUrl = mockRouterServer.url("/").toString()

    val first = VuzV5Diagnostics.probeLocalStack(
      forceRefresh = true,
      dashboardUrl = uiUrl,
      routerUrl = routerUrl,
      nowMs = 10_000L,
    )
    assertTrue(first.webDashboard.reachable)
    assertEquals(200, first.webDashboard.httpCode)
    assertTrue(first.nineRouter.reachable)

    // Within 2.5s TTL returns cached snapshot without hitting server again
    val cached = VuzV5Diagnostics.probeLocalStack(
      forceRefresh = false,
      dashboardUrl = uiUrl,
      routerUrl = routerUrl,
      nowMs = 11_500L,
    )
    assertEquals(1, mockUiServer.requestCount)
    assertEquals(1, mockRouterServer.requestCount)
    assertEquals(first.checkedAtMs, cached.checkedAtMs)
  }

  @Test
  fun diagnoseAiOutputClassifiesAllThreeFailureCategories() {
    val binaryClaude = VuzV5Diagnostics.diagnoseAiOutput(
      "Error: unsupported platform android-arm64 glibc binary not found",
      routerReachable = true,
    )
    assertEquals(VuzAiErrorCategory.BINARY_ARCH_OR_MISSING, binaryClaude.category)
    assertEquals("vuz ai install claude --proot", binaryClaude.fixCommand)

    val binaryOpenCode = VuzV5Diagnostics.diagnoseAiOutput(
      "opencode: cannot execute binary file: Exec format error",
      routerReachable = true,
    )
    assertEquals(VuzAiErrorCategory.BINARY_ARCH_OR_MISSING, binaryOpenCode.category)
    assertEquals("vuz ai install opencode --proot", binaryOpenCode.fixCommand)

    val keyError = VuzV5Diagnostics.diagnoseAiOutput(
      "HTTP 401 Unauthorized: invalid api_key",
      routerReachable = true,
    )
    assertEquals(VuzAiErrorCategory.KEY_OR_MODEL, keyError.category)
    assertEquals("vuz ai key", keyError.fixCommand)

    val routerOffline = VuzV5Diagnostics.diagnoseAiOutput(
      "",
      routerReachable = false,
    )
    assertEquals(VuzAiErrorCategory.ROUTER_UNREACHABLE, routerOffline.category)
    assertEquals("vuz ai on", routerOffline.fixCommand)

    val healthy = VuzV5Diagnostics.diagnoseAiOutput(
      "",
      routerReachable = true,
    )
    assertEquals(VuzAiErrorCategory.HEALTHY, healthy.category)
    assertEquals("vuz ai test", healthy.fixCommand)
  }

  @Test
  fun webStudioBuilderSupportsSvelteAstroAndBlocksInjection() {
    val svelte = VuzV5Diagnostics.buildWebStudioCommand("My App_01", VuzWebTemplate.SVELTE).getOrThrow()
    assertEquals("vuz web new my-app-01 svelte", svelte.first)
    assertEquals(listOf("web", "new", "my-app-01", "svelte"), svelte.second)

    val astro = VuzV5Diagnostics.buildWebStudioCommand("blog; rm -rf /", VuzWebTemplate.ASTRO).getOrThrow()
    assertEquals("vuz web new blog-rm-rf astro", astro.first)
    assertFalse(astro.first.contains(";"))
    assertFalse(astro.first.contains("/"))

    assertTrue(VuzV5Diagnostics.buildWebStudioCommand("!!!", VuzWebTemplate.SVELTE).isFailure)
  }

  @Test
  fun policyEngineAllowsSafeVuzV5Commands() {
    listOf(
      "vuz ui",
      "vuz doctor --fix",
      "vuz ai install claude --proot",
      "vuz ai install opencode --proot",
      "vuz ai on",
      "vuz ai test",
      "vuz stop-all",
      "vuz web new demo-site svelte",
    ).forEach { cmd ->
      val decision = PolicyEngine.evaluate(PolicyRequest(cmd))
      assertFalse("PolicyEngine unexpectedly blocked: $cmd (${decision.reasonEn})", decision.blocked)
    }
  }
}
