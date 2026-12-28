package com.mcnaveen.watchrelay.delivery

import com.mcnaveen.watchrelay.data.AppSettings

/** Pure helpers that turn an Android notification into the title/body shown on the watch. */
object NotificationComposer {

    data class Composed(val title: String, val message: String)

    fun composeForApp(
        appLabel: String,
        notifTitle: String?,
        notifText: String,
        includeAppName: Boolean,
    ): Composed {
        val label = appLabel.trim().ifBlank { "Notification" }
        val title = notifTitle?.trim().orEmpty()
        val text = notifText.trim()
        return if (includeAppName) {
            val body = when {
                title.isEmpty() || title.equals(label, ignoreCase = true) -> text
                text.isEmpty() -> title
                text.startsWith(title, ignoreCase = true) -> text
                else -> "$title: $text"
            }
            Composed(label, body.ifBlank { "New notification" })
        } else {
            Composed(title.ifBlank { label }, text.ifBlank { title.ifBlank { "New notification" } })
        }
    }

    /** Maps Android's Notification.priority constants (kept as ints here for testability). */
    fun mapPriority(androidPriority: Int): Int = when (androidPriority) {
        -2, -1 -> 2 // PRIORITY_MIN, PRIORITY_LOW
        1, 2 -> 4 // PRIORITY_HIGH, PRIORITY_MAX
        else -> 3 // PRIORITY_DEFAULT
    }
}

/** Pure forwarding decision logic, unit-tested without Android framework classes. */
object ForwardFilter {

    data class Candidate(
        val packageName: String,
        val isGroupSummary: Boolean,
        val isOngoing: Boolean,
        val title: String?,
        val text: String,
        val isIncomingCall: Boolean = false,
    )

    fun shouldForward(candidate: Candidate, settings: AppSettings, selfPackage: String): Boolean {
        if (!settings.bridgeEnabled) return false
        if (candidate.packageName == selfPackage) return false
        if (candidate.isGroupSummary) return false
        // Incoming call banners are often flagged ongoing (they keep ringing until answered).
        // Always let a ringing call through; active-call updates still obey forwardOngoing.
        if (candidate.isOngoing && !settings.forwardOngoing && !candidate.isIncomingCall) return false
        if (!settings.forwardAllApps && candidate.packageName !in settings.selectedPackages) return false
        if (candidate.title.isNullOrBlank() && candidate.text.isBlank()) return false
        return true
    }
}

/** Suppresses duplicate posts/updates of the same notification within a short window. */
class DedupeCache {

    private val seen = HashMap<String, Pair<String, Long>>()

    @Synchronized
    fun isDuplicate(key: String, signature: String, nowMs: Long, windowMs: Long): Boolean {
        val previous = seen[key]
        if (previous != null && previous.first == signature && nowMs - previous.second < windowMs) {
            seen[key] = signature to nowMs
            return true
        }
        seen[key] = signature to nowMs
        // Opportunistic cleanup so the map cannot grow forever.
        if (seen.size > 256) {
            val cutoff = nowMs - maxOf(windowMs, 60_000L)
            seen.entries.removeAll { it.value.second < cutoff }
        }
        return false
    }
}
