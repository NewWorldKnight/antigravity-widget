package com.antigravity.widget

import com.antigravity.widget.data.AppSettings
import com.antigravity.widget.data.BridgeFetchCache
import com.antigravity.widget.data.BridgeInstanceDto
import com.antigravity.widget.data.HealthState
import com.antigravity.widget.data.INSTANCE_ID_ALL
import com.antigravity.widget.data.INSTANCE_ID_PHONE
import com.antigravity.widget.data.InstanceConfig
import com.antigravity.widget.data.InstanceResolver
import com.antigravity.widget.data.PhoneMonitorSnapshot
import com.antigravity.widget.data.StoreState
import com.antigravity.widget.data.TileLaunchTarget
import com.antigravity.widget.monitor.PhoneNotificationClassifier
import com.antigravity.widget.monitor.RawNotificationInput
import com.antigravity.widget.network.BridgeClient
import com.antigravity.widget.network.BridgeFetchResult
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AntigravityWidgetUnitTest {

    @Test
    fun `parses valid bridge status JSON contract`() {
        val client = BridgeClient()
        val payload = """
            {
              "updated_at": "2026-12-30T18:00:00Z",
              "instances": [
                {
                  "id": "blackmamba-daemon",
                  "name": "BlackMamba",
                  "online": true,
                  "active_runs": 1,
                  "needs_attention": 2,
                  "remote_url": "https://antigravity.google.com/r/abc123",
                  "quota_remaining_pct": 82
                }
              ]
            }
        """.trimIndent()

        val result = client.parseStatusPayload(payload, fetchedAtEpochMs = 1_000L)
        assertTrue(result is BridgeFetchResult.Success)
        val success = result as BridgeFetchResult.Success
        assertEquals("2026-12-30T18:00:00Z", success.response.updatedAt)
        assertEquals(1, success.response.instances.size)
        val inst = success.response.instances.first()
        assertEquals("blackmamba-daemon", inst.id)
        assertEquals("BlackMamba", inst.name)
        assertEquals(true, inst.online)
        assertEquals(1, inst.activeRuns)
        assertEquals(2, inst.needsAttention)
        assertEquals("https://antigravity.google.com/r/abc123", inst.remoteUrl)
        assertEquals(82, inst.quotaRemainingPct)
    }

    @Test
    fun `degrades gracefully on malformed JSON and invalid URL`() = runTest {
        val client = BridgeClient()
        val malformed = client.parseStatusPayload("{ not valid json", fetchedAtEpochMs = 1_000L)
        assertTrue(malformed is BridgeFetchResult.Failure)

        val skipped = client.fetchStatus("   ")
        assertTrue(skipped is BridgeFetchResult.Skipped)

        val invalidUrl = client.fetchStatus("http://[::1")
        assertTrue(invalidUrl is BridgeFetchResult.Failure)
    }

    @Test
    fun `bridge client sends bearer header and appends status path`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"updated_at":"2026-12-30T18:00:00Z","instances":[]}""")
        )
        server.start()
        try {
            val baseUrl = server.url("/").toString()
            val client = BridgeClient()
            val result = client.fetchStatus(baseUrl, bearerToken = "test-secret")
            assertTrue(result is BridgeFetchResult.Success)

            val recorded = server.takeRequest()
            assertEquals("/status", recorded.path)
            assertEquals("Bearer test-secret", recorded.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `single bridge expands multiple discovered sessions and resolves ALL mode`() {
        val now = 1_767_117_600_000L
        val cfg = InstanceConfig(
            id = "cfg-1",
            name = "BlackMamba",
            bridgeUrl = "http://100.64.0.1:8765/status",
            newRunUrl = "https://antigravity.google.com/r/default",
            isDefault = true
        )
        val cache = BridgeFetchCache(
            updatedAt = "",
            fetchedAtEpochMs = now - 60_000L,
            discoveredInstances = listOf(
                BridgeInstanceDto(
                    id = "daemon",
                    name = "BlackMamba",
                    online = true,
                    activeRuns = 1,
                    needsAttention = 0,
                    remoteUrl = "https://antigravity.google.com/r/daemon",
                    quotaRemainingPct = 82
                ),
                BridgeInstanceDto(
                    id = "sess-2",
                    name = "BlackMamba (UI)",
                    online = true,
                    activeRuns = 1,
                    needsAttention = 3,
                    remoteUrl = "https://antigravity.google.com/r/ui"
                )
            )
        )

        val state = StoreState(
            configs = listOf(cfg),
            settings = AppSettings(enablePhoneMonitor = false),
            bridgeCache = mapOf(cfg.id to cache)
        )

        val resolved = InstanceResolver.resolveInstances(state, nowEpochMs = now)
        assertEquals(2, resolved.size)
        assertEquals("cfg-1::daemon", resolved[0].id)
        assertEquals("cfg-1::sess-2", resolved[1].id)
        assertEquals(HealthState.ONLINE, resolved[0].health)
        assertEquals(true, resolved[0].isDefault)
        assertEquals(false, resolved[1].isDefault)

        val allHeader = InstanceResolver.buildHeader(INSTANCE_ID_ALL, resolved, state.configs)
        assertEquals("All (2/2)", allHeader.label)
        assertEquals(HealthState.ONLINE, allHeader.health)
        assertEquals(3, allHeader.needsAttentionCount)
        assertEquals("2 running", allHeader.subtitle)

        assertEquals(
            "cfg-1::daemon",
            InstanceResolver.cycleSelection(INSTANCE_ID_ALL, resolved, +1)
        )
        assertEquals(
            "cfg-1::sess-2",
            InstanceResolver.cycleSelection(INSTANCE_ID_ALL, resolved, -1)
        )

        val needsTarget = InstanceResolver.resolveTileLaunch(
            action = InstanceResolver.ACTION_NEEDS,
            storedSelectionId = INSTANCE_ID_ALL,
            instances = resolved,
            settings = state.settings
        )
        assertEquals(
            TileLaunchTarget.OpenUrl("https://antigravity.google.com/r/ui"),
            needsTarget
        )

        val newTarget = InstanceResolver.resolveTileLaunch(
            action = InstanceResolver.ACTION_NEW,
            storedSelectionId = INSTANCE_ID_ALL,
            instances = resolved,
            settings = state.settings
        )
        assertEquals(
            TileLaunchTarget.OpenUrl("https://antigravity.google.com/r/daemon"),
            newTarget
        )
    }

    @Test
    fun `stale cache marks instance STALE_OR_ERROR while keeping deep links functional`() {
        val now = 2_000_000_000L
        val cfg = InstanceConfig(
            id = "cfg-stale",
            name = "Workstation",
            bridgeUrl = "http://100.64.0.2:8765/status",
            newRunUrl = "https://antigravity.google.com/r/workstation"
        )
        val staleCache = BridgeFetchCache(
            updatedAt = "",
            fetchedAtEpochMs = now - (30 * 60_000L),
            discoveredInstances = listOf(
                BridgeInstanceDto(
                    id = "main",
                    name = "Workstation",
                    online = true,
                    remoteUrl = "https://antigravity.google.com/r/workstation"
                )
            ),
            lastError = "timeout"
        )
        val state = StoreState(
            configs = listOf(cfg),
            settings = AppSettings(staleThresholdMinutes = 20, enablePhoneMonitor = false),
            bridgeCache = mapOf(cfg.id to staleCache)
        )

        val resolved = InstanceResolver.resolveInstances(state, nowEpochMs = now)
        assertEquals(1, resolved.size)
        assertEquals(HealthState.STALE_OR_ERROR, resolved.first().health)

        val target = InstanceResolver.resolveTileLaunch(
            action = InstanceResolver.ACTION_NEW,
            storedSelectionId = resolved.first().id,
            instances = resolved,
            settings = state.settings
        )
        assertEquals(
            TileLaunchTarget.OpenUrl("https://antigravity.google.com/r/workstation"),
            target
        )

        val staleHeader = InstanceResolver.buildHeader(
            storedSelectionId = resolved.first().id,
            instances = resolved,
            configs = listOf(cfg)
        )
        assertEquals("Timed out", staleHeader.subtitle)
    }

    @Test
    fun `header displays active runs, quota, and no-bridge hint clearly`() {
        val now = 1_767_117_600_000L
        val bridgeCfg = InstanceConfig(
            id = "cfg-1",
            name = "BlackMamba",
            bridgeUrl = "http://100.64.0.1:8765/status"
        )
        val manualCfg = InstanceConfig(
            id = "cfg-2",
            name = "Vox-link",
            newRunUrl = "https://antigravity.google.com"
        )
        val state = StoreState(
            configs = listOf(bridgeCfg, manualCfg),
            settings = AppSettings(enablePhoneMonitor = false),
            bridgeCache = mapOf(
                bridgeCfg.id to BridgeFetchCache(
                    fetchedAtEpochMs = now - 5_000L,
                    discoveredInstances = listOf(
                        BridgeInstanceDto(
                            id = "daemon",
                            name = "BlackMamba",
                            online = true,
                            activeRuns = 2,
                            quotaRemainingPct = 76
                        )
                    )
                )
            )
        )
        val resolved = InstanceResolver.resolveInstances(state, nowEpochMs = now)

        val activeHeader = InstanceResolver.buildHeader("cfg-1::daemon", resolved, state.configs)
        assertEquals("2 running · 76%", activeHeader.subtitle)
        assertEquals(2, activeHeader.activeRunsCount)

        val manualHeader = InstanceResolver.buildHeader("cfg-2", resolved, state.configs)
        assertEquals("No bridge URL", manualHeader.subtitle)
        assertEquals(HealthState.OFFLINE, manualHeader.health)
    }

    @Test
    fun `phone notification classifier distinguishes running tasks and needs-attention alerts`() {
        val inputs = listOf(
            RawNotificationInput(
                key = "k1",
                packageName = "com.google.android.apps.antigravity",
                title = "Building Android APK",
                text = "Running gradle assembleDebug…",
                isOngoing = true,
                postTimeMs = 2000L
            ),
            RawNotificationInput(
                key = "k2",
                packageName = "com.google.android.apps.antigravity",
                title = "Approval required",
                text = "Antigravity needs your confirmation to deploy",
                isOngoing = false,
                postTimeMs = 3000L
            ),
            RawNotificationInput(
                key = "k3",
                packageName = "com.android.chrome",
                title = "Antigravity",
                text = "Agent finished task",
                isOngoing = false,
                postTimeMs = 1000L
            ),
            RawNotificationInput(
                key = "k4",
                packageName = "com.other.chatapp",
                title = "Hey there",
                text = "Unrelated message",
                isOngoing = false,
                postTimeMs = 4000L
            )
        )

        val snapshot = PhoneNotificationClassifier.classify(
            inputs = inputs,
            targetPackageName = "com.google.android.apps.antigravity",
            matchBrowserNotifications = true,
            permissionGranted = true,
            listenerConnected = true,
            nowEpochMs = 5000L
        )

        assertEquals(1, snapshot.activeRuns)
        assertEquals(2, snapshot.needsAttention)
        assertEquals("Approval required", snapshot.latestSummary)
        assertEquals(3, snapshot.items.size)
    }

    @Test
    fun `this phone monitor integrates alongside remote bridges and routes Needs to notification`() {
        val state = StoreState(
            configs = listOf(
                InstanceConfig(
                    id = "cfg-remote",
                    name = "BlackMamba",
                    bridgeUrl = "http://100.64.0.1:8765/status"
                )
            ),
            settings = AppSettings(
                enablePhoneMonitor = true,
                phoneInstanceName = "This Phone"
            ),
            phoneMonitor = PhoneMonitorSnapshot(
                permissionGranted = true,
                listenerConnected = true,
                activeRuns = 1,
                needsAttention = 1,
                latestSummary = "Build widget APK",
                updatedAtEpochMs = 10_000L
            )
        )

        val resolved = InstanceResolver.resolveInstances(state, nowEpochMs = 10_000L)
        val phoneInst = resolved.first { it.id == INSTANCE_ID_PHONE }
        assertEquals(HealthState.ONLINE, phoneInst.health)
        assertEquals(1, phoneInst.activeRuns)
        assertEquals(1, phoneInst.needsAttention)

        val phoneHeader = InstanceResolver.buildHeader(INSTANCE_ID_PHONE, resolved, state.configs)
        assertEquals("This Phone", phoneHeader.label)
        assertEquals("1 running · Build widget APK", phoneHeader.subtitle)

        val needsTarget = InstanceResolver.resolveTileLaunch(
            action = InstanceResolver.ACTION_NEEDS,
            storedSelectionId = INSTANCE_ID_PHONE,
            instances = resolved,
            settings = state.settings
        )
        assertTrue(needsTarget is TileLaunchTarget.OpenPhoneNotificationOrApp)
    }
}
