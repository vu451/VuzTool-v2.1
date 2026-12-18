package com.example.tools

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets

data class PyCliArgumentSpec(
  val flags: String,
  val help: String = "",
  val defaultValue: String = "",
)

data class CustomPyToolEntry(
  val id: String,
  val name: String,
  val filename: String,
  val sha256: String,
  val sizeBytes: Long,
  val summary: String,
  val parsedArgs: List<PyCliArgumentSpec> = emptyList(),
  val addedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Manages user-imported & custom `.py` scripts inside app-private `filesDir/custom_py_tools/`.
 * Zero storage permissions required (uses Android SAF OpenDocument or in-app editor).
 * Extracts docstrings and argparse flags for visual form execution and SHA-256 Termux push.
 */
object CustomPyToolStore {

  private const val DIR_NAME = "custom_py_tools"
  private const val INDEX_FILE = "index.json"
  private const val MAX_SCRIPT_BYTES = 2 * 1024 * 1024 // 2 MB cap
  private val safeFilenameRegex = Regex("""^[a-zA-Z0-9._-]{1,64}\.py$""")
  private val docstringRegex = Regex("""^\s*(?:""" + "\"\"\"" + """([\s\S]*?)""" + "\"\"\"" + """|'''([\s\S]*?)''')""")
  private val argParseRegex = Regex("""add_argument\(\s*(['"][^)]+?['"])([^)]*)\)""")
  private val helpAttrRegex = Regex("""help\s*=\s*['"]([^'"]+)['"]""")
  private val defaultAttrRegex = Regex("""default\s*=\s*(['"][^'"]*['"]|[0-9.]+|True|False)""")

  private fun baseDir(context: Context): File = File(context.filesDir, DIR_NAME).apply { mkdirs() }

  private fun indexFile(context: Context): File = File(baseDir(context), INDEX_FILE)

  fun isValidPyFilename(name: String): Boolean {
    val clean = name.trim()
    return safeFilenameRegex.matches(clean) && !clean.contains("..")
  }

  fun sanitizeFilename(rawName: String): String {
    val base = rawName.trim().substringAfterLast('/').substringAfterLast('\\')
    val clean = buildString {
      for (ch in base) {
        if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-') append(ch) else append('_')
      }
    }.trim('_').take(60)
    val withExt = if (clean.endsWith(".py", ignoreCase = true)) clean.dropLast(3) + ".py" else "${clean.ifBlank { "custom_tool" }}.py"
    return if (isValidPyFilename(withExt)) withExt else "custom_tool.py"
  }

  fun extractDocSummary(source: String): String {
    val m = docstringRegex.find(source.trimStart().removePrefix("#!/usr/bin/env python3").trimStart())
    val doc = m?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }.orEmpty()
    val firstLine = doc.lines().firstOrNull { ln ->
      val t = ln.trim()
      t.isNotEmpty() && !t.startsWith("=") && !t.startsWith("-")
    }?.trim().orEmpty()
    return firstLine.take(140)
  }

  fun extractArgSpecs(source: String): List<PyCliArgumentSpec> {
    return argParseRegex.findAll(source).take(12).map { m ->
      val flags = m.groupValues[1].replace("'", "").replace("\"", "").trim()
      val rest = m.groupValues[2]
      val help = helpAttrRegex.find(rest)?.groupValues?.getOrNull(1).orEmpty()
      val defVal = defaultAttrRegex.find(rest)?.groupValues?.getOrNull(1).orEmpty().trim('\'', '"')
      PyCliArgumentSpec(flags = flags, help = help, defaultValue = defVal)
    }.toList()
  }

  fun listCustomTools(context: Context): List<CustomPyToolEntry> {
    val idxFile = indexFile(context)
    if (!idxFile.isFile()) return emptyList()
    return runCatching {
      val arr = JSONArray(idxFile.readText(StandardCharsets.UTF_8))
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.getJSONObject(i)
          val fn = obj.getString("filename")
          if (!File(baseDir(context), fn).isFile()) continue
          val argsArr = obj.optJSONArray("parsedArgs") ?: JSONArray()
          val args = buildList {
            for (j in 0 until argsArr.length()) {
              val a = argsArr.getJSONObject(j)
              add(
                PyCliArgumentSpec(
                  flags = a.optString("flags"),
                  help = a.optString("help"),
                  defaultValue = a.optString("defaultValue"),
                ),
              )
            }
          }
          add(
            CustomPyToolEntry(
              id = obj.optString("id", fn.removeSuffix(".py")),
              name = obj.optString("name", fn),
              filename = fn,
              sha256 = obj.optString("sha256"),
              sizeBytes = obj.optLong("sizeBytes", 0L),
              summary = obj.optString("summary", ""),
              parsedArgs = args,
              addedAtMs = obj.optLong("addedAtMs", 0L),
            ),
          )
        }
      }.sortedByDescending { it.addedAtMs }
    }.getOrDefault(emptyList())
  }

  fun importFromUri(context: Context, uri: Uri, displayName: String? = null): Result<CustomPyToolEntry> = runCatching {
    val resolvedName = displayName?.takeIf { it.isNotBlank() }
      ?: uri.lastPathSegment?.substringAfterLast('/')
      ?: "imported_tool.py"
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
      val chunk = input.readBytes()
      require(chunk.size <= MAX_SCRIPT_BYTES) { "Script vượt quá giới hạn 2 MB." }
      chunk
    } ?: error("Không thể đọc nội dung tệp đã chọn.")
    saveCustomScript(context, resolvedName, bytes).getOrThrow()
  }

  fun saveCustomScript(
    context: Context,
    rawFilename: String,
    bytes: ByteArray,
    displayTitle: String? = null,
  ): Result<CustomPyToolEntry> = runCatching {
    require(bytes.isNotEmpty()) { "Nội dung script Python đang trống." }
    require(bytes.size <= MAX_SCRIPT_BYTES) { "Script vượt quá giới hạn 2 MB." }
    val filename = sanitizeFilename(rawFilename)
    require(isValidPyFilename(filename)) { "Tên file .py không hợp lệ: $rawFilename" }

    val text = bytes.toString(StandardCharsets.UTF_8)
    val sha = VuzScriptManager.sha256Hex(bytes)
    val dest = File(baseDir(context), filename)
    dest.writeBytes(bytes)

    val entry = CustomPyToolEntry(
      id = filename.removeSuffix(".py"),
      name = displayTitle?.trim()?.takeIf { it.isNotEmpty() } ?: filename,
      filename = filename,
      sha256 = sha,
      sizeBytes = bytes.size.toLong(),
      summary = extractDocSummary(text).ifBlank { "Custom Python tool ($filename)" },
      parsedArgs = extractArgSpecs(text),
      addedAtMs = System.currentTimeMillis(),
    )
    val remaining = listCustomTools(context).filterNot { it.filename == filename }
    writeIndex(context, listOf(entry) + remaining)
    entry
  }

  fun readScriptBytes(context: Context, filename: String): ByteArray? {
    if (!isValidPyFilename(filename)) return null
    val f = File(baseDir(context), filename)
    return if (f.isFile()) f.readBytes() else null
  }

  fun deleteCustomTool(context: Context, filename: String): Boolean {
    if (!isValidPyFilename(filename)) return false
    val f = File(baseDir(context), filename)
    val deleted = !f.exists() || f.delete()
    val updated = listCustomTools(context).filterNot { it.filename == filename }
    writeIndex(context, updated)
    return deleted
  }

  private fun writeIndex(context: Context, items: List<CustomPyToolEntry>) {
    val arr = JSONArray()
    for (item in items) {
      val argsArr = JSONArray()
      item.parsedArgs.forEach { a ->
        argsArr.put(
          JSONObject()
            .put("flags", a.flags)
            .put("help", a.help)
            .put("defaultValue", a.defaultValue),
        )
      }
      arr.put(
        JSONObject()
          .put("id", item.id)
          .put("name", item.name)
          .put("filename", item.filename)
          .put("sha256", item.sha256)
          .put("sizeBytes", item.sizeBytes)
          .put("summary", item.summary)
          .put("parsedArgs", argsArr)
          .put("addedAtMs", item.addedAtMs),
      )
    }
    indexFile(context).writeText(arr.toString(2), StandardCharsets.UTF_8)
  }
}
