package com.warehousecube.core;

import static com.warehousecube.core.WarehouseCases.assertOutcome;
import static com.warehousecube.core.WarehouseCases.assertSame;
import static com.warehousecube.core.WarehouseCases.copy;
import static com.warehousecube.core.WarehouseCases.outcome;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The warehouse records against the reference results in {@code golden/core/warehouse_*.json}
 * (written by {@code parity/make_core_warehouse_golden.py}). Whole documents are compared,
 * exactly: order of keys, whole numbers versus floats, every text. The clock is fixed, so
 * time stamps are compared too.
 */
class WarehouseReferenceTest {
    @BeforeEach
    void fixedClock() {
        WarehouseCases.resetClock();
    }

    @AfterEach
    void realClock() {
        WarehouseCases.systemClock();
    }

    private static List<Map<String, Object>> cases(String file) {
        return Py.maps(Golden.load("core/warehouse_" + file + ".json"));
    }

    @Test
    void constants() {
        Map<String, Object> actual = Py.dict(
                "PACKING", Warehouse.PACKING, "LOADING", Warehouse.LOADING, "PACKING_LABELS", Warehouse.PACKING_LABELS,
                "LOADING_LABELS", Warehouse.LOADING_LABELS, "SOURCES", Warehouse.SOURCES, "EXCEPTIONS", Warehouse.EXCEPTIONS,
                "STACK_MODES", Warehouse.STACK_MODES, "STRATEGIES", Warehouse.STRATEGIES,
                "PALLET_SETTINGS", Warehouse.PALLET_SETTINGS, "PALLET_DEFAULTS", Warehouse.PALLET_DEFAULTS,
                "LOAD_DEFAULTS", Warehouse.LOAD_DEFAULTS, "MAX_PALLETS", (long) Warehouse.MAX_PALLETS,
                "MAX_VERSIONS", (long) Warehouse.MAX_VERSIONS, "MAX_EVENTS", (long) Warehouse.MAX_EVENTS, "TOL", Warehouse.TOL,
                "ACTIONS", new ArrayList<>(Warehouse.ACTIONS.keySet()));
        Golden.assertSame(Golden.load("core/warehouse_constants.json"), actual, 0.0);
    }

    @Test
    void clockGivesUniversalTimeToTheSecond() {
        WarehouseCases.systemClock();
        assertTrue(Warehouse.now().matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\+00:00"), Warehouse.now());
    }

    @Test
    void labelKeys() {
        List<Map<String, Object>> all = cases("text");
        assertTrue(all.size() > 250);
        for (Map<String, Object> c : all) {
            String where = "label " + com.warehousecube.util.Json.dumps(c.get("in"));
            assertEquals(c.get("key"), Warehouse.keyOf(c.get("in")), where);
            assertEquals(c.get("label"), Warehouse.cleanLabel(c.get("in")), where);
        }
    }

    @Test
    void settings() {
        int n = 0;
        for (Map<String, Object> c : cases("settings")) {
            Object raw = Py.deepCopy(c.get("raw"));
            assertOutcome("settings #" + n + " " + WarehouseCases.clip(com.warehousecube.util.Json.dumps(c.get("raw"))),
                    c.get("out"), outcome(() -> Warehouse.normalizeSettings(Py.truthy(raw) ? Py.map(raw) : null)));
            n++;
        }
        assertTrue(n > 1000);
    }

    @Test
    void pallets() {
        int n = 0;
        for (Map<String, Object> c : cases("pallets")) {
            Object raw = Py.deepCopy(c.get("raw"));
            assertOutcome("pallet #" + n + " " + WarehouseCases.clip(com.warehousecube.util.Json.dumps(c.get("raw"))),
                    c.get("out"), outcome(() -> Warehouse.normalizePallet(Py.truthy(raw) ? Py.map(raw) : null)));
            n++;
        }
        assertTrue(n > 2500);
    }

    @Test
    void prepare() {
        Map<String, Object> file = Golden.loadMap("core/warehouse_prepare.json");
        for (Map<String, Object> c : Py.maps(file.get("cases"))) {
            String where = "prepare " + c.get("name");
            WarehouseCases.resetClock();
            Object raw = Py.deepCopy(c.get("raw"));
            Map<String, Object> res = outcome(() -> Warehouse.prepare(Py.map(raw)));
            assertOutcome(where, c.get("out"), res);
            if (res.containsKey("ok")) {
                Map<String, Object> project = Py.map(res.get("ok"));
                assertSame(where + " (summary)", c.get("inspect"), WarehouseCases.inspect(project, true));
                assertSame(where + " (again)", c.get("again"), Warehouse.prepare(copy(project)));
            }
        }
        int n = 0;
        for (Map<String, Object> c : Py.maps(file.get("normalize"))) {
            String where = "normalize #" + n++;
            Map<String, Object> project = copy(c.get("project"));
            Map<String, Object> res = outcome(() -> Warehouse.normalize(project));
            assertOutcome(where, c.get("notices"), res);
            if (res.containsKey("ok")) {
                assertSame(where + " (project)", c.get("after"), project);
            }
        }
    }

    private static void applyCases(Map<String, Object> bases, List<Map<String, Object>> list, Set<String> messages) {
        for (Map<String, Object> c : list) {
            String where = "action " + c.get("name");
            Map<String, Object> expected = Py.map(c.get("out"));
            if (c.containsKey("gen")) {
                continue;
            }
            Map<String, Object> raw = copy(bases.get(c.get("base")));
            if (Py.truthy(c.get("edits"))) {
                WarehouseCases.edit(raw, Py.dict("ops", c.get("edits")));
            }
            Map<String, Object> actual = WarehouseCases.runApply(raw, c.get("action"), c.get("fits"), c.get("override"),
                    expected.containsKey("inspect"));
            assertOutcome(where, expected, actual);
            if (actual.containsKey("error")) {
                messages.add((String) actual.get("error"));
            }
        }
    }

    @Test
    void actions() {
        Map<String, Object> file = Golden.loadMap("core/warehouse_actions.json");
        Set<String> messages = new HashSet<>();
        applyCases(Py.map(file.get("bases")), Py.maps(file.get("cases")), messages);
        assertTrue(messages.size() > 50, "error messages seen: " + messages.size());
    }

    private static void collectErrors(Object doc, Set<String> into) {
        if (doc instanceof Map<?, ?> m) {
            if (m.get("error") instanceof String e && m.containsKey("kind")) {
                into.add(e);
            }
            m.values().forEach(v -> collectErrors(v, into));
        } else if (doc instanceof List<?> l) {
            l.forEach(v -> collectErrors(v, into));
        }
    }

    /** Every refusal the warehouse records can give is in the reference files (and so compared above). */
    @Test
    void everyRefusalIsCovered() {
        Set<String> seen = new HashSet<>();
        for (String file : List.of("actions", "simulate", "sequences", "import", "direct", "prepare")) {
            collectErrors(Golden.load("core/warehouse_" + file + ".json"), seen);
        }
        List<String> parts = List.of(
                "There is no pallet with the label or barcode '", " already exists. Every physical pallet needs its own label.",
                " already belongs to another pallet.", "A project holds up to 2,000 pallets.",
                "unloaded before adding boxes to it.", "unloaded before taking boxes off it.", "unloaded before removing it.",
                "unloaded before renaming it.", "unloaded before reopening it.", "unloaded before rearranging it.",
                " holds 20 of B, not 21.", "The number of boxes must be a whole number.",
                "The number of boxes must be a whole number, 1 or more.", "The number of layers must be a whole number.",
                "That freight record is not in the freight list.", "The packed quantity must be a whole number.",
                ": the packed quantity must be between 0 and ", " boxes are on pallets, so at least that many are packed.",
                "Choose at least one order.", "The packing status is Packed or In Packing.", "A pallet needs a label.",
                " is empty: there is nothing to mark as packed.", "Choose two different pallets.",
                "Another pallet is recorded as loaded on top of ", " is not recorded as loaded.",
                " is recorded as standing on ", "There is no proposed arrangement for ",
                " changed after the arrangement was proposed. Optimize the pallet again.", " is not part of a stack.",
                " is recorded as loaded. Record its unloading first.", "The random seed must be a whole number.",
                "Every box is on a pallet already: there is nothing to simulate.",
                "A simulated pallet is recorded as loaded. Record its unloading first.", "That action is not known.",
                "would break the freight count: Pallet label ", " holds freight that is not in the freight list.",
                " is marked empty but holds boxes.", " boxes are assigned to pallets, but only ",
                " boxes are on pallets, but only ", " boxes are recorded as packed, but only ",
                "That change was not made because it would change the number of boxes.",
                "Pallets of this project are recorded as loaded. Import the file as an update, or record the unloading first.",
                "Duplicate freight assignment: after this update ", " (order SO-",
                "Nothing was imported because the freight count would not add up: ",
                "Only 0 boxes of ", "Only 1 box of A is not on a pallet yet. A box cannot be on two pallets.");
        for (String part : parts) {
            assertTrue(seen.stream().anyMatch(m -> m.contains(part)), "no reference case for: " + part);
        }
    }

    private static Map<String, Object> manyPallets(int n) {
        List<Object> pallets = new ArrayList<>();
        for (int i = 0; i < Math.min(n, 1999); i++) {
            pallets.add(Py.dict("label", String.format("P-%04d", i)));
        }
        if (n == 2000) {
            pallets.add(Py.dict("label", "last"));
        }
        for (int i = 0; i < n - 2000 + 1 && n > 2000; i++) {
            pallets.add(Py.dict("label", "Q-" + i));
        }
        Map<String, Object> line = Py.dict("id", "f-A", "sku", "A", "name", "Carton A", "length_cm", 60.0, "width_cm", 40.0,
                "height_cm", 30.0, "weight_kg", 10.0, "quantity", 50L, "qty_packed", 0L, "destination", "Columbus, OH",
                "order_number", "SO-1");
        return Py.dict("lines", Py.listOf(line), "pallets", pallets);
    }

    @Test
    void simulate() {
        Map<String, Object> bases = Py.map(Golden.loadMap("core/warehouse_actions.json").get("bases"));
        List<Map<String, Object>> list = Py.maps(Golden.loadMap("core/warehouse_simulate.json").get("cases"));
        applyCases(bases, list, new HashSet<>());
        int generated = 0;
        for (Map<String, Object> c : list) {
            if (!c.containsKey("gen")) {
                continue;
            }
            generated++;
            String where = "action " + c.get("name");
            Map<String, Object> raw = manyPallets((int) (long) Py.i(Py.map(c.get("gen")).get("pallets")));
            WarehouseCases.resetClock();
            Map<String, Object> res = outcome(() -> WarehouseCases.resultDoc(Warehouse.apply(raw, Py.map(c.get("action")))));
            if (res.containsKey("ok") && Py.map(Py.map(c.get("out")).get("ok")).containsKey("sha1")) {
                Map<String, Object> doc = Py.map(res.get("ok"));
                List<Object> pallets = Py.list(Py.map(doc.get("project")).get("pallets"));
                res = Py.dict("ok", Py.dict("message", doc.get("message"), "n", (long) pallets.size(),
                        "sha1", WarehouseCases.digest(doc.get("project")), "last", pallets.get(pallets.size() - 1)));
            }
            assertOutcome(where, c.get("out"), res);
        }
        assertEquals(3, generated);
    }

    @Test
    void sequences() {
        int steps = 0;
        for (Map<String, Object> seq : cases("sequences")) {
            WarehouseCases.resetClock();
            Map<String, Object> project = Warehouse.prepare(copy(seq.get("raw")));
            int i = 0;
            for (Map<String, Object> step : Py.maps(seq.get("steps"))) {
                String where = "sequence '" + seq.get("name") + "' step " + i++ + " "
                        + WarehouseCases.clip(com.warehousecube.util.Json.dumps(step.get("action")));
                Map<String, Object> current = project;
                Map<String, Object> res = outcome(() -> Warehouse.apply(current, copy(step.get("action")),
                        WarehouseCases.extras(step.get("fits"), null)));
                steps++;
                if (step.containsKey("message")) {
                    if (!res.containsKey("ok")) {
                        throw new AssertionError(where + ": expected '" + step.get("message") + "' but got " + res);
                    }
                    Warehouse.Result r = (Warehouse.Result) res.get("ok");
                    project = r.project();
                    assertEquals(step.get("message"), r.message(), where);
                    if (step.containsKey("project")) {
                        assertSame(where + " (project)", step.get("project"), project);
                        Map<String, Object> ins = WarehouseCases.inspect(project, false);
                        for (String k : List.of("views", "totals", "account", "order_rows", "units")) {
                            assertSame(where + " (" + k + ")", step.get(k), ins.get(k));
                        }
                    }
                    assertEquals(step.get("sha1"), WarehouseCases.digest(project), where + " (fingerprint of the project)");
                } else {
                    Map<String, Object> expected = new LinkedHashMap<>(step);
                    expected.remove("action");
                    expected.remove("fits");
                    assertOutcome(where, expected, res);
                }
            }
        }
        assertTrue(steps > 1100, "steps: " + steps);
    }

    @Test
    void imports() {
        for (Map<String, Object> c : cases("import")) {
            String where = "import " + c.get("name");
            WarehouseCases.resetClock();
            Object raw = Py.deepCopy(c.get("raw"));
            List<Map<String, Object>> lines = Py.maps(Py.deepCopy(c.get("lines")));
            List<Map<String, Object>> pallets = Py.maps(Py.deepCopy(c.get("pallets")));
            Map<String, Object> res = outcome(() -> WarehouseCases.resultDoc(
                    Warehouse.mergeImport(Py.map(raw), lines, pallets, (String) c.get("mode"))));
            assertOutcome(where, c.get("out"), res);
            if (res.containsKey("ok")) {
                assertSame(where + " (summary)", c.get("inspect"),
                        WarehouseCases.inspect(Py.map(Py.map(res.get("ok")).get("project")), false));
            }
        }
    }

    private static Set<String> set(Object list) {
        Set<String> out = new HashSet<>();
        for (Object v : Py.list(list)) {
            out.add((String) v);
        }
        return out;
    }

    @Test
    void direct() {
        Map<String, Object> file = Golden.loadMap("core/warehouse_direct.json");
        Map<String, Object> rich = Warehouse.prepare(copy(file.get("base")));
        int n = 0;
        for (Map<String, Object> c : Py.maps(file.get("cases"))) {
            Map<String, Object> args = Py.map(c.get("args"));
            String name = (String) c.get("name");
            String where = "direct #" + n++ + " " + name + " " + com.warehousecube.util.Json.dumps(args);
            WarehouseCases.resetClock();
            Map<String, Object> p = copy(rich);
            List<Map<String, Object>> pallets = Py.maps(p.get("pallets"));
            Map<String, Object> at = args.containsKey("index") ? pallets.get((int) (long) Py.i(args.get("index")))
                    : args.containsKey("pallet") ? Py.map(args.get("pallet")) : null;
            Map<String, Object> res = outcome(() -> switch (name) {
                case "find" -> Warehouse.find(p, args.get("label")).get("label");
                case "base_of" -> Warehouse.baseOf(p, at);
                case "contents_key" -> Warehouse.contentsKey(p, at);
                case "view" -> Warehouse.view(p, at);
                case "view_assigned" -> Warehouse.view(p, at, null, set(args.get("assigned")));
                case "loading_status" -> Warehouse.loadingStatus(at, set(args.get("assigned")));
                case "next_label" -> Warehouse.nextLabel(p, (String) args.get("prefix"));
                case "new_pallet" -> Warehouse.newPallet(p, args.get("label"), copy(args.get("fields")));
                case "count" -> Warehouse.count(args.get("value"));
                case "count_what" -> Warehouse.count(args.get("value"), (String) args.get("what"));
                case "line" -> Warehouse.line(p, args.get("line_id")).get("id");
                case "event" -> {
                    Warehouse.event(p, (String) args.get("kind"), (String) args.get("text"), Py.map(args.get("more")));
                    yield null;
                }
                case "lines_by_id" -> new ArrayList<>(Warehouse.linesById(p).keySet());
                case "assigned_labels" -> WarehouseCases.sortedList(Warehouse.assignedLabels(p));
                case "unit_assignments" -> Warehouse.unitAssignments(p);
                case "order_rows" -> Warehouse.orderRows(p);
                case "totals" -> Warehouse.totals(p);
                case "account" -> Warehouse.account(p);
                case "on_pallets" -> Warehouse.onPallets(p);
                default -> throw new IllegalStateException("unknown case " + name);
            });
            assertOutcome(where, c.get("out"), res);
            if (Py.b(c.get("changed"))) {
                assertSame(where + " (project)", c.get("project"), p);
            } else {
                assertSame(where + " (project unchanged)", rich, p);
            }
        }
        assertTrue(n > 150);
    }
}
