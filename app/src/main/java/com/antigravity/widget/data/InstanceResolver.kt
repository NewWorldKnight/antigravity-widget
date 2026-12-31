package com.antigravity.widget.data

import java.time.Instant

/**
 * Pure domain resolver that merges configured endpoints with bridge-discovered sessions,
 * computes health states (online / stale / offline), handles per-widget cycling, and resolves
 * deep-link targets for widget action tiles.
 */
object InstanceResolver {

    const val ACTION_NEW = "new"
    const val ACTION_NEEDS = "needs"
    const val ACTION_APP = "app"

    fun resolveInstances(
        state: StoreState,
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<ResolvedInstance> {
        val staleThresholdMs = state.settings.staleThresholdMinutes.coerceAtLeast(1) * 60_000L
        val resolved = mutableListOf<ResolvedInstance>()

        for (config in state.configs) {
            val cache = state.bridgeCache[config.id]
            val hasBridge = config.bridgeUrl.isNotBlank()

            if (!hasBridge) {
                resolved += ResolvedInstance(
                    id = config.id,
                    sourceConfigId = config.id,
                    name = config.name.ifBlank { "Unnamed" },
                    health = HealthState.OFFLINE,
                    online = false,
                    activeRuns = 0,
                    needsAttention = 0,
                    newRunUrl = config.newRunUrl.trim(),
                    needsYouUrl = config.needsYouUrl.trim().ifBlank { config.newRunUrl.trim() },
                    remoteUrl = "",
                    quotaRemainingPct = null,
                    isDefault = config.isDefault,
                    isDiscovered = false,
                    lastUpdatedEpochMs = 0L,
                    lastError = null
                )
                continue
            }

            val discovered = cache?.discoveredInstances.orEmpty()
            if (discovered.isEmpty()) {
                val health = when {
                    cache == null -> HealthState.OFFLINE
                    !cache.lastError.isNullOrBlank() -> HealthState.STALE_OR_ERROR
                    else -> HealthState.OFFLINE
                }
                resolved += ResolvedInstance(
                    id = config.id,
                    sourceConfigId = config.id,
                    name = config.name.ifBlank { "Unnamed" },
                    health = health,
                    online = false,
                    activeRuns = 0,
                    needsAttention = 0,
                    newRunUrl = config.newRunUrl.trim(),
                    needsYouUrl = config.needsYouUrl.trim().ifBlank { config.newRunUrl.trim() },
                    remoteUrl = "",
                    quotaRemainingPct = null,
                    isDefault = config.isDefault,
                    isDiscovered = false,
                    lastUpdatedEpochMs = cache?.fetchedAtEpochMs ?: 0L,
                    lastError = cache?.lastError
                )
                continue
            }

            val isStale = isCacheStale(cache!!, nowEpochMs, staleThresholdMs)
            val hasError = !cache.lastError.isNullOrBlank()
            val multiSession = discovered.size > 1

            discovered.forEachIndexed { index, dto ->
                val discoveredId = dto.id.ifBlank { "session-$index" }
                val compositeId = "${config.id}::$discoveredId"
                val displayName = dto.name.ifBlank {
                    if (multiSession) "${config.name} #${index + 1}" else config.name
                }.ifBlank { discoveredId }

                val health = when {
                    hasError || isStale -> HealthState.STALE_OR_ERROR
                    dto.online -> HealthState.ONLINE
                    else -> HealthState.OFFLINE
                }

                val remote = dto.remoteUrl.trim()
                val configuredNew = config.newRunUrl.trim()
                val configuredNeeds = config.needsYouUrl.trim()

                val effectiveNewUrl = if (multiSession) {
                    remote.ifBlank { configuredNew }
                } else {
                    configuredNew.ifBlank { remote }
                }

                val effectiveNeedsUrl = if (multiSession) {
                    remote.ifBlank { configuredNeeds.ifBlank { configuredNew } }
                } else {
                    configuredNeeds.ifBlank { remote.ifBlank { configuredNew } }
                }

                resolved += ResolvedInstance(
                    id = compositeId,
                    sourceConfigId = config.id,
                    name = displayName,
                    health = health,
                    online = dto.online && !hasError && !isStale,
                    activeRuns = dto.activeRuns.coerceAtLeast(0),
                    needsAttention = dto.needsAttention.coerceAtLeast(0),
                    newRunUrl = effectiveNewUrl,
                    needsYouUrl = effectiveNeedsUrl,
                    remoteUrl = remote,
                    quotaRemainingPct = dto.quotaRemainingPct?.coerceIn(0, 100),
                    isDefault = config.isDefault && index == 0,
                    isDiscovered = true,
                    lastUpdatedEpochMs = cache.fetchedAtEpochMs,
                    lastError = cache.lastError
                )
            }
        }

        return resolved
    }

    private fun isCacheStale(
        cache: BridgeFetchCache,
        nowEpochMs: Long,
        staleThresholdMs: Long
    ): Boolean {
        if (cache.fetchedAtEpochMs <= 0L) return true
        val fetchAgeMs = nowEpochMs - cache.fetchedAtEpochMs
        if (fetchAgeMs > staleThresholdMs) return true

        val parsedServerEpoch = parseIsoTimestampMs(cache.updatedAt)
        if (parsedServerEpoch != null && (nowEpochMs - parsedServerEpoch) > staleThresholdMs) {
            return true
        }
        return false
    }

    fun parseIsoTimestampMs(raw: String): Long? {
        if (raw.isBlank()) return null
        return runCatching { Instant.parse(raw.trim()).toEpochMilli() }.getOrNull()
    }

    /**
     * Resolves a stored per-widget selection ID against the current list of instances.
     * Supports "ALL", exact composite ID match, or parent config ID match when a bridge
     * transitions from manual placeholder to discovered instances.
     */
    fun normalizeSelection(
        storedSelectionId: String?,
        instances: List<ResolvedInstance>
    ): String {
        if (instances.isEmpty()) return INSTANCE_ID_ALL
        if (storedSelectionId.isNullOrBlank()) {
            val defaultInst = instances.firstOrNull { it.isDefault }
            return defaultInst?.id ?: if (instances.size == 1) instances.first().id else INSTANCE_ID_ALL
        }
        if (storedSelectionId == INSTANCE_ID_ALL) return INSTANCE_ID_ALL
        if (instances.any { it.id == storedSelectionId }) return storedSelectionId

        // If the widget previously pointed to a config.id before bridge discovery expanded it,
        // seamlessly attach to the first discovered session from that config.
        val byConfig = instances.firstOrNull { it.sourceConfigId == storedSelectionId }
        if (byConfig != null) return byConfig.id

        return INSTANCE_ID_ALL
    }

    /**
     * Builds the ordered cycle ring: [ALL (when >1 instances), inst0, inst1, ...].
     * When only 0 or 1 instance exists, cycling stays clean without redundant hops.
     */
    fun buildCycleOrder(instances: List<ResolvedInstance>): List<String> {
        if (instances.isEmpty()) return listOf(INSTANCE_ID_ALL)
        if (instances.size == 1) return listOf(instances.first().id)
        return listOf(INSTANCE_ID_ALL) + instances.map { it.id }
    }

    fun cycleSelection(
        currentSelectionId: String?,
        instances: List<ResolvedInstance>,
        direction: Int
    ): String {
        val ring = buildCycleOrder(instances)
        if (ring.size <= 1) return ring.first()
        val normalized = normalizeSelection(currentSelectionId, instances)
        val idx = ring.indexOf(normalized).takeIf { it >= 0 } ?: 0
        val step = if (direction >= 0) 1 else -1
        val nextIdx = (idx + step + ring.size) % ring.size
        return ring[nextIdx]
    }

    data class HeaderPresentation(
        val label: String,
        val subtitle: String?,
        val health: HealthState,
        val activeRunsCount: Int,
        val needsAttentionCount: Int,
        val isAllMode: Boolean,
        val hasBridge: Boolean,
        val activeInstance: ResolvedInstance?
    )

    fun buildHeader(
        storedSelectionId: String?,
        instances: List<ResolvedInstance>,
        configs: List<InstanceConfig> = emptyList()
    ): HeaderPresentation {
        if (instances.isEmpty()) {
            return HeaderPresentation(
                label = "Add instance",
                subtitle = "Tap to configure",
                health = HealthState.OFFLINE,
                activeRunsCount = 0,
                needsAttentionCount = 0,
                isAllMode = true,
                hasBridge = false,
                activeInstance = null
            )
        }

        val configsById = configs.associateBy { it.id }
        val normalized = normalizeSelection(storedSelectionId, instances)
        if (normalized == INSTANCE_ID_ALL) {
            val onlineCount = instances.count { it.health == HealthState.ONLINE }
            val hasStale = instances.any { it.health == HealthState.STALE_OR_ERROR }
            val totalActive = instances.sumOf { it.activeRuns }
            val totalNeeds = instances.sumOf { it.needsAttention }
            val anyBridge = configs.any { it.bridgeUrl.isNotBlank() } ||
                instances.any { it.isDiscovered || it.lastError != null }
            val health = when {
                onlineCount > 0 && !hasStale -> HealthState.ONLINE
                hasStale -> HealthState.STALE_OR_ERROR
                else -> HealthState.OFFLINE
            }
            val firstError = instances.firstNotNullOfOrNull { it.lastError?.takeIf { e -> e.isNotBlank() } }
            val subtitle = when {
                totalActive > 0 -> "$totalActive running"
                hasStale && firstError != null -> compactError(firstError)
                hasStale -> "Stale"
                !anyBridge -> "No bridge URL"
                else -> null
            }
            return HeaderPresentation(
                label = "All ($onlineCount/${instances.size})",
                subtitle = subtitle,
                health = health,
                activeRunsCount = totalActive,
                needsAttentionCount = totalNeeds,
                isAllMode = true,
                hasBridge = anyBridge,
                activeInstance = null
            )
        }

        val active = instances.first { it.id == normalized }
        val cfgHasBridge = configsById[active.sourceConfigId]?.bridgeUrl?.isNotBlank()
            ?: (active.isDiscovered || active.lastError != null)

        val subtitle = when {
            active.health == HealthState.ONLINE -> {
                val parts = buildList {
                    if (active.activeRuns > 0) add("${active.activeRuns} running")
                    active.quotaRemainingPct?.let { add("$it%") }
                }
                parts.joinToString(" · ").ifBlank { "Online" }
            }
            active.health == HealthState.STALE_OR_ERROR -> {
                active.lastError?.takeIf { it.isNotBlank() }?.let { compactError(it) } ?: "Stale"
            }
            !cfgHasBridge -> "No bridge URL"
            else -> "Offline"
        }

        return HeaderPresentation(
            label = active.name,
            subtitle = subtitle,
            health = active.health,
            activeRunsCount = active.activeRuns,
            needsAttentionCount = active.needsAttention,
            isAllMode = false,
            hasBridge = cfgHasBridge,
            activeInstance = active
        )
    }

    private fun compactError(raw: String): String {
        val lower = raw.lowercase()
        return when {
            "401" in lower || "unauthorized" in lower -> "Auth 401"
            "403" in lower -> "Forbidden 403"
            "404" in lower -> "HTTP 404"
            "timeout" in lower || "timed out" in lower -> "Timed out"
            "failed to connect" in lower || "econnrefused" in lower || "refused" in lower -> "Refused"
            "unable to resolve" in lower || "unknownhost" in lower -> "Host not found"
            "malformed json" in lower -> "Bad JSON"
            "invalid bridge url" in lower -> "Invalid URL"
            else -> raw.take(18)
        }
    }

    fun resolveTileLaunch(
        action: String,
        storedSelectionId: String?,
        instances: List<ResolvedInstance>,
        settings: AppSettings
    ): TileLaunchTarget {
        val fallbackUrl = settings.fallbackWebUrl.trim()
            .ifBlank { AppSettings.DEFAULT_FALLBACK_URL }

        if (action == ACTION_APP) {
            return TileLaunchTarget.OpenAppOrUrl(
                packageName = settings.antigravityPackageName.trim(),
                fallbackUrl = fallbackUrl
            )
        }

        if (instances.isEmpty()) {
            return TileLaunchTarget.OpenSettings
        }

        val normalized = normalizeSelection(storedSelectionId, instances)
        val defaultInstance = instances.firstOrNull { it.isDefault }

        return when (action) {
            ACTION_NEW -> {
                if (normalized == INSTANCE_ID_ALL) {
                    val targetUrl = defaultInstance?.newRunUrl?.takeIf { it.isNotBlank() }
                    if (targetUrl != null) {
                        TileLaunchTarget.OpenUrl(targetUrl)
                    } else {
                        TileLaunchTarget.OpenPicker(postAction = ACTION_NEW)
                    }
                } else {
                    val active = instances.firstOrNull { it.id == normalized }
                    val url = active?.newRunUrl?.takeIf { it.isNotBlank() } ?: fallbackUrl
                    TileLaunchTarget.OpenUrl(url)
                }
            }

            ACTION_NEEDS -> {
                if (normalized == INSTANCE_ID_ALL) {
                    val attentionInstance = instances.firstOrNull { it.needsAttention > 0 }
                    val chosen = attentionInstance ?: defaultInstance
                    val url = chosen?.needsYouUrl?.takeIf { it.isNotBlank() }
                    when {
                        url != null -> TileLaunchTarget.OpenUrl(url)
                        else -> TileLaunchTarget.OpenAppOrUrl(
                            packageName = settings.antigravityPackageName.trim(),
                            fallbackUrl = fallbackUrl
                        )
                    }
                } else {
                    val active = instances.firstOrNull { it.id == normalized }
                    val url = active?.needsYouUrl?.takeIf { it.isNotBlank() }
                    if (url != null) {
                        TileLaunchTarget.OpenUrl(url)
                    } else {
                        TileLaunchTarget.OpenAppOrUrl(
                            packageName = settings.antigravityPackageName.trim(),
                            fallbackUrl = fallbackUrl
                        )
                    }
                }
            }

            else -> TileLaunchTarget.OpenAppOrUrl(
                packageName = settings.antigravityPackageName.trim(),
                fallbackUrl = fallbackUrl
            )
        }
    }
}
