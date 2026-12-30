import AlarmKit
import Shared
import SwiftUI

/// An experiment that is not to be merged: sets alarms that are due within seconds.
@main
struct LeaveNowApp: App {
    private let keeper = AlarmsOfPhone()
    @State private var said = "Starting"

    var body: some Scene {
        WindowGroup { Text(said).task { await run() } }
    }

    private func left() -> String {
        (try? AlarmManager.shared.alarms.map { "\($0.id.uuidString.prefix(4)) \($0.state) \(String(describing: $0.schedule))" }.joined(separator: "; ")) ?? "unknown"
    }

    private func set(_ seconds: Double) async -> String {
        let id = UUID().uuidString
        let at = Date().addingTimeInterval(seconds)
        let isSet = await withCheckedContinuation { waiting in
            keeper.set(id: id, at: at, title: "Leave in \(seconds)") { waiting.resume(returning: $0.boolValue) }
        }
        NSLog("EXPERIMENT set %@ for %@: %d", id, String(describing: at), isSet ? 1 : 0)
        return "\(isSet) \(at.timeIntervalSince1970) \(id.prefix(4))"
    }

    @MainActor
    private func run() async {
        guard let words = ProcessInfo.processInfo.environment["ALARM"]?.split(separator: " ") else { return }
        let before = left()
        if keeper.canAsk { await withCheckedContinuation { waiting in keeper.ask { waiting.resume() } } }
        guard words.count == 2, let lead = Double(words[0]) else { said = "Ready"; return }
        keeper.end()
        if words[1] == "replaces" {
            _ = await set(180)
            try? await Task.sleep(for: .seconds(1))
            _ = await set(75)
            try? await Task.sleep(for: .seconds(1))
        }
        let answer = await set(lead)
        said = "Set|\(answer)|before: \(before)|now: \(left())"
    }
}
