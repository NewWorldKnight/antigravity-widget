package com.antigravity.widget.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

const val INSTANCE_ID_ALL = "ALL"
const val INSTANCE_ID_PHONE = "LOCAL_PHONE"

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
    val staleThresholdMinutes: Int = DEFAULT_STALE_THRESHOLD_MINUTES,
    val enablePhoneMonitor: Boolean = true,
    val phoneInstanceName: String = DEFAULT_PHONE_NAME,
    val phoneMonitorMatchBrowser: Boolean = true
) {
    companion object {
        const val DEFAULT_ANTIGRAVITY_PACKAGE = "com.google.android.apps.antigravity"
        const val DEFAULT_FALLBACK_URL = "https://antigravity.google.com"
        const val DEFAULT_STALE_THRESHOLD_MINUTES = 20
        const val DEFAULT_PHONE_NAME = "This Phone"
    }
}

@Serializable
data class PhoneNotificationItem(
    val key: String = "",
    val packageName: String = "",
    val title: String = "",
    val text: String = "",
    val isActiveRun: Boolean = false,
    val needsAttention: Boolean = false,
    val postTimeMs: Long = 0L
)

@Serializable
data class PhoneMonitorSnapshot(
    val permissionGranted: Boolean = false,
    val listenerConnected: Boolean = false,
    val activeRuns: Int = 0,
    val needsAttention: Int = 0,
    val latestSummary: String = "",
    val items: List<PhoneNotificationItem> = emptyList(),
    val updatedAtEpochMs: Long = 0L
)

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
    val isPhoneLocal: Boolean = false,
    val statusDetail: String? = null,
    val lastUpdatedEpochMs: Long,
    val lastError: String?
)

data class StoreState(
    val configs: List<InstanceConfig> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val bridgeCache: Map<String, BridgeFetchCache> = emptyMap(),
    val phoneMonitor: PhoneMonitorSnapshot = PhoneMonitorSnapshot()
)

sealed class TileLaunchTarget {
    data class OpenUrl(val url: String) : TileLaunchTarget()
    data class OpenAppOrUrl(val packageName: String, val fallbackUrl: String) : TileLaunchTarget()
    data class OpenPhoneNotificationOrApp(
        val packageName: String,
        val fallbackUrl: String,
        val preferNeedsAttention: Boolean
    ) : TileLaunchTarget()

    data class OpenPicker(val postAction: String? = null) : TileLaunchTarget()
    data object OpenSettings : TileLaunchTarget()
}
