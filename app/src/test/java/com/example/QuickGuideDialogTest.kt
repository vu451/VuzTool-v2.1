package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.model.AppLanguage
import com.example.ui.components.QuickGuideDialog
import com.example.ui.theme.VuzToolTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QuickGuideDialogTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun quickGuideDialog_tabsAndQuickJumpCallbacksWorkWithAccessibleTouchTargets() {
    var openedTools = false
    var openedOnline = false
    var openedSetup = false
    var dismissed = false
    val baseDensity = composeRule.density

    composeRule.setContent {
      CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.3f)) {
        VuzToolTheme {
          QuickGuideDialog(
            language = AppLanguage.VI,
            supportEmail = "support@vuztool.test",
            onDismiss = { dismissed = true },
            onOpenTools = { openedTools = true },
            onOpenOnlineSecurity = { openedOnline = true },
            onOpenSetupCenter = { openedSetup = true },
          )
        }
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithTag("quick_guide_dialog").assertIsDisplayed()
    composeRule.onNodeWithTag("quick_guide_tab_start").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    composeRule.onNodeWithTag("quick_guide_tab_security").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    composeRule.onNodeWithTag("quick_guide_tab_setup").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    composeRule.onNodeWithTag("quick_guide_close_btn").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

    // Tab 1: Start -> Open Tools
    composeRule.onNodeWithTag("quick_guide_action_tools").assertHeightIsAtLeast(48.dp).performClick()
    composeRule.waitForIdle()
    assertTrue(openedTools)
    assertTrue(dismissed)

    // Tab 2: Security -> Open Online Security
    dismissed = false
    composeRule.onNodeWithTag("quick_guide_tab_security").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("quick_guide_action_online").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
    composeRule.waitForIdle()
    assertTrue(openedOnline)

    // Tab 3: Setup -> Open Setup Center
    composeRule.onNodeWithTag("quick_guide_tab_setup").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("quick_guide_action_setup").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
    composeRule.waitForIdle()
    assertTrue(openedSetup)
  }
}
