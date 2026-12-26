package com.warehousecube.app;

import com.warehousecube.core.Airbags;
import com.warehousecube.io.Storage;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.lib.Docs;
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
 * the line about gaps that are too wide, the sentence under the list, the two fields and the
 * legend of the trailer view. Then another range is typed into the fields and the unit is
 * changed, and everything is checked again. Writes a picture of every stage and the words on it.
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
        System.out.println(stage + ": " + bags.size() + " airbags, " + PlannerModel.airbagVolume(Docs.num(doc, "volume_m3"), unit) + " ("
                + doc.get("volume_m3") + " m3), " + Docs.list(doc, "too_wide").size() + " gaps too wide (" + doc.get("too_wide_volume_m3") + " m3), range "
                + doc.get("options"));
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
        if (!bags.isEmpty()) {
            System.out.println(stage + ": first row \"" + list.substring(0, Math.min(list.length(), 140)) + "\"");
        }
        String tooWide = PlannerModel.airbagTooWide(doc, unit);
        d.check(stage + ": the line about gaps that are too wide", tooWide == null ? !d.shown("plan-airbags-too-wide") : text(d, "plan-airbags-too-wide").equals(tooWide));
        if (tooWide != null) {
            System.out.println(stage + ": " + tooWide);
        }
        d.check(stage + ": the sentence under the list", text(d, "plan-airbag-note").equals(PlannerModel.AIRBAG_NOTE));
        d.check(stage + ": the legend names the airbags when there are any", text(d, "status-legend").contains("Airbag") == !bags.isEmpty());
    }

    private static void type(AppDriver d, String id, String text) {
        TextInputControl field = (TextInputControl) d.find(id);
        field.requestFocus();
        field.setText(text);
    }

    private static void script(AppDriver d, String prefix, String theme) {
        d.step("the application started and opened the project", () -> { },
                () -> d.store.get().boot() != null && d.store.get().busy() == null && d.store.get().path() != null);
        d.step("theme", () -> d.store.setTheme(theme), () -> theme.equals(d.store.get().resolvedTheme()));
        d.step("imperial units", () -> d.store.setUnits("in", "lb"), () -> "in".equals(Store.lengthUnit(d.store.get())));
        d.step("pallet figures", () -> { }, () -> !d.store.get().whBusy());
        d.step("the Load Planner", () -> d.store.setSection("planner"), () -> d.shown("section-planner-page") && d.shown("plan-load"));
        d.rest(800);
        d.step("the two fields", () -> {
            d.check("Airbag from gap: 4 in", d.shown("airbag-min-gap") && text(d, "airbag-min-gap").equals("4"));
            d.check("up to: 18 in", d.shown("airbag-max-gap") && text(d, "airbag-max-gap").equals("18"));
            d.check("the fields are named", d.sceneWords().contains("Airbag from gap") && d.sceneWords().contains("up to"));
            if (record(d) == null) {
                d.check("without a plan nothing is said about airbags", !d.shown("plan-airbags") && !d.shown("plan-airbag-block"));
                d.store.startWhJob("load_plan");
            }
        }, () -> d.store.get().whJob() == null && !d.store.get().whBusy() && record(d) != null, 300_000);
        d.step("the airbags of the plan", () -> { }, () -> showing(d, expected(d, 10.16, 45.72)), 30_000);
        d.rest(2500);
        d.step("the plan as it is", () -> {
            Map<String, Object> doc = expected(d, 10.16, 45.72);
            d.check("the plan has gaps (airbags or gaps too wide)", PlannerModel.hasAirbags(doc));
            compare(d, "4 to 18 in", doc);
            d.snap(prefix + "1-planner");
            if (d.find("view-top") instanceof javafx.scene.control.ButtonBase top) {
                top.fire();
            }
        }, () -> true);
        d.rest(1500);
        d.step("from above", () -> {
            d.snap(prefix + "1-planner-top");
            if (d.find("view-iso") instanceof javafx.scene.control.ButtonBase iso) {
                iso.fire();
            }
        }, () -> true);
        d.step("the list of airbags in view", () -> scrollTo(d, "plan-airbag-block"), () -> true);
        d.rest(1200);
        d.step("a wider range", () -> {
            d.snap(prefix + "2-list");
            type(d, "airbag-max-gap", "30");
        }, () -> showing(d, expected(d, 10.16, 76.2)), 30_000);
        d.rest(1500);
        d.step("up to 30 in", () -> {
            compare(d, "4 to 30 in", expected(d, 10.16, 76.2));
            d.snap(prefix + "3-wider");
            type(d, "airbag-max-gap", "2");
        }, () -> d.sceneWords().contains("Smaller than the first width"));
        d.step("a range that is none changes nothing", () -> {
            d.check("the field says what is wrong", d.sceneWords().contains("Smaller than the first width"));
            d.check("the airbags are those of the last range", showing(d, expected(d, 10.16, 76.2)));
            type(d, "airbag-max-gap", "18");
        }, () -> showing(d, expected(d, 10.16, 45.72)) && !d.sceneWords().contains("Smaller than the first width"), 30_000);
        d.step("metric units", () -> d.store.setUnits("cm", "kg"), () -> "cm".equals(Store.lengthUnit(d.store.get())) && showing(d, expected(d, 10.16, 45.72)));
        d.rest(1500);
        d.step("in centimetres and cubic metres", () -> {
            Map<String, Object> doc = expected(d, 10.16, 45.72);
            compare(d, "metric", doc);
            d.check("the fields follow the unit", text(d, "airbag-min-gap").equals("10.16") && text(d, "airbag-max-gap").equals("45.72"));
            d.check("the space is in cubic metres", !PlannerModel.hasAirbags(doc) || text(d, "plan-airbags").contains(" m³"));
            d.snap(prefix + "4-metric");
            d.store.setUnits("in", "lb");
        }, () -> "in".equals(Store.lengthUnit(d.store.get())));
        d.step("Loading Mode is as it was", () -> d.store.setSection("loading"), () -> "loading".equals(d.store.get().section()));
        d.rest(1500);
        d.step("no airbags in Loading Mode", () -> {
            d.check("Loading Mode says nothing about airbags", !d.sceneWords().contains("Airbag"));
            d.snap(prefix + "5-loading");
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
