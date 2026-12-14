import SwiftUI
import MuvynKit

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController { MainViewControllerKt.MainViewController() }
    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

@main
struct MuvynApp: App {
    var body: some Scene {
        WindowGroup { ComposeView().ignoresSafeArea().onOpenURL { AppKt.handleUrl(url: $0.absoluteString) }.background(Color(red: 0.047, green: 0.051, blue: 0.063)) }
    }
}
