import Foundation

// What the drawing classes of the Java's 3D view (SceneView, TrailerViewer, LabelAtlas, Inspector)
// decide, without the drawing: `SceneModel` is SceneView, `ViewerModel` is TrailerViewer,
// `LabelAtlas` and `InspectorLogic` are the classes of those names. A SceneKit view shows the
// meshes and texts that are worked out here and reports what the pointer does.

// PORT: helper. A number of a document as the screens write it, anything else as Java's
// `String.valueOf` (the private `number` of TrailerViewer, Inspector and CenterPanel).
func uiNumber(_ v: Any?) throws -> String {
    if Py.isNumber(v) {
        return try Js.str(Py.f(v))
    }
    return jStr(jValue(v))
}

// ---------------------------------------------------------------------------------- the picture

/**
 * The 3D picture itself, without the drawing: the trailer, what is built into it, the freight,
 * and the camera that the pointer moves. It is told what to show with `show` and reports what the
 * pointer does; it knows nothing of plans or of the application's state. (Java: SceneView.)
 *
 * Everything stands in the trailer's own coordinates, so sizes and positions are centimetres: x
 * from the front wall, y from the left wall, z above the floor. Freight is gathered into a few
 * meshes (`BATCH` units each) that take their colours from one small picture, so a load of ten
 * thousand units is a few dozen things to draw and a step of the loading sequence rebuilds one of
 * them.
 *
 * What a view has to do:
 * - put all meshes under one node that is turned by `Coords.ENGINE_ROTATION` and scaled by `Coords.CM`;
 * - draw them without light, in exactly the colours given;
 * - replace the pieces of a layer when `onLayer` names it, and the meshes of the freight when
 *   `onFreight` is called;
 * - after `onCamera` place its camera like `camera`, with `clip()`, and set the drawing order of
 *   everything that is `sorted` anew;
 * - call `settled()` when the camera has been still for `SETTLE_MILLIS`.
 */
public final class SceneModel {
    /** Units per mesh. */
    public static let BATCH: Int = 256
    /** Width of the outline along each edge of a side, in pixels at the distance the camera looks at. */
    static let RIM_PX: Double = 0.6
    private static let GHOST_OPACITY: Double = 0.45
    private static let STRUCTURE_OPACITY: Double = 0.72
    /** Line and outline widths follow the zoom in steps of this factor. */
    private static let WIDTH_STEP: Double = 1.25
    /** The camera is at rest when it has not moved for this long. */
    public static let SETTLE_MILLIS: Int = 140
    /** Drawing order of what is solid, and of lines: the higher, the earlier it is drawn. */
    private static let OPAQUE: Double = 10000
    private static let LINES: Double = 5000
    /** Lines keep their width on screen: a long one is made of pieces, each as wide as its distance asks. */
    private static let PIECE: Double = 160

    /** A box: x, y, z, length, width, height. */
    public final class Cuboid {
        public let x: Double
        public let y: Double
        public let z: Double
        public let l: Double
        public let w: Double
        public let h: Double

        public init(_ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double) {
            self.x = x
            self.y = y
            self.z = z
            self.l = l
            self.w = w
            self.h = h
        }

        public func equals(_ o: Cuboid?) -> Bool {
            guard let c = o else {
                return false
            }
            let place: Bool = jCompare(x, c.x) == 0 && jCompare(y, c.y) == 0 && jCompare(z, c.z) == 0
            let size: Bool = jCompare(l, c.l) == 0 && jCompare(w, c.w) == 0 && jCompare(h, c.h) == 0
            return place && size
        }
    }

    /**
     * Everything the picture shows.
     *
     * - `truck`: the trailer (length_cm, width_cm, height_cm, door sizes, structures)
     * - `walls`: which of left, right, front, doors, roof, floor are drawn
     * - `theme`: the colours, with the opacity of the walls already chosen
     * - `unit`: the length unit, for the spacing of the floor grid
     * - `boxes`: the placed units
     * - `state`: which of them are drawn, and how
     * - `lines`: the freight lines, for the labels on the freight
     * - `outlines`: draw the outlines of the boxes
     * - `labels`: print the labels on the freight
     * - `freeFrom`: where the free floor at the doors starts, or nil to show none
     * - `current`: the heavy frame of the unit being loaded, or nil
     * - `selected`: the heavy frame of the selected unit, or nil
     * - `measured`: the unit whose distances to the walls are drawn, or nil
     * - `flat`: true proportions (no perspective)
     */
    public final class Input {
        public let truck: PyDict
        public let walls: PyDict?
        public let theme: SceneData.SceneTheme
        public let unit: String
        public let boxes: Drawing.Boxes
        public let state: Drawing.State
        public let lines: JList<PyDict>
        public let outlines: Bool
        public let labels: Bool
        public let freeFrom: Double?
        public let current: Cuboid?
        public let selected: Cuboid?
        public let measured: Cuboid?
        public let flat: Bool

        public init(_ truck: PyDict, _ walls: PyDict?, _ theme: SceneData.SceneTheme, _ unit: String, _ boxes: Drawing.Boxes,
                    _ state: Drawing.State, _ lines: JList<PyDict>, _ outlines: Bool, _ labels: Bool, _ freeFrom: Double?,
                    _ current: Cuboid?, _ selected: Cuboid?, _ measured: Cuboid?, _ flat: Bool) {
            self.truck = truck
            self.walls = walls
            self.theme = theme
            self.unit = unit
            self.boxes = boxes
            self.state = state
            self.lines = lines
            self.outlines = outlines
            self.labels = labels
            self.freeFrom = freeFrom
            self.current = current
            self.selected = selected
            self.measured = measured
            self.flat = flat
        }
    }

    /** The parts of the picture besides the freight, each built anew as a whole. */
    public enum Layer {
        case SHELL, GRID, STRUCTURES, FREE, FRAMES
    }

    /** One mesh of the picture and how it is drawn. */
    public final class Piece {
        public let mesh: Mesh
        /** The colour (`0xAARRGGBB`) of the whole mesh; not used when there is a picture. */
        public let argb: Int
        /** The picture the mesh takes its colours from, or nil. */
        public let picture: PixelImage?
        /** Seen from both sides; else only from the side on which its triangles go around counter-clockwise. */
        public let twoSided: Bool
        /** Drawn after everything solid, the farther ones first: by the distance to the point (x, y, z). */
        public let sorted: Bool
        public let x: Double
        public let y: Double
        public let z: Double
        /** False: drawn over what stands in front of it. */
        public let depthTest: Bool
        private let fixed: Double

        init(_ mesh: Mesh, _ argb: Int, _ picture: PixelImage?, _ twoSided: Bool, _ viewOrder: Double, _ sorted: Bool,
             _ x: Double, _ y: Double, _ z: Double, _ depthTest: Bool) {
            self.mesh = mesh
            self.argb = argb
            self.picture = picture
            self.twoSided = twoSided
            self.fixed = viewOrder
            self.sorted = sorted
            self.x = x
            self.y = y
            self.z = z
            self.depthTest = depthTest
        }

        /** The place in the order of drawing: the higher, the earlier (SceneKit's `renderingOrder` runs the other way). */
        public func viewOrder(_ camera: OrbitCamera) -> Double {
            return sorted ? SceneModel.sortedOrder(camera, x, y, z) : fixed
        }
    }

    /** Things that are see-through are drawn from the farthest to the nearest. (Java: SceneView.order) */
    public static func sortedOrder(_ camera: OrbitCamera, _ x: Double, _ y: Double, _ z: Double) -> Double {
        return jMax(1, 100 + camera.depthOf(x, y, z))
    }

    /** Up to `BATCH` units: the meshes they are drawn with, nil where there is nothing of a kind. */
    public final class Batch {
        /** The order in which the solid boxes and the labels are drawn: the higher, the earlier. */
        public static let SOLID_ORDER: Double = 10000
        public static let LABEL_ORDER: Double = 60

        public let from: Int
        public let to: Int
        /** One side only, colours from the palette's picture. */
        public fileprivate(set) var solid: Mesh? = nil
        /** See-through; one side only, colours from the palette's picture; sorted by (cx, cy, cz). */
        public fileprivate(set) var glass: Mesh? = nil
        /** Outlines of what is still to load; both sides, in `ghostColor`; sorted by (cx, cy, cz). */
        public fileprivate(set) var ghost: Mesh? = nil
        /** One side only, from the picture of the labels. */
        public fileprivate(set) var labels: Mesh? = nil
        fileprivate var signature: Int = Int.min
        public fileprivate(set) var hasGlass: Bool = false
        /** The middle of its units. */
        public fileprivate(set) var cx: Double = 0
        public fileprivate(set) var cy: Double = 0
        public fileprivate(set) var cz: Double = 0

        init(_ from: Int, _ to: Int) {
            self.from = from
            self.to = to
        }

        func meshes() -> JList<Mesh> {
            let out = JList<Mesh>()
            for m in [solid, glass, ghost, labels] {
                if let one = m {
                    out.add(one)
                }
            }
            return out
        }
    }

    /** The planes between which the camera sees, in metres from it. */
    public final class Clip {
        public let near: Double
        public let far: Double

        init(_ near: Double, _ far: Double) {
            self.near = near
            self.far = far
        }
    }

    /** The buttons of the mouse. */
    public enum Button {
        case PRIMARY, MIDDLE, SECONDARY, NONE
    }

    /** What moving the pointer does while a button is down. */
    public enum Drag {
        case NONE, ROTATE, PAN, DOLLY
    }

    public let camera = OrbitCamera()
    public private(set) var input: Input? = nil
    private var palette: Palette? = nil
    private var structurePalette: Palette? = nil
    /** The colour of the outlines of what is still to load, `0xAARRGGBB`. */
    public private(set) var ghostColor: Int = 0
    /** How the picture of the labels is laid out, once labels were asked for. Draw it from `atlasLines`. */
    public private(set) var atlas: SceneData.AtlasLayout? = nil
    /** The freight lines whose labels are in the picture: another list means another picture. */
    public private(set) var atlasLines: JList<PyDict>? = nil
    private var rows = JList<Int>()
    public private(set) var batches = JList<Batch>()
    private var batchedBoxes: Drawing.Boxes? = nil
    private let layers = JMap<Layer, JList<Piece>>()

    private var width: Double = 0
    private var height: Double = 0
    private var lineCm: Double = 0
    private var glassTurn: Int = 0
    private var pendingView: String = "iso"
    private var framed: Bool = false
    private var framedKey: String = ""

    /** Called after every movement of the camera and every change of size. */
    public var onCamera: () -> Void = {}
    /** Called with the index of the unit that was clicked. */
    public var onPick: (Int) -> Void = { _ in }
    /** Called with the index of the unit under the pointer, or -1. */
    public var onHover: (Int) -> Void = { _ in }
    /** Called when a click met no unit. */
    public var onMissed: () -> Void = {}
    /** Called when the pieces of a layer were built anew. */
    public var onLayer: (Layer) -> Void = { _ in }
    /** Called with the numbers of the batches that were built anew; true when all earlier batches are gone. */
    public var onFreight: (JList<Int>, Bool) -> Void = { _, _ in }

    // the mouse
    private var drag: Drag = .NONE
    private var lastX: Double = 0
    private var lastY: Double = 0
    private var pressX: Double = 0
    private var pressY: Double = 0
    private var pressKind: Int = 0
    private var hover: Int = -1

    public init() {
    }

    /** The pieces of a layer, as they were built last. */
    public func pieces(_ layer: Layer) -> JList<Piece> {
        return layers.get(layer) ?? JList<Piece>()
    }

    /** The picture the freight takes its colours from: a new object whenever a colour was added. */
    public func paletteImage() -> PixelImage? {
        return palette?.image()
    }

    /** Triangles the freight is drawn with at the moment. */
    public func triangles() -> Int {
        var n: Int = 0
        for b in batches {
            for m in b.meshes() {
                n += m.triangles()
            }
        }
        return n
    }

    /** Meshes the freight is drawn with at the moment. */
    public func meshes() -> Int {
        var n: Int = 0
        for b in batches {
            n += b.meshes().size()
        }
        return n
    }

    // ------------------------------------------------------------------ size and camera

    /** The view has this size now, in pixels of the screen's own measure. (Java: SceneView.layoutChildren) */
    public func resize(_ w: Double, _ h: Double) throws {
        if w <= 0 || h <= 0 {
            return
        }
        if width != w || height != h {
            width = w
            height = h
            camera.resize(w, h)
            try applyView()
            try cameraMoved()
        }
    }

    /** Look from one of the named views: iso, top, left, right, front, rear. */
    public func view(_ name: String) throws {
        pendingView = name
        framed = false
        try applyView()
        try cameraMoved()
    }

    /** Frame the trailer when a view was asked for or the trailer changed size; otherwise leave the camera alone. */
    private func applyView() throws {
        guard let now = input, width > 0, height > 0 else {
            return
        }
        let t: PyDict = now.truck
        let length: Double = try Docs.num(t, "length_cm", 0)
        let across: Double = try Docs.num(t, "width_cm", 0)
        let tall: Double = try Docs.num(t, "height_cm", 0)
        let key: String = jStr(length) + "|" + jStr(across) + "|" + jStr(tall)
        if framed && key == framedKey {
            return
        }
        try camera.frame(pendingView, length, across, tall)
        framed = true
        framedKey = key
    }

    /** To be called after `camera` was moved by other means than the pointer methods below (two fingers, for one). */
    public func cameraMoved() throws {
        if input == nil {
            return
        }
        let wanted: Double = SceneModel.quantized(camera.cmPerPixel())
        if wanted != lineCm {
            lineCm = wanted
            try buildShell()
            try buildGrid()
            try buildStructures()
            try buildFree()
            buildFrames()
        }
        onCamera()
    }

    static func quantized(_ cm: Double) -> Double {
        let steps: Double = log(jMax(cm, 1e-6)) / log(WIDTH_STEP)
        return pow(WIDTH_STEP, Double(jRound(steps)))
    }

    /** The camera came to rest: outlines get the width of the new zoom, see-through boxes their new order. */
    public func settled() throws {
        if input == nil {
            return
        }
        glassTurn += 1
        try buildShell()
        try buildGrid()
        try buildStructures()
        try buildFree()
        buildFrames()
        buildBoxes()
    }

    /**
     * What the camera sees. With perspective the clipping planes hug the trailer, which keeps the
     * depth test exact at any distance. (Java: SceneView.placeCamera)
     */
    public func clip() throws -> Clip {
        guard let now = input, !camera.flat() else {
            return camera.flat() ? Clip(OrbitCamera.FLAT_NEAR, OrbitCamera.FLAT_FAR) : Clip(OrbitCamera.NEAR, OrbitCamera.FAR)
        }
        let t: PyDict = now.truck
        let length: Double = try Docs.num(t, "length_cm", 0)
        let across: Double = try Docs.num(t, "width_cm", 0)
        let tall: Double = try Docs.num(t, "height_cm", 0)
        let depth: Double = camera.depthOf(length / 2, across / 2, tall / 2)
        let diagonal: Double = (length * length + across * across + tall * tall).squareRoot()
        let radius: Double = diagonal * 0.01 * 0.5 + jMax(length, across) * 0.01 * 0.6 + 1
        let at: JList<Double> = camera.position()
        let dx: Double = SceneModel.sq(at[0] - length * 0.005)
        let dy: Double = SceneModel.sq(at[1] - tall * 0.005)
        let dz: Double = SceneModel.sq(at[2] + across * 0.005)
        let centre: Double = (dx + dy + dz).squareRoot()
        return Clip(jMax(OrbitCamera.NEAR, jMin(depth, centre) - radius), jMin(OrbitCamera.FAR, centre + radius))
    }

    private static func sq(_ v: Double) -> Double {
        return v * v
    }

    // ------------------------------------------------------------------ the mouse

    /** What a button does: turn, move (also turn with Ctrl, Cmd or Shift, and the other way round for the right button), or zoom. */
    public static func dragOf(_ button: Button, _ modifier: Bool) -> Drag {
        switch button {
        case .PRIMARY:
            return modifier ? .PAN : .ROTATE
        case .MIDDLE:
            return .DOLLY
        case .SECONDARY:
            return modifier ? .ROTATE : .PAN
        case .NONE:
            return .NONE
        }
    }

    /** What the pointer is on: 0 for nothing, 1 for a solid unit, 2 for a see-through one. */
    private func kindAt(_ index: Int) -> Int {
        guard let now = input, index >= 0 else {
            return 0
        }
        return now.state.glass[index] ? 2 : 1
    }

    public func pressed(_ x: Double, _ y: Double, _ button: Button, _ modifier: Bool) {
        pressX = x
        pressY = y
        lastX = x
        lastY = y
        pressKind = kindAt(pickAt(x, y))
        drag = SceneModel.dragOf(button, modifier)
    }

    public func dragged(_ x: Double, _ y: Double) throws {
        let dx: Double = x - lastX
        let dy: Double = y - lastY
        lastX = x
        lastY = y
        switch drag {
        case .ROTATE:
            camera.rotate(dx, dy)
        case .PAN:
            camera.pan(dx, dy)
        case .DOLLY:
            camera.dolly(dy > 0 ? -1 : dy < 0 ? 1 : 0)
        case .NONE:
            break
        }
        if drag != .NONE {
            try cameraMoved()
        }
        hoverAt(x, y)
    }

    public func released(_ x: Double, _ y: Double, _ button: Button) {
        drag = .NONE
        if input == nil {
            return
        }
        let moved: Double = hypot(x - pressX, y - pressY)
        let inside: Bool = contains(x, y)
        let at: Int = inside ? pickAt(x, y) : -1
        if button == .PRIMARY && inside {
            if at >= 0 {
                // a click counts for the freight it started on, as long as it also ends on freight of that kind
                if pressKind == kindAt(at) {
                    onPick(at)
                }
            } else if moved <= 2 {
                onMissed()
            }
        } else if button == .SECONDARY && inside && at < 0 && moved <= 2 {
            onMissed()
        }
        if !inside {
            setHover(-1)
        }
    }

    /** The wheel was turned: up comes closer. */
    public func scrolled(_ x: Double, _ y: Double, _ deltaY: Double) throws {
        if deltaY != 0 {
            camera.dolly(deltaY > 0 ? 1 : -1)
            try cameraMoved()
            hoverAt(x, y)
        }
    }

    /** The pointer left the view. */
    public func exited() {
        if drag == .NONE {
            setHover(-1)
        }
    }

    private func contains(_ x: Double, _ y: Double) -> Bool {
        return x >= 0 && y >= 0 && x <= width && y <= height
    }

    /** The index of the unit drawn at a point of the view, or -1. */
    public func unitAt(_ x: Double, _ y: Double) -> Int {
        return pickAt(x, y)
    }

    private func pickAt(_ x: Double, _ y: Double) -> Int {
        guard let now = input, now.boxes.count > 0, width > 0 else {
            return -1
        }
        return now.boxes.pick(camera.rayThrough(x, y), now.state.shown)
    }

    /** The pointer moved with no button down. */
    public func hoverAt(_ x: Double, _ y: Double) {
        setHover(contains(x, y) ? pickAt(x, y) : -1)
    }

    private func setHover(_ index: Int) {
        if index != hover {
            hover = index
            onHover(index)
        }
    }

    // ------------------------------------------------------------------ building

    /** Draw this. Only what differs from what is on screen is built again. */
    public func show(_ next: Input) throws {
        let was: Input? = input
        input = next
        let themed: Bool = !next.theme.equals(was?.theme)
        var truckChanged: Bool = true
        if let before = was {
            truckChanged = try !SceneModel.same(before.truck, next.truck)
        }
        if themed || palette == nil {
            palette = Palette(Shade.unlit(next.theme.edge), next.theme.edgeOpacity)
            structurePalette = nil
            ghostColor = Shade.withOpacity(Shade.unlit(next.theme.frame), SceneModel.GHOST_OPACITY)
            forgetBatches()
        }
        let flatChanged: Bool = was?.flat != next.flat
        if flatChanged {
            camera.setFlat(next.flat)
        }
        let wasFramed: Bool = framed && !truckChanged
        try applyView()
        let wanted: Double = SceneModel.quantized(camera.cmPerPixel())
        let widths: Bool = wanted != lineCm
        lineCm = wanted
        let all: Bool = themed || truckChanged || widths
        if all || !jEquals(was?.walls, next.walls) {
            try buildShell()
        }
        if all || was?.unit != next.unit {
            try buildGrid()
        }
        if all {
            try buildStructures()
        }
        if all || was?.freeFrom != next.freeFrom {
            try buildFree()
        }
        let sameFrames: Bool = SceneModel.same(was?.current, next.current) && SceneModel.same(was?.selected, next.selected)
            && SceneModel.same(was?.measured, next.measured)
        if themed || widths || !sameFrames {
            buildFrames()
        }
        buildBoxes()
        if !wasFramed || flatChanged || widths {
            onCamera()
        }
    }

    private static func same(_ a: Cuboid?, _ b: Cuboid?) -> Bool {
        guard let one = a else {
            return b == nil
        }
        return one.equals(b)
    }

    /** The same trailer for the picture: its sizes, its doors and what is built into it. */
    private static func same(_ a: PyDict, _ b: PyDict) throws -> Bool {
        if a === b {
            return true
        }
        for key in ["length_cm", "width_cm", "height_cm", "door_width_cm", "door_height_cm", "structures"] {
            let alike: Bool = try Docs.same(a.get(key), b.get(key))
            if !alike {
                return false
            }
        }
        return true
    }

    /** Every batch is built anew the next time. */
    private func forgetBatches() {
        for b in batches {
            b.signature = Int.min
        }
    }

    private static func add(_ layer: JList<Piece>, _ g: Geometry, _ argb: Int, _ twoSided: Bool, _ viewOrder: Double, _ depthTest: Bool = true) {
        layer.add(Piece(g.mesh(), argb, nil, twoSided, viewOrder, false, 0, 0, 0, depthTest))
    }

    /** A see-through piece: drawn after everything solid, the farther ones first. */
    private static func addSorted(_ layer: JList<Piece>, _ g: Geometry, _ argb: Int, _ twoSided: Bool, _ x: Double, _ y: Double, _ z: Double) {
        layer.add(Piece(g.mesh(), argb, nil, twoSided, 100, true, x, y, z, true))
    }

    private func put(_ layer: Layer, _ pieces: JList<Piece>) {
        layers.put(layer, pieces)
        onLayer(layer)
    }

    /** A wall in the shade of its side: seen from inside only. */
    private static func wall(_ layer: JList<Piece>, _ theme: SceneData.SceneTheme, _ nx: Double, _ ny: Double, _ nz: Double, _ alpha: Double,
                             _ corners: JList<JList<Double>>, _ x: Double, _ y: Double, _ z: Double) {
        let g = Geometry()
        g.sheet(corners[0], corners[1], corners[2], corners[3])
        addSorted(layer, g, Shade.withOpacity(Shade.lit(theme.wall, nx, ny, nz), alpha), false, x, y, z)
    }

    private static func four(_ a: JList<Double>, _ b: JList<Double>, _ c: JList<Double>, _ d: JList<Double>) -> JList<JList<Double>> {
        return JList<JList<Double>>.of(a, b, c, d)
    }

    private func buildShell() throws {
        guard let now = input else {
            return
        }
        let shell = JList<Piece>()
        let t: PyDict = now.truck
        let walls: PyDict? = now.walls
        let theme: SceneData.SceneTheme = now.theme
        let length: Double = try Docs.num(t, "length_cm", 0)
        let width: Double = try Docs.num(t, "width_cm", 0)
        let height: Double = try Docs.num(t, "height_cm", 0)
        let dw: Double? = try Docs.num(t, "door_width_cm")
        let dh: Double? = try Docs.num(t, "door_height_cm")
        let doorW: Double = jMin(dw ?? width, width)
        let doorH: Double = jMin(dh ?? height, height)
        let y0: Double = (width - doorW) / 2
        let alpha: Double = theme.wallOpacity
        if try Docs.bool(walls, "floor") {
            // a hair under the freight, so that what stands on the floor never flickers with it
            let z: Double = -0.2
            let a: JList<Double> = SceneModel.p(0, 0, z)
            let b: JList<Double> = SceneModel.p(length, 0, z)
            let c: JList<Double> = SceneModel.p(length, width, z)
            let d: JList<Double> = SceneModel.p(0, width, z)
            let top = Geometry()
            top.sheet(a, b, c, d)
            SceneModel.add(shell, top, Shade.lit(theme.floor, 0, 0, 1), false, SceneModel.OPAQUE)
            let under = Geometry()
            under.sheet(a, d, c, b)
            SceneModel.add(shell, under, Shade.lit(theme.floor, 0, 0, -1), false, SceneModel.OPAQUE)
        }
        // the corners of the body: front or rear (f, r), left or right (l, r), low or high (0, 1)
        let fl0: JList<Double> = SceneModel.p(0, 0, 0)
        let fr0: JList<Double> = SceneModel.p(0, width, 0)
        let fl1: JList<Double> = SceneModel.p(0, 0, height)
        let fr1: JList<Double> = SceneModel.p(0, width, height)
        let rl0: JList<Double> = SceneModel.p(length, 0, 0)
        let rr0: JList<Double> = SceneModel.p(length, width, 0)
        let rl1: JList<Double> = SceneModel.p(length, 0, height)
        let rr1: JList<Double> = SceneModel.p(length, width, height)
        // walls face inward: the ones between the camera and the load are not drawn at all
        if try Docs.bool(walls, "front") {
            SceneModel.wall(shell, theme, 1, 0, 0, alpha, SceneModel.four(fl0, fr0, fr1, fl1), 0, width / 2, height / 2)
        }
        if try Docs.bool(walls, "left") {
            SceneModel.wall(shell, theme, 0, 1, 0, alpha, SceneModel.four(fl0, fl1, rl1, rl0), length / 2, 0, height / 2)
        }
        if try Docs.bool(walls, "right") {
            SceneModel.wall(shell, theme, 0, -1, 0, alpha, SceneModel.four(fr0, rr0, rr1, fr1), length / 2, width, height / 2)
        }
        if try Docs.bool(walls, "roof") {
            SceneModel.wall(shell, theme, 0, 0, -1, alpha * 0.7, SceneModel.four(fl1, fr1, rr1, rl1), length / 2, width / 2, height)
        }
        if try Docs.bool(walls, "doors") {
            // door leaves swung open against the sides, and the opening they leave
            let x1: Double = length + doorW / 2
            for y in [y0 - 1, y0 + doorW + 1] {
                let a: JList<Double> = SceneModel.p(length, y, 0)
                let b: JList<Double> = SceneModel.p(x1, y, 0)
                let c: JList<Double> = SceneModel.p(x1, y, doorH)
                let d: JList<Double> = SceneModel.p(length, y, doorH)
                SceneModel.wall(shell, theme, 0, -1, 0, alpha * 0.9, SceneModel.four(a, b, c, d), length + doorW / 4, y, doorH / 2)
                SceneModel.wall(shell, theme, 0, 1, 0, alpha * 0.9, SceneModel.four(a, d, c, b), length + doorW / 4, y, doorH / 2)
            }
            let opening = Geometry()
            bar(opening, length, y0, 0, length, y0, doorH, 2.5)
            bar(opening, length, y0, doorH, length, y0 + doorW, doorH, 2.5)
            bar(opening, length, y0 + doorW, doorH, length, y0 + doorW, 0, 2.5)
            SceneModel.add(shell, opening, Shade.unlit(theme.frame), true, SceneModel.LINES)
        }
        let frame = Geometry()
        edges(frame, 0, 0, 0, length, width, height, 1)
        SceneModel.add(shell, frame, Shade.withOpacity(Shade.unlit(theme.frame), 0.9), true, SceneModel.LINES)
        put(.SHELL, shell)
    }

    private func bar(_ g: Geometry, _ ax: Double, _ ay: Double, _ az: Double, _ bx: Double, _ by: Double, _ bz: Double, _ pixels: Double) {
        let dx: Double = bx - ax
        let dy: Double = by - ay
        let dz: Double = bz - az
        let length: Double = (dx * dx + dy * dy + dz * dz).squareRoot()
        let pieces: Int = camera.flat() ? 1 : Swift.max(1, jInt((length / SceneModel.PIECE).rounded(.up)))
        for i in 0..<pieces {
            let t0: Double = Double(i) / Double(pieces)
            let t1: Double = Double(i + 1) / Double(pieces)
            let tm: Double = (t0 + t1) / 2
            let wide: Double = pixels * camera.cmPerPixelAt(ax + dx * tm, ay + dy * tm, az + dz * tm)
            g.line(ax + dx * t0, ay + dy * t0, az + dz * t0, ax + dx * t1, ay + dy * t1, az + dz * t1, wide)
        }
    }

    /** A line lying on the floor. */
    private func flatBar(_ g: Geometry, _ ax: Double, _ ay: Double, _ bx: Double, _ by: Double, _ z: Double, _ pixels: Double) {
        let dx: Double = bx - ax
        let dy: Double = by - ay
        let length: Double = hypot(dx, dy)
        let pieces: Int = camera.flat() ? 1 : Swift.max(1, jInt((length / SceneModel.PIECE).rounded(.up)))
        for i in 0..<pieces {
            let t0: Double = Double(i) / Double(pieces)
            let t1: Double = Double(i + 1) / Double(pieces)
            let tm: Double = (t0 + t1) / 2
            let wide: Double = pixels * camera.cmPerPixelAt(ax + dx * tm, ay + dy * tm, z)
            g.strip(ax + dx * t0, ay + dy * t0, ax + dx * t1, ay + dy * t1, z, wide)
        }
    }

    /** The twelve edges of a box. */
    private func edges(_ g: Geometry, _ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double, _ pixels: Double) {
        let c = JList<JList<Double>>()
        for i in 0..<8 {
            let cx: Double = x + Double(i & 1) * l
            let cy: Double = y + Double((i >> 1) & 1) * w
            let cz: Double = z + Double((i >> 2) & 1) * h
            c.add(SceneModel.p(cx, cy, cz))
        }
        for e in Geometry.EDGE_PAIRS {
            let a: JList<Double> = c[e[0]]
            let b: JList<Double> = c[e[1]]
            bar(g, a[0], a[1], a[2], b[0], b[1], b[2], pixels)
        }
    }

    private static func p(_ x: Double, _ y: Double, _ z: Double) -> JList<Double> {
        return JList<Double>.of(x, y, z)
    }

    /** Measurement grid on the floor. */
    private func buildGrid() throws {
        guard let now = input else {
            return
        }
        let grid = JList<Piece>()
        let t: PyDict = now.truck
        let length: Double = try Docs.num(t, "length_cm", 0)
        let width: Double = try Docs.num(t, "width_cm", 0)
        let steps: SceneData.GridSteps = SceneData.gridSteps(now.unit, length)
        let marks: JList<Double> = try SceneData.gridMarks(length, steps.minor, steps.major)
        let z: Double = 0.4
        let thin = Geometry()
        let bold = Geometry()
        var k: Int = 1
        while Double(k) * steps.minor < length - 1e-6 {
            let x: Double = Double(k) * steps.minor
            if marks.contains(x) {
                flatBar(bold, x, 0, x, width, z, 1.5)
            } else {
                flatBar(thin, x, 0, x, width, z, 1)
            }
            k += 1
        }
        k = 1
        while Double(k) * steps.minor < width - 1e-6 {
            let y: Double = Double(k) * steps.minor
            flatBar(thin, 0, y, length, y, z, 1)
            k += 1
        }
        if !thin.isEmpty() {
            SceneModel.add(grid, thin, Shade.unlit(now.theme.grid), true, SceneModel.OPAQUE - 1)
        }
        if !bold.isEmpty() {
            SceneModel.add(grid, bold, Shade.unlit(now.theme.gridMajor), true, SceneModel.OPAQUE - 2)
        }
        put(.GRID, grid)
    }

    /** What is built into the body: solid structures as grey blocks, areas to keep clear as a red outline. */
    private func buildStructures() throws {
        guard let now = input else {
            return
        }
        let structures = JList<Piece>()
        let list: JList<PyDict> = try Docs.maps(now.truck, "structures")
        let theme: SceneData.SceneTheme = now.theme
        let colours: Palette = structurePalette ?? Palette(0, 0, SceneModel.STRUCTURE_OPACITY)
        structurePalette = colours
        for s in list {
            let kind: String? = try Docs.str(s, "kind")
            let clear: Bool = kind == "keep_clear"
            let x: Double = try Docs.num(s, "x_cm", 0)
            let y: Double = try Docs.num(s, "y_cm", 0)
            let z: Double = try Docs.num(s, "z_cm", 0)
            let l: Double = try Docs.num(s, "length_cm", 0)
            let w: Double = try Docs.num(s, "width_cm", 0)
            let h: Double = try Docs.num(s, "height_cm", 0)
            let body = Geometry()
            if clear {
                body.solid(x, y, z, l, w, h)
                SceneModel.add(structures, body, Shade.withOpacity(Shade.unlit("#d64545"), 0.1), false, 12)
            } else {
                body.box(x, y, z, l, w, h, colours, colours.row(theme.frame), Palette.GLASS, Palette.GLASS_EDGE, 0)
                structures.add(Piece(body.mesh(), 0xffffffff, colours.image(), false, 100, true, x + l / 2, y + w / 2, z + h / 2, true))
            }
            let outline = Geometry()
            edges(outline, x, y, z, l, w, h, clear ? 1.5 : 1)
            let color: String = clear ? "#d64545" : theme.dark ? "#dfe6f1" : "#27313f"
            SceneModel.add(structures, outline, Shade.unlit(color), true, clear ? 11 : SceneModel.LINES)
        }
        put(.STRUCTURES, structures)
    }

    /** The clear length at the doors, shaded on the floor with a measuring line across it. */
    private func buildFree() throws {
        guard let now = input else {
            return
        }
        let free = JList<Piece>()
        guard let from = now.freeFrom else {
            put(.FREE, free)
            return
        }
        let t: PyDict = now.truck
        let length: Double = try Docs.num(t, "length_cm", 0)
        let width: Double = try Docs.num(t, "width_cm", 0)
        let span: Double = length - from
        if !(span > 1) {
            put(.FREE, free)
            return
        }
        let area = Geometry()
        area.sheet(SceneModel.p(from, 0, 0.9), SceneModel.p(length, 0, 0.9), SceneModel.p(length, width, 0.9), SceneModel.p(from, width, 0.9))
        SceneModel.addSorted(free, area, Shade.withOpacity(Shade.unlit("#16a34a"), 0.16), true, from + span / 2, width / 2, 0.9)
        let z: Double = 1.2
        let y: Double = width / 2
        let tick: Double = jMin(18, width / 8)
        let lines = Geometry()
        flatBar(lines, from, y, length, y, z, 2)
        flatBar(lines, from, y - tick, from, y + tick, z, 2)
        flatBar(lines, length, y - tick, length, y + tick, z, 2)
        flatBar(lines, from, 0, from, width, z, 2)
        SceneModel.add(free, lines, Shade.unlit("#15803d"), true, 90)
        put(.FREE, free)
    }

    /** The heavy outlines around single units, and the dashed lines from the walls and the floor to one of them. */
    private func buildFrames() {
        guard let now = input else {
            return
        }
        let frames = JList<Piece>()
        let theme: SceneData.SceneTheme = now.theme
        let strong: String = theme.dark ? "#ffffff" : "#0f1722"
        if let b = now.measured {
            let z: Double = 0.8
            let yc: Double = b.y + b.w / 2
            let xc: Double = b.x + b.l / 2
            let thick: Double = 1.5 * camera.cmPerPixelAt(xc, yc, b.z)
            let g = Geometry()
            if b.x > 0.5 {
                g.dashed(0, yc, z, b.x, yc, z, thick, 6, 4)
            }
            if b.y > 0.5 {
                g.dashed(xc, 0, z, xc, b.y, z, thick, 6, 4)
            }
            if b.z > 0.5 {
                g.dashed(b.x + b.l, b.y, 0, b.x + b.l, b.y, b.z, thick, 6, 4)
            }
            if !g.isEmpty() {
                SceneModel.add(frames, g, Shade.unlit(strong), true, -15, false)
            }
        }
        if let b = now.selected {
            frame(frames, b, strong, 3, -20)
        }
        if let b = now.current {
            frame(frames, b, "#0f1722", 3.5, -21)
        }
        put(.FRAMES, frames)
    }

    private func frame(_ frames: JList<Piece>, _ b: Cuboid, _ color: String, _ widthPx: Double, _ viewOrder: Double) {
        let inflate: Double = 0.6
        let g = Geometry()
        edges(g, b.x - inflate, b.y - inflate, b.z - inflate, b.l + 2 * inflate, b.w + 2 * inflate, b.h + 2 * inflate, widthPx)
        SceneModel.add(frames, g, Shade.unlit(color), true, viewOrder, false)
    }

    // ------------------------------------------------------------------ the freight

    private func buildBoxes() {
        guard let now = input, let colours = palette else {
            return
        }
        let boxes: Drawing.Boxes = now.boxes
        let state: Drawing.State = now.state
        var fresh: Bool = false
        if boxes !== batchedBoxes {
            fresh = true
            let made = JList<Batch>()
            var from: Int = 0
            while from < boxes.count {
                let b = Batch(from, Swift.min(boxes.count, from + SceneModel.BATCH))
                let n: Double = Double(b.to - b.from)
                for i in b.from..<b.to {
                    b.cx += (boxes.x[i] + boxes.l[i] / 2) / n
                    b.cy += (boxes.y[i] + boxes.w[i] / 2) / n
                    b.cz += (boxes.z[i] + boxes.h[i] / 2) / n
                }
                made.add(b)
                from += SceneModel.BATCH
            }
            batches = made
            batchedBoxes = boxes
        }
        if rows.length < boxes.count {
            rows = JList<Int>(repeating: 0, count: boxes.count)
        }
        let layout: Int = colours.layout()
        for i in 0..<boxes.count {
            rows[i] = colours.row(state.colors[i])
        }
        if colours.layout() != layout {
            forgetBatches()
        }
        let labels: Bool = now.labels && boxes.count > 0
        if labels && (atlas == nil || atlasLines !== now.lines) {
            atlas = SceneData.atlasLayout(now.lines.size())
            atlasLines = now.lines
            forgetBatches()
        }
        let rebuilt = JList<Int>()
        for at in 0..<batches.size() {
            let b: Batch = batches[at]
            // the outlines of a batch are as wide as its distance asks, so that they look alike near and far
            let ghostRim: Double = SceneModel.quantized(camera.cmPerPixelAt(b.cx, b.cy, b.cz)) * SceneModel.RIM_PX
            let rim: Double = now.outlines ? ghostRim : 0
            var sig: Int = 17
            var glass: Bool = false
            for i in b.from..<b.to {
                let code: Int = (state.shown[i] ? 1 : 0) | (state.ghost[i] ? 2 : 0) | (state.glass[i] ? 4 : 0)
                let unit: Int = (rows[i] << 3) | code
                sig = sig &* 1000003 &+ unit
                if state.shown[i] && state.glass[i] {
                    glass = true
                }
            }
            sig = sig &* 31 &+ Int(truncatingIfNeeded: rim.bitPattern)
            sig = sig &* 31 &+ Int(truncatingIfNeeded: ghostRim.bitPattern)
            sig = sig &* 31 &+ (labels ? 1 : 0)
            sig = sig &* 31 &+ (glass ? glassTurn : 0)
            if sig == b.signature {
                continue
            }
            b.signature = sig
            b.hasGlass = glass
            rebuild(b, boxes, state, colours, rim, ghostRim, labels)
            rebuilt.add(at)
        }
        if fresh || !rebuilt.isEmpty() {
            onFreight(rebuilt, fresh)
        }
    }

    private func rebuild(_ b: Batch, _ boxes: Drawing.Boxes, _ state: Drawing.State, _ colours: Palette, _ rim: Double, _ ghostRim: Double,
                         _ labels: Bool) {
        let solid = Geometry()
        let ghost = Geometry()
        let stickers = Geometry()
        let glassy = JList<Int>()
        for i in b.from..<b.to {
            if state.shown[i] {
                if state.glass[i] {
                    glassy.add(i)
                } else {
                    solid.box(boxes.x[i], boxes.y[i], boxes.z[i], boxes.l[i], boxes.w[i], boxes.h[i], colours, rows[i],
                              Palette.FACE, Palette.EDGE, rim)
                }
                if labels && boxes.line[i] >= 0, let layout = atlas {
                    SceneModel.sticker(stickers, boxes, i, layout)
                }
            } else if state.ghost[i] {
                ghost.boxRims(boxes.x[i], boxes.y[i], boxes.z[i], boxes.l[i], boxes.w[i], boxes.h[i], ghostRim)
            }
        }
        let glass = Geometry()
        if !glassy.isEmpty() {
            // see-through boxes hide what is drawn after them behind them: the farthest go first
            let depth = JList<Double>()
            let by = JList<Int>()
            for k in 0..<glassy.size() {
                let i: Int = glassy[k]
                by.add(k)
                depth.add(camera.depthOf(boxes.x[i] + boxes.l[i] / 2, boxes.y[i] + boxes.w[i] / 2, boxes.z[i] + boxes.h[i] / 2))
            }
            by.sort { p, q in jCompare(depth[q], depth[p]) }
            for k in by {
                let i: Int = glassy[k]
                glass.box(boxes.x[i], boxes.y[i], boxes.z[i], boxes.l[i], boxes.w[i], boxes.h[i], colours, rows[i],
                          Palette.GLASS, Palette.GLASS_EDGE, rim)
            }
        }
        b.solid = solid.isEmpty() ? nil : solid.mesh()
        b.glass = glass.isEmpty() ? nil : glass.mesh()
        b.ghost = ghost.isEmpty() ? nil : ghost.mesh()
        b.labels = stickers.isEmpty() ? nil : stickers.mesh()
    }

    /** One sticker on the top and one at the door side of a unit. */
    private static func sticker(_ g: Geometry, _ b: Drawing.Boxes, _ i: Int, _ atlas: SceneData.AtlasLayout) {
        let col: Int = b.line[i] % atlas.cols
        let row: Int = b.line[i] / atlas.cols
        let u0: Float = Float(col) / Float(atlas.cols)
        let u1: Float = Float(col + 1) / Float(atlas.cols)
        let v0: Float = Float(row) / Float(atlas.rows)
        let v1: Float = Float(row + 1) / Float(atlas.rows)
        let l: Double = b.l[i]
        let w: Double = b.w[i]
        let h: Double = b.h[i]
        // top face: reads from the doors, text running across the trailer
        let topW: Double = jMin(jMin(w * 0.86, l * 0.86 * 4), 90)
        var cx: Double = b.x[i] + l / 2
        let cy: Double = b.y[i] + w / 2
        var cz: Double = b.z[i] + h + 0.15
        var hu: Double = topW / 2
        var hv: Double = topW / 8
        g.picture(p(cx + hv, cy - hu, cz), p(cx + hv, cy + hu, cz), p(cx - hv, cy + hu, cz), p(cx - hv, cy - hu, cz), u0, v0, u1, v1)
        // door-side face
        // PORT: as in the Java, this sticker lies in the plane across the trailer's width (all four
        // corners have the same y), not on the face at the doors.
        let faceW: Double = jMin(jMin(w * 0.86, h * 0.86 * 4), 90)
        cx = b.x[i] + l + 0.15
        cz = b.z[i] + h / 2
        hu = faceW / 2
        hv = faceW / 8
        g.picture(p(cx - hv, cy, cz + hu), p(cx - hv, cy, cz - hu), p(cx + hv, cy, cz - hu), p(cx + hv, cy, cz + hu), u0, v0, u1, v1)
    }

    // ------------------------------------------------------------------ pictures

    /**
     * Takes a picture of the view for paper: `draw` gets the size of the picture in pixels while
     * `camera` is set for that size, and draws the scene on white. `scale` is the number of picture
     * pixels per pixel of the view on screen, held between 1 and 2. Nil when there is nothing to
     * take a picture of. (Java: SceneView.snapshot, TrailerViewer.snapshot)
     */
    public func snapshot<T>(_ scale: Double, _ draw: (Double, Double) throws -> T?) throws -> T? {
        if input == nil || width <= 0 || height <= 0 {
            return nil
        }
        let k: Double = jMax(1, jMin(2, scale))
        let zoom: Double = camera.zoom()
        defer {
            camera.resize(width, height)
            if camera.flat() {
                camera.scaleFlat(zoom / camera.zoom())
            }
            onCamera()
        }
        camera.resize(Double(jRound(width * k)), Double(jRound(height * k)))
        if camera.flat() {
            camera.scaleFlat(k)
        }
        return try draw(camera.width(), camera.height())
    }
}

// ---------------------------------------------------------------------------------- the labels on the freight

/**
 * The labels printed on the freight, all in one picture: a white sticker with the SKU (else
 * the name, else "Row N") for every freight line, in cells laid out by
 * `SceneData.atlasLayout`. Line `i` is in column `i % cols` of row
 * `i / cols`, counted from the top left. The picture itself is drawn by the view, with the measures
 * given here.
 */
public enum LabelAtlas {
    /** The largest picture the graphics card is asked to take. */
    public static let MAX_SIDE: Int = 4096
    /** The sticker: white, nearly solid. */
    public static let PAPER: Rgba = Rgba.of(255, 255, 255, 235.0 / 255.0)
    public static let INK: Rgba = Rgba.of(0x0f, 0x17, 0x22, 1.0)

    /** What is written on the sticker of a freight line. */
    public static func textOf(_ line: PyDict, _ index: Int) throws -> String {
        if let sku = try Docs.str(line, "sku"), !sku.isEmpty {
            return sku
        }
        if let name = try Docs.str(line, "name"), !name.isEmpty {
            return name
        }
        return "Row " + String(index + 1)
    }

    /** The size of the picture in pixels, and the scale everything in it is drawn with. */
    public final class Sheet {
        public let width: Int
        public let height: Int
        public let shrink: Double

        init(_ width: Int, _ height: Int, _ shrink: Double) {
            self.width = width
            self.height = height
            self.shrink = shrink
        }
    }

    public static func sheet(_ layout: SceneData.AtlasLayout) -> Sheet {
        let fullW: Int = layout.cellW * layout.cols
        let fullH: Int = layout.cellH * layout.rows
        // a very long freight list would ask for a bigger picture than the card takes: draw it smaller
        let shrink: Double = jMin(1.0, Double(MAX_SIDE) / Double(Swift.max(fullW, fullH)))
        let w: Int = Swift.max(1, jInt((Double(fullW) * shrink).rounded(.down)))
        let h: Int = Swift.max(1, jInt((Double(fullH) * shrink).rounded(.down)))
        return Sheet(w, h, shrink)
    }

    /** One sticker, before the scale of the sheet: its rectangle, the radius of its corners, and where its text goes: centred on
     * `middleX`, its baseline (ascent - descent) / 2 below `middleY`. */
    public final class Sticker {
        public let x: Double
        public let y: Double
        public let width: Double
        public let height: Double
        public let radius: Double
        public let middleX: Double
        public let middleY: Double

        init(_ x: Double, _ y: Double, _ width: Double, _ height: Double, _ radius: Double, _ middleX: Double, _ middleY: Double) {
            self.x = x
            self.y = y
            self.width = width
            self.height = height
            self.radius = radius
            self.middleX = middleX
            self.middleY = middleY
        }
    }

    public static func sticker(_ layout: SceneData.AtlasLayout, _ index: Int) -> Sticker {
        let k: Double = Double(layout.cellW) / 256.0
        let cellW: Double = Double(layout.cellW)
        let cellH: Double = Double(layout.cellH)
        let cx: Double = Double(index % layout.cols) * cellW
        let cy: Double = Double(index / layout.cols) * cellH
        return Sticker(cx + 6 * k, cy + 8 * k, cellW - 12 * k, cellH - 16 * k, 8 * k, cx + cellW / 2.0, cy + cellH / 2.0 + 1)
    }

    /** The size of the (semi-bold) type at which a text fits its sticker; `measure` gives the width of the text at a size. */
    public static func fontSize(_ layout: SceneData.AtlasLayout, _ measure: (Double) throws -> Double) rethrows -> Double {
        let k: Double = Double(layout.cellW) / 256.0
        let room: Double = Double(layout.cellW) - 28 * k
        var size: Double = 30 * k
        var used: Double = size
        var wide: Double = 0
        repeat {
            used = size
            wide = try measure(used)
            size -= 2 * k
        } while wide > room && size > 12 * k
        return used
    }
}

// ---------------------------------------------------------------------------------- the view of a plan

/**
 * What the interactive 3D view of a truck and its load shows. It draws exactly the placements it
 * is given (the plan's coordinates) and nothing else. (Java: TrailerViewer.)
 *
 * What it shows is set in the fields, at any time and as often as needed; `refresh` then works out
 * the rest from them and from the display options, the theme and the units of the store. The
 * view's own controls change the options in the store, with the patches given here
 * (`store.setViewer(patch)`).
 */
public final class ViewerModel {

    /** What the space is: a trailer, or one pallet (no walls, no door labels). */
    public enum Variant {
        case TRAILER, PALLET
    }

    /** A named view of the camera. */
    public final class View {
        public let key: String
        public let label: String
        public let hint: String

        init(_ key: String, _ label: String, _ hint: String) {
            self.key = key
            self.label = label
            self.hint = hint
        }
    }

    public static let VIEWS: JList<View> = JList<View>.of(
        View("iso", "3D", "Isometric: three-quarter view from the doors"),
        View("top", "Top", "From above"),
        View("left", "Side", "Left side"),
        View("front", "Front", "From the front wall (cab end)"),
        View("rear", "Rear", "In through the rear doors"))

    /** A switch of the display options: its words and the key of the option (or of the wall). */
    public final class Switch {
        public let label: String
        public let key: String

        init(_ label: String, _ key: String) {
            self.label = label
            self.key = key
        }
    }

    /** The switches under "Freight". (Java: TrailerViewer.buildOptions) */
    public static let FREIGHT_OPTIONS: JList<Switch> = JList<Switch>.of(
        Switch("Outlines", "outlines"),
        Switch("Measurements", "measurements"),
        Switch("Free space at the doors", "freeSpace"),
        Switch("Outline freight still to load", "ghostRemaining"))
    /** The switches under "Truck": `store.setWall(key, on)`. */
    public static let WALL_OPTIONS: JList<Switch> = JList<Switch>.of(
        Switch("Left wall", "left"),
        Switch("Right wall", "right"),
        Switch("Front wall", "front"),
        Switch("Rear doors", "doors"),
        Switch("Roof", "roof"),
        Switch("Floor", "floor"))
    /** The switch under "Camera". */
    public static let FLAT_OPTION: String = "True proportions (no perspective)"

    /** What is said under the view about the mouse. */
    public static let POINTER_HINT: String = "drag to turn, scroll to zoom, right-drag to move"

    private static let PALLET_WALLS: PyDict = Py.dict("left", false, "right", false, "front", false, "doors", false, "roof", false, "floor", true)

    // what the owner asks for

    /** The truck (or the space) that is drawn: length_cm, width_cm, height_cm, door sizes, structures. */
    public var truck: PyDict? = nil
    /** The freight lines the placements speak about (a placement's `line` is an index into this list). */
    public var lines = JList<PyDict>()
    /** The placed units: step, line, unit, x, y, z, l, w, h (centimetres from the front wall, the left wall and the floor). */
    public var placements = JList<PyDict>()
    /** Steps 1..upTo are on the truck. */
    public var upTo: Double = 0
    /** The step being loaded now, drawn in yellow with a heavy frame; nil for none. */
    public var current: Double? = nil
    /** The step of the selected unit, or nil. */
    public var selected: Double? = nil
    /** Where the load ends (cm from the front wall): the rest is shown as free. Nil: not shown. */
    public var loadLength: Double? = nil
    /** Show the details card of the selected unit. */
    public var inspectorOn: Bool = true
    /** Show the colour legend. */
    public var legendOn: Bool = true
    /** Colours given by the caller instead of the colouring the user picked; nil to follow the user's choice. */
    public var paint: ViewerPaint? = nil
    /**
     * When one step is drawn as several boxes (a pallet and what stands on it): its outline as
     * a whole, as a placement (step, x, y, z, l, w, h). Nil from the function means the step's
     * own box is used.
     */
    public var frameOf: ((Int) throws -> PyDict?)? = nil
    public var variant: Variant = .TRAILER
    /** Text labels of the caller's at points of the trailer, shown while the user has the labels on. */
    public var marks = JList<SceneData.SceneTag>()
    /**
     * Placements that are drawn but are no units of the load (dunnage, for one): they are left out of the count under the
     * view, which names them after `extraName` ("· 11 airbags"). Nil: every placement is a unit.
     */
    public var extra: ((PyDict) throws -> Bool)? = nil
    public var extraName: String = ""

    // the view's own state
    private var hiddenBy: String = "sku"
    private var hiddenKeys = JSet<String>()
    /** The index of the unit under the pointer, or -1 (from `SceneModel.onHover`). */
    public var hover: Int = -1
    public var legendOpen: Bool = true
    private var tierLevels: JList<Double>? = nil
    private var tierValue: Int = 0

    // worked out from the above
    private var options = PyDict()
    private var lengthUnit: String = "cm"
    private var weightUnit: String = "kg"
    private var levelsOf: JList<PyDict>? = nil
    private var levelList = JList<Double>()
    private var boxes: Drawing.Boxes? = nil
    private var boxesOf: JList<PyDict>? = nil
    private var schemeLines: JList<PyDict>? = nil
    private var schemeWords: String = ""
    private var byStep = JMap<Int, PyDict>()
    public private(set) var scheme: Colors.ColorScheme? = nil
    public private(set) var state: Drawing.State? = nil
    /** The text labels of the scene, each to be kept on its point: see `tagPlace`. */
    public private(set) var tags = JList<SceneData.SceneTag>()
    /** What the picture shows: to be handed to `SceneModel.show`. Nil without a truck. */
    public private(set) var input: SceneModel.Input? = nil
    public private(set) var selectedBox: PyDict? = nil
    private var extraTotal: Int = 0
    private var extraShown: Int = 0

    public init() {
    }

    // ------------------------------------------------------------------ refreshing

    /** What the freight is coloured by: a key of `Colors.COLOR_BY`. */
    public static func colorBy(_ options: PyDict) throws -> String {
        return try Docs.str(options, "colorBy", "sku")
    }

    /** The heights at which units stand, lowest first: the levels of "layer by layer". */
    public func levels() throws -> JList<Double> {
        if levelsOf !== placements {
            levelsOf = placements
            levelList = try Project.tiers(placements)
        }
        return levelList
    }

    /** The legend keys the user switched off for the current colouring. */
    public func hidden() throws -> JSet<String> {
        let by: String = try ViewerModel.colorBy(options)
        return hiddenBy == by ? hiddenKeys : JSet<String>()
    }

    /** The level the load is shown up to (layer by layer). */
    public func tier() throws -> Int {
        return Drawing.tier(try levels(), tierLevels, tierValue)
    }

    /** Show the load up to a level, 1..number of levels. Call `refresh` after it. */
    public func pickTier(_ value: Double) throws {
        tierLevels = try levels()
        tierValue = jInt(Double(jRound(value)))
    }

    /**
     * Work out what is shown from the fields above and from the store: its options of the 3D view
     * (`viewer`), the theme on screen ("light" or "dark") and the units.
     */
    public func refresh(_ opts: PyDict, _ theme: String, _ length: String, _ weight: String) throws {
        options = opts
        lengthUnit = length
        weightUnit = weight
        let by: String = try ViewerModel.colorBy(opts)
        let lv: JList<Double> = try levels()
        let cutZ: Double = try Drawing.cutZ(lv, tier())

        let words: String = by + "|" + theme + "|" + weight
        let samePlacements: Bool = boxesOf === placements
        let drawn: Drawing.Boxes
        if samePlacements, let known = boxes {
            drawn = known
        } else {
            drawn = try Drawing.Boxes.of(placements)
            boxes = drawn
        }
        let colours: Colors.ColorScheme
        if samePlacements, schemeLines === lines, words == schemeWords, let known = scheme {
            colours = known
        } else {
            colours = try Colors.colorScheme(lines, placements, by, theme, { kg in try Units.formatWeight(kg, weight) })
            scheme = colours
            byStep = try Drawing.byStep(placements)
            boxesOf = placements
            schemeLines = lines
            schemeWords = words
        }
        let ghosts: Bool = try Docs.bool(opts, "ghostRemaining")
        let made: Drawing.State = try Drawing.compute(placements, lines, upTo, current, hidden(), colours, ghosts, cutZ, paint)
        state = made

        let currentBox: PyDict? = try boxOf(current)
        let chosen: PyDict? = try boxOf(selected)
        selectedBox = chosen
        extraTotal = 0
        extraShown = 0
        if let test = extra {
            for i in 0..<placements.size() {
                if try test(placements.get(i)) {
                    extraTotal += 1
                    extraShown += made.shown[i] ? 1 : 0
                }
            }
        }
        let freeOn: Bool = try Docs.bool(opts, "freeSpace")
        let complete: Bool = !placements.isEmpty() && upTo >= Double(placements.size())
        let freeEnd: Double? = freeOn && complete ? loadLength : nil
        let measurements: Bool = try Docs.bool(opts, "measurements")
        let measured: PyDict? = measurements ? (chosen ?? currentBox) : nil
        let labels: Bool = try Docs.bool(opts, "labels")

        guard let space = truck else {
            tags = JList<SceneData.SceneTag>()
            input = nil
            return
        }
        let next = JList<SceneData.SceneTag>()
        if variant != .PALLET {
            next.addAll(try SceneData.trailerTags(space, length, measurements))
        }
        if let end = freeEnd {
            next.addAll(try SceneData.freeTag(space, end, length))
        }
        if let box = measured {
            next.addAll(try SceneData.boxTags(box, length))
        }
        if labels {
            next.addAll(marks)
        }
        tags = next

        var sceneTheme: SceneData.SceneTheme = SceneData.sceneTheme(theme)
        let seeThrough: Bool = try Docs.bool(opts, "seeThrough")
        if !seeThrough {
            sceneTheme = sceneTheme.withWallOpacity(1)
        }
        let whole: Double = try Docs.num(space, "length_cm", 0)
        var freeFrom: Double? = nil
        if let end = freeEnd {
            freeFrom = jMax(0, jMin(whole, end))
        }
        var currentFrame: SceneModel.Cuboid? = nil
        if let box = currentBox {
            let step: Double = try Docs.num(box, "step", Double.nan)
            if step <= upTo {
                currentFrame = try ViewerModel.cuboid(box)
            }
        }
        var selectedFrame: SceneModel.Cuboid? = nil
        if let box = chosen {
            let step: Double = try Docs.num(box, "step", Double.nan)
            // the unit being loaded has its own frame
            let isCurrent: Bool = current != nil && step == current
            if !isCurrent {
                selectedFrame = try ViewerModel.cuboid(box)
            }
        }
        var measuredFrame: SceneModel.Cuboid? = nil
        if let box = measured {
            measuredFrame = try ViewerModel.cuboid(box)
        }
        let walls: PyDict? = try variant == .PALLET ? ViewerModel.PALLET_WALLS : Docs.map(opts, "walls")
        let outlines: Bool = try Docs.bool(opts, "outlines")
        input = SceneModel.Input(space, walls, sceneTheme, length, drawn, made, lines, outlines, labels, freeFrom,
                                 currentFrame, selectedFrame, measuredFrame, try ViewerModel.isFlat(opts))
    }

    /** The box a step is framed and measured by: the caller's outline of the whole, else the step's own. */
    private func boxOf(_ step: Double?) throws -> PyDict? {
        guard let s = step, s != 0 else {
            return nil
        }
        let n: Int = jLong(s)
        if let function = frameOf, let whole = try function(n) {
            return whole
        }
        return byStep.get(n)
    }

    private static func cuboid(_ p: PyDict) throws -> SceneModel.Cuboid {
        let x: Double = try Docs.num(p, "x", 0)
        let y: Double = try Docs.num(p, "y", 0)
        let z: Double = try Docs.num(p, "z", 0)
        let l: Double = try Docs.num(p, "l", 0)
        let w: Double = try Docs.num(p, "w", 0)
        let h: Double = try Docs.num(p, "h", 0)
        return SceneModel.Cuboid(x, y, z, l, w, h)
    }

    /** The step of the unit that was clicked (`SceneModel.onPick`), to be told to the owner; nil when it has none. */
    public func stepAt(_ index: Int) throws -> Int? {
        if index < 0 || index >= placements.size() {
            return nil
        }
        let step: Double? = try Docs.num(placements.get(index), "step")
        guard let s = step else {
            return nil
        }
        return jLong(s)
    }

    /** How many units are drawn as boxes at the moment. */
    public func shownCount() -> Int {
        return state?.shownCount ?? 0
    }

    /**
     * Where the top left corner of a text label of this size goes, in pixels: its middle is on its point. Nil when the
     * point is not on screen. (Java: TrailerViewer.placeTags)
     */
    public static func tagPlace(_ camera: OrbitCamera, _ tag: SceneData.SceneTag, _ width: Double, _ height: Double) -> OrbitCamera.Spot? {
        let spot: OrbitCamera.Spot = camera.projectEngine(tag.x, tag.y, tag.z)
        if !spot.visible {
            return nil
        }
        let left: Double = Double(jRound((spot.x - width / 2) * 10)) / 10.0
        let top: Double = Double(jRound((spot.y - height / 2) * 10)) / 10.0
        return OrbitCamera.Spot(left, top, true)
    }

    // ------------------------------------------------------------------ the tools over the picture

    /** Is "True proportions" on? */
    public static func isFlat(_ options: PyDict) throws -> Bool {
        let projection: String? = try Docs.str(options, "projection")
        return projection == "orthographic"
    }

    /** The change of the options that switches between perspective and true proportions. */
    public static func flatPatch(_ on: Bool) -> PyDict {
        return Py.dict("projection", on ? "orthographic" : "perspective")
    }

    /** The change of the options that switches one of them (seeThrough, labels, outlines, ...) to the other side. */
    public static func togglePatch(_ options: PyDict, _ key: String) throws -> PyDict {
        let on: Bool = try Docs.bool(options, key)
        return Py.dict(key, !on)
    }

    /** The colouring is the user's choice only while the owner gives no colours. */
    public func colourChoice() -> Bool {
        return paint == nil
    }

    public static func wallsTip(_ seeThrough: Bool) -> String {
        return (seeThrough ? "Walls are see-through. " : "Walls are solid. ") + Touch.CLICK + (seeThrough ? " for solid walls." : " for see-through walls.")
    }

    public static func labelsTip(_ labels: Bool) -> String {
        return labels ? "Hide the SKU labels" : "Show SKU labels on the freight"
    }

    /** "Layer by layer" as it stands. (Java: TrailerViewer.syncLayers) */
    public final class Layers {
        /** There is something to choose from. */
        public let enabled: Bool
        /** Not everything is shown. */
        public let active: Bool
        /** The slider runs from 1 to this. */
        public let max: Int
        public let value: Int
        /** "Everything", or "Units standing at ... or lower". */
        public let what: String
        /** "Level 2 of 5". */
        public let level: String

        init(_ enabled: Bool, _ active: Bool, _ max: Int, _ value: Int, _ what: String, _ level: String) {
            self.enabled = enabled
            self.active = active
            self.max = max
            self.value = value
            self.what = what
            self.level = level
        }
    }

    public func layers() throws -> Layers {
        let lv: JList<Double> = try levels()
        let at: Int = try tier()
        var what: String = "Everything"
        if at < lv.size() {
            let height: String = try Units.formatLength(lv.getChecked(at - 1), lengthUnit)
            what = "Units standing at " + height + " or lower"
        }
        let level: String = "Level " + String(at) + " of " + String(lv.size())
        return Layers(lv.size() >= 2, at < lv.size(), Swift.max(1, lv.size()), at, what, level)
    }

    // ------------------------------------------------------------------ legends

    /** One line of a legend. */
    public final class LegendRow {
        /** What `toggleLegend` takes; nil for a line that cannot be switched off. */
        public let key: String?
        public let label: String
        /** The colour, `#rrggbb`. */
        public let color: String
        /** How many units are of this class; empty where that is not said. */
        public let count: String
        /** The user switched this class off. */
        public let off: Bool
        /** The swatch is shown at half strength. */
        public let glass: Bool
        /** The line of the unit being loaded now. */
        public let now: Bool

        init(_ key: String?, _ label: String, _ color: String, _ count: String, _ off: Bool, _ glass: Bool, _ now: Bool) {
            self.key = key
            self.label = label
            self.color = color
            self.count = count
            self.off = off
            self.glass = glass
            self.now = now
        }

        /** The words of the tooltip of a line that can be switched. */
        public func tip() -> String {
            return (off ? "Show " : "Hide ") + label
        }
    }

    /** The legend over the view: that of the colouring, or the fixed one of the owner's colours. */
    public final class Legend {
        public let title: String
        public let rows: JList<LegendRow>
        /** Said under the lines; nil when there is nothing to say. */
        public let note: String?
        /** The owner's: it cannot be folded and its lines cannot be switched. */
        public let status: Bool

        init(_ title: String, _ rows: JList<LegendRow>, _ note: String?, _ status: Bool) {
            self.title = title
            self.rows = rows
            self.note = note
            self.status = status
        }
    }

    /** The legend to show, or nil. While `legendOpen` is false only its title is shown. (Java: TrailerViewer.syncLegend) */
    public func legend() throws -> Legend? {
        if !legendOn {
            return nil
        }
        let rows = JList<LegendRow>()
        let loadNow = LegendRow(nil, "Load now", Colors.HIGHLIGHT, "", false, false, true)
        if let own = paint {
            for entry in own.legend {
                rows.add(LegendRow(nil, entry.label, entry.color, "", false, entry.glass, false))
            }
            if current != nil {
                rows.add(loadNow)
            }
            return Legend(own.title, rows, nil, true)
        }
        guard let colours = scheme, try !colours.legend().isEmpty() else {
            return nil
        }
        let by: String = try ViewerModel.colorBy(options)
        var title: String = by
        for c in Colors.COLOR_BY {
            if c.key == by {
                title = c.label
            }
        }
        let gone: JSet<String> = try hidden()
        for entry in try colours.legend() {
            let color: String? = entry.color
            let count: String = try Js.str(Double(entry.count))
            rows.add(LegendRow(entry.key, entry.label, color ?? "", count, gone.contains(entry.key), false, false))
        }
        if current != nil {
            rows.add(loadNow)
        }
        return Legend(title, rows, try colours.note(), false)
    }

    /** Switch a class of the legend off, or on again. Call `refresh` after it. */
    public func toggleLegend(_ key: String) throws {
        let next = JSet<String>(try hidden())
        if next.contains(key) {
            next.remove(key)
        } else {
            next.add(key)
        }
        hiddenBy = try ViewerModel.colorBy(options)
        hiddenKeys = next
    }

    // ------------------------------------------------------------------ what the pointer is on

    /** What is said of the unit under the pointer: "Step 4 · ", its name (stressed), " #2". */
    public final class Hovered {
        public let before: String
        public let name: String
        public let after: String

        init(_ before: String, _ name: String, _ after: String) {
            self.before = before
            self.name = name
            self.after = after
        }
    }

    /** The words about the unit under the pointer, or nil: then `countText` is shown. (Java: TrailerViewer.syncHover) */
    public func hovered() throws -> Hovered? {
        if hover < 0 || hover >= placements.size() {
            return nil
        }
        let unit: PyDict = placements.get(hover)
        guard let line = try Drawing.lineOf(lines, unit) else {
            return nil
        }
        let sku: String = try Docs.str(line, "sku", "")
        let name: String = try sku.isEmpty ? Docs.str(line, "name", "") : sku
        let step: String = try uiNumber(unit.get("step"))
        let number: String = try uiNumber(unit.get("unit"))
        return Hovered("Step " + step + " · ", name, " #" + number)
    }

    /** "12 of 1,671 units shown · 11 airbags · drag to turn, ...", or nil when nothing is placed. `hint`: see `POINTER_HINT`. */
    public func countText(_ hint: String) throws -> String? {
        if placements.isEmpty() {
            return nil
        }
        let shown: String = try Format.count(shownCount() - extraShown)
        let total: String = try Format.count(placements.size() - extraTotal)
        var text: String = shown + " of " + total + " units shown"
        if extraTotal > 0 {
            text += " · " + (try Format.plural(Double(extraTotal), extraName))
        }
        return text + " · " + hint
    }

    // ------------------------------------------------------------------ details of the selected unit

    /** The details card of the selected unit, or nil when none is shown. (Java: TrailerViewer.syncInspector) */
    public func inspector() throws -> InspectorLogic.Card? {
        guard inspectorOn, let box = selectedBox else {
            return nil
        }
        guard let line = try Drawing.lineOf(lines, box) else {
            return nil
        }
        return try InspectorLogic.card(box, line, lines, byStep, truck, lengthUnit, weightUnit)
    }
}

// ---------------------------------------------------------------------------------- the details card

/** The details card of the selected unit: where it stands, what it rests on, how it may be handled. (Java: Inspector.) */
public enum InspectorLogic {

    /** Whether nothing may be put on a unit of this line. */
    public static func carriesNothing(_ line: PyDict) throws -> Bool {
        let stackable: Bool = try Docs.bool(line, "stackable")
        if !stackable {
            return true
        }
        let limit: Double? = try Docs.num(line, "max_load_kg")
        if let max = limit {
            return max <= 0
        }
        return try Docs.bool(line, "fragile")
    }

    /** The words about stacking and handling that a line's rules come to. */
    public static func restrictions(_ line: PyDict, _ lengthUnit: String, _ weightUnit: String) throws -> JList<String> {
        let out = JList<String>()
        let rotation: String? = try Docs.str(line, "rotation")
        if rotation != "any" {
            // PORT: a rotation the program does not know has no words (null in the Java, drawn as an empty label)
            out.add(Format.ROTATION_LABEL.get(rotation ?? "") ?? "")
        }
        if try Docs.bool(line, "fragile") {
            out.add("Fragile")
        }
        if try Docs.bool(line, "floor_only") {
            out.add("Floor only")
        }
        let limit: Double? = try Docs.num(line, "max_load_kg")
        if try carriesNothing(line) {
            out.add("Nothing on top")
        } else if let max = limit {
            out.add("Carries up to " + (try Units.formatWeight(max, weightUnit)))
        }
        let stack: Double? = try Docs.num(line, "max_stack")
        if let n = stack {
            out.add("Stack " + (try Js.str(n)) + " high at most")
        }
        let height: Double? = try Docs.num(line, "max_stack_height_cm")
        if let h = height {
            out.add("Stack up to " + (try Units.formatLength(h, lengthUnit)) + " high")
        }
        return out
    }

    /** What a unit rests on, by name: the units below it, or nothing for the floor. */
    public static func below(_ box: PyDict, _ lines: JList<PyDict>, _ byStep: JMap<Int, PyDict>) throws -> JList<String> {
        let out = JList<String>()
        if box.get("on") == nil {
            return out
        }
        for s in try Docs.list(box, "on") {
            guard let q = byStep.get(try Py.i(s)) else {
                out.add("step " + (try Js.str(Py.f(s))))
                continue
            }
            var name: String = ""
            if let l = try Drawing.lineOf(lines, q) {
                let sku: String = try text(l, "sku")
                name = try sku.isEmpty ? text(l, "name") : sku
            }
            out.add((name.isEmpty ? "?" : name) + " #" + (try uiNumber(q.get("unit"))))
        }
        return out
    }

    private static func text(_ doc: PyDict, _ key: String) throws -> String {
        return try Docs.str(doc, key, "")
    }

    public static func flagText(_ flag: String) -> String {
        if flag == "tip_risk" {
            return "Tall stack: secure"
        }
        return flag == "reach_exceeded" ? "Out of reach" : flag.jReplace("_", " ")
    }

    /** One row of the card: a name and a value. */
    public final class Row {
        public let label: String
        public let value: String

        init(_ label: String, _ value: String) {
            self.label = label
            self.value = value
        }
    }

    /** One word about stacking and handling; a warning stands out. */
    public final class Chip {
        public let text: String
        public let warning: Bool

        init(_ text: String, _ warning: Bool) {
            self.text = text
            self.warning = warning
        }
    }

    /** Everything the card says. */
    public final class Card {
        /** "Loading step 3 · unit 1 of 12". */
        public let step: String
        public let title: String
        /** The name, when the title is the SKU; else empty. */
        public let name: String
        /** Empty when there is none. */
        public let description: String
        public let rows: JList<Row>
        /** Under "Stacking and handling". */
        public let chips: JList<Chip>
        /** The line has no rules of its own: "No restrictions" is said before the chips. */
        public let free: Bool
        /** The handling notes of the line; empty when there are none. */
        public let handling: String

        init(_ step: String, _ title: String, _ name: String, _ description: String, _ rows: JList<Row>, _ chips: JList<Chip>,
             _ free: Bool, _ handling: String) {
            self.step = step
            self.title = title
            self.name = name
            self.description = description
            self.rows = rows
            self.chips = chips
            self.free = free
            self.handling = handling
        }
    }

    /** The card of a unit. (Java: the constructor of Inspector) */
    public static func card(_ box: PyDict, _ line: PyDict, _ lines: JList<PyDict>, _ byStep: JMap<Int, PyDict>, _ truck: PyDict?,
                            _ lengthUnit: String, _ weightUnit: String) throws -> Card {
        let stepNo: String = try uiNumber(box.get("step"))
        let unitNo: String = try uiNumber(box.get("unit"))
        let quantity: String = try uiNumber(line.get("quantity"))
        let step: String = "Loading step " + stepNo + " · unit " + unitNo + " of " + quantity
        let sku: String = try text(line, "sku")
        let name: String = try text(line, "name")
        let title: String = !sku.isEmpty ? sku : !name.isEmpty ? name : "No SKU"
        let second: String = !name.isEmpty && name != sku ? name : ""

        let rows = JList<Row>()
        func length(_ label: String, _ cm: Double?) throws {
            rows.add(Row(label, try Units.formatLength(cm, lengthUnit)))
        }
        let weight: Double? = try Docs.num(line, "weight_kg")
        let across: Double = try Docs.num(truck, "width_cm", Double.nan)
        let y: Double = try Docs.num(box, "y", Double.nan)
        let w: Double = try Docs.num(box, "w", Double.nan)
        let rightGap: Double = across - y - w
        let under: JList<String> = try below(box, lines, byStep)
        let turn: String = try text(box, "turn")
        let access: String = try text(box, "access")
        let type: String = try text(line, "freight_type")
        let dims: String = try Units.formatDims(Docs.num(box, "l"), Docs.num(box, "w"), Docs.num(box, "h"), lengthUnit)
        rows.add(Row("Size as placed", dims))
        if let kg = weight {
            rows.add(Row("Weight", try Units.formatWeight(kg, weightUnit)))
        } else {
            rows.add(Row("Weight", "unknown"))
        }
        rows.add(Row("Orientation", Format.TURN_LABEL.getOrDefault(turn, turn)))
        try length("From front wall", Docs.num(box, "x"))
        try length("From left wall", Docs.num(box, "y"))
        try length("From right wall", jMax(0, rightGap))
        try length("Above floor", Docs.num(box, "z"))
        rows.add(Row("Rests on", under.isEmpty() ? "Floor" : jJoin(", ", under)))
        rows.add(Row("Base supported", try Format.percent(Docs.num(box, "support"))))
        if weight != nil {
            rows.add(Row("Weight on top", try Units.formatWeight(Docs.num(box, "load_above_kg"), weightUnit)))
        }
        let path: String = access == "clear" ? "Clear" : access == "blocked" ? "Blocked by earlier freight" : "Not checked"
        rows.add(Row("Path from doors", path))
        rows.add(Row("Type", Colors.TYPE_LABELS.getOrDefault(type, type)))
        let category: String = try text(line, "category")
        if !category.isEmpty {
            rows.add(Row("Category", category))
        }
        if line.get("delivery_stop") != nil {
            rows.add(Row("Delivery stop", try uiNumber(line.get("delivery_stop"))))
        }
        let destination: String = try text(line, "destination")
        if !destination.isEmpty {
            rows.add(Row("Destination", destination))
        }
        let order: String = try text(line, "order_number")
        if !order.isEmpty {
            rows.add(Row("Order", order))
        }

        let chips = JList<Chip>()
        let rules: JList<String> = try restrictions(line, lengthUnit, weightUnit)
        for r in rules {
            chips.add(Chip(r, false))
        }
        if box.get("flags") != nil {
            for f in try Docs.list(box, "flags") {
                chips.add(Chip(flagText(jStr(jValue(f))), true))
            }
        }
        if try Docs.bool(box, "locked") {
            chips.add(Chip("Position locked", false))
        }
        return Card(step, title, second, try text(line, "description"), rows, chips, rules.isEmpty(), try text(line, "handling"))
    }
}
