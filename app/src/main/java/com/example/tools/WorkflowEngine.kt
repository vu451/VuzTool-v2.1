package com.example.tools

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.AuditLogEntity
import com.example.data.local.VuzDatabase
import com.example.data.local.WorkflowRecipeEntity
import com.example.data.local.WorkflowRunEntity
import com.example.data.model.RiskLevel
import com.example.data.model.ToolExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class WorkflowTrigger(val code: String, val labelVi: String, val labelEn: String) {
  MANUAL("MANUAL", "Thủ công", "Manual"),
  SCHEDULED("SCHEDULED", "Theo lịch", "Scheduled"),
  CHARGING("CHARGING", "Khi cắm sạc", "When Charging"),
  WIFI_CHANGE("WIFI_CHANGE", "Khi đổi Wi-Fi", "On Wi-Fi Change"),
  APP_LAUNCH("APP_LAUNCH", "Khi mở ứng dụng", "On App Launch");

  companion object {
    fun fromCode(code: String?): WorkflowTrigger =
      entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: MANUAL
  }
}

data class WorkflowStep(
  val id: String = UUID.randomUUID().toString().take(8),
  val toolId: String,
  val params: Map<String, String> = emptyMap(),
  val outputKey: String = "step",
)

data class WorkflowRecipe(
  val id: String,
  val ownerKey: String,
  val name: String,
  val description: String,
  val trigger: WorkflowTrigger,
  val intervalMinutes: Int,
  val steps: List<WorkflowStep>,
  val isEnabled: Boolean,
  val lastRunAt: Long = 0L,
  val lastStatus: String = "IDLE",
)

data class WorkflowStepLog(
  val stepIndex: Int,
  val toolId: String,
  val status: String,
  val tier: PolicyTier,
  val summary: String,
  val outputPreview: String = "",
)

fun interface WorkflowApprovalNotifier {
  fun notifyApprovalRequired(runId: String, recipeName: String, toolId: String, reason: String)
}

object WorkflowCodec {
  fun encodeSteps(steps: List<WorkflowStep>): String {
    val arr = JSONArray()
    steps.forEach { s ->
      arr.put(
        JSONObject().apply {
          put("id", s.id)
          put("toolId", s.toolId)
          put("outputKey", s.outputKey)
          put("params", JSONObject().apply {
            s.params.forEach { (k, v) -> put(k, v) }
          })
        }
      )
    }
    return arr.toString()
  }

  fun decodeSteps(stepsJson: String): List<WorkflowStep> {
    if (stepsJson.isBlank()) return emptyList()
    val arr = runCatching { JSONArray(stepsJson) }.getOrNull() ?: return emptyList()
    return buildList {
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val toolId = obj.optString("toolId", "").trim()
        if (toolId.isBlank()) continue
        val paramsObj = obj.optJSONObject("params")
        val params = buildMap {
          if (paramsObj != null) {
            val keys = paramsObj.keys()
            while (keys.hasNext()) {
              val k = keys.next()
              put(k, paramsObj.optString(k, ""))
            }
          }
        }
        add(
          WorkflowStep(
            id = obj.optString("id", "s_$i"),
            toolId = toolId,
            params = params,
            outputKey = obj.optString("outputKey", "step_$i").ifBlank { "step_$i" },
          )
        )
      }
    }
  }

  fun encodeOutputs(outputs: Map<String, String>): String {
    val obj = JSONObject()
    outputs.forEach { (k, v) -> obj.put(k, v) }
    return obj.toString()
  }

  fun decodeOutputs(json: String): MutableMap<String, String> {
    val map = mutableMapOf<String, String>()
    val obj = runCatching { JSONObject(json) }.getOrNull() ?: return map
    val keys = obj.keys()
    while (keys.hasNext()) {
      val k = keys.next()
      map[k] = obj.optString(k, "")
    }
    return map
  }

  fun encodeLogs(logs: List<WorkflowStepLog>): String {
    val arr = JSONArray()
    logs.forEach { l ->
      arr.put(
        JSONObject().apply {
          put("stepIndex", l.stepIndex)
          put("toolId", l.toolId)
          put("status", l.status)
          put("tier", l.tier.name)
          put("summary", l.summary)
          put("outputPreview", l.outputPreview)
        }
      )
    }
    return arr.toString()
  }

  fun decodeLogs(json: String): List<WorkflowStepLog> {
    val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
    return buildList {
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val tier = runCatching { PolicyTier.valueOf(o.optString("tier", PolicyTier.T0_READ_ONLY.name)) }
          .getOrDefault(PolicyTier.T0_READ_ONLY)
        add(
          WorkflowStepLog(
            stepIndex = o.optInt("stepIndex", i),
            toolId = o.optString("toolId", ""),
            status = o.optString("status", ""),
            tier = tier,
            summary = o.optString("summary", ""),
            outputPreview = o.optString("outputPreview", ""),
          )
        )
      }
    }
  }
}

class AndroidWorkflowApprovalNotifier(private val context: Context) : WorkflowApprovalNotifier {
  companion object {
    const val CHANNEL_ID = "vuz_workflow_approvals"
    const val EXTRA_WORKFLOW_RUN_ID = "extra_workflow_run_id"
  }

  @SuppressLint("MissingPermission")
  override fun notifyApprovalRequired(runId: String, recipeName: String, toolId: String, reason: String) {
    if (!ReminderNotifier.hasNotificationPermission(context)) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      if (nm.getNotificationChannel(CHANNEL_ID) == null) {
        nm.createNotificationChannel(
          NotificationChannel(
            CHANNEL_ID,
            "Workflow Security Approvals",
            NotificationManager.IMPORTANCE_HIGH,
          )
        )
      }
    }
    val intent = Intent(context, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
      putExtra(EXTRA_WORKFLOW_RUN_ID, runId)
    }
    val pi = PendingIntent.getActivity(
      context,
      runId.hashCode(),
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val notif = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle("Approval Required: $recipeName")
      .setContentText("Step '$toolId' requires user confirmation ($reason)")
      .setStyle(NotificationCompat.BigTextStyle().bigText("Workflow '$recipeName' paused at '$toolId': $reason. Tap to review and approve or reject."))
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setContentIntent(pi)
      .setAutoCancel(true)
      .build()
    try {
      NotificationManagerCompat.from(context).notify(runId.hashCode(), notif)
    } catch (e: SecurityException) {
      com.example.security.VuzLogger.w("WorkflowEngine", "POST_NOTIFICATIONS missing or revoked when notifying workflow approval", e)
    }
  }
}

/**
 * Executes chained Tool Registry steps sequentially with PolicyEngine gating.
 * Any step rated T2 or higher is NEVER auto-executed in the background:
 * execution suspends, state is persisted, and an interactive approval notification is posted.
 */
class WorkflowEngine(
  private val db: VuzDatabase,
  private val approvalNotifier: WorkflowApprovalNotifier,
  private val toolRunner: suspend (toolId: String, params: Map<String, String>) -> ToolExecutionResult,
) {

  fun evaluateStepPolicy(step: WorkflowStep): PolicyDecision {
    val def = ToolDefinitions.find(step.toolId)
    val baseTier = when (def?.risk) {
      RiskLevel.SAFE, RiskLevel.LOW -> PolicyTier.T0_READ_ONLY
      RiskLevel.MEDIUM -> PolicyTier.T1_WORKSPACE_WRITE
      RiskLevel.HIGH -> PolicyTier.T2_APPROVAL_REQUIRED
      RiskLevel.CRITICAL -> PolicyTier.T3_BLOCKED
      null -> PolicyTier.T2_APPROVAL_REQUIRED
    }
    val cmdParam = step.params["command"] ?: step.params["cmd"] ?: ""
    val cmdDecision = if (cmdParam.isNotBlank()) {
      PolicyEngine.evaluate(PolicyRequest(command = cmdParam, fromUntrustedSource = false))
    } else null

    val effectiveTier = if (cmdDecision != null && cmdDecision.tier.ordinal > baseTier.ordinal) {
      cmdDecision.tier
    } else {
      baseTier
    }

    val blocked = effectiveTier == PolicyTier.T3_BLOCKED || (cmdDecision?.blocked == true)
    val requiresApproval = effectiveTier.ordinal >= PolicyTier.T2_APPROVAL_REQUIRED.ordinal
    return PolicyDecision(
      tier = effectiveTier,
      allowed = !blocked,
      blocked = blocked,
      requiresApproval = requiresApproval,
      requiresStrongConfirm = effectiveTier == PolicyTier.T3_BLOCKED,
      normalizedTokens = cmdDecision?.normalizedTokens ?: listOf(step.toolId),
      reasonVi = cmdDecision?.reasonVi ?: "Đánh giá công cụ ${step.toolId}: mức ${effectiveTier.name}",
      reasonEn = cmdDecision?.reasonEn ?: "Tool ${step.toolId} evaluated as ${effectiveTier.name}",
    )
  }

  suspend fun executeRecipe(
    recipe: WorkflowRecipeEntity,
    triggerSource: String,
    isBackground: Boolean,
    actor: String = "system",
    initialInput: String = "",
  ): WorkflowRunEntity = withContext(Dispatchers.IO) {
    val steps = WorkflowCodec.decodeSteps(recipe.stepsJson)
    val runId = "wfr_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
    val initialOutputs = mutableMapOf<String, String>()
    if (initialInput.isNotBlank()) {
      initialOutputs["input"] = initialInput
    }
    val initialRun = WorkflowRunEntity(
      id = runId,
      recipeId = recipe.id,
      recipeName = recipe.name,
      triggerSource = triggerSource,
      status = "RUNNING",
      currentStepIndex = 0,
      contextOutputsJson = WorkflowCodec.encodeOutputs(initialOutputs),
      stepLogsJson = "[]",
      startedAt = System.currentTimeMillis(),
    )
    db.workflowDao().upsertRun(initialRun)
    runFromStep(
      recipe = recipe,
      run = initialRun,
      steps = steps,
      startIndex = 0,
      outputs = initialOutputs,
      logs = mutableListOf(),
      isBackground = isBackground,
      approvedCurrentStep = false,
      actor = actor,
    )
  }

  suspend fun approveAndResume(runId: String, actor: String): WorkflowRunEntity? = withContext(Dispatchers.IO) {
    val run = db.workflowDao().findRun(runId) ?: return@withContext null
    if (run.status != "SUSPENDED_APPROVAL") return@withContext run
    val recipe = db.workflowDao().findRecipe(run.recipeId) ?: return@withContext null
    val steps = WorkflowCodec.decodeSteps(recipe.stepsJson)
    val outputs = WorkflowCodec.decodeOutputs(run.contextOutputsJson)
    val logs = WorkflowCodec.decodeLogs(run.stepLogsJson).toMutableList()

    db.systemDao().insertAuditLog(
      AuditLogEntity(
        actor = actor,
        action = "workflow.step_approved",
        target = "${recipe.id}:${run.pendingStepToolId.orEmpty()}",
        details = "Approved suspended workflow run $runId at step ${run.currentStepIndex}",
        severity = "WARN",
      )
    )
    runFromStep(
      recipe = recipe,
      run = run.copy(status = "RUNNING", pendingStepToolId = null, pendingStepReason = null),
      steps = steps,
      startIndex = run.currentStepIndex,
      outputs = outputs,
      logs = logs,
      isBackground = false,
      approvedCurrentStep = true,
      actor = actor,
    )
  }

  suspend fun rejectSuspendedRun(runId: String, actor: String): WorkflowRunEntity? = withContext(Dispatchers.IO) {
    val run = db.workflowDao().findRun(runId) ?: return@withContext null
    if (run.status != "SUSPENDED_APPROVAL") return@withContext run
    val updated = run.copy(
      status = "REJECTED",
      finishedAt = System.currentTimeMillis(),
    )
    db.workflowDao().upsertRun(updated)
    db.workflowDao().findRecipe(run.recipeId)?.let { rec ->
      db.workflowDao().upsertRecipe(rec.copy(lastRunAt = System.currentTimeMillis(), lastStatus = "REJECTED"))
    }
    db.systemDao().insertAuditLog(
      AuditLogEntity(
        actor = actor,
        action = "workflow.step_rejected",
        target = "${run.recipeId}:${run.pendingStepToolId.orEmpty()}",
        details = "Rejected suspended workflow run $runId",
        severity = "INFO",
      )
    )
    updated
  }

  private suspend fun runFromStep(
    recipe: WorkflowRecipeEntity,
    run: WorkflowRunEntity,
    steps: List<WorkflowStep>,
    startIndex: Int,
    outputs: MutableMap<String, String>,
    logs: MutableList<WorkflowStepLog>,
    isBackground: Boolean,
    approvedCurrentStep: Boolean,
    actor: String,
  ): WorkflowRunEntity {
    var currentRun = run
    for (i in startIndex until steps.size) {
      val step = steps[i]
      val resolvedParams = resolveParams(step.params, outputs)
      val evaluatedStep = step.copy(params = resolvedParams)
      val decision = evaluateStepPolicy(evaluatedStep)

      if (decision.blocked) {
        logs.add(
          WorkflowStepLog(
            stepIndex = i,
            toolId = step.toolId,
            status = "BLOCKED",
            tier = decision.tier,
            summary = decision.reasonEn,
          )
        )
        currentRun = currentRun.copy(
          status = "FAILED",
          currentStepIndex = i,
          contextOutputsJson = WorkflowCodec.encodeOutputs(outputs),
          stepLogsJson = WorkflowCodec.encodeLogs(logs),
          finishedAt = System.currentTimeMillis(),
        )
        db.workflowDao().upsertRun(currentRun)
        db.workflowDao().upsertRecipe(recipe.copy(lastRunAt = System.currentTimeMillis(), lastStatus = "FAILED"))
        db.systemDao().insertAuditLog(
          AuditLogEntity(
            actor = actor,
            action = "workflow.step_blocked",
            target = "${recipe.id}:${step.toolId}",
            details = decision.reasonEn,
            severity = "ALERT",
          )
        )
        return currentRun
      }

      val isStepApproved = approvedCurrentStep && i == startIndex
      if (isBackground && decision.tier.ordinal >= PolicyTier.T2_APPROVAL_REQUIRED.ordinal && !isStepApproved) {
        logs.add(
          WorkflowStepLog(
            stepIndex = i,
            toolId = step.toolId,
            status = "SUSPENDED_APPROVAL",
            tier = decision.tier,
            summary = "Suspended in background pending explicit user approval: ${decision.reasonEn}",
          )
        )
        currentRun = currentRun.copy(
          status = "SUSPENDED_APPROVAL",
          currentStepIndex = i,
          contextOutputsJson = WorkflowCodec.encodeOutputs(outputs),
          pendingStepToolId = step.toolId,
          pendingStepReason = decision.reasonEn,
          stepLogsJson = WorkflowCodec.encodeLogs(logs),
        )
        db.workflowDao().upsertRun(currentRun)
        db.workflowDao().upsertRecipe(recipe.copy(lastRunAt = System.currentTimeMillis(), lastStatus = "SUSPENDED_APPROVAL"))
        db.systemDao().insertAuditLog(
          AuditLogEntity(
            actor = actor,
            action = "workflow.suspended_t2",
            target = "${recipe.id}:${step.toolId}",
            details = "Background execution suspended at ${decision.tier.name}",
            severity = "WARN",
          )
        )
        approvalNotifier.notifyApprovalRequired(currentRun.id, recipe.name, step.toolId, decision.reasonEn)
        return currentRun
      }

      val result = runCatching { toolRunner(step.toolId, resolvedParams) }
        .getOrElse { e -> ToolExecutionResult(step.toolId, false, e.message ?: "Execution error") }

      val stepOutput = result.rawOutput.ifBlank { result.summary }
      outputs["prev.output"] = stepOutput
      outputs[step.outputKey] = stepOutput
      outputs["step_$i.output"] = stepOutput

      logs.add(
        WorkflowStepLog(
          stepIndex = i,
          toolId = step.toolId,
          status = if (result.success) "SUCCESS" else "FAILED",
          tier = decision.tier,
          summary = result.summary,
          outputPreview = stepOutput.take(240),
        )
      )

      if (!result.success) {
        currentRun = currentRun.copy(
          status = "FAILED",
          currentStepIndex = i,
          contextOutputsJson = WorkflowCodec.encodeOutputs(outputs),
          stepLogsJson = WorkflowCodec.encodeLogs(logs),
          finishedAt = System.currentTimeMillis(),
        )
        db.workflowDao().upsertRun(currentRun)
        db.workflowDao().upsertRecipe(recipe.copy(lastRunAt = System.currentTimeMillis(), lastStatus = "FAILED"))
        return currentRun
      }
    }

    currentRun = currentRun.copy(
      status = "COMPLETED",
      currentStepIndex = steps.size,
      contextOutputsJson = WorkflowCodec.encodeOutputs(outputs),
      stepLogsJson = WorkflowCodec.encodeLogs(logs),
      finishedAt = System.currentTimeMillis(),
    )
    db.workflowDao().upsertRun(currentRun)
    db.workflowDao().upsertRecipe(recipe.copy(lastRunAt = System.currentTimeMillis(), lastStatus = "COMPLETED"))
    db.systemDao().insertAuditLog(
      AuditLogEntity(
        actor = actor,
        action = "workflow.completed",
        target = recipe.id,
        details = "Completed ${steps.size} steps via ${run.triggerSource}",
        severity = "INFO",
      )
    )
    return currentRun
  }

  private fun resolveParams(params: Map<String, String>, outputs: Map<String, String>): Map<String, String> {
    return params.mapValues { (_, raw) ->
      var resolved = raw
      outputs.forEach { (k, v) ->
        resolved = resolved.replace("{{$k}}", v)
      }
      resolved
    }
  }
}
