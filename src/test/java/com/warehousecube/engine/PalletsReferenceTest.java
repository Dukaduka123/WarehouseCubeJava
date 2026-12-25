package com.warehousecube.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Handling units (pallets, crates, cartons) against reference results
 * (parity/make_engine_rest_golden.py).
 *
 * <p>Units of mixed products are found by the search over packing variants. Each such search has
 * a time limit of 600 seconds, and the reference results were only written after checking that
 * every one of them ran all its variants.
 */
class PalletsReferenceTest {

    private static final Map<String, Object> DATA = Golden.loadMap("engine/pallets.json");
    private static final double TIME_LIMIT = 600.0;

    static Pallets.Packaging packaging(Map<String, Object> d) {
        Pallets.Inner inner = null;
        if (d.get("inner") != null) {
            List<Object> i = Py.list(d.get("inner"));
            inner = new Pallets.Inner(EngineCases.num(i.get(0)), EngineCases.num(i.get(1)), EngineCases.num(i.get(2)));
        }
        return new Pallets.Packaging(Py.s(d.get("name")), Py.s(d.get("kind")), EngineCases.num(d.get("length")),
                EngineCases.num(d.get("width")), EngineCases.num(d.get("height")), inner, EngineCases.num(d.get("tare")),
                EngineCases.num(d.get("max_height")), EngineCases.num(d.get("max_gross")),
                EngineCases.num(d.get("overhang")), Py.s(d.get("pattern")));
    }

    private static Map<String, Object> unitDoc(Pallets.Unit u, Object expected) {
        List<Object> rows = new ArrayList<>();
        for (Placement p : u.placements) {
            rows.add(EngineCases.prow(p));
        }
        Object cleanRows = EngineCases.clean(rows);
        Map<String, Object> d = new LinkedHashMap<>();
        List<Object> counts = new ArrayList<>();
        u.counts.forEach((line, n) -> counts.add(Py.listOf((long) line, (long) n)));
        d.put("counts", counts);
        d.put("length", u.length);
        d.put("width", u.width);
        d.put("height", u.height);
        d.put("weight", u.weight);
        d.put("pattern", u.pattern);
        d.put("layers", RestCases.boxed(u.layers));
        d.put("copies", (long) u.copies);
        d.put("notes", RestCases.texts(u.notes));
        d.put("metrics", u.metrics);
        d.put("placements_sha1", EngineCases.digest(cleanRows));
        Map<String, Object> wanted = expected == null ? Map.of() : Py.map(expected);
        d.put("result", RestCases.resultDoc(u.result, wanted.get("result")));
        if (wanted.containsKey("placements")) {
            d.put("placements", cleanRows);
        }
        return Py.map(EngineCases.clean(d));
    }

    private static Map<String, Object> buildDoc(Pallets.Build b, Map<String, Object> expected) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("truck", RestCases.truckDoc(b.truck));
        List<Object> wanted = Py.list(expected.get("units"));
        List<Object> units = new ArrayList<>();
        for (int i = 0; i < b.units.size(); i++) {
            units.add(unitDoc(b.units.get(i), i < wanted.size() ? wanted.get(i) : null));
        }
        d.put("units", units);
        List<Object> left = new ArrayList<>();
        for (Pallets.Left x : b.left) {
            left.add(Py.listOf((long) x.line(), (long) x.count(), x.reason()));
        }
        d.put("left", left);
        return d;
    }

    @Test
    void unitsForManyKindsOfPackagingAndFreight() {
        int n = RestCases.replay("pallets.json build", Py.list(DATA.get("build")), c -> {
            Pallets.Build b = Pallets.build(packaging(Py.map(c.get("packaging"))), EngineCases.items(c.get("items")),
                    Py.b(c.get("mixed")), RestCases.optionsOrNull(c.get("options")), TIME_LIMIT);
            return buildDoc(b, Py.map(c.get("expected")));
        });
        assertTrue(n >= 300, "cases: " + n);
    }

    @Test
    void theSpaceAUnitIsPlannedIn() {
        int n = RestCases.replay("pallets.json space", Py.list(DATA.get("space")), c -> {
            Pallets.Space s = Pallets.space(packaging(Py.map(c.get("packaging"))));
            Pallets.Region r = s.region();
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("truck", RestCases.truckDoc(s.truck()));
            d.put("region", Py.listOf(r.xFrom(), r.xTo(), r.yFrom(), r.yTo(), r.floor()));
            return d;
        });
        assertTrue(n >= 17, "cases: " + n);
    }

    @Test
    void packagingThatIsRefused() {
        int n = RestCases.replay("pallets.json errors", Py.list(DATA.get("errors")), c -> {
            try {
                Pallets.checkPackaging(packaging(Py.map(c.get("packaging"))));
                return "accepted";
            } catch (IllegalArgumentException e) {
                return RestCases.errorDoc(e);
            }
        });
        assertTrue(n >= 18, "cases: " + n);
    }

    @Test
    void optionsForBuildingAUnit() {
        List<Object> cases = Py.list(DATA.get("unit_options"));
        assertTrue(cases.size() >= 5);
        for (Object o : cases) {
            Map<String, Object> c = Py.map(o);
            PackOptions got = Pallets.unitOptions(RestCases.optionsOrNull(c.get("options")),
                    EngineCases.num(c.get("time_limit")));
            Golden.assertSame(c.get("expected"), RestCases.optionsDoc(got), 0.0);
        }
        Golden.assertSame(RestCases.optionsDoc(Pallets.unitOptions(null, 2.0)), RestCases.optionsDoc(Pallets.unitOptions(null)),
                0.0);
    }

    @Test
    void constants() {
        Map<String, Object> k = Py.map(DATA.get("constants"));
        assertEquals(k.get("kinds"), Pallets.KINDS);
        assertEquals(k.get("patterns"), Pallets.PATTERNS);
        assertEquals(k.get("eps"), Pallets.EPS);
        assertEquals(((Number) k.get("max_units")).intValue(), Pallets.MAX_UNITS);
    }
}
