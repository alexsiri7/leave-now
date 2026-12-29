import Shared
import SwiftUI

@main
struct LeaveNowApp: App {
    var body: some Scene {
        WindowGroup { SharedApp().ignoresSafeArea() }
    }
}

/// The page is in Kotlin, in `shared`.
struct SharedApp: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        IphoneAppKt.MainViewController(maps: Maps())
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
