package com.warehousecube.engine;

import static org.junit.jupiter.api.Assertions.fail;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Inputs and outputs of the optimizer, the reports, handling units and the CSV helpers as the
 * plain data of the reference files (parity/make_engine_rest_golden.py).
 */
final class RestCases {
    private RestCases() {
    }

    /** The only value that depends on the clock: how long a search took. */
    static final String ELAPSED = "elapsed";

    private static final Set<String> MEASURES = Set.of("length", "width", "height", "max_weight", "weight", "x", "y",
            "z", "max_load");

    // ------------------------------------------------------------------ inputs
    /** Numbers a reference file cannot carry come back from their names. */
    static Object revive(Object d) {
        if (d instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            m.forEach((k, v) -> out.put((String) k, MEASURES.contains(k) ? special(v) : revive(v)));
            return out;
        }
        if (d instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            l.forEach(x -> out.add(revive(x)));
            return out;
        }
        return d;
    }

    private static Object special(Object v) {
        if ("inf".equals(v)) {
            return Double.POSITIVE_INFINITY;
        }
        if ("-inf".equals(v)) {
            return Double.NEGATIVE_INFINITY;
        }
        if ("nan".equals(v)) {
            return Double.NaN;
        }
        return v;
    }

    static HandlingRates handling(Map<String, Object> d) {
        return new HandlingRates(EngineCases.num(d.get("base_s")), EngineCases.num(d.get("pallet_s")),
                EngineCases.num(d.get("walk_m_s")), EngineCases.num(d.get("staging_m")), EngineCases.num(d.get("lift_s")),
                EngineCases.num(d.get("lift_above_cm")), EngineCases.num(d.get("heavy_kg")),
                EngineCases.num(d.get("heavy_factor")), EngineCases.whole(d.get("loaders")));
    }

    /** Options with every field a reference case may set. */
    static PackOptions options(Map<String, Object> d) {
        Map<String, Object> core = new LinkedHashMap<>(d);
        Map<String, Object> more = new LinkedHashMap<>();
        for (String k : List.of("handling", "time_limit", "max_alternatives", "strategies", "tip_free_ratio",
                "tip_lean_ratio")) {
            if (core.containsKey(k)) {
                more.put(k, core.remove(k));
            }
        }
        PackOptions.Builder b = EngineCases.options(core).toBuilder();
        for (Map.Entry<String, Object> e : more.entrySet()) {
            Object v = e.getValue();
            switch (e.getKey()) {
                case "handling" -> b.handling(handling(Py.map(v)));
                case "time_limit" -> b.timeLimit(EngineCases.num(v));
                case "max_alternatives" -> b.maxAlternatives(EngineCases.whole(v));
                case "strategies" -> b.strategies(EngineCases.texts(v));
                case "tip_free_ratio" -> b.tipFreeRatio(EngineCases.num(v));
                case "tip_lean_ratio" -> b.tipLeanRatio(EngineCases.num(v));
                default -> throw new IllegalArgumentException(e.getKey());
            }
        }
        return b.build();
    }

    static PackOptions optionsOrNull(Object d) {
        return d == null ? null : options(Py.map(d));
    }

    static List<Unplaced> unplaced(Object rows, List<ItemType> items) {
        List<Unplaced> out = new ArrayList<>();
        for (Object row : Py.list(rows)) {
            List<Object> r = Py.list(row);
            int line = EngineCases.whole(r.get(0));
            out.add(new Unplaced(line, items.get(line), EngineCases.whole(r.get(1)), Py.s(r.get(2))));
        }
        return out;
    }

    // ------------------------------------------------------------------ outputs
    static List<Object> texts(List<String> v) {
        return new ArrayList<>(v);
    }

    static Object boxed(Double v) {
        return v;
    }

    static Object boxed(Integer v) {
        return v == null ? null : (Object) (long) v;
    }

    /** A result as the reference files have it; the rows of the plan only where the reference has them. */
    static Map<String, Object> resultDoc(PackResult res, Object expected) {
        List<Object> rows = new ArrayList<>();
        List<Object> quantities = new ArrayList<>();
        for (Placement p : res.placements) {
            rows.add(EngineCases.prow(p));
            quantities.add((long) p.item.quantity);
        }
        Object cleanRows = EngineCases.clean(rows);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("strategy", res.strategy);
        d.put("mode", res.mode);
        d.put("labels", texts(res.labels));
        d.put("total_units", (long) res.totalUnits);
        d.put("total_volume", res.totalVolume);
        d.put("used_volume", res.usedVolume());
        d.put("used_weight", res.usedWeight());
        d.put("volume_utilization", res.volumeUtilization());
        d.put("load_length", res.loadLength());
        d.put("units", (long) res.placements.size());
        d.put("placements_sha1", EngineCases.digest(cleanRows));
        List<Object> unplaced = new ArrayList<>();
        for (PackResult.Left u : res.unplaced) {
            unplaced.add(Py.listOf(u.item().itemId, (long) u.count()));
        }
        d.put("unplaced", unplaced);
        List<Object> detail = new ArrayList<>();
        for (Unplaced u : res.unplacedDetail) {
            detail.add(Py.listOf((long) u.line, u.item.itemId, (long) u.count, u.reason));
        }
        d.put("unplaced_detail", detail);
        d.put("quantities", EngineCases.digest(quantities));
        d.put("metrics", res.metrics);
        d.put("analysis", res.analysis);
        d.put("validation", res.validation);
        List<Object> sig = new ArrayList<>();
        for (List<Double> r : res.signature()) {
            sig.add(new ArrayList<Object>(r));
        }
        d.put("signature_sha1", EngineCases.digest(sig));
        if (expected instanceof Map<?, ?> m && m.containsKey("placements")) {
            d.put("placements", cleanRows);
        }
        return Py.map(EngineCases.clean(d));
    }

    static Map<String, Object> optimizationDoc(Optimization o, Object expected) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("mode", o.mode);
        d.put("options_mode", o.options.mode);
        d.put("variants_total", (long) o.variantsTotal);
        d.put("variants_run", (long) o.variantsRun);
        d.put("elapsed", o.elapsed);
        d.put("notes", texts(o.notes));
        long best = -1;
        List<Object> alternatives = new ArrayList<>();
        List<Object> wanted = expected instanceof Map<?, ?> m && m.get("alternatives") instanceof List<?> l
                ? new ArrayList<>(l) : List.of();
        for (int i = 0; i < o.alternatives.size(); i++) {
            if (o.alternatives.get(i) == o.best && best < 0) {
                best = i;
            }
            alternatives.add(resultDoc(o.alternatives.get(i), i < wanted.size() ? wanted.get(i) : null));
        }
        d.put("best", best);
        d.put("alternatives", alternatives);
        return d;
    }

    /** A refusal as the reference files have it: the kind of error and its message. */
    static Map<String, Object> errorDoc(RuntimeException e) {
        String kind;
        if (e instanceof IndexOutOfBoundsException) {
            kind = "IndexError";
        } else if (e instanceof IllegalArgumentException) {
            kind = "ValueError";
        } else {
            throw e;
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("error", Py.listOf(kind, e.getMessage()));
        return d;
    }

    static Map<String, Object> obstacleDoc(Obstacle o) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("name", o.name());
        d.put("x", o.x());
        d.put("y", o.y());
        d.put("z", o.z());
        d.put("length", o.length());
        d.put("width", o.width());
        d.put("height", o.height());
        d.put("kind", o.kind());
        d.put("bears", o.bears());
        d.put("max_load", o.maxLoad());
        d.put("deck", o.deck());
        d.put("solid", o.solid());
        return d;
    }

    static Map<String, Object> truckDoc(Truck t) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("length", t.length);
        d.put("width", t.width);
        d.put("height", t.height);
        d.put("max_weight", t.maxWeight);
        d.put("equipment", t.equipment);
        d.put("door_width", t.doorWidth);
        d.put("door_height", t.doorHeight);
        d.put("floor_load_limit", t.floorLoadLimit);
        d.put("front_support_x", t.frontSupportX);
        d.put("rear_support_x", t.rearSupportX);
        d.put("max_front_load", t.maxFrontLoad);
        d.put("max_rear_load", t.maxRearLoad);
        List<Object> obstacles = new ArrayList<>();
        for (Obstacle o : t.obstacles) {
            obstacles.add(obstacleDoc(o));
        }
        d.put("obstacles", obstacles);
        return Py.map(EngineCases.clean(d));
    }

    static Map<String, Object> itemDoc(ItemType it) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("item_id", it.itemId);
        d.put("name", it.name);
        d.put("length", it.length);
        d.put("width", it.width);
        d.put("height", it.height);
        d.put("weight", it.weight);
        d.put("quantity", (long) it.quantity);
        d.put("rotatable", it.rotatable);
        d.put("stackable", it.stackable);
        d.put("priority", (long) it.priority);
        d.put("rotation", it.rotation);
        d.put("freight_type", it.freightType);
        d.put("fragile", it.fragile);
        d.put("max_stack", boxed(it.maxStack));
        d.put("max_load", it.maxLoad);
        d.put("stop", boxed(it.stop));
        d.put("destination", it.destination);
        d.put("category", it.category);
        d.put("placement", it.placement);
        d.put("same_sku_stack", it.sameSkuStack);
        d.put("max_stack_height", it.maxStackHeight);
        d.put("min_support", it.minSupport);
        d.put("up_axes", it.upAxes == null ? null : texts(it.upAxes));
        d.put("bears_load", it.bearsLoad);
        d.put("group", it.group);
        d.put("zone", it.zone);
        return d;
    }

    static List<Object> itemDocs(List<ItemType> items) {
        List<Object> out = new ArrayList<>();
        for (ItemType it : items) {
            out.add(itemDoc(it));
        }
        return out;
    }

    static Map<String, Object> variantDoc(Variant v) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("ordering", v.ordering());
        d.put("orient", v.orient());
        d.put("long_first", v.longFirst());
        d.put("height_cap", v.heightCap());
        d.put("by_stop", v.byStop());
        d.put("fill", v.fill());
        d.put("strict_priority", v.strictPriority());
        d.put("by_group", v.byGroup());
        return d;
    }

    static Map<String, Object> optionsDoc(PackOptions o) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("mode", o.mode);
        d.put("min_support", o.minSupport);
        d.put("require_centered_support", o.requireCenteredSupport);
        d.put("enforce_access", o.enforceAccess);
        d.put("reach_limit", o.reachLimit);
        d.put("walk_width", o.walkWidth);
        d.put("weight_guard_ratio", o.weightGuardRatio);
        d.put("cog_target", o.cogTarget);
        d.put("enforce_stop_order", o.enforceStopOrder);
        d.put("time_limit", o.timeLimit);
        d.put("max_alternatives", (long) o.maxAlternatives);
        d.put("strategies", o.strategies == null ? null : texts(o.strategies));
        d.put("tip_free_ratio", o.tipFreeRatio);
        d.put("tip_lean_ratio", o.tipLeanRatio);
        List<Object> matrix = new ArrayList<>();
        o.stackMatrix.forEach((k, ok) -> matrix.add(Py.listOf(k.lower(), k.upper(), ok)));
        d.put("stack_matrix", matrix);
        List<Object> rules = new ArrayList<>();
        for (Segregation s : o.segregation) {
            rules.add(Py.listOf(s.a(), s.b(), s.kind(), s.distance()));
        }
        d.put("segregation", rules);
        Map<String, Object> zones = new LinkedHashMap<>();
        o.zones.forEach((k, span) -> zones.put(k, Py.listOf(span.from(), span.to())));
        d.put("zones", zones);
        d.put("category_zones", new LinkedHashMap<String, Object>(o.categoryZones));
        Map<String, Object> equipment = new LinkedHashMap<>();
        o.equipmentRules.forEach((k, v) -> equipment.put(k, texts(v)));
        d.put("equipment_rules", equipment);
        d.put("keep_groups", o.keepGroups);
        List<String> split = new ArrayList<>(o.splitGroups);
        split.sort(Models::compareText);
        d.put("split_groups", texts(split));
        List<Object> sets = new ArrayList<>();
        for (ProductSet s : o.sets) {
            List<Object> parts = new ArrayList<>();
            for (ProductSet.Part p : s.parts()) {
                parts.add(Py.listOf(p.itemId(), (long) p.units()));
            }
            sets.add(Py.listOf(s.name(), parts));
        }
        d.put("sets", sets);
        HandlingRates h = o.handling;
        Map<String, Object> rates = new LinkedHashMap<>();
        rates.put("base_s", h.baseS());
        rates.put("pallet_s", h.palletS());
        rates.put("walk_m_s", h.walkMS());
        rates.put("staging_m", h.stagingM());
        rates.put("lift_s", h.liftS());
        rates.put("lift_above_cm", h.liftAboveCm());
        rates.put("heavy_kg", h.heavyKg());
        rates.put("heavy_factor", h.heavyFactor());
        rates.put("loaders", (long) h.loaders());
        d.put("handling", rates);
        return Py.map(EngineCases.clean(d));
    }

    // ------------------------------------------------------------------ running cases
    /**
     * Runs every case; a case passes when what {@code run} makes of it is the reference result,
     * with every number equal to the last digit. Only the time a search took is not compared.
     */
    static int replay(String what, List<Object> cases, Function<Map<String, Object>, Object> run) {
        List<String> failures = new ArrayList<>();
        int failed = 0;
        for (Object o : cases) {
            Map<String, Object> c = Py.map(o);
            try {
                Golden.assertSame(c.get("expected"), run.apply(c), 0.0, ELAPSED);
            } catch (AssertionError | RuntimeException e) {
                failed++;
                if (failures.size() < 4) {
                    failures.add(c.getOrDefault("name", c.get("argv")) + ": " + e);
                }
            }
        }
        if (failed > 0) {
            fail(failed + " of " + cases.size() + " cases of " + what + " differ:\n" + String.join("\n", failures));
        }
        return cases.size();
    }
}
