import Foundation
import WatchKit
import UserNotifications

/// Keeps the watch app alive with the screen off and after the Digital Crown
/// returns to the watch face, so the BLE central can keep listening.
///
/// Uses an extended runtime session. The session type comes from
/// `WKBackgroundModes` in Info.plist (`physical-therapy`), which is a
/// BACKGROUND session: it survives the crown and app switching for up to
/// one hour per session.
///
/// watchOS only lets an app start a session while it is active in the
/// foreground, so it cannot silently renew itself. Instead it schedules a
/// local notification ~5 minutes before expiry; opening the app from that
/// notification starts a fresh hour.
final class BackgroundKeeper: NSObject, ObservableObject, WKExtendedRuntimeSessionDelegate {
    private static let reminderId = "watchrelay.renew-background"

    @Published private(set) var isRunning = false
    @Published private(set) var expirationDate: Date?
    @Published private(set) var notice: String?

    private var session: WKExtendedRuntimeSession?
    private var reminderScheduled = false

    func ensureRunning() {
        if let existing = session {
            switch existing.state {
            case .running, .scheduled:
                if existing.state == .running,
                   let exp = existing.expirationDate,
                   exp.timeIntervalSinceNow < 300 {
                    // User reopened the app near expiry: replace the session now while active.
                    session = nil
                    existing.invalidate()
                    cancelReminders()
                } else {
                    isRunning = existing.state == .running
                    expirationDate = existing.expirationDate
                    return
                }
            case .notStarted:
                // start() is in flight. A second session would drop this one.
                return
            default:
                session = nil
            }
        }
        let next = WKExtendedRuntimeSession()
        next.delegate = self
        session = next
        notice = nil
        next.start()
    }

    func stop() {
        let old = session
        session = nil
        old?.invalidate()
        isRunning = false
        expirationDate = nil
        notice = "Background listening stopped"
        cancelReminders()
    }

    var minutesRemaining: Int? {
        guard let expirationDate else { return nil }
        return max(0, Int(expirationDate.timeIntervalSinceNow / 60))
    }

    // MARK: - Renewal reminder

    private func scheduleReminderIfNeeded(for session: WKExtendedRuntimeSession) {
        guard let exp = session.expirationDate else { return }
        let lead = max(30, min(300, exp.timeIntervalSinceNow / 4))
        let fireIn = exp.timeIntervalSinceNow - lead
        cancelReminders()
        guard fireIn > 5 else { return }
        let content = UNMutableNotificationContent()
        content.title = "Background listening ends soon"
        content.body = "Tap to open WatchRelay and renew background listening for another hour."
        content.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: fireIn, repeats: false)
        let request = UNNotificationRequest(identifier: Self.reminderId, content: content, trigger: trigger)
        UNUserNotificationCenter.current().add(request) { [weak self] _ in
            DispatchQueue.main.async { self?.reminderScheduled = true }
        }
    }

    private func cancelReminders() {
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: [Self.reminderId])
        reminderScheduled = false
    }

    // MARK: - WKExtendedRuntimeSessionDelegate

    func extendedRuntimeSessionDidStart(_ extendedRuntimeSession: WKExtendedRuntimeSession) {
        DispatchQueue.main.async { [weak self] in
            guard let self, self.session === extendedRuntimeSession else { return }
            self.isRunning = true
            self.expirationDate = extendedRuntimeSession.expirationDate
            self.notice = nil
            self.scheduleReminderIfNeeded(for: extendedRuntimeSession)
        }
    }

    func extendedRuntimeSessionWillExpire(_ extendedRuntimeSession: WKExtendedRuntimeSession) {
        DispatchQueue.main.async { [weak self] in
            self?.notice = "Background time is about to end — open WatchRelay to renew"
        }
    }

    func extendedRuntimeSession(
        _ extendedRuntimeSession: WKExtendedRuntimeSession,
        didInvalidateWith reason: WKExtendedRuntimeSessionInvalidationReason,
        error: Error?
    ) {
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            if self.session === extendedRuntimeSession {
                self.session = nil
                self.isRunning = false
                self.expirationDate = nil
                self.cancelReminders()
                if let error {
                    self.notice = "Background listening unavailable: \(error.localizedDescription)"
                } else {
                    self.notice = "Background session ended — open WatchRelay to renew"
                }
            }
        }
    }
}
