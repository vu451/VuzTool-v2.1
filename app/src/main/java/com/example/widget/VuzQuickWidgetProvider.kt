package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R

class VuzQuickWidgetProvider : AppWidgetProvider() {

  override fun onUpdate(
    context: Context,
    appWidgetManager: AppWidgetManager,
    appWidgetIds: IntArray,
  ) {
    appWidgetIds.forEach { widgetId ->
      val views = buildRemoteViews(context)
      appWidgetManager.updateAppWidget(widgetId, views)
    }
  }

  companion object {
    const val EXTRA_VUZ_DEST = "extra_vuz_dest"
    const val DEST_AI = "ai_hub"
    const val DEST_DAILY_QR = "personal_qr"
    const val DEST_TODOS = "personal_todos"
    const val DEST_POMODORO = "personal_pomodoro"
    const val DEST_CODE_STUDIO = "dev_studio"
    const val DEST_ONLINE_LAN = "online_center"

    fun buildRemoteViews(context: Context): RemoteViews {
      val views = RemoteViews(context.packageName, R.layout.widget_vuz_quick)
      views.setTextViewText(R.id.widget_title, "KIM VŨ v${com.example.BuildConfig.VERSION_NAME}")
      views.setOnClickPendingIntent(R.id.widget_btn_ai, pendingNavIntent(context, 101, DEST_AI))
      views.setOnClickPendingIntent(R.id.widget_btn_qr, pendingNavIntent(context, 102, DEST_DAILY_QR))
      views.setOnClickPendingIntent(R.id.widget_btn_code, pendingNavIntent(context, 103, DEST_CODE_STUDIO))
      views.setOnClickPendingIntent(R.id.widget_btn_lan, pendingNavIntent(context, 104, DEST_ONLINE_LAN))
      views.setOnClickPendingIntent(R.id.widget_title, pendingNavIntent(context, 100, "dashboard"))
      return views
    }

    private fun pendingNavIntent(context: Context, requestCode: Int, destKey: String): PendingIntent {
      val intent = Intent(context, MainActivity::class.java).apply {
        action = "com.example.ACTION_WIDGET_NAV_$destKey"
        putExtra(EXTRA_VUZ_DEST, destKey)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
      val flags = PendingIntent.FLAG_UPDATE_CURRENT or
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
      return PendingIntent.getActivity(context, requestCode, intent, flags)
    }

    fun requestPinQuickWidget(context: Context): Pair<Boolean, String> {
      val mgr = context.getSystemService(AppWidgetManager::class.java)
        ?: return false to "Thiết bị không hỗ trợ AppWidgetManager."
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr.isRequestPinAppWidgetSupported) {
        val provider = ComponentName(context, VuzQuickWidgetProvider::class.java)
        val ok = mgr.requestPinAppWidget(provider, null, null)
        return if (ok) {
          true to "Đã gửi yêu cầu ghim Widget Vz Tool lên màn hình chính."
        } else {
          false to "Launcher hiện tại không cho phép ghim Widget tự động."
        }
      }
      return false to "Hãy nhấn giữ màn hình chính > Tiện ích (Widgets) > chọn Vz Tool."
    }
  }
}
