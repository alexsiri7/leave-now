import AlarmKit
import Shared
import SwiftUI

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
        // Without an answer, the last one stands: none would mean that the user has stopped it.
        guard let alarms = try? manager.alarms else { return lastKnown }
        if case .fixed(let date) = alarms.first?.schedule { lastKnown = date } else { lastKnown = nil }
        return lastKnown
    }

    func set(at: Date, title: String, onDone: @escaping (KotlinBoolean) -> Void) {
        let alert = AlarmPresentation.Alert(
            title: "\(title)", secondaryButton: nil, secondaryButtonBehavior: nil
        )
        let attributes = AlarmAttributes<NoMetadata>(
            presentation: AlarmPresentation(alert: alert),
            metadata: NoMetadata(),
            tintColor: Color(red: 0.04, green: 0.45, blue: 0.29)
        )
        Task { @MainActor in
            do {
                // Before the new one is there, so that no earlier one is left to sound as well.
                let before = try manager.alarms.map(\.id)
                _ = try await manager.schedule(
                    id: UUID(),
                    configuration: .alarm(
                        schedule: .fixed(at), attributes: attributes, stopIntent: nil, secondaryIntent: nil, sound: .default
                    )
                )
                lastKnown = at
                remove(before)
                onDone(true)
            } catch {
                NSLog("AlarmsOfPhone: The alarm is not set: %@", String(describing: error))
                onDone(false)
            }
        }
    }

    func end() {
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
