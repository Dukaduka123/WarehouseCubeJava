package com.warehousecube.ui.viewer;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Popover;
import com.warehousecube.ui.kit.RangeSlider;
import com.warehousecube.ui.kit.Switch;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Capture;
import com.warehousecube.ui.lib.Colors;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.viewer.SceneData.SceneTag;
import com.warehousecube.ui.viewer.SceneData.SceneTheme;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import java.util.function.Predicate;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.TextFlow;
import javax.imageio.ImageIO;

/**
 * Interactive 3D view of a truck and its load. It draws exactly the placements it is given
 * (the plan's coordinates) and nothing else.
 *
 * <pre>{@code
 * TrailerViewer viewer = new TrailerViewer(store)
 *         .truck(truck).lines(lines).placements(placements).upTo(placements.size())
 *         .selected(step).onSelect(step -> ...);
 * }</pre>
 *
 * <p>What it shows is set with the methods below, at any time and as often as needed; the
 * picture follows on the next frame. The display options (colouring, walls, labels,
 * measurements, projection), the theme and the units come from the store, and the view's own
 * controls change them there.
 */
public class TrailerViewer extends Region {

    /** What the space is: a trailer, or one pallet (no walls, no door labels). */
    public enum Variant { TRAILER, PALLET }

    /** A named view of the camera. */
    public record View(String key, String label, String hint) {
    }

    public static final List<View> VIEWS = List.of(
            new View("iso", "3D", "Isometric: three-quarter view from the doors"),
            new View("top", "Top", "From above"),
            new View("left", "Side", "Left side"),
            new View("front", "Front", "From the front wall (cab end)"),
            new View("rear", "Rear", "In through the rear doors"));

    private static final Map<String, Object> PALLET_WALLS = Collections.unmodifiableMap(
            Docs.of("left", false, "right", false, "front", false, "doors", false, "roof", false, "floor", true));
    /** The style sheet of the view and of the panel around it. */
    public static final String STYLESHEET = TrailerViewer.class.getResource("viewer.css").toExternalForm();
    private static TrailerViewer capturing;

    private final Store store;

    // what the owner asks for
    private Map<String, Object> truck;
    private List<Map<String, Object>> lines = List.of();
    private List<Map<String, Object>> placements = List.of();
    private double upTo;
    private Number current;
    private Number selected;
    private Consumer<Long> onSelect = step -> { };
    private Double loadLength;
    private boolean inspectorOn = true;
    private boolean legendOn = true;
    private ViewerPaint paint;
    private LongFunction<Map<String, Object>> frameOf;
    private Variant variant = Variant.TRAILER;
    private String label = "3D view of the truck";
    private final ObservableList<Node> overlays = FXCollections.observableArrayList();

    // the view's own state
    private String hiddenBy = "sku";
    private Set<String> hiddenKeys = Set.of();
    private String view = "iso";
    private int hover = -1;
    private boolean legendOpen = true;
    private List<Double> tierLevels;
    private int tierValue;

    // worked out from the above
    private List<Map<String, Object>> levelsOf;
    private List<Double> levels = List.of();
    private Drawing.Boxes boxes = Drawing.Boxes.of(List.of());
    private Map<Long, Map<String, Object>> byStep = Map.of();
    private Colors.ColorScheme scheme;
    private Object[] schemeKey = {};
    private Drawing.State state;
    private List<SceneTag> tags = List.of();
    private List<SceneTag> marks = List.of();
    private Predicate<Map<String, Object>> extra;
    private String extraName = "";
    private int extraTotal;
    private int extraShown;
    private Map<String, Object> selectedBox;
    private boolean dirty;
    private boolean syncing;
    private boolean scheduled;

    // what is on screen
    private final SceneView scene;
    private final Pane tagPane = new Pane() {
        @Override
        protected void layoutChildren() {
            super.layoutChildren();
            placeTags();
        }
    };
    private final HBox viewsBar = new HBox();
    private final List<Button> viewButtons = new ArrayList<>();
    private final HBox leftTools;
    private final HBox rightTools = new HBox(6);
    private final HBox colourBox = new HBox();
    private final NativeSelect colourBy = new NativeSelect();
    private final Btn wallsToggle = new Btn(Lucide.EYE);
    private final Btn labelsToggle = new Btn(Lucide.TAG);
    private final Btn layersButton = new Btn(Lucide.LAYERS);
    private final Btn optionsButton = new Btn(Lucide.SETTINGS_2);
    private final Popover layersPopover = new Popover().width(288).padding(3).gap(0).align(Popover.Align.END);
    private final RangeSlider layersSlider = new RangeSlider(1, 1, 1);
    private final Label layersWhat = Ui.text("", "tnum text-xs text-muted-foreground");
    private final Label layersLevel = Ui.text("", "tnum text-xs text-muted-foreground");
    private final Popover optionsPopover = new Popover().width(256).padding(3).gap(0).align(Popover.Align.END);
    private final List<Runnable> optionSyncs = new ArrayList<>();
    private final VBox legendBox = new VBox();
    private final VBox statusLegend = new VBox();
    private String legendKey = "";
    private VBox legendBody;
    private ScrollPane legendScroll;
    private final HBox hoverBox = new HBox();
    private final Label countLabel = new Label();
    private Inspector inspector;
    private Object[] inspectorKey = {};
    private Label failed;

    public TrailerViewer(Store store) {
        this.store = store;
        getStyleClass().add("trailer-viewer");
        getStylesheets().add(STYLESHEET);
        Tid.set(this, "trailer-viewer");
        setMinSize(0, 0);
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(widthProperty());
        clip.heightProperty().bind(heightProperty());
        setClip(clip);

        if (SceneView.supported()) {
            scene = new SceneView();
            Tid.set(scene, "viewer-canvas");
            scene.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
            scene.setAccessibleText(label);
            scene.onCamera(tagPane::requestLayout);
            scene.onPick(index -> onSelect.accept(index < 0 || index >= placements.size() ? null : stepOf(placements.get(index))));
            scene.onMissed(() -> onSelect.accept(null));
            scene.onHover(index -> {
                hover = index;
                syncHover();
            });
            getChildren().add(scene);
        } else {
            scene = null;
            failed = Ui.wrapped("The 3D view could not start: this computer has no working 3D graphics (WebGL). "
                    + "The results, the loading instructions and the exports still work.", "viewer-failed");
            Tid.set(failed, "viewer-failed");
            getChildren().add(failed);
        }

        tagPane.setMouseTransparent(true);
        getChildren().add(tagPane);

        // views
        viewsBar.getStyleClass().add("viewer-views");
        viewsBar.setAccessibleText("Camera view");
        for (View v : VIEWS) {
            Button b = new Button(v.label());
            b.getStyleClass().setAll("viewer-view");
            b.setMnemonicParsing(false);
            Tid.set(b, "view-" + v.key());
            Tip.install(b, v.hint(), Side.BOTTOM);
            b.setOnAction(e -> view(v.key()));
            viewButtons.add(b);
            viewsBar.getChildren().add(b);
        }
        Btn reset = tool(new Btn(Lucide.ROTATE_CCW), "Reset camera", "view-reset").onClick(() -> view("iso"));
        Tip.install(reset, "Reset camera", Side.BOTTOM);
        leftTools = new HBox(6, viewsBar, reset);
        leftTools.setAlignment(Pos.CENTER_LEFT);
        leftTools.setPickOnBounds(false);

        // what is drawn
        colourBox.getStyleClass().add("viewer-colour");
        for (Units.Option c : Colors.COLOR_BY) {
            colourBy.option(c.key(), c.label());
        }
        colourBy.label("Colour the freight by").tid("color-by").onChange(v -> store.setViewer(Docs.of("colorBy", v)));
        colourBy.setPrefWidth(136);
        colourBy.setMinWidth(136);
        colourBox.getChildren().addAll(Ui.text("Colour by", "text-xs text-muted-foreground"), colourBy);
        tool(wallsToggle, "See-through walls", "walls-toggle").onClick(() -> store.setViewer(Docs.of("seeThrough", !option("seeThrough"))));
        tool(labelsToggle, "Labels on freight", "labels-toggle").onClick(() -> store.setViewer(Docs.of("labels", !option("labels"))));
        tool(layersButton, "Layer by layer", "layers-button").onClick(() -> layersPopover.toggle(layersButton));
        Tip.install(layersButton, "Layer by layer", Side.BOTTOM);
        tool(optionsButton, "Display options", "display-options").onClick(() -> optionsPopover.toggle(optionsButton));
        Tip.install(optionsButton, "Display options", Side.BOTTOM);
        rightTools.getChildren().addAll(colourBox, wallsToggle, labelsToggle, layersButton, optionsButton);
        rightTools.setAlignment(Pos.CENTER_RIGHT);
        rightTools.setPickOnBounds(false);
        buildLayers();
        buildOptions();
        getChildren().addAll(leftTools, rightTools);

        legendBox.getStyleClass().add("viewer-legend");
        Tid.set(legendBox, "legend");
        statusLegend.getStyleClass().add("viewer-legend");
        statusLegend.setStyle("-fx-padding: 5;");
        Tid.set(statusLegend, "status-legend");
        legendBox.setVisible(false);
        statusLegend.setVisible(false);
        getChildren().addAll(statusLegend, legendBox);

        hoverBox.getStyleClass().add("viewer-hover");
        hoverBox.setMouseTransparent(true);
        hoverBox.setVisible(false);
        countLabel.getStyleClass().add("viewer-count");
        countLabel.setWrapText(true);
        countLabel.setMouseTransparent(true);
        countLabel.setVisible(false);
        Tid.set(countLabel, "viewer-count");
        getChildren().addAll(hoverBox, countLabel);

        overlays.addListener((ListChangeListener<Node>) change -> {
            while (change.next()) {
                getChildren().removeAll(change.getRemoved());
                getChildren().addAll(change.getAddedSubList());
            }
            requestLayout();
        });

        Ui.watch(this, store.select(AppState::viewer), v -> changed());
        Ui.watch(this, store.select(AppState::resolvedTheme), v -> changed());
        Ui.watch(this, store.select(s -> Store.lengthUnit(s) + "|" + Store.weightUnit(s)), v -> changed());
        sceneProperty().addListener((o, was, now) -> {
            if (now != null) {
                capturing = this;
                Capture.registerCapture(this::capturePng);
                changed();
            } else if (capturing == this) {
                capturing = null;
                Capture.registerCapture(null);
            }
        });
    }

    private static Btn tool(Btn button, String name, String testId) {
        return button.variant(Btn.Variant.OUTLINE).size(Btn.Size.ICON).cls("viewer-tool").label(name).tid(testId);
    }

    // ------------------------------------------------------------------ what the owner asks for

    /** The truck (or the space) that is drawn: length_cm, width_cm, height_cm, door sizes, structures. */
    public TrailerViewer truck(Map<String, Object> value) {
        if (truck != value) {
            truck = value;
            changed();
        }
        return this;
    }

    /** The freight lines the placements speak about (a placement's {@code line} is an index into this list). */
    public TrailerViewer lines(List<Map<String, Object>> value) {
        List<Map<String, Object>> next = value == null ? List.of() : value;
        if (lines != next) {
            lines = next;
            changed();
        }
        return this;
    }

    /** The placed units: step, line, unit, x, y, z, l, w, h (centimetres from the front wall, the left wall and the floor). */
    public TrailerViewer placements(List<Map<String, Object>> value) {
        List<Map<String, Object>> next = value == null ? List.of() : value;
        if (placements != next) {
            placements = next;
            changed();
        }
        return this;
    }

    /** Steps 1..upTo are on the truck. */
    public TrailerViewer upTo(double value) {
        if (upTo != value) {
            upTo = value;
            changed();
        }
        return this;
    }

    /** The step being loaded now, drawn in yellow with a heavy frame; null for none. */
    public TrailerViewer current(Number step) {
        if (!sameNumber(current, step)) {
            current = step;
            changed();
        }
        return this;
    }

    /** The step of the selected unit, or null. */
    public TrailerViewer selected(Number step) {
        if (!sameNumber(selected, step)) {
            selected = step;
            changed();
        }
        return this;
    }

    /** Called with the step of the unit the user clicked, or with null when a click met none or the details were closed. */
    public TrailerViewer onSelect(Consumer<Long> listener) {
        onSelect = listener == null ? step -> { } : listener;
        return this;
    }

    /**
     * Placements that are drawn but are no units of the load (dunnage, for one): they are left out of the count under the
     * view, which names them after it ("· 11 airbags"). {@code which} null: every placement is a unit.
     */
    public TrailerViewer extras(Predicate<Map<String, Object>> which, String one) {
        if (extra != which) {
            extra = which;
            extraName = one == null ? "" : one;
            changed();
        }
        return this;
    }

    /** Text labels of the caller's at points of the trailer, shown while the user has the labels on. */
    public TrailerViewer marks(List<SceneTag> value) {
        List<SceneTag> next = value == null ? List.of() : value;
        if (marks != next) {
            marks = next;
            changed();
        }
        return this;
    }

    /** Where the load ends (cm from the front wall): the rest is shown as free. Null: not shown. */
    public TrailerViewer loadLength(Double value) {
        if (!Objects.equals(loadLength, value)) {
            loadLength = value;
            changed();
        }
        return this;
    }

    /** Show the details card of the selected unit (on unless switched off). */
    public TrailerViewer inspector(boolean show) {
        if (inspectorOn != show) {
            inspectorOn = show;
            changed();
        }
        return this;
    }

    /** Show the colour legend (on unless switched off). */
    public TrailerViewer legend(boolean show) {
        if (legendOn != show) {
            legendOn = show;
            changed();
        }
        return this;
    }

    /** Colours given by the caller instead of the colouring the user picked; null to follow the user's choice. */
    public TrailerViewer paint(ViewerPaint value) {
        if (paint != value) {
            paint = value;
            changed();
        }
        return this;
    }

    /**
     * When one step is drawn as several boxes (a pallet and what stands on it): its outline as
     * a whole, as a placement (step, x, y, z, l, w, h). Null from the function means the step's
     * own box is used.
     */
    public TrailerViewer frameOf(LongFunction<Map<String, Object>> function) {
        frameOf = function;
        changed();
        return this;
    }

    /** {@link Variant#PALLET}: the space is one pallet, not a trailer. */
    public TrailerViewer variant(Variant value) {
        if (variant != value) {
            variant = value;
            changed();
        }
        return this;
    }

    /** Name of what is shown, for assistive technology. */
    public TrailerViewer label(String text) {
        label = text;
        if (scene != null) {
            scene.setAccessibleText(text);
        }
        return this;
    }

    /** Add style classes. */
    public TrailerViewer cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }

    /** Another test identifier than {@code trailer-viewer}. */
    public TrailerViewer tid(String id) {
        Tid.set(this, id);
        return this;
    }

    /**
     * Things laid over the view by the owner. Each is given the whole area of the view; give it
     * no background and switch {@code pickOnBounds} off so that the view under it stays usable.
     */
    public ObservableList<Node> overlays() {
        return overlays;
    }

    /** Lay nodes over the view (see {@link #overlays}). */
    public TrailerViewer overlay(Node... nodes) {
        overlays.addAll(nodes);
        return this;
    }

    /** Look from a named view: iso, top, left, right, front or rear. The whole truck is framed. */
    public void view(String key) {
        view = key;
        if (scene != null) {
            scene.view(key);
        }
        syncTools();
    }

    /** The named view that was last asked for. */
    public String view() {
        return view;
    }

    /** The 3D picture, or null when this computer cannot draw 3D. */
    public SceneView scene() {
        return scene;
    }

    /** How many units are drawn as boxes at the moment. */
    public int shownCount() {
        flush();
        return state == null ? 0 : state.shownCount();
    }

    /** The legend keys the user switched off for the current colouring. */
    public Set<String> hidden() {
        return Objects.equals(hiddenBy, colorBy()) ? hiddenKeys : Set.of();
    }

    /** The level the load is shown up to (layer by layer) and the number of levels. */
    public int tier() {
        return Drawing.tier(levels(), tierLevels, tierValue);
    }

    private static boolean sameNumber(Number a, Number b) {
        return a == null ? b == null : b != null && a.doubleValue() == b.doubleValue();
    }

    private static Long stepOf(Map<String, Object> placement) {
        Double step = Docs.num(placement, "step");
        return step == null ? null : (long) step.doubleValue();
    }

    // ------------------------------------------------------------------ pictures

    /**
     * A picture of the 3D view on a white background, with the device pixels of the screen
     * (the view's size times the screen's scale, held between 1 and 2). Null when there is
     * nothing to take a picture of.
     */
    public WritableImage snapshot() {
        if (scene == null || truck == null) {
            return null;
        }
        flush();
        double scale = getScene() != null && getScene().getWindow() != null ? getScene().getWindow().getOutputScaleX() : 1;
        return scene.snapshot(Math.max(1, Math.min(2, scale)));
    }

    /** The picture of {@link #snapshot} as a PNG data URL, or null. */
    public String capturePng() {
        WritableImage image = snapshot();
        if (image == null) {
            return null;
        }
        int w = (int) image.getWidth();
        int h = (int) image.getHeight();
        int[] pixels = new int[w * h];
        image.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), pixels, 0, w);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        out.setRGB(0, 0, w, h, pixels, 0, w);
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(out, "png", bytes);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray());
        } catch (java.io.IOException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ refreshing

    private void changed() {
        dirty = true;
        if (!scheduled) {
            scheduled = true;
            Platform.runLater(() -> {
                scheduled = false;
                flush();
            });
        }
    }

    /** Bring the picture up to date now instead of on the next frame. */
    public void flush() {
        if (!dirty) {
            return;
        }
        dirty = false;
        refresh();
    }

    private Map<String, Object> options() {
        return store.get().viewer();
    }

    private boolean option(String key) {
        return Docs.bool(options(), key);
    }

    private String colorBy() {
        return Docs.str(options(), "colorBy", "sku");
    }

    private List<Double> levels() {
        if (levelsOf != placements) {
            levelsOf = placements;
            levels = Project.tiers(placements);
        }
        return levels;
    }

    private void refresh() {
        AppState s = store.get();
        String theme = s.resolvedTheme();
        String lengthUnit = Store.lengthUnit(s);
        String weightUnit = Store.weightUnit(s);
        Map<String, Object> opts = s.viewer();
        String by = colorBy();
        setStyle("-fx-background-color: " + SceneData.sceneTheme(theme).background() + ";");

        List<Double> lv = levels();
        int tier = Drawing.tier(lv, tierLevels, tierValue);
        double cutZ = Drawing.cutZ(lv, tier);

        Object[] key = {lines, placements, by, theme, weightUnit};
        if (scheme == null || !sameIdentity(key, schemeKey)) {
            scheme = Colors.colorScheme(lines, placements, by, theme, kg -> Units.formatWeight(kg, weightUnit));
            boxes = schemeKey.length > 1 && schemeKey[1] == placements ? boxes : Drawing.Boxes.of(placements);
            byStep = Drawing.byStep(placements);
            schemeKey = key;
        }
        Set<String> hidden = hidden();
        state = Drawing.compute(placements, lines, upTo, current, hidden, scheme, Docs.bool(opts, "ghostRemaining"), cutZ, paint);

        Map<String, Object> currentBox = boxOf(current);
        selectedBox = boxOf(selected);
        extraTotal = 0;
        extraShown = 0;
        if (extra != null) {
            for (int i = 0; i < placements.size(); i++) {
                if (extra.test(placements.get(i))) {
                    extraTotal++;
                    extraShown += state.shown()[i] ? 1 : 0;
                }
            }
        }
        boolean showFree = Docs.bool(opts, "freeSpace") && loadLength != null && !placements.isEmpty() && upTo >= placements.size();
        boolean measurements = Docs.bool(opts, "measurements");
        Map<String, Object> measured = measurements ? (selectedBox != null ? selectedBox : currentBox) : null;

        List<SceneTag> next = new ArrayList<>();
        if (truck != null) {
            if (variant != Variant.PALLET) {
                next.addAll(SceneData.trailerTags(truck, lengthUnit, measurements));
            }
            if (showFree) {
                next.addAll(SceneData.freeTag(truck, loadLength, lengthUnit));
            }
            if (measured != null) {
                next.addAll(SceneData.boxTags(measured, lengthUnit));
            }
            if (Docs.bool(opts, "labels")) {
                next.addAll(marks);
            }
        }
        setTags(next);

        if (scene != null && truck != null) {
            SceneTheme sceneTheme = SceneData.sceneTheme(theme);
            if (!Docs.bool(opts, "seeThrough")) {
                sceneTheme = sceneTheme.withWallOpacity(1);
            }
            double length = Docs.num(truck, "length_cm", 0);
            boolean currentFramed = currentBox != null && Docs.num(currentBox, "step", Double.NaN) <= upTo;
            boolean selectedFramed = selectedBox != null && !(current != null && Docs.num(selectedBox, "step", Double.NaN) == current.doubleValue());
            scene.show(new SceneView.Input(truck, variant == Variant.PALLET ? PALLET_WALLS : Docs.map(opts, "walls"), sceneTheme, lengthUnit, boxes, state,
                    lines, Docs.bool(opts, "outlines"), Docs.bool(opts, "labels"),
                    showFree ? Double.valueOf(Math.max(0, Math.min(length, loadLength))) : null,
                    currentFramed ? cuboid(currentBox) : null, selectedFramed ? cuboid(selectedBox) : null,
                    measured != null ? cuboid(measured) : null, "orthographic".equals(Docs.str(opts, "projection"))));
        }
        syncTools();
        syncLayers(lv, tier, lengthUnit);
        syncLegend(by, hidden, theme);
        syncHover();
        syncInspector(lengthUnit, weightUnit);
        requestLayout();
    }

    private static boolean sameIdentity(Object[] a, Object[] b) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i] && !(a[i] instanceof String && a[i].equals(b[i]))) {
                return false;
            }
        }
        return true;
    }

    /** The box a step is framed and measured by: the caller's outline of the whole, else the step's own. */
    private Map<String, Object> boxOf(Number step) {
        if (step == null || step.doubleValue() == 0) {
            return null;
        }
        long n = (long) step.doubleValue();
        Map<String, Object> whole = frameOf != null ? frameOf.apply(n) : null;
        return whole != null ? whole : byStep.get(n);
    }

    private static SceneView.Cuboid cuboid(Map<String, Object> p) {
        return new SceneView.Cuboid(Docs.num(p, "x", 0), Docs.num(p, "y", 0), Docs.num(p, "z", 0), Docs.num(p, "l", 0), Docs.num(p, "w", 0), Docs.num(p, "h", 0));
    }

    // ------------------------------------------------------------------ labels of the scene

    private void setTags(List<SceneTag> next) {
        if (next.equals(tags) && tagPane.getChildren().size() == next.size()) {
            return;
        }
        tags = next;
        List<Node> made = new ArrayList<>(next.size());
        for (SceneTag t : next) {
            Label l = new Label(t.text());
            l.setMnemonicParsing(false);
            l.getStyleClass().setAll("viewer-tag");
            if (t.strong()) {
                l.getStyleClass().add("strong");
            }
            if ("free".equals(t.key())) {
                l.getStyleClass().add("free");
            }
            l.setVisible(false);
            made.add(l);
        }
        tagPane.getChildren().setAll(made);
        tagPane.requestLayout();
    }

    /** Keeps the text labels on their points: once per change of the camera, of the size or of the labels. */
    private void placeTags() {
        if (scene == null) {
            return;
        }
        OrbitCamera camera = scene.camera();
        List<Node> nodes = tagPane.getChildren();
        for (int i = 0; i < tags.size() && i < nodes.size(); i++) {
            SceneTag t = tags.get(i);
            Node n = nodes.get(i);
            OrbitCamera.Spot spot = camera.projectEngine(t.x(), t.y(), t.z());
            n.setVisible(spot.visible());
            if (spot.visible()) {
                double w = n.getLayoutBounds().getWidth();
                double h = n.getLayoutBounds().getHeight();
                n.relocate(Math.round((spot.x() - w / 2) * 10) / 10.0, Math.round((spot.y() - h / 2) * 10) / 10.0);
            }
        }
    }

    /** The text labels of the scene that are on screen now, in order (for checks). */
    public List<String> tagTexts() {
        flush();
        List<String> out = new ArrayList<>();
        for (SceneTag t : tags) {
            out.add(t.text());
        }
        return out;
    }

    // ------------------------------------------------------------------ the tools over the picture

    private void syncTools() {
        for (int i = 0; i < VIEWS.size(); i++) {
            Ui.pseudo(viewButtons.get(i), "selected", VIEWS.get(i).key().equals(view));
        }
        Map<String, Object> opts = options();
        boolean seeThrough = Docs.bool(opts, "seeThrough");
        boolean labels = Docs.bool(opts, "labels");
        colourBox.setVisible(paint == null);
        colourBox.setManaged(paint == null);
        colourBy.value(colorBy());
        wallsToggle.icon(seeThrough ? Lucide.EYE : Lucide.EYE_OFF);
        Ui.pseudo(wallsToggle, "active", seeThrough);
        Tip.install(wallsToggle, seeThrough ? "Walls are see-through. Click for solid walls." : "Walls are solid. Click for see-through walls.", Side.BOTTOM);
        Ui.pseudo(labelsToggle, "active", labels);
        Tip.install(labelsToggle, labels ? "Hide the SKU labels" : "Show SKU labels on the freight", Side.BOTTOM);
        for (Runnable sync : optionSyncs) {
            sync.run();
        }
    }

    private void buildLayers() {
        Label title = Ui.text("Layer by layer", "text-sm font-medium");
        Label words = Ui.wrapped("Show the load from the floor up to a height.", "text-xs text-muted-foreground");
        VBox.setMargin(words, new javafx.geometry.Insets(2, 0, 0, 0));
        layersSlider.step(1).tid("layers-slider").label("Highest layer shown");
        layersSlider.onChange(v -> {
            if (syncing) {
                return;
            }
            tierLevels = levels();
            tierValue = (int) Math.round(v);
            changed();
        });
        VBox.setMargin(layersSlider, new javafx.geometry.Insets(12, 0, 0, 0));
        HBox text = new HBox(layersWhat, Ui.spacer(), layersLevel);
        Tid.set(text, "layers-text");
        VBox.setMargin(text, new javafx.geometry.Insets(8, 0, 0, 0));
        layersPopover.add(title, words, layersSlider, text);
    }

    private void syncLayers(List<Double> lv, int tier, String lengthUnit) {
        layersButton.setDisable(lv.size() < 2);
        Ui.pseudo(layersButton, "active", tier < lv.size());
        syncing = true;
        try {
            layersSlider.range(1, Math.max(1, lv.size()));
            layersSlider.value(tier);
        } finally {
            syncing = false;
        }
        layersWhat.setText(tier >= lv.size() ? "Everything" : "Units standing at " + Units.formatLength(lv.get(tier - 1), lengthUnit) + " or lower");
        layersLevel.setText("Level " + tier + " of " + lv.size());
    }

    private void buildOptions() {
        VBox column = new VBox();
        column.getChildren().add(heading("Freight", 0));
        column.getChildren().addAll(
                optionRow("Outlines", "outlines", null),
                optionRow("Measurements", "measurements", null),
                optionRow("Free space at the doors", "freeSpace", "free-space-toggle"),
                optionRow("Outline freight still to load", "ghostRemaining", null));
        column.getChildren().add(heading("Truck", 8));
        String[][] walls = {{"Left wall", "left"}, {"Right wall", "right"}, {"Front wall", "front"}, {"Rear doors", "doors"}, {"Roof", "roof"}, {"Floor", "floor"}};
        for (String[] w : walls) {
            Switch sw = new Switch();
            sw.onChange(on -> store.setWall(w[1], on));
            optionSyncs.add(() -> sw.checked(Docs.bool(Docs.map(options(), "walls"), w[1])));
            column.getChildren().add(switchRow(w[0], sw));
        }
        column.getChildren().add(heading("Camera", 8));
        Switch flat = new Switch();
        flat.onChange(on -> store.setViewer(Docs.of("projection", on ? "orthographic" : "perspective")));
        optionSyncs.add(() -> flat.checked("orthographic".equals(Docs.str(options(), "projection"))));
        column.getChildren().add(switchRow("True proportions (no perspective)", flat));
        ScrollPane scroll = new ScrollPane(column);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        optionsPopover.onOpenChange(open -> {
            if (open && getScene() != null) {
                scroll.setMaxHeight(getScene().getHeight() * 0.7 - 24);
            }
        });
        optionsPopover.add(scroll);
    }

    private static Label heading(String text, double top) {
        Label l = Ui.text(text, "label-caps");
        VBox.setMargin(l, new javafx.geometry.Insets(top, 0, 4, 0));
        return l;
    }

    private HBox optionRow(String text, String key, String testId) {
        Switch sw = new Switch();
        if (testId != null) {
            sw.tid(testId);
        }
        sw.onChange(on -> store.setViewer(Docs.of(key, on)));
        optionSyncs.add(() -> sw.checked(option(key)));
        return switchRow(text, sw);
    }

    private static HBox switchRow(String text, Switch sw) {
        Label words = Ui.wrapped(text, "text-sm");
        words.setMinWidth(0);
        words.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(words, Priority.ALWAYS);
        sw.label(text);
        HBox row = new HBox(12, words, sw);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setMinHeight(32);
        row.getStyleClass().add("cursor-pointer");
        row.setOnMouseClicked(e -> {
            if (e.getTarget() != sw && !sw.isDisabled()) {
                Node target = e.getTarget() instanceof Node n ? n : null;
                while (target != null && target != row) {
                    if (target == sw) {
                        return;
                    }
                    target = target.getParent();
                }
                sw.toggle();
            }
        });
        return row;
    }

    // ------------------------------------------------------------------ legends

    private static Region swatch(String color, boolean now, boolean glass) {
        Region r = new Region();
        r.getStyleClass().add("viewer-swatch");
        if (now) {
            r.getStyleClass().add("now");
        }
        r.setStyle("-fx-background-color: " + color + ";");
        r.setMinSize(12, 12);
        r.setPrefSize(12, 12);
        r.setMaxSize(12, 12);
        if (glass) {
            r.setOpacity(0.5);
        }
        return r;
    }

    private static HBox loadNow() {
        HBox row = new HBox(swatch(Colors.HIGHLIGHT, true, false), Ui.text("Load now"));
        row.getStyleClass().addAll("viewer-legend-row", "now");
        return row;
    }

    private void syncLegend(String by, Set<String> hidden, String theme) {
        boolean status = legendOn && paint != null;
        boolean classes = legendOn && paint == null && scheme != null && !scheme.legend().isEmpty();
        String key = status + "|" + classes + "|" + System.identityHashCode(paint) + "|" + System.identityHashCode(scheme) + "|" + hidden + "|" + (current != null)
                + "|" + legendOpen + "|" + by + "|" + theme;
        if (key.equals(legendKey)) {
            return;
        }
        legendKey = key;
        statusLegend.setVisible(status);
        legendBox.setVisible(classes);
        statusLegend.getChildren().clear();
        legendBox.getChildren().clear();
        legendBody = null;
        legendScroll = null;
        if (status) {
            statusLegend.getChildren().add(Ui.text(paint.title(), "viewer-legend-title"));
            for (ViewerPaint.Entry entry : paint.legend()) {
                Label words = Ui.text(entry.label());
                words.setTextOverrun(OverrunStyle.ELLIPSIS);
                words.setMinWidth(0);
                HBox row = new HBox(swatch(entry.color(), false, entry.glass()), words);
                row.getStyleClass().add("viewer-legend-row");
                statusLegend.getChildren().add(row);
            }
            if (current != null) {
                statusLegend.getChildren().add(loadNow());
            }
        }
        if (classes) {
            String title = by;
            for (Units.Option c : Colors.COLOR_BY) {
                if (c.key().equals(by)) {
                    title = c.label();
                }
            }
            Button head = new Button();
            head.getStyleClass().setAll("viewer-legend-head");
            head.setMaxWidth(Double.MAX_VALUE);
            HBox headRow = new HBox(8, Ui.text(title), Ui.spacer(), Ui.text(legendOpen ? "Hide" : "Show", "font-normal text-muted-foreground"));
            headRow.setAlignment(Pos.CENTER_LEFT);
            head.setGraphic(headRow);
            head.setContentDisplay(javafx.scene.control.ContentDisplay.GRAPHIC_ONLY);
            headRow.prefWidthProperty().bind(head.widthProperty().subtract(16));
            Ui.pseudo(head, "expanded", legendOpen);
            head.setOnAction(e -> {
                legendOpen = !legendOpen;
                changed();
            });
            legendBox.getChildren().add(head);
            if (legendOpen) {
                VBox body = new VBox();
                body.getStyleClass().add("viewer-legend-body");
                for (Colors.LegendEntry entry : scheme.legend()) {
                    boolean off = hidden.contains(entry.key());
                    Label words = Ui.text(entry.label());
                    words.setTextOverrun(OverrunStyle.ELLIPSIS);
                    words.setMinWidth(0);
                    words.setMaxWidth(Double.MAX_VALUE);
                    HBox.setHgrow(words, Priority.ALWAYS);
                    HBox row = new HBox(swatch(entry.color(), false, false), words, Ui.text(Js.str(entry.count()), "tnum text-muted-foreground"));
                    if (off) {
                        row.getChildren().add(Icons.of(Lucide.EYE_OFF, 14, "text-muted-foreground"));
                    }
                    row.getStyleClass().addAll("viewer-legend-row", "toggle-row");
                    if (off) {
                        row.getStyleClass().add("off");
                    }
                    row.setFocusTraversable(true);
                    row.setAccessibleRole(AccessibleRole.TOGGLE_BUTTON);
                    row.setAccessibleText(entry.label());
                    Tid.set(row, "legend-entry");
                    Tip.install(row, off ? "Show " + entry.label() : "Hide " + entry.label());
                    Runnable toggle = () -> {
                        Set<String> next = new HashSet<>(hidden());
                        if (off) {
                            next.remove(entry.key());
                        } else {
                            next.add(entry.key());
                        }
                        hiddenBy = colorBy();
                        hiddenKeys = next;
                        changed();
                    };
                    row.setOnMouseClicked(e -> toggle.run());
                    row.setOnKeyPressed(e -> {
                        if (e.getCode() == javafx.scene.input.KeyCode.ENTER || e.getCode() == javafx.scene.input.KeyCode.SPACE) {
                            toggle.run();
                            e.consume();
                        }
                    });
                    body.getChildren().add(row);
                }
                if (current != null) {
                    body.getChildren().add(loadNow());
                }
                if (scheme.note() != null) {
                    body.getChildren().add(Ui.wrapped(scheme.note(), "viewer-legend-note"));
                }
                ScrollPane scroll = new ScrollPane(body);
                scroll.setFitToWidth(true);
                scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
                scroll.setMinHeight(0);
                legendBody = body;
                legendScroll = scroll;
                VBox.setVgrow(scroll, Priority.ALWAYS);
                legendBox.getChildren().add(scroll);
            }
        }
    }

    // ------------------------------------------------------------------ what the pointer is on

    private void syncHover() {
        Map<String, Object> hovered = hover >= 0 && hover < placements.size() ? placements.get(hover) : null;
        Map<String, Object> hoveredLine = hovered == null ? null : Drawing.lineOf(lines, hovered);
        if (hovered != null && hoveredLine != null) {
            String sku = Docs.str(hoveredLine, "sku");
            String name = sku != null && !sku.isEmpty() ? sku : Docs.str(hoveredLine, "name", "");
            TextFlow flow = Ui.flow(Ui.run("Step " + number(hovered.get("step")) + " · "), Ui.run(name, "font-medium"), Ui.run(" #" + number(hovered.get("unit"))));
            hoverBox.getChildren().setAll(flow);
            hoverBox.setVisible(true);
            countLabel.setVisible(false);
        } else {
            hoverBox.setVisible(false);
            countLabel.setVisible(!placements.isEmpty());
            countLabel.setText(Format.count((state == null ? 0 : state.shownCount()) - extraShown) + " of " + Format.count(placements.size() - extraTotal)
                    + " units shown" + (extraTotal > 0 ? " · " + Format.plural(extraTotal, extraName) : "")
                    + " · drag to turn, scroll to zoom, right-drag to move");
        }
        requestLayout();
    }

    private static String number(Object v) {
        return v instanceof Number n ? Js.str(n.doubleValue()) : String.valueOf(v);
    }

    // ------------------------------------------------------------------ details of the selected unit

    private void syncInspector(String lengthUnit, String weightUnit) {
        Map<String, Object> line = selectedBox == null ? null : Drawing.lineOf(lines, selectedBox);
        boolean show = inspectorOn && selectedBox != null && line != null;
        Object[] key = show ? new Object[] {selectedBox, line, lines, byStep, truck, lengthUnit, weightUnit} : new Object[] {};
        if (sameIdentity(key, inspectorKey) && (inspector != null) == show) {
            return;
        }
        inspectorKey = key;
        if (inspector != null) {
            getChildren().remove(inspector);
            inspector = null;
        }
        if (show) {
            inspector = new Inspector(selectedBox, line, lines, byStep, truck, lengthUnit, weightUnit, () -> onSelect.accept(null));
            // above the legends and the pointer's box, below what the owner lays over the view
            getChildren().add(getChildren().indexOf(countLabel) + 1, inspector);
        }
    }

    // ------------------------------------------------------------------ layout

    @Override
    protected void layoutChildren() {
        double w = getWidth();
        double h = getHeight();
        if (scene != null) {
            scene.resizeRelocate(0, 0, w, h);
        } else if (failed != null) {
            failed.resizeRelocate(0, 0, w, h);
        }
        tagPane.resizeRelocate(0, 0, w, h);

        // the tools: one row when there is room, else the right group under the left one
        double room = w - 16;
        double lw = leftTools.prefWidth(-1);
        double lh = leftTools.prefHeight(-1);
        double rw = Math.min(room, rightTools.prefWidth(-1));
        double rh = rightTools.prefHeight(-1);
        leftTools.resizeRelocate(8, 8, Math.min(room, lw), lh);
        boolean oneRow = lw + 6 + rw <= room;
        rightTools.resizeRelocate(8 + room - rw, oneRow ? 8 : 8 + lh + 6, rw, rh);

        if (legendScroll != null) {
            // a scrolling area does not know the height its wrapped text needs: it is told
            legendBody.applyCss();
            legendScroll.setPrefHeight(Math.ceil(legendBody.prefHeight(214)));
        }
        for (VBox legend : new VBox[] {legendBox, statusLegend}) {
            if (legend.isVisible()) {
                double lgh = Math.min(legend.prefHeight(216), legend == legendBox ? h * 0.45 : h);
                legend.resizeRelocate(8, h - 8 - lgh, 216, lgh);
            }
        }
        double maxW = Math.max(40, w - 240);
        if (hoverBox.isVisible()) {
            double bw = Math.min(maxW, hoverBox.prefWidth(-1));
            double bh = hoverBox.prefHeight(bw);
            hoverBox.resizeRelocate(w - 8 - bw, h - 8 - bh, bw, bh);
        }
        if (countLabel.isVisible()) {
            double bw = Math.min(maxW, countLabel.prefWidth(-1));
            double bh = countLabel.prefHeight(bw);
            countLabel.resizeRelocate(w - 8 - bw, h - 8 - bh, bw, bh);
        }
        if (inspector != null) {
            double ih = Math.min(inspector.prefHeight(256), Math.max(0, h - 112));
            inspector.resizeRelocate(w - 8 - 256, 48, 256, ih);
        }
        for (Node n : overlays) {
            n.resizeRelocate(0, 0, w, h);
        }
    }

    @Override
    protected double computePrefWidth(double height) {
        return 640;
    }

    @Override
    protected double computePrefHeight(double width) {
        return 400;
    }
}
