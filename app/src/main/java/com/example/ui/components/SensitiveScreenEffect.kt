package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AppLanguage
import com.example.ui.theme.VuzStrings

private tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivity()
  else -> null
}

/**
 * Sets WindowManager.LayoutParams.FLAG_SECURE while a sensitive surface (Password Vault,
 * Recovery Codes, Encrypted Backup) is visible to block screenshots and Recents thumbnails.
 */
@Composable
fun SensitiveScreenEffect(enabled: Boolean) {
  val context = LocalContext.current
  DisposableEffect(context, enabled) {
    val window = context.findActivity()?.window
    if (enabled && window != null) {
      window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    onDispose {
      if (enabled && window != null) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
      }
    }
  }
}

@Composable
fun PermissionRationaleDialog(
  title: String,
  explanation: String,
  dataPrivacyNote: String,
  language: AppLanguage,
  onAllow: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surface,
    icon = { Icon(Icons.Filled.PrivacyTip, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
    title = { Text(text = title, fontWeight = FontWeight.Bold) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = explanation, style = MaterialTheme.typography.bodyMedium)
        Surface(
          color = MaterialTheme.colorScheme.surfaceVariant,
          shape = MaterialTheme.shapes.small,
        ) {
          Text(
            text = dataPrivacyNote,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(10.dp),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = onAllow,
        modifier = Modifier.heightIn(min = 48.dp).testTag("permission_rationale_allow"),
      ) {
        Text(VuzStrings.t(language, "Tiếp tục", "Continue"))
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.heightIn(min = 48.dp).testTag("permission_rationale_deny"),
      ) {
        Text(VuzStrings.t(language, "Để sau", "Not Now"))
      }
    },
  )
}
