package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Docs;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The document for the loader's phone: the words of Loading Mode, nothing made up, and when an airbag is due. */
class PhoneStateTest {
    private static Map<String, Object> unit(String label, long step, double x, double y) {
        return Docs.of("label", label, "step", step, "kind", "ready", "placed", true, "x", x, "y", y, "z", 0.0, "l", 120.0, "w", 100.0, "h", 90.0,
                "boxes", 8L, "gross_kg", 200.0, "product_volume_m3", 1.0, "destination", "Columbus, OH", "warnings", List.of(), "forecast", false);
    }

    private static Map<String, Object> pallet(String label, String packing, Map<String, Object> loaded) {
        return Docs.of("label", label, "barcode", "BC-" + label, "packing_status", packing, "exception", null, "loaded", loaded);
    }

    /**
     * A trailer 240 wide. A and B side by side at the front wall (B leaves 20 to the right wall),
     * behind them the banded stack C + D on the left, E beside it (still in packing), and F has no place.
     */
    private static Map<String, Object> record() {
        Map<String, Object> a = unit("A", 1, 0, 0);
        Map<String, Object> b = unit("B", 2, 0, 120);
        b.put("warnings", new ArrayList<>(List.of("Its size is an estimate: measure the finished pallet.")));
        Map<String, Object> c = unit("C", 3, 120, 0);
        c.put("built", true);
        c.put("under", "D");
        c.put("tier", "lower");
        Map<String, Object> d = unit("D", 4, 120, 0);
        d.put("built", true);
        d.put("tier", "upper");
        d.put("on", "C");
        d.put("z", 90.0);
        d.put("h", 60.0);
        d.put("stack", "unverified");
        Map<String, Object> e = unit("E", 5, 120, 120);
        Map<String, Object> f = unit("F", 6, 0, 0);
        f.put("placed", false);
        return Docs.of("id", "lp1", "version", 3L, "units", new ArrayList<>(List.of(e, d, a, f, c, b)),
                "plan", Docs.of("valid", true, "truck", Docs.of("name", "Trailer 1", "length_cm", 1360.0, "width_cm", 240.0, "height_cm", 260.0)));
    }

    private static List<Map<String, Object>> pallets(String... loaded) {
        List<String> on = List.of(loaded);
        List<Map<String, Object>> out = new ArrayList<>();
        for (String label : List.of("A", "B", "C", "D", "E", "F")) {
            out.add(pallet(label, "E".equals(label) ? "in_packing" : "packed", on.contains(label) ? Docs.of("seq", (long) on.indexOf(label) + 1, "z", 0.0) : null));
        }
        return out;
    }

    private static Map<String, Object> project(Map<String, Object> record, List<Map<String, Object>> pallets) {
        return Docs.of("name", "Load 7", "units", Docs.of("length", "cm", "weight", "kg"), "pallets", pallets, "load", Docs.of("plan", record));
    }

    /** Two bags: A1 between B and the right wall, A2 between E and the right wall. */
    private static Map<String, Object> airbags() {
        return Docs.of("count", 2L, "volume_m3", 0.4, "options", Docs.of("min_gap_cm", 10.0, "max_gap_cm", 40.0), "bags", List.of(
                Docs.of("id", "A1", "x", 0.0, "y", 220.0, "z", 0.0, "length", 120.0, "width", 20.0, "height", 90.0, "gap_cm", 20.0, "across", "width",
                        "of", 1L, "volume_m3", 0.2, "between", List.of("B", "the right wall")),
                Docs.of("id", "A2", "x", 120.0, "y", 220.0, "z", 0.0, "length", 120.0, "width", 20.0, "height", 90.0, "gap_cm", 20.0, "across", "width",
                        "of", 1L, "volume_m3", 0.2, "between", List.of("E", "the right wall"))));
    }

    private static Map<String, Object> plan(Map<String, Object> doc) {
        return Docs.map(doc, "plan");
    }

    private static Map<String, Object> step(Map<String, Object> doc, int n) {
        return Docs.maps(plan(doc), "steps").get(n - 1);
    }

    @Test
    void withoutAnApprovedPlanItSaysSo() {
        Map<String, Object> doc = PhoneState.of(Docs.of("name", "Load 7", "load", Docs.of("pending", record())), null, null);
        assertEquals(Boolean.TRUE, doc.get("ok"));
        assertTrue(doc.containsKey("plan"));
        assertNull(doc.get("plan"), "a plan that is not approved is no plan to load from");
        assertEquals(PhoneState.NO_PLAN, doc.get("message"));
        assertEquals(SafetyNote.TEXT, doc.get("notice"));
        assertEquals(Docs.of("length", "in", "weight", "lb"), doc.get("units"));
        assertTrue(Docs.str(doc, "version").matches("[0-9a-f]{16}"));
    }

    @Test
    void theHeadOfTheDocument() {
        Map<String, Object> doc = PhoneState.of(project(record(), pallets()), null, null);
        assertEquals("Load 7", doc.get("project"));
        assertEquals("Trailer 1", doc.get("truck"));
        assertEquals(SafetyNote.TEXT, doc.get("notice"), "the note of every screen, word for word");
        Map<String, Object> plan = plan(doc);
        assertEquals("lp1", plan.get("id"));
        assertEquals("3", plan.get("version"));
        assertEquals("Loading sequence · version 3", plan.get("title"));
        assertEquals(Docs.of("length", 1360.0, "width", 240.0, "height", 260.0), plan.get("trailer"));
        assertEquals(Boolean.TRUE, plan.get("valid"));
        assertFalse(plan.containsKey("invalid"));
        assertFalse(plan.containsKey("review"));
        assertFalse(plan.containsKey("loaded"), "nothing is loaded: no weight is named");
        assertFalse(plan.containsKey("undo"));
        assertFalse(plan.containsKey("airbags"), "no airbags known: none shown");
        assertFalse(plan.containsKey("complete"));
    }

    @Test
    void everyWordOfAMoveIsLoadingModes() {
        Map<String, Object> record = record();
        List<Map<String, Object>> pallets = pallets("A");
        LoadingModel.Sequence seq = LoadingModel.sequence(record, pallets);
        Map<String, Object> doc = PhoneState.of(project(record, pallets), null, null);
        Map<String, Object> plan = plan(doc);
        assertEquals((long) seq.total(), plan.get("total"));
        assertEquals(4L, plan.get("total"), "the banded stack is one move; what has no place is none");
        assertEquals(1L, plan.get("done"));
        assertEquals(seq.done() + seq.progressTail(), plan.get("progress"));
        assertEquals(2L, plan.get("next"));
        assertEquals(Boolean.TRUE, plan.get("next_ready"));
        assertEquals(seq.confirmText(), plan.get("confirm"));
        assertEquals(PhoneState.CONFIRM_NOTE, plan.get("confirm_note"));
        List<Map<String, Object>> steps = Docs.maps(plan, "steps");
        assertEquals(seq.steps().size(), steps.size());
        for (int i = 0; i < steps.size(); i++) {
            Map<String, Object> u = seq.steps().get(i);
            Map<String, Object> s = steps.get(i);
            assertEquals((long) i + 1, s.get("n"));
            assertEquals(u.get("label"), s.get("label"));
            assertEquals(seq.stepTitle(u), s.get("title"));
            assertEquals(seq.stepState(u), s.get("state"));
            assertEquals(seq.panelHead(u), s.get("head"));
            assertEquals(seq.kindLine(u), s.get("kind"));
            assertEquals(seq.dimsLine(u, "cm"), s.get("dims"));
            assertEquals(seq.grossLine(u, "kg"), s.get("gross"));
            assertEquals(seq.stepLine(u), s.get("line"));
            assertEquals(Labels.positionText(u, "cm"), s.get("position"));
            assertEquals(seq.mayGoElsewhere(u), s.get("reportable"));
        }
        assertEquals(List.of("A", "B", "C", "E"), steps.stream().map(s -> s.get("label")).toList());
        assertEquals(List.of("loaded", "next", "todo", "waiting"), steps.stream().map(s -> s.get("state")).toList());
        assertEquals("20 cm from the right wall", step(doc, 2).get("right"));
        assertEquals(List.of(Docs.of("text", "Its size is an estimate: measure the finished pallet.",
                "tone", LoadingModel.warningTone("Its size is an estimate: measure the finished pallet.").name().toLowerCase(java.util.Locale.ROOT))),
                step(doc, 2).get("warnings"));
        assertEquals("Pallet", step(doc, 2).get("type"));
        assertEquals(Docs.of("x", 0.0, "y", 120.0, "z", 0.0, "l", 120.0, "w", 100.0, "h", 90.0), step(doc, 2).get("box"));
        // loaded so far, from what the plan says of the loaded pallets
        assertEquals(Docs.of("weight", "200 kg", "volume", "1 m³"), plan.get("loaded"));
        assertEquals("A", Docs.str(Docs.map(plan, "undo"), "label"));
        assertEquals("Record that A was unloaded", Docs.str(Docs.map(plan, "undo"), "text"));
    }

    @Test
    void aBandedStackIsOneMoveAndItsStatusIsNotSoftened() {
        Map<String, Object> doc = PhoneState.of(project(record(), pallets("A", "B")), null, null);
        Map<String, Object> s = step(doc, 3);
        assertEquals("C", s.get("label"));
        assertEquals("D", s.get("top"));
        assertEquals("with D banded on top: one stack, one move", s.get("with"));
        assertEquals("Banded stack of two pallets", s.get("type"));
        assertEquals("unverified", s.get("stack"));
        assertEquals("UNVERIFIED stack", s.get("stack_text"));
        assertEquals(90.0, Docs.num(Docs.map(s, "top_box"), "z"));
        assertFalse(s.containsKey("carries"));
        assertEquals("UNVERIFIED stack", PhoneState.stackText(Docs.of("stack", "unverified")));
        assertEquals("Forecast stack", PhoneState.stackText(Docs.of("stack", "forecast")));
        assertEquals("Verified stack", PhoneState.stackText(Docs.of("stack", "verified", "tier", "upper")));
        assertNull(PhoneState.stackText(Docs.of("stack", "verified", "tier", "lower")), "as in the Load Planner: said for the upper pallet only");
        assertNull(PhoneState.stackText(Docs.of()));
        assertEquals("Loose freight", PhoneState.typeText(Docs.of("loose", true), null));
        assertEquals("Pallet, stacked", PhoneState.typeText(Docs.of("on", "X"), null));
    }

    @Test
    void theDrawingIsGivenTheColoursOfTheWindowsView() {
        Map<String, Object> project = project(record(), pallets("A"));
        project.put("pallet_settings", Docs.of("deck_height_cm", 14.4));
        Map<String, Object> doc = PhoneState.of(project, null, null);
        Map<String, Object> scene = Docs.map(plan(doc), "scene");
        assertEquals("Pallet status", scene.get("title"));
        assertEquals(14.4, Docs.num(scene, "deck"));
        Map<String, Object> colors = Docs.map(scene, "colors");
        Map<String, Object> labels = Docs.map(scene, "labels");
        for (String kind : Labels.KIND_COLOR.keySet()) {
            assertEquals(Labels.KIND_COLOR.get(kind), colors.get(kind), kind);
            assertEquals(Labels.KIND_LABEL.get(kind), labels.get(kind), kind);
        }
        assertEquals(Labels.DECK_COLOR, colors.get("deck"));
        assertEquals(Labels.UNVERIFIED, colors.get("unverified"));
        assertEquals(Labels.AIRBAG_COLOR, colors.get("airbag"));
        assertEquals(Labels.AIRBAG_LABEL, labels.get("airbag"));
        assertEquals(List.of("in_packing", "forecast"), scene.get("glass"), "what the window draws see-through");
        assertEquals("loaded", step(doc, 1).get("kind_key"));
        assertEquals("ready", step(doc, 2).get("kind_key"));
        // the upper pallet of the stack nobody verified, banded on C
        assertEquals(Boolean.TRUE, step(doc, 3).get("top_unverified"));
        assertFalse(step(doc, 3).containsKey("unverified"));
        assertFalse(step(doc, 2).containsKey("loose"));
        // no deck height recorded: none is drawn
        assertEquals(0.0, Docs.num(Docs.map(plan(PhoneState.of(project(record(), pallets()), null, null)), "scene"), "deck"));
    }

    @Test
    void whatIsNotReadyIsNotOfferedAndTheEndIsNoPromise() {
        Map<String, Object> doc = PhoneState.of(project(record(), pallets("A", "B", "C", "D")), null, null);
        Map<String, Object> plan = plan(doc);
        assertEquals(4L, plan.get("next"));
        assertEquals(Boolean.FALSE, plan.get("next_ready"));
        assertEquals(Docs.of("title", "E is not ready", "body", PhoneState.NOT_READY), plan.get("not_ready"));
        assertEquals(Boolean.FALSE, step(doc, 4).get("ready"));
        assertEquals(Boolean.FALSE, step(doc, 4).get("reportable"));

        List<Map<String, Object>> all = pallets("A", "B", "C", "D", "E");
        all.get(4).put("packing_status", "packed");
        Map<String, Object> done = plan(PhoneState.of(project(record(), all), null, null));
        assertFalse(done.containsKey("next"));
        assertFalse(done.containsKey("confirm"));
        assertEquals(Docs.of("title", PhoneState.COMPLETE_TITLE, "body", PhoneState.COMPLETE_BODY), done.get("complete"));
        assertFalse((PhoneState.COMPLETE_TITLE + PhoneState.COMPLETE_BODY).toLowerCase(java.util.Locale.ROOT).contains("safe"));
    }

    @Test
    void aPlanThatFailedOrNeedsReviewSaysSo() {
        Map<String, Object> record = record();
        Docs.map(record, "plan").put("valid", false);
        Map<String, Object> review = Docs.of("needs_review", true, "reasons", List.of("PLT-9 was put on hold."));
        Map<String, Object> plan = plan(PhoneState.of(project(record, pallets()), review, null));
        assertEquals(Docs.of("title", PhoneState.INVALID_TITLE, "body", PhoneState.INVALID_BODY), plan.get("invalid"));
        assertEquals(Docs.of("title", PhoneState.REVIEW_TITLE, "body", LoadingModel.reviewText(review)), plan.get("review"));
    }

    @Test
    void aLoadedPalletIsDrawnWhereItWasRecorded() {
        List<Map<String, Object>> pallets = pallets("A");
        pallets.get(0).put("loaded", Docs.of("seq", 1L, "x", 5.0, "y", 7.0, "z", 0.0, "l", 100.0, "w", 120.0, "h", 90.0));
        Map<String, Object> doc = PhoneState.of(project(record(), pallets), null, null);
        assertEquals(Docs.of("x", 5.0, "y", 7.0, "z", 0.0, "l", 100.0, "w", 120.0, "h", 90.0), step(doc, 1).get("box"));
    }

    @Test
    void whatStandsNextToAnAirbag() {
        Map<String, Object> bag = Docs.of("x", 0.0, "y", 220.0, "length", 120.0, "width", 20.0);
        assertTrue(PhoneState.nextTo(bag, Docs.of("x", 0.0, "y", 120.0, "l", 120.0, "w", 100.0), 10), "it touches the bag across the width");
        assertTrue(PhoneState.nextTo(bag, Docs.of("x", 60.0, "y", 115.0, "l", 120.0, "w", 100.0), 10), "half beside it, 5 away: nearer than a gap that gets a bag");
        assertFalse(PhoneState.nextTo(bag, Docs.of("x", 0.0, "y", 0.0, "l", 120.0, "w", 100.0), 10), "another pallet stands between");
        assertFalse(PhoneState.nextTo(bag, Docs.of("x", 120.0, "y", 120.0, "l", 120.0, "w", 100.0), 10), "the row behind only meets its corner");
        assertTrue(PhoneState.nextTo(bag, Docs.of("x", 120.0, "y", 140.0, "l", 120.0, "w", 100.0), 10), "behind it and in its way");
        assertFalse(PhoneState.nextTo(bag, Docs.of("x", 140.0, "y", 140.0, "l", 120.0, "w", 100.0), 10), "20 behind it: not at this gap");
    }

    @Test
    void anAirbagIsDueOnceAllNextToItsGapIsLoaded() {
        Map<String, Object> none = Docs.map(plan(PhoneState.of(project(record(), pallets()), null, airbags())), "airbags");
        assertEquals(2L, none.get("count"));
        assertEquals(0L, none.get("due"));
        assertEquals(PhoneState.AIRBAG_RULE, none.get("rule"));
        assertEquals(PlannerModel.AIRBAG_NOTE, none.get("note"));
        assertEquals(Labels.AIRBAG_COLOR, none.get("color"));
        assertEquals("2 airbags · " + PlannerModel.airbagVolume(0.4, "cm") + " in total", none.get("total"));
        Map<String, Object> a1 = Docs.maps(none, "bags").get(0);
        assertEquals("A1", a1.get("id"));
        assertEquals(PlannerModel.airbagWhere(Docs.maps(airbags(), "bags").get(0)), a1.get("where"));
        assertEquals(PlannerModel.airbagLine(Docs.maps(airbags(), "bags").get(0), "cm"), a1.get("line"));
        assertEquals(List.of(2L), a1.get("moves"), "only B stands at this gap");
        assertEquals(2L, a1.get("after"));
        assertEquals(Boolean.FALSE, a1.get("due"));
        assertEquals(Docs.of("x", 0.0, "y", 220.0, "z", 0.0, "l", 120.0, "w", 20.0, "h", 90.0), a1.get("box"));

        Map<String, Object> afterA = Docs.map(plan(PhoneState.of(project(record(), pallets("A")), null, airbags())), "airbags");
        assertEquals(0L, afterA.get("due"), "A does not stand at a gap");
        Map<String, Object> afterB = Docs.map(plan(PhoneState.of(project(record(), pallets("A", "B")), null, airbags())), "airbags");
        assertEquals(1L, afterB.get("due"));
        assertEquals(Boolean.TRUE, Docs.maps(afterB, "bags").get(0).get("due"));
        Map<String, Object> a2 = Docs.maps(afterB, "bags").get(1);
        assertEquals(List.of(4L), a2.get("moves"));
        assertEquals(Boolean.FALSE, a2.get("due"), "E is not loaded");
    }

    @Test
    void anAirbagWithNothingAtItWaitsForTheWholeLoad() {
        Map<String, Object> bags = Docs.of("count", 1L, "volume_m3", 0.1, "options", Docs.of("min_gap_cm", 10.0), "bags", List.of(
                Docs.of("id", "A1", "x", 900.0, "y", 0.0, "z", 0.0, "length", 30.0, "width", 240.0, "height", 90.0, "gap_cm", 30.0, "across", "length",
                        "of", 1L, "between", List.of("the doors"))));
        Map<String, Object> bag = Docs.maps(Docs.map(plan(PhoneState.of(project(record(), pallets("A", "B")), null, bags)), "airbags"), "bags").get(0);
        assertEquals(List.of(), bag.get("moves"));
        assertEquals(4L, bag.get("after"));
        assertEquals(Boolean.FALSE, bag.get("due"));
        List<Map<String, Object>> all = pallets("A", "B", "C", "D", "E");
        all.get(4).put("packing_status", "packed");
        bag = Docs.maps(Docs.map(plan(PhoneState.of(project(record(), all), null, bags)), "airbags"), "bags").get(0);
        assertEquals(Boolean.TRUE, bag.get("due"));
    }

    @Test
    void whatTheWindowWaitsForFromTheScanAppIsInTheDocument() {
        // nothing is waited for: the member is there and says so, with a plan and without one
        Map<String, Object> idle = PhoneState.of(project(record(), pallets()), null, null);
        assertTrue(idle.containsKey("scan"));
        assertNull(idle.get("scan"));
        Map<String, Object> bare = PhoneState.of(Docs.of("name", "Load 7"), null, null);
        assertTrue(bare.containsKey("scan"));
        assertNull(bare.get("scan"));
        assertEquals(Docs.str(idle, "version"), Docs.str(PhoneState.of(project(record(), pallets()), null, null, null), "version"));

        Map<String, Object> line = PhoneState.scan("r1", PhoneState.SCAN_LINE, "W-1 · Widget");
        assertEquals(Docs.of("id", "r1", "kind", "line", "title", "W-1 · Widget", "text", "The computer is waiting for the size of W-1 · Widget."), line);
        Map<String, Object> waiting = PhoneState.of(project(record(), pallets()), null, null, line);
        assertEquals(line, waiting.get("scan"));
        assertEquals(idle.get("plan"), waiting.get("plan"), "the plan is the same plan");
        assertEquals(line, PhoneState.of(Docs.of("name", "Load 7"), null, null, line).get("scan"), "without a plan too");
        assertNull(PhoneState.of(Docs.of("name", "Load 7"), null, null, line).get("plan"));

        // the version follows the request: opened, replaced, closed
        String none = Docs.str(idle, "version");
        String first = Docs.str(waiting, "version");
        assertNotEquals(none, first);
        assertNotEquals(first, Docs.str(PhoneState.of(project(record(), pallets()), null, null, PhoneState.scan("r2", PhoneState.SCAN_LINE, "W-1 · Widget")), "version"),
                "another request for the same thing is another document");
        assertEquals(first, Docs.str(PhoneState.of(project(record(), pallets()), null, null, PhoneState.scan("r1", PhoneState.SCAN_LINE, "W-1 · Widget")), "version"));
        assertNotEquals(Docs.str(bare, "version"), Docs.str(PhoneState.of(Docs.of("name", "Load 7"), null, null, line), "version"));

        // the three kinds, in words for the loader
        assertEquals(Docs.of("id", "r3", "kind", "new", "title", "A new freight line",
                "text", "The computer is waiting for boxes for the freight list: every scan adds a freight line."),
                PhoneState.scan("r3", PhoneState.SCAN_NEW, "A new freight line"));
        assertEquals(Docs.of("id", "r4", "kind", "pallet", "title", "PLT-007", "text", "The computer is waiting for the measured size of pallet PLT-007."),
                PhoneState.scan("r4", PhoneState.SCAN_PALLET, "PLT-007"));
    }

    @Test
    void theVersionChangesWithTheDocumentAndOnlyWithIt() {
        String first = Docs.str(PhoneState.of(project(record(), pallets()), null, null), "version");
        assertEquals(first, Docs.str(PhoneState.of(project(record(), pallets()), null, null), "version"));
        assertNotEquals(first, Docs.str(PhoneState.of(project(record(), pallets("A")), null, null), "version"));
        assertNotEquals(first, Docs.str(PhoneState.of(project(record(), pallets()), null, airbags()), "version"));
        Map<String, Object> doc = PhoneState.of(project(record(), pallets()), null, null);
        assertEquals(first, Docs.str(PhoneState.versioned(doc), "version"), "the version is no part of what it is made of");
    }
}
