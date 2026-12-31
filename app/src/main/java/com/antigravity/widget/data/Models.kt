package com.antigravity.widget.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

const val INSTANCE_ID_ALL = "ALL"

@Serializable
data class InstanceConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val bridgeUrl: String = "",
    val bearerToken: String = "",
    val newRunUrl: String = "",
    val needsYouUrl: String = "",
    val isDefault: Boolean = false
)

@Serializable
data class AppSettings(
    val antigravityPackageName: String = DEFAULT_ANTIGRAVITY_PACKAGE,
    val fallbackWebUrl: String = DEFAULT_FALLBACK_URL,
    val forceDarkTheme: Boolean = false,
    val staleThresholdMinutes: Int = DEFAULT_STALE_THRESHOLD_MINUTES
) {
    companion object {
        const val DEFAULT_ANTIGRAVITY_PACKAGE = "com.google.android.apps.antigravity"
        const val DEFAULT_FALLBACK_URL = "https://antigravity.google.com"
        const val DEFAULT_STALE_THRESHOLD_MINUTES = 20
    }
}

@Serializable
data class BridgeStatusResponse(
    @SerialName("updated_at")
    val updatedAt: String = "",
    val instances: List<BridgeInstanceDto> = emptyList()
)

@Serializable
data class BridgeInstanceDto(
    val id: String = "",
    val name: String = "",
    val online: Boolean = false,
    @SerialName("active_runs")
    val activeRuns: Int = 0,
    @SerialName("needs_attention")
    val needsAttention: Int = 0,
    @SerialName("remote_url")
    val remoteUrl: String = "",
    @SerialName("quota_remaining_pct")
    val quotaRemainingPct: Int? = null
)

@Serializable
data class BridgeFetchCache(
    val updatedAt: String = "",
    val fetchedAtEpochMs: Long = 0L,
    val discoveredInstances: List<BridgeInstanceDto> = emptyList(),
    val lastError: String? = null
)

enum class HealthState {
    ONLINE,
    STALE_OR_ERROR,
    OFFLINE
}

data class ResolvedInstance(
    val id: String,
    val sourceConfigId: String,
    val name: String,
    val health: HealthState,
    val online: Boolean,
    val activeRuns: Int,
    val needsAttention: Int,
    val newRunUrl: String,
    val needsYouUrl: String,
    val remoteUrl: String,
    val quotaRemainingPct: Int?,
    val isDefault: Boolean,
    val isDiscovered: Boolean,
    val lastUpdatedEpochMs: Long,
    val lastError: String?
)

data class StoreState(
    val configs: List<InstanceConfig> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val bridgeCache: Map<String, BridgeFetchCache> = emptyMap()
)

sealed class TileLaunchTarget {
    data class OpenUrl(val url: String) : TileLaunchTarget()
    data class OpenAppOrUrl(val packageName: String, val fallbackUrl: String) : TileLaunchTarget()
    data class OpenPicker(val postAction: String? = null) : TileLaunchTarget()
    data object OpenSettings : TileLaunchTarget()
}
