import CoreLocation
import XCTest

/// One trip through the app on a simulator, with TfL's live answers. What each page does is tested on Android.
final class PlanJourneyTests: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() {
        continueAfterFailure = false
        app.resetAuthorizationStatus(for: .location)
        XCUIDevice.shared.location = XCUILocation(location: CLLocation(latitude: 51.508, longitude: -0.128))
    }

    override func tearDown() { keepPicture("end") }

    func testPlansTheWayFromWhereTheUserIs() {
        app.launch()

        search("qqzzxx")
        expect("Nothing found.")
        keepPicture("nothing-found")

        clearSearch()
        search("Stratford")
        tap(result("Stratford"))
        // Location is not allowed yet.
        expect("Where do you start?")
        keepPicture("where-from")

        tap(labelled("Settings"))
        // Compose does not name a button to iOS while it is off the screen.
        app.swipeUp()
        tap(labelled("Allow location"))
        let question = XCUIApplication(bundleIdentifier: "com.apple.springboard").alerts.firstMatch
        XCTAssertTrue(question.waitForExistence(timeout: 20))
        question.buttons["Allow While Using App"].tap()
        XCTAssertTrue(app.descendants(matching: .any)
            .matching(NSPredicate(format: "label BEGINSWITH 'Precise location is allowed'")).firstMatch
            .waitForExistence(timeout: 20))
        keepPicture("settings")
        app.swipeDown()
        tap(labelled("Back"))

        tap(labelled("Current location"))
        expect("Tell me when to leave")
        expect("Start trip")
        // Nothing on the page tells when the map is drawn.
        sleep(10)
        keepPicture("ways")

        // What the user chose is still there after the app was closed.
        app.terminate()
        app.launch()
        expect("Recent")
        XCTAssertTrue(result("Stratford").waitForExistence(timeout: 20))
        keepPicture("recent")
    }

    /// Compose's text field is a text view to iOS.
    private var field: XCUIElement { app.textViews.firstMatch }

    private func search(_ words: String) {
        XCTAssertTrue(field.waitForExistence(timeout: 30))
        field.tap()
        field.typeText(words + "\n")
    }

    private func clearSearch() {
        field.tap()
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 12))
    }

    private func labelled(_ words: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", words)).firstMatch
    }

    /// A row of a list, which is read out with its details.
    private func result(_ name: String) -> XCUIElement {
        app.descendants(matching: .any)
            .matching(NSPredicate(format: "label BEGINSWITH %@ AND elementType != %d", name, XCUIElement.ElementType.textView.rawValue))
            .firstMatch
    }

    /// Also when it is further down the page, or up.
    private func appears(_ element: XCUIElement) -> Bool {
        if element.waitForExistence(timeout: 40) { return true }
        for isDown in [true, true, false, false, false] {
            if isDown { app.swipeUp() } else { app.swipeDown() }
            if element.waitForExistence(timeout: 2) { return true }
        }
        return false
    }

    private func expect(_ words: String) {
        XCTAssertTrue(appears(labelled(words)), "Not shown: \(words)\n\(app.debugDescription)")
    }

    private func tap(_ element: XCUIElement) {
        XCTAssertTrue(appears(element), "Not shown: \(element)\n\(app.debugDescription)")
        element.tap()
    }

    private func keepPicture(_ name: String) {
        let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        picture.name = name
        picture.lifetime = .keepAlways
        add(picture)
    }
}
