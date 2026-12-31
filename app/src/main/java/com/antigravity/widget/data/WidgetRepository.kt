package com.antigravity.widget.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.antigravity.widget.network.BridgeClient
import com.antigravity.widget.network.BridgeFetchResult
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.widgetDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "antigravity_widget_store"
)

class WidgetRepository(
    private val context: Context,
    private val bridgeClient: BridgeClient = BridgeClient(),
    private val json: Json = BridgeClient.defaultJson()
) {
    private val dataStore: DataStore<Preferences>
        get() = context.widgetDataStore

    val stateFlow: Flow<StoreState> = dataStore.data
        .catch { ex ->
            if (ex is IOException) emit(emptyPreferences()) else throw ex
        }
        .map { prefs -> decodeState(prefs) }

    suspend fun getState(): StoreState = stateFlow.first()

    private fun decodeState(prefs: Preferences): StoreState {
        val configs = prefs[KEY_INSTANCES_JSON]?.let { raw ->
            runCatching { json.decodeFromString<List<InstanceConfig>>(raw) }.getOrNull()
        } ?: emptyList()

        val settings = prefs[KEY_SETTINGS_JSON]?.let { raw ->
            runCatching { json.decodeFromString<AppSettings>(raw) }.getOrNull()
        } ?: AppSettings()

        val cache = prefs[KEY_BRIDGE_CACHE_JSON]?.let { raw ->
            runCatching { json.decodeFromString<Map<String, BridgeFetchCache>>(raw) }.getOrNull()
        } ?: emptyMap()

        val phoneMonitor = prefs[KEY_PHONE_MONITOR_JSON]?.let { raw ->
            runCatching { json.decodeFromString<PhoneMonitorSnapshot>(raw) }.getOrNull()
        } ?: PhoneMonitorSnapshot()

        return StoreState(
            configs = configs,
            settings = settings,
            bridgeCache = cache,
            phoneMonitor = phoneMonitor
        )
    }

    suspend fun updatePhoneMonitor(snapshot: PhoneMonitorSnapshot) {
        dataStore.edit { prefs ->
            prefs[KEY_PHONE_MONITOR_JSON] = json.encodeToString(snapshot)
        }
    }

    suspend fun upsertInstance(config: InstanceConfig) {
        dataStore.edit { prefs ->
            val current = decodeState(prefs)
            val existingIndex = current.configs.indexOfFirst { it.id == config.id }
            val updatedList = current.configs.toMutableList()
            if (existingIndex >= 0) {
                updatedList[existingIndex] = config
            } else {
                updatedList.add(config)
            }

            // Ensure at most one instance has isDefault = true.
            val normalizedList = if (config.isDefault) {
                updatedList.map { it.copy(isDefault = it.id == config.id) }
            } else {
                updatedList
            }

            prefs[KEY_INSTANCES_JSON] = json.encodeToString(normalizedList)
        }
    }

    suspend fun deleteInstance(instanceId: String) {
        dataStore.edit { prefs ->
            val current = decodeState(prefs)
            val remaining = current.configs.filterNot { it.id == instanceId }
            val remainingCache = current.bridgeCache.filterKeys { it != instanceId }
            prefs[KEY_INSTANCES_JSON] = json.encodeToString(remaining)
            prefs[KEY_BRIDGE_CACHE_JSON] = json.encodeToString(remainingCache)
        }
    }

    suspend fun moveInstance(instanceId: String, delta: Int) {
        dataStore.edit { prefs ->
            val current = decodeState(prefs)
            val idx = current.configs.indexOfFirst { it.id == instanceId }
            if (idx < 0) return@edit
            val targetIdx = (idx + delta).coerceIn(0, current.configs.lastIndex)
            if (idx == targetIdx) return@edit

            val mutable = current.configs.toMutableList()
            val item = mutable.removeAt(idx)
            mutable.add(targetIdx, item)
            prefs[KEY_INSTANCES_JSON] = json.encodeToString(mutable)
        }
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs ->
            val current = decodeState(prefs)
            val updated = transform(current.settings)
            prefs[KEY_SETTINGS_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun testConnection(config: InstanceConfig): BridgeFetchResult {
        return bridgeClient.fetchStatus(
            rawBridgeUrl = config.bridgeUrl,
            bearerToken = config.bearerToken
        )
    }

    /**
     * Fetches status from all configured bridge endpoints concurrently and caches the result,
     * and also syncs the local phone NotificationListenerService snapshot.
     * On bridge failure, preserves previously discovered instances while recording lastError.
     */
    suspend fun refreshAllBridges(): StoreState {
        runCatching {
            com.antigravity.widget.monitor.AntigravityNotificationListener.syncNow(context)
        }

        val snapshot = getState()
        val configsWithBridge = snapshot.configs.filter { it.bridgeUrl.isNotBlank() }
        if (configsWithBridge.isEmpty()) return snapshot

        val results: List<Pair<String, BridgeFetchResult>> = coroutineScope {
            configsWithBridge.map { cfg ->
                async {
                    cfg.id to bridgeClient.fetchStatus(
                        rawBridgeUrl = cfg.bridgeUrl,
                        bearerToken = cfg.bearerToken
                    )
                }
            }.awaitAll()
        }

        dataStore.edit { prefs ->
            val latest = decodeState(prefs)
            val mutableCache = latest.bridgeCache.toMutableMap()
            val validIds = latest.configs.map { it.id }.toSet()

            for ((configId, result) in results) {
                if (configId !in validIds) continue
                val existing = mutableCache[configId]
                when (result) {
                    is BridgeFetchResult.Success -> {
                        mutableCache[configId] = BridgeFetchCache(
                            updatedAt = result.response.updatedAt,
                            fetchedAtEpochMs = result.fetchedAtEpochMs,
                            discoveredInstances = result.response.instances,
                            lastError = null
                        )
                    }

                    is BridgeFetchResult.Failure -> {
                        mutableCache[configId] = BridgeFetchCache(
                            updatedAt = existing?.updatedAt.orEmpty(),
                            fetchedAtEpochMs = existing?.fetchedAtEpochMs ?: result.fetchedAtEpochMs,
                            discoveredInstances = existing?.discoveredInstances.orEmpty(),
                            lastError = result.message
                        )
                    }

                    BridgeFetchResult.Skipped -> Unit
                }
            }

            prefs[KEY_BRIDGE_CACHE_JSON] = json.encodeToString(mutableCache)
        }

        return getState()
    }

    companion object {
        private val KEY_INSTANCES_JSON = stringPreferencesKey("instances_json")
        private val KEY_SETTINGS_JSON = stringPreferencesKey("settings_json")
        private val KEY_BRIDGE_CACHE_JSON = stringPreferencesKey("bridge_cache_json")
        private val KEY_PHONE_MONITOR_JSON = stringPreferencesKey("phone_monitor_json")
    }
}
