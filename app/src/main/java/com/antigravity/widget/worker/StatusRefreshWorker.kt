package com.antigravity.widget.worker

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.antigravity.widget.AntigravityApplication
import com.antigravity.widget.widget.AntigravityWidget

class StatusRefreshWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val app = applicationContext as? AntigravityApplication
            val repository = app?.repository ?: return Result.success()
            repository.refreshAllBridges()
            AntigravityWidget().updateAll(applicationContext)
            Result.success()
        } catch (_: Exception) {
            // Never crash or enter aggressive backoff on transient local bridge errors;
            // periodic schedule will retry cleanly.
            Result.success()
        }
    }
}
