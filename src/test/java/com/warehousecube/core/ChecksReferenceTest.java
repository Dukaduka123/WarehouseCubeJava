package com.warehousecube.core;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * The application's own checker of coordinates against reference results
 * (parity/make_core_planner_golden.py, part "checks"): the overlap sweep on generated boxes, and
 * the findings on good and bad arrangements, message for message.
 */
class ChecksReferenceTest {

    private static final Map<String, Object> DATA = Golden.loadMap("core/planner_checks.json");

    private static List<double[]> boxes(Object doc) {
        List<double[]> out = new ArrayList<>();
        for (Object b : Py.list(doc)) {
            List<Object> v = Py.list(b);
            double[] box = new double[6];
            for (int k = 0; k < 6; k++) {
                box[k] = ((Number) v.get(k)).doubleValue();
            }
            out.add(box);
        }
        return out;
    }

    @Test
    void overlapSweep() {
        int n = 0;
        for (Map<String, Object> c : Py.maps(DATA.get("overlaps"))) {
            List<Object> pairs = new ArrayList<>();
            for (Checks.Pair p : Checks.overlaps(boxes(c.get("boxes")))) {
                pairs.add(Py.listOf((long) p.first(), (long) p.second()));
            }
            Golden.assertSame(c.get("pairs"), pairs, 0.0);
            n++;
        }
        assertTrue(n >= 8, "cases: " + n);
    }

    @Test
    void findings() {
        int n = 0;
        for (Map<String, Object> c : Py.maps(DATA.get("inspect"))) {
            Map<String, Object> truck = Py.map(c.get("truck"));
            Golden.assertSame(c.get("effective"), CoreCases.truckDoc(Planner.effectiveTruck(truck)), 0.0);
            CoreCases.assertOutcome("arrangement " + n, c.get("out"), CoreCases.outcome(() -> Checks.inspect(truck,
                    Planner.effectiveTruck(truck), Py.maps(c.get("lines")), Py.maps(c.get("rows")),
                    Py.maps(c.get("unplaced")))));
            n++;
        }
        assertTrue(n >= 19, "cases: " + n);
    }

    @Test
    void ownCheckerFindsOverlapBoundsAndDuplicates() {
        Map<String, Object> t = Planner.normalizeTruck(PlannerTest.truck("dry_van_53"));
        List<Map<String, Object>> lines = List.of(Planner.normalizeLine(PlannerTest.line("A", 100, 100, 100, 3, 10.0)));
        List<Map<String, Object>> rows = List.of(
                Py.dict("line", 0L, "unit", 1L, "x", 0L, "y", 0L, "z", 0L, "l", 100L, "w", 100L, "h", 100L),
                Py.dict("line", 0L, "unit", 1L, "x", 50L, "y", 0L, "z", 0L, "l", 100L, "w", 100L, "h", 100L),
                Py.dict("line", 0L, "unit", 2L, "x", 1550L, "y", 0L, "z", 0L, "l", 100L, "w", 100L, "h", 100L));
        List<Object> codes = new ArrayList<>();
        for (Map<String, Object> v : Checks.inspect(t, Planner.effectiveTruck(t), lines, rows, List.of())) {
            codes.add(v.get("code"));
        }
        assertTrue(codes.contains("app_overlap") && codes.contains("app_duplicate") && codes.contains("app_bounds"),
                codes.toString());
    }

    @Test
    void overlapSweepAgreesWithBruteForce() {
        Random rng = new Random(3);
        List<double[]> bs = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            double x = rng.nextDouble() * 900;
            double y = rng.nextDouble() * 200;
            double z = rng.nextDouble() * 200;
            bs.add(new double[] {x, y, z, x + 5 + rng.nextDouble() * 75, y + 5 + rng.nextDouble() * 75,
                    z + 5 + rng.nextDouble() * 75});
        }
        double tol = Checks.TOL;
        Set<String> brute = new TreeSet<>();
        for (int i = 0; i < bs.size(); i++) {
            for (int j = i + 1; j < bs.size(); j++) {
                boolean all = true;
                for (int k = 0; k < 3; k++) {
                    all &= bs.get(i)[k] < bs.get(j)[k + 3] - tol && bs.get(i)[k + 3] > bs.get(j)[k] + tol;
                }
                if (all) {
                    brute.add(i + "," + j);
                }
            }
        }
        Set<String> swept = new TreeSet<>();
        for (Checks.Pair p : Checks.overlaps(bs)) {
            swept.add(p.first() + "," + p.second());
        }
        assertTrue(!brute.isEmpty() && brute.equals(swept));
    }
}
