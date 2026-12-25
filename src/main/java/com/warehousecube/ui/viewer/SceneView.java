package com.warehousecube.ui.viewer;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.viewer.SceneData.SceneTheme;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntConsumer;
import javafx.animation.PauseTransition;
import javafx.application.ConditionalFeature;
import javafx.application.Platform;
import javafx.scene.AmbientLight;
import javafx.scene.DepthTest;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.ParallelCamera;
import javafx.scene.PerspectiveCamera;
import javafx.scene.SceneAntialiasing;
import javafx.scene.SnapshotParameters;
import javafx.scene.SubScene;
import javafx.scene.image.WritableImage;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.TriangleMesh;
import javafx.scene.transform.Affine;
import javafx.util.Duration;

/**
 * The 3D picture itself: the trailer, what is built into it, the freight, and the camera
 * that the mouse moves. It draws what it is told with {@link #show} and reports what the
 * pointer does; it knows nothing of plans or of the application's state.
 *
 * <p>Everything stands in one group that carries the trailer's own coordinates, so sizes
 * and positions are centimetres: x from the front wall, y from the left wall, z above the
 * floor. Freight is gathered into a few meshes ({@link #BATCH} units each) that take their
 * colours from one small picture, so a load of ten thousand units is a few dozen things to
 * draw and a step of the loading sequence rebuilds one of them. The picture is drawn again
 * only when something changed.
 */
public final class SceneView extends Region {
    /** Units per mesh. */
    public static final int BATCH = 256;
    /** Width of the outline along each edge of a side, in pixels at the distance the camera looks at. */
    static final double RIM_PX = 0.6;
    private static final double GHOST_OPACITY = 0.45;
    private static final double STRUCTURE_OPACITY = 0.72;
    /** Line and outline widths follow the zoom in steps of this factor. */
    private static final double WIDTH_STEP = 1.25;

    /** A box: x, y, z, length, width, height. */
    public record Cuboid(double x, double y, double z, double l, double w, double h) {
    }

    /**
     * Everything the picture shows.
     *
     * @param truck      the trailer (length_cm, width_cm, height_cm, door sizes, structures)
     * @param walls      which of left, right, front, doors, roof, floor are drawn
     * @param theme      the colours, with the opacity of the walls already chosen
     * @param unit       the length unit, for the spacing of the floor grid
     * @param boxes      the placed units
     * @param state      which of them are drawn, and how
     * @param lines      the freight lines, for the labels on the freight
     * @param outlines   draw the outlines of the boxes
     * @param labels     print the labels on the freight
     * @param freeFrom   where the free floor at the doors starts, or null to show none
     * @param current    the heavy frame of the unit being loaded, or null
     * @param selected   the heavy frame of the selected unit, or null
     * @param measured   the unit whose distances to the walls are drawn, or null
     * @param flat       true proportions (no perspective)
     */
    public record Input(Map<String, Object> truck, Map<String, Object> walls, SceneTheme theme, String unit, Drawing.Boxes boxes, Drawing.State state,
            List<Map<String, Object>> lines, boolean outlines, boolean labels, Double freeFrom, Cuboid current, Cuboid selected, Cuboid measured,
            boolean flat) {
    }

    private final OrbitCamera camera = new OrbitCamera();
    private final Group world = new Group();
    private final Affine eye = new Affine();
    private final SubScene sub;
    private final PerspectiveCamera perspective = new PerspectiveCamera(true);
    private final ParallelCamera parallel = new ParallelCamera();

    private Input input;
    private Palette palette;
    private Palette structurePalette;
    private LabelAtlas atlas;
    private List<Map<String, Object>> atlasLines;
    private int[] rows = new int[0];
    private final List<Batch> batches = new ArrayList<>();
    private Drawing.Boxes batchedBoxes;
    private final PhongMaterial solidMaterial = new PhongMaterial(Color.WHITE);
    private final PhongMaterial ghostMaterial = new PhongMaterial();
    private final PhongMaterial labelMaterial = new PhongMaterial(Color.WHITE);

    private final List<Node> shell = new ArrayList<>();
    private final List<Node> grid = new ArrayList<>();
    private final List<Node> structures = new ArrayList<>();
    private final List<Node> free = new ArrayList<>();
    private final List<Node> frames = new ArrayList<>();
    /** Nodes drawn back to front: each with the point its distance is measured to. */
    private final List<Sorted> sorted = new ArrayList<>();

    private double rimCm;
    private double lineCm;
    private int glassTurn;
    private String pendingView = "iso";
    private boolean framed;
    private String framedKey = "";
    private final PauseTransition settle = new PauseTransition(Duration.millis(140));
    private Runnable onCamera = () -> { };
    private IntConsumer onPick = i -> { };
    private IntConsumer onHover = i -> { };
    private Runnable onMissed = () -> { };

    // the mouse
    private enum Drag { NONE, ROTATE, PAN, DOLLY }
    private Drag drag = Drag.NONE;
    private double lastX;
    private double lastY;
    private double pressX;
    private double pressY;
    private int pressKind;
    private int hover = -1;

    // what the last change cost, for measurements
    private double lastBuildMillis;
    private int lastBuiltBatches;

    private record Sorted(Node node, double x, double y, double z) {
    }

    private static final class Batch {
        final int from;
        final int to;
        MeshView solid;
        MeshView glass;
        MeshView ghost;
        MeshView labels;
        long signature = Long.MIN_VALUE;
        boolean hasGlass;
        // the middle of its units
        double cx;
        double cy;
        double cz;

        Batch(int from, int to) {
            this.from = from;
            this.to = to;
        }
    }

    /** Whether this computer can draw 3D at all. */
    public static boolean supported() {
        return Platform.isSupported(ConditionalFeature.SCENE3D);
    }

    public SceneView() {
        world.getTransforms().setAll(eye);
        world.setMouseTransparent(true);
        Group root = new Group(world, new AmbientLight(Color.WHITE));
        sub = new SubScene(root, 16, 16, true, SceneAntialiasing.BALANCED);
        sub.setMouseTransparent(true);
        sub.setManaged(false);
        perspective.setVerticalFieldOfView(true);
        perspective.setFieldOfView(OrbitCamera.FOV);
        sub.setCamera(perspective);
        getChildren().add(sub);
        setMinSize(0, 0);
        setPickOnBounds(true);
        settle.setOnFinished(e -> settled());
        addEventHandler(MouseEvent.MOUSE_PRESSED, this::pressed);
        addEventHandler(MouseEvent.MOUSE_DRAGGED, this::dragged);
        addEventHandler(MouseEvent.MOUSE_RELEASED, this::released);
        addEventHandler(MouseEvent.MOUSE_MOVED, e -> hoverAt(e.getX(), e.getY()));
        addEventHandler(MouseEvent.MOUSE_EXITED, e -> {
            if (drag == Drag.NONE) {
                setHover(-1);
            }
        });
        addEventHandler(ScrollEvent.SCROLL, e -> {
            if (e.getDeltaY() != 0) {
                camera.dolly(e.getDeltaY() > 0 ? 1 : -1);
                cameraMoved();
                hoverAt(e.getX(), e.getY());
            }
            e.consume();
        });
    }

    // ------------------------------------------------------------------ what the owner is told

    /** Called after every movement of the camera and every change of size. */
    public void onCamera(Runnable listener) {
        onCamera = listener;
    }

    /** Called with the index of the unit that was clicked. */
    public void onPick(IntConsumer listener) {
        onPick = listener;
    }

    /** Called with the index of the unit under the pointer, or -1. */
    public void onHover(IntConsumer listener) {
        onHover = listener;
    }

    /** Called when a click met no unit. */
    public void onMissed(Runnable listener) {
        onMissed = listener;
    }

    public OrbitCamera camera() {
        return camera;
    }

    /** Milliseconds the last change of the freight took to build, and how many meshes it rebuilt. */
    public double lastBuildMillis() {
        return lastBuildMillis;
    }

    public int lastBuiltBatches() {
        return lastBuiltBatches;
    }

    /** Triangles the freight is drawn with at the moment. */
    public int triangles() {
        int n = 0;
        for (Batch b : batches) {
            for (MeshView v : new MeshView[] {b.solid, b.glass, b.ghost, b.labels}) {
                if (v != null && v.isVisible()) {
                    n += ((TriangleMesh) v.getMesh()).getFaces().size() / 6;
                }
            }
        }
        return n;
    }

    /** Meshes the freight is drawn with at the moment. */
    public int meshes() {
        int n = 0;
        for (Batch b : batches) {
            for (MeshView v : new MeshView[] {b.solid, b.glass, b.ghost, b.labels}) {
                if (v != null && v.isVisible()) {
                    n++;
                }
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ size and camera

    @Override
    protected void layoutChildren() {
        double w = getWidth();
        double h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        if (sub.getWidth() != w || sub.getHeight() != h) {
            sub.setWidth(w);
            sub.setHeight(h);
            camera.resize(w, h);
            applyView();
            cameraMoved();
        }
    }

    /** Look from one of the named views: iso, top, left, right, front, rear. */
    public void view(String name) {
        pendingView = name;
        framed = false;
        applyView();
        cameraMoved();
    }

    /** Frame the trailer when a view was asked for or the trailer changed size; otherwise leave the camera alone. */
    private void applyView() {
        if (input == null || getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        Map<String, Object> t = input.truck();
        String key = Docs.num(t, "length_cm", 0) + "|" + Docs.num(t, "width_cm", 0) + "|" + Docs.num(t, "height_cm", 0);
        if (framed && key.equals(framedKey)) {
            return;
        }
        camera.frame(pendingView, Docs.num(t, "length_cm", 0), Docs.num(t, "width_cm", 0), Docs.num(t, "height_cm", 0));
        framed = true;
        framedKey = key;
    }

    private void cameraMoved() {
        if (input == null) {
            return;
        }
        placeCamera();
        double cm = camera.cmPerPixel();
        double wanted = quantized(cm);
        if (wanted != lineCm) {
            lineCm = wanted;
            buildShell();
            buildGrid();
            buildStructures();
            buildFree();
            buildFrames();
        }
        settle.playFromStart();
        order();
        onCamera.run();
    }

    private static double quantized(double cm) {
        return Math.pow(WIDTH_STEP, Math.round(Math.log(Math.max(cm, 1e-6)) / Math.log(WIDTH_STEP)));
    }

    private boolean anyGlass() {
        for (Batch b : batches) {
            if (b.hasGlass) {
                return true;
            }
        }
        return false;
    }

    /** The camera came to rest: outlines get the width of the new zoom, see-through boxes their new order. */
    private void settled() {
        if (input == null) {
            return;
        }
        glassTurn++;
        buildShell();
        buildGrid();
        buildStructures();
        buildFree();
        buildFrames();
        buildBoxes();
        order();
    }

    private void placeCamera() {
        double[] m = camera.engineToEye();
        if (camera.flat()) {
            if (sub.getCamera() != parallel) {
                sub.setCamera(parallel);
            }
            double depth = Math.max(sub.getWidth(), sub.getHeight()) / 2 * 0.98;
            eye.setToTransform(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8] * depth, m[9] * depth, m[10] * depth, m[11] * depth);
            return;
        }
        if (sub.getCamera() != perspective) {
            sub.setCamera(perspective);
        }
        eye.setToTransform(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8], m[9], m[10], m[11]);
        // the clipping planes hug the trailer, which keeps the depth test exact at any distance
        Map<String, Object> t = input.truck();
        double length = Docs.num(t, "length_cm", 0);
        double width = Docs.num(t, "width_cm", 0);
        double height = Docs.num(t, "height_cm", 0);
        double depth = camera.depthOf(length / 2, width / 2, height / 2);
        double radius = Math.sqrt(length * length + width * width + height * height) * 0.01 * 0.5 + Math.max(length, width) * 0.01 * 0.6 + 1;
        double centre = Math.sqrt(sq(camera.position()[0] - length * 0.005) + sq(camera.position()[1] - height * 0.005) + sq(camera.position()[2] + width * 0.005));
        perspective.setNearClip(Math.max(OrbitCamera.NEAR, Math.min(depth, centre) - radius));
        perspective.setFarClip(Math.min(OrbitCamera.FAR, centre + radius));
    }

    private static double sq(double v) {
        return v * v;
    }

    /** Things that are see-through are drawn from the farthest to the nearest. */
    private void order() {
        for (Sorted s : sorted) {
            s.node().setViewOrder(Math.max(1, 100 + camera.depthOf(s.x(), s.y(), s.z())));
        }
    }

    // ------------------------------------------------------------------ the mouse

    private void pressed(MouseEvent e) {
        requestFocus();
        pressX = e.getX();
        pressY = e.getY();
        lastX = e.getX();
        lastY = e.getY();
        int at = pickAt(e.getX(), e.getY());
        pressKind = at < 0 ? 0 : input.state().glass()[at] ? 2 : 1;
        boolean modifier = e.isControlDown() || e.isMetaDown() || e.isShiftDown();
        if (e.getButton() == MouseButton.PRIMARY) {
            drag = modifier ? Drag.PAN : Drag.ROTATE;
        } else if (e.getButton() == MouseButton.MIDDLE) {
            drag = Drag.DOLLY;
        } else if (e.getButton() == MouseButton.SECONDARY) {
            drag = modifier ? Drag.ROTATE : Drag.PAN;
        } else {
            drag = Drag.NONE;
        }
    }

    private void dragged(MouseEvent e) {
        double dx = e.getX() - lastX;
        double dy = e.getY() - lastY;
        lastX = e.getX();
        lastY = e.getY();
        switch (drag) {
            case ROTATE -> camera.rotate(dx, dy);
            case PAN -> camera.pan(dx, dy);
            case DOLLY -> camera.dolly(dy > 0 ? -1 : dy < 0 ? 1 : 0);
            default -> { }
        }
        if (drag != Drag.NONE) {
            cameraMoved();
        }
        hoverAt(e.getX(), e.getY());
    }

    private void released(MouseEvent e) {
        drag = Drag.NONE;
        if (input == null) {
            return;
        }
        double moved = Math.hypot(e.getX() - pressX, e.getY() - pressY);
        boolean inside = contains(e.getX(), e.getY());
        int at = inside ? pickAt(e.getX(), e.getY()) : -1;
        if (e.getButton() == MouseButton.PRIMARY && inside) {
            if (at >= 0) {
                // a click counts for the freight it started on, as long as it also ends on freight of that kind
                if (pressKind == (input.state().glass()[at] ? 2 : 1)) {
                    onPick.accept(at);
                }
            } else if (moved <= 2) {
                onMissed.run();
            }
        } else if (e.getButton() == MouseButton.SECONDARY && inside && at < 0 && moved <= 2) {
            onMissed.run();
        }
        if (!inside) {
            setHover(-1);
        }
    }

    /** The index of the unit drawn at a point of the view, or -1. */
    public int unitAt(double x, double y) {
        return pickAt(x, y);
    }

    private int pickAt(double x, double y) {
        if (input == null || input.boxes().count == 0 || getWidth() <= 0) {
            return -1;
        }
        return input.boxes().pick(camera.rayThrough(x, y), input.state().shown());
    }

    private void hoverAt(double x, double y) {
        setHover(contains(x, y) ? pickAt(x, y) : -1);
    }

    private void setHover(int index) {
        if (index != hover) {
            hover = index;
            onHover.accept(index);
        }
    }

    // ------------------------------------------------------------------ building

    /** Draw this. Only what differs from what is on screen is built again. */
    public void show(Input next) {
        Input was = input;
        input = next;
        boolean themed = was == null || !was.theme().equals(next.theme());
        boolean truckChanged = was == null || !same(was.truck(), next.truck());
        if (themed || palette == null) {
            palette = new Palette(Shade.unlit(next.theme().edge()), next.theme().edgeOpacity());
            structurePalette = null;
            tint(ghostMaterial, Shade.withOpacity(Shade.unlit(next.theme().frame()), GHOST_OPACITY));
            sub.setFill(Shade.parse(next.theme().background()));
            for (Batch b : batches) {
                b.signature = Long.MIN_VALUE;
            }
        }
        if (was == null || was.flat() != next.flat()) {
            camera.setFlat(next.flat());
        }
        boolean wasFramed = framed && !truckChanged;
        applyView();
        placeCamera();
        double wanted = quantized(camera.cmPerPixel());
        boolean widths = wanted != lineCm;
        lineCm = wanted;
        if (themed || truckChanged || widths || !Objects.equals(was.walls(), next.walls())) {
            buildShell();
        }
        if (themed || truckChanged || widths || !Objects.equals(was.unit(), next.unit())) {
            buildGrid();
        }
        if (themed || truckChanged || widths) {
            buildStructures();
        }
        if (themed || truckChanged || widths || !Objects.equals(was.freeFrom(), next.freeFrom())) {
            buildFree();
        }
        if (themed || widths || !Objects.equals(was.current(), next.current()) || !Objects.equals(was.selected(), next.selected())
                || !Objects.equals(was.measured(), next.measured())) {
            buildFrames();
        }
        buildBoxes();
        order();
        if (!wasFramed || was == null || was.flat() != next.flat() || widths) {
            onCamera.run();
        }
    }

    /** The same trailer for the picture: its sizes, its doors and what is built into it. */
    private static boolean same(Map<String, Object> a, Map<String, Object> b) {
        if (a == b) {
            return true;
        }
        for (String key : new String[] {"length_cm", "width_cm", "height_cm", "door_width_cm", "door_height_cm", "structures"}) {
            if (!Docs.same(a.get(key), b.get(key))) {
                return false;
            }
        }
        return true;
    }

    /**
     * A material of one colour. A see-through colour goes into a small picture: pictures are
     * blended as they should be, the colour of a material is not.
     */
    private static PhongMaterial paint(int argb) {
        PhongMaterial material = new PhongMaterial(Color.WHITE);
        tint(material, argb);
        return material;
    }

    private static void tint(PhongMaterial material, int argb) {
        if ((argb >>> 24) == 0xff) {
            material.setDiffuseMap(null);
            material.setDiffuseColor(Shade.color(argb));
            return;
        }
        WritableImage pixel = new WritableImage(2, 2);
        for (int i = 0; i < 4; i++) {
            pixel.getPixelWriter().setArgb(i % 2, i / 2, argb);
        }
        material.setDiffuseColor(Color.WHITE);
        material.setDiffuseMap(pixel);
    }

    private MeshView add(List<Node> layer, Geometry g, PhongMaterial material, CullFace cull, double viewOrder) {
        MeshView v = new MeshView(g.mesh());
        v.setMaterial(material);
        v.setCullFace(cull);
        v.setMouseTransparent(true);
        v.setViewOrder(viewOrder);
        layer.add(v);
        world.getChildren().add(v);
        return v;
    }

    /** A see-through piece: drawn after everything solid, the farther ones first. */
    private void addSorted(List<Node> layer, Geometry g, PhongMaterial material, CullFace cull, double x, double y, double z) {
        sorted.add(new Sorted(add(layer, g, material, cull, 100), x, y, z));
    }

    private void clear(List<Node> layer) {
        world.getChildren().removeAll(layer);
        sorted.removeIf(s -> layer.contains(s.node()));
        layer.clear();
    }

    private static final double OPAQUE = 10000;
    private static final double LINES = 5000;

    private void buildShell() {
        clear(shell);
        Map<String, Object> t = input.truck();
        Map<String, Object> walls = input.walls();
        SceneTheme theme = input.theme();
        double length = Docs.num(t, "length_cm", 0);
        double width = Docs.num(t, "width_cm", 0);
        double height = Docs.num(t, "height_cm", 0);
        Double dw = Docs.num(t, "door_width_cm");
        Double dh = Docs.num(t, "door_height_cm");
        double doorW = Math.min(dw == null ? width : dw, width);
        double doorH = Math.min(dh == null ? height : dh, height);
        double y0 = (width - doorW) / 2;
        double alpha = theme.wallOpacity();
        if (Docs.bool(walls, "floor")) {
            // a hair under the freight, so that what stands on the floor never flickers with it
            double z = -0.2;
            Geometry top = new Geometry();
            top.sheet(p(0, 0, z), p(length, 0, z), p(length, width, z), p(0, width, z));
            add(shell, top, paint(Shade.lit(theme.floor(), 0, 0, 1)), CullFace.BACK, OPAQUE);
            Geometry under = new Geometry();
            under.sheet(p(0, 0, z), p(0, width, z), p(length, width, z), p(length, 0, z));
            add(shell, under, paint(Shade.lit(theme.floor(), 0, 0, -1)), CullFace.BACK, OPAQUE);
        }
        // walls face inward: the ones between the camera and the load are not drawn at all
        if (Docs.bool(walls, "front")) {
            Geometry g = new Geometry();
            g.sheet(p(0, 0, 0), p(0, width, 0), p(0, width, height), p(0, 0, height));
            addSorted(shell, g, paint(Shade.withOpacity(Shade.lit(theme.wall(), 1, 0, 0), alpha)), CullFace.BACK, 0, width / 2, height / 2);
        }
        if (Docs.bool(walls, "left")) {
            Geometry g = new Geometry();
            g.sheet(p(0, 0, 0), p(0, 0, height), p(length, 0, height), p(length, 0, 0));
            addSorted(shell, g, paint(Shade.withOpacity(Shade.lit(theme.wall(), 0, 1, 0), alpha)), CullFace.BACK, length / 2, 0, height / 2);
        }
        if (Docs.bool(walls, "right")) {
            Geometry g = new Geometry();
            g.sheet(p(0, width, 0), p(length, width, 0), p(length, width, height), p(0, width, height));
            addSorted(shell, g, paint(Shade.withOpacity(Shade.lit(theme.wall(), 0, -1, 0), alpha)), CullFace.BACK, length / 2, width, height / 2);
        }
        if (Docs.bool(walls, "roof")) {
            Geometry g = new Geometry();
            g.sheet(p(0, 0, height), p(0, width, height), p(length, width, height), p(length, 0, height));
            addSorted(shell, g, paint(Shade.withOpacity(Shade.lit(theme.wall(), 0, 0, -1), alpha * 0.7)), CullFace.BACK, length / 2, width / 2, height);
        }
        if (Docs.bool(walls, "doors")) {
            // door leaves swung open against the sides, and the opening they leave
            for (double y : new double[] {y0 - 1, y0 + doorW + 1}) {
                double x1 = length + doorW / 2;
                Geometry out = new Geometry();
                out.sheet(p(length, y, 0), p(x1, y, 0), p(x1, y, doorH), p(length, y, doorH));
                addSorted(shell, out, paint(Shade.withOpacity(Shade.lit(theme.wall(), 0, -1, 0), alpha * 0.9)), CullFace.BACK, length + doorW / 4, y, doorH / 2);
                Geometry in = new Geometry();
                in.sheet(p(length, y, 0), p(length, y, doorH), p(x1, y, doorH), p(x1, y, 0));
                addSorted(shell, in, paint(Shade.withOpacity(Shade.lit(theme.wall(), 0, 1, 0), alpha * 0.9)), CullFace.BACK, length + doorW / 4, y, doorH / 2);
            }
            Geometry opening = new Geometry();
            bar(opening, length, y0, 0, length, y0, doorH, 2.5);
            bar(opening, length, y0, doorH, length, y0 + doorW, doorH, 2.5);
            bar(opening, length, y0 + doorW, doorH, length, y0 + doorW, 0, 2.5);
            add(shell, opening, paint(Shade.unlit(theme.frame())), CullFace.NONE, LINES);
        }
        Geometry frame = new Geometry();
        edges(frame, 0, 0, 0, length, width, height, 1);
        add(shell, frame, paint(Shade.withOpacity(Shade.unlit(theme.frame()), 0.9)), CullFace.NONE, LINES);
    }

    /** Lines keep their width on screen: a long one is made of pieces, each as wide as its distance asks. */
    private static final double PIECE = 160;

    private void bar(Geometry g, double ax, double ay, double az, double bx, double by, double bz, double pixels) {
        double length = Math.sqrt(sq(bx - ax) + sq(by - ay) + sq(bz - az));
        int pieces = camera.flat() ? 1 : Math.max(1, (int) Math.ceil(length / PIECE));
        for (int i = 0; i < pieces; i++) {
            double t0 = (double) i / pieces;
            double t1 = (double) (i + 1) / pieces;
            double tm = (t0 + t1) / 2;
            double wide = pixels * camera.cmPerPixelAt(ax + (bx - ax) * tm, ay + (by - ay) * tm, az + (bz - az) * tm);
            g.line(ax + (bx - ax) * t0, ay + (by - ay) * t0, az + (bz - az) * t0, ax + (bx - ax) * t1, ay + (by - ay) * t1, az + (bz - az) * t1, wide);
        }
    }

    /** A line lying on the floor. */
    private void flatBar(Geometry g, double ax, double ay, double bx, double by, double z, double pixels) {
        double length = Math.hypot(bx - ax, by - ay);
        int pieces = camera.flat() ? 1 : Math.max(1, (int) Math.ceil(length / PIECE));
        for (int i = 0; i < pieces; i++) {
            double t0 = (double) i / pieces;
            double t1 = (double) (i + 1) / pieces;
            double tm = (t0 + t1) / 2;
            double wide = pixels * camera.cmPerPixelAt(ax + (bx - ax) * tm, ay + (by - ay) * tm, z);
            g.strip(ax + (bx - ax) * t0, ay + (by - ay) * t0, ax + (bx - ax) * t1, ay + (by - ay) * t1, z, wide);
        }
    }

    /** The twelve edges of a box. */
    private void edges(Geometry g, double x, double y, double z, double l, double w, double h, double pixels) {
        double[][] c = new double[8][];
        for (int i = 0; i < 8; i++) {
            c[i] = new double[] {x + (i & 1) * l, y + ((i >> 1) & 1) * w, z + ((i >> 2) & 1) * h};
        }
        for (int[] e : Geometry.EDGE_PAIRS) {
            bar(g, c[e[0]][0], c[e[0]][1], c[e[0]][2], c[e[1]][0], c[e[1]][1], c[e[1]][2], pixels);
        }
    }

    private static double[] p(double x, double y, double z) {
        return new double[] {x, y, z};
    }

    /** Measurement grid on the floor. */
    private void buildGrid() {
        clear(grid);
        Map<String, Object> t = input.truck();
        double length = Docs.num(t, "length_cm", 0);
        double width = Docs.num(t, "width_cm", 0);
        SceneData.GridSteps steps = SceneData.gridSteps(input.unit(), length);
        List<Double> marks = SceneData.gridMarks(length, steps.minor(), steps.major());
        double z = 0.4;
        Geometry thin = new Geometry();
        Geometry bold = new Geometry();
        for (int k = 1; k * steps.minor() < length - 1e-6; k++) {
            double x = k * steps.minor();
            if (marks.contains(x)) {
                flatBar(bold, x, 0, x, width, z, 1.5);
            } else {
                flatBar(thin, x, 0, x, width, z, 1);
            }
        }
        for (int k = 1; k * steps.minor() < width - 1e-6; k++) {
            flatBar(thin, 0, k * steps.minor(), length, k * steps.minor(), z, 1);
        }
        if (!thin.isEmpty()) {
            add(grid, thin, paint(Shade.unlit(input.theme().grid())), CullFace.NONE, OPAQUE - 1);
        }
        if (!bold.isEmpty()) {
            add(grid, bold, paint(Shade.unlit(input.theme().gridMajor())), CullFace.NONE, OPAQUE - 2);
        }
    }

    /** What is built into the body: solid structures as grey blocks, areas to keep clear as a red outline. */
    private void buildStructures() {
        clear(structures);
        Object list = input.truck().get("structures");
        if (list == null) {
            return;
        }
        SceneTheme theme = input.theme();
        if (structurePalette == null) {
            structurePalette = new Palette(0, 0, STRUCTURE_OPACITY);
        }
        for (Map<String, Object> s : Docs.maps(list)) {
            boolean clear = "keep_clear".equals(Docs.str(s, "kind"));
            double x = Docs.num(s, "x_cm", 0);
            double y = Docs.num(s, "y_cm", 0);
            double z = Docs.num(s, "z_cm", 0);
            double l = Docs.num(s, "length_cm", 0);
            double w = Docs.num(s, "width_cm", 0);
            double h = Docs.num(s, "height_cm", 0);
            Geometry body = new Geometry();
            if (clear) {
                body.solid(x, y, z, l, w, h);
                add(structures, body, paint(Shade.withOpacity(Shade.unlit("#d64545"), 0.1)), CullFace.BACK, 12);
            } else {
                body.box(x, y, z, l, w, h, structurePalette, structurePalette.row(theme.frame()), Palette.GLASS, Palette.GLASS_EDGE, 0);
                PhongMaterial m = new PhongMaterial(Color.WHITE);
                m.setDiffuseMap(structurePalette.image());
                addSorted(structures, body, m, CullFace.BACK, x + l / 2, y + w / 2, z + h / 2);
            }
            Geometry edges = new Geometry();
            edges(edges, x, y, z, l, w, h, clear ? 1.5 : 1);
            add(structures, edges, paint(Shade.unlit(clear ? "#d64545" : theme.dark() ? "#dfe6f1" : "#27313f")), CullFace.NONE, clear ? 11 : LINES);
        }
    }

    /** The clear length at the doors, shaded on the floor with a measuring line across it. */
    private void buildFree() {
        clear(free);
        if (input.freeFrom() == null) {
            return;
        }
        Map<String, Object> t = input.truck();
        double length = Docs.num(t, "length_cm", 0);
        double width = Docs.num(t, "width_cm", 0);
        double from = input.freeFrom();
        double span = length - from;
        if (!(span > 1)) {
            return;
        }
        Geometry area = new Geometry();
        area.sheet(p(from, 0, 0.9), p(length, 0, 0.9), p(length, width, 0.9), p(from, width, 0.9));
        addSorted(free, area, paint(Shade.withOpacity(Shade.unlit("#16a34a"), 0.16)), CullFace.NONE, from + span / 2, width / 2, 0.9);
        double z = 1.2;
        double y = width / 2;
        double tick = Math.min(18, width / 8);
        Geometry lines = new Geometry();
        flatBar(lines, from, y, length, y, z, 2);
        flatBar(lines, from, y - tick, from, y + tick, z, 2);
        flatBar(lines, length, y - tick, length, y + tick, z, 2);
        flatBar(lines, from, 0, from, width, z, 2);
        add(free, lines, paint(Shade.unlit("#15803d")), CullFace.NONE, 90);
    }

    /** The heavy outlines around single units, and the dashed lines from the walls and the floor to one of them. */
    private void buildFrames() {
        clear(frames);
        SceneTheme theme = input.theme();
        if (input.measured() != null) {
            Cuboid b = input.measured();
            double z = 0.8;
            double thick = 1.5 * camera.cmPerPixelAt(b.x() + b.l() / 2, b.y() + b.w() / 2, b.z());
            Geometry g = new Geometry();
            double yc = b.y() + b.w() / 2;
            if (b.x() > 0.5) {
                g.dashed(0, yc, z, b.x(), yc, z, thick, 6, 4);
            }
            double xc = b.x() + b.l() / 2;
            if (b.y() > 0.5) {
                g.dashed(xc, 0, z, xc, b.y(), z, thick, 6, 4);
            }
            if (b.z() > 0.5) {
                g.dashed(b.x() + b.l(), b.y(), 0, b.x() + b.l(), b.y(), b.z(), thick, 6, 4);
            }
            if (!g.isEmpty()) {
                add(frames, g, paint(Shade.unlit(theme.dark() ? "#ffffff" : "#0f1722")), CullFace.NONE, -15).setDepthTest(DepthTest.DISABLE);
            }
        }
        if (input.selected() != null) {
            frame(input.selected(), theme.dark() ? "#ffffff" : "#0f1722", 3, -20);
        }
        if (input.current() != null) {
            frame(input.current(), "#0f1722", 3.5, -21);
        }
    }

    private void frame(Cuboid b, String color, double widthPx, double viewOrder) {
        double inflate = 0.6;
        Geometry g = new Geometry();
        edges(g, b.x() - inflate, b.y() - inflate, b.z() - inflate, b.l() + 2 * inflate, b.w() + 2 * inflate, b.h() + 2 * inflate, widthPx);
        add(frames, g, paint(Shade.unlit(color)), CullFace.NONE, viewOrder).setDepthTest(DepthTest.DISABLE);
    }

    // ------------------------------------------------------------------ the freight

    private void buildBoxes() {
        long started = System.nanoTime();
        Drawing.Boxes boxes = input.boxes();
        Drawing.State state = input.state();
        if (boxes != batchedBoxes) {
            for (Batch b : batches) {
                for (MeshView v : new MeshView[] {b.solid, b.glass, b.ghost, b.labels}) {
                    if (v != null) {
                        world.getChildren().remove(v);
                        sorted.removeIf(s -> s.node() == v);
                    }
                }
            }
            batches.clear();
            for (int from = 0; from < boxes.count; from += BATCH) {
                Batch b = new Batch(from, Math.min(boxes.count, from + BATCH));
                for (int i = b.from; i < b.to; i++) {
                    b.cx += (boxes.x[i] + boxes.l[i] / 2) / (b.to - b.from);
                    b.cy += (boxes.y[i] + boxes.w[i] / 2) / (b.to - b.from);
                    b.cz += (boxes.z[i] + boxes.h[i] / 2) / (b.to - b.from);
                }
                batches.add(b);
            }
            batchedBoxes = boxes;
        }
        if (rows.length < boxes.count) {
            rows = new int[boxes.count];
        }
        int layout = palette.layout();
        for (int i = 0; i < boxes.count; i++) {
            rows[i] = palette.row(state.colors()[i]);
        }
        if (palette.layout() != layout) {
            for (Batch b : batches) {
                b.signature = Long.MIN_VALUE;
            }
        }
        if (palette.stale() || solidMaterial.getDiffuseMap() == null) {
            solidMaterial.setDiffuseMap(palette.image());
        }
        boolean labels = input.labels() && boxes.count > 0;
        if (labels && (atlas == null || atlasLines != input.lines())) {
            atlas = LabelAtlas.of(input.lines());
            atlasLines = input.lines();
            labelMaterial.setDiffuseMap(atlas.image());
            for (Batch b : batches) {
                b.signature = Long.MIN_VALUE;
            }
        }
        rimCm = quantized(camera.cmPerPixel()) * RIM_PX;
        int rebuilt = 0;
        for (Batch b : batches) {
            // the outlines of a batch are as wide as its distance asks, so that they look alike near and far
            double ghostRim = quantized(camera.cmPerPixelAt(b.cx, b.cy, b.cz)) * RIM_PX;
            double rim = input.outlines() ? ghostRim : 0;
            long sig = 17;
            boolean glass = false;
            for (int i = b.from; i < b.to; i++) {
                int code = (state.shown()[i] ? 1 : 0) | (state.ghost()[i] ? 2 : 0) | (state.glass()[i] ? 4 : 0);
                sig = sig * 1000003L + (((long) rows[i]) << 3 | code);
                glass |= state.shown()[i] && state.glass()[i];
            }
            sig = sig * 31 + Double.doubleToLongBits(rim);
            sig = sig * 31 + Double.doubleToLongBits(ghostRim);
            sig = sig * 31 + (labels ? 1 : 0);
            sig = sig * 31 + (glass ? glassTurn : 0);
            if (sig == b.signature) {
                continue;
            }
            b.signature = sig;
            b.hasGlass = glass;
            rebuild(b, boxes, state, rim, ghostRim, labels);
            rebuilt++;
        }
        lastBuiltBatches = rebuilt;
        lastBuildMillis = (System.nanoTime() - started) / 1e6;
    }

    private void rebuild(Batch b, Drawing.Boxes boxes, Drawing.State state, double rim, double ghostRim, boolean labels) {
        Geometry solid = new Geometry();
        Geometry ghost = new Geometry();
        Geometry stickers = new Geometry();
        List<Integer> glassy = new ArrayList<>();
        for (int i = b.from; i < b.to; i++) {
            if (state.shown()[i]) {
                if (state.glass()[i]) {
                    glassy.add(i);
                } else {
                    solid.box(boxes.x[i], boxes.y[i], boxes.z[i], boxes.l[i], boxes.w[i], boxes.h[i], palette, rows[i], Palette.FACE, Palette.EDGE, rim);
                }
                if (labels && boxes.line[i] >= 0) {
                    sticker(stickers, boxes, i);
                }
            } else if (state.ghost()[i]) {
                ghost.boxRims(boxes.x[i], boxes.y[i], boxes.z[i], boxes.l[i], boxes.w[i], boxes.h[i], ghostRim);
            }
        }
        Geometry glass = new Geometry();
        if (!glassy.isEmpty()) {
            // see-through boxes hide what is drawn after them behind them: the farthest go first
            double[] depth = new double[glassy.size()];
            Integer[] by = new Integer[glassy.size()];
            for (int k = 0; k < by.length; k++) {
                int i = glassy.get(k);
                by[k] = k;
                depth[k] = camera.depthOf(boxes.x[i] + boxes.l[i] / 2, boxes.y[i] + boxes.w[i] / 2, boxes.z[i] + boxes.h[i] / 2);
            }
            Arrays.sort(by, (p, q) -> Double.compare(depth[q], depth[p]));
            for (Integer k : by) {
                int i = glassy.get(k);
                glass.box(boxes.x[i], boxes.y[i], boxes.z[i], boxes.l[i], boxes.w[i], boxes.h[i], palette, rows[i], Palette.GLASS, Palette.GLASS_EDGE, rim);
            }
        }
        b.solid = put(b.solid, solid, solidMaterial, CullFace.BACK, OPAQUE, false, 0, 0, 0);
        b.glass = put(b.glass, glass, solidMaterial, CullFace.BACK, 100, true, b.cx, b.cy, b.cz);
        b.ghost = put(b.ghost, ghost, ghostMaterial, CullFace.NONE, 100, true, b.cx, b.cy, b.cz);
        b.labels = put(b.labels, stickers, labelMaterial, CullFace.BACK, 60, false, 0, 0, 0);
    }

    /** Fill the mesh of one part of a batch, making its node the first time it has something to draw. */
    private MeshView put(MeshView view, Geometry g, PhongMaterial material, CullFace cull, double viewOrder, boolean sort, double x, double y, double z) {
        if (g.isEmpty()) {
            if (view != null) {
                view.setVisible(false);
            }
            return view;
        }
        if (view == null) {
            MeshView made = new MeshView(g.mesh());
            made.setMaterial(material);
            made.setCullFace(cull);
            made.setMouseTransparent(true);
            made.setViewOrder(viewOrder);
            world.getChildren().add(made);
            if (sort) {
                sorted.add(new Sorted(made, x, y, z));
            }
            return made;
        }
        g.fill((TriangleMesh) view.getMesh());
        view.setVisible(true);
        return view;
    }

    /** One sticker on the top and one at the door side of a unit. */
    private void sticker(Geometry g, Drawing.Boxes b, int i) {
        int col = b.line[i] % atlas.cols();
        int row = b.line[i] / atlas.cols();
        float u0 = (float) col / atlas.cols();
        float u1 = (float) (col + 1) / atlas.cols();
        float v0 = (float) row / atlas.rows();
        float v1 = (float) (row + 1) / atlas.rows();
        double x = b.x[i];
        double y = b.y[i];
        double z = b.z[i];
        double l = b.l[i];
        double w = b.w[i];
        double h = b.h[i];
        // top face: reads from the doors, text running across the trailer
        double topW = Math.min(Math.min(w * 0.86, l * 0.86 * 4), 90);
        double cx = x + l / 2;
        double cy = y + w / 2;
        double cz = z + h + 0.15;
        double hu = topW / 2;
        double hv = topW / 8;
        g.picture(p(cx + hv, cy - hu, cz), p(cx + hv, cy + hu, cz), p(cx - hv, cy + hu, cz), p(cx - hv, cy - hu, cz), u0, v0, u1, v1);
        // door-side face
        double faceW = Math.min(Math.min(w * 0.86, h * 0.86 * 4), 90);
        cx = x + l + 0.15;
        cz = z + h / 2;
        hu = faceW / 2;
        hv = faceW / 8;
        g.picture(p(cx - hv, cy, cz + hu), p(cx - hv, cy, cz - hu), p(cx + hv, cy, cz - hu), p(cx + hv, cy, cz + hu), u0, v0, u1, v1);
    }

    // ------------------------------------------------------------------ pictures

    /**
     * A picture of the view on white, for paper. {@code scale} is the number of picture pixels
     * per pixel of the view on screen.
     */
    public WritableImage snapshot(double scale) {
        double w = getWidth();
        double h = getHeight();
        if (input == null || w <= 0 || h <= 0) {
            return null;
        }
        javafx.scene.paint.Paint fill = sub.getFill();
        double zoom = camera.zoom();
        try {
            sub.setWidth(Math.round(w * scale));
            sub.setHeight(Math.round(h * scale));
            camera.resize(sub.getWidth(), sub.getHeight());
            if (camera.flat()) {
                camera.scaleFlat(scale);
            }
            placeCamera();
            sub.setFill(Color.WHITE);
            SnapshotParameters params = new SnapshotParameters();
            params.setFill(Color.WHITE);
            return sub.snapshot(params, null);
        } finally {
            sub.setFill(fill);
            sub.setWidth(w);
            sub.setHeight(h);
            camera.resize(w, h);
            if (camera.flat()) {
                camera.scaleFlat(zoom / camera.zoom());
            }
            placeCamera();
            onCamera.run();
        }
    }
}
