package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppPreferences
import com.example.data.local.PersonalTodoEntity
import com.example.data.repo.VuzRepository
import com.example.widget.NetworkWidgetStateProvider
import com.example.widget.TodoWidgetStateMapper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetSecurityTest {

  @Test
  fun todoWidgetMapper_redactsItemsAndBlocksToggleWhenAppLockActive() = runBlocking {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val repo = VuzRepository(ctx)
    repo.initialize()
    val prefs = AppPreferences(ctx)
    prefs.clearAllPreferences()

    val todo = PersonalTodoEntity(
      id = "todo_sec_1",
      ownerKey = "guest",
      title = "Secret API Migration",
      priority = "HIGH",
      completed = false,
    )
    repo.db.personalDao().upsertTodo(todo)

    val pureLocked = TodoWidgetStateMapper.mapFromEntities(listOf(todo), appLockActive = true)
    assertTrue(pureLocked.isLocked)
    assertEquals(0, pureLocked.activeCount)
    assertTrue(pureLocked.items.isEmpty())

    assertTrue(prefs.setAppLockPin("135790"))
    val loadedLocked = TodoWidgetStateMapper.loadState(ctx)
    assertTrue(loadedLocked.isLocked)
    assertTrue(loadedLocked.items.isEmpty())

    // Toggling from home screen widget must be denied while App Lock is enabled
    val toggleDenied = TodoWidgetStateMapper.toggleTodoAndRefresh(ctx, "todo_sec_1")
    assertFalse(toggleDenied)

    prefs.clearAppLockPin()
    val loadedUnlocked = TodoWidgetStateMapper.loadState(ctx)
    assertFalse(loadedUnlocked.isLocked)
    assertTrue(loadedUnlocked.items.any { it.id == "todo_sec_1" })
  }

  @Test
  fun networkWidgetStateCache_neverStoresTokensOrCredentials() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val snap = NetworkWidgetStateProvider.mapSnapshot(
      hasNetwork = true,
      transports = "Wi-Fi",
      validated = true,
      localServerReachable = false,
      termuxInstalled = true,
      checkedAtMs = 999_999L,
    )
    NetworkWidgetStateProvider.saveCached(ctx, snap)
    val rawPrefs = ctx.getSharedPreferences("vuz_network_widget_prefs", Context.MODE_PRIVATE).all
    val keysLower = rawPrefs.keys.map { it.lowercase() }
    assertFalse(keysLower.any { it.contains("token") || it.contains("secret") || it.contains("pin") || it.contains("key") })
  }
}
