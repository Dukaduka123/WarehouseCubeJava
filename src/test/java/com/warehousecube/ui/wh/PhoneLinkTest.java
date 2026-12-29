package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.app.PhoneServer;
import com.warehousecube.io.Storage;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.state.Toasts.Toast;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The loader's phone against the real backend and a real plan: twelve pallets planned and
 * approved once, then every test opens that project in a program of its own (no window) and
 * talks to it as a phone does, over HTTP.
 */
class PhoneLinkTest {
    private static Path work;
    private static String planned;

    private final HttpClient client = HttpClient.newHttpClient();
    private PhoneBench bench;
    private PhoneBench other;

    @BeforeAll
    static void planOnce() throws IOException {
        work = Files.createTempDirectory("wcphone-").toRealPath();
        Storage.useDataDir(work.resolve("data"));
        try (PhoneBench first = new PhoneBench(work.resolve("first"))) {
            first.open(first.ownProject(12));
            first.approvedPlan();
            String path = work.resolve("planned.warehousecube").toString();
            Map<String, Object> saved = Py.map(Json.loads(first.api.call("project_save", Js.stringify(Docs.of("project", first.project(), "path", path)))));
            assertEquals(Boolean.TRUE, saved.get("ok"), String.valueOf(saved));
            planned = Storage.resolved(path);
        }
    }

    @AfterEach
    void close() {
        if (bench != null) {
            bench.close();
        }
        if (other != null) {
            other.close();
        }
    }

    private PhoneBench program(String name) {
        PhoneBench b = new PhoneBench(work.resolve(name));
        b.open(planned);
        return b;
    }

    private static String start(PhoneBench b) {
        PhoneLink link = b.link();
        b.loop.run(() -> link.start(List.of("127.0.0.1", "192.168.7.7")));
        assertTrue(b.loop.on(link::running), () -> b.loop.on(link::error));
        return b.loop.on(link::url);
    }

    private Map<String, Object> get(String url) throws IOException, InterruptedException {
        HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, r.statusCode(), url);
        return Docs.map(Js.parse(r.body()));
    }

    private Map<String, Object> post(String url, Map<String, Object> body) throws IOException, InterruptedException {
        HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create(url)).POST(HttpRequest.BodyPublishers.ofString(Js.stringify(body))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, r.statusCode(), url);
        return Docs.map(Js.parse(r.body()));
    }

    private static Map<String, Object> pallet(PhoneBench b, String label) {
        return Docs.find(Docs.maps(b.project(), "pallets"), p -> label.equals(Docs.str(p, "label")));
    }

    private static List<Toast> toasts(PhoneBench b) {
        return b.loop.on(() -> List.copyOf(b.store.toasts().history()));
    }

    /** A project as text, without the moments things were done at. */
    private static String timeless(Map<String, Object> project) {
        return Js.stringify(project).replaceAll("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+(Z|[+-]\\d{2}:\\d{2})?", "<time>");
    }

    @Test
    void thePhoneIsShownThePlanOfTheWindow() throws Exception {
        bench = program("shown");
        String url = start(bench);
        assertTrue(url.matches("http://127\\.0\\.0\\.1:\\d+/l/[A-Za-z0-9_-]{22}/"), url);
        PhoneLink link = bench.link();
        assertEquals(1, bench.loop.on(link::otherUrls).size());
        assertTrue(bench.loop.on(link::otherUrls).get(0).startsWith("http://192.168.7.7:"));

        assertTrue(bench.loop.until(() -> Docs.map(Docs.map(bench.state(), "plan"), "airbags") != null, 30_000), "the airbags arrive");
        Map<String, Object> doc = get(url + "state");
        assertEquals("Gaps at the wall", doc.get("project"));
        assertEquals("Trailer 1", doc.get("truck"));
        assertEquals(Docs.of("length", "in", "weight", "lb"), doc.get("units"));
        assertEquals(SafetyNote.TEXT, doc.get("notice"));
        Map<String, Object> plan = Docs.map(doc, "plan");
        Map<String, Object> record = Docs.map(bench.load(), "plan");
        LoadingModel.Sequence seq = LoadingModel.sequence(record, Docs.maps(bench.project(), "pallets"));
        assertEquals(12, seq.total());
        assertEquals(12.0, Docs.num(plan, "total"));
        assertEquals(0.0, Docs.num(plan, "done"));
        assertEquals(1.0, Docs.num(plan, "next"));
        assertEquals(seq.confirmText(), plan.get("confirm"));
        List<Map<String, Object>> steps = Docs.maps(plan, "steps");
        for (int i = 0; i < 12; i++) {
            Map<String, Object> u = seq.steps().get(i);
            assertEquals(u.get("label"), steps.get(i).get("label"));
            assertEquals(Labels.positionText(u, "in"), steps.get(i).get("position"));
            assertEquals(seq.dimsLine(u, "in"), steps.get(i).get("dims"));
            assertEquals(seq.grossLine(u, "lb"), steps.get(i).get("gross"));
            assertEquals(Docs.num(u, "x"), Docs.num(Docs.map(steps.get(i), "box"), "x"));
        }
        // the airbags are the backend's, for the default gap widths of the project's unit
        Map<String, Object> asked = Py.map(Json.loads(bench.api.call("wh_airbags", Js.stringify(Docs.of("project", Docs.of("load", Docs.of("plan", record)),
                "which", "approved", "min_gap_cm", PlannerModel.airbagMinGap("in"), "max_gap_cm", PlannerModel.airbagMaxGap("in"))))));
        List<Map<String, Object>> bags = Docs.maps(Docs.map(asked, "airbags"), "bags");
        assertFalse(bags.isEmpty(), "this plan leaves gaps at the wall");
        Map<String, Object> airbags = Docs.map(plan, "airbags");
        assertEquals((double) bags.size(), Docs.num(airbags, "count"));
        assertEquals(0.0, Docs.num(airbags, "due"));
        for (int i = 0; i < bags.size(); i++) {
            assertEquals(bags.get(i).get("id"), Docs.maps(airbags, "bags").get(i).get("id"));
            assertEquals(PlannerModel.airbagWhere(bags.get(i)), Docs.maps(airbags, "bags").get(i).get("where"));
        }
        // nothing but the page, the plan and the three actions is there
        assertEquals(404, client.send(HttpRequest.newBuilder(URI.create(url + "wh_state")).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(PhoneServer.page(), client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString()).body());
    }

    @Test
    void aConfirmationFromThePhoneIsTheOneOfLoadingMode() throws Exception {
        bench = program("phone");
        other = program("window");
        String url = start(bench);
        String first = Docs.str(LoadingModel.sequence(Docs.map(bench.load(), "plan"), Docs.maps(bench.project(), "pallets")).next(), "label");
        assertEquals(timeless(other.project()), timeless(bench.project()), "both start from the same project");

        // the window: the button of Loading Mode
        assertTrue(other.act(Docs.of("type", "confirm_load", "label", first)));
        // the phone
        Map<String, Object> answer = post(url + "confirm", Docs.of("label", first));
        assertEquals(Boolean.TRUE, answer.get("ok"), String.valueOf(answer.get("error")));

        assertNotNull(Docs.map(pallet(bench, first), "loaded"), "the window of the phone's program shows it loaded");
        assertEquals(timeless(other.project()), timeless(bench.project()), "the project is changed exactly as by the window");
        Toast said = toasts(other).get(toasts(other).size() - 1);
        assertEquals(said.title(), answer.get("message"), "the phone is told what the window says");
        assertEquals(said.title(), toasts(bench).get(toasts(bench).size() - 1).title(), "and the window says it too");
        Map<String, Object> plan = Docs.map(Docs.map(answer, "state"), "plan");
        assertEquals(1.0, Docs.num(plan, "done"));
        assertEquals(2.0, Docs.num(plan, "next"));
        assertEquals(first, Docs.str(Docs.map(plan, "undo"), "label"));
        assertEquals(Docs.map(answer, "state"), get(url + "state"));
    }

    @Test
    void aRefusalReachesThePhoneInTheBackendsWords() throws Exception {
        bench = program("refused");
        other = program("refused-window");
        String url = start(bench);
        String before = timeless(bench.project());
        int toastsBefore = toasts(bench).size();

        // out of order: the fifth move while the first is next
        assertFalse(other.act(Docs.of("type", "confirm_load", "label", "PLT-005")));
        Toast refusal = toasts(other).get(toasts(other).size() - 1);
        assertEquals("error", refusal.kind());
        Map<String, Object> answer = post(url + "confirm", Docs.of("label", "PLT-005"));
        assertEquals(Boolean.FALSE, answer.get("ok"));
        String why = Docs.str(answer, "error");
        assertTrue(why.startsWith("PLT-005 is step 5 of the plan, and the next step is 1: PLT-001 comes first."), why);
        assertTrue(List.of(String.valueOf(refusal.title()), String.valueOf(refusal.description())).contains(why), "the words of the window: " + refusal);
        assertEquals(before, timeless(bench.project()), "nothing is recorded");
        assertEquals(0.0, Docs.num(Docs.map(Docs.map(answer, "state"), "plan"), "done"));
        assertEquals(toastsBefore, toasts(bench).size(), "the refusal is the loader's to read; the window is not disturbed");

        // a pallet that does not exist, no pallet at all
        assertEquals("There is no pallet with the label or barcode 'NOPE'.", post(url + "confirm", Docs.of("label", "NOPE")).get("error"));
        assertEquals("The request names no pallet.", post(url + "confirm", Docs.of()).get("error"));
        assertEquals("The request names no pallet.", post(url + "confirm", Docs.of("label", 7L)).get("error"));
        // twice
        assertEquals(Boolean.TRUE, post(url + "confirm", Docs.of("label", "PLT-001")).get("ok"));
        assertEquals("PLT-001 is already recorded as loaded.", post(url + "confirm", Docs.of("label", "PLT-001")).get("error"));
        assertEquals(before.length() > 0, true);
        // the phone can send nothing but its three requests: other fields are not passed on
        PhoneLink link = bench.link();
        assertEquals(Docs.of("type", "confirm_load", "label", "PLT-002"),
                bench.loop.on(() -> link.actionOf("confirm", Docs.of("label", " PLT-002 ", "type", "project_clear", "x", 5.0, "force", true))));
        assertEquals("That cannot be done from the phone.", bench.loop.on(() -> link.actionOf("pallet_delete", Docs.of("label", "PLT-002"))));
    }

    @Test
    void whatTheWindowConfirmsShowsOnThePhone() throws Exception {
        bench = program("both");
        String url = start(bench);
        Map<String, Object> doc = get(url + "state");
        String version = Docs.str(doc, "version");
        assertEquals(Docs.of("ok", true, "unchanged", true, "version", version), get(url + "state?v=" + version));

        assertTrue(bench.act(Docs.of("type", "confirm_load", "label", "PLT-001")));
        assertTrue(bench.act(Docs.of("type", "confirm_load", "label", "PLT-002")));
        Map<String, Object> now = get(url + "state?v=" + version);
        assertNotEquals(version, now.get("version"));
        Map<String, Object> plan = Docs.map(now, "plan");
        assertEquals(2.0, Docs.num(plan, "done"));
        assertEquals(3.0, Docs.num(plan, "next"));
        assertEquals("loaded", Docs.maps(plan, "steps").get(1).get("state"));
        assertTrue(Docs.str(Docs.map(plan, "loaded"), "weight").endsWith(" lb"));

        // an airbag is due exactly when all the moves next to its gap are loaded
        assertTrue(bench.loop.until(() -> Docs.map(Docs.map(bench.state(), "plan"), "airbags") != null, 30_000));
        plan = Docs.map(get(url + "state"), "plan");
        long due = 0;
        for (Map<String, Object> bag : Docs.maps(Docs.map(plan, "airbags"), "bags")) {
            boolean all = !Docs.list(bag, "moves").isEmpty() && Docs.list(bag, "moves").stream().allMatch(m -> ((Number) m).doubleValue() <= 2);
            assertEquals(all, bag.get("due"), String.valueOf(bag));
            due += all ? 1 : 0;
        }
        assertEquals((double) due, Docs.num(Docs.map(plan, "airbags"), "due"));
        assertTrue(due >= 1, "the bag between PLT-002 and the wall");
    }

    @Test
    void theLastLoadedCanBeTakenBackAndAProblemReported() throws Exception {
        bench = program("undo");
        String url = start(bench);
        post(url + "confirm", Docs.of("label", "PLT-001"));
        post(url + "confirm", Docs.of("label", "PLT-002"));
        assertEquals("PLT-001 is not the pallet that was loaded last. Look at the plan again.", post(url + "undo", Docs.of("label", "PLT-001")).get("error"));
        assertNotNull(Docs.map(pallet(bench, "PLT-001"), "loaded"));
        Map<String, Object> undone = post(url + "undo", Docs.of("label", "PLT-002"));
        assertEquals(Boolean.TRUE, undone.get("ok"), String.valueOf(undone.get("error")));
        assertNull(Docs.map(pallet(bench, "PLT-002"), "loaded"));
        assertEquals(1.0, Docs.num(Docs.map(Docs.map(undone, "state"), "plan"), "done"));

        // a problem: what "Cannot load it" does in Loading Mode, with the loader's words
        assertTrue(Docs.str(post(url + "problem", Docs.of("label", "PLT-001", "note", "x")), "error").startsWith("A problem can be reported for a packed pallet"),
                "not for what is loaded");
        Map<String, Object> reported = post(url + "problem", Docs.of("label", "PLT-002", "note", "  wrap is torn " + "x".repeat(400)));
        assertEquals(Boolean.TRUE, reported.get("ok"), String.valueOf(reported.get("error")));
        Map<String, Object> exception = Docs.map(pallet(bench, "PLT-002"), "exception");
        assertEquals("hold", exception.get("reason"));
        String note = Docs.str(exception, "note");
        assertTrue(note.startsWith("Reported from the loader's phone: wrap is torn xxx"), note);
        assertEquals("Reported from the loader's phone: ".length() + 300, note.length(), "a long note is cut");
    }

    @Test
    void aMeasurementFromThePhoneIsTheOneOfThePalletsScreen() throws Exception {
        bench = program("measure");
        other = program("measure-window");
        String url = start(bench);
        Map<String, Object> step = Docs.maps(Docs.map(get(url + "state"), "plan"), "steps").get(0);
        String label = Docs.str(step, "label");
        assertEquals(Boolean.TRUE, step.get("measure"), String.valueOf(step.get("measure_no")));
        Map<String, Object> planned = Docs.map(step, "size_cm");
        double l = Docs.num(planned, "l"), w = Docs.num(planned, "w"), h = Docs.num(planned, "h");
        String before = timeless(bench.project());

        // asked first what the plan would say: nothing is recorded by asking
        Map<String, Object> asked = post(url + "measure", Docs.of("label", label, "length_cm", l + 6, "width_cm", w, "height_cm", h + 3, "check", true));
        assertEquals(Boolean.TRUE, asked.get("ok"), String.valueOf(asked.get("error")));
        assertEquals(Boolean.TRUE, asked.get("review"));
        String warned = Docs.str(asked, "message");
        assertTrue(warned.startsWith("The plan will need review on the desktop before loading goes on: "), warned);
        assertTrue(warned.contains("The size of " + label + " changed."), warned);
        assertEquals(before, timeless(bench.project()), "asking changes nothing");
        assertNull(Docs.map(pallet(bench, label), "measured"));

        // the window: the measured fields of the Pallets screen
        Map<String, Object> measured = Docs.of("length_cm", l + 6, "width_cm", w, "height_cm", h + 3, "gross_kg", null);
        assertTrue(other.act(Docs.of("type", "pallet_update", "label", label, "patch", Docs.of("measured", measured))));
        // the phone
        Map<String, Object> answer = post(url + "measure", Docs.of("label", label, "length_cm", l + 6, "width_cm", w, "height_cm", h + 3));
        assertEquals(Boolean.TRUE, answer.get("ok"), String.valueOf(answer.get("error")));
        assertEquals(timeless(other.project()), timeless(bench.project()), "the project is changed exactly as by the window");
        assertEquals(l + 6, Docs.num(Docs.map(pallet(bench, label), "measured"), "length_cm"));
        assertEquals(Boolean.TRUE, answer.get("review"));
        String said = Docs.str(answer, "message");
        assertTrue(said.startsWith("The measured size of " + label + " is recorded. The plan now needs review on the desktop before loading goes on: "), said);
        assertTrue(said.contains("The size of " + label + " changed."), said);
        // and loading does not go on by the phone either, as it does not in the window
        Map<String, Object> refused = post(url + "confirm", Docs.of("label", label));
        assertEquals(Boolean.FALSE, refused.get("ok"), "a plan under review is not loaded from");

        // a weight that is sent is recorded with the size; the size that was measured stays when only it is sent again
        Map<String, Object> weighed = post(url + "measure", Docs.of("label", label, "length_cm", l + 6, "width_cm", w, "height_cm", h + 3, "gross_kg", 312.5));
        assertEquals(Boolean.TRUE, weighed.get("ok"), String.valueOf(weighed.get("error")));
        assertEquals(312.5, Docs.num(Docs.map(pallet(bench, label), "measured"), "gross_kg"));
        assertEquals(Boolean.TRUE, post(url + "measure", Docs.of("label", label, "length_cm", l + 5, "width_cm", w, "height_cm", h + 3)).get("ok"));
        assertEquals(312.5, Docs.num(Docs.map(pallet(bench, label), "measured"), "gross_kg"), "a weight that was measured is not lost by a photo");
        assertEquals(l + 5, Docs.num(Docs.map(pallet(bench, label), "measured"), "length_cm"));
    }

    @Test
    void aMeasurementThatCannotBeRightOrHasNoPalletIsRefused() throws Exception {
        bench = program("measure-refused");
        String url = start(bench);
        String before = timeless(bench.project());
        Map<String, Object> size = Docs.of("length_cm", 120.0, "width_cm", 100.0, "height_cm", 150.0);
        assertEquals("The request names no pallet.", post(url + "measure", size).get("error"));
        assertEquals("NOPE is not a move of the plan.", post(url + "measure", Docs.merge(size, Docs.of("label", "NOPE"))).get("error"));
        assertEquals("Length, width and height are needed: all three.", post(url + "measure", Docs.of("label", "PLT-001", "length_cm", 120.0)).get("error"));
        assertEquals("Length, width and height are needed: all three.",
                post(url + "measure", Docs.of("label", "PLT-001", "length_cm", "120", "width_cm", 100.0, "height_cm", 150.0)).get("error"));
        String tooLarge = Docs.str(post(url + "measure", Docs.merge(size, Docs.of("label", "PLT-001", "height_cm", 4000.0))), "error");
        assertTrue(tooLarge.startsWith("A side of 4000 cm cannot be right"), tooLarge);
        assertTrue(Docs.str(post(url + "measure", Docs.merge(size, Docs.of("label", "PLT-001", "width_cm", 0.0))), "error").contains("cannot be right"));
        assertEquals("That weight cannot be right.", post(url + "measure", Docs.merge(size, Docs.of("label", "PLT-001", "gross_kg", -3.0))).get("error"));
        assertEquals("That weight cannot be right.", post(url + "measure", Docs.merge(size, Docs.of("label", "PLT-001", "gross_kg", "35"))).get("error"));
        assertEquals(before, timeless(bench.project()), "nothing is recorded");

        // a pallet that is loaded is not measured any more
        assertEquals(Boolean.TRUE, post(url + "confirm", Docs.of("label", "PLT-001")).get("ok"));
        Map<String, Object> step = Docs.maps(Docs.map(get(url + "state"), "plan"), "steps").get(0);
        assertEquals(Boolean.FALSE, step.get("measure"));
        assertEquals("PLT-001 is recorded as loaded. A pallet is measured before it is loaded.", step.get("measure_no"));
        String loaded = timeless(bench.project());
        assertEquals(step.get("measure_no"), post(url + "measure", Docs.merge(size, Docs.of("label", "PLT-001"))).get("error"));
        assertEquals(step.get("measure_no"), post(url + "measure", Docs.merge(size, Docs.of("label", "PLT-001", "check", true))).get("error"));
        assertEquals(loaded, timeless(bench.project()));

        // what the other kinds of move are told
        assertNull(PhoneState.measureRefusal("PLT-002", "ready", null));
        assertTrue(PhoneState.measureRefusal("PLT-002", "ready", "PLT-003").contains("banded on top"));
        assertTrue(PhoneState.measureRefusal("Line 4", "loose", null).contains("loose freight"));
        assertTrue(PhoneState.measureRefusal("PLT-009", "forecast", null).contains("not built yet"));
        assertTrue(PhoneState.measureRefusal("PLT-009", "consolidated", null).contains("does not exist yet"));
        assertTrue(PhoneState.measureRefusal("PLT-009", "in_packing", null).contains("still in packing"));
    }

    @Test
    void aBoxFromThePhoneIsALineOfTheFreightList() throws Exception {
        bench = program("add-box");
        String url = start(bench);
        int lines = Docs.maps(bench.project(), "lines").size();
        Map<String, Object> box = Docs.of("name", " Crate of fittings ", "code", "FIT-77", "length_cm", 61.2, "width_cm", 40.4, "height_cm", 35.0, "weight_kg", 16.1, "quantity", 2.0);
        Map<String, Object> answer = post(url + "add_box", box);
        assertEquals(Boolean.TRUE, answer.get("ok"), String.valueOf(answer.get("error")));
        List<Map<String, Object>> now = Docs.maps(bench.project(), "lines");
        assertEquals(lines + 1, now.size());
        Map<String, Object> line = now.get(now.size() - 1);
        assertEquals("Crate of fittings", line.get("name"));
        assertEquals("FIT-77", line.get("sku"));
        assertEquals(61.2, Docs.num(line, "length_cm"));
        assertEquals(40.4, Docs.num(line, "width_cm"));
        assertEquals(35.0, Docs.num(line, "height_cm"));
        assertEquals(16.1, Docs.num(line, "weight_kg"));
        assertEquals(2.0, Docs.num(line, "quantity"));
        assertTrue(Docs.str(line, "description").startsWith("Measured with the camera of the loader's phone on "), Docs.str(line, "description"));
        // a line as the Freight screen makes it: the same fields, no others
        assertEquals(com.warehousecube.ui.lib.Project.newLine(Docs.of()).keySet(), line.keySet());
        String said = Docs.str(answer, "message");
        assertTrue(said.startsWith("Crate of fittings is added to the freight list: "), said);
        assertTrue(said.contains("2 pieces") && said.contains("It is not in the loading plan"), said);

        // without a weight: none is made up
        assertEquals(Boolean.TRUE, post(url + "add_box", Docs.of("name", "Bare box", "length_cm", 30.0, "width_cm", 20.0, "height_cm", 25.0)).get("ok"));
        now = Docs.maps(bench.project(), "lines");
        assertEquals(lines + 2, now.size());
        assertEquals(com.warehousecube.ui.lib.Project.newLine(Docs.of()).get("weight_kg"), now.get(now.size() - 1).get("weight_kg"), "as an empty line has it");
        assertEquals(1.0, Docs.num(now.get(now.size() - 1), "quantity"));

        // refused, and nothing added
        assertEquals("Give the box a name, so that it can be found in the freight list.",
                post(url + "add_box", Docs.of("name", "  ", "length_cm", 30.0, "width_cm", 20.0, "height_cm", 25.0)).get("error"));
        assertEquals("Length, width and height are needed: all three.", post(url + "add_box", Docs.of("name", "Box", "length_cm", 30.0)).get("error"));
        assertEquals("The quantity is a whole number from 1 to 9999.",
                post(url + "add_box", Docs.of("name", "Box", "length_cm", 30.0, "width_cm", 20.0, "height_cm", 25.0, "quantity", 0.0)).get("error"));
        assertEquals("That weight cannot be right.",
                post(url + "add_box", Docs.of("name", "Box", "length_cm", 30.0, "width_cm", 20.0, "height_cm", 25.0, "weight_kg", 0.0)).get("error"));
        assertEquals(lines + 2, Docs.maps(bench.project(), "lines").size());
    }

    @Test
    void offMeansThePortIsClosed() throws Exception {
        bench = program("off");
        PhoneLink link = bench.link();
        assertFalse(bench.loop.on(link::running), "off until it is switched on");
        assertNull(bench.loop.on(link::url));
        int[] changes = {0};
        bench.loop.run(() -> link.onChange(() -> changes[0]++));
        String url = start(bench);
        assertEquals(1, changes[0]);
        get(url + "state");
        bench.loop.run(link::stop);
        assertEquals(2, changes[0]);
        assertFalse(bench.loop.on(link::running));
        assertThrows(IOException.class, () -> get(url + "state"));

        // on again: another port or not, the old address is gone
        String again = start(bench);
        assertNotEquals(url.substring(url.indexOf("/l/")), again.substring(again.indexOf("/l/")), "a new token every time");
        get(again + "state");

        // another project in the window: the page of the old one is switched off
        bench.loop.run(() -> bench.store.newProjectAction());
        assertTrue(bench.loop.until(() -> !link.running(), 10_000));
        assertThrows(IOException.class, () -> get(again + "state"));

        // no address on a network: said, and nothing is opened
        bench.loop.run(() -> link.start(List.of()));
        assertFalse(bench.loop.on(link::running));
        assertTrue(bench.loop.on(link::error).startsWith("This computer has no address on a local network."));
    }

    @Test
    void thePageForOfflineUseIsWrittenWithThePlanInIt() throws Exception {
        bench = program("offline");
        PhoneLink link = bench.link();
        String[] saved = {null};
        boolean[] settled = {false};
        bench.loop.run(() -> link.saveOffline().thenRun(path -> {
            saved[0] = path;
            settled[0] = true;
        }));
        assertTrue(bench.loop.until(() -> settled[0], 30_000));
        assertNotNull(saved[0], String.valueOf(toasts(bench)));
        Path file = Path.of(saved[0]);
        assertEquals("Gaps at the wall - loading on the phone.html", file.getFileName().toString());
        assertTrue(file.startsWith(work.resolve("offline")), "where this program saves its files");
        String page = Files.readString(file);
        int from = page.indexOf("<script id=\"embedded\" type=\"application/json\">") + "<script id=\"embedded\" type=\"application/json\">".length();
        Map<String, Object> doc = Docs.map(Js.parse(page.substring(from, page.indexOf("</script>", from))));
        assertEquals("Gaps at the wall", doc.get("project"));
        assertEquals(12.0, Docs.num(Docs.map(doc, "plan"), "total"));
        assertNotNull(Docs.map(Docs.map(doc, "plan"), "airbags"), "with its airbags, though the page was never switched on");
        assertFalse(bench.loop.on(link::running), "saving the page opens no port");
    }
}
