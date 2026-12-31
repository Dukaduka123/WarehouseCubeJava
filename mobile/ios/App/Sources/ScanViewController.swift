import ARKit
import AVFoundation
import Measure
import UIKit

/// What became of a size that was handed on: done or refused, and the sentence to show for it.
struct ScanAnswer {
    let ok: Bool
    let message: String
    /// For a pallet: whether the loading plan needs review because of the size.
    let review: Bool
}

/// Takes the sizes inside the app itself, in place of a computer on the network. Everything here is
/// called on the main thread, and `completion` is to be called there, once.
protocol ScanReceiver: AnyObject {
    /// The length unit of the project ("in", "ft", "cm", "m"), shown until the user chooses another.
    var lengthUnit: String { get }

    /// A box for the freight list.
    func addBox(name: String, code: String, quantity: Int, measurement: Measurement, completion: @escaping (ScanAnswer) -> Void)

    /// The size of the one thing the scanner was opened for. `check`: only say what would come of it.
    func measurePallet(label: String, measurement: Measurement, check: Bool, completion: @escaping (ScanAnswer) -> Void)
}

/// The one screen of the app: the camera with the box drawn on it, the size for confirmation, and
/// the link to the WarehouseCube computer the size is sent to.
final class ScanViewController: UIViewController, ScannerListener, UITextFieldDelegate {
    private enum Target { case none, request, new, pallet }

    private static let idleSeconds = 180.0
    private static let manualSteps = [
        "Aim the mark at a corner of the box where it meets the floor, then Set corner",
        "Now the next corner along the base",
        "Now the third corner of the base",
        "Now a top corner, straight above one of them"]

    private let scanner = Scanner()
    private let network = DispatchQueue(label: "com.warehousecube.scan.network")
    private let prefs = UserDefaults.standard
    private let lock = NSLock()
    private var latestShown: Shown?
    private var pendingShown = false
    private var active = false, appeared = false, arRunning = false, everRun = false, cameraAsked = false, torchOn = false
    private var lastActive = Date()

    private let sceneView = ARSCNView()
    private let overlay = OverlayView(frame: .zero)
    private let chipLabel = Views.label("", Fonts.regular(13), Colors.mutedFg)
    private let hintLabel = Views.label("", Fonts.medium(18), Colors.fg, .center)
    private var hintBox = UIView()
    private let progress = UIProgressView(progressViewStyle: .default)
    private let liveLabel = Views.label("", Fonts.numbers(17), Colors.fg, .center)
    private let toastLabel = Views.label("", Fonts.regular(15), Colors.fg, .center)
    private var toastBox = UIView()
    private var connectButton = ActionButton("Computer", false)
    private var torchButton = ActionButton("Light", false)
    private var rescanButton = ActionButton("Rescan", false)
    private var manualButton = ActionButton("Set corners by hand", false)
    private var confirmButton = ActionButton("Confirm Measurements", true)
    private var manualRow = UIStackView()
    private let top = UIStackView()
    private let controls = UIView()
    private let result = UIView()
    private let resultBody = UIStackView()
    private let notice = UIView()
    private let noticeTitle = Views.label("", Fonts.medium(20), Colors.fg)
    private let noticeBody = Views.label("", Fonts.regular(15), Colors.mutedFg)
    private var noticePrimary = ActionButton("", true)
    private var noticeSecondary = ActionButton("", false)

    private var unit = LengthUnit.of("in")
    private var unitChosen = false
    private var desk: DeskClient?
    private var deskToken = 0
    private var project: String?
    private var target = Target.none
    private var targetId = "", targetTitle = ""
    private var fixedTarget = false
    private var openedByLink = false
    private var pollToken = 0

    private var measured: Measurement?
    private var sendToken = 0
    private var adjusting = false, sending = false, sent = false, palletChecked = false
    private var note: String?
    private var noteOk = false
    private var nameField: UITextField?, codeField: UITextField?, quantityField: UITextField?
    private var sizeFields: [UITextField] = []
    private var keptName = "", keptCode = "", keptQuantity = "1"

    override var prefersStatusBarHidden: Bool { return true }
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { return .portrait }

    /// Set before the screen is shown: sizes go to it, and neither a computer nor the network is used.
    var receiver: ScanReceiver?
    /// With a receiver: what is measured; nil for new boxes, one after the other.
    var palletLabel: String?
    /// With a receiver: close this screen.
    var onClose: (() -> Void)?
    /// With a receiver: the device is held sideways, where the drawing over the picture would be wrong.
    private var sideways = false

    // ------------------------------------------------------------------ the screen

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = Colors.bg
        overrideUserInterfaceStyle = .dark

        sceneView.translatesAutoresizingMaskIntoConstraints = false
        sceneView.automaticallyUpdatesLighting = false
        sceneView.scene = SCNScene()
        sceneView.session.delegate = scanner
        sceneView.session.delegateQueue = scanner.queue
        scanner.listener = self
        view.addSubview(sceneView)
        overlay.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(overlay)
        pin(sceneView, view)
        pin(overlay, view)
        overlay.onTap = { [weak self] p in
            guard let self = self else { return }
            self.lastActive = Date()
            self.view.endEditing(true)
            if self.scanner.mode == .scan && self.result.isHidden {
                self.scanner.tap(p)                      // "measure this one"
            }
        }

        // ---- the top: what the size is for, the computer, the light; under it what to do next
        connectButton.action = { [weak self] in self?.computer() }
        torchButton.action = { [weak self] in
            guard let self = self else { return }
            self.torchOn = !self.torchOn
            self.torchButton.isSelected = self.torchOn
            Torch.set(self.torchOn)
        }
        connectButton.titleLabel?.font = Fonts.medium(14)
        torchButton.titleLabel?.font = Fonts.medium(14)
        connectButton.widthAnchor.constraint(equalToConstant: 96).isActive = true
        torchButton.widthAnchor.constraint(equalToConstant: 64).isActive = true
        chipLabel.numberOfLines = 3
        let chipBox = Views.padded(chipLabel, Colors.scrim, 12, 12, 8)
        var barViews: [UIView] = [chipBox, connectButton.tall(40), torchButton.tall(40)]
        if receiver != nil {
            let closeButton = ActionButton("Close", false) { [weak self] in self?.onClose?() }
            closeButton.titleLabel?.font = Fonts.medium(14)
            closeButton.widthAnchor.constraint(equalToConstant: 72).isActive = true
            barViews = [chipBox, torchButton.tall(44), closeButton.tall(44)]
        }
        let bar = Views.row(barViews, 8, false)
        bar.alignment = .top
        hintBox = Views.padded(hintLabel, Colors.scrim, 14, 14, 10)
        progress.progressTintColor = Colors.primary
        progress.trackTintColor = Colors.rgb(0xffffff, 0.2)
        toastBox = Views.padded(toastLabel, Colors.popover, 12, 14, 10, Colors.border)
        toastBox.isHidden = true
        top.axis = .vertical
        top.spacing = 10
        top.addArrangedSubview(bar)
        top.addArrangedSubview(hintBox)
        top.addArrangedSubview(progress)
        top.addArrangedSubview(toastBox)
        top.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(top)

        // ---- the bottom: the size as it stands, and what can be done
        rescanButton.action = { [weak self] in
            guard let self = self else { return }
            if self.scanner.mode == .pair {
                self.mode(.scan)
            } else {
                self.scanner.reset()
            }
        }
        manualButton.action = { [weak self] in
            guard let self = self else { return }
            self.scanner.reset()
            self.mode(self.scanner.mode == .manual ? .scan : .manual)
        }
        confirmButton.action = { [weak self] in
            guard let self = self else { return }
            let s = self.latest()
            var m: Measurement?
            if self.scanner.mode == .manual {
                if let box = s?.manualBox {
                    m = ManualBox.measurement(box)
                }
            } else {
                m = s?.measurement
            }
            if let m = m {
                self.openResult(m)
            }
        }
        let setCorner = ActionButton("Set corner", true) { [weak self] in self?.scanner.corner(1) }
        let undoCorner = ActionButton("Undo corner", false) { [weak self] in self?.scanner.corner(-1) }
        manualRow = Views.row([setCorner.tall(52), undoCorner.tall(52)])
        let pair = Views.row([rescanButton.tall(52), manualButton.tall(52)])
        let column = Views.column([liveLabel, manualRow, pair, confirmButton.tall(56)], 10)
        column.translatesAutoresizingMaskIntoConstraints = false
        controls.backgroundColor = Colors.card
        controls.layer.cornerRadius = 20
        controls.layer.maskedCorners = [.layerMinXMinYCorner, .layerMaxXMinYCorner]
        controls.translatesAutoresizingMaskIntoConstraints = false
        controls.addSubview(column)
        view.addSubview(controls)

        // ---- the sheet with the measured size
        let scroll = UIScrollView()
        scroll.translatesAutoresizingMaskIntoConstraints = false
        scroll.keyboardDismissMode = .interactive
        scroll.alwaysBounceVertical = false
        resultBody.axis = .vertical
        resultBody.spacing = 8
        resultBody.translatesAutoresizingMaskIntoConstraints = false
        scroll.addSubview(resultBody)
        result.backgroundColor = Colors.card
        result.layer.cornerRadius = 20
        result.layer.maskedCorners = [.layerMinXMinYCorner, .layerMaxXMinYCorner]
        result.translatesAutoresizingMaskIntoConstraints = false
        result.addSubview(scroll)
        result.isHidden = true
        view.addSubview(result)

        // ---- a notice in the middle: no camera, no ARKit, paused
        noticePrimary = ActionButton("", true)
        noticeSecondary = ActionButton("", false)
        let noticeColumn = Views.column([noticeTitle, noticeBody, noticePrimary.tall(52), noticeSecondary.tall(52)], 12)
        noticeColumn.translatesAutoresizingMaskIntoConstraints = false
        notice.backgroundColor = Colors.popover
        notice.layer.cornerRadius = 16
        notice.layer.borderWidth = 1
        notice.layer.borderColor = Colors.border.cgColor
        notice.translatesAutoresizingMaskIntoConstraints = false
        notice.addSubview(noticeColumn)
        notice.isHidden = true
        view.addSubview(notice)

        let safe = view.safeAreaLayoutGuide
        let fit = scroll.heightAnchor.constraint(equalTo: resultBody.heightAnchor, constant: 40)
        fit.priority = UILayoutPriority(250)
        NSLayoutConstraint.activate([
            top.topAnchor.constraint(equalTo: safe.topAnchor, constant: 8),
            top.leadingAnchor.constraint(equalTo: safe.leadingAnchor, constant: 12),
            top.trailingAnchor.constraint(equalTo: safe.trailingAnchor, constant: -12),

            controls.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            controls.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            controls.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            column.topAnchor.constraint(equalTo: controls.topAnchor, constant: 14),
            column.leadingAnchor.constraint(equalTo: controls.leadingAnchor, constant: 16),
            column.trailingAnchor.constraint(equalTo: controls.trailingAnchor, constant: -16),
            column.bottomAnchor.constraint(equalTo: safe.bottomAnchor, constant: -12),

            result.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            result.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            result.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            result.topAnchor.constraint(greaterThanOrEqualTo: safe.topAnchor, constant: 24),
            scroll.topAnchor.constraint(equalTo: result.topAnchor),
            scroll.leadingAnchor.constraint(equalTo: result.leadingAnchor),
            scroll.trailingAnchor.constraint(equalTo: result.trailingAnchor),
            scroll.bottomAnchor.constraint(equalTo: view.keyboardLayoutGuide.topAnchor),
            fit,
            resultBody.topAnchor.constraint(equalTo: scroll.contentLayoutGuide.topAnchor, constant: 20),
            resultBody.bottomAnchor.constraint(equalTo: scroll.contentLayoutGuide.bottomAnchor, constant: -20),
            resultBody.leadingAnchor.constraint(equalTo: scroll.frameLayoutGuide.leadingAnchor, constant: 16),
            resultBody.trailingAnchor.constraint(equalTo: scroll.frameLayoutGuide.trailingAnchor, constant: -16),

            notice.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            notice.leadingAnchor.constraint(equalTo: safe.leadingAnchor, constant: 20),
            notice.trailingAnchor.constraint(equalTo: safe.trailingAnchor, constant: -20),
            noticeColumn.topAnchor.constraint(equalTo: notice.topAnchor, constant: 20),
            noticeColumn.bottomAnchor.constraint(equalTo: notice.bottomAnchor, constant: -20),
            noticeColumn.leadingAnchor.constraint(equalTo: notice.leadingAnchor, constant: 20),
            noticeColumn.trailingAnchor.constraint(equalTo: notice.trailingAnchor, constant: -20)
        ])

        if let saved = prefs.string(forKey: "unit") {
            unit = LengthUnit.of(saved)
            unitChosen = true
        }
        if let receiver = receiver {
            if !unitChosen {
                unit = LengthUnit.of(receiver.lengthUnit)
            }
            if let label = palletLabel {
                target = .pallet
                targetId = label
                targetTitle = label
            } else {
                target = .new
            }
            fixedTarget = true
        } else if let kept = DeskAddress.parse(prefs.string(forKey: "desk") ?? "") {
            desk = DeskClient(kept)
            target = .new
        }
        chip(true)
        mode(.scan)

        let center = NotificationCenter.default
        center.addObserver(self, selector: #selector(becameActive), name: UIApplication.didBecomeActiveNotification, object: nil)
        center.addObserver(self, selector: #selector(resigned), name: UIApplication.willResignActiveNotification, object: nil)
    }

    private func pin(_ inner: UIView, _ outer: UIView) {
        NSLayoutConstraint.activate([
            inner.topAnchor.constraint(equalTo: outer.topAnchor),
            inner.bottomAnchor.constraint(equalTo: outer.bottomAnchor),
            inner.leadingAnchor.constraint(equalTo: outer.leadingAnchor),
            inner.trailingAnchor.constraint(equalTo: outer.trailingAnchor)
        ])
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        scanner.setViewport(view.bounds.size)
        if receiver != nil {
            lookUpright()
        }
    }

    /// An iPad may show this screen sideways: then ask to turn it, instead of drawing the box in a wrong place.
    private func lookUpright() {
        guard let held = view.window?.windowScene?.interfaceOrientation, held != .unknown else {
            return
        }
        let now = held != .portrait
        if now == sideways {
            return
        }
        sideways = now
        if now {
            stopAr()
            showNotice("Hold the device upright", "The scanner works in portrait only. Turn the device to go on.", "Close", { [weak self] in self?.onClose?() }, nil, nil)
        } else {
            hideNotice()
            startAr()
        }
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        if receiver != nil {
            appeared = false
            stopAr()                                       // the screen was closed: the camera is not needed any more
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        appeared = true
        active = UIApplication.shared.applicationState == .active
        lastActive = Date()
        if receiver != nil {
            lookUpright()
        }
        startAr()
        poll()
    }

    @objc private func becameActive() {
        active = true
        lastActive = Date()
        if appeared {
            startAr()
            poll()
        }
    }

    @objc private func resigned() {
        active = false
        stopAr()
    }

    // ------------------------------------------------------------------ a link from the page for phones

    /// warehousecube://scan?u=<address of the computer>&t=<request|new|pallet>&id=<what for>
    func link(_ url: URL) {
        guard url.scheme == "warehousecube", let parts = URLComponents(url: url, resolvingAgainstBaseURL: false) else {
            return
        }
        var values: [String: String] = [:]
        for item in parts.queryItems ?? [] {
            values[item.name] = item.value ?? ""
        }
        guard let address = DeskAddress.parse(values["u"] ?? "") else {
            toast("The link names no WarehouseCube computer on this network.")
            return
        }
        connect(address)
        let what = values["t"] ?? ""
        targetId = values["id"] ?? ""
        fixedTarget = false
        openedByLink = true
        if what == "pallet" && !targetId.isEmpty {
            target = .pallet
            targetTitle = targetId
            fixedTarget = true
        } else if what == "request" && !targetId.isEmpty {
            target = .request
            targetTitle = ""
        } else {
            target = .new
        }
        if isViewLoaded {
            chip(true)
            closeResult()
            scanner.reset()
            mode(.scan)
            poll()
        }
    }

    private func connect(_ address: DeskAddress) {
        desk = DeskClient(address)
        deskToken += 1
        prefs.set(address.base(), forKey: "desk")
        project = nil
    }

    // ------------------------------------------------------------------ the camera and ARKit

    private func startAr() {
        if !active || !appeared || arRunning || sideways {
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
            showNotice("This phone cannot measure a box", "The measuring needs ARKit world tracking, which this device does not support. "
                + "On the loader's page of WarehouseCube a box can still be measured from a photo.", "Close", { [weak self] in self?.hideNotice() }, nil, nil)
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
        hideNotice()
    }

    private func stopAr() {
        if !arRunning {
            return
        }
        arRunning = false
        if torchOn {
            torchOn = false
            torchButton.isSelected = false
            Torch.set(false)
        }
        sceneView.session.pause()                          // gives the camera and the sensors back
        UIApplication.shared.isIdleTimerDisabled = false
    }

    private func noCamera() {
        showNotice("The camera is needed to measure", "The app measures a box by looking at it with the camera. The picture stays on this phone: "
            + "nothing of it is stored or sent. Without the camera there is nothing the app can do.", "Open the app's settings", {
                if let url = URL(string: UIApplication.openSettingsURLString) {
                    UIApplication.shared.open(url)
                }
            }, nil, nil)
    }

    private func showNotice(_ title: String, _ body: String, _ first: String, _ onFirst: @escaping () -> Void, _ second: String?, _ onSecond: (() -> Void)?) {
        noticeTitle.text = title
        noticeBody.text = body
        noticePrimary.setTitle(first, for: .normal)
        noticePrimary.action = onFirst
        noticeSecondary.isHidden = second == nil
        if let second = second {
            noticeSecondary.setTitle(second, for: .normal)
            noticeSecondary.action = onSecond
        }
        notice.isHidden = false
        controls.isHidden = true
        hintBox.isHidden = true
        progress.isHidden = true
    }

    private func hideNotice() {
        if !notice.isHidden {
            notice.isHidden = true
            hintBox.isHidden = false
            progress.isHidden = false
            if result.isHidden {
                controls.isHidden = false
            }
        }
    }

    // ------------------------------------------------------------------ from the camera's queue

    private func latest() -> Shown? {
        lock.lock()
        defer { lock.unlock() }
        return latestShown
    }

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
                self.showNotice("The camera stopped", why, "Try again", { [weak self] in
                    self?.hideNotice()
                    self?.everRun = false
                    self?.startAr()
                }, nil, nil)
            }
        }
    }

    // ------------------------------------------------------------------ what the screen says

    private func mode(_ mode: Scanner.Mode) {
        scanner.setMode(mode)
        let byHand = mode == .manual, pair = mode == .pair
        manualRow.isHidden = !byHand
        manualButton.isHidden = pair
        manualButton.setTitle(byHand ? "Find it automatically" : "Set corners by hand", for: .normal)
        confirmButton.isHidden = pair
        rescanButton.setTitle(pair ? "Stop looking" : "Rescan", for: .normal)
        progress.alpha = mode == .scan ? 1 : 0
        confirmButton.isEnabled = false
        liveLabel.text = ""
    }

    private func render(_ s: Shown) {
        let mode = scanner.mode
        let sheet = !result.isHidden
        if s.corners != nil || sheet || !notice.isHidden {
            lastActive = Date()
        } else if Date().timeIntervalSince(lastActive) > ScanViewController.idleSeconds && arRunning {
            stopAr()
            showNotice("Paused", "The camera was switched off to spare the battery: no box was in view for three minutes.", "Continue", { [weak self] in
                self?.lastActive = Date()
                self?.hideNotice()
                self?.startAr()
            }, nil, nil)
            return
        }
        overlay.show(s, unit, !sheet && (mode == .manual || mode == .scan && s.corners == nil))
        if sheet {
            return                                         // the size on the sheet stands; the picture behind it goes on
        }
        if mode == .pair {
            hintLabel.text = "Point the camera at the code on the computer's screen"
            hintLabel.textColor = Colors.fg
            if let code = s.code {
                if let address = DeskAddress.parse(code) {
                    connect(address)
                    target = .new
                    fixedTarget = false
                    chip(true)
                    self.mode(.scan)
                    toast("Connected to " + address.shown())
                    poll()
                } else {
                    liveLabel.text = "That code is not an address of WarehouseCube"
                }
            }
            return
        }
        if mode == .manual {
            let set = (s.manualPoints?.count ?? 0) / 3
            hintLabel.text = s.manualRefusal ?? (s.manualDone ? "Check the frame against the box, then confirm" : ScanViewController.manualSteps[min(3, set)])
            hintLabel.textColor = s.manualRefusal != nil ? Colors.yellow : Colors.fg
            confirmButton.isEnabled = s.manualDone
            liveLabel.text = s.manualDone ? sizes(s.a, s.b, s.h) : set >= 3 ? base(s.a, s.b) : ""
            return
        }
        hintLabel.text = s.hint
        hintLabel.textColor = s.look == .stable ? Colors.green : s.look == .unreliable ? Colors.red : Colors.fg
        progress.setProgress(Float(max(0, min(1, s.progress))), animated: false)
        confirmButton.isEnabled = s.measurement != nil
        if s.corners == nil {
            liveLabel.text = s.depth ? "" : "This phone has no depth sensor: the box needs print or labels to be found"
        } else if let m = s.measurement {
            liveLabel.text = sizes(m.length, m.width, m.height)
        } else {
            liveLabel.text = "Measuring…"
        }
    }

    /// A text that may be missing, as a text.
    private func text(_ s: String?) -> String {
        return s ?? ""
    }

    private func sizes(_ a: Double, _ b: Double, _ h: Double) -> String {
        return unit.format(max(a, b)) + "  ×  " + unit.format(min(a, b)) + "  ×  " + unit.format(h)
    }

    private func base(_ a: Double, _ b: Double) -> String {
        return unit.format(max(a, b)) + "  ×  " + unit.format(min(a, b))
    }

    private func toast(_ words: String) {
        toastLabel.text = words
        toastBox.isHidden = false
        toastBox.alpha = 1
        let shownWords = words
        DispatchQueue.main.asyncAfter(deadline: .now() + 3.5) { [weak self] in
            guard let self = self, self.toastLabel.text == shownWords else { return }
            self.toastBox.isHidden = true
        }
    }

    // ------------------------------------------------------------------ the computer

    private func computer() {
        guard let client = desk else {
            mode(.pair)
            return
        }
        let name = project ?? ""
        showNotice("Computer", "Connected to WarehouseCube at " + client.address().shown() + (name.isEmpty ? "" : ", project " + name)
            + ". A size you confirm is sent there.", "Read another code", { [weak self] in
                self?.hideNotice()
                self?.mode(.pair)
            }, "Disconnect", { [weak self] in
                guard let self = self else { return }
                self.desk = nil
                self.deskToken += 1
                self.project = nil
                self.target = .none
                self.fixedTarget = false
                self.prefs.removeObject(forKey: "desk")
                self.chip(true)
                self.hideNotice()
            })
    }

    /// Ask the computer every three seconds what it waits for.
    private func poll() {
        if receiver != nil {
            return
        }
        pollToken += 1
        let token = pollToken
        if let client = desk, active, !sending {
            let deskAt = deskToken
            network.async {
                let state = client.state()
                DispatchQueue.main.async {
                    if deskAt != self.deskToken {
                        return
                    }
                    if state.ok {
                        self.project = state.project
                        if !self.unitChosen, let sign = state.lengthUnit {
                            self.unit = LengthUnit.of(sign)
                        }
                        if !self.fixedTarget && self.result.isHidden {
                            if let scan = state.scan {
                                self.target = .request
                                self.targetId = self.text(scan.id)
                                self.targetTitle = self.text(scan.title)
                            } else {
                                self.target = .new
                            }
                        }
                        self.chip(true)
                    } else {
                        self.chip(false)
                    }
                }
            }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 3) { [weak self] in
            if let self = self, token == self.pollToken {
                self.poll()
            }
        }
    }

    private func chip(_ reached: Bool) {
        var words: String
        if let client = desk {
            if !reached {
                words = "The computer at " + client.address().shown() + " is not reached"
            } else if target == .request {
                words = "For the computer: " + (targetTitle.isEmpty ? "the size it waits for" : targetTitle)
            } else if target == .pallet {
                words = "Measured size of " + targetTitle
            } else {
                let name = project ?? ""
                words = "A new line of the freight list" + (name.isEmpty ? "" : " · " + name)
            }
        } else if receiver != nil {
            words = target == .pallet ? "Measured size of " + targetTitle : "A new line of the freight list"
        } else {
            words = "No computer connected: the size is shown here only"
        }
        chipLabel.text = words
        chipLabel.textColor = desk != nil && !reached ? Colors.yellow : Colors.mutedFg
    }

    // ------------------------------------------------------------------ the measured size

    private func openResult(_ m: Measurement) {
        measured = m
        sendToken += 1
        adjusting = false
        sending = false
        sent = false
        palletChecked = false
        note = nil
        controls.isHidden = true
        top.isHidden = true
        result.isHidden = false
        buildResult()
    }

    private func closeResult() {
        keep()
        result.isHidden = true
        top.isHidden = false
        if notice.isHidden {
            controls.isHidden = false
        }
        view.endEditing(true)
    }

    private func keep() {
        if let name = nameField, let code = codeField, let quantity = quantityField {
            keptName = name.text ?? ""
            keptCode = code.text ?? ""
            keptQuantity = quantity.text ?? ""
        }
    }

    private func add(_ v: UIView, _ topSpace: CGFloat) {
        if let last = resultBody.arrangedSubviews.last {
            resultBody.setCustomSpacing(topSpace, after: last)
        }
        resultBody.addArrangedSubview(v)
    }

    private func valueRow(_ name: String, _ value: UIView) -> UIStackView {
        let label = Views.label(name, Fonts.regular(16), Colors.mutedFg)
        label.setContentHuggingPriority(UILayoutPriority(200), for: .horizontal)
        value.setContentHuggingPriority(UILayoutPriority(750), for: .horizontal)
        let row = Views.row([label, value], 8, false)
        row.alignment = .center
        return row
    }

    private func callout(_ words: String, _ ok: Bool) -> UIView {
        let color = ok ? Colors.success : Colors.yellow
        return Views.padded(Views.label(words, Fonts.regular(14), Colors.fg), color.withAlphaComponent(0.14), 10, 12, 10, color.withAlphaComponent(0.5))
    }

    private func buildResult() {
        keep()
        for v in resultBody.arrangedSubviews {
            resultBody.removeArrangedSubview(v)
            v.removeFromSuperview()
        }
        nameField = nil
        codeField = nil
        quantityField = nil
        sizeFields = []
        guard let m = measured else {
            return
        }
        add(Views.label("Measured size", Fonts.medium(20), Colors.fg), 0)
        add(Views.label(chipLabel.text ?? "", Fonts.regular(13), Colors.mutedFg), 2)

        var unitButtons: [UIView] = []
        for sign in ["in", "ft", "cm", "m"] {
            let u = LengthUnit.of(sign)
            let words = u.sign == "in" ? "inches" : u.sign == "ft" ? "feet" : u.sign == "cm" ? "centimeters" : "meters"
            let b = ActionButton(words, false) { [weak self] in
                guard let self = self else { return }
                if self.adjusting && !self.apply() {
                    return
                }
                self.unit = u
                self.unitChosen = true
                self.prefs.set(u.sign, forKey: "unit")
                self.buildResult()
            }
            b.titleLabel?.font = Fonts.medium(13)
            b.isSelected = u.sign == unit.sign
            unitButtons.append(b.tall(40))
        }
        add(Views.row(unitButtons, 6), 12)

        let names = ["Length", "Width", "Height"]
        let values = [m.length, m.width, m.height]
        for i in 0..<3 {
            if adjusting {
                let field = Views.field(LengthUnit.number(unit.fromMeters(values[i]), unit.places), "", .decimalPad, true)
                field.textAlignment = .right
                field.delegate = self
                field.widthAnchor.constraint(equalToConstant: 150).isActive = true
                sizeFields.append(field)
                add(valueRow(names[i] + " (" + unit.sign + ")", field), i == 0 ? 12 : 6)
            } else {
                add(valueRow(names[i], Views.label(unit.format(values[i]), Fonts.numbers(22), Colors.fg, .right)), i == 0 ? 14 : 8)
            }
        }
        if !adjusting {
            let v = m.cubicMeters()
            add(valueRow("Volume", Views.label(LengthUnit.number(m.cubicFeet(), 2) + " ft\u{00b3}", Fonts.numbers(22), Colors.fg, .right)), 8)
            let other = (unit.sign == "ft" || unit.sign == "m") ? LengthUnit.of("in") : unit
            add(Views.label(LengthUnit.number(v, 4) + " m\u{00b3}  ·  " + other.formatVolume(v), Fonts.numbers(13), Colors.mutedFg, .right), 0)
            add(valueRow("Scan quality", Views.label(m.quality.label, Fonts.numbers(22), Colors.fg, .right)), 8)
            if m.spread != nil {
                add(Views.label("The looks of this scan lay within ±" + unit.format(m.worstSpread()) + " of each other (" + String(m.looks)
                    + " looks). That says how steady the scan was, not how exact it is: check a box against a tape measure now and then.",
                    Fonts.regular(13), Colors.mutedFg), 8)
            }
            let quality = m.quality.key
            if quality == "low" {
                add(callout("The scan was not steady yet when it was confirmed. Scan again and move slowly around the box for a better size.", false), 10)
            } else if quality == "manual" {
                add(callout("From corners set by hand. The size is as good as the corners were set.", false), 10)
            } else if quality == "adjusted" {
                add(callout("The numbers were changed by hand after the scan.", false), 10)
            }
        }
        if target == .new && (desk != nil || receiver != nil) && !adjusting && !sent {
            let name = Views.field(keptName, "Name of the box", .default, false)
            name.autocapitalizationType = .sentences
            let code = Views.field(keptCode, "Code or SKU (optional)", .default, false)
            code.autocapitalizationType = .none
            let quantity = Views.field(keptQuantity, "Quantity", .numberPad, true)
            name.delegate = self
            code.delegate = self
            quantity.delegate = self
            quantity.widthAnchor.constraint(equalToConstant: 110).isActive = true
            nameField = name
            codeField = code
            quantityField = quantity
            add(name, 14)
            add(Views.row([code, quantity], 8, false), 8)
        }
        if let note = note {
            add(callout(note, noteOk), 12)
        }
        if adjusting {
            add(ActionButton("Use these numbers", true) { [weak self] in
                guard let self = self else { return }
                if self.apply() {
                    self.adjusting = false
                    self.view.endEditing(true)
                    self.buildResult()
                }
            }.tall(56), 14)
            add(ActionButton("Back to the scanned size", false) { [weak self] in
                guard let self = self else { return }
                self.adjusting = false
                self.note = nil
                self.view.endEditing(true)
                self.buildResult()
            }.tall(56), 8)
            return
        }
        let ok = ActionButton(sending ? "Sending…" : target == .pallet && palletChecked ? "Record this size" : "Confirm Measurements", true) { [weak self] in
            self?.send()
        }
        ok.isEnabled = !sending && !sent
        let next = ActionButton("Scan Next Box", sent) { [weak self] in self?.again(true) }
        let onlyOne = receiver != nil && target == .pallet   // one thing is measured: there is no next one
        if sent && onlyOne {
            // "Done", below, is what is left to do
        } else if sent {
            add(next.tall(56), 14)
        } else {
            add(ok.tall(56), 14)
        }
        let adjust = ActionButton("Adjust Measurements", false) { [weak self] in
            guard let self = self else { return }
            self.adjusting = true
            self.note = nil
            self.palletChecked = false
            self.buildResult()
        }
        adjust.isEnabled = !sending && !sent
        let againButton = ActionButton("Scan Again", false) { [weak self] in self?.again(false) }
        againButton.isEnabled = !sending
        add(Views.row([adjust.tall(52), againButton.tall(52)]), 8)
        let cancel = ActionButton(sent ? "Done" : "Cancel", sent && onlyOne) { [weak self] in
            guard let self = self else { return }
            if self.sent, let close = self.onClose {
                close()
            } else {
                self.closeResult()
            }
        }
        if sent || onlyOne {
            add(cancel.tall(52), 8)
        } else {
            add(Views.row([next.tall(52), cancel.tall(52)]), 8)
        }
    }

    /// Take the numbers typed over the scanned ones; false, with a note, when they are no size.
    private func apply() -> Bool {
        guard let m = measured, sizeFields.count == 3 else {
            return true
        }
        var v = [Double](repeating: 0, count: 3)
        for i in 0..<3 {
            let typed = (sizeFields[i].text ?? "").trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: ".")
            let number = Double(typed) ?? Double.nan
            v[i] = unit.toMeters(number)
            if !(v[i] >= 0.01 && v[i] <= 4.0) {
                note = "Length, width and height are needed: all three, between 1 cm and 4 m."
                noteOk = false
                buildResult()
                return false
            }
        }
        if abs(v[0] - m.length) > 5e-4 || abs(v[1] - m.width) > 5e-4 || abs(v[2] - m.height) > 5e-4 {
            measured = m.adjusted(v[0], v[1], v[2])
        }
        note = nil
        return true
    }

    private func again(_ next: Bool) {
        if next {
            keptName = ""
            keptCode = ""
            keptQuantity = "1"
            nameField = nil
        }
        closeResult()
        scanner.reset()
        if scanner.mode == .manual {
            mode(.manual)
        }
        poll()
    }

    private func send() {
        guard let m = measured else {
            return
        }
        if receiver == nil && (desk == nil || target == .none) {
            let words = "Length " + unit.format(m.length) + ", width " + unit.format(m.width) + ", height " + unit.format(m.height)
                + ", volume " + LengthUnit.number(m.cubicFeet(), 2) + " ft\u{00b3} (" + LengthUnit.number(m.cubicMeters(), 4) + " m\u{00b3})"
            UIPasteboard.general.string = words
            note = "Copied. No computer is connected, so the size is recorded nowhere: tap Computer on the camera screen to connect."
            noteOk = true
            sent = true
            buildResult()
            return
        }
        keep()
        let name = keptName.trimmingCharacters(in: .whitespaces), code = keptCode.trimmingCharacters(in: .whitespaces)
        var quantity = 1
        if target == .new {
            quantity = Int(keptQuantity.trimmingCharacters(in: .whitespaces)) ?? 0
            if name.isEmpty || quantity < 1 || quantity > 9999 {
                note = name.isEmpty ? "Give the box a name, so that it can be found in the freight list." : "The quantity is a whole number from 1 to 9999."
                noteOk = false
                buildResult()
                return
            }
        }
        sending = true
        note = nil
        view.endEditing(true)
        buildResult()
        let what = target
        let id = targetId
        let check = what == .pallet && !palletChecked
        let pieces = quantity
        let token = sendToken
        if let receiver = receiver {
            let back: (ScanAnswer) -> Void = { [weak self] a in self?.answered(a, check, token) }
            if what == .pallet {
                receiver.measurePallet(label: id, measurement: m, check: check, completion: back)
            } else {
                receiver.addBox(name: name, code: code, quantity: pieces, measurement: m, completion: back)
            }
            return
        }
        guard let client = desk else {
            return
        }
        network.async {
            let a = what == .request ? client.answerScan(id, m) : what == .pallet ? client.measurePallet(id, m, check) : client.addBox(name, code, pieces, nil, m)
            DispatchQueue.main.async {
                self.answered(ScanAnswer(ok: a.ok, message: self.text(a.message), review: a.review), check, token)
            }
        }
    }

    private func answered(_ a: ScanAnswer, _ check: Bool, _ token: Int) {
        if token != sendToken {
            return
        }
        sending = false
        note = a.message
        noteOk = a.ok
        if a.ok && check {
            palletChecked = true                           // it was said what the plan makes of it; recording is the next tap
            note = a.message + " Nothing is recorded yet."
            noteOk = !a.review
        } else if a.ok {
            sent = true
        }
        buildResult()
    }

    func textFieldShouldReturn(_ textField: UITextField) -> Bool {
        textField.resignFirstResponder()
        return true
    }
}
