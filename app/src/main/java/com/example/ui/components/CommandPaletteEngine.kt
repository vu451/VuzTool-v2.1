package com.example.ui.components

import com.example.data.local.AppMode
import com.example.data.local.PersonalNoteEntity
import com.example.data.local.WorkflowRecipeEntity
import com.example.data.model.AppLanguage
import com.example.data.model.ToolDefinition
import com.example.tools.ToolDefinitions
import com.example.ui.theme.VuzStrings
import java.text.Normalizer

enum class CommandPaletteKind(val priority: Int) {
  ACTION(0),
  TOOL(1),
  WORKFLOW(2),
  NOTE(3),
}

sealed interface CommandPaletteTarget {
  data class OpenTool(val toolId: String) : CommandPaletteTarget
  data class RunWorkflow(val recipeId: String) : CommandPaletteTarget
  data class OpenNote(val noteId: String) : CommandPaletteTarget
  data class QuickAction(val actionId: String) : CommandPaletteTarget
}

data class CommandPaletteItem(
  val id: String,
  val kind: CommandPaletteKind,
  val title: String,
  val subtitle: String,
  val keywords: String,
  val target: CommandPaletteTarget,
)

object CommandPaletteActions {
  const val NEW_NOTE = "new_note"
  const val SCAN_SECRETS = "scan_secrets"
  const val E2E_BACKUP = "e2e_backup"
  const val AGENT_MODE = "agent_mode"
  const val NEW_TODO = "new_todo"
  const val POMODORO = "pomodoro"
  const val NETWORK_DOCTOR = "network_doctor"
  const val OPEN_STORE = "open_store"
  const val OPEN_SETUP = "open_setup"
  const val OPEN_SHADOW_HUB = "open_shadow_hub"
  const val OPEN_MOD_HUB = "open_mod_hub"
  const val OPEN_VM_PANEL = "open_vm_panel"
  const val OPEN_GET_KEY = "open_get_key"
}

object CommandPaletteEngine {
  private val combiningMarks = Regex("\\p{InCombiningDiacriticalMarks}+")

  fun buildIndex(
    language: AppLanguage,
    appMode: AppMode,
    tools: List<ToolDefinition> = ToolDefinitions.allTools,
    workflows: List<WorkflowRecipeEntity> = emptyList(),
    notes: List<PersonalNoteEntity> = emptyList(),
  ): List<CommandPaletteItem> {
    val items = mutableListOf<CommandPaletteItem>()

    // 1. Quick Actions
    items += listOf(
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.NEW_NOTE}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Tạo Ghi chú mới", "New Note"),
        subtitle = VuzStrings.t(language, "Mở nhanh Ghi chú cá nhân", "Open Personal Notes"),
        keywords = "note ghi chu new create",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.NEW_NOTE),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.SCAN_SECRETS}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Quét Bí mật & API Key", "Scan Secrets"),
        subtitle = VuzStrings.t(language, "Kiểm tra lộ khóa API / Token / PEM", "Detect exposed API keys, tokens, PEM"),
        keywords = "secret scanner api key token password leak",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.SCAN_SECRETS),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.E2E_BACKUP}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Sao lưu E2E Mã hóa", "E2E Backup"),
        subtitle = VuzStrings.t(language, "Xuất / Nhập bản sao lưu AES-256-GCM", "Export / Import AES-256-GCM backup"),
        keywords = "backup restore e2e encrypt export",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.E2E_BACKUP),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.AGENT_MODE}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Chế độ Agent Mode", "Agent Mode"),
        subtitle = VuzStrings.t(language, "Mở AI Hub với lập kế hoạch từng bước", "Open AI Hub step-by-step agent"),
        keywords = "ai agent chat assistant copilot",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.AGENT_MODE),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.NEW_TODO}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Việc cần làm (To-do)", "To-do Tasks"),
        subtitle = VuzStrings.t(language, "Quản lý công việc & nhắc hẹn", "Manage tasks & reminders"),
        keywords = "todo task reminder viec lam",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.NEW_TODO),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.POMODORO}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Đồng hồ Pomodoro", "Pomodoro Timer"),
        subtitle = VuzStrings.t(language, "Bắt đầu phiên tập trung 25/5", "Start 25/5 focus timer"),
        keywords = "pomodoro timer focus break tap trung",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.POMODORO),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.NETWORK_DOCTOR}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Chẩn đoán Mạng (Network Doctor)", "Network Doctor"),
        subtitle = VuzStrings.t(language, "Kiểm tra DNS, độ trễ & kết nối", "Check DNS, latency & connectivity"),
        keywords = "network doctor dns ping speed internet",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.NETWORK_DOCTOR),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.OPEN_STORE}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Kho gói & Plugin (.vuzpkg)", "Package Store & Mod Hub"),
        subtitle = VuzStrings.t(language, "Cài plugin Ed25519, .vuzpkg, theme & Mod Hub", "Install Ed25519 plugins, .vuzpkg, themes & Mod Hub"),
        keywords = "store kho goi vuzpkg plugin mod hub theme",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.OPEN_STORE),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.OPEN_SETUP}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Trung tâm Cài đặt nhanh 1 chạm", "One-Tap Setup Center"),
        subtitle = VuzStrings.t(language, "Termux S1-S7, pin nền, Shizuku & chẩn đoán AI", "Termux S1-S7, battery exemption, Shizuku & AI diagnostics"),
        keywords = "setup center termux s1 s7 shizuku battery cai dat nhanh",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.OPEN_SETUP),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.OPEN_SHADOW_HUB}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Shadow Hub — Bot & DNS INI", "Shadow Hub — Bot & DNS INI"),
        subtitle = VuzStrings.t(language, "Cấu hình INI, kiểm tra @keystore:, Diff, Hoàn tác & Dry-Run", "Edit INI rules, @keystore: checks, Diff, Undo & Dry-Run"),
        keywords = "shadow hub ini dns block bot rule dry run",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.OPEN_SHADOW_HUB),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.OPEN_MOD_HUB}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Mod Hub (Giao diện / HUD / Macro)", "Mod Hub (Theme / HUD / Macro)"),
        subtitle = VuzStrings.t(language, "Gói mod cosmetic & QoL an toàn qua sandbox", "Safe cosmetic & QoL mods via sandbox"),
        keywords = "mod hub game mods theme hud macro save tool cosmetic",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.OPEN_MOD_HUB),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.OPEN_VM_PANEL}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "VM Panel (Máy ảo Termux:X11)", "VM Panel (Termux:X11 Workspace)"),
        subtitle = VuzStrings.t(language, "Quản lý phiên desktop ảo, ước tính RAM/CPU & khởi chạy nhanh", "Manage virtual desktop sessions, RAM/CPU budgets & quick launch"),
        keywords = "vm panel may ao virtual workspace termux x11 xfce lxqt",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.OPEN_VM_PANEL),
      ),
      CommandPaletteItem(
        id = "act_${CommandPaletteActions.OPEN_GET_KEY}",
        kind = CommandPaletteKind.ACTION,
        title = VuzStrings.t(language, "Get Key 24h (Link4m)", "Get 24h Key (Link4m)"),
        subtitle = VuzStrings.t(language, "Mở trang lấy Key 24h miễn phí hoặc nhập mã kích hoạt", "Open 24h free key page or enter activation key"),
        keywords = "get key 24h link4m key kich hoat pro license",
        target = CommandPaletteTarget.QuickAction(CommandPaletteActions.OPEN_GET_KEY),
      ),
    )

    // 2. All Tool Registry tools
    tools.forEach { t ->
      val title = if (language == AppLanguage.VI) t.nameVi else t.nameEn
      val desc = if (language == AppLanguage.VI) t.descriptionVi else t.descriptionEn
      val catLabel = if (language == AppLanguage.VI) t.category.labelVi else t.category.labelEn
      items += CommandPaletteItem(
        id = "tool_${t.id}",
        kind = CommandPaletteKind.TOOL,
        title = title,
        subtitle = "$catLabel • $desc",
        keywords = "${t.id} ${t.nameVi} ${t.nameEn} ${t.category.name}",
        target = CommandPaletteTarget.OpenTool(t.id),
      )
    }

    // 3. Workflows / Recipes
    workflows.forEach { wf ->
      items += CommandPaletteItem(
        id = "wf_${wf.id}",
        kind = CommandPaletteKind.WORKFLOW,
        title = wf.name,
        subtitle = wf.description.ifBlank { "${wf.triggerType} • ${wf.lastStatus}" },
        keywords = "workflow recipe ${wf.name} ${wf.triggerType}",
        target = CommandPaletteTarget.RunWorkflow(wf.id),
      )
    }

    // 4. Recent Notes (top 15)
    notes.take(15).forEach { note ->
      items += CommandPaletteItem(
        id = "note_${note.id}",
        kind = CommandPaletteKind.NOTE,
        title = note.title,
        subtitle = if (note.encrypted) "AES-256-GCM • ${note.category}" else note.category,
        keywords = "note ghi chu ${note.title} ${note.category}",
        target = CommandPaletteTarget.OpenNote(note.id),
      )
    }

    return items
  }

  fun search(
    items: List<CommandPaletteItem>,
    query: String,
    kindFilter: CommandPaletteKind? = null,
    limit: Int = 30,
  ): List<CommandPaletteItem> {
    val filtered = if (kindFilter == null) items else items.filter { it.kind == kindFilter }
    val normQuery = normalize(query)
    if (normQuery.isBlank()) {
      return filtered.take(limit)
    }

    return filtered
      .mapNotNull { item ->
        val score = scoreItem(item, normQuery)
        if (score > 0) item to score else null
      }
      .sortedWith(
        compareByDescending<Pair<CommandPaletteItem, Int>> { it.second }
          .thenBy { it.first.kind.priority }
          .thenBy { it.first.title.lowercase() }
      )
      .take(limit)
      .map { it.first }
  }

  internal fun scoreItem(item: CommandPaletteItem, normQuery: String): Int {
    val title = normalize(item.title)
    val subtitle = normalize(item.subtitle)
    val keywords = normalize(item.keywords)

    var score = 0
    when {
      title == normQuery -> score += 200
      title.startsWith(normQuery) -> score += 140
      title.contains(normQuery) -> score += 100
    }
    if (keywords.contains(normQuery)) score += 60
    if (subtitle.contains(normQuery)) score += 45

    if (score == 0) {
      val fuzzyTitle = fuzzySubsequenceScore(title, normQuery)
      val fuzzyKeys = fuzzySubsequenceScore(keywords, normQuery)
      score = maxOf(fuzzyTitle, fuzzyKeys)
    }
    return score
  }

  internal fun fuzzySubsequenceScore(haystack: String, needle: String): Int {
    if (needle.isEmpty()) return 1
    if (haystack.length < needle.length) return 0
    var hi = 0
    var ni = 0
    var consecutive = 0
    var bonus = 0
    while (hi < haystack.length && ni < needle.length) {
      if (haystack[hi] == needle[ni]) {
        ni++
        consecutive++
        bonus += consecutive * 3
      } else {
        consecutive = 0
      }
      hi++
    }
    return if (ni == needle.length) 20 + bonus else 0
  }

  internal fun normalize(raw: String): String {
    if (raw.isBlank()) return ""
    val replaced = raw.lowercase().replace('đ', 'd')
    val decomposed = Normalizer.normalize(replaced, Normalizer.Form.NFD)
    return combiningMarks.replace(decomposed, "").trim()
  }
}
