import UIKit

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?
    private let screen = ScanViewController()

    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        let window = UIWindow(frame: UIScreen.main.bounds)
        window.backgroundColor = Colors.bg
        window.rootViewController = screen
        window.makeKeyAndVisible()
        self.window = window
        return true
    }

    /// The page for phones opens the app with warehousecube://scan?u=…&t=…&id=…
    func application(_ app: UIApplication, open url: URL, options: [UIApplication.OpenURLOptionsKey: Any] = [:]) -> Bool {
        screen.link(url)
        return true
    }
}
