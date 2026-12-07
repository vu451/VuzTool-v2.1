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

class PomodoroGlanceWidget : GlanceAppWidget() {
  override suspend fun provideGlance(context: Context, id: GlanceId) {
    val state = PomodoroWidgetStateStore.load(context)
    provideContent {
      GlanceTheme {
        PomodoroGlanceContent(context = context, state = state)
      }
    }
  }
}

@Composable
private fun PomodoroGlanceContent(context: Context, state: PomodoroWidgetState) {
  val openPomodoroIntent = Intent(context, MainActivity::class.java).apply {
    putExtra(VuzQuickWidgetProvider.EXTRA_VUZ_DEST, VuzQuickWidgetProvider.DEST_POMODORO)
    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
  }

  val remaining = PomodoroWidgetStateStore.computeRemainingSeconds(state)
  val timerText = PomodoroWidgetStateStore.formatTimer(remaining)
  val phaseText = if (state.phase == PomodoroWidgetPhase.BREAK) {
    context.getString(R.string.widget_pomodoro_phase_break)
  } else {
    context.getString(R.string.widget_pomodoro_phase_focus)
  }

  Column(
    modifier = GlanceModifier
      .fillMaxSize()
      .background(GlanceTheme.colors.surface)
      .cornerRadius(16.dp)
      .padding(12.dp),
  ) {
    Row(
      modifier = GlanceModifier.fillMaxWidth().clickable(actionStartActivity(openPomodoroIntent)),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = context.getString(R.string.widget_pomodoro_title),
        style = TextStyle(
          color = GlanceTheme.colors.primary,
          fontSize = 13.sp,
          fontWeight = FontWeight.Bold,
        ),
        modifier = GlanceModifier.defaultWeight(),
      )
      Text(
        text = phaseText,
        style = TextStyle(
          color = GlanceTheme.colors.secondary,
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
        ),
      )
    }

    Spacer(GlanceModifier.defaultWeight())

    Text(
      text = timerText,
      style = TextStyle(
        color = GlanceTheme.colors.onSurface,
        fontSize = 26.sp,
        fontWeight = FontWeight.Bold,
      ),
      modifier = GlanceModifier.clickable(actionStartActivity(openPomodoroIntent)),
    )

    Spacer(GlanceModifier.defaultWeight())

    Row(
      modifier = GlanceModifier.fillMaxWidth(),
    ) {
      if (state.isRunning) {
        Button(
          text = context.getString(R.string.widget_pomodoro_pause),
          onClick = actionRunCallback<PomodoroPauseActionCallback>(),
          modifier = GlanceModifier.defaultWeight(),
        )
      } else {
        Button(
          text = context.getString(R.string.widget_pomodoro_start),
          onClick = actionRunCallback<PomodoroStartActionCallback>(),
          modifier = GlanceModifier.defaultWeight(),
        )
      }
      Spacer(GlanceModifier.width(6.dp))
      Button(
        text = context.getString(R.string.widget_pomodoro_reset),
        onClick = actionRunCallback<PomodoroResetActionCallback>(),
        modifier = GlanceModifier.defaultWeight(),
      )
    }
  }
}

class PomodoroStartActionCallback : ActionCallback {
  override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
    val updated = PomodoroWidgetStateStore.start(PomodoroWidgetStateStore.load(context))
    PomodoroWidgetStateStore.save(context, updated)
    PomodoroGlanceWidget().updateAll(context)
  }
}

class PomodoroPauseActionCallback : ActionCallback {
  override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
    val updated = PomodoroWidgetStateStore.pause(PomodoroWidgetStateStore.load(context))
    PomodoroWidgetStateStore.save(context, updated)
    PomodoroGlanceWidget().updateAll(context)
  }
}

class PomodoroResetActionCallback : ActionCallback {
  override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
    val updated = PomodoroWidgetStateStore.reset(PomodoroWidgetStateStore.load(context))
    PomodoroWidgetStateStore.save(context, updated)
    PomodoroGlanceWidget().updateAll(context)
  }
}

class PomodoroGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = PomodoroGlanceWidget()
}
