package com.warehousecube.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The data model and the small functions around it, against reference results. */
class ModelsReferenceTest {
    private static final Map<String, Object> REF = Golden.loadMap("engine/models.json");

    @Test
    void itemsOrientationsAndOrderingKeys() {
        List<Object> got = new ArrayList<>();
        for (Map<String, Object> r : Py.maps(REF.get("items"))) {
            ItemType it = EngineCases.item(Py.map(r.get("item")));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("item", r.get("item"));
            out.put("volume", it.volume());
            out.put("rotation_mode", it.rotationMode());
            out.put("top_load_limit", it.topLoadLimit());
            List<Object> orientations = new ArrayList<>();
            for (double[] d : it.orientations()) {
                orientations.add(EngineCases.row(d));
            }
            out.put("orientations", orientations);
            List<Object> v1 = new ArrayList<>();
            for (double[] d : Packer.v1Orientations(it)) {
                v1.add(EngineCases.row(d));
            }
            out.put("v1_orientations", v1);
            Map<String, Object> keys = new LinkedHashMap<>();
            Packer.STRATEGIES.forEach((name, key) -> keys.put(name, EngineCases.row(key.key(it))));
            out.put("strategy_keys", keys);
            got.add(EngineCases.clean(out));
        }
        Golden.assertSame(REF.get("items"), got, 0.0);
    }

    @Test
    void variantLabels() {
        for (Object o : Py.list(REF.get("variants"))) {
            List<Object> row = Py.list(o);
            assertEquals(row.get(1), EngineCases.variant(Py.map(row.get(0))).label());
        }
        Variant v = new Variant();
        assertEquals(new Variant("largest volume first", "flat", true, 1.0, false, "points", false, false), v);
        assertEquals("tall", v.withOrient("tall").orient());
        assertEquals("flat", v.orient());
        assertEquals(v.withFill("items"), new Variant("largest volume first").withFill("items"));
        assertEquals(1, new java.util.HashSet<>(List.of(v, new Variant())).size());
    }

    @Test
    void slabThickness() {
        for (Object o : Py.list(REF.get("slab_size"))) {
            List<Object> row = Py.list(o);
            assertEquals(row.get(1), Packer.slabSize(EngineCases.items(row.get(0))));
        }
    }

    @Test
    void trucksAndStructures() {
        List<Object> got = new ArrayList<>();
        for (Object o : Py.list(REF.get("trucks"))) {
            Map<String, Object> doc = Py.map(Py.list(o).get(0));
            Truck t = EngineCases.truck(doc);
            List<Object> obstacles = new ArrayList<>();
            for (Obstacle ob : t.obstacles) {
                obstacles.add(Py.listOf(ob.x2(), ob.y2(), ob.z2(), ob.volume()));
            }
            got.add(Py.listOf(doc, t.volume(), t.usableVolume(), t.doorW(), t.doorH(), obstacles));
        }
        Golden.assertSame(REF.get("trucks"), got, 0.0);
    }

    @Test
    void optionsAndTheirRules() {
        List<ItemType> probe = List.of(new ItemType("Z1", "Z1", 1, 1, 1).withZone("own").withCategory("Food"),
                new ItemType("Z2", "Z2", 1, 1, 1).withCategory("Food"),
                new ItemType("Z3", "Z3", 1, 1, 1).withCategory("Chem"), new ItemType("Z4", "Z4", 1, 1, 1));
        List<String> names = List.of("Food", "Chem", "Paper", "", "*", "Other");
        List<Object> got = new ArrayList<>();
        for (Map<String, Object> r : Py.maps(REF.get("options"))) {
            PackOptions opts = EngineCases.options(Py.map(r.get("options")));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("options", r.get("options"));
            out.put("has_rules", opts.hasRules());
            out.put("stop_order", opts.stopOrder());
            out.put("mode", opts.mode);
            out.put("min_support", opts.minSupport);
            out.put("require_centered_support", opts.requireCenteredSupport);
            out.put("enforce_access", opts.enforceAccess);
            out.put("reach_limit", opts.reachLimit);
            out.put("weight_guard_ratio", opts.weightGuardRatio);
            List<Object> may = new ArrayList<>();
            for (String a : names) {
                for (String b : names) {
                    may.add(Py.listOf(a, b, opts.mayStack(a, b)));
                }
            }
            out.put("may_stack", may);
            List<Object> zones = new ArrayList<>();
            for (ItemType it : probe) {
                zones.add(opts.zoneOf(it));
            }
            out.put("zone_of", zones);
            got.add(out);
        }
        Golden.assertSame(REF.get("options"), got, 0.0);
    }

    @Test
    void defaultOptions() {
        PackOptions d = new PackOptions();
        HandlingRates h = d.handling;
        Map<String, Object> got = Py.dict("mode", d.mode, "min_support", d.minSupport,
                "require_centered_support", d.requireCenteredSupport, "enforce_access", d.enforceAccess,
                "reach_limit", d.reachLimit, "walk_width", d.walkWidth, "weight_guard_ratio", d.weightGuardRatio,
                "cog_target", d.cogTarget, "enforce_stop_order", d.enforceStopOrder, "time_limit", d.timeLimit,
                "max_alternatives", (long) d.maxAlternatives, "strategies", d.strategies,
                "tip_free_ratio", d.tipFreeRatio, "tip_lean_ratio", d.tipLeanRatio, "keep_groups", d.keepGroups,
                "handling", Py.dict("base_s", h.baseS(), "pallet_s", h.palletS(), "walk_m_s", h.walkMS(),
                        "staging_m", h.stagingM(), "lift_s", h.liftS(), "lift_above_cm", h.liftAboveCm(),
                        "heavy_kg", h.heavyKg(), "heavy_factor", h.heavyFactor(), "loaders", (long) h.loaders()));
        Golden.assertSame(REF.get("defaults"), got, 0.0);
        assertTrue(d.stackMatrix.isEmpty() && d.segregation.isEmpty() && d.zones.isEmpty() && d.categoryZones.isEmpty()
                && d.equipmentRules.isEmpty() && d.splitGroups.isEmpty() && d.sets.isEmpty());
        assertEquals(d, PackOptions.builder().build());
        PackOptions legacy = PackOptions.legacy();
        assertEquals("max_volume", legacy.mode);
        assertFalse(legacy.requireCenteredSupport);
        assertFalse(legacy.enforceAccess);
        assertNull(legacy.reachLimit);
        assertNull(legacy.weightGuardRatio);
        assertEquals(0.75, legacy.minSupport);
    }

    @Test
    void invalidOptionsAreRefusedWithTheReason() {
        List<Object> errors = Py.list(REF.get("errors"));
        assertTrue(errors.size() >= 20);
        for (Object o : errors) {
            List<Object> row = Py.list(o);
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> EngineCases.options(Py.map(row.get(0))), String.valueOf(row.get(0)));
            assertEquals(row.get(1), e.getMessage());
        }
    }

    @Test
    void changedCopiesAreCheckedToo() {
        PackOptions base = new PackOptions();
        assertEquals("min_support must be greater than 0 and at most 1.",
                assertThrows(IllegalArgumentException.class, () -> base.withMinSupport(0.0)).getMessage());
        assertEquals("reach_limit cannot be negative.",
                assertThrows(IllegalArgumentException.class, () -> base.withReachLimit(-0.5)).getMessage());
        assertEquals("weight_guard_ratio must be positive.",
                assertThrows(IllegalArgumentException.class, () -> base.withWeightGuardRatio(0.0)).getMessage());
        assertEquals("cog_target must be between 0 and 1.",
                assertThrows(IllegalArgumentException.class, () -> base.withCogTarget(2.0)).getMessage());
        assertEquals("Unknown optimization mode 'quick'. Expected one of ('max_volume', 'max_items', 'max_priority', "
                        + "'min_length', 'weight_balance', 'delivery_stop', 'max_orders', 'fast_loading', 'balanced').",
                assertThrows(IllegalArgumentException.class, () -> base.withMode("quick")).getMessage());
        assertEquals("Unknown segregation kind 'near'.", assertThrows(IllegalArgumentException.class,
                () -> base.withSegregation(List.of(new Segregation("A", "B", "near")))).getMessage());
        assertEquals("A separation distance cannot be negative.", assertThrows(IllegalArgumentException.class,
                () -> base.withSegregation(List.of(new Segregation("A", "B", "distance", -1.0)))).getMessage());
        assertEquals("Loading zone 'nose' must run from a smaller to a larger distance.",
                assertThrows(IllegalArgumentException.class,
                        () -> base.withZones(Map.of("nose", new PackOptions.Span(50.0, 10.0)))).getMessage());
        assertEquals("Product set 'Kit' needs at least one item, each with a quantity of 1 or more.",
                assertThrows(IllegalArgumentException.class,
                        () -> base.withSets(List.of(ProductSet.of("Kit", "A", 0)))).getMessage());
        assertEquals("Product set 'Kit': an item can be part of one set only, and once.",
                assertThrows(IllegalArgumentException.class,
                        () -> base.withSets(List.of(ProductSet.of("Kit", "A", 1, "A", 1)))).getMessage());
        // a valid change gives a new object and leaves the first alone
        PackOptions other = base.withMode("max_items").withTimeLimit(3.0).withMaxAlternatives(2);
        assertEquals("balanced", base.mode);
        assertEquals("max_items", other.mode);
        assertEquals(3.0, other.timeLimit);
        assertEquals(2, other.maxAlternatives);
        assertNotSame(base, other);
        assertEquals(base, other.withMode("balanced").withTimeLimit(10.0).withMaxAlternatives(5));
        assertTrue(base.withEnforceStopOrder(true).stopOrder());
        assertTrue(base.withMode("delivery_stop").stopOrder());
        assertFalse(base.withMode("delivery_stop").withEnforceStopOrder(false).stopOrder());
        // values set directly are checked on request
        PackOptions direct = new PackOptions();
        direct.minSupport = 7.0;
        assertThrows(IllegalArgumentException.class, direct::validate);
    }

    @Test
    void copiesOfTheMutableClasses() {
        ItemType it = new ItemType("A", "Box", 60, 40, 30, 5.0, 12);
        ItemType more = it.withQuantity(20).withGroup("");
        assertEquals(12, it.quantity);
        assertEquals(20, more.quantity);
        assertEquals(it, more.withQuantity(12));
        assertEquals(it, it.copy());
        assertNotSame(it, it.copy());
        assertEquals("any", it.rotationMode());
        assertEquals("upright", it.withRotatable(false).rotationMode());
        assertEquals("fixed", it.withRotatable(false).withRotation("fixed").rotationMode());
        assertEquals(Models.INF, it.topLoadLimit());
        assertEquals(0.0, it.withFragile(true).topLoadLimit());
        assertEquals(15.0, it.withFragile(true).withMaxLoad(15.0).topLoadLimit());
        assertEquals(0.0, it.withMaxLoad(-3.0).topLoadLimit());

        Placement p = new Placement(3, it, 2, 10.0, 20.0, 0.0, 40.0, 60.0, 30.0, 1);
        Placement moved = p.withY(100.0);
        assertEquals(20.0, p.y);
        assertEquals(100.0, moved.y);
        assertEquals(160.0, moved.y2());
        assertEquals(50.0, p.x2());
        assertEquals(30.0, p.z2());
        assertSame(it, moved.item);
        assertEquals(p, p.copy());
        assertEquals("spun", p.turn());
        assertTrue(p.rotated());
        assertEquals("none", p.withL(60.0).withW(40.0).turn());
        assertEquals("end", p.withL(30.0).withW(40.0).withH(60.0).turn());
        assertEquals("side", p.withL(60.0).withW(30.0).withH(40.0).turn());
        assertEquals("unchecked", p.access);
        assertEquals(1.0, p.support);
        assertEquals(0, p.on.length);
        assertSame(more, p.withItem(more).item);

        Truck truck = new Truck(600, 240, 240);
        assertEquals(Models.INF, truck.maxWeight);
        assertEquals(240.0, truck.doorW());
        assertEquals(200.0, truck.withDoorWidth(200.0).doorW());
        assertEquals(240.0, truck.withDoorWidth(300.0).doorW());
        assertEquals(truck, truck.copy());
        Obstacle well = new Obstacle("Well", 300, 0, 0, 100, 30, 20, "wheel_well");
        assertTrue(well.solid());
        assertFalse(well.bears());
        assertNull(well.maxLoad());
        assertEquals(60000.0, well.volume());
        assertEquals(1, truck.withObstacles(List.of(well)).obstacles.size());
        assertEquals(600.0 * 240 * 240 - 60000.0, truck.withObstacles(List.of(well)).usableVolume());

        PackResult res = new PackResult(truck, new ArrayList<>(List.of(p)));
        PackResult flipped = res.withPlacements(List.of(moved));
        assertEquals(1, res.placements.size());
        assertSame(p, res.placements.get(0));
        assertSame(moved, flipped.placements.get(0));
        assertSame(res.unplaced, flipped.unplaced);
        assertNotSame(res, res.copy());
        assertEquals(72000.0, res.usedVolume());
        assertEquals(5.0, res.usedWeight());
        assertEquals(50.0, res.loadLength());
        assertEquals(0.0, new PackResult(truck).loadLength());
        assertEquals(72000.0 / (600.0 * 240 * 240), res.volumeUtilization());
        assertEquals(List.of(List.of(1.0, 10.0, 20.0, 0.0, 40.0, 60.0, 30.0)), res.signature());
        assertFalse(res.signature().equals(flipped.signature()));
        assertEquals(new Unplaced(0, it, 3, "space"), new Unplaced(0, it, 1, "space").withCount(3));
    }

    @Test
    void constants() {
        assertEquals(1e-6, Models.EPS);
        assertEquals(List.of("any", "upright", "fixed"), Models.ROTATIONS);
        assertEquals(List.of("any", "floor", "top"), Models.PLACEMENTS);
        assertEquals(List.of("length", "width", "height"), Models.AXES);
        assertEquals("*", Models.ANY);
        assertEquals(List.of("carton", "pallet", "crate", "long", "appliance", "furniture", "irregular"),
                Models.FREIGHT_TYPES);
        assertEquals(new ArrayList<>(Models.MODE_LABELS.keySet()), Models.MODES);
        assertEquals("Balanced overall optimization", Models.MODE_LABELS.get("balanced"));
        assertEquals("Maximum volume utilization", Models.MODE_LABELS.get("max_volume"));
        assertEquals(List.of("wheel_well", "refrigeration_unit", "beam", "shelf", "raised_floor", "obstruction",
                "keep_clear"), Models.OBSTACLE_KINDS);
    }

    @Test
    void lengthsAndSizesInTexts() {
        List<Object> got = new ArrayList<>();
        for (Object o : Py.list(REF.get("formats"))) {
            double x = ((Number) Py.list(o).get(0)).doubleValue();
            got.add(Py.listOf(x, Instructions.fmtLength(x), Instructions.fmtLength(x, "in"), Instructions.fmtSize(x),
                    Instructions.fmtSize(x, "in"), Instructions.num(x)));
        }
        Golden.assertSame(REF.get("formats"), got, 0.0);
    }

    @Test
    void ordersAndSetsThatAreNotComplete() {
        for (Map<String, Object> r : Py.maps(REF.get("together"))) {
            List<ItemType> items = EngineCases.items(r.get("items"));
            Map<Integer, Integer> loaded = pairs(r.get("loaded"));
            Map<Integer, Integer> firstStep = r.get("first_step") == null ? null : pairs(r.get("first_step"));
            Set<String> exempt = Set.copyOf(EngineCases.texts(r.get("exempt")));
            List<ProductSet> sets = EngineCases.productSets(r.get("sets"));
            List<Object> groups = new ArrayList<>();
            for (Verify.GroupGap g : Verify.incompleteGroups(items, loaded, firstStep, exempt)) {
                groups.add(Py.listOf(g.group(), (long) g.step(), (long) g.have(), (long) g.want()));
            }
            Golden.assertSame(r.get("incomplete_groups"), groups, 0.0);
            List<Object> counts = new ArrayList<>();
            for (Verify.SetCount c : Verify.setCounts(sets, items, loaded)) {
                List<Object> have = new ArrayList<>();
                c.have().forEach((k, v) -> have.add(Py.listOf(k, (long) v)));
                counts.add(Py.listOf(c.set().name(), have, (long) c.complete()));
            }
            Golden.assertSame(r.get("set_counts"), counts, 0.0);
            List<Object> gaps = new ArrayList<>();
            for (Verify.SetGap g : Verify.incompleteSets(sets, items, loaded, firstStep)) {
                gaps.add(Py.listOf(g.set().name(), (long) g.step(), g.detail()));
            }
            Golden.assertSame(r.get("incomplete_sets"), gaps, 0.0);
        }
    }

    @Test
    void unitsInTheOrderOfTheFirstEngineVersion() {
        for (Object o : Py.list(REF.get("expand"))) {
            List<Object> row = Py.list(o);
            List<Object> got = new ArrayList<>();
            for (Packer.ItemUnit u : Packer.expand(EngineCases.items(row.get(0)), Packer.STRATEGIES.get(Py.s(row.get(1))))) {
                got.add(Py.listOf(u.item().itemId, (long) u.unit()));
            }
            Golden.assertSame(row.get(2), got, 0.0);
        }
    }

    private static Map<Integer, Integer> pairs(Object rows) {
        Map<Integer, Integer> out = new LinkedHashMap<>();
        for (Object o : Py.list(rows)) {
            List<Object> row = Py.list(o);
            out.put(((Number) row.get(0)).intValue(), ((Number) row.get(1)).intValue());
        }
        return out;
    }
}
