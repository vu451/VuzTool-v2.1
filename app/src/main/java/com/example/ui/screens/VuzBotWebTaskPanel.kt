package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.model.AppLanguage
import com.example.tools.*
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import kotlinx.coroutines.launch

/**
 * Native in-app Web Task Automation UI for VuzBot:
 * user supplies a link + natural Vietnamese/English task description (e.g.
 * "điền sbd 01023456 lấy điểm trả về"), bot inspects forms safely, shows an
 * editable preview, waits for user confirmation, submits with session cookies
 * preserved, and returns clean extracted tables/score lines.
 */
@Composable
fun VuzBotWebTaskPanel(
  language: AppLanguage,
  onAuditAction: (String, String, String) -> Unit = { _, _, _ -> },
  onSendResultToBot: ((String) -> Unit)? = null,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val engine = remember { VuzBotWebTaskEngine(allowLoopbackForLocalDemo = true) }

  var urlInput by rememberSaveable { mutableStateOf("") }
  var taskDescInput by rememberSaveable { mutableStateOf("") }
  var busy by remember { mutableStateOf(false) }
  var inspection by remember { mutableStateOf<WebTaskInspection?>(null) }
  var selectedFormIdx by remember { mutableIntStateOf(0) }
  var fieldDrafts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
  var parsedPlan by remember { mutableStateOf<WebTaskIntentPlan?>(null) }
  var taskResult by remember { mutableStateOf<WebTaskResult?>(null) }
  var statusNote by remember { mutableStateOf<String?>(null) }
  var showBrowserBotDialog by remember { mutableStateOf(false) }

  fun inspectAndPlan(targetUrl: String, desc: String) {
    val cleanUrl = targetUrl.trim()
    if (cleanUrl.isBlank()) {
      statusNote = VuzStrings.t(language, "Hãy nhập URL trang web trước.", "Please enter a target URL first.")
      return
    }
    scope.launch {
      busy = true
      statusNote = null
      taskResult = null
      val res = engine.inspectPage(cleanUrl)
      inspection = res
      selectedFormIdx = 0
      if (res.ok && res.forms.isNotEmpty()) {
        val f = res.forms.first()
        val plan = VuzBotWebTaskEngine.parseTaskDescription(desc, f)
        parsedPlan = plan
        val initDrafts = linkedMapOf<String, String>()
        f.visibleFields.forEach { field ->
          initDrafts[field.name] = plan.fieldValues[field.name] ?: field.value
        }
        fieldDrafts = initDrafts
      } else {
        parsedPlan = VuzBotWebTaskEngine.parseTaskDescription(desc, null)
        fieldDrafts = emptyMap()
      }
      onAuditAction("vuzbot_webtask_inspect", "url=${cleanUrl.take(80)} ok=${res.ok}", if (res.ok) "INFO" else "WARN")
      busy = false
    }
  }

  CyberCard(accentColor = ElectricPurple) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f),
      ) {
        Icon(Icons.Filled.TravelExplore, contentDescription = null, tint = ElectricPurple)
        Text(
          VuzStrings.t(language, "VuzBot Web Task (Làm việc trên Web)", "VuzBot Web Task Automation"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
        )
      }
      NeonBadge("AUTO FORM", NeonCyan)
    }

    Spacer(Modifier.height(4.dp))
    Text(
      VuzStrings.t(
        language,
        "Đưa link + mô tả việc (vd: \"điền sbd 01023456 lấy điểm trả về\"). Bot đọc form, cho bạn xem trước rồi gửi & trả kết quả dạng bảng.",
        "Provide a link + task prompt (e.g. \"fill sbd 01023456 and return scores\"). Bot inspects forms, previews values, confirms, and extracts results.",
      ),
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )

    Spacer(Modifier.height(8.dp))
    FilledTonalButton(
      onClick = {
        val srv = VuzEmbeddedLocalServer.start(versionName = BuildConfig.VERSION_NAME).getOrNull()
        if (srv != null) {
          val demoUrl = "${srv.baseUrl}/tracuu"
          val demoDesc = "điền sbd 01023456 lấy điểm trả về"
          urlInput = demoUrl
          taskDescInput = demoDesc
          inspectAndPlan(demoUrl, demoDesc)
        } else {
          statusNote = VuzStrings.t(language, "Không mở được Local Server mẫu.", "Failed to start local demo server.")
        }
      },
      enabled = !busy,
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("webtask_demo_btn"),
    ) {
      Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(6.dp))
      Text(
        VuzStrings.t(language, "Thử ngay: Tra điểm mẫu offline (SBD 01023456)", "Try Demo: Offline Score Lookup (01023456)"),
        maxLines = 1,
      )
    }

    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
      value = urlInput,
      onValueChange = { urlInput = it },
      label = { Text(VuzStrings.t(language, "Link trang web cần làm việc", "Target Web Page URL")) },
      placeholder = { Text("https://tracuu.example.edu.vn/diem") },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().testTag("webtask_url_input"),
    )
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
      value = taskDescInput,
      onValueChange = { taskDescInput = it },
      label = { Text(VuzStrings.t(language, "Mô tả công việc cho bot", "Task Description for Bot")) },
      placeholder = { Text("điền sbd 01023456 lấy điểm trả về") },
      minLines = 2,
      maxLines = 3,
      modifier = Modifier.fillMaxWidth().testTag("webtask_desc_input"),
    )

    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      Button(
        onClick = { inspectAndPlan(urlInput, taskDescInput) },
        enabled = !busy && urlInput.isNotBlank(),
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("webtask_inspect_btn"),
      ) {
        if (busy) {
          CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ObsidianBg)
        } else {
          Icon(Icons.Filled.FindInPage, contentDescription = null, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(6.dp))
        Text(VuzStrings.t(language, "1. Quét Form", "1. Inspect Form"), maxLines = 1)
      }
      OutlinedButton(
        onClick = {
          val cleanUrl = urlInput.trim()
          scope.launch {
            busy = true
            statusNote = null
            val plan = VuzBotWebTaskEngine.parseTaskDescription(taskDescInput, null)
            val res = engine.fetchAndExtract(cleanUrl, plan.extractKeywords)
            taskResult = res
            onAuditAction("vuzbot_webtask_read", "url=${cleanUrl.take(80)} ok=${res.ok}", if (res.ok) "INFO" else "WARN")
            busy = false
          }
        },
        enabled = !busy && urlInput.isNotBlank(),
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("webtask_quick_read_btn"),
      ) {
        Icon(Icons.AutoMirrored.Filled.Article, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(VuzStrings.t(language, "Đọc nhanh", "Quick Read"), maxLines = 1)
      }
    }

    Spacer(Modifier.height(6.dp))
    OutlinedButton(
      onClick = {
        parsedPlan = VuzBotWebTaskEngine.parseTaskDescription(taskDescInput, null)
        showBrowserBotDialog = true
      },
      enabled = !busy && urlInput.isNotBlank(),
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("webtask_open_browser_bot_btn"),
    ) {
      Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(6.dp))
      Text(
        VuzStrings.t(
          language,
          "Mở Bot Trình duyệt (JS / Google Apps Script)",
          "Open Live Browser Bot (JS / Apps Script)",
        ),
        maxLines = 1,
      )
    }

    statusNote?.let { msg ->
      Spacer(Modifier.height(6.dp))
      Text(msg, style = MaterialTheme.typography.labelSmall, color = AmberWarning)
    }

    // Step 2: Inspection preview & editable form fields
    inspection?.let { insp ->
      Spacer(Modifier.height(10.dp))
      if (!insp.ok) {
        Surface(
          color = RoseDanger.copy(alpha = 0.12f),
          shape = RoundedCornerShape(10.dp),
          border = BorderStroke(1.dp, RoseDanger.copy(alpha = 0.5f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            insp.error ?: VuzStrings.t(language, "Không thể phân tích trang.", "Could not inspect page."),
            style = MaterialTheme.typography.bodySmall,
            color = RoseDanger,
            modifier = Modifier.padding(10.dp),
          )
        }
      } else {
        Surface(
          color = ObsidianBg,
          shape = RoundedCornerShape(12.dp),
          border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
          modifier = Modifier.fillMaxWidth().testTag("webtask_preview_card"),
        ) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Text(
                insp.pageTitle.take(48),
                style = MaterialTheme.typography.titleSmall,
                color = NeonCyan,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
              )
              NeonBadge("${insp.forms.size} form", EmeraldSuccess)
            }

            if (insp.hasCaptcha || insp.hasPasswordField || insp.likelyRequiresJs) {
              Surface(
                color = AmberWarning.copy(alpha = 0.12f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  if (insp.hasCaptcha) {
                    Text(
                      VuzStrings.t(language, "⚠ Phát hiện CAPTCHA: hãy xác minh trực tiếp trên trình duyệt.", "⚠ CAPTCHA detected: please verify manually in browser."),
                      style = MaterialTheme.typography.labelSmall,
                      color = AmberWarning,
                    )
                  }
                  if (insp.hasPasswordField) {
                    Text(
                      VuzStrings.t(language, "⚠ Trang yêu cầu đăng nhập: không lưu mật khẩu vào bot.", "⚠ Login form detected: avoid entering sensitive passwords."),
                      style = MaterialTheme.typography.labelSmall,
                      color = AmberWarning,
                    )
                  }
                  if (insp.isGoogleAppsScript) {
                    Text(
                      VuzStrings.t(
                        language,
                        "⚡ Phát hiện Google Apps Script: trang tải form bằng JS/iframe sandbox nên Quét tĩnh thấy 0 form. Hãy bấm 'Mở Bot Trình duyệt' ngay bên dưới!",
                        "⚡ Google Apps Script detected: form renders via JS/iframe sandbox so static scan finds 0 forms. Tap 'Open Live Browser Bot' below!",
                      ),
                      style = MaterialTheme.typography.labelSmall,
                      color = NeonCyan,
                    )
                  } else if (insp.likelyRequiresJs) {
                    Text(
                      VuzStrings.t(language, "⚠ Trang dùng JavaScript động (SPA), hãy mở Bot Trình duyệt để tự điền & lấy kết quả.", "⚠ JS-rendered page detected; use Live Browser Bot to auto-fill & extract."),
                      style = MaterialTheme.typography.labelSmall,
                      color = AmberWarning,
                    )
                  }
                  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                      onClick = { showBrowserBotDialog = true },
                      modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                      Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(Modifier.width(4.dp))
                      Text(VuzStrings.t(language, "Bot Trình duyệt", "Browser Bot"))
                    }
                    TextButton(
                      onClick = {
                        runCatching {
                          val intent = Intent(Intent.ACTION_VIEW, Uri.parse(insp.finalUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                          context.startActivity(intent)
                        }
                      },
                      modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                      Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(Modifier.width(4.dp))
                      Text(VuzStrings.t(language, "Trình duyệt ngoài", "External"))
                    }
                  }
                }
              }
            }

            parsedPlan?.let { plan ->
              Text(plan.summary, style = MaterialTheme.typography.labelSmall, color = EmeraldSuccess)
            }

            val activeForm = insp.forms.getOrNull(selectedFormIdx)
            if (activeForm == null) {
              Text(
                VuzStrings.t(
                  language,
                  "Trang không có thẻ <form> tĩnh. Nhấn 'Dùng Bot Trình duyệt (JS)' để tự điền & lấy kết quả, hoặc 'Đọc nhanh' nếu là trang văn bản.",
                  "No static HTML <form> found. Use 'Live Browser Bot (JS)' to auto-fill & extract, or 'Quick Read' for plain text.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
              )
              Button(
                onClick = { showBrowserBotDialog = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("webtask_preview_browser_bot_btn"),
              ) {
                Icon(Icons.Filled.SmartToy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(VuzStrings.t(language, "Dùng Bot Trình duyệt (Tự điền JS)", "Use Live Browser Bot (JS Auto-Fill)"))
              }
            } else {
              Text(
                "Action: ${activeForm.method} ${activeForm.actionUrl}" +
                  if (activeForm.hiddenFields.isNotEmpty()) " (+${activeForm.hiddenFields.size} hidden token)" else "",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = TextMuted,
              )
              activeForm.visibleFields.forEach { field ->
                val lbl = listOf(field.label, field.name).firstOrNull { it.isNotBlank() } ?: "field"
                OutlinedTextField(
                  value = fieldDrafts[field.name].orEmpty(),
                  onValueChange = { nv -> fieldDrafts = fieldDrafts + (field.name to nv) },
                  label = { Text("$lbl (${field.type})") },
                  placeholder = { if (field.placeholder.isNotBlank()) Text(field.placeholder) },
                  singleLine = field.type != "textarea",
                  modifier = Modifier.fillMaxWidth().testTag("webtask_field_${field.name}"),
                )
              }
              Button(
                onClick = {
                  scope.launch {
                    busy = true
                    val kws = parsedPlan?.extractKeywords.orEmpty()
                    val res = engine.submitConfirmedForm(activeForm, fieldDrafts, kws)
                    taskResult = res
                    onAuditAction(
                      "vuzbot_webtask_submit",
                      "method=${activeForm.method} url=${activeForm.actionUrl.take(80)} status=${res.statusCode}",
                      if (res.ok) "INFO" else "WARN",
                    )
                    busy = false
                  }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("webtask_submit_btn"),
              ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(VuzStrings.t(language, "2. Xác nhận gửi & lấy kết quả", "2. Confirm & Fetch Result"))
              }
            }
          }
        }
      }
    }

    // Step 3: Extracted Result
    taskResult?.let { res ->
      Spacer(Modifier.height(10.dp))
      Surface(
        color = ObsidianBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, (if (res.ok) EmeraldSuccess else RoseDanger).copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth().testTag("webtask_result_card"),
      ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
              if (res.ok) VuzStrings.t(language, "Kết quả bot lấy được", "Extracted Result")
              else VuzStrings.t(language, "Lỗi thực thi", "Task Error"),
              style = MaterialTheme.typography.titleSmall,
              color = if (res.ok) EmeraldSuccess else RoseDanger,
              fontWeight = FontWeight.Bold,
            )
            NeonBadge("HTTP ${res.statusCode} • ${res.elapsedMs}ms", NeonCyan)
          }

          res.warnings.forEach { w ->
            Text("⚠ $w", style = MaterialTheme.typography.labelSmall, color = AmberWarning)
          }
          res.error?.let { e ->
            Text(e, style = MaterialTheme.typography.bodySmall, color = RoseDanger)
          }

          if (res.tableRows.isNotEmpty()) {
            Surface(color = SurfaceElevated, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
              Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                res.tableRows.take(12).forEach { row ->
                  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(row.firstOrNull().orEmpty(), style = MaterialTheme.typography.bodySmall, color = TextSecondary, modifier = Modifier.weight(1f))
                    Text(
                      row.drop(1).joinToString(" | "),
                      style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                      color = NeonCyan,
                    )
                  }
                }
              }
            }
          }

          if (res.summaryText.isNotBlank()) {
            Text(
              res.summaryText,
              style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
              color = TextPrimary,
            )
          }

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
              onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("VuzBot Web Task Result", res.summaryText))
                statusNote = VuzStrings.t(language, "Đã chép kết quả vào Clipboard.", "Copied result to clipboard.")
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
              Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Sao chép", "Copy"), maxLines = 1)
            }
            if (onSendResultToBot != null && res.ok) {
              FilledTonalButton(
                onClick = {
                  onSendResultToBot(VuzBotWebTaskEngine.formatForVuzBotAudit(urlInput, taskDescInput, res))
                  statusNote = VuzStrings.t(language, "Đã đẩy kết quả sang VuzBot.", "Sent result to VuzBot.")
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
              ) {
                Icon(Icons.Filled.SmartToy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(VuzStrings.t(language, "Gửi VuzBot", "Send to Bot"), maxLines = 1)
              }
            }
          }

          if (res.tableRows.isEmpty() && res.matchedLines.size <= 2 && urlInput.isNotBlank()) {
            FilledTonalButton(
              onClick = { showBrowserBotDialog = true },
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("webtask_result_retry_browser_btn"),
            ) {
              Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(
                VuzStrings.t(
                  language,
                  "Kết quả quá ngắn (trang JS)? Mở Bot Trình duyệt",
                  "Result too short (JS page)? Open Browser Bot",
                ),
                maxLines = 1,
              )
            }
          }

          Text(
            VuzStrings.t(
              language,
              "Dữ liệu từ web được hiển thị ở dạng văn bản thuần, không tự chạy mã hoặc kích hoạt lệnh khác.",
              "Web data is displayed as plain text only and never executes scripts or triggers commands.",
            ),
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
          )
        }
      }
    }
  }

  if (showBrowserBotDialog && urlInput.isNotBlank()) {
    val activePlan = parsedPlan ?: VuzBotWebTaskEngine.parseTaskDescription(taskDescInput, null)
    val browserUrl = inspection?.takeIf { it.ok }?.finalUrl?.ifBlank { urlInput.trim() } ?: urlInput.trim()
    val isGas = inspection?.isGoogleAppsScript == true || VuzBotWebTaskEngine.detectGoogleAppsScript(browserUrl, "")
    VuzBotBrowserTaskDialog(
      language = language,
      targetUrl = browserUrl,
      lookupValue = activePlan.primaryLookupValue,
      hintKeys = activePlan.fieldValues.keys.toList(),
      extractKeywords = activePlan.extractKeywords,
      isGoogleAppsScript = isGas,
      onDismiss = { showBrowserBotDialog = false },
      onResultExtracted = { extracted ->
        showBrowserBotDialog = false
        taskResult = extracted
        statusNote = VuzStrings.t(
          language,
          "Đã lấy kết quả từ Bot Trình duyệt (${extracted.matchedLines.size} dòng).",
          "Extracted result from Live Browser Bot (${extracted.matchedLines.size} lines).",
        )
        onAuditAction(
          "vuzbot_webtask_browser_extract",
          "url=${browserUrl.take(80)} ok=${extracted.ok} rows=${extracted.tableRows.size}",
          if (extracted.ok) "INFO" else "WARN",
        )
      },
    )
  }
}
