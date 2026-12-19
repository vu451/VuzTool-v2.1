package com.example

import com.example.tools.LoadTestUltraEngine
import com.example.tools.VuzBotWebTaskEngine
import com.example.tools.VuzEmbeddedLocalServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class VuzBotWebTaskAndMonitorTest {

  @After
  fun tearDown() {
    VuzEmbeddedLocalServer.stop()
  }

  @Test
  fun parseTaskDescription_extractsVietnameseSbdAndMapsToFormField() {
    val html = """
      <html>
        <head><title>Tra điểm thi THPT</title></head>
        <body>
          <form method="GET" action="/ketqua">
            <label for="id_sbd">Số báo danh</label>
            <input id="id_sbd" name="so_bao_danh" type="text" placeholder="Nhập SBD" />
            <input name="csrf_token" type="hidden" value="tok123" />
            <button type="submit">Tra cứu</button>
          </form>
        </body>
      </html>
    """.trimIndent()
    val insp = VuzBotWebTaskEngine.parseInspection("https://tracuu.example.edu.vn", "https://tracuu.example.edu.vn", html, 200)
    assertTrue(insp.ok)
    assertEquals(1, insp.forms.size)
    assertEquals(1, insp.forms.first().hiddenFields.size)
    assertEquals("tok123", insp.forms.first().hiddenFields.first().value)

    val plan = VuzBotWebTaskEngine.parseTaskDescription("điền sbd 01023456 lấy điểm trả về", insp.forms.first())
    assertEquals("01023456", plan.fieldValues["so_bao_danh"])
    assertTrue(plan.extractKeywords.contains("điểm"))
    assertTrue(plan.extractKeywords.contains("01023456"))
  }

  @Test
  fun webTaskEndToEnd_againstEmbeddedDemoScoreLookupPage() = runBlocking {
    val srv = VuzEmbeddedLocalServer.start(preferredPort = 0, versionName = "1.1.1").getOrThrow()
    val engine = VuzBotWebTaskEngine(allowLoopbackForLocalDemo = true)

    val insp = engine.inspectPage("${srv.baseUrl}/tracuu")
    assertTrue("Expected inspection ok, got: ${insp.error}", insp.ok)
    assertEquals(1, insp.forms.size)
    val form = insp.forms.first()

    val plan = VuzBotWebTaskEngine.parseTaskDescription("điền sbd 01023456 lấy điểm trả về", form)
    assertEquals("01023456", plan.fieldValues["sbd"])

    val res = engine.submitConfirmedForm(form, plan.fieldValues, plan.extractKeywords)
    assertTrue("Expected submit ok, got: ${res.error}", res.ok)
    assertEquals(200, res.statusCode)
    assertTrue(res.tableRows.any { row -> row.any { it.contains("Toán") } })
    assertTrue(res.tableRows.any { row -> row.any { it.contains("Tổng điểm") } })
    assertTrue(res.summaryText.contains("01023456"))
  }

  @Test
  fun webTask_blocksPrivateLanAndStripsUntrustedScripts() {
    val (lanOk, _, _) = VuzBotWebTaskEngine.validateTargetUrl("http://192.168.1.1/admin", allowLoopback = true)
    assertFalse(lanOk)

    val html = """
      <html><body>
        <script>alert('xss')</script>
        <p>Tổng điểm: 26.5</p>
        <p>Xếp loại: Giỏi</p>
      </body></html>
    """.trimIndent()
    val extracted = VuzBotWebTaskEngine.extractResultFromHtml(200, "https://example.edu.vn", html, listOf("điểm"), 12L)
    assertFalse(extracted.summaryText.contains("alert("))
    assertTrue(extracted.summaryText.contains("26.5"))
  }

  @Test
  fun monitorMode_evaluatesStateTransitionsAndFormatsAlerts() {
    assertEquals("OK", LoadTestUltraEngine.evaluateMonitorState(ok = true, latencyMs = 120L, consecutiveFails = 0, latencyWarnMs = 1500L))
    assertEquals("LAGGING", LoadTestUltraEngine.evaluateMonitorState(ok = true, latencyMs = 2200L, consecutiveFails = 0, latencyWarnMs = 1500L))
    assertEquals("DOWN", LoadTestUltraEngine.evaluateMonitorState(ok = false, latencyMs = 5000L, consecutiveFails = 3, latencyWarnMs = 1500L))
    assertTrue(LoadTestUltraEngine.formatMonitorAlert("https://example.com", "DOWN", 5000L, 503, 3).contains("KHÔNG PHẢN HỒI"))
  }
}
