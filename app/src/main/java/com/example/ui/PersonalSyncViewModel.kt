package com.example.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.*
import com.example.data.model.*
import com.example.data.remote.*
import com.example.data.repo.SyncRunSummary
import com.example.data.repo.VuzRepository
import com.example.tools.CacheCleanupInfo
import com.example.tools.OnlineSpeedAndWebTools
import com.example.tools.ReminderNotifier
import com.example.tools.SpeedTestResult
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class PersonalSyncViewModel @JvmOverloads constructor(
  application: Application,
) : AndroidViewModel(application) {
  private val repo = VuzRepository.shared(application)
  private val personalRepo = repo.personalRepo
  private val firebaseAuth: FirebaseAuth? = runCatching {
    FirebaseApp.getInstance()
    Firebase.auth
  }.getOrNull()

  private val _firebaseUser = MutableStateFlow(firebaseAuth?.currentUser)
  val firebaseUser: StateFlow<FirebaseUser?> = _firebaseUser.asStateFlow()

  private val _localSessionUsername = MutableStateFlow<String?>(null)
  private val _ownerKey = MutableStateFlow(computeOwnerKey(firebaseAuth?.currentUser, null))
  val ownerKey: StateFlow<String> = _ownerKey.asStateFlow()

  private val authListener = FirebaseAuth.AuthStateListener { auth ->
    _firebaseUser.value = auth.currentUser
    _ownerKey.value = computeOwnerKey(auth.currentUser, _localSessionUsername.value)
  }

  val networkStatus: StateFlow<NetworkStatus> = personalRepo.connectivity.observe()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), personalRepo.connectivity.currentStatus())

  val settings: StateFlow<SystemSettingsState> = repo.prefs.settingsFlow
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SystemSettingsState())

  @OptIn(ExperimentalCoroutinesApi::class)
  val notes: StateFlow<List<PersonalNoteEntity>> = _ownerKey
    .flatMapLatest { key -> personalRepo.observeNotes(key) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  @OptIn(ExperimentalCoroutinesApi::class)
  val todos: StateFlow<List<PersonalTodoEntity>> = _ownerKey
    .flatMapLatest { key -> personalRepo.observeTodos(key) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  @OptIn(ExperimentalCoroutinesApi::class)
  val expenses: StateFlow<List<PersonalExpenseEntity>> = _ownerKey
    .flatMapLatest { key -> personalRepo.observeExpenses(key) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val pendingSyncCount: StateFlow<Int> = combine(notes, todos, expenses) { n, t, e ->
    n.count { it.syncStatus == SyncStatus.PENDING_UPSERT.code || it.syncStatus == SyncStatus.PENDING_DELETE.code } +
      t.count { it.syncStatus == SyncStatus.PENDING_UPSERT.code || it.syncStatus == SyncStatus.PENDING_DELETE.code } +
      e.count { it.syncStatus == SyncStatus.PENDING_UPSERT.code || it.syncStatus == SyncStatus.PENDING_DELETE.code }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

  val conflictNotes: StateFlow<List<PersonalNoteEntity>> = notes
    .map { list -> list.filter { it.syncStatus == SyncStatus.CONFLICT.code } }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  private val _isSyncing = MutableStateFlow(false)
  val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

  private val _lastSyncSummary = MutableStateFlow<SyncRunSummary?>(null)
  val lastSyncSummary: StateFlow<SyncRunSummary?> = _lastSyncSummary.asStateFlow()

  private val _speedTestRunning = MutableStateFlow(false)
  val speedTestRunning: StateFlow<Boolean> = _speedTestRunning.asStateFlow()

  private val _speedTestResult = MutableStateFlow<SpeedTestResult?>(null)
  val speedTestResult: StateFlow<SpeedTestResult?> = _speedTestResult.asStateFlow()

  private val _cacheInfo = MutableStateFlow(OnlineSpeedAndWebTools.inspectAppCache(application))
  val cacheInfo: StateFlow<CacheCleanupInfo> = _cacheInfo.asStateFlow()

  private val _messageBanner = MutableStateFlow<String?>(null)
  val messageBanner: StateFlow<String?> = _messageBanner.asStateFlow()

  private val _googleAuthInProgress = MutableStateFlow(false)
  val googleAuthInProgress: StateFlow<Boolean> = _googleAuthInProgress.asStateFlow()

  private val _googleAuthStatus = MutableStateFlow<String?>(null)
  val googleAuthStatus: StateFlow<String?> = _googleAuthStatus.asStateFlow()

  init {
    firebaseAuth?.addAuthStateListener(authListener)
    viewModelScope.launch {
      combine(firebaseUser, networkStatus, settings) { user, net, cfg ->
        Triple(user, net, cfg)
      }.collect { (user, net, cfg) ->
        if (user != null && net.isOnline && cfg.autoSyncEnabled && (!cfg.dataSaverMode || !net.isMetered)) {
          val pending = pendingSyncCount.value
          if (pending > 0 || cfg.lastCloudSyncAt == 0L) {
            triggerSync(silent = true)
          }
        }
      }
    }
  }

  override fun onCleared() {
    super.onCleared()
    firebaseAuth?.removeAuthStateListener(authListener)
  }

  fun bindLocalUsername(username: String?) {
    _localSessionUsername.value = username
    _ownerKey.value = computeOwnerKey(_firebaseUser.value, username)
  }

  fun clearMessage() { _messageBanner.value = null }
  fun clearGoogleAuthStatus() { _googleAuthStatus.value = null }

  fun decodeNote(note: PersonalNoteEntity): String = personalRepo.decodeNoteContent(note)

  fun saveNote(
    existingId: String?,
    title: String,
    content: String,
    category: NoteCategory,
    pinned: Boolean,
    encrypted: Boolean,
  ) {
    viewModelScope.launch {
      personalRepo.saveNote(_ownerKey.value, existingId, title, content, category, pinned, encrypted)
      _messageBanner.value = if (encrypted) "Đã lưu & mã hóa AES-GCM ghi chú." else "Đã lưu ghi chú."
      autoSyncIfAllowed()
    }
  }

  fun toggleNotePin(note: PersonalNoteEntity) {
    viewModelScope.launch {
      personalRepo.toggleNotePinned(note)
      autoSyncIfAllowed()
    }
  }

  fun deleteNote(note: PersonalNoteEntity) {
    viewModelScope.launch {
      personalRepo.deleteNote(note)
      autoSyncIfAllowed()
    }
  }

  fun resolveNoteConflict(note: PersonalNoteEntity, keepLocal: Boolean) {
    val user = _firebaseUser.value ?: return
    viewModelScope.launch {
      personalRepo.resolveNoteConflict(user.uid, note, keepLocal)
      _messageBanner.value = if (keepLocal) "Đã giữ bản cục bộ và đồng bộ." else "Đã áp dụng bản từ đám mây."
    }
  }

  fun saveTodo(
    existingId: String?,
    title: String,
    note: String,
    priority: TodoPriority,
    dueAt: Long,
    reminderAt: Long,
    category: String,
  ) {
    viewModelScope.launch {
      val saved = personalRepo.saveTodo(_ownerKey.value, existingId, title, note, priority, dueAt, reminderAt, category)
      if (saved.reminderAt > System.currentTimeMillis() && !saved.completed) {
        ReminderNotifier.scheduleTodoReminder(getApplication(), saved.id, saved.title, saved.reminderAt)
      } else {
        ReminderNotifier.cancelTodoReminder(getApplication(), saved.id)
      }
      _messageBanner.value = if (saved.reminderAt > System.currentTimeMillis()) {
        "Đã lưu công việc & đặt hẹn nhắc offline."
      } else {
        "Đã lưu công việc."
      }
      autoSyncIfAllowed()
    }
  }

  fun toggleTodoDone(todo: PersonalTodoEntity) {
    viewModelScope.launch {
      personalRepo.toggleTodoCompleted(todo)
      if (!todo.completed) {
        ReminderNotifier.cancelTodoReminder(getApplication(), todo.id)
      }
      autoSyncIfAllowed()
    }
  }

  fun deleteTodo(todo: PersonalTodoEntity) {
    viewModelScope.launch {
      ReminderNotifier.cancelTodoReminder(getApplication(), todo.id)
      personalRepo.deleteTodo(todo)
      autoSyncIfAllowed()
    }
  }

  fun saveExpense(
    existingId: String?,
    title: String,
    amountVnd: Long,
    entryType: ExpenseEntryType,
    category: ExpenseCategory,
    note: String,
    occurredAt: Long = System.currentTimeMillis(),
  ) {
    viewModelScope.launch {
      personalRepo.saveExpense(_ownerKey.value, existingId, title, amountVnd, entryType, category, note, occurredAt)
      _messageBanner.value = "Đã lưu giao dịch."
      autoSyncIfAllowed()
    }
  }

  fun deleteExpense(expense: PersonalExpenseEntity) {
    viewModelScope.launch {
      personalRepo.deleteExpense(expense)
      autoSyncIfAllowed()
    }
  }

  fun triggerSync(silent: Boolean = false) {
    val user = _firebaseUser.value
    if (user == null) {
      if (!silent) _messageBanner.value = "Đăng nhập Google để đồng bộ dữ liệu lên Firebase."
      return
    }
    if (!networkStatus.value.isOnline) {
      if (!silent) _messageBanner.value = "Đang ngoại tuyến — thay đổi được lưu cục bộ an toàn."
      return
    }
    if (_isSyncing.value) return
    viewModelScope.launch {
      _isSyncing.value = true
      val res = personalRepo.syncNow(user)
      _lastSyncSummary.value = res
      _isSyncing.value = false
      if (!silent || !res.success) {
        _messageBanner.value = res.message
      }
    }
  }

  private fun autoSyncIfAllowed() {
    val user = _firebaseUser.value ?: return
    val net = networkStatus.value
    val cfg = settings.value
    if (net.isOnline && cfg.autoSyncEnabled && (!cfg.dataSaverMode || !net.isMetered)) {
      triggerSync(silent = true)
    }
  }

  fun setDataSaverMode(enabled: Boolean) {
    viewModelScope.launch { repo.prefs.setDataSaverMode(enabled) }
  }

  fun setAutoSyncEnabled(enabled: Boolean) {
    viewModelScope.launch { repo.prefs.setAutoSyncEnabled(enabled) }
  }

  fun setMonthlyBudget(amountVnd: Long) {
    viewModelScope.launch { repo.prefs.setMonthlyBudgetVnd(amountVnd) }
  }

  fun togglePinnedTool(toolId: String) {
    viewModelScope.launch {
      val cur = settings.value.pinnedToolIdsCsv.split(",").filter { it.isNotBlank() }.toMutableList()
      if (toolId in cur) cur.remove(toolId) else cur.add(0, toolId)
      repo.prefs.setPinnedToolIds(cur)
    }
  }

  fun saveClipboardSnippet(text: String) {
    viewModelScope.launch {
      repo.prefs.appendClipboardHistory(text)
      _messageBanner.value = "Đã lưu vào lịch sử clipboard."
    }
  }

  fun clearClipboardHistory() {
    viewModelScope.launch {
      repo.prefs.clearClipboardHistory()
      _messageBanner.value = "Đã xóa lịch sử clipboard."
    }
  }

  fun runSpeedTest() {
    if (!networkStatus.value.isOnline) {
      _messageBanner.value = "Cần kết nối Internet để đo tốc độ mạng."
      return
    }
    if (_speedTestRunning.value) return
    viewModelScope.launch(Dispatchers.IO) {
      _speedTestRunning.value = true
      val res = OnlineSpeedAndWebTools.runDownloadSpeedTest()
      _speedTestResult.value = res
      _speedTestRunning.value = false
    }
  }

  fun refreshCacheInfo() {
    _cacheInfo.value = OnlineSpeedAndWebTools.inspectAppCache(getApplication())
  }

  fun clearAppCache() {
    viewModelScope.launch(Dispatchers.IO) {
      val after = OnlineSpeedAndWebTools.clearAppCache(getApplication())
      _cacheInfo.value = after
      _messageBanner.value = "Đã dọn bộ nhớ đệm ứng dụng."
    }
  }

  fun exportPersonalDataToUri(uri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      val json = personalRepo.exportPersonalJson(_ownerKey.value)
      OnlineSpeedAndWebTools.writeTextExportToUri(getApplication(), uri, json).fold(
        onSuccess = { _messageBanner.value = "Đã xuất dữ liệu cá nhân thành công." },
        onFailure = { _messageBanner.value = "Lỗi xuất tệp: ${it.message}" },
      )
    }
  }

  fun exportPersonalJsonText(onReady: (String) -> Unit) {
    viewModelScope.launch {
      onReady(personalRepo.exportPersonalJson(_ownerKey.value))
    }
  }

  fun deleteAllPersonalData() {
    viewModelScope.launch {
      personalRepo.deleteAllPersonalData(_ownerKey.value, _firebaseUser.value).fold(
        onSuccess = { _messageBanner.value = "Đã xóa toàn bộ ghi chú, công việc và chi tiêu cá nhân." },
        onFailure = { _messageBanner.value = "Đã xóa dữ liệu cục bộ; lỗi xóa đám mây: ${it.message}" },
      )
    }
  }

  fun deleteAccountAndAllData(
    context: Context,
    localSession: AuthSessionState?,
    onDeleted: () -> Unit = {},
  ) {
    viewModelScope.launch {
      val currentFbUser = _firebaseUser.value
      val currentOwner = _ownerKey.value
      val result = repo.deleteAccountAndAllData(currentOwner, localSession, currentFbUser)
      GoogleAuthHelper.signOut(context, viewModelScope) {
        _firebaseUser.value = null
        _localSessionUsername.value = null
        _ownerKey.value = "guest"
        _lastSyncSummary.value = null
        _messageBanner.value = result.getOrElse { it.message ?: "Đã xóa dữ liệu." }
        onDeleted()
      }
    }
  }

  fun signInWithGoogle(
    activityContext: Context,
    useOneTapFallback: Boolean = false,
    onSuccess: () -> Unit = {},
  ) {
    if (_googleAuthInProgress.value) return
    viewModelScope.launch {
      _googleAuthInProgress.value = true
      _googleAuthStatus.value = null
      GoogleAuthHelper.signInInteractive(activityContext, useOneTapFallback = useOneTapFallback).fold(
        onSuccess = { user ->
          _googleAuthInProgress.value = false
          _googleAuthStatus.value = null
          repo.prefs.setGuestOfflineActive(false)
          _firebaseUser.value = user
          _ownerKey.value = computeOwnerKey(user, _localSessionUsername.value)
          triggerSync(silent = false)
          onSuccess()
        },
        onFailure = { err ->
          _googleAuthInProgress.value = false
          val msg = if (err is CancelledAuthException) {
            val detail = err.detail?.takeIf { it.isNotBlank() } ?: "Cửa sổ Google tự đóng"
            val shaLine = err.apkSha1?.let { "\nSHA-1 APK: $it" } ?: ""
            "Google Sign-In chưa hoàn tất ($detail).$shaLine"
          } else {
            err.localizedMessage ?: "Đăng nhập Google thất bại."
          }
          _googleAuthStatus.value = msg
        },
      )
    }
  }

  fun signInWithEmail(email: String, password: String) {
    if (_googleAuthInProgress.value) return
    viewModelScope.launch {
      _googleAuthInProgress.value = true
      _googleAuthStatus.value = null
      GoogleAuthHelper.signInWithEmail(email, password).fold(
        onSuccess = { user ->
          _googleAuthInProgress.value = false
          repo.prefs.setGuestOfflineActive(false)
          _firebaseUser.value = user
          _ownerKey.value = computeOwnerKey(user, _localSessionUsername.value)
          triggerSync(silent = false)
        },
        onFailure = { err ->
          _googleAuthInProgress.value = false
          _googleAuthStatus.value = err.localizedMessage ?: "Đăng nhập Email thất bại."
        },
      )
    }
  }

  fun registerWithEmail(email: String, password: String) {
    if (_googleAuthInProgress.value) return
    viewModelScope.launch {
      _googleAuthInProgress.value = true
      _googleAuthStatus.value = null
      GoogleAuthHelper.registerWithEmail(email, password).fold(
        onSuccess = { user ->
          _googleAuthInProgress.value = false
          repo.prefs.setGuestOfflineActive(false)
          _firebaseUser.value = user
          _ownerKey.value = computeOwnerKey(user, _localSessionUsername.value)
          _messageBanner.value = "Đã tạo tài khoản Cloud Sync thành công."
          triggerSync(silent = false)
        },
        onFailure = { err ->
          _googleAuthInProgress.value = false
          _googleAuthStatus.value = err.localizedMessage ?: "Đăng ký Email thất bại."
        },
      )
    }
  }

  fun signOutGoogle(context: Context, onComplete: () -> Unit = {}) {
    GoogleAuthHelper.signOut(context, viewModelScope) {
      _firebaseUser.value = null
      _ownerKey.value = computeOwnerKey(null, _localSessionUsername.value)
      onComplete()
    }
  }

  private fun computeOwnerKey(user: FirebaseUser?, localUsername: String?): String = when {
    user != null -> "cloud:${user.uid}"
    !localUsername.isNullOrBlank() -> "local:$localUsername"
    else -> "guest"
  }
}
