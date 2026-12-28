package com.mcnaveen.watchrelay.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.mcnaveen.watchrelay.data.AppSettings
import com.mcnaveen.watchrelay.data.BridgeStateRepository
import com.mcnaveen.watchrelay.data.LogEntry
import com.mcnaveen.watchrelay.data.LogRepository
import com.mcnaveen.watchrelay.data.RelayMessage
import com.mcnaveen.watchrelay.data.SettingsRepository
import com.mcnaveen.watchrelay.delivery.ApnsClient
import com.mcnaveen.watchrelay.delivery.Crypto
import com.mcnaveen.watchrelay.delivery.Pairing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import com.mcnaveen.watchrelay.delivery.Wire
import java.util.UUID

data class SendResult(val ok: Boolean, val detail: String)

/**
 * Owns the BLE peripheral side of the bridge. Android advertises a GATT service;
 * the WatchRelay watchOS app connects as BLE central and subscribes to indications
 * on [TX_UUID]. Notifications are encrypted (AES-GCM) and chunked across indications.
 *
 * All GATT state is mutated on the main thread. [send] may be called from any thread.
 */
class BridgeManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val logRepository: LogRepository,
    private val stateRepository: BridgeStateRepository,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var txCharacteristic: BluetoothGattCharacteristic? = null
    private var receiverRegistered = false

    @Volatile
    private var running = false

    @Volatile
    private var hasSubscriber = false

    private val links = LinkedHashMap<String, DeviceLink>()
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager

    /** Keeps the CPU awake long enough for the indication timeout to fire while the phone is locked. */
    private val bleWakeLock = powerManager
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchRelay:ble")
        ?.apply { setReferenceCounted(false) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val keyLock = Any()
    private var cachedCode: String? = null
    private var cachedKey: ByteArray? = null

    private class DeviceLink(
        val device: BluetoothDevice,
        val name: String,
        var mtu: Int = DEFAULT_MTU,
        var subscribed: Boolean = false,
        val queue: ArrayDeque<QueuedMessage> = ArrayDeque(),
        val writeReassembler: Wire.Reassembler = Wire.Reassembler(),
        var awaitingConfirm: Boolean = false,
        var generation: Int = 0,
        var timeout: Runnable? = null,
        /** Elapsed-realtime deadline while an unconfirmed indication is outstanding; 0 = responsive. */
        var stalledUntil: Long = 0L,
        /** A multi-frame alert was abandoned, so the watch may hold part of it. */
        var partialOnWatch: Boolean = false,
    ) {
        val stalled: Boolean get() = SystemClock.elapsedRealtime() < stalledUntil
        val maxChunkSize: Int get() = (mtu - 3).coerceAtLeast(20)
    }

    private class QueuedMessage(
        val record: DeliveryRecord,
        val frames: List<ByteArray>,
        var index: Int = 0,
    )

    private class DeliveryRecord(
        val message: RelayMessage,
        /** True once the outcome is logged or handed to APNs. */
        var settled: Boolean = false,
    )

    private val btStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            mainHandler.post {
                if (!running) return@post
                when (state) {
                    BluetoothAdapter.STATE_ON -> {
                        stateRepository.update { it.copy(bluetoothEnabled = true, error = null) }
                        openGatt()
                    }
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                        cleanupGatt()
                        stateRepository.update {
                            it.copy(
                                bluetoothEnabled = false,
                                advertising = false,
                                watchConnected = false,
                                watchName = null,
                                error = "Bluetooth is off — turn it on to connect to your watch",
                            )
                        }
                    }
                }
            }
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            mainHandler.post {
                if (!running) return@post
                stateRepository.update { it.copy(advertising = true, error = null) }
            }
        }

        override fun onStartFailure(errorCode: Int) {
            mainHandler.post {
                if (!running) return@post
                val message = when (errorCode) {
                    ADVERTISE_FAILED_DATA_TOO_LARGE -> "BLE advert too large for this phone"
                    ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "Phone is already advertising something else"
                    ADVERTISE_FAILED_ALREADY_STARTED -> null
                    ADVERTISE_FAILED_INTERNAL_ERROR -> "Bluetooth advertising failed — try toggling Bluetooth"
                    ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "This phone can't advertise over BLE"
                    else -> "Bluetooth advertising failed (code $errorCode)"
                }
                if (message != null) {
                    stateRepository.update { it.copy(advertising = false, error = message) }
                } else {
                    stateRepository.update { it.copy(advertising = true) }
                }
            }
        }
    }

    // ---------------------------------------------------------------- lifecycle

    fun start() {
        mainHandler.post {
            if (running) return@post
            if (!hasBluetoothPermissions()) {
                stateRepository.update {
                    it.copy(
                        running = false,
                        error = "Nearby devices permission is needed to talk to your watch",
                    )
                }
                return@post
            }
            val adapter = adapter
            if (adapter == null) {
                stateRepository.update {
                    it.copy(running = false, error = "This phone has no Bluetooth adapter")
                }
                return@post
            }
            running = true
            registerBtReceiver()
            stateRepository.update {
                it.copy(
                    running = true,
                    bluetoothEnabled = adapter.isEnabled,
                    advertising = false,
                    watchConnected = false,
                    watchName = null,
                    error = null,
                )
            }
            if (adapter.isEnabled) {
                openGatt()
            } else {
                stateRepository.update {
                    it.copy(error = "Bluetooth is off — turn it on to connect to your watch")
                }
            }
        }
    }

    fun stop() {
        mainHandler.post {
            if (!running && gattServer == null && !receiverRegistered) {
                stateRepository.update { BridgeStateSnapshot.initial(bluetoothEnabled = adapter?.isEnabled == true) }
                return@post
            }
            running = false
            cleanupGatt()
            unregisterBtReceiver()
            hasSubscriber = false
            stateRepository.update { BridgeStateSnapshot.initial(bluetoothEnabled = adapter?.isEnabled == true) }
        }
    }

    /** Restarts advertising/GATT without changing the "running" flag (used after permission grant). */
    fun refresh() {
        mainHandler.post {
            if (!running) return@post
            cleanupGatt()
            if (adapter?.isEnabled == true) openGatt()
        }
    }

    // ---------------------------------------------------------------- GATT setup

    private fun openGatt() {
        cleanupGatt()
        val adapter = adapter ?: return
        if (!adapter.isEnabled) return
        if (!hasBluetoothPermissions()) {
            stateRepository.update { it.copy(error = "Nearby devices permission is needed to talk to your watch") }
            return
        }
        try {
            val server = bluetoothManager?.openGattServer(context, serverCallback)
            if (server == null) {
                stateRepository.update { it.copy(error = "Couldn't open the Bluetooth GATT server") }
                return
            }
            gattServer = server
            val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            val tx = BluetoothGattCharacteristic(
                TX_UUID,
                BluetoothGattCharacteristic.PROPERTY_INDICATE,
                BluetoothGattCharacteristic.PERMISSION_READ,
            )
            tx.addDescriptor(
                BluetoothGattDescriptor(
                    CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
                ),
            )
            service.addCharacteristic(tx)
            val rx = BluetoothGattCharacteristic(
                RX_UUID,
                BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            )
            service.addCharacteristic(rx)
            txCharacteristic = tx
            if (!server.addService(service)) {
                stateRepository.update { it.copy(error = "Couldn't register the Bluetooth service") }
                cleanupGatt(keepError = true)
                return
            }
            stateRepository.update { it.copy(bluetoothEnabled = true, error = null) }
        } catch (e: SecurityException) {
            stateRepository.update { it.copy(error = "Bluetooth permission is missing") }
        } catch (e: Exception) {
            stateRepository.update { it.copy(error = e.message ?: "Bluetooth setup failed") }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertising() {
        val adapter = adapter ?: return
        if (!hasBluetoothPermissions() || !adapter.isEnabled) return
        if (!adapter.isMultipleAdvertisementSupported) {
            stateRepository.update { it.copy(advertising = false, error = "This phone doesn't support BLE peripheral advertising") }
            return
        }
        val adv = adapter.bluetoothLeAdvertiser
        if (adv == null) {
            stateRepository.update { it.copy(advertising = false, error = "BLE advertising is unavailable on this phone") }
            return
        }
        advertiser = adv
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()
        try {
            adv.startAdvertising(settings, data, advertiseCallback)
        } catch (e: SecurityException) {
            stateRepository.update { it.copy(advertising = false, error = "Bluetooth permission is missing") }
        } catch (e: Exception) {
            stateRepository.update { it.copy(advertising = false, error = e.message ?: "Couldn't start advertising") }
        }
    }

    private fun cleanupGatt(keepError: Boolean = false) {
        try {
            advertiser?.stopAdvertising(advertiseCallback)
        } catch (_: Exception) {
        }
        advertiser = null
        try {
            gattServer?.clearServices()
        } catch (_: Exception) {
        }
        try {
            gattServer?.close()
        } catch (_: Exception) {
        }
        gattServer = null
        txCharacteristic = null
        links.values.forEach { link ->
            cancelTimeout(link)
            link.queue.clear()
        }
        links.clear()
        hasSubscriber = false
        if (!keepError) {
            stateRepository.update {
                it.copy(advertising = false, watchConnected = false, watchName = null, error = null)
            }
        }
    }

    private fun registerBtReceiver() {
        if (receiverRegistered) return
        try {
            ContextCompat.registerReceiver(
                context,
                btStateReceiver,
                IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun unregisterBtReceiver() {
        if (!receiverRegistered) return
        try {
            context.unregisterReceiver(btStateReceiver)
        } catch (_: Exception) {
        }
        receiverRegistered = false
    }

    // ---------------------------------------------------------------- GATT callbacks

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            mainHandler.post {
                if (!running) return@post
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    startAdvertising()
                } else {
                    stateRepository.update { it.copy(error = "Bluetooth service registration failed ($status)") }
                }
            }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            mainHandler.post {
                if (!running) return@post
                val key = deviceKey(device)
                when (newState) {
                    BluetoothGatt.STATE_CONNECTED -> {
                        if (links[key] == null) {
                            links[key] = DeviceLink(device, safeDeviceName(device))
                        }
                        updateConnectionState()
                    }
                    BluetoothGatt.STATE_DISCONNECTED -> {
                        links.remove(key)?.let { link ->
                            cancelTimeout(link)
                            link.awaitingConfirm = false
                            failOrphaned(link.queue.map { it.record }, "Watch disconnected before delivery finished")
                            link.queue.clear()
                        }
                        updateConnectionState()
                    }
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            mainHandler.post {
                links[deviceKey(device)]?.mtu = mtu
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?,
        ) {
            mainHandler.post {
                if (descriptor.uuid == CCCD_UUID) {
                    val enable = value != null &&
                        (value.contentEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE) ||
                            value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE))
                    val link = links[deviceKey(device)] ?: DeviceLink(device, safeDeviceName(device)).also {
                        links[deviceKey(device)] = it
                    }
                    link.subscribed = enable
                    link.stalledUntil = 0L
                    if (responseNeeded) {
                        safeSendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset)
                    }
                    if (!enable) {
                        cancelTimeout(link)
                        link.awaitingConfirm = false
                    }
                    updateConnectionState()
                    if (enable) pump(link)
                } else if (responseNeeded) {
                    safeSendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset)
                }
            }
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            descriptor: BluetoothGattDescriptor,
        ) {
            mainHandler.post {
                val enabled = links[deviceKey(device)]?.subscribed == true
                val value = if (enabled) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                safeSendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic,
        ) {
            mainHandler.post {
                if (characteristic.uuid == TX_UUID) {
                    safeSendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, ByteArray(0))
                } else {
                    safeSendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset)
                }
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?,
        ) {
            mainHandler.post {
                if (characteristic.uuid != RX_UUID) {
                    if (responseNeeded) {
                        safeSendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset)
                    }
                    return@post
                }
                val link = links[deviceKey(device)] ?: DeviceLink(device, safeDeviceName(device)).also {
                    links[deviceKey(device)] = it
                }
                if (preparedWrite) {
                    if (responseNeeded) safeSendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset)
                    return@post
                }
                val chunk = value
                if (chunk == null) {
                    if (responseNeeded) safeSendResponse(device, requestId, BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH, offset)
                    return@post
                }
                if (offset == 0) {
                    // Each write is one framed chunk; a long message starts on offset 0.
                    if (responseNeeded) safeSendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset)
                    handleWatchWrite(link, chunk)
                } else if (responseNeeded) {
                    safeSendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset)
                }
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            mainHandler.post {
                val link = links[deviceKey(device)] ?: return@post
                if (!link.awaitingConfirm) {
                    // Late answer to an indication that already timed out: the watch is awake again.
                    link.stalledUntil = 0L
                    return@post
                }
                cancelTimeout(link)
                link.awaitingConfirm = false
                val current = link.queue.firstOrNull() ?: return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    abandonQueue(link, "Watch rejected a Bluetooth packet (status $status)")
                    return@post
                }
                if (current.index >= current.frames.lastIndex) {
                    link.queue.removeFirst()
                    completeRecord(current.record, link, current.frames.size)
                    pump(link)
                } else {
                    current.index++
                    pump(link)
                }
            }
        }
    }

    private fun pump(link: DeviceLink) {
        if (!link.subscribed || link.awaitingConfirm) return
        val current = link.queue.firstOrNull() ?: return
        val tx = txCharacteristic ?: return
        val server = gattServer ?: return
        val frame = current.frames[current.index]
        val gen = ++link.generation
        link.awaitingConfirm = true
        bleWakeLock?.acquire(INDICATION_TIMEOUT_MS + 1000L)
        val sent: Boolean = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                server.notifyCharacteristicChanged(link.device, tx, true, frame)
                true
            } else {
                @Suppress("DEPRECATION")
                run {
                    tx.value = frame
                    server.notifyCharacteristicChanged(link.device, tx, true)
                }
            }
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
        if (!sent) {
            link.awaitingConfirm = false
            abandonQueue(link, "Couldn't send over Bluetooth — watch may have gone out of range")
            return
        }
        val timeout = Runnable {
            if (link.awaitingConfirm && link.generation == gen) {
                link.awaitingConfirm = false
                // Until the watch answers or drops, new alerts skip this link. Sending now would
                // also let the late answer be mistaken for the next alert's confirmation.
                link.stalledUntil = SystemClock.elapsedRealtime() + STALL_MS
                abandonQueue(link, "No confirmation from watch — delivery timed out")
            }
        }
        link.timeout = timeout
        mainHandler.postDelayed(timeout, INDICATION_TIMEOUT_MS)
    }

    /** Gives up on everything queued for [link] and moves it to the fallback route. */
    private fun abandonQueue(link: DeviceLink, reason: String) {
        if (link.queue.firstOrNull()?.let { it.frames.size > 1 } == true) link.partialOnWatch = true
        val records = link.queue.map { it.record }
        link.queue.clear()
        failOrphaned(records, reason, excluding = link)
    }

    private fun cancelTimeout(link: DeviceLink) {
        link.timeout?.let { mainHandler.removeCallbacks(it) }
        link.timeout = null
    }

    private fun safeSendResponse(
        device: BluetoothDevice,
        requestId: Int,
        status: Int,
        offset: Int,
        value: ByteArray? = null,
    ) {
        try {
            gattServer?.sendResponse(device, requestId, status, offset, value)
        } catch (_: Exception) {
        }
    }

    private fun updateConnectionState() {
        val active = links.values.filter { it.subscribed }
        hasSubscriber = active.isNotEmpty()
        val primary = active.lastOrNull()
        stateRepository.update {
            it.copy(watchConnected = active.isNotEmpty(), watchName = primary?.name)
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice): String = try {
        val name = device.name
        if (!name.isNullOrBlank()) name else "Apple Watch"
    } catch (_: SecurityException) {
        "Apple Watch"
    }

    private fun deviceKey(device: BluetoothDevice): String = try {
        device.address ?: device.toString()
    } catch (_: SecurityException) {
        device.toString()
    }

    /** Watch -> phone encrypted control messages on RX (currently: APNs device token). */
    private fun handleWatchWrite(link: DeviceLink, chunk: ByteArray) {
        val complete = link.writeReassembler.accept(chunk) ?: return
        val settings = settingsRepository.settings.value
        val key = keyFor(settings) ?: return
        val plain = Crypto.open(complete, key) ?: return
        val json = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull() ?: return
        when (json.optString("type")) {
            "apns_token" -> {
                val token = json.optString("token").trim().lowercase()
                if (!Regex("^[0-9a-f]{64,200}$").matches(token)) return
                val env = json.optString("env").trim().lowercase()
                settingsRepository.update {
                    it.copy(
                        apnsToken = token,
                        apnsTokenEnv = env,
                        apnsSandbox = if (env == "production") false else if (env == "sandbox") true else it.apnsSandbox,
                    )
                }
                logRepository.add(
                    LogEntry(
                        timestamp = System.currentTimeMillis(),
                        title = "Apple Push",
                        message = "Watch push token registered",
                        appLabel = null,
                        ok = true,
                        detail = "Received over Bluetooth (${env.ifBlank { "sandbox" }}). Background alerts now use APNs when the watch app is closed.",
                    ),
                )
            }
            "apns_cleared" -> {
                settingsRepository.update { it.copy(apnsToken = "", apnsTokenEnv = "") }
            }
        }
    }

    // ---------------------------------------------------------------- sending

    /** Queues [message] for every subscribed watch. Safe to call from any thread. */
    fun send(message: RelayMessage, logFailureOnNoWatch: Boolean = true): SendResult {
        val settings = settingsRepository.settings.value
        if (!running) {
            return fail(message, logFailureOnNoWatch, "Bridge is off — turn it on first")
        }
        if (!hasSubscriber) {
            // Fallback: the watch app is closed/backgrounded and not reachable over BLE.
            // If APNs is configured, send a real remote push straight to Apple.
            if (settings.apnsReady) {
                sendViaPush(settings, message)
                return SendResult(true, "Sending via Apple Push (APNs) — watch app can stay closed")
            }
            return fail(
                message,
                logFailureOnNoWatch,
                "No watch connected — open the WatchRelay app, or import an APNs key in Settings for background push",
                alwaysLog = true,
            )
        }
        val key = keyFor(settings)
            ?: return fail(message, logFailureOnNoWatch, "Pairing code is missing — open Settings to create one", alwaysLog = true)
        val sealed = try {
            Crypto.seal(Wire.encodeMessage(message), key)
        } catch (e: Exception) {
            return fail(message, logFailureOnNoWatch, "Couldn't encrypt notification: ${e.message ?: "unknown error"}", alwaysLog = true)
        }
        val watchName = stateRepository.state.value.watchName ?: "Apple Watch"
        mainHandler.post { enqueue(sealed, message, logFailureOnNoWatch) }
        return SendResult(true, "Handed to Bluetooth for $watchName")
    }

    private fun enqueue(sealed: ByteArray, message: RelayMessage, logFailureOnNoWatch: Boolean) {
        val subscribed = links.values.filter { it.subscribed }
        val targets = subscribed.filter { !it.stalled }
        if (targets.isEmpty()) {
            val reason = if (subscribed.isEmpty()) {
                "Watch disconnected before the notification could be sent"
            } else {
                "Watch is asleep"
            }
            val settings = settingsRepository.settings.value
            if (settings.apnsReady) {
                sendViaPush(settings, message, reason)
            } else {
                fail(message, logFailureOnNoWatch, reason, alwaysLog = true)
            }
            return
        }
        val record = DeliveryRecord(message)
        targets.forEach { link ->
            if (link.queue.size >= MAX_QUEUE_PER_WATCH) {
                // Drop the oldest pending message rather than growing without bound during bursts.
                // Keep an in-flight head: its confirmation would be credited to the next message.
                val dropped = link.queue.removeAt(if (link.awaitingConfirm) 1 else 0)
                failOrphaned(listOf(dropped.record), "Dropped — more than $MAX_QUEUE_PER_WATCH notifications were waiting for the watch")
            }
            var frames = Wire.frame(sealed, link.maxChunkSize)
            if (link.partialOnWatch) {
                link.partialOnWatch = false
                frames = listOf(Wire.flushFrame()) + frames
            }
            link.queue.addLast(QueuedMessage(record, frames))
        }
        // Pump after queuing everywhere, so one failing link sees that another still has the alert.
        targets.forEach { pump(it) }
    }

    private fun keyFor(settings: AppSettings): ByteArray? {
        val normalized = Pairing.normalize(settings.pairingCode)
        if (normalized.length != Pairing.CODE_LENGTH) return null
        synchronized(keyLock) {
            val cached = cachedKey
            if (cachedCode == normalized && cached != null) return cached
            return try {
                Crypto.deriveKey(normalized).also {
                    cachedCode = normalized
                    cachedKey = it
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun completeRecord(record: DeliveryRecord, link: DeviceLink, packets: Int) {
        if (record.settled) return
        record.settled = true
        log(
            record.message,
            ok = true,
            detail = "Delivered to ${link.name} over Bluetooth LE · encrypted · $packets packet${if (packets == 1) "" else "s"}",
        )
    }

    /** Sends [message] through APNs and logs the result, with the Bluetooth failure that led here. */
    private fun sendViaPush(settings: AppSettings, message: RelayMessage, bleFailure: String? = null) {
        val wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchRelay:push")
        wakeLock?.acquire(PUSH_WAKE_MS)
        scope.launch {
            try {
                val result = ApnsClient.send(settings, message)
                val detail = if (bleFailure == null) result.detail else "$bleFailure · ${result.detail}"
                log(message, result.ok, detail)
            } finally {
                // The timeout can release the lock at any moment; a second release throws.
                runCatching { wakeLock?.release() }
            }
        }
    }

    private fun log(message: RelayMessage, ok: Boolean, detail: String) {
        val isTest = message.source == "test"
        logRepository.add(
            LogEntry(
                timestamp = System.currentTimeMillis(),
                title = if (isTest) "WatchRelay" else message.title,
                message = message.text,
                appLabel = if (isTest) null else message.app,
                ok = ok,
                detail = detail,
            ),
        )
    }

    /**
     * Settles every record that no remaining link is still trying to deliver: retried once
     * through APNs when it is configured, otherwise logged as a failure.
     */
    private fun failOrphaned(records: List<DeliveryRecord>, detail: String, excluding: DeviceLink? = null) {
        val settings = settingsRepository.settings.value
        records.distinct().forEach { record ->
            if (record.settled) return@forEach
            val stillQueuedElsewhere = links.values.any { link ->
                link !== excluding && link.queue.any { it.record === record }
            }
            if (stillQueuedElsewhere) return@forEach
            record.settled = true
            if (settings.apnsReady) {
                sendViaPush(settings, record.message, detail)
            } else {
                log(record.message, ok = false, detail = detail)
            }
        }
    }

    private fun fail(
        message: RelayMessage,
        log: Boolean,
        detail: String,
        alwaysLog: Boolean = false,
    ): SendResult {
        if (log || alwaysLog) log(message, ok = false, detail = detail)
        return SendResult(false, detail)
    }

    // ---------------------------------------------------------------- permissions

    private fun hasBluetoothPermissions(): Boolean {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.BLUETOOTH, Manifest.permission.BLUETOOTH_ADMIN)
        }
        return required.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    }

    companion object {
        /** 128-bit UUIDs derived from ASCII "watchrelay". */
        val SERVICE_UUID: UUID = UUID.fromString("77617463-6872-656c-6179-000000000001")
        val TX_UUID: UUID = UUID.fromString("77617463-6872-656c-6179-000000000002")
        val RX_UUID: UUID = UUID.fromString("77617463-6872-656c-6179-000000000003")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        const val DEFAULT_MTU = 23
        const val MAX_QUEUE_PER_WATCH = 24
        const val INDICATION_TIMEOUT_MS = 4000L

        /** Just over the 30 s ATT transaction timeout, after which the stack drops a silent peer. */
        const val STALL_MS = 35_000L
        const val PUSH_WAKE_MS = 60_000L

        fun requiredRuntimePermissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

        fun hasAllRuntimePermissions(context: Context): Boolean =
            requiredRuntimePermissions().all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
    }
}

/** Small helper to build the initial/stopped bridge state. */
object BridgeStateSnapshot {
    fun initial(bluetoothEnabled: Boolean) = com.mcnaveen.watchrelay.data.BridgeState(
        running = false,
        bluetoothEnabled = bluetoothEnabled,
        advertising = false,
        watchConnected = false,
        watchName = null,
        error = null,
    )
}
