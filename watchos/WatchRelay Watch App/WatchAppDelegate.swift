import Foundation
import WatchKit
import UserNotifications

/// Registers the watch app with APNs and records pushes that arrive while the
/// app is closed or in the foreground. The device token is shared with the
/// Android phone over the encrypted BLE RX characteristic.
final class WatchAppDelegate: NSObject, WKApplicationDelegate, UNUserNotificationCenterDelegate {

    func applicationDidFinishLaunching() {
        UNUserNotificationCenter.current().delegate = self
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { granted, _ in
            guard granted else { return }
            DispatchQueue.main.async {
                WKApplication.shared().registerForRemoteNotifications()
            }
        }
    }

    func didRegisterForRemoteNotifications(withDeviceToken deviceToken: Data) {
        let hex = deviceToken.map { String(format: "%02x", $0) }.joined()
        DispatchQueue.main.async {
            WatchLinkModel.shared.setApnsToken(hex)
        }
    }

    func didFailToRegisterForRemoteNotificationsWithError(_ error: Error) {
        DispatchQueue.main.async {
            WatchLinkModel.shared.setApnsRegistrationError(error.localizedDescription)
        }
    }

    func didReceiveRemoteNotification(_ userInfo: [AnyHashable: Any]) async -> WKBackgroundFetchResult {
        await MainActor.run {
            WatchLinkModel.shared.recordRemotePush(userInfo: userInfo)
        }
        return .newData
    }

    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        let content = notification.request.content
        await MainActor.run {
            WatchLinkModel.shared.recordDeliveredNotification(
                title: content.title,
                subtitle: content.subtitle,
                body: content.body
            )
        }
        return [.banner, .sound, .list]
    }

    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse
    ) async {
        let content = response.notification.request.content
        await MainActor.run {
            WatchLinkModel.shared.recordDeliveredNotification(
                title: content.title,
                subtitle: content.subtitle,
                body: content.body
            )
        }
    }
}
