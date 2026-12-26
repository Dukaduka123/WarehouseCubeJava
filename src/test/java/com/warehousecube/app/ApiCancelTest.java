package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.core.Planner;
import com.warehousecube.io.Storage;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Stopping a long Maximum Cube search: the answer comes at once, says what the reference says
 * (state, stage, the best checked plan found so far, what is left), stays the same afterwards
 * and the search itself ends. The session "cancel" of {@link ApiSessionsTest} compares the
 * answers of jobs stopped before they had a plan with the reference, word for word.
 */
class ApiCancelTest {
    private Api api;

    @BeforeEach
    void start() throws IOException {
        Storage.useDataDir(Files.createTempDirectory("wccancel-").resolve("data"));
        api = new Api(false, null);
    }

    @AfterEach
    void stop() {
        api.shutdown();
    }

    private Map<String, Object> call(String method, Object... params) {
        return Py.map(Json.loads(api.call(method, Json.dumps(Py.dict(params)))));
    }

    private static Map<String, Object> truck() {
        return Py.dict("id", "t1", "name", "Trailer", "length_cm", 1600.2, "width_cm", 248.92, "height_cm", 279.4,
                "max_payload_kg", 20411.66, "door_width_cm", 248.92, "door_height_cm", 279.4);
    }

    /** About 2,400 units in 40 kinds of carton: Maximum Cube works on this for minutes. */
    static List<Object> freight() {
        List<Object> lines = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            lines.add(Py.dict("id", "f-" + i, "sku", "C" + i, "name", "Carton " + i, "length_cm", 30.0 + 5 * (i % 9),
                    "width_cm", 25.0 + 5 * (i % 7), "height_cm", 20.0 + 5 * (i % 5), "quantity", 60L, "weight_kg", 4.0 + i % 6));
        }
        return lines;
    }

    private Map<String, Object> startLong() {
        Map<String, Object> started = call("optimize_start", "trucks", List.of(truck()), "lines", freight(),
                "settings", Py.dict("mode", "max_cube", "time_limit_s", 1500L));
        assertEquals(Boolean.TRUE, started.get("ok"), String.valueOf(started));
        return started;
    }

    @Test
    void aLongSearchStopsAtOnceAndKeepsItsBestPlan() throws InterruptedException {
        Object id = startLong().get("job_id");
        Jobs.Job job = api.jobs().get((String) id);
        // running: every status has the running shape, until the search has a checked plan
        Map<String, Object> status = null;
        List<String> states = new ArrayList<>();
        long end = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < end) {
            long asked = System.nanoTime();
            status = call("job_status", "job_id", id);
            assertTrue(System.nanoTime() - asked < 1_000_000_000L, "a status took more than a second");
            assertEquals("running", status.get("state"), String.valueOf(status.get("error")));
            ApiReplay.running(status);
            states.add((String) status.get("state"));
            if (status.get("best") != null) {
                break;
            }
            Thread.sleep(50);
        }
        assertNotNull(status.get("best"), "no checked plan within two minutes");

        long asked = System.nanoTime();
        Map<String, Object> cancelled = call("job_cancel", "job_id", id);
        long took = System.nanoTime() - asked;
        assertTrue(took < 1_000_000_000L, "cancelling took " + took / 1_000_000 + " ms");
        assertEquals(List.of("ok", "job_id", "state", "progress", "stage", "elapsed_s", "best", "error", "result"),
                new ArrayList<>(cancelled.keySet()));
        assertEquals("cancelled", cancelled.get("state"));
        assertEquals(1.0, cancelled.get("progress"));
        assertEquals("Cancelled", cancelled.get("stage"));
        assertNull(cancelled.get("error"));
        Map<String, Object> result = Py.map(cancelled.get("result"));
        assertEquals(List.of("plans", "remaining", "cancelled", "message"), new ArrayList<>(result.keySet()));
        assertEquals(Boolean.TRUE, result.get("cancelled"));
        assertEquals("Optimization cancelled. The best checked plan found so far was kept.", result.get("message"));
        List<Map<String, Object>> plans = Py.maps(result.get("plans"));
        assertEquals(1, plans.size());
        Map<String, Object> plan = plans.get(0);
        assertEquals(Boolean.TRUE, plan.get("valid"));
        Map<String, Object> best = Py.map(cancelled.get("best"));
        assertEquals(plan.get("load_number"), best.get("truck"));
        assertEquals(Py.map(plan.get("summary")).get("cube_utilization"), best.get("cube_utilization"));
        assertEquals(Py.map(plan.get("summary")).get("loaded_units"), best.get("loaded_units"));
        // what is left is what the kept plan does not load
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Object line : freight()) {
            lines.add(Planner.normalizeLine(Py.map(line)));
        }
        assertEquals(Json.dumps(Jobs.remainingRows(lines, plans, null, false)), Json.dumps(result.get("remaining")));
        // the kept plan passes the independent check again
        Map<String, Object> checked = call("plan_check", "plan", plan);
        assertEquals(Boolean.TRUE, Py.map(checked.get("plan")).get("valid"));

        // the search itself ends, and nothing it still reports changes the answer
        long until = System.currentTimeMillis() + 10_000;
        while (job.working() && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
        assertTrue(!job.working(), "the search was still working ten seconds after it was cancelled");
        Thread.sleep(300);
        assertEquals(Json.dumps(cancelled), Json.dumps(call("job_status", "job_id", id)));
        assertEquals(Json.dumps(cancelled), Json.dumps(call("job_cancel", "job_id", id)));
    }

    @Test
    void aNewOptimizationReplacesTheOneThatRuns() throws InterruptedException {
        Object first = startLong().get("job_id");
        Object second = startLong().get("job_id");
        assertEquals("cancelled", call("job_status", "job_id", first).get("state"));
        assertEquals("running", call("job_status", "job_id", second).get("state"));
        Jobs.Job a = api.jobs().get((String) first);
        Jobs.Job b = api.jobs().get((String) second);
        api.shutdown();
        long until = System.currentTimeMillis() + 10_000;
        while ((a.working() || b.working()) && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
        assertTrue(!a.working() && !b.working(), "a search outlived the application");
    }
}
