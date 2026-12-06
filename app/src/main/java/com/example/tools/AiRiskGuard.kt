package com.example.tools

import com.example.data.model.RiskLevel

data class AiRiskAssessment(
  val level: RiskLevel,
  val reasonVi: String,
  val reasonEn: String,
  val blocked: Boolean,
  val requiresConfirmation: Boolean,
  val requiresTwoStepConfirmation: Boolean,
  val estimatedTokens: Int,
  val estimatedUsd: Double,
)

/**
 * Enforces the 5-level AI / Command Risk Guard (Safe / Low / Medium / High / Critical)
 * and computes live token + cost estimates before dispatch.
 */
object AiRiskGuard {
  private val criticalRegexes = listOf(
    Regex("""\brm\s+-rf\s+/(\s|$|\*)""", RegexOption.IGNORE_CASE),
    Regex("""\bmkfs(\.[a-z0-9]+)?\b""", RegexOption.IGNORE_CASE),
    Regex("""\bdd\s+.*\bof=/dev/(block|sd|nvme|mmcblk)""", RegexOption.IGNORE_CASE),
    Regex("""\bchmod\s+-R\s+777\s+/(\s|$)""", RegexOption.IGNORE_CASE),
    Regex("""\bformat\s+/data\b""", RegexOption.IGNORE_CASE),
    Regex(""":\(\)\s*\{\s*:\s*\|\s*:\s*&\s*\}\s*;\s*:"""),
    Regex("""\bfactory[_\s-]?wipe\b""", RegexOption.IGNORE_CASE),
  )

  private val highRegexes = listOf(
    Regex("""\brm\s+-rf?\b""", RegexOption.IGNORE_CASE),
    Regex("""\bkill\s+-9\b""", RegexOption.IGNORE_CASE),
    Regex("""\bpm\s+(uninstall|disable-user|clear)\b""", RegexOption.IGNORE_CASE),
    Regex("""\bsu\s+-c\b""", RegexOption.IGNORE_CASE),
    Regex("""\biptables\s+-F\b""", RegexOption.IGNORE_CASE),
    Regex("""\bcurl\b.*\|\s*(ba)?sh\b""", RegexOption.IGNORE_CASE),
    Regex("""\bwipe\b.*\bdata\b""", RegexOption.IGNORE_CASE),
  )

  private val mediumRegexes = listOf(
    Regex("""\bpkg\s+(install|upgrade|uninstall)\b""", RegexOption.IGNORE_CASE),
    Regex("""\bam\s+force-stop\b""", RegexOption.IGNORE_CASE),
    Regex("""\bsettings\s+put\b""", RegexOption.IGNORE_CASE),
    Regex("""\bchmod\b|\bchown\b""", RegexOption.IGNORE_CASE),
    Regex("""\bport\s*scan\b|\bnmap\b""", RegexOption.IGNORE_CASE),
  )

  private val lowRegexes = listOf(
    Regex("""\bping\b|\bcurl\b|\bdig\b|\blogcat\b""", RegexOption.IGNORE_CASE),
  )

  fun assess(prompt: String, explicitToolRisk: RiskLevel? = null): AiRiskAssessment {
    val clean = prompt.trim()
    val tokens = (clean.length / 4).coerceAtLeast(1)
    val usd = tokens * 0.00000015

    var detected = when {
      criticalRegexes.any { it.containsMatchIn(clean) } -> RiskLevel.CRITICAL
      highRegexes.any { it.containsMatchIn(clean) } -> RiskLevel.HIGH
      mediumRegexes.any { it.containsMatchIn(clean) } -> RiskLevel.MEDIUM
      lowRegexes.any { it.containsMatchIn(clean) } -> RiskLevel.LOW
      else -> RiskLevel.SAFE
    }

    // Apply shell-aware PolicyEngine when input looks like a command or contains shell metacharacters
    val looksLikeShell = clean.contains("/") || clean.contains(";") || clean.contains("|") ||
      clean.contains("&&") || clean.contains("$(") || clean.contains("`") ||
      clean.contains("base64", ignoreCase = true) || clean.contains("\${") ||
      clean.startsWith("rm ", ignoreCase = true) || clean.startsWith("r\"") || clean.startsWith("r'")
    var policyOverrideReason: Pair<String, String>? = null
    if (looksLikeShell || explicitToolRisk != null) {
      val decision = PolicyEngine.evaluate(PolicyRequest(clean))
      val mapped = when (decision.tier) {
        PolicyTier.T3_BLOCKED -> RiskLevel.CRITICAL
        PolicyTier.T2_APPROVAL_REQUIRED -> if (decision.requiresStrongConfirm) RiskLevel.HIGH else RiskLevel.MEDIUM
        PolicyTier.T1_WORKSPACE_WRITE -> RiskLevel.MEDIUM
        PolicyTier.T0_READ_ONLY -> RiskLevel.LOW
      }
      if (decision.blocked || mapped.ordinal > detected.ordinal) {
        detected = mapped
        policyOverrideReason = decision.reasonVi to decision.reasonEn
      }
    }

    if (explicitToolRisk != null && explicitToolRisk.ordinal > detected.ordinal) {
      detected = explicitToolRisk
    }

    return when (detected) {
      RiskLevel.CRITICAL -> AiRiskAssessment(
        level = RiskLevel.CRITICAL,
        reasonVi = policyOverrideReason?.first ?: "Bị chặn bởi AI Risk Guard (Mức Critical): Lệnh có nguy cơ phá hủy phân vùng/hệ thống.",
        reasonEn = policyOverrideReason?.second ?: "Blocked by AI Risk Guard (Critical): Destructive system/partition command pattern detected.",
        blocked = true,
        requiresConfirmation = true,
        requiresTwoStepConfirmation = true,
        estimatedTokens = tokens,
        estimatedUsd = usd,
      )
      RiskLevel.HIGH -> AiRiskAssessment(
        level = RiskLevel.HIGH,
        reasonVi = "Cảnh báo mức CAO: Thao tác thay đổi hệ thống/gỡ gói cần xác nhận 2 bước.",
        reasonEn = "HIGH risk action: Mutates packages/processes; requires 2-step confirmation.",
        blocked = false,
        requiresConfirmation = true,
        requiresTwoStepConfirmation = true,
        estimatedTokens = tokens,
        estimatedUsd = usd,
      )
      RiskLevel.MEDIUM -> AiRiskAssessment(
        level = RiskLevel.MEDIUM,
        reasonVi = "Mức TRUNG BÌNH: Cần xác nhận 1 chạm trước khi thực thi.",
        reasonEn = "MEDIUM risk action: Requires 1-tap confirmation before running.",
        blocked = false,
        requiresConfirmation = true,
        requiresTwoStepConfirmation = false,
        estimatedTokens = tokens,
        estimatedUsd = usd,
      )
      RiskLevel.LOW -> AiRiskAssessment(
        level = RiskLevel.LOW,
        reasonVi = "Mức THẤP: Thăm dò/đọc thông tin an toàn.",
        reasonEn = "LOW risk: Safe diagnostic or read-only query.",
        blocked = false,
        requiresConfirmation = false,
        requiresTwoStepConfirmation = false,
        estimatedTokens = tokens,
        estimatedUsd = usd,
      )
      RiskLevel.SAFE -> AiRiskAssessment(
        level = RiskLevel.SAFE,
        reasonVi = "Mức AN TOÀN: Không thay đổi trạng thái hệ thống.",
        reasonEn = "SAFE: Informational query with zero side effects.",
        blocked = false,
        requiresConfirmation = false,
        requiresTwoStepConfirmation = false,
        estimatedTokens = tokens,
        estimatedUsd = usd,
      )
    }
  }
}
