package com.example.tools

import android.content.Context
import android.util.Base64
import com.example.data.model.ToolExecutionResult
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

class DevFileAndAiExecutor(
  private val context: Context,
) {
  private val sandboxDir: File
    get() = File(context.filesDir, "vuz_exports").apply { mkdirs() }

  fun execute(
    toolId: String,
    params: Map<String, String>,
    aiCall: (suspend (String) -> String)? = null,
  ): ToolExecutionResult {
    val start = System.currentTimeMillis()
    val res = runCatching {
      when (toolId) {
        // Developer (9)
        "dev_json_format" -> jsonFormat(params["json"].orEmpty(), params["mode"].orEmpty())
        "dev_regex_tester" -> regexTester(params["pattern"].orEmpty(), params["text"].orEmpty())
        "dev_base64" -> base64Codec(params["text"].orEmpty(), params["action"].orEmpty())
        "dev_url_codec" -> urlCodec(params["text"].orEmpty(), params["action"].orEmpty())
        "dev_epoch_converter" -> epochConvert(params["epoch"].orEmpty())
        "dev_uuid_gen" -> uuidBulk(params["count"].orEmpty())
        "dev_text_diff" -> textDiff(params["left"].orEmpty(), params["right"].orEmpty())
        "dev_hex_binary" -> hexBinary(params["text"].orEmpty())
        "dev_cron_explain" -> cronExplain(params["cron"].orEmpty())
        "dev_api_tester" -> apiTester(params)
        "dev_logcat_snapshot" -> logcatSnapshot(params["level"].orEmpty())
        // Files (7)
        "file_workspace_list" -> listWorkspace()
        "file_save_report" -> saveWorkspace(params["filename"].orEmpty(), params["content"].orEmpty())
        "file_read_workspace" -> readWorkspace(params["filename"].orEmpty())
        "file_text_stats" -> textStats(params["text"].orEmpty())
        "file_line_dedup" -> lineDedup(params["text"].orEmpty())
        "file_csv_to_json" -> csvToJson(params["csv"].orEmpty())
        "file_delete_export" -> deleteWorkspace(params["filename"].orEmpty())
        // AI Tools (6)
        "ai_prompt_builder" -> promptBuilder(params["goal"].orEmpty(), params["context"].orEmpty())
        "ai_code_explainer" -> runAiTool("ai_code_explainer", "Giải thích mã nguồn & bảo mật:\n${params["code"]}", aiCall)
        "ai_log_analyzer" -> runAiTool("ai_log_analyzer", "Phân tích lỗi/log và gợi ý khắc phục:\n${params["log"]}", aiCall)
        "ai_termux_cmd_gen" -> termuxCmdGen(params["task"].orEmpty())
        "ai_regex_assistant" -> regexAssistant(params["target"].orEmpty())
        "ai_token_estimator" -> tokenEstimator(params["text"].orEmpty())
        else -> ToolExecutionResult(toolId, false, "Unknown tool: $toolId")
      }
    }.getOrElse { e ->
      ToolExecutionResult(toolId, false, "Error: ${e.message}")
    }
    return res.copy(durationMs = System.currentTimeMillis() - start)
  }

  private fun jsonFormat(raw: String, mode: String): ToolExecutionResult {
    val trimmed = raw.trim()
    val formatted = if (trimmed.startsWith("[")) {
      val arr = JSONArray(trimmed)
      if (mode == "minify") arr.toString() else arr.toString(2)
    } else {
      val obj = JSONObject(trimmed)
      if (mode == "minify") obj.toString() else obj.toString(2)
    }
    return ToolExecutionResult("dev_json_format", true, "Valid JSON ($mode)", listOf("Characters" to "${formatted.length}"), formatted)
  }

  private fun regexTester(pattern: String, text: String): ToolExecutionResult {
    require(pattern.isNotEmpty()) { "Pattern is required" }
    val rx = Regex(pattern)
    val matches = rx.findAll(text).mapIndexed { idx, m -> "Match #${idx + 1} [${m.range}]" to m.value }.toList()
    return ToolExecutionResult(
      "dev_regex_tester",
      true,
      "${matches.size} match(es) found",
      matches.ifEmpty { listOf("Result" to "No matches") },
      matches.joinToString("\n") { "${it.first}: ${it.second}" },
    )
  }

  private fun base64Codec(text: String, action: String): ToolExecutionResult {
    val out = if (action.equals("decode", ignoreCase = true)) {
      String(Base64.decode(text.trim(), Base64.DEFAULT), StandardCharsets.UTF_8)
    } else {
      Base64.encodeToString(text.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
    }
    return ToolExecutionResult("dev_base64", true, "Base64 ${action.ifBlank { "encode" }} complete", listOf("Output" to out), out)
  }

  private fun urlCodec(text: String, action: String): ToolExecutionResult {
    val out = if (action.equals("decode", ignoreCase = true)) {
      URLDecoder.decode(text, "UTF-8")
    } else {
      URLEncoder.encode(text, "UTF-8")
    }
    return ToolExecutionResult("dev_url_codec", true, "URL ${action.ifBlank { "encode" }} complete", listOf("Output" to out), out)
  }

  private fun epochConvert(rawEpoch: String): ToolExecutionResult {
    val ms = when {
      rawEpoch.isBlank() -> System.currentTimeMillis()
      rawEpoch.trim().length <= 10 -> rawEpoch.trim().toLong() * 1000L
      else -> rawEpoch.trim().toLong()
    }
    val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    val local = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.getDefault())
    val rows = listOf(
      "Unix Seconds" to "${ms / 1000L}",
      "Unix Millis" to "$ms",
      "ISO-8601 UTC" to utc.format(Date(ms)),
      "Local Time" to local.format(Date(ms)),
    )
    return ToolExecutionResult("dev_epoch_converter", true, utc.format(Date(ms)), rows)
  }

  private fun uuidBulk(rawCount: String): ToolExecutionResult {
    val count = rawCount.trim().toIntOrNull()?.coerceIn(1, 20) ?: 5
    val uuids = (1..count).map { UUID.randomUUID().toString() }
    val rows = uuids.mapIndexed { i, u -> "UUID #${i + 1}" to u }
    return ToolExecutionResult("dev_uuid_gen", true, "Generated $count UUID v4", rows, uuids.joinToString("\n"))
  }

  private fun textDiff(left: String, right: String): ToolExecutionResult {
    val a = left.lines()
    val b = right.lines()
    val max = maxOf(a.size, b.size)
    val diffs = mutableListOf<String>()
    for (i in 0 until max) {
      val la = a.getOrNull(i)
      val lb = b.getOrNull(i)
      when {
        la == lb -> diffs.add("  ${i + 1}: ${la.orEmpty()}")
        la != null && lb == null -> diffs.add("- ${i + 1}: $la")
        la == null && lb != null -> diffs.add("+ ${i + 1}: $lb")
        else -> {
          diffs.add("- ${i + 1}: $la")
          diffs.add("+ ${i + 1}: $lb")
        }
      }
    }
    val changed = diffs.count { it.startsWith("+") || it.startsWith("-") }
    return ToolExecutionResult(
      "dev_text_diff",
      true,
      "$changed differing line entry(ies)",
      listOf("Lines A / B" to "${a.size} / ${b.size}", "Changed Entries" to "$changed"),
      diffs.joinToString("\n"),
    )
  }

  private fun hexBinary(text: String): ToolExecutionResult {
    val bytes = text.toByteArray(StandardCharsets.UTF_8)
    val hex = bytes.joinToString(" ") { "%02X".format(it) }
    val bin = bytes.joinToString(" ") { Integer.toBinaryString(it.toInt() and 0xFF).padStart(8, '0') }
    return ToolExecutionResult("dev_hex_binary", true, "${bytes.size} bytes converted", listOf("Hex" to hex, "Binary" to bin), "HEX: $hex\nBIN: $bin")
  }

  private fun cronExplain(raw: String): ToolExecutionResult {
    val parts = raw.trim().split(Regex("\\s+"))
    require(parts.size == 5) { "Standard Cron requires 5 fields: min hour dom month dow" }
    val labels = listOf("Minute (0-59)", "Hour (0-23)", "Day of Month (1-31)", "Month (1-12)", "Day of Week (0-6)")
    val rows = parts.mapIndexed { idx, p -> labels[idx] to p }
    val summary = "At minute=${parts[0]}, hour=${parts[1]}, day=${parts[2]}, month=${parts[3]}, dow=${parts[4]}"
    return ToolExecutionResult("dev_cron_explain", true, summary, rows)
  }

  private fun safeSandboxFile(rawName: String): File {
    val clean = rawName.trim().substringAfterLast("/").substringAfterLast("\\")
    require(clean.isNotBlank() && !clean.contains("..")) { "Invalid filename" }
    val target = File(sandboxDir, clean).canonicalFile
    val base = sandboxDir.canonicalFile
    require(target.path.startsWith(base.path + File.separator)) { "Path traversal blocked" }
    return target
  }

  private fun listWorkspace(): ToolExecutionResult {
    val files = sandboxDir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
    val rows = files.map { f -> f.name to "${f.length()} bytes" }
    return ToolExecutionResult(
      "file_workspace_list",
      true,
      "${files.size} file(s) in sandbox",
      rows.ifEmpty { listOf("Workspace" to "Empty (use Save Workspace Report to create files)") },
    )
  }

  private fun saveWorkspace(filename: String, content: String): ToolExecutionResult {
    val f = safeSandboxFile(filename)
    f.writeText(content, StandardCharsets.UTF_8)
    return ToolExecutionResult(
      "file_save_report",
      true,
      "Saved ${f.name} (${f.length()} bytes)",
      listOf("File" to f.name, "Size" to "${f.length()} bytes"),
    )
  }

  private fun readWorkspace(filename: String): ToolExecutionResult {
    val f = safeSandboxFile(filename)
    require(f.exists() && f.isFile) { "File not found: ${f.name}" }
    val content = f.readText(StandardCharsets.UTF_8)
    return ToolExecutionResult("file_read_workspace", true, "Read ${f.name} (${content.length} chars)", listOf("File" to f.name), content)
  }

  private fun deleteWorkspace(filename: String): ToolExecutionResult {
    val f = safeSandboxFile(filename)
    require(f.exists()) { "File not found: ${f.name}" }
    val ok = f.delete()
    return ToolExecutionResult("file_delete_export", ok, if (ok) "Deleted ${f.name}" else "Failed to delete ${f.name}")
  }

  private fun textStats(text: String): ToolExecutionResult {
    val lines = if (text.isEmpty()) 0 else text.lines().size
    val words = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
    val bytes = text.toByteArray(StandardCharsets.UTF_8).size
    val rows = listOf("Lines" to "$lines", "Words" to "$words", "Characters" to "${text.length}", "UTF-8 Bytes" to "$bytes")
    return ToolExecutionResult("file_text_stats", true, "$lines lines • $words words • $bytes bytes", rows)
  }

  private fun lineDedup(text: String): ToolExecutionResult {
    val out = text.lines().map { it.trimEnd() }.filter { it.isNotBlank() }.distinct().sorted()
    return ToolExecutionResult(
      "file_line_dedup",
      true,
      "${out.size} unique sorted line(s)",
      listOf("Input Lines" to "${text.lines().size}", "Unique Sorted" to "${out.size}"),
      out.joinToString("\n"),
    )
  }

  private fun csvToJson(csv: String): ToolExecutionResult {
    val lines = csv.lines().filter { it.isNotBlank() }
    require(lines.size >= 2) { "CSV needs at least 1 header row and 1 data row" }
    val headers = lines.first().split(",").map { it.trim() }
    val arr = JSONArray()
    for (line in lines.drop(1)) {
      val vals = line.split(",")
      val obj = JSONObject()
      headers.forEachIndexed { idx, h -> obj.put(h, vals.getOrNull(idx)?.trim().orEmpty()) }
      arr.put(obj)
    }
    val json = arr.toString(2)
    return ToolExecutionResult("file_csv_to_json", true, "Converted ${arr.length()} rows to JSON", listOf("Rows" to "${arr.length()}"), json)
  }

  private fun promptBuilder(goal: String, ctx: String): ToolExecutionResult {
    val prompt = """
      # ROLE
      Senior Security & Systems Engineer (Vuz Tool)
      
      # GOAL
      ${goal.ifBlank { "Analyze target configuration" }}
      
      # CONTEXT
      ${ctx.ifBlank { "Android / Termux / Python local environment" }}
      
      # CONSTRAINTS
      - Provide deterministic, safe, non-destructive steps.
      - Cite exact verification commands and expected outputs.
    """.trimIndent()
    return ToolExecutionResult("ai_prompt_builder", true, "Built structured prompt", listOf("Length" to "${prompt.length} chars"), prompt)
  }

  private fun runAiTool(id: String, prompt: String, aiCall: (suspend (String) -> String)?): ToolExecutionResult {
    if (aiCall == null) {
      return ToolExecutionResult(id, false, "Configure an AI Provider in AI Hub to run live AI analysis.")
    }
    val reply = runBlocking { aiCall(prompt) }
    return ToolExecutionResult(id, true, "AI analysis completed (${reply.length} chars)", listOf("Response Preview" to reply.take(120)), reply)
  }

  private fun termuxCmdGen(task: String): ToolExecutionResult {
    val lower = task.lowercase()
    val suggestion = when {
      lower.contains("port") || lower.contains("8787") || lower.contains("cổng") ->
        "ss -tuln | grep 8787   # hoặc: python3 -c \"import socket; print(socket.create_connection(('127.0.0.1',8787),2))\""
      lower.contains("python") || lower.contains("server") || lower.contains("vuz") ->
        "python3 vuz_server.py --host 127.0.0.1 --port 8787"
      lower.contains("dns") ->
        "dig +short example.com A AAAA   # yêu cầu gói: pkg install dnsutils"
      lower.contains("backup") || lower.contains("sao lưu") ->
        "python3 vuz_server.py backup"
      else ->
        "pkg update && pkg install python git openssl-tool -y\npython3 vuz.py --diag"
    }
    return ToolExecutionResult(
      "ai_termux_cmd_gen",
      true,
      "Generated safe Termux command",
      listOf("Task" to task, "Command" to suggestion),
      suggestion,
    )
  }

  private fun regexAssistant(target: String): ToolExecutionResult {
    val (pattern, sample) = when (target.trim().lowercase()) {
      "email" -> "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}" to "admin@vuzhub.dev"
      "url" -> "https?://[\\w.-]+(?:/[\\w./?%&=-]*)?" to "https://vuzhub.dev/api/health"
      "uuid" -> "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}" to UUID.randomUUID().toString()
      "jwt" -> "eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+" to "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc"
      else -> "\\b(?:(?:25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\.){3}(?:25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\b" to "127.0.0.1"
    }
    val matched = Regex(pattern).containsMatchIn(sample)
    return ToolExecutionResult(
      "ai_regex_assistant",
      true,
      "Regex for '$target' (sample match=$matched)",
      listOf("Pattern" to pattern, "Test Sample" to sample, "Match" to matched.toString()),
      pattern,
    )
  }

  private fun tokenEstimator(text: String): ToolExecutionResult {
    val approxTokens = ((text.length / 3.8).toInt()).coerceAtLeast(1)
    val rows = listOf(
      "Characters" to "${text.length}",
      "Estimated Tokens" to "~$approxTokens tokens",
      "GPT-4o-mini (Input est.)" to "$${"%.6f".format(approxTokens * 0.00000015)}",
      "Gemini 2.5 Flash (Input est.)" to "$${"%.6f".format(approxTokens * 0.000000075)}",
      "Claude 3.5 Sonnet (Input est.)" to "$${"%.6f".format(approxTokens * 0.000003)}",
    )
    return ToolExecutionResult("ai_token_estimator", true, "~$approxTokens estimated tokens", rows)
  }

  private fun apiTester(params: Map<String, String>): ToolExecutionResult {
    val method = params["method"].orEmpty().ifBlank { "GET" }
    val url = params["url"].orEmpty().ifBlank { "https://httpbin.org/get" }
    val headers = params["headers"].orEmpty()
    val body = params["body"].orEmpty()
    val res = AdvancedAndroidTools.runHttpRequest(method, url, headers, body)
    return ToolExecutionResult(
      toolId = "dev_api_tester",
      success = res.error == null && res.statusCode in 200..399,
      summary = if (res.error != null) "Error: ${res.error}" else "$method $url -> HTTP ${res.statusCode} (${res.latencyMs}ms)",
      rows = listOf("Status" to "${res.statusCode}", "Latency" to "${res.latencyMs} ms") + res.headers.take(6),
      rawOutput = res.bodyPreview,
    )
  }

  private fun logcatSnapshot(level: String): ToolExecutionResult {
    val lines = AdvancedAndroidTools.readLogcatSnapshot(level.ifBlank { "I" }, 120)
    return ToolExecutionResult(
      toolId = "dev_logcat_snapshot",
      success = true,
      summary = "${lines.size} logcat line(s) [${level.ifBlank { "I" }}]",
      rows = listOf("Filter Level" to level.ifBlank { "I" }, "Lines Captured" to "${lines.size}"),
      rawOutput = lines.joinToString("\n"),
    )
  }
}
