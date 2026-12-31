import Foundation
import XCTest
@testable import WarehouseCubeKit

/** What the 3D view works out before anything is drawn: scene data, colours, meshes, the camera, what is shown. */
final class ViewerLogicTest: XCTestCase {

    private static func line(_ sku: String, _ type: String) -> PyDict {
        return Project.newLine(Docs.of("id", sku, "sku", sku, "length_cm", 60, "width_cm", 40, "height_cm", 40, "freight_type", type))
    }

    private static func box(_ step: Int, _ line: Int, _ x: Double, _ y: Double, _ z: Double) -> PyDict {
        return Docs.of("step", step, "line", line, "unit", step, "x", x, "y", y, "z", z, "l", 60.0, "w", 40.0, "h", 40.0)
    }

    // ------------------------------------------------------------------ scene data

    func testMeasuresTheFreeLengthAtTheDoors() throws {
        let truck: PyDict = Docs.of("length_cm", 1600, "width_cm", 250)
        let free: SceneData.FreeRegion? = try SceneData.freeRegion(truck, 1180)
        XCTAssertTrue(SceneData.FreeRegion(1180, 420).equals(free))
        XCTAssertNil(try SceneData.freeRegion(truck, 1600))
        XCTAssertNil(try SceneData.freeRegion(truck, 5000))
    }

    func testLaysOutGridMarksAndTheLabelAtlas() throws {
        XCTAssertEqual([200.0, 400.0, 600.0, 800.0], try SceneData.gridMarks(1000, 50, 200).a)
        let a: SceneData.AtlasLayout = SceneData.atlasLayout(5000)
        XCTAssertTrue(a.cols * a.rows >= 5000)
        XCTAssertTrue(a.cols * a.cellW <= 8192)
        XCTAssertTrue(a.rows * a.cellH <= 8192)
        let small: SceneData.AtlasLayout = SceneData.atlasLayout(3)
        XCTAssertEqual(256, small.cellW)
        XCTAssertEqual(4, small.cols)
        XCTAssertEqual(1, small.rows)
    }

    func testTheThemesAndTheLabelsOfTheTrailer() throws {
        XCTAssertFalse(SceneData.sceneTheme("light").dark)
        XCTAssertTrue(SceneData.sceneTheme("dark").dark)
        XCTAssertEqual(1.0, SceneData.LIGHT.withWallOpacity(1).wallOpacity)
        let truck: PyDict = Docs.of("length_cm", 1600.2, "width_cm", 251.46, "height_cm", 274.32)
        var texts: [String] = []
        for t in try SceneData.trailerTags(truck, "in", true) {
            texts.append(t.text)
        }
        XCTAssertTrue(texts.contains("Front wall (cab)"))
        XCTAssertTrue(texts.contains("Rear doors"))
        XCTAssertTrue(texts.contains("630 in"))
        let free: JList<SceneData.SceneTag> = try SceneData.freeTag(truck, 1000, "in")
        XCTAssertEqual(1, free.size())
        XCTAssertTrue(free.get(0).text.hasPrefix("Free at the doors: "))
        XCTAssertTrue(try SceneData.freeTag(truck, 1600.2, "in").isEmpty())
    }

    // ------------------------------------------------------------------ colours

    private static func rgb(_ argb: Int) -> [Int] {
        return [(argb >> 16) & 0xff, (argb >> 8) & 0xff, argb & 0xff]
    }

    func testLightsTheSidesOfABoxAsTheSceneDoes() throws {
        // the top and the side at the left wall of a blue unit, as measured in the picture the scene is drawn after
        XCTAssertEqual([62, 152, 223], ViewerLogicTest.rgb(Shade.lit("#257de0", 0, 0, 1)))
        XCTAssertEqual([31, 131, 211], ViewerLogicTest.rgb(Shade.lit("#257de0", 0, -1, 0)))
        XCTAssertEqual(0xff, Shade.lit("#257de0", 0, 0, 1) >> 24)
    }

    func testBlendsColours() throws {
        XCTAssertEqual(0xff808080, Shade.over(0xff000000, 0.5, 0xffffffff))
        XCTAssertEqual(0x80123456, Shade.withOpacity(0xff123456, 0.5))
        let glass: Int = Shade.overGlass(0xff000000, 0.5, 0xffffffff, 0.5)
        XCTAssertEqual(191, glass >> 24)
        XCTAssertEqual(85, glass & 0xff)
    }

    func testThePaletteGivesEveryColourOneRow() throws {
        let p = Palette(Shade.unlit("#0f1722"), 0.55)
        let blue: Int = p.row("#257de0")
        let orange: Int = p.row("#f47b20")
        XCTAssertEqual(blue, p.row("#257de0"))
        XCTAssertTrue(blue != orange)
        XCTAssertEqual(Shade.lit("#257de0", 0, 0, 1), p.argb(blue, Palette.FACE + 4))
        XCTAssertEqual(128, p.argb(blue, Palette.GLASS + 4) >> 24)
        let layout: Int = p.layout()
        for i in 0..<200 {
            _ = p.row("#" + jHex(i * 977, 6))
        }
        XCTAssertTrue(p.layout() > layout, "more colours than rows: the picture grows and says so")
        XCTAssertEqual(blue, p.row("#257de0"))
        XCTAssertTrue(p.v(blue) > 0 && p.v(blue) < 1 && p.u(Palette.EDGE) > p.u(Palette.FACE))
    }

    // ------------------------------------------------------------------ meshes

    func testBuildsBoxesWithTheNumberOfTrianglesPromised() throws {
        let p = Palette(0xff000000, 0.5)
        let outlined = Geometry()
        outlined.box(0, 0, 0, 60, 40, 40, p, p.row("#257de0"), Palette.FACE, Palette.EDGE, 0.5)
        XCTAssertEqual(Geometry.TRIANGLES_OUTLINED, outlined.triangles())
        let plain = Geometry()
        plain.box(0, 0, 0, 60, 40, 40, p, p.row("#257de0"), Palette.FACE, Palette.EDGE, 0)
        XCTAssertEqual(Geometry.TRIANGLES_PLAIN, plain.triangles())
        let rims = Geometry()
        rims.boxRims(0, 0, 0, 60, 40, 40, 0.5)
        XCTAssertEqual(Geometry.TRIANGLES_RIMS, rims.triangles())
        XCTAssertTrue(Geometry().isEmpty())
        XCTAssertFalse(plain.isEmpty())
    }

    /** The three corners of the triangle that begins at `f` in the list of faces. */
    private static func triangle(_ g: Geometry, _ f: Int) -> [[Double]] {
        let pts: [Float] = g.points()
        let faces: [Int32] = g.faces()
        var v: [[Double]] = []
        for k in 0..<3 {
            let at: Int = Int(faces[f + 2 * k]) * 3
            v.append([Double(pts[at]), Double(pts[at + 1]), Double(pts[at + 2])])
        }
        return v
    }

    /** Above zero when a triangle goes around counter-clockwise as seen from outside. */
    private static func outward(_ v: [[Double]], _ centre: [Double]) -> Double {
        let a: [Double] = [v[1][0] - v[0][0], v[1][1] - v[0][1], v[1][2] - v[0][2]]
        let b: [Double] = [v[2][0] - v[0][0], v[2][1] - v[0][1], v[2][2] - v[0][2]]
        let nx: Double = a[1] * b[2] - a[2] * b[1]
        let ny: Double = a[2] * b[0] - a[0] * b[2]
        let nz: Double = a[0] * b[1] - a[1] * b[0]
        return nx * (v[0][0] - centre[0]) + ny * (v[0][1] - centre[1]) + nz * (v[0][2] - centre[2])
    }

    func testEveryTriangleOfABoxFacesOutward() throws {
        let p = Palette(0xff000000, 0.5)
        let g = Geometry()
        g.box(10, 20, 30, 60, 40, 50, p, p.row("#257de0"), Palette.FACE, Palette.EDGE, 1)
        let centre: [Double] = [40, 40, 55]
        let low: [Double] = [10, 20, 30]
        let high: [Double] = [70, 60, 80]
        let first: Double = jSignum(ViewerLogicTest.outward(ViewerLogicTest.triangle(g, 0), centre))
        for t in 0..<g.triangles() {
            let v: [[Double]] = ViewerLogicTest.triangle(g, t * 6)
            for corner in v {
                for axis in 0..<3 {
                    XCTAssertTrue(corner[axis] >= low[axis] - 1e-4 && corner[axis] <= high[axis] + 1e-4, "inside the box")
                }
            }
            let out: Double = ViewerLogicTest.outward(v, centre)
            // all the same way round: the mesh is drawn with one side only
            XCTAssertTrue(out != 0)
            XCTAssertEqual(first, jSignum(out))
        }
        // not in the Java: SceneKit takes this way round for the front
        XCTAssertEqual(1.0, first)
    }

    func testLinesAreBarsAndDashesLeaveGaps() throws {
        let line = Geometry()
        line.line(0, 0, 0, 100, 0, 0, 2)
        let one: Int = line.triangles()
        XCTAssertTrue(one > 0)
        let dashed = Geometry()
        dashed.dashed(0, 0, 0, 100, 0, 0, 2, 6, 4)
        XCTAssertEqual(10 * one, dashed.triangles())
        let edges = Geometry()
        edges.boxEdges(0, 0, 0, 10, 10, 10, 1)
        XCTAssertEqual(12 * one, edges.triangles())
    }

    /** Not in the Java: the mesh with one number per corner draws the same triangles. */
    func testTheMeshForSceneKitHasTheSameTriangles() throws {
        let p = Palette(0xff000000, 0.5)
        let g = Geometry()
        g.box(10, 20, 30, 60, 40, 50, p, p.row("#257de0"), Palette.FACE, Palette.EDGE, 1)
        let mesh: Mesh = g.mesh()
        let v: Mesh.Vertices = mesh.vertices()
        XCTAssertEqual(mesh.triangles() * 3, v.indices.count)
        XCTAssertEqual(v.points.count / 3, v.texCoords.count / 2)
        for i in 0..<v.indices.count {
            let at: Int = Int(v.indices[i])
            let point: Int = Int(mesh.faces[2 * i])
            let texture: Int = Int(mesh.faces[2 * i + 1])
            XCTAssertEqual(mesh.points[point * 3 + 2], v.points[at * 3 + 2])
            XCTAssertEqual(mesh.points[point * 3], v.points[at * 3])
            XCTAssertEqual(mesh.texCoords[texture * 2], v.texCoords[at * 2])
        }
    }

    // ------------------------------------------------------------------ the camera

    private static func framed(_ view: String) throws -> OrbitCamera {
        let c = OrbitCamera()
        c.resize(800, 500)
        try c.frame(view, 1600, 250, 270)
        return c
    }

    private func assertClose(_ expected: [Double], _ actual: JList<Double>, _ delta: Double, line: UInt = #line) {
        XCTAssertEqual(expected.count, actual.size(), line: line)
        for i in 0..<Swift.min(expected.count, actual.size()) {
            XCTAssertEqual(expected[i], actual[i], accuracy: delta, line: line)
        }
    }

    func testFramesTheWholeTrailerInEveryView() throws {
        for view in ["iso", "top", "left", "right", "front", "rear"] {
            let c: OrbitCamera = try ViewerLogicTest.framed(view)
            let middle: OrbitCamera.Spot = c.projectEngine(800, 125, 135)
            XCTAssertEqual(400, middle.x, accuracy: 1e-6, view)
            XCTAssertEqual(250, middle.y, accuracy: 1e-6, view)
            for x in [0.0, 1600.0] {
                for y in [0.0, 250.0] {
                    for z in [0.0, 270.0] {
                        let s: OrbitCamera.Spot = c.projectEngine(x, y, z)
                        let inside: Bool = s.x >= 0 && s.x <= 800 && s.y >= 0 && s.y <= 500
                        XCTAssertTrue(s.visible && inside, view + " shows every corner")
                    }
                }
            }
        }
    }

    func testTheDoorsAreAtTheRightInTheTopView() throws {
        let c: OrbitCamera = try ViewerLogicTest.framed("top")
        XCTAssertTrue(c.projectEngine(1600, 125, 0).x > c.projectEngine(0, 125, 0).x)
        XCTAssertEqual(c.projectEngine(0, 125, 0).y, c.projectEngine(1600, 125, 0).y, accuracy: 0.5, "the trailer lies level")
        let apart: Double = abs(c.projectEngine(800, 0, 0).y - c.projectEngine(800, 250, 0).y)
        XCTAssertTrue(apart > 20, "its walls are above and below")
    }

    func testTheLineOfSightThroughAPointMeetsThatPoint() throws {
        for flat in [false, true] {
            let c: OrbitCamera = try ViewerLogicTest.framed("iso")
            c.setFlat(flat)
            let p: [Double] = [1234, 77, 199]
            let s: OrbitCamera.Spot = c.projectEngine(p[0], p[1], p[2])
            let r: OrbitCamera.Ray = c.rayThrough(s.x, s.y)
            let t: Double = (p[0] - r.ox) * r.dx + (p[1] - r.oy) * r.dy + (p[2] - r.oz) * r.dz
            XCTAssertTrue(t > 0)
            XCTAssertEqual(p[0], r.ox + t * r.dx, accuracy: 1e-6)
            XCTAssertEqual(p[1], r.oy + t * r.dy, accuracy: 1e-6)
            XCTAssertEqual(p[2], r.oz + t * r.dz, accuracy: 1e-6)
        }
    }

    func testTurningKeepsTheDistanceAndStopsAtThePoles() throws {
        let c: OrbitCamera = try ViewerLogicTest.framed("iso")
        let d: Double = c.distance()
        c.rotate(120, -40)
        XCTAssertEqual(d, c.distance(), accuracy: 1e-9)
        assertClose([8, 1.35, -1.25], c.target(), 1e-9)
        // a full turn is the height of the view
        let before: JList<Double> = c.position()
        c.rotate(500, 0)
        assertClose(before.a, c.position(), 1e-9)
        c.rotate(0, 100000)
        XCTAssertTrue(c.position()[1] > c.target()[1], "never past straight above")
        XCTAssertEqual(d, c.distance(), accuracy: 1e-9)
        c.rotate(0, -100000)
        XCTAssertTrue(c.position()[1] < c.target()[1])
    }

    func testTheWheelZoomsInStepsAndInsideLimits() throws {
        let c: OrbitCamera = try ViewerLogicTest.framed("iso")
        let d: Double = c.distance()
        c.dolly(1)
        XCTAssertEqual(d * pow(0.95, 0.9), c.distance(), accuracy: 1e-9)
        c.dolly(-1)
        XCTAssertEqual(d, c.distance(), accuracy: 1e-9)
        c.dolly(1000)
        XCTAssertEqual(OrbitCamera.MIN_DISTANCE, c.distance(), accuracy: 1e-9)
        c.dolly(-1000)
        XCTAssertEqual(OrbitCamera.MAX_DISTANCE, c.distance(), accuracy: 1e-9)
    }

    func testMovingTakesThePointUnderThePointerAlong() throws {
        let c: OrbitCamera = try ViewerLogicTest.framed("iso")
        let before: OrbitCamera.Spot = c.projectEngine(800, 125, 135)
        c.pan(30, -20)
        let after: OrbitCamera.Spot = c.projectEngine(800, 125, 135)
        XCTAssertEqual(before.x + 30, after.x, accuracy: 1e-6)
        XCTAssertEqual(before.y - 20, after.y, accuracy: 1e-6)
    }

    func testWithoutPerspectiveTheSizeOnScreenStaysAsItWas() throws {
        let c: OrbitCamera = try ViewerLogicTest.framed("iso")
        let perPixel: Double = c.cmPerPixel()
        c.setFlat(true)
        XCTAssertTrue(c.flat())
        XCTAssertEqual(perPixel, c.cmPerPixel(), accuracy: 1e-9)
        XCTAssertEqual(c.cmPerPixel(), c.cmPerPixelAt(0, 0, 0), accuracy: 1e-12)
        let zoom: Double = c.zoom()
        c.dolly(1)
        XCTAssertEqual(zoom / pow(0.95, 0.9), c.zoom(), accuracy: 1e-9)
        let a: OrbitCamera.Spot = c.projectEngine(800, 125, 135)
        c.pan(10, 5)
        let b: OrbitCamera.Spot = c.projectEngine(800, 125, 135)
        XCTAssertEqual(a.x + 10, b.x, accuracy: 1e-6)
        XCTAssertEqual(a.y + 5, b.y, accuracy: 1e-6)
    }

    func testTheTransformOfTheSceneAgreesWithTheProjection() throws {
        let c: OrbitCamera = try ViewerLogicTest.framed("iso")
        let m: JList<Double> = c.engineToEye()
        let p: [Double] = [300, 40, 90]
        let ex: Double = m[0] * p[0] + m[1] * p[1] + m[2] * p[2] + m[3]
        let ey: Double = m[4] * p[0] + m[5] * p[1] + m[6] * p[2] + m[7]
        let ez: Double = m[8] * p[0] + m[9] * p[1] + m[10] * p[2] + m[11]
        XCTAssertEqual(c.depthOf(p[0], p[1], p[2]), ez, accuracy: 1e-9)
        let half: Double = tan(OrbitCamera.FOV / 2 * Double.pi / 180)
        let s: OrbitCamera.Spot = c.projectEngine(p[0], p[1], p[2])
        XCTAssertEqual(s.x, 400 + ex / (ez * half) * 250, accuracy: 1e-6)
        XCTAssertEqual(s.y, 250 + ey / (ez * half) * 250, accuracy: 1e-6)
    }

    // ------------------------------------------------------------------ what is shown

    private static let LINES: JList<PyDict> = JList<PyDict>.of(line("A", "carton"), line("B", "irregular"))
    private static let PLACED: JList<PyDict> = JList<PyDict>.of(
        box(1, 0, 0, 0, 0), box(2, 0, 60, 0, 0), box(3, 1, 0, 0, 40), box(4, 1, 60, 0, 40))

    private static func state(_ upTo: Double, _ current: Double?, _ hidden: JSet<String>, _ ghosts: Bool, _ cutZ: Double,
                              _ paint: ViewerPaint?) throws -> Drawing.State {
        let scheme: Colors.ColorScheme = try Colors.colorScheme(LINES, PLACED, "sku", "light")
        return try Drawing.compute(PLACED, LINES, upTo, current, hidden, scheme, ghosts, cutZ, paint)
    }

    func testShowsTheSequenceUpToAStep() throws {
        let none = JSet<String>()
        let all: Drawing.State = try ViewerLogicTest.state(4, nil, none, false, Double.infinity, nil)
        XCTAssertEqual(4, all.shownCount)
        let two: Drawing.State = try ViewerLogicTest.state(2, nil, none, false, Double.infinity, nil)
        XCTAssertEqual([true, true, false, false], two.shown.a)
        XCTAssertEqual([false, false, false, false], two.ghost.a)
        let ghosts: Drawing.State = try ViewerLogicTest.state(2, nil, none, true, Double.infinity, nil)
        XCTAssertEqual([false, false, true, true], ghosts.ghost.a)
        XCTAssertEqual(2, ghosts.shownCount)
    }

    func testTheStepBeingLoadedIsYellowAndIrregularFreightIsSeeThrough() throws {
        let s: Drawing.State = try ViewerLogicTest.state(4, 2, JSet<String>(), false, Double.infinity, nil)
        XCTAssertEqual(Colors.HIGHLIGHT, s.colors[1])
        XCTAssertFalse(Colors.HIGHLIGHT == s.colors[0])
        XCTAssertEqual(s.colors[2], s.colors[3])
        XCTAssertEqual([false, false, true, true], s.glass.a)
    }

    func testHiddenClassesAndHigherLayersAreLeftOut() throws {
        let scheme: Colors.ColorScheme = try Colors.colorScheme(ViewerLogicTest.LINES, ViewerLogicTest.PLACED, "sku", "light")
        let keyOfA: String = scheme.keyOf(ViewerLogicTest.PLACED.get(0))
        let hidden: Drawing.State = try ViewerLogicTest.state(4, nil, JSet<String>.of(keyOfA), true, Double.infinity, nil)
        XCTAssertEqual([false, false, true, true], hidden.shown.a)
        XCTAssertEqual([false, false, false, false], hidden.ghost.a)
        let levels: JList<Double> = Project.tiers(ViewerLogicTest.PLACED)
        XCTAssertEqual([0.0, 40.0], levels.a)
        XCTAssertEqual(2, Drawing.tier(levels, nil, 1), "nothing picked: everything")
        XCTAssertEqual(1, Drawing.tier(levels, levels, 1))
        XCTAssertEqual(2, Drawing.tier(levels, JList<Double>(levels), 1), "picked for another load: everything")
        XCTAssertEqual(Double.infinity, try Drawing.cutZ(levels, 2))
        let floor: Drawing.State = try ViewerLogicTest.state(4, nil, JSet<String>(), false, Drawing.cutZ(levels, 1), nil)
        XCTAssertEqual([true, true, false, false], floor.shown.a)
    }

    func testColoursOfTheCallerReplaceTheScheme() throws {
        let legend = JList<ViewerPaint.Entry>.of(ViewerPaint.Entry("Loaded", "#00ff00", false), ViewerPaint.Entry("To load", "#ff0000", true))
        let paint = ViewerPaint("Status", { p in Docs.num(p, "step", 0) <= 2 ? "#00ff00" : "#ff0000" },
                                { p in Docs.num(p, "step", 0) == 1 }, legend)
        let s: Drawing.State = try ViewerLogicTest.state(4, 1, JSet<String>(), false, Double.infinity, paint)
        XCTAssertEqual(Colors.HIGHLIGHT, s.colors[0])
        XCTAssertEqual("#00ff00", s.colors[1])
        XCTAssertEqual("#ff0000", s.colors[3])
        XCTAssertEqual([false, false, false, false], s.glass.a,
                       "the step being loaded is never see-through; the others were not asked to be")
        let other: Drawing.State = try ViewerLogicTest.state(4, nil, JSet<String>(), false, Double.infinity, paint)
        XCTAssertTrue(other.glass[0])
    }

    func testThePointerFindsTheNearestShownUnit() throws {
        let placed: JList<PyDict> = ViewerLogicTest.PLACED
        let boxes: Drawing.Boxes = try Drawing.Boxes.of(placed)
        XCTAssertEqual(4, boxes.count)
        XCTAssertEqual(1, boxes.line[2])
        let all = JList<Bool>.of(true, true, true, true)
        // from above, straight down onto the second stack
        let down = OrbitCamera.Ray(90, 20, 500, 0, 0, -1)
        XCTAssertEqual(3, boxes.pick(down, all))
        XCTAssertEqual(1, boxes.pick(down, JList<Bool>.of(true, true, true, false)), "what is not shown is not in the way")
        XCTAssertEqual(-1, boxes.pick(OrbitCamera.Ray(500, 20, 500, 0, 0, -1), all))
        // from the doors along the floor
        XCTAssertEqual(1, boxes.pick(OrbitCamera.Ray(1000, 20, 20, -1, 0, 0), all))
        XCTAssertEqual(-1, boxes.pick(OrbitCamera.Ray(1000, 20, 20, 1, 0, 0), all), "nothing behind the eye")
        let byStep: JMap<Int, PyDict> = try Drawing.byStep(placed)
        XCTAssertTrue(byStep.get(3) === placed.get(2))
        XCTAssertTrue(try Drawing.lineOf(ViewerLogicTest.LINES, placed.get(2)) === ViewerLogicTest.LINES.get(1))
        XCTAssertNotNil(try Drawing.lineOf(ViewerLogicTest.LINES, placed.get(0)))
    }

    // ------------------------------------------------------------------ not in the Java: the logic taken out of its drawing classes

    private static func options(_ changes: Any?...) -> PyDict {
        let walls: PyDict = Docs.of("left", true, "right", true, "front", true, "doors", true, "roof", false, "floor", true)
        let out: PyDict = Docs.of("projection", "perspective", "colorBy", "sku", "labels", false, "measurements", true, "outlines", true,
                                  "freeSpace", true, "seeThrough", true, "ghostRemaining", false, "walls", walls)
        out.putAll(Docs.dictOf(changes))
        return out
    }

    private static func viewer() -> ViewerModel {
        let v = ViewerModel()
        v.truck = Docs.of("length_cm", 600, "width_cm", 240, "height_cm", 250)
        v.lines = LINES
        v.placements = PLACED
        v.upTo = 4
        v.loadLength = 120
        return v
    }

    func testTheViewSaysWhatItShows() throws {
        let v: ViewerModel = ViewerLogicTest.viewer()
        try v.refresh(ViewerLogicTest.options(), "light", "cm", "kg")
        XCTAssertEqual(4, v.shownCount())
        XCTAssertEqual("4 of 4 units shown · hint", try v.countText("hint"))
        XCTAssertEqual(120, v.input?.freeFrom)
        XCTAssertNil(try v.inspector())
        let texts: [String] = v.tags.a.map { $0.text }
        XCTAssertTrue(texts.contains("Free at the doors: 480 cm"))

        v.selected = 3
        v.hover = 1
        try v.refresh(ViewerLogicTest.options(), "light", "cm", "kg")
        XCTAssertNotNil(v.input?.selected)
        XCTAssertNotNil(v.input?.measured)
        XCTAssertEqual("A", try v.hovered()?.name)
        let card: InspectorLogic.Card = try jNeed(v.inspector())
        XCTAssertEqual("B", card.title)
        XCTAssertEqual("Loading step 3 · unit 3 of 1", card.step)
        XCTAssertEqual("60 × 40 × 40 cm", card.rows[0].value)

        let legend: ViewerModel.Legend = try jNeed(v.legend())
        XCTAssertEqual("SKU", legend.title)
        XCTAssertEqual(2, legend.rows.size())
        try v.toggleLegend(jNeed(legend.rows[0].key))
        try v.refresh(ViewerLogicTest.options(), "light", "cm", "kg")
        XCTAssertEqual(2, v.shownCount())
        // another colouring has its own switched-off classes
        try v.refresh(ViewerLogicTest.options("colorBy", "type"), "light", "cm", "kg")
        XCTAssertEqual(4, v.shownCount())

        try v.pickTier(1)
        try v.refresh(ViewerLogicTest.options("colorBy", "type"), "light", "cm", "kg")
        XCTAssertEqual(2, v.shownCount())
        XCTAssertEqual("Units standing at 0 cm or lower", try v.layers().what)
        XCTAssertEqual("Level 1 of 2", try v.layers().level)
    }

    func testTheSceneBuildsOnlyWhatChanged() throws {
        let v: ViewerModel = ViewerLogicTest.viewer()
        try v.refresh(ViewerLogicTest.options("labels", true), "light", "cm", "kg")
        let scene = SceneModel()
        try scene.resize(800, 500)
        var built: [SceneModel.Layer] = []
        var batches: Int = 0
        var picked: Int = -1
        scene.onLayer = { layer in built.append(layer) }
        scene.onFreight = { numbers, _ in batches += numbers.size() }
        scene.onPick = { index in picked = index }
        try scene.show(jNeed(v.input))
        XCTAssertEqual(5, built.count)
        XCTAssertEqual(1, batches)
        XCTAssertFalse(scene.pieces(.SHELL).isEmpty())
        XCTAssertEqual(2, scene.pieces(.FREE).size())
        let batch: SceneModel.Batch = scene.batches[0]
        XCTAssertNotNil(batch.solid)
        XCTAssertNotNil(batch.glass)
        XCTAssertNotNil(batch.labels)
        XCTAssertNil(batch.ghost)
        XCTAssertEqual(2 * Geometry.TRIANGLES_OUTLINED, batch.solid?.triangles())

        // the same again: nothing to build
        built = []
        batches = 0
        try v.refresh(ViewerLogicTest.options("labels", true), "light", "cm", "kg")
        try scene.show(jNeed(v.input))
        XCTAssertEqual(0, built.count)
        XCTAssertEqual(0, batches)

        // a click on a unit, and one beside the trailer
        let top: OrbitCamera.Spot = scene.camera.projectEngine(90, 20, 80)
        scene.pressed(top.x, top.y, .PRIMARY, false)
        scene.released(top.x, top.y, .PRIMARY)
        XCTAssertEqual(3, picked)
        var missed: Bool = false
        scene.onMissed = { missed = true }
        scene.pressed(1, 1, .PRIMARY, false)
        scene.released(1, 1, .PRIMARY)
        XCTAssertTrue(missed)
    }
}
