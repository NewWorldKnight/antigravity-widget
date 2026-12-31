package com.antigravity.widget.monitor

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.antigravity.widget.AntigravityApplication
import com.antigravity.widget.data.PhoneMonitorSnapshot
import com.antigravity.widget.widget.WidgetSelectionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

/**
 * Watches active Android notifications from the Antigravity Android app (and optional
 * Chrome/PWA Antigravity notifications) to surface local running tasks and attention
 * alerts directly inside the home-screen widget.
 */
class AntigravityNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
        isBound = true
        syncFromActiveNotifications()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isBound = false
        liveIntents.clear()
        scope.launch {
            val app = applicationContext as? AntigravityApplication ?: return@launch
            val granted = isNotificationAccessGranted(applicationContext)
            app.repository.updatePhoneMonitor(
                PhoneMonitorSnapshot(
                    permissionGranted = granted,
                    listenerConnected = false,
                    updatedAtEpochMs = System.currentTimeMillis()
                )
            )
            runCatching { WidgetSelectionStore.touchAllWidgets(applicationContext) }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        syncFromActiveNotifications()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        sbn?.key?.let { liveIntents.remove(it) }
        syncFromActiveNotifications()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instanceRef?.get() === this) {
            instanceRef = null
            isBound = false
        }
        scope.cancel()
    }

    internal fun syncFromActiveNotifications() {
        scope.launch {
            val app = applicationContext as? AntigravityApplication ?: return@launch
            val settings = app.repository.getState().settings
            val granted = isNotificationAccessGranted(applicationContext)

            val rawList = runCatching {
                activeNotifications?.mapNotNull { sbn -> toRawInput(sbn) }.orEmpty()
            }.getOrDefault(emptyList())

            val snapshot = PhoneNotificationClassifier.classify(
                inputs = rawList,
                targetPackageName = settings.antigravityPackageName,
                matchBrowserNotifications = settings.phoneMonitorMatchBrowser,
                permissionGranted = granted,
                listenerConnected = isBound,
                nowEpochMs = System.currentTimeMillis()
            )

            // Refresh cached PendingIntents for matched notifications so tapping "Needs"
            // can jump directly to that conversation.
            val matchedKeys = snapshot.items.map { it.key }.toSet()
            liveIntents.keys.retainAll(matchedKeys)
            runCatching {
                activeNotifications?.forEach { sbn ->
                    if (sbn.key in matchedKeys) {
                        val contentIntent = sbn.notification?.contentIntent
                        if (contentIntent != null) {
                            liveIntents[sbn.key] = contentIntent
                        }
                    }
                }
            }

            app.repository.updatePhoneMonitor(snapshot)
            runCatching { WidgetSelectionStore.touchAllWidgets(applicationContext) }
        }
    }

    private fun toRawInput(sbn: StatusBarNotification): RawNotificationInput? {
        val notification = sbn.notification ?: return null
        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: ""
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()

        val progressMax = extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0
        val progressIndeterminate = extras?.getBoolean(
            Notification.EXTRA_PROGRESS_INDETERMINATE,
            false
        ) ?: false
        val hasProgress = progressMax > 0 || progressIndeterminate
        val isOngoing = sbn.isOngoing ||
            (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0

        return RawNotificationInput(
            key = sbn.key,
            packageName = sbn.packageName.orEmpty(),
            title = title,
            text = text,
            subText = subText,
            isOngoing = isOngoing,
            hasProgress = hasProgress,
            isGroupSummary = isGroupSummary,
            postTimeMs = sbn.postTime
        )
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<AntigravityNotificationListener>? = null

        @Volatile
        private var isBound: Boolean = false

        private val liveIntents = ConcurrentHashMap<String, PendingIntent>()

        fun isNotificationAccessGranted(context: Context): Boolean {
            return runCatching {
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners"
                ).orEmpty()
                val expected = ComponentName(context, AntigravityNotificationListener::class.java)
                enabled.split(":").any { entry ->
                    val trimmed = entry.trim()
                    trimmed == expected.flattenToString() ||
                        trimmed == expected.flattenToShortString() ||
                        trimmed.contains(context.packageName)
                }
            }.getOrDefault(false)
        }

        fun openNotificationAccessSettings(context: Context) {
            runCatching {
                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }

        suspend fun syncNow(context: Context) {
            val listener = instanceRef?.get()
            if (listener != null && isBound) {
                listener.syncFromActiveNotifications()
                return
            }

            val app = context.applicationContext as? AntigravityApplication ?: return
            val granted = isNotificationAccessGranted(context)
            if (granted) {
                // Ask Android to rebind the listener if permission was just enabled.
                runCatching {
                    requestRebind(
                        ComponentName(context, AntigravityNotificationListener::class.java)
                    )
                }
            }
            val current = app.repository.getState().phoneMonitor
            app.repository.updatePhoneMonitor(
                current.copy(
                    permissionGranted = granted,
                    listenerConnected = isBound,
                    updatedAtEpochMs = System.currentTimeMillis()
                )
            )
        }

        /**
         * Attempts to launch the live PendingIntent of the highest-priority matched
         * Antigravity notification (preferring needs-attention alerts when requested).
         * Uses Android 14+ ActivityOptions BAL opt-in so targetSdk 35 does not silently drop it.
         */
        fun launchMatchedNotification(
            context: Context,
            snapshot: PhoneMonitorSnapshot,
            preferNeedsAttention: Boolean
        ): Boolean {
            val ordered = if (preferNeedsAttention) {
                snapshot.items.sortedWith(
                    compareByDescending<com.antigravity.widget.data.PhoneNotificationItem> {
                        it.needsAttention
                    }.thenByDescending { it.postTimeMs }
                )
            } else {
                snapshot.items.sortedByDescending { it.postTimeMs }
            }

            for (item in ordered) {
                val pi = liveIntents[item.key] ?: continue
                // Skip non-Activity PendingIntents (broadcast/service trampolines) which Android 12+
                // blocks from launching UI, so caller falls back cleanly to opening the app directly.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !pi.isActivity) {
                    continue
                }
                val sent = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val options = ActivityOptions.makeBasic().apply {
                            setPendingIntentBackgroundActivityStartMode(
                                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                            )
                        }
                        pi.send(context, 0, null, null, null, null, options.toBundle())
                    } else {
                        pi.send()
                    }
                    true
                }.getOrDefault(false)
                if (sent) return true
            }
            return false
        }

        fun firstMatchedPackage(snapshot: PhoneMonitorSnapshot): String? {
            return snapshot.items
                .firstOrNull { it.packageName.isNotBlank() }
                ?.packageName
        }
    }
}
