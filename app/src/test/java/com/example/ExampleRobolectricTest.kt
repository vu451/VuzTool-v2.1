package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Kim Vũ", appName)

    com.example.ui.theme.VuzStrings.init(context)
    assertEquals("Tổng quan", com.example.ui.theme.VuzStrings.navHome(com.example.data.model.AppLanguage.VI))
    assertEquals("Dashboard", com.example.ui.theme.VuzStrings.navHome(com.example.data.model.AppLanguage.EN))
  }

  @Test
  fun `ai code bridge validates json and device health snapshot reads cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val jsonRes = com.example.tools.AiCodeBridge.evaluateLocalSnippet("JSON", "{\"app\":\"vuz\",\"ver\":2}")
    org.junit.Assert.assertTrue(jsonRes.isSuccess)
    org.junit.Assert.assertTrue(jsonRes.getOrThrow().contains("2 keys"))

    val health = com.example.tools.HardwareTorchHelper.readEverydayHealth(context)
    org.junit.Assert.assertTrue(health.totalStorageGb >= 0.0)
  }
}
