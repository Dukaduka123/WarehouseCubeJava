package com.warehousecube.ui.center;

import static com.warehousecube.ui.state.FakeBackend.ok;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Capture;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.state.FakeBackend;
import com.warehousecube.ui.state.FakeHost;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.state.TestLoop;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Playing the loading sequence, and the words of the panel under the 3D view. */
class CenterLogicTest {
    private TestLoop loop;
    private Store store;

    @BeforeEach
    void start() {
        loop = new TestLoop();
        FakeBackend backend = new FakeBackend();
        backend.on("bootstrap", p -> ok("app_version", "1.1.1", "desktop", true, "custom_trucks", Docs.listOf(), "recent", Docs.listOf(),
                "default_settings", Docs.of("mode", "quick"), "prefs", Docs.of()));
        backend.on("check_lines", p -> ok("problems", Docs.listOf()));
        backend.on("check_truck", p -> ok("problems", Docs.listOf(), "usable_volume_m3", 100.5));
        backend.on("input_hash", p -> ok("hash", "h1"));
        store = new Store(backend, loop, new FakeHost(loop));
        store.init();
        loop.run();
        List<Object> placements = new ArrayList<>();
        for (long step = 1; step <= 5; step++) {
            placements.add(Docs.of("step", step, "line", 0L, "unit", step, "x", 0L, "y", 0L, "z", 0L, "l", 60L, "w", 40L, "h", 40L, "on", Docs.listOf(),
                    "locked", false));
        }
        Map<String, Object> plan = Docs.of("id", "p1", "truck_id", "t1", "truck", Docs.of("id", "t1"), "load_number", 1L, "lines", Docs.listOf(),
                "settings", Docs.of("mode", "quick"), "input_hash", "h1", "valid", true, "edited", false, "placements", placements);
        backend.next("project_open", ok("project", Docs.of("name", "Dock 4", "trucks", Docs.listOf(Docs.of("id", "t1", "name", "Van")),
                "lines", Docs.listOf(Project.newLine(Docs.of("id", "f1", "sku", "A", "length_cm", 60L, "width_cm", 40L, "height_cm", 40L))),
                "plans", Docs.listOf(plan)), "path", "C:/loads/dock4.warehousecube"));
        store.openProject("C:/loads/dock4.warehousecube");
        loop.advance(300);
    }

    @AfterEach
    void stop() {
        Capture.registerCapture(null);
    }

    @Test
    void theTimeBetweenTwoUnitsFollowsTheSpeed() {
        assertEquals(1800, Playback.interval(0.5));
        assertEquals(900, Playback.interval(1));
        assertEquals(450, Playback.interval(2));
        assertEquals(225, Playback.interval(4));
        assertEquals(90, Playback.interval(10));
        assertEquals(40, Playback.interval(1000));
    }

    @Test
    void playingAddsAUnitPerTickAndStopsAtTheLast() {
        assertEquals(5, Playback.units(store.get()));
        Playback playback = new Playback(store);
        store.subscribe((now, before) -> playback.sync());
        playback.start();
        store.setPlaying(true);
        assertEquals(Integer.valueOf(1), store.get().upTo(), "playing from the end starts over");
        loop.advance(899);
        assertEquals(Integer.valueOf(1), store.get().upTo());
        loop.advance(1);
        assertEquals(Integer.valueOf(2), store.get().upTo());
        loop.advance(900);
        assertEquals(Integer.valueOf(3), store.get().upTo());
        loop.advance(1800);
        assertEquals(Integer.valueOf(5), store.get().upTo());
        assertTrue(store.get().playing());
        loop.advance(900);
        assertFalse(store.get().playing(), "one tick after the last unit playing stops");
        loop.advance(5000);
        assertEquals(Integer.valueOf(5), store.get().upTo());
    }

    @Test
    void pausingAndTheSpeedTakeEffectAtOnce() {
        Playback playback = new Playback(store);
        store.subscribe((now, before) -> playback.sync());
        playback.start();
        store.setPlaying(true);
        loop.advance(900);
        assertEquals(Integer.valueOf(2), store.get().upTo());
        store.setPlaying(false);
        loop.advance(5000);
        assertEquals(Integer.valueOf(2), store.get().upTo());
        store.setPlaying(true);
        store.setSpeed(10);
        loop.advance(89);
        assertEquals(Integer.valueOf(2), store.get().upTo());
        loop.advance(1);
        assertEquals(Integer.valueOf(3), store.get().upTo());
        playback.stop();
        loop.advance(5000);
        assertEquals(Integer.valueOf(3), store.get().upTo(), "a stopped player leaves the state alone");
    }

    @Test
    void theWordsOfThePanel() {
        assertEquals("All 671 units loaded", CenterPanel.sequenceText(671, 671));
        assertEquals("Loaded 12 of 1,671", CenterPanel.sequenceText(12, 1671));
        assertEquals(1, CenterPanel.instructionStep(null, 10));
        assertEquals(10, CenterPanel.instructionStep(99, 10));
        assertEquals(4, CenterPanel.instructionStep(4, 10));
        assertEquals("INVALID · 1 violation", CenterPanel.invalidText(1));
        assertEquals("INVALID · 12 violations", CenterPanel.invalidText(12));
        assertEquals("Lock the units that must stay where they are first", CenterPanel.reoptimizeTip(0));
        assertEquals("Keeps the 1 locked unit in place and plans everything else again", CenterPanel.reoptimizeTip(1));
        assertEquals("Keeps the 3 locked units in place and plans everything else again", CenterPanel.reoptimizeTip(3));
    }

    @Test
    void theMoveStepsFollowTheUnitAndOrientationsAreNamedInIt() {
        assertSame(CenterPanel.IMPERIAL_STEPS, CenterPanel.moveSteps("in"));
        assertSame(CenterPanel.IMPERIAL_STEPS, CenterPanel.moveSteps("ft"));
        assertSame(CenterPanel.METRIC_STEPS, CenterPanel.moveSteps("cm"));
        assertSame(CenterPanel.METRIC_STEPS, CenterPanel.moveSteps("mm"));
        assertEquals(15.24, CenterPanel.IMPERIAL_STEPS.get(2).cm());
        assertEquals("6 in", CenterPanel.IMPERIAL_STEPS.get(2).label());
        assertEquals("10 cm", CenterPanel.METRIC_STEPS.get(2).label());
        Map<String, Object> o = Docs.of("l", 30.48, "w", 40.64, "h", 30.48, "turn", "quarter");
        String text = CenterPanel.orientationText(o, "in");
        assertTrue(text.startsWith("12 × 16 × 12 in · "), text);
        assertEquals("30.5 × 40.6 × 30.5 cm · sideways", CenterPanel.orientationText(Docs.with(o, "turn", "sideways"), "cm"));
        assertNull(store.get().upTo());
    }
}
