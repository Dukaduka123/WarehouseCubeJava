package com.warehousecube.ui.center;

import com.warehousecube.app.Backend;
import com.warehousecube.ui.MainApp;
import com.warehousecube.ui.dev.DevMain;
import com.warehousecube.ui.dev.HttpBackend;
import com.warehousecube.ui.dev.Snapshot;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.RangeSlider;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.lib.Capture;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.FileRef;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.viewer.OrbitCamera;
import com.warehousecube.ui.viewer.SceneData;
import com.warehousecube.ui.viewer.SceneView;
import com.warehousecube.ui.viewer.TrailerViewer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Starts the window against the development server and goes through the middle of the Truck
 * section: the empty states, a planned load, the 3D view's tools, the loading sequence, the
 * loading instructions, manual adjustment and the outdated plan. Prints one line per check,
 * writes pictures of the window to the snapshot folder and exits with 0 when every check held.
 *
 * <pre>
 * CenterCheck [freight file]     (examples/example-freight.xlsx when not given)
 * </pre>
 *
 * The development server is found through the system property {@code warehousecube.port}, the folder of
 * the pictures {@code warehousecube.snapshots}.
 */
public final class CenterCheck {
    private static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());
    private static final List<Object> STEPS = new ArrayList<>();
    private static int failures;
    private static MainApp app;
    private static Store store;
    private static Scene scene;

    private record Wait(String what, BooleanSupplier ready) {
    }

    private CenterCheck() {
    }

    public static void main(String[] args) {
        System.setProperty("warehousecube.window", System.getProperty("warehousecube.window", "1440x900"));
        Path freight = Path.of(args.length > 0 ? args[0] : "examples/example-freight.xlsx");
        Backend real = new HttpBackend(DevMain.base());
        Backend backend = (method, params) -> {
            CALLS.add(method);
            return real.call(method, params);
        };
        MainApp.onReady(a -> {
            app = a;
            store = a.store();
            later(150, () -> waitFor(new Wait("start", () -> store.get().boot() != null || store.get().bootError() != null), 0, () -> {
                scene = app.stage().getScene();
                script(freight);
                runSteps(0);
            }));
        });
        MainApp.launchWith(backend, new String[0]);
        System.out.println(failures == 0 ? "ALL CHECKS PASSED" : failures + " CHECK(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static AppState s() {
        return store.get();
    }

    private static Map<String, Object> plan() {
        return Store.activePlan(s());
    }

    private static List<Map<String, Object>> placements() {
        return Docs.maps(plan(), "placements");
    }

    private static TrailerViewer viewer() {
        return (TrailerViewer) Tid.find(scene, "trailer-viewer");
    }

    private static void script(Path freight) {
        // ---------------------------------------------------------------- nothing yet
        step(() -> {
            check("the backend answered the start", s().boot() != null);
            check("the centre panel is on screen", shown("center-panel"));
            check("without a truck: the empty area and the three steps", shown("no-truck") && shown("viewer-canvas-empty") && shown("empty-hint"));
            check("no 3D view, no lower panel, no tabs", !shown("trailer-viewer") && !shown("bottom-bar") && !shown("plan-tabs"));
            check("the hint's title", hasText("empty-hint", "Plan a load in three steps"));
            check("the hint's steps", hasText("empty-hint", "Add a truck") && hasText("empty-hint", "Import your Excel freight list")
                    && hasText("empty-hint", "Click Optimize Load"));
            check("no Optimize button in the hint yet", !hasButton("empty-hint", "Optimize Load"));
            snap("center-01-empty");
            List<Map<String, Object>> presets = Docs.maps(s().boot(), "presets");
            Map<String, Object> preset = presets.get(0);
            store.addTruck(Docs.map(preset, "truck"), Docs.str(preset, "label"), Docs.str(preset, "key"));
        });
        step(() -> {
            check("with a truck: the 3D view and the hint over it", shown("trailer-viewer") && shown("viewer-canvas") && shown("empty-hint") && !shown("no-truck"));
            check("the hint's title for an empty truck", hasText("empty-hint", "This is your empty truck, drawn to scale."));
            check("the view's tools", shown("view-iso") && shown("view-top") && shown("view-left") && shown("view-front") && shown("view-rear")
                    && shown("view-reset") && shown("color-by") && shown("walls-toggle") && shown("labels-toggle") && shown("layers-button")
                    && shown("display-options"));
            check("layer by layer is off for an empty truck", Tid.find(scene, "layers-button").isDisabled());
            check("no count, no legend for an empty truck", !shown("viewer-count") && !shown("legend"));
            check("the trailer's labels", viewer().tagTexts().contains("Front wall (cab)") && viewer().tagTexts().contains("Rear doors")
                    && viewer().tagTexts().stream().anyMatch(t -> t.endsWith(" in")));
            check("tooltips of the views", "Isometric: three-quarter view from the doors".equals(Tip.textOf(Tid.find(scene, "view-iso")))
                    && "In through the rear doors".equals(Tip.textOf(Tid.find(scene, "view-rear"))));
            snap("center-02-empty-truck");
            store.api().fileToBase64(FileRef.of(freight)).thenAsync(data -> store.api().importOpen(freight.getFileName().toString(), data))
                    .thenAsync(p -> store.api().importCommit(Docs.of("token", Docs.str(p, "token"))))
                    .thenRun(r -> store.setLines(Docs.maps(r, "lines"), Docs.map(r, "import_info")))
                    .rescue(e -> {
                        check("the freight file was imported (" + e + ")", false);
                        return null;
                    });
        });
        await("the freight is in the project", () -> !Docs.list(s().project(), "lines").isEmpty());
        await("the freight was checked", () -> Store.optimizeBlocker(s()) == null);
        step(() -> {
            check("the hint offers Optimize Load", hasButton("empty-hint", "Optimize Load"));
            snap("center-03-ready");
            clickButton("empty-hint", "Optimize Load");
        });
        await("the plan is made", () -> s().job() == null && plan() != null && CALLS.contains("optimize_start"));

        // ---------------------------------------------------------------- a plan, the view mode
        step(() -> {
            int n = placements().size();
            System.out.println("        plan: " + n + " units, " + Docs.list(s().project(), "plans").size() + " truck(s)");
            check("the plan is shown: no hint, the lower panel", !shown("empty-hint") && shown("bottom-bar") && shown("sequence-bar"));
            check("View is the mode", selected("mode-view") && !selected("instructions-toggle") && !selected("adjust-toggle"));
            check("sequence text", labelText("sequence-text").equals("All " + n + " units loaded"));
            check("the slider stands at the end", slider("sequence-slider").getValue() == n && slider("sequence-slider").getMax() == n);
            check("next and last are off at the end, first and previous on", disabled("instructions-next") && disabled("instructions-last")
                    && !disabled("instructions-first") && !disabled("instructions-prev"));
            check("the count under the view", labelText("viewer-count").equals(n + " of " + n + " units shown · drag to turn, scroll to zoom, right-drag to move"));
            check("the legend with its entries", shown("legend") && !Tid.findAll(scene, "legend-entry").isEmpty());
            Map<String, Object> shownTruck = Docs.map(plan(), "truck");
            boolean free = SceneData.freeRegion(shownTruck, Docs.num(Docs.map(plan(), "summary"), "load_length_cm")) != null;
            check("the free length at the doors is labelled when there is any", viewer().tagTexts().stream().anyMatch(t -> t.startsWith("Free at the doors: ")) == free);
            check("layer by layer is on", !Tid.find(scene, "layers-button").isDisabled());
            check("3D is the pressed view", selected("view-iso"));
            check("the picture of the view is registered for the exports", Capture.capture() != null
                    && Capture.capture().startsWith("data:image/png;base64,"));
            snap("center-04-plan");
            click("instructions-first");
        });
        step(() -> {
            check("First step shows one unit", Integer.valueOf(1).equals(s().upTo()) && labelText("sequence-text").equals("Loaded 1 of " + placements().size()));
            check("first and previous are off at the start", disabled("instructions-first") && disabled("instructions-prev") && !disabled("instructions-next"));
            check("the view draws one unit", viewer().shownCount() == 1);
            click("instructions-next");
        });
        step(() -> {
            check("Next step shows two", Integer.valueOf(2).equals(s().upTo()) && viewer().shownCount() == 2);
            click("instructions-prev");
        });
        step(() -> {
            check("Previous step shows one", Integer.valueOf(1).equals(s().upTo()));
            ((NativeSelect) Tid.find(scene, "instructions-speed")).getSelectionModel().select(4);
        });
        step(() -> {
            check("the speed is chosen from the list", s().speed() == 10);
            check("the speeds on offer", ((NativeSelect) Tid.find(scene, "instructions-speed")).getItems().stream().map(NativeSelect.Option::label).toList()
                    .equals(List.of("0.5×", "1×", "2×", "4×", "10×")));
            check("tooltip of Play", "Play (Space)".equals(Tip.textOf(Tid.find(scene, "instructions-play"))));
            click("instructions-play");
        });
        later(700);
        step(() -> {
            check("playing adds a unit per tick", s().playing() && s().upTo() != null && s().upTo() > 3);
            check("tooltip of Pause", "Pause (Space)".equals(Tip.textOf(Tid.find(scene, "instructions-play"))));
            click("instructions-play");
        });
        step(() -> {
            check("paused", !s().playing());
            int at = s().upTo();
            later(300, () -> check("and it stays where it was", s().upTo() == at));
        });
        step(() -> {
            int n = placements().size();
            store.setUpTo(n - 2);
            store.setPlaying(true);
        });
        later(700);
        step(() -> {
            int n = placements().size();
            check("playing stops at the last unit", !s().playing() && s().upTo() != null && s().upTo() == n);
            ((NativeSelect) Tid.find(scene, "instructions-speed")).getSelectionModel().select(1);
            slider("sequence-slider").setValue(Math.max(1, n / 2));
        });
        step(() -> {
            int n = placements().size();
            check("the slider sets the step", s().upTo() != null && s().upTo() == Math.max(1, n / 2));
            check("the count follows", labelText("viewer-count").startsWith(Math.max(1, n / 2) + " of " + n + " units shown"));
            snap("center-05-sequence");
            slider("sequence-slider").setValue(n);
        });
        step(() -> {
            check("the slider at its end shows everything", s().upTo() == null);
            // a click on a unit selects it
            clickUnit(placements().size() - 1);
        });
        step(() -> {
            Map<String, Object> last = placements().get(placements().size() - 1);
            check("a click on a unit in the view selects it", Project.unitKey(last).equals(s().selected()));
            check("its details are shown", shown("inspector") && labelText("inspector-step").startsWith("Loading step " + Docs.integer(last, "step", 0) + " · unit "));
            snap("center-06-inspector");
            hoverUnit(0);
        });
        step(() -> {
            check("pointing at a unit names it instead of the count", !shown("viewer-count"));
            clickEmpty();
        });
        step(() -> {
            check("a click beside the load clears the selection", s().selected() == null && !shown("inspector"));
            Node entry = Tid.findAll(scene, "legend-entry").get(0);
            entry.fireEvent(mouse(MouseEvent.MOUSE_CLICKED, 2, 2, MouseButton.PRIMARY));
        });
        step(() -> {
            check("a legend entry hides its units", viewer().shownCount() < placements().size() && viewer().hidden().size() == 1);
            snap("center-07-legend-hidden");
            Tid.findAll(scene, "legend-entry").get(0).fireEvent(mouse(MouseEvent.MOUSE_CLICKED, 2, 2, MouseButton.PRIMARY));
        });
        step(() -> {
            check("and shows them again", viewer().shownCount() == placements().size());
            click("view-top");
        });
        step(() -> {
            check("Top is the pressed view", selected("view-top") && !selected("view-iso"));
            double[] at = viewer().scene().camera().position();
            double[] to = viewer().scene().camera().target();
            check("the camera looks straight down", Math.abs(at[0] - to[0]) < 0.01 && at[1] > to[1] + 1);
            click("labels-toggle");
        });
        step(() -> {
            check("labels on the freight are on", Docs.bool(s().viewer(), "labels"));
            snap("center-08-top-labels");
            click("labels-toggle");
            click("view-left");
        });
        step(() -> {
            check("labels are off again", !Docs.bool(s().viewer(), "labels"));
            snap("center-09-side");
            click("view-front");
        });
        step(() -> {
            snap("center-10-front");
            click("view-rear");
        });
        step(() -> {
            snap("center-11-rear");
            click("view-reset");
        });
        step(() -> {
            check("Reset camera goes back to 3D", selected("view-iso"));
            double before = viewer().scene().camera().distance();
            scroll(120);
            check("the wheel zooms in", viewer().scene().camera().distance() < before);
            scroll(-120);
            check("and out again", Math.abs(viewer().scene().camera().distance() - before) < 1e-6);
            double[] p0 = viewer().scene().camera().position().clone();
            drag(MouseButton.PRIMARY, 60, 0);
            double[] p1 = viewer().scene().camera().position().clone();
            check("a drag turns the camera around the load", Math.abs(p0[0] - p1[0]) > 0.01 && Math.abs(dist(p0) - dist(p1)) < 1e-6);
            double[] t0 = viewer().scene().camera().target().clone();
            drag(MouseButton.SECONDARY, 40, 10);
            double[] t1 = viewer().scene().camera().target().clone();
            check("a right-drag moves it", Math.abs(t0[0] - t1[0]) + Math.abs(t0[1] - t1[1]) + Math.abs(t0[2] - t1[2]) > 0.01);
            click("view-reset");
            click("walls-toggle");
        });
        step(() -> {
            check("the walls are solid", !Docs.bool(s().viewer(), "seeThrough")
                    && "Walls are solid. Click for see-through walls.".equals(Tip.textOf(Tid.find(scene, "walls-toggle"))));
            snap("center-12-solid-walls");
            click("walls-toggle");
            click("layers-button");
        });
        step(() -> {
            check("the layers popover", shown("layers-slider") && shown("layers-text") && hasText("layers-text", "Everything"));
            slider("layers-slider").setValue(1);
        });
        step(() -> {
            check("level 1 shows the units on the floor only", viewer().tier() == 1 && viewer().shownCount() < placements().size()
                    && hasText("layers-text", "Level 1 of "));
            snap("center-13-layers");
            slider("layers-slider").setValue(slider("layers-slider").getMax());
            click("layers-button");
            click("display-options");
        });
        step(() -> {
            check("the display options", shown("free-space-toggle"));
            snap("center-14-options");
            click("display-options");
            ((NativeSelect) Tid.find(scene, "color-by")).getSelectionModel().select(1);
        });
        step(() -> {
            check("colouring is chosen from the list", !"sku".equals(Docs.str(s().viewer(), "colorBy")));
            snap("center-15-colour-by");
            ((NativeSelect) Tid.find(scene, "color-by")).getSelectionModel().select(0);
            store.setViewer(Docs.of("projection", "orthographic"));
        });
        step(() -> {
            check("true proportions: the camera is flat", viewer().scene().camera().flat());
            snap("center-16-flat");
            clickUnit(0);
        });
        step(() -> {
            check("a click selects a unit without perspective too", Project.unitKey(placements().get(0)).equals(s().selected()));
            store.select((String) null);
            store.setViewer(Docs.of("projection", "perspective"));
            click("instructions-toggle");
        });

        // ---------------------------------------------------------------- loading instructions
        step(() -> {
            int n = placements().size();
            check("Loading instructions is the mode", "instructions".equals(s().mode()) && selected("instructions-toggle") && shown("instructions-panel"));
            check("viewing only", shown("viewing-only") && labelText("viewing-only").equals("Viewing instructions only · nothing is recorded as loaded"));
            check("it starts at step 1", labelText("instructions-step").equals("Step 1 of " + n) && Integer.valueOf(1).equals(s().upTo()));
            check("product, text, SKU and size are filled", !labelText("instructions-product").isEmpty() && !labelText("instructions-text").isEmpty()
                    && !labelText("instructions-sku").isEmpty() && labelText("instructions-dims").contains("×"));
            check("no legend and no details in this mode", !shown("legend") && !shown("inspector"));
            check("the print button", shown("print-button"));
            key(KeyCode.RIGHT);
        });
        step(() -> {
            check("the right arrow goes to the next step", labelText("instructions-step").startsWith("Step 2 of "));
            key(KeyCode.END);
        });
        step(() -> {
            int n = placements().size();
            check("End goes to the last step", labelText("instructions-step").equals("Step " + n + " of " + n));
            key(KeyCode.HOME);
        });
        step(() -> {
            check("Home goes to the first", labelText("instructions-step").startsWith("Step 1 of "));
            slider("instructions-slider").setValue(Math.min(placements().size(), 12));
        });
        step(() -> {
            int at = Math.min(placements().size(), 12);
            check("the slider sets the step", labelText("instructions-step").startsWith("Step " + at + " of "));
            check("the view shows the load up to it", viewer().shownCount() == at);
            snap("center-17-instructions");
            CALLS.clear();
            click("print-button");
        });
        await("the instructions were sent to print", () -> CALLS.contains("print_html") || CALLS.contains("export_pdf"));
        step(() -> click("adjust-toggle"));

        // ---------------------------------------------------------------- manual adjustment
        step(() -> {
            check("Adjust manually is the mode", "adjust".equals(s().mode()) && shown("adjust-panel"));
            check("valid, nothing to undo", labelText("adjust-status").equals("Valid") && disabled("adjust-undo") && disabled("adjust-redo"));
            check("the hint", labelText("adjust-hint").startsWith("Click a unit in the 3D view to move, turn, lock or remove it."));
            check("re-optimizing needs a locked unit", disabled("adjust-reoptimize")
                    && "Lock the units that must stay where they are first".equals(Tip.textOf(Tid.find(scene, "adjust-reoptimize").getParent())));
            check("the count of locked units", hasText("adjust-panel", "0 of " + placements().size() + " locked"));
            clickUnit(placements().size() - 1);
        });
        await("the ways it may stand are known", () -> shown("adjust-selected") && ((NativeSelect) Tid.find(scene, "adjust-rotate")).getItems().size() >= 1);
        step(() -> {
            Map<String, Object> last = placements().get(placements().size() - 1);
            check("the clicked unit is the one adjusted", shown("adjust-selected") && labelText("adjust-selected").endsWith(" #" + Docs.integer(last, "unit", 0)));
            check("its place can be typed", shown("adjust-x") && shown("adjust-y") && shown("adjust-z"));
            check("the move buttons", shown("adjust-move-front") && shown("adjust-move-rear") && shown("adjust-move-left") && shown("adjust-move-right")
                    && shown("adjust-move-up") && shown("adjust-move-down") && shown("adjust-step"));
            snap("center-18-adjust");
            click("adjust-move-rear");
        });
        await("the moved plan was checked", () -> !s().adjustBusy() && !s().adjust().past().isEmpty());
        step(() -> {
            check("after a move there is something to undo", !disabled("adjust-undo") && disabled("adjust-redo"));
            System.out.println("        after the move: " + labelText("adjust-status"));
            snap("center-19-adjust-moved");
            key(KeyCode.Z, true, false);
        });
        step(() -> {
            check("Ctrl+Z takes the move back", s().adjust().past().isEmpty() && !disabled("adjust-redo") && labelText("adjust-status").equals("Valid"));
            click("adjust-redo");
        });
        step(() -> {
            check("Redo makes it again", !s().adjust().past().isEmpty());
            click("adjust-undo");
        });
        step(() -> {
            TextField x = (TextField) Tid.find(scene, "adjust-x");
            x.requestFocus();
            x.setText("0");
            key(KeyCode.ENTER);
        });
        await("the typed place was checked", () -> !s().adjustBusy() && !s().adjust().past().isEmpty());
        step(() -> {
            check("a typed distance moves the unit", Docs.num(placements().get(placements().size() - 1), "x", -1) == 0
                    || placements().stream().anyMatch(p -> Project.unitKey(p).equals(s().selected()) && Docs.num(p, "x", -1) == 0));
            check("the plan is marked invalid", labelText("adjust-status").startsWith("INVALID · ") && shown("adjust-violations") && shown("invalid-banner"));
            snap("center-20-adjust-invalid");
            click("adjust-undo");
        });
        step(() -> {
            check("undone: valid again", labelText("adjust-status").equals("Valid") && !shown("invalid-banner"));
            click("adjust-lock");
        });
        await("the lock was checked", () -> !s().adjustBusy() && !s().adjust().past().isEmpty());
        step(() -> {
            check("the unit is locked", hasText("adjust-panel", "Locked") && hasText("adjust-panel", "1 of " + placements().size() + " locked")
                    && hasButton("adjust-panel", "Unlock"));
            check("a locked unit cannot be moved", disabled("adjust-move-front") && Tid.find(scene, "adjust-x").isDisabled() && disabled("adjust-remove"));
            check("re-optimizing is offered", !disabled("adjust-reoptimize") && "Keeps the 1 locked unit in place and plans everything else again"
                    .equals(Tip.textOf(Tid.find(scene, "adjust-reoptimize").getParent())));
            click("adjust-lock-all");
        });
        await("all are locked", () -> !s().adjustBusy() && placements().stream().allMatch(p -> Docs.bool(p, "locked")));
        step(() -> {
            check("Lock all is off when all are locked", disabled("adjust-lock-all") && !disabled("adjust-unlock-all"));
            click("adjust-unlock-all");
        });
        await("none is locked", () -> !s().adjustBusy() && placements().stream().noneMatch(p -> Docs.bool(p, "locked")));
        int[] before = {0};
        step(() -> {
            before[0] = placements().size();
            click("adjust-remove");
        });
        await("the plan without the unit was checked", () -> !s().adjustBusy() && placements().size() < before[0]);
        step(() -> {
            check("Remove from plan takes the unit out", placements().size() == before[0] - 1 && s().selected() == null && shown("adjust-hint"));
            snap("center-21-adjust-removed");
        });
        step(() -> click("mode-view"));

        // ---------------------------------------------------------------- outdated, dark
        step(() -> {
            check("back in View", "view".equals(s().mode()) && shown("sequence-bar"));
            List<Map<String, Object>> lines = Docs.maps(s().project(), "lines");
            List<Map<String, Object>> changed = new ArrayList<>(lines);
            changed.set(0, Docs.with(lines.get(0), "quantity", Docs.integer(lines.get(0), "quantity", 1) + 1));
            store.setLines(changed, null);
        });
        await("the plan is known to be outdated", () -> s().outdated());
        step(() -> {
            check("the outdated banner and stamp", shown("outdated-banner") && shown("outdated-stamp") && shown("reoptimize-button")
                    && labelText("outdated-stamp").equals("OUTDATED PLAN"));
            check("the view is faded", viewer().getOpacity() == 0.6 && viewer().getEffect() != null);
            check("no free space is claimed for an outdated plan", viewer().tagTexts().stream().noneMatch(t -> t.startsWith("Free at the doors: ")));
            snap("center-22-outdated");
            store.setTheme("dark");
        });
        step(() -> {
            snap("center-23-dark-outdated");
            click("reoptimize-button");
        });
        await("planned again", () -> s().job() == null && !s().outdated());
        step(() -> {
            check("planned again: no banner, no stamp", !shown("outdated-banner") && !shown("outdated-stamp") && viewer().getOpacity() == 1);
            snap("center-24-dark-plan");
            store.setTheme("light");
        });
        step(() -> {
            snap("center-25-final");
            Platform.exit();
        });
    }

    // ------------------------------------------------------------------ the mouse on the 3D view

    private static double dist(double[] p) {
        double[] t = viewer().scene().camera().target();
        return Math.sqrt((p[0] - t[0]) * (p[0] - t[0]) + (p[1] - t[1]) * (p[1] - t[1]) + (p[2] - t[2]) * (p[2] - t[2]));
    }

    /** Where a unit's most visible point is on the view: the first of its corners and face centres that the pointer finds it at. */
    private static double[] spotOf(int index) {
        Map<String, Object> p = placements().get(index);
        SceneView view = viewer().scene();
        OrbitCamera camera = view.camera();
        double x = Docs.num(p, "x", 0);
        double y = Docs.num(p, "y", 0);
        double z = Docs.num(p, "z", 0);
        double l = Docs.num(p, "l", 0);
        double w = Docs.num(p, "w", 0);
        double h = Docs.num(p, "h", 0);
        double[][] tries = {{x + l / 2, y + w / 2, z + h}, {x + l, y + w / 2, z + h / 2}, {x + l / 2, y, z + h / 2}, {x + l / 2, y + w, z + h / 2},
            {x + l / 2, y + w / 2, z + h / 2}, {x, y + w / 2, z + h / 2}};
        for (double[] t : tries) {
            OrbitCamera.Spot spot = camera.projectEngine(t[0], t[1], t[2]);
            if (view.unitAt(spot.x(), spot.y()) == index) {
                return new double[] {spot.x(), spot.y()};
            }
        }
        OrbitCamera.Spot spot = camera.projectEngine(x + l / 2, y + w / 2, z + h / 2);
        return new double[] {spot.x(), spot.y()};
    }

    private static void clickUnit(int index) {
        double[] at = spotOf(index);
        SceneView view = viewer().scene();
        view.fireEvent(onView(MouseEvent.MOUSE_PRESSED, at[0], at[1], MouseButton.PRIMARY));
        view.fireEvent(onView(MouseEvent.MOUSE_RELEASED, at[0], at[1], MouseButton.PRIMARY));
    }

    private static void hoverUnit(int index) {
        double[] at = spotOf(index);
        viewer().scene().fireEvent(onView(MouseEvent.MOUSE_MOVED, at[0], at[1], MouseButton.NONE));
    }

    private static void clickEmpty() {
        SceneView view = viewer().scene();
        double x = view.getWidth() / 2;
        double y = 70;
        view.fireEvent(onView(MouseEvent.MOUSE_MOVED, x, y, MouseButton.NONE));
        view.fireEvent(onView(MouseEvent.MOUSE_PRESSED, x, y, MouseButton.PRIMARY));
        view.fireEvent(onView(MouseEvent.MOUSE_RELEASED, x, y, MouseButton.PRIMARY));
    }

    private static void drag(MouseButton button, double dx, double dy) {
        SceneView view = viewer().scene();
        double x = view.getWidth() / 2;
        double y = 70;
        view.fireEvent(onView(MouseEvent.MOUSE_PRESSED, x, y, button));
        view.fireEvent(onView(MouseEvent.MOUSE_DRAGGED, x + dx, y + dy, button));
        view.fireEvent(onView(MouseEvent.MOUSE_RELEASED, x + dx, y + dy, button));
    }

    private static void scroll(double delta) {
        SceneView view = viewer().scene();
        view.fireEvent(new ScrollEvent(ScrollEvent.SCROLL, view.getWidth() / 2, view.getHeight() / 2, 0, 0, false, false, false, false, false, false, 0, delta,
                0, delta, ScrollEvent.HorizontalTextScrollUnits.NONE, 0, ScrollEvent.VerticalTextScrollUnits.NONE, 0, 0, null));
    }

    /** A mouse event at a point of the 3D view (events carry the coordinates of the window). */
    private static MouseEvent onView(javafx.event.EventType<MouseEvent> type, double x, double y, MouseButton button) {
        javafx.geometry.Point2D p = viewer().scene().localToScene(x, y);
        return mouse(type, p.getX(), p.getY(), button);
    }

    private static MouseEvent mouse(javafx.event.EventType<MouseEvent> type, double x, double y, MouseButton button) {
        boolean down = type == MouseEvent.MOUSE_PRESSED || type == MouseEvent.MOUSE_DRAGGED;
        return new MouseEvent(type, x, y, x, y, button, 1, false, false, false, false, down && button == MouseButton.PRIMARY, down && button == MouseButton.MIDDLE,
                down && button == MouseButton.SECONDARY, true, false, type != MouseEvent.MOUSE_DRAGGED, null);
    }

    // ------------------------------------------------------------------ the script

    private static void step(Runnable r) {
        STEPS.add(r);
    }

    private static void await(String what, BooleanSupplier ready) {
        STEPS.add(new Wait(what, ready));
    }

    private static void later(long millis) {
        STEPS.add(Long.valueOf(millis));
    }

    private static void runSteps(int at) {
        if (at >= STEPS.size()) {
            return;
        }
        Object step = STEPS.get(at);
        if (step instanceof Wait w) {
            waitFor(w, 0, () -> later(350, () -> runSteps(at + 1)));
            return;
        }
        if (step instanceof Long millis) {
            later(millis, () -> runSteps(at + 1));
            return;
        }
        try {
            ((Runnable) step).run();
        } catch (Throwable t) {
            failures++;
            System.out.println("FAILED  step " + at + " threw " + t);
            t.printStackTrace(System.out);
        }
        later(450, () -> runSteps(at + 1));
    }

    private static void waitFor(Wait wait, int tries, Runnable then) {
        boolean ready;
        try {
            ready = wait.ready().getAsBoolean();
        } catch (RuntimeException e) {
            ready = false;
        }
        if (ready) {
            then.run();
        } else if (tries > 600) {
            check("waited for: " + wait.what(), false);
            Platform.exit();
        } else {
            later(100, () -> waitFor(wait, tries + 1, then));
        }
    }

    private static void later(long millis, Runnable task) {
        PauseTransition p = new PauseTransition(Duration.millis(Math.max(1, millis)));
        p.setOnFinished(e -> task.run());
        p.play();
    }

    private static void check(String what, boolean ok) {
        if (!ok) {
            failures++;
        }
        System.out.println((ok ? "ok      " : "FAILED  ") + what);
    }

    private static void snap(String name) {
        Path folder = Path.of(System.getProperty("warehousecube.snapshots", "target-viewer/snapshots"));
        Snapshot.write(scene, folder.resolve(name + ".png"));
        int n = 0;
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w != app.stage() && w.isShowing() && w.getScene() != null) {
                n++;
                Snapshot.write(w.getScene(), folder.resolve(name + "-float-" + n + ".png"));
            }
        }
    }

    private static boolean shown(String id) {
        Node here = Tid.find(scene, id);
        return Tid.isShown(here != null ? here : Tid.find(id));
    }

    private static boolean disabled(String id) {
        Node n = Tid.find(scene, id);
        return n != null && n.isDisabled();
    }

    private static boolean selected(String id) {
        Node n = Tid.find(scene, id);
        return n != null && n.getPseudoClassStates().stream().anyMatch(p -> p.getPseudoClassName().equals("selected"));
    }

    private static RangeSlider slider(String id) {
        Node here = Tid.find(scene, id);
        return (RangeSlider) (here != null ? here : Tid.find(id));
    }

    private static String labelText(String id) {
        Node n = Tid.find(scene, id);
        return n instanceof Label l && l.getText() != null ? l.getText() : "";
    }

    private static void texts(Node node, StringBuilder out) {
        if (!node.isVisible()) {
            return;
        }
        if (node instanceof javafx.scene.control.Labeled l && l.getText() != null) {
            out.append(l.getText()).append('\n');
        }
        if (node instanceof javafx.scene.text.Text t) {
            out.append(t.getText()).append('\n');
        }
        if (node instanceof javafx.scene.Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                texts(child, out);
            }
        }
    }

    private static boolean hasText(String id, String words) {
        Node here = Tid.find(scene, id);
        Node n = here != null ? here : Tid.find(id);
        if (n == null) {
            return false;
        }
        StringBuilder all = new StringBuilder();
        texts(n, all);
        return all.toString().contains(words);
    }

    private static ButtonBase button(Node node, String text) {
        if (!node.isVisible()) {
            return null;
        }
        if (node instanceof ButtonBase b && text.equals(b.getText())) {
            return b;
        }
        if (node instanceof javafx.scene.Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                ButtonBase b = button(child, text);
                if (b != null) {
                    return b;
                }
            }
        }
        return null;
    }

    private static boolean hasButton(String id, String text) {
        Node n = Tid.find(scene, id);
        return n != null && button(n, text) != null;
    }

    private static void clickButton(String id, String text) {
        ButtonBase b = button(Tid.find(scene, id), text);
        if (b == null) {
            check("a button \"" + text + "\" to click", false);
        } else {
            b.fire();
        }
    }

    private static void click(String id) {
        Node node = Tid.find(scene, id);
        if (node == null) {
            check("something to click: " + id, false);
        } else if (node instanceof ButtonBase b) {
            b.fire();
        } else {
            node.fireEvent(mouse(MouseEvent.MOUSE_CLICKED, 2, 2, MouseButton.PRIMARY));
        }
    }

    private static void key(KeyCode code) {
        key(code, false, false);
    }

    private static void key(KeyCode code, boolean ctrl, boolean shift) {
        Node target = scene.getFocusOwner() != null ? scene.getFocusOwner() : scene.getRoot();
        Event.fireEvent(target, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, ctrl, false, false));
    }
}
