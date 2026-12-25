package com.warehousecube.ui.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Docs;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The door to the backend and the promises its answers arrive in. */
class ApiTest {
    private final TestLoop loop = new TestLoop();
    private final FakeBackend backend = new FakeBackend();
    private final Api api = new Api(backend, loop);

    @Test
    void sendsTheParametersAsWrittenAndGivesTheAnswer() {
        backend.on("check_truck", p -> FakeBackend.ok("problems", Docs.listOf(), "usable_volume_m3", 12.0));
        Promise<Map<String, Object>> answer = api.checkTruck(Docs.of("id", "t1", "length_cm", 1600.0, "width_cm", 251.46, "note", "é \"x\"\n"));
        assertFalse(answer.isSettled());
        loop.run();
        assertEquals("{\"truck\":{\"id\":\"t1\",\"length_cm\":1600,\"width_cm\":251.46,\"note\":\"é \\\"x\\\"\\n\"}}", backend.calls.get(0).json());
        assertEquals(12L, answer.value().get("usable_volume_m3"));
        assertEquals(Boolean.TRUE, answer.value().get("ok"));
    }

    @Test
    void makesCallsInTheOrderAsked() {
        api.setDirty(true);
        api.jobStatus("j1");
        api.call("custom", null);
        api.planOrientations(Docs.of("id", "p1"), 3);
        loop.run();
        assertEquals(List.of("set_dirty", "job_status", "custom", "plan_orientations"), backend.methods());
        assertEquals("{}", backend.calls.get(2).json());
        assertEquals("{\"plan\":{\"id\":\"p1\"},\"line\":3}", backend.calls.get(3).json());
    }

    @Test
    void turnsARefusalIntoAFailureWithTheBackendsWords() {
        backend.next("project_open", FakeBackend.refuse("The file is damaged."));
        backend.next("project_open", Docs.of("ok", false));
        backend.next("project_open", "[1,2]");
        backend.next("project_open", "<html>");
        backend.next("project_open", new IllegalStateException("crashed"));
        List<Promise<Map<String, Object>>> all = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            all.add(api.projectOpen(null));
        }
        loop.run();
        assertInstanceOf(ApiError.class, all.get(0).error());
        assertEquals("project_open", ((ApiError) all.get(0).error()).method());
        assertEquals("The file is damaged.", all.get(0).error().getMessage());
        assertEquals("Something went wrong.", all.get(1).error().getMessage());
        assertEquals("The backend gave no usable answer (project_open).", all.get(2).error().getMessage());
        assertTrue(all.get(3).error().getMessage().startsWith("The application did not answer (project_open): "));
        assertEquals("The application did not answer (project_open): crashed", all.get(4).error().getMessage());
        assertNull(all.get(0).value());
        assertEquals("The file is damaged.", Api.errorText(all.get(0).error()));
    }

    @Test
    void leavesOutThePlansForThePalletMethods() {
        Map<String, Object> project = Docs.of("name", "X", "plans", Docs.listOf(1L), "remaining", Docs.listOf(), "pallets", Docs.listOf());
        assertEquals(List.of("name", "pallets"), new ArrayList<>(Api.whProject(project).keySet()));
        assertEquals(4, project.size());
        assertEquals("AQID", Api.bytesToBase64(new byte[] {1, 2, 3}));
    }

    @Test
    void callsListenersAfterTheRunningCodeAndInOrder() {
        List<String> seen = new ArrayList<>();
        Promise<String> p = new Promise<>(loop);
        p.then(v -> seen.add("first " + v));
        p.resolve("a");
        p.resolve("b");
        p.then(v -> seen.add("second " + v));
        seen.add("still running");
        loop.run();
        assertEquals(List.of("still running", "first a", "second a"), seen);
    }

    @Test
    void passesFailuresAlongUntilSomethingRescuesThem() {
        List<String> seen = new ArrayList<>();
        Promise<Integer> failed = Promise.<Integer>resolved(loop, 1).then(v -> {
            if (v == 1) {
                throw new IllegalStateException("broke");
            }
            return v;
        });
        Promise<String> out = failed.then(v -> "value " + v).finallyDo(() -> seen.add("finally")).rescue(e -> "rescued " + e.getMessage());
        Promise<String> later = Promise.resolved(loop, 2).thenAsync(v -> {
            Promise<String> inner = new Promise<>(loop);
            loop.later(50, () -> inner.resolve("later " + v));
            return inner;
        });
        Promise<String> viaAsync = Promise.<String>rejected(loop, new ApiError("m", "no")).rescueAsync(e -> Promise.resolved(loop, "again"));
        loop.run();
        assertEquals("rescued broke", out.value());
        assertEquals(List.of("finally"), seen);
        assertFalse(later.isSettled());
        assertEquals("again", viaAsync.value());
        loop.advance(50);
        assertEquals("later 2", later.value());
        Promise<Void> all = Promise.all(loop, List.of(out, later));
        Promise<Void> none = Promise.all(loop, List.of());
        Promise<Void> broken = Promise.all(loop, List.of(out, Promise.rejected(loop, new ApiError("m", "bad"))));
        loop.run();
        assertTrue(all.isSettled());
        assertNull(all.error());
        assertTrue(none.isSettled());
        assertEquals("bad", broken.error().getMessage());
    }
}
