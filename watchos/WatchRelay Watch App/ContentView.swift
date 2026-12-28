import SwiftUI

struct ContentView: View {
    @EnvironmentObject private var model: WatchLinkModel
    @EnvironmentObject private var keeper: BackgroundKeeper
    @State private var showSettings = false
    @State private var draftCode = ""
    @State private var pairingError: String?

    var body: some View {
        Group {
            if model.hasValidCode {
                home
            } else {
                pairing
            }
        }
        .sheet(isPresented: $showSettings) {
            settingsSheet
        }
    }

    // MARK: - Pairing

    private var pairing: some View {
        ScrollView {
            VStack(spacing: 8) {
                Image(systemName: "antenna.radiowaves.left.and.right")
                    .font(.title3)
                    .foregroundStyle(.blue)
                Text("WatchRelay")
                    .font(.headline)
                Text("Enter the 8-character pairing code shown in WatchRelay on your Android phone.")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)

                TextField("ABCD-2345", text: $draftCode)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled(true)
                    .font(.system(size: 20, weight: .bold, design: .monospaced))
                    .multilineTextAlignment(.center)
                    .onChange(of: draftCode) { _, newValue in
                        pairingError = nil
                        let filtered = String(newValue.uppercased().filter { $0.isLetter || $0.isNumber }.prefix(8))
                        if filtered != newValue {
                            draftCode = filtered
                        }
                    }

                if let pairingError {
                    Text(pairingError)
                        .font(.caption2)
                        .foregroundStyle(.red)
                        .multilineTextAlignment(.center)
                }

                Button("Connect") {
                    if model.setPairingCode(draftCode) {
                        pairingError = nil
                        draftCode = ""
                    } else {
                        pairingError = "Code must be 8 letters or numbers"
                    }
                }
                .buttonStyle(.borderedProminent)
                .disabled(Pairing.normalize(draftCode).count != Pairing.codeLength)

                Text("Keep this app open to receive alerts over Bluetooth.")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }
            .padding(.horizontal, 2)
        }
    }

    // MARK: - Home

    private var home: some View {
        ScrollView {
            VStack(spacing: 8) {
                HStack {
                    Text("WatchRelay")
                        .font(.system(size: 15, weight: .bold))
                    Spacer()
                    Button {
                        draftCode = Pairing.format(model.pairingCode)
                        showSettings = true
                    } label: {
                        Image(systemName: "gearshape.fill")
                            .font(.system(size: 14))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Settings")
                }

                statusCard

                if model.status.isConnected {
                    if model.items.isEmpty {
                        emptyState
                    } else {
                        ForEach(model.items) { item in
                            NotificationCard(item: item)
                        }
                        Button("Clear") {
                            model.clearHistory()
                        }
                        .font(.caption2)
                        .buttonStyle(.plain)
                        .foregroundStyle(.secondary)
                    }
                } else {
                    waitingState
                }

                backgroundStatus
            }
            .padding(.horizontal, 2)
        }
    }

    private var statusCard: some View {
        VStack(spacing: 6) {
            HStack(spacing: 6) {
                Circle()
                    .fill(model.status.isConnected ? Color.green : Color.orange)
                    .frame(width: 8, height: 8)
                Text(model.status.label)
                    .font(.system(size: 12, weight: .semibold))
                    .lineLimit(2)
                Spacer(minLength: 0)
                if !model.status.isConnected {
                    ProgressView()
                        .controlSize(.mini)
                }
            }
            if !model.status.isConnected {
                Button("Reconnect") {
                    model.reconnect()
                }
                .font(.caption2)
                .buttonStyle(.bordered)
            }
        }
        .padding(10)
        .frame(maxWidth: .infinity)
        .background(
            RoundedRectangle(cornerRadius: 14)
                .fill((model.status.isConnected ? Color.green : Color.orange).opacity(0.18))
        )
    }

    private var backgroundStatus: some View {
        VStack(spacing: 2) {
            HStack(spacing: 5) {
                Circle()
                    .fill(keeper.isRunning ? Color.green : Color.orange)
                    .frame(width: 6, height: 6)
                if keeper.isRunning, let minutes = keeper.minutesRemaining {
                    Text("Background listening on · ~\(minutes) min left")
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(.secondary)
                } else {
                    Text("Background listening off")
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(.secondary)
                }
            }
            HStack(spacing: 5) {
                Circle()
                    .fill(model.apnsToken.isEmpty ? Color.orange : Color.green)
                    .frame(width: 6, height: 6)
                if model.apnsToken.isEmpty {
                    Text(model.apnsRegistrationError ?? "Apple Push: registering…")
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                        .multilineTextAlignment(.center)
                } else {
                    Text("Apple Push ready")
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(.secondary)
                }
            }
            if let notice = keeper.notice, !keeper.isRunning {
                Text(notice)
                    .font(.system(size: 9))
                    .foregroundStyle(.orange)
                    .multilineTextAlignment(.center)
            }
        }
        .padding(.top, 2)
    }

    private var waitingState: some View {
        VStack(spacing: 6) {
            switch model.status {
            case .bluetoothOff:
                Text("Turn Bluetooth on in Settings, then tap Reconnect.")
            case .unauthorized:
                Text("Allow Bluetooth for WatchRelay in the Watch app's Settings.")
            case .searching, .connecting:
                Text("Keep this app open and near your Android phone. It connects automatically.")
            case .noCode:
                Text("Add your pairing code from the phone.")
            default:
                Text("Tap Reconnect to find your Android phone over Bluetooth.")
            }
        }
        .font(.caption2)
        .foregroundStyle(.secondary)
        .multilineTextAlignment(.center)
        .padding(.top, 6)
    }

    private var emptyState: some View {
        VStack(spacing: 6) {
            Image(systemName: "bell.badge")
                .font(.title3)
                .foregroundStyle(.blue)
            Text("Connected — waiting for notifications")
                .font(.caption)
                .fontWeight(.semibold)
                .multilineTextAlignment(.center)
            Text("Send a test from the Android app. Keep this screen open to receive alerts over Bluetooth.")
                .font(.caption2)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .padding(.top, 10)
        .padding(.horizontal, 4)
    }

    // MARK: - Settings sheet

    private var settingsSheet: some View {
        ScrollView {
            VStack(spacing: 10) {
                Text("Settings")
                    .font(.headline)
                Text("Pairing code")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                TextField("ABCD-2345", text: $draftCode)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled(true)
                    .font(.system(size: 18, weight: .bold, design: .monospaced))
                    .multilineTextAlignment(.center)
                    .onChange(of: draftCode) { _, newValue in
                        let filtered = String(newValue.uppercased().filter { $0.isLetter || $0.isNumber }.prefix(8))
                        if filtered != newValue {
                            draftCode = filtered
                        }
                    }
                Button("Save & Reconnect") {
                    if model.setPairingCode(draftCode) {
                        showSettings = false
                    }
                }
                .buttonStyle(.borderedProminent)
                .disabled(Pairing.normalize(draftCode).count != Pairing.codeLength)

                Button("Clear history") {
                    model.clearHistory()
                }
                .buttonStyle(.bordered)

                Button("Disconnect") {
                    model.reconnect()
                }
                .buttonStyle(.bordered)

                Text(keeper.isRunning
                     ? "Background listening is on (up to 1 hour per session). You can press the Digital Crown and alerts still arrive. Reopen the app to renew."
                     : "Background listening is off. Reopen WatchRelay or start it below. Extended sessions last up to 1 hour.")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)

                if keeper.isRunning {
                    Button("Renew / Keep Alive") {
                        keeper.ensureRunning()
                    }
                    .buttonStyle(.bordered)

                    Button("Stop Background Listening") {
                        keeper.stop()
                    }
                    .buttonStyle(.bordered)
                } else {
                    Button("Start Background Listening") {
                        keeper.ensureRunning()
                    }
                    .buttonStyle(.borderedProminent)
                }

                Text("Notifications arrive over Bluetooth LE, encrypted with AES-256-GCM using a key derived from your pairing code. No internet, no server, no account.")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Text("WatchRelay v1.0.0")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
            .padding(.horizontal, 2)
        }
    }
}

private struct NotificationCard: View {
    let item: RelayPayload

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 4) {
                Text(item.app.uppercased())
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(.blue)
                    .lineLimit(1)
                Spacer(minLength: 0)
                Text(Self.timeString(item.ts))
                    .font(.system(size: 10))
                    .foregroundStyle(.secondary)
            }
            Text(item.displayTitle)
                .font(.system(size: 15, weight: .semibold))
                .lineLimit(2)
                .multilineTextAlignment(.leading)
            if !item.text.isEmpty {
                Text(item.text)
                    .font(.system(size: 13))
                    .foregroundStyle(.primary.opacity(0.86))
                    .lineLimit(6)
                    .multilineTextAlignment(.leading)
            }
        }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 14)
                .fill(Color.secondary.opacity(0.18))
        )
    }

    private static func timeString(_ millis: Double) -> String {
        let date = Date(timeIntervalSince1970: millis / 1000)
        return Self.formatter.string(from: date)
    }

    private static let formatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "HH:mm"
        return f
    }()
}
