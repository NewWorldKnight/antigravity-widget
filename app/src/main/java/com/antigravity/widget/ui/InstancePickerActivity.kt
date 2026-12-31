package com.antigravity.widget.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.updateAll
import com.antigravity.widget.AntigravityApplication
import com.antigravity.widget.data.HealthState
import com.antigravity.widget.data.INSTANCE_ID_ALL
import com.antigravity.widget.data.InstanceResolver
import com.antigravity.widget.data.ResolvedInstance
import com.antigravity.widget.data.StoreState
import com.antigravity.widget.widget.AntigravityPalette
import com.antigravity.widget.widget.AntigravityWidget
import com.antigravity.widget.widget.WidgetSelectionStore
import com.antigravity.widget.worker.WidgetWorkScheduler
import kotlinx.coroutines.launch

class InstancePickerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val appWidgetId = intent.getIntExtra(EXTRA_APP_WIDGET_ID, -1)
        val postAction = intent.getStringExtra(EXTRA_POST_ACTION)
        val app = applicationContext as AntigravityApplication

        setContent {
            val storeState by app.repository.stateFlow.collectAsState(initial = StoreState())
            var selectedId by remember { mutableStateOf<String?>(null) }
            var isRefreshing by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()

            LaunchedEffect(appWidgetId) {
                if (appWidgetId >= 0) {
                    selectedId = WidgetSelectionStore.getSelectedInstanceId(
                        applicationContext,
                        appWidgetId
                    )
                }
            }

            val resolved = remember(storeState) {
                InstanceResolver.resolveInstances(storeState)
            }
            val effectiveSelected = remember(selectedId, resolved) {
                InstanceResolver.normalizeSelection(selectedId, resolved)
            }

            AntigravityAppTheme(forceDarkTheme = storeState.settings.forceDarkTheme) {
                InstancePickerSheet(
                    instances = resolved,
                    storeState = storeState,
                    selectedId = effectiveSelected,
                    isRefreshing = isRefreshing,
                    postAction = postAction,
                    onSelect = { chosenId ->
                        scope.launch {
                            if (appWidgetId >= 0) {
                                WidgetSelectionStore.setSelectedInstanceId(
                                    applicationContext,
                                    appWidgetId,
                                    chosenId
                                )
                            }
                            WidgetWorkScheduler.enqueueImmediateRefresh(applicationContext)

                            if (postAction == InstanceResolver.ACTION_NEW && chosenId != INSTANCE_ID_ALL) {
                                val target = resolved.firstOrNull { it.id == chosenId }
                                if (target?.isPhoneLocal == true) {
                                    LaunchHelper.openAppOrFallback(
                                        context = this@InstancePickerActivity,
                                        packageName = storeState.settings.antigravityPackageName,
                                        fallbackUrl = storeState.settings.fallbackWebUrl
                                    )
                                } else {
                                    val url = target?.newRunUrl?.takeIf { it.isNotBlank() }
                                        ?: storeState.settings.fallbackWebUrl
                                    LaunchHelper.openUrl(this@InstancePickerActivity, url)
                                }
                            }
                            finishSafely()
                        }
                    },
                    onRefresh = {
                        if (!isRefreshing) {
                            scope.launch {
                                isRefreshing = true
                                runCatching {
                                    app.repository.refreshAllBridges()
                                    WidgetSelectionStore.touchAllWidgets(applicationContext)
                                }
                                isRefreshing = false
                            }
                        }
                    },
                    onGrantNotifAccess = {
                        com.antigravity.widget.monitor.AntigravityNotificationListener
                            .openNotificationAccessSettings(this@InstancePickerActivity)
                        finishSafely()
                    },
                    onOpenPhoneNotification = {
                        val opened = com.antigravity.widget.monitor.AntigravityNotificationListener
                            .launchMatchedNotification(
                                context = this@InstancePickerActivity,
                                snapshot = storeState.phoneMonitor,
                                preferNeedsAttention = true
                            )
                        if (!opened) {
                            val fallbackPkg = com.antigravity.widget.monitor.AntigravityNotificationListener
                                .firstMatchedPackage(storeState.phoneMonitor)
                                ?: storeState.settings.antigravityPackageName
                            LaunchHelper.openAppOrFallback(
                                context = this@InstancePickerActivity,
                                packageName = fallbackPkg,
                                fallbackUrl = storeState.settings.fallbackWebUrl
                            )
                        }
                        finishSafely()
                    },
                    onOpenSettings = {
                        startActivity(
                            Intent(this@InstancePickerActivity, SettingsActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                        finishSafely()
                    },
                    onDismiss = { finishSafely() }
                )
            }
        }
    }

    private fun finishSafely() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        const val EXTRA_APP_WIDGET_ID = "extra_app_widget_id"
        const val EXTRA_POST_ACTION = "extra_post_action"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InstancePickerSheet(
    instances: List<ResolvedInstance>,
    storeState: StoreState,
    selectedId: String,
    isRefreshing: Boolean,
    postAction: String?,
    onSelect: (String) -> Unit,
    onRefresh: () -> Unit,
    onGrantNotifAccess: () -> Unit,
    onOpenPhoneNotification: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (postAction == InstanceResolver.ACTION_NEW) {
                            "Choose instance for New Run"
                        } else {
                            "Switch Instance"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Applies only to this widget",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(12.dp)
                                .size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        IconButton(onClick = onRefresh) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh status"
                            )
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Widget settings"
                        )
                    }
                }
            }

            if (storeState.settings.enablePhoneMonitor && !storeState.phoneMonitor.permissionGranted) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Monitor Antigravity on this phone",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Grant Notification Access to see local runs & alerts",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                            )
                        }
                        TextButton(onClick = onGrantNotifAccess) {
                            Text("Grant")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (instances.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "No instances configured yet",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Add a bridge endpoint or enable This Phone Monitor in Settings to start switching.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        TextButton(onClick = onOpenSettings) {
                            Text("Open Settings")
                        }
                    }
                }
            } else {
                val onlineCount = instances.count { it.health == HealthState.ONLINE }
                val hasStale = instances.any { it.health == HealthState.STALE_OR_ERROR }
                val totalNeeds = instances.sumOf { it.needsAttention }
                val allHealth = when {
                    onlineCount > 0 && !hasStale -> HealthState.ONLINE
                    hasStale -> HealthState.STALE_OR_ERROR
                    else -> HealthState.OFFLINE
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (postAction == null) {
                        item(key = INSTANCE_ID_ALL) {
                            PickerRow(
                                title = "All Instances",
                                subtitle = "$onlineCount/${instances.size} online" +
                                    if (totalNeeds > 0) " · $totalNeeds needs attention" else "",
                                health = allHealth,
                                needsAttention = totalNeeds,
                                isSelected = selectedId == INSTANCE_ID_ALL,
                                onClick = { onSelect(INSTANCE_ID_ALL) }
                            )
                        }
                    }

                    items(instances, key = { it.id }) { instance ->
                        val parts = if (instance.isPhoneLocal) {
                            listOfNotNull(instance.statusDetail)
                        } else {
                            buildList {
                                when (instance.health) {
                                    HealthState.ONLINE -> add("Online")
                                    HealthState.STALE_OR_ERROR -> add(
                                        instance.lastError?.take(36)?.let { "Stale: $it" } ?: "Stale"
                                    )
                                    HealthState.OFFLINE -> add("Offline")
                                }
                                if (instance.activeRuns > 0) {
                                    add("${instance.activeRuns} active")
                                }
                                instance.quotaRemainingPct?.let { pct ->
                                    add("$pct% quota")
                                }
                                if (instance.isDefault) {
                                    add("Default")
                                }
                            }
                        }

                        PickerRow(
                            title = instance.name,
                            subtitle = parts.joinToString(" · "),
                            health = instance.health,
                            needsAttention = instance.needsAttention,
                            isSelected = selectedId == instance.id,
                            onClick = { onSelect(instance.id) }
                        )
                    }

                    if (storeState.phoneMonitor.items.isNotEmpty()) {
                        item(key = "phone_live_notifications") {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = onOpenPhoneNotification)
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        text = "Active on this phone",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AntigravityPalette.StatusOnline
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    storeState.phoneMonitor.items.take(3).forEach { notif ->
                                        val line = listOf(notif.title, notif.text)
                                            .filter { it.isNotBlank() }
                                            .joinToString(" — ")
                                        if (line.isNotBlank()) {
                                            Text(
                                                text = "• $line",
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onOpenSettings) {
                    Text("Manage Instances")
                }
                TextButton(onClick = onDismiss) {
                    Text("Close")
                }
            }
        }
    }
}

@Composable
private fun PickerRow(
    title: String,
    subtitle: String,
    health: HealthState,
    needsAttention: Int,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(containerColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(AntigravityPalette.statusDotColor(health))
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (needsAttention > 0) {
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(AntigravityPalette.AttentionBadgeBg)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (needsAttention > 99) "99+" else needsAttention.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = AntigravityPalette.AttentionBadgeFg
                )
            }
        }

        if (isSelected) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "Selected",
                tint = Color(0xFFE6E1E5),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
