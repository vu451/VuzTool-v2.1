package com.example.tools

import android.content.Context
import com.example.data.local.PluginEntity
import com.example.data.model.ToolCategory
import com.example.data.model.ToolExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

class ToolEngine(context: Context) {
  private val netExec = NetworkToolsExecutor(context)
  private val secExec = SecurityAndPrivacyExecutor(context)
  private val sysExec = SystemAndDiagExecutor(context)
  private val devExec = DevFileAndAiExecutor(context)
  private val pluginHttp = OkHttpClient.Builder()
    .connectTimeout(6, TimeUnit.SECONDS)
    .readTimeout(8, TimeUnit.SECONDS)
    .build()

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
   * Supported actions: "http_get_status", "text_hash_sha256".
   */
  suspend fun executePlugin(plugin: PluginEntity, input: String): ToolExecutionResult =
    withContext(Dispatchers.IO) {
      if (!plugin.isTrusted || !plugin.isEnabled) {
        return@withContext ToolExecutionResult(plugin.id, false, "Plugin must be trusted and enabled first.")
      }
      val start = System.currentTimeMillis()
      runCatching {
        val spec = JSONObject(plugin.workflowJson)
        val action = spec.optString("action")
        when (action) {
          "http_get_status" -> {
            val rawUrl = spec.optString("url").replace("{{input}}", input.trim())
            val uri = URI(rawUrl)
            require(uri.scheme == "https") { "Declarative plugins require HTTPS endpoints" }
            val req = Request.Builder().url(rawUrl).get().build()
            pluginHttp.newCall(req).execute().use { resp ->
              ToolExecutionResult(
                plugin.id,
                resp.isSuccessful,
                "Plugin ${plugin.name}: HTTP ${resp.code}",
                listOf("Endpoint" to rawUrl, "Status" to "${resp.code}"),
                resp.body?.string().orEmpty().take(1000),
                System.currentTimeMillis() - start,
              )
            }
          }
          "text_hash_sha256" -> {
            val res = secExec.execute("sec_hash_gen", mapOf("input" to input))
            res.copy(toolId = plugin.id, summary = "Plugin ${plugin.name}: ${res.summary}")
          }
          else -> ToolExecutionResult(plugin.id, false, "Unsupported declarative action: $action")
        }
      }.getOrElse { e ->
        ToolExecutionResult(plugin.id, false, "Plugin error: ${e.message}")
      }
    }
}
