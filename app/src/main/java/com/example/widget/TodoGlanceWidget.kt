package com.example.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.CheckBox
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.example.MainActivity
import com.example.R

class TodoGlanceWidget : GlanceAppWidget() {
  override suspend fun provideGlance(context: Context, id: GlanceId) {
    val state = TodoWidgetStateMapper.loadState(context)
    provideContent {
      GlanceTheme {
        TodoGlanceContent(context = context, state = state)
      }
    }
  }

  companion object {
    val KEY_TODO_ID = ActionParameters.Key<String>("todo_id")
  }
}

@Composable
private fun TodoGlanceContent(context: Context, state: TodoWidgetState) {
  val openTodosIntent = Intent(context, MainActivity::class.java).apply {
    putExtra(VuzQuickWidgetProvider.EXTRA_VUZ_DEST, VuzQuickWidgetProvider.DEST_TODOS)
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
      modifier = GlanceModifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = context.getString(R.string.widget_todo_title),
        style = TextStyle(
          color = GlanceTheme.colors.primary,
          fontSize = 14.sp,
          fontWeight = FontWeight.Bold,
        ),
        modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity(openTodosIntent)),
      )
      Text(
        text = "${state.activeCount}",
        style = TextStyle(
          color = GlanceTheme.colors.onSurfaceVariant,
          fontSize = 12.sp,
          fontWeight = FontWeight.Medium,
        ),
      )
    }

    Spacer(GlanceModifier.height(8.dp))

    if (state.isLocked) {
      Box(
        modifier = GlanceModifier
          .fillMaxSize()
          .clickable(actionStartActivity(openTodosIntent)),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = context.getString(R.string.widget_todo_locked),
          style = TextStyle(
            color = GlanceTheme.colors.onSurfaceVariant,
            fontSize = 12.sp,
          ),
        )
      }
    } else if (state.items.isEmpty()) {
      Box(
        modifier = GlanceModifier
          .fillMaxSize()
          .clickable(actionStartActivity(openTodosIntent)),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = context.getString(R.string.widget_todo_empty),
          style = TextStyle(
            color = GlanceTheme.colors.onSurfaceVariant,
            fontSize = 12.sp,
          ),
        )
      }
    } else {
      LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
        items(state.items, itemId = { it.id.hashCode().toLong() }) { item ->
          Row(
            modifier = GlanceModifier
              .fillMaxWidth()
              .padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            CheckBox(
              checked = item.completed,
              onCheckedChange = actionRunCallback<ToggleTodoActionCallback>(
                actionParametersOf(TodoGlanceWidget.KEY_TODO_ID to item.id)
              ),
            )
            Spacer(GlanceModifier.width(6.dp))
            Text(
              text = item.title,
              style = TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = 13.sp,
              ),
              maxLines = 1,
              modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity(openTodosIntent)),
            )
          }
        }
      }
    }
  }
}

class ToggleTodoActionCallback : ActionCallback {
  override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
    val todoId = parameters[TodoGlanceWidget.KEY_TODO_ID] ?: return
    TodoWidgetStateMapper.toggleTodoAndRefresh(context, todoId)
    TodoGlanceWidget().updateAll(context)
  }
}

class TodoGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = TodoGlanceWidget()
}
