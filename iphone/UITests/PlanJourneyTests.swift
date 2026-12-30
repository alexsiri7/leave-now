import XCTest

final class PlanJourneyTests: XCTestCase {
    private let app = XCUIApplication()
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    func testAlarmsThatAreSoon() {
        continueAfterFailure = true
        app.launchEnvironment["ALARM"] = "ask"
        app.launch()
        let allow = springboard.alerts.firstMatch.buttons["Allow"]
        if allow.waitForExistence(timeout: 20) { allow.tap() }
        sleep(2)
        for round in 1...3 {
            for lead in [2, 4, 8, 15, 25] {
                for (sets, closes) in [("replaces", "closed"), ("single", "closed"), ("replaces", "home")] {
                    if round == 3, closes == "home" { continue }
                    check(round, lead, sets, closes)
                }
            }
        }
    }

    private func check(_ round: Int, _ lead: Int, _ sets: String, _ closes: String) {
        app.launchEnvironment["ALARM"] = "\(lead) \(sets)"
        app.launch()
        let said = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Set|'")).firstMatch
        guard said.waitForExistence(timeout: 20) else { print("EXPERIMENT \(round) \(lead) \(sets) \(closes): not set"); return }
        let words = said.label
        let due = Date(timeIntervalSince1970: Double(words.split(separator: "|")[1].split(separator: " ")[1])!)
        let leaves = Date()
        if closes == "closed" { app.terminate() } else { XCUIDevice.shared.press(.home) }
        let left = Date()
        let stop = springboard.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'stop'")).firstMatch
        let sounded = stop.waitForExistence(timeout: max(due.timeIntervalSinceNow, 0) + 12)
        print("EXPERIMENT \(round) lead \(lead) \(sets) \(closes): \(sounded ? "SOUNDED" : "NONE") seen \(Date().timeIntervalSince(due)) after due; left the app \(leaves.timeIntervalSince(due))..\(left.timeIntervalSince(due)); due \(due); \(words)")
        if sounded {
            stop.tap()
            if !stop.waitForNonExistence(timeout: 5) { stop.tap() }
        }
    }
}
