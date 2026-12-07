package com.example

import com.example.data.local.AppMode
import com.example.data.local.PersonalNoteEntity
import com.example.data.local.WorkflowRecipeEntity
import com.example.data.model.AppLanguage
import com.example.tools.ToolDefinitions
import com.example.ui.components.CommandPaletteActions
import com.example.ui.components.CommandPaletteEngine
import com.example.ui.components.CommandPaletteKind
import com.example.ui.components.CommandPaletteTarget
import org.junit.Assert.*
import org.junit.Test

class CommandPaletteTest {

  private val sampleWorkflows = listOf(
    WorkflowRecipeEntity(
      id = "wf_1",
      ownerKey = "guest",
      name = "Daily DNS Audit",
      description = "Check DNS and latency",
      triggerType = "MANUAL",
    ),
  )

  private val sampleNotes = listOf(
    PersonalNoteEntity(
      id = "n_1",
      ownerKey = "guest",
      title = "Production SSH Notes",
      content = "Port 2222",
    ),
  )

  @Test
  fun buildIndex_includesActionsToolsWorkflowsAndNotes() {
    val items = CommandPaletteEngine.buildIndex(
      language = AppLanguage.EN,
      appMode = AppMode.DEVELOPER,
      tools = ToolDefinitions.allTools,
      workflows = sampleWorkflows,
      notes = sampleNotes,
    )

    assertTrue(items.any { it.kind == CommandPaletteKind.ACTION })
    assertTrue(items.any { it.kind == CommandPaletteKind.TOOL })
    assertTrue(items.any { it.kind == CommandPaletteKind.WORKFLOW && it.title == "Daily DNS Audit" })
    assertTrue(items.any { it.kind == CommandPaletteKind.NOTE && it.title == "Production SSH Notes" })
  }

  @Test
  fun search_supportsFuzzyAndDiacriticFoldedVietnameseQueries() {
    val items = CommandPaletteEngine.buildIndex(
      language = AppLanguage.VI,
      appMode = AppMode.NORMAL,
      tools = ToolDefinitions.allTools,
      workflows = sampleWorkflows,
      notes = sampleNotes,
    )

    // Diacritic-folded search for "Tao Ghi chu"
    val noteResults = CommandPaletteEngine.search(items, "tao ghi chu")
    assertTrue(noteResults.isNotEmpty())
    assertEquals(
      CommandPaletteTarget.QuickAction(CommandPaletteActions.NEW_NOTE),
      noteResults.first().target,
    )

    // Fuzzy subsequence search for "scnscr" -> Scan Secrets / Secret Scanner
    val secretResults = CommandPaletteEngine.search(items, "scnscr")
    assertTrue(secretResults.any {
      it.target == CommandPaletteTarget.QuickAction(CommandPaletteActions.SCAN_SECRETS) ||
        it.target == CommandPaletteTarget.OpenTool("sec_secret_scanner")
    })
  }

  @Test
  fun search_filtersByKindAndDispatchesWorkflow() {
    val items = CommandPaletteEngine.buildIndex(
      language = AppLanguage.EN,
      appMode = AppMode.NORMAL,
      tools = ToolDefinitions.allTools,
      workflows = sampleWorkflows,
      notes = sampleNotes,
    )

    val wfResults = CommandPaletteEngine.search(items, "dns", kindFilter = CommandPaletteKind.WORKFLOW)
    assertEquals(1, wfResults.size)
    assertEquals(CommandPaletteTarget.RunWorkflow("wf_1"), wfResults.first().target)
  }
}
