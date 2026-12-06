package com.example.core.config

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.AppPreferences
import com.example.data.remote.VuzServerClient
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class RemoteConfigWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val prefs = AppPreferences(applicationContext)
    val settings = prefs.settingsFlow.first()
    if (settings.backendUrl.isBlank()) return Result.success()
    val client = VuzServerClient()
    val res = RemoteConfigRepository.syncRemoteConfig(
      prefs = prefs,
      serverClient = client,
      backendUrl = settings.backendUrl,
      username = "",
    )
    return if (res.isSuccess) Result.success() else Result.retry()
  }

  companion object {
    private const val UNIQUE_WORK_NAME = "vuz_remote_config_periodic_sync"

    fun schedulePeriodicSync(context: Context) {
      runCatching {
        val constraints = Constraints.Builder()
          .setRequiredNetworkType(NetworkType.CONNECTED)
          .build()
        val req = PeriodicWorkRequestBuilder<RemoteConfigWorker>(15, TimeUnit.MINUTES)
          .setConstraints(constraints)
          .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
          UNIQUE_WORK_NAME,
          ExistingPeriodicWorkPolicy.KEEP,
          req,
        )
      }
    }
  }
}
