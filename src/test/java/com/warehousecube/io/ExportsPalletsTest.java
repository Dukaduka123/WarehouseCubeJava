package com.warehousecube.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.core.Palletize;
import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The pallet workbook and the pages to print for pallets (labels with barcodes, loading steps,
 * transfer lists) against the recorded reference.
 */
class ExportsPalletsTest {
    @BeforeAll
    static void clock() {
        ExportsFixture.fixClock();
    }

    @AfterAll
    static void unwire() {
        Exports.stackCapacity = Palletize::stackCapacity;
        Exports.wire(null);
    }

    static Stream<String> cases() {
        return ExportsFixture.names("pallets").stream();
    }

    private static Map<String, Object> mapOrNull(Object v) {
        return v == null ? null : Py.map(v);
    }

    private static String brief(Object v) {
        String s = String.valueOf(v);
        return s.length() > 200 ? s.substring(0, 200) : s;
    }

    private static void sameFailure(Object recorded, Object actual, String what) {
        if (ExportsFixture.isError(recorded)) {
            assertEquals(recorded, actual, what);
        } else {
            assertTrue(ExportsFixture.isCrash(actual), what + ": the original breaks down (" + recorded + "), here: " + brief(actual));
        }
    }

    /** The workbook, with the answers of the pallet loading module as they were recorded. */
    @ParameterizedTest
    @MethodSource("cases")
    void workbook(String name) {
        Map<String, Object> c = ExportsFixture.loadMap("pallets/" + name + ".json.gz");
        Map<String, Object> results = Py.map(c.get("results"));
        Exports.stackCapacity = Palletize::stackCapacity;
        Exports.wire(project -> {
            if (results.containsKey("value")) {
                return Py.copyMap(results.get("value"));
            }
            if (results.containsKey("error")) {
                throw new IllegalArgumentException((String) results.get("error"));
            }
            throw new IllegalStateException(String.valueOf(results.get("message")));
        });
        Map<String, Object> recorded = Py.map(c.get("xlsx"));
        Object actual = ExportsFixture.outcome(() -> Exports.palletsXlsxBytes(ExportsFixture.project(c.get("project")),
                mapOrNull(c.get("units"))));
        if (recorded.containsKey("sheets")) {
            assertTrue(actual instanceof byte[], name + ": " + brief(actual));
            Golden.assertSame(recorded, ExportsFixture.describeWorkbook((byte[]) actual), 0.0);
        } else {
            sameFailure(recorded, actual, name);
        }
    }

    /** The answers of the pallet arranging module itself are the recorded ones. */
    @ParameterizedTest
    @MethodSource("cases")
    void stackCapacity(String name) {
        Map<String, Object> c = ExportsFixture.loadMap("pallets/" + name + ".json.gz");
        Map<String, Object> recorded = Py.map(c.get("stack_capacity"));
        if (!recorded.containsKey("list")) {
            return;
        }
        Map<String, Object> project = ExportsFixture.project(c.get("project"));
        List<Object> pallets = Py.list(project.get("pallets"));
        List<Object> expected = Py.list(recorded.get("list"));
        for (int i = 0; i < pallets.size(); i++) {
            Golden.assertSame(expected.get(i), Palletize.stackCapacity(project, Py.map(pallets.get(i))), 0.0);
        }
    }

    @ParameterizedTest
    @MethodSource("cases")
    void pagesToPrint(String name) {
        Map<String, Object> c = ExportsFixture.loadMap("pallets/" + name + ".json.gz");
        int n = 0;
        for (Object o : Py.list(c.get("pages"))) {
            Map<String, Object> page = Py.map(o);
            String what = name + " page " + (n++) + " " + page.get("what") + " " + page.get("labels") + " " + page.get("plan_id");
            Object actual = ExportsFixture.outcome(() -> Exports.palletsHtml(ExportsFixture.project(c.get("project")),
                    (String) page.get("what"), mapOrNull(c.get("units")), page.get("labels"), page.get("plan_id")));
            if (page.containsKey("text")) {
                assertEquals(page.get("text"), actual, what);
            } else if (page.containsKey("error")) {
                assertEquals(Py.dict("error", page.get("error")), actual, what);
            } else {
                assertTrue(ExportsFixture.isCrash(actual), what + ": the original breaks down, here: " + brief(actual));
            }
        }
        assertTrue(n >= 6, name);
    }
}
