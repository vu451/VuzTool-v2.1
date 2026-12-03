package com.example

import com.example.data.model.AdminPermission
import com.example.data.model.AiProvider
import com.example.data.model.PlanType
import com.example.data.model.ToolCategory
import com.example.data.model.UserRole
import com.example.data.remote.AiProviderClient
import com.example.data.remote.CloudExpenseDoc
import com.example.data.remote.CloudNoteDoc
import com.example.data.remote.CloudTodoDoc
import com.example.data.remote.VuzServerClient
import com.example.security.CryptoVault
import com.example.tools.AiCodeBridge
import com.example.tools.DailyMathAndUnitEngine
import com.example.tools.OnlineSpeedAndWebTools
import com.example.tools.ToolDefinitions
import com.example.tools.UnitCategory
import org.junit.Assert.*
import org.junit.Test

class VuzCoreUnitTest {

  @Test
  fun registry_has_73_unique_tools_across_8_categories() {
    val tools = ToolDefinitions.allTools
    assertEquals(73, tools.size)
    assertEquals(73, tools.map { it.id }.distinct().size)
    assertEquals(ToolCategory.entries.toSet(), tools.map { it.category }.toSet())
    assertEquals(14, tools.count { it.category == ToolCategory.NETWORK })
    assertEquals(10, tools.count { it.category == ToolCategory.CYBERSECURITY })
    assertEquals(10, tools.count { it.category == ToolCategory.SYSTEM })
    assertEquals(6, tools.count { it.category == ToolCategory.AI })
    assertEquals(11, tools.count { it.category == ToolCategory.DEVELOPER })
    assertEquals(7, tools.count { it.category == ToolCategory.FILE })
    assertEquals(7, tools.count { it.category == ToolCategory.DIAGNOSTIC })
    assertEquals(8, tools.count { it.category == ToolCategory.PRIVACY })
  }

  @Test
  fun crypto_vault_pbkdf2_hmac_aes_and_backup_work() {
    val hash = CryptoVault.hashPassword("Vuz@2026#Safe")
    assertTrue(hash.startsWith("pbkdf2_sha256$120000$"))
    assertTrue(CryptoVault.verifyPassword("Vuz@2026#Safe", hash))
    assertFalse(CryptoVault.verifyPassword("WrongPass#1", hash))

    assertNotNull(CryptoVault.passwordProblem("short", "alice"))
    assertNotNull(CryptoVault.passwordProblem("alice123", "alice123"))
    assertNull(CryptoVault.passwordProblem("ValidPass#2026", "alice"))

    val payload = "1|MONTHLY|DEV-123|9999999999|9999999999"
    val sig = CryptoVault.signLicensePayload(payload)
    assertTrue(CryptoVault.verifyLicensePayload(payload, sig))
    assertFalse(CryptoVault.verifyLicensePayload("1|LIFETIME|DEV-123|0|9999999999", sig))

    val secret = "sk-test-1234567890abcdef"
    val enc = CryptoVault.encryptSecret(secret)
    assertNotEquals(secret, enc)
    assertEquals(secret, CryptoVault.decryptSecret(enc))
    assertEquals("sk-t••••cdef", CryptoVault.maskApiKey(secret))

    val bak = CryptoVault.encryptWithPassphrase("{\"plans\":[]}", "StrongBakPass#1")
    assertEquals("{\"plans\":[]}", CryptoVault.decryptWithPassphrase(bak, "StrongBakPass#1"))
    assertNull(CryptoVault.decryptWithPassphrase(bak, "WrongPass"))
  }

  @Test
  fun activation_and_recovery_codes_format_and_hash_correctly() {
    val code = CryptoVault.generateActivationCode()
    assertTrue(code.startsWith("VUZ-"))
    assertEquals(23, code.length)

    val recovery = CryptoVault.generateRecoveryCodes(4)
    assertEquals(4, recovery.size)
    assertTrue(recovery.all { it.startsWith("RCV-") })
  }

  @Test
  fun url_validators_enforce_https_remotely_and_allow_localhost() {
    val aiClient = AiProviderClient()
    assertNull(aiClient.validateBaseUrl(AiProvider.CUSTOM_OPENAI, "https://api.example.com/v1"))
    assertNotNull(aiClient.validateBaseUrl(AiProvider.CUSTOM_OPENAI, "http://api.example.com/v1"))
    assertNull(aiClient.validateBaseUrl(AiProvider.LOCAL, "http://127.0.0.1:11434/v1"))
    assertNull(aiClient.validateBaseUrl(AiProvider.LOCAL, "http://localhost:11434/v1"))

    val srv = VuzServerClient()
    assertTrue(srv.isAllowedBackendUrl("http://127.0.0.1:8787").first)
    assertTrue(srv.isAllowedBackendUrl("https://vuz.example.com").first)
    assertFalse(srv.isAllowedBackendUrl("http://vuz.example.com").first)
    assertTrue(VuzServerClient.compareVersions("v2.1.12", "2.1.0") > 0)
    assertTrue(VuzServerClient.compareVersions("2.2.0", "2.1.0") > 0)
    assertEquals(0, VuzServerClient.compareVersions("v2.1.0", "2.1.0"))
    assertTrue(VuzServerClient.compareVersions("v2.0.9", "2.1.0") < 0)
  }

  @Test
  fun roles_plans_and_permissions_are_consistent() {
    assertEquals(UserRole.SUPER_ADMIN, UserRole.fromDb("super_admin"))
    assertEquals(UserRole.ADMIN, UserRole.fromDb("admin"))
    assertEquals(UserRole.USER, UserRole.fromDb("unknown"))
    assertEquals(7, AdminPermission.entries.size)
    assertEquals(6, PlanType.entries.size)
  }

  @Test
  fun daily_calculator_and_unit_converter_are_accurate() {
    val eval1 = DailyMathAndUnitEngine.evaluateExpression("2*(15+5) + sqrt(144)", useDegrees = true)
    assertTrue(eval1.isSuccess)
    assertEquals(52.0, eval1.getOrThrow(), 1e-6)

    val evalSin = DailyMathAndUnitEngine.evaluateExpression("sin(30)", useDegrees = true)
    assertTrue(evalSin.isSuccess)
    assertEquals(0.5, evalSin.getOrThrow(), 1e-6)

    val divZero = DailyMathAndUnitEngine.evaluateExpression("10 / 0")
    assertTrue(divZero.isFailure)

    val kmToM = DailyMathAndUnitEngine.convertUnit(UnitCategory.LENGTH, 2.5, "km", "m")
    assertEquals(2500.0, kmToM, 1e-6)

    val cToF = DailyMathAndUnitEngine.convertUnit(UnitCategory.TEMPERATURE, 100.0, "c", "f")
    assertEquals(212.0, cToF, 1e-6)

    val mibToKib = DailyMathAndUnitEngine.convertUnit(UnitCategory.DATA, 1.0, "mib", "kib")
    assertEquals(1024.0, mibToKib, 1e-6)
  }

  @Test
  fun url_tracker_sanitizer_strips_tracking_params_and_keeps_business_params() {
    val dirty = "https://example.com/product?id=42&utm_source=fb&fbclid=xyz&gclid=123&ref=ok"
    val clean = OnlineSpeedAndWebTools.sanitizeTrackingUrl(dirty)
    assertTrue(clean.contains("id=42"))
    assertTrue(clean.contains("ref=ok"))
    assertFalse(clean.contains("utm_source"))
    assertFalse(clean.contains("fbclid"))
    assertFalse(clean.contains("gclid"))
  }

  @Test
  fun cloud_models_serialize_without_document_id_and_with_strict_fields() {
    val noteMap = CloudNoteDoc(
      id = "note-doc-1",
      userId = "uid-123",
      title = "Groceries",
      content = "Milk",
      category = "GENERAL",
      pinned = true,
      encrypted = false,
      archived = false,
      clientUpdatedAt = 1000L,
    ).toCreateMap()
    assertFalse(noteMap.containsKey("id"))
    assertEquals("uid-123", noteMap["userId"])
    assertEquals(true, noteMap["pinned"])

    val todoMap = CloudTodoDoc(
      id = "todo-1",
      userId = "uid-123",
      title = "Pay bill",
      priority = "HIGH",
      clientUpdatedAt = 2000L,
    ).toUpdateMap()
    assertFalse(todoMap.containsKey("id"))
    assertFalse(todoMap.containsKey("userId"))
    assertEquals("HIGH", todoMap["priority"])

    val expMap = CloudExpenseDoc(
      id = "exp-1",
      userId = "uid-123",
      title = "Lunch",
      amountVnd = 55000L,
      entryType = "EXPENSE",
      category = "FOOD",
      occurredAt = 3000L,
      clientUpdatedAt = 3000L,
    ).toCreateMap()
    assertFalse(expMap.containsKey("id"))
    assertEquals(55000L, expMap["amountVnd"])
  }

  @Test
  fun ai_code_bridge_extracts_blocks_evaluates_snippets_and_splits_bills() {
    val md = """
      Đây là script Python:
      ```python
      def hello(x):
          return x * 2
      print(hello(5))
      ```
      Và JSON config:
      ```json
      {"ok": true, "count": 2}
      ```
    """.trimIndent()
    val blocks = AiCodeBridge.extractCodeBlocks(md)
    assertEquals(2, blocks.size)
    assertEquals("Python", blocks[0].language)
    assertEquals("ai_script.py", blocks[0].suggestedFileName)
    assertEquals("JSON", blocks[1].language)
    assertEquals("ai_config.json", blocks[1].suggestedFileName)

    val evalMath = AiCodeBridge.evaluateLocalSnippet("Python", "print(12*(3+2))")
    assertTrue(evalMath.isSuccess)
    assertTrue(evalMath.getOrThrow().contains("60"))

    val evalPy = AiCodeBridge.evaluateLocalSnippet("Python", "def calc(n):\n    return n + 1")
    assertTrue(evalPy.isSuccess)
    assertTrue(evalPy.getOrThrow().contains("calc"))

    val badBrackets = AiCodeBridge.checkBalancedBrackets("fun a() { return [1, 2 }")
    assertNotNull(badBrackets)

    val split = AiCodeBridge.calculateBillSplit(amount = 400000.0, discountPercent = 10.0, tipPercent = 5.0, peopleCount = 3)
    assertEquals(40000.0, split.discountAmount, 1e-6)
    assertEquals(18000.0, split.tipAmount, 1e-6)
    assertEquals(378000.0, split.finalTotal, 1e-6)
    assertEquals(126000.0, split.perPerson, 1e-6)
  }
}
