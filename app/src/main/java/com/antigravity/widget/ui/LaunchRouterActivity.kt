package com.antigravity.widget.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.antigravity.widget.AntigravityApplication
import com.antigravity.widget.data.InstanceResolver
import com.antigravity.widget.data.TileLaunchTarget
import com.antigravity.widget.widget.WidgetSelectionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Lightweight transparent trampoline Activity launched via PendingIntent.getActivity from
 * widget tiles so launches are exempt from Android 12+ Background Activity Launch restrictions.
 */
class LaunchRouterActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val appWidgetId = intent.getIntExtra(EXTRA_APP_WIDGET_ID, -1)
        val actionType = intent.getStringExtra(EXTRA_ACTION_TYPE) ?: InstanceResolver.ACTION_APP

        scope.launch {
            var launchedExternalPendingIntent = false
            try {
                val app = applicationContext as? AntigravityApplication
                if (app == null) {
                    finish()
                    return@launch
                }

                val storeState = app.repository.getState()
                val instances = InstanceResolver.resolveInstances(storeState)
                val selectedId = if (appWidgetId >= 0) {
                    WidgetSelectionStore.getSelectedInstanceId(applicationContext, appWidgetId)
                } else {
                    null
                }

                val target = InstanceResolver.resolveTileLaunch(
                    action = actionType,
                    storedSelectionId = selectedId,
                    instances = instances,
                    settings = storeState.settings
                )

                val matchedNotifPkg = com.antigravity.widget.monitor.AntigravityNotificationListener
                    .firstMatchedPackage(storeState.phoneMonitor)

                when (target) {
                    is TileLaunchTarget.OpenUrl -> {
                        LaunchHelper.openUrl(this@LaunchRouterActivity, target.url)
                    }

                    is TileLaunchTarget.OpenAppOrUrl -> {
                        LaunchHelper.openAppOrFallback(
                            context = this@LaunchRouterActivity,
                            packageName = target.packageName.ifBlank { matchedNotifPkg.orEmpty() },
                            fallbackUrl = target.fallbackUrl
                        )
                    }

                    is TileLaunchTarget.OpenPhoneNotificationOrApp -> {
                        val launchedNotif = com.antigravity.widget.monitor.AntigravityNotificationListener
                            .launchMatchedNotification(
                                context = this@LaunchRouterActivity,
                                snapshot = storeState.phoneMonitor,
                                preferNeedsAttention = target.preferNeedsAttention
                            )
                        if (launchedNotif) {
                            launchedExternalPendingIntent = true
                        } else {
                            LaunchHelper.openAppOrFallback(
                                context = this@LaunchRouterActivity,
                                packageName = matchedNotifPkg?.ifBlank { target.packageName }
                                    ?: target.packageName,
                                fallbackUrl = target.fallbackUrl
                            )
                        }
                    }

                    is TileLaunchTarget.OpenPicker -> {
                        val pickerIntent = Intent(
                            this@LaunchRouterActivity,
                            InstancePickerActivity::class.java
                        ).apply {
                            putExtra(InstancePickerActivity.EXTRA_APP_WIDGET_ID, appWidgetId)
                            if (target.postAction != null) {
                                putExtra(InstancePickerActivity.EXTRA_POST_ACTION, target.postAction)
                            }
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        startActivity(pickerIntent)
                    }

                    TileLaunchTarget.OpenSettings -> {
                        val settingsIntent = Intent(
                            this@LaunchRouterActivity,
                            SettingsActivity::class.java
                        ).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(settingsIntent)
                    }
                }
            } finally {
                if (launchedExternalPendingIntent) {
                    // Keep this trampoline Activity alive briefly so Android 14/15 AMS sees it in
                    // the foreground while dispatching the external notification PendingIntent.
                    delay(180L)
                }
                finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    companion object {
        const val EXTRA_APP_WIDGET_ID = "extra_app_widget_id"
        const val EXTRA_ACTION_TYPE = "extra_action_type"
    }
}
