package com.example.tools

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.R

class TodoReminderReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val title = intent.getStringExtra(EXTRA_TITLE) ?: "Vuz Tool Reminder"
    val body = intent.getStringExtra(EXTRA_BODY) ?: "Đến hạn công việc đã hẹn."
    val id = intent.getIntExtra(EXTRA_ID, 8001)
    ReminderNotifier.postLocalAlert(context, id, title, body)
  }

  companion object {
    const val EXTRA_TITLE = "extra_title"
    const val EXTRA_BODY = "extra_body"
    const val EXTRA_ID = "extra_id"
  }
}

object ReminderNotifier {
  private const val CHANNEL_ID = "vuz_reminders"

  fun ensureChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      if (nm.getNotificationChannel(CHANNEL_ID) == null) {
        val ch = NotificationChannel(
          CHANNEL_ID,
          "Vuz Tool Reminders & Timers",
          NotificationManager.IMPORTANCE_DEFAULT,
        )
        nm.createNotificationChannel(ch)
      }
    }
  }

  fun hasNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else true
  }

  fun postLocalAlert(context: Context, id: Int, title: String, body: String) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
      return
    }
    ensureChannel(context)
    val notif = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(title)
      .setContentText(body)
      .setAutoCancel(true)
      .build()
    try {
      NotificationManagerCompat.from(context).notify(id, notif)
    } catch (e: SecurityException) {
      com.example.security.VuzLogger.w("ReminderNotifier", "POST_NOTIFICATIONS missing or revoked when posting alert", e)
    }
  }

  fun scheduleTodoReminder(context: Context, todoId: String, title: String, triggerAtMillis: Long): Boolean {
    if (triggerAtMillis <= System.currentTimeMillis()) return false
    ensureChannel(context)
    val reqCode = todoId.hashCode()
    val intent = Intent(context, TodoReminderReceiver::class.java).apply {
      putExtra(TodoReminderReceiver.EXTRA_ID, reqCode)
      putExtra(TodoReminderReceiver.EXTRA_TITLE, "Nhắc việc Vuz Tool")
      putExtra(TodoReminderReceiver.EXTRA_BODY, title)
    }
    val pi = PendingIntent.getBroadcast(
      context,
      reqCode,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
      } else {
        am.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
      }
      true
    }.getOrDefault(false)
  }

  fun cancelTodoReminder(context: Context, todoId: String) {
    val reqCode = todoId.hashCode()
    val intent = Intent(context, TodoReminderReceiver::class.java)
    val pi = PendingIntent.getBroadcast(
      context,
      reqCode,
      intent,
      PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
    )
    if (pi != null) {
      val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
      runCatching { am?.cancel(pi) }
      pi.cancel()
    }
  }
}
