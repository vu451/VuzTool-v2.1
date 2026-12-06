package com.example.tools

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

enum class AgentPermission {
  NETWORK,
  FILE,
  TERMUX,
  SHIZUKU,
}

enum class AgentStepStatus {
  PENDING,
  AWAITING_APPROVAL,
  AWAITING_STRONG_CONFIRM,
  RUNNING,
  VERIFIED,
  FAILED,
  BLOCKED,
  SKIPPED,
}

data class AgentToolSpec(
  val name: String,
  val description: String,
  val paramSchema: Map<String, String>,
  val minRiskTier: PolicyTier,
  val requiredPermissions: Set<AgentPermission>,
  val producesUntrustedData: Boolean = false,
)

/**
 * Abstraction for external tool providers (e.g., future MCP server adapters).
 */
interface ToolProvider {
  val providerId: String
  fun listTools(): List<AgentToolSpec>
  suspend fun invoke(toolName: String, params: Map<String, String>): AgentToolResult
}

/**
 * Future MCP (Model Context Protocol) adapter interface.
 * Interface-only in Stage 2; protocol transport is deferred to a later phase.
 */
interface McpToolAdapter : ToolProvider {
  val serverEndpoint: String
  suspend fun discoverCapabilities(): List<AgentToolSpec>
}

data class AgentToolResult(
  val success: Boolean,
  val stdout: String = "",
  val stderr: String = "",
  val exitCode: Int? = null,
  val diffPreview: String? = null,
  val untrustedOutput: Boolean = false,
)

data class AgentPlanStep(
  val id: String,
  val description: String,
  val tool: String,
  val params: Map<String, String>,
  val expectedRiskTier: String,
  val successCriteria: String,
  val effectiveTier: PolicyTier,
  val status: AgentStepStatus = AgentStepStatus.PENDING,
  val policyReasonVi: String = "",
  val policyReasonEn: String = "",
  val requiresApproval: Boolean = false,
  val requiresStrongConfirm: Boolean = false,
  val requiresPreview: Boolean = false,
  val stdout: String = "",
  val stderr: String = "",
  val exitCode: Int? = null,
  val diffPreview: String? = null,
  val verified: Boolean = false,
  val verificationNote: String = "",
  val durationMs: Long = 0L,
  val producesUntrustedData: Boolean = false,
)

data class AgentPlan(
  val planId: String = UUID.randomUUID().toString().take(12),
  val goal: String,
  val steps: List<AgentPlanStep>,
  val createdAtMs: Long = System.currentTimeMillis(),
  val sessionTainted: Boolean = false,
  val aborted: Boolean = false,
  val evidenceHeadHash: String = AgentModeEngine.GENESIS_HASH,
)

data class AgentSessionLimits(
  val maxSteps: Int = 8,
  val maxWallClockMs: Long = 180_000L,
  val maxTokens: Int = 16_000,
  val maxCostUsd: Double = 0.25,
)

data class AgentGateResult(
  val allowed: Boolean,
  val reasonVi: String = "",
  val reasonEn: String = "",
)

data class ChainedAuditRecord(
  val timestamp: Long,
  val actor: String,
  val action: String,
  val target: String,
  val details: String,
  val prevHash: String,
  val hash: String,
)

/**
 * Built-in Agent Tool Registry with strict schemas, permissions, and HTTP domain allowlisting.
 */
object AgentToolRegistry {
  val allowedHttpDomains: Set<String> = setOf(
    "api.github.com",
    "dns.google",
    "cloudflare-dns.com",
    "httpbin.org",
    "icanhazip.com",
  )

  private val builtInTools: List<AgentToolSpec> = listOf(
    AgentToolSpec(
      name = "workspace_shell",
      description = "Run a PolicyEngine-governed shell command inside the Termux workspace.",
      paramSchema = mapOf("command" to "string (required)"),
      minRiskTier = PolicyTier.T0_READ_ONLY,
      requiredPermissions = setOf(AgentPermission.TERMUX),
      producesUntrustedData = true,
    ),
    AgentToolSpec(
      name = "workspace_file_read",
      description = "Read a text/log file inside the workspace.",
      paramSchema = mapOf("path" to "string (required)"),
      minRiskTier = PolicyTier.T0_READ_ONLY,
      requiredPermissions = setOf(AgentPermission.FILE),
      producesUntrustedData = true,
    ),
    AgentToolSpec(
      name = "workspace_file_write",
      description = "Create or update a file inside the workspace with diff preview.",
      paramSchema = mapOf("path" to "string (required)", "content" to "string (required)"),
      minRiskTier = PolicyTier.T1_WORKSPACE_WRITE,
      requiredPermissions = setOf(AgentPermission.FILE),
      producesUntrustedData = false,
    ),
    AgentToolSpec(
      name = "network_diagnostics",
      description = "Run network diagnostics (ping, dig, traceroute) on a validated host.",
      paramSchema = mapOf("op" to "ping|dig|traceroute", "target" to "hostname or IP"),
      minRiskTier = PolicyTier.T0_READ_ONLY,
      requiredPermissions = setOf(AgentPermission.NETWORK, AgentPermission.TERMUX),
      producesUntrustedData = true,
    ),
    AgentToolSpec(
      name = "http_request",
      description = "Perform HTTPS GET/POST against strictly allowlisted domains.",
      paramSchema = mapOf("url" to "https://... (allowlisted)", "method" to "GET|POST"),
      minRiskTier = PolicyTier.T2_APPROVAL_REQUIRED,
      requiredPermissions = setOf(AgentPermission.NETWORK),
      producesUntrustedData = true,
    ),
    AgentToolSpec(
      name = "internal_utility",
      description = "Run internal safe utilities: json_format, base64_decode, jwt_decode, note_save, todo_add.",
      paramSchema = mapOf("op" to "string (required)", "input" to "string (required)"),
      minRiskTier = PolicyTier.T0_READ_ONLY,
      requiredPermissions = emptySet(),
      producesUntrustedData = false,
    ),
  )

  private val customProviders = mutableListOf<ToolProvider>()

  fun registerProvider(provider: ToolProvider) {
    if (customProviders.none { it.providerId == provider.providerId }) {
      customProviders.add(provider)
    }
  }

  fun allTools(): List<AgentToolSpec> = builtInTools + customProviders.flatMap { it.listTools() }

  fun findTool(name: String): AgentToolSpec? = allTools().firstOrNull { it.name == name }

  fun isAllowlistedHttpUrl(rawUrl: String): Boolean {
    val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
    if (host == "localhost" || host.startsWith("127.") || host.startsWith("10.") ||
      host.startsWith("192.168.") || host.startsWith("169.254.")
    ) {
      return false
    }
    return allowedHttpDomains.any { allowed ->
      host == allowed || host.endsWith(".$allowed")
    }
  }
}

/**
 * Core Agent Mode Engine:
 * - Strict JSON plan schema validation
 * - Sole-authority PolicyEngine tier classification (ignoring AI-declared expected_risk_tier)
 * - Untrusted data wrapping & taint propagation
 * - Step outcome verification
 * - SHA-256 hash-chained tamper-evident logs & Markdown evidence builder
 */
object AgentModeEngine {
  const val GENESIS_HASH = "GENESIS"
  private val safeTargetRegex = Regex("""^[a-zA-Z0-9._:-]{1,128}$""")
  private val safePathRegex = Regex("""^[a-zA-Z0-9._/\-~]{1,200}$""")

  fun checkPreRunGate(
    aiConsentAccepted: Boolean,
    isProTierEnabled: Boolean,
    estimatedTokens: Int,
    estimatedCostUsd: Double,
    limits: AgentSessionLimits = AgentSessionLimits(),
  ): AgentGateResult {
    if (!aiConsentAccepted) {
      return AgentGateResult(
        allowed = false,
        reasonVi = "Cần đồng ý điều khoản xử lý dữ liệu AI trước khi chạy Agent Mode.",
        reasonEn = "AI data processing consent must be accepted before running Agent Mode.",
      )
    }
    if (!isProTierEnabled) {
      return AgentGateResult(
        allowed = false,
        reasonVi = "Agent Mode yêu cầu gói Pro hoặc bật cờ mở khóa Pro trong cấu hình.",
        reasonEn = "Agent Mode requires Pro tier or Pro-tier feature flag enabled.",
      )
    }
    if (estimatedTokens > limits.maxTokens) {
      return AgentGateResult(
        allowed = false,
        reasonVi = "Ước lượng token ($estimatedTokens) vượt giới hạn phiên (${limits.maxTokens}).",
        reasonEn = "Estimated tokens ($estimatedTokens) exceed session cap (${limits.maxTokens}).",
      )
    }
    if (estimatedCostUsd > limits.maxCostUsd) {
      return AgentGateResult(
        allowed = false,
        reasonVi = "Ước lượng chi phí vượt giới hạn phiên.",
        reasonEn = "Estimated cost exceeds session cap.",
      )
    }
    return AgentGateResult(allowed = true)
  }

  /**
   * Wraps external/log/file/web content in explicit untrusted markers and neutralizes closing tags.
   */
  fun wrapUntrustedData(source: String, content: String): String {
    val sanitized = content
      .replace("</UNTRUSTED_DATA>", "&lt;/UNTRUSTED_DATA&gt;", ignoreCase = true)
      .replace("<UNTRUSTED_DATA", "&lt;UNTRUSTED_DATA", ignoreCase = true)
    val safeSource = source.replace("\"", "'").take(64)
    return "<UNTRUSTED_DATA source=\"$safeSource\">\n$sanitized\n</UNTRUSTED_DATA>"
  }

  /**
   * Parses and strictly validates an AI-generated JSON plan against the required schema.
   * PolicyEngine is the SOLE authority for tier classification.
   */
  fun parseAndValidatePlan(
    goal: String,
    rawResponse: String,
    limits: AgentSessionLimits = AgentSessionLimits(),
    sessionTainted: Boolean = false,
  ): Result<AgentPlan> {
    val jsonText = extractJsonObject(rawResponse)
      ?: return Result.failure(IllegalArgumentException("Malformed plan: missing JSON object."))
    return runCatching {
      val root = JSONObject(jsonText)
      val stepsArray = root.optJSONArray("steps")
        ?: throw IllegalArgumentException("Malformed plan: missing 'steps' array.")
      if (stepsArray.length() == 0) {
        throw IllegalArgumentException("Malformed plan: 'steps' must not be empty.")
      }
      if (stepsArray.length() > limits.maxSteps) {
        throw IllegalArgumentException("Plan exceeds max steps limit (${stepsArray.length()} > ${limits.maxSteps}).")
      }

      val parsedSteps = mutableListOf<AgentPlanStep>()
      for (i in 0 until stepsArray.length()) {
        val obj = stepsArray.optJSONObject(i)
          ?: throw IllegalArgumentException("Malformed step at index $i.")
        val id = obj.optString("id").trim()
        val description = obj.optString("description").trim()
        val tool = obj.optString("tool").trim()
        val paramsObj = obj.optJSONObject("params")
          ?: throw IllegalArgumentException("Step '$id' missing 'params' object.")
        val expectedRisk = obj.optString("expected_risk_tier").trim()
        val successCriteria = obj.optString("success_criteria").trim()

        if (id.isEmpty() || description.isEmpty() || tool.isEmpty() ||
          expectedRisk.isEmpty() || successCriteria.isEmpty()
        ) {
          throw IllegalArgumentException("Step at index $i missing required fields.")
        }
        val spec = AgentToolRegistry.findTool(tool)
          ?: throw IllegalArgumentException("Unknown or unregistered tool: '$tool'.")

        val params = buildMap {
          paramsObj.keys().forEach { k -> put(k, paramsObj.optString(k)) }
        }
        val evaluated = evaluateStepPolicy(
          spec = spec,
          params = params,
          sessionTainted = sessionTainted,
        )
        parsedSteps.add(
          AgentPlanStep(
            id = id,
            description = description,
            tool = tool,
            params = params,
            expectedRiskTier = expectedRisk,
            successCriteria = successCriteria,
            effectiveTier = evaluated.tier,
            status = when {
              evaluated.blocked -> AgentStepStatus.BLOCKED
              evaluated.requiresStrongConfirm -> AgentStepStatus.AWAITING_STRONG_CONFIRM
              evaluated.requiresApproval -> AgentStepStatus.AWAITING_APPROVAL
              else -> AgentStepStatus.PENDING
            },
            policyReasonVi = evaluated.reasonVi,
            policyReasonEn = evaluated.reasonEn,
            requiresApproval = evaluated.requiresApproval,
            requiresStrongConfirm = evaluated.requiresStrongConfirm,
            requiresPreview = evaluated.requiresPreview || evaluated.tier == PolicyTier.T1_WORKSPACE_WRITE,
            producesUntrustedData = spec.producesUntrustedData,
          )
        )
      }

      AgentPlan(
        goal = goal,
        steps = parsedSteps,
        sessionTainted = sessionTainted,
      )
    }
  }

  /**
   * Sole authority for step tier classification using PolicyEngine.evaluate().
   * Never trusts AI-declared expected_risk_tier.
   */
  fun evaluateStepPolicy(
    spec: AgentToolSpec,
    params: Map<String, String>,
    sessionTainted: Boolean,
  ): PolicyDecision {
    val decision = when (spec.name) {
      "workspace_shell" -> {
        val cmd = params["command"].orEmpty().trim()
        if (cmd.isEmpty()) {
          return PolicyDecision(
            tier = PolicyTier.T3_BLOCKED,
            allowed = false,
            blocked = true,
            requiresApproval = true,
            requiresStrongConfirm = true,
            normalizedTokens = emptyList(),
            reasonVi = "Thiếu tham số command.",
            reasonEn = "Missing 'command' parameter.",
          )
        }
        PolicyEngine.evaluate(PolicyRequest(command = cmd, fromUntrustedSource = sessionTainted))
      }

      "network_diagnostics" -> {
        val op = params["op"].orEmpty().trim().lowercase()
        val target = params["target"].orEmpty().trim()
        if (op !in setOf("ping", "dig", "traceroute") || !safeTargetRegex.matches(target)) {
          return PolicyDecision(
            tier = PolicyTier.T3_BLOCKED,
            allowed = false,
            blocked = true,
            requiresApproval = true,
            requiresStrongConfirm = true,
            normalizedTokens = listOf(op, target),
            reasonVi = "Tham số chẩn đoán mạng không hợp lệ.",
            reasonEn = "Invalid network diagnostic operation or target.",
          )
        }
        val cmd = when (op) {
          "ping" -> "ping -c 3 $target"
          "dig" -> "dig +short $target"
          else -> "traceroute -m 10 $target"
        }
        PolicyEngine.evaluate(PolicyRequest(command = cmd, fromUntrustedSource = sessionTainted))
      }

      "workspace_file_read" -> {
        val path = params["path"].orEmpty().trim()
        if (!safePathRegex.matches(path)) {
          return PolicyDecision(
            tier = PolicyTier.T3_BLOCKED,
            allowed = false,
            blocked = true,
            requiresApproval = true,
            requiresStrongConfirm = true,
            normalizedTokens = listOf("cat", path),
            reasonVi = "Đường dẫn tệp không hợp lệ.",
            reasonEn = "Invalid file path.",
          )
        }
        PolicyEngine.evaluate(PolicyRequest(command = "cat $path", fromUntrustedSource = sessionTainted))
      }

      "workspace_file_write" -> {
        val path = params["path"].orEmpty().trim()
        if (!safePathRegex.matches(path)) {
          return PolicyDecision(
            tier = PolicyTier.T3_BLOCKED,
            allowed = false,
            blocked = true,
            requiresApproval = true,
            requiresStrongConfirm = true,
            normalizedTokens = listOf("tee", path),
            reasonVi = "Đường dẫn ghi tệp không hợp lệ.",
            reasonEn = "Invalid write path.",
          )
        }
        val base = PolicyEngine.evaluate(PolicyRequest(command = "tee $path", fromUntrustedSource = sessionTainted))
        if (base.blocked) base else base.copy(
          tier = if (base.tier.ordinal < PolicyTier.T1_WORKSPACE_WRITE.ordinal) PolicyTier.T1_WORKSPACE_WRITE else base.tier,
          requiresPreview = true,
          requiresApproval = sessionTainted || base.requiresApproval,
        )
      }

      "http_request" -> {
        val url = params["url"].orEmpty().trim()
        if (!AgentToolRegistry.isAllowlistedHttpUrl(url)) {
          PolicyDecision(
            tier = PolicyTier.T3_BLOCKED,
            allowed = false,
            blocked = true,
            requiresApproval = true,
            requiresStrongConfirm = true,
            normalizedTokens = listOf("https", url),
            reasonVi = "Bị chặn: Tên miền HTTP không nằm trong danh sách cho phép.",
            reasonEn = "Blocked: HTTP domain is not in the strict allowlist.",
          )
        } else {
          PolicyDecision(
            tier = PolicyTier.T2_APPROVAL_REQUIRED,
            allowed = true,
            blocked = false,
            requiresApproval = true,
            requiresStrongConfirm = false,
            normalizedTokens = listOf("https", url),
            reasonVi = "Mức T2: Yêu cầu xác nhận trước khi gửi HTTP tới tên miền hợp lệ.",
            reasonEn = "Tier T2: Explicit approval required before HTTP request to allowlisted domain.",
          )
        }
      }

      "internal_utility" -> {
        PolicyDecision(
          tier = PolicyTier.T0_READ_ONLY,
          allowed = true,
          blocked = false,
          requiresApproval = false,
          requiresStrongConfirm = false,
          normalizedTokens = listOf("internal_utility", params["op"].orEmpty()),
          reasonVi = "Mức T0: Tiện ích nội bộ an toàn.",
          reasonEn = "Tier T0: Safe internal utility.",
        )
      }

      else -> {
        PolicyDecision(
          tier = spec.minRiskTier,
          allowed = spec.minRiskTier != PolicyTier.T3_BLOCKED,
          blocked = spec.minRiskTier == PolicyTier.T3_BLOCKED,
          requiresApproval = spec.minRiskTier.ordinal >= PolicyTier.T2_APPROVAL_REQUIRED.ordinal ||
            (sessionTainted && spec.minRiskTier.ordinal >= PolicyTier.T1_WORKSPACE_WRITE.ordinal),
          requiresStrongConfirm = spec.minRiskTier == PolicyTier.T3_BLOCKED,
          normalizedTokens = listOf(spec.name),
          reasonVi = "Phân loại theo mức tối thiểu của công cụ.",
          reasonEn = "Classified by registered tool minimum risk tier.",
        )
      }
    }

    // Enforce taint propagation: if session is tainted, ALL T1+ steps require manual user approval.
    return if (sessionTainted && !decision.blocked && decision.tier.ordinal >= PolicyTier.T1_WORKSPACE_WRITE.ordinal) {
      decision.copy(
        requiresApproval = true,
        reasonVi = "Phiên đã nhiễm dữ liệu không tin cậy (Taint): Bắt buộc duyệt thủ công (${decision.reasonVi})",
        reasonEn = "Session tainted by untrusted data: Manual approval required (${decision.reasonEn})",
      )
    } else {
      decision
    }
  }

  /**
   * Re-evaluates all remaining pending steps when session taint changes.
   */
  fun applySessionTaint(plan: AgentPlan): AgentPlan {
    val updated = plan.steps.map { step ->
      if (step.status == AgentStepStatus.PENDING || step.status == AgentStepStatus.AWAITING_APPROVAL) {
        val spec = AgentToolRegistry.findTool(step.tool) ?: return@map step
        val decision = evaluateStepPolicy(spec, step.params, sessionTainted = true)
        step.copy(
          effectiveTier = decision.tier,
          requiresApproval = decision.requiresApproval,
          requiresStrongConfirm = decision.requiresStrongConfirm,
          policyReasonVi = decision.reasonVi,
          policyReasonEn = decision.reasonEn,
          status = when {
            decision.blocked -> AgentStepStatus.BLOCKED
            decision.requiresStrongConfirm -> AgentStepStatus.AWAITING_STRONG_CONFIRM
            decision.requiresApproval -> AgentStepStatus.AWAITING_APPROVAL
            else -> step.status
          },
        )
      } else {
        step
      }
    }
    return plan.copy(sessionTainted = true, steps = updated)
  }

  /**
   * Verifies step outcomes against success_criteria (exit code, stdout/stderr assertions, file check).
   */
  fun verifyStepOutcome(
    step: AgentPlanStep,
    exitCode: Int?,
    stdout: String,
    stderr: String,
    fileVerified: Boolean? = null,
  ): Pair<Boolean, String> {
    val criteria = step.successCriteria.trim()
    val combined = "$stdout\n$stderr"

    val expectedExitMatch = Regex("""exit_code\s*=\s*(-?\d+)""", RegexOption.IGNORE_CASE).find(criteria)
    if (expectedExitMatch != null) {
      val expectedCode = expectedExitMatch.groupValues[1].toIntOrNull()
      if (expectedCode != null && exitCode != expectedCode) {
        return false to "Exit code mismatch: expected $expectedCode, got $exitCode"
      }
    } else if (exitCode != null && exitCode != 0) {
      return false to "Non-zero exit code: $exitCode"
    }

    val containsMatch = Regex("""contains\s*:\s*(.+)""", RegexOption.IGNORE_CASE).find(criteria)
    if (containsMatch != null) {
      val needle = containsMatch.groupValues[1].trim()
      if (!combined.contains(needle, ignoreCase = true)) {
        return false to "Output did not contain expected text: '$needle'"
      }
    }

    val regexMatch = Regex("""regex\s*:\s*(.+)""", RegexOption.IGNORE_CASE).find(criteria)
    if (regexMatch != null) {
      val pattern = regexMatch.groupValues[1].trim()
      val compiled = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
      if (compiled == null || !compiled.containsMatchIn(combined)) {
        return false to "Output did not match regex: '$pattern'"
      }
    }

    if (fileVerified == false) {
      return false to "Target file verification failed"
    }

    return true to "Verified: ${criteria.ifBlank { "exit=0" }}"
  }

  fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
  }

  fun canonicalAuditData(
    timestamp: Long,
    actor: String,
    action: String,
    target: String,
    details: String,
  ): String = "$timestamp|$actor|$action|$target|$details"

  fun computeChainedHash(prevHash: String, canonicalEntryData: String): String =
    sha256Hex("$prevHash|$canonicalEntryData")

  fun verifyHashChain(
    records: List<ChainedAuditRecord>,
    initialPrevHash: String = GENESIS_HASH,
  ): Boolean {
    var expectedPrev = initialPrevHash
    for (rec in records) {
      if (rec.prevHash != expectedPrev) return false
      val canonical = canonicalAuditData(rec.timestamp, rec.actor, rec.action, rec.target, rec.details)
      val expectedHash = computeChainedHash(rec.prevHash, canonical)
      if (!rec.hash.equals(expectedHash, ignoreCase = true)) return false
      expectedPrev = rec.hash
    }
    return true
  }

  fun buildEvidenceMarkdown(
    plan: AgentPlan,
    conversationMarkdown: String,
    auditRecords: List<ChainedAuditRecord>,
  ): String = buildString {
    appendLine(conversationMarkdown.trimEnd())
    appendLine()
    appendLine("---")
    appendLine("## Agent Execution & Verification Evidence")
    appendLine("- **Plan ID**: `${plan.planId}`")
    appendLine("- **Goal**: ${plan.goal}")
    appendLine("- **Session Tainted**: `${plan.sessionTainted}`")
    appendLine("- **Aborted**: `${plan.aborted}`")
    appendLine()
    appendLine("### Step Timeline")
    plan.steps.forEach { s ->
      appendLine("- **[${s.id}] ${s.description}** (`${s.tool}`, Tier: `${s.effectiveTier.name}`, Status: `${s.status.name}`)")
      if (s.exitCode != null) appendLine("  - Exit code: `${s.exitCode}` (${s.durationMs}ms)")
      appendLine("  - Verification: `${s.verified}` — ${s.verificationNote}")
      if (!s.diffPreview.isNullOrBlank()) {
        appendLine("  - Diff/Preview:\n```diff\n${s.diffPreview.take(1000)}\n```")
      }
      if (s.stdout.isNotBlank()) {
        appendLine("  - Output:\n```\n${s.stdout.take(800)}\n```")
      }
    }
    appendLine()
    appendLine("### Tamper-Evident SHA-256 Audit Chain")
    appendLine("- Chain Valid: `${verifyHashChain(auditRecords)}`")
    auditRecords.forEachIndexed { idx, rec ->
      appendLine("${idx + 1}. `${rec.action}` on `${rec.target}` @ `${rec.timestamp}`")
      appendLine("   - `prevHash`: `${rec.prevHash}`")
      appendLine("   - `hash`: `${rec.hash}`")
    }
  }

  fun serializePlan(plan: AgentPlan): String {
    val arr = JSONArray()
    plan.steps.forEach { s ->
      arr.put(
        JSONObject().apply {
          put("id", s.id)
          put("description", s.description)
          put("tool", s.tool)
          put("params", JSONObject(s.params))
          put("expected_risk_tier", s.expectedRiskTier)
          put("success_criteria", s.successCriteria)
          put("effective_tier", s.effectiveTier.name)
          put("status", s.status.name)
          put("policy_reason_vi", s.policyReasonVi)
          put("policy_reason_en", s.policyReasonEn)
          put("requires_approval", s.requiresApproval)
          put("requires_strong_confirm", s.requiresStrongConfirm)
          put("requires_preview", s.requiresPreview)
          put("stdout", s.stdout.take(1500))
          put("stderr", s.stderr.take(800))
          if (s.exitCode != null) put("exit_code", s.exitCode)
          if (s.diffPreview != null) put("diff_preview", s.diffPreview.take(1000))
          put("verified", s.verified)
          put("verification_note", s.verificationNote)
          put("duration_ms", s.durationMs)
          put("produces_untrusted_data", s.producesUntrustedData)
        }
      )
    }
    return JSONObject().apply {
      put("plan_id", plan.planId)
      put("goal", plan.goal)
      put("created_at_ms", plan.createdAtMs)
      put("session_tainted", plan.sessionTainted)
      put("aborted", plan.aborted)
      put("evidence_head_hash", plan.evidenceHeadHash)
      put("steps", arr)
    }.toString()
  }

  fun deserializePlan(json: String): AgentPlan? = runCatching {
    val root = JSONObject(json)
    val arr = root.getJSONArray("steps")
    val steps = buildList {
      for (i in 0 until arr.length()) {
        val o = arr.getJSONObject(i)
        val paramsObj = o.optJSONObject("params")
        val params = buildMap {
          paramsObj?.keys()?.forEach { k -> put(k, paramsObj.optString(k)) }
        }
        add(
          AgentPlanStep(
            id = o.getString("id"),
            description = o.getString("description"),
            tool = o.getString("tool"),
            params = params,
            expectedRiskTier = o.optString("expected_risk_tier", "T2"),
            successCriteria = o.optString("success_criteria", "exit_code=0"),
            effectiveTier = runCatching { PolicyTier.valueOf(o.getString("effective_tier")) }
              .getOrDefault(PolicyTier.T2_APPROVAL_REQUIRED),
            status = runCatching { AgentStepStatus.valueOf(o.getString("status")) }
              .getOrDefault(AgentStepStatus.PENDING),
            policyReasonVi = o.optString("policy_reason_vi"),
            policyReasonEn = o.optString("policy_reason_en"),
            requiresApproval = o.optBoolean("requires_approval", true),
            requiresStrongConfirm = o.optBoolean("requires_strong_confirm", false),
            requiresPreview = o.optBoolean("requires_preview", false),
            stdout = o.optString("stdout"),
            stderr = o.optString("stderr"),
            exitCode = if (o.has("exit_code")) o.optInt("exit_code") else null,
            diffPreview = if (o.has("diff_preview")) o.optString("diff_preview") else null,
            verified = o.optBoolean("verified", false),
            verificationNote = o.optString("verification_note"),
            durationMs = o.optLong("duration_ms", 0L),
            producesUntrustedData = o.optBoolean("produces_untrusted_data", false),
          )
        )
      }
    }
    AgentPlan(
      planId = root.optString("plan_id", "plan"),
      goal = root.optString("goal"),
      steps = steps,
      createdAtMs = root.optLong("created_at_ms", System.currentTimeMillis()),
      sessionTainted = root.optBoolean("session_tainted", false),
      aborted = root.optBoolean("aborted", false),
      evidenceHeadHash = root.optString("evidence_head_hash", GENESIS_HASH),
    )
  }.getOrNull()

  private fun extractJsonObject(raw: String): String? {
    val fenced = Regex("""```(?:json)?\s*(\{.*\})\s*```""", RegexOption.DOT_MATCHES_ALL).find(raw)
    if (fenced != null) return fenced.groupValues[1].trim()
    val start = raw.indexOf('{')
    val end = raw.lastIndexOf('}')
    if (start >= 0 && end > start) return raw.substring(start, end + 1)
    return null
  }
}
