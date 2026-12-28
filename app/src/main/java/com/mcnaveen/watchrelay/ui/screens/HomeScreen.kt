package com.mcnaveen.watchrelay.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mcnaveen.watchrelay.AppContainer
import com.mcnaveen.watchrelay.data.AppSettings
import com.mcnaveen.watchrelay.data.BridgeState
import com.mcnaveen.watchrelay.data.LogEntry
import com.mcnaveen.watchrelay.data.RelayMessage
import com.mcnaveen.watchrelay.delivery.Pairing
import com.mcnaveen.watchrelay.ui.components.ConfirmDialog
import com.mcnaveen.watchrelay.ui.components.FilledField
import com.mcnaveen.watchrelay.ui.components.Gutter
import com.mcnaveen.watchrelay.ui.components.InkSwitch
import com.mcnaveen.watchrelay.ui.components.LinkFigure
import com.mcnaveen.watchrelay.ui.components.ListRow
import com.mcnaveen.watchrelay.ui.components.Note
import com.mcnaveen.watchrelay.ui.components.PrimaryButton
import com.mcnaveen.watchrelay.ui.components.SectionBreak
import com.mcnaveen.watchrelay.ui.components.SectionTitle
import com.mcnaveen.watchrelay.ui.components.TextAction
import com.mcnaveen.watchrelay.ui.components.alignTextEnd
import com.mcnaveen.watchrelay.ui.copyToClipboard
import com.mcnaveen.watchrelay.ui.openNotificationAccessSettings
import com.mcnaveen.watchrelay.ui.requestIgnoreBatteryOptimizations
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val DefaultTestText = "Hello from my phone"

private class Status(
    val title: String,
    val detail: String? = null,
    val actionLabel: String? = null,
    val onAction: () -> Unit = {},
)

@Composable
fun HomeScreen(
    container: AppContainer,
    settings: AppSettings,
    bridgeState: BridgeState,
    entries: List<LogEntry>,
    hasNotificationAccess: Boolean,
    hasBluetoothPermission: Boolean,
    ignoringBattery: Boolean,
    onToggleBridge: (Boolean) -> Unit,
    onGrantBluetooth: () -> Unit,
    onTurnOnBluetooth: () -> Unit,
) {
    val context = LocalContext.current
    val connected = settings.bridgeEnabled && hasBluetoothPermission && bridgeState.watchConnected

    val status = when {
        !settings.bridgeEnabled -> Status("Off", "Turn on to send notifications to your watch.")
        !hasBluetoothPermission -> Status(
            "Permission needed",
            "Android must let WatchRelay use nearby devices.",
            "Allow",
            onGrantBluetooth,
        )
        bridgeState.running && !bridgeState.bluetoothEnabled ->
            Status("Bluetooth is off", actionLabel = "Turn on Bluetooth", onAction = onTurnOnBluetooth)
        connected -> Status("Connected", bridgeState.watchName ?: "Apple Watch")
        bridgeState.error != null -> Status("Not working", bridgeState.error)
        else -> Status("Looking for watch", "Open WatchRelay on your watch.")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item {
            LinkFigure(
                enabled = settings.bridgeEnabled,
                connected = connected,
                deliveryId = entries.firstOrNull()?.takeIf { it.ok }?.id,
                modifier = Modifier.padding(start = Gutter, end = Gutter, top = 32.dp, bottom = 28.dp),
            )
        }
        item { StatusBlock(status, settings.bridgeEnabled, onToggleBridge) }

        // Listed only while missing. Once allowed there is nothing to say.
        if (!hasNotificationAccess) {
            item {
                ListRow(
                    title = "Notification access",
                    detail = "Lets WatchRelay read notifications and send them to your watch.",
                ) {
                    TextAction("Allow", modifier = Modifier.alignTextEnd(), onClick = { openNotificationAccessSettings(context) })
                }
            }
        }
        if (!ignoringBattery) {
            item {
                ListRow(
                    title = "Background use",
                    detail = "Stops Android from closing the link to save battery.",
                ) {
                    TextAction("Allow", modifier = Modifier.alignTextEnd(), onClick = { requestIgnoreBatteryOptimizations(context) })
                }
            }
        }

        item { SectionBreak() }
        item { PairingBlock(container, settings) }
        item { SectionBreak() }
        item { TestField(container) }

        if (entries.isNotEmpty()) {
            item { SectionBreak() }
            item {
                SectionTitle("Recent") {
                    TextAction("Clear", onClick = { container.logRepository.clear() })
                }
            }
            items(entries) { LogRow(it) }
        }
    }
}

@Composable
private fun StatusBlock(status: Status, bridgeEnabled: Boolean, onToggleBridge: (Boolean) -> Unit) {
    Column(modifier = Modifier.padding(horizontal = Gutter)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = status.title,
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            Spacer(Modifier.width(16.dp))
            InkSwitch(
                checked = bridgeEnabled,
                onCheckedChange = onToggleBridge,
                modifier = Modifier.semantics { contentDescription = "Send notifications to watch" },
            )
        }
        status.detail?.let { Note(it, modifier = Modifier.padding(top = 2.dp)) }
        status.actionLabel?.let {
            Spacer(Modifier.height(16.dp))
            PrimaryButton(text = it, onClick = status.onAction)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PairingBlock(container: AppContainer, settings: AppSettings) {
    val context = LocalContext.current
    var confirming by remember { mutableStateOf(false) }
    val code = Pairing.format(settings.pairingCode)

    Row(
        modifier = Modifier.padding(start = Gutter, end = Gutter - 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Note("Pairing code")
            Text(code, style = MaterialTheme.typography.headlineLarge, maxLines = 1)
        }
        TextAction("Copy", onClick = { copyToClipboard(context, "Pairing code", code) })
        TextAction("Change", onClick = { confirming = true })
    }

    if (confirming) {
        ConfirmDialog(
            title = "Change the pairing code?",
            text = "Your watch disconnects until you enter the new code on it.",
            confirmLabel = "Change code",
            onConfirm = {
                container.settingsRepository.update { it.copy(pairingCode = Pairing.generateCode()) }
                confirming = false
            },
            onDismiss = { confirming = false },
        )
    }
}

/** The outcome is not shown here: it appears in the log below and as motion in the figure above. */
@Composable
private fun TestField(container: AppContainer) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var text by rememberSaveable { mutableStateOf("") }

    fun send() {
        focus.clearFocus()
        val message = RelayMessage(
            id = UUID.randomUUID().toString(),
            app = "WatchRelay",
            title = "WatchRelay",
            text = text.trim().ifBlank { DefaultTestText },
            timestamp = System.currentTimeMillis(),
        )
        scope.launch(Dispatchers.Default) {
            container.bridgeManager.send(message, logFailureOnNoWatch = true)
        }
    }

    Column(modifier = Modifier.padding(horizontal = Gutter)) {
        Text(
            text = "Send a test",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .padding(top = 4.dp, bottom = 12.dp)
                .semantics { heading() },
        )
        FilledField(
            value = text,
            onValueChange = { if (it.length <= 300) text = it },
            placeholder = DefaultTestText,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            trailing = { TextAction("Send", onClick = { send() }, modifier = Modifier.padding(end = 4.dp)) },
        )
    }
}

@Composable
private fun LogRow(entry: LogEntry) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Gutter, vertical = 10.dp),
    ) {
        Row {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(16.dp))
            Note(formatTime(entry.timestamp))
        }
        if (entry.message.isNotBlank()) {
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodyLarge,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // Success needs no caption. The text after the dash is advice that the status block already gives.
        if (!entry.ok) {
            Text(
                text = entry.detail.substringBefore(" — "),
                style = MaterialTheme.typography.bodyLarge,
                color = cs.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val dateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.getDefault())

private fun formatTime(timestamp: Long): String {
    val zone = ZoneId.systemDefault()
    val dt = Instant.ofEpochMilli(timestamp).atZone(zone)
    return dt.format(if (dt.toLocalDate() == LocalDate.now(zone)) timeFormatter else dateTimeFormatter)
}
