import SwiftUI
import WatchKit

@main
struct WatchRelayApp: App {
    @WKApplicationDelegateAdaptor(WatchAppDelegate.self) private var appDelegate
    @StateObject private var model = WatchLinkModel.shared
    @StateObject private var keeper = BackgroundKeeper()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(model)
                .environmentObject(keeper)
                .onAppear {
                    model.requestNotificationPermission()
                    model.activate()
                    // A session can only start while active; otherwise onChange starts it.
                    if scenePhase == .active, model.hasValidCode {
                        keeper.ensureRunning()
                    }
                }
                .onChange(of: model.pairingCode) {
                    // First pairing happens while already active, so scenePhase does not change.
                    if scenePhase == .active, model.hasValidCode {
                        keeper.ensureRunning()
                    }
                }
                .onChange(of: scenePhase) { _, phase in
                    if phase == .active {
                        model.activate()
                        if model.hasValidCode {
                            keeper.ensureRunning()
                        }
                    }
                }
        }
        .backgroundTask(.bluetoothAlert) {
            await MainActor.run {
                model.activate()
            }
        }
    }
}
