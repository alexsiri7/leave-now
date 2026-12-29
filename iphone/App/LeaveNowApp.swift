import Shared
import SwiftUI

@main
struct LeaveNowApp: App {
    var body: some Scene {
        WindowGroup { SharedApp().ignoresSafeArea() }
    }
}

/// All pages are shared with the Android app, in Kotlin.
struct SharedApp: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController { IphoneAppKt.MainViewController() }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
