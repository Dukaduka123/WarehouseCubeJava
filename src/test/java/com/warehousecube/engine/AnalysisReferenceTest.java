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
 * The weight, stability and unloading reports, the loading-time estimate, the free space and the
 * whole assessment of an arrangement, against reference results
 * (parity/make_engine_rest_golden.py). Nothing here depends on the clock; every number is
 * compared exactly.
 */
class AnalysisReferenceTest {

    private static final Map<String, Object> DATA = Golden.loadMap("engine/analysis.json");

    /** Everything that is made of one arrangement, in the parts the reference has. */
    private static Object reportsOf(Map<String, Object> c, List<Object> freight) {
        Map<String, Object> expected = Py.map(c.get("expected"));
        Truck truck = EngineCases.truck(Py.map(c.get("truck")));
        List<ItemType> items = EngineCases.items(freight.get(((Number) c.get("items")).intValue()));
        PackOptions opts = RestCases.options(Py.map(c.get("options")));
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            List<Placement> fresh = EngineCases.placements(c.get("placements"), items);
            out.put("weight_sha1", EngineCases.digest(EngineCases.clean(Analysis.weightReport(truck, fresh, opts))));
            out.put("unloading", Analysis.unloadingReport(fresh, opts));
            out.put("free_space", Optimizer.freeSpace(truck, fresh));
            PackResult res = new PackResult(truck, fresh, "", opts.mode);
            res.totalUnits = fresh.size() + 3;
            res.totalVolume = res.usedVolume() * 1.25;
            Map<String, Object> timing = Analysis.loadingTime(res, opts);
            Map<String, Object> measured = Analysis.measure(res, opts);
            if (expected.containsKey("loading_time")) {
                out.put("loading_time", timing);
                out.put("measure", measured);
            }
            out.put("loading_time_sha1", EngineCases.digest(EngineCases.clean(timing)));
            out.put("measure_sha1", EngineCases.digest(EngineCases.clean(measured)));
            out.put("stability", Analysis.stabilityReport(truck, fresh, opts));
            List<Object> flags = new ArrayList<>();
            for (Placement p : fresh) {
                flags.add(new ArrayList<Object>(p.flags));
            }
            out.put("flags", EngineCases.digest(flags));
            PackResult assessed = Optimizer.assess(truck, EngineCases.placements(c.get("placements"), items), opts,
                    RestCases.unplaced(c.get("unplaced"), items), Py.s(c.get("strategy")));
            out.put("assess", RestCases.resultDoc(assessed, expected.get("assess")));
        } catch (IndexOutOfBoundsException e) {
            return RestCases.errorDoc(e);
        }
        return EngineCases.clean(out);
    }

    @Test
    void reportsOnManyArrangements() {
        List<Object> freight = Py.list(DATA.get("freight"));
        int n = RestCases.replay("analysis.json", Py.list(DATA.get("cases")), c -> reportsOf(c, freight));
        assertTrue(n >= 600, "cases: " + n);
    }

    @Test
    void weightClasses() {
        List<Object> rows = Py.list(DATA.get("weight_class"));
        assertTrue(rows.size() >= 70);
        for (Object row : rows) {
            List<Object> r = Py.list(row);
            assertEquals(r.get(2), Analysis.weightClass(EngineCases.num(r.get(0)), EngineCases.num(r.get(1))),
                    "weight " + r.get(0) + " of " + r.get(1));
        }
    }

    @Test
    void balanceScores() {
        List<Object> rows = Py.list(DATA.get("balance_score"));
        assertTrue(rows.size() >= 60);
        for (Object row : rows) {
            List<Object> r = Py.list(row);
            Map<String, Object> weight = r.get(0) == null ? null : Py.map(r.get(0));
            Golden.assertSame(r.get(1), Analysis.balanceScore(weight), 0.0);
        }
    }

    @Test
    void constants() {
        Golden.assertSame(DATA.get("score_weights"), new LinkedHashMap<String, Object>(Analysis.SCORE_WEIGHTS), 0.0);
        Golden.assertSame(DATA.get("constants"), Py.listOf(Analysis.LATERAL_WARN, Analysis.LATERAL_DANGER,
                Analysis.LONGITUDINAL_WARN, Analysis.LONGITUDINAL_DANGER, Analysis.HIGH_COG_SHARE, Analysis.LIGHT_SHARE,
                Analysis.MEDIUM_SHARE, Analysis.LIGHT_KG, Analysis.MEDIUM_KG), 0.0);
    }
}
