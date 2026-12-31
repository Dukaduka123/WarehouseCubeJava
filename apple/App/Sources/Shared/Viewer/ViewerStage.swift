import Metal
import SceneKit
import SwiftUI
import WarehouseCubeKit

/// Everything a 3D view is told to show. Documents and lists are compared by identity: a view that is
/// given the same ones again has nothing to do.
struct ViewerFeed {
    // one empty list for all, as they are compared by identity
    private static let NONE = JList<PyDict>()
    private static let NO_MARKS = JList<SceneData.SceneTag>()

    var truck: PyDict?
    var lines: JList<PyDict> = ViewerFeed.NONE
    var placements: JList<PyDict> = ViewerFeed.NONE
    var upTo: Double = 0
    var current: Double?
    var selected: Double?
    var loadLength: Double?
    var inspectorOn = true
    var legendOn = true
    var paint: ViewerPaint?
    /// The pallets of a plan, when one step is drawn as several boxes.
    var frames: PalletScene.Trailer?
    var pallet = false
    var marks: JList<SceneData.SceneTag> = ViewerFeed.NO_MARKS
    /// Airbags are among the placements: they are counted apart.
    var airbags = false

    // from the state of the program
    let options: PyDict
    let theme: String
    let length: String
    let weight: String

    init(_ s: AppState) {
        options = s.viewer
        theme = s.resolvedTheme
        length = calm("in") { try Store.lengthUnit(s) }
        weight = calm("lb") { try Store.weightUnit(s) }
    }

    /// What the middle of the Truck section shows.
    static func truck(_ s: AppState, _ panel: CenterLogic.Panel) throws -> ViewerFeed {
        let told = ViewerModel()
        try CenterLogic.feed(told, s, panel)
        var f = ViewerFeed(s)
        f.truck = told.truck
        f.lines = told.lines
        f.placements = told.placements
        f.upTo = told.upTo
        f.current = told.current
        f.selected = told.selected
        f.loadLength = told.loadLength
        f.inspectorOn = told.inspectorOn
        f.legendOn = told.legendOn
        return f
    }

    func same(_ o: ViewerFeed) -> Bool {
        let documents: Bool = truck === o.truck && lines === o.lines && placements === o.placements && marks === o.marks
        let owners: Bool = paint === o.paint && frames === o.frames && options === o.options
        let steps: Bool = upTo == o.upTo && current == o.current && selected == o.selected && loadLength == o.loadLength
        let flags: Bool = inspectorOn == o.inspectorOn && legendOn == o.legendOn && pallet == o.pallet && airbags == o.airbags
        let units: Bool = theme == o.theme && length == o.length && weight == o.weight
        return documents && owners && steps && flags && units
    }
}

/// Tells one small part of the interface to draw itself again, at most once per turn of the main loop.
final class ViewerPulse: ObservableObject {
    private var waiting = false

    func beat() {
        if waiting {
            return
        }
        waiting = true
        DispatchQueue.main.async { [weak self] in
            self?.waiting = false
            self?.objectWillChange.send()
        }
    }
}

/// The keys the owner of a 3D view may take (see `ViewerSceneView.keys`).
enum ViewerKey {
    case next, previous, first, last, play, undo, redo
}

/// One 3D view: what it shows (`ViewerModel`), the picture (`SceneModel`) and its drawing. It outlives
/// the views SwiftUI makes, so nothing is built twice. Main thread only.
final class ViewerStage: ObservableObject {
    /// Can this device draw 3D at all?
    static let supported: Bool = MTLCreateSystemDefaultDevice() != nil
    static let UNSUPPORTED = "The 3D view could not start: this device has no working 3D graphics. "
        + "The results, the loading instructions and the exports still work."

    let scene = SceneModel()
    let model = ViewerModel()
    let drawing: ViewerDrawing
    /// The camera moved, or the text labels changed.
    let cameraPulse = ViewerPulse()
    /// Another unit is under the pointer, or the count changed.
    let hoverPulse = ViewerPulse()

    /// Goes up whenever what is shown was worked out anew.
    @Published private(set) var revision = 0
    /// The named view that was last asked for.
    @Published private(set) var view = "iso"

    /// The step of the unit that was clicked, or nil.
    var onSelect: (Int?) -> Void = { _ in }
    /// Answers whether the key was used.
    var onKey: (ViewerKey) -> Bool = { _ in false }
    /// Gives the view on screen its background.
    var onGround: ((ViewerNativeColor) -> Void)? {
        didSet { paintGround() }
    }

    private var fed: ViewerFeed?
    private var dirty = false
    private var scheduled = false
    private var settle: DispatchWorkItem?
    private var begun = false
    private(set) var width: Double = 0
    private(set) var height: Double = 0

    init() {
        drawing = ViewerDrawing(scene)
        scene.onLayer = { [weak self] layer in
            self?.drawing.rebuild(layer)
        }
        scene.onFreight = { [weak self] rebuilt, fresh in
            self?.drawing.rebuild(rebuilt, fresh)
        }
        scene.onCamera = { [weak self] in
            self?.cameraMoved()
        }
        scene.onHover = { [weak self] index in
            self?.model.hover = index
            self?.hoverPulse.beat()
        }
        scene.onPick = { [weak self] index in
            guard let me = self else {
                return
            }
            let step: Int? = calmly { try me.model.stepAt(index) }
            me.onSelect(step)
        }
        scene.onMissed = { [weak self] in
            self?.onSelect(nil)
        }
    }

    // ---- what is shown

    /// Show this; the picture follows on the next turn of the main loop. The same again costs nothing.
    func take(_ next: ViewerFeed) {
        if let was = fed, was.same(next) {
            return
        }
        fed = next
        changed()
    }

    /// Show this at once.
    func takeNow(_ next: ViewerFeed) {
        fed = next
        dirty = true
        flush()
    }

    private func changed() {
        dirty = true
        if scheduled {
            return
        }
        scheduled = true
        DispatchQueue.main.async { [weak self] in
            self?.scheduled = false
            self?.flush()
        }
    }

    private func flush() {
        guard dirty, let f = fed else {
            return
        }
        dirty = false
        model.truck = f.truck
        model.lines = f.lines
        model.placements = f.placements
        model.upTo = f.upTo
        model.current = f.current
        model.selected = f.selected
        model.loadLength = f.loadLength
        model.inspectorOn = f.inspectorOn
        model.legendOn = f.legendOn
        model.paint = f.paint
        model.variant = f.pallet ? .PALLET : .TRAILER
        model.marks = f.marks
        if f.airbags {
            model.extra = { (p: PyDict) throws -> Bool in try PalletScene.isAirbag(p) }
            model.extraName = "airbag"
        } else {
            model.extra = nil
            model.extraName = ""
        }
        if let frames = f.frames {
            model.frameOf = { (step: Int) throws -> PyDict? in frames.outline.get(step) }
        } else {
            model.frameOf = nil
        }
        change {
            try model.refresh(f.options, f.theme, f.length, f.weight)
            if let input = model.input {
                try scene.show(input)
            }
        }
        paintGround()
        revision += 1
        cameraPulse.beat()
        hoverPulse.beat()
    }

    private func paintGround() {
        if let f = fed {
            onGround?(ViewerPictures.color(Shade.plain(SceneData.sceneTheme(f.theme).background)))
        }
    }

    // ---- the controls over the picture

    /// Look from a named view; the whole truck is framed.
    func look(_ key: String) {
        view = key
        change { try scene.view(key) }
    }

    func toggleLegend(_ key: String) {
        calm(()) { try model.toggleLegend(key) }
        changed()
    }

    /// The first time on screen: where there is little room the legend starts folded.
    func begin(_ narrow: Bool) {
        if !begun {
            begun = true
            openLegend(!narrow)
        }
    }

    func openLegend(_ open: Bool) {
        if model.legendOpen != open {
            objectWillChange.send()
            model.legendOpen = open
        }
    }

    func pickTier(_ value: Double) {
        calm(()) { try model.pickTier(value) }
        changed()
    }

    // ---- the camera

    /// Everything that changes the picture goes through here: SceneKit gets it as one change, without animation.
    private func change(_ work: () throws -> Void) {
        SCNTransaction.begin()
        SCNTransaction.animationDuration = 0
        SCNTransaction.disableActions = true
        calm(()) { try work() }
        drawing.finish()
        SCNTransaction.commit()
    }

    private func cameraMoved() {
        drawing.cameraMoved()
        cameraPulse.beat()
        settle?.cancel()
        let rest = DispatchWorkItem { [weak self] in
            guard let me = self else {
                return
            }
            me.change { try me.scene.settled() }
        }
        settle = rest
        DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(SceneModel.SETTLE_MILLIS), execute: rest)
    }

    func resize(_ w: Double, _ h: Double) {
        if w <= 0 || h <= 0 || (w == width && h == height) {
            return
        }
        width = w
        height = h
        change { try scene.resize(w, h) }
    }

    /// Fingers and trackpads move the camera itself; a mouse goes through `press`, `drag` and `release`.
    func turn(_ dx: Double, _ dy: Double) {
        change {
            scene.camera.rotate(dx, dy)
            try scene.cameraMoved()
        }
    }

    func move(_ dx: Double, _ dy: Double) {
        change {
            scene.camera.pan(dx, dy)
            try scene.cameraMoved()
        }
    }

    /// Below 1 comes closer, above 1 goes away.
    func zoom(_ factor: Double) {
        if !(factor > 0) || !factor.isFinite || factor == 1 {
            return
        }
        change {
            scene.camera.zoomBy(factor)
            try scene.cameraMoved()
        }
    }

    // ---- the pointer

    func tap(_ x: Double, _ y: Double) {
        scene.pressed(x, y, .PRIMARY, false)
        scene.released(x, y, .PRIMARY)
    }

    func press(_ x: Double, _ y: Double, _ button: SceneModel.Button, _ modifier: Bool) {
        scene.pressed(x, y, button, modifier)
    }

    func drag(_ x: Double, _ y: Double) {
        change { try scene.dragged(x, y) }
    }

    func release(_ x: Double, _ y: Double, _ button: SceneModel.Button) {
        scene.released(x, y, button)
    }

    func notch(_ x: Double, _ y: Double, _ deltaY: Double) {
        change { try scene.scrolled(x, y, deltaY) }
    }

    func hover(_ x: Double, _ y: Double) {
        scene.hoverAt(x, y)
    }

    func left() {
        scene.exited()
    }

    // ---- pictures

    /// The view as a PNG on white, with `scale` picture pixels per point (held between 1 and 2). It is drawn
    /// off screen: the view may be covered, or never have been shown.
    func picture(_ scale: Double) -> Data? {
        flush()
        if model.input == nil {
            return nil
        }
        let made: CGImage? = calmly { () throws -> CGImage? in
            try scene.snapshot(scale) { (w: Double, h: Double) throws -> CGImage? in
                // a drawing of its own: the one on screen is not touched
                let paper = ViewerDrawing(scene)
                paper.rebuildAll()
                return paper.picture(w, h)
            }
        }
        // `snapshot` has put the camera back
        change { }
        guard let image = made else {
            return nil
        }
        return ViewerPictures.png(image)
    }

    /// What VoiceOver says of the picture.
    func summary() -> String {
        let count: String? = calmly { try model.countText("") }
        var words: String = count ?? "Nothing is loaded"
        if words.hasSuffix(" · ") {
            words.removeLast(3)
        }
        let card: InspectorLogic.Card? = calmly { try model.inspector() }
        if let c = card {
            words += ". Selected: " + c.title + ", " + c.step
        }
        return words
    }
}
