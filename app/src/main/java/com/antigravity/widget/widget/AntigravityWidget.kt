package com.antigravity.widget.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.antigravity.widget.AntigravityApplication
import com.antigravity.widget.R
import com.antigravity.widget.data.InstanceResolver
import com.antigravity.widget.data.StoreState
import com.antigravity.widget.ui.InstancePickerActivity
import com.antigravity.widget.ui.LaunchRouterActivity
import com.antigravity.widget.worker.WidgetWorkScheduler

class AntigravityWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? AntigravityApplication
        val initialStoreState = app?.repository?.getState() ?: StoreState()
        val appWidgetId = runCatching {
            GlanceAppWidgetManager(context).getAppWidgetId(id)
        }.getOrDefault(-1)

        provideContent {
            val storeState by (app?.repository?.stateFlow?.collectAsState(initial = initialStoreState)
                ?: androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(initialStoreState)
                })
            val prefs = currentState<Preferences>()
            val storedSelectionId = prefs[WidgetStateKeys.SELECTED_INSTANCE_ID]
            val isRefreshing = prefs[WidgetStateKeys.IS_REFRESHING] ?: false
            // Read last refresh timestamp so explicit touches always recompose fresh staleness state.
            val renderNow = maxOf(
                System.currentTimeMillis(),
                prefs[WidgetStateKeys.LAST_REFRESH_EPOCH_MS] ?: 0L
            )

            val resolvedInstances = InstanceResolver.resolveInstances(
                state = storeState,
                nowEpochMs = renderNow
            )
            val header = InstanceResolver.buildHeader(
                storedSelectionId = storedSelectionId,
                instances = resolvedInstances,
                configs = storeState.configs
            )
            val useDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !storeState.settings.forceDarkTheme

            if (useDynamicColor) {
                GlanceTheme {
                    AntigravityWidgetContent(
                        context = context,
                        appWidgetId = appWidgetId,
                        header = header,
                        isRefreshing = isRefreshing,
                        outerBg = GlanceTheme.colors.widgetBackground,
                        pillBg = GlanceTheme.colors.tertiaryContainer,
                        tileBg = GlanceTheme.colors.secondaryContainer,
                        pillFg = GlanceTheme.colors.onTertiaryContainer,
                        pillMutedFg = GlanceTheme.colors.onTertiaryContainer,
                        tileFg = GlanceTheme.colors.onSecondaryContainer
                    )
                }
            } else {
                GlanceTheme(colors = AntigravityPalette.DarkGlanceColorProviders) {
                    AntigravityWidgetContent(
                        context = context,
                        appWidgetId = appWidgetId,
                        header = header,
                        isRefreshing = isRefreshing,
                        outerBg = ColorProvider(AntigravityPalette.OuterContainerDark),
                        pillBg = ColorProvider(AntigravityPalette.TopPillDark),
                        tileBg = ColorProvider(AntigravityPalette.ActionTileDark),
                        pillFg = ColorProvider(AntigravityPalette.ForegroundDark),
                        pillMutedFg = ColorProvider(AntigravityPalette.MutedForegroundDark),
                        tileFg = ColorProvider(AntigravityPalette.ForegroundDark)
                    )
                }
            }
        }
    }
}

@Composable
private fun AntigravityWidgetContent(
    context: Context,
    appWidgetId: Int,
    header: InstanceResolver.HeaderPresentation,
    isRefreshing: Boolean,
    outerBg: ColorProvider,
    pillBg: ColorProvider,
    tileBg: ColorProvider,
    pillFg: ColorProvider,
    pillMutedFg: ColorProvider,
    tileFg: ColorProvider
) {
    val pickerIntent = Intent(context, InstancePickerActivity::class.java).apply {
        putExtra(InstancePickerActivity.EXTRA_APP_WIDGET_ID, appWidgetId)
        data = Uri.parse("antigravity-widget://picker/$appWidgetId")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    val effectiveSubtitle = if (isRefreshing) "Refreshing…" else header.subtitle

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(outerBg)
            .cornerRadius(34.dp)
            .padding(12.dp)
    ) {
        // Top row: full-width stadium pill aligned with Gemini's exact 62dp top pill height
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(62.dp)
                .background(pillBg)
                .cornerRadius(999.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Previous instance chevron
            Box(
                modifier = GlanceModifier
                    .width(26.dp)
                    .fillMaxHeight()
                    .cornerRadius(999.dp)
                    .clickable(
                        actionRunCallback<CycleInstanceAction>(
                            actionParametersOf(WidgetStateKeys.PARAM_CYCLE_DIRECTION to -1)
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_chevron_left),
                    contentDescription = context.getString(R.string.cd_prev_instance),
                    modifier = GlanceModifier.size(18.dp),
                    colorFilter = ColorFilter.tint(pillFg)
                )
            }

            // Center tappable instance picker trigger + live status subtitle
            Column(
                modifier = GlanceModifier
                    .defaultWeight()
                    .fillMaxHeight()
                    .cornerRadius(999.dp)
                    .clickable(actionStartActivity(pickerIntent))
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_status_dot),
                        contentDescription = null,
                        modifier = GlanceModifier.size(7.dp),
                        colorFilter = ColorFilter.tint(
                            ColorProvider(
                                if (isRefreshing) {
                                    AntigravityPalette.StatusStale
                                } else {
                                    AntigravityPalette.statusDotColor(header.health)
                                }
                            )
                        )
                    )
                    Spacer(modifier = GlanceModifier.width(5.dp))
                    Text(
                        text = header.label,
                        maxLines = 1,
                        style = TextStyle(
                            color = pillFg,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    Spacer(modifier = GlanceModifier.width(2.dp))
                    Image(
                        provider = ImageProvider(R.drawable.ic_caret_down),
                        contentDescription = context.getString(R.string.cd_pick_instance),
                        modifier = GlanceModifier.size(12.dp),
                        colorFilter = ColorFilter.tint(pillFg)
                    )
                }

                if (!effectiveSubtitle.isNullOrBlank()) {
                    Text(
                        text = effectiveSubtitle,
                        maxLines = 1,
                        style = TextStyle(
                            color = if (header.activeRunsCount > 0 && !isRefreshing) {
                                ColorProvider(AntigravityPalette.StatusOnline)
                            } else {
                                pillMutedFg
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Normal
                        )
                    )
                }
            }

            // Next instance chevron
            Box(
                modifier = GlanceModifier
                    .width(26.dp)
                    .fillMaxHeight()
                    .cornerRadius(999.dp)
                    .clickable(
                        actionRunCallback<CycleInstanceAction>(
                            actionParametersOf(WidgetStateKeys.PARAM_CYCLE_DIRECTION to 1)
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_chevron_right),
                    contentDescription = context.getString(R.string.cd_next_instance),
                    modifier = GlanceModifier.size(18.dp),
                    colorFilter = ColorFilter.tint(pillFg)
                )
            }

            // Optional compact attention count badge when needs_attention > 0
            if (header.needsAttentionCount > 0) {
                Box(
                    modifier = GlanceModifier
                        .background(ColorProvider(AntigravityPalette.AttentionBadgeBg))
                        .cornerRadius(999.dp)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (header.needsAttentionCount > 99) "99+" else header.needsAttentionCount.toString(),
                        maxLines = 1,
                        style = TextStyle(
                            color = ColorProvider(AntigravityPalette.AttentionBadgeFg),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                Spacer(modifier = GlanceModifier.width(2.dp))
            }

            // Manual refresh button
            Box(
                modifier = GlanceModifier
                    .width(28.dp)
                    .fillMaxHeight()
                    .cornerRadius(999.dp)
                    .clickable(actionRunCallback<RefreshStatusAction>()),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_refresh),
                    contentDescription = context.getString(R.string.cd_refresh),
                    modifier = GlanceModifier.size(17.dp),
                    colorFilter = ColorFilter.tint(
                        if (isRefreshing) ColorProvider(AntigravityPalette.StatusStale) else pillFg
                    )
                )
            }
        }

        Spacer(modifier = GlanceModifier.height(12.dp))

        // Bottom row: 3 equal-width rounded action tiles
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .defaultWeight(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            WidgetActionTile(
                modifier = GlanceModifier
                    .defaultWeight()
                    .fillMaxHeight(),
                iconRes = R.drawable.ic_tile_new,
                label = context.getString(R.string.tile_new),
                tileBg = tileBg,
                iconTint = tileFg,
                labelColor = tileFg,
                onClickIntent = buildTileIntent(context, appWidgetId, InstanceResolver.ACTION_NEW)
            )

            Spacer(modifier = GlanceModifier.width(8.dp))

            val hasNeeds = header.needsAttentionCount > 0
            val needsLabel = if (hasNeeds) {
                val badge = if (header.needsAttentionCount > 99) "99+" else header.needsAttentionCount.toString()
                "${context.getString(R.string.tile_needs)} ($badge)"
            } else {
                context.getString(R.string.tile_needs)
            }

            WidgetActionTile(
                modifier = GlanceModifier
                    .defaultWeight()
                    .fillMaxHeight(),
                iconRes = if (hasNeeds) R.drawable.ic_tile_needs_alert else R.drawable.ic_tile_needs,
                label = needsLabel,
                tileBg = tileBg,
                iconTint = if (hasNeeds) ColorProvider(AntigravityPalette.StatusStale) else tileFg,
                labelColor = tileFg,
                onClickIntent = buildTileIntent(context, appWidgetId, InstanceResolver.ACTION_NEEDS)
            )

            Spacer(modifier = GlanceModifier.width(8.dp))

            WidgetActionTile(
                modifier = GlanceModifier
                    .defaultWeight()
                    .fillMaxHeight(),
                iconRes = R.drawable.ic_tile_app,
                label = context.getString(R.string.tile_app),
                tileBg = tileBg,
                iconTint = tileFg,
                labelColor = tileFg,
                onClickIntent = buildTileIntent(context, appWidgetId, InstanceResolver.ACTION_APP)
            )
        }
    }
}

@Composable
private fun WidgetActionTile(
    modifier: GlanceModifier,
    iconRes: Int,
    label: String,
    tileBg: ColorProvider,
    iconTint: ColorProvider,
    labelColor: ColorProvider,
    onClickIntent: Intent
) {
    Column(
        modifier = modifier
            .background(tileBg)
            .cornerRadius(20.dp)
            .clickable(actionStartActivity(onClickIntent))
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            provider = ImageProvider(iconRes),
            contentDescription = label,
            modifier = GlanceModifier.size(21.dp),
            colorFilter = ColorFilter.tint(iconTint)
        )
        Spacer(modifier = GlanceModifier.height(4.dp))
        Text(
            text = label,
            maxLines = 1,
            style = TextStyle(
                color = labelColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        )
    }
}

private fun buildTileIntent(
    context: Context,
    appWidgetId: Int,
    actionType: String
): Intent {
    return Intent(context, LaunchRouterActivity::class.java).apply {
        putExtra(LaunchRouterActivity.EXTRA_APP_WIDGET_ID, appWidgetId)
        putExtra(LaunchRouterActivity.EXTRA_ACTION_TYPE, actionType)
        data = Uri.parse("antigravity-widget://launch/$appWidgetId/$actionType")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}

class AntigravityWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AntigravityWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetWorkScheduler.ensurePeriodicRefresh(context)
        WidgetWorkScheduler.enqueueImmediateRefresh(context)
    }
}
