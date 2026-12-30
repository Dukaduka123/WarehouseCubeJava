import ARKit
import AVFoundation
import ExpoModulesCore
import UIKit

/// The camera with the box drawn on it, as a view of the app's screen. The screen itself (buttons,
/// the sheet with the size, the link to the computer) is the same code on both phones and is told
/// here ten times a second what the camera sees.
final class ScanBoxView: ExpoView, ScannerListener {
    /// The view that is on the screen now: what the module's functions are meant for.
    static weak var current: ScanBoxView?

    let onShown = EventDispatcher()
    let onFailure = EventDispatcher()

    private let scanner = Scanner()
    private let sceneView = ARSCNView()
    private let overlay = OverlayView(frame: .zero)
    private let lock = NSLock()
    private var latestShown: Shown?
    private var pendingShown = false
    private var lastTold = 0.0

    private var wanted = false, active = true, arRunning = false, everRun = false, cameraAsked = false
    private var torchOn = false
    private var aim = true, tappable = true
    private var unit = LengthUnit.of("in")

    required init(appContext: AppContext? = nil) {
        super.init(appContext: appContext)
        clipsToBounds = true
        backgroundColor = Colors.bg
        sceneView.frame = bounds
        sceneView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        sceneView.automaticallyUpdatesLighting = false
        sceneView.scene = SCNScene()
        sceneView.session.delegate = scanner
        sceneView.session.delegateQueue = scanner.queue
        scanner.listener = self
        addSubview(sceneView)
        overlay.frame = bounds
        overlay.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        addSubview(overlay)
        overlay.onTap = { [weak self] p in
            guard let self = self else { return }
            if self.tappable && self.scanner.mode == .scan {
                self.scanner.tap(p)                      // "measure this one"
            }
        }
        active = UIApplication.shared.applicationState != .background
        let center = NotificationCenter.default
        center.addObserver(self, selector: #selector(becameActive), name: UIApplication.didBecomeActiveNotification, object: nil)
        center.addObserver(self, selector: #selector(resigned), name: UIApplication.willResignActiveNotification, object: nil)
        ScanBoxView.current = self
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        scanner.setViewport(bounds.size)
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window == nil {
            stopAr()
        } else {
            ScanBoxView.current = self
            startAr()
        }
    }

    @objc private func becameActive() {
        active = true
        startAr()
    }

    @objc private func resigned() {
        active = false
        stopAr()
    }

    // ------------------------------------------------------------------ what the screen asks for

    func setRunning(_ on: Bool) {
        wanted = on
        if on {
            startAr()
        } else {
            stopAr()
        }
    }

    func setMode(_ name: String) {
        let mode: Scanner.Mode = name == "manual" ? .manual : name == "pair" ? .pair : name == "hold" ? .hold : .scan
        if mode != scanner.mode {
            scanner.setMode(mode)
        }
    }

    func setUnit(_ sign: String) {
        unit = LengthUnit.of(sign)
    }

    func setAim(_ on: Bool) {
        aim = on
    }

    func setTappable(_ on: Bool) {
        tappable = on
    }

    func setTorch(_ on: Bool) {
        torchOn = on
        if arRunning {
            Torch.set(on)
        }
    }

    func reset() {
        scanner.reset()
    }

    func corner(_ what: Int) {
        scanner.corner(what)
    }

    // ------------------------------------------------------------------ the camera and ARKit

    private func fail(_ kind: String, _ title: String, _ message: String) {
        onFailure(["kind": kind, "title": title, "message": message])
    }

    private func startAr() {
        if !wanted || !active || window == nil || arRunning {
            return
        }
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            break
        case .notDetermined:
            if !cameraAsked {
                cameraAsked = true
                AVCaptureDevice.requestAccess(for: .video) { [weak self] ok in
                    DispatchQueue.main.async {
                        if ok {
                            self?.startAr()
                        } else {
                            self?.noCamera()
                        }
                    }
                }
            }
            return
        default:
            noCamera()
            return
        }
        if !ARWorldTrackingConfiguration.isSupported {
            fail("unsupported", "This phone cannot measure a box", "The measuring needs ARKit world tracking, which this device does not support. "
                + "On the loader's page of WarehouseCube a box can still be measured from a photo.")
            return
        }
        let config = ARWorldTrackingConfiguration()
        let depth = ARWorldTrackingConfiguration.supportsFrameSemantics(.sceneDepth)
        if depth {
            config.frameSemantics.insert(.sceneDepth)      // the LiDAR sensor's depth image, as measured, not smoothed over time
        }
        config.planeDetection = [.horizontal]
        config.isLightEstimationEnabled = true
        config.worldAlignment = .gravity                   // the world's Y axis points up
        scanner.depthSupported = depth
        sceneView.session.run(config, options: everRun ? [] : [.resetTracking, .removeExistingAnchors])
        everRun = true
        arRunning = true
        UIApplication.shared.isIdleTimerDisabled = true
        if torchOn {
            Torch.set(true)
        }
    }

    private func stopAr() {
        if !arRunning {
            return
        }
        arRunning = false
        if torchOn {
            Torch.set(false)
        }
        sceneView.session.pause()                          // gives the camera and the sensors back
        UIApplication.shared.isIdleTimerDisabled = false
    }

    private func noCamera() {
        fail("camera", "The camera is needed to measure", "The app measures a box by looking at it with the camera. The picture stays on this phone: "
            + "nothing of it is stored or sent. Without the camera there is nothing the app can do.")
    }

    // ------------------------------------------------------------------ from the camera's queue

    func shown(_ s: Shown) {
        lock.lock()
        latestShown = s
        let post = !pendingShown
        pendingShown = true
        lock.unlock()
        if post {
            DispatchQueue.main.async {
                self.lock.lock()
                self.pendingShown = false
                let now = self.latestShown
                self.lock.unlock()
                if let now = now {
                    self.render(now)
                }
            }
        }
    }

    func failed(_ why: String) {
        DispatchQueue.main.async {
            if self.arRunning {
                self.stopAr()
                self.everRun = false
                self.fail("stopped", "The camera stopped", why)
            }
        }
    }

    private func render(_ s: Shown) {
        if !arRunning {
            return
        }
        overlay.show(s, unit, aim)
        // the screen is told ten times a second, and at once when a code was read
        let now = CACurrentMediaTime()
        if s.code == nil && now - lastTold < 0.1 {
            return
        }
        lastTold = now
        onShown(ScanBoxView.told(s, scanner.mode))
    }

    private static func told(_ m: Measurement?) -> Any {
        guard let m = m else {
            return NSNull()
        }
        var out: [String: Any] = [
            "length": m.length, "width": m.width, "height": m.height,
            "quality": m.quality.key, "qualityLabel": m.quality.label, "looks": m.looks
        ]
        if m.spread != nil {
            out["spread"] = m.worstSpread()
        } else {
            out["spread"] = NSNull()
        }
        return out
    }

    private static func told(_ s: Shown, _ mode: Scanner.Mode) -> [String: Any] {
        let look = s.look == .stable ? "stable" : s.look == .unreliable ? "unreliable" : s.look == .scanning ? "scanning" : "searching"
        var out: [String: Any] = [
            "look": look, "hint": s.hint, "progress": s.progress, "box": s.corners != nil,
            "a": s.a, "b": s.b, "h": s.h, "depth": s.depth, "tracking": s.tracking,
            "measurement": told(s.measurement)
        ]
        if mode == .manual {
            var manual: [String: Any] = ["set": (s.manualPoints?.count ?? 0) / 3, "done": s.manualDone]
            if let refusal = s.manualRefusal {
                manual["refusal"] = refusal
            } else {
                manual["refusal"] = NSNull()
            }
            if let box = s.manualBox {
                manual["measurement"] = told(ManualBox.measurement(box))
            } else {
                manual["measurement"] = NSNull()
            }
            out["manual"] = manual
        } else {
            out["manual"] = NSNull()
        }
        if let code = s.code {
            out["code"] = code
        } else {
            out["code"] = NSNull()
        }
        return out
    }
}
