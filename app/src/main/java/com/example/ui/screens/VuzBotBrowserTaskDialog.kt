package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AppLanguage
import com.example.tools.VuzBotWebTaskEngine
import com.example.tools.WebTaskResult
import com.example.ui.theme.*
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI

/**
 * Sandboxed in-app Browser Bot dialog for JavaScript-rendered web apps (SPA, React/Vue,
 * Google Apps Script `/exec` pages) where static HTTP form scraping finds 0 `<form>` tags.
 *
 * Security hardening:
 * - Zero `addJavascriptInterface` exposure.
 * - `allowFileAccess = false`, `allowContentAccess = false`, `mixedContentMode = NEVER_ALLOW`.
 * - Blocks non-http(s) schemes and private/LAN/metadata IP literals in `shouldOverrideUrlLoading`.
 * - Uses strictly JSON-escaped JS payloads (`JSONObject.quote`) for auto-fill and DOM extraction.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun VuzBotBrowserTaskDialog(
  language: AppLanguage,
  targetUrl: String,
  lookupValue: String,
  hintKeys: List<String>,
  extractKeywords: List<String>,
  isGoogleAppsScript: Boolean,
  onDismiss: () -> Unit,
  onResultExtracted: (WebTaskResult) -> Unit,
) {
  val context = LocalContext.current
  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var pageLoaded by remember { mutableStateOf(false) }
  var pageTitle by remember { mutableStateOf("") }
  var currentUrl by remember { mutableStateOf(targetUrl) }
  var statusBanner by remember {
    mutableStateOf(
      if (isGoogleAppsScript) {
        VuzStrings.t(
          language,
          "Đang tải trang Google Apps Script... Chờ trang hiện xong rồi nhấn 'Tự điền' hoặc chạm trực tiếp vào ô nhập.",
          "Loading Google Apps Script... Wait until rendered, then tap 'Auto-Fill' or interact directly.",
        )
      } else {
        VuzStrings.t(
          language,
          "Đang tải trang JS... Sau khi hiện form hãy nhấn 'Tự điền' và 'Lấy kết quả'.",
          "Loading JS page... Once rendered, tap 'Auto-Fill' and 'Extract Result'.",
        )
      },
    )
  }
  var statusIsWarning by remember { mutableStateOf(false) }
  var showPasteBox by remember { mutableStateOf(false) }
  var pastedText by remember { mutableStateOf("") }
  val startMs = remember { System.currentTimeMillis() }

  val safeInitialUrl = remember(targetUrl) {
    val (ok, clean, _) = VuzBotWebTaskEngine.validateTargetUrl(targetUrl, allowLoopback = true)
    if (ok) clean else "about:blank"
  }
  val hostLabel = remember(currentUrl) {
    runCatching { URI(currentUrl).host.orEmpty() }.getOrDefault("").ifBlank { currentUrl.take(36) }
  }

  DisposableEffect(Unit) {
    onDispose {
      webViewRef?.apply {
        stopLoading()
        destroy()
      }
      webViewRef = null
    }
  }

  fun decodeEvalJson(raw: String?): JSONObject? {
    if (raw.isNullOrBlank() || raw == "null") return null
    return runCatching {
      val unwrapped = JSONTokener(raw).nextValue()
      when (unwrapped) {
        is String -> JSONObject(unwrapped)
        is JSONObject -> unwrapped
        else -> null
      }
    }.getOrNull()
  }

  fun runAutoFill() {
    val wv = webViewRef ?: return
    if (lookupValue.isBlank()) {
      statusBanner = VuzStrings.t(
        language,
        "Chưa có giá trị để tự điền (vd: số báo danh). Hãy nhập trực tiếp trên trang bên dưới.",
        "No lookup value detected. Enter it directly in the page below.",
      )
      statusIsWarning = true
      return
    }
    val js = VuzBotWebTaskEngine.buildAutoFillJs(lookupValue, hintKeys, autoClickSubmit = true)
    wv.evaluateJavascript(js) { raw ->
      val obj = decodeEvalJson(raw)
      val status = obj?.optString("status").orEmpty()
      val crossCount = obj?.optInt("crossOriginCount", 0) ?: 0
      when (status) {
        "filled_and_submitted" -> {
          val field = obj?.optString("matchedField").orEmpty()
          val btn = obj?.optString("clickedButton").orEmpty()
          statusBanner = VuzStrings.t(
            language,
            "Đã điền '$lookupValue' vào '$field' và nhấn '$btn'. Chờ 1-2 giây rồi bấm 'Lấy kết quả'!",
            "Filled '$lookupValue' into '$field' and clicked '$btn'. Wait 1-2s then tap 'Extract Result'!",
          )
          statusIsWarning = false
        }
        "filled_only" -> {
          val field = obj?.optString("matchedField").orEmpty()
          statusBanner = VuzStrings.t(
            language,
            "Đã điền '$lookupValue' vào '$field'. Hãy bấm nút Tra cứu ngay trên trang rồi bấm 'Lấy kết quả'.",
            "Filled '$lookupValue' into '$field'. Tap the submit button on page, then 'Extract Result'.",
          )
          statusIsWarning = false
        }
        "cross_origin_iframe" -> {
          statusBanner = VuzStrings.t(
            language,
            "Form nằm trong iframe bảo mật khác nguồn (Google Apps Script). Chạm 'Chép mã' rồi dán thẳng vào ô bên dưới, sau đó copy kết quả & bấm 'Dán tách'.",
            "Form is inside a cross-origin sandbox iframe (Apps Script). Tap 'Copy' to paste directly, then copy the result & tap 'Paste'.",
          )
          statusIsWarning = true
          showPasteBox = true
        }
        else -> {
          statusBanner = if (crossCount > 0) {
            VuzStrings.t(
              language,
              "Không chạm tới được iframe bảo mật. Bạn có thể thao tác trực tiếp ngay trên trang bên dưới.",
              "Cannot access cross-origin iframe. You can interact directly on the page below.",
            )
          } else {
            VuzStrings.t(
              language,
              "Chưa thấy ô nhập liệu (trang có thể đang tải). Hãy chờ vài giây hoặc nhập tay bên dưới.",
              "No input found yet (page may still be loading). Wait a moment or type manually below.",
            )
          }
          statusIsWarning = true
        }
      }
    }
  }

  fun extractFromDom() {
    val wv = webViewRef ?: return
    val js = VuzBotWebTaskEngine.buildExtractDomJs()
    wv.evaluateJavascript(js) { raw ->
      val obj = decodeEvalJson(raw)
      if (obj == null) {
        statusBanner = VuzStrings.t(language, "Không đọc được nội dung trang. Hãy copy & dùng nút 'Dán tách'.", "Could not read page DOM. Copy text and use 'Paste'.")
        statusIsWarning = true
        showPasteBox = true
        return@evaluateJavascript
      }
      val text = obj.optString("text").trim()
      val title = obj.optString("title").ifBlank { pageTitle }
      val crossCount = obj.optInt("crossOriginCount", 0)
      val rowsArr = obj.optJSONArray("rows")
      val tableRows = mutableListOf<List<String>>()
      if (rowsArr != null) {
        for (i in 0 until rowsArr.length()) {
          val r = rowsArr.optJSONArray(i) ?: continue
          val cells = (0 until r.length()).mapNotNull { idx -> r.optString(idx).trim().takeIf { it.isNotBlank() } }
          if (cells.size >= 2) tableRows += cells
        }
      }
      if (text.length < 30 && tableRows.isEmpty() && crossCount > 0) {
        statusBanner = VuzStrings.t(
          language,
          "Google Apps Script chặn đọc chéo iframe. Hãy giữ tay chọn & chép kết quả trên trang, rồi bấm 'Dán tách' để bot lọc điểm!",
          "Cross-origin iframe blocks DOM read. Select & copy the result above, then tap 'Paste' to extract scores!",
        )
        statusIsWarning = true
        showPasteBox = true
        return@evaluateJavascript
      }
      val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
      val res = VuzBotWebTaskEngine.extractResultFromPlainText(
        rawText = text,
        finalUrl = currentUrl,
        pageTitle = title,
        extractKeywords = extractKeywords,
        elapsedMs = elapsed,
        tableRows = tableRows,
      )
      onResultExtracted(res)
    }
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      color = ObsidianBg,
      shape = RoundedCornerShape(16.dp),
      border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.5f)),
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 8.dp, vertical = 20.dp)
        .testTag("browser_bot_dialog"),
    ) {
      Column(Modifier.fillMaxSize()) {
        // Top header bar
        Surface(color = SurfaceElevated, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(Icons.Filled.SmartToy, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                VuzStrings.t(language, "Bot Trình duyệt (JS Live)", "Live Browser Bot (JS)"),
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                hostLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (pageLoaded) EmeraldSuccess else AmberWarning,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            if (lookupValue.isNotBlank()) {
              TextButton(
                onClick = {
                  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                  cm.setPrimaryClip(ClipData.newPlainText("VuzBot Lookup Value", lookupValue))
                  statusBanner = VuzStrings.t(language, "Đã chép '$lookupValue' — dán vào ô tra cứu!", "Copied '$lookupValue' — paste into the page!")
                  statusIsWarning = false
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("browser_bot_copy_val_btn"),
              ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(lookupValue.take(12), maxLines = 1)
              }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("browser_bot_close_btn")) {
              Icon(Icons.Filled.Close, contentDescription = VuzStrings.t(language, "Đóng", "Close"), tint = TextPrimary)
            }
          }
        }

        // Status banner
        Surface(
          color = (if (statusIsWarning) AmberWarning else NeonCyan).copy(alpha = 0.12f),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            statusBanner,
            style = MaterialTheme.typography.labelSmall,
            color = if (statusIsWarning) AmberWarning else TextPrimary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          )
        }

        // Embedded sandboxed WebView
        AndroidView(
          factory = { ctx ->
            WebView(ctx).apply {
              settings.javaScriptEnabled = true
              settings.domStorageEnabled = true
              settings.allowFileAccess = false
              settings.allowContentAccess = false
              settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
              settings.setSupportMultipleWindows(false)
              settings.javaScriptCanOpenWindowsAutomatically = false
              settings.useWideViewPort = true
              settings.loadWithOverviewMode = true
              webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                  val u = request?.url ?: return true
                  val scheme = u.scheme?.lowercase().orEmpty()
                  if (scheme !in setOf("http", "https")) return true
                  val host = u.host?.lowercase().orEmpty()
                  if (host.startsWith("169.254.") || host.startsWith("100.64.") || host.startsWith("192.168.") || host.startsWith("10.")) {
                    return true
                  }
                  return false
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                  super.onPageFinished(view, url)
                  pageLoaded = true
                  currentUrl = url.orEmpty().ifBlank { currentUrl }
                  pageTitle = view?.title.orEmpty()
                  if (isGoogleAppsScript) {
                    statusBanner = VuzStrings.t(
                      language,
                      "Trang đã tải! Nhấn 'Tự điền' hoặc chạm vào ô SBD để nhập trực tiếp.",
                      "Page loaded! Tap 'Auto-Fill' or tap the input field directly.",
                    )
                  } else {
                    statusBanner = VuzStrings.t(
                      language,
                      "Trang đã sẵn sàng. Nhấn 'Tự điền & Gửi' hoặc 'Lấy kết quả'.",
                      "Page ready. Tap 'Auto-Fill & Submit' or 'Extract Result'.",
                    )
                  }
                  statusIsWarning = false
                }
              }
              loadUrl(safeInitialUrl)
              webViewRef = this
            }
          },
          modifier = Modifier.weight(1f).fillMaxWidth(),
        )

        // Optional paste-to-extract fallback for cross-origin Google Apps Script iframes
        if (showPasteBox) {
          Surface(color = SurfaceElevated, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              OutlinedTextField(
                value = pastedText,
                onValueChange = { pastedText = it },
                label = { Text(VuzStrings.t(language, "Dán kết quả vừa copy từ trang vào đây", "Paste copied result text here")) },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth().testTag("browser_bot_paste_input"),
              )
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                  onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    if (clip.isNotBlank()) pastedText = clip
                  },
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                  Text(VuzStrings.t(language, "Dán Clipboard", "Paste Clip"), maxLines = 1)
                }
                Button(
                  onClick = {
                    val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    onResultExtracted(
                      VuzBotWebTaskEngine.extractResultFromPlainText(
                        rawText = pastedText,
                        finalUrl = currentUrl,
                        pageTitle = pageTitle.ifBlank { hostLabel },
                        extractKeywords = extractKeywords,
                        elapsedMs = elapsed,
                      ),
                    )
                  },
                  enabled = pastedText.isNotBlank(),
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("browser_bot_paste_submit_btn"),
                ) {
                  Text(VuzStrings.t(language, "Tách điểm", "Extract"), maxLines = 1)
                }
              }
            }
          }
        }

        // Bottom automation toolbar
        Surface(color = SurfaceElevated, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            FilledTonalButton(
              onClick = { runAutoFill() },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("browser_bot_autofill_btn"),
            ) {
              Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Tự điền", "Auto-Fill"), maxLines = 1)
            }
            Button(
              onClick = { extractFromDom() },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("browser_bot_extract_btn"),
            ) {
              Icon(Icons.Filled.DownloadDone, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Lấy kết quả", "Extract"), maxLines = 1)
            }
            OutlinedButton(
              onClick = { showPasteBox = !showPasteBox },
              modifier = Modifier.heightIn(min = 48.dp).testTag("browser_bot_toggle_paste_btn"),
            ) {
              Icon(Icons.Filled.ContentPaste, contentDescription = VuzStrings.t(language, "Dán tách", "Paste"), modifier = Modifier.size(16.dp))
            }
          }
        }
      }
    }
  }
}
