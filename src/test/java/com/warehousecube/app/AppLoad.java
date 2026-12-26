package com.warehousecube.app;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.viewer.TrailerViewer;
import com.warehousecube.ui.wh.Data;
import com.warehousecube.ui.wh.RowList;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

/**
 * The complete application with 10,000 freight units, measured: a manifest of 10,000 rows of one
 * unit each is written, imported through the import dialog, scrolled and edited in the freight
 * table, planned with Quick while the window stays in use, shown in 3D, and a Maximum Cube search
 * is started and cancelled. Every figure is printed on a line that starts with {@code MEASURE}.
 *
 * <pre>
 * AppLoad --out DIR
 * </pre>
 *
 * The environment variable {@code WAREHOUSECUBE_DATA_DIR} must name a scratch folder.
 */
public final class AppLoad {
    private static final int UNITS = 10_000;

    private AppLoad() {
    }

    public static void main(String[] args) throws Exception {
        Path out = Path.of("target-integration/load");
        for (int i = 0; i + 1 < args.length; i += 2) {
            if (args[i].equals("--out")) {
                out = Path.of(args[i + 1]);
            }
        }
        Files.createDirectories(out);
        Path manifest = out.resolve("ten-thousand-units.csv");
        StringBuilder sb = new StringBuilder("SKU,Description,Qty,Length (in),Width (in),Height (in),Weight (lb),Order,Destination\n");
        for (int i = 0; i < UNITS; i++) {
            sb.append("SKU-").append(String.format(Locale.ROOT, "%05d", i)).append(",Carton ").append(i % 97).append(",1,")
                    .append(10 + i % 20).append(',').append(8 + i % 12).append(',').append(6 + i % 10).append(',')
                    .append(i % 50 == 0 ? "" : String.valueOf(5 + i % 40)).append(",SO-").append(i / 25).append(",Stop ").append(i % 7).append('\n');
        }
        Files.writeString(manifest, sb.toString(), StandardCharsets.UTF_8);
        System.setProperty("warehousecube.pick", manifest.toAbsolutePath().toString());
        AppDriver d = new AppDriver(out);
        d.run(null, AppLoad::script);
        System.out.println(d.failures == 0 ? "ALL CHECKS PASSED" : d.failures + " CHECK(S) FAILED");
        System.exit(d.failures == 0 ? 0 : 1);
    }

    private static List<Map<String, Object>> lines(AppDriver d) {
        return Docs.maps(d.store.get().project(), "lines");
    }

    private static List<Map<String, Object>> plans(AppDriver d) {
        return Docs.maps(d.store.get().project(), "plans");
    }

    private static void script(AppDriver d) {
        long[] t = new long[4];
        double[] frames = new double[3];
        boolean[] done = new boolean[2];
        d.step("the application started", () -> { }, () -> d.store.get().boot() != null && d.store.get().busy() == null);
        d.step("a 53 ft trailer", () -> {
            Map<String, Object> preset = null;
            for (Map<String, Object> p : Docs.maps(d.store.get().boot(), "presets")) {
                if ("dry_van_53".equals(Docs.str(p, "key"))) {
                    preset = p;
                }
            }
            if (Docs.maps(d.store.get().project(), "trucks").isEmpty() && preset != null) {
                d.store.addTruck(Docs.map(preset, "truck"), Docs.str(preset, "label"), "dry_van_53");
            }
        }, () -> !Docs.maps(d.store.get().project(), "trucks").isEmpty());

        // ---- import
        d.step("read the manifest", () -> {
            d.phase("reading and previewing the manifest");
            t[0] = System.nanoTime();
            d.store.chooseImportFile();
        }, () -> d.shown("import-summary") && !d.sceneWords().contains("Checking…") && !d.sceneWords().contains("Reading "));
        d.step("import it", () -> {
            System.out.println("MEASURE read and preview a manifest of 10,000 rows: " + ms(t[0]) + " ms");
            d.check("the preview counts 10,000 valid rows", AppDriver.words(d.find("import-valid")).trim().equals("10,000 valid"));
            d.phase("importing");
            t[0] = System.nanoTime();
            ((ButtonBase) d.find("import-commit")).fire();
        }, () -> !d.shown("import-dialog") && lines(d).size() == UNITS && !d.store.get().whBusy());
        d.step("imported", () -> {
            System.out.println("MEASURE import 10,000 rows into the project: " + ms(t[0]) + " ms");
            long units = 0;
            for (Map<String, Object> line : lines(d)) {
                units += (long) Docs.num(line, "quantity", 0);
            }
            d.check("10,000 units are in the project", units == UNITS);
            d.phase("opening the freight table");
            t[0] = System.nanoTime();
            d.store.setSection("truck");
            d.store.openDialog("freight");
        }, () -> d.shown("freight-dialog") && d.shown("freight-row"));

        // ---- the freight table
        d.step("scroll the table", () -> {
            System.out.println("MEASURE open the freight table with 10,000 lines: " + ms(t[0]) + " ms");
            d.snap("load-1-freight-table");
            d.phase("scrolling the freight table");
            RowList<?> list = (RowList<?>) d.find("freight-table");
            d.check("the table holds 10,000 lines", list.items().size() == UNITS);
            new AnimationTimer() {
                private long last;
                private int n;
                private double sum;
                private double worst;

                @Override
                public void handle(long now) {
                    if (last != 0) {
                        double gap = (now - last) / 1e6;
                        sum += gap;
                        worst = Math.max(worst, gap);
                    }
                    last = now;
                    n++;
                    if (n > 300) {
                        stop();
                        frames[0] = sum / (n - 1);
                        frames[1] = worst;
                        frames[2] = n - 1;
                        done[0] = true;
                        return;
                    }
                    // another part of the list on every frame: to the end and back
                    list.scrollTo(Math.min(UNITS - 1, (n <= 150 ? n : 300 - n) * 66));
                }
            }.start();
        }, () -> done[0]);
        d.step("go to line 5,000", () -> {
            System.out.println(String.format(Locale.ROOT, "MEASURE scrolling the freight table, another part of the 10,000 lines on every frame: "
                    + "%.1f ms per frame on average, %.1f ms the slowest, %.0f frames", frames[0], frames[1], frames[2]));
            d.check("scrolling keeps up (under 34 ms per frame on average)", frames[0] < 34);
            d.phase("editing in the freight table");
            ((RowList<?>) d.find("freight-table")).scrollTo(5000);
        }, () -> rowOf(d, 5000) != null);
        d.step("edit a quantity", () -> {
            TextInputControl qty = (TextInputControl) Data.find(rowOf(d, 5000), "field", "quantity");
            qty.requestFocus();
            qty.setText("2");
            t[0] = System.nanoTime();
            Event.fireEvent(qty, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false));
            t[1] = System.nanoTime();
            d.check("the edit is in the project at once", Docs.num(lines(d).get(5000), "quantity", 0) == 2);
            Platform.runLater(() -> t[2] = System.nanoTime());
        }, () -> t[2] != 0);
        d.step("edit it back", () -> {
            System.out.println(String.format(Locale.ROOT, "MEASURE edit one cell among 10,000 lines: %.1f ms to store it, %.1f ms until the window is free again",
                    (t[1] - t[0]) / 1e6, (t[2] - t[0]) / 1e6));
            TextInputControl qty = (TextInputControl) Data.find(rowOf(d, 5000), "field", "quantity");
            qty.setText("1");
            Event.fireEvent(qty, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false));
        }, () -> Docs.num(lines(d).get(5000), "quantity", 0) == 1);
        d.step("close the table", () -> d.store.openDialog(null), () -> !d.shown("freight-dialog"));
        d.step("the checks of the freight have answered", () -> { }, () -> d.store.get().busy() == null && com.warehousecube.ui.state.Store.optimizeBlocker(d.store.get()) == null);

        // ---- Quick, with the window in use meanwhile
        d.step("Quick optimize", () -> {
            d.phase("Quick optimization of 10,000 units, sections changed and the table scrolled meanwhile");
            d.store.setSettings(Docs.of("mode", "quick"));
            t[0] = System.nanoTime();
            t[3] = 0;
            d.store.optimize();
        }, () -> d.store.get().job() != null && d.store.get().job().status() != null || !plans(d).isEmpty(), 60_000);
        String[] tour = {"freight", "pallets", "truck", "planner", "results", "truck"};
        for (String section : tour) {
            d.step("meanwhile: " + section, () -> {
                d.store.setSection(section);
                t[3]++;
            }, () -> section.equals(d.store.get().section()));
            d.rest(350);
        }
        d.step("the plan", () -> { }, () -> d.store.get().job() == null && (!plans(d).isEmpty() || d.store.get().jobError() != null), 600_000);
        d.step("3D view of the plan", () -> {
            System.out.println("MEASURE Quick optimization of 10,000 units, from the click to the plan on screen: " + ms(t[0]) + " ms ("
                    + t[3] + " changes of section while it ran)");
            double pause = d.worstGap();
            d.phase("showing the plan in 3D");
            System.out.println(String.format(Locale.ROOT, "MEASURE longest pause of the interface thread while Quick ran: %.0f ms", pause));
            d.check("the window kept answering while Quick ran (no pause above 500 ms)", pause < 500);
            d.check("there is a plan", !plans(d).isEmpty());
            if (!plans(d).isEmpty()) {
                Map<String, Object> summary = Docs.map(plans(d).get(0), "summary");
                System.out.println("MEASURE the Quick plan: " + summary.get("loaded_units") + " of " + summary.get("total_units") + " units, cube "
                        + summary.get("cube_utilization") + ", search " + summary.get("runtime_s") + " s, valid " + plans(d).get(0).get("valid"));
            }
            System.out.println("message: " + d.store.get().jobMessage() + " | error: " + d.store.get().jobError());
            t[0] = System.nanoTime();
        }, () -> d.find("trailer-viewer") instanceof TrailerViewer v && v.shownCount() > 0);
        d.rest(1500);
        d.step("turn the view and step through the sequence", () -> {
            TrailerViewer viewer = (TrailerViewer) d.find("trailer-viewer");
            System.out.println("MEASURE units drawn in the 3D view: " + viewer.shownCount());
            d.snap("load-2-plan-3d");
            d.phase("turning the 3D view and stepping through the loading sequence");
            int total = Docs.maps(plans(d).get(0), "placements").size();
            String[] views = {"top", "left", "rear", "front", "right", "iso"};
            done[1] = false;
            new AnimationTimer() {
                private long last;
                private int n;
                private double sum;
                private double worst;

                @Override
                public void handle(long now) {
                    if (last != 0) {
                        double gap = (now - last) / 1e6;
                        sum += gap;
                        worst = Math.max(worst, gap);
                    }
                    last = now;
                    n++;
                    if (n > 240) {
                        stop();
                        d.store.setMode("view");
                        frames[0] = sum / (n - 1);
                        frames[1] = worst;
                        frames[2] = n - 1;
                        done[1] = true;
                        return;
                    }
                    if (n == 1) {
                        d.store.setMode("instructions");
                    } else if (n <= 120) {
                        d.store.setUpTo(Math.max(1, total * n / 120));
                    } else if (n % 20 == 0) {
                        viewer.view(views[(n / 20) % views.length]);
                    }
                }
            }.start();
        }, () -> done[1]);
        d.rest(800);

        // ---- the list of what stayed behind: thousands of records in the results
        d.step("the freight not loaded, in the results", () -> {
            d.phase("the list of freight not loaded, scrolled from end to end");
            javafx.scene.control.ScrollPane table = (javafx.scene.control.ScrollPane) d.find("unplaced-table");
            d.check("the results list the freight not loaded", table != null);
            if (table == null) {
                return;
            }
            // bring the list into view in the results, which scroll themselves
            for (Node up = table.getParent(); up != null; up = up.getParent()) {
                if (up instanceof javafx.scene.control.ScrollPane outer && outer.getContent() != null) {
                    double all = outer.getContent().getBoundsInLocal().getHeight();
                    double seen = outer.getViewportBounds().getHeight();
                    double top = outer.getContent().sceneToLocal(table.localToScene(table.getBoundsInLocal())).getMinY();
                    outer.setVvalue(all > seen ? Math.max(0, Math.min(1, (top - 40) / (all - seen))) : 0);
                    break;
                }
            }
        }, () -> true);
        d.rest(400);
        for (double at : new double[] {0, 0.5, 1}) {
            d.step("the list at " + at, () -> {
                if (d.find("unplaced-table") instanceof javafx.scene.control.ScrollPane table) {
                    table.setVvalue(at);
                }
            }, () -> true);
            d.rest(400);
            d.step("picture of the list at " + at, () -> {
                int records = Docs.list(plans(d).get(0), "unplaced").size();
                int built = com.warehousecube.ui.kit.Tid.findAll(d.scene, "unplaced-row").size();
                System.out.println("MEASURE freight not loaded: " + records + " records, " + built + " rows built at position " + at);
                d.check("only the rows in view are built", built > 0 && built < 100);
                d.snap("load-2b-not-loaded-" + (at == 0 ? "start" : at == 1 ? "end" : "middle"));
            }, () -> true);
        }
        d.step("the list is done", () -> d.phase(null), () -> true);

        // ---- Maximum Cube, cancelled
        d.step("Maximum Cube", () -> {
            System.out.println(String.format(Locale.ROOT, "MEASURE 3D view with 10,000 units, a step of the loading sequence or another view on every frame: "
                    + "%.1f ms per frame on average, %.1f ms the slowest, %.0f frames", frames[0], frames[1], frames[2]));
            d.snap("load-3-views");
            d.phase("Maximum Cube search running");
            d.store.setSettings(Docs.of("mode", "max_cube"));
            d.store.optimize();
        }, () -> d.store.get().job() != null && d.store.get().job().status() != null, 60_000);
        d.rest(6000);
        d.step("cancel it", () -> {
            d.check("the search is still running after six seconds", d.store.get().job() != null);
            d.snap("load-4-max-cube-running");
            double pause = d.worstGap();
            d.phase("cancelling");
            System.out.println(String.format(Locale.ROOT, "MEASURE longest pause of the interface thread while Maximum Cube ran: %.0f ms", pause));
            t[0] = System.nanoTime();
            Node cancel = d.find("cancel-button");
            if (cancel instanceof ButtonBase b) {
                b.fire();
            } else {
                d.store.cancelJob();
            }
        }, () -> d.store.get().job() == null, 60_000);
        d.step("cancelled", () -> {
            System.out.println("MEASURE from Cancel to the window being free again: " + ms(t[0]) + " ms");
            System.out.println("message after cancelling: " + d.store.get().jobMessage() + " | error: " + d.store.get().jobError());
            d.check("the earlier plan or the best plan found is on screen", !plans(d).isEmpty());
            d.snap("load-5-cancelled");
            d.phase(null);
        }, () -> true);
        d.rest(3000);
        d.step("the search has stopped", () -> {
            long busy = Thread.getAllStackTraces().keySet().stream().filter(th -> th.isAlive() && th.getName().toLowerCase(Locale.ROOT).contains("job")).count();
            System.out.println("MEASURE job threads alive three seconds after cancelling: " + busy);
        }, () -> true);
    }

    private static Node rowOf(AppDriver d, int index) {
        String id = Docs.str(lines(d).get(index), "id");
        for (Node row : com.warehousecube.ui.kit.Tid.findAll(d.scene, "freight-row")) {
            if (id.equals(Data.get(row, "line"))) {
                return row;
            }
        }
        return null;
    }

    private static long ms(long since) {
        return (System.nanoTime() - since) / 1_000_000;
    }
}
