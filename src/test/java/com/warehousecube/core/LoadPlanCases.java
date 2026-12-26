package com.warehousecube.core;

import com.warehousecube.engine.PackOptions;
import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Replays the cases of {@code golden/core/loadplan_*.json}: a project and a list of steps, with the
 * result of every step. Everything that differs from run to run is fixed the way the reference
 * script fixed it: the clock of the records, the ids of new plans, the clocks for run times, the
 * forecasts remembered between calls (forgotten at the start of every case), and the time limits
 * of the search for floor positions and of the pallet builder (a thousand times longer, so that no
 * search is cut short by the clock).
 *
 * <p>Large documents are compared the way the script recorded them: bulky parts as SHA-1
 * fingerprints, and always with the fingerprint of the whole document.
 */
final class LoadPlanCases {
    private LoadPlanCases() {
    }

    static final double SCALE = 1000.0;

    private static final Set<String> BULK = Set.of("boxes", "steps", "placements", "lines", "snapshot", "positions",
            "estimate", "proposal");
    private static final List<String> TINY_UNIT = List.of("label", "kind", "group", "placed", "step", "tier", "on", "under",
            "stack", "built", "reason", "x", "y", "z", "l", "w", "h");

    private static long ids;
    private static long perfCalls;
    /** Searches for floor positions that did not run all their strategies: there must be none. */
    static long cut;

    /** Fixed sources for one case. */
    static void fix(double perfStep) {
        PalletizeCases.fix(perfStep, null);
        ids = 0;
        perfCalls = 0;
        LoadPlan.FORECASTS.clear();
        LoadPlan.ids = () -> {
            ids += 1;
            return String.format(java.util.Locale.ROOT, "%010x", ids);
        };
        LoadPlan.perf = () -> {
            long k = perfCalls;
            perfCalls += 1;
            return perfStep * k;
        };
        LoadPlan.planner = (truck, lines, settings, progress, keepRows) -> {
            Map<String, Object> longer = new LinkedHashMap<>(settings);
            longer.put("time_limit_s", ((Number) settings.get("time_limit_s")).doubleValue() * SCALE);
            Map<String, Object> draft = LoadPlan.planTruck(truck, lines, longer, progress, keepRows);
            Map<String, Object> summary = Py.map(draft.get("summary"));
            if (!Values.eq(summary.get("variants_run"), summary.get("variants_total"))) {
                cut += 1;
            }
            return draft;
        };
    }

    static void unfix() {
        PalletizeCases.unfix();
        LoadPlan.FORECASTS.clear();
        LoadPlan.ids = LoadPlan::randomHex;
        LoadPlan.perf = Py::perfCounter;
        LoadPlan.planner = LoadPlan::planTruck;
    }

    static Map<String, Warehouse.Action> extra() {
        Map<String, Warehouse.Action> extra = new LinkedHashMap<>(Palletize.ACTIONS);
        extra.putAll(LoadPlan.ACTIONS);
        extra.put("x_edit", LoadPlanCases::edit);
        return extra;
    }

    // ------------------------------------------------------------------------------ views
    /** The document with its bulky parts replaced by fingerprints. */
    static Object shrink(Object doc) {
        if (doc instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                Object v = e.getValue();
                boolean bulky = BULK.contains(e.getKey())
                        && (v instanceof Map<?, ?> vm && !vm.isEmpty() || v instanceof List<?> vl && !vl.isEmpty());
                if (bulky) {
                    long n = v instanceof Map<?, ?> vm ? vm.size() : ((List<?>) v).size();
                    out.put((String) e.getKey(), Py.dict("#", WarehouseCases.digest(v), "n", n));
                } else {
                    out.put((String) e.getKey(), shrink(v));
                }
            }
            return out;
        }
        if (doc instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object v : l) {
                out.add(shrink(v));
            }
            return out;
        }
        return doc;
    }

    /** The figures of a plan record, and the fingerprint of all of it. */
    static Map<String, Object> tiny(Map<String, Object> record) {
        Map<String, Object> plan = Py.map(record.get("plan"));
        List<Object> warnings = Py.list(plan.get("warnings"));
        List<Object> units = new ArrayList<>();
        for (Map<String, Object> u : Py.maps(record.get("units"))) {
            List<Object> row = new ArrayList<>();
            for (String k : TINY_UNIT) {
                row.add(u.get(k));
            }
            units.add(row);
        }
        return Py.dict("digest", WarehouseCases.digest(record), "id", need(record, "id"), "statement", need(record, "statement"),
                "metrics", need(record, "metrics"), "notes", need(record, "notes"), "diff", need(record, "diff"),
                "excluded", need(record, "excluded"), "unverified", need(record, "unverified"), "valid", need(plan, "valid"),
                "version", record.get("version"),
                "warnings", new ArrayList<>(warnings.subList(0, Math.min(30, warnings.size()))), "units", units);
    }

    private static Object need(Map<String, Object> m, String key) {
        if (!m.containsKey(key)) {
            throw new IllegalStateException("no " + key);
        }
        return m.get(key);
    }

    static Object viewOf(Object doc, String view) {
        if (doc == null) {
            return null;
        }
        return switch (view) {
            case "full" -> doc;
            case "slim" -> Py.dict("digest", WarehouseCases.digest(doc), "doc", shrink(doc));
            case "tiny" -> tiny(Py.map(doc));
            default -> throw new IllegalArgumentException(view);
        };
    }

    private static List<Object> tail(Object list, int n) {
        List<Object> all = Py.list(list);
        return new ArrayList<>(all.subList(Math.max(0, all.size() - n), all.size()));
    }

    static Map<String, Object> state(Map<String, Object> project, String view) {
        Map<String, Object> load = Py.map(project.get("load"));
        if ("light".equals(view)) {
            return Py.dict("digest", WarehouseCases.digest(project), "events", tail(load.get("events"), 2));
        }
        List<Object> pallets = new ArrayList<>();
        for (Map<String, Object> p : Py.maps(project.get("pallets"))) {
            pallets.add(Py.listOf(p.get("label"), p.get("packing_status"), p.get("loaded"), p.get("stacked_on"),
                    p.get("exception")));
        }
        List<Object> consolidations = new ArrayList<>();
        for (Map<String, Object> c : Py.maps(project.get("consolidations"))) {
            consolidations.add(Py.listOf(c.get("id"), c.get("status"), c.get("kind")));
        }
        return Py.dict("digest", WarehouseCases.digest(project),
                "load", Py.dict("mode", load.get("mode"), "reserve", load.get("reserve"),
                        "plan", viewOf(load.get("plan"), "tiny"), "pending", viewOf(load.get("pending"), "tiny"),
                        "versions", shrink(load.get("versions")), "events", tail(load.get("events"), 12)),
                "pallets", pallets, "consolidations", consolidations);
    }

    // ------------------------------------------------------------------------------ edits
    private static int index(List<Object> list, Object k) {
        int i = ((Number) k).intValue();
        return i < 0 ? list.size() + i : i;
    }

    private static Object at(Object target, Object k) {
        if (target instanceof Map<?, ?> m) {
            if (!m.containsKey(k)) {
                throw new IllegalStateException("nothing at " + k);
            }
            return m.get(k);
        }
        List<Object> list = Py.list(target);
        return list.get(index(list, k));
    }

    private static void put(Object target, Object k, Object value) {
        if (target instanceof Map<?, ?>) {
            Py.map(target).put((String) k, value);
        } else {
            List<Object> list = Py.list(target);
            list.set(index(list, k), value);
        }
    }

    /** A test action: writes straight into the project, to reach states the real actions refuse. */
    static String edit(Map<String, Object> project, Map<String, Object> a) {
        if (Py.truthy(a.get("ops"))) {
            for (Object o : Py.list(a.get("ops"))) {
                List<Object> op = Py.list(o);
                List<Object> path = Py.list(op.get(1));
                Object target = project;
                for (Object k : path.subList(0, path.size() - 1)) {
                    target = at(target, k);
                }
                Object last = path.get(path.size() - 1);
                switch ((String) op.get(0)) {
                    case "set" -> put(target, last, Py.deepCopy(op.get(2)));
                    case "del" -> {
                        if (target instanceof Map<?, ?> m) {
                            if (!m.containsKey(last)) {
                                throw new IllegalStateException("nothing at " + last);
                            }
                            m.remove(last);
                        } else {
                            List<Object> list = Py.list(target);
                            list.remove(index(list, last));
                        }
                    }
                    case "append" -> Py.list(at(target, last)).add(Py.deepCopy(op.get(2)));
                    case "copy" -> {
                        Object source = project;
                        for (Object k : Py.list(op.get(2))) {
                            source = at(source, k);
                        }
                        put(target, last, Py.deepCopy(source));
                    }
                    case "add" -> put(target, last, Values.add(at(target, last), op.get(2)));
                    default -> throw new IllegalStateException("unknown edit " + op.get(0));
                }
            }
        }
        return Py.truthy(a.get("message")) ? (String) a.get("message") : "Edited.";
    }

    // ------------------------------------------------------------------------------ calls
    /** A loading unit for the direct cases: a pallet of the project with changes, or a written-out one. */
    private static Map<String, Object> unitOf(Map<String, Object> project, Object given) {
        Map<String, Object> spec = Py.map(given);
        if (spec.containsKey("raw")) {
            return Py.copyMap(spec.get("raw"));
        }
        Palletize.refresh(project);
        Map<String, Object> pallet = Warehouse.find(project, spec.get("label"));
        String kind = spec.containsKey("kind") ? (String) spec.get("kind") : "ready";
        Map<String, Object> unit = new LinkedHashMap<>(LoadPlan.unit(project, pallet, Warehouse.view(project, pallet), kind));
        if (Py.truthy(spec.get("ch"))) {
            unit.putAll(Py.copyMap(spec.get("ch")));
        }
        return unit;
    }

    private static Map<String, Object> truckOf(Map<String, Object> project, Object spec) {
        if ("active".equals(spec)) {
            return LoadPlan.activeTruck(project);
        }
        return spec == null ? null : Py.copyMap(spec);
    }

    private static List<Map<String, Object>> pallets(Map<String, Object> project, Object labels) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object x : Py.list(labels)) {
            out.add(Warehouse.find(project, x));
        }
        return out;
    }

    private static Double number(Object v) {
        return v == null ? null : ((Number) v).doubleValue();
    }

    private static Object call(Map<String, Object> project, Map<String, Object> step) {
        Map<String, Object> a = Py.copyMap(step);
        String fn = (String) a.get("fn");
        switch (fn) {
            case "usable_height":
                return LoadPlan.usableHeight(Py.map(a.get("truck")));
            case "plan_settings":
                return LoadPlan.planSettings(project, number(a.get("seconds")));
            case "stands_on":
                return LoadPlan.standsOn(project, Warehouse.find(project, a.get("label")));
            case "unit": {
                Palletize.refresh(project);
                Map<String, Object> pallet = Warehouse.find(project, a.get("label"));
                return shrink(LoadPlan.unit(project, pallet, Warehouse.view(project, pallet), (String) a.get("kind")));
            }
            case "pair_check": {
                PackOptions opts = Planner.packOptions(Py.map(project.get("settings")));
                Map<String, Object> truck = truckOf(project, a.get("truck"));
                Map<String, Object> lower = unitOf(project, a.get("lower"));
                Map<String, Object> upper = unitOf(project, a.get("upper"));
                return LoadPlan.pairCheck(project, truck, lower, upper, opts, Py.truthy(a.get("forecast_all")));
            }
            case "match": {
                PackOptions opts = Planner.packOptions(Py.map(project.get("settings")));
                List<Map<String, Object>> units = new ArrayList<>();
                for (Object u : Py.list(a.get("units"))) {
                    units.add(unitOf(project, u));
                }
                LoadPlan.Matched got = LoadPlan.match(project, truckOf(project, a.get("truck")), units, opts,
                        Py.truthy(a.get("forecast_all")));
                List<Object> pairs = new ArrayList<>();
                for (Map<String, Object> x : got.pairs()) {
                    pairs.add(Py.dict("lower", Py.map(x.get("lower")).get("label"), "upper", Py.map(x.get("upper")).get("label"),
                            "status", x.get("status"), "reasons", x.get("reasons"), "spin", x.get("spin")));
                }
                return Py.dict("pairs", pairs, "unverified", got.unverified());
            }
            case "layout":
            case "best_layout": {
                PackOptions opts = Planner.packOptions(Py.map(project.get("settings")));
                Map<String, Object> truck = LoadPlan.activeTruck(project);
                List<Map<String, Object>> units = new ArrayList<>();
                for (Object u : Py.list(a.get("units"))) {
                    units.add(unitOf(project, u));
                }
                double seconds = ((Number) a.get("seconds")).doubleValue();
                if (fn.equals("layout")) {
                    List<Map<String, Object>> all = LoadPlan.match(project, truck, units, opts).pairs();
                    List<Map<String, Object>> pairs = new ArrayList<>(
                            all.subList(0, Math.min(all.size(), ((Number) a.get("pairs")).intValue())));
                    LoadPlan.Layout r = LoadPlan.layout(project, truck, new ArrayList<>(), units, pairs, seconds, null,
                            (String) a.get("label"));
                    return Py.dict("digest", WarehouseCases.digest(r.plan), "plan", shrink(r.plan), "info", r.info,
                            "units", labels(r.units), "pairs", (long) r.pairs.size());
                }
                LoadPlan.Best got = LoadPlan.bestLayout(project, truck, new ArrayList<>(), units, seconds, null,
                        (String) a.get("label"), Py.truthy(a.get("forecast_all")), null);
                LoadPlan.Layout best = got.best();
                return Py.dict("digest", WarehouseCases.digest(best.plan), "valid", best.plan.get("valid"), "info", best.info,
                        "units", labels(best.units), "pairs", (long) best.pairs.size(), "unverified", got.unverified(),
                        "notes", got.notes());
            }
            case "loose_unit": {
                Map<String, Map<String, Object>> lines = Warehouse.linesById(project);
                if (!lines.containsKey(a.get("line_id"))) {
                    throw new IllegalStateException("no line " + a.get("line_id"));
                }
                return LoadPlan.looseUnit(lines.get(a.get("line_id")), ((Number) a.get("n")).longValue());
            }
            case "collect":
                return shrink(LoadPlan.collect(project, (String) a.get("mode"), Py.truthy(a.get("reserve")), a.get("truck_id")));
            case "fingerprint": {
                Map<String, Object> truck = LoadPlan.activeTruck(project);
                Map<String, Object> sets = LoadPlan.collect(project, (String) a.get("mode"), Py.truthy(a.get("reserve")),
                        truck.get("id"));
                LoadPlan.Fingerprint f = LoadPlan.fingerprint(project, truck, sets);
                return Py.listOf(f.digest(), f.snapshot());
            }
            case "diff":
                return LoadPlan.diff(a.get("old") == null ? null : Py.map(a.get("old")), Py.map(a.get("new")));
            case "active_truck":
                return LoadPlan.activeTruck(project).get("id");
            case "stack_pairs": {
                Palletize.refresh(project);
                Palletize.Stacking s = LoadPlan.stackPairs(project, pallets(project, a.get("labels")));
                return Py.listOf(s.pairs(), s.blocked());
            }
            case "trailer_fit":
                return LoadPlan.trailerFit(project, pallets(project, a.get("labels")),
                        a.get("results") == null ? null : Py.maps(a.get("results")));
            case "results":
                return shrink(LoadPlan.results(project));
            case "review":
                return LoadPlan.review(project);
            default:
                throw new IllegalArgumentException("unknown call " + fn);
        }
    }

    private static List<Object> labels(List<Map<String, Object>> pallets) {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> p : pallets) {
            out.add(p.get("label"));
        }
        return out;
    }

    /** Runs a case and compares every step with the reference; returns what differed (nothing when all is well). */
    @SuppressWarnings("unchecked")
    static String run(Map<String, Object> c) {
        Object perfStep = c.get("perf_step");
        fix(perfStep == null ? 0.0 : ((Number) perfStep).doubleValue());
        try {
            Object raw = c.containsKey("source")
                    ? Golden.loadMap("io/storage/projects/" + c.get("source")).get("project") : c.get("project");
            Map<String, Object> start = Py.copyMap(raw);
            if (c.get("patch") != null) {       // settings changed: each part is laid over that part of the project
                for (Map.Entry<String, Object> e : Py.map(c.get("patch")).entrySet()) {
                    Map<String, Object> part = Py.truthy(start.get(e.getKey()))
                            ? new LinkedHashMap<>(Py.map(start.get(e.getKey()))) : new LinkedHashMap<>();
                    part.putAll(Py.copyMap(e.getValue()));
                    start.put(e.getKey(), part);
                }
            }
            Map<String, Object>[] project = new Map[] {Py.truthy(c.get("prepare")) ? Warehouse.prepare(start) : start};
            List<Map<String, Object>> steps = Py.maps(c.get("steps"));
            List<Object> expected = Py.list(c.get("results"));
            for (int i = 0; i < steps.size(); i++) {
                Map<String, Object> step = steps.get(i);
                Map<String, Object> exp = Py.map(expected.get(i));
                String op = (String) step.get("op");
                Map<String, Object> res;
                switch (op) {
                    case "plan": {
                        List<Object> events = new ArrayList<>();
                        Planner.Progress progress = Py.truthy(step.get("progress"))
                                ? ev -> events.add(new LinkedHashMap<>(ev)) : null;
                        res = WarehouseCases.outcome(() -> LoadPlan.makePlan(project[0], progress));
                        if (res.containsKey("ok")) {
                            Object record = res.get("ok");
                            if (Py.truthy(step.get("store"))) {
                                Py.map(project[0].get("load")).put("pending", record);
                            }
                            res = Py.dict("ok", viewOf(record, (String) step.get("view")));
                        }
                        res.put("events", events);
                        res.put("project", WarehouseCases.digest(project[0]));
                        break;
                    }
                    case "apply": {
                        res = WarehouseCases.outcome(() -> WarehouseCases.resultDoc(
                                Warehouse.apply(project[0], Py.copyMap(step.get("action")), extra())));
                        if (res.containsKey("ok")) {
                            Map<String, Object> ok = Py.map(res.get("ok"));
                            project[0] = Py.map(ok.get("project"));
                            Map<String, Object> doc = Py.dict("message", ok.get("message"));
                            doc.putAll(state(project[0], (String) step.get("view")));
                            res = Py.dict("ok", doc);
                        }
                        break;
                    }
                    case "edit":
                        res = WarehouseCases.outcome(() -> edit(project[0], step));
                        break;
                    case "call":
                        res = WarehouseCases.outcome(() -> call(project[0], step));
                        break;
                    case "recheck":
                        res = WarehouseCases.outcome(() -> {
                            Map<String, Object> load = Py.map(project[0].get("load"));
                            Object record = load.get((String) step.get("which"));
                            boolean passed = LoadPlan.recheck(Py.map(record));
                            return Py.dict("passed", passed, "record", viewOf(record, (String) step.get("view")));
                        });
                        break;
                    case "digest":
                        res = Py.dict("ok", WarehouseCases.digest(project[0]));
                        break;
                    case "consolidate": {
                        List<Object> fits = new ArrayList<>();
                        List<Object> pairCalls = new ArrayList<>();
                        Palletize.TrailerFit fit = !Py.truthy(step.get("fit")) ? null : (p, chosen, results) -> {
                            Map<String, Object> got = LoadPlan.trailerFit(p, chosen, results);
                            fits.add(Py.dict("chosen", labels(chosen),
                                    "results", results == null ? null : WarehouseCases.digest(results),
                                    "returns", Py.deepCopy(got)));
                            return got;
                        };
                        Palletize.StackPairs pairs = !Py.truthy(step.get("pairs")) ? null : (p, pallets) -> {
                            Palletize.Stacking got = LoadPlan.stackPairs(p, pallets);
                            pairCalls.add(Py.dict("labels", labels(pallets),
                                    "returns", Py.deepCopy(Py.listOf(got.pairs(), got.blocked()))));
                            return got;
                        };
                        res = WarehouseCases.outcome(() -> Palletize.consolidate(project[0], Py.copyMap(step.get("request")),
                                null, fit, pairs));
                        if (res.containsKey("ok")) {
                            Object plan = res.get("ok");
                            if (Py.truthy(step.get("store"))) {
                                List<Object> kept = new ArrayList<>();
                                for (Map<String, Object> x : Py.maps(project[0].get("consolidations"))) {
                                    if (!"proposed".equals(x.get("status"))) {
                                        kept.add(x);
                                    }
                                }
                                kept.add(plan);
                                project[0].put("consolidations", kept);
                            }
                            res = Py.dict("ok", viewOf(plan, "slim"));
                        }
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
