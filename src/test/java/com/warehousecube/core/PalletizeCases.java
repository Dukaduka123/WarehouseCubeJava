package com.warehousecube.core;

import com.warehousecube.engine.PackOptions;
import com.warehousecube.engine.Pallets;
import com.warehousecube.engine.Placement;
import com.warehousecube.engine.Segregation;
import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Replays the cases of {@code golden/core/palletize_*.json}: a project and a list of steps, with the
 * result of every step. Everything that differs from run to run is fixed the way the reference
 * script fixed it: the clock of the records, the ids of new plans, the clock for run times and
 * deadlines, and the time limits of the pallet builder (a thousand times longer, so that no
 * arrangement search is cut short by the clock).
 */
final class PalletizeCases {
    private PalletizeCases() {
    }

    static final double SCALE = 1000.0;

    private static long ids;
    private static long perfCalls;

    /** Fixed sources for one case. */
    static void fix(double perfStep, Object sabotage) {
        WarehouseCases.resetClock();
        ids = 0;
        perfCalls = 0;
        Palletize.ids = () -> {
            ids += 1;
            return String.format(java.util.Locale.ROOT, "%010x", ids);
        };
        Palletize.perf = () -> {
            long k = perfCalls;
            perfCalls += 1;
            return perfStep * k;
        };
        Palletize.builder = (p, items, mixed, options, timeLimit) -> {
            Pallets.Build b = Pallets.build(p, items, mixed, options, timeLimit * SCALE);
            if ("lift".equals(sabotage)) {              // the last box of every pallet hangs in the air
                for (Pallets.Unit u : b.units) {
                    List<Placement> ps = new ArrayList<>(u.placements);
                    int last = ps.size() - 1;
                    ps.set(last, ps.get(last).withZ(ps.get(last).z + 5.0));
                    u.placements = ps;
                }
            } else if ("notok".equals(sabotage)) {      // the engine's checker is said to have refused every pallet
                for (Pallets.Unit u : b.units) {
                    u.result.validation.put("ok", false);
                }
            }
            return b;
        };
    }

    static void unfix() {
        WarehouseCases.systemClock();
        Palletize.ids = Palletize::randomHex;
        Palletize.perf = Py::perfCounter;
        Palletize.builder = Pallets::build;
    }

    static Map<String, Warehouse.Action> extra() {
        Map<String, Warehouse.Action> extra = new LinkedHashMap<>(Palletize.ACTIONS);
        extra.put("x_edit", WarehouseCases::edit);
        return extra;
    }

    private static List<Object> labels(List<Map<String, Object>> pallets) {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> p : pallets) {
            out.add(p.get("label"));
        }
        return out;
    }

    /** A made-up trailer fit, from the number of pallets alone. */
    private static Map<String, Object> syntheticFit(Map<String, Object> spec, List<Map<String, Object>> chosen,
            List<Map<String, Object>> results) {
        long n = results == null ? chosen.size() : results.size();
        double sign = "more".equals(spec.get("prefer")) ? -1.0 : 1.0;
        if (Py.truthy(spec.get("empty"))) {
            return new LinkedHashMap<>();
        }
        if (Py.truthy(spec.get("nones"))) {
            return Py.dict("loaded_product_m3", null, "loaded_boxes", null, "load_length_cm", null);
        }
        if (Py.truthy(spec.get("flat"))) {
            return Py.dict("loaded_product_m3", 5.0, "loaded_boxes", 50L, "load_length_cm", 100.0 * n);
        }
        return Py.dict("loaded_product_m3", Py.round(10.0 - sign * 0.5 * n, 3), "loaded_boxes", 100 - n,
                "load_length_cm", 120.0 * n);
    }

    private static Palletize.TrailerFit fit(Object specGiven, List<Object> record, List<Object> expected) {
        if (specGiven == null) {
            return null;
        }
        Map<String, Object> spec = Py.map(specGiven);
        return (project, chosen, results) -> {
            int k = record.size();
            Map<String, Object> entry = Py.dict("results", results == null ? null : WarehouseCases.digest(results),
                    "chosen", labels(chosen));
            record.add(entry);
            Map<String, Object> exp = k < expected.size() ? Py.map(expected.get(k)) : null;
            try {
                if ("error".equals(spec.get("kind")) && k + 1 >= Py.i(spec.get("at"), 1L)) {
                    throw new Planner.PlanError((String) spec.get("message"));
                }
                if ("replay".equals(spec.get("kind"))) {
                    if (exp == null) {
                        throw new IllegalStateException("the trailer fit was asked more often than in the reference");
                    }
                    // the load planner brings the estimates up to date before it answers
                    if (!WarehouseCases.digest(project).equals(exp.get("project"))) {
                        Palletize.refresh(project);
                    }
                    if (exp.containsKey("error")) {
                        throw new Planner.PlanError((String) exp.get("error"));
                    }
                    entry.put("returns", Py.deepCopy(exp.get("returns")));
                } else {
                    Palletize.refresh(project);
                    entry.put("returns", syntheticFit(spec, chosen, results));
                }
            } catch (Planner.PlanError e) {
                entry.put("error", e.getMessage());
                throw e;
            } finally {
                entry.put("project", WarehouseCases.digest(project));
            }
            return Py.map(entry.get("returns"));
        };
    }

    private static Palletize.StackPairs pairs(Object specGiven, List<Object> record, List<Object> expected) {
        if (specGiven == null) {
            return null;
        }
        Map<String, Object> spec = Py.map(specGiven);
        return (project, pallets) -> {
            int k = record.size();
            Map<String, Object> entry = Py.dict("labels", labels(pallets), "project", WarehouseCases.digest(project));
            record.add(entry);
            List<Object> got;
            if ("replay".equals(spec.get("kind"))) {
                got = Py.list(Py.deepCopy(Py.map(expected.get(k)).get("returns")));
            } else {
                got = Py.listOf(Py.deepCopy(Py.truthy(spec.get("pairs")) ? spec.get("pairs") : new ArrayList<>()),
                        Py.deepCopy(Py.truthy(spec.get("blocked")) ? spec.get("blocked") : new ArrayList<>()));
            }
            entry.put("returns", got);
            return new Palletize.Stacking(Py.maps(got.get(0)), Py.maps(got.get(1)));
        };
    }

    /** {@code {"ref": [step, key, ...]}} stands for a part of the result of an earlier step. */
    private static Object resolve(Object v, List<Object> results) {
        if (v instanceof Map<?, ?> m && m.size() == 1 && m.containsKey("ref")) {
            List<Object> path = Py.list(m.get("ref"));
            Object target = results.get(((Number) path.get(0)).intValue());
            for (Object k : path.subList(1, path.size())) {
                if (target instanceof Map<?, ?> t) {
                    if (!t.containsKey(k)) {
                        throw new IllegalStateException("nothing at " + k);
                    }
                    target = t.get(k);
                } else {
                    target = Py.list(target).get(((Number) k).intValue());
                }
            }
            return Py.deepCopy(target);
        }
        return Py.deepCopy(v);
    }

    private static Map<String, Object> baseOf(Map<String, Object> project, Object spec) {
        if (spec == null) {
            return Warehouse.baseOf(project, new LinkedHashMap<>());
        }
        Map<String, Object> s = Py.map(spec);
        if (s.containsKey("of")) {
            return Warehouse.baseOf(project, Warehouse.find(project, s.get("of")));
        }
        return s;
    }

    private static List<Map<String, Object>> chosenOf(Map<String, Object> project, Object labels) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object x : Py.list(labels)) {
            out.add(Warehouse.find(project, x));
        }
        return out;
    }

    private static Double number(Object v) {
        return v == null ? null : ((Number) v).doubleValue();
    }

    private static Object call(Map<String, Object> project, Map<String, Object> step, List<Object> results) {
        Map<String, Object> a = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : step.entrySet()) {
            a.put(e.getKey(), resolve(e.getValue(), results));
        }
        String fn = (String) a.get("fn");
        List<Map<String, Object>> boxes = Py.maps(a.get("boxes"));
        switch (fn) {
            case "widest_gap": {
                List<double[]> spans = new ArrayList<>();
                for (Object s : Py.list(a.get("spans"))) {
                    spans.add(new double[] {number(Py.list(s).get(0)), number(Py.list(s).get(1))});
                }
                return Palletize.widestGap(spans, number(a.get("lo")), number(a.get("hi")));
            }
            case "top_coverage":
                return Palletize.topCoverage(boxes, baseOf(project, a.get("base")));
            case "bears_evenly":
                return Palletize.bearsEvenly(boxes, baseOf(project, a.get("base")));
            case "spread_top": {
                List<Map<String, Object>> out = Palletize.spreadTop(boxes, baseOf(project, a.get("base")), number(a.get("need")));
                return Py.dict("same", out == boxes, "boxes", out);
            }
            case "measure":
                return Palletize.measure(project, baseOf(project, a.get("base")), boxes);
            case "build_steps":
                return Palletize.buildSteps(project, baseOf(project, a.get("base")), boxes);
            case "derived_capacity": {
                Palletize.Capacity c = Palletize.derivedCapacity(project, baseOf(project, a.get("base")), boxes,
                        number(a.get("need")));
                return Py.listOf(c.kg(), c.why());
            }
            case "recheck":
                return new ArrayList<Object>(Palletize.recheck(project, baseOf(project, a.get("base")),
                        Py.map(a.get("arrangement")), Py.map(a.get("contents"))));
            case "validation":
                return Palletize.validation(project, baseOf(project, a.get("base")), Py.map(a.get("arrangement")),
                        Py.map(a.get("contents")));
            case "carrying_lines":
                return WarehouseCases.sortedList(Palletize.carryingLines(boxes));
            case "restrictions":
                return Palletize.restrictions(project, Py.map(a.get("contents")));
            case "arrange": {
                Palletize.Arranged got = Palletize.arrange(project, baseOf(project, a.get("base")), Py.map(a.get("contents")),
                        number(a.get("max_height")), a.containsKey("time_limit") ? number(a.get("time_limit")) : 0.5);
                return Py.dict("pallets", got.pallets(), "left", got.left());
            }
            case "lowest":
                return Palletize.lowest(project, baseOf(project, a.get("base")), Py.map(a.get("contents")),
                        Py.map(a.get("start")), ((Number) a.get("rounds")).intValue(), number(a.get("time_limit")));
            case "packaging": {
                Pallets.Packaging p = Palletize.packaging(baseOf(project, a.get("base")), number(a.get("max_height")),
                        a.containsKey("name") ? (String) a.get("name") : "Pallet");
                return Py.dict("name", p.name(), "kind", p.kind(), "length", p.length(), "width", p.width(),
                        "height", p.height(), "tare", p.tare(), "max_height", p.maxHeight(), "max_gross", p.maxGross(),
                        "overhang", p.overhang(), "pattern", p.pattern(), "inner", p.inner());
            }
            case "engine_options": {
                PackOptions o = Palletize.engineOptions(project);
                List<Object> rules = new ArrayList<>();
                for (Segregation s : o.segregation) {
                    rules.add(Py.listOf(s.a(), s.b(), s.kind(), s.distance()));
                }
                return Py.dict("segregation", rules, "keep_groups", o.keepGroups, "mode", o.mode, "min_support", o.minSupport);
            }
            case "group_of": {
                Palletize.Group g = Palletize.groupOf(project, Warehouse.linesById(project).get(a.get("line_id")));
                return Py.listOf(g.destination(), g.order());
            }
            case "eligible":
                return Palletize.eligible(project, Warehouse.find(project, a.get("label")));
            case "stack_capacity": {
                Map<String, Object> p = Warehouse.find(project, a.get("label"));
                return Palletize.stackCapacity(project, p, Py.truthy(a.get("with_view")) ? Warehouse.view(project, p) : null);
            }
            case "optimize_pallet":
                return Palletize.optimizePallet(project, a.get("label"));
            case "label_results": {
                List<Map<String, Object>> rs = Py.maps(a.get("results"));
                Palletize.labelResults(project, chosenOf(project, a.get("labels")), rs);
                return rs;
            }
            case "transfers":
                return Palletize.transfers(project, chosenOf(project, a.get("labels")), Py.maps(a.get("results")));
            case "conserved":
                return Palletize.conserved(chosenOf(project, a.get("labels")), Py.maps(a.get("results")));
            case "merge_whole":
                return Palletize.mergeWhole(project, baseOf(project, a.get("base")), chosenOf(project, a.get("labels")),
                        number(a.get("deadline")));
            case "unchanged_since":
                return Palletize.unchangedSince(project,
                        Py.maps(project.get("consolidations")).get(((Number) a.get("plan")).intValue()));
            default:
                throw new IllegalArgumentException("unknown call " + fn);
        }
    }

    static List<Object> inspect(Map<String, Object> project) {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            Map<String, Object> v = Warehouse.view(project, p);
            out.add(Py.dict("label", p.get("label"), "view", v, "capacity", Palletize.stackCapacity(project, p, v),
                    "eligible", Palletize.eligible(project, p)));
        }
        return out;
    }

    /** Runs a case and compares every step with the reference; returns what differed (nothing when all is well). */
    @SuppressWarnings("unchecked")
    static String run(Map<String, Object> c) {
        Object perfStep = c.get("perf_step");
        fix(perfStep == null ? 0.0 : ((Number) perfStep).doubleValue(), c.get("sabotage"));
        try {
            Object raw = c.containsKey("source")
                    ? Golden.loadMap("io/storage/projects/" + c.get("source")).get("project") : c.get("project");
            Map<String, Object>[] project = new Map[] {
                Py.truthy(c.get("prepare")) ? Warehouse.prepare(Py.copyMap(raw)) : Py.copyMap(raw)};
            List<Map<String, Object>> steps = Py.maps(c.get("steps"));
            List<Object> expected = Py.list(c.get("results"));
            boolean brief = Py.truthy(c.get("brief"));
            for (int i = 0; i < steps.size(); i++) {
                Map<String, Object> step = steps.get(i);
                Map<String, Object> exp = Py.map(expected.get(i));
                String op = (String) step.get("op");
                Map<String, Object> res;
                switch (op) {
                    case "refresh": {
                        Set<String> labels = null;
                        if (step.get("labels") != null) {
                            labels = new HashSet<>();
                            for (Object x : Py.list(step.get("labels"))) {
                                labels.add((String) x);
                            }
                        }
                        Set<String> wanted = labels;
                        res = WarehouseCases.outcome(() -> Py.dict("done", Palletize.refresh(project[0], wanted),
                                "pallets", project[0].get("pallets")));
                        if (brief && res.containsKey("ok")) {
                            // the pallets of the big samples are compared by fingerprint, the estimates in full
                            Set<Object> keys = new HashSet<>(Py.list(steps.get(1).get("labels")));
                            Map<String, Object> ok = Py.map(res.get("ok"));
                            List<Object> estimates = new ArrayList<>();
                            for (Map<String, Object> p : Py.maps(ok.get("pallets"))) {
                                if (keys.contains(Warehouse.keyOf(p.get("label")))) {
                                    estimates.add(p.get("estimate"));
                                }
                            }
                            res = Py.dict("ok", Py.dict("done", ok.get("done"), "digest", WarehouseCases.digest(ok.get("pallets")),
                                    "estimates", estimates));
                        }
                        break;
                    }
                    case "inspect":
                        res = WarehouseCases.outcome(() -> inspect(project[0]));
                        break;
                    case "apply": {
                        res = WarehouseCases.outcome(() -> WarehouseCases.resultDoc(
                                Warehouse.apply(project[0], Py.copyMap(step.get("action")), extra())));
                        if (res.containsKey("ok")) {
                            Map<String, Object> ok = Py.map(res.get("ok"));
                            project[0] = Py.map(ok.get("project"));
                            if (Py.truthy(step.get("brief"))) {
                                res = Py.dict("ok", Py.dict("digest", WarehouseCases.digest(project[0]), "message", ok.get("message")));
                            }
                        }
                        break;
                    }
                    case "edit":
                        res = WarehouseCases.outcome(() -> WarehouseCases.edit(project[0], step));
                        break;
                    case "call":
                        res = WarehouseCases.outcome(() -> call(project[0], step, expected));
                        break;
                    case "consolidate": {
                        List<Object> events = new ArrayList<>();
                        List<Object> fits = new ArrayList<>();
                        List<Object> pairCalls = new ArrayList<>();
                        Planner.Progress progress = Py.truthy(step.get("progress"))
                                ? ev -> events.add(new LinkedHashMap<>(ev)) : null;
                        res = WarehouseCases.outcome(() -> Palletize.consolidate(project[0], Py.copyMap(step.get("request")),
                                progress, fit(step.get("fit"), fits, Py.list(exp.get("fit_calls"))),
                                pairs(step.get("pairs"), pairCalls, Py.list(exp.get("pair_calls")))));
                        if (res.containsKey("ok") && Py.truthy(step.get("store"))) {
                            List<Object> kept = new ArrayList<>();
                            for (Map<String, Object> x : Py.maps(project[0].get("consolidations"))) {
                                if (!"proposed".equals(x.get("status"))) {
                                    kept.add(x);
                                }
                            }
                            kept.add(res.get("ok"));
                            project[0].put("consolidations", kept);
                        }
                        res.put("events", events);
                        res.put("fit_calls", fits);
                        res.put("pair_calls", pairCalls);
                        res.put("project", WarehouseCases.digest(project[0]));
                        break;
                    }
                    default:
                        throw new IllegalArgumentException("unknown step " + op);
                }
                try {
                    WarehouseCases.assertOutcome("step " + i + " (" + op
                            + (step.containsKey("fn") ? " " + step.get("fn") : "") + ")", exp, res);
                } catch (AssertionError e) {
                    return c.get("name") + ": " + e.getMessage();
                }
            }
            return null;
        } finally {
            unfix();
        }
    }
}
