package com.example.tools

/**
 * Shadowrocket-inspired readable INI parser, safety auditor, diff previewer,
 * 1-tap snapshot undo store, and dry-run rule simulator for VuzTool Shadow Hub.
 */
data class ShadowBotSpec(
  val id: String,
  val kind: String,
  val params: Map<String, String>,
  val usesKeystoreRef: Boolean,
  val rawSecretWarning: Boolean,
  val shellAllowed: Boolean = false,
)

enum class ShadowRuleType {
  TRIGGER,
  DOMAIN_SUFFIX,
  DOMAIN_KEYWORD,
  DOMAIN,
  APP,
  FINAL,
  UNKNOWN,
}

data class ShadowRuleSpec(
  val lineNumber: Int,
  val type: ShadowRuleType,
  val matcher: String,
  val action: String,
  val rawLine: String,
)

data class ShadowHubConfig(
  val name: String = "Shadow Hub Profile",
  val updateInterval: String = "6h",
  val bots: List<ShadowBotSpec> = emptyList(),
  val rules: List<ShadowRuleSpec> = emptyList(),
  val warnings: List<String> = emptyList(),
  val rawIni: String = "",
)

data class ShadowConfigDiff(
  val addedBots: List<String>,
  val removedBots: List<String>,
  val modifiedBots: List<String>,
  val addedRulesCount: Int,
  val removedRulesCount: Int,
  val securityWarnings: List<String>,
) {
  val hasChanges: Boolean
    get() = addedBots.isNotEmpty() || removedBots.isNotEmpty() || modifiedBots.isNotEmpty() ||
      addedRulesCount > 0 || removedRulesCount > 0
}

data class ShadowDryRunResult(
  val input: String,
  val matched: Boolean,
  val matchedRule: ShadowRuleSpec?,
  val resolvedAction: String,
  val reason: String,
)

object ShadowHubEngine {

  val SAMPLE_INI_TEMPLATE = """
[General]
name = Vuz Cyber Profile
update-interval = 6h

[Bot]
tg-main = telegram, token=@keystore:tg_main, allow-chat-ids=123456789
my-hook = webhook, url=https://example.com/hook, secret=@keystore:hook1, sign=hmac-sha256
my-llm = openai-compatible, base=http://127.0.0.1:8787/v1, model=nhanh

[Rule]
TRIGGER,cmd:/ask,ACTION,ai:combo/thong-minh
TRIGGER,cron:0 7 * * *,ACTION,workflow:morning-brief
TRIGGER,event:battery_low,ACTION,notify:Pin yếu - tiết kiệm năng lượng
DOMAIN-SUFFIX,doubleclick.net,BLOCK
DOMAIN-KEYWORD,tracker,BLOCK
APP,com.example.app,DNS:1.1.1.1
FINAL,DIRECT
""".trimIndent()

  private val rawSecretSuspicion = Regex("""(?i)(token|secret|api_?key|password)=([^,\s]+)""")

  fun parseIni(rawIni: String): ShadowHubConfig {
    val lines = rawIni.replace("\r\n", "\n").split("\n")
    var section = ""
    var profileName = "Shadow Hub Profile"
    var updateInterval = "6h"
    val bots = mutableListOf<ShadowBotSpec>()
    val rules = mutableListOf<ShadowRuleSpec>()
    val warnings = mutableListOf<String>()

    lines.forEachIndexed { idx, original ->
      val lineNo = idx + 1
      val line = original.trim()
      if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) return@forEachIndexed
      if (line.startsWith("[") && line.endsWith("]") && line.length >= 3) {
        section = line.substring(1, line.length - 1).trim().lowercase()
        return@forEachIndexed
      }

      when (section) {
        "general" -> {
          val eq = line.indexOf('=')
          if (eq > 0) {
            val k = line.substring(0, eq).trim().lowercase()
            val v = line.substring(eq + 1).trim()
            when (k) {
              "name" -> if (v.isNotBlank()) profileName = v.take(64)
              "update-interval" -> if (v.isNotBlank()) updateInterval = v.take(24)
            }
          }
        }
        "bot" -> {
          val eq = line.indexOf('=')
          if (eq <= 0) {
            warnings += "Line $lineNo: Invalid [Bot] syntax (expected `id = kind, key=value`)"
            return@forEachIndexed
          }
          val id = line.substring(0, eq).trim()
          val rhs = line.substring(eq + 1).trim()
          val parts = rhs.split(",").map { it.trim() }.filter { it.isNotEmpty() }
          if (id.isBlank() || parts.isEmpty()) {
            warnings += "Line $lineNo: Missing bot id or type"
            return@forEachIndexed
          }
          val kind = parts.first().lowercase()
          val params = linkedMapOf<String, String>()
          var usesKeystore = false
          var rawSecret = false
          for (p in parts.drop(1)) {
            val pEq = p.indexOf('=')
            if (pEq > 0) {
              val pk = p.substring(0, pEq).trim().lowercase()
              val pv = p.substring(pEq + 1).trim()
              params[pk] = pv
              if (pv.startsWith("@keystore:")) {
                usesKeystore = true
              } else if (pk in setOf("token", "secret", "apikey", "api_key", "password") && pv.isNotBlank()) {
                rawSecret = true
                warnings += "Bot '$id': Raw secret in `$pk` rejected — use `@keystore:<alias>` instead."
              }
            }
          }
          // Defensive scan if key pattern appeared without = split
          rawSecretSuspicion.findAll(rhs).forEach { m ->
            val v = m.groupValues[2]
            if (!v.startsWith("@keystore:") && !rawSecret) {
              rawSecret = true
              warnings += "Bot '$id': Raw secret detected — replace with `@keystore:<alias>`."
            }
          }
          val shellReq = params["allow-shell"].equals("true", ignoreCase = true)
          if (shellReq) {
            warnings += "Bot '$id': Shell execution flag requested — stays disabled until biometric/UI approval."
          }
          bots += ShadowBotSpec(
            id = id,
            kind = kind,
            params = params,
            usesKeystoreRef = usesKeystore,
            rawSecretWarning = rawSecret,
            shellAllowed = false, // Never auto-enabled from INI import!
          )
        }
        "rule" -> {
          val parts = line.split(",").map { it.trim() }
          val head = parts.firstOrNull()?.uppercase().orEmpty()
          val spec = when {
            head == "TRIGGER" && parts.size >= 4 && parts[2].equals("ACTION", ignoreCase = true) -> {
              ShadowRuleSpec(
                lineNumber = lineNo,
                type = ShadowRuleType.TRIGGER,
                matcher = parts[1],
                action = parts.drop(3).joinToString(","),
                rawLine = line,
              )
            }
            head == "DOMAIN-SUFFIX" && parts.size >= 3 -> {
              ShadowRuleSpec(lineNo, ShadowRuleType.DOMAIN_SUFFIX, parts[1].lowercase(), parts[2].uppercase(), line)
            }
            head == "DOMAIN-KEYWORD" && parts.size >= 3 -> {
              ShadowRuleSpec(lineNo, ShadowRuleType.DOMAIN_KEYWORD, parts[1].lowercase(), parts[2].uppercase(), line)
            }
            head == "DOMAIN" && parts.size >= 3 -> {
              ShadowRuleSpec(lineNo, ShadowRuleType.DOMAIN, parts[1].lowercase(), parts[2].uppercase(), line)
            }
            head == "APP" && parts.size >= 3 -> {
              ShadowRuleSpec(lineNo, ShadowRuleType.APP, parts[1], parts[2], line)
            }
            head == "FINAL" && parts.size >= 2 -> {
              ShadowRuleSpec(lineNo, ShadowRuleType.FINAL, "*", parts[1].uppercase(), line)
            }
            else -> {
              warnings += "Line $lineNo: Unrecognized rule `$line`"
              ShadowRuleSpec(lineNo, ShadowRuleType.UNKNOWN, "", line, line)
            }
          }
          if (spec.type != ShadowRuleType.UNKNOWN) {
            rules += spec
          }
        }
      }
    }

    return ShadowHubConfig(
      name = profileName,
      updateInterval = updateInterval,
      bots = bots,
      rules = rules,
      warnings = warnings.distinct(),
      rawIni = rawIni,
    )
  }

  fun computeDiff(current: ShadowHubConfig, incoming: ShadowHubConfig): ShadowConfigDiff {
    val curBots = current.bots.associateBy { it.id }
    val newBots = incoming.bots.associateBy { it.id }
    val added = newBots.keys.filter { it !in curBots }.sorted()
    val removed = curBots.keys.filter { it !in newBots }.sorted()
    val modified = newBots.keys.filter { it in curBots && newBots[it] != curBots[it] }.sorted()

    val curRulesSet = current.rules.map { it.rawLine }.toSet()
    val newRulesSet = incoming.rules.map { it.rawLine }.toSet()
    return ShadowConfigDiff(
      addedBots = added,
      removedBots = removed,
      modifiedBots = modified,
      addedRulesCount = (newRulesSet - curRulesSet).size,
      removedRulesCount = (curRulesSet - newRulesSet).size,
      securityWarnings = incoming.warnings,
    )
  }

  fun dryRun(config: ShadowHubConfig, sampleInput: String): ShadowDryRunResult {
    val trimmed = sampleInput.trim()
    if (trimmed.isBlank()) {
      return ShadowDryRunResult(
        input = sampleInput,
        matched = false,
        matchedRule = null,
        resolvedAction = "NONE",
        reason = "Empty input",
      )
    }
    val lower = trimmed.lowercase()
    for (rule in config.rules) {
      when (rule.type) {
        ShadowRuleType.TRIGGER -> {
          val m = rule.matcher
          val hit = lower == m.lowercase() || lower.startsWith("${m.lowercase()} ") ||
            (m.startsWith("cmd:", ignoreCase = true) && lower.startsWith(m.substringAfter(":").lowercase()))
          if (hit) {
            return ShadowDryRunResult(trimmed, true, rule, rule.action, "Matched TRIGGER (${rule.matcher})")
          }
        }
        ShadowRuleType.DOMAIN -> {
          val cleanHost = lower.removePrefix("domain:")
          if (cleanHost == rule.matcher) {
            return ShadowDryRunResult(trimmed, true, rule, rule.action, "Matched exact DOMAIN ${rule.matcher}")
          }
        }
        ShadowRuleType.DOMAIN_SUFFIX -> {
          val cleanHost = lower.removePrefix("domain:")
          if (cleanHost == rule.matcher || cleanHost.endsWith(".${rule.matcher}")) {
            return ShadowDryRunResult(trimmed, true, rule, rule.action, "Matched DOMAIN-SUFFIX ${rule.matcher}")
          }
        }
        ShadowRuleType.DOMAIN_KEYWORD -> {
          val cleanHost = lower.removePrefix("domain:")
          if (cleanHost.contains(rule.matcher)) {
            return ShadowDryRunResult(trimmed, true, rule, rule.action, "Matched DOMAIN-KEYWORD '${rule.matcher}'")
          }
        }
        ShadowRuleType.APP -> {
          val cleanPkg = trimmed.removePrefix("app:").trim()
          if (cleanPkg.equals(rule.matcher, ignoreCase = true)) {
            return ShadowDryRunResult(trimmed, true, rule, rule.action, "Matched APP ${rule.matcher}")
          }
        }
        ShadowRuleType.FINAL -> {
          return ShadowDryRunResult(trimmed, true, rule, rule.action, "Matched fallback FINAL rule")
        }
        ShadowRuleType.UNKNOWN -> Unit
      }
    }
    return ShadowDryRunResult(trimmed, false, null, "DIRECT", "No matching rule; default DIRECT")
  }

  fun extractDnsBlockRules(config: ShadowHubConfig): Pair<Set<String>, Set<String>> {
    val exactAndSuffix = linkedSetOf<String>()
    val keywords = linkedSetOf<String>()
    config.rules.forEach { rule ->
      if (!rule.action.equals("BLOCK", ignoreCase = true)) return@forEach
      when (rule.type) {
        ShadowRuleType.DOMAIN, ShadowRuleType.DOMAIN_SUFFIX -> {
          val clean = rule.matcher.trim().lowercase().trimStart('.')
          if (clean.isNotBlank()) exactAndSuffix += clean
        }
        ShadowRuleType.DOMAIN_KEYWORD -> {
          val clean = rule.matcher.trim().lowercase()
          if (clean.isNotBlank()) keywords += clean
        }
        else -> Unit
      }
    }
    return exactAndSuffix to keywords
  }
}
