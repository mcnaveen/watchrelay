package com.mcnaveen.watchrelay.service

import android.app.Notification
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.mcnaveen.watchrelay.WatchRelayApp
import com.mcnaveen.watchrelay.data.RelayMessage
import com.mcnaveen.watchrelay.delivery.DedupeCache
import com.mcnaveen.watchrelay.delivery.ForwardFilter
import com.mcnaveen.watchrelay.delivery.NotificationComposer
import java.util.UUID

/**
 * Bound by the system once the user grants notification access. Matching notifications
 * are encrypted and handed to the BLE bridge, which delivers them to the watch app.
 */
class WatchRelayListener : NotificationListenerService() {

    private val dedupe = DedupeCache()
    private val labelCache = HashMap<String, String>()

    private val container get() = (application as WatchRelayApp).container

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val notification = sbn.notification ?: return
        val pkg = sbn.packageName ?: return
        val settings = container.settingsRepository.settings.value
        if (!settings.bridgeEnabled) return
        // Running bridge is required; watchConnected is not, because the bridge can fall back to APNs.
        if (!container.bridgeStateRepository.state.value.running) return

        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
        val text = sequenceOf(
            Notification.EXTRA_BIG_TEXT,
            Notification.EXTRA_TEXT,
            Notification.EXTRA_SUMMARY_TEXT,
            Notification.EXTRA_SUB_TEXT,
        ).mapNotNull { key -> extras.getCharSequence(key)?.toString()?.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

        val isCallCategory = notification.category == Notification.CATEGORY_CALL
        val callText = listOfNotNull(title, text).joinToString(" ")
        val isIncomingCall = isCallCategory && (
            notification.fullScreenIntent != null ||
                callText.contains("incoming", ignoreCase = true) ||
                callText.contains("calling", ignoreCase = true) ||
                callText.contains("ringing", ignoreCase = true)
            )

        val candidate = ForwardFilter.Candidate(
            packageName = pkg,
            isGroupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            isOngoing = notification.flags and Notification.FLAG_ONGOING_EVENT != 0,
            title = title,
            text = text,
            isIncomingCall = isIncomingCall,
        )
        if (!ForwardFilter.shouldForward(candidate, settings, packageName)) return

        val appLabel = appLabel(pkg)
        val signature = "${title.orEmpty()}\u0001$text"
        val windowMs = settings.dedupeSeconds.coerceAtLeast(0) * 1000L
        if (dedupe.isDuplicate(sbn.key ?: pkg, signature, SystemClock.elapsedRealtime(), windowMs)) return

        val composed = NotificationComposer.composeForApp(
            appLabel = appLabel,
            notifTitle = title,
            notifText = text,
            includeAppName = settings.includeAppName,
        )
        val priority = NotificationComposer.mapPriority(notification.priority)

        container.bridgeManager.send(
            RelayMessage(
                id = UUID.randomUUID().toString(),
                app = appLabel,
                title = composed.title,
                text = composed.message,
                timestamp = System.currentTimeMillis(),
                priority = priority,
                source = pkg,
            ),
            logFailureOnNoWatch = false,
        )
    }

    private fun appLabel(pkg: String): String {
        labelCache[pkg]?.let { return it }
        val label = try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString().ifBlank { pkg }
        } catch (_: Exception) {
            pkg
        }
        labelCache[pkg] = label
        return label
    }
}
