package com.example.tools

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.view.WindowManager
import com.example.data.remote.VuzServerClient
import com.example.data.model.ToolExecutionResult
import com.example.security.CryptoVault
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetAddress
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import java.net.URL

class SystemAndDiagExecutor(
  private val context: Context,
  private val serverClient: VuzServerClient = VuzServerClient(),
) {
  fun execute(toolId: String, params: Map<String, String>): ToolExecutionResult {
    val start = System.currentTimeMillis()
    val res = runCatching {
      when (toolId) {
        "sys_device_info" -> deviceInfo()
        "sys_memory_monitor" -> memoryMonitor()
        "sys_storage_analyzer" -> storageAnalyzer()
        "sys_battery_health" -> batteryHealth()
        "sys_sensor_inventory" -> sensorInventory()
        "sys_display_metrics" -> displayMetrics()
        "sys_env_props" -> envProps()
        "sys_cpu_uptime" -> cpuUptime()
        "diag_full_report" -> fullDiagReport()
        "diag_dns_health" -> dnsHealth()
        "diag_keystore_check" -> keystoreCheck()
        "diag_db_integrity" -> dbIntegrity()
        "diag_backend_probe" -> backendProbe(params["url"].orEmpty())
        "diag_benchmark_cpu" -> benchmarkSha256()
        "sys_hardware_telemetry" -> AdvancedAndroidTools.hardwareTelemetry(context)
        "sys_privilege_probe" -> privilegeProbe()
        "diag_apk_inventory" -> apkInventory()
        else -> ToolExecutionResult(toolId, false, "Unknown system/diag tool: $toolId")
      }
    }.getOrElse { e ->
      ToolExecutionResult(toolId, false, "Error: ${e.message}")
    }
    if (!res.success && toolId.startsWith("diag_")) {
      NotificationRouter.notify(context, "⚠️ Vuz Tool Diag [$toolId]: ${res.summary.take(240)}")
    }
    return res.copy(durationMs = System.currentTimeMillis() - start)
  }

  private fun privilegeProbe(): ToolExecutionResult {
    val snap = PrivilegeAndTermuxBridge.inspectPrivileges(context)
    val rows = listOf(
      "Active Tier" to snap.activeTier.labelEn,
      "Shizuku Installed" to snap.shizukuInstalled.toString(),
      "Shizuku Binder" to snap.shizukuBinderAlive.toString(),
      "Shizuku Granted" to snap.shizukuPermissionGranted.toString(),
      "Shizuku UID" to "${snap.shizukuUid}",
      "Root (su)" to snap.rootAvailable.toString(),
      "WRITE_SECURE_SETTINGS" to snap.writeSecureSettingsGranted.toString(),
      "Termux Installed" to snap.termuxInstalled.toString(),
      "Draw Overlays (HUD)" to snap.canDrawOverlays.toString(),
    )
    return ToolExecutionResult("sys_privilege_probe", true, "Tier: ${snap.activeTier.labelEn}", rows)
  }

  private fun apkInventory(): ToolExecutionResult {
    val apps = AdvancedAndroidTools.listInstalledPackages(context, includeSystem = false)
    val rows = apps.take(25).map { a ->
      "${a.appName} (${a.versionName})" to "API ${a.targetSdk} • ${a.permissionsCount} perms • ${"%.1f".format(a.sizeMb)}MB"
    }
    val raw = apps.take(15).joinToString("\n") { "${it.packageName} | SHA256=${it.signingSha256.take(16)}..." }
    return ToolExecutionResult("diag_apk_inventory", true, "Found ${apps.size} user APK packages", rows, raw)
  }

  private fun deviceInfo(): ToolExecutionResult {
    val rows = listOf(
      "Manufacturer / Model" to "${Build.MANUFACTURER} ${Build.MODEL}",
      "Brand / Device" to "${Build.BRAND} / ${Build.DEVICE}",
      "Android Version" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
      "Security Patch" to Build.VERSION.SECURITY_PATCH,
      "Supported ABIs" to Build.SUPPORTED_ABIS.joinToString(", "),
      "Kernel / OS Arch" to "${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")})",
    )
    return ToolExecutionResult("sys_device_info", true, "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE}", rows)
  }

  private fun memoryMonitor(): ToolExecutionResult {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val mi = ActivityManager.MemoryInfo()
    am.getMemoryInfo(mi)
    val rt = Runtime.getRuntime()
    val mb = 1024L * 1024L
    val jvmUsed = (rt.totalMemory() - rt.freeMemory()) / mb
    val jvmMax = rt.maxMemory() / mb
    val rows = listOf(
      "System Total RAM" to "${mi.totalMem / mb} MB",
      "System Available RAM" to "${mi.availMem / mb} MB",
      "Low Memory State" to mi.lowMemory.toString(),
      "JVM Heap Used / Max" to "$jvmUsed MB / $jvmMax MB",
    )
    return ToolExecutionResult("sys_memory_monitor", true, "Available RAM: ${mi.availMem / mb} / ${mi.totalMem / mb} MB", rows)
  }

  private fun storageAnalyzer(): ToolExecutionResult {
    val stat = StatFs(Environment.getDataDirectory().path)
    val gb = 1024.0 * 1024.0 * 1024.0
    val total = stat.totalBytes / gb
    val avail = stat.availableBytes / gb
    val used = total - avail
    val rows = listOf(
      "Internal Partition" to Environment.getDataDirectory().path,
      "Total" to "${"%.2f".format(total)} GB",
      "Used" to "${"%.2f".format(used)} GB",
      "Available" to "${"%.2f".format(avail)} GB",
      "Block Size" to "${stat.blockSizeLong} bytes",
    )
    return ToolExecutionResult("sys_storage_analyzer", true, "${"%.2f".format(avail)} GB free of ${"%.2f".format(total)} GB", rows)
  }

  private fun batteryHealth(): ToolExecutionResult {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
    val tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
    val voltMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
    val status = when (intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
      BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
      BatteryManager.BATTERY_STATUS_FULL -> "Full"
      BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
      else -> "Unknown"
    }
    val rows = listOf(
      "Level" to "$pct%",
      "Status" to status,
      "Temperature" to "${"%.1f".format(tempC)} °C",
      "Voltage" to "$voltMv mV",
      "Technology" to (intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY) ?: "-"),
    )
    return ToolExecutionResult("sys_battery_health", true, "Battery $pct% ($status, ${"%.1f".format(tempC)}°C)", rows)
  }

  private fun sensorInventory(): ToolExecutionResult {
    val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    val sensors = sm.getSensorList(Sensor.TYPE_ALL)
    val rows = sensors.take(25).map { s -> s.name to "${s.vendor} (${s.power} mA)" }
    return ToolExecutionResult("sys_sensor_inventory", true, "Detected ${sensors.size} hardware sensors", rows)
  }

  private fun displayMetrics(): ToolExecutionResult {
    val dm = context.resources.displayMetrics
    @Suppress("DEPRECATION")
    val refreshRate = runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.display.refreshRate
      } else {
        (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.refreshRate
      }
    }.getOrDefault(60f)
    val rows = listOf(
      "Resolution (px)" to "${dm.widthPixels} x ${dm.heightPixels}",
      "Density DPI" to "${dm.densityDpi} dpi (scale ${dm.density})",
      "Font Scale" to "${context.resources.configuration.fontScale}",
      "Refresh Rate" to "${"%.1f".format(refreshRate)} Hz",
    )
    return ToolExecutionResult("sys_display_metrics", true, "${dm.widthPixels}x${dm.heightPixels} @ ${"%.0f".format(refreshRate)}Hz", rows)
  }

  private fun envProps(): ToolExecutionResult {
    val env = System.getenv().entries.take(15).map { (k, v) ->
      val masked = if (k.contains("KEY", true) || k.contains("SECRET", true) || k.contains("TOKEN", true)) "***" else v.take(60)
      "ENV:$k" to masked
    }
    val props = listOf("java.vm.version", "os.name", "os.arch", "user.language", "file.encoding").map { k ->
      "PROP:$k" to (System.getProperty(k) ?: "-")
    }
    return ToolExecutionResult("sys_env_props", true, "Loaded ${env.size + props.size} environment entries", props + env)
  }

  private fun cpuUptime(): ToolExecutionResult {
    val cores = Runtime.getRuntime().availableProcessors()
    val uptimeSec = SystemClock.elapsedRealtime() / 1000
    val hrs = uptimeSec / 3600
    val mins = (uptimeSec % 3600) / 60
    val rows = listOf(
      "CPU Cores" to "$cores",
      "System Uptime" to "${hrs}h ${mins}m (${uptimeSec}s)",
      "Primary ABI" to Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
    )
    return ToolExecutionResult("sys_cpu_uptime", true, "$cores CPU cores • Uptime ${hrs}h ${mins}m", rows)
  }

  private fun fullDiagReport(): ToolExecutionResult {
    val dev = deviceInfo()
    val mem = memoryMonitor()
    val stor = storageAnalyzer()
    val ks = keystoreCheck()
    val rows = dev.rows + mem.rows + stor.rows + ks.rows
    return ToolExecutionResult(
      "diag_full_report",
      true,
      "Diagnostic report OK (${rows.size} metrics)",
      rows,
      rows.joinToString("\n") { "${it.first}: ${it.second}" },
    )
  }

  private fun dnsHealth(): ToolExecutionResult {
    val hosts = listOf("1.1.1.1", "dns.google", "github.com")
    val rows = hosts.map { h ->
      val t0 = System.currentTimeMillis()
      val ok = runCatching { InetAddress.getByName(h).hostAddress }.getOrNull()
      val dt = System.currentTimeMillis() - t0
      h to if (ok != null) "OK ($ok in ${dt}ms)" else "FAIL"
    }
    return ToolExecutionResult("diag_dns_health", rows.any { it.second.startsWith("OK") }, "Checked ${hosts.size} targets", rows)
  }

  private fun keystoreCheck(): ToolExecutionResult {
    val (hw, msg) = CryptoVault.checkKeystoreIntegrity()
    return ToolExecutionResult(
      "diag_keystore_check",
      true,
      msg,
      listOf("Keystore Status" to msg, "Hardware Backed" to hw.toString()),
    )
  }

  private fun dbIntegrity(): ToolExecutionResult {
    val dbFile: File = context.getDatabasePath("vuz_tool_core.db")
    val sizeKb = if (dbFile.exists()) dbFile.length() / 1024 else 0L
    val rows = listOf(
      "Database File" to dbFile.name,
      "Exists" to dbFile.exists().toString(),
      "Size" to "$sizeKb KB",
      "Readable / Writable" to "${dbFile.canRead()} / ${dbFile.canWrite()}",
    )
    return ToolExecutionResult("diag_db_integrity", true, "SQLite DB $sizeKb KB", rows)
  }

  private fun backendProbe(rawUrl: String): ToolExecutionResult {
    val url = rawUrl.trim().ifBlank { "http://127.0.0.1:8787" }
    val res = runBlocking { serverClient.probeHealth(url) }
    return ToolExecutionResult(
      "diag_backend_probe",
      res.reachable,
      if (res.reachable) "Backend reachable (${res.latencyMs}ms)" else "Backend unreachable: ${res.detail}",
      listOf("URL" to url, "HTTP Status" to "${res.statusCode}", "Latency" to "${res.latencyMs} ms", "Detail" to res.detail),
    )
  }

  private fun benchmarkSha256(): ToolExecutionResult {
    val md = MessageDigest.getInstance("SHA-256")
    val payload = ByteArray(1024) { (it % 251).toByte() }
    val iterations = 25_000
    val t0 = System.nanoTime()
    repeat(iterations) { md.digest(payload) }
    val elapsedMs = ((System.nanoTime() - t0) / 1_000_000).coerceAtLeast(1)
    val opsPerSec = (iterations * 1000L) / elapsedMs
    return ToolExecutionResult(
      "diag_benchmark_cpu",
      true,
      "$opsPerSec SHA-256 KB/s (${elapsedMs}ms)",
      listOf("Iterations (1KB)" to "$iterations", "Elapsed" to "$elapsedMs ms", "Throughput" to "$opsPerSec ops/s"),
    )
  }
}
