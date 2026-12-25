package com.warehousecube.ui.viewer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Colors;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Project;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What the 3D view works out before anything is drawn: scene data, colours, meshes, the camera, what is shown. */
class ViewerLogicTest {

    private static Map<String, Object> line(String sku, String type) {
        return Project.newLine(Docs.of("id", sku, "sku", sku, "length_cm", 60L, "width_cm", 40L, "height_cm", 40L, "freight_type", type));
    }

    private static Map<String, Object> box(long step, long line, double x, double y, double z) {
        return Docs.of("step", step, "line", line, "unit", step, "x", x, "y", y, "z", z, "l", 60.0, "w", 40.0, "h", 40.0);
    }

    // ------------------------------------------------------------------ scene data

    @Test
    void measuresTheFreeLengthAtTheDoors() {
        Map<String, Object> truck = Docs.of("length_cm", 1600L, "width_cm", 250L);
        assertEquals(new SceneData.FreeRegion(1180, 420), SceneData.freeRegion(truck, 1180));
        assertNull(SceneData.freeRegion(truck, 1600));
        assertNull(SceneData.freeRegion(truck, 5000));
    }

    @Test
    void laysOutGridMarksAndTheLabelAtlas() {
        assertEquals(List.of(200.0, 400.0, 600.0, 800.0), SceneData.gridMarks(1000, 50, 200));
        SceneData.AtlasLayout a = SceneData.atlasLayout(5000);
        assertTrue(a.cols() * a.rows() >= 5000);
        assertTrue(a.cols() * a.cellW() <= 8192);
        assertTrue(a.rows() * a.cellH() <= 8192);
        SceneData.AtlasLayout small = SceneData.atlasLayout(3);
        assertEquals(256, small.cellW());
        assertEquals(4, small.cols());
        assertEquals(1, small.rows());
    }

    @Test
    void theThemesAndTheLabelsOfTheTrailer() {
        assertFalse(SceneData.sceneTheme("light").dark());
        assertTrue(SceneData.sceneTheme("dark").dark());
        assertEquals(1.0, SceneData.LIGHT.withWallOpacity(1).wallOpacity());
        Map<String, Object> truck = Docs.of("length_cm", 1600.2, "width_cm", 251.46, "height_cm", 274.32);
        List<String> texts = new ArrayList<>();
        for (SceneData.SceneTag t : SceneData.trailerTags(truck, "in", true)) {
            texts.add(t.text());
        }
        assertTrue(texts.contains("Front wall (cab)"));
        assertTrue(texts.contains("Rear doors"));
        assertTrue(texts.contains("630 in"));
        List<SceneData.SceneTag> free = SceneData.freeTag(truck, 1000, "in");
        assertEquals(1, free.size());
        assertTrue(free.get(0).text().startsWith("Free at the doors: "));
        assertTrue(SceneData.freeTag(truck, 1600.2, "in").isEmpty());
    }

    // ------------------------------------------------------------------ colours

    private static int[] rgb(int argb) {
        return new int[] {(argb >> 16) & 0xff, (argb >> 8) & 0xff, argb & 0xff};
    }

    @Test
    void lightsTheSidesOfABoxAsTheSceneDoes() {
        // the top and the side at the left wall of a blue unit, as measured in the picture the scene is drawn after
        assertArrayEquals(new int[] {62, 152, 223}, rgb(Shade.lit("#257de0", 0, 0, 1)));
        assertArrayEquals(new int[] {31, 131, 211}, rgb(Shade.lit("#257de0", 0, -1, 0)));
        assertEquals(0xff, Shade.lit("#257de0", 0, 0, 1) >>> 24);
    }

    @Test
    void blendsColours() {
        assertEquals(0xff808080, Shade.over(0xff000000, 0.5, 0xffffffff));
        assertEquals(0x80123456, Shade.withOpacity(0xff123456, 0.5));
        int glass = Shade.overGlass(0xff000000, 0.5, 0xffffffff, 0.5);
        assertEquals(191, glass >>> 24);
        assertEquals(85, glass & 0xff);
    }

    @Test
    void thePaletteGivesEveryColourOneRow() {
        Palette p = new Palette(Shade.unlit("#0f1722"), 0.55);
        int blue = p.row("#257de0");
        int orange = p.row("#f47b20");
        assertEquals(blue, p.row("#257de0"));
        assertTrue(blue != orange);
        assertEquals(Shade.lit("#257de0", 0, 0, 1), p.argb(blue, Palette.FACE + 4));
        assertEquals(128, p.argb(blue, Palette.GLASS + 4) >>> 24);
        int layout = p.layout();
        for (int i = 0; i < 200; i++) {
            p.row(String.format("#%06x", i * 977));
        }
        assertTrue(p.layout() > layout, "more colours than rows: the picture grows and says so");
        assertEquals(blue, p.row("#257de0"));
        assertTrue(p.v(blue) > 0 && p.v(blue) < 1 && p.u(Palette.EDGE) > p.u(Palette.FACE));
    }

    // ------------------------------------------------------------------ meshes

    @Test
    void buildsBoxesWithTheNumberOfTrianglesPromised() {
        Palette p = new Palette(0xff000000, 0.5);
        Geometry outlined = new Geometry();
        outlined.box(0, 0, 0, 60, 40, 40, p, p.row("#257de0"), Palette.FACE, Palette.EDGE, 0.5);
        assertEquals(Geometry.TRIANGLES_OUTLINED, outlined.triangles());
        Geometry plain = new Geometry();
        plain.box(0, 0, 0, 60, 40, 40, p, p.row("#257de0"), Palette.FACE, Palette.EDGE, 0);
        assertEquals(Geometry.TRIANGLES_PLAIN, plain.triangles());
        Geometry rims = new Geometry();
        rims.boxRims(0, 0, 0, 60, 40, 40, 0.5);
        assertEquals(Geometry.TRIANGLES_RIMS, rims.triangles());
        assertTrue(new Geometry().isEmpty());
        assertFalse(plain.isEmpty());
    }

    @Test
    void everyTriangleOfABoxFacesOutward() {
        Palette p = new Palette(0xff000000, 0.5);
        Geometry g = new Geometry();
        g.box(10, 20, 30, 60, 40, 50, p, p.row("#257de0"), Palette.FACE, Palette.EDGE, 1);
        float[] pts = g.points();
        int[] faces = g.faces();
        double[] centre = {40, 40, 55};
        for (int f = 0; f + 5 < g.triangles() * 6; f += 6) {
            double[][] v = new double[3][3];
            for (int k = 0; k < 3; k++) {
                int at = faces[f + 2 * k] * 3;
                assertTrue(at + 2 < g.pointCount() * 3);
                v[k] = new double[] {pts[at], pts[at + 1], pts[at + 2]};
                assertTrue(v[k][0] >= 10 - 1e-4 && v[k][0] <= 70 + 1e-4 && v[k][1] >= 20 - 1e-4 && v[k][1] <= 60 + 1e-4 && v[k][2] >= 30 - 1e-4
                        && v[k][2] <= 80 + 1e-4, "inside the box");
            }
            double[] a = {v[1][0] - v[0][0], v[1][1] - v[0][1], v[1][2] - v[0][2]};
            double[] b = {v[2][0] - v[0][0], v[2][1] - v[0][1], v[2][2] - v[0][2]};
            double[] n = {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
            double out = n[0] * (v[0][0] - centre[0]) + n[1] * (v[0][1] - centre[1]) + n[2] * (v[0][2] - centre[2]);
            // all the same way round: the mesh is drawn with one side only
            assertTrue(out != 0);
            assertEquals(Math.signum(firstSign(g, centre)), Math.signum(out));
        }
    }

    private static double firstSign(Geometry g, double[] centre) {
        float[] pts = g.points();
        int[] faces = g.faces();
        double[][] v = new double[3][];
        for (int k = 0; k < 3; k++) {
            int at = faces[2 * k] * 3;
            v[k] = new double[] {pts[at], pts[at + 1], pts[at + 2]};
        }
        double[] a = {v[1][0] - v[0][0], v[1][1] - v[0][1], v[1][2] - v[0][2]};
        double[] b = {v[2][0] - v[0][0], v[2][1] - v[0][1], v[2][2] - v[0][2]};
        double[] n = {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
        return n[0] * (v[0][0] - centre[0]) + n[1] * (v[0][1] - centre[1]) + n[2] * (v[0][2] - centre[2]);
    }

    @Test
    void linesAreBarsAndDashesLeaveGaps() {
        Geometry line = new Geometry();
        line.line(0, 0, 0, 100, 0, 0, 2);
        int one = line.triangles();
        assertTrue(one > 0);
        Geometry dashed = new Geometry();
        dashed.dashed(0, 0, 0, 100, 0, 0, 2, 6, 4);
        assertEquals(10 * one, dashed.triangles());
        Geometry edges = new Geometry();
        edges.boxEdges(0, 0, 0, 10, 10, 10, 1);
        assertEquals(12 * one, edges.triangles());
    }

    // ------------------------------------------------------------------ the camera

    private static OrbitCamera framed(String view) {
        OrbitCamera c = new OrbitCamera();
        c.resize(800, 500);
        c.frame(view, 1600, 250, 270);
        return c;
    }

    @Test
    void framesTheWholeTrailerInEveryView() {
        for (String view : List.of("iso", "top", "left", "right", "front", "rear")) {
            OrbitCamera c = framed(view);
            OrbitCamera.Spot middle = c.projectEngine(800, 125, 135);
            assertEquals(400, middle.x(), 1e-6, view);
            assertEquals(250, middle.y(), 1e-6, view);
            for (double x : new double[] {0, 1600}) {
                for (double y : new double[] {0, 250}) {
                    for (double z : new double[] {0, 270}) {
                        OrbitCamera.Spot s = c.projectEngine(x, y, z);
                        assertTrue(s.visible() && s.x() >= 0 && s.x() <= 800 && s.y() >= 0 && s.y() <= 500, view + " shows every corner");
                    }
                }
            }
        }
    }

    @Test
    void theDoorsAreAtTheRightInTheTopView() {
        OrbitCamera c = framed("top");
        assertTrue(c.projectEngine(1600, 125, 0).x() > c.projectEngine(0, 125, 0).x());
        assertEquals(c.projectEngine(0, 125, 0).y(), c.projectEngine(1600, 125, 0).y(), 0.5, "the trailer lies level");
        assertTrue(Math.abs(c.projectEngine(800, 0, 0).y() - c.projectEngine(800, 250, 0).y()) > 20, "its walls are above and below");
    }

    @Test
    void theLineOfSightThroughAPointMeetsThatPoint() {
        for (boolean flat : new boolean[] {false, true}) {
            OrbitCamera c = framed("iso");
            c.setFlat(flat);
            double[] p = {1234, 77, 199};
            OrbitCamera.Spot s = c.projectEngine(p[0], p[1], p[2]);
            OrbitCamera.Ray r = c.rayThrough(s.x(), s.y());
            double t = (p[0] - r.ox()) * r.dx() + (p[1] - r.oy()) * r.dy() + (p[2] - r.oz()) * r.dz();
            assertTrue(t > 0);
            assertEquals(p[0], r.ox() + t * r.dx(), 1e-6);
            assertEquals(p[1], r.oy() + t * r.dy(), 1e-6);
            assertEquals(p[2], r.oz() + t * r.dz(), 1e-6);
        }
    }

    @Test
    void turningKeepsTheDistanceAndStopsAtThePoles() {
        OrbitCamera c = framed("iso");
        double d = c.distance();
        c.rotate(120, -40);
        assertEquals(d, c.distance(), 1e-9);
        assertArrayEquals(new double[] {8, 1.35, -1.25}, c.target(), 1e-9);
        // a full turn is the height of the view
        double[] before = c.position();
        c.rotate(500, 0);
        assertArrayEquals(before, c.position(), 1e-9);
        c.rotate(0, 100000);
        assertTrue(c.position()[1] > c.target()[1], "never past straight above");
        assertEquals(d, c.distance(), 1e-9);
        c.rotate(0, -100000);
        assertTrue(c.position()[1] < c.target()[1]);
    }

    @Test
    void theWheelZoomsInStepsAndInsideLimits() {
        OrbitCamera c = framed("iso");
        double d = c.distance();
        c.dolly(1);
        assertEquals(d * Math.pow(0.95, 0.9), c.distance(), 1e-9);
        c.dolly(-1);
        assertEquals(d, c.distance(), 1e-9);
        c.dolly(1000);
        assertEquals(OrbitCamera.MIN_DISTANCE, c.distance(), 1e-9);
        c.dolly(-1000);
        assertEquals(OrbitCamera.MAX_DISTANCE, c.distance(), 1e-9);
    }

    @Test
    void movingTakesThePointUnderThePointerAlong() {
        OrbitCamera c = framed("iso");
        OrbitCamera.Spot before = c.projectEngine(800, 125, 135);
        c.pan(30, -20);
        OrbitCamera.Spot after = c.projectEngine(800, 125, 135);
        assertEquals(before.x() + 30, after.x(), 1e-6);
        assertEquals(before.y() - 20, after.y(), 1e-6);
    }

    @Test
    void withoutPerspectiveTheSizeOnScreenStaysAsItWas() {
        OrbitCamera c = framed("iso");
        double perPixel = c.cmPerPixel();
        c.setFlat(true);
        assertTrue(c.flat());
        assertEquals(perPixel, c.cmPerPixel(), 1e-9);
        assertEquals(c.cmPerPixel(), c.cmPerPixelAt(0, 0, 0), 1e-12);
        double zoom = c.zoom();
        c.dolly(1);
        assertEquals(zoom / Math.pow(0.95, 0.9), c.zoom(), 1e-9);
        OrbitCamera.Spot a = c.projectEngine(800, 125, 135);
        c.pan(10, 5);
        OrbitCamera.Spot b = c.projectEngine(800, 125, 135);
        assertEquals(a.x() + 10, b.x(), 1e-6);
        assertEquals(a.y() + 5, b.y(), 1e-6);
    }

    @Test
    void theTransformOfTheSceneAgreesWithTheProjection() {
        OrbitCamera c = framed("iso");
        double[] m = c.engineToEye();
        double[] p = {300, 40, 90};
        double ex = m[0] * p[0] + m[1] * p[1] + m[2] * p[2] + m[3];
        double ey = m[4] * p[0] + m[5] * p[1] + m[6] * p[2] + m[7];
        double ez = m[8] * p[0] + m[9] * p[1] + m[10] * p[2] + m[11];
        assertEquals(c.depthOf(p[0], p[1], p[2]), ez, 1e-9);
        double tan = Math.tan(Math.toRadians(OrbitCamera.FOV / 2));
        OrbitCamera.Spot s = c.projectEngine(p[0], p[1], p[2]);
        assertEquals(s.x(), 400 + ex / (ez * tan) * 250, 1e-6);
        assertEquals(s.y(), 250 + ey / (ez * tan) * 250, 1e-6);
    }

    // ------------------------------------------------------------------ what is shown

    private static final List<Map<String, Object>> LINES = List.of(line("A", "carton"), line("B", "irregular"));
    private static final List<Map<String, Object>> PLACED = List.of(box(1, 0, 0, 0, 0), box(2, 0, 60, 0, 0), box(3, 1, 0, 0, 40), box(4, 1, 60, 0, 40));

    private static Drawing.State state(double upTo, Number current, Set<String> hidden, boolean ghosts, double cutZ, ViewerPaint paint) {
        Colors.ColorScheme scheme = Colors.colorScheme(LINES, PLACED, "sku", "light");
        return Drawing.compute(PLACED, LINES, upTo, current, hidden, scheme, ghosts, cutZ, paint);
    }

    @Test
    void showsTheSequenceUpToAStep() {
        Drawing.State all = state(4, null, Set.of(), false, Double.POSITIVE_INFINITY, null);
        assertEquals(4, all.shownCount());
        Drawing.State two = state(2, null, Set.of(), false, Double.POSITIVE_INFINITY, null);
        assertArrayEquals(new boolean[] {true, true, false, false}, two.shown());
        assertArrayEquals(new boolean[] {false, false, false, false}, two.ghost());
        Drawing.State ghosts = state(2, null, Set.of(), true, Double.POSITIVE_INFINITY, null);
        assertArrayEquals(new boolean[] {false, false, true, true}, ghosts.ghost());
        assertEquals(2, ghosts.shownCount());
    }

    @Test
    void theStepBeingLoadedIsYellowAndIrregularFreightIsSeeThrough() {
        Drawing.State s = state(4, 2, Set.of(), false, Double.POSITIVE_INFINITY, null);
        assertEquals(Colors.HIGHLIGHT, s.colors()[1]);
        assertFalse(Colors.HIGHLIGHT.equals(s.colors()[0]));
        assertEquals(s.colors()[2], s.colors()[3]);
        assertArrayEquals(new boolean[] {false, false, true, true}, s.glass());
    }

    @Test
    void hiddenClassesAndHigherLayersAreLeftOut() {
        Colors.ColorScheme scheme = Colors.colorScheme(LINES, PLACED, "sku", "light");
        String keyOfA = scheme.keyOf(PLACED.get(0));
        Drawing.State hidden = state(4, null, Set.of(keyOfA), true, Double.POSITIVE_INFINITY, null);
        assertArrayEquals(new boolean[] {false, false, true, true}, hidden.shown());
        assertArrayEquals(new boolean[] {false, false, false, false}, hidden.ghost());
        List<Double> levels = Project.tiers(PLACED);
        assertEquals(List.of(0.0, 40.0), levels);
        assertEquals(2, Drawing.tier(levels, null, 1), "nothing picked: everything");
        assertEquals(1, Drawing.tier(levels, levels, 1));
        assertEquals(2, Drawing.tier(levels, new ArrayList<>(levels), 1), "picked for another load: everything");
        assertEquals(Double.POSITIVE_INFINITY, Drawing.cutZ(levels, 2));
        Drawing.State floor = state(4, null, Set.of(), false, Drawing.cutZ(levels, 1), null);
        assertArrayEquals(new boolean[] {true, true, false, false}, floor.shown());
    }

    @Test
    void coloursOfTheCallerReplaceTheScheme() {
        ViewerPaint paint = new ViewerPaint("Status", p -> Docs.num(p, "step", 0) <= 2 ? "#00ff00" : "#ff0000", p -> Docs.num(p, "step", 0) == 1,
                List.of(new ViewerPaint.Entry("Loaded", "#00ff00", false), new ViewerPaint.Entry("To load", "#ff0000", true)));
        Drawing.State s = state(4, 1, Set.of(), false, Double.POSITIVE_INFINITY, paint);
        assertEquals(Colors.HIGHLIGHT, s.colors()[0]);
        assertEquals("#00ff00", s.colors()[1]);
        assertEquals("#ff0000", s.colors()[3]);
        assertArrayEquals(new boolean[] {false, false, false, false}, s.glass(), "the step being loaded is never see-through; the others were not asked to be");
        Drawing.State other = state(4, null, Set.of(), false, Double.POSITIVE_INFINITY, paint);
        assertTrue(other.glass()[0]);
    }

    @Test
    void thePointerFindsTheNearestShownUnit() {
        Drawing.Boxes boxes = Drawing.Boxes.of(PLACED);
        assertEquals(4, boxes.count);
        assertEquals(1, boxes.line[2]);
        boolean[] all = {true, true, true, true};
        // from above, straight down onto the second stack
        OrbitCamera.Ray down = new OrbitCamera.Ray(90, 20, 500, 0, 0, -1);
        assertEquals(3, boxes.pick(down, all));
        assertEquals(1, boxes.pick(down, new boolean[] {true, true, true, false}), "what is not shown is not in the way");
        assertEquals(-1, boxes.pick(new OrbitCamera.Ray(500, 20, 500, 0, 0, -1), all));
        // from the doors along the floor
        assertEquals(1, boxes.pick(new OrbitCamera.Ray(1000, 20, 20, -1, 0, 0), all));
        assertEquals(-1, boxes.pick(new OrbitCamera.Ray(1000, 20, 20, 1, 0, 0), all), "nothing behind the eye");
        Map<Long, Map<String, Object>> byStep = Drawing.byStep(PLACED);
        assertEquals(PLACED.get(2), byStep.get(3L));
        assertEquals(LINES.get(1), Drawing.lineOf(LINES, PLACED.get(2)));
        assertNotNull(Drawing.lineOf(LINES, PLACED.get(0)));
    }
}
