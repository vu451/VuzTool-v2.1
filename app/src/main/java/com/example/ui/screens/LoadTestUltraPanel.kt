package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.AppLanguage
import com.example.tools.*
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun LoadTestUltraPanel(
  language: AppLanguage,
  onPushToVuzBot: ((String) -> Unit)? = null,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val engine = remember { LoadTestUltraEngine() }
  val snapshot by engine.snapshot.collectAsStateWithLifecycle()

  var urlInput by rememberSaveable { mutableStateOf("http://127.0.0.1:8790/healthz") }
  var allowlistInput by rememberSaveable { mutableStateOf("127.0.0.1, localhost") }
  var ownerConfirmed by rememberSaveable { mutableStateOf(false) }
  var selectedMethod by rememberSaveable { mutableStateOf(UltraHttpMethod.GET) }
  var selectedPattern by rememberSaveable { mutableStateOf(UltraLoadPattern.CONSTANT) }
  var workersFloat by rememberSaveable { mutableFloatStateOf(4f) }
  var durationFloat by rememberSaveable { mutableFloatStateOf(10f) }
  var rateLimitInput by rememberSaveable { mutableStateOf("0") }
  var retriesFloat by rememberSaveable { mutableFloatStateOf(1f) }
  var autoThrottle by rememberSaveable { mutableStateOf(true) }
  var circuitBreaker by rememberSaveable { mutableStateOf(true) }

  var showPayloadSection by rememberSaveable { mutableStateOf(false) }
  var headersInput by rememberSaveable { mutableStateOf("") }
  var jsonBodyInput by rememberSaveable { mutableStateOf("") }

  var preflightRunning by remember { mutableStateOf(false) }
  var preflightReport by remember { mutableStateOf<PreflightDiagnosticsReport?>(null) }
  var testRunning by remember { mutableStateOf(false) }
  var activeStopSignal by remember { mutableStateOf<AtomicBoolean?>(null) }
  var exportMessage by remember { mutableStateOf<String?>(null) }

  var monitorRunning by remember { mutableStateOf(false) }
  var monitorWarnMsInput by rememberSaveable { mutableStateOf("1500") }
  var monitorIntervalInput by rememberSaveable { mutableStateOf("5") }
  var monitorStateLabel by remember { mutableStateOf("OK") }
  var monitorLog by remember { mutableStateOf<List<String>>(emptyList()) }
  var monitorJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

  DisposableEffect(Unit) {
    onDispose {
      monitorJob?.cancel()
      activeStopSignal?.set(true)
    }
  }

  val liveTargetHost = remember(urlInput) { LoadTestUltraEngine.extractHost(urlInput) }
  val liveAllowlistSet = remember(allowlistInput) {
    allowlistInput.split(",").map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
  }
  val hostNeedsAllowlist = liveTargetHost.isNotBlank() && liveTargetHost !in liveAllowlistSet

  fun applyPreset(url: String, method: UltraHttpMethod, pattern: UltraLoadPattern, workers: Float, dur: Float) {
    urlInput = url
    val host = LoadTestUltraEngine.extractHost(url)
    if (host.isNotBlank()) {
      val current = allowlistInput.split(",").map { it.trim() }.filter { it.isNotBlank() }
      allowlistInput = (listOf(host, "127.0.0.1", "localhost") + current).distinctBy { it.lowercase() }.joinToString(", ")
    }
    selectedMethod = method
    selectedPattern = pattern
    workersFloat = workers
    durationFloat = dur
    engine.clearValidationError()
  }

  fun buildConfig(
    allowlistOverride: String = allowlistInput,
    ownerOverride: Boolean = ownerConfirmed,
  ): UltraLoadConfig {
    val hdrMap = headersInput.lines().mapNotNull { ln ->
      val idx = ln.indexOf(':')
      if (idx > 0) ln.substring(0, idx).trim() to ln.substring(idx + 1).trim() else null
    }.toMap()
    val allow = allowlistOverride.split(",").map { it.trim() }.filter { it.isNotBlank() }
    return UltraLoadConfig(
      targetUrl = LoadTestUltraEngine.normalizeUrl(urlInput),
      authorizedHostAllowlist = allow,
      ownerAuthorizationConfirmed = ownerOverride,
      method = selectedMethod,
      pattern = selectedPattern,
      workers = workersFloat.roundToInt().coerceIn(1, UltraLoadConfig.MAX_WORKERS),
      durationSeconds = durationFloat.roundToInt().coerceIn(1, UltraLoadConfig.MAX_DURATION_SEC),
      rateLimitRps = rateLimitInput.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0,
      retries = retriesFloat.roundToInt().coerceIn(0, 3),
      autoThrottle = autoThrottle,
      circuitBreakerEnabled = circuitBreaker,
      headers = hdrMap,
      jsonBody = jsonBodyInput.trim(),
    )
  }

  fun startUltraTest(addHost: String? = null, confirmOwner: Boolean = false) {
    var nextAllow = allowlistInput
    if (!addHost.isNullOrBlank()) {
      val current = allowlistInput.split(",").map { it.trim() }.filter { it.isNotBlank() }
      if (current.none { it.equals(addHost, ignoreCase = true) }) {
        nextAllow = (current + addHost).joinToString(", ")
        allowlistInput = nextAllow
      }
    }
    val nextOwner = ownerConfirmed || confirmOwner
    if (confirmOwner) ownerConfirmed = true
    val sig = AtomicBoolean(false)
    activeStopSignal = sig
    testRunning = true
    exportMessage = null
    engine.clearValidationError()
    scope.launch {
      engine.run(buildConfig(allowlistOverride = nextAllow, ownerOverride = nextOwner), stopSignal = sig)
      testRunning = false
      activeStopSignal = null
    }
  }

  fun shareOrCopy(title: String, content: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(title, content))
    exportMessage = VuzStrings.t(language, "Đã sao chép $title vào Clipboard.", "Copied $title to clipboard.")
    runCatching {
      val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, content)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      context.startActivity(Intent.createChooser(intent, title))
    }
  }

  CyberCard(accentColor = NeonCyan) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
        Icon(Icons.Filled.Speed, contentDescription = null, tint = NeonCyan)
        Text(
          text = stringResource(R.string.loadtest_ultra_title),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
        )
      }
      NeonBadge("NATIVE • NO TERMUX", EmeraldSuccess)
    }
    Spacer(Modifier.height(4.dp))
    Text(
      VuzStrings.t(
        language,
        "Giao diện trực quan đầy đủ tính năng của lt_ultra v4: Pre-flight DNS/SSL, 6 chế độ tải, Rate Limit, Circuit Breaker, biểu đồ RPS & xuất báo cáo.",
        "Visual native studio for lt_ultra v4: DNS/SSL pre-flight, 6 load patterns, rate limit, circuit breaker, live charts & report export.",
      ),
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )
    Spacer(Modifier.height(8.dp))

    val localSrv by VuzEmbeddedLocalServer.state.collectAsStateWithLifecycle()
    Surface(
      color = ObsidianBg,
      shape = RoundedCornerShape(10.dp),
      border = BorderStroke(1.dp, if (localSrv.running) EmeraldSuccess.copy(alpha = 0.5f) else SurfaceBorder),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            if (localSrv.running) {
              VuzStrings.t(language, "Local Server đang chạy (${localSrv.baseUrl})", "In-app Local Server LIVE (${localSrv.baseUrl})")
            } else {
              VuzStrings.t(language, "Không có Termux? Bật Local Server ngay trong app.", "No Termux? Start the built-in Local Server.")
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (localSrv.running) EmeraldSuccess else TextSecondary,
          )
        }
        Spacer(Modifier.width(8.dp))
        FilledTonalButton(
          onClick = {
            if (!localSrv.running) {
              val started = VuzEmbeddedLocalServer.start(versionName = com.example.BuildConfig.VERSION_NAME).getOrNull()
              if (started != null) {
                applyPreset("${started.baseUrl}/api/health", UltraHttpMethod.GET, UltraLoadPattern.RAMP_UP, 4f, 10f)
                ownerConfirmed = true
              }
            } else {
              applyPreset("${localSrv.baseUrl}/api/health", UltraHttpMethod.GET, UltraLoadPattern.RAMP_UP, 4f, 10f)
              ownerConfirmed = true
            }
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("loadtest_ultra_builtin_server_btn"),
        ) {
          Text(
            if (localSrv.running) VuzStrings.t(language, "Dùng :${localSrv.port}", "Use :${localSrv.port}")
            else VuzStrings.t(language, "Bật Server", "Start"),
            maxLines = 1,
          )
        }
      }
    }
    Spacer(Modifier.height(8.dp))

    // Quick preset chips
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
      AssistChip(
        onClick = { applyPreset("http://127.0.0.1:8790/healthz", UltraHttpMethod.GET, UltraLoadPattern.CONSTANT, 4f, 8f) },
        label = { Text("VuzBot :8790") },
        modifier = Modifier.heightIn(min = 48.dp),
      )
      AssistChip(
        onClick = { applyPreset("http://127.0.0.1:8787/api/health", UltraHttpMethod.GET, UltraLoadPattern.RAMP_UP, 6f, 12f) },
        label = { Text("Local Server :8787") },
        modifier = Modifier.heightIn(min = 48.dp),
      )
      AssistChip(
        onClick = { applyPreset("https://httpbin.org/get", UltraHttpMethod.GET, UltraLoadPattern.WAVE, 4f, 10f) },
        label = { Text("HTTPS Wave") },
        modifier = Modifier.heightIn(min = 48.dp),
      )
      AssistChip(
        onClick = { applyPreset("https://httpbin.org/post", UltraHttpMethod.POST, UltraLoadPattern.SPIKE, 6f, 12f) },
        label = { Text("POST Spike") },
        modifier = Modifier.heightIn(min = 48.dp),
      )
    }

    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
      value = urlInput,
      onValueChange = {
        urlInput = it
        engine.clearValidationError()
      },
      label = { Text(VuzStrings.t(language, "URL mục tiêu (HTTPS hoặc localhost)", "Target URL (HTTPS or localhost)")) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().testTag("loadtest_ultra_url_input"),
    )
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
      value = allowlistInput,
      onValueChange = {
        allowlistInput = it
        engine.clearValidationError()
      },
      label = { Text(VuzStrings.t(language, "Host được ủy quyền (cách bởi dấu phẩy)", "Authorized Host Allowlist (comma-separated)")) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().testTag("loadtest_ultra_allowlist_input"),
    )
    Spacer(Modifier.height(4.dp))
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .clickable {
          ownerConfirmed = !ownerConfirmed
          engine.clearValidationError()
        },
    ) {
      Checkbox(
        checked = ownerConfirmed,
        onCheckedChange = {
          ownerConfirmed = it
          engine.clearValidationError()
        },
        modifier = Modifier.testTag("loadtest_ultra_owner_check"),
      )
      Text(
        VuzStrings.t(
          language,
          "Tôi xác nhận sở hữu hoặc được phép kiểm thử tải hệ thống này.",
          "I confirm I own or have explicit permission to load-test this host.",
        ),
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
        modifier = Modifier.weight(1f),
      )
    }

    // Method chips
    Text(VuzStrings.t(language, "Phương thức HTTP:", "HTTP Method:"), style = MaterialTheme.typography.labelMedium, color = NeonCyan)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
      UltraHttpMethod.entries.forEach { m ->
        FilterChip(
          selected = selectedMethod == m,
          onClick = { selectedMethod = m },
          label = { Text(m.name) },
          modifier = Modifier.heightIn(min = 48.dp).testTag("loadtest_ultra_method_${m.name.lowercase()}"),
        )
      }
    }

    // Pattern chips
    Spacer(Modifier.height(4.dp))
    Text(VuzStrings.t(language, "Chế độ tải (6 Patterns):", "Load Pattern (6 Modes):"), style = MaterialTheme.typography.labelMedium, color = ElectricPurple)
    Row(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier.horizontalScroll(rememberScrollState()).testTag("loadtest_ultra_pattern_row"),
    ) {
      UltraLoadPattern.entries.forEach { p ->
        FilterChip(
          selected = selectedPattern == p,
          onClick = { selectedPattern = p },
          label = { Text(if (language == AppLanguage.VI) p.labelVi else p.labelEn, maxLines = 1) },
          modifier = Modifier.heightIn(min = 48.dp).testTag("loadtest_ultra_pattern_${p.name.lowercase()}"),
        )
      }
    }

    Spacer(Modifier.height(6.dp))
    val wInt = workersFloat.roundToInt().coerceIn(1, UltraLoadConfig.MAX_WORKERS)
    val dInt = durationFloat.roundToInt().coerceIn(1, UltraLoadConfig.MAX_DURATION_SEC)
    Text("Workers: $wInt  •  Duration: ${dInt}s  •  Retries: ${retriesFloat.roundToInt()}", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
    Slider(value = workersFloat, onValueChange = { workersFloat = it }, valueRange = 1f..32f, steps = 30)
    Slider(value = durationFloat, onValueChange = { durationFloat = it }, valueRange = 1f..60f)

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      OutlinedTextField(
        value = rateLimitInput,
        onValueChange = { rateLimitInput = it },
        label = { Text("Rate Limit RPS (0=Max)") },
        singleLine = true,
        modifier = Modifier.weight(1f),
      )
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Switch(checked = autoThrottle, onCheckedChange = { autoThrottle = it })
          Spacer(Modifier.width(6.dp))
          Text("Auto-Throttle", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Switch(checked = circuitBreaker, onCheckedChange = { circuitBreaker = it })
          Spacer(Modifier.width(6.dp))
          Text("Circuit Breaker", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
        }
      }
    }

    TextButton(
      onClick = { showPayloadSection = !showPayloadSection },
      modifier = Modifier.heightIn(min = 48.dp),
    ) {
      Icon(if (showPayloadSection) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
      Spacer(Modifier.width(4.dp))
      Text(VuzStrings.t(language, "Header tùy chỉnh & JSON Body", "Custom Headers & JSON Body"))
    }
    if (showPayloadSection) {
      OutlinedTextField(
        value = headersInput,
        onValueChange = { headersInput = it },
        label = { Text("Headers (Authorization: Bearer ...)") },
        minLines = 2,
        maxLines = 4,
        modifier = Modifier.fillMaxWidth(),
      )
      Spacer(Modifier.height(6.dp))
      OutlinedTextField(
        value = jsonBodyInput,
        onValueChange = { jsonBodyInput = it },
        label = { Text("JSON Body (POST / PUT / PATCH)") },
        minLines = 2,
        maxLines = 4,
        modifier = Modifier.fillMaxWidth(),
      )
      Spacer(Modifier.height(6.dp))
    }

    // Inline readiness hint directly above action buttons so users immediately know what's needed
    if (hostNeedsAllowlist || !ownerConfirmed) {
      Surface(
        color = AmberWarning.copy(alpha = 0.12f),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(Icons.Filled.Info, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(16.dp))
          Text(
            when {
              hostNeedsAllowlist -> VuzStrings.t(
                language,
                "'$liveTargetHost' chưa có trong Allowlist.",
                "'$liveTargetHost' is not in the Allowlist yet.",
              )
              else -> VuzStrings.t(
                language,
                "Chạm checkbox xác nhận quyền sở hữu ở trên để chạy.",
                "Check owner confirmation above to run.",
              )
            },
            style = MaterialTheme.typography.labelSmall,
            color = AmberWarning,
            modifier = Modifier.weight(1f),
          )
          if (hostNeedsAllowlist) {
            TextButton(
              onClick = {
                val current = allowlistInput.split(",").map { it.trim() }.filter { it.isNotBlank() }
                allowlistInput = (current + liveTargetHost).distinctBy { it.lowercase() }.joinToString(", ")
                ownerConfirmed = true
                engine.clearValidationError()
              },
              modifier = Modifier.heightIn(min = 48.dp).testTag("loadtest_ultra_quick_allow_btn"),
            ) {
              Text(VuzStrings.t(language, "Cho phép", "Allow"), maxLines = 1)
            }
          }
        }
      }
      Spacer(Modifier.height(6.dp))
    }

    // Action Buttons
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      OutlinedButton(
        onClick = {
          scope.launch {
            preflightRunning = true
            preflightReport = engine.runPreflightChecks(buildConfig())
            preflightRunning = false
          }
        },
        enabled = !preflightRunning && !testRunning,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("loadtest_ultra_preflight_btn"),
      ) {
        Icon(Icons.Filled.Dns, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(
          if (preflightRunning) "..." else stringResource(R.string.loadtest_ultra_preflight),
          maxLines = 1,
        )
      }
      Button(
        onClick = { startUltraTest() },
        enabled = !testRunning,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("loadtest_ultra_start_btn"),
      ) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(VuzStrings.t(language, "Chạy Ultra", "Run Ultra"), maxLines = 1)
      }
    }
    if (testRunning) {
      Spacer(Modifier.height(6.dp))
      LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonCyan)
      Spacer(Modifier.height(6.dp))
      Button(
        onClick = { activeStopSignal?.set(true) },
        colors = ButtonDefaults.buttonColors(containerColor = RoseDanger),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("loadtest_ultra_stop_btn"),
      ) {
        Icon(Icons.Filled.Stop, contentDescription = null)
        Spacer(Modifier.width(6.dp))
        Text("EMERGENCY STOP", fontWeight = FontWeight.Bold)
      }
    }

    // Immediate inline validation error card right beneath action buttons (never hidden below the fold!)
    snapshot.validationError?.let { err ->
      Spacer(Modifier.height(8.dp))
      val blockedHost = remember(err, urlInput) {
        if (err.contains("Allowlist", ignoreCase = true)) {
          LoadTestUltraEngine.extractHost(urlInput)
        } else ""
      }
      val needsOwnerConfirm = err.contains("xác nhận quyền sở hữu", ignoreCase = true)
      Surface(
        color = RoseDanger.copy(alpha = 0.12f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, RoseDanger.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth().testTag("loadtest_ultra_validation_error"),
      ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(err, style = MaterialTheme.typography.bodySmall, color = RoseDanger)
          if (blockedHost.isNotBlank()) {
            Text(
              VuzStrings.t(
                language,
                "Bảo vệ an toàn: app chỉ gửi tải tới tên miền bạn tự cho phép. Chỉ thêm nếu bạn là chủ sở hữu hoặc được ủy quyền.",
                "Safety guard: only hosts you explicitly allow can be tested. Add it only if you own or have permission.",
              ),
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
            )
            FilledTonalButton(
              onClick = { startUltraTest(addHost = blockedHost, confirmOwner = true) },
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("loadtest_ultra_add_allowlist_btn"),
            ) {
              Icon(Icons.Filled.AddModerator, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(VuzStrings.t(language, "Thêm '$blockedHost' & Chạy ngay", "Allow '$blockedHost' & Run"), maxLines = 1)
            }
          } else if (needsOwnerConfirm) {
            FilledTonalButton(
              onClick = { startUltraTest(addHost = liveTargetHost.takeIf { hostNeedsAllowlist }, confirmOwner = true) },
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("loadtest_ultra_confirm_and_run_btn"),
            ) {
              Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(VuzStrings.t(language, "Xác nhận quyền sở hữu & Chạy", "Confirm Owner & Run"), maxLines = 1)
            }
          }
        }
      }
    }

    // Standalone Monitor Mode (v4.0 — no load generated, pushes state transitions to VuzBot)
    Spacer(Modifier.height(8.dp))
    Surface(
      color = ObsidianBg,
      shape = RoundedCornerShape(10.dp),
      border = BorderStroke(1.dp, (if (monitorRunning) EmeraldSuccess else SurfaceBorder).copy(alpha = 0.7f)),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(
            VuzStrings.t(language, "Chế độ Giám sát (v4.0 • không tạo tải)", "Monitor Mode (v4.0 • no load)"),
            style = MaterialTheme.typography.labelLarge,
            color = if (monitorRunning) EmeraldSuccess else NeonCyan,
          )
          NeonBadge(
            text = if (monitorRunning) monitorStateLabel else "OFF",
            color = when {
              !monitorRunning -> TextMuted
              monitorStateLabel == "OK" -> EmeraldSuccess
              monitorStateLabel == "LAGGING" -> AmberWarning
              else -> RoseDanger
            },
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = monitorIntervalInput,
            onValueChange = { monitorIntervalInput = it.filter { ch -> ch.isDigit() }.take(3) },
            label = { Text(VuzStrings.t(language, "Chu kỳ (giây)", "Interval (s)")) },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          OutlinedTextField(
            value = monitorWarnMsInput,
            onValueChange = { monitorWarnMsInput = it.filter { ch -> ch.isDigit() }.take(5) },
            label = { Text(VuzStrings.t(language, "Cảnh báo (ms)", "Alert (ms)")) },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
        }
        FilledTonalButton(
          onClick = {
            if (monitorRunning) {
              monitorJob?.cancel()
              monitorJob = null
              monitorRunning = false
            } else {
              val target = urlInput.trim()
              val intervalSec = (monitorIntervalInput.toLongOrNull() ?: 5L).coerceIn(2L, 120L)
              val warnMs = (monitorWarnMsInput.toLongOrNull() ?: 1500L).coerceAtLeast(0L)
              monitorRunning = true
              monitorStateLabel = "OK"
              monitorLog = listOf("Bắt đầu giám sát $target (mỗi ${intervalSec}s)...")
              monitorJob = scope.launch {
                var fails = 0
                var prevState = "OK"
                while (true) {
                  val beat = engine.runMonitorOnce(target)
                  fails = if (beat.ok) 0 else fails + 1
                  val st = LoadTestUltraEngine.evaluateMonitorState(beat.ok, beat.latencyMs, fails, warnMs)
                  monitorStateLabel = st
                  val ts = java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(java.util.Date(beat.timestampMs))
                  val icon = when (st) { "OK" -> "✓"; "LAGGING" -> "⚠"; else -> "✗" }
                  val line = "[$ts] $icon ${beat.latencyMs}ms HTTP ${beat.statusCode} ${beat.error}".trim()
                  monitorLog = (listOf(line) + monitorLog).take(6)
                  if (st != prevState) {
                    val alertMsg = LoadTestUltraEngine.formatMonitorAlert(target, st, beat.latencyMs, beat.statusCode, fails)
                    onPushToVuzBot?.invoke(alertMsg)
                    prevState = st
                  }
                  kotlinx.coroutines.delay(intervalSec * 1000L)
                }
              }
            }
          },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("loadtest_ultra_monitor_btn"),
        ) {
          Icon(if (monitorRunning) Icons.Filled.Stop else Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(
            if (monitorRunning) VuzStrings.t(language, "Dừng giám sát", "Stop Monitor")
            else VuzStrings.t(language, "Bật giám sát uptime", "Start Uptime Monitor"),
          )
        }
        if (monitorLog.isNotEmpty()) {
          Text(
            monitorLog.joinToString("\n"),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = TextSecondary,
          )
        }
      }
    }

    // Pre-Flight Results
    preflightReport?.let { pf ->
      Spacer(Modifier.height(10.dp))
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, (if (pf.ok) EmeraldSuccess else AmberWarning).copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().testTag("loadtest_ultra_preflight_card"),
      ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Text("Pre-Flight: ${pf.host} (${pf.dnsTimeMs} ms)", style = MaterialTheme.typography.labelLarge, color = NeonCyan)
          Text(
            "DNS: ${pf.resolvedIps.joinToString(", ").ifBlank { pf.dnsError }}",
            style = MaterialTheme.typography.labelSmall,
            color = TextPrimary,
          )
          if (pf.sslChecked) {
            Text(
              "TLS: ${pf.tlsProtocol.ifBlank { pf.sslError }} | ${pf.tlsIssuer} (${pf.tlsDaysRemaining ?: "?"}d)",
              style = MaterialTheme.typography.labelSmall,
              color = if (pf.sslValid) EmeraldSuccess else AmberWarning,
            )
          }
          Text(
            "HTTP Probe: ${pf.httpStatusCode} (${pf.ttfbMs} ms) ${pf.serverHeader} ${pf.httpError}".trim(),
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
        }
      }
    }

    // Live Metrics & Charts (validation errors are shown right below the Run button above)
    if (snapshot.phase != UltraTestPhase.IDLE && snapshot.validationError == null) {
      Spacer(Modifier.height(10.dp))
      run {
        val phaseLabel = if (language == AppLanguage.VI) snapshot.phase.labelVi else snapshot.phase.labelEn
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
          NeonBadge(phaseLabel, if (snapshot.phase == UltraTestPhase.RUNNING) NeonCyan else EmeraldSuccess)
          NeonBadge("Req ${snapshot.totalRequests}", NeonCyan)
          NeonBadge("OK ${snapshot.successRequests}", EmeraldSuccess)
          NeonBadge("Fail ${snapshot.failedRequests} (${"%.1f".format(Locale.US, snapshot.errorRatePct)}%)", if (snapshot.failedRequests > 0) RoseDanger else TextMuted)
          NeonBadge("CB:${snapshot.circuitState.name}", if (snapshot.circuitState == UltraCircuitState.OPEN) RoseDanger else ElectricPurple)
          if (snapshot.isThrottled) NeonBadge("THROTTLED", AmberWarning)
        }
        Spacer(Modifier.height(6.dp))
        Text(
          "RPS: ${"%.1f".format(Locale.US, snapshot.overallRps)} (Rolling ${"%.1f".format(Locale.US, snapshot.rollingRps)} • Peak ${"%.1f".format(Locale.US, snapshot.peakRps)}) • Workers: ${snapshot.activeWorkers}/${snapshot.targetWorkers}",
          style = MaterialTheme.typography.labelMedium,
          color = NeonCyan,
        )
        Text(
          "Latency ms — min:${snapshot.minLatencyMs} avg:${"%.0f".format(Locale.US, snapshot.avgLatencyMs)} p50:${snapshot.medianLatencyMs} p90:${snapshot.p90LatencyMs} p95:${snapshot.p95LatencyMs} p99:${snapshot.p99LatencyMs} max:${snapshot.maxLatencyMs}",
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
          color = TextPrimary,
        )

        // RPS Sparkline Canvas
        if (snapshot.rpsHistory.size >= 2) {
          Spacer(Modifier.height(8.dp))
          Text("RPS Sparkline", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          Canvas(
            modifier = Modifier
              .fillMaxWidth()
              .height(64.dp),
          ) {
            val pts = snapshot.rpsHistory
            val maxV = max(1.0, pts.maxOrNull() ?: 1.0)
            val path = Path()
            pts.forEachIndexed { idx, v ->
              val x = (idx.toFloat() / max(1, pts.size - 1)) * size.width
              val y = size.height - ((v / maxV).toFloat() * (size.height - 8f)) - 4f
              if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color = NeonCyan, style = Stroke(width = 4f, cap = StrokeCap.Round))
          }
        }

        // Latency Histogram Bars Canvas
        if (snapshot.histogram.any { it.count > 0 }) {
          Spacer(Modifier.height(6.dp))
          Text("Latency Histogram (<10ms .. >5s)", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          Canvas(
            modifier = Modifier
              .fillMaxWidth()
              .height(52.dp),
          ) {
            val bins = snapshot.histogram
            val maxC = max(1, bins.maxOfOrNull { it.count } ?: 1)
            val stepW = size.width / bins.size.coerceAtLeast(1)
            bins.forEachIndexed { idx, bin ->
              val h = (bin.count.toFloat() / maxC) * (size.height - 6f)
              val barCol = when {
                idx <= 3 -> EmeraldSuccess
                idx <= 7 -> NeonCyan
                else -> AmberWarning
              }
              drawRect(
                color = barCol,
                topLeft = Offset(idx * stepW + 3f, size.height - h),
                size = Size((stepW - 6f).coerceAtLeast(2f), h),
              )
            }
          }
        }

        // Export + Push to VuzBot
        if (snapshot.totalRequests > 0) {
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
              onClick = { shareOrCopy("lt_ultra_report.json", LoadTestUltraEngine.exportJsonReport(snapshot)) },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("loadtest_ultra_export_json"),
            ) { Text("JSON", maxLines = 1) }
            OutlinedButton(
              onClick = { shareOrCopy("lt_ultra_report.csv", LoadTestUltraEngine.exportCsvReport(snapshot)) },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("loadtest_ultra_export_csv"),
            ) { Text("CSV", maxLines = 1) }
            OutlinedButton(
              onClick = { shareOrCopy("lt_ultra_report.html", LoadTestUltraEngine.exportHtmlReport(snapshot)) },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("loadtest_ultra_export_html"),
            ) { Text("HTML", maxLines = 1) }
          }
          if (onPushToVuzBot != null) {
            Spacer(Modifier.height(6.dp))
            FilledTonalButton(
              onClick = {
                val summary = LoadTestUltraEngine.formatVuzBotSummary(snapshot)
                onPushToVuzBot(summary)
                exportMessage = VuzStrings.t(language, "Đã đẩy tóm tắt LoadTest tới VuzBot.", "Pushed LoadTest summary to VuzBot.")
              },
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("loadtest_ultra_push_bot_btn"),
            ) {
              Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.loadtest_ultra_push_bot))
            }
          }
        }
      }
    }

    exportMessage?.let { msg ->
      Spacer(Modifier.height(6.dp))
      Text(msg, style = MaterialTheme.typography.labelSmall, color = EmeraldSuccess)
    }
  }
}
