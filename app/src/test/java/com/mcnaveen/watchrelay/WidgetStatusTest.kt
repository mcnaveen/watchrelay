package com.mcnaveen.watchrelay

import com.mcnaveen.watchrelay.data.BridgeState
import com.mcnaveen.watchrelay.widget.widgetStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetStatusTest {
    private val connected = BridgeState(running = true, bluetoothEnabled = true, watchConnected = true, watchName = "My Watch")

    @Test
    fun connectedShowsWatchName() {
        val status = widgetStatus(enabled = true, hasPermission = true, bridge = connected)
        assertEquals("Connected", status.title)
        assertEquals("My Watch", status.detail)
        assertTrue(status.on && status.connected)
    }

    @Test
    fun offWinsOverStaleConnection() {
        val status = widgetStatus(enabled = false, hasPermission = true, bridge = connected)
        assertEquals("Off", status.title)
        assertFalse(status.on || status.connected)
    }

    @Test
    fun problemsAreNamed() {
        fun title(permission: Boolean, bridge: BridgeState) = widgetStatus(true, permission, bridge).title
        assertEquals("Permission needed", title(false, BridgeState()))
        assertEquals("Bluetooth is off", title(true, BridgeState(running = true, error = "x")))
        assertEquals("Not working", title(true, BridgeState(running = true, bluetoothEnabled = true, error = "x")))
        assertEquals("Looking for watch", title(true, BridgeState(running = true, bluetoothEnabled = true)))
    }
}
