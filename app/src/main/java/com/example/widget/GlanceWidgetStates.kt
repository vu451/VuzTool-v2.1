package com.example.widget

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.data.local.AppPreferences
import com.example.data.local.PersonalTodoEntity
import com.example.data.model.SyncStatus
import com.example.data.repo.VuzRepository
import com.example.tools.PrivilegeAndTermuxBridge
import com.example.tools.ReminderNotifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

// ==================== 1. TO-DO WIDGET STATE ====================

data class TodoWidgetItem(
  val id: String,
  val title: String,
  val completed: Boolean,
  val priority: String,
)

data class TodoWidgetState(
  val items: List<TodoWidgetItem>,
  val activeCount: Int,
  val isLocked: Boolean = false,
)

object TodoWidgetStateMapper {
  private fun priorityRank(priority: String): Int = when (priority.uppercase()) {
    "HIGH" -> 0
    "MEDIUM" -> 1
    else -> 2
  }

  fun mapFromEntities(
    todos: List<PersonalTodoEntity>,
    maxItems: Int = 5,
    appLockActive: Boolean = false,
  ): TodoWidgetState {
    if (appLockActive) {
      return TodoWidgetState(items = emptyList(), activeCount = 0, isLocked = true)
    }
    val active = todos
      .filter { !it.completed && it.syncStatus != SyncStatus.PENDING_DELETE.code }
      .sortedWith(
        compareBy<PersonalTodoEntity> { priorityRank(it.priority) }
          .thenBy { if (it.dueAt > 0L) it.dueAt else Long.MAX_VALUE }
          .thenByDescending { it.updatedAt }
      )
    return TodoWidgetState(
      items = active.take(maxItems).map {
        TodoWidgetItem(
          id = it.id,
          title = it.title,
          completed = it.completed,
          priority = it.priority,
        )
      },
      activeCount = active.size,
      isLocked = false,
    )
  }

  suspend fun loadState(context: Context): TodoWidgetState = withContext(Dispatchers.IO) {
    runCatching {
      if (AppPreferences(context).isAppLockActive()) {
        return@runCatching TodoWidgetState(items = emptyList(), activeCount = 0, isLocked = true)
      }
      val repo = VuzRepository.shared(context)
      val db = repo.db
      val todos = db.personalDao().getAllTodosOnce("guest")
      mapFromEntities(todos, appLockActive = false)
    }.getOrElse {
      TodoWidgetState(items = emptyList(), activeCount = 0, isLocked = false)
    }
  }

  suspend fun toggleTodoAndRefresh(context: Context, todoId: String): Boolean =
    withContext(Dispatchers.IO) {
      runCatching {
        if (AppPreferences(context).isAppLockActive()) {
          return@runCatching false
        }
        val repo = VuzRepository.shared(context)
        val dao = repo.db.personalDao()
        val todo = dao.findTodo(todoId) ?: return@runCatching false
        repo.personalRepo.toggleTodoCompleted(todo)
        if (!todo.completed) {
          ReminderNotifier.cancelTodoReminder(context, todo.id)
        }
        true
      }.getOrDefault(false)
    }
}

// ==================== 2. POMODORO WIDGET STATE ====================

enum class PomodoroWidgetPhase {
  FOCUS,
  BREAK,
}

data class PomodoroWidgetState(
  val isRunning: Boolean = false,
  val phase: PomodoroWidgetPhase = PomodoroWidgetPhase.FOCUS,
  val remainingSeconds: Int = 25 * 60,
  val focusMinutes: Int = 25,
  val breakMinutes: Int = 5,
  val targetEndEpochMs: Long = 0L,
  val label: String = "Deep Focus",
)

object PomodoroWidgetStateStore {
  private const val PREFS_NAME = "vuz_pomodoro_widget_prefs"
  private const val KEY_RUNNING = "running"
  private const val KEY_PHASE = "phase"
  private const val KEY_REMAINING_SEC = "remaining_sec"
  private const val KEY_FOCUS_MINS = "focus_mins"
  private const val KEY_BREAK_MINS = "break_mins"
  private const val KEY_TARGET_END_MS = "target_end_ms"
  private const val KEY_LABEL = "label"

  fun start(state: PomodoroWidgetState, nowMs: Long = System.currentTimeMillis()): PomodoroWidgetState {
    if (state.isRunning) return state
    val baseSec = state.remainingSeconds.coerceAtLeast(1)
    return state.copy(
      isRunning = true,
      remainingSeconds = baseSec,
      targetEndEpochMs = nowMs + baseSec * 1000L,
    )
  }

  fun pause(state: PomodoroWidgetState, nowMs: Long = System.currentTimeMillis()): PomodoroWidgetState {
    if (!state.isRunning) return state
    val rem = computeRemainingSeconds(state, nowMs)
    return state.copy(
      isRunning = false,
      remainingSeconds = rem,
      targetEndEpochMs = 0L,
    )
  }

  fun reset(state: PomodoroWidgetState): PomodoroWidgetState {
    val fullSec = (if (state.phase == PomodoroWidgetPhase.BREAK) state.breakMinutes else state.focusMinutes) * 60
    return state.copy(
      isRunning = false,
      remainingSeconds = fullSec,
      targetEndEpochMs = 0L,
    )
  }

  fun computeRemainingSeconds(state: PomodoroWidgetState, nowMs: Long = System.currentTimeMillis()): Int {
    if (!state.isRunning || state.targetEndEpochMs <= 0L) {
      return state.remainingSeconds.coerceAtLeast(0)
    }
    val diffMs = (state.targetEndEpochMs - nowMs).coerceAtLeast(0L)
    return ((diffMs + 999L) / 1000L).toInt()
  }

  fun formatTimer(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return "%02d:%02d".format(mins, secs)
  }

  fun load(context: Context): PomodoroWidgetState {
    val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val phase = runCatching {
      PomodoroWidgetPhase.valueOf(p.getString(KEY_PHASE, PomodoroWidgetPhase.FOCUS.name) ?: PomodoroWidgetPhase.FOCUS.name)
    }.getOrDefault(PomodoroWidgetPhase.FOCUS)
    return PomodoroWidgetState(
      isRunning = p.getBoolean(KEY_RUNNING, false),
      phase = phase,
      remainingSeconds = p.getInt(KEY_REMAINING_SEC, 25 * 60),
      focusMinutes = p.getInt(KEY_FOCUS_MINS, 25),
      breakMinutes = p.getInt(KEY_BREAK_MINS, 5),
      targetEndEpochMs = p.getLong(KEY_TARGET_END_MS, 0L),
      label = p.getString(KEY_LABEL, "Deep Focus").orEmpty().ifBlank { "Deep Focus" },
    )
  }

  fun save(context: Context, state: PomodoroWidgetState) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
      .putBoolean(KEY_RUNNING, state.isRunning)
      .putString(KEY_PHASE, state.phase.name)
      .putInt(KEY_REMAINING_SEC, state.remainingSeconds)
      .putInt(KEY_FOCUS_MINS, state.focusMinutes)
      .putInt(KEY_BREAK_MINS, state.breakMinutes)
      .putLong(KEY_TARGET_END_MS, state.targetEndEpochMs)
      .putString(KEY_LABEL, state.label)
      .apply()
  }
}

// ==================== 3. NETWORK STATUS WIDGET STATE ====================

data class NetworkWidgetState(
  val isOnline: Boolean = false,
  val transportLabel: String = "Offline",
  val validatedInternet: Boolean = false,
  val localServerReachable: Boolean = false,
  val termuxInstalled: Boolean = false,
  val checkedAtMs: Long = 0L,
)

object NetworkWidgetStateProvider {
  private const val PREFS_NAME = "vuz_network_widget_prefs"
  private val probeHttp: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(1200, TimeUnit.MILLISECONDS)
      .readTimeout(1200, TimeUnit.MILLISECONDS)
      .build()
  }

  fun mapSnapshot(
    hasNetwork: Boolean,
    transports: String,
    validated: Boolean,
    localServerReachable: Boolean,
    termuxInstalled: Boolean,
    checkedAtMs: Long,
  ): NetworkWidgetState = NetworkWidgetState(
    isOnline = hasNetwork,
    transportLabel = transports.ifBlank { if (hasNetwork) "Online" else "Offline" },
    validatedInternet = validated,
    localServerReachable = localServerReachable,
    termuxInstalled = termuxInstalled,
    checkedAtMs = checkedAtMs,
  )

  suspend fun probeCurrentState(context: Context): NetworkWidgetState = withContext(Dispatchers.IO) {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val net = cm?.activeNetwork
    val caps = net?.let { cm.getNetworkCapabilities(it) }
    val hasNetwork = net != null && caps != null
    val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    val transports = if (caps == null) {
      "Offline"
    } else {
      buildList {
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Cellular")
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
      }.ifEmpty { listOf("Connected") }.joinToString(" + ")
    }

    val termuxInstalled = runCatching {
      @Suppress("DEPRECATION")
      context.packageManager.getPackageInfo("com.termux", PackageManager.GET_META_DATA)
      true
    }.getOrDefault(false)

    val localServerReachable = runCatching {
      val req = Request.Builder()
        .url("${PrivilegeAndTermuxBridge.DEFAULT_LOCAL_SERVER_URL}/api/health")
        .get()
        .build()
      probeHttp.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    val state = mapSnapshot(
      hasNetwork = hasNetwork,
      transports = transports,
      validated = validated,
      localServerReachable = localServerReachable,
      termuxInstalled = termuxInstalled,
      checkedAtMs = System.currentTimeMillis(),
    )
    saveCached(context, state)
    state
  }

  fun loadCached(context: Context): NetworkWidgetState {
    val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return NetworkWidgetState(
      isOnline = p.getBoolean("online", false),
      transportLabel = p.getString("transport", "Offline").orEmpty().ifBlank { "Offline" },
      validatedInternet = p.getBoolean("validated", false),
      localServerReachable = p.getBoolean("bridge", false),
      termuxInstalled = p.getBoolean("termux", false),
      checkedAtMs = p.getLong("checked_at", 0L),
    )
  }

  fun saveCached(context: Context, state: NetworkWidgetState) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
      .putBoolean("online", state.isOnline)
      .putString("transport", state.transportLabel)
      .putBoolean("validated", state.validatedInternet)
      .putBoolean("bridge", state.localServerReachable)
      .putBoolean("termux", state.termuxInstalled)
      .putLong("checked_at", state.checkedAtMs)
      .apply()
  }
}
