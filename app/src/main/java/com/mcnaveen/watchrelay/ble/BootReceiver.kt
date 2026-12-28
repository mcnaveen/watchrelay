package com.mcnaveen.watchrelay.ble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mcnaveen.watchrelay.WatchRelayApp

/** Restores the bridge after a reboot or app update when the user left it on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val container = (context.applicationContext as? WatchRelayApp)?.container ?: return
        if (container.settingsRepository.settings.value.bridgeEnabled) {
            BleBridgeService.start(context)
        }
    }
}
