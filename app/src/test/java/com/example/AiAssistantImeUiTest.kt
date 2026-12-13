package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.local.AiKeyConfigEntity
import com.example.data.local.AppMode
import com.example.data.model.AiProvider
import com.example.data.model.AppLanguage
import com.example.ui.screens.AiAssistantScreen
import com.example.ui.theme.VuzToolTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiAssistantImeUiTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun composerRemainsVisibleAndTappableWhenImeOpenAtLargeFontScale() {
    var doctorTriggered = false
    val baseDensity = composeRule.density

    composeRule.setContent {
      CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.3f)) {
        VuzToolTheme {
          Box(modifier = Modifier.size(360.dp, 640.dp)) {
            AiAssistantScreen(
              language = AppLanguage.VI,
              appMode = AppMode.DEVELOPER,
              aiConfigs = listOf(
                AiKeyConfigEntity(
                  providerId = AiProvider.FIREBASE_AI.id,
                  encryptedApiKey = "",
                  keyMask = "",
                  baseUrl = AiProvider.FIREBASE_AI.defaultBaseUrl,
                  selectedModel = "gemini-3.5-flash-lite",
                  isDefault = true,
                )
              ),
              messages = emptyList(),
              isSending = false,
              streamingText = null,
              isOnline = true,
              prefillPrompt = null,
              onConsumePrefill = {},
              onSendMessage = { _, _ -> },
              onApproveAgentTool = {},
              onClearChat = {},
              onSaveProvider = { _, _, _, _, _, _ -> },
              onTestProvider = {},
              isImeVisible = true,
              onRunAiDoctor = { doctorTriggered = true },
            )
          }
        }
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithTag("ai_chat_input").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    composeRule.onNodeWithTag("ai_chat_send").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    composeRule.onNodeWithTag("ai_doctor_button").assertIsDisplayed().performClick()
    composeRule.waitForIdle()
    assertTrue(doctorTriggered)
  }

  @Test
  fun composerRemainsUsableAtExtremeFontScale2x() {
    val baseDensity = composeRule.density

    composeRule.setContent {
      CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
        VuzToolTheme {
          Box(modifier = Modifier.size(360.dp, 520.dp)) {
            AiAssistantScreen(
              language = AppLanguage.EN,
              appMode = AppMode.NORMAL,
              aiConfigs = listOf(
                AiKeyConfigEntity(
                  providerId = AiProvider.FIREBASE_AI.id,
                  encryptedApiKey = "",
                  keyMask = "",
                  baseUrl = AiProvider.FIREBASE_AI.defaultBaseUrl,
                  selectedModel = "gemini-3.5-flash-lite",
                  isDefault = true,
                )
              ),
              messages = emptyList(),
              isSending = false,
              streamingText = null,
              isOnline = true,
              prefillPrompt = null,
              onConsumePrefill = {},
              onSendMessage = { _, _ -> },
              onApproveAgentTool = {},
              onClearChat = {},
              onSaveProvider = { _, _, _, _, _, _ -> },
              onTestProvider = {},
              isImeVisible = true,
            )
          }
        }
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithTag("ai_chat_input").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    composeRule.onNodeWithTag("ai_chat_send").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
  }
}
