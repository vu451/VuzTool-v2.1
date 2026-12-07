package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PersonalTodoEntity
import com.example.data.local.SyncStatus
import com.example.widget.NetworkWidgetStateProvider
import com.example.widget.PomodoroWidgetPhase
import com.example.widget.PomodoroWidgetState
import com.example.widget.PomodoroWidgetStateStore
import com.example.widget.TodoWidgetStateMapper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GlanceWidgetsStateTest {

  @Test
  fun todoWidgetMapper_filtersCompletedAndSortsByPriority() {
    val todos = listOf(
      PersonalTodoEntity(id = "1", ownerKey = "guest", title = "Low task", priority = "LOW", completed = false),
      PersonalTodoEntity(id = "2", ownerKey = "guest", title = "Done task", priority = "HIGH", completed = true),
      PersonalTodoEntity(id = "3", ownerKey = "guest", title = "High task", priority = "HIGH", completed = false),
      PersonalTodoEntity(
        id = "4",
        ownerKey = "guest",
        title = "Deleted task",
        priority = "HIGH",
        completed = false,
        syncStatus = SyncStatus.PENDING_DELETE.code,
      ),
    )

    val state = TodoWidgetStateMapper.mapFromEntities(todos)
    assertEquals(2, state.activeCount)
    assertEquals("3", state.items.first().id)
    assertEquals("1", state.items[1].id)
  }

  @Test
  fun pomodoroWidgetStateStore_startPauseResetAndPersistence() {
    val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    val initial = PomodoroWidgetState(
      isRunning = false,
      phase = PomodoroWidgetPhase.FOCUS,
      remainingSeconds = 1500,
      focusMinutes = 25,
      breakMinutes = 5,
    )

    val started = PomodoroWidgetStateStore.start(initial, nowMs = 1_000_000L)
    assertTrue(started.isRunning)
    assertEquals(1_000_000L + 1_500_000L, started.targetEndEpochMs)
    assertEquals(1440, PomodoroWidgetStateStore.computeRemainingSeconds(started, nowMs = 1_060_000L))

    val paused = PomodoroWidgetStateStore.pause(started, nowMs = 1_060_000L)
    assertFalse(paused.isRunning)
    assertEquals(1440, paused.remainingSeconds)
    assertEquals("24:00", PomodoroWidgetStateStore.formatTimer(paused.remainingSeconds))

    PomodoroWidgetStateStore.save(ctx, paused)
    val loaded = PomodoroWidgetStateStore.load(ctx)
    assertEquals(1440, loaded.remainingSeconds)
    assertFalse(loaded.isRunning)

    val reset = PomodoroWidgetStateStore.reset(paused)
    assertFalse(reset.isRunning)
    assertEquals(1500, reset.remainingSeconds)
  }

  @Test
  fun networkWidgetStateProvider_mapsAndCachesSnapshot() {
    val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    val snap = NetworkWidgetStateProvider.mapSnapshot(
      hasNetwork = true,
      transports = "Wi-Fi + VPN",
      validated = true,
      localServerReachable = true,
      termuxInstalled = true,
      checkedAtMs = 123456L,
    )
    assertTrue(snap.isOnline)
    assertEquals("Wi-Fi + VPN", snap.transportLabel)
    assertTrue(snap.localServerReachable)

    NetworkWidgetStateProvider.saveCached(ctx, snap)
    val cached = NetworkWidgetStateProvider.loadCached(ctx)
    assertEquals(snap, cached)
  }
}
