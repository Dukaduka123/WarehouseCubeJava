import ExpoModulesCore

/// The box scanner as the app's screens see it: a view (the camera with the box drawn on it) and
/// the few things that are asked of it. The same on both phones; here over ARKit.
public class ScanBoxModule: Module {
    public func definition() -> ModuleDefinition {
        Name("ScanBox")

        /// Start again with nothing known of any box.
        AsyncFunction("reset") {
            ScanBoxView.current?.reset()
        }.runOnQueue(.main)

        /// Set a corner where the middle of the view points (1), or take the last one back (-1).
        AsyncFunction("corner") { (what: Int) in
            ScanBoxView.current?.corner(what)
        }.runOnQueue(.main)

        View(ScanBoxView.self) {
            Events("onShown", "onFailure")

            Prop("running") { (view: ScanBoxView, on: Bool) in
                view.setRunning(on)
            }
            Prop("mode") { (view: ScanBoxView, name: String) in
                view.setMode(name)
            }
            Prop("unit") { (view: ScanBoxView, sign: String) in
                view.setUnit(sign)
            }
            Prop("aim") { (view: ScanBoxView, on: Bool) in
                view.setAim(on)
            }
            Prop("tappable") { (view: ScanBoxView, on: Bool) in
                view.setTappable(on)
            }
            Prop("torch") { (view: ScanBoxView, on: Bool) in
                view.setTorch(on)
            }
        }
    }
}
