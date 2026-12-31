import SceneKit
import SwiftUI
import WarehouseCubeKit

#if os(iOS)
typealias ViewerRepresentable = UIViewRepresentable
#else
typealias ViewerRepresentable = NSViewRepresentable
#endif

/// The 3D picture itself. What it is given is handed to the stage, which compares it with what it shows:
/// an update of SwiftUI alone builds nothing.
struct ViewerSceneView: ViewerRepresentable {
    let stage: ViewerStage
    let feed: ViewerFeed
    /// The owner has something to do for the keys of `ViewerKey` now.
    let keys: Bool
    let onSelect: (Int?) -> Void
    let onKey: (ViewerKey) -> Bool

    private func make() -> ViewerCanvas {
        let v = ViewerCanvas(frame: .zero, options: nil)
        v.scene = stage.drawing.scene
        v.pointOfView = stage.drawing.cameraNode
        v.antialiasingMode = .multisampling4X
        v.autoenablesDefaultLighting = false
        v.allowsCameraControl = false
        v.rendersContinuously = false
        v.isJitteringEnabled = false
        v.stage = stage
        v.prepare()
        stage.onGround = { [weak v] color in
            v?.backgroundColor = color
        }
        return v
    }

    private func update(_ v: ViewerCanvas) {
        stage.onSelect = onSelect
        stage.onKey = onKey
        v.takeKeys(keys)
        stage.take(feed)
    }

    #if os(iOS)
    func makeUIView(context: Context) -> ViewerCanvas {
        return make()
    }

    func updateUIView(_ view: ViewerCanvas, context: Context) {
        update(view)
    }
    #else
    func makeNSView(context: Context) -> ViewerCanvas {
        return make()
    }

    func updateNSView(_ view: ViewerCanvas, context: Context) {
        update(view)
    }

    static func dismantleNSView(_ view: ViewerCanvas, coordinator: ()) {
        view.takeKeys(false)
    }
    #endif
}

#if os(iOS)

private final class ViewerTouches: NSObject, UIGestureRecognizerDelegate {
    /// Two fingers move and zoom at the same time.
    func gestureRecognizer(_ one: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
        return one.view === other.view && (one is UIPinchGestureRecognizer || other is UIPinchGestureRecognizer)
    }

    /// A page the view stands in does not scroll while a finger turns the view.
    func gestureRecognizer(_ one: UIGestureRecognizer, shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool {
        return other is UIPanGestureRecognizer && other.view is UIScrollView
    }
}

/// The view on iPhone and iPad: one finger turns, two move, pinching zooms, a tap picks. With a mouse or
/// trackpad the right button (or Shift) moves and scrolling zooms.
final class ViewerCanvas: SCNView {
    weak var stage: ViewerStage?
    private let touches = ViewerTouches()
    private var fingers = 0
    private var takesKeys = false

    func prepare() {
        isMultipleTouchEnabled = true
        let pan = UIPanGestureRecognizer(target: self, action: #selector(panned))
        pan.maximumNumberOfTouches = 2
        pan.delegate = touches
        addGestureRecognizer(pan)

        let pinch = UIPinchGestureRecognizer(target: self, action: #selector(pinched))
        pinch.delegate = touches
        addGestureRecognizer(pinch)

        let wheel = UIPanGestureRecognizer(target: self, action: #selector(scrolled))
        wheel.allowedScrollTypesMask = .all
        wheel.allowedTouchTypes = []
        wheel.delegate = touches
        addGestureRecognizer(wheel)

        addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(tapped)))
        addGestureRecognizer(UIHoverGestureRecognizer(target: self, action: #selector(hovered)))
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        stage?.resize(Double(bounds.width), Double(bounds.height))
    }

    private func step(_ g: UIPanGestureRecognizer) -> CGPoint? {
        guard g.state == .began || g.state == .changed else {
            return nil
        }
        let by: CGPoint = g.translation(in: self)
        g.setTranslation(.zero, in: self)
        return by
    }

    @objc private func panned(_ g: UIPanGestureRecognizer) {
        guard let by = step(g) else {
            fingers = 0
            return
        }
        // a finger that comes or goes shifts the middle of the touch: that is no movement
        let now: Int = g.numberOfTouches
        let shifted: Bool = fingers != 0 && fingers != now
        fingers = now
        if shifted {
            return
        }
        let keys: UIKeyModifierFlags = g.modifierFlags
        let modifier: Bool = keys.contains(.shift) || keys.contains(.control) || keys.contains(.command)
        let second: Bool = g.buttonMask.contains(.secondary)
        if now >= 2 || second != modifier {
            stage?.move(Double(by.x), Double(by.y))
        } else {
            stage?.turn(Double(by.x), Double(by.y))
        }
    }

    @objc private func scrolled(_ g: UIPanGestureRecognizer) {
        if let by = step(g) {
            stage?.zoom(exp(-Double(by.y) * 0.005))
        }
    }

    @objc private func pinched(_ g: UIPinchGestureRecognizer) {
        if g.state == .began || g.state == .changed {
            stage?.zoom(1 / Double(g.scale))
            g.scale = 1
        }
    }

    @objc private func tapped(_ g: UITapGestureRecognizer) {
        becomeFirstResponder()
        let p: CGPoint = g.location(in: self)
        stage?.tap(Double(p.x), Double(p.y))
    }

    @objc private func hovered(_ g: UIHoverGestureRecognizer) {
        if g.state == .began || g.state == .changed {
            let p: CGPoint = g.location(in: self)
            stage?.hover(Double(p.x), Double(p.y))
        } else {
            stage?.left()
        }
    }

    // ---- a keyboard: only while this view has it, so never while somebody types

    override var canBecomeFirstResponder: Bool {
        return true
    }

    func takeKeys(_ on: Bool) {
        if takesKeys == on {
            return
        }
        takesKeys = on
        if on {
            DispatchQueue.main.async { [weak self] in
                guard let me = self, me.takesKeys, me.uncovered() else {
                    return
                }
                me.becomeFirstResponder()
            }
        }
    }

    /// Can the user touch the view, or does something lie over it?
    private func uncovered() -> Bool {
        guard let w = window else {
            return false
        }
        let middle: CGPoint = convert(CGPoint(x: bounds.midX, y: bounds.midY), to: w)
        return w.hitTest(middle, with: nil) === self
    }

    private static let KEYS: [(input: String, flags: UIKeyModifierFlags, key: ViewerKey)] = [
        (UIKeyCommand.inputRightArrow, [], .next),
        (UIKeyCommand.inputDownArrow, [], .next),
        (UIKeyCommand.inputLeftArrow, [], .previous),
        (UIKeyCommand.inputUpArrow, [], .previous),
        (UIKeyCommand.inputHome, [], .first),
        (UIKeyCommand.inputEnd, [], .last),
        (" ", [], .play),
        ("z", .command, .undo),
        ("z", [.command, .shift], .redo),
        ("y", .command, .redo)
    ]

    override var keyCommands: [UIKeyCommand]? {
        if !takesKeys {
            return nil
        }
        return ViewerCanvas.KEYS.map { k in
            let c = UIKeyCommand(input: k.input, modifierFlags: k.flags, action: #selector(keyed))
            c.wantsPriorityOverSystemBehavior = true
            return c
        }
    }

    @objc private func keyed(_ c: UIKeyCommand) {
        guard uncovered() else {
            return
        }
        for k in ViewerCanvas.KEYS where k.input == c.input && k.flags == c.modifierFlags {
            _ = stage?.onKey(k.key)
            return
        }
    }
}

#else

/// The view on the Mac: dragging turns, the right button (or Shift) moves, the wheel, the trackpad and the
/// middle button zoom, a click picks.
final class ViewerCanvas: SCNView {
    weak var stage: ViewerStage?
    private var tracking: NSTrackingArea?
    private var monitor: Any?

    func prepare() {
    }

    override func setFrameSize(_ newSize: NSSize) {
        super.setFrameSize(newSize)
        stage?.resize(Double(newSize.width), Double(newSize.height))
    }

    override func layout() {
        super.layout()
        stage?.resize(Double(bounds.width), Double(bounds.height))
    }

    override func updateTrackingAreas() {
        super.updateTrackingAreas()
        if let old = tracking {
            removeTrackingArea(old)
        }
        let area = NSTrackingArea(rect: .zero, options: [.mouseMoved, .mouseEnteredAndExited, .activeInKeyWindow, .inVisibleRect],
                                  owner: self, userInfo: nil)
        addTrackingArea(area)
        tracking = area
    }

    /// The place of the pointer from the top left.
    private func place(_ event: NSEvent) -> (x: Double, y: Double) {
        let p: NSPoint = convert(event.locationInWindow, from: nil)
        return (Double(p.x), isFlipped ? Double(p.y) : Double(bounds.height - p.y))
    }

    private func press(_ event: NSEvent, _ button: SceneModel.Button) {
        window?.makeFirstResponder(self)
        let keys: NSEvent.ModifierFlags = event.modifierFlags
        let p = place(event)
        stage?.press(p.x, p.y, button, keys.contains(.shift) || keys.contains(.control) || keys.contains(.command))
    }

    private func drag(_ event: NSEvent) {
        let p = place(event)
        stage?.drag(p.x, p.y)
    }

    private func release(_ event: NSEvent, _ button: SceneModel.Button) {
        let p = place(event)
        stage?.release(p.x, p.y, button)
    }

    override func mouseDown(with event: NSEvent) { press(event, .PRIMARY) }
    override func mouseDragged(with event: NSEvent) { drag(event) }
    override func mouseUp(with event: NSEvent) { release(event, .PRIMARY) }
    override func rightMouseDown(with event: NSEvent) { press(event, .SECONDARY) }
    override func rightMouseDragged(with event: NSEvent) { drag(event) }
    override func rightMouseUp(with event: NSEvent) { release(event, .SECONDARY) }
    override func otherMouseDown(with event: NSEvent) { press(event, .MIDDLE) }
    override func otherMouseDragged(with event: NSEvent) { drag(event) }
    override func otherMouseUp(with event: NSEvent) { release(event, .MIDDLE) }

    override func mouseMoved(with event: NSEvent) {
        let p = place(event)
        stage?.hover(p.x, p.y)
    }

    override func mouseExited(with event: NSEvent) {
        stage?.left()
    }

    override func scrollWheel(with event: NSEvent) {
        let p = place(event)
        if event.hasPreciseScrollingDeltas {
            stage?.zoom(exp(-Double(event.scrollingDeltaY) * 0.005))
            stage?.hover(p.x, p.y)
        } else {
            stage?.notch(p.x, p.y, Double(event.scrollingDeltaY))
        }
    }

    override func magnify(with event: NSEvent) {
        stage?.zoom(1 / Swift.max(0.1, 1 + Double(event.magnification)))
    }

    override var acceptsFirstResponder: Bool {
        return true
    }

    // ---- the keyboard: anywhere in this window, except while somebody types or uses a control

    func takeKeys(_ on: Bool) {
        if on == (monitor != nil) {
            return
        }
        if let running = monitor {
            NSEvent.removeMonitor(running)
            monitor = nil
            return
        }
        monitor = NSEvent.addLocalMonitorForEvents(matching: .keyDown) { [weak self] event in
            guard let me = self, me.used(event) else {
                return event
            }
            return nil
        }
    }

    private func used(_ event: NSEvent) -> Bool {
        guard let w = window, event.window === w, w.attachedSheet == nil, uncovered(w) else {
            return false
        }
        let holder: NSResponder? = w.firstResponder
        if holder is NSText {
            return false
        }
        let flags: NSEvent.ModifierFlags = event.modifierFlags.intersection([.command, .control, .option, .shift])
        if let key = ViewerCanvas.command(event, flags) {
            return stage?.onKey(key) ?? false
        }
        if !flags.isEmpty || holder is NSControl {
            return false
        }
        guard let key = ViewerCanvas.plain(event.keyCode) else {
            return false
        }
        return stage?.onKey(key) ?? false
    }

    /// Can the user click the view, or does something lie over it?
    private func uncovered(_ w: NSWindow) -> Bool {
        guard let content = w.contentView, !isHiddenOrHasHiddenAncestor else {
            return false
        }
        let middle: NSPoint = convert(NSPoint(x: bounds.midX, y: bounds.midY), to: nil)
        let there: NSPoint = content.superview?.convert(middle, from: nil) ?? middle
        return content.hitTest(there) === self
    }

    private static func command(_ event: NSEvent, _ flags: NSEvent.ModifierFlags) -> ViewerKey? {
        let letter: String = event.charactersIgnoringModifiers?.lowercased() ?? ""
        if letter == "z" && flags == .command {
            return .undo
        }
        if (letter == "z" && flags == [.command, .shift]) || (letter == "y" && flags == .command) {
            return .redo
        }
        return nil
    }

    private static func plain(_ code: UInt16) -> ViewerKey? {
        switch code {
        case 124, 125: return .next
        case 123, 126: return .previous
        case 115: return .first
        case 119: return .last
        case 49: return .play
        default: return nil
        }
    }
}

#endif
