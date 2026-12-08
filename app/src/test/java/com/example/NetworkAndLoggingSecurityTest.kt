package com.example

import com.example.data.model.AiProvider
import com.example.data.remote.AiProviderClient
import com.example.data.remote.VuzServerClient
import com.example.security.VuzLogger
import com.example.ui.screens.KIM_VU_SUPPORT_EMAIL
import org.junit.Assert.*
import org.junit.Test

class NetworkAndLoggingSecurityTest {

  @Test
  fun backendAndAiUrls_restrictEmulatorHttpToDebugOnly_andRequireHttpsInRelease() {
    val serverClient = VuzServerClient()
    val aiClient = AiProviderClient()

    // Debug allows 10.0.2.2 HTTP; Release forbids 10.0.2.2 HTTP
    assertTrue(serverClient.isAllowedBackendUrl("http://10.0.2.2:8787", isDebugBuild = true).first)
    assertFalse(serverClient.isAllowedBackendUrl("http://10.0.2.2:8787", isDebugBuild = false).first)

    assertNull(aiClient.validateBaseUrl(AiProvider.CUSTOM_OPENAI, "http://10.0.2.2:11434/v1", isDebugBuild = true))
    assertNotNull(aiClient.validateBaseUrl(AiProvider.CUSTOM_OPENAI, "http://10.0.2.2:11434/v1", isDebugBuild = false))

    // Both debug and release allow loopback 127.0.0.1 & HTTPS, reject public HTTP
    assertTrue(serverClient.isAllowedBackendUrl("http://127.0.0.1:8787", isDebugBuild = false).first)
    assertTrue(serverClient.isAllowedBackendUrl("https://api.example.com", isDebugBuild = false).first)
    assertFalse(serverClient.isAllowedBackendUrl("http://api.example.com", isDebugBuild = true).first)
    assertFalse(serverClient.isAllowedBackendUrl("http://api.example.com", isDebugBuild = false).first)
  }

  @Test
  fun certificatePinnerBuilder_parsesValidPinsAndIgnoresEmptyOrInvalidInput() {
    assertNull(VuzServerClient.buildConfiguredCertificatePinner(""))
    assertNull(VuzServerClient.buildConfiguredCertificatePinner("invalid_no_equals,bad.host=notasha256"))

    val pinner = VuzServerClient.buildConfiguredCertificatePinner(
      "api.vuztool.example=sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
    )
    assertNotNull(pinner)
  }

  @Test
  fun vuzLogger_redactsTokensHeadersPasswordsEmailsAndUserIds() {
    val raw = """
      Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3OCJ9.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c
      key=AIzaSyDummyGoogleApiKey9988776655443322
      openai=sk-ant-secret1234567890
      email=user@private.org
      password="MySecret#Password"
      x-vuz-session-token: abcdef1234567890
      "userId":"firebase_uid_987654321"
    """.trimIndent()

    val clean = VuzLogger.redact(raw)
    assertFalse(clean.contains("SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"))
    assertFalse(clean.contains("AIzaSyDummyGoogleApiKey"))
    assertFalse(clean.contains("sk-ant-secret1234567890"))
    assertFalse(clean.contains("user@private.org"))
    assertFalse(clean.contains("MySecret#Password"))
    assertFalse(clean.contains("abcdef1234567890"))
    assertFalse(clean.contains("firebase_uid_987654321"))
  }

  @Test
  fun supportEmail_neverContainsPersonalDeveloperGmail() {
    val forbidden = "lykimvu5" + "@gmail.com"
    assertFalse(KIM_VU_SUPPORT_EMAIL.contains(forbidden, ignoreCase = true))
    assertTrue(KIM_VU_SUPPORT_EMAIL.contains("@"))
  }
}
