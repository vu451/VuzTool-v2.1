package com.example.tools

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import kotlin.math.roundToLong

data class ExtractedCodeBlock(
  val language: String,
  val suggestedFileName: String,
  val code: String,
)

data class BillSplitSummary(
  val originalAmount: Double,
  val discountAmount: Double,
  val tipAmount: Double,
  val finalTotal: Double,
  val perPerson: Double,
  val peopleCount: Int,
)

object AiCodeBridge {
  private val fenceRegex = Regex("```([a-zA-Z0-9_+-]*)\\s*\\n([\\s\\S]*?)```")

  fun extractCodeBlocks(markdown: String): List<ExtractedCodeBlock> {
    if (markdown.isBlank()) return emptyList()
    return fenceRegex.findAll(markdown).mapNotNull { match ->
      val rawLang = match.groupValues[1].trim().lowercase()
      val codeBody = match.groupValues[2].trimEnd()
      if (codeBody.isBlank()) return@mapNotNull null
      val (normalizedLang, fileName) = mapLanguageAndFile(rawLang, codeBody)
      ExtractedCodeBlock(
        language = normalizedLang,
        suggestedFileName = fileName,
        code = codeBody,
      )
    }.toList()
  }

  fun mapLanguageAndFile(rawLang: String, codeBody: String): Pair<String, String> = when (rawLang) {
    "py", "python", "python3" -> "Python" to "ai_script.py"
    "sh", "bash", "zsh", "shell" -> "Bash" to "ai_task.sh"
    "json" -> "JSON" to "ai_config.json"
    "kt", "kotlin" -> "Kotlin" to "AiTool.kt"
    else -> when {
      codeBody.trimStart().startsWith("{") || codeBody.trimStart().startsWith("[") -> "JSON" to "ai_config.json"
      codeBody.contains("fun ") && codeBody.contains("val ") -> "Kotlin" to "AiTool.kt"
      codeBody.contains("#!/bin/bash") || codeBody.contains("echo ") -> "Bash" to "ai_task.sh"
      else -> "Python" to "ai_script.py"
    }
  }

  fun evaluateLocalSnippet(language: String, code: String): Result<String> = runCatching {
    val trimmed = code.trim()
    require(trimmed.isNotBlank()) { "Mã nguồn đang trống." }

    if (language == "JSON" || trimmed.startsWith("{") || trimmed.startsWith("[")) {
      return@runCatching if (trimmed.startsWith("[")) {
        val arr = JSONArray(trimmed)
        "JSON Array hợp lệ (${arr.length()} phần tử):\n${arr.toString(2)}"
      } else {
        val obj = JSONObject(trimmed)
        val keys = obj.keys().asSequence().toList()
        "JSON Object hợp lệ (${keys.size} keys: ${keys.joinToString(", ")}):\n${obj.toString(2)}"
      }
    }

    val bracketCheck = checkBalancedBrackets(trimmed)
    if (bracketCheck != null) {
      error(bracketCheck)
    }

    // Direct math / expression evaluation when single line or print(...)
    val singleMath = extractSingleExpression(trimmed)
    if (singleMath != null) {
      val eval = DailyMathAndUnitEngine.evaluateExpression(singleMath, useDegrees = true)
      if (eval.isSuccess) {
        val formatted = DailyMathAndUnitEngine.formatNumber(eval.getOrThrow())
        return@runCatching "Kết quả biểu thức ($singleMath) = $formatted"
      }
    }

    val sha256 = MessageDigest.getInstance("SHA-256")
      .digest(trimmed.toByteArray())
      .joinToString("") { "%02x".format(it) }
    val base64Preview = Base64.getEncoder().encodeToString(trimmed.take(64).toByteArray())
    val defs = Regex("(?:def|fun|class)\\s+([A-Za-z0-9_]+)").findAll(trimmed).map { it.groupValues[1] }.toList()
    val imports = Regex("(?:import|from)\\s+([A-Za-z0-9_.]+)").findAll(trimmed).map { it.groupValues[1] }.toList()
    val lineCount = trimmed.lines().size

    buildString {
      appendLine("✓ Kiểm tra cú pháp ngoặc ($language): Hợp lệ ($lineCount dòng, ${trimmed.length} ký tự)")
      if (defs.isNotEmpty()) appendLine("• Hàm/Class phát hiện: ${defs.joinToString(", ")}")
      if (imports.isNotEmpty()) appendLine("• Thư viện import: ${imports.distinct().joinToString(", ")}")
      appendLine("• SHA-256 snippet: ${sha256.take(24)}...")
      appendLine("• Base64 (64B đầu): ${base64Preview.take(36)}...")
      append("→ Nhấn 'Termux' để thực thi đầy đủ trên shell Python/Bash hoặc 'Nhờ AI' để tối ưu.")
    }
  }

  private fun extractSingleExpression(code: String): String? {
    val lines = code.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
    if (lines.size != 1) return null
    val line = lines.first()
    val printMatch = Regex("^(?:print|println)\\((.+)\\)$").find(line)
    val candidate = printMatch?.groupValues?.get(1)?.trim() ?: line
    return if (candidate.any { it in "+-*/^()" } || candidate.startsWith("sqrt(")) candidate else null
  }

  fun checkBalancedBrackets(text: String): String? {
    val stack = ArrayDeque<Pair<Char, Int>>()
    val pairs = mapOf(')' to '(', ']' to '[', '}' to '{')
    var inSingle = false
    var inDouble = false
    var escaped = false
    text.forEachIndexed { idx, ch ->
      if (escaped) {
        escaped = false
        return@forEachIndexed
      }
      if (ch == '\\') {
        escaped = true
        return@forEachIndexed
      }
      if (ch == '"' && !inSingle) {
        inDouble = !inDouble
        return@forEachIndexed
      }
      if (ch == '\'' && !inDouble) {
        inSingle = !inSingle
        return@forEachIndexed
      }
      if (inSingle || inDouble) return@forEachIndexed
      when (ch) {
        '(', '[', '{' -> stack.addLast(ch to idx)
        ')', ']', '}' -> {
          val last = stack.removeLastOrNull()
          if (last == null || last.first != pairs[ch]) {
            return "Lỗi ngoặc tại vị trí ${idx + 1}: '$ch' không khớp."
          }
        }
      }
    }
    if (stack.isNotEmpty()) {
      val unclosed = stack.last()
      return "Thiếu ngoặc đóng cho '${unclosed.first}' tại vị trí ${unclosed.second + 1}."
    }
    return null
  }

  fun calculateBillSplit(
    amount: Double,
    discountPercent: Double,
    tipPercent: Double,
    peopleCount: Int,
  ): BillSplitSummary {
    val safeAmount = amount.coerceAtLeast(0.0)
    val safeDiscountPct = discountPercent.coerceIn(0.0, 100.0)
    val safeTipPct = tipPercent.coerceIn(0.0, 200.0)
    val safePeople = peopleCount.coerceAtLeast(1)

    val discountAmt = safeAmount * (safeDiscountPct / 100.0)
    val afterDiscount = (safeAmount - discountAmt).coerceAtLeast(0.0)
    val tipAmt = afterDiscount * (safeTipPct / 100.0)
    val finalTotal = afterDiscount + tipAmt
    val perPerson = finalTotal / safePeople

    return BillSplitSummary(
      originalAmount = safeAmount.roundToLong().toDouble(),
      discountAmount = discountAmt.roundToLong().toDouble(),
      tipAmount = tipAmt.roundToLong().toDouble(),
      finalTotal = finalTotal.roundToLong().toDouble(),
      perPerson = perPerson.roundToLong().toDouble(),
      peopleCount = safePeople,
    )
  }
}
