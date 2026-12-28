package com.mcnaveen.watchrelay.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mcnaveen.watchrelay.ui.components.Gutter
import com.mcnaveen.watchrelay.ui.components.Note
import com.mcnaveen.watchrelay.ui.components.PageTitle
import com.mcnaveen.watchrelay.ui.components.SectionBreak
import com.mcnaveen.watchrelay.ui.components.SectionTitle
import com.mcnaveen.watchrelay.ui.components.TextAction

private val steps = listOf(
    "On the watch, open Settings, Privacy & Security, and turn on Developer Mode.",
    "Connect the paired iPhone to a Mac with a cable. Open watchos/WatchRelay.xcodeproj in Xcode.",
    "Under Signing & Capabilities, choose your Apple ID team.",
    "Select your watch as the destination and press Run.",
    "Open WatchRelay on the watch and enter the pairing code from Home.",
)

private val answers = listOf(
    "Notifications stop when I lower my wrist" to
        "watchOS pauses Bluetooth apps in the background. Keep WatchRelay on screen, or set up Apple Push.",
    "The watch does not find this phone" to
        "Check that Bluetooth is on for both. Turn the switch on Home off and on, then tap Reconnect on the watch.",
    "The watch app stopped after a week" to
        "Apps signed with a free Apple ID expire after 7 days. Press Run in Xcode again.",
    "Does the iPhone have to be near?" to
        "No. The watch connects directly to this phone.",
    "Who can read my notifications?" to
        "Only a device that has the pairing code. Change the code if you shared it.",
)

@Composable
fun GuideScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp),
    ) {
        TextAction("Back", onClick = onBack, modifier = Modifier.padding(start = Gutter - 12.dp, top = 8.dp))
        PageTitle("Set up your watch", modifier = Modifier.padding(top = 0.dp))
        steps.forEachIndexed { index, step ->
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp)) {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.width(28.dp),
                )
                Text(step, style = MaterialTheme.typography.bodyLarge)
            }
        }
        SectionBreak()
        SectionTitle("Help")
        answers.forEach { (question, answer) ->
            Column(modifier = Modifier.padding(horizontal = Gutter, vertical = 10.dp)) {
                Text(question, style = MaterialTheme.typography.bodyLarge)
                Note(answer)
            }
        }
    }
}
