package com.warehousecube.engine;

import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds engine objects from the plain data of the reference files, and turns what the engine
 * returns back into plain data in the shape the reference files have.
 */
final class EngineCases {
    private EngineCases() {
    }

    // ------------------------------------------------------------------ inputs
    static Double num(Object v) {
        return v == null ? null : ((Number) v).doubleValue();
    }

    static Integer whole(Object v) {
        return v == null ? null : ((Number) v).intValue();
    }

    @SuppressWarnings("unchecked")
    static List<String> texts(Object v) {
        return v == null ? null : new ArrayList<>((List<String>) v);
    }

    static Obstacle obstacle(Map<String, Object> d) {
        return new Obstacle(Py.s(d.get("name")), num(d.get("x")), num(d.get("y")), num(d.get("z")), num(d.get("length")),
                num(d.get("width")), num(d.get("height")), Py.s(d.get("kind")), Py.b(d.get("bears")),
                num(d.get("max_load")), Py.b(d.get("deck")), Py.b(d.get("solid")));
    }

    static Truck truck(Map<String, Object> d) {
        List<Obstacle> obstacles = new ArrayList<>();
        for (Map<String, Object> o : Py.maps(d.get("obstacles"))) {
            obstacles.add(obstacle(o));
        }
        return new Truck(num(d.get("length")), num(d.get("width")), num(d.get("height")),
                d.get("max_weight") == null ? Models.INF : num(d.get("max_weight")), Py.s(d.get("equipment")),
                num(d.get("door_width")), num(d.get("door_height")), num(d.get("floor_load_limit")),
                num(d.get("front_support_x")), num(d.get("rear_support_x")), num(d.get("max_front_load")),
                num(d.get("max_rear_load")), obstacles);
    }

    static ItemType item(Map<String, Object> d) {
        return new ItemType(Py.s(d.get("item_id")), Py.s(d.get("name")), num(d.get("length")), num(d.get("width")),
                num(d.get("height")), num(d.get("weight")), whole(d.get("quantity")), Py.b(d.get("rotatable")),
                Py.b(d.get("stackable")), whole(d.get("priority")), Py.s(d.get("rotation")), Py.s(d.get("freight_type")),
                Py.b(d.get("fragile")), whole(d.get("max_stack")), num(d.get("max_load")), whole(d.get("stop")),
                Py.s(d.get("destination")), Py.s(d.get("category")), Py.s(d.get("placement")),
                Py.b(d.get("same_sku_stack")), num(d.get("max_stack_height")), num(d.get("min_support")),
                texts(d.get("up_axes")), Py.s(d.get("bears_load")), Py.s(d.get("group")), Py.s(d.get("zone")));
    }

    static List<ItemType> items(Object docs) {
        List<ItemType> out = new ArrayList<>();
        for (Map<String, Object> d : Py.maps(docs)) {
            out.add(item(d));
        }
        return out;
    }

    static List<ProductSet> productSets(Object docs) {
        List<ProductSet> sets = new ArrayList<>();
        for (Map<String, Object> s : Py.maps(docs)) {
            List<ProductSet.Part> parts = new ArrayList<>();
            for (Object part : Py.list(s.get("parts"))) {
                List<Object> p = Py.list(part);
                parts.add(new ProductSet.Part(Py.s(p.get(0)), whole(p.get(1))));
            }
            sets.add(new ProductSet(Py.s(s.get("name")), parts));
        }
        return sets;
    }

    static PackOptions options(Map<String, Object> d) {
        PackOptions.Builder b = Py.b(d.get("legacy")) ? PackOptions.legacy().toBuilder() : PackOptions.builder();
        for (Map.Entry<String, Object> e : d.entrySet()) {
            Object v = e.getValue();
            switch (e.getKey()) {
                case "legacy" -> {
                }
                case "mode" -> b.mode(Py.s(v));
                case "min_support" -> b.minSupport(num(v));
                case "require_centered_support" -> b.requireCenteredSupport(Py.b(v));
                case "enforce_access" -> b.enforceAccess(Py.b(v));
                case "reach_limit" -> b.reachLimit(num(v));
                case "walk_width" -> b.walkWidth(num(v));
                case "weight_guard_ratio" -> b.weightGuardRatio(num(v));
                case "cog_target" -> b.cogTarget(num(v));
                case "enforce_stop_order" -> b.enforceStopOrder((Boolean) v);
                case "keep_groups" -> b.keepGroups(Py.b(v));
                case "split_groups" -> b.splitGroups(new LinkedHashSet<>(texts(v)));
                case "stack_matrix" -> {
                    Map<PackOptions.StackKey, Boolean> m = new LinkedHashMap<>();
                    for (Object row : Py.list(v)) {
                        List<Object> r = Py.list(row);
                        m.put(new PackOptions.StackKey(Py.s(r.get(0)), Py.s(r.get(1))), Py.b(r.get(2)));
                    }
                    b.stackMatrix(m);
                }
                case "segregation" -> {
                    List<Segregation> rules = new ArrayList<>();
                    for (Object row : Py.list(v)) {
                        List<Object> r = Py.list(row);
                        rules.add(new Segregation(Py.s(r.get(0)), Py.s(r.get(1)), Py.s(r.get(2)), num(r.get(3))));
                    }
                    b.segregation(rules);
                }
                case "zones" -> {
                    Map<String, PackOptions.Span> zones = new LinkedHashMap<>();
                    for (Map.Entry<String, Object> z : Py.map(v).entrySet()) {
                        List<Object> span = Py.list(z.getValue());
                        zones.put(z.getKey(), new PackOptions.Span(num(span.get(0)), num(span.get(1))));
                    }
                    b.zones(zones);
                }
                case "category_zones" -> {
                    Map<String, String> m = new LinkedHashMap<>();
                    Py.map(v).forEach((k, x) -> m.put(k, Py.s(x)));
                    b.categoryZones(m);
                }
                case "equipment_rules" -> {
                    Map<String, List<String>> m = new LinkedHashMap<>();
                    Py.map(v).forEach((k, x) -> m.put(k, texts(x)));
                    b.equipmentRules(m);
                }
                case "sets" -> b.sets(productSets(v));
                default -> throw new IllegalArgumentException("option " + e.getKey());
            }
        }
        return b.build();
    }

    static Variant variant(Map<String, Object> d) {
        return new Variant(Py.s(d.get("ordering")), Py.s(d.get("orient")), Py.b(d.get("long_first")),
                num(d.get("height_cap")), Py.b(d.get("by_stop")), Py.s(d.get("fill")), Py.b(d.get("strict_priority")),
                Py.b(d.get("by_group")));
    }

    /** Placements from rows of (line, unit, x, y, z, l, w, h), numbered in order. */
    static List<Placement> placements(Object rows, List<ItemType> items) {
        List<Placement> out = new ArrayList<>();
        for (Object row : Py.list(rows)) {
            List<Object> r = Py.list(row);
            int line = whole(r.get(0));
            out.add(new Placement(out.size() + 1, items.get(line), whole(r.get(1)), num(r.get(2)), num(r.get(3)),
                    num(r.get(4)), num(r.get(5)), num(r.get(6)), num(r.get(7)), line));
        }
        return out;
    }

    // ------------------------------------------------------------------ outputs
    /** Numbers a reference file cannot carry are written as text. */
    static Object clean(Object v) {
        if (v instanceof Double d) {
            if (d == Double.POSITIVE_INFINITY) {
                return "inf";
            }
            if (d == Double.NEGATIVE_INFINITY) {
                return "-inf";
            }
            if (d.isNaN()) {
                return "nan";
            }
            return d;
        }
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            m.forEach((k, x) -> out.put((String) k, clean(x)));
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>(l.size());
            for (Object x : l) {
                out.add(clean(x));
            }
            return out;
        }
        return v;
    }

    static List<Object> longs(int[] values) {
        List<Object> out = new ArrayList<>(values.length);
        for (int v : values) {
            out.add((long) v);
        }
        return out;
    }

    static List<Object> row(double[] d) {
        List<Object> out = new ArrayList<>(d.length);
        for (double v : d) {
            out.add(v);
        }
        return out;
    }

    static List<Object> prow(Placement p) {
        return Py.listOf((long) p.step, (long) p.line, (long) p.unit, p.x, p.y, p.z, p.l, p.w, p.h, p.support, longs(p.on),
                p.access, p.reach, p.loadAbove, new ArrayList<Object>(p.flags), p.turn(), p.rotated());
    }

    static List<Object> findings(Placement p) {
        return Py.listOf((long) p.step, p.support, longs(p.on), p.access, p.reach, p.loadAbove,
                new ArrayList<Object>(p.flags));
    }

    static List<Object> textsOf(List<Placement> placements, Truck truck) {
        List<Object> out = new ArrayList<>();
        for (Placement p : placements) {
            out.add(Py.listOf(Instructions.describe(p, truck), Instructions.describe(p, truck, placements),
                    Instructions.describe(p, truck, placements, "in"), Instructions.describe(p, truck, null, "in"),
                    new ArrayList<Object>(Instructions.handlingNotes(p))));
        }
        return out;
    }

    static String digest(Object value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-1").digest(Json.dumps(value).getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : hash) {
                b.append(String.format("%02x", x));
            }
            return b.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Everything the checker, the sequencer and the instruction writer make of a plan, with the
     * parts the reference result has.
     */
    static Map<String, Object> checkOutputs(Truck truck, List<Placement> placements, PackOptions opts,
                                            List<ItemType> items, Map<String, Object> expected) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("evaluate", Verify.evaluate(truck, placements, opts, items));
        List<Object> found = new ArrayList<>();
        for (Placement p : placements) {
            found.add(findings(p));
        }
        if (expected.containsKey("findings")) {
            out.put("findings", found);
        }
        out.put("findings_sha1", digest(clean(found)));
        List<Object> texts = textsOf(placements, truck);
        if (expected.containsKey("texts")) {
            out.put("texts", texts);
        }
        out.put("texts_sha1", digest(texts));
        List<Object> boxedIn = new ArrayList<>();
        for (int i : Verify.unloadBlocked(placements)) {
            boxedIn.add((long) i);
        }
        out.put("unload_blocked", boxedIn);
        List<Placement> copies = new ArrayList<>();
        IdentityHashMap<Placement, Integer> where = new IdentityHashMap<>();
        for (Placement p : placements) {
            Placement c = p.copy();
            where.put(c, copies.size());
            copies.add(c);
        }
        List<Placement> seq = Verify.sequence(copies);
        List<Object> order = new ArrayList<>();
        for (Placement c : seq) {
            order.add((long) where.get(c));
        }
        out.put("sequence", order);
        if (expected.containsKey("sequenced_sha1")) {
            Map<String, Object> ev = Verify.evaluate(truck, seq, opts);
            List<Object> rows = new ArrayList<>();
            for (Placement p : seq) {
                rows.add(findings(p));
            }
            Object again = clean(Py.listOf(ev, rows));
            if (expected.containsKey("sequenced")) {
                out.put("sequenced", again);
            }
            out.put("sequenced_sha1", digest(again));
        }
        return out;
    }

    /** Runs one pass of a reference case and everything that is made of its plan. */
    static Map<String, Object> runPackCase(Map<String, Object> c) {
        Map<String, Object> expected = Py.map(c.get("expected"));
        Truck truck = truck(Py.map(c.get("truck")));
        List<ItemType> items = items(c.get("items"));
        PackOptions opts = options(Py.map(c.get("options")));
        Variant variant = variant(Py.map(c.get("variant")));
        List<Placement> standing = c.get("standing") != null ? placements(c.get("standing"), items) : null;
        PackResult res = Packer.runVariant(truck, items, opts, variant, num(c.get("slab")), num(c.get("deadline")),
                standing);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("strategy", res.strategy);
        out.put("mode", res.mode);
        out.put("total_units", (long) res.totalUnits);
        out.put("total_volume", res.totalVolume);
        out.put("used_volume", res.usedVolume());
        out.put("used_weight", res.usedWeight());
        out.put("volume_utilization", res.volumeUtilization());
        out.put("load_length", res.loadLength());
        List<Object> rows = new ArrayList<>();
        List<Object> details = new ArrayList<>();
        for (Placement p : res.placements) {
            rows.add(Py.listOf((long) p.line, (long) p.unit, p.x, p.y, p.z, p.l, p.w, p.h));
            details.add(prow(p));
        }
        out.put("placements", rows);
        out.put("details_sha1", digest(clean(details)));
        List<Object> unplaced = new ArrayList<>();
        for (PackResult.Left u : res.unplaced) {
            unplaced.add(Py.listOf(u.item().itemId, (long) u.count()));
        }
        out.put("unplaced", unplaced);
        List<Object> detail = new ArrayList<>();
        for (Unplaced u : res.unplacedDetail) {
            detail.add(Py.listOf((long) u.line, u.item.itemId, (long) u.count, u.reason));
        }
        out.put("unplaced_detail", detail);
        List<Object> sig = new ArrayList<>();
        for (List<Double> r : res.signature()) {
            sig.add(new ArrayList<Object>(r));
        }
        if (expected.containsKey("details")) {
            out.put("details", details);
            out.put("signature", sig);
        }
        out.put("signature_sha1", digest(sig));
        out.putAll(checkOutputs(truck, res.placements, opts, items, expected));
        return Py.map(clean(out));
    }

    static Set<String> none() {
        return Set.of();
    }
}
