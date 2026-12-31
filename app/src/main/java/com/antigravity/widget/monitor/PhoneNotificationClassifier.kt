package com.antigravity.widget.monitor

import com.antigravity.widget.data.PhoneMonitorSnapshot
import com.antigravity.widget.data.PhoneNotificationItem

data class RawNotificationInput(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val subText: String = "",
    val isOngoing: Boolean = false,
    val hasProgress: Boolean = false,
    val isGroupSummary: Boolean = false,
    val postTimeMs: Long = 0L
)

/**
 * Pure Kotlin notification matcher and classifier for tracking Antigravity sessions
 * running locally in the Antigravity Android app (or Chrome/PWA) without root.
 */
object PhoneNotificationClassifier {

    private const val OWN_PACKAGE = "com.antigravity.widget"

    private val BROWSER_PACKAGE_PREFIXES = listOf(
        "com.android.chrome",
        "com.chrome.",
        "org.chromium.",
        "com.sec.android.app.sbrowser",
        "org.mozilla.firefox",
        "com.brave.browser",
        "com.microsoft.emmx"
    )

    private val EXPLICIT_PROMPT_KEYWORDS = listOf(
        "needs your",
        "needs input",
        "needs attention",
        "approval",
        "approve",
        "confirm",
        "permission",
        "waiting for you",
        "waiting on you",
        "action required"
    )

    private val ATTENTION_KEYWORDS = EXPLICIT_PROMPT_KEYWORDS + listOf(
        "question",
        "failed",
        "blocked",
        "finished",
        "completed",
        "ready"
    )

    private val RUNNING_KEYWORDS = listOf(
        "running",
        "working",
        "thinking",
        "generating",
        "building",
        "executing",
        "in progress",
        "analyzing",
        "streaming",
        "searching",
        "compiling",
        "testing",
        "processing",
        "sleeping",
        "busy",
        "starting"
    )

    fun isMatchingNotification(
        input: RawNotificationInput,
        targetPackageName: String,
        matchBrowserNotifications: Boolean
    ): Boolean {
        if (input.packageName == OWN_PACKAGE) return false
        if (input.isGroupSummary) return false

        val pkg = input.packageName.trim()
        val configuredPkg = targetPackageName.trim()

        if (configuredPkg.isNotEmpty() && pkg.equals(configuredPkg, ignoreCase = true)) {
            return true
        }
        if (pkg.contains("antigravity", ignoreCase = true)) {
            return true
        }
        if (matchBrowserNotifications) {
            val isBrowserOrWebApk = BROWSER_PACKAGE_PREFIXES.any { pkg.startsWith(it, ignoreCase = true) }
            val combinedText = "${input.title} ${input.text} ${input.subText}"
            if (isBrowserOrWebApk && combinedText.contains("antigravity", ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    fun classify(
        inputs: List<RawNotificationInput>,
        targetPackageName: String,
        matchBrowserNotifications: Boolean,
        permissionGranted: Boolean,
        listenerConnected: Boolean,
        nowEpochMs: Long = System.currentTimeMillis()
    ): PhoneMonitorSnapshot {
        val matched = inputs
            .filter { isMatchingNotification(it, targetPackageName, matchBrowserNotifications) }
            .sortedByDescending { it.postTimeMs }

        val items = matched.map { n ->
            val combined = "${n.title} ${n.text}".lowercase()
            val explicitPrompt = EXPLICIT_PROMPT_KEYWORDS.any { it in combined }
            val matchesAttention = ATTENTION_KEYWORDS.any { it in combined }
            val hasRunningSignal = n.isOngoing || n.hasProgress ||
                RUNNING_KEYWORDS.any { it in combined }

            val isActiveRun = when {
                explicitPrompt -> false
                n.isOngoing || n.hasProgress -> true
                hasRunningSignal && !matchesAttention -> true
                else -> false
            }
            val needsAttention = !isActiveRun || explicitPrompt

            PhoneNotificationItem(
                key = n.key,
                packageName = n.packageName,
                title = n.title.trim(),
                text = n.text.trim(),
                isActiveRun = isActiveRun,
                needsAttention = needsAttention,
                postTimeMs = n.postTimeMs
            )
        }

        val activeCount = items.count { it.isActiveRun }
        val needsCount = items.count { it.needsAttention }

        val primaryItem = items.firstOrNull { it.needsAttention }
            ?: items.firstOrNull { it.isActiveRun }
            ?: items.firstOrNull()

        val summary = primaryItem?.let { item ->
            item.title.ifBlank { item.text }.take(40)
        }.orEmpty()

        return PhoneMonitorSnapshot(
            permissionGranted = permissionGranted,
            listenerConnected = listenerConnected,
            activeRuns = activeCount,
            needsAttention = needsCount,
            latestSummary = summary,
            items = items,
            updatedAtEpochMs = nowEpochMs
        )
    }
}
