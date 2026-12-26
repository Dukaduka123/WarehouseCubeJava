package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.core.Airbags;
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

/** {@code wh_airbags}: the airbags of the pending or the approved pallet loading plan of a project, and every refusal. */
class ApiAirbagsTest {
    private Api api;

    @BeforeEach
    void start() throws IOException {
        Storage.useDataDir(Files.createTempDirectory("wcairbags-").resolve("data"));
        api = new Api(false, null);
    }

    @AfterEach
    void stop() {
        api.shutdown();
    }

    private Map<String, Object> call(String method, Object... params) {
        return Py.map(Json.loads(api.call(method, Json.dumps(Py.dict(params)))));
    }

    private static Map<String, Object> unit(String label, double y, double w) {
        return Py.dict("label", label, "placed", true, "x", 0.0, "y", y, "z", 0.0, "l", 120.0, "w", w, "h", 150.0);
    }

    /** Two pallets in one row of a 240 cm wide trailer, with this much between them and the rest at the right wall. */
    private static Map<String, Object> record(String id, double between) {
        return Py.dict("id", id, "plan", Py.dict("truck", Py.dict("id", "t1", "length_cm", 1200.0, "width_cm", 240.0, "height_cm", 260.0)),
                "units", new ArrayList<Object>(List.of(unit("PLT-001", 0, 100), unit("PLT-002", 100 + between, 100))));
    }

    private static Map<String, Object> project(Map<String, Object> pending, Map<String, Object> approved) {
        return Py.dict("name", "Airbags", "load", Py.dict("mode", "by_truck", "pending", pending, "plan", approved));
    }

    @Test
    void thePlanThePlannerShowsFirst() {
        Map<String, Object> project = project(record("lp-new", 25), record("lp-old", 40));
        Map<String, Object> answer = call("wh_airbags", "project", project);
        assertEquals(Boolean.TRUE, answer.get("ok"), String.valueOf(answer));
        assertEquals("lp-new", answer.get("plan_id"));
        assertEquals("pending", answer.get("which"));
        Map<String, Object> airbags = Py.map(answer.get("airbags"));
        assertEquals(Airbags.of(record("lp-new", 25), null, null), airbags, "the answer is the document of Airbags.of");
        assertEquals(2L, airbags.get("count"));
        Map<String, Object> first = Py.maps(airbags.get("bags")).get(0);
        assertEquals("A1", first.get("id"));
        assertEquals(25.0, first.get("gap_cm"));
        assertEquals(List.of("PLT-001", "PLT-002"), first.get("between"));
        assertEquals(List.of("PLT-002", "right wall"), Py.maps(airbags.get("bags")).get(1).get("between"));
        assertEquals(0.72, airbags.get("volume_m3"));
        assertEquals(Py.dict("min_gap_cm", 10.0, "max_gap_cm", 45.0), airbags.get("options"));

        Map<String, Object> approved = call("wh_airbags", "project", project, "which", "approved");
        assertEquals("lp-old", approved.get("plan_id"));
        assertEquals("approved", approved.get("which"));
        // 40 cm between the two pallets leave none at the wall
        assertEquals(1L, Py.map(approved.get("airbags")).get("count"));

        Map<String, Object> only = call("wh_airbags", "project", project(null, record("lp-old", 40)));
        assertEquals("approved", only.get("which"), "without a pending plan the approved one is shown");
    }

    @Test
    void theRangeOfTheRequest() {
        Map<String, Object> project = project(record("lp-new", 25), null);
        Map<String, Object> answer = call("wh_airbags", "project", project, "which", "pending", "min_gap_cm", 20L, "max_gap_cm", 22.5);
        assertEquals(Boolean.TRUE, answer.get("ok"), String.valueOf(answer));
        Map<String, Object> airbags = Py.map(answer.get("airbags"));
        assertEquals(Py.dict("min_gap_cm", 20.0, "max_gap_cm", 22.5), airbags.get("options"));
        assertEquals(2L, airbags.get("count"), "15 cm at the wall is below the range; the 25 cm between the pallets take two bags of 12.5 cm");
        assertEquals(1, Py.list(airbags.get("voids")).size());
        assertEquals(2L, Py.maps(airbags.get("voids")).get(0).get("side_by_side"));
        assertEquals(12.5, Py.maps(airbags.get("bags")).get(0).get("width"));
        assertEquals(0.45, airbags.get("volume_m3"));
    }

    private void refused(String words, Object... params) {
        Map<String, Object> answer = call("wh_airbags", params);
        assertEquals(Boolean.FALSE, answer.get("ok"), String.valueOf(answer));
        assertEquals(words, answer.get("error"));
        assertFalse(answer.containsKey("airbags"));
    }

    @Test
    void withoutAPlanThereIsNothingToWorkOut() {
        refused("There is no pallet loading plan yet. Plan the load first.");
        refused("There is no pallet loading plan yet. Plan the load first.", "project", Py.dict("name", "Empty"));
        refused("There is no pallet loading plan yet. Plan the load first.", "project", project(null, null));
        refused("There is no pending pallet loading plan.", "project", project(null, record("lp-old", 40)), "which", "pending");
        refused("There is no approved pallet loading plan.", "project", project(record("lp-new", 25), null), "which", "approved");
        refused("That plan is not known: ask for the pending or the approved plan.", "project", project(record("lp-new", 25), null), "which", "next");
    }

    @Test
    void optionsThatAreNoRangeAreRefusedInWords() {
        Map<String, Object> project = project(record("lp-new", 25), null);
        refused("The smallest gap that gets an airbag must be a length greater than 0.", "project", project, "min_gap_cm", 0L);
        refused("The smallest gap that gets an airbag must be a length greater than 0.", "project", project, "min_gap_cm", -3.5);
        refused("The largest gap one airbag fills must be a length greater than 0.", "project", project, "max_gap_cm", "wide");
        refused("The largest gap one airbag fills must not be smaller than the smallest gap that gets an airbag.", "project", project,
                "min_gap_cm", 30L, "max_gap_cm", 20L);
    }

    @Test
    void aProjectThatIsNoRecordCannotBeHandled() {
        Map<String, Object> answer = call("wh_airbags", "project", List.of(1L));
        assertEquals(Boolean.FALSE, answer.get("ok"));
        assertTrue(String.valueOf(answer.get("error")).startsWith("Something went wrong inside the application"), String.valueOf(answer));
    }

    @Test
    void nothingIsStoredAndTheOtherMethodsAreAsTheyWere() {
        call("wh_airbags", "project", project(record("lp-new", 25), null));
        assertFalse(api.dirty(), "asking for airbags is no change of the project");
        assertEquals("Unknown method 'wh_airbag'.", call("wh_airbag").get("error"));
    }
}
