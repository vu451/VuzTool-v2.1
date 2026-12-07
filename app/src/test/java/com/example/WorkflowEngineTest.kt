package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.VuzDatabase
import com.example.data.local.WorkflowRecipeEntity
import com.example.data.model.ToolExecutionResult
import com.example.tools.WorkflowApprovalNotifier
import com.example.tools.WorkflowCodec
import com.example.tools.WorkflowEngine
import com.example.tools.WorkflowStep
import com.example.tools.WorkflowTrigger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkflowEngineTest {

  private lateinit var db: VuzDatabase

  @Before
  fun setUp() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    db = Room.inMemoryDatabaseBuilder(ctx, VuzDatabase::class.java)
      .allowMainThreadQueries()
      .build()
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun multiStepChaining_passesPreviousOutputForward() = runBlocking {
    val notifications = mutableListOf<String>()
    val capturedParams = mutableListOf<Pair<String, Map<String, String>>>()

    val engine = WorkflowEngine(
      db = db,
      approvalNotifier = WorkflowApprovalNotifier { runId, _, toolId, _ ->
        notifications.add("$runId:$toolId")
      },
      toolRunner = { toolId, params ->
        capturedParams.add(toolId to params)
        when (toolId) {
          "net_public_ip" -> ToolExecutionResult(toolId, true, "OK", rawOutput = "203.0.113.42")
          "sec_hash_gen" -> ToolExecutionResult(toolId, true, "Hashed", rawOutput = "sha256(${params["input"]})")
          else -> ToolExecutionResult(toolId, false, "Unknown")
        }
      },
    )

    val recipe = WorkflowRecipeEntity(
      id = "wf_chain_1",
      ownerKey = "alice",
      name = "IP then Hash",
      triggerType = WorkflowTrigger.SCHEDULED.code,
      intervalMinutes = 30,
      stepsJson = WorkflowCodec.encodeSteps(
        listOf(
          WorkflowStep(id = "s1", toolId = "net_public_ip", outputKey = "ip"),
          WorkflowStep(id = "s2", toolId = "sec_hash_gen", params = mapOf("input" to "{{prev.output}}"), outputKey = "hash"),
        )
      ),
    )
    db.workflowDao().upsertRecipe(recipe)

    val run = engine.executeRecipe(recipe, triggerSource = "SCHEDULED", isBackground = true, actor = "workmanager")

    assertEquals("COMPLETED", run.status)
    assertEquals(2, capturedParams.size)
    assertEquals("203.0.113.42", capturedParams[1].second["input"])
    assertTrue(notifications.isEmpty())
    val outputs = WorkflowCodec.decodeOutputs(run.contextOutputsJson)
    assertEquals("sha256(203.0.113.42)", outputs["hash"])
  }

  @Test
  fun t2StepInBackground_suspendsAndEmitsApprovalNotificationInsteadOfExecuting() = runBlocking {
    val notifications = mutableListOf<Triple<String, String, String>>()
    var executedT2 = false

    val engine = WorkflowEngine(
      db = db,
      approvalNotifier = WorkflowApprovalNotifier { runId, recipeName, toolId, _ ->
        notifications.add(Triple(runId, recipeName, toolId))
      },
      toolRunner = { toolId, _ ->
        if (toolId == "unknown_high_risk_tool") {
          executedT2 = true
        }
        ToolExecutionResult(toolId, true, "OK", rawOutput = "step0_ok")
      },
    )

    // Step 0 is T0 (net_public_ip), Step 1 is T2+ (unknown_high_risk_tool or HIGH risk tool)
    val recipe = WorkflowRecipeEntity(
      id = "wf_t2_gate",
      ownerKey = "alice",
      name = "T2 Gate Recipe",
      triggerType = WorkflowTrigger.CHARGING.code,
      stepsJson = WorkflowCodec.encodeSteps(
        listOf(
          WorkflowStep(id = "s0", toolId = "net_public_ip", outputKey = "s0"),
          WorkflowStep(id = "s1", toolId = "unknown_high_risk_tool", params = mapOf("command" to "pkg update"), outputKey = "s1"),
        )
      ),
    )
    db.workflowDao().upsertRecipe(recipe)

    val run = engine.executeRecipe(recipe, triggerSource = "CHARGING", isBackground = true, actor = "workmanager")

    assertEquals("SUSPENDED_APPROVAL", run.status)
    assertEquals(1, run.currentStepIndex)
    assertEquals("unknown_high_risk_tool", run.pendingStepToolId)
    assertFalse("T2+ step must NOT auto-execute in background", executedT2)
    assertEquals(1, notifications.size)
    assertEquals("unknown_high_risk_tool", notifications[0].third)

    // Verify pending approvals query and audit log
    val pending = db.workflowDao().observePendingApprovals().first()
    assertEquals(1, pending.size)
    assertEquals(run.id, pending[0].id)

    // Now approve & resume in foreground
    val resumed = engine.approveAndResume(run.id, actor = "alice")
    assertNotNull(resumed)
    assertEquals("COMPLETED", resumed!!.status)
    assertTrue("T2+ step should execute after explicit user approval", executedT2)
  }
}
