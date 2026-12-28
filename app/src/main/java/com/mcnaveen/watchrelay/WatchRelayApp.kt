package com.mcnaveen.watchrelay

import android.app.Application
import android.content.Context
import com.mcnaveen.watchrelay.ble.BridgeManager
import com.mcnaveen.watchrelay.data.BridgeStateRepository
import com.mcnaveen.watchrelay.data.LogRepository
import com.mcnaveen.watchrelay.data.SettingsRepository
import com.mcnaveen.watchrelay.widget.BridgeWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("watchrelay_prefs", Context.MODE_PRIVATE)
    val settingsRepository = SettingsRepository(prefs)
    val logRepository = LogRepository(prefs)
    val bridgeStateRepository = BridgeStateRepository()
    val bridgeManager = BridgeManager(appContext, settingsRepository, logRepository, bridgeStateRepository)
}

class WatchRelayApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        scope.launch { BridgeWidget.keepUpdated(this@WatchRelayApp) }
    }
}
