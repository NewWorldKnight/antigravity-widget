package com.antigravity.widget.widget

import android.content.Context
import androidx.datastore.preferences.core.Preferences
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

object WidgetStateKeys {
    val SELECTED_INSTANCE_ID: Preferences.Key<String> =
        stringPreferencesKey("selected_instance_id")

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
            }
        }
        AntigravityWidget().update(context, glanceId)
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
        runCatching {
            app.repository.refreshAllBridges()
        }
        AntigravityWidget().updateAll(context)
    }
}
