import Foundation
import CoreBluetooth
import WatchKit
import UserNotifications
import CryptoKit

enum LinkStatus: Equatable {
    case noCode
    case bluetoothOff
    case unauthorized
    case unsupported
    case idle
    case searching
    case connecting
    case connected
    case error(String)

    var label: String {
        switch self {
        case .noCode: return "Add pairing code"
        case .bluetoothOff: return "Bluetooth is off"
        case .unauthorized: return "Bluetooth not allowed"
        case .unsupported: return "Bluetooth unsupported"
        case .idle: return "Not connected"
        case .searching: return "Searching for phone…"
        case .connecting: return "Connecting…"
        case .connected: return "Connected to Android"
        case .error(let message): return message
        }
    }

    var isConnected: Bool {
        if case .connected = self { return true }
        return false
    }
}

/// BLE central side of the native bridge. Scans for the Android phone's GATT
/// service, subscribes to indications on the TX characteristic, reassembles and
/// decrypts each alert, then shows it on the watch with a haptic + notification.
final class WatchLinkModel: NSObject, ObservableObject {
    // Must match BridgeManager.kt on Android.
    static let shared = WatchLinkModel()
    static let serviceUUID = CBUUID(string: "77617463-6872-656c-6179-000000000001")
    static let txUUID = CBUUID(string: "77617463-6872-656c-6179-000000000002")
    static let rxUUID = CBUUID(string: "77617463-6872-656c-6179-000000000003")

    private static let codeDefaultsKey = "watchrelay.pairing_code"
    private static let historyDefaultsKey = "watchrelay.history"
    private static let maxHistory = 30

    @Published private(set) var status: LinkStatus = .idle
    @Published private(set) var pairingCode: String = ""
    @Published private(set) var items: [RelayPayload] = []
    @Published private(set) var apnsToken: String = UserDefaults.standard.string(forKey: "watchrelay.apns_token") ?? ""
    @Published private(set) var apnsRegistrationError: String?

    private var central: CBCentralManager?
    private var peripheral: CBPeripheral?
    /// Dropped phone with an open-ended connect request. Core Bluetooth holds this
    /// request without a timer, so it does not depend on the app being on screen.
    private var pendingReconnect: CBPeripheral?
    private var txCharacteristic: CBCharacteristic?
    private var rxCharacteristic: CBCharacteristic?
    private var pendingWrites: [Data] = []
    private var writing = false
    private var reassembler = RelayProtocol.Reassembler()
    private var key: SymmetricKey?
    private var wantsScanning = false
    private var rescanWork: DispatchWorkItem?
    private var connectTimeout: DispatchWorkItem?

    override init() {
        super.init()
        pairingCode = UserDefaults.standard.string(forKey: Self.codeDefaultsKey) ?? ""
        items = Self.loadHistory()
        central = CBCentralManager(delegate: self, queue: .main)
    }

    var hasValidCode: Bool {
        Pairing.normalize(pairingCode).count == Pairing.codeLength
    }

    // MARK: - Lifecycle

    /// Called when the app becomes active. Re-derives the key if needed and starts scanning.
    func activate() {
        guard hasValidCode else {
            status = .noCode
            return
        }
        ensureKey()
        guard let central else { return }
        switch central.state {
        case .poweredOn:
            if peripheral == nil || !status.isConnected {
                startScanning()
            }
        case .poweredOff:
            status = .bluetoothOff
        case .unauthorized:
            status = .unauthorized
        case .unsupported:
            status = .unsupported
        default:
            break
        }
    }

    func requestNotificationPermission() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    /// Saves a new pairing code (normalized), clears the cached key, and reconnects.
    @discardableResult
    func setPairingCode(_ raw: String) -> Bool {
        let normalized = Pairing.normalize(raw)
        guard normalized.count == Pairing.codeLength else { return false }
        pairingCode = normalized
        UserDefaults.standard.set(normalized, forKey: Self.codeDefaultsKey)
        key = nil
        ensureKey()
        reconnect()
        return true
    }

    func reconnect() {
        rescanWork?.cancel()
        rescanWork = nil
        connectTimeout?.cancel()
        connectTimeout = nil
        if let central, let peripheral {
            central.cancelPeripheralConnection(peripheral)
        }
        cancelPendingReconnect()
        cleanupConnection()
        if hasValidCode {
            startScanning()
        } else {
            status = .noCode
        }
    }

    func clearHistory() {
        items = []
        UserDefaults.standard.removeObject(forKey: Self.historyDefaultsKey)
    }

    // MARK: - Key handling

    private func ensureKey() {
        guard let derived = Pairing.deriveKey(pairingCode) else {
            key = nil
            return
        }
        key = derived
    }

    // MARK: - Scanning / connecting

    private func startScanning() {
        guard let central, central.state == .poweredOn else { return }
        if peripheral != nil { return }
        wantsScanning = true
        rescanWork?.cancel()
        rescanWork = nil
        if !central.isScanning {
            central.scanForPeripherals(
                withServices: [Self.serviceUUID],
                options: [CBCentralManagerScanOptionAllowDuplicatesKey: false]
            )
        }
        status = .searching
        scheduleRescanRetry()
    }

    private func scheduleRescanRetry() {
        rescanWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            guard let self, self.wantsScanning, self.peripheral == nil else { return }
            self.startScanning()
        }
        rescanWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 5, execute: work)
    }

    private func cancelPendingReconnect() {
        guard let pending = pendingReconnect else { return }
        pendingReconnect = nil
        central?.cancelPeripheralConnection(pending)
    }

    /// Core Bluetooth invalidates every peripheral when the radio goes away.
    private func dropInvalidatedPeripherals() {
        connectTimeout?.cancel()
        connectTimeout = nil
        pendingReconnect = nil
        cleanupConnection()
    }

    private func cleanupConnection() {
        if let central {
            central.stopScan()
        }
        peripheral?.delegate = nil
        peripheral = nil
        txCharacteristic = nil
        rxCharacteristic = nil
        pendingWrites = []
        writing = false
        reassembler.reset()
        if hasValidCode {
            status = .idle
        }
    }

    private func scheduleReconnect(after delay: TimeInterval = 2) {
        guard hasValidCode else { return }
        rescanWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            guard let self, self.peripheral == nil else { return }
            self.startScanning()
        }
        rescanWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
    }

    // MARK: - Receiving

    private func handleChunk(_ data: Data) {
        guard let complete = reassembler.accept(data) else { return }
        guard let key else { return }
        guard let payload = RelayProtocol.decode(sealed: complete, key: key) else {
            // Wrong pairing code or corrupted frame: ignore silently.
            return
        }
        deliver(payload)
    }

    private func deliver(_ payload: RelayPayload) {
        store(payload)
        WKInterfaceDevice.current().play(.notification)
        postLocalNotification(for: payload)
    }

    /// Stores without local haptic/notification (used for pushes already shown by watchOS).
    private func store(_ payload: RelayPayload) {
        var updated = items.filter { $0.id != payload.id }
        updated.insert(payload, at: 0)
        if updated.count > Self.maxHistory {
            updated = Array(updated.prefix(Self.maxHistory))
        }
        items = updated
        saveHistory()
    }

    // MARK: - Remote push (APNs fallback when the watch app is closed)

    func setApnsToken(_ hex: String) {
        let token = hex.lowercased()
        guard !token.isEmpty, token != apnsToken else { return }
        apnsToken = token
        apnsRegistrationError = nil
        UserDefaults.standard.set(token, forKey: "watchrelay.apns_token")
        sendApnsTokenIfPossible()
    }

    func setApnsRegistrationError(_ message: String) {
        apnsRegistrationError = message
    }

    func recordRemotePush(userInfo: [AnyHashable: Any]) {
        guard let aps = userInfo["aps"] as? [String: Any] else { return }
        let alert = aps["alert"]
        var title = ""
        var subtitle = ""
        var body = ""
        if let dict = alert as? [String: Any] {
            title = dict["title"] as? String ?? ""
            subtitle = dict["subtitle"] as? String ?? ""
            body = dict["body"] as? String ?? ""
        } else if let text = alert as? String {
            body = text
        }
        let app = (userInfo["app"] as? String) ?? subtitle
        recordDeliveredNotification(title: title, subtitle: app, body: body)
    }

    func recordDeliveredNotification(title: String, subtitle: String, body: String) {
        let payload = RelayPayload(
            v: 1,
            id: UUID().uuidString,
            app: subtitle.isEmpty ? "Apple Push" : subtitle,
            title: title.isEmpty ? (subtitle.isEmpty ? "WatchRelay" : subtitle) : title,
            text: body,
            ts: Date().timeIntervalSince1970 * 1000,
            pr: 4
        )
        store(payload)
    }

    // MARK: - Watch -> phone writes (RX)

    private func sendApnsTokenIfPossible() {
        guard status.isConnected,
              let peripheral,
              let rx = rxCharacteristic,
              let key,
              !apnsToken.isEmpty
        else { return }
        #if DEBUG
        let env = "sandbox"
        #else
        let env = "production"
        #endif
        let chunks = RelayProtocol.encodeControl(
            [
                "type": "apns_token",
                "token": apnsToken,
                "env": env,
                "topic": "com.mcnaveen.watchrelay.watchkitapp",
            ],
            key: key,
            maxChunkSize: max(20, peripheral.maximumWriteValueLength(for: .withoutResponse))
        )
        guard !chunks.isEmpty else { return }
        pendingWrites = chunks
        writing = false
        writeNextChunk()
    }

    private func writeNextChunk() {
        guard !writing, let peripheral, let rx = rxCharacteristic, !pendingWrites.isEmpty else { return }
        let data = pendingWrites[0]
        writing = true
        let type: CBCharacteristicWriteType = rx.properties.contains(.write) ? .withResponse : .withoutResponse
        peripheral.writeValue(data, for: rx, type: type)
        if type == .withoutResponse {
            pendingWrites.removeFirst()
            writing = false
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) { [weak self] in
                self?.writeNextChunk()
            }
        }
    }

    private func postLocalNotification(for payload: RelayPayload) {
        let content = UNMutableNotificationContent()
        content.title = payload.title.isEmpty ? payload.app : payload.title
        if !payload.app.isEmpty, payload.app != content.title {
            content.subtitle = payload.app
        }
        content.body = payload.text
        content.sound = .default
        let request = UNNotificationRequest(
            identifier: "watchrelay-\(payload.id)",
            content: content,
            trigger: nil
        )
        UNUserNotificationCenter.current().add(request)
    }

    // MARK: - Persistence

    private func saveHistory() {
        if let data = try? JSONEncoder().encode(items) {
            UserDefaults.standard.set(data, forKey: Self.historyDefaultsKey)
        }
    }

    private static func loadHistory() -> [RelayPayload] {
        guard let data = UserDefaults.standard.data(forKey: historyDefaultsKey),
              let decoded = try? JSONDecoder().decode([RelayPayload].self, from: data)
        else {
            return []
        }
        return decoded
    }
}

// MARK: - CBCentralManagerDelegate

extension WatchLinkModel: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            if central.state != .poweredOn {
                self.dropInvalidatedPeripherals()
            }
            switch central.state {
            case .poweredOn:
                if self.hasValidCode {
                    self.ensureKey()
                    if self.peripheral == nil {
                        self.startScanning()
                    }
                } else {
                    self.status = .noCode
                }
            case .poweredOff:
                self.status = .bluetoothOff
            case .unauthorized:
                self.status = .unauthorized
            case .unsupported:
                self.status = .unsupported
            default:
                self.status = .idle
            }
        }
    }

    func centralManager(
        _ central: CBCentralManager,
        didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any],
        rssi RSSI: NSNumber
    ) {
        guard self.peripheral == nil else { return }
        central.stopScan()
        if pendingReconnect === peripheral {
            pendingReconnect = nil
        } else {
            // The phone rotated its Bluetooth address, so the old request cannot complete.
            cancelPendingReconnect()
        }
        self.peripheral = peripheral
        peripheral.delegate = self
        status = .connecting
        central.connect(peripheral, options: nil)

        connectTimeout?.cancel()
        let timeout = DispatchWorkItem { [weak self] in
            guard let self, self.peripheral === peripheral, self.status == .connecting else { return }
            central.cancelPeripheralConnection(peripheral)
            self.peripheral = nil
            self.status = .searching
            self.scheduleReconnect(after: 1)
        }
        connectTimeout = timeout
        DispatchQueue.main.asyncAfter(deadline: .now() + 8, execute: timeout)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        if pendingReconnect === peripheral {
            pendingReconnect = nil
            central.stopScan()
            rescanWork?.cancel()
            rescanWork = nil
            self.peripheral = peripheral
            peripheral.delegate = self
        }
        guard self.peripheral === peripheral else {
            central.cancelPeripheralConnection(peripheral)
            return
        }
        connectTimeout?.cancel()
        connectTimeout = nil
        status = .connecting
        peripheral.discoverServices([Self.serviceUUID])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        if pendingReconnect === peripheral {
            pendingReconnect = nil
        } else if self.peripheral === peripheral {
            connectTimeout?.cancel()
            connectTimeout = nil
            self.peripheral = nil
        } else {
            return
        }
        status = .searching
        scheduleReconnect(after: 1)
    }

    func centralManager(
        _ central: CBCentralManager,
        didDisconnectPeripheral peripheral: CBPeripheral,
        error: Error?
    ) {
        // Late callback for a connection we already cancelled or replaced.
        guard self.peripheral === peripheral else { return }
        connectTimeout?.cancel()
        connectTimeout = nil
        cleanupConnection()
        if hasValidCode {
            // Ask for the reconnect now, while this callback has runtime. A delayed
            // scan alone never runs if watchOS suspends the app first. The scan still
            // covers a phone that comes back with a new Bluetooth address.
            pendingReconnect = peripheral
            central.connect(peripheral, options: nil)
            startScanning()
        } else {
            status = .noCode
        }
    }
}

// MARK: - CBPeripheralDelegate

extension WatchLinkModel: CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard error == nil,
              let service = peripheral.services?.first(where: { $0.uuid == Self.serviceUUID })
        else {
            reconnect()
            return
        }
        peripheral.discoverCharacteristics([Self.txUUID, Self.rxUUID], for: service)
    }

    func peripheral(
        _ peripheral: CBPeripheral,
        didDiscoverCharacteristicsFor service: CBService,
        error: Error?
    ) {
        guard error == nil,
              let tx = service.characteristics?.first(where: { $0.uuid == Self.txUUID })
        else {
            reconnect()
            return
        }
        txCharacteristic = tx
        rxCharacteristic = service.characteristics?.first(where: { $0.uuid == Self.rxUUID })
        reassembler.reset()
        peripheral.setNotifyValue(true, for: tx)
    }

    func peripheral(
        _ peripheral: CBPeripheral,
        didUpdateNotificationStateFor characteristic: CBCharacteristic,
        error: Error?
    ) {
        guard characteristic == txCharacteristic else { return }
        if error == nil, characteristic.isNotifying {
            status = .connected
            sendApnsTokenIfPossible()
        } else {
            reconnect()
        }
    }

    func peripheral(
        _ peripheral: CBPeripheral,
        didUpdateValueFor characteristic: CBCharacteristic,
        error: Error?
    ) {
        guard error == nil,
              characteristic == txCharacteristic,
              let value = characteristic.value
        else {
            return
        }
        handleChunk(value)
    }

    func peripheral(
        _ peripheral: CBPeripheral,
        didWriteValueFor characteristic: CBCharacteristic,
        error: Error?
    ) {
        guard characteristic == rxCharacteristic else { return }
        writing = false
        if error != nil {
            pendingWrites = []
            return
        }
        if !pendingWrites.isEmpty {
            pendingWrites.removeFirst()
        }
        writeNextChunk()
    }
}
