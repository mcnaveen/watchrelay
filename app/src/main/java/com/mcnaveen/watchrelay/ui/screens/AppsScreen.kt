package com.mcnaveen.watchrelay.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.mcnaveen.watchrelay.AppContainer
import com.mcnaveen.watchrelay.data.AppSettings
import com.mcnaveen.watchrelay.ui.components.FilledField
import com.mcnaveen.watchrelay.ui.components.Gutter
import com.mcnaveen.watchrelay.ui.components.Note
import com.mcnaveen.watchrelay.ui.components.PageTitle
import com.mcnaveen.watchrelay.ui.components.TextAction
import com.mcnaveen.watchrelay.ui.components.ToggleRow

data class InstalledApp(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
)

/** [apps] is null until the first load finishes. */
@Composable
fun AppsScreen(
    container: AppContainer,
    settings: AppSettings,
    apps: List<InstalledApp>?,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val q = query.trim()
    val filtered = remember(apps, q) {
        apps.orEmpty().filter {
            it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
        }
    }

    fun setForwarded(packageName: String, forward: Boolean) {
        container.settingsRepository.update { s ->
            // Unticking one app while everything is mirrored starts a custom list with the rest kept.
            val current = if (s.forwardAllApps) {
                s.selectedPackages + apps.orEmpty().map { it.packageName }
            } else {
                s.selectedPackages
            }
            s.copy(
                forwardAllApps = false,
                selectedPackages = if (forward) current + packageName else current - packageName,
            )
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item { PageTitle("Apps") }
        item {
            ToggleRow(
                title = "All apps",
                detail = if (settings.forwardAllApps) {
                    "Includes apps you install later."
                } else {
                    "${settings.selectedPackages.size} selected"
                },
                checked = settings.forwardAllApps,
                onCheckedChange = { all -> container.settingsRepository.update { it.copy(forwardAllApps = all) } },
            )
        }
        item {
            FilledField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search",
                modifier = Modifier.padding(horizontal = Gutter, vertical = 12.dp),
                trailing = if (query.isEmpty()) {
                    null
                } else {
                    { TextAction("Clear", onClick = { query = "" }, modifier = Modifier.padding(end = 4.dp)) }
                },
            )
        }
        if (apps != null && filtered.isEmpty()) {
            item { Note("No match", modifier = Modifier.padding(horizontal = Gutter, vertical = 12.dp)) }
        }
        items(filtered, key = { it.packageName }) { app ->
            AppRow(
                app = app,
                checked = settings.forwardAllApps || app.packageName in settings.selectedPackages,
                onCheckedChange = { setForwarded(app.packageName, it) },
            )
        }
    }
}

@Composable
private fun AppRow(app: InstalledApp, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .heightIn(min = 56.dp)
            .padding(horizontal = Gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (app.icon != null) {
            Image(bitmap = app.icon, contentDescription = null, modifier = Modifier.size(32.dp))
        } else {
            Spacer(Modifier.size(32.dp))
        }
        Spacer(Modifier.width(16.dp))
        Text(
            text = app.label,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(16.dp))
        Checkbox(checked = checked, onCheckedChange = null)
    }
}

@Suppress("DEPRECATION")
fun loadInstalledApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = try {
        pm.queryIntentActivities(intent, 0)
    } catch (_: Exception) {
        emptyList()
    }
    val seen = HashSet<String>()
    return resolved.mapNotNull { ri ->
        val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
        if (pkg == context.packageName || !seen.add(pkg)) return@mapNotNull null
        val label = try {
            ri.loadLabel(pm).toString().ifBlank { pkg }
        } catch (_: Exception) {
            pkg
        }
        val icon = try {
            pm.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap()
        } catch (_: Exception) {
            null
        }
        InstalledApp(packageName = pkg, label = label, icon = icon)
    }.sortedBy { it.label.lowercase() }
}
