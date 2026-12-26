package com.warehousecube.app;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.AppState;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Opens a project file in the complete application and walks through every section, writing a
 * picture of each and the words on it: the Truck section (and a Quick plan when the project has
 * none, with its loading instructions), Freight, Pallets with one pallet opened, the Load Planner
 * (a plan is made when there is none; a pending plan is approved), Loading Mode with the first
 * move confirmed, Results, and Consolidation with a proposal of the project's own strategy.
 *
 * <pre>
 * AppTour --out DIR [--name tc1] [--theme light|dark] file.warehousecube
 * </pre>
 *
 * The environment variable {@code WAREHOUSECUBE_DATA_DIR} must name a scratch folder. Nothing is
 * saved: the project file is only read.
 */
public final class AppTour {
    private AppTour() {
    }

    public static void main(String[] args) {
        String out = "target-integration/tour";
        String name = "tour";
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
        AppDriver d = new AppDriver(Path.of(out));
        String prefix = name + "-" + theme + "-";
        String fTheme = theme;
        String fProject = project;
        d.run(project, driver -> script(driver, prefix, fTheme, fProject != null));
        System.out.println(d.failures == 0 ? "TOUR COMPLETE" : d.failures + " STEP(S) FAILED");
        System.exit(d.failures == 0 ? 0 : 1);
    }

    private static void script(AppDriver d, String prefix, String theme, boolean hasProject) {
        d.step("the application started and opened the project", () -> { },
                () -> d.store.get().boot() != null && d.store.get().busy() == null && (!hasProject || d.store.get().path() != null));
        d.step("theme", () -> d.store.setTheme(theme), () -> theme.equals(d.store.get().resolvedTheme()));
        d.step("pallet figures", () -> { }, () -> !d.store.get().whBusy());
        d.rest(1500);
        d.step("Truck", () -> {
            AppState s = d.store.get();
            Map<String, Object> p = s.project();
            System.out.println("opened: " + Docs.str(p, "name") + " | lines " + Docs.maps(p, "lines").size() + ", pallets " + Docs.maps(p, "pallets").size()
                    + ", plans " + Docs.maps(p, "plans").size() + ", consolidations " + Docs.maps(p, "consolidations").size()
                    + " | pending plan " + (Docs.map(Docs.map(p, "load"), "pending") != null) + ", approved plan " + (Docs.map(Docs.map(p, "load"), "plan") != null));
            d.snap(prefix + "1-truck");
        }, () -> true);
        d.step("a Quick plan", () -> {
            if (Docs.maps(d.store.get().project(), "plans").isEmpty()) {
                d.store.setSettings(Docs.of("mode", "quick"));
                d.store.optimize();
            }
        }, () -> d.store.get().job() == null && (!Docs.maps(d.store.get().project(), "plans").isEmpty() || d.store.get().jobError() != null), 300_000);
        d.rest(2500);
        d.step("Truck with the plan", () -> {
            System.out.println("box plan: " + d.store.get().jobMessage() + " | error " + d.store.get().jobError());
            d.snap(prefix + "1-truck-plan");
            d.store.setMode("instructions");
        }, () -> "instructions".equals(d.store.get().mode()) || Docs.maps(d.store.get().project(), "plans").isEmpty());
        d.rest(1500);
        d.step("loading instructions", () -> {
            d.snap(prefix + "1-truck-instructions");
            d.store.setMode("view");
            d.store.setSection("freight");
        }, () -> d.shown("section-freight-page") || d.sceneWords().contains("Freight"));
        d.rest(1200);
        d.step("Freight", () -> {
            d.snap(prefix + "2-freight");
            d.store.setSection("pallets");
        }, () -> "pallets".equals(d.store.get().section()));
        d.rest(1500);
        d.step("Pallets", () -> {
            d.snap(prefix + "3-pallets");
            List<Map<String, Object>> pallets = Docs.maps(d.store.get().project(), "pallets");
            if (!pallets.isEmpty()) {
                d.store.selectPallet(Docs.str(pallets.get(0), "label"));
            }
        }, () -> true);
        d.rest(2000);
        d.step("one pallet", () -> {
            d.snap(prefix + "3-pallet-detail");
            d.store.selectPallet(null);
            d.store.setSection("planner");
        }, () -> "planner".equals(d.store.get().section()));
        d.rest(2000);
        d.step("Load Planner", () -> {
            d.snap(prefix + "5-planner");
            Map<String, Object> load = Docs.map(d.store.get().project(), "load");
            if (Docs.map(load, "pending") == null && Docs.map(load, "plan") == null && !Docs.maps(d.store.get().project(), "pallets").isEmpty()) {
                d.store.startWhJob("load_plan");
            }
        }, () -> d.store.get().whJob() == null && !d.store.get().whBusy(), 300_000);
        d.rest(2500);
        d.step("Load Planner with a plan", () -> {
            System.out.println("pallet figures error: " + d.store.get().whError());
            d.snap(prefix + "5-planner-plan");
            if (Docs.map(Docs.map(d.store.get().project(), "load"), "pending") != null) {
                d.store.whAct(Docs.of("type", "load_decide", "decision", "approve"));
            }
        }, () -> !d.store.get().whBusy() && Docs.map(Docs.map(d.store.get().project(), "load"), "pending") == null);
        d.rest(2500);
        d.step("the approved plan", () -> {
            d.snap(prefix + "5-planner-approved");
            d.store.setSection("loading");
        }, () -> "loading".equals(d.store.get().section()));
        d.rest(2500);
        d.step("Loading Mode", () -> {
            d.snap(prefix + "6-loading");
            Map<String, Object> plan = Docs.map(Docs.map(d.store.get().project(), "load"), "plan");
            if (plan != null) {
                Map<String, Object> first = null;
                for (Map<String, Object> u : Docs.maps(plan, "units")) {
                    if (Boolean.TRUE.equals(u.get("placed")) && !Boolean.TRUE.equals(u.get("loose")) && u.get("step") != null
                            && (first == null || Docs.num(u, "step", 0) < Docs.num(first, "step", 0))) {
                        first = u;
                    }
                }
                if (first != null) {
                    d.store.whAct(Docs.of("type", "confirm_load", "label", Docs.str(first, "label")));
                }
            }
        }, () -> !d.store.get().whBusy());
        d.rest(2500);
        d.step("Loading Mode after the first confirmation", () -> {
            d.snap(prefix + "6-loading-confirmed");
            d.store.setSection("results");
        }, () -> "results".equals(d.store.get().section()));
        d.rest(1500);
        d.step("Results", () -> {
            d.snap(prefix + "7-results");
            d.store.setSection("consolidation");
        }, () -> "consolidation".equals(d.store.get().section()));
        d.rest(1500);
        d.step("Consolidation", () -> {
            d.snap(prefix + "4-consolidation");
            Map<String, Object> p = d.store.get().project();
            if (Docs.maps(p, "consolidations").isEmpty() && !Docs.maps(p, "pallets").isEmpty()) {
                d.store.startWhJob("consolidate", Docs.of("all", true, "strategy", Docs.str(Docs.map(p, "pallet_settings"), "strategy", "balanced")));
            }
        }, () -> d.store.get().whJob() == null && !d.store.get().whBusy(), 300_000);
        d.rest(2500);
        d.step("Consolidation with a proposal", () -> d.snap(prefix + "4-consolidation-proposal"), () -> true);
    }
}
