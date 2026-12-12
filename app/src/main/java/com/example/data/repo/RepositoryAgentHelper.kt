package com.example.data.repo

import android.content.Context
import com.example.data.local.AiMessageEntity
import com.example.data.local.AppPreferences
import com.example.data.local.VuzDatabase
import com.example.data.model.AuthSessionState
import com.example.tools.AgentModeEngine
import com.example.tools.AgentPlan
import com.example.tools.AgentPlanStep
import com.example.tools.AgentStepStatus
import com.example.tools.AgentToolRegistry
import com.example.tools.AgentToolResult
import com.example.tools.ChainedAuditRecord
import com.example.tools.PrivilegeAndTermuxBridge
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

class RepositoryAgentHelper(
  private val context: Context,
  private val db: VuzDatabase,
  private val prefs: AppPreferences,
  private val auditFn: suspend (actor: String, action: String, target: String, details: String, severity: String) -> Unit,
  private val exportMarkdownFn: suspend (conversationId: Long) -> String,
) {

  suspend fun executeAgentPlanStep(
    session: AuthSessionState,
    message: AiMessageEntity,
    stepId: String,
    userConfirmed: Boolean = false,
    strongConfirmed: Boolean = false,
  ): AgentPlan? {
    val rawParams = message.proposedParamsJson ?: return null
    val planJson = runCatching { JSONObject(rawParams).optString("plan_json").ifBlank { rawParams } }
      .getOrDefault(rawParams)
    var plan = AgentModeEngine.deserializePlan(planJson) ?: return null
    if (plan.aborted) return plan

    val stepIdx = plan.steps.indexOfFirst { it.id == stepId }
    if (stepIdx < 0) return plan
    val step = plan.steps[stepIdx]
    val spec = AgentToolRegistry.findTool(step.tool) ?: return plan

    val decision = AgentModeEngine.evaluateStepPolicy(
      spec = spec,
      params = step.params,
      sessionTainted = plan.sessionTainted,
    )
    if (decision.blocked && !strongConfirmed) {
      val updatedStep = step.copy(
        effectiveTier = decision.tier,
        status = AgentStepStatus.BLOCKED,
        policyReasonVi = decision.reasonVi,
        policyReasonEn = decision.reasonEn,
      )
      plan = updatePlanStepAndChain(plan, stepIdx, updatedStep, session.username, "ai.agent_step_blocked", step.tool, "ALERT")
      saveUpdatedAgentPlan(message, plan)
      return plan
    }
    if (decision.requiresStrongConfirm && !strongConfirmed) return plan
    if (decision.requiresApproval && !userConfirmed) return plan

    val startedAt = System.currentTimeMillis()
    val cfg = prefs.settingsFlow.first()
    val workspaceDir = File(context.filesDir, "agent_workspace").apply { mkdirs() }
    val result = runAgentToolStep(
      step = step,
      workspaceDir = workspaceDir,
      localServerUrl = cfg.backendUrl,
      localSessionToken = cfg.localServerToken,
    )
    val duration = System.currentTimeMillis() - startedAt
    val (verified, verifyNote) = AgentModeEngine.verifyStepOutcome(
      step = step,
      exitCode = result.exitCode,
      stdout = result.stdout,
      stderr = result.stderr,
    )
    val safeStdout = if (result.untrustedOutput && result.stdout.isNotBlank()) {
      AgentModeEngine.wrapUntrustedData(step.tool, result.stdout)
    } else {
      result.stdout
    }
    val updatedStep = step.copy(
      effectiveTier = decision.tier,
      status = if (verified && result.success) AgentStepStatus.VERIFIED else AgentStepStatus.FAILED,
      stdout = safeStdout.take(2000),
      stderr = result.stderr.take(1000),
      exitCode = result.exitCode,
      diffPreview = result.diffPreview,
      verified = verified,
      verificationNote = verifyNote,
      durationMs = duration,
    )
    plan = updatePlanStepAndChain(
      plan = plan,
      stepIdx = stepIdx,
      updatedStep = updatedStep,
      actor = session.username,
      action = "ai.agent_step_exec",
      target = "${step.tool}:${step.id}",
      severity = if (verified) "INFO" else "WARN",
    )
    if (step.producesUntrustedData || result.untrustedOutput) {
      plan = AgentModeEngine.applySessionTaint(plan)
    }
    saveUpdatedAgentPlan(message, plan)
    return plan
  }

  suspend fun abortAgentPlan(session: AuthSessionState, message: AiMessageEntity): AgentPlan? {
    PrivilegeAndTermuxBridge.stopActiveExecution(
      localServerUrl = prefs.settingsFlow.first().backendUrl,
      localSessionToken = prefs.settingsFlow.first().localServerToken,
    )
    val rawParams = message.proposedParamsJson ?: return null
    val planJson = runCatching { JSONObject(rawParams).optString("plan_json").ifBlank { rawParams } }
      .getOrDefault(rawParams)
    var plan = AgentModeEngine.deserializePlan(planJson) ?: return null
    val updatedSteps = plan.steps.map { s ->
      if (s.status == AgentStepStatus.PENDING ||
        s.status == AgentStepStatus.AWAITING_APPROVAL ||
        s.status == AgentStepStatus.AWAITING_STRONG_CONFIRM ||
        s.status == AgentStepStatus.RUNNING
      ) {
        s.copy(status = AgentStepStatus.SKIPPED, verificationNote = "Aborted by user")
      } else {
        s
      }
    }
    val prevHash = plan.evidenceHeadHash
    val ts = System.currentTimeMillis()
    val canonical = AgentModeEngine.canonicalAuditData(ts, session.username, "ai.agent_abort", plan.planId, "Aborted by user")
    val nextHash = AgentModeEngine.computeChainedHash(prevHash, canonical)
    plan = plan.copy(aborted = true, steps = updatedSteps, evidenceHeadHash = nextHash)
    auditFn(session.username, "ai.agent_abort", plan.planId, "Aborted by user [chain=$nextHash prev=$prevHash]", "WARN")
    saveUpdatedAgentPlan(message.copy(toolExecuted = true), plan)
    return plan
  }

  suspend fun exportAgentEvidenceMarkdown(conversationId: Long): String {
    val baseMarkdown = exportMarkdownFn(conversationId)
    val msgs = db.aiDao().getMessagesByConversationOnce(conversationId)
    val planMsg = msgs.lastOrNull { it.proposedToolId == "agent_plan" && !it.proposedParamsJson.isNullOrBlank() }
      ?: return baseMarkdown
    val rawParams = planMsg.proposedParamsJson ?: return baseMarkdown
    val planJson = runCatching { JSONObject(rawParams).optString("plan_json").ifBlank { rawParams } }
      .getOrDefault(rawParams)
    val plan = AgentModeEngine.deserializePlan(planJson) ?: return baseMarkdown
    val auditLogs = db.systemDao().observeAuditLogs().first()
      .filter { it.action.startsWith("ai.agent_") }
      .reversed()
    val chainRecords = mutableListOf<ChainedAuditRecord>()
    var prev = AgentModeEngine.GENESIS_HASH
    auditLogs.forEach { log ->
      val canonical = AgentModeEngine.canonicalAuditData(log.timestamp, log.actor, log.action, log.target, log.details)
      val hash = AgentModeEngine.computeChainedHash(prev, canonical)
      chainRecords.add(
        ChainedAuditRecord(
          timestamp = log.timestamp,
          actor = log.actor,
          action = log.action,
          target = log.target,
          details = log.details,
          prevHash = prev,
          hash = hash,
        )
      )
      prev = hash
    }
    return AgentModeEngine.buildEvidenceMarkdown(plan, baseMarkdown, chainRecords)
  }

  private suspend fun updatePlanStepAndChain(
    plan: AgentPlan,
    stepIdx: Int,
    updatedStep: AgentPlanStep,
    actor: String,
    action: String,
    target: String,
    severity: String,
  ): AgentPlan {
    val steps = plan.steps.toMutableList().apply { set(stepIdx, updatedStep) }
    val ts = System.currentTimeMillis()
    val details = "status=${updatedStep.status.name} exit=${updatedStep.exitCode} verified=${updatedStep.verified}"
    val canonical = AgentModeEngine.canonicalAuditData(ts, actor, action, target, details)
    val nextHash = AgentModeEngine.computeChainedHash(plan.evidenceHeadHash, canonical)
    auditFn(actor, action, target, "$details [chain=$nextHash prev=${plan.evidenceHeadHash}]", severity)
    return plan.copy(steps = steps, evidenceHeadHash = nextHash)
  }

  private suspend fun saveUpdatedAgentPlan(
    message: AiMessageEntity,
    plan: AgentPlan,
  ) {
    val allFinished = plan.aborted || plan.steps.all {
      it.status == AgentStepStatus.VERIFIED ||
        it.status == AgentStepStatus.FAILED ||
        it.status == AgentStepStatus.BLOCKED ||
        it.status == AgentStepStatus.SKIPPED
    }
    val wrappedJson = JSONObject().put("plan_json", AgentModeEngine.serializePlan(plan)).toString()
    db.aiDao().updateMessage(
      message.copy(
        proposedParamsJson = wrappedJson,
        toolExecuted = allFinished,
      )
    )
  }

  private suspend fun runAgentToolStep(
    step: AgentPlanStep,
    workspaceDir: File,
    localServerUrl: String,
    localSessionToken: String,
  ): AgentToolResult {
    return when (step.tool) {
      "workspace_shell" -> {
        val cmd = step.params["command"].orEmpty().trim()
        val state = PrivilegeAndTermuxBridge.executeTermuxCommand(
          context = context,
          command = cmd,
          localServerUrl = localServerUrl,
          localSessionToken = localSessionToken,
        )
        AgentToolResult(
          success = (state.exitCode ?: 1) == 0,
          stdout = state.stdout,
          stderr = state.stderr,
          exitCode = state.exitCode,
          untrustedOutput = true,
        )
      }
      "network_diagnostics" -> {
        val op = step.params["op"].orEmpty().lowercase()
        val target = step.params["target"].orEmpty().trim()
        val cmd = when (op) {
          "ping" -> "ping -c 3 $target"
          "dig" -> "dig +short $target"
          else -> "traceroute -m 10 $target"
        }
        val state = PrivilegeAndTermuxBridge.executeTermuxCommand(
          context = context,
          command = cmd,
          localServerUrl = localServerUrl,
          localSessionToken = localSessionToken,
        )
        AgentToolResult(
          success = (state.exitCode ?: 1) == 0,
          stdout = state.stdout,
          stderr = state.stderr,
          exitCode = state.exitCode,
          untrustedOutput = true,
        )
      }
      "workspace_file_read" -> {
        val relPath = step.params["path"].orEmpty().trim().trimStart('/')
        val targetFile = File(workspaceDir, relPath).canonicalFile
        if (!targetFile.path.startsWith(workspaceDir.canonicalPath)) {
          AgentToolResult(false, stderr = "Path traversal blocked", exitCode = 126)
        } else if (!targetFile.exists()) {
          AgentToolResult(false, stderr = "File not found: $relPath", exitCode = 1)
        } else {
          AgentToolResult(
            success = true,
            stdout = targetFile.readText().take(8000),
            exitCode = 0,
            untrustedOutput = true,
          )
        }
      }
      "workspace_file_write" -> {
        val relPath = step.params["path"].orEmpty().trim().trimStart('/')
        val content = step.params["content"].orEmpty()
        val targetFile = File(workspaceDir, relPath).canonicalFile
        if (!targetFile.path.startsWith(workspaceDir.canonicalPath)) {
          AgentToolResult(false, stderr = "Path traversal blocked", exitCode = 126)
        } else {
          val oldContent = if (targetFile.exists()) targetFile.readText() else ""
          targetFile.parentFile?.mkdirs()
          targetFile.writeText(content)
          val diff = "--- a/$relPath\n+++ b/$relPath\n-${oldContent.take(300)}\n+${content.take(300)}"
          AgentToolResult(
            success = true,
            stdout = "Wrote ${content.length} chars to $relPath",
            exitCode = 0,
            diffPreview = diff,
          )
        }
      }
      "http_request" -> {
        val url = step.params["url"].orEmpty().trim()
        if (!AgentToolRegistry.isAllowlistedHttpUrl(url)) {
          AgentToolResult(false, stderr = "Domain not allowlisted", exitCode = 126)
        } else {
          runCatching {
            val client = OkHttpClient.Builder()
              .connectTimeout(5, TimeUnit.SECONDS)
              .readTimeout(8, TimeUnit.SECONDS)
              .build()
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
              AgentToolResult(
                success = resp.isSuccessful,
                stdout = resp.body?.string().orEmpty().take(4000),
                exitCode = if (resp.isSuccessful) 0 else resp.code,
                untrustedOutput = true,
              )
            }
          }.getOrElse { e ->
            AgentToolResult(false, stderr = e.message.orEmpty(), exitCode = 1)
          }
        }
      }
      "internal_utility" -> {
        val op = step.params["op"].orEmpty().lowercase()
        val input = step.params["input"].orEmpty()
        val out = when (op) {
          "json_format" -> runCatching { JSONObject(input).toString(2) }.getOrElse { "Invalid JSON: ${it.message}" }
          "base64_decode" -> runCatching { String(Base64.getDecoder().decode(input)) }.getOrElse { "Invalid Base64" }
          else -> "Utility '$op' executed (${input.length} chars)"
        }
        AgentToolResult(success = true, stdout = out, exitCode = 0)
      }
      else -> AgentToolResult(false, stderr = "Unsupported tool: ${step.tool}", exitCode = 1)
    }
  }
}
