package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.*
import com.example.data.model.*
import com.example.tools.ReminderNotifier
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

enum class PersonalTab { NOTES, TODOS, EXPENSES, UTILITIES }
enum class DailyUtilityTool { CALCULATOR, UNIT, TIMER, QR, CLIPBOARD, EVERYDAY, POMODORO, VAULT, DEV_WORKBENCH }

@Composable
fun PersonalScreen(
  language: AppLanguage,
  settings: SystemSettingsState,
  notes: List<PersonalNoteEntity>,
  conflictNotes: List<PersonalNoteEntity>,
  todos: List<PersonalTodoEntity>,
  expenses: List<PersonalExpenseEntity>,
  initialTab: PersonalTab = PersonalTab.NOTES,
  initialUtility: DailyUtilityTool = DailyUtilityTool.CALCULATOR,
  isProUser: Boolean = false,
  pomodoroSessions: List<PomodoroSessionEntity> = emptyList(),
  vaultEntries: List<VaultEntryEntity> = emptyList(),
  onSaveNote: (String?, String, String, NoteCategory, Boolean, Boolean) -> Unit,
  decodeNote: (PersonalNoteEntity) -> String,
  onToggleNotePin: (PersonalNoteEntity) -> Unit,
  onDeleteNote: (PersonalNoteEntity) -> Unit,
  onResolveConflict: (PersonalNoteEntity, Boolean) -> Unit,
  onSaveTodo: (String?, String, String, TodoPriority, Long, Long, String) -> Unit,
  onToggleTodoDone: (PersonalTodoEntity) -> Unit,
  onDeleteTodo: (PersonalTodoEntity) -> Unit,
  onSaveExpense: (String?, String, Long, ExpenseEntryType, ExpenseCategory, String, Long) -> Unit,
  onDeleteExpense: (PersonalExpenseEntity) -> Unit,
  onSetMonthlyBudget: (Long) -> Unit,
  onSaveClipboardSnippet: (String) -> Unit,
  onClearClipboardHistory: () -> Unit,
  onRecordPomodoro: (String, Int, Int) -> Unit = { _, _, _ -> },
  onSaveVaultEntry: (String?, String, String, String, String, String) -> Unit = { _, _, _, _, _, _ -> },
  decryptVaultSecret: (VaultEntryEntity) -> String = { "" },
  onDeleteVaultEntry: (String) -> Unit = {},
  onNavigateLicenses: () -> Unit = {},
  onShowBanner: (String) -> Unit = {},
) {
  var selectedTab by rememberSaveable(initialTab) { mutableStateOf(initialTab) }
  var selectedUtility by rememberSaveable(initialUtility) { mutableStateOf(initialUtility) }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
  ) {
    Spacer(Modifier.height(8.dp))
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
      val tabs = listOf(
        PersonalTab.NOTES to VuzStrings.t(language, "Ghi chú", "Notes"),
        PersonalTab.TODOS to VuzStrings.t(language, "Việc làm", "To-dos"),
        PersonalTab.EXPENSES to VuzStrings.t(language, "Chi tiêu", "Budget"),
        PersonalTab.UTILITIES to VuzStrings.t(language, "Tiện ích", "Tools"),
      )
      tabs.forEachIndexed { idx, (tab, label) ->
        SegmentedButton(
          selected = selectedTab == tab,
          onClick = { selectedTab = tab },
          shape = SegmentedButtonDefaults.itemShape(idx, tabs.size),
          label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
        )
      }
    }
    Spacer(Modifier.height(10.dp))

    AnimatedContent(
      targetState = selectedTab,
      transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
      label = "personal_tab_anim",
      modifier = Modifier.weight(1f).fillMaxWidth(),
    ) { tab ->
      when (tab) {
        PersonalTab.NOTES -> NotesAndVaultView(
          language = language,
          notes = notes,
          conflictNotes = conflictNotes,
          decodeNote = decodeNote,
          onSaveNote = onSaveNote,
          onTogglePin = onToggleNotePin,
          onDeleteNote = onDeleteNote,
          onResolveConflict = onResolveConflict,
        )
        PersonalTab.TODOS -> TodosAndCalendarView(
          language = language,
          todos = todos,
          onSaveTodo = onSaveTodo,
          onToggleDone = onToggleTodoDone,
          onDeleteTodo = onDeleteTodo,
        )
        PersonalTab.EXPENSES -> ExpensesAndBudgetView(
          language = language,
          expenses = expenses,
          monthlyBudgetVnd = settings.monthlyBudgetVnd,
          onSaveExpense = onSaveExpense,
          onDeleteExpense = onDeleteExpense,
          onSetBudget = onSetMonthlyBudget,
        )
        PersonalTab.UTILITIES -> LazyColumn(
          modifier = Modifier.fillMaxSize(),
          verticalArrangement = Arrangement.spacedBy(12.dp),
          contentPadding = PaddingValues(bottom = 16.dp),
        ) {
          item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              val utilList = listOf(
                DailyUtilityTool.POMODORO to "Pomodoro",
                DailyUtilityTool.VAULT to VuzStrings.t(language, "Két mật khẩu", "Password Vault"),
                DailyUtilityTool.DEV_WORKBENCH to "JSON / JWT",
                DailyUtilityTool.EVERYDAY to VuzStrings.t(language, "Đèn pin & Bill", "Torch & Bill"),
                DailyUtilityTool.CALCULATOR to VuzStrings.t(language, "Máy tính", "Calculator"),
                DailyUtilityTool.UNIT to VuzStrings.t(language, "Đổi đơn vị", "Units"),
                DailyUtilityTool.TIMER to VuzStrings.t(language, "Bấm giờ", "Timer"),
                DailyUtilityTool.QR to VuzStrings.t(language, "Mã QR", "QR Code"),
                DailyUtilityTool.CLIPBOARD to "Clipboard",
              )
              items(utilList) { (util, label) ->
                FilterChip(
                  selected = selectedUtility == util,
                  onClick = { selectedUtility = util },
                  label = { Text(label) },
                  modifier = Modifier.testTag("util_chip_${util.name.lowercase()}"),
                )
              }
            }
          }
          item {
            AnimatedContent(
              targetState = selectedUtility,
              transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
              label = "daily_util_anim",
            ) { util ->
              when (util) {
                DailyUtilityTool.POMODORO -> PomodoroUtilityCard(
                  language = language,
                  sessions = pomodoroSessions,
                  onCompleteSession = onRecordPomodoro,
                )
                DailyUtilityTool.VAULT -> PasswordVaultCard(
                  language = language,
                  entries = vaultEntries,
                  isProUser = isProUser,
                  decryptSecret = decryptVaultSecret,
                  onSaveEntry = onSaveVaultEntry,
                  onDeleteEntry = onDeleteVaultEntry,
                  onNavigateLicenses = onNavigateLicenses,
                  onShowBanner = onShowBanner,
                )
                DailyUtilityTool.DEV_WORKBENCH -> DevWorkbenchUtilityCard(
                  language = language,
                  onShowBanner = onShowBanner,
                )
                DailyUtilityTool.EVERYDAY -> com.example.tools.EverydayLifeUtilityCard(
                  language = language,
                  onShowBanner = onShowBanner,
                )
                DailyUtilityTool.CALCULATOR -> CalculatorUtilityCard(language)
                DailyUtilityTool.UNIT -> UnitConverterUtilityCard(language)
                DailyUtilityTool.TIMER -> TimerAndStopwatchCard(language)
                DailyUtilityTool.QR -> QrToolsCard(language, onSaveToClipboard = onSaveClipboardSnippet)
                DailyUtilityTool.CLIPBOARD -> ClipboardAndShareCard(
                  language = language,
                  clipboardHistoryRaw = settings.clipboardHistoryRaw,
                  onSaveSnippet = onSaveClipboardSnippet,
                  onClearHistory = onClearClipboardHistory,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun NotesAndVaultView(
  language: AppLanguage,
  notes: List<PersonalNoteEntity>,
  conflictNotes: List<PersonalNoteEntity>,
  decodeNote: (PersonalNoteEntity) -> String,
  onSaveNote: (String?, String, String, NoteCategory, Boolean, Boolean) -> Unit,
  onTogglePin: (PersonalNoteEntity) -> Unit,
  onDeleteNote: (PersonalNoteEntity) -> Unit,
  onResolveConflict: (PersonalNoteEntity, Boolean) -> Unit,
) {
  val context = LocalContext.current
  var query by rememberSaveable { mutableStateOf("") }
  var filterCategory by rememberSaveable { mutableStateOf<NoteCategory?>(null) }
  var editingNote by remember { mutableStateOf<PersonalNoteEntity?>(null) }
  var showEditor by rememberSaveable { mutableStateOf(false) }
  val revealedVaultIds = remember { mutableStateMapOf<String, Boolean>() }
  val dateFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

  val filtered = remember(notes, query, filterCategory) {
    notes.filter { n ->
      val catOk = filterCategory == null || n.category == filterCategory!!.code
      val q = query.trim().lowercase()
      val qOk = q.isBlank() || n.title.lowercase().contains(q) || (!n.encrypted && n.content.lowercase().contains(q))
      catOk && qOk
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = { Text(VuzStrings.t(language, "Tìm ghi chú...", "Search notes...")) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        singleLine = true,
        modifier = Modifier.weight(1f),
      )
      Button(
        onClick = { editingNote = null; showEditor = true },
        modifier = Modifier.heightIn(min = 52.dp).testTag("add_note_button"),
      ) {
        Icon(Icons.Filled.Add, contentDescription = null)
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Mới", "New"))
      }
    }

    Spacer(Modifier.height(8.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      item {
        FilterChip(
          selected = filterCategory == null,
          onClick = { filterCategory = null },
          label = { Text(VuzStrings.t(language, "Tất cả", "All")) },
        )
      }
      items(NoteCategory.entries) { cat ->
        FilterChip(
          selected = filterCategory == cat,
          onClick = { filterCategory = cat },
          label = { Text(if (language == AppLanguage.VI) cat.labelVi else cat.labelEn) },
        )
      }
    }

    Spacer(Modifier.height(8.dp))
    LazyColumn(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      contentPadding = PaddingValues(bottom = 16.dp),
    ) {
      if (conflictNotes.isNotEmpty()) {
        items(conflictNotes, key = { "conflict_${it.id}" }) { cn ->
          CyberCard(accentColor = AmberWarning) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Icon(Icons.Filled.Warning, contentDescription = null, tint = AmberWarning)
              Text(
                VuzStrings.t(language, "Xung đột đồng bộ: ${cn.title}", "Sync Conflict: ${cn.title}"),
                style = MaterialTheme.typography.titleSmall,
                color = AmberWarning,
              )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                onClick = { onResolveConflict(cn, true) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
              ) {
                Text(VuzStrings.t(language, "Giữ bản máy", "Keep Mine"), maxLines = 1)
              }
              OutlinedButton(
                onClick = { onResolveConflict(cn, false) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
              ) {
                Text(VuzStrings.t(language, "Giữ bản Cloud", "Keep Cloud"), maxLines = 1)
              }
            }
          }
        }
      }

      if (filtered.isEmpty()) {
        item {
          CyberCard {
            Text(
              text = VuzStrings.t(language, "Chưa có ghi chú. Nhấn '+ Mới' để thêm.", "No notes yet. Tap '+ New' to add."),
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondary,
            )
          }
        }
      } else {
        items(filtered, key = { it.id }) { note ->
          val isRevealed = revealedVaultIds[note.id] == true
          val bodyText = if (!note.encrypted || isRevealed) decodeNote(note) else "••••••••••••••••••••"
          CyberCard(
            modifier = Modifier.animateItem(),
            accentColor = when {
              note.encrypted -> ElectricPurple
              note.pinned -> NeonCyan
              else -> SurfaceBorder
            },
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                if (note.pinned) {
                  Icon(Icons.Filled.PushPin, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(16.dp))
                }
                if (note.encrypted) {
                  Icon(Icons.Filled.Lock, contentDescription = null, tint = ElectricPurple, modifier = Modifier.size(16.dp))
                }
                Text(
                  text = note.title,
                  style = MaterialTheme.typography.titleMedium,
                  color = TextPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              NeonBadge(
                text = note.syncStatus.replace("LOCAL_ONLY", "LOCAL").replace("PENDING_UPSERT", "PENDING"),
                color = if (note.syncStatus == SyncStatus.SYNCED.code) EmeraldSuccess else NeonCyan,
              )
            }
            Spacer(Modifier.height(6.dp))
            Text(
              text = bodyText,
              style = MaterialTheme.typography.bodySmall,
              color = if (note.encrypted && !isRevealed) TextMuted else TextSecondary,
              maxLines = 5,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(dateFmt.format(Date(note.updatedAt)), style = MaterialTheme.typography.labelSmall, color = TextMuted)
              Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (note.encrypted) {
                  IconButton(onClick = { revealedVaultIds[note.id] = !isRevealed }, modifier = Modifier.size(48.dp)) {
                    Icon(
                      if (isRevealed) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                      contentDescription = "Reveal vault note",
                      tint = ElectricPurple,
                    )
                  }
                }
                IconButton(onClick = { onTogglePin(note) }, modifier = Modifier.size(48.dp)) {
                  Icon(Icons.Filled.PushPin, contentDescription = "Pin note", tint = if (note.pinned) NeonCyan else TextMuted)
                }
                IconButton(
                  onClick = {
                    val text = decodeNote(note)
                    val send = Intent(Intent.ACTION_SEND).apply {
                      type = "text/plain"
                      putExtra(Intent.EXTRA_TEXT, "${note.title}\n\n$text")
                    }
                    context.startActivity(Intent.createChooser(send, "Share Note"))
                  },
                  modifier = Modifier.size(48.dp),
                ) {
                  Icon(Icons.Filled.Share, contentDescription = "Share note", tint = TextSecondary)
                }
                IconButton(onClick = { editingNote = note; showEditor = true }, modifier = Modifier.size(48.dp)) {
                  Icon(Icons.Filled.Edit, contentDescription = "Edit note", tint = NeonCyan)
                }
                IconButton(onClick = { onDeleteNote(note) }, modifier = Modifier.size(48.dp)) {
                  Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete note", tint = RoseDanger)
                }
              }
            }
          }
        }
      }
    }
  }

  if (showEditor) {
    var title by remember(editingNote) { mutableStateOf(editingNote?.title ?: "") }
    var content by remember(editingNote) {
      mutableStateOf(editingNote?.let { decodeNote(it) } ?: "")
    }
    var category by remember(editingNote) {
      mutableStateOf(editingNote?.let { NoteCategory.fromCode(it.category) } ?: NoteCategory.GENERAL)
    }
    var pinned by remember(editingNote) { mutableStateOf(editingNote?.pinned ?: false) }
    var encrypted by remember(editingNote) { mutableStateOf(editingNote?.encrypted ?: false) }

    AlertDialog(
      onDismissRequest = { showEditor = false },
      containerColor = SurfaceDark,
      title = {
        Text(
          if (editingNote == null) VuzStrings.t(language, "Tạo ghi chú mới", "New Note")
          else VuzStrings.t(language, "Chỉnh sửa ghi chú", "Edit Note"),
          color = TextPrimary,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text(VuzStrings.t(language, "Tiêu đề", "Title")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("note_title_input"),
          )
          OutlinedTextField(
            value = content,
            onValueChange = { content = it },
            label = { Text(VuzStrings.t(language, "Nội dung", "Content")) },
            minLines = 4,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth().testTag("note_content_input"),
          )
          LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(NoteCategory.entries) { cat ->
              FilterChip(
                selected = category == cat,
                onClick = { category = cat },
                label = { Text(if (language == AppLanguage.VI) cat.labelVi else cat.labelEn) },
              )
            }
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = pinned, onCheckedChange = { pinned = it })
            Text(VuzStrings.t(language, "Ghim lên đầu", "Pin to top"), color = TextPrimary)
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = encrypted, onCheckedChange = { encrypted = it })
            Text(VuzStrings.t(language, "Mã hóa AES-GCM (Kho bảo mật)", "AES-GCM Encrypt (Vault)"), color = ElectricPurple)
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            onSaveNote(editingNote?.id, title, content, category, pinned, encrypted)
            showEditor = false
          },
          modifier = Modifier.testTag("save_note_button"),
        ) {
          Text(VuzStrings.t(language, "Lưu", "Save"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showEditor = false }) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}

@Composable
private fun TodosAndCalendarView(
  language: AppLanguage,
  todos: List<PersonalTodoEntity>,
  onSaveTodo: (String?, String, String, TodoPriority, Long, Long, String) -> Unit,
  onToggleDone: (PersonalTodoEntity) -> Unit,
  onDeleteTodo: (PersonalTodoEntity) -> Unit,
) {
  val context = LocalContext.current
  var showAdd by rememberSaveable { mutableStateOf(false) }
  var showCalendar by rememberSaveable { mutableStateOf(true) }
  var dateFilter by rememberSaveable { mutableIntStateOf(0) } // 0=All, 1=Today, 2=Upcoming
  var calMonthOffset by rememberSaveable { mutableIntStateOf(0) }
  var selectedDayMillis by rememberSaveable { mutableStateOf<Long?>(null) }
  val dateFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

  val displayCal = remember(calMonthOffset) {
    Calendar.getInstance().apply {
      set(Calendar.DAY_OF_MONTH, 1)
      add(Calendar.MONTH, calMonthOffset)
    }
  }
  val monthTitle = remember(calMonthOffset, language) {
    SimpleDateFormat("MM / yyyy", Locale.getDefault()).format(displayCal.time)
  }

  val daysWithTodos = remember(todos, calMonthOffset) {
    val yr = displayCal.get(Calendar.YEAR)
    val mo = displayCal.get(Calendar.MONTH)
    todos.filter { it.dueAt > 0L && !it.completed }.mapNotNull { t ->
      val c = Calendar.getInstance().apply { timeInMillis = t.dueAt }
      if (c.get(Calendar.YEAR) == yr && c.get(Calendar.MONTH) == mo) c.get(Calendar.DAY_OF_MONTH) else null
    }.toSet()
  }

  val filtered = remember(todos, dateFilter, selectedDayMillis) {
    val now = System.currentTimeMillis()
    val endOfToday = Calendar.getInstance().apply {
      set(Calendar.HOUR_OF_DAY, 23)
      set(Calendar.MINUTE, 59)
      set(Calendar.SECOND, 59)
    }.timeInMillis
    val base = when (dateFilter) {
      1 -> todos.filter { it.dueAt in 1L..endOfToday }
      2 -> todos.filter { it.dueAt > endOfToday && it.dueAt <= now + 7L * 86_400_000L }
      else -> todos
    }
    val sel = selectedDayMillis
    if (sel == null) base else base.filter { t ->
      if (t.dueAt <= 0L) false else {
        val c1 = Calendar.getInstance().apply { timeInMillis = t.dueAt }
        val c2 = Calendar.getInstance().apply { timeInMillis = sel }
        c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) && c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
      }
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = dateFilter == 0 && selectedDayMillis == null, onClick = { dateFilter = 0; selectedDayMillis = null }, label = { Text(VuzStrings.t(language, "Tất cả", "All")) })
        FilterChip(selected = dateFilter == 1 && selectedDayMillis == null, onClick = { dateFilter = 1; selectedDayMillis = null }, label = { Text(VuzStrings.t(language, "Hôm nay", "Today")) })
        FilterChip(selected = showCalendar, onClick = { showCalendar = !showCalendar }, label = { Text(VuzStrings.t(language, "Lịch", "Cal")) })
      }
      Button(
        onClick = { showAdd = true },
        modifier = Modifier.heightIn(min = 48.dp).testTag("add_todo_button"),
      ) {
        Icon(Icons.Filled.AddTask, contentDescription = null)
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Thêm", "Add"))
      }
    }
    Spacer(Modifier.height(8.dp))

    LazyColumn(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(8.dp),
      contentPadding = PaddingValues(bottom = 16.dp),
    ) {
      if (showCalendar) {
        item {
          CyberCard(accentColor = ElectricPurple) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              IconButton(onClick = { calMonthOffset-- }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous month", tint = NeonCyan)
              }
              Text(
                text = VuzStrings.t(language, "Tháng $monthTitle", "Month $monthTitle"),
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
              )
              IconButton(onClick = { calMonthOffset++ }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.ChevronRight, contentDescription = "Next month", tint = NeonCyan)
              }
            }
            val firstDow = (displayCal.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Monday = 0
            val maxDays = displayCal.getActualMaximum(Calendar.DAY_OF_MONTH)
            val totalCells = firstDow + maxDays
            val weeks = (totalCells + 6) / 7
            Row(Modifier.fillMaxWidth()) {
              listOf("T2", "T3", "T4", "T5", "T6", "T7", "CN").forEach { dow ->
                Text(dow, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = TextMuted)
              }
            }
            Spacer(Modifier.height(4.dp))
            for (w in 0 until weeks) {
              Row(Modifier.fillMaxWidth()) {
                for (d in 0 until 7) {
                  val cell = w * 7 + d - firstDow + 1
                  if (cell in 1..maxDays) {
                    val dayMs = (displayCal.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, cell) }.timeInMillis
                    val hasTask = cell in daysWithTodos
                    val isSel = selectedDayMillis?.let { s ->
                      val cs = Calendar.getInstance().apply { timeInMillis = s }
                      cs.get(Calendar.YEAR) == displayCal.get(Calendar.YEAR) &&
                        cs.get(Calendar.MONTH) == displayCal.get(Calendar.MONTH) &&
                        cs.get(Calendar.DAY_OF_MONTH) == cell
                    } ?: false
                    Column(
                      modifier = Modifier
                        .weight(1f)
                        .clickable {
                          selectedDayMillis = if (isSel) null else dayMs
                        }
                        .padding(vertical = 4.dp),
                      horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                      Text(
                        text = "$cell",
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                          isSel -> NeonCyan
                          hasTask -> ElectricPurple
                          else -> TextPrimary
                        },
                        fontWeight = if (isSel || hasTask) FontWeight.Bold else FontWeight.Normal,
                      )
                      if (hasTask || isSel) {
                        Box(
                          modifier = Modifier
                            .size(5.dp)
                            .background(if (isSel) NeonCyan else ElectricPurple, RoundedCornerShape(3.dp)),
                        )
                      }
                    }
                  } else {
                    Spacer(Modifier.weight(1f))
                  }
                }
              }
            }
          }
        }
      }

      if (filtered.isEmpty()) {
        item {
          CyberCard {
            Text(
              VuzStrings.t(language, "Chưa có việc cần làm.", "No tasks yet."),
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondary,
            )
          }
        }
      } else {
        items(filtered, key = { it.id }) { t ->
          val pri = TodoPriority.fromCode(t.priority)
          val priColor = when (pri) {
            TodoPriority.HIGH -> RoseDanger
            TodoPriority.MEDIUM -> AmberWarning
            TodoPriority.LOW -> NeonCyan
          }
          CyberCard(
            modifier = Modifier.animateItem(),
            accentColor = if (t.completed) SurfaceBorder else priColor.copy(alpha = 0.5f),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Checkbox(checked = t.completed, onCheckedChange = { onToggleDone(t) })
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = t.title,
                  style = MaterialTheme.typography.titleMedium,
                  color = if (t.completed) TextMuted else TextPrimary,
                  textDecoration = if (t.completed) TextDecoration.LineThrough else TextDecoration.None,
                )
                if (t.note.isNotBlank()) {
                  Text(t.note, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 2)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                  NeonBadge(text = if (language == AppLanguage.VI) pri.labelVi else pri.labelEn, color = priColor)
                  if (t.dueAt > 0L) {
                    Text(
                      text = "📅 ${dateFmt.format(Date(t.dueAt))}",
                      style = MaterialTheme.typography.labelSmall,
                      color = NeonCyan,
                    )
                  }
                }
              }
              IconButton(
                onClick = {
                  ReminderNotifier.postLocalAlert(
                    context = context,
                    id = t.id.hashCode(),
                    title = VuzStrings.t(language, "Nhắc việc Vuz Tool", "Vuz Tool Reminder"),
                    body = t.title,
                  )
                },
                modifier = Modifier.size(48.dp),
              ) {
                Icon(Icons.Filled.NotificationsActive, contentDescription = "Send reminder notification", tint = NeonCyan)
              }
              IconButton(onClick = { onDeleteTodo(t) }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete todo", tint = RoseDanger)
              }
            }
          }
        }
      }
    }
  }

  if (showAdd) {
    var title by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf(TodoPriority.MEDIUM) }
    var dueHoursOffset by remember { mutableIntStateOf(3) } // 0=none, 3=+3h, 24=tomorrow, 72=3 days

    AlertDialog(
      onDismissRequest = { showAdd = false },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Thêm việc cần làm & Lịch", "New To-do & Schedule"), color = TextPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text(VuzStrings.t(language, "Tên công việc", "Task Title")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("todo_title_input"),
          )
          OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text(VuzStrings.t(language, "Ghi chú thêm", "Notes")) },
            maxLines = 3,
            modifier = Modifier.fillMaxWidth(),
          )
          Text(VuzStrings.t(language, "Mức ưu tiên", "Priority"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TodoPriority.entries.forEach { p ->
              FilterChip(
                selected = priority == p,
                onClick = { priority = p },
                label = { Text(if (language == AppLanguage.VI) p.labelVi else p.labelEn) },
              )
            }
          }
          Text(VuzStrings.t(language, "Hạn hoàn thành", "Due Schedule"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val offsets = listOf(
              0 to VuzStrings.t(language, "Không hẹn", "No due date"),
              3 to "+3h",
              24 to VuzStrings.t(language, "Ngày mai", "Tomorrow"),
              72 to VuzStrings.t(language, "3 ngày", "3 Days"),
            )
            items(offsets) { (h, label) ->
              FilterChip(selected = dueHoursOffset == h, onClick = { dueHoursOffset = h }, label = { Text(label) })
            }
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            val due = if (dueHoursOffset > 0) System.currentTimeMillis() + dueHoursOffset * 3_600_000L else 0L
            onSaveTodo(null, title, note, priority, due, due, "PERSONAL")
            showAdd = false
          },
          modifier = Modifier.testTag("save_todo_button"),
        ) {
          Text(VuzStrings.t(language, "Lưu", "Save"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showAdd = false }) { Text(VuzStrings.t(language, "Hủy", "Cancel")) }
      },
    )
  }
}

@Composable
private fun ExpensesAndBudgetView(
  language: AppLanguage,
  expenses: List<PersonalExpenseEntity>,
  monthlyBudgetVnd: Long,
  onSaveExpense: (String?, String, Long, ExpenseEntryType, ExpenseCategory, String, Long) -> Unit,
  onDeleteExpense: (PersonalExpenseEntity) -> Unit,
  onSetBudget: (Long) -> Unit,
) {
  val fmt = remember { NumberFormat.getNumberInstance(Locale.US) }
  var showAdd by remember { mutableStateOf(false) }
  var showBudgetDialog by remember { mutableStateOf(false) }

  val totalExpense = expenses.filter { it.entryType == ExpenseEntryType.EXPENSE.code }.sumOf { it.amountVnd }
  val totalIncome = expenses.filter { it.entryType == ExpenseEntryType.INCOME.code }.sumOf { it.amountVnd }
  val budgetRatio = if (monthlyBudgetVnd > 0L) (totalExpense.toFloat() / monthlyBudgetVnd.toFloat()).coerceIn(0f, 1f) else 0f
  val animatedBudgetRatio by animateFloatAsState(
    targetValue = budgetRatio,
    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    label = "budget_ratio_anim",
  )

  val byCategory = remember(expenses) {
    ExpenseCategory.entries.map { cat ->
      val sum = expenses.filter { it.entryType == ExpenseEntryType.EXPENSE.code && it.category == cat.code }.sumOf { it.amountVnd }
      (if (language == AppLanguage.VI) cat.labelVi else cat.labelEn) to sum
    }.filter { it.second > 0L }.sortedByDescending { it.second }.take(5)
  }

  Column(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      contentPadding = PaddingValues(bottom = 16.dp),
    ) {
      item {
        CyberCard(accentColor = SurfaceBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(VuzStrings.t(language, "Ngân sách tháng", "Monthly Budget"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              TextButton(onClick = { showBudgetDialog = true }) {
                Text(VuzStrings.t(language, "Hạn mức", "Limit"), color = NeonCyan)
              }
              Button(
                onClick = { showAdd = true },
                modifier = Modifier.heightIn(min = 48.dp).testTag("add_expense_button"),
              ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(VuzStrings.t(language, "Ghi", "Add"))
              }
            }
          }
          Spacer(Modifier.height(6.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(modifier = Modifier.weight(1f)) {
              Text(VuzStrings.t(language, "Đã chi", "Spent"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
              Text("${fmt.format(totalExpense)} đ", style = MaterialTheme.typography.titleLarge, color = RoseDanger, fontWeight = FontWeight.Bold)
            }
            Column(modifier = Modifier.weight(1f)) {
              Text(VuzStrings.t(language, "Thu nhập", "Income"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
              Text("${fmt.format(totalIncome)} đ", style = MaterialTheme.typography.titleLarge, color = EmeraldSuccess, fontWeight = FontWeight.Bold)
            }
          }
          Spacer(Modifier.height(8.dp))
          LinearProgressIndicator(
            progress = { animatedBudgetRatio },
            modifier = Modifier.fillMaxWidth(),
            color = if (totalExpense > monthlyBudgetVnd) RoseDanger else NeonCyan,
            trackColor = SurfaceBorder,
          )
          Spacer(Modifier.height(4.dp))
          Text(
            text = "${VuzStrings.t(language, "Hạn mức", "Limit")}: ${fmt.format(monthlyBudgetVnd)} đ (${(budgetRatio * 100).toInt()}%)",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
        }
      }

      if (byCategory.isNotEmpty()) {
        item {
          CyberCard(accentColor = SurfaceBorder) {
            Text(VuzStrings.t(language, "Theo nhóm", "Breakdown"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Spacer(Modifier.height(10.dp))
            val maxAmt = (byCategory.maxOfOrNull { it.second } ?: 1L).coerceAtLeast(1L)
            byCategory.forEach { (label, amt) ->
              val targetRatio = (amt.toFloat() / maxAmt.toFloat()).coerceIn(0.05f, 1f)
              val barRatio by animateFloatAsState(targetValue = targetRatio, animationSpec = tween(400), label = "bar_$label")
              Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.width(92.dp), maxLines = 1)
                Canvas(modifier = Modifier.weight(1f).height(12.dp)) {
                  drawRoundRect(
                    color = ElectricPurple,
                    topLeft = Offset.Zero,
                    size = Size(size.width * barRatio, size.height),
                    cornerRadius = CornerRadius(6f, 6f),
                  )
                }
                Spacer(Modifier.width(8.dp))
                Text("${fmt.format(amt)}đ", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
              }
            }
          }
        }
      }

      if (expenses.isEmpty()) {
        item {
          CyberCard {
            Text(
              VuzStrings.t(language, "Chưa có khoản thu/chi.", "No transactions yet."),
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondary,
            )
          }
        }
      } else {
        items(expenses, key = { it.id }) { e ->
          val isIncome = e.entryType == ExpenseEntryType.INCOME.code
          val cat = ExpenseCategory.fromCode(e.category)
          CyberCard(
            modifier = Modifier.animateItem(),
            accentColor = if (isIncome) EmeraldSuccess.copy(alpha = 0.45f) else SurfaceBorder,
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(e.title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  NeonBadge(text = if (language == AppLanguage.VI) cat.labelVi else cat.labelEn, color = if (isIncome) EmeraldSuccess else ElectricPurple)
                  if (e.note.isNotBlank()) {
                    Text(e.note, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1)
                  }
                }
              }
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                  text = "${if (isIncome) "+" else "-"}${fmt.format(e.amountVnd)}đ",
                  style = MaterialTheme.typography.titleMedium,
                  color = if (isIncome) EmeraldSuccess else RoseDanger,
                  fontWeight = FontWeight.Bold,
                )
                IconButton(onClick = { onDeleteExpense(e) }, modifier = Modifier.size(48.dp)) {
                  Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete expense", tint = RoseDanger)
                }
              }
            }
          }
        }
      }
    }
  }

  if (showAdd) {
    var title by remember { mutableStateOf("") }
    var amountRaw by remember { mutableStateOf("") }
    var entryType by remember { mutableStateOf(ExpenseEntryType.EXPENSE) }
    var category by remember { mutableStateOf(ExpenseCategory.FOOD) }
    var note by remember { mutableStateOf("") }

    AlertDialog(
      onDismissRequest = { showAdd = false },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Ghi chép Thu / Chi", "Log Expense / Income"), color = TextPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExpenseEntryType.entries.forEach { t ->
              FilterChip(
                selected = entryType == t,
                onClick = { entryType = t },
                label = { Text(if (language == AppLanguage.VI) t.labelVi else t.labelEn) },
              )
            }
          }
          OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text(VuzStrings.t(language, "Khoản mục", "Description")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("expense_title_input"),
          )
          OutlinedTextField(
            value = amountRaw,
            onValueChange = { amountRaw = it.filter { ch -> ch.isDigit() } },
            label = { Text(VuzStrings.t(language, "Số tiền (VNĐ)", "Amount (VND)")) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("expense_amount_input"),
          )
          LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(ExpenseCategory.entries) { c ->
              FilterChip(
                selected = category == c,
                onClick = { category = c },
                label = { Text(if (language == AppLanguage.VI) c.labelVi else c.labelEn) },
              )
            }
          }
          OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text(VuzStrings.t(language, "Ghi chú", "Note")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            val amt = amountRaw.toLongOrNull() ?: 0L
            if (amt > 0L) {
              onSaveExpense(null, title, amt, entryType, category, note, System.currentTimeMillis())
              showAdd = false
            }
          },
          modifier = Modifier.testTag("save_expense_button"),
        ) {
          Text(VuzStrings.t(language, "Lưu", "Save"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showAdd = false }) { Text(VuzStrings.t(language, "Hủy", "Cancel")) }
      },
    )
  }

  if (showBudgetDialog) {
    var budgetRaw by remember(monthlyBudgetVnd) { mutableStateOf(monthlyBudgetVnd.toString()) }
    AlertDialog(
      onDismissRequest = { showBudgetDialog = false },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Hạn mức chi tiêu tháng", "Monthly Budget Limit"), color = TextPrimary) },
      text = {
        OutlinedTextField(
          value = budgetRaw,
          onValueChange = { budgetRaw = it.filter { ch -> ch.isDigit() } },
          label = { Text("VNĐ") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        Button(onClick = {
          onSetBudget(budgetRaw.toLongOrNull() ?: monthlyBudgetVnd)
          showBudgetDialog = false
        }) {
          Text(VuzStrings.t(language, "Cập nhật", "Update"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showBudgetDialog = false }) { Text(VuzStrings.t(language, "Đóng", "Close")) }
      },
    )
  }
}
