package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppMode
import com.example.data.local.ToolConfigEntity
import com.example.data.local.ToolHistoryEntity
import com.example.data.model.AppLanguage
import com.example.tools.SignedPluginManager
import com.example.tools.VerifiedPluginCatalog
import com.example.ui.ToolRunUiState
import com.example.ui.components.CommandPaletteActions
import com.example.ui.components.CommandPaletteEngine
import com.example.ui.components.OfflineCachedBanner
import com.example.ui.screens.PluginStoreScreen
import com.example.ui.screens.ToolCenterScreen
import com.example.ui.theme.VuzStrings
import com.example.ui.theme.VuzToolTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage3UiDesignTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun navStoreStringsAndCommandPaletteIncludeStore() {
    val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    VuzStrings.init(ctx)
    assertEquals("Kho gói", VuzStrings.navStore(AppLanguage.VI))
    assertEquals("Store", VuzStrings.navStore(AppLanguage.EN))

    val items = CommandPaletteEngine.buildIndex(AppLanguage.VI, AppMode.DEVELOPER)
    val matches = CommandPaletteEngine.search(items, "vuzpkg")
    assertTrue(matches.any { it.id == "act_${CommandPaletteActions.OPEN_STORE}" })
  }

  @Test
  fun pluginStoreScreenRendersOfflineAndErrorStatesWithRetry() {
    var retried = false
    val emptyCatalog = VerifiedPluginCatalog(
      catalogVersion = 2,
      issuedAt = 1796380000000L,
      revokedIds = emptySet(),
      plugins = emptyList(),
      signatureVerified = true,
      source = "test",
    )

    composeRule.setContent {
      VuzToolTheme {
        PluginStoreScreen(
          language = AppLanguage.EN,
          plugins = emptyList(),
          runState = ToolRunUiState(),
          selectedThemePackId = "default_obsidian",
          signedCatalog = emptyCatalog,
          catalogSyncing = false,
          isOnline = false,
          catalogError = "Simulated network timeout",
          activeDownloadPluginId = null,
          activeDownloadProgress = null,
          onInstallPlugin = { _, _, _, _ -> },
          onInstallPack = {},
          onToggleTrust = {},
          onRunPlugin = { _, _ -> },
          onDeletePlugin = {},
          onSyncCatalog = { retried = true },
          onInstallSignedPlugin = {},
          onCancelPluginDownload = {},
          onApplyThemePack = {},
          onRollbackPlugin = {},
          onApproveCapabilities = { _, _ -> },
          onShowBanner = {},
        )
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithText("Offline mode — showing cached local data").assertIsDisplayed()
    composeRule.onNodeWithText("Catalog Sync Failed").assertIsDisplayed()
    composeRule.onAllNodesWithText("Retry")[0].performClick()
    composeRule.waitForIdle()
    assertTrue(retried)
  }

  @Test
  fun pluginStoreScreenShowsSkeletonDuringSync() {
    val emptyCatalog = VerifiedPluginCatalog(
      catalogVersion = 2,
      issuedAt = 1796380000000L,
      revokedIds = emptySet(),
      plugins = emptyList(),
      signatureVerified = true,
      source = "test",
    )

    composeRule.setContent {
      VuzToolTheme {
        PluginStoreScreen(
          language = AppLanguage.VI,
          plugins = emptyList(),
          runState = ToolRunUiState(),
          selectedThemePackId = "default_obsidian",
          signedCatalog = emptyCatalog,
          catalogSyncing = true,
          isOnline = true,
          activeDownloadPluginId = null,
          activeDownloadProgress = null,
          onInstallPlugin = { _, _, _, _ -> },
          onInstallPack = {},
          onToggleTrust = {},
          onRunPlugin = { _, _ -> },
          onDeletePlugin = {},
          onSyncCatalog = {},
          onInstallSignedPlugin = {},
          onCancelPluginDownload = {},
          onApplyThemePack = {},
          onRollbackPlugin = {},
          onApproveCapabilities = { _, _ -> },
          onShowBanner = {},
        )
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithTag("sync_signed_catalog_button").assertIsDisplayed()
  }

  @Test
  fun toolCenterShowsRecentToolsAndFiltersViaSearch() {
    val history = listOf(
      ToolHistoryEntity(
        id = 1L,
        userId = 1L,
        toolId = "dev_epoch_converter",
        toolName = "Epoch Converter",
        category = "dev",
        paramsJson = "{}",
        outputSummary = "OK",
        rawOutput = "{}",
        success = true,
        durationMs = 12L,
        timestamp = 1000L,
      ),
    )

    composeRule.setContent {
      VuzToolTheme {
        ToolCenterScreen(
          language = AppLanguage.EN,
          appMode = AppMode.NORMAL,
          toolConfigs = listOf(ToolConfigEntity(toolId = "dev_epoch_converter", isFavorite = true)),
          history = history,
          plugins = emptyList(),
          runState = ToolRunUiState(),
          selectedToolToOpen = null,
          onClearSelectedTool = {},
          onRunTool = { _, _ -> },
          onClearResult = {},
          onToggleFavorite = {},
          onInstallPlugin = { _, _, _, _ -> },
          onTogglePluginTrust = {},
          onRunPlugin = { _, _ -> },
        )
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithText("Recent Tools").assertIsDisplayed()
    composeRule.onNodeWithTag("tool_search_input").performTextInput("zzz_nonexistent_tool_query")
    composeRule.waitForIdle()
    composeRule.onNodeWithText("No matching tools").assertIsDisplayed()
  }

  @Test
  fun offlineBannerInvokesRetryCallback() {
    var retried = false
    composeRule.setContent {
      VuzToolTheme {
        OfflineCachedBanner(language = AppLanguage.EN, onRetry = { retried = true })
      }
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Retry").performClick()
    assertTrue(retried)
  }
}
