package com.warehousecube.ui.state;

import static com.warehousecube.ui.state.FakeBackend.ok;
import static com.warehousecube.ui.state.FakeBackend.refuse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Capture;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.state.Toasts.Toast;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.beans.value.ObservableValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The state and its actions against a scripted backend: which calls are made, in which order, and what follows. */
class StoreTest {
    private TestLoop loop;
    private FakeBackend backend;
    private FakeHost host;
    private Store store;

    @BeforeEach
    void start() {
        loop = new TestLoop();
        backend = new FakeBackend();
        host = new FakeHost(loop);
        backend.on("bootstrap", p -> ok("app_version", "1.1.1", "desktop", true, "custom_trucks", Docs.listOf(), "recent", Docs.listOf(),
                "default_settings", Docs.of("mode", "quick"), "prefs", Docs.of()));
        backend.on("check_lines", p -> ok("problems", Docs.listOf()));
        backend.on("check_truck", p -> ok("problems", Docs.listOf(), "usable_volume_m3", 100.5));
        backend.on("input_hash", p -> ok("hash", "h1"));
        store = new Store(backend, loop, host);
    }

    @AfterEach
    void stop() {
        Capture.registerCapture(null);
    }

    private void init() {
        store.init();
        loop.run();
        backend.forget();
        store.toasts().clearHistory();
    }

    private AppState s() {
        return store.get();
    }

    private List<Toast> toasts() {
        return store.toasts().history();
    }

    private Toast lastToast() {
        List<Toast> t = toasts();
        return t.isEmpty() ? null : t.get(t.size() - 1);
    }

    private static Map<String, Object> template() {
        return Docs.of("length_cm", 1600.2, "width_cm", 251.46, "height_cm", 274.32);
    }

    private static Map<String, Object> line(String id) {
        return Project.newLine(Docs.of("id", id, "sku", "SKU-" + id, "length_cm", 60L, "width_cm", 40L, "height_cm", 40L));
    }

    private static Map<String, Object> placement(long step, long unit, boolean locked, Object... on) {
        return Docs.of("step", step, "line", 0L, "unit", unit, "x", 0L, "y", 0L, "z", 0L, "l", 60L, "w", 40L, "h", 40L,
                "on", Docs.listOf(on), "locked", locked);
    }

    private static Map<String, Object> plan(String id, String hash, boolean valid, Object... placements) {
        return Docs.of("id", id, "truck_id", "t1", "truck", Docs.of("id", "t1"), "load_number", 1L, "lines", Docs.listOf(),
                "settings", Docs.of("mode", "quick"), "input_hash", hash, "valid", valid, "edited", false,
                "placements", Docs.listOf(placements));
    }

    /** A project with one truck, one line and the given plans, as if just opened. */
    private void open(Object... plans) {
        backend.next("project_open", ok("project", Docs.of("name", "Dock 4", "trucks", Docs.listOf(Docs.of("id", "t1", "name", "Van")),
                "lines", Docs.listOf(line("f1")), "plans", Docs.listOf(plans)), "path", "C:/loads/dock4.warehousecube"));
        store.openProject("C:/loads/dock4.warehousecube");
        loop.advance(300);
        backend.forget();
        store.toasts().clearHistory();
    }

    // ------------------------------------------------------------------ start, preferences

    @Test
    void startsWithBootstrapAndTakesThePreferences() {
        backend.on("bootstrap", p -> ok("app_version", "1.1.1", "desktop", true,
                "default_settings", Docs.of("mode", "quick"),
                "prefs", Docs.of("units", Docs.of("length", "cm", "weight", "kg"), "theme", "dark",
                        "viewer", Docs.of("labels", true, "walls", Docs.of("roof", true)), "panels", Docs.of("left", false))));
        store.init();
        assertNull(s().boot());
        loop.run();
        assertEquals(List.of("bootstrap", "set_dirty"), backend.methods());
        assertEquals("{}", backend.calls.get(0).json());
        assertEquals("{\"dirty\":false}", backend.calls.get(1).json());
        assertNotNull(s().boot());
        assertTrue(s().desktop());
        assertEquals("cm", Store.lengthUnit(s()));
        assertEquals("kg", Store.weightUnit(s()));
        assertEquals("dark", s().theme());
        assertEquals("dark", s().resolvedTheme());
        assertEquals(Boolean.TRUE, host.themes.get(host.themes.size() - 1));
        assertEquals(Boolean.TRUE, s().viewer().get("labels"));
        assertEquals("perspective", s().viewer().get("projection"));
        assertEquals(Boolean.TRUE, Docs.map(s().viewer(), "walls").get("roof"));
        assertEquals(Boolean.TRUE, Docs.map(s().viewer(), "walls").get("left"));
        assertFalse(s().leftOpen());
        assertTrue(s().rightOpen());
        assertEquals("quick", Docs.map(s().project(), "settings").get("mode"));
        assertFalse(s().dirty());
        // a second start does nothing
        store.init();
        loop.run();
        assertEquals(2, backend.calls.size());
    }

    @Test
    void saysWhyItCouldNotStartAndCanTryAgain() {
        backend.next("bootstrap", refuse("The data folder cannot be read."));
        store.init();
        loop.run();
        assertEquals("The data folder cannot be read.", s().bootError());
        assertNull(s().boot());
        store.clearBootError();
        store.init();
        loop.run();
        assertNull(s().bootError());
        assertNotNull(s().boot());
    }

    @Test
    void opensTheProjectGivenAtStartUp() {
        backend.on("bootstrap", p -> ok("desktop", true, "prefs", Docs.of(), "startup_project", "C:/x.warehousecube"));
        backend.on("project_open", p -> ok("project", Docs.of("name", "X"), "path", "C:/x.warehousecube"));
        store.init();
        loop.run();
        assertEquals(List.of("bootstrap", "set_dirty", "project_open"), backend.methods());
        assertEquals("{\"path\":\"C:/x.warehousecube\"}", backend.last("project_open").json());
        assertEquals("X", s().project().get("name"));
        assertEquals("C:/x.warehousecube", s().path());
        assertEquals("Opened \"X\"", lastToast().title());
    }

    @Test
    void remembersPreferencesAShortWhileAfterTheLastChange() {
        init();
        store.setUnits("cm", "kg");
        store.setTheme("dark");
        store.setWall("roof", true);
        store.setViewer(Docs.of("labels", true));
        store.setPanels(false, null);
        assertTrue(s().dirty());
        loop.advance(399);
        assertEquals(List.of("set_dirty"), backend.methods());
        loop.advance(1);
        assertEquals(List.of("set_dirty", "set_prefs"), backend.methods());
        assertEquals("{\"prefs\":{\"units\":{\"length\":\"cm\",\"weight\":\"kg\"},\"theme\":\"dark\",\"viewer\":{\"projection\":\"perspective\","
                + "\"colorBy\":\"sku\",\"labels\":true,\"measurements\":true,\"outlines\":true,\"freeSpace\":true,\"seeThrough\":true,"
                + "\"ghostRemaining\":false,\"walls\":{\"left\":true,\"right\":true,\"front\":true,\"doors\":true,\"roof\":true,\"floor\":true}},"
                + "\"panels\":{\"left\":false,\"right\":true}}}", backend.last("set_prefs").json());
        // the same units again change nothing
        backend.forget();
        store.setUnits("cm", "kg");
        loop.advance(1000);
        assertEquals(List.of(), backend.methods());
    }

    @Test
    void followsTheSystemThemeUntilOneIsChosen() {
        init();
        assertEquals("light", s().resolvedTheme());
        host.dark = true;
        store.systemThemeChanged();
        assertEquals("dark", s().resolvedTheme());
        store.setTheme("light");
        assertEquals("light", s().resolvedTheme());
        assertEquals("light", store.resolveTheme("light"));
        assertEquals("dark", store.resolveTheme("system"));
    }

    // ------------------------------------------------------------------ changes and the checks that follow

    @Test
    void tellsTheBackendWhenTheProjectBecomesDirtyAndChecksAfterAPause() {
        init();
        Map<String, Object> truck = store.addTruck(template(), "53 ft dry van", "dry_van_53");
        assertEquals("53 ft dry van", truck.get("name"));
        assertEquals(truck.get("id"), s().project().get("active_truck_id"));
        assertTrue(s().dirty());
        loop.run();
        assertEquals(List.of("set_dirty"), backend.methods());
        assertEquals("{\"dirty\":true}", backend.calls.get(0).json());
        store.addLine(line("f1"));
        loop.advance(249);
        assertEquals(List.of("set_dirty"), backend.methods());
        loop.advance(1);
        // one round for both changes: freight first, then the truck; no hash without plans
        assertEquals(List.of("set_dirty", "check_lines", "check_truck"), backend.methods());
        assertEquals(truck.get("id"), Docs.map(backend.last("check_truck").params(), "truck").get("id"));
        assertEquals(100.5, s().usableVolumeM3());
        assertFalse(s().outdated());
    }

    @Test
    void marksPlansOutdatedUntilTheBackendSaysTheInputsHashTheSame() {
        init();
        open(plan("p1", "h1", true));
        assertFalse(s().outdated());
        store.setSettings(Docs.of("mode", "balanced"));
        assertTrue(s().outdated());
        loop.advance(250);
        assertEquals(List.of("set_dirty", "input_hash"), backend.methods());
        Map<String, Object> sent = backend.last("input_hash").params();
        assertEquals(List.of("trucks", "lines", "settings"), new ArrayList<>(sent.keySet()));
        assertFalse(s().outdated());
        backend.on("input_hash", p -> ok("hash", "h2"));
        store.updateLine("f1", Docs.of("quantity", 3L));
        loop.advance(250);
        assertTrue(s().outdated());
        assertEquals(3L, Docs.maps(s().project(), "lines").get(0).get("quantity"));
    }

    @Test
    void leavesAdjustmentWhenTheInputsChange() {
        init();
        open(plan("p1", "h1", true, placement(1, 1, false)));
        store.setMode("adjust");
        assertNotNull(s().adjust());
        store.setName("Other name");
        assertEquals("adjust", s().mode());
        store.removeLines(Set.of("f1"));
        assertEquals("view", s().mode());
        assertNull(s().adjust());
    }

    @Test
    void keepsTheTruckListInOrder() {
        init();
        String a = (String) store.addTruck(template(), "Van").get("id");
        String b = (String) store.addTruck(template(), "Van").get("id");
        assertEquals("Van 2", Docs.maps(s().project(), "trucks").get(1).get("name"));
        store.duplicateTruck(a);
        List<Map<String, Object>> trucks = Docs.maps(s().project(), "trucks");
        assertEquals("Van 3", trucks.get(2).get("name"));
        String c = (String) trucks.get(2).get("id");
        assertEquals(c, s().project().get("active_truck_id"));
        store.moveTruck(c, -1);
        store.moveTruck(c, -1);
        store.moveTruck(c, -1);
        assertEquals(List.of(c, a, b), Docs.maps(s().project(), "trucks").stream().map(t -> t.get("id")).toList());
        store.setSettings(Docs.of("auto_truck_id", c));
        store.removeTruck(c);
        assertEquals(a, s().project().get("active_truck_id"));
        assertNull(Docs.map(s().project(), "settings").get("auto_truck_id"));
        store.setActiveTruck(b);
        Map<String, Object> before = s().project();
        store.setActiveTruck(b);
        assertSame(before, s().project());
        store.updateTruck(Docs.with(Docs.maps(s().project(), "trucks").get(0), "note", "checked"));
        assertEquals("checked", Docs.maps(s().project(), "trucks").get(0).get("note"));
    }

    @Test
    void savesAndDeletesTruckConfigurations() {
        init();
        backend.next("save_custom_truck", ok("custom_trucks", Docs.listOf(Docs.of("key", "c1", "label", "Reefer"))));
        store.saveCustomTruck(Docs.of("id", "t1"), "Reefer", null);
        loop.run();
        assertEquals("{\"label\":\"Reefer\",\"truck\":{\"id\":\"t1\"},\"key\":null}", backend.last("save_custom_truck").json());
        assertEquals(1, s().customTrucks().size());
        assertEquals("\"Reefer\" saved for future use.", lastToast().title());
        backend.next("delete_custom_truck", refuse("Not found."));
        store.deleteCustomTruck("c1");
        loop.run();
        assertEquals("error", lastToast().kind());
        assertEquals("Not found.", lastToast().title());
    }

    // ------------------------------------------------------------------ what the screen shows

    @Test
    void stepsThroughTheLoadingSequenceInsideItsBounds() {
        init();
        open(plan("p1", "h1", true, placement(1, 1, false), placement(2, 2, false), placement(3, 3, false)), plan("p2", "h1", true));
        assertEquals("p1", s().activePlanId());
        store.select("0#2");
        assertEquals(2L, Store.selectedStep(Store.activePlan(s()), s().selected()));
        store.setMode("instructions");
        assertEquals(1, s().upTo());
        assertNull(s().selected());
        store.setUpTo(99);
        assertEquals(3, s().upTo());
        store.setUpTo(-5);
        assertEquals(1, s().upTo());
        store.setUpTo(3);
        store.setPlaying(true);
        assertEquals(1, s().upTo());
        assertTrue(s().playing());
        store.setSpeed(2);
        assertEquals(2.0, s().speed());
        store.selectPlan("p2");
        assertEquals("p2", s().activePlanId());
        assertEquals(1, s().upTo());
        assertFalse(s().playing());
        store.setUpTo(5);
        assertEquals(0, s().upTo());
        store.setMode("view");
        assertNull(s().upTo());
        store.setUpTo(null);
        assertNull(s().upTo());
    }

    @Test
    void opensDialogsWithWhatTheyWorkOn() {
        init();
        store.openDialog("editTruck", "t9");
        assertEquals("editTruck", s().dialog());
        assertEquals("t9", s().editTruckId());
        store.openDialog(null);
        assertNull(s().dialog());
        assertEquals("t9", s().editTruckId());
    }

    @Test
    void observesOnePartOfTheStateAndOnlyItsChanges() {
        init();
        ObservableValue<Boolean> dirty = store.select(AppState::dirty);
        ObservableValue<Object> name = store.select(x -> x.project().get("name"));
        List<String> seen = new ArrayList<>();
        dirty.addListener((o, a, b) -> seen.add("dirty " + a + "->" + b + " name=" + store.get().project().get("name")));
        javafx.beans.value.ChangeListener<Object> onName = (o, a, b) -> seen.add("name " + b);
        name.addListener(onName);
        assertEquals("Untitled load", name.getValue());
        store.setName("Dock 4");
        store.setName("Dock 4");
        store.select("1#1");
        assertEquals(List.of("dirty false->true name=Dock 4", "name Dock 4"), seen);
        name.removeListener(onName);
        store.setName("Dock 5");
        assertEquals(2, seen.size());
        List<String> all = new ArrayList<>();
        Runnable off = store.subscribe((now, before) -> all.add(before.project().get("name") + ">" + now.project().get("name")));
        store.setName("Dock 6");
        off.run();
        store.setName("Dock 7");
        assertEquals(List.of("Dock 5>Dock 6"), all);
    }

    // ------------------------------------------------------------------ optimization

    @Test
    void saysWhatBlocksAnOptimization() {
        init();
        assertEquals("Add a truck first (step 1).", Store.optimizeBlocker(s()));
        store.optimize();
        loop.run();
        assertEquals(List.of(), backend.methods());
        store.addTruck(template(), "Van");
        assertEquals("Import or enter freight first (step 2).", Store.optimizeBlocker(s()));
        backend.on("check_truck", p -> ok("problems", Docs.listOf(Docs.of("field", "length_cm", "message", "Too short")), "usable_volume_m3", null));
        backend.on("check_lines", p -> ok("problems", Docs.listOf(
                Docs.of("line_id", "f1", "severity", "error", "message", "a"), Docs.of("line_id", "f1", "severity", "error", "message", "b"),
                Docs.of("line_id", "f2", "severity", "warning", "message", "c"))));
        store.setLines(List.of(line("f1"), line("f2")));
        loop.advance(250);
        assertEquals("The truck has a problem: fix it in step 1.", Store.optimizeBlocker(s()));
        backend.on("check_truck", p -> ok("problems", Docs.listOf(), "usable_volume_m3", 90L));
        store.setActiveTruck((String) store.addTruck(template(), "Van").get("id"));
        loop.advance(250);
        assertEquals("1 freight record has an error: fix or remove it in the freight table.", Store.optimizeBlocker(s()));
        backend.on("check_lines", p -> ok("problems", Docs.listOf(
                Docs.of("line_id", "f1", "severity", "error", "message", "a"), Docs.of("line_id", "f2", "severity", "error", "message", "b"))));
        store.addLine(line("f3"));
        loop.advance(250);
        assertEquals("2 freight records have an error: fix or remove them in the freight table.", Store.optimizeBlocker(s()));
        backend.on("check_lines", p -> ok("problems", Docs.listOf()));
        store.setSettings(Docs.of("planning", "multi", "auto_allocate", true));
        store.addLine(line("f4"));
        loop.advance(250);
        assertEquals("Choose which truck type to add automatically.", Store.optimizeBlocker(s()));
        store.setSettings(Docs.of("auto_truck_id", s().project().get("active_truck_id")));
        assertNull(Store.optimizeBlocker(s()));
        assertEquals(2, Store.trucksToPlan(s().project()).size());
    }

    private void readyToOptimize() {
        init();
        store.addTruck(template(), "Van");
        store.addLine(line("f1"));
        loop.advance(250);
        backend.forget();
    }

    @Test
    void startsAnOptimizationAndPollsUntilItIsDone() {
        readyToOptimize();
        backend.on("optimize_start", p -> ok("job_id", "j1"));
        backend.next("job_status", ok("state", "running", "progress", 0.4, "stage", "Packing"));
        backend.next("job_status", ok("state", "done", "progress", 1L, "result",
                Docs.of("plans", Docs.listOf(plan("p1", "h1", true), plan("p2", "h1", true)), "remaining", Docs.listOf(Docs.of("line_id", "f1", "count", 2L)),
                        "cancelled", false, "message", "2 trucks planned.")));
        store.optimize();
        assertEquals("", s().job().id());
        assertTrue(Store.isRunning(s()));
        store.optimize();                                    // a second click while it starts does nothing
        loop.run();
        assertEquals(List.of("optimize_start"), backend.methods());
        assertEquals(List.of("trucks", "lines", "settings", "keep"), new ArrayList<>(backend.calls.get(0).params().keySet()));
        assertTrue(backend.calls.get(0).json().endsWith(",\"keep\":null}"));
        assertEquals("j1", s().job().id());
        loop.advance(199);
        assertEquals(1, backend.calls.size());
        loop.advance(1);
        assertEquals(List.of("optimize_start", "job_status"), backend.methods());
        assertEquals("{\"job_id\":\"j1\"}", backend.last("job_status").json());
        assertEquals("Packing", s().job().status().get("stage"));
        loop.advance(349);
        assertEquals(2, backend.calls.size());
        loop.advance(1);
        assertNull(s().job());
        assertEquals("2 trucks planned.", s().jobMessage());
        assertNull(s().jobError());
        assertEquals(2, Docs.list(s().project(), "plans").size());
        assertEquals(1, Docs.list(s().project(), "remaining").size());
        assertEquals("p1", s().activePlanId());
        assertFalse(s().outdated());
        loop.advance(250);
        assertEquals("input_hash", backend.calls.get(backend.calls.size() - 1).method());
        assertFalse(s().outdated());
        loop.advance(5000);
        assertEquals(2, backend.of("job_status").size());
    }

    @Test
    void showsWhyAnOptimizationFailed() {
        readyToOptimize();
        backend.next("optimize_start", refuse("Too many units."));
        store.optimize();
        loop.run();
        assertNull(s().job());
        assertEquals("Too many units.", s().jobError());

        backend.on("optimize_start", p -> ok("job_id", "j2"));
        backend.next("job_status", ok("state", "error", "error", ""));
        store.optimize();
        loop.advance(200);
        assertEquals("The optimization failed.", s().jobError());

        backend.next("job_status", ok("state", "done", "result", Docs.of("plans", Docs.listOf(), "message", "")));
        store.optimize();
        loop.advance(200);
        assertEquals("No plan could be made.", s().jobError());

        backend.next("job_status", "not json");
        store.optimize();
        loop.advance(200);
        assertNull(s().job());
        assertTrue(s().jobError().startsWith("The application did not answer (job_status): "));
    }

    @Test
    void cancelsAnOptimizationAndShowsTheBestPlanSoFar() {
        readyToOptimize();
        backend.on("optimize_start", p -> ok("job_id", "j1"));
        backend.on("job_status", p -> ok("state", "running"));
        store.optimize();
        store.cancelJob();                                   // no id yet: nothing to cancel
        loop.advance(200);
        assertEquals(List.of("optimize_start", "job_status"), backend.methods());
        backend.next("job_cancel", ok("state", "cancelled", "result", Docs.of("plans", Docs.listOf(plan("p1", "h1", true)), "cancelled", true, "message", "")));
        store.cancelJob();
        assertTrue(s().job().cancelling());
        store.cancelJob();
        loop.run();
        assertEquals(1, backend.of("job_cancel").size());
        assertEquals("{\"job_id\":\"j1\"}", backend.last("job_cancel").json());
        assertNull(s().job());
        assertEquals("p1", s().activePlanId());
        assertEquals("info", lastToast().kind());
        assertEquals("Optimization cancelled. Showing the best plan found before it stopped.", lastToast().title());
        int polls = backend.of("job_status").size();
        loop.advance(2000);
        assertEquals(polls, backend.of("job_status").size());
    }

    @Test
    void saysSoWhenACancelledOptimizationFoundNothing() {
        readyToOptimize();
        backend.on("optimize_start", p -> ok("job_id", "j1"));
        backend.on("job_status", p -> ok("state", "running"));
        store.optimize();
        loop.advance(200);
        backend.next("job_cancel", refuse("The job is gone."));
        store.cancelJob();
        loop.run();
        assertEquals("The job is gone.", lastToast().title());
        assertFalse(s().job().cancelling());
        backend.next("job_cancel", ok("state", "running"));
        store.cancelJob();
        loop.run();
        assertTrue(s().job().cancelling());
        backend.on("job_status", p -> ok("state", "cancelled", "result", null));
        loop.advance(350);
        assertNull(s().job());
        assertNull(s().jobError());
        assertEquals("Optimization cancelled. No plan was found before it stopped.", lastToast().title());
    }

    // ------------------------------------------------------------------ manual adjustment

    @Test
    void checksEveryAdjustmentWithTheBackendAndKeepsAHistory() {
        init();
        open(plan("p1", "h1", true, placement(1, 1, false), placement(2, 2, false)));
        assertFalse(resolved(store.adjustPlacements(list -> list)));   // not adjusting
        store.setMode("adjust");
        backend.on("plan_check", p -> ok("plan", Docs.with(Docs.map(p, "plan"), "id", "p1b")));
        var first = store.adjustPlacements(list -> Docs.mapEach(list, x -> Docs.with(x, "x", 10L)));
        assertTrue(s().adjustBusy());
        assertFalse(resolved(store.adjustPlacements(list -> list)));   // one at a time
        loop.run();
        assertTrue(first.value());
        assertFalse(s().adjustBusy());
        Map<String, Object> sent = Docs.map(backend.last("plan_check").params(), "plan");
        assertEquals(Boolean.TRUE, sent.get("edited"));
        assertEquals(10L, Docs.maps(sent, "placements").get(0).get("x"));
        assertEquals("p1b", s().activePlanId());
        assertEquals("p1b", Docs.maps(s().project(), "plans").get(0).get("id"));
        assertEquals(1, s().adjust().past().size());
        assertTrue(s().dirty());
        assertFalse(resolved(store.adjustPlacements(list -> null)));
        store.adjustUndo();
        assertEquals("p1", s().activePlanId());
        assertEquals(0L, Docs.maps(Docs.maps(s().project(), "plans").get(0), "placements").get(0).get("x"));
        store.adjustUndo();
        assertEquals("p1", s().activePlanId());
        store.adjustRedo();
        assertEquals("p1b", s().activePlanId());
        backend.next("plan_check", refuse("It would stick out of the doors."));
        var bad = store.adjustPlacements(list -> list);
        loop.run();
        assertFalse(bad.value());
        assertEquals("It would stick out of the doors.", s().adjustError());
        assertFalse(s().adjustBusy());
    }

    private boolean resolved(Promise<Boolean> p) {
        loop.run();
        return p.value();
    }

    @Test
    void reoptimizesTheRestAroundLockedUnitsAfterLockingWhatCarriesThem() {
        init();
        open(plan("p1", "h1", true, placement(1, 1, false), placement(2, 2, true, 1L), placement(3, 3, false)));
        store.setMode("adjust");
        backend.on("plan_check", p -> ok("plan", Docs.map(p, "plan")));
        backend.on("optimize_start", p -> ok("job_id", "j7"));
        store.reoptimizeRest();
        loop.run();
        assertEquals("Lock what the locked units stand on?", s().confirm().title());
        assertEquals("1 unit that is not locked carries a locked unit. To keep the locked units where they are, it has to stay too and will be locked.",
                s().confirm().description());
        assertEquals("Lock it and continue", s().confirm().confirm());
        assertEquals(List.of(), backend.methods());
        store.answer(true);
        loop.run();
        assertEquals(List.of("plan_check", "set_dirty", "optimize_start"), backend.methods());
        Map<String, Object> start = backend.last("optimize_start").params();
        assertEquals(List.of(1L, 2L), Docs.list(Docs.map(start, "keep"), "steps"));
        assertEquals("p1", Docs.map(Docs.map(start, "keep"), "plan").get("id"));
        assertEquals(1, Docs.list(start, "trucks").size());
        assertEquals("p1", s().job().replacePlanId());
        Map<String, Object> fresh = Docs.with(plan("p9", "h1", true, placement(1, 1, true)), "load_number", 5L);
        backend.next("job_status", ok("state", "done", "result", Docs.of("plans", Docs.listOf(fresh), "remaining", null, "message", "Done.")));
        loop.advance(200);
        assertNull(s().job());
        assertEquals("adjust", s().mode());
        assertEquals("p9", s().activePlanId());
        assertEquals(1L, Docs.maps(s().project(), "plans").get(0).get("load_number"));
        assertEquals(2, s().adjust().past().size());
        store.adjustUndo();
        assertEquals("p1", s().activePlanId());
    }

    @Test
    void doesNotReoptimizeWhenTheUserDeclinesToLock() {
        init();
        open(plan("p1", "h1", true, placement(1, 1, false), placement(2, 2, false), placement(3, 3, true, 1L, 2L)));
        store.setMode("adjust");
        store.reoptimizeRest();
        loop.run();
        assertEquals("2 units that are not locked carry a locked unit. To keep the locked units where they are, they have to stay too and will be locked.",
                s().confirm().description());
        assertEquals("Lock them and continue", s().confirm().confirm());
        store.answer(false);
        loop.run();
        assertNull(s().confirm());
        assertNull(s().job());
        assertEquals(List.of(), backend.methods());
    }

    // ------------------------------------------------------------------ files

    @Test
    void asksBeforeDiscardingUnsavedChanges() {
        init();
        store.setName("Changed");
        loop.run();
        backend.forget();
        store.newProjectAction();
        loop.run();
        assertEquals("Discard unsaved changes?", s().confirm().title());
        assertEquals("This project has changes that are not saved. Starting a new project discards them.", s().confirm().description());
        assertEquals("Discard changes", s().confirm().confirm());
        assertTrue(s().confirm().destructive());
        store.answer(false);
        loop.run();
        assertEquals("Changed", s().project().get("name"));
        store.openProject("C:/a.warehousecube");
        loop.run();
        assertEquals("This project has changes that are not saved. Opening another project discards them.", s().confirm().description());
        store.answer(false);
        loop.run();
        assertEquals(List.of(), backend.methods());
        store.newProjectAction();
        loop.run();
        store.answer(true);
        loop.run();
        assertEquals("Untitled load", s().project().get("name"));
        assertFalse(s().dirty());
        loop.advance(250);
        assertEquals(List.of("set_dirty", "check_lines", "check_truck").subList(0, 1), backend.methods().subList(0, 1));
        assertFalse(backend.methods().contains("check_lines"));       // an empty list is not sent
        assertTrue(backend.methods().contains("set_dirty"));
    }

    @Test
    void opensAProjectFillsInWhatIsMissingAndShowsTheNotices() {
        init();
        backend.next("project_open", ok("project", Docs.of("name", "Dock 4", "trucks", Docs.listOf(Docs.of("id", "t1")), "plans", Docs.listOf(plan("p1", "h1", true))),
                "path", "C:/d.warehousecube", "recent", Docs.listOf(Docs.of("path", "C:/d.warehousecube")), "notices", Docs.listOf("Made with an older version.")));
        store.setSection("truck");
        var opening = store.openProject(null);            // the backend has the file dialog
        loop.runWork();
        assertTrue(opening.isSettled());
        assertEquals("{\"path\":null}", backend.last("project_open").json());
        assertEquals("C:/d.warehousecube", s().path());
        assertEquals("t1", s().project().get("active_truck_id"));
        assertEquals("p1", s().activePlanId());
        assertEquals(1, s().recent().size());
        assertNull(s().busy());
        assertEquals(List.of("Opened \"Dock 4\"", "Made with an older version."), toasts().stream().map(Toast::title).toList());
        assertEquals("info", lastToast().kind());
        loop.advance(250);
        assertEquals(List.of("project_open", "check_truck", "input_hash"), backend.methods());
        backend.next("project_open", ok("cancelled", true));
        store.openProject(null);
        loop.run();
        assertEquals("Dock 4", s().project().get("name"));
        backend.next("project_open", refuse("This is not a project file."));
        store.openProject("C:/bad.txt");
        loop.run();
        assertEquals("This is not a project file.", lastToast().title());
        assertNull(s().busy());
    }

    @Test
    void showsBusyWhileTheBackendWorks() {
        init();
        loop.hold = true;
        store.openProject("C:/d.warehousecube");
        loop.run();
        assertEquals("Opening…", s().busy());
        loop.runWork();
        assertNull(s().busy());
    }

    @Test
    void opensAChosenFileWhenTheBackendHasNoFileDialog() {
        backend.on("bootstrap", p -> ok("desktop", false, "prefs", Docs.of()));
        init();
        host.file = null;
        store.openProject(null);
        loop.run();
        assertEquals(List.of(".warehousecube,application/json"), host.accepts);
        assertEquals(List.of(), backend.methods());
        host.file = FileRef.of("dock.warehousecube", "{\"name\":\"D\"}".getBytes(StandardCharsets.UTF_8));
        backend.on("project_open_bytes", p -> ok("project", Docs.of("name", "D")));
        store.openProject(null);
        loop.run();
        assertEquals("{\"filename\":\"dock.warehousecube\",\"data_b64\":\"eyJuYW1lIjoiRCJ9\"}", backend.last("project_open_bytes").json());
        assertEquals("D", s().project().get("name"));
        assertNull(s().path());
    }

    @Test
    void takesDroppedFilesByTheirEnding() {
        init();
        backend.on("project_open_bytes", p -> ok("project", Docs.of("name", "D")));
        store.takeFile(FileRef.of("Load.WarehouseCube", new byte[] {1}));
        loop.run();
        assertEquals(List.of("project_open_bytes"), backend.methods());
        FileRef sheet = FileRef.of("freight.XLSX", new byte[] {1});
        store.takeFile(sheet);
        assertEquals("import", s().dialog());
        assertSame(sheet, s().importFile());
        store.takeFile(FileRef.of("notes.txt", new byte[] {1}));
        assertEquals("\"notes.txt\" is not a file this application reads.", lastToast().title());
        assertEquals("Freight: .xlsx, .xls or .csv. Project: .warehousecube.", lastToast().description());
        host.file = FileRef.of("more.csv", new byte[] {1});
        store.openDialog(null);
        store.chooseImportFile();
        loop.run();
        assertEquals(".xlsx,.xls,.csv,.warehousecube", host.accepts.get(host.accepts.size() - 1));
        assertEquals("import", s().dialog());
        assertSame(host.file, s().importFile());
    }

    @Test
    void savesTheProjectAndRemembersWhere() {
        init();
        store.setName("Dock 4");
        loop.run();
        backend.forget();
        backend.next("project_save", ok("saved", "C:/dock4.warehousecube", "recent", Docs.listOf(Docs.of("path", "C:/dock4.warehousecube"))));
        var saved = store.saveProject(false);
        loop.run();
        assertTrue(saved.value());
        Map<String, Object> sent = backend.calls.get(0).params();
        assertEquals("project_save", backend.calls.get(0).method());
        assertEquals(List.of("project", "path"), new ArrayList<>(sent.keySet()));
        assertNull(sent.get("path"));
        assertEquals("Dock 4", Docs.map(sent, "project").get("name"));
        assertEquals("C:/dock4.warehousecube", s().path());
        assertFalse(s().dirty());
        assertEquals(1, s().recent().size());
        assertEquals("Project saved", lastToast().title());
        assertEquals("C:/dock4.warehousecube", lastToast().description());
        assertEquals(List.of("project_save", "set_dirty"), backend.methods());
        store.saveProject();
        loop.run();
        assertEquals("C:/dock4.warehousecube", backend.last("project_save").params().get("path"));
        store.saveProject(true);
        loop.run();
        assertNull(backend.last("project_save").params().get("path"));
        backend.next("project_save", ok("cancelled", true));
        var cancelled = store.saveProject(true);
        loop.run();
        assertFalse(cancelled.value());
        backend.next("project_save", refuse("The disk is full."));
        var failed = store.saveProject(true);
        loop.run();
        assertFalse(failed.value());
        assertEquals("The disk is full.", lastToast().title());
        assertNull(s().busy());
    }

    @Test
    void staysDirtyWhenTheProjectChangedWhileItWasBeingSaved() {
        init();
        store.setName("Dock 4");
        loop.run();
        loop.hold = true;
        store.saveProject(false);
        loop.run();
        assertEquals("Saving…", s().busy());
        store.setName("Dock 5");
        loop.runWork();
        loop.hold = false;
        loop.run();
        assertTrue(s().dirty());
    }

    @Test
    void asksBeforeSavingOrExportingAnInvalidPlan() {
        init();
        open(plan("p1", "h1", false), plan("p2", "h1", false));
        store.saveProject(false);
        loop.run();
        assertEquals("This plan is INVALID", s().confirm().title());
        assertEquals("2 plans in this project did not pass the checks and must not be used for loading. Save anyway? It stays marked as invalid.",
                s().confirm().description());
        assertEquals("Save anyway", s().confirm().confirm());
        store.answer(false);
        loop.run();
        assertEquals(List.of(), backend.methods());
        store.setSettings(Docs.of("mode", "balanced"));
        backend.on("input_hash", p -> ok("hash", "other"));
        loop.advance(250);
        backend.forget();
        store.exportPlans("csv");
        loop.run();
        assertEquals("The plan is outdated", s().confirm().title());
        assertEquals("Export anyway", s().confirm().confirm());
        store.answer(true);
        loop.run();
        assertEquals("This plan is INVALID", s().confirm().title());
        assertEquals("Export anyway", s().confirm().confirm());
        store.answer(true);
        backend.next("export_csv", ok("saved", "C:/out/assign.csv"));
        loop.run();
        assertEquals(List.of("export_csv"), backend.methods());
        assertEquals(List.of("project", "plan_ids", "units"), new ArrayList<>(backend.calls.get(0).params().keySet()));
        assertNull(backend.calls.get(0).params().get("plan_ids"));
        assertEquals("CSV assignment saved", lastToast().title());
        assertEquals("C:/out/assign.csv", lastToast().description());
    }

    @Test
    void exportsWithPicturesOfEveryPlanAndPutsTheScreenBack() {
        init();
        open(plan("p1", "h1", true, placement(1, 1, false)), plan("p2", "h1", true));
        store.selectPlan("p2");
        store.select("0#1");
        List<String> shown = new ArrayList<>();
        Capture.registerCapture(() -> {
            shown.add(s().activePlanId() + ":" + s().selected());
            return "data:image/png;base64," + s().activePlanId();
        });
        backend.next("export_pdf", ok("saved", "C:/out/report.pdf", "download", "/api/file/report.pdf"));
        store.exportPlans("pdf");
        loop.run();
        assertEquals("Exporting…", s().busy());
        loop.advance(100);
        assertEquals(List.of("p1:null", "p2:null"), shown);
        Map<String, Object> sent = backend.last("export_pdf").params();
        assertEquals(List.of("project", "plan_ids", "units", "images"), new ArrayList<>(sent.keySet()));
        assertEquals("{\"p1\":\"data:image/png;base64,p1\",\"p2\":\"data:image/png;base64,p2\"}", com.warehousecube.ui.lib.Js.stringify(sent.get("images")));
        assertEquals("p2", s().activePlanId());
        assertEquals("0#1", s().selected());
        assertNull(s().busy());
        assertEquals("PDF report saved", lastToast().title());
        assertEquals(List.of(), host.downloads);                // the backend saved it itself

        backend.next("export_xlsx", ok("cancelled", true));
        int before = toasts().size();
        store.exportPlans("xlsx");
        loop.run();
        assertEquals(before, toasts().size());

        backend.next("export_png", ok("saved", "C:/out/x.png"));
        store.exportPlans("png");
        loop.advance(100);
        assertEquals("{\"image\":\"data:image/png;base64,p2\",\"suggested_name\":\"Dock 4-truck-1\"}", backend.last("export_png").json());
        assertEquals("Image saved", lastToast().title());

        Capture.registerCapture(null);
        store.exportPlans("png");
        loop.advance(100);
        assertEquals("The 3D view is not available, so there is no picture to save.", lastToast().title());
        assertNull(s().busy());
    }

    @Test
    void handsOverDownloadsWhenTheBackendHasNoFileDialog() {
        backend.on("bootstrap", p -> ok("desktop", false, "prefs", Docs.of()));
        init();
        backend.next("template", ok("saved", "template.xlsx", "download", "/api/file/template.xlsx"));
        store.downloadTemplate("xlsx");
        loop.run();
        assertEquals("{\"units\":\"imperial\",\"format\":\"xlsx\"}", backend.last("template").json());
        assertEquals(List.of("/api/file/template.xlsx"), host.downloads);
        assertEquals("Template saved", lastToast().title());
        store.setUnits("mm", "kg");
        store.downloadTemplate("csv");
        loop.run();
        assertEquals("{\"units\":\"metric\",\"format\":\"csv\"}", backend.last("template").json());
    }

    @Test
    void printsWhatTheBackendWrites() {
        init();
        open(plan("p1", "h1", true), plan("p2", "h1", true));
        backend.on("print_html", p -> ok("html", "<html>steps</html>"));
        store.printInstructions(true);
        loop.advance(100);
        assertEquals(List.of("p1", "p2"), Docs.list(backend.last("print_html").params(), "plan_ids"));
        assertEquals(List.of("project", "plan_ids", "units", "images"), new ArrayList<>(backend.last("print_html").params().keySet()));
        assertEquals(List.of("<html>steps</html>"), host.printed);
        store.printInstructions(false);
        loop.advance(100);
        assertEquals(List.of("p1"), Docs.list(backend.last("print_html").params(), "plan_ids"));
        backend.on("print_pallets", p -> ok("html", "<html>labels</html>"));
        store.printPallets("labels", Docs.of("labels", Docs.listOf("PLT-001")));
        loop.run();
        Map<String, Object> sent = backend.last("print_pallets").params();
        assertEquals(List.of("project", "what", "units", "labels"), new ArrayList<>(sent.keySet()));
        assertFalse(Docs.map(sent, "project").containsKey("plans"));
        assertFalse(Docs.map(sent, "project").containsKey("remaining"));
        assertEquals(3, host.printed.size());
        host.printFailure = new IllegalStateException("no printer");
        store.printPallets("loading");
        loop.run();
        assertEquals("Printing could not start: no printer", lastToast().title());
        backend.next("export_pallets_xlsx", ok("saved", "C:/out/pallets.xlsx"));
        store.exportPallets();
        loop.run();
        assertEquals("Pallet workbook saved", lastToast().title());
    }

    @Test
    void removesAProjectFromTheRecentList() {
        init();
        backend.next("recent_remove", ok("recent", Docs.listOf()));
        store.removeRecent("C:/a.warehousecube");
        loop.run();
        assertEquals("{\"path\":\"C:/a.warehousecube\"}", backend.last("recent_remove").json());
        assertEquals(0, s().recent().size());
    }

    // ------------------------------------------------------------------ confirmation

    @Test
    void asksOneQuestionAndGivesTheAnswer() {
        init();
        var yes = store.ask("Delete the pallet?", null, null, true);
        assertEquals("Delete the pallet?", s().confirm().title());
        assertNull(s().confirm().confirm());
        store.answer(true);
        assertNull(s().confirm());
        loop.run();
        assertTrue(yes.value());
        var no = store.ask("Again?", "Really", "Yes");
        store.answer(false);
        loop.run();
        assertFalse(no.value());
        store.answer(true);                                  // nothing is being asked
    }

    // ------------------------------------------------------------------ pallets

    private static Map<String, Object> whAnswer(Object lines, Object pallets, String message) {
        Map<String, Object> a = ok("project", Docs.of("lines", lines, "pallets", pallets, "pallet_settings", Docs.of("length_cm", 121.92),
                "consolidations", Docs.listOf(), "load", Docs.of("mode", "by_truck")),
                "views", Docs.listOf(), "totals", Docs.of("boxes", 4L), "orders", Docs.listOf(), "review", Docs.of("needs_review", false), "results", Docs.of());
        if (message != null) {
            a.put("message", message);
        }
        return a;
    }

    @Test
    void asksForThePalletFiguresWhenAPalletSectionOpensAndAgainAfterEdits() {
        init();
        backend.on("wh_state", p -> whAnswer(Docs.list(Docs.map(p, "project"), "lines"), Docs.listOf(), null));
        store.setSection("pallets");
        store.setSection("pallets");
        loop.run();
        assertEquals(List.of("wh_state"), backend.methods());
        assertFalse(Docs.map(backend.calls.get(0).params(), "project").containsKey("plans"));
        assertEquals(4L, Docs.map(s().wh(), "totals").get("boxes"));
        assertFalse(s().dirty());
        store.addLine(line("f1"));
        loop.advance(199);
        assertEquals(1, backend.of("wh_state").size());
        loop.advance(1);
        assertEquals(2, backend.of("wh_state").size());
        // an answer for a project that was edited meanwhile is not shown: the question is asked again
        loop.hold = true;
        store.whRefresh();
        loop.run();
        store.addLine(line("f2"));
        Map<String, Object> shown = s().wh();
        loop.runWork();
        loop.hold = false;
        loop.run();
        assertSame(shown, s().wh());
        loop.advance(250);
        assertNotSame(shown, s().wh());
        backend.on("wh_state", p -> refuse("The pallets cannot be read."));
        store.whRefresh();
        loop.run();
        assertEquals("The pallets cannot be read.", s().whError());
        store.setSection("truck");
        store.addLine(line("f3"));
        int asked = backend.of("wh_state").size();
        loop.advance(1000);
        assertEquals(asked, backend.of("wh_state").size());
    }

    @Test
    void carriesOutPalletActionsOneAtATimeEachFromWhatTheOneBeforeLeft() {
        init();
        store.setLines(List.of(line("f1")));
        loop.advance(300);
        backend.forget();
        backend.on("wh_apply", p -> {
            Map<String, Object> project = Docs.map(p, "project");
            List<Object> pallets = new ArrayList<>(Docs.list(project, "pallets"));
            pallets.add(Docs.of("label", Docs.map(p, "action").get("label")));
            return whAnswer(Docs.list(project, "lines"), pallets, "Pallet " + Docs.map(p, "action").get("label") + " added.");
        });
        loop.hold = true;
        var first = store.whAct(Docs.of("type", "pallet_add", "label", "A"));
        var second = store.whAct(Docs.of("type", "pallet_add", "label", "B"), true);
        assertTrue(s().whBusy());
        loop.run();
        assertEquals(1, loop.waitingWork());                 // the second waits for the first
        loop.runWork();
        assertTrue(first.isSettled());
        assertTrue(first.value());
        assertFalse(second.isSettled());
        assertTrue(s().whBusy());
        loop.runWork();
        assertTrue(second.value());
        assertFalse(s().whBusy());
        assertEquals(List.of("wh_apply", "wh_apply"), backend.methods());
        assertEquals("{\"type\":\"pallet_add\",\"label\":\"A\"}", com.warehousecube.ui.lib.Js.stringify(backend.calls.get(0).params().get("action")));
        assertEquals(0, Docs.list(Docs.map(backend.calls.get(0).params(), "project"), "pallets").size());
        assertEquals(1, Docs.list(Docs.map(backend.calls.get(1).params(), "project"), "pallets").size());
        assertEquals(2, Docs.list(s().project(), "pallets").size());
        assertEquals(List.of("Pallet A added."), toasts().stream().map(Toast::title).toList());
        assertTrue(s().dirty());
        loop.hold = false;
        loop.advance(1000);
        assertEquals(0, backend.of("wh_state").size());      // the answer already covers the project on screen
    }

    @Test
    void keepsUnchangedFreightRecordsAndChecksTheChangedOnes() {
        init();
        Map<String, Object> f1 = line("f1");
        Map<String, Object> f2 = line("f2");
        open(plan("p1", "h1", true));
        store.setLines(List.of(f1, f2));
        backend.on("input_hash", p -> ok("hash", "h1"));
        loop.advance(300);
        assertFalse(s().outdated());
        backend.forget();
        backend.on("wh_apply", p -> {
            List<Map<String, Object>> lines = Docs.maps(Docs.map(p, "project"), "lines");
            return whAnswer(Docs.listOf(lines.get(0), Docs.with(lines.get(1), "qty_packed", 1L)), Docs.listOf(), null);
        });
        store.whAct(Docs.of("type", "pack", "line_id", "f2"));
        loop.run();
        List<Map<String, Object>> now = Docs.maps(s().project(), "lines");
        assertSame(f1, now.get(0));
        assertNotSame(f2, now.get(1));
        assertEquals(1L, now.get(1).get("qty_packed"));
        assertTrue(s().outdated());
        loop.advance(250);
        assertEquals(List.of("wh_apply", "check_lines", "input_hash"), backend.methods());
        assertFalse(s().outdated());
    }

    @Test
    void showsARefusalAndGoesOnWithTheNextAction() {
        init();
        backend.next("wh_apply", refuse("That label is taken."));
        backend.next("wh_apply", whAnswer(Docs.listOf(), Docs.listOf(Docs.of("label", "B")), null));
        var first = store.whAct(Docs.of("type", "pallet_add", "label", "A"));
        var second = store.whAct(Docs.of("type", "pallet_add", "label", "B"));
        loop.run();
        assertFalse(first.value());
        assertTrue(second.value());
        assertEquals(List.of("That label is taken."), toasts().stream().map(Toast::title).toList());
        assertFalse(s().whBusy());
    }

    @Test
    void tellsTheCallerOfAnActionWhatWasSaidInsteadOfShowingARefusal() {
        init();
        backend.next("wh_apply", refuse("PLT-005 is step 5 of the plan, and the next step is 1."));
        backend.next("wh_apply", whAnswer(Docs.listOf(), Docs.listOf(Docs.of("label", "B")), "B is confirmed as loaded (step 1)."));
        var refused = store.whActTold(Docs.of("type", "confirm_load", "label", "PLT-005"));
        var done = store.whActTold(Docs.of("type", "confirm_load", "label", "B"));
        loop.run();
        assertEquals(new Store.WhOutcome(false, "PLT-005 is step 5 of the plan, and the next step is 1."), refused.value());
        assertEquals(new Store.WhOutcome(true, "B is confirmed as loaded (step 1)."), done.value());
        assertEquals(List.of("B is confirmed as loaded (step 1)."), toasts().stream().map(Toast::title).toList(),
                "the refusal is the caller's to show; what was done is shown as always");
        assertEquals(1, Docs.list(s().project(), "pallets").size());
        assertEquals(List.of("wh_apply", "wh_apply"), backend.methods().stream().filter(m -> m.equals("wh_apply")).toList());
        assertFalse(s().whBusy());
    }

    @Test
    void tellsWhenTheProjectInTheWindowIsAnotherOne() {
        init();
        int[] told = {0};
        Runnable off = store.onProjectReplaced(() -> told[0]++);
        store.setName("Renamed");
        assertEquals(0, told[0], "a change of the project is not another project");
        store.newProjectAction();
        loop.run();
        store.answer(true);
        loop.run();
        assertEquals(1, told[0]);
        off.run();
        store.newProjectAction();
        loop.run();
        assertEquals(1, told[0], "no longer listening");
    }

    @Test
    void doesNotAdoptAnAnswerForAProjectThatChangedMeanwhile() {
        init();
        backend.on("wh_apply", p -> whAnswer(Docs.listOf(), Docs.listOf(Docs.of("label", "A")), "Added."));
        loop.hold = true;
        var act = store.whAct(Docs.of("type", "pallet_add", "label", "A"));
        loop.run();
        store.setName("Renamed meanwhile");
        loop.runWork();
        loop.runWork();
        assertFalse(act.value());
        assertEquals("The project changed while this was being done. Try again.", toasts().get(0).title());
        assertEquals(0, Docs.list(s().project(), "pallets").size());
    }

    @Test
    void importsPalletColumnsThroughTheBackend() {
        init();
        backend.on("wh_import", p -> whAnswer(p.get("lines"), p.get("pallets"), "3 pallets imported."));
        Map<String, Object> info = Docs.of("filename", "manifest.xlsx");
        var done = store.importWarehouse(List.of(line("f1")), List.of(Docs.of("label", "PLT-001")), "replace", info);
        loop.run();
        assertEquals("3 pallets imported.", done.value());
        assertEquals(List.of("project", "lines", "pallets", "mode"), new ArrayList<>(backend.last("wh_import").params().keySet()));
        assertSame(info, s().project().get("import_info"));
        assertEquals(1, Docs.list(s().project(), "pallets").size());
        assertTrue(s().dirty());
        backend.on("wh_import", p -> refuse("The file names a pallet twice."));
        var failed = store.importWarehouse(List.of(), List.of(), "update", info);
        loop.run();
        assertEquals("The file names a pallet twice.", failed.error().getMessage());
    }

    @Test
    void runsAPalletCalculationPollsItAndTakesTheResult() {
        init();
        backend.on("wh_apply", p -> whAnswer(Docs.listOf(), Docs.listOf(Docs.of("label", "A")), null));
        backend.on("wh_state", p -> {
            Map<String, Object> answer = whAnswer(Docs.listOf(), Docs.list(Docs.map(p, "project"), "pallets"), null);
            Docs.map(answer, "project").put("consolidations", Docs.list(Docs.map(p, "project"), "consolidations"));
            return answer;
        });
        backend.on("wh_job_start", p -> ok("job_id", "w1"));
        backend.next("job_status", ok("state", "running", "progress", 0.5));
        backend.next("job_status", ok("state", "done", "result", Docs.of("kind", "consolidate", "plan_id", "c7", "message", "2 pallets fewer.",
                "project", Docs.of("consolidations", Docs.listOf(Docs.of("id", "c7", "status", "proposed"))))));
        loop.hold = true;
        store.whAct(Docs.of("type", "pallet_add", "label", "A"));
        loop.run();
        store.startWhJob("consolidate", Docs.of("strategy", "stack_pallets"));
        assertEquals("", s().whJob().id());
        store.startWhJob("consolidate");
        assertEquals("Wait for the pallet planning to finish, or cancel it.", Store.optimizeBlocker(s()));
        loop.run();
        assertEquals(1, loop.waitingWork());
        assertEquals(List.of(), backend.methods());
        loop.hold = false;
        loop.run();
        // the change that was on its way is part of what is planned
        assertEquals(List.of("wh_apply", "set_dirty", "wh_job_start"), backend.methods().stream().filter(m -> !m.equals("wh_state")).toList());
        Map<String, Object> start = backend.last("wh_job_start").params();
        assertEquals(List.of("kind", "project", "request"), new ArrayList<>(start.keySet()));
        assertEquals(1, Docs.list(Docs.map(start, "project"), "pallets").size());
        assertEquals("stack_pallets", Docs.map(start, "request").get("strategy"));
        assertEquals("w1", s().whJob().id());
        loop.advance(150);
        assertEquals(0.5, s().whJob().status().get("progress"));
        store.whAct(Docs.of("type", "pallet_add", "label", "B"));
        loop.run();
        assertEquals("Wait for the running calculation to finish, or cancel it.", lastToast().title());
        loop.advance(299);
        assertNotNull(s().whJob());
        loop.advance(1);
        assertNull(s().whJob());
        assertEquals("c7", s().consolidationId());
        assertEquals(1, Docs.list(s().project(), "consolidations").size());
        assertEquals("Consolidation proposed", lastToast().title());
        assertEquals("2 pallets fewer.", lastToast().description());
        assertEquals("wh_state", backend.calls.get(backend.calls.size() - 1).method());
    }

    @Test
    void cancelsAPalletCalculationWithoutChangingAnything() {
        init();
        backend.on("wh_job_start", p -> ok("job_id", "w2"));
        backend.on("job_status", p -> ok("state", "running"));
        store.startWhJob("load_plan");
        loop.advance(150);
        store.cancelWhJob();
        store.cancelWhJob();
        assertTrue(s().whJob().cancelling());
        backend.on("job_status", p -> ok("state", "cancelled", "result", null));
        loop.advance(300);
        assertEquals(1, backend.of("job_cancel").size());
        assertNull(s().whJob());
        assertEquals("Cancelled. Nothing was changed.", lastToast().title());
        assertEquals("info", lastToast().kind());

        backend.on("job_status", p -> ok("state", "error", "error", "The trailer is too small."));
        store.startWhJob("load_plan");
        loop.advance(150);
        assertEquals("The trailer is too small.", lastToast().title());
        backend.on("job_status", p -> ok("state", "done", "result", Docs.of("kind", "load_plan", "message", "Ready.", "project", Docs.of("load", Docs.of("mode", "by_packed")))));
        store.startWhJob("load_plan");
        loop.advance(150);
        assertEquals("Loading plan ready for review", lastToast().title());
        assertEquals("by_packed", Docs.map(s().project(), "load").get("mode"));
        backend.next("wh_job_start", refuse("Nothing to plan."));
        store.startWhJob("load_plan");
        loop.run();
        assertNull(s().whJob());
        assertEquals("Nothing to plan.", lastToast().title());
    }

    @Test
    void doesNotStartAPalletCalculationDuringAnOptimization() {
        readyToOptimize();
        backend.on("optimize_start", p -> ok("job_id", "j1"));
        backend.on("job_status", p -> ok("state", "running"));
        store.optimize();
        loop.run();
        store.startWhJob("load_plan");
        assertNull(s().whJob());
        assertEquals("Cancel the running optimization first.", lastToast().title());
        store.newProjectAction();
        store.openProject("x");
        store.openProjectFile(FileRef.of("a.warehousecube", new byte[0]));
        store.takeFile(FileRef.of("a.csv", new byte[0]));
        assertEquals(5, toasts().size());
        assertNull(s().dialog());
    }

    @Test
    void selectsPalletsAndConsolidations() {
        init();
        store.selectPallet("PLT-002");
        store.selectConsolidation("c1");
        assertEquals("PLT-002", s().palletLabel());
        assertEquals("c1", s().consolidationId());
        assertEquals(7, Store.SECTIONS.size());
        assertEquals("Load Planner", Store.SECTIONS.get(4).label());
    }
}
