package com.antigravity.widget.widget

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.antigravity.widget.AntigravityApplication
import com.antigravity.widget.data.InstanceResolver
import com.antigravity.widget.worker.WidgetWorkScheduler
import kotlinx.coroutines.withTimeoutOrNull

object WidgetStateKeys {
    val SELECTED_INSTANCE_ID: Preferences.Key<String> =
        stringPreferencesKey("selected_instance_id")

    val IS_REFRESHING: Preferences.Key<Boolean> =
        booleanPreferencesKey("is_refreshing")

    val LAST_REFRESH_EPOCH_MS: Preferences.Key<Long> =
        longPreferencesKey("last_refresh_epoch_ms")

    val PARAM_CYCLE_DIRECTION: ActionParameters.Key<Int> =
        ActionParameters.Key("cycle_direction")
}

object WidgetSelectionStore {

    suspend fun getSelectedInstanceId(context: Context, appWidgetId: Int): String? {
        val manager = GlanceAppWidgetManager(context)
        val glanceId = runCatching { manager.getGlanceIdBy(appWidgetId) }.getOrNull() ?: return null
        val prefs = runCatching {
            getAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId)
        }.getOrNull()
        return prefs?.get(WidgetStateKeys.SELECTED_INSTANCE_ID)
    }

    suspend fun setSelectedInstanceId(
        context: Context,
        appWidgetId: Int,
        instanceId: String
    ) {
        val manager = GlanceAppWidgetManager(context)
        val glanceId = runCatching { manager.getGlanceIdBy(appWidgetId) }.getOrNull() ?: return
        setSelectedInstanceId(context, glanceId, instanceId)
    }

    suspend fun setSelectedInstanceId(
        context: Context,
        glanceId: GlanceId,
        instanceId: String
    ) {
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
            prefs.toMutablePreferences().apply {
                this[WidgetStateKeys.SELECTED_INSTANCE_ID] = instanceId
                this[WidgetStateKeys.LAST_REFRESH_EPOCH_MS] = System.currentTimeMillis()
            }
        }
        AntigravityWidget().update(context, glanceId)
    }

    suspend fun touchAllWidgets(context: Context, isRefreshing: Boolean = false) {
        val manager = GlanceAppWidgetManager(context)
        val glanceIds = runCatching {
            manager.getGlanceIds(AntigravityWidget::class.java)
        }.getOrDefault(emptyList())

        val now = System.currentTimeMillis()
        for (glanceId in glanceIds) {
            runCatching {
                updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
                    prefs.toMutablePreferences().apply {
                        this[WidgetStateKeys.IS_REFRESHING] = isRefreshing
                        this[WidgetStateKeys.LAST_REFRESH_EPOCH_MS] = now
                    }
                }
            }
        }
        AntigravityWidget().updateAll(context)
    }
}

class CycleInstanceAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val direction = parameters[WidgetStateKeys.PARAM_CYCLE_DIRECTION] ?: 1
        val app = context.applicationContext as? AntigravityApplication ?: return
        val storeState = app.repository.getState()
        val resolved = InstanceResolver.resolveInstances(storeState)

        updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
            val currentId = prefs[WidgetStateKeys.SELECTED_INSTANCE_ID]
            val nextId = InstanceResolver.cycleSelection(currentId, resolved, direction)
            prefs.toMutablePreferences().apply {
                this[WidgetStateKeys.SELECTED_INSTANCE_ID] = nextId
                this[WidgetStateKeys.LAST_REFRESH_EPOCH_MS] = System.currentTimeMillis()
            }
        }

        AntigravityWidget().update(context, glanceId)
        WidgetWorkScheduler.enqueueImmediateRefresh(context)
    }
}

class RefreshStatusAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val app = context.applicationContext as? AntigravityApplication ?: return

        // Show immediate visual feedback in the widget pill while fetching.
        runCatching {
            updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
                prefs.toMutablePreferences().apply {
                    this[WidgetStateKeys.IS_REFRESHING] = true
                    this[WidgetStateKeys.LAST_REFRESH_EPOCH_MS] = System.currentTimeMillis()
                }
            }
            AntigravityWidget().update(context, glanceId)
        }

        var timedOut = false
        try {
            val completed = withTimeoutOrNull(7_500L) {
                runCatching { app.repository.refreshAllBridges() }
                true
            }
            timedOut = completed == null
        } finally {
            WidgetSelectionStore.touchAllWidgets(context, isRefreshing = false)
            if (timedOut) {
                // Fall back to WorkManager if the bridge host was slower than BroadcastReceiver limits.
                WidgetWorkScheduler.enqueueImmediateRefresh(context)
            }
        }
    }
}
