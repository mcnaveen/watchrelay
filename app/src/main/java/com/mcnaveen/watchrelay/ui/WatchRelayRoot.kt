package com.mcnaveen.watchrelay.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mcnaveen.watchrelay.WatchRelayApp
import com.mcnaveen.watchrelay.ble.BleBridgeService
import com.mcnaveen.watchrelay.ble.BridgeManager
import com.mcnaveen.watchrelay.ui.screens.AppsScreen
import com.mcnaveen.watchrelay.ui.screens.GuideScreen
import com.mcnaveen.watchrelay.ui.screens.HomeScreen
import com.mcnaveen.watchrelay.ui.screens.InstalledApp
import com.mcnaveen.watchrelay.ui.screens.SettingsScreen
import com.mcnaveen.watchrelay.ui.screens.loadInstalledApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Tab(val label: String) {
    Home("Home"),
    Apps("Apps"),
    Settings("Settings"),
}

@Composable
fun WatchRelayRoot() {
    val context = LocalContext.current
    val container = (context.applicationContext as WatchRelayApp).container
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle()
    val entries by container.logRepository.entries.collectAsStateWithLifecycle()
    val bridgeState by container.bridgeStateRepository.state.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var permissionRefreshKey by remember { mutableIntStateOf(0) }

    val hasNotificationAccess = rememberNotificationAccess()
    val ignoringBattery = rememberBatteryExemption()
    val hasBluetoothPermission = rememberResumeState(permissionRefreshKey) {
        BridgeManager.hasAllRuntimePermissions(it)
    }

    LaunchedEffect(Unit) {
        container.settingsRepository.ensurePairingCode()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permissionRefreshKey++
        if (BridgeManager.hasAllRuntimePermissions(context)) {
            container.settingsRepository.update { it.copy(bridgeEnabled = true) }
            BleBridgeService.start(context)
        } else {
            container.settingsRepository.update { it.copy(bridgeEnabled = false) }
            Toast.makeText(
                context,
                "Nearby devices permission is needed to reach your watch",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun enableBridge() {
        val missing = buildList {
            addAll(BridgeManager.requiredRuntimePermissions())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            container.settingsRepository.update { it.copy(bridgeEnabled = true) }
            BleBridgeService.start(context)
        }
    }

    fun disableBridge() {
        container.settingsRepository.update { it.copy(bridgeEnabled = false) }
        BleBridgeService.stop(context)
    }

    // Keep the foreground service in sync with the persisted "bridge on" flag.
    LaunchedEffect(settings.bridgeEnabled, hasBluetoothPermission) {
        if (settings.bridgeEnabled && hasBluetoothPermission) {
            BleBridgeService.start(context)
        } else if (!settings.bridgeEnabled) {
            BleBridgeService.stop(context)
        }
    }

    // Held here so that the app list is ready at once on every later visit to the tab.
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    LaunchedEffect(tab) {
        if (tab == Tab.Apps) apps = withContext(Dispatchers.IO) { loadInstalledApps(context) }
    }

    var showGuide by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showGuide || tab != Tab.Home) {
        if (showGuide) showGuide = false else tab = Tab.Home
    }
    val tabStates = rememberSaveableStateHolder()

    Scaffold(
        bottomBar = {
            TabBar(
                selected = tab,
                onSelect = {
                    showGuide = false
                    tab = it
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
        ) {
            if (showGuide) {
                GuideScreen(onBack = { showGuide = false })
                return@Box
            }
            tabStates.SaveableStateProvider(tab) {
                when (tab) {
                    Tab.Home -> HomeScreen(
                        container = container,
                        settings = settings,
                        bridgeState = bridgeState,
                        entries = entries,
                        hasNotificationAccess = hasNotificationAccess,
                        hasBluetoothPermission = hasBluetoothPermission,
                        ignoringBattery = ignoringBattery,
                        onToggleBridge = { enabled -> if (enabled) enableBridge() else disableBridge() },
                        onGrantBluetooth = { enableBridge() },
                        onTurnOnBluetooth = { openBluetoothSettings(context) },
                    )

                    Tab.Apps -> AppsScreen(container = container, settings = settings, apps = apps)

                    Tab.Settings -> SettingsScreen(
                        container = container,
                        settings = settings,
                        onOpenGuide = { showGuide = true },
                    )
                }
            }
        }
    }
}

@Composable
private fun TabBar(selected: Tab, onSelect: (Tab) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.background(cs.background)) {
        HorizontalDivider(thickness = 1.dp, color = cs.outlineVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .selectableGroup(),
        ) {
            Tab.entries.forEach { item ->
                val active = item == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .selectable(selected = active, role = Role.Tab, onClick = { onSelect(item) })
                        .heightIn(min = 56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = item.label,
                        style = if (active) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                        color = if (active) cs.onSurface else cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
