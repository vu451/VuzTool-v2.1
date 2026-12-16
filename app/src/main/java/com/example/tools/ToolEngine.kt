package com.example.tools

import android.content.Context
import android.util.Base64
import com.example.data.local.PluginEntity
import com.example.data.local.PluginGrantDao
import com.example.data.local.SystemDao
import com.example.data.model.ToolCategory
import com.example.data.model.ToolExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ToolEngine(
  context: Context,
  private val pluginHttp: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(12, TimeUnit.SECONDS)
    .build(),
  private val allowHttpInTests: Boolean = false,
) {
  private val netExec = NetworkToolsExecutor(context)
  private val secExec = SecurityAndPrivacyExecutor(context)
  private val sysExec = SystemAndDiagExecutor(context)
  private val devExec = DevFileAndAiExecutor(context)

  suspend fun executeTool(
    toolId: String,
    params: Map<String, String>,
    aiCall: (suspend (String) -> String)? = null,
  ): ToolExecutionResult = withContext(Dispatchers.IO) {
    val def = ToolDefinitions.find(toolId)
      ?: return@withContext ToolExecutionResult(toolId, false, "Tool not found: $toolId")

    // Merge defaults for omitted optional/default parameters
    val merged = buildMap {
      def.params.forEach { p ->
        val provided = params[p.key]
        put(p.key, if (!provided.isNullOrBlank()) provided else p.defaultValue)
      }
      params.forEach { (k, v) -> if (!containsKey(k)) put(k, v) }
    }

    when (def.category) {
      ToolCategory.NETWORK -> netExec.execute(toolId, merged)
      ToolCategory.CYBERSECURITY, ToolCategory.PRIVACY -> secExec.execute(toolId, merged)
      ToolCategory.SYSTEM, ToolCategory.DIAGNOSTIC -> sysExec.execute(toolId, merged)
      ToolCategory.DEVELOPER, ToolCategory.FILE, ToolCategory.AI -> devExec.execute(toolId, merged, aiCall)
    }
  }

  /**
   * Executes a Play-Policy compliant declarative JSON workflow plugin (zero dynamic code loading).
   * Supported actions:
   * - "http_get_status"
   * - "http_get_json_pick"
   * - "http_headers_audit"
   * - "multi_hash"
   * - "text_hash_sha256"
   * - "jwt_decode"
   * - "webhook_post_json"
   */
  suspend fun executePlugin(
    plugin: PluginEntity,
    input: String,
    grantDao: PluginGrantDao? = null,
    systemDao: SystemDao? = null,
  ): ToolExecutionResult =
    withContext(Dispatchers.IO) {
      val start = System.currentTimeMillis()
      val cleanInput = input.trim()
      val spec = runCatching { JSONObject(plugin.workflowJson) }.getOrNull()
        ?: return@withContext ToolExecutionResult(plugin.id, false, "Invalid plugin workflow JSON.")
      val action = spec.optString("action")
      val requiredCap = PluginSandboxEnforcer.requiredCapabilityForAction(action)
      val sandboxCheck = PluginSandboxEnforcer.checkAndEnforce(
        plugin = plugin,
        required = requiredCap,
        grantDao = grantDao,
        systemDao = systemDao,
      )
      if (!sandboxCheck.allowed) {
        return@withContext ToolExecutionResult(plugin.id, false, sandboxCheck.reason)
      }
      runCatching {
        when (action) {
          "http_get_status" -> {
            val rawUrl = resolveUrl(spec.optString("url"), cleanInput)
            val req = Request.Builder().url(rawUrl).header("User-Agent", "VuzTool/${com.example.BuildConfig.VERSION_NAME}").get().build()
            pluginHttp.newCall(req).execute().use { resp ->
              ToolExecutionResult(
                plugin.id,
                resp.isSuccessful,
                "Plugin ${plugin.name}: HTTP ${resp.code}",
                listOf("Endpoint" to sanitizeUrlForLog(rawUrl), "Status" to "${resp.code}"),
                resp.body?.string().orEmpty().take(1200),
                System.currentTimeMillis() - start,
              )
            }
          }

          "http_get_json_pick" -> {
            val rawUrl = resolveUrl(spec.optString("url"), cleanInput)
            val fieldsArr = spec.optJSONArray("fields") ?: JSONArray()
            val req = Request.Builder()
              .url(rawUrl)
              .header("Accept", "application/json")
              .header("User-Agent", "VuzTool/${com.example.BuildConfig.VERSION_NAME}")
              .get()
              .build()
            pluginHttp.newCall(req).execute().use { resp ->
              val body = resp.body?.string().orEmpty()
              if (!resp.isSuccessful) {
                return@withContext ToolExecutionResult(
                  plugin.id,
                  false,
                  "HTTP ${resp.code} from ${sanitizeUrlForLog(rawUrl)}",
                  listOf("Endpoint" to sanitizeUrlForLog(rawUrl), "HTTP" to "${resp.code}"),
                  body.take(800),
                  System.currentTimeMillis() - start,
                )
              }
              val root = JSONObject(body)
              val rows = mutableListOf<Pair<String, String>>()
              for (i in 0 until fieldsArr.length()) {
                val path = fieldsArr.optString(i)
                if (path.isNotBlank()) {
                  rows.add(path to extractJsonPath(root, path))
                }
              }
              if (rows.isEmpty()) {
                rows.add("Keys" to root.keys().asSequence().toList().joinToString(", "))
              }
              ToolExecutionResult(
                plugin.id,
                true,
                "${plugin.name}: ${rows.firstOrNull()?.second ?: "OK"}",
                rows,
                root.toString(2).take(1600),
                System.currentTimeMillis() - start,
              )
            }
          }

          "http_headers_audit" -> {
            val rawUrl = resolveUrl(spec.optString("url"), cleanInput)
            val req = Request.Builder().url(rawUrl).header("User-Agent", "VuzTool/${com.example.BuildConfig.VERSION_NAME}").get().build()
            pluginHttp.newCall(req).execute().use { resp ->
              val expectedHeaders = listOf(
                "Strict-Transport-Security",
                "Content-Security-Policy",
                "X-Frame-Options",
                "X-Content-Type-Options",
                "Referrer-Policy",
                "Permissions-Policy",
              )
              var score = 0
              val rows = mutableListOf("Target" to sanitizeUrlForLog(rawUrl), "HTTP" to "${resp.code}")
              expectedHeaders.forEach { h ->
                val v = resp.header(h)
                if (!v.isNullOrBlank()) {
                  score++
                  rows.add(h to v.take(90))
                } else {
                  rows.add(h to "MISSING")
                }
              }
              rows.add("Security Score" to "$score / ${expectedHeaders.size}")
              ToolExecutionResult(
                plugin.id,
                true,
                "Headers Audit: $score/${expectedHeaders.size} passed",
                rows,
                rows.joinToString("\n") { "${it.first}: ${it.second}" },
                System.currentTimeMillis() - start,
              )
            }
          }

          "multi_hash" -> {
            val bytes = cleanInput.toByteArray(StandardCharsets.UTF_8)
            val sha256 = digestHex("SHA-256", bytes)
            val sha512 = digestHex("SHA-512", bytes)
            val md5 = digestHex("MD5", bytes)
            val b64 = runCatching {
              Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            }.getOrElse { java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) }
            val rows = listOf(
              "Length" to "${bytes.size} bytes",
              "SHA-256" to sha256,
              "SHA-512" to sha512,
              "MD5" to md5,
              "Base64URL" to b64,
            )
            ToolExecutionResult(
              plugin.id,
              true,
              "Multi-Hash (${bytes.size} bytes)",
              rows,
              rows.joinToString("\n") { "${it.first}: ${it.second}" },
              System.currentTimeMillis() - start,
            )
          }

          "jwt_decode" -> {
            val parts = cleanInput.split(".")
            require(parts.size >= 2) { "JWT must have header.payload[.signature]" }
            val headerStr = decodeBase64UrlUtf8(parts[0])
            val payloadStr = decodeBase64UrlUtf8(parts[1])
            val payloadObj = runCatching { JSONObject(payloadStr) }.getOrNull()
            val expSec = payloadObj?.optLong("exp", 0L) ?: 0L
            val nowSec = System.currentTimeMillis() / 1000L
            val expiryStatus = when {
              expSec <= 0L -> "No exp claim"
              expSec < nowSec -> "EXPIRED (${nowSec - expSec}s ago)"
              else -> "VALID (${(expSec - nowSec) / 3600}h remaining)"
            }
            val rows = listOf(
              "Algorithm" to (runCatching { JSONObject(headerStr).optString("alg") }.getOrDefault("-")),
              "Subject (sub)" to (payloadObj?.optString("sub").orEmpty().ifBlank { "-" }),
              "Expiry" to expiryStatus,
              "Has Signature" to (parts.size == 3 && parts[2].isNotBlank()).toString(),
            )
            ToolExecutionResult(
              plugin.id,
              true,
              "JWT: $expiryStatus",
              rows,
              "HEADER:\n$headerStr\n\nPAYLOAD:\n$payloadStr",
              System.currentTimeMillis() - start,
            )
          }

          "webhook_post_json" -> {
            val rawUrl = resolveUrl(spec.optString("url"), cleanInput)
            val msg = spec.optString("message", "Vuz Tool webhook ping")
              .replace("{{input}}", cleanInput)
            val payload = JSONObject()
              .put("source", "Vuz Tool v${com.example.BuildConfig.VERSION_NAME}")
              .put("content", msg)
              .put("text", msg)
              .put("timestamp", System.currentTimeMillis())
              .toString()
            val req = Request.Builder()
              .url(rawUrl)
              .header("Content-Type", "application/json")
              .post(payload.toRequestBody("application/json".toMediaType()))
              .build()
            pluginHttp.newCall(req).execute().use { resp ->
              ToolExecutionResult(
                plugin.id,
                resp.isSuccessful,
                "Webhook HTTP ${resp.code}",
                listOf("Target" to sanitizeUrlForLog(rawUrl), "Status" to "${resp.code}"),
                resp.body?.string().orEmpty().take(800),
                System.currentTimeMillis() - start,
              )
            }
          }

          "text_hash_sha256" -> {
            val res = secExec.execute("sec_hash_gen", mapOf("input" to cleanInput))
            res.copy(toolId = plugin.id, summary = "Plugin ${plugin.name}: ${res.summary}")
          }

          else -> ToolExecutionResult(plugin.id, false, "Unsupported declarative action: $action")
        }
      }.getOrElse { e ->
        ToolExecutionResult(plugin.id, false, "Plugin error: ${e.message}")
      }
    }

  private fun resolveUrl(template: String, input: String): String {
    val cleanTemplate = template.trim()
    val replaced = if (cleanTemplate.contains("{{input}}")) {
      val stripped = input.removePrefix("https://").removePrefix("http://")
      if (cleanTemplate.startsWith("https://{{input}}") || cleanTemplate.startsWith("http://{{input}}")) {
        cleanTemplate.replace("{{input}}", stripped)
      } else {
        cleanTemplate.replace("{{input}}", input)
      }
    } else {
      cleanTemplate
    }
    val uri = URI(replaced)
    val scheme = uri.scheme?.lowercase().orEmpty()
    if (!allowHttpInTests) {
      require(scheme == "https") { "Declarative plugins require HTTPS endpoints" }
    } else {
      require(scheme == "https" || scheme == "http") { "Invalid HTTP/HTTPS URL" }
    }
    require(!uri.host.isNullOrBlank()) { "Endpoint host cannot be blank" }
    return replaced
  }

  private fun sanitizeUrlForLog(rawUrl: String): String {
    val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return rawUrl
    val path = uri.path.orEmpty()
    val maskedPath = if (path.length > 36) path.take(24) + "•••" else path
    return "${uri.scheme}://${uri.host}$maskedPath"
  }

  private fun extractJsonPath(root: JSONObject, path: String): String {
    var cur: Any? = root
    for (segment in path.split(".")) {
      cur = when (cur) {
        is JSONObject -> cur.opt(segment)
        else -> null
      }
      if (cur == null) return "-"
    }
    return cur.toString().ifBlank { "-" }
  }

  private fun digestHex(algo: String, bytes: ByteArray): String =
    MessageDigest.getInstance(algo).digest(bytes).joinToString("") { "%02x".format(it) }

  private fun decodeBase64UrlUtf8(part: String): String {
    val padLen = (4 - part.length % 4) % 4
    val padded = part + "=".repeat(padLen)
    val bytes = runCatching {
      Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP)
    }.getOrElse {
      java.util.Base64.getUrlDecoder().decode(part)
    }
    return String(bytes, StandardCharsets.UTF_8)
  }
}
