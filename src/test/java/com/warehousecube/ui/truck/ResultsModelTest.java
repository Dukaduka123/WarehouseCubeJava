package com.warehousecube.ui.truck;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Docs;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The words and decisions of the results panel. */
class ResultsModelTest {

    @Test
    void theTitleNamesTheTruckOfThePlan() {
        assertEquals("Results", ResultsModel.title(null));
        assertEquals("Results · Truck 2", ResultsModel.title(Docs.of("load_number", 2L)));
        assertEquals("Results · Truck 1", ResultsModel.title(Docs.of("load_number", 1.0)));
        assertEquals("The optimization is running…", ResultsModel.emptyText(true));
        assertEquals("Add a truck, import the freight and click Optimize Load. The result appears here.", ResultsModel.emptyText(false));
        assertEquals("Cube utilization", ResultsModel.cubeLabel(Docs.of("edited", false)));
        assertEquals("Cube utilization · adjusted by hand", ResultsModel.cubeLabel(Docs.of("edited", true)));
    }

    @Test
    void theWeightBlockFollowsWhatIsKnown() {
        assertEquals(ResultsModel.WeightBlock.UTILIZATION,
                ResultsModel.weightBlock(Docs.of("payload_utilization", 0.4, "weight_status", "known", "geometry_only", false)));
        assertEquals(ResultsModel.WeightBlock.NO_LIMIT,
                ResultsModel.weightBlock(Docs.of("payload_utilization", null, "weight_status", "known", "geometry_only", false)));
        assertEquals(ResultsModel.WeightBlock.GEOMETRY_ONLY,
                ResultsModel.weightBlock(Docs.of("payload_utilization", 0.4, "weight_status", "partial", "geometry_only", true)));
        assertEquals(ResultsModel.WeightBlock.GEOMETRY_ONLY,
                ResultsModel.weightBlock(Docs.of("payload_utilization", null, "weight_status", "unknown", "geometry_only", false)));
        assertEquals(ResultsModel.WeightBlock.GEOMETRY_ONLY,
                ResultsModel.weightBlock(Docs.of("payload_utilization", 0.4, "weight_status", "known", "geometry_only", true)));
        assertTrue(ResultsModel.weightsKnown(Docs.of("weight_status", "known", "geometry_only", false)));
        assertFalse(ResultsModel.weightsKnown(Docs.of("weight_status", "partial", "geometry_only", false)));
    }

    @Test
    void theGeometryNoticeSaysHowManyWeightsAreMissing() {
        assertEquals("No loaded unit has a known weight, so payload, stacking weight and weight distribution were not checked.",
                ResultsModel.geometryText(Docs.of("weight_status", "unknown", "unknown_weight_units", 40L)));
        assertEquals("1 loaded unit has no known weight, so payload, stacking weight and weight distribution were not checked.",
                ResultsModel.geometryText(Docs.of("weight_status", "partial", "unknown_weight_units", 1L)));
        assertEquals("1,204 loaded units have no known weight, so payload, stacking weight and weight distribution were not checked.",
                ResultsModel.geometryText(Docs.of("weight_status", "partial", "unknown_weight_units", 1204L)));
        assertEquals("Geometry-only plan — weights not verified", ResultsModel.GEOMETRY_TITLE);
    }

    @Test
    void weightsAreWrittenInTheUnitOnScreen() {
        Map<String, Object> sum = Docs.of("loaded_weight_kg", 1000L, "max_payload_kg", 20411.65665, "weight_status", "known");
        assertEquals("2,205 lb of 45,000 lb payload", ResultsModel.payloadLine(sum, "lb"));
        assertEquals("2,205 lb", ResultsModel.loadedWeightText(sum, "lb"));
        assertEquals("unknown", ResultsModel.loadedWeightText(Docs.of("loaded_weight_kg", null), "lb"));
        assertFalse(ResultsModel.knownPartOnly(sum));
        assertTrue(ResultsModel.knownPartOnly(Docs.of("weight_status", "partial", "loaded_weight_kg", 5L)));
        assertFalse(ResultsModel.knownPartOnly(Docs.of("weight_status", "partial", "loaded_weight_kg", null)));
    }

    @Test
    void theRemainingPayloadSaysWhyItIsMissing() {
        assertEquals("1,000 kg", ResultsModel.remainingPayloadText(Docs.of("remaining_payload_kg", 1000L, "max_payload_kg", 5000L), "kg"));
        assertEquals("no limit set", ResultsModel.remainingPayloadText(Docs.of("remaining_payload_kg", null, "max_payload_kg", null), "kg"));
        assertEquals("not verified", ResultsModel.remainingPayloadText(Docs.of("remaining_payload_kg", null, "max_payload_kg", 5000L), "kg"));
    }

    @Test
    void sharesAreWholePercentAndTheBarStaysInsideItsTrack() {
        assertEquals("48%", ResultsModel.share(48.4));
        assertEquals("53%", ResultsModel.share(52.6));
        assertEquals(0.484, ResultsModel.shareWidth(48.4), 1e-9);
        assertEquals(1.0, ResultsModel.shareWidth(140));
        assertEquals(0.0, ResultsModel.shareWidth(-3));
        assertEquals("Front / rear: Front 48 percent, Rear 52 percent", ResultsModel.splitLabel("Front / rear", "Front", 48.4, "Rear", 51.6));
    }

    @Test
    void anAxleEstimateNamesItsLimitWhenThereIsOne() {
        assertEquals("1,000 kg", ResultsModel.axleText(1000.0, null, "kg"));
        assertEquals("1,000 kg of 5,400 kg", ResultsModel.axleText(1000.0, 5400.0, "kg"));
    }

    @Test
    void theRunIsDescribedByItsStrategy() {
        assertEquals("–", ResultsModel.strategyText(Docs.of("strategy", "")));
        assertEquals("–", ResultsModel.strategyText(Docs.of()));
        assertEquals("walls, by volume", ResultsModel.strategyText(Docs.of("strategy", "walls, by volume")));
        assertEquals("12 of 1,600", ResultsModel.strategiesTried(Docs.of("variants_run", 12L, "variants_total", 1600L)));
    }

    @Test
    void aCheckPassesFailsOrDoesNotApply() {
        Map<String, Object> pass = Docs.of("applies", true, "ok", true, "problems", 0L);
        Map<String, Object> fail = Docs.of("applies", true, "ok", false, "problems", 1203L);
        Map<String, Object> failNoCount = Docs.of("applies", true, "ok", false, "problems", 0L);
        Map<String, Object> na = Docs.of("applies", false, "ok", true, "problems", 0L);
        assertEquals("pass", ResultsModel.checkState(pass));
        assertEquals("fail", ResultsModel.checkState(fail));
        assertEquals("na", ResultsModel.checkState(na));
        assertEquals("Pass", ResultsModel.checkWord(pass));
        assertEquals("Fail (1,203)", ResultsModel.checkWord(fail));
        assertEquals("Fail", ResultsModel.checkWord(failNoCount));
        assertEquals("Not applicable", ResultsModel.checkWord(na));
    }

    @Test
    void onlyTheFirstHundredViolationsAreListed() {
        List<Map<String, Object>> few = List.of(Docs.of("step", 4L, "message", "Overlaps the unit of step 2."), Docs.of("step", null, "message", "Too heavy."));
        assertEquals(List.of("Step 4: Overlaps the unit of step 2.", "Too heavy."), ResultsModel.violationLines(few));
        assertEquals("2 violations", ResultsModel.violationsTitle(few));
        assertEquals("1 violation", ResultsModel.violationsTitle(few.subList(0, 1)));
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 1350; i++) {
            many.add(Docs.of("step", (long) i, "message", "m"));
        }
        List<String> lines = ResultsModel.violationLines(many);
        assertEquals(101, lines.size());
        assertEquals("Step 99: m", lines.get(99));
        assertEquals("and 1,250 more", lines.get(100));
        assertEquals(100, ResultsModel.violationLines(many.subList(0, 100)).size());
    }

    @Test
    void aWarningLeadsWithItsSeverityAndStep() {
        assertEquals("Problem · step 12: ", ResultsModel.warningLead(Docs.of("severity", "danger", "step", 12L)));
        assertEquals("Warning: ", ResultsModel.warningLead(Docs.of("severity", "warning", "step", null)));
        assertEquals("Note: ", ResultsModel.warningLead(Docs.of("severity", "info")));
        assertEquals("Note: ", ResultsModel.warningLead(Docs.of("severity", "something else")));
        assertEquals("info", ResultsModel.severity(Docs.of()));
        assertEquals("text-danger-fg", ResultsModel.severityClass("danger"));
        assertEquals("text-warning-fg", ResultsModel.severityClass("warning"));
        assertEquals("text-muted-foreground", ResultsModel.severityClass("info"));
    }

    @Test
    void onePlanListsWhatItCouldNotTakeFromItsOwnCopyOfTheFreight() {
        Map<String, Object> plan = Docs.of(
                "lines", Docs.listOf(
                        Docs.of("sku", "A-1", "name", "", "description", "Crate", "length_cm", 100L, "width_cm", 50L, "height_cm", 40L, "weight_kg", 10L),
                        Docs.of("sku", "", "name", "Drum", "description", "ignored", "length_cm", 60L, "width_cm", 60L, "height_cm", 90L, "weight_kg", null)),
                "unplaced", Docs.listOf(
                        Docs.of("line", 1L, "count", 3L, "reason_text", "No room left"),
                        Docs.of("line", 0L, "count", 2L, "reason_text", null),
                        Docs.of("line", 7L, "count", 1L, "reason_text", "Gone")));
        List<ResultsModel.UnplacedRow> rows = ResultsModel.unplacedRows(plan, List.of(), List.of(), false, "cm", "kg");
        assertEquals(3, rows.size());
        assertEquals(new ResultsModel.UnplacedRow("1|0", "", "Drum", 3, "60 × 60 × 90 cm", "unknown", "No room left"), rows.get(0));
        assertEquals("–", ResultsModel.skuText(rows.get(0)));
        assertEquals(new ResultsModel.UnplacedRow("0|1", "A-1", "Crate", 2, "100 × 50 × 40 cm", "10 kg", null), rows.get(1));
        assertEquals("A-1", ResultsModel.skuText(rows.get(1)));
        assertEquals(new ResultsModel.UnplacedRow("7|2", "", "", 1, "–", "–", "Gone"), rows.get(2));
        assertEquals(6.0, ResultsModel.unplacedTotal(rows));
        assertEquals("Freight not loaded", ResultsModel.unplacedTitle(false));
    }

    @Test
    void severalPlansListWhatIsLeftAfterTheLastTruck() {
        List<Map<String, Object>> lines = List.of(
                Docs.of("id", "f1", "sku", "A-1", "name", "Crate", "length_cm", 100L, "width_cm", 50L, "height_cm", 40L, "weight_kg", 10L));
        List<Map<String, Object>> remaining = List.of(
                Docs.of("line_id", "f1", "count", 4L, "reason_text", "No truck left"), Docs.of("line_id", "gone", "count", 2L, "reason_text", null));
        // the plan's own list is not looked at
        Map<String, Object> plan = Docs.of("lines", Docs.listOf(), "unplaced", Docs.listOf(Docs.of("line", 0L, "count", 99L)));
        List<ResultsModel.UnplacedRow> rows = ResultsModel.unplacedRows(plan, lines, remaining, true, "cm", "kg");
        assertEquals(2, rows.size());
        assertEquals(new ResultsModel.UnplacedRow("f1|0", "A-1", "Crate", 4, "100 × 50 × 40 cm", "10 kg", "No truck left"), rows.get(0));
        assertEquals(new ResultsModel.UnplacedRow("gone|1", "", "Freight no longer in the list", 2, "–", "–", null), rows.get(1));
        assertEquals(6.0, ResultsModel.leftBehind(remaining));
        assertEquals(0.0, ResultsModel.leftBehind(List.of()));
        assertEquals("Freight not loaded on any truck", ResultsModel.unplacedTitle(true));
        assertTrue(ResultsModel.unplacedRows(Docs.of(), List.of(), List.of(), false, "cm", "kg").isEmpty());
    }

    @Test
    void theAdjustButtonSwitchesBetweenLookingAndAdjusting() {
        assertEquals("Adjust manually", ResultsModel.adjustLabel("view"));
        assertEquals("Finish adjusting", ResultsModel.adjustLabel("adjust"));
        assertEquals("adjust", ResultsModel.adjustTarget("view"));
        assertEquals("adjust", ResultsModel.adjustTarget("loading"));
        assertEquals("view", ResultsModel.adjustTarget("adjust"));
        assertNull(ResultsModel.unplacedRows(Docs.of("unplaced", Docs.listOf(Docs.of("line", 0L, "count", 1L)), "lines", Docs.listOf(Docs.of("sku", "x"))),
                List.of(), List.of(), false, "cm", "kg").get(0).reason());
        assertEquals("Trailer loads are not fleet size: one truck can make several of these trips. This counts the loads needed, not how many vehicles to send.",
                ResultsModel.FLEET_NOTE);
    }
}
