package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.security.SecureByokStore
import com.example.data.local.SystemSettingsState
import com.example.data.model.AppLanguage
import com.example.data.model.ToolDefinition
import com.example.data.remote.AuthDiagnosticReport
import com.example.data.remote.IssuedApiKeyCreated
import com.example.data.remote.IssuedApiKeyItem
import com.example.data.remote.ManagedLinkItem
import com.example.data.remote.UltraEcosystemClient
import com.example.data.remote.VuzServerClient
import com.example.data.remote.WatchSourceItem
import com.example.tools.AuthorizedLoadTester
import com.example.tools.DevFormatUtilities
import com.example.tools.LoadTestConfig
import com.example.tools.LoadTestProgress
import com.example.tools.LoadTestResult
import com.example.tools.ShadowDryRunResult
import com.example.tools.ShadowHubEngine
import com.example.tools.ToolDefinitions
import com.example.tools.Ultra200Catalog
import com.example.tools.UltraCategory
import com.example.tools.UltraExecutionTarget
import com.example.tools.UltraFeatureEntry
import com.example.tools.VuzDnsVpnService
import com.example.tools.WebSecurityInspector
import com.example.tools.WebSecurityReport
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

enum class UltraSection(val id: String, val labelVi: String, val labelEn: String) {
  ALL("all", "Tất cả", "All"),
  CATALOG_200("catalog_200", "200+ ULTRA", "200+ ULTRA"),
  SHADOW_HUB("shadow", "Shadow Hub", "Shadow Hub"),
  SECURITY("security", "Security & Dev", "Security & Dev"),
  LOAD_TEST("load", "Load Test", "Load Test"),
  PY_TOOLS("py_tools", "Py Tools", "Py Tools"),
  LINKS_KEYS("links", "Links & Keys", "Links & Keys"),
  WATCHTOWER("watchtower", "Watchtower", "Watchtower"),
}

fun LazyListScope.ultraLabItems(
  language: AppLanguage,
  settings: SystemSettingsState,
  initialSection: UltraSection = UltraSection.ALL,
  onOpenTool: (ToolDefinition) -> Unit = {},
  onOpenStudioTab: (StudioTab) -> Unit = {},
) {
  item(key = "ultra_lab_host_panel") {
    UltraLabDashboard(
      language = language,
      settings = settings,
      initialSection = initialSection,
      onOpenTool = onOpenTool,
      onOpenStudioTab = onOpenStudioTab,
    )
  }
}

@Composable
private fun UltraLabDashboard(
  language: AppLanguage,
  settings: SystemSettingsState,
  initialSection: UltraSection = UltraSection.ALL,
  onOpenTool: (ToolDefinition) -> Unit = {},
  onOpenStudioTab: (StudioTab) -> Unit = {},
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val byokStore = remember(context) { SecureByokStore(context.applicationContext) }
  val serverClient = remember { VuzServerClient() }
  val ecoClient = remember { UltraEcosystemClient() }
  val secInspector = remember { WebSecurityInspector() }
  val loadTester = remember { AuthorizedLoadTester() }

  var statusBanner by remember { mutableStateOf<String?>(null) }
  var accessToken by remember { mutableStateOf("") }

  // 1. Auth 401 Diagnostics
  var authDiagRunning by remember { mutableStateOf(false) }
  var authDiagReport by remember { mutableStateOf<AuthDiagnosticReport?>(null) }

  // 2. Web Security Inspector
  var secUrl by remember { mutableStateOf("https://example.com") }
  var secRunning by remember { mutableStateOf(false) }
  var secReport by remember { mutableStateOf<WebSecurityReport?>(null) }
  var showSecRemediation by remember { mutableStateOf(false) }
  var showExtraDevUtils by rememberSaveable { mutableStateOf(false) }

  // 3. Authorized Load Tester
  var loadUrl by remember { mutableStateOf("https://example.com") }
  var loadAllowlist by remember { mutableStateOf("example.com") }
  var loadOwnerConfirmed by remember { mutableStateOf(false) }
  var loadConcurrency by remember { mutableFloatStateOf(2f) }
  var loadRps by remember { mutableFloatStateOf(4f) }
  var loadDurationSec by remember { mutableFloatStateOf(5f) }
  var loadRunning by remember { mutableStateOf(false) }
  var loadProgress by remember { mutableStateOf<LoadTestProgress?>(null) }
  var loadResult by remember { mutableStateOf<LoadTestResult?>(null) }
  var activeStopSignal by remember { mutableStateOf<AtomicBoolean?>(null) }

  // 4. Links & API Keys
  var links by remember { mutableStateOf<List<ManagedLinkItem>>(emptyList()) }
  var linkSlug by remember { mutableStateOf("") }
  var linkTarget by remember { mutableStateOf("https://example.com") }
  var linkCampaign by remember { mutableStateOf("launch-v1") }
  var keys by remember { mutableStateOf<List<IssuedApiKeyItem>>(emptyList()) }
  var keyLabel by remember { mutableStateOf("") }
  var keyScope by remember { mutableStateOf("read") }
  var newlyIssuedKey by remember { mutableStateOf<IssuedApiKeyCreated?>(null) }
  var ecoBusy by remember { mutableStateOf(false) }

  // 5. Social Watchtower (RSS/Atom)
  var watchSources by remember { mutableStateOf<List<WatchSourceItem>>(emptyList()) }
  var watchPlatform by remember { mutableStateOf("rss") }
  var watchHandle by remember { mutableStateOf("") }
  var watchFeedUrl by remember { mutableStateOf("") }
  var watchKeywords by remember { mutableStateOf("") }
  var watchFilterQuery by remember { mutableStateOf("") }
  var confirmPurgeAll by remember { mutableStateOf(false) }

  // Workspace filter, favorites, 200+ Catalog, Shadow Hub & Offline Dev Utilities
  var activeSection by rememberSaveable(initialSection) { mutableStateOf(initialSection) }
  var favoriteSections by remember { mutableStateOf(setOf(UltraSection.CATALOG_200, UltraSection.SECURITY, UltraSection.SHADOW_HUB)) }
  var devInput by rememberSaveable { mutableStateOf("") }
  var devSecondaryInput by rememberSaveable { mutableStateOf("") }
  var devOutput by rememberSaveable { mutableStateOf("") }
  var catalogQuery by rememberSaveable { mutableStateOf("") }
  var catalogCategory by rememberSaveable { mutableStateOf<UltraCategory?>(UltraCategory.A_WEB_DEV) }

  // 6. Shadow Hub ("Hắc ám" INI, Diff preview, 1-tap Undo & Dry-Run simulator)
  var shadowIniDraft by rememberSaveable { mutableStateOf(ShadowHubEngine.SAMPLE_INI_TEMPLATE) }
  var shadowAppliedIni by rememberSaveable { mutableStateOf(ShadowHubEngine.SAMPLE_INI_TEMPLATE) }
  var shadowPreviousIni by rememberSaveable { mutableStateOf<String?>(null) }
  var shadowDryRunInput by rememberSaveable { mutableStateOf("ads.doubleclick.net") }
  var shadowConfirmApply by remember { mutableStateOf(false) }
  var shadowDryRunResult by remember { mutableStateOf<ShadowDryRunResult?>(null) }

  fun copyText(label: String, content: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, content))
    statusBanner = VuzStrings.t(language, "Đã sao chép $label vào Clipboard.", "Copied $label to clipboard.")
  }

  fun shareExportText(title: String, content: String) {
    copyText(title, content)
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

  fun runDevUtilAction(actionId: String) {
    activeSection = UltraSection.SECURITY
    devOutput = when (actionId) {
      "json_pretty" -> DevFormatUtilities.formatJson(devInput.ifBlank { "{\"vuz\":\"1.1.1\",\"ok\":true}" }, true).getOrElse { "ERROR: ${it.message}" }
      "json_minify" -> DevFormatUtilities.formatJson(devInput.ifBlank { "{\"vuz\":\"1.1.1\",\"ok\":true}" }, false).getOrElse { "ERROR: ${it.message}" }
      "xml_safe" -> DevFormatUtilities.formatXmlSafe(devInput.ifBlank { "<vuz><status>ok</status></vuz>" }).getOrElse { "ERROR: ${it.message}" }
      "url_encode" -> DevFormatUtilities.urlEncode(devInput)
      "b64_encode" -> DevFormatUtilities.base64Encode(devInput)
      "b64_decode" -> DevFormatUtilities.base64Decode(devInput).getOrElse { "ERROR: ${it.message}" }
      "regex_test" -> DevFormatUtilities.testRegex(devSecondaryInput.ifBlank { "[a-zA-Z0-9_-]+" }, devInput.ifBlank { "vuz_tool_111" }).getOrElse { "ERROR: ${it.message}" }
      "jwt_decode" -> DevFormatUtilities.decodeJwt(devInput).getOrElse { "ERROR: ${it.message}" }
      "sha256" -> DevFormatUtilities.sha256Hex(devInput)
      "timestamp" -> DevFormatUtilities.convertTimestamp(devInput.ifBlank { "now" }).getOrElse { "ERROR: ${it.message}" }
      "entropy" -> DevFormatUtilities.scorePasswordEntropy(devInput)
      "uuid4" -> DevFormatUtilities.generateUuidV4()
      "json_diff" -> DevFormatUtilities.diffJsonKeys(devInput.ifBlank { "{}" }, devSecondaryInput.ifBlank { "{}" }).getOrElse { "ERROR: ${it.message}" }
      else -> "Action $actionId ready in Dev Utilities."
    }
  }

  fun launchCatalogFeature(entry: UltraFeatureEntry) {
    when (val target = entry.target) {
      is UltraExecutionTarget.NativeTool -> {
        val def = ToolDefinitions.find(target.toolId)
        if (def != null) {
          onOpenTool(def)
        } else {
          statusBanner = "Tool ${target.toolId} ready in Tools."
        }
      }
      is UltraExecutionTarget.DevUtil -> runDevUtilAction(target.actionId)
      is UltraExecutionTarget.UltraPanel -> {
        activeSection = when (target.sectionId) {
          "security" -> UltraSection.SECURITY
          "load" -> UltraSection.LOAD_TEST
          "py_tools" -> UltraSection.PY_TOOLS
          "links" -> UltraSection.LINKS_KEYS
          "watchtower" -> UltraSection.WATCHTOWER
          "shadow" -> UltraSection.SHADOW_HUB
          else -> UltraSection.ALL
        }
      }
      is UltraExecutionTarget.StudioTabLink -> {
        val tab = runCatching { StudioTab.valueOf(target.tabName) }.getOrNull() ?: StudioTab.ECOSYSTEM
        onOpenStudioTab(tab)
      }
      is UltraExecutionTarget.TermuxCli -> {
        copyText("termux_cmd", target.command)
        onOpenStudioTab(StudioTab.TERMUX_DOCTOR)
      }
      is UltraExecutionTarget.GuidedBoundary -> {
        statusBanner = "#${entry.number}: " + VuzStrings.t(language, target.noteVi, target.noteEn)
      }
    }
  }

  suspend fun reloadBackendLists(tok: String) {
    if (tok.isBlank()) return
    ecoBusy = true
    ecoClient.listLinks(settings.backendUrl, tok, settings.localServerToken).onSuccess { links = it }
    ecoClient.listKeys(settings.backendUrl, tok, settings.localServerToken).onSuccess { keys = it }
    ecoClient.listWatchSources(settings.backendUrl, tok, settings.localServerToken).onSuccess { watchSources = it }
    ecoBusy = false
  }

  LaunchedEffect(settings.backendUrl) {
    val tok = runCatching { byokStore.getBackendAccessToken() }.getOrDefault("")
    accessToken = tok
    if (tok.isNotBlank()) {
      reloadBackendLists(tok)
    }
  }

  val showShadow = activeSection == UltraSection.ALL || activeSection == UltraSection.SHADOW_HUB
  val showSecurity = activeSection == UltraSection.ALL || activeSection == UltraSection.SECURITY
  val showLoad = activeSection == UltraSection.ALL || activeSection == UltraSection.LOAD_TEST
  val showPyTools = activeSection == UltraSection.PY_TOOLS
  val showLinks = activeSection == UltraSection.ALL || activeSection == UltraSection.LINKS_KEYS
  val showWatch = activeSection == UltraSection.ALL || activeSection == UltraSection.WATCHTOWER
  val showCatalog200 = activeSection == UltraSection.CATALOG_200

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
      ) {
        UltraSection.entries.forEach { sec ->
          val isFav = sec in favoriteSections
          FilterChip(
            selected = activeSection == sec,
            onClick = { activeSection = sec },
            leadingIcon = if (sec != UltraSection.ALL && isFav) {
              {
                Icon(
                  Icons.Filled.Star,
                  contentDescription = null,
                  tint = AmberWarning,
                  modifier = Modifier.size(16.dp),
                )
              }
            } else {
              null
            },
            label = {
              Text(
                if (language == AppLanguage.VI) sec.labelVi else sec.labelEn,
                maxLines = 1,
              )
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("ultra_filter_${sec.id}"),
          )
        }
      }
      if (activeSection != UltraSection.ALL) {
        val isFav = activeSection in favoriteSections
        IconButton(
          onClick = {
            favoriteSections = if (isFav) favoriteSections - activeSection else favoriteSections + activeSection
          },
          modifier = Modifier.testTag("ultra_favorite_toggle"),
        ) {
          Icon(
            imageVector = if (isFav) Icons.Filled.Star else Icons.Filled.StarBorder,
            contentDescription = VuzStrings.t(language, "Ghim mục yêu thích", "Pin favorite section"),
            tint = if (isFav) AmberWarning else TextSecondary,
          )
        }
      }
    }

    statusBanner?.let { msg ->
      Surface(
        color = SurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(msg, style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
          IconButton(onClick = { statusBanner = null }) {
            Icon(Icons.Filled.Close, contentDescription = "Dismiss banner", tint = TextSecondary)
          }
        }
      }
    }

    if (activeSection == UltraSection.ALL) {
      CyberCard(accentColor = ElectricPurple) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              VuzStrings.t(language, "Danh mục 200+ Tính năng ULTRA (A–J)", "200+ ULTRA Capabilities Catalog (A–J)"),
              style = MaterialTheme.typography.titleMedium,
              color = TextPrimary,
            )
            Text(
              VuzStrings.t(
                language,
                "Toàn bộ 200 tính năng Web Dev, Security, Android, Companion PC, Termux Sandbox, Load Test, Network, Customization, Admin & AI.",
                "All 200 capabilities across Web Dev, Security, Android, Host PC, Termux, Load Test, Network, Customization, Admin & AI.",
              ),
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
          }
          NeonBadge("200", ElectricPurple)
        }
        Spacer(Modifier.height(8.dp))
        Button(
          onClick = { activeSection = UltraSection.CATALOG_200 },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ultra_open_200_catalog_btn"),
        ) {
          Icon(Icons.Filled.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text(VuzStrings.t(language, "Mở danh mục 200+ tính năng", "Explore 200+ Features"))
        }
      }
    }

    if (showCatalog200) {
      val catalogItems = remember(catalogQuery, catalogCategory) {
        val catFilter = if (catalogQuery.isNotBlank()) null else catalogCategory
        Ultra200Catalog.search(catalogQuery, catFilter)
      }
      CyberCard(accentColor = ElectricPurple) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(
            VuzStrings.t(language, "VZ TOOL ULTRA — 200+ Chức năng (A–J)", "VZ TOOL ULTRA — 200+ Features (A–J)"),
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            modifier = Modifier.weight(1f),
          )
          NeonBadge("${catalogItems.size} / ${Ultra200Catalog.allFeatures.size}", NeonCyan)
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
          value = catalogQuery,
          onValueChange = { catalogQuery = it },
          label = { Text(VuzStrings.t(language, "Tìm theo số (#1..#200) hoặc tên chức năng...", "Search #1..#200 or capability name...")) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("ultra_200_search_input"),
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
          FilterChip(
            selected = catalogCategory == null,
            onClick = { catalogCategory = null },
            label = { Text(VuzStrings.t(language, "Tất cả (200)", "All (200)")) },
          )
          UltraCategory.entries.forEach { cat ->
            FilterChip(
              selected = catalogCategory == cat,
              onClick = { catalogCategory = cat },
              label = { Text(if (language == AppLanguage.VI) cat.labelVi else cat.labelEn, maxLines = 1) },
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        catalogItems.take(80).forEach { feat ->
          val modeLabel = when (feat.target) {
            is UltraExecutionTarget.NativeTool -> "NATIVE"
            is UltraExecutionTarget.DevUtil -> "DEV UTIL"
            is UltraExecutionTarget.UltraPanel -> "ULTRA LAB"
            is UltraExecutionTarget.TermuxCli -> "TERMUX CLI"
            is UltraExecutionTarget.StudioTabLink -> "STUDIO"
            is UltraExecutionTarget.GuidedBoundary -> "GUIDE"
          }
          Surface(
            color = SurfaceElevated,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  "#${feat.number} • ${if (language == AppLanguage.VI) feat.titleVi else feat.titleEn}",
                  style = MaterialTheme.typography.labelLarge,
                  color = TextPrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
                  NeonBadge(feat.category.code, NeonCyan)
                  NeonBadge(modeLabel, ElectricPurple)
                  if (feat.proOnly) NeonBadge("PRO", AmberWarning)
                }
              }
              FilledTonalButton(
                onClick = { launchCatalogFeature(feat) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("ultra_feat_run_${feat.number}"),
              ) {
                Text(VuzStrings.t(language, "Mở", "Run"))
              }
            }
          }
        }
      }
    }

    if (showSecurity) {
    // 1. Auth 401 & HTTPS Diagnostic
    CyberCard(accentColor = NeonCyan) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(
          VuzStrings.t(language, "Chẩn đoán Auth 401 & TLS/HTTPS", "Auth 401 & TLS/HTTPS Diagnostic"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
        NeonBadge(
          text = if (accessToken.isNotBlank()) "TOKEN READY" else "NO SESSION",
          color = if (accessToken.isNotBlank()) EmeraldSuccess else AmberWarning,
        )
      }
      Spacer(Modifier.height(4.dp))
      Text(
        "Backend: ${settings.backendUrl}",
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(8.dp))
      Button(
        onClick = {
          scope.launch {
            authDiagRunning = true
            val tok = runCatching { byokStore.getBackendAccessToken() }.getOrDefault("")
            accessToken = tok
            authDiagReport = serverClient.diagnoseAuth401(
              baseUrl = settings.backendUrl,
              accessToken = tok.ifBlank { null },
              localSessionToken = settings.localServerToken.ifBlank { null },
            )
            authDiagRunning = false
          }
        },
        enabled = !authDiagRunning,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ultra_auth_diag_btn"),
      ) {
        Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
          if (authDiagRunning) VuzStrings.t(language, "Đang chẩn đoán...", "Running Diagnostic...")
          else VuzStrings.t(language, "Chẩn đoán 401 & HTTPS", "Run 401 & HTTPS Check"),
        )
      }
      authDiagReport?.let { diag ->
        Spacer(Modifier.height(8.dp))
        Surface(
          color = SurfaceElevated,
          shape = RoundedCornerShape(10.dp),
          border = BorderStroke(1.dp, (if (diag.ok) EmeraldSuccess else RoseDanger).copy(alpha = 0.5f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
              NeonBadge(diag.diagnosisCode, if (diag.ok) EmeraldSuccess else RoseDanger)
              NeonBadge("Error: ${diag.errorCode}", NeonCyan)
              if (diag.tlsProtocol.isNotBlank()) NeonBadge(diag.tlsProtocol, ElectricPurple)
              diag.clockSkewSec?.let { NeonBadge("Skew: ${it}s", AmberWarning) }
            }
            if (diag.certSubject.isNotBlank()) {
              Text(
                "Cert: ${diag.certSubject} (${diag.certExpiresInDays?.let { "${it}d" } ?: "n/a"})",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
              )
            }
            diag.hints.forEach { hint ->
              Text("• $hint", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
            }
          }
        }
      }
    }

    // 2. Web Security & Header / CSP Inspector
    CyberCard(accentColor = ElectricPurple) {
      Text(
        VuzStrings.t(language, "Kiểm tra Bảo mật Web (Header / CSP / CORS / Recon)", "Web Security & Header / Recon Inspector"),
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        VuzStrings.t(
          language,
          "Quét thụ động: TLS/HSTS, CSP, CORS reflection, OPTIONS, SRI, security.txt & gợi ý vá lỗi Nginx.",
          "Inspects TLS/HSTS, CSP, CORS reflection, OPTIONS, SRI, security.txt & Nginx hardening fixes.",
        ),
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
      Spacer(Modifier.height(8.dp))
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      ) {
        listOf("https://example.com", "https://github.com", "http://127.0.0.1:8787").forEach { preset ->
          FilterChip(
            selected = secUrl.trim().equals(preset, ignoreCase = true),
            onClick = { secUrl = preset },
            label = { Text(preset.removePrefix("https://").removePrefix("http://"), maxLines = 1) },
            modifier = Modifier.heightIn(min = 48.dp),
          )
        }
      }
      Spacer(Modifier.height(6.dp))
      OutlinedTextField(
        value = secUrl,
        onValueChange = { secUrl = it },
        label = { Text("HTTPS URL") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("ultra_sec_url_input"),
      )
      Spacer(Modifier.height(8.dp))
      Button(
        onClick = {
          scope.launch {
            secRunning = true
            secReport = secInspector.inspect(secUrl)
            secRunning = false
          }
        },
        enabled = !secRunning && secUrl.isNotBlank(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ultra_sec_run_btn"),
      ) {
        Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
          if (secRunning) VuzStrings.t(language, "Đang quét...", "Inspecting...")
          else VuzStrings.t(language, "Quét Bảo mật & Recon", "Inspect Security & Recon"),
        )
      }
      secReport?.let { rep ->
        val passCount = rep.findings.count { it.status == "PASS" }
        val issueCount = rep.findings.count { it.status != "PASS" }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NeonBadge(
              "Grade ${rep.grade} (${rep.score}/100)",
              if (rep.score >= 80) EmeraldSuccess else if (rep.score >= 60) AmberWarning else RoseDanger,
            )
            NeonBadge("HTTP ${rep.finalStatusCode}", NeonCyan)
            NeonBadge("$passCount OK / $issueCount !", if (issueCount == 0) EmeraldSuccess else AmberWarning)
          }
          Text("${rep.durationMs} ms", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
        if (rep.redirectChain.isNotEmpty()) {
          Spacer(Modifier.height(6.dp))
          Text(
            VuzStrings.t(language, "Chuỗi chuyển hướng (${rep.redirectChain.size}):", "Redirect chain (${rep.redirectChain.size}):"),
            style = MaterialTheme.typography.labelMedium,
            color = NeonCyan,
          )
          rep.redirectChain.forEachIndexed { idx, hop ->
            Text(
              "${idx + 1}. [${hop.statusCode}] ${hop.url} → ${hop.location ?: "-"}",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
            )
          }
        }
        Spacer(Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          rep.findings.forEach { f ->
            val badgeCol = when (f.status) {
              "PASS" -> EmeraldSuccess
              "WARN" -> AmberWarning
              else -> RoseDanger
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              NeonBadge(f.status, badgeCol)
              Text(
                "${f.headerName}: ${if (language == AppLanguage.VI) f.detailVi else f.detailEn}",
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
                modifier = Modifier.weight(1f),
              )
            }
          }
        }
        val activeHints = if (language == AppLanguage.VI) rep.remediationHintsVi else rep.remediationHintsEn
        if (activeHints.isNotEmpty()) {
          Spacer(Modifier.height(6.dp))
          TextButton(
            onClick = { showSecRemediation = !showSecRemediation },
            modifier = Modifier.heightIn(min = 48.dp).testTag("ultra_sec_remediation_toggle"),
          ) {
            Icon(
              imageVector = if (showSecRemediation) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
              if (showSecRemediation) {
                VuzStrings.t(language, "Thu gọn gợi ý vá lỗi (${activeHints.size})", "Hide Fixes (${activeHints.size})")
              } else {
                VuzStrings.t(language, "Xem gợi ý vá lỗi & Nginx Config (${activeHints.size})", "View Fixes & Nginx Config (${activeHints.size})")
              },
            )
          }
          if (showSecRemediation) {
            Surface(
              color = SurfaceElevated,
              shape = RoundedCornerShape(10.dp),
              border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.35f)),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                activeHints.forEachIndexed { idx, h ->
                  Text("${idx + 1}. $h", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = SurfaceBorder)
                Text(rep.hardeningSnippet, style = MaterialTheme.typography.labelSmall, color = NeonCyan)
              }
            }
          }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          OutlinedButton(
            onClick = { copyText("security_audit.md", rep.toMarkdownReport(language)) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text("MD", maxLines = 1)
          }
          OutlinedButton(
            onClick = { copyText("security_audit.json", rep.toJsonString()) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text("JSON", maxLines = 1)
          }
          OutlinedButton(
            onClick = { copyText("nginx_hardening.conf", rep.hardeningSnippet) },
            modifier = Modifier.weight(1.2f).heightIn(min = 48.dp).testTag("ultra_sec_copy_nginx"),
          ) {
            Text("Copy Nginx", maxLines = 1)
          }
        }
      }
    }

    // 2b. Offline Dev Utilities (Client-Side Only)
    CyberCard(accentColor = NeonCyan.copy(alpha = 0.6f)) {
      Text(
        VuzStrings.t(language, "Tiện ích Dev Offline (JSON / XML / URL / JWT / SHA-256)", "Offline Dev Utilities (JSON / XML / URL / JWT / SHA-256)"),
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )
      Spacer(Modifier.height(6.dp))
      OutlinedTextField(
        value = devInput,
        onValueChange = { devInput = it },
        label = { Text(VuzStrings.t(language, "Dữ liệu chính (JSON, XML, URL, JWT, Timestamp, Password...)", "Primary input (JSON, XML, URL, JWT, Timestamp, Password...)")) },
        minLines = 3,
        maxLines = 6,
        modifier = Modifier.fillMaxWidth().testTag("ultra_dev_util_input"),
      )
      Spacer(Modifier.height(6.dp))
      OutlinedTextField(
        value = devSecondaryInput,
        onValueChange = { devSecondaryInput = it },
        label = { Text(VuzStrings.t(language, "Dữ liệu phụ (Mẫu Regex hoặc JSON phải để Diff)", "Secondary input (Regex pattern or Right JSON for Diff)")) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("ultra_dev_secondary_input"),
      )
      Spacer(Modifier.height(8.dp))
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      ) {
        OutlinedButton(
          onClick = { runDevUtilAction("json_pretty") },
          modifier = Modifier.heightIn(min = 48.dp).testTag("ultra_dev_json_pretty"),
        ) { Text("JSON Format") }
        OutlinedButton(
          onClick = { runDevUtilAction("xml_safe") },
          modifier = Modifier.heightIn(min = 48.dp).testTag("ultra_dev_xml_format"),
        ) { Text("XML Safe") }
        OutlinedButton(
          onClick = { runDevUtilAction("jwt_decode") },
          modifier = Modifier.heightIn(min = 48.dp).testTag("ultra_dev_jwt_decode"),
        ) { Text("JWT") }
        OutlinedButton(
          onClick = { runDevUtilAction("sha256") },
          modifier = Modifier.heightIn(min = 48.dp).testTag("ultra_dev_sha256"),
        ) { Text("SHA-256") }
        FilterChip(
          selected = showExtraDevUtils,
          onClick = { showExtraDevUtils = !showExtraDevUtils },
          label = { Text(VuzStrings.t(language, if (showExtraDevUtils) "Thu gọn" else "Thêm (10)", if (showExtraDevUtils) "Less" else "More (10)")) },
          modifier = Modifier.heightIn(min = 48.dp).testTag("ultra_dev_more_toggle"),
        )
      }
      if (showExtraDevUtils) {
        Spacer(Modifier.height(6.dp))
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        ) {
          OutlinedButton(onClick = { runDevUtilAction("json_minify") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Minify") }
          OutlinedButton(onClick = { runDevUtilAction("url_encode") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("URL Enc") }
          OutlinedButton(
            onClick = { devOutput = DevFormatUtilities.urlDecode(devInput).getOrElse { "ERROR: ${it.message}" } },
            modifier = Modifier.heightIn(min = 48.dp),
          ) { Text("URL Dec") }
          OutlinedButton(onClick = { runDevUtilAction("b64_encode") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Base64 Enc") }
          OutlinedButton(onClick = { runDevUtilAction("b64_decode") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Base64 Dec") }
          OutlinedButton(onClick = { runDevUtilAction("regex_test") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Regex") }
          OutlinedButton(onClick = { runDevUtilAction("timestamp") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Timestamp") }
          OutlinedButton(onClick = { runDevUtilAction("entropy") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Entropy") }
          OutlinedButton(onClick = { runDevUtilAction("uuid4") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("UUIDv4") }
          OutlinedButton(onClick = { runDevUtilAction("json_diff") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("JSON Diff") }
        }
      }
      if (devOutput.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        Surface(color = SurfaceElevated, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(devOutput, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
            OutlinedButton(
              onClick = { copyText("dev_output", devOutput) },
              modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(VuzStrings.t(language, "Chép kết quả", "Copy Output")) }
          }
        }
      }
    }
    } // end showSecurity

    if (showLoad) {
    // 3. Authorized Load Tester (Strictly Bounded + Circuit Breaker + Stop)
    CyberCard(accentColor = AmberWarning) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(
          VuzStrings.t(language, "Kiểm thử Tải Có Ủy Quyền (HTTP Bench)", "Authorized HTTP Load Tester"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          modifier = Modifier.weight(1f),
        )
        NeonBadge("MAX 10W • 20 RPS • 30s", AmberWarning)
      }
      Spacer(Modifier.height(6.dp))
      OutlinedTextField(
        value = loadUrl,
        onValueChange = { loadUrl = it },
        label = { Text(VuzStrings.t(language, "URL mục tiêu (HTTPS hoặc localhost)", "Target URL (HTTPS or localhost)")) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("ultra_load_url_input"),
      )
      Spacer(Modifier.height(6.dp))
      OutlinedTextField(
        value = loadAllowlist,
        onValueChange = { loadAllowlist = it },
        label = { Text(VuzStrings.t(language, "Danh sách Host được phép (cách bởi dấu phẩy)", "Authorized Host Allowlist (comma-separated)")) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("ultra_load_allowlist_input"),
      )
      Spacer(Modifier.height(6.dp))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Checkbox(
          checked = loadOwnerConfirmed,
          onCheckedChange = { loadOwnerConfirmed = it },
          modifier = Modifier.testTag("ultra_load_owner_check"),
        )
        Text(
          VuzStrings.t(
            language,
            "Tôi xác nhận đây là máy chủ tôi sở hữu hoặc được ủy quyền kiểm thử tải.",
            "I confirm I own or hold explicit authorization to load-test this host.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
          modifier = Modifier.weight(1f),
        )
      }
      val concInt = loadConcurrency.roundToInt().coerceIn(1, 10)
      val rpsInt = loadRps.roundToInt().coerceIn(1, 20)
      val durInt = loadDurationSec.roundToInt().coerceIn(1, 30)
      Text("Workers: $concInt  •  Cap RPS: $rpsInt  •  Duration: ${durInt}s", style = MaterialTheme.typography.labelMedium, color = NeonCyan)
      Slider(value = loadConcurrency, onValueChange = { loadConcurrency = it }, valueRange = 1f..10f, steps = 8)
      Slider(value = loadRps, onValueChange = { loadRps = it }, valueRange = 1f..20f, steps = 18)
      Slider(value = loadDurationSec, onValueChange = { loadDurationSec = it }, valueRange = 1f..30f, steps = 28)

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = {
            val stopSig = AtomicBoolean(false)
            activeStopSignal = stopSig
            loadResult = null
            loadProgress = null
            loadRunning = true
            val allowlist = loadAllowlist.split(",").map { it.trim() }.filter { it.isNotBlank() }
            scope.launch {
              val res = loadTester.run(
                config = LoadTestConfig(
                  targetUrl = loadUrl,
                  authorizedHostAllowlist = allowlist,
                  ownerAuthorizationConfirmed = loadOwnerConfirmed,
                  concurrency = concInt,
                  requestsPerSecond = rpsInt,
                  durationSeconds = durInt,
                ),
                stopSignal = stopSig,
                onProgress = { prog -> loadProgress = prog },
              )
              loadResult = res
              loadRunning = false
              activeStopSignal = null
            }
          },
          enabled = !loadRunning,
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ultra_load_start_btn"),
        ) {
          Text(VuzStrings.t(language, "Chạy Kiểm thử", "Start Load Test"))
        }
        Button(
          onClick = { activeStopSignal?.set(true) },
          enabled = loadRunning,
          colors = ButtonDefaults.buttonColors(containerColor = RoseDanger),
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ultra_load_stop_btn"),
        ) {
          Text("EMERGENCY STOP", fontWeight = FontWeight.Bold)
        }
      }
      loadProgress?.takeIf { loadRunning }?.let { prog ->
        Spacer(Modifier.height(6.dp))
        Text(
          "Live: ${prog.completedRequests} req • ${prog.errorRequests} err • ${String.format(Locale.US, "%.1f", prog.currentRps)} rps • avg ${prog.avgLatencyMs.roundToInt()} ms",
          style = MaterialTheme.typography.labelSmall,
          color = NeonCyan,
        )
      }
      loadResult?.let { res ->
        Spacer(Modifier.height(8.dp))
        Surface(
          color = SurfaceElevated,
          shape = RoundedCornerShape(10.dp),
          border = BorderStroke(1.dp, (if (res.ok) EmeraldSuccess else AmberWarning).copy(alpha = 0.5f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!res.errorMessage.isNullOrBlank()) {
              Text(res.errorMessage, style = MaterialTheme.typography.bodySmall, color = RoseDanger)
            } else {
              Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                NeonBadge("Total ${res.totalRequests}", NeonCyan)
                NeonBadge("2xx:${res.status2xx}", EmeraldSuccess)
                NeonBadge("4xx:${res.status4xx} 5xx:${res.status5xx}", AmberWarning)
                NeonBadge("NetErr:${res.networkErrors}", RoseDanger)
              }
              Text(
                "Latency ms — min: ${res.minLatencyMs}, avg: ${String.format(Locale.US, "%.1f", res.avgLatencyMs)}, p95: ${res.p95LatencyMs}, max: ${res.maxLatencyMs}",
                style = MaterialTheme.typography.labelSmall,
                color = TextPrimary,
              )
              Text(
                "RPS: ${String.format(Locale.US, "%.2f", res.actualRps)} • Bytes: ${res.totalBytes} • Reason: ${res.stopReason}",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
              )
            }
          }
        }
      }
    }
    LoadTestUltraPanel(language = language)
    } // end showLoad

    if (showPyTools) {
      PyToolsHubPanel(
        language = language,
        settings = settings,
        onOpenLoadTestTab = { activeSection = UltraSection.LOAD_TEST },
      )
    }

    if (showLinks) {
    // 4. Managed Links & API Key Workflow Manager
    CyberCard(accentColor = SurfaceBorder) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(
          VuzStrings.t(language, "Quản lý Link & API Key Sở Hữu", "Managed Links & Scoped API Keys"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          modifier = Modifier.weight(1f),
        )
        IconButton(
          onClick = { scope.launch { reloadBackendLists(accessToken) } },
          enabled = accessToken.isNotBlank() && !ecoBusy,
        ) {
          Icon(Icons.Filled.Refresh, contentDescription = "Reload Links & Keys", tint = NeonCyan)
        }
      }
      if (accessToken.isBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(
          VuzStrings.t(
            language,
            "Đăng nhập tài khoản Vuz Backend trong mục Gói Pro để đồng bộ Managed Links, API Keys & Social Watchtower.",
            "Sign in to your Vuz Backend account in Licenses to sync Managed Links, API Keys & Social Watchtower.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = AmberWarning,
        )
      } else {
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = linkSlug,
            onValueChange = { linkSlug = it },
            label = { Text("Slug") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("ultra_link_slug_input"),
          )
          OutlinedTextField(
            value = linkCampaign,
            onValueChange = { linkCampaign = it },
            label = { Text("Campaign") },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
          value = linkTarget,
          onValueChange = { linkTarget = it },
          label = { Text("Target URL") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Button(
          onClick = {
            scope.launch {
              ecoClient.createLink(settings.backendUrl, accessToken, linkSlug, linkTarget, linkCampaign, "android", settings.localServerToken)
                .onSuccess {
                  linkSlug = ""
                  reloadBackendLists(accessToken)
                  statusBanner = "Link created: ${it.slug}"
                }
                .onFailure { statusBanner = it.message }
            }
          },
          enabled = !ecoBusy && linkSlug.isNotBlank(),
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ultra_create_link_btn"),
        ) {
          Text(VuzStrings.t(language, "Tạo Managed Link", "Create Managed Link"))
        }
        links.take(6).forEach { item ->
          Spacer(Modifier.height(6.dp))
          Surface(color = SurfaceElevated, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(modifier = Modifier.weight(1f)) {
                Text("${item.slug} (${item.lastStatus} ${item.lastHttpCode})", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                Text(item.targetUrl, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
              }
              IconButton(onClick = {
                scope.launch {
                  ecoClient.checkLink(settings.backendUrl, accessToken, item.id, settings.localServerToken)
                    .onSuccess { reloadBackendLists(accessToken) }
                    .onFailure { statusBanner = it.message }
                }
              }) {
                Icon(Icons.AutoMirrored.Filled.FactCheck, contentDescription = "Check Link", tint = NeonCyan)
              }
              IconButton(onClick = {
                scope.launch {
                  ecoClient.deleteLink(settings.backendUrl, accessToken, item.id, settings.localServerToken)
                    .onSuccess { reloadBackendLists(accessToken) }
                }
              }) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete Link", tint = RoseDanger)
              }
            }
          }
        }
        if (links.isNotEmpty()) {
          Spacer(Modifier.height(6.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
              onClick = { shareExportText("vuz_managed_links.csv", DevFormatUtilities.exportLinksCsv(links)) },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ultra_links_export_csv"),
            ) {
              Text("Export CSV", maxLines = 1)
            }
            OutlinedButton(
              onClick = { shareExportText("vuz_managed_links.json", DevFormatUtilities.exportLinksJson(links)) },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ultra_links_export_json"),
            ) {
              Text("Export JSON", maxLines = 1)
            }
          }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = SurfaceBorder)
        OutlinedTextField(
          value = keyLabel,
          onValueChange = { keyLabel = it },
          label = { Text(VuzStrings.t(language, "Nhãn API Key mới", "New API Key Label")) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("ultra_key_label_input"),
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
          listOf("read", "read_write", "webhook", "analytics").forEach { sc ->
            FilterChip(
              selected = keyScope == sc,
              onClick = { keyScope = sc },
              label = { Text(sc) },
              modifier = Modifier.heightIn(min = 48.dp),
            )
          }
        }
        Spacer(Modifier.height(6.dp))
        Button(
          onClick = {
            scope.launch {
              ecoClient.issueKey(settings.backendUrl, accessToken, keyLabel, keyScope, 30, 0, settings.localServerToken)
                .onSuccess { created ->
                  keyLabel = ""
                  newlyIssuedKey = created
                  reloadBackendLists(accessToken)
                }
                .onFailure { statusBanner = it.message }
            }
          },
          enabled = !ecoBusy && keyLabel.isNotBlank(),
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ultra_issue_key_btn"),
        ) {
          Text(VuzStrings.t(language, "Cấp API Key (Hiển thị 1 lần)", "Issue Scoped API Key (Shown Once)"))
        }
        newlyIssuedKey?.let { created ->
          Spacer(Modifier.height(6.dp))
          Surface(
            color = SurfaceElevated,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(modifier = Modifier.weight(1f)) {
                Text("KEY_ONCE (${created.key.label}):", style = MaterialTheme.typography.labelSmall, color = EmeraldSuccess)
                Text(created.keyOnce, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
              }
              IconButton(onClick = { copyText("api_key", created.keyOnce) }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy API Key", tint = NeonCyan)
              }
            }
          }
        }
        keys.take(6).forEach { k ->
          Spacer(Modifier.height(6.dp))
          Surface(color = SurfaceElevated, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(modifier = Modifier.weight(1f)) {
                Text("${k.label} [${k.scope}]", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                Text(
                  "${k.keyPreview} • ${if (k.isRevoked) "REVOKED" else "ACTIVE"}",
                  style = MaterialTheme.typography.labelSmall,
                  color = if (k.isRevoked) RoseDanger else EmeraldSuccess,
                )
              }
              if (!k.isRevoked) {
                TextButton(
                  onClick = {
                    scope.launch {
                      ecoClient.revokeKey(settings.backendUrl, accessToken, k.id, settings.localServerToken)
                        .onSuccess { reloadBackendLists(accessToken) }
                    }
                  },
                  modifier = Modifier.heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Thu hồi", "Revoke"), color = RoseDanger)
                }
              }
            }
          }
        }
      }
    }
    } // end showLinks

    if (showWatch) {
    // 5. Social Watchtower (Public RSS/Atom Only + Delete All Data)
    CyberCard(accentColor = EmeraldSuccess) {
      Text(
        VuzStrings.t(language, "Social Watchtower (Nguồn RSS/Atom Công Khai)", "Social Watchtower (Public RSS/Atom Feeds)"),
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        VuzStrings.t(
          language,
          "Chỉ dùng nguồn RSS/Atom/API công khai theo cấu hình người dùng. Không auto-login, không vượt captcha.",
          "Uses user-configured public RSS/Atom feeds only. Zero auto-login or anti-bot bypass.",
        ),
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
      if (accessToken.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
          listOf("rss", "youtube", "reddit", "github").forEach { plat ->
            FilterChip(selected = watchPlatform == plat, onClick = { watchPlatform = plat }, label = { Text(plat) })
          }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
          value = watchHandle,
          onValueChange = { watchHandle = it },
          label = { Text(VuzStrings.t(language, "Tên / Kênh theo dõi", "Channel / Handle Label")) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("ultra_watch_handle_input"),
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
          value = watchFeedUrl,
          onValueChange = { watchFeedUrl = it },
          label = { Text("RSS / Atom Feed HTTPS URL") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("ultra_watch_feed_input"),
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
          value = watchKeywords,
          onValueChange = { watchKeywords = it },
          label = { Text(VuzStrings.t(language, "Từ khóa lọc (cách dấu phẩy)", "Alert keywords (comma-separated)")) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = {
              scope.launch {
                ecoClient.addWatchSource(settings.backendUrl, accessToken, watchPlatform, watchHandle, watchFeedUrl, watchKeywords, settings.localServerToken)
                  .onSuccess {
                    watchHandle = ""
                    watchFeedUrl = ""
                    reloadBackendLists(accessToken)
                    statusBanner = VuzStrings.t(language, "Đã thêm nguồn RSS/Atom.", "Added Watchtower feed source.")
                  }
                  .onFailure { statusBanner = it.message }
              }
            },
            enabled = !ecoBusy && watchHandle.isNotBlank() && watchFeedUrl.isNotBlank(),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ultra_watch_add_btn"),
          ) {
            Text(VuzStrings.t(language, "Theo dõi Feed", "Add Feed"))
          }
          OutlinedButton(
            onClick = { confirmPurgeAll = true },
            enabled = watchSources.isNotEmpty(),
            modifier = Modifier.heightIn(min = 48.dp).testTag("ultra_watch_purge_btn"),
          ) {
            Text(VuzStrings.t(language, "Xóa hết", "Delete All"), color = RoseDanger)
          }
        }
        if (watchSources.isNotEmpty()) {
          Spacer(Modifier.height(8.dp))
          OutlinedTextField(
            value = watchFilterQuery,
            onValueChange = { watchFilterQuery = it },
            label = { Text(VuzStrings.t(language, "Tìm theo kênh, nền tảng hoặc bài viết...", "Filter feeds or post titles...")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("ultra_watch_filter_input"),
          )
          Spacer(Modifier.height(6.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
              onClick = { shareExportText("vuz_watchtower_digest.md", DevFormatUtilities.exportWatchtowerMarkdown(watchSources)) },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ultra_watch_export_md"),
            ) { Text("Export MD", maxLines = 1) }
            OutlinedButton(
              onClick = { shareExportText("vuz_watchtower.json", DevFormatUtilities.exportWatchtowerJson(watchSources)) },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ultra_watch_export_json"),
            ) { Text("Export JSON", maxLines = 1) }
          }
        }
        val filteredSources = remember(watchSources, watchFilterQuery) {
          val q = watchFilterQuery.trim().lowercase(Locale.ROOT)
          if (q.isEmpty()) watchSources
          else watchSources.filter { src ->
            src.handleOrLabel.lowercase(Locale.ROOT).contains(q) ||
              src.platform.lowercase(Locale.ROOT).contains(q) ||
              src.items.any { it.title.lowercase(Locale.ROOT).contains(q) }
          }
        }
        filteredSources.forEach { src ->
          Spacer(Modifier.height(8.dp))
          Surface(color = SurfaceElevated, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                  Text("[${src.platform}] ${src.handleOrLabel}", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                  Text("${src.lastStatus}${if (src.isPaused) " • PAUSED" else ""}", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
                }
                IconButton(onClick = {
                  scope.launch {
                    ecoClient.refreshWatchSource(settings.backendUrl, accessToken, src.id, settings.localServerToken)
                      .onSuccess { reloadBackendLists(accessToken) }
                      .onFailure { statusBanner = it.message }
                  }
                }) {
                  Icon(Icons.Filled.Refresh, contentDescription = "Refresh Feed", tint = NeonCyan)
                }
                IconButton(onClick = {
                  scope.launch {
                    ecoClient.toggleWatchSource(settings.backendUrl, accessToken, src.id, settings.localServerToken)
                      .onSuccess { reloadBackendLists(accessToken) }
                  }
                }) {
                  Icon(if (src.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause, contentDescription = "Toggle Pause", tint = AmberWarning)
                }
                IconButton(onClick = {
                  scope.launch {
                    ecoClient.deleteWatchSource(settings.backendUrl, accessToken, src.id, settings.localServerToken)
                      .onSuccess { reloadBackendLists(accessToken) }
                  }
                }) {
                  Icon(Icons.Filled.Delete, contentDescription = "Delete Source", tint = RoseDanger)
                }
              }
              src.items.take(3).forEach { post ->
                Text("• ${post.title}", style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
              }
            }
          }
        }
      }
    }
    } // end showWatch

    if (showShadow) {
      val parsedDraft = remember(shadowIniDraft) { ShadowHubEngine.parseIni(shadowIniDraft) }
      val parsedApplied = remember(shadowAppliedIni) { ShadowHubEngine.parseIni(shadowAppliedIni) }
      val diffPreview = remember(parsedApplied, parsedDraft) { ShadowHubEngine.computeDiff(parsedApplied, parsedDraft) }
      val dnsPreviewPair = remember(parsedDraft) { ShadowHubEngine.extractDnsBlockRules(parsedDraft) }

      CyberCard(accentColor = ElectricPurple, modifier = Modifier.testTag("ultra_shadow_hub_card")) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              VuzStrings.t(language, "Shadow Hub — Bot & DNS INI", "Shadow Hub — Bot & DNS INI"),
              style = MaterialTheme.typography.titleMedium,
              color = TextPrimary,
              fontWeight = FontWeight.Bold,
            )
            Text(
              VuzStrings.t(
                language,
                "Cấu hình [General] / [Bot] / [Rule] dạng INI, kiểm tra khóa @keystore:, xem Diff, Hoàn tác 1 chạm & Dry-Run.",
                "Readable [General] / [Bot] / [Rule] INI rules with @keystore: enforcement, Diff preview, 1-tap Undo & Dry-Run.",
              ),
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
          }
          NeonBadge("${parsedDraft.bots.size} bot • ${parsedDraft.rules.size} rule", NeonCyan)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(
            onClick = { shadowIniDraft = ShadowHubEngine.SAMPLE_INI_TEMPLATE },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("shadow_load_sample_btn"),
          ) {
            Text(VuzStrings.t(language, "Nạp mẫu chuẩn", "Load Sample INI"), maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          if (shadowPreviousIni != null) {
            OutlinedButton(
              onClick = {
                val restore = shadowPreviousIni ?: return@OutlinedButton
                shadowPreviousIni = null
                shadowIniDraft = restore
                shadowAppliedIni = restore
                val cfg = ShadowHubEngine.parseIni(restore)
                val (domains, keywords) = ShadowHubEngine.extractDnsBlockRules(cfg)
                VuzDnsVpnService.setShadowBlockRules(domains, keywords)
                statusBanner = VuzStrings.t(
                  language,
                  "Đã hoàn tác 1 chạm và đồng bộ ${domains.size + keywords.size} luật DNS.",
                  "Restored previous snapshot & synced ${domains.size + keywords.size} DNS block rules.",
                )
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("shadow_undo_btn"),
            ) {
              Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp), tint = AmberWarning)
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Hoàn tác", "Undo"), color = AmberWarning, maxLines = 1)
            }
          }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
          value = shadowIniDraft,
          onValueChange = { shadowIniDraft = it },
          label = { Text(VuzStrings.t(language, "Cấu hình Shadow INI", "Shadow INI Configuration")) },
          minLines = 5,
          maxLines = 10,
          modifier = Modifier.fillMaxWidth().testTag("shadow_ini_input"),
        )
        if (parsedDraft.warnings.isNotEmpty()) {
          Spacer(Modifier.height(8.dp))
          Surface(
            color = RoseDanger.copy(alpha = 0.12f),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, RoseDanger.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth().testTag("shadow_warnings_box"),
          ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
              parsedDraft.warnings.take(5).forEach { warn ->
                Text("⚠ $warn", style = MaterialTheme.typography.bodySmall, color = AmberWarning)
              }
            }
          }
        }
        Spacer(Modifier.height(8.dp))
        Surface(
          color = SurfaceElevated,
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth().testTag("shadow_diff_summary"),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
              text = VuzStrings.t(
                language,
                "Diff: +${diffPreview.addedBots.size} bot mới, -${diffPreview.removedBots.size} xóa, ~${diffPreview.modifiedBots.size} sửa | Rules: +${diffPreview.addedRulesCount} / -${diffPreview.removedRulesCount}",
                "Diff: +${diffPreview.addedBots.size} added, -${diffPreview.removedBots.size} removed, ~${diffPreview.modifiedBots.size} changed | Rules: +${diffPreview.addedRulesCount} / -${diffPreview.removedRulesCount}",
              ),
              style = MaterialTheme.typography.labelSmall,
              color = NeonCyan,
            )
            Text(
              text = VuzStrings.t(
                language,
                "DNS Block preview: ${dnsPreviewPair.first.size} domain + ${dnsPreviewPair.second.size} từ khóa",
                "DNS Block preview: ${dnsPreviewPair.first.size} domains + ${dnsPreviewPair.second.size} keywords",
              ),
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Button(
          onClick = { shadowConfirmApply = true },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("shadow_apply_btn"),
        ) {
          Icon(Icons.Filled.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(VuzStrings.t(language, "Áp dụng & Đồng bộ DNS VPN", "Apply Snapshot & Sync DNS VPN"), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = SurfaceBorder)
        Text(
          VuzStrings.t(language, "Mô phỏng luật (Dry-Run Simulator)", "Dry-Run Rule Simulator"),
          style = MaterialTheme.typography.labelLarge,
          color = TextPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          OutlinedTextField(
            value = shadowDryRunInput,
            onValueChange = { shadowDryRunInput = it },
            label = { Text(VuzStrings.t(language, "Domain / cmd: / app:", "Domain / cmd: / app:")) },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("shadow_dryrun_input"),
          )
          Button(
            onClick = { shadowDryRunResult = ShadowHubEngine.dryRun(parsedDraft, shadowDryRunInput) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("shadow_dryrun_btn"),
          ) {
            Text(VuzStrings.t(language, "Thử", "Test"))
          }
        }
        shadowDryRunResult?.let { res ->
          Spacer(Modifier.height(6.dp))
          Surface(
            color = SurfaceElevated,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, if (res.matched) EmeraldSuccess.copy(alpha = 0.55f) else SurfaceBorder),
            modifier = Modifier.fillMaxWidth().testTag("shadow_dryrun_result"),
          ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                "${if (res.matched) "MATCH" else "DEFAULT"} -> ${res.resolvedAction}",
                style = MaterialTheme.typography.labelMedium,
                color = if (res.matched) EmeraldSuccess else AmberWarning,
                fontWeight = FontWeight.Bold,
              )
              Text(res.reason, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
          }
        }
      }
    } // end showShadow
  }

  if (shadowConfirmApply) {
    val draftCfg = remember(shadowIniDraft) { ShadowHubEngine.parseIni(shadowIniDraft) }
    val (domains, keywords) = remember(draftCfg) { ShadowHubEngine.extractDnsBlockRules(draftCfg) }
    AlertDialog(
      onDismissRequest = { shadowConfirmApply = false },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Xác nhận áp dụng Shadow Hub?", "Confirm Shadow Hub Apply?"), color = NeonCyan) },
      text = {
        Text(
          VuzStrings.t(
            language,
            "Thao tác sẽ lưu snapshot (cho phép Hoàn tác 1 chạm) và cập nhật ${domains.size + keywords.size} luật chặn DNS trong VuzDnsVpnService (${draftCfg.warnings.size} cảnh báo bảo mật).",
            "This saves a rollback snapshot and updates ${domains.size + keywords.size} local DNS block rules in VuzDnsVpnService (${draftCfg.warnings.size} security warnings).",
          ),
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            shadowConfirmApply = false
            shadowPreviousIni = shadowAppliedIni
            shadowAppliedIni = shadowIniDraft
            VuzDnsVpnService.setShadowBlockRules(domains, keywords)
            statusBanner = VuzStrings.t(
              language,
              "Đã áp dụng Shadow Hub & đồng bộ ${domains.size + keywords.size} luật DNS.",
              "Applied Shadow Hub & synced ${domains.size + keywords.size} DNS block rules.",
            )
          },
          modifier = Modifier.heightIn(min = 48.dp).testTag("shadow_confirm_apply_btn"),
        ) {
          Text(VuzStrings.t(language, "Xác nhận", "Confirm"))
        }
      },
      dismissButton = {
        TextButton(onClick = { shadowConfirmApply = false }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }

  if (confirmPurgeAll) {
    AlertDialog(
      onDismissRequest = { confirmPurgeAll = false },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Xóa toàn bộ Watchtower?", "Delete All Watchtower Data?"), color = RoseDanger) },
      text = {
        Text(
          VuzStrings.t(
            language,
            "Thao tác này sẽ xóa toàn bộ nguồn RSS/Atom và cache bài viết đã lưu trên server.",
            "This removes all RSS/Atom watch sources and cached feed items on the server.",
          ),
          color = TextPrimary,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            confirmPurgeAll = false
            scope.launch {
              ecoClient.purgeAllWatchtower(settings.backendUrl, accessToken, settings.localServerToken)
                .onSuccess {
                  watchSources = emptyList()
                  statusBanner = VuzStrings.t(language, "Đã xóa toàn bộ Watchtower.", "Purged all Watchtower data.")
                }
            }
          },
          colors = ButtonDefaults.buttonColors(containerColor = RoseDanger),
        ) {
          Text(VuzStrings.t(language, "Xóa hết", "Delete All"))
        }
      },
      dismissButton = {
        TextButton(onClick = { confirmPurgeAll = false }) {
          Text(VuzStrings.t(language, "Hủy", "Cancel"))
        }
      },
    )
  }
}
