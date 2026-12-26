package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.io.Storage;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Ten thousand units: a manifest is imported, checked and optimized in the Quick mode, and
 * while the optimization runs every other method still answers at once.
 */
class ApiLargeLoadTest {

    @Test
    void tenThousandUnitsWhileTheInterfaceStaysResponsive() throws IOException, InterruptedException {
        Storage.useDataDir(Files.createTempDirectory("wclarge-").resolve("data"));
        Api api = new Api(false, null);
        try {
            StringBuilder csv = new StringBuilder("SKU,Description,Quantity,Length (cm),Width (cm),Height (cm),Weight (kg)\n");
            for (int i = 0; i < 50; i++) {
                csv.append("C").append(i).append(",Carton ").append(i).append(",200,").append(30 + 5 * (i % 9)).append(',')
                        .append(25 + 5 * (i % 7)).append(',').append(20 + 5 * (i % 5)).append(',').append(4 + i % 6).append('\n');
            }
            String data = Base64.getEncoder().encodeToString(csv.toString().getBytes(StandardCharsets.UTF_8));
            Map<String, Object> preview = call(api, "import_open", "filename", "ten-thousand.csv", "data_b64", data);
            assertEquals(Boolean.TRUE, preview.get("ok"), String.valueOf(preview.get("error")));
            Map<String, Object> committed = call(api, "import_commit", "token", preview.get("token"), "skip_invalid", false);
            assertEquals(Boolean.TRUE, committed.get("ok"), String.valueOf(committed.get("error")));
            List<Object> lines = Py.list(committed.get("lines"));
            assertEquals(50, lines.size());
            long units = 0;
            for (Map<String, Object> line : Py.maps(lines)) {
                units += ((Number) line.get("quantity")).longValue();
            }
            assertEquals(10_000, units);
            Map<String, Object> checked = call(api, "check_lines", "lines", lines);
            assertEquals(Boolean.TRUE, checked.get("ok"), String.valueOf(checked.get("error")));

            Map<String, Object> truck = Py.map(Py.maps(call(api, "bootstrap").get("presets")).get(0).get("truck"));
            Map<String, Object> started = call(api, "optimize_start", "trucks", List.of(truck), "lines", lines,
                    "settings", Py.dict("mode", "quick"));
            assertEquals(Boolean.TRUE, started.get("ok"), String.valueOf(started.get("error")));
            Map<String, Object> status;
            long slowest = 0;
            int answered = 0;
            long end = System.currentTimeMillis() + 300_000;
            while (true) {
                long asked = System.nanoTime();
                status = call(api, "job_status", "job_id", started.get("job_id"));
                assertEquals(Boolean.TRUE, call(api, "bootstrap").get("ok"));
                assertEquals(Boolean.TRUE, call(api, "check_truck", "truck", truck).get("ok"));
                assertEquals(Boolean.TRUE, call(api, "check_lines", "lines", lines.subList(0, 5)).get("ok"));
                assertEquals(Boolean.TRUE, call(api, "set_dirty", "dirty", true).get("ok"));
                slowest = Math.max(slowest, System.nanoTime() - asked);
                answered++;
                if (!"running".equals(status.get("state"))) {
                    break;
                }
                ApiReplay.running(status);
                assertTrue(System.currentTimeMillis() < end, "the optimization did not finish");
                Thread.sleep(25);
            }
            assertEquals("done", status.get("state"), String.valueOf(status.get("error")));
            assertTrue(answered > 3, "the optimization was over before anything else was asked");
            assertTrue(slowest < 2_000_000_000L, "five calls took " + slowest / 1_000_000 + " ms while the optimization ran");
            Map<String, Object> plan = Py.maps(Py.map(status.get("result")).get("plans")).get(0);
            assertEquals(Boolean.TRUE, plan.get("valid"));
            Map<String, Object> summary = Py.map(plan.get("summary"));
            assertEquals(10_000L, summary.get("total_units"));
            long placed = Py.list(plan.get("placements")).size();
            assertEquals(placed, summary.get("loaded_units"));
            assertTrue(placed > 1000, "only " + placed + " units were loaded");
        } finally {
            api.shutdown();
        }
    }

    private static Map<String, Object> call(Api api, String method, Object... params) {
        return Py.map(Json.loads(api.call(method, Json.dumps(Py.dict(params)))));
    }
}
