import AlarmKit
import AppIntents
import Shared
import SwiftUI

/// What the button that stops the alarm does. The iPhone also runs the app for it.
struct StopAlarm: LiveActivityIntent {
    static let title: LocalizedStringResource = "Stop the alarm"
    static let isDiscoverable = false

    @Parameter(title: "Alarm") var alarm: String

    init() {}

    init(alarm: String) { self.alarm = alarm }

    func perform() async throws -> some IntentResult {
        StoppedAlarm.shared.write(id: alarm)
        if let id = UUID(uuidString: alarm) { try? AlarmManager.shared.stop(id: id) }
        return .result()
    }
}

/// Keeps at most one alarm with the iPhone. When it sounds and what it says is decided in the shared code.
final class AlarmsOfPhone: AlarmKeeper {
    private struct NoMetadata: AlarmMetadata {}

    private let manager = AlarmManager.shared

    var isAllowed: Bool { manager.authorizationState == .authorized }

    var canAsk: Bool { manager.authorizationState == .notDetermined }

    func ask(onAnswer: @escaping () -> Void) {
        Task { @MainActor in
            _ = try? await manager.requestAuthorization()
            onAnswer()
        }
    }

    private var lastKnown: Date?

    func soundsAt() -> Date? {
        // Without an answer, the last one stands: with none, the alarm would be set again.
        guard let alarms = try? manager.alarms else { return lastKnown }
        if case .fixed(let date) = alarms.first?.schedule { lastKnown = date } else { lastKnown = nil }
        return lastKnown
    }

    func set(id: String, at: Date, title: String, onDone: @escaping (KotlinBoolean) -> Void) {
        let alert = AlarmPresentation.Alert(
            title: "\(title)", secondaryButton: nil, secondaryButtonBehavior: nil
        )
        let attributes = AlarmAttributes<NoMetadata>(
            presentation: AlarmPresentation(alert: alert),
            metadata: NoMetadata(),
            // `lightGreen` in Theme.kt, because the iPhone writes with it on black.
            tintColor: Color(red: 0x4F / 255, green: 0xE3 / 255, blue: 0xA3 / 255)
        )
        NSLog("EXPERIMENT setting %@ for %f, now %f", id, at.timeIntervalSince1970, Date().timeIntervalSince1970)
        Task { @MainActor in
            do {
                // Before the new one is there, so that no earlier one is left to sound as well.
                let before = try manager.alarms.map(\.id)
                _ = try await manager.schedule(
                    id: UUID(uuidString: id)!,
                    configuration: .alarm(
                        schedule: .fixed(at), attributes: attributes, stopIntent: StopAlarm(alarm: id), secondaryIntent: nil, sound: .default
                    )
                )
                lastKnown = at
                remove(before)
                NSLog("EXPERIMENT set %@; %@", id, (try? manager.alarms.map { "\($0.id) \($0.state)" }.joined(separator: ", ")) ?? "unknown")
                onDone(true)
            } catch {
                NSLog("AlarmsOfPhone: The alarm is not set: %@", String(describing: error))
                onDone(false)
            }
        }
    }

    func end() {
        NSLog("EXPERIMENT end")
        lastKnown = nil
        do {
            remove(try manager.alarms.map(\.id))
        } catch {
            NSLog("AlarmsOfPhone: An alarm may be left: %@", String(describing: error))
        }
    }

    private func remove(_ ids: [UUID]) {
        for id in ids {
            // Only stops one that sounds, and only cancels one that does not.
            try? manager.stop(id: id)
            try? manager.cancel(id: id)
        }
    }
}
