package com.mcnaveen.watchrelay.ui.screens

import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mcnaveen.watchrelay.AppContainer
import com.mcnaveen.watchrelay.data.AppSettings
import com.mcnaveen.watchrelay.ui.GITHUB_URL
import com.mcnaveen.watchrelay.ui.components.FilledField
import com.mcnaveen.watchrelay.ui.components.Gutter
import com.mcnaveen.watchrelay.ui.components.ListRow
import com.mcnaveen.watchrelay.ui.components.Note
import com.mcnaveen.watchrelay.ui.components.PageTitle
import com.mcnaveen.watchrelay.ui.components.SectionBreak
import com.mcnaveen.watchrelay.ui.components.TextAction
import com.mcnaveen.watchrelay.ui.components.ToggleRow
import com.mcnaveen.watchrelay.ui.components.alignTextEnd
import com.mcnaveen.watchrelay.ui.openUrl

@Composable
fun SettingsScreen(
    container: AppContainer,
    settings: AppSettings,
    onOpenGuide: () -> Unit,
) {
    val context = LocalContext.current
    val versionName = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp),
    ) {
        PageTitle("Settings")
        ToggleRow(
            title = "App name as title",
            detail = "The sender moves to the message text.",
            checked = settings.includeAppName,
            onCheckedChange = { value -> container.settingsRepository.update { it.copy(includeAppName = value) } },
        )
        ToggleRow(
            title = "Ongoing notifications",
            detail = "Music, navigation and active calls. Incoming calls are always sent.",
            checked = settings.forwardOngoing,
            onCheckedChange = { value -> container.settingsRepository.update { it.copy(forwardOngoing = value) } },
        )
        SectionBreak()
        ApplePushSection(container, settings)
        SectionBreak()
        ListRow(title = "Setup and help", onClick = onOpenGuide)
        ListRow(
            title = "GitHub",
            detail = "Source code, releases and issues.",
            onClick = { openUrl(context, GITHUB_URL) },
        )
        ListRow(title = "Version") { Note(versionName) }
    }
}

/** Most people never need this, so the fields stay closed until asked for. */
@Composable
private fun ApplePushSection(container: AppContainer, settings: AppSettings) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }

    val keyPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val resolver = context.contentResolver
                val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
                val text = resolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                if (text != null && text.contains("BEGIN PRIVATE KEY")) {
                    val keyIdFromName = Regex("AuthKey_([A-Z0-9]+)\\.p8").find(displayName ?: "")?.groupValues?.getOrNull(1)
                    container.settingsRepository.update {
                        it.copy(
                            apnsKeyPem = text.trim(),
                            apnsKeyId = keyIdFromName?.ifBlank { it.apnsKeyId } ?: it.apnsKeyId,
                        )
                    }
                    Toast.makeText(context, "APNs key imported", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "That file is not an APNs .p8 private key", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Couldn't read key: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    ListRow(
        title = "Apple Push",
        detail = "Reaches the watch while its app is closed. Needs an Apple Developer key.",
        onClick = { open = !open },
    ) {
        Note(
            when {
                settings.apnsReady -> "Ready"
                settings.apnsKeyPem.isBlank() -> "No key"
                settings.apnsKeyId.isBlank() || settings.apnsTeamId.isBlank() -> "Incomplete"
                else -> "Waiting for watch"
            },
        )
    }
    if (!open) return

    ListRow(title = "Key file (.p8)") {
        if (settings.apnsKeyPem.isNotBlank()) {
            TextAction(
                text = "Remove",
                onClick = { container.settingsRepository.update { it.copy(apnsKeyPem = "", apnsKeyId = "") } },
                color = MaterialTheme.colorScheme.error,
            )
        }
        TextAction(
            text = if (settings.apnsKeyPem.isBlank()) "Import" else "Replace",
            onClick = { keyPicker.launch(arrayOf("*/*")) },
            modifier = Modifier.alignTextEnd(),
        )
    }
    Column(
        modifier = Modifier.padding(horizontal = Gutter, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledField(
            value = settings.apnsKeyId,
            onValueChange = { value ->
                container.settingsRepository.update { it.copy(apnsKeyId = value.trim().uppercase()) }
            },
            label = "Key ID",
        )
        FilledField(
            value = settings.apnsTeamId,
            onValueChange = { value -> container.settingsRepository.update { it.copy(apnsTeamId = value.trim()) } },
            label = "Team ID",
        )
    }
    ToggleRow(
        title = "Sandbox",
        detail = "Keep on if you installed the watch app from Xcode.",
        checked = settings.apnsSandbox,
        onCheckedChange = { value -> container.settingsRepository.update { it.copy(apnsSandbox = value) } },
    )
}
