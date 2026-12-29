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
        // A simulator that has just stalled can lose a tap.
        if !labelled("Walking pace").waitForExistence(timeout: 10) { tap(labelled("Settings")) }
        expect("Walking pace")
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
        checkMap()

        // What the user chose is still there after the app was closed.
        app.terminate()
        app.launch()
        expect("Recent")
        XCTAssertTrue(result("Stratford").waitForExistence(timeout: 20))
        keepPicture("recent")
    }

    private func mapPicture() -> MapPicture { MapPicture(XCUIScreen.main.screenshot().image.cgImage!) }

    /// The app hides what is on the map from XCUITest, so this goes by the picture.
    private func checkMap() {
        let deadline = Date().addingTimeInterval(30)
        while Date() < deadline, mapPicture().waterAndParks < 0.005 { sleep(1) }
        // For the rest of it.
        sleep(5)
        keepPicture("ways")
        let opened = mapPicture()
        XCTAssertGreaterThan(opened.waterAndParks, 0.005, "Nothing of the app's map data is drawn")

        let left = app.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.24))
        left.press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.7, dy: 0.24)))
        sleep(5)
        keepPicture("map-moved")
        let moved = mapPicture()
        XCTAssertGreaterThan(moved.difference(from: opened), 0.02, "The map does not move")
        sleep(5)
        XCTAssertLessThan(mapPicture().difference(from: moved), 0.01, "The map does not stay where it was moved")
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

/// What the screen shows between the place at the top and the panel, in sRGB.
private struct MapPicture {
    private let pixels: [UInt8]

    init(_ screen: CGImage) {
        let height = CGFloat(screen.height)
        let map = screen.cropping(to: CGRect(x: 0, y: height * 0.16, width: CGFloat(screen.width), height: height * 0.17))!
        var bytes = [UInt8](repeating: 0, count: map.width * map.height * 4)
        bytes.withUnsafeMutableBytes { buffer in
            CGContext(
                data: buffer.baseAddress, width: map.width, height: map.height, bitsPerComponent: 8,
                bytesPerRow: map.width * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!,
                bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
            )!.draw(map, in: CGRect(x: 0, y: 0, width: map.width, height: map.height))
        }
        pixels = bytes
    }

    /// The part in the colours of `lightMap`, which nothing but the map data has there.
    var waterAndParks: Double {
        let water: [Int] = [0xB5, 0xD6, 0xEE]
        let park: [Int] = [0xCF, 0xE6, 0xD2]
        return part { at in isClose(at, to: water, within: 3) || isClose(at, to: park, within: 3) }
    }

    /// The part that has another colour.
    func difference(from other: MapPicture) -> Double {
        part { at in !isClose(at, to: (0..<3).map { Int(other.pixels[at + $0]) }, within: 10) }
    }

    private func isClose(_ at: Int, to colour: [Int], within most: Int) -> Bool {
        (0..<3).allSatisfy { abs(Int(pixels[at + $0]) - colour[$0]) <= most }
    }

    /// Of every tenth pixel, which is enough.
    private func part(where matches: (Int) -> Bool) -> Double {
        let looked = stride(from: 0, to: pixels.count, by: 40)
        return Double(looked.filter(matches).count) / Double(pixels.count / 40)
    }
}
