package com.example.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.example.MainActivity
import com.example.R

class NetworkStatusGlanceWidget : GlanceAppWidget() {
  override suspend fun provideGlance(context: Context, id: GlanceId) {
    val state = NetworkWidgetStateProvider.probeCurrentState(context)
    provideContent {
      GlanceTheme {
        NetworkGlanceContent(context = context, state = state)
      }
    }
  }
}

@Composable
private fun NetworkGlanceContent(context: Context, state: NetworkWidgetState) {
  val openOnlineIntent = Intent(context, MainActivity::class.java).apply {
    putExtra(VuzQuickWidgetProvider.EXTRA_VUZ_DEST, VuzQuickWidgetProvider.DEST_ONLINE_LAN)
    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
  }

  Column(
    modifier = GlanceModifier
      .fillMaxSize()
      .background(GlanceTheme.colors.surface)
      .cornerRadius(16.dp)
      .padding(12.dp),
  ) {
    Row(
      modifier = GlanceModifier.fillMaxWidth().clickable(actionStartActivity(openOnlineIntent)),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = context.getString(R.string.widget_network_title),
        style = TextStyle(
          color = GlanceTheme.colors.primary,
          fontSize = 13.sp,
          fontWeight = FontWeight.Bold,
        ),
        modifier = GlanceModifier.defaultWeight(),
      )
      Text(
        text = if (state.isOnline) "ONLINE" else "OFFLINE",
        style = TextStyle(
          color = if (state.isOnline) GlanceTheme.colors.primary else GlanceTheme.colors.error,
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
        ),
      )
    }

    Spacer(GlanceModifier.defaultWeight())

    Column(modifier = GlanceModifier.clickable(actionStartActivity(openOnlineIntent))) {
      Text(
        text = "${context.getString(R.string.widget_network_transport)}: ${state.transportLabel}",
        style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 12.sp),
        maxLines = 1,
      )
      val bridgeText = if (state.localServerReachable) {
        context.getString(R.string.widget_network_bridge_up)
      } else if (state.termuxInstalled) {
        context.getString(R.string.widget_network_bridge_down)
      } else {
        context.getString(R.string.widget_network_termux_missing)
      }
      Text(
        text = bridgeText,
        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
        maxLines = 1,
      )
    }

    Spacer(GlanceModifier.defaultWeight())

    Button(
      text = context.getString(R.string.widget_network_refresh),
      onClick = actionRunCallback<NetworkRefreshActionCallback>(),
      modifier = GlanceModifier.fillMaxWidth(),
    )
  }
}

class NetworkRefreshActionCallback : ActionCallback {
  override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
    NetworkWidgetStateProvider.probeCurrentState(context)
    NetworkStatusGlanceWidget().updateAll(context)
  }
}

class NetworkStatusGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = NetworkStatusGlanceWidget()
}
