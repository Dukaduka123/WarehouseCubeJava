package com.warehousecube.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The helpers against reference values produced by the original application's runtime. */
class FoundationTest {
    private static Map<String, Object> golden() throws Exception {
        try (var in = FoundationTest.class.getResourceAsStream("/golden/util/foundation.json")) {
            return Py.map(Json.loads(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
        }
    }

    @Test
    void numbersAreWrittenAndRoundedAsInTheReference() throws Exception {
        for (Object rowObject : Py.list(golden().get("floats"))) {
            List<Object> row = Py.list(rowObject);
            double x = Double.parseDouble((String) row.get(0));
            assertEquals(row.get(1), Py.repr(x), "repr of " + row.get(0));
            assertEquals(Py.f(row.get(2)), Py.round(x, 2), "round 2 of " + row.get(1));
            assertEquals(Py.f(row.get(3)), Py.round(x, 4), "round 4 of " + row.get(1));
            assertEquals(row.get(4), Py.fixed(x, 2), ".2f of " + row.get(1));
            assertEquals(row.get(5), Py.grouped(x, 1), ",.1f of " + row.get(1));
            assertEquals(row.get(6), Py.general(x), "g of " + row.get(1));
            if (row.get(7) != null) {
                assertEquals(Py.i(row.get(7)), Py.round(x), "round of " + row.get(1));
            }
        }
    }

    @Test
    void jsonIsWrittenAsInTheReference() throws Exception {
        List<Object> forms = Py.list(golden().get("json"));
        Object doc = Json.loads((String) forms.get(0));
        assertEquals(forms.get(0), Json.dumps(doc));
        assertEquals(forms.get(1), Json.dumps(doc, Json.style().indent(1)));
        assertEquals(forms.get(2), Json.dumps(doc, Json.style().compact()));
        assertEquals(forms.get(3), Json.dumps(doc, Json.style().sortKeys()));
    }

    @Test
    void theRandomGeneratorRepeatsTheReferenceSequences() throws Exception {
        for (Map.Entry<String, Object> e : Py.map(golden().get("random")).entrySet()) {
            PyRandom r = new PyRandom(Long.parseLong(e.getKey()));
            Map<String, Object> want = Py.map(e.getValue());
            for (Object hex : Py.list(want.get("random"))) {
                assertEquals(Double.parseDouble((String) hex), r.random(), "seed " + e.getKey());
            }
            assertEquals(want.get("shuffle57"), shuffled(r, 57), "seed " + e.getKey());
            assertEquals(want.get("shuffle7"), shuffled(r, 7), "seed " + e.getKey());
            for (Object v : Py.list(want.get("randint"))) {
                assertEquals(Py.i(v), (long) r.randInt(3, 900), "seed " + e.getKey());
            }
        }
    }

    @Test
    void floatFloorDivisionAndRemainderMatchTheReference() throws Exception {
        try (var in = FoundationTest.class.getResourceAsStream("/golden/util/floordiv.json")) {
            for (Object rowObject : Py.list(Json.loads(new String(in.readAllBytes(), StandardCharsets.UTF_8)))) {
                List<Object> row = Py.list(rowObject);
                double a = Double.parseDouble((String) row.get(0));
                double b = Double.parseDouble((String) row.get(1));
                assertEquals(Double.parseDouble((String) row.get(2)), Py.floorDiv(a, b), row.get(0) + " // " + row.get(1));
                assertEquals(Double.parseDouble((String) row.get(3)), Py.mod(a, b), row.get(0) + " % " + row.get(1));
            }
        }
    }

    private static List<Object> shuffled(PyRandom r, int n) {
        List<Object> order = new ArrayList<>();
        for (long i = 0; i < n; i++) {
            order.add(i);
        }
        r.shuffle(order);
        return order;
    }
}
