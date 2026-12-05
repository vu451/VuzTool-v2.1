package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AppLanguage
import com.example.ui.theme.*

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SandboxedWebAppDialog(
  title: String,
  url: String,
  language: AppLanguage,
  onDismiss: () -> Unit,
  onBlockedNavigation: (String) -> Unit = {},
) {
  var loadingProgress by remember { mutableStateOf(0) }
  var currentUrl by remember(url) { mutableStateOf(url) }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      color = SurfaceDark,
      modifier = Modifier
        .fillMaxSize()
        .padding(10.dp),
      shape = MaterialTheme.shapes.large,
    ) {
      Column(modifier = Modifier.fillMaxSize()) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(Icons.Filled.Lock, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
            Column {
              Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1)
              Text(currentUrl, style = MaterialTheme.typography.labelSmall, color = NeonCyan, maxLines = 1)
            }
          }
          IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.Close, contentDescription = VuzStrings.t(language, "Đóng", "Close"), tint = TextPrimary)
          }
        }
        if (loadingProgress in 1..99) {
          LinearProgressIndicator(
            progress = { loadingProgress / 100f },
            modifier = Modifier.fillMaxWidth(),
            color = NeonCyan,
          )
        }
        HorizontalDivider(color = SurfaceBorder)
        AndroidView(
          modifier = Modifier.weight(1f).fillMaxWidth(),
          factory = { ctx ->
            WebView(ctx).apply {
              settings.javaScriptEnabled = true
              settings.domStorageEnabled = true
              settings.allowFileAccess = false
              settings.allowContentAccess = false
              @Suppress("DEPRECATION")
              settings.allowFileAccessFromFileURLs = false
              @Suppress("DEPRECATION")
              settings.allowUniversalAccessFromFileURLs = false
              settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
              webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                  val next = request?.url?.toString().orEmpty()
                  val allowed = next.startsWith("https://", ignoreCase = true)
                  if (!allowed) {
                    onBlockedNavigation(
                      VuzStrings.t(language, "Đã chặn chuyển hướng không phải HTTPS: $next", "Blocked non-HTTPS navigation: $next")
                    )
                  } else {
                    currentUrl = next
                  }
                  return !allowed
                }
              }
              webChromeClient = object : android.webkit.WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                  loadingProgress = newProgress
                }
              }
              if (url.startsWith("https://", ignoreCase = true)) {
                loadUrl(url)
              }
            }
          },
        )
      }
    }
  }
}
