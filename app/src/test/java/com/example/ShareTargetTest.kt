package com.example

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.AppLanguage
import com.example.tools.ShareActionDispatcher
import com.example.tools.ShareContentKind
import com.example.tools.ShareIntentParser
import com.example.tools.SharedPayload
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ShareTargetTest {

  @Test
  fun parseTextSendIntent_extractsSubjectAndClassifiesErrorTrace() {
    val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = "text/plain"
      putExtra(Intent.EXTRA_SUBJECT, "Crash report")
      putExtra(Intent.EXTRA_TEXT, "java.lang.IllegalStateException: Boom\n\tat com.example.MainActivity.onCreate(MainActivity.kt:42)")
    }

    val payload = ShareIntentParser.parse(intent, ctx.contentResolver)
    assertNotNull(payload)
    assertEquals("Crash report", payload!!.subject)
    assertEquals(ShareContentKind.ERROR_TRACE, payload.kind)
    assertFalse(payload.truncated)
    assertTrue(payload.imageUris.isEmpty())
  }

  @Test
  fun parseLogUriStream_readsBoundedAndSetsTruncatedOnLargeFile() {
    val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    val largeLogFile = File(ctx.cacheDir, "large_test.log").apply {
      writeText("INFO line\n".repeat(10_000)) // ~100KB > 64KB MAX_STREAM_BYTES
    }
    val uri = Uri.fromFile(largeLogFile)

    val intent = Intent(Intent.ACTION_SEND).apply {
      type = "text/plain"
      putExtra(Intent.EXTRA_STREAM, uri)
    }

    val payload = ShareIntentParser.parse(intent, ctx.contentResolver)
    assertNotNull(payload)
    assertTrue(payload!!.truncated)
    assertTrue(payload.text.length <= ShareIntentParser.MAX_TEXT_CHARS)
    assertEquals(ShareContentKind.LOG, payload.kind)
    largeLogFile.delete()
  }

  @Test
  fun parseMultipleImages_extractsImageUris() {
    val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    val u1 = Uri.parse("content://media/external/images/1")
    val u2 = Uri.parse("content://media/external/images/2")
    val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D)
    val shadowCr = Shadows.shadowOf(ctx.contentResolver)
    shadowCr.registerInputStream(u1, ByteArrayInputStream(pngHeader))
    shadowCr.registerInputStream(u2, ByteArrayInputStream(pngHeader))

    val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
      type = "image/png"
      putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(u1, u2))
    }

    val payload = ShareIntentParser.parse(intent, ctx.contentResolver)
    assertNotNull(payload)
    assertEquals(ShareContentKind.IMAGE, payload!!.kind)
    assertEquals(2, payload.imageUris.size)
  }

  @Test
  fun scanSecrets_invokesSecretScannerAndRedactsPreview() {
    val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    val payload = SharedPayload(
      text = "api_key=AIzaSyDummyTestKey1234567890123456\nemail=dev@example.com",
      kind = ShareContentKind.TEXT,
    )

    val scan = ShareActionDispatcher.scanSecrets(ctx, payload)
    assertTrue(scan.hasSecrets)
    assertTrue(scan.findings.any { it.first.contains("Google API Key") || it.first.contains("Generic Key") })
    assertFalse(scan.redactedPreview.contains("AIzaSyDummyTestKey"))
    assertTrue(scan.redactedPreview.contains("[REDACTED_KEY]"))
  }

  @Test
  fun buildPrompts_formatsAnalyzeLogAndExplainError() {
    val payload = SharedPayload(text = "E/AndroidRuntime: NullPointerException")
    val logPrompt = ShareActionDispatcher.buildAnalyzeLogPrompt(payload, AppLanguage.EN)
    val errPrompt = ShareActionDispatcher.buildExplainErrorPrompt(payload, AppLanguage.VI)

    assertTrue(logPrompt.contains("Analyze the following log"))
    assertTrue(logPrompt.contains("NullPointerException"))
    assertTrue(errPrompt.contains("giải thích lỗi"))
    assertTrue(errPrompt.contains("NullPointerException"))
  }
}
