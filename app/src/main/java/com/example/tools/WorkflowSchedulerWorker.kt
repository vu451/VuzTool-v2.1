package com.example.tools

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.VuzDatabase
import com.example.data.local.WorkflowRecipeEntity
import java.util.concurrent.TimeUnit

class WorkflowSchedulerWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val db = VuzDatabase.getInstance(applicationContext)
    val toolEngine = ToolEngine(applicationContext)
    val engine = WorkflowEngine(
      db = db,
      approvalNotifier = AndroidWorkflowApprovalNotifier(applicationContext),
      toolRunner = { toolId, toolParams -> toolEngine.executeTool(toolId, toolParams) },
    )

    val recipeId = inputData.getString(KEY_RECIPE_ID)
    val triggerSource = inputData.getString(KEY_TRIGGER_SOURCE) ?: WorkflowTrigger.SCHEDULED.code

    val recipes = if (!recipeId.isNullOrBlank()) {
      listOfNotNull(db.workflowDao().findRecipe(recipeId)).filter { it.isEnabled }
    } else {
      db.workflowDao().findEnabledByTrigger(triggerSource)
    }

    for (recipe in recipes) {
      engine.executeRecipe(
        recipe = recipe,
        triggerSource = triggerSource,
        isBackground = true,
        actor = "workmanager:$triggerSource",
      )
    }
    return Result.success()
  }

  companion object {
    const val KEY_RECIPE_ID = "recipe_id"
    const val KEY_TRIGGER_SOURCE = "trigger_source"

    fun syncRecipeSchedule(context: Context, recipe: WorkflowRecipeEntity) {
      val wm = WorkManager.getInstance(context.applicationContext)
      val uniqueName = "vuz_workflow_${recipe.id}"
      if (!recipe.isEnabled) {
        wm.cancelUniqueWork(uniqueName)
        return
      }
      val trigger = WorkflowTrigger.fromCode(recipe.triggerType)
      val data = Data.Builder()
        .putString(KEY_RECIPE_ID, recipe.id)
        .putString(KEY_TRIGGER_SOURCE, trigger.code)
        .build()

      when (trigger) {
        WorkflowTrigger.SCHEDULED -> {
          val interval = recipe.intervalMinutes.coerceAtLeast(15).toLong()
          val req = PeriodicWorkRequestBuilder<WorkflowSchedulerWorker>(interval, TimeUnit.MINUTES)
            .setInputData(data)
            .build()
          wm.enqueueUniquePeriodicWork(uniqueName, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
        WorkflowTrigger.CHARGING -> {
          val constraints = Constraints.Builder().setRequiresCharging(true).build()
          val req = OneTimeWorkRequestBuilder<WorkflowSchedulerWorker>()
            .setConstraints(constraints)
            .setInputData(data)
            .build()
          wm.enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, req)
        }
        WorkflowTrigger.WIFI_CHANGE -> {
          val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()
          val req = OneTimeWorkRequestBuilder<WorkflowSchedulerWorker>()
            .setConstraints(constraints)
            .setInputData(data)
            .build()
          wm.enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, req)
        }
        WorkflowTrigger.MANUAL, WorkflowTrigger.APP_LAUNCH -> {
          wm.cancelUniqueWork(uniqueName)
        }
      }
    }

    fun cancelRecipeSchedule(context: Context, recipeId: String) {
      WorkManager.getInstance(context.applicationContext).cancelUniqueWork("vuz_workflow_$recipeId")
    }
  }
}
