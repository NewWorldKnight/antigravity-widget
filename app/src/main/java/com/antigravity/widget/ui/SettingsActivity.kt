package com.antigravity.widget.ui

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.antigravity.widget.AntigravityApplication
import com.antigravity.widget.data.AppSettings
import com.antigravity.widget.data.BridgeFetchCache
import com.antigravity.widget.data.HealthState
import com.antigravity.widget.data.InstanceConfig
import com.antigravity.widget.data.InstanceResolver
import com.antigravity.widget.data.PhoneMonitorSnapshot
import com.antigravity.widget.data.StoreState
import com.antigravity.widget.monitor.AntigravityNotificationListener
import com.antigravity.widget.network.BridgeFetchResult
import com.antigravity.widget.widget.AntigravityPalette
import com.antigravity.widget.widget.WidgetSelectionStore
import com.antigravity.widget.worker.WidgetWorkScheduler
import kotlinx.coroutines.launch
import java.util.UUID

private sealed class TestStatus {
    data object Testing : TestStatus()
    data class Success(val summary: String) : TestStatus()
    data class Error(val detail: String) : TestStatus()
}

private data class InstalledAppEntry(
    val label: String,
    val packageName: String
)

class SettingsActivity : ComponentActivity() {

    private var configuringWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            runCatching {
                AntigravityNotificationListener.syncNow(applicationContext)
                WidgetSelectionStore.touchAllWidgets(applicationContext)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configuringWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (configuringWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(
                RESULT_CANCELED,
                Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, configuringWidgetId)
            )
        }

        val app = applicationContext as AntigravityApplication

        setContent {
            val storeState by app.repository.stateFlow.collectAsState(initial = StoreState())
            val scope = rememberCoroutineScope()
            val testStatuses = remember { mutableStateMapOf<String, TestStatus>() }
            var editingConfig by remember { mutableStateOf<InstanceConfig?>(null) }
            var isCreatingNew by remember { mutableStateOf(false) }
            var isRefreshingAll by remember { mutableStateOf(false) }

            val syncWidgetsAndRefresh: (Boolean) -> Unit = { fetchBridges ->
                scope.launch {
                    WidgetWorkScheduler.ensurePeriodicRefresh(applicationContext)
                    if (fetchBridges) {
                        runCatching { app.repository.refreshAllBridges() }
                    }
                    runCatching { WidgetSelectionStore.touchAllWidgets(applicationContext) }
                }
            }

            AntigravityAppTheme(forceDarkTheme = storeState.settings.forceDarkTheme) {
                SettingsScreen(
                    storeState = storeState,
                    isWidgetConfigMode = configuringWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID,
                    isRefreshingAll = isRefreshingAll,
                    testStatuses = testStatuses,
                    onRefreshAll = {
                        if (!isRefreshingAll) {
                            scope.launch {
                                isRefreshingAll = true
                                runCatching {
                                    app.repository.refreshAllBridges()
                                    WidgetSelectionStore.touchAllWidgets(applicationContext)
                                }
                                isRefreshingAll = false
                            }
                        }
                    },
                    onAddInstance = {
                        isCreatingNew = true
                        editingConfig = InstanceConfig(
                            id = UUID.randomUUID().toString(),
                            name = "",
                            isDefault = storeState.configs.isEmpty()
                        )
                    },
                    onEditInstance = { cfg ->
                        isCreatingNew = false
                        editingConfig = cfg
                    },
                    onDeleteInstance = { cfg ->
                        scope.launch {
                            app.repository.deleteInstance(cfg.id)
                            testStatuses.remove(cfg.id)
                            WidgetSelectionStore.touchAllWidgets(applicationContext)
                        }
                    },
                    onMoveInstance = { cfg, delta ->
                        scope.launch {
                            app.repository.moveInstance(cfg.id, delta)
                            WidgetSelectionStore.touchAllWidgets(applicationContext)
                        }
                    },
                    onTestInstance = { cfg ->
                        if (cfg.bridgeUrl.isBlank()) {
                            testStatuses[cfg.id] = TestStatus.Error("No bridge URL configured")
                        } else {
                            scope.launch {
                                testStatuses[cfg.id] = TestStatus.Testing
                                val result = app.repository.testConnection(cfg)
                                testStatuses[cfg.id] = formatTestResult(result)
                                if (result is BridgeFetchResult.Success) {
                                    app.repository.refreshAllBridges()
                                    WidgetSelectionStore.touchAllWidgets(applicationContext)
                                }
                            }
                        }
                    },
                    onUpdateSettings = { updater ->
                        scope.launch {
                            app.repository.updateSettings(updater)
                            WidgetSelectionStore.touchAllWidgets(applicationContext)
                        }
                    },
                    onFinishWidgetConfig = {
                        scope.launch {
                            WidgetWorkScheduler.ensurePeriodicRefresh(applicationContext)
                            WidgetWorkScheduler.enqueueImmediateRefresh(applicationContext)
                            runCatching { WidgetSelectionStore.touchAllWidgets(applicationContext) }
                            setResult(
                                RESULT_OK,
                                Intent().putExtra(
                                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                                    configuringWidgetId
                                )
                            )
                            finish()
                        }
                    }
                )

                editingConfig?.let { current ->
                    InstanceEditorDialog(
                        initial = current,
                        isNew = isCreatingNew,
                        onTestDraft = { draft ->
                            if (draft.bridgeUrl.isBlank()) {
                                TestStatus.Error("Enter a Bridge Status URL first")
                            } else {
                                formatTestResult(app.repository.testConnection(draft))
                            }
                        },
                        onDismiss = { editingConfig = null },
                        onSave = { saved ->
                            editingConfig = null
                            scope.launch {
                                app.repository.upsertInstance(saved)
                                syncWidgetsAndRefresh(saved.bridgeUrl.isNotBlank())
                            }
                        }
                    )
                }
            }
        }
    }
}

private fun formatTestResult(result: BridgeFetchResult): TestStatus = when (result) {
    is BridgeFetchResult.Success -> {
        val list = result.response.instances
        val online = list.count { it.online }
        val needs = list.sumOf { it.needsAttention }
        val summary = buildString {
            append("Connected · ${list.size} instance")
            if (list.size != 1) append("s")
            append(" ($online online")
            if (needs > 0) append(", $needs needs")
            append(")")
        }
        TestStatus.Success(summary)
    }

    is BridgeFetchResult.Failure -> TestStatus.Error(result.message)
    BridgeFetchResult.Skipped -> TestStatus.Error("No bridge URL configured")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    storeState: StoreState,
    isWidgetConfigMode: Boolean,
    isRefreshingAll: Boolean,
    testStatuses: Map<String, TestStatus>,
    onRefreshAll: () -> Unit,
    onAddInstance: () -> Unit,
    onEditInstance: (InstanceConfig) -> Unit,
    onDeleteInstance: (InstanceConfig) -> Unit,
    onMoveInstance: (InstanceConfig, Int) -> Unit,
    onTestInstance: (InstanceConfig) -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onFinishWidgetConfig: () -> Unit
) {
    val resolvedInstances = remember(storeState) {
        InstanceResolver.resolveInstances(storeState)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isWidgetConfigMode) "Configure Widget" else "Antigravity Widget",
                        fontWeight = FontWeight.SemiBold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                actions = {
                    if (isRefreshingAll) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(12.dp)
                                .size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        IconButton(onClick = onRefreshAll) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh all bridges"
                            )
                        }
                    }
                    if (isWidgetConfigMode) {
                        TextButton(onClick = onFinishWidgetConfig) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Done")
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddInstance,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                shape = RoundedCornerShape(18.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Add instance"
                )
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 96.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "section_phone_monitor") {
                PhoneMonitorCard(
                    settings = storeState.settings,
                    snapshot = storeState.phoneMonitor,
                    onUpdateSettings = onUpdateSettings
                )
            }

            item(key = "section_instances_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Remote & Bridge Instances",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${resolvedInstances.size} total target${if (resolvedInstances.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                }
            }

            if (storeState.configs.isEmpty()) {
                item(key = "empty_instances") {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = "Add your first Antigravity instance",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Configure a single bridge endpoint (which can auto-discover a daemon plus concurrent remote-control sessions) or add direct URL shortcuts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            FilledTonalButton(onClick = onAddInstance) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Add Instance")
                            }
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = storeState.configs,
                    key = { _, cfg -> cfg.id }
                ) { index, config ->
                    InstanceConfigCard(
                        config = config,
                        cache = storeState.bridgeCache[config.id],
                        testStatus = testStatuses[config.id],
                        canMoveUp = index > 0,
                        canMoveDown = index < storeState.configs.lastIndex,
                        onMoveUp = { onMoveInstance(config, -1) },
                        onMoveDown = { onMoveInstance(config, 1) },
                        onEdit = { onEditInstance(config) },
                        onDelete = { onDeleteInstance(config) },
                        onTest = { onTestInstance(config) }
                    )
                }
            }

            item(key = "section_global_defaults") {
                Spacer(modifier = Modifier.height(6.dp))
                GlobalDefaultsCard(
                    settings = storeState.settings,
                    onUpdateSettings = onUpdateSettings
                )
            }
        }
    }
}

@Composable
private fun InstanceConfigCard(
    config: InstanceConfig,
    cache: BridgeFetchCache?,
    testStatus: TestStatus?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTest: () -> Unit
) {
    val health = when {
        config.bridgeUrl.isBlank() -> HealthState.OFFLINE
        cache == null -> HealthState.OFFLINE
        !cache.lastError.isNullOrBlank() -> HealthState.STALE_OR_ERROR
        cache.discoveredInstances.any { it.online } -> HealthState.ONLINE
        else -> HealthState.OFFLINE
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(AntigravityPalette.statusDotColor(health))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = config.name.ifBlank { "Unnamed" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (config.isDefault) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "Default",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (config.bridgeUrl.isNotBlank()) {
                Text(
                    text = "Bridge: ${config.bridgeUrl}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (config.newRunUrl.isNotBlank()) {
                Text(
                    text = "New Run: ${config.newRunUrl}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            val discoveredCount = cache?.discoveredInstances?.size ?: 0
            if (discoveredCount > 0) {
                Spacer(modifier = Modifier.height(6.dp))
                val namesPreview = cache!!.discoveredInstances
                    .take(3)
                    .joinToString(", ") { it.name.ifBlank { it.id } }
                val suffix = if (discoveredCount > 3) " +${discoveredCount - 3}" else ""
                Text(
                    text = "Discovered ($discoveredCount): $namesPreview$suffix",
                    style = MaterialTheme.typography.labelSmall,
                    color = AntigravityPalette.StatusOnline
                )
            } else if (!cache?.lastError.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Last fetch error: ${cache?.lastError}",
                    style = MaterialTheme.typography.labelSmall,
                    color = AntigravityPalette.StatusStale,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (testStatus != null) {
                Spacer(modifier = Modifier.height(8.dp))
                when (testStatus) {
                    TestStatus.Testing -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Testing bridge connection…",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }

                    is TestStatus.Success -> Text(
                        text = "✓ ${testStatus.summary}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AntigravityPalette.StatusOnline
                    )

                    is TestStatus.Error -> Text(
                        text = "✗ ${testStatus.detail}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AntigravityPalette.StatusStale
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = onTest,
                    enabled = config.bridgeUrl.isNotBlank() && testStatus !is TestStatus.Testing,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NetworkCheck,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Test")
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onMoveUp, enabled = canMoveUp) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowUpward,
                            contentDescription = "Move up",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowDownward,
                            contentDescription = "Move down",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit instance",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete instance",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneMonitorCard(
    settings: AppSettings,
    snapshot: PhoneMonitorSnapshot,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit
) {
    val context = LocalContext.current
    var phoneName by remember(settings.phoneInstanceName) {
        mutableStateOf(settings.phoneInstanceName)
    }

    val health = when {
        !settings.enablePhoneMonitor -> HealthState.OFFLINE
        snapshot.permissionGranted && snapshot.listenerConnected -> HealthState.ONLINE
        snapshot.permissionGranted -> HealthState.STALE_OR_ERROR
        else -> HealthState.OFFLINE
    }

    val statusText = when {
        !settings.enablePhoneMonitor -> "Disabled"
        !snapshot.permissionGranted -> "Notification Access needed to read Antigravity app notifications"
        !snapshot.listenerConnected -> "Permission granted · connecting listener…"
        snapshot.activeRuns > 0 || snapshot.needsAttention > 0 ->
            "Active · ${snapshot.activeRuns} running, ${snapshot.needsAttention} needs attention"
        else -> "Listening · idle (no active Antigravity notifications)"
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(AntigravityPalette.statusDotColor(health))
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "This Phone Monitor",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Switch(
                    checked = settings.enablePhoneMonitor,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(enablePhoneMonitor = checked) }
                    }
                )
            }

            if (settings.enablePhoneMonitor) {
                if (!snapshot.permissionGranted) {
                    Spacer(modifier = Modifier.height(12.dp))
                    FilledTonalButton(
                        onClick = {
                            AntigravityNotificationListener.openNotificationAccessSettings(context)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Grant Notification Access")
                    }
                }

                if (snapshot.items.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    snapshot.items.take(3).forEach { notif ->
                        val summary = listOf(notif.title, notif.text)
                            .filter { it.isNotBlank() }
                            .joinToString(" — ")
                        if (summary.isNotBlank()) {
                            val tag = if (notif.needsAttention) "Needs" else "Running"
                            Text(
                                text = "• [$tag] $summary",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (notif.needsAttention) {
                                    AntigravityPalette.StatusStale
                                } else {
                                    AntigravityPalette.StatusOnline
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = phoneName,
                        onValueChange = { phoneName = it },
                        label = { Text("Phone Instance Label") },
                        placeholder = { Text(AppSettings.DEFAULT_PHONE_NAME) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(
                        onClick = {
                            onUpdateSettings {
                                it.copy(
                                    phoneInstanceName = phoneName.trim()
                                        .ifBlank { AppSettings.DEFAULT_PHONE_NAME }
                                )
                            }
                        }
                    ) {
                        Text("Apply")
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Also match Chrome / web Antigravity notifications",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = settings.phoneMonitorMatchBrowser,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(phoneMonitorMatchBrowser = checked) }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun GlobalDefaultsCard(
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit
) {
    val context = LocalContext.current
    var packageName by remember(settings.antigravityPackageName) {
        mutableStateOf(settings.antigravityPackageName)
    }
    var fallbackUrl by remember(settings.fallbackWebUrl) {
        mutableStateOf(settings.fallbackWebUrl)
    }
    var savedBanner by remember { mutableStateOf(false) }
    var showAppPicker by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Global Defaults & Theme",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Force Dark Theme",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Use the dark slate & plum Gemini palette instead of wallpaper dynamic color",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = settings.forceDarkTheme,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(forceDarkTheme = checked) }
                    }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedTextField(
                value = packageName,
                onValueChange = {
                    packageName = it
                    savedBanner = false
                },
                label = { Text("Antigravity App Package Name") },
                placeholder = { Text(AppSettings.DEFAULT_ANTIGRAVITY_PACKAGE) },
                trailingIcon = {
                    IconButton(onClick = { showAppPicker = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Apps,
                            contentDescription = "Pick installed app"
                        )
                    }
                },
                supportingText = {
                    Text("Used by the App tile and This Phone notification monitor")
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = fallbackUrl,
                onValueChange = {
                    fallbackUrl = it
                    savedBanner = false
                },
                label = { Text("Fallback Web URL") },
                placeholder = { Text(AppSettings.DEFAULT_FALLBACK_URL) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (savedBanner) {
                    Text(
                        text = "✓ Defaults saved",
                        style = MaterialTheme.typography.labelSmall,
                        color = AntigravityPalette.StatusOnline
                    )
                } else {
                    TextButton(onClick = { showAppPicker = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Apps,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Pick App")
                    }
                }

                FilledTonalButton(
                    onClick = {
                        onUpdateSettings {
                            it.copy(
                                antigravityPackageName = packageName.trim(),
                                fallbackWebUrl = fallbackUrl.trim()
                                    .ifBlank { AppSettings.DEFAULT_FALLBACK_URL }
                            )
                        }
                        savedBanner = true
                    }
                ) {
                    Text("Save Defaults")
                }
            }
        }
    }

    if (showAppPicker) {
        val installedApps = remember {
            val pm = context.packageManager
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = runCatching {
                pm.queryIntentActivities(query, PackageManager.MATCH_ALL)
            }.getOrDefault(emptyList())

            resolved
                .mapNotNull { info ->
                    val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                    val label = info.loadLabel(pm)?.toString().orEmpty().ifBlank { pkg }
                    InstalledAppEntry(label = label, packageName = pkg)
                }
                .distinctBy { it.packageName }
                .sortedWith(
                    compareByDescending<InstalledAppEntry> {
                        it.label.contains("antigravity", ignoreCase = true) ||
                            it.packageName.contains("antigravity", ignoreCase = true)
                    }.thenBy { it.label.lowercase() }
                )
        }

        InstalledAppPickerDialog(
            apps = installedApps,
            onDismiss = { showAppPicker = false },
            onSelect = { entry ->
                packageName = entry.packageName
                showAppPicker = false
                onUpdateSettings { it.copy(antigravityPackageName = entry.packageName) }
                savedBanner = true
            }
        )
    }
}

@Composable
private fun InstalledAppPickerDialog(
    apps: List<InstalledAppEntry>,
    onDismiss: () -> Unit,
    onSelect: (InstalledAppEntry) -> Unit
) {
    var filter by remember { mutableStateOf("") }
    val filtered = remember(apps, filter) {
        val q = filter.trim()
        if (q.isEmpty()) apps
        else apps.filter {
            it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Pick Antigravity App", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    label = { Text("Search apps") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filtered, key = { it.packageName }) { appEntry ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(appEntry) }
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(
                                    text = appEntry.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = appEntry.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun InstanceEditorDialog(
    initial: InstanceConfig,
    isNew: Boolean,
    onTestDraft: suspend (InstanceConfig) -> TestStatus,
    onDismiss: () -> Unit,
    onSave: (InstanceConfig) -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial.name) }
    var bridgeUrl by remember(initial) { mutableStateOf(initial.bridgeUrl) }
    var bearerToken by remember(initial) { mutableStateOf(initial.bearerToken) }
    var showToken by remember { mutableStateOf(false) }
    var newRunUrl by remember(initial) { mutableStateOf(initial.newRunUrl) }
    var needsYouUrl by remember(initial) { mutableStateOf(initial.needsYouUrl) }
    var isDefault by remember(initial) { mutableStateOf(initial.isDefault) }
    var draftTestStatus by remember { mutableStateOf<TestStatus?>(null) }
    val scope = rememberCoroutineScope()

    val currentDraft = InstanceConfig(
        id = initial.id,
        name = name.trim(),
        bridgeUrl = bridgeUrl.trim(),
        bearerToken = bearerToken.trim(),
        newRunUrl = newRunUrl.trim(),
        needsYouUrl = needsYouUrl.trim(),
        isDefault = isDefault
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = if (isNew) "Add Instance" else "Edit Instance",
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Display Name *") },
                    placeholder = { Text("BlackMamba") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = bridgeUrl,
                    onValueChange = {
                        bridgeUrl = it
                        draftTestStatus = null
                    },
                    label = { Text("Bridge Status URL (optional)") },
                    placeholder = { Text("http://100.x.y.z:8765/status") },
                    supportingText = {
                        Text("Returns JSON status and auto-discovers concurrent sessions")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = bearerToken,
                    onValueChange = { bearerToken = it },
                    label = { Text("Bearer Token (optional)") },
                    singleLine = true,
                    visualTransformation = if (showToken) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(onClick = { showToken = !showToken }) {
                            Icon(
                                imageVector = if (showToken) {
                                    Icons.Rounded.VisibilityOff
                                } else {
                                    Icons.Rounded.Visibility
                                },
                                contentDescription = if (showToken) "Hide token" else "Show token"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = newRunUrl,
                    onValueChange = { newRunUrl = it },
                    label = { Text("New Run / Remote URL (optional)") },
                    placeholder = { Text("https://antigravity.google.com/r/...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = needsYouUrl,
                    onValueChange = { needsYouUrl = it },
                    label = { Text("Needs You URL (optional)") },
                    placeholder = { Text("https://antigravity.google.com/r/...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Default instance",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Switch(
                        checked = isDefault,
                        onCheckedChange = { isDefault = it }
                    )
                }

                if (bridgeUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                draftTestStatus = TestStatus.Testing
                                draftTestStatus = onTestDraft(currentDraft)
                            }
                        },
                        enabled = draftTestStatus !is TestStatus.Testing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (draftTestStatus is TestStatus.Testing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Testing…")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.NetworkCheck,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Connection")
                        }
                    }

                    when (val status = draftTestStatus) {
                        is TestStatus.Success -> Text(
                            text = "✓ ${status.summary}",
                            style = MaterialTheme.typography.labelSmall,
                            color = AntigravityPalette.StatusOnline
                        )
                        is TestStatus.Error -> Text(
                            text = "✗ ${status.detail}",
                            style = MaterialTheme.typography.labelSmall,
                            color = AntigravityPalette.StatusStale
                        )
                        else -> Unit
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(currentDraft) },
                enabled = name.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
