package com.warehousecube.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The search over packing variants, the ranking of finished plans and the entry points built on
 * them, against reference results (parity/make_engine_rest_golden.py).
 *
 * <p>Every search has a time limit of 600 seconds where the slowest needs about one: the
 * reference results were only written after checking, search by search, that every variant was
 * run and nothing was left behind for lack of time. The number of variants run is part of what is
 * compared here, so a search cut short would fail. Only {@code elapsed} is not compared.
 */
class OptimizerReferenceTest {

    private static Map<String, Object> more() {
        return Golden.loadMap("engine/optimizer_more.json");
    }

    @Test
    void variantsForEveryObjectiveAndKindOfFreight() {
        List<Object> cases = Py.list(Golden.load("engine/variants.json"));
        int n = RestCases.replay("variants.json", cases, c -> {
            try {
                List<Object> out = new ArrayList<>();
                for (Variant v : Optimizer.buildVariants(RestCases.options(Py.map(c.get("options"))),
                        EngineCases.items(c.get("items")))) {
                    out.add(RestCases.variantDoc(v));
                }
                return out;
            } catch (IllegalArgumentException e) {
                return RestCases.errorDoc(e);
            }
        });
        assertTrue(n >= 200, "cases: " + n);
    }

    @Test
    void wholeSearches() {
        List<Object> cases = Py.list(Golden.load("engine/optimize.json"));
        int n = RestCases.replay("optimize.json", cases, c -> {
            try {
                Optimization o = Optimizer.optimize(EngineCases.truck(Py.map(c.get("truck"))),
                        EngineCases.items(c.get("items")), RestCases.options(Py.map(c.get("options"))));
                return RestCases.optimizationDoc(o, c.get("expected"));
            } catch (IllegalArgumentException e) {
                return RestCases.errorDoc(e);
            }
        });
        assertTrue(n >= 230, "cases: " + n);
    }

    @Test
    void severalObjectivesSideBySide() {
        int n = RestCases.replay("compare", Py.list(more().get("compare")), c -> {
            Optimization o = Optimizer.compare(EngineCases.truck(Py.map(c.get("truck"))),
                    EngineCases.items(c.get("items")), RestCases.options(Py.map(c.get("options"))),
                    EngineCases.texts(c.get("modes")));
            return RestCases.optimizationDoc(o, c.get("expected"));
        });
        assertTrue(n >= 9);
    }

    @Test
    void addingFreightToALoad() {
        int n = RestCases.replay("extend", Py.list(more().get("extend")), c -> {
            try {
                List<ItemType> items = EngineCases.items(c.get("items"));
                List<Placement> standing = new ArrayList<>();
                for (Object row : Py.list(c.get("standing"))) {
                    List<Object> r = Py.list(row);
                    int line = EngineCases.whole(r.get(0));
                    // a line that is not in the list still needs an item to stand for it
                    ItemType item = line >= 0 && line < items.size() ? items.get(line) : items.get(0);
                    standing.add(new Placement(standing.size() + 1, item, EngineCases.whole(r.get(1)),
                            EngineCases.num(r.get(2)), EngineCases.num(r.get(3)), EngineCases.num(r.get(4)),
                            EngineCases.num(r.get(5)), EngineCases.num(r.get(6)), EngineCases.num(r.get(7)), line));
                }
                Optimization o = Optimizer.extend(EngineCases.truck(Py.map(c.get("truck"))), standing, items,
                        RestCases.options(Py.map(c.get("options"))));
                return RestCases.optimizationDoc(o, c.get("expected"));
            } catch (IllegalArgumentException e) {
                return RestCases.errorDoc(e);
            }
        });
        assertTrue(n >= 20, "cases: " + n);
    }

    @Test
    void onePassThatKeepsOrdersAndSetsWhole() {
        int n = RestCases.replay("plan_pass", Py.list(more().get("plan_pass")), c -> {
            List<ItemType> items = EngineCases.items(c.get("items"));
            List<Placement> standing = c.get("standing") == null ? null : EngineCases.placements(c.get("standing"), items);
            PackResult res = Optimizer.planPass(EngineCases.truck(Py.map(c.get("truck"))), items,
                    RestCases.options(Py.map(c.get("options"))), EngineCases.variant(Py.map(c.get("variant"))), null, null,
                    standing);
            return RestCases.resultDoc(res, c.get("expected"));
        });
        assertTrue(n >= 27, "cases: " + n);
    }

    @Test
    void theEntryPointOfTheFirstVersion() {
        for (boolean throughPacker : new boolean[] {false, true}) {
            int n = RestCases.replay("pack", Py.list(more().get("pack")), c -> {
                try {
                    Truck truck = EngineCases.truck(Py.map(c.get("truck")));
                    List<ItemType> items = EngineCases.items(c.get("items"));
                    List<String> strategies = EngineCases.texts(c.get("strategies"));
                    PackOptions options = RestCases.optionsOrNull(c.get("options"));
                    PackResult res = throughPacker ? Packer.pack(truck, items, strategies, options)
                            : Optimizer.pack(truck, items, strategies, options);
                    return RestCases.resultDoc(res, c.get("expected"));
                } catch (IllegalArgumentException e) {
                    return RestCases.errorDoc(e);
                }
            });
            assertTrue(n >= 6);
        }
    }

    @Test
    void rankingForEveryObjective() {
        int n = RestCases.replay("rank", Py.list(more().get("rank")), c -> {
            Optimization o = Optimizer.optimize(EngineCases.truck(Py.map(c.get("truck"))),
                    EngineCases.items(c.get("items")), RestCases.options(Py.map(c.get("options"))));
            List<PackResult> alts = o.alternatives;
            assertEquals(((Number) c.get("count")).intValue(), alts.size());
            List<PackResult> reversed = new ArrayList<>(alts);
            java.util.Collections.reverse(reversed);
            Map<String, Object> orders = new LinkedHashMap<>();
            List<String> modes = new ArrayList<>(Models.MODES);
            modes.add("something else");
            for (String mode : modes) {
                for (boolean back : new boolean[] {false, true}) {
                    List<Object> order = new ArrayList<>();
                    for (PackResult r : Optimizer.rank(mode, back ? reversed : alts)) {
                        int at = -1;
                        for (int i = 0; i < alts.size(); i++) {
                            if (alts.get(i) == r) {
                                at = i;
                                break;
                            }
                        }
                        order.add((long) at);
                    }
                    orders.put(mode + " / " + (back ? "reversed" : "as ranked"), order);
                }
            }
            return orders;
        });
        assertTrue(n >= 5);
        assertTrue(Optimizer.rank("balanced", new ArrayList<>()).isEmpty());
    }

    @Test
    void freightAndTrailersThatAreRefused() {
        int n = RestCases.replay("errors", Py.list(more().get("errors")), c -> {
            try {
                Optimizer.optimize(EngineCases.truck(Py.map(RestCases.revive(c.get("truck")))),
                        EngineCases.items(RestCases.revive(c.get("items"))), RestCases.options(Py.map(c.get("options"))));
                return "accepted";
            } catch (IllegalArgumentException e) {
                return RestCases.errorDoc(e);
            }
        });
        assertTrue(n >= 50, "cases: " + n);
    }

    @Test
    void structuresThatTouchAreFine() {
        List<Obstacle> obstacles = List.of(
                new Obstacle("Well", 100, 0, 0, 50, 30, 20, "wheel_well", false, null, false, true),
                new Obstacle("Next", 150, 0, 0, 50, 30, 20, "wheel_well", false, null, false, true),
                new Obstacle("Up", 100, 0, 20, 50, 30, 20, "wheel_well", false, null, false, true));
        Truck truck = new Truck(600, 240, 240, Models.INF, "", null, null, null, null, null, null, null, obstacles);
        Optimizer.checkObstacles(truck);
    }

    @Test
    void anObjectiveSetAfterwardsIsCheckedByTheSearch() {
        PackOptions opts = new PackOptions();
        opts.mode = "zz";
        IllegalArgumentException e = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> Optimizer.optimize(new Truck(300, 200, 200), List.of(), opts));
        assertEquals("Unknown optimization mode 'zz'.", e.getMessage());
    }

    @Test
    void everyNameTheEngineOffers() {
        assertEquals("3.0.0", Engine.ENGINE_VERSION);
        assertEquals(Optimizer.ENGINE_VERSION, Engine.ENGINE_VERSION);
        assertSame(Models.MODES, Engine.MODES);
        assertSame(Packer.STRATEGIES, Engine.STRATEGIES);
        Truck truck = new Truck(300, 200, 200);
        List<ItemType> items = List.of(new ItemType("A", "Box", 60, 40, 40, 5.0, 12));
        PackOptions opts = PackOptions.builder().mode("max_volume").timeLimit(600).build();
        Optimization viaFacade = Engine.optimize(truck, items, opts);
        Optimization direct = Optimizer.optimize(truck, items, opts);
        Golden.assertSame(RestCases.optimizationDoc(direct, null), RestCases.optimizationDoc(viaFacade, null), 0.0,
                RestCases.ELAPSED);
        assertEquals(viaFacade.variantsTotal, viaFacade.variantsRun);
    }
}
