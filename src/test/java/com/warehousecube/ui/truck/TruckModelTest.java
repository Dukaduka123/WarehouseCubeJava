package com.warehousecube.ui.truck;

import static com.warehousecube.ui.state.FakeBackend.ok;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.FakeBackend;
import com.warehousecube.ui.state.FakeHost;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.state.TestLoop;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The texts and decisions of the left panel and the truck dialogs, without a window. */
class TruckModelTest {
    private TestLoop loop;
    private FakeBackend backend;
    private Store store;

    @BeforeEach
    void start() {
        loop = new TestLoop();
        backend = new FakeBackend();
        backend.on("bootstrap", p -> ok("app_version", "1.1.1", "desktop", true, "custom_trucks", Docs.listOf(), "recent", Docs.listOf(),
                "default_settings", Docs.of("mode", "balanced", "planning", "single", "min_support", 0.8, "stack_rules", Docs.listOf()),
                "modes", Docs.listOf(Docs.of("key", "quick", "label", "Quick", "time_limit_s", 2L, "description", "Fast."),
                        Docs.of("key", "balanced", "label", "Balanced", "time_limit_s", 10L, "description", "Thorough.")),
                "prefs", Docs.of()));
        backend.on("check_lines", p -> ok("problems", Docs.listOf()));
        backend.on("check_truck", p -> ok("problems", Docs.listOf(), "usable_volume_m3", 100.5));
        backend.on("input_hash", p -> ok("hash", "h1"));
        store = new Store(backend, loop, new FakeHost(loop));
        store.init();
        loop.run();
    }

    private AppState s() {
        return store.get();
    }

    private static Map<String, Object> van() {
        return Docs.of("preset", "dry_van_53", "verified", false, "length_cm", 1600.2, "width_cm", 251.46, "height_cm", 274.32, "max_payload_kg", 20411.65665,
                "door_width_cm", null, "door_height_cm", 269.24, "structures", Docs.listOf());
    }

    private static Map<String, Object> line(String id, String category, Object weight) {
        return Project.newLine(Docs.of("id", id, "length_cm", 100L, "width_cm", 50L, "height_cm", 40L, "quantity", 3L, "category", category, "weight_kg", weight));
    }

    // ------------------------------------------------------------------ step 1

    @Test
    void theTruckSummarySpeaksTheUnitsOnScreen() {
        Map<String, Object> truck = van();
        assertEquals("630 × 99 × 108 in", TruckModel.dimsText(truck, "in"));
        assertEquals("1,600.2 × 251.5 × 274.3 cm", TruckModel.dimsText(truck, "cm"));
        assertEquals("52.5 × 8.25 × 9 ft", TruckModel.dimsText(truck, "ft"));
        assertEquals("45,000 lb", TruckModel.payloadText(truck, "lb"));
        assertEquals("not limited", TruckModel.payloadText(Docs.with(truck, "max_payload_kg", null), "lb"));
        // no door width: the inside width stands in; the height is the door's own
        assertEquals("99 × 106 in", TruckModel.doorText(truck, "in"));
        assertNull(TruckModel.builtInText(truck));
        assertEquals("1 structure", TruckModel.builtInText(Docs.with(truck, "structures", Docs.listOf(Docs.of("kind", "beam")))));
        assertEquals("2 structures", TruckModel.builtInText(Docs.with(truck, "structures", Docs.listOf(Docs.of(), Docs.of()))));
    }

    @Test
    void theUnverifiedNoticeDependsOnWhereTheTruckCameFrom() {
        assertEquals("Typical preset dimensions — verify against your equipment", TruckModel.unverifiedNotice(van()));
        assertEquals("Dimensions not verified — measure your equipment and confirm", TruckModel.unverifiedNotice(Docs.with(van(), "preset", null)));
        assertEquals("Dimensions not verified — measure your equipment and confirm", TruckModel.unverifiedNotice(Docs.with(van(), "preset", "")));
        assertEquals("Show this truck", TruckModel.rowTitle(true));
        assertEquals("Use this truck", TruckModel.rowTitle(false));
    }

    @Test
    void aRenameIsIgnoredWhenEmptyUnchangedOrTaken() {
        Map<String, Object> a = Docs.of("id", "t1", "name", "Van");
        Map<String, Object> b = Docs.of("id", "t2", "name", "Box");
        List<Map<String, Object>> trucks = List.of(a, b);
        assertEquals("Trailer 7", TruckModel.renameTo("  Trailer 7 ", a, trucks));
        assertNull(TruckModel.renameTo("   ", a, trucks));
        assertNull(TruckModel.renameTo("Van", a, trucks));
        assertNull(TruckModel.renameTo(" Box ", a, trucks));
        assertNull(TruckModel.renameTo(null, a, trucks));
    }

    @Test
    void theStepsAreDoneWhenTheirPartIsInOrder() {
        assertFalse(TruckModel.truckStepDone(s()));
        assertFalse(TruckModel.freightStepDone(s()));
        assertFalse(TruckModel.optimizeStepDone(s()));
        store.addTruck(van(), "53 ft dry van", "dry_van_53");
        store.setLines(List.of(line("f1", "", 10L)));
        loop.advance(1000);
        assertTrue(TruckModel.truckStepDone(s()));
        assertTrue(TruckModel.freightStepDone(s()));
        assertFalse(TruckModel.optimizeStepDone(s()));
    }

    @Test
    void aTruckWithAProblemLeavesStepOneOpen() {
        backend.on("check_truck", p -> ok("problems", Docs.listOf(Docs.of("field", "length_cm", "message", "Too short")), "usable_volume_m3", null));
        store.addTruck(van(), "53 ft dry van", "dry_van_53");
        loop.advance(1000);
        assertFalse(TruckModel.truckStepDone(s()));
    }

    // ------------------------------------------------------------------ step 2

    @Test
    void recordsThatNeedAttentionAreCountedOnceEach() {
        List<Map<String, Object>> problems = List.of(
                Docs.of("line_id", "f1", "severity", "warning"), Docs.of("line_id", "f1", "severity", "error"),
                Docs.of("line_id", "f2", "severity", "warning"), Docs.of("line_id", "f3", "severity", "error"));
        assertEquals(3, TruckModel.attention(problems));
        assertEquals(2, TruckModel.errors(problems));
        assertEquals("3 records need attention", TruckModel.attentionText(3));
        assertEquals("1 record needs attention", TruckModel.attentionText(1));
        assertEquals("2 records with an error cannot be planned.", TruckModel.errorsText(2));
        assertEquals("1 record with an error cannot be planned.", TruckModel.errorsText(1));
        assertEquals(0, TruckModel.attention(List.of()));
    }

    @Test
    void theFreightBlockNamesItsButtonsByWhetherThereIsFreight() {
        assertEquals("Import Excel", TruckModel.importLabel(false));
        assertEquals("Import another Excel file", TruckModel.importLabel(true));
        assertEquals("Enter freight by hand", TruckModel.viewFreightLabel(false));
        assertEquals("View / edit freight", TruckModel.viewFreightLabel(true));
        assertEquals("example-freight.xlsx · Freight", TruckModel.importInfoText(Docs.of("filename", "example-freight.xlsx", "sheet", "Freight")));
        assertEquals("freight.csv", TruckModel.importInfoText(Docs.of("filename", "freight.csv", "sheet", null)));
        assertEquals("freight.csv", TruckModel.importInfoText(Docs.of("filename", "freight.csv", "sheet", "")));
        assertNull(TruckModel.importInfoText(Docs.of("filename", "")));
        assertNull(TruckModel.importInfoText(null));
    }

    @Test
    void theKnownWeightIsUnknownOnlyWhenNoRecordHasOne() {
        Project.FreightTotals none = Project.freightTotals(List.of(line("a", "", null), line("b", "", null)));
        assertEquals("unknown", TruckModel.knownWeightText(none, "lb"));
        Project.FreightTotals some = Project.freightTotals(List.of(line("a", "", 10L), line("b", "", null)));
        assertEquals("66 lb", TruckModel.knownWeightText(some, "lb"));
        assertEquals("30 kg", TruckModel.knownWeightText(some, "kg"));
    }

    // ------------------------------------------------------------------ step 3

    @Test
    void theModeGivesTheTargetAndThePlaceholderOfTheTimeLimit() {
        Map<String, Object> mode = TruckModel.mode(s());
        assertEquals("balanced", mode.get("key"));
        assertEquals("target 10 s", TruckModel.targetText(mode));
        assertEquals("10 (Balanced)", TruckModel.timeLimitPlaceholder(mode));
        assertEquals("mode default", TruckModel.timeLimitPlaceholder(null));
        assertEquals("target 2.5 s", TruckModel.targetText(Docs.of("time_limit_s", 2.5)));
    }

    @Test
    void theSupportSliderShowsWholePercent() {
        assertEquals("Minimum support under each unit: 80%", TruckModel.minSupportLabel(Docs.of("min_support", 0.8)));
        assertEquals(80.0, TruckModel.minSupportPercent(Docs.of("min_support", 0.8)));
        assertEquals(55.0, TruckModel.minSupportPercent(Docs.of("min_support", 0.55)));
        assertEquals("Minimum support under each unit: 100%", TruckModel.minSupportLabel(Docs.of("min_support", 1L)));
    }

    @Test
    void severalTrucksPresetTheTruckTypeToAddToTheFirstTruck() {
        List<Map<String, Object>> trucks = List.of(Docs.of("id", "t1"), Docs.of("id", "t2"));
        assertEquals(Docs.of("planning", "multi", "auto_truck_id", "t1"), TruckModel.planningMultiPatch(Docs.of("auto_truck_id", null), trucks));
        assertEquals(Docs.of("planning", "multi", "auto_truck_id", "t2"), TruckModel.planningMultiPatch(Docs.of("auto_truck_id", "t2"), trucks));
        assertEquals(Docs.of("planning", "multi", "auto_truck_id", null), TruckModel.planningMultiPatch(Docs.of(), List.of()));
        assertEquals(Docs.of("auto_allocate", true, "auto_truck_id", "t1"), TruckModel.autoAllocatePatch(true, Docs.of(), trucks));
        assertEquals(Docs.of("auto_allocate", false, "auto_truck_id", "gone"), TruckModel.autoAllocatePatch(false, Docs.of("auto_truck_id", "gone"), trucks));
        assertTrue(TruckModel.autoTruckKnown(Docs.of("auto_truck_id", "t2"), trucks));
        assertFalse(TruckModel.autoTruckKnown(Docs.of("auto_truck_id", "gone"), trucks));
        assertFalse(TruckModel.autoTruckKnown(Docs.of("auto_truck_id", null), trucks));
    }

    @Test
    void categoriesAreTrimmedDistinctAndSorted() {
        List<Map<String, Object>> lines = List.of(line("a", " tools ", 1L), line("b", "Paint", 1L), line("c", "tools", 1L), line("d", "", 1L), line("e", "  ", 1L));
        assertEquals(List.of("Paint", "tools"), TruckModel.categories(lines));
        assertEquals(List.of(), TruckModel.categories(List.of()));
    }

    @Test
    void aCategorySelectOffersAnyAStoredOneThatIsGoneAndThoseOfTheFreight() {
        List<String> categories = List.of("Paint", "tools");
        assertEquals(List.of(new TruckModel.Choice("*", "Any category"), new TruckModel.Choice("Paint", "Paint"), new TruckModel.Choice("tools", "tools")),
                TruckModel.categoryChoices("*", categories));
        assertEquals(List.of(new TruckModel.Choice("*", "Any category"), new TruckModel.Choice("glass", "glass"), new TruckModel.Choice("Paint", "Paint"),
                new TruckModel.Choice("tools", "tools")), TruckModel.categoryChoices("glass", categories));
        assertEquals(3, TruckModel.categoryChoices("tools", categories).size());
        assertEquals(1, TruckModel.categoryChoices("", List.of()).size());
    }

    @Test
    void aNewRuleSaysTheSecondCategoryMustNotStandOnTheFirst() {
        assertEquals(Docs.of("lower", "Paint", "upper", "tools", "allowed", false), TruckModel.newRule(List.of("Paint", "tools", "wood")));
        assertEquals(Docs.of("lower", "Paint", "upper", "*", "allowed", false), TruckModel.newRule(List.of("Paint")));
        assertEquals(Docs.of("lower", "*", "upper", "*", "allowed", false), TruckModel.newRule(List.of()));
    }

    @Test
    void rulesAreChangedAndRemovedByPosition() {
        Map<String, Object> first = Docs.of("lower", "a", "upper", "b", "allowed", false);
        Map<String, Object> second = Docs.of("lower", "c", "upper", "d", "allowed", false);
        List<Map<String, Object>> rules = List.of(first, second);
        List<Map<String, Object>> changed = TruckModel.withRule(rules, 1, "allowed", true);
        assertSame(first, changed.get(0));
        assertEquals(Docs.of("lower", "c", "upper", "d", "allowed", true), changed.get(1));
        assertEquals(false, second.get("allowed"));
        assertEquals(List.of(second), TruckModel.withoutRule(rules, 0));
        assertEquals(rules, TruckModel.withoutRule(rules, 5));
    }

    // ------------------------------------------------------------------ the action

    @Test
    void onlyPalletsWithContentsCountForPlanningByPallet() {
        assertEquals(0, TruckModel.loadedPallets(s()));
        assertEquals("1 pallet in this project. The plan uses them, approved consolidations and freight that is on no pallet.", TruckModel.palletHint(1));
        assertEquals("12 pallets in this project. The plan uses them, approved consolidations and freight that is on no pallet.", TruckModel.palletHint(12));
    }

    @Test
    void theRunningJobIsDescribedFromItsStatus() {
        assertEquals("Optimizing…", TruckModel.jobTitle(false));
        assertEquals("Stopping…", TruckModel.jobTitle(true));
        assertEquals("Starting…", TruckModel.jobStage(null));
        assertEquals("Starting…", TruckModel.jobStage(Docs.of("stage", "")));
        assertEquals("Strategy 3 of 16", TruckModel.jobStage(Docs.of("stage", "Strategy 3 of 16")));
        assertEquals("0%", TruckModel.jobPercent(null));
        assertEquals("43%", TruckModel.jobPercent(Docs.of("progress", 0.425)));
        assertNull(TruckModel.jobBest(null));
        assertNull(TruckModel.jobBest(Docs.of("best", null)));
        assertArrayEquals(new String[] {"Best so far: ", "59.2%", " cube, 671 of 1,774 units"},
                TruckModel.jobBest(Docs.of("best", Docs.of("cube_utilization", 0.5921, "loaded_units", 671L, "total_units", 1774L, "truck", 1L))));
        assertArrayEquals(new String[] {"Best so far: ", "12.0%", " cube, 5 of 9 units (truck 3)"},
                TruckModel.jobBest(Docs.of("best", Docs.of("cube_utilization", 0.12, "loaded_units", 5L, "total_units", 9L, "truck", 3L))));
    }

    @Test
    void theBlockersComeInTheirOrder() {
        assertEquals("Add a truck first (step 1).", TruckModel.blocker(s()));
        store.addTruck(van(), "Van", null);
        loop.advance(1000);
        assertEquals("Import or enter freight first (step 2).", TruckModel.blocker(s()));
        store.setLines(List.of(line("f1", "", 1L)));
        loop.advance(1000);
        assertNull(TruckModel.blocker(s()));
        store.setSettings(Docs.of("planning", "multi", "auto_allocate", true, "auto_truck_id", null));
        assertEquals("Choose which truck type to add automatically.", TruckModel.blocker(s()));
    }

    // ------------------------------------------------------------------ dialogs

    @Test
    void aCardSaysThePayloadOrThatItIsNotSet() {
        assertEquals("Payload 45,000 lb", TruckModel.cardPayloadText(van(), "lb"));
        assertEquals("Payload not set", TruckModel.cardPayloadText(Docs.with(van(), "max_payload_kg", null), "lb"));
        assertEquals("Verified dimensions", TruckModel.savedNote(Docs.of("truck", Docs.of("verified", true))));
        assertNull(TruckModel.savedNote(Docs.of("truck", Docs.of("verified", false))));
    }

    @Test
    void aPresetIsNeverTakenAsVerified() {
        Map<String, Object> preset = Docs.of("key", "dry_van_53", "truck", Docs.with(van(), "verified", true));
        Map<String, Object> template = TruckModel.presetTemplate(preset);
        assertEquals(false, template.get("verified"));
        assertEquals(1600.2, template.get("length_cm"));
        assertEquals(true, Docs.map(preset, "truck").get("verified"));
    }

    @Test
    void aNewStructureTakesTheDefaultsOfItsKind() {
        assertEquals(Docs.of("name", "", "kind", "wheel_well", "x_cm", 0L, "y_cm", 0L, "z_cm", 0L, "length_cm", 0L, "width_cm", 0L, "height_cm", 0L,
                "bears_load", true, "max_load_kg", null, "is_floor", false), TruckModel.newStructure("wheel_well"));
        assertEquals(true, TruckModel.newStructure("raised_floor").get("is_floor"));
        assertEquals(true, TruckModel.newStructure("shelf").get("bears_load"));
        for (String kind : List.of("refrigeration_unit", "beam", "obstruction", "keep_clear", "something_new")) {
            assertEquals(false, TruckModel.newStructure(kind).get("bears_load"), kind);
            assertEquals(false, TruckModel.newStructure(kind).get("is_floor"), kind);
        }
    }

    @Test
    void changingTheKindResetsWhatTheStructureCarries() {
        Map<String, Object> shelf = Docs.with(TruckModel.newStructure("shelf"), "max_load_kg", 200.0, "is_floor", true);
        assertEquals(Docs.of("kind", "beam", "bears_load", false, "is_floor", false, "max_load_kg", null), TruckModel.kindPatch(shelf, "beam"));
        assertEquals(Docs.of("kind", "raised_floor", "bears_load", true, "is_floor", true, "max_load_kg", 200.0), TruckModel.kindPatch(shelf, "raised_floor"));
        assertEquals(Docs.of("kind", "mystery", "bears_load", false, "is_floor", false, "max_load_kg", null), TruckModel.kindPatch(shelf, "mystery"));
        assertEquals(Docs.of("bears_load", false, "max_load_kg", null), TruckModel.bearsPatch(shelf, false));
        assertEquals(Docs.of("bears_load", true, "max_load_kg", 200.0), TruckModel.bearsPatch(shelf, true));
    }

    @Test
    void structuresArePatchedAndRemovedByPosition() {
        Map<String, Object> a = TruckModel.newStructure("beam");
        Map<String, Object> b = TruckModel.newStructure("shelf");
        List<Map<String, Object>> list = List.of(a, b);
        List<Map<String, Object>> patched = TruckModel.patchStructure(list, 1, Docs.of("x_cm", 120.0));
        assertSame(a, patched.get(0));
        assertEquals(120.0, patched.get(1).get("x_cm"));
        assertEquals(0L, b.get("x_cm"));
        assertEquals(List.of(b), TruckModel.removeStructure(list, 0));
        assertEquals("beam-|shelf+|", TruckModel.structuresShape(list));
        assertEquals("", TruckModel.structuresShape(List.of()));
    }

    @Test
    void theKindsOnOfferComeFromTheBackendOrFromTheInterfaceItself() {
        assertEquals(List.of(new TruckModel.Choice("beam", "Beam")),
                TruckModel.structureKinds(Docs.of("structure_kinds", Docs.listOf(Docs.of("key", "beam", "label", "Beam")))));
        List<TruckModel.Choice> own = TruckModel.structureKinds(Docs.of());
        assertEquals(7, own.size());
        assertEquals(new TruckModel.Choice("wheel_well", "Wheel well"), own.get(0));
        assertEquals(new TruckModel.Choice("keep_clear", "Area to keep clear"), own.get(6));
        assertEquals(7, TruckModel.structureKinds(null).size());
        assertEquals("A box over a wheel, at the floor along a side wall.", TruckModel.kindInfo("wheel_well").note());
        assertNull(TruckModel.kindInfo("mystery"));
    }

    @Test
    void theEditorNamesItselfAndItsUnits() {
        assertEquals("Custom truck", TruckModel.editorTitle(true, null));
        assertEquals("Edit 53 ft dry van", TruckModel.editorTitle(false, Docs.of("name", "53 ft dry van")));
        assertEquals("Edit truck", TruckModel.editorTitle(false, null));
        assertEquals("Inside dimensions of the loading space, in in and lb.", TruckModel.editorDescription("in", "lb"));
        assertEquals("Inside dimensions of the loading space, in cm and kg.", TruckModel.editorDescription("cm", "kg"));
    }

    @Test
    void theNameMustBeGivenAndFree() {
        List<Map<String, Object>> trucks = List.of(Docs.of("id", "t1", "name", "Van"), Docs.of("id", "t2", "name", "Box"));
        assertEquals("Give the truck a name", TruckModel.nameProblem(Docs.of("id", "t1", "name", "   "), trucks));
        assertEquals("Another truck already has this name", TruckModel.nameProblem(Docs.of("id", "t1", "name", " Box "), trucks));
        assertNull(TruckModel.nameProblem(Docs.of("id", "t1", "name", "Van"), trucks));
        assertNull(TruckModel.nameProblem(Docs.of("id", "t9", "name", "Reefer"), trucks));
        assertEquals("Another truck already has this name", TruckModel.nameProblem(Docs.of("id", "t9", "name", "Van"), trucks));
    }

    @Test
    void eachFieldShowsTheFirstProblemTheBackendFoundForIt() {
        List<Map<String, Object>> problems = List.of(
                Docs.of("field", "length_cm", "message", "The inside length must be greater than 0."),
                Docs.of("field", null, "message", "Something general."),
                Docs.of("field", "length_cm", "message", "A second one."),
                Docs.of("field", "door_width_cm", "message", "The door is wider than the truck."));
        Map<String, String> errors = TruckModel.fieldErrors(problems);
        assertEquals(2, errors.size());
        assertEquals("The inside length must be greater than 0.", errors.get("length_cm"));
        assertEquals("The door is wider than the truck.", errors.get("door_width_cm"));
        assertTrue(TruckModel.fieldErrors(List.of()).isEmpty());
    }

    @Test
    void aTruckIsSavedOnlyAfterACleanCheckAndWithAGoodName() {
        assertFalse(TruckModel.canSave(false, List.of(), null));
        assertFalse(TruckModel.canSave(true, List.of(Docs.of("message", "x")), null));
        assertFalse(TruckModel.canSave(true, List.of(), "Give the truck a name"));
        assertTrue(TruckModel.canSave(true, List.of(), null));
        assertEquals("Reefer", TruckModel.trimmed(Docs.of("id", "t1", "name", "  Reefer ")).get("name"));
    }

    @Test
    void theUsableVolumeIsInCubicFeetWithImperialLengths() {
        assertEquals("Usable volume 3,898 ft³", TruckModel.usableVolumeText(110.38, "in"));
        assertEquals("Usable volume 3,898 ft³", TruckModel.usableVolumeText(110.38, "ft"));
        assertEquals("Usable volume 110.4 m³", TruckModel.usableVolumeText(110.38, "cm"));
        assertEquals("Usable volume 110.4 m³", TruckModel.usableVolumeText(110.38, "m"));
        assertEquals("Usable volume 0.0 m³", TruckModel.usableVolumeText(0, "mm"));
    }

    @Test
    void sizesThatAreNotSetShowAsEmptyAndEmptiedFieldsStoreZero() {
        assertNull(TruckModel.sizeOrNull(Docs.of("length_cm", 0L), "length_cm"));
        assertNull(TruckModel.sizeOrNull(Docs.of("length_cm", 0.0), "length_cm"));
        assertNull(TruckModel.sizeOrNull(Docs.of(), "length_cm"));
        assertEquals(12.5, TruckModel.sizeOrNull(Docs.of("length_cm", 12.5), "length_cm"));
        assertEquals(0L, TruckModel.orZero(null));
        assertEquals(12.5, TruckModel.orZero(12.5));
    }
}
