package com.antigravity.widget.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

object LaunchHelper {

    fun openUrl(context: Context, rawUrl: String): Boolean {
        val normalized = normalizeWebUrl(rawUrl)
        if (normalized == null) {
            Toast.makeText(context, "No valid URL configured", Toast.LENGTH_SHORT).show()
            return false
        }
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrElse {
            Toast.makeText(context, "Unable to open URL", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun openAppOrFallback(
        context: Context,
        packageName: String,
        fallbackUrl: String
    ) {
        val pkg = packageName.trim()
        if (pkg.isNotEmpty()) {
            val launchIntent = runCatching {
                context.packageManager.getLaunchIntentForPackage(pkg)
            }.getOrNull()

            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val launched = runCatching {
                    context.startActivity(launchIntent)
                    true
                }.getOrDefault(false)
                if (launched) return
            }
        }
        openUrl(context, fallbackUrl)
    }

    fun normalizeWebUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val candidate = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val uri = runCatching { Uri.parse(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        return candidate
    }
}
