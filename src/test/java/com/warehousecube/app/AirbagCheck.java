package com.warehousecube.app;

import com.warehousecube.core.Airbags;
import com.warehousecube.io.Storage;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.wh.PlannerModel;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.scene.Node;
import javafx.scene.control.TextInputControl;

/**
 * Opens a project in the complete application, plans the pallet load when the project has no
 * plan, and checks what the Load Planner says about airbags against {@link Airbags} itself: the
 * tile with the number of airbags and the space they take up, the list with one row per bag,
 * the line about gaps that take more than three bags, the sentence under the list, the two
 * fields, and the legend and the count of the trailer view. Then the load is planned again,
 * another thickness is typed into the fields and the unit is changed, and everything is checked
 * each time. Writes pictures of the plans in 3D and from above, and the words on them.
 *
 * <pre>
 * AirbagCheck --out DIR [--name airbags] [--theme light|dark] [file.warehousecube]
 * </pre>
 *
 * Without a file it writes a project of its own into DIR: twelve pallets, 110 cm square, for a
 * trailer in which two of them side by side leave a gap. The environment variable
 * {@code WAREHOUSECUBE_DATA_DIR} must name a scratch folder. A project file is only read.
 */
public final class AirbagCheck {
    private AirbagCheck() {
    }

    public static void main(String[] args) throws Exception {
        String out = "target-airbags/check";
        String name = "airbags";
        String theme = "light";
        String project = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--out" -> out = args[++i];
                case "--name" -> name = args[++i];
                case "--theme" -> theme = args[++i];
                default -> project = args[i];
            }
        }
        Path folder = Path.of(out).toAbsolutePath();
        Files.createDirectories(folder);
        if (project == null) {
            project = ownProject(folder);
        }
        AppDriver d = new AppDriver(folder);
        String prefix = name + "-" + theme + "-";
        String fTheme = theme;
        d.run(project, driver -> script(driver, prefix, fTheme));
        System.out.println(d.failures == 0 ? "ALL CHECKS PASSED" : d.failures + " CHECK(S) FAILED");
        System.exit(d.failures == 0 ? 0 : 1);
    }

    /** A project with twelve packed pallets of 110 by 110 cm and the first trailer the program offers; returns its file. */
    private static String ownProject(Path folder) {
        if (System.getenv("WAREHOUSECUBE_DATA_DIR") == null) {
            throw new IllegalStateException("Set WAREHOUSECUBE_DATA_DIR to a scratch folder: the user's own settings must not be touched");
        }
        Api api = new Api(false, null);
        try {
            Map<String, Object> boot = Py.map(Json.loads(api.call("bootstrap", "{}")));
            Map<String, Object> truck = new java.util.LinkedHashMap<>(Py.map(Py.maps(boot.get("presets")).get(0).get("truck")));
            truck.put("id", "t1");
            truck.put("name", "Trailer 1");
            List<Object> lines = new ArrayList<>();
            List<Object> pallets = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                lines.add(Py.dict("length_cm", 55.0, "width_cm", 55.0, "height_cm", 40.0, "weight_kg", 12.0, "quantity", 12L, "qty_packed", 12L,
                        "max_load_kg", 200.0, "id", "w" + i, "sku", "W-" + i, "order_number", "SO-1"));
                pallets.add(Py.dict("label", String.format(java.util.Locale.ROOT, "PLT-%03d", i + 1), "packing_status", "packed",
                        "contents", List.of(Py.dict("line_id", "w" + i, "count", 12L))));
            }
            Map<String, Object> project = Py.dict("name", "Gaps at the wall", "units", Py.dict("length", "in", "weight", "lb"), "trucks", List.of(truck),
                    "active_truck_id", "t1", "lines", lines, "pallets", pallets,
                    "pallet_settings", Py.dict("length_cm", 110.0, "width_cm", 110.0, "tare_kg", 22.0, "stack_mode", "single"),
                    "load", Py.dict("mode", "by_packed"), "plans", new ArrayList<>(), "remaining", new ArrayList<>());
            String path = folder.resolve("gaps-at-the-wall.warehousecube").toString();
            Map<String, Object> saved = Py.map(Json.loads(api.call("project_save", Json.dumps(Py.dict("project", project, "path", path)))));
            if (!Py.truthy(saved.get("ok"))) {
                throw new IllegalStateException("The project of the check could not be written: " + saved.get("error"));
            }
            return Storage.resolved(path);
        } finally {
            api.shutdown();
        }
    }

    private static Map<String, Object> load(AppDriver d) {
        return Docs.map(d.store.get().project(), "load");
    }

    /** The record the Load Planner shows first: the new plan, else the approved one. */
    private static Map<String, Object> record(AppDriver d) {
        return PlannerModel.record(load(d), "pending");
    }

    private static String text(AppDriver d, String id) {
        Node n = d.find(id);
        return n == null ? "" : n instanceof TextInputControl t ? t.getText() : AppDriver.words(n).strip().replace('\n', ' ');
    }

    private static int rows(AppDriver d, String id) {
        int n = 0;
        for (Node node : Tid.findAll(d.scene, id)) {
            if (Tid.isShown(node)) {
                n++;
            }
        }
        return n;
    }

    /** What the screen must say for these widths, worked out here from the record itself. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> expected(AppDriver d, double minCm, double maxCm) {
        Map<String, Object> doc = Airbags.of(Py.map(Py.deepCopy(record(d))), null, Py.dict("min_gap_cm", minCm, "max_gap_cm", maxCm));
        // as the interface receives it: through the text of an answer
        return (Map<String, Object>) Js.parse(Json.dumps(doc));
    }

    /** Is the screen showing what {@code doc} says (so that a step can wait for the answer of the backend). */
    private static boolean showing(AppDriver d, Map<String, Object> doc) {
        String unit = Store.lengthUnit(d.store.get());
        if (!PlannerModel.hasAirbags(doc)) {
            return !d.shown("plan-airbags");
        }
        return d.shown("plan-airbags") && text(d, "plan-airbags").contains(PlannerModel.airbagFigure(doc, unit).value());
    }

    /** Every statement of the screen about airbags against the document. */
    private static void compare(AppDriver d, String stage, Map<String, Object> doc) {
        String unit = Store.lengthUnit(d.store.get());
        List<Map<String, Object>> bags = Docs.maps(doc, "bags");
        Map<String, Object> largest = null;
        for (Map<String, Object> v : Docs.maps(doc, "voids")) {
            if (largest == null || Docs.num(v, "volume_m3", 0) > Docs.num(largest, "volume_m3", 0)) {
                largest = v;
            }
        }
        System.out.println(stage + ": " + bags.size() + " airbags, " + PlannerModel.airbagVolume(Docs.num(doc, "volume_m3"), unit) + " ("
                + doc.get("volume_m3") + " m3) in " + Docs.list(doc, "voids").size() + " voids, range " + doc.get("options"));
        if (largest != null) {
            System.out.println(stage + ": largest void " + largest);
        }
        if (!PlannerModel.hasAirbags(doc)) {
            d.check(stage + ": nothing about airbags when the plan has none", !d.shown("plan-airbags") && !d.shown("plan-airbag-block"));
            d.check(stage + ": no airbag in the legend", !text(d, "status-legend").contains("Airbag"));
            return;
        }
        PlannerModel.Figure figure = PlannerModel.airbagFigure(doc, unit);
        System.out.println(stage + ": tile \"" + text(d, "plan-airbags") + "\"");
        d.check(stage + ": the tile says how many airbags and how much space", text(d, "plan-airbags").equals("Airbags " + figure.value() + " " + figure.note()));
        d.check(stage + ": the tile is with the other tiles", d.find("plan-airbags").getParent() == d.find("plan-placed").getParent());
        d.check(stage + ": one row per airbag", rows(d, "plan-airbag") == bags.size());
        String list = text(d, "plan-airbag-list");
        boolean every = true;
        for (Map<String, Object> bag : bags) {
            every &= list.contains(Docs.str(bag, "id") + " " + PlannerModel.airbagWhere(bag) + " " + PlannerModel.airbagLine(bag, unit));
        }
        d.check(stage + ": every row says where, the gap, the size and the volume", every);
        System.out.println(stage + ": first row \"" + list.substring(0, Math.min(list.length(), 140)) + "\"");
        String large = PlannerModel.airbagLarge(doc);
        d.check(stage + ": the line about gaps that take more than three airbags", large == null ? !d.shown("plan-airbags-large") : text(d, "plan-airbags-large").equals(large));
        d.check(stage + ": nothing is set aside as too wide", !d.sceneWords().contains("wider than one airbag fills"));
        if (large != null) {
            System.out.println(stage + ": " + large);
        }
        d.check(stage + ": the sentence under the list", text(d, "plan-airbag-note").equals(PlannerModel.AIRBAG_NOTE));
        d.check(stage + ": the legend names the airbags", text(d, "status-legend").contains("Airbag"));
        String count = text(d, "viewer-count");
        System.out.println(stage + ": under the view \"" + count + "\"");
        d.check(stage + ": the airbags are counted apart from the units", count.contains(" units shown · " + Format.plural(bags.size(), "airbag") + " · "));
    }

    private static void type(AppDriver d, String id, String text) {
        TextInputControl field = (TextInputControl) d.find(id);
        field.requestFocus();
        field.setText(text);
    }

    private static void press(AppDriver d, String id) {
        if (d.find(id) instanceof javafx.scene.control.ButtonBase button) {
            button.fire();
        }
    }

    /** Pictures of the plan on screen in 3D and from above, the second also with the numbers of the airbags. */
    private static void pictures(AppDriver d, String name) {
        d.rest(2000);
        d.step(name + " in 3D", () -> {
            d.snap(name + "-3d");
            press(d, "view-top");
        }, () -> true);
        d.rest(1500);
        d.step(name + " from above", () -> {
            d.snap(name + "-top");
            d.store.setViewer(Docs.of("labels", true));
        }, () -> true);
        d.rest(1500);
        d.step(name + " with the numbers", () -> {
            d.snap(name + "-top-labels");
            d.store.setViewer(Docs.of("labels", false));
            press(d, "view-iso");
        }, () -> true);
        d.rest(800);
    }

    private static void script(AppDriver d, String prefix, String theme) {
        d.step("the application started and opened the project", () -> { },
                () -> d.store.get().boot() != null && d.store.get().busy() == null && d.store.get().path() != null);
        d.step("theme", () -> d.store.setTheme(theme), () -> theme.equals(d.store.get().resolvedTheme()));
        d.step("imperial units", () -> d.store.setUnits("in", "lb"), () -> "in".equals(Store.lengthUnit(d.store.get())));
        d.step("pallet figures", () -> { }, () -> !d.store.get().whBusy());
        d.step("the Load Planner", () -> d.store.setSection("planner"), () -> d.shown("section-planner-page") && d.shown("plan-load"));
        d.rest(800);
        boolean[] stored = {false};
        d.step("the two fields", () -> {
            d.check("Airbag from gap: 4 in", d.shown("airbag-min-gap") && text(d, "airbag-min-gap").equals("4"));
            d.check("up to: 18 in", d.shown("airbag-max-gap") && text(d, "airbag-max-gap").equals("18"));
            d.check("the fields are named and explained", d.sceneWords().contains("Airbag from gap") && d.sceneWords().contains("up to")
                    && d.sceneWords().contains(PlannerModel.AIRBAG_HELP));
            stored[0] = record(d) != null;
            if (!stored[0]) {
                d.check("without a plan nothing is said about airbags", !d.shown("plan-airbags") && !d.shown("plan-airbag-block"));
                d.store.startWhJob("load_plan");
            }
        }, () -> d.store.get().whJob() == null && !d.store.get().whBusy() && record(d) != null, 300_000);
        d.step("the airbags of the plan", () -> { }, () -> showing(d, expected(d, 10.16, 45.72)), 30_000);
        d.rest(1500);
        d.step("the plan as it is", () -> {
            Map<String, Object> doc = expected(d, 10.16, 45.72);
            d.check("the plan has gaps that get airbags", PlannerModel.hasAirbags(doc));
            compare(d, stored[0] ? "stored plan" : "first plan", doc);
        }, () -> true);
        pictures(d, prefix + "1-plan");

        String[] before = {null};
        d.step("Replan the load", () -> {
            before[0] = Docs.str(record(d), "id");
            d.store.startWhJob("load_plan");
        }, () -> d.store.get().whJob() == null && !d.store.get().whBusy() && Docs.map(load(d), "pending") != null
                && !Docs.str(Docs.map(load(d), "pending"), "id").equals(before[0]), 600_000);
        d.step("the airbags of the new plan", () -> press(d, "show-pending-plan"), () -> showing(d, expected(d, 10.16, 45.72)), 30_000);
        d.rest(1500);
        d.step("the new plan", () -> compare(d, "replanned", expected(d, 10.16, 45.72)), () -> true);
        pictures(d, prefix + "2-replanned");
        d.step("the list of airbags in view", () -> scrollTo(d, "plan-airbag-block"), () -> true);
        d.rest(1200);
        d.step("thinner airbags", () -> {
            d.snap(prefix + "3-list");
            type(d, "airbag-max-gap", "9");
        }, () -> showing(d, expected(d, 10.16, 22.86)), 30_000);
        d.rest(1500);
        d.step("up to 9 in per airbag", () -> {
            Map<String, Object> thin = expected(d, 10.16, 22.86);
            compare(d, "4 in, 9 in per airbag", thin);
            d.check("thinner airbags are more airbags in the same space", Docs.num(thin, "count", 0) >= Docs.num(expected(d, 10.16, 45.72), "count", 0)
                    && Math.abs(Docs.num(thin, "volume_m3", 0) - Docs.num(expected(d, 10.16, 45.72), "volume_m3", 0)) < 0.001);
            d.snap(prefix + "4-thinner");
            type(d, "airbag-max-gap", "2");
        }, () -> d.sceneWords().contains("Smaller than the first width"));
        d.step("a range that is none changes nothing", () -> {
            d.check("the field says what is wrong", d.sceneWords().contains("Smaller than the first width"));
            d.check("the airbags are those of the last range", showing(d, expected(d, 10.16, 22.86)));
            type(d, "airbag-max-gap", "18");
        }, () -> showing(d, expected(d, 10.16, 45.72)) && !d.sceneWords().contains("Smaller than the first width"), 30_000);
        d.step("metric units", () -> d.store.setUnits("cm", "kg"), () -> "cm".equals(Store.lengthUnit(d.store.get())) && showing(d, expected(d, 10.16, 45.72)));
        d.rest(1500);
        d.step("in centimetres and cubic metres", () -> {
            Map<String, Object> doc = expected(d, 10.16, 45.72);
            compare(d, "metric", doc);
            d.check("the fields follow the unit", text(d, "airbag-min-gap").equals("10.16") && text(d, "airbag-max-gap").equals("45.72"));
            d.check("the space is in cubic metres", text(d, "plan-airbags").contains(" m³"));
            d.snap(prefix + "5-metric");
            d.store.setUnits("in", "lb");
        }, () -> "in".equals(Store.lengthUnit(d.store.get())));
        d.step("Loading Mode is as it was", () -> d.store.setSection("loading"), () -> "loading".equals(d.store.get().section()));
        d.rest(1500);
        d.step("no airbags in Loading Mode", () -> {
            d.check("Loading Mode says nothing about airbags", !d.sceneWords().contains("Airbag") && !d.sceneWords().contains("airbag"));
            d.snap(prefix + "6-loading");
        }, () -> true);
    }

    /** Scroll the plan's side column so that this block is at its top. */
    private static void scrollTo(AppDriver d, String id) {
        Node block = d.find(id);
        Node panel = d.find("plan-panel");
        if (block != null && panel instanceof javafx.scene.control.ScrollPane pane && pane.getContent() != null) {
            double height = pane.getContent().getBoundsInLocal().getHeight() - pane.getViewportBounds().getHeight();
            double y = pane.getContent().sceneToLocal(block.localToScene(block.getBoundsInLocal())).getMinY();
            pane.setVvalue(height <= 0 ? 0 : Math.max(0, Math.min(1, y / height)));
        }
    }
}
