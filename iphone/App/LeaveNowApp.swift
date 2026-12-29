import Shared
import SwiftUI

/// What it does and shows is in Kotlin, in `shared`.
@main
struct LeaveNowApp: App {
    private let app = IphoneApp(maps: Maps(), alarmKeeper: AlarmsOfPhone())

    var body: some Scene {
        WindowGroup { Pages(app: app).ignoresSafeArea() }
            .backgroundTask(.appRefresh("net.interstellarai.leavenow.check")) { await check() }
    }

    @MainActor
    private func check() async { try? await app.checkInBackground() }
}

private struct Pages: UIViewControllerRepresentable {
    let app: IphoneApp

    func makeUIViewController(context: Context) -> UIViewController { app.makePages() }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
