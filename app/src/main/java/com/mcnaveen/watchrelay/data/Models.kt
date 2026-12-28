package com.mcnaveen.watchrelay.data

data class AppSettings(
    val bridgeEnabled: Boolean = false,
    val pairingCode: String = "",
    val forwardAllApps: Boolean = true,
    val selectedPackages: Set<String> = emptySet(),
    val includeAppName: Boolean = true,
    val forwardOngoing: Boolean = false,
    val dedupeSeconds: Int = 8,

    // Apple Push (APNs) fallback used when the watch app is closed or off BLE.
    val apnsTeamId: String = "",
    val apnsKeyId: String = "",
    val apnsKeyPem: String = "",
    val apnsTopic: String = "com.mcnaveen.watchrelay.watchkitapp",
    val apnsSandbox: Boolean = true,
    val apnsToken: String = "",
    val apnsTokenEnv: String = "",
) {
    val activeAppsSummary: String
        get() = if (forwardAllApps) "all apps" else "${selectedPackages.size} selected app${if (selectedPackages.size == 1) "" else "s"}"

    val apnsReady: Boolean
        get() = apnsToken.isNotBlank() && apnsKeyId.isNotBlank() && apnsKeyPem.isNotBlank() && apnsTeamId.isNotBlank() && apnsTopic.isNotBlank()
}

data class RelayMessage(
    val id: String,
    val app: String,
    val title: String,
    val text: String,
    val timestamp: Long,
    val priority: Int = 3,
    val source: String = "test",
)

data class LogEntry(
    val id: Long = System.currentTimeMillis(),
    val timestamp: Long = System.currentTimeMillis(),
    val title: String,
    val message: String,
    val appLabel: String?,
    val ok: Boolean,
    val detail: String,
)

data class BridgeState(
    val running: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val advertising: Boolean = false,
    val watchConnected: Boolean = false,
    val watchName: String? = null,
    val error: String? = null,
)
