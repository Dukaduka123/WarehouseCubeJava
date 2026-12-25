package com.warehousecube.ui.lib;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Colors.ColorScheme;
import com.warehousecube.ui.lib.Colors.LegendEntry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class LibTest {
    static Map<String, Object> line(Object... patch) {
        Map<String, Object> l = Project.newLine();
        l.put("length_cm", 60L);
        l.put("width_cm", 40L);
        l.put("height_cm", 40L);
        l.putAll(Docs.of(patch));
        return l;
    }

    static Map<String, Object> box(Object... patch) {
        Map<String, Object> p = Docs.of(
                "step", 1L, "line", 0L, "unit", 1L, "unit_id", "f#1", "x", 0L, "y", 0L, "z", 0L, "l", 60L, "w", 40L, "h", 40L, "turn", "none",
                "support", 1L, "on", new ArrayList<>(), "access", "clear", "reach", 0L, "load_above_kg", 0L, "flags", new ArrayList<>(), "locked", false,
                "instruction", "cm text", "instruction_in", "inch text", "instruction_parts", new LinkedHashMap<>(), "notes", new ArrayList<>());
        p.putAll(Docs.of(patch));
        return p;
    }

    static long total(List<LegendEntry> legend) {
        return legend.stream().mapToLong(LegendEntry::count).sum();
    }

    @Nested
    class UnitsCases {
        @Test
        void convertsExactlyByDefinition() {
            assertEquals(2.54, Units.toCm(1, "in"));
            assertEquals(30.48, Units.toCm(1, "ft"));
            assertEquals(0.45359237, Units.toKg(1, "lb"));
            assertEquals(630, Units.fromCm(1600.2, "in"), 5e-10);
        }

        @Test
        void showsATypedValueBackDigitForDigit() {
            assertEquals("48", Units.lengthInput(Units.toCm(48, "in"), "in"));
            assertEquals("47.5", Units.lengthInput(Units.toCm(47.5, "in"), "in"));
            assertEquals("53", Units.lengthInput(Units.toCm(53, "ft"), "ft"));
            assertEquals("45000", Units.weightInput(Units.toKg(45000, "lb"), "lb"));
            assertEquals("23.622", Units.lengthInput(60.0, "in"));
            assertEquals("", Units.lengthInput(null, "in"));
        }

        @Test
        void readsWhatPeopleType() {
            assertEquals(48.0, Units.parseNumber(" 48 "));
            assertEquals(1.5, Units.parseNumber("1,5"));
            assertEquals(1234.5, Units.parseNumber("1,234.5"));
            assertNull(Units.parseNumber("abc"));
            assertNull(Units.parseNumber(""));
        }

        @Test
        void formatsForReadingAndNeverInventsAMissingValue() {
            assertEquals("630 in", Units.formatLength(1600.2, "in"));
            assertEquals("52.5 ft", Units.formatLength(1600.2, "ft"));
            assertEquals("45,000 lb", Units.formatWeight(20411.65665, "lb"));
            assertEquals("–", Units.formatWeight(null, "lb"));
            assertEquals("60 × 40 × 40 cm", Units.formatDims(60.0, 40.0, 40.0, "cm"));
            assertEquals("size not known", Units.formatDims(60.0, null, 40.0, "cm"));
            assertEquals("35.3 ft³", Units.formatVolume(1.0, "in"));
            assertEquals("110 m³", Units.formatVolume(110.4, "cm"));
        }

        @Test
        void formatsRatiosAndDurations() {
            assertEquals("81.2%", Format.percent(0.8123, 1));
            assertEquals("–", Format.percent(null));
            assertEquals("4.2 s", Format.seconds(4.2));
            assertEquals("1 min 12 s", Format.seconds(72.0));
        }

        @Test
        void keepsOptionsAndSmallHelpers() {
            assertEquals("1.5", Units.parseNumber("1.234,5") == null ? "" : Units.tidy(Units.parseNumber("1.234,5") - 1233));
            assertEquals("48", Units.tidy(47.99999999999999));
            assertEquals("122.2375", Units.tidy(122.2375));
            assertEquals("630", Units.formatLength(1600.2, "in", false, null));
            assertEquals("205 lb/ft²", Units.formatFloorLoad(1000.0, "lb"));
            assertEquals("imperial", Units.unitSystem("ft"));
            assertEquals("3 records", Format.plural(3, "record"));
            assertEquals("1 box", Format.plural(1, "box", "boxes"));
            assertEquals("12,345", Format.count(12345.4));
            assertEquals("", Format.dateTime("nonsense"));
            assertFalse(Format.dateTime("2026-01-31T12:00:00+00:00").isEmpty());
        }
    }

    @Nested
    class ColourSchemes {
        final List<Map<String, Object>> many = new ArrayList<>();
        final List<Map<String, Object>> placed = new ArrayList<>();

        ColourSchemes() {
            for (int i = 0; i < 40; i++) {
                many.add(line("sku", "SKU-" + i, "category", i % 2 == 1 ? "food" : "chemicals", "weight_kg", i < 30 ? Long.valueOf(i + 1) : null));
                placed.add(box("step", (long) (i + 1), "line", (long) i, "l", (long) (10 + i), "w", 10L, "h", 10L));
            }
        }

        @Test
        void givesTheBiggestSkusAHueAndTheRestOther() {
            ColorScheme s = Colors.colorScheme(many, placed, "sku", "light");
            assertEquals(Colors.MAX_CLASS_COLORS + 1, s.legend().size());
            assertEquals("Other (" + (40 - Colors.MAX_CLASS_COLORS) + " SKUs)", s.legend().get(s.legend().size() - 1).label());
            assertEquals(40, total(s.legend()));
            // the largest box (last line) has its own colour, the smallest shares "Other"
            assertEquals("sku:SKU-39", s.keyOf(placed.get(39)));
            assertEquals("sku:~other", s.keyOf(placed.get(0)));
            Set<String> colors = new HashSet<>();
            for (LegendEntry e : s.legend()) {
                colors.add(e.color());
            }
            assertEquals(s.legend().size(), colors.size());
        }

        @Test
        void doesNotDependOnWhatIsVisible() {
            ColorScheme all = Colors.colorScheme(many, placed, "sku", "dark");
            assertEquals(Colors.colorScheme(many, placed, "sku", "dark").colorOf(placed.get(39)), all.colorOf(placed.get(39)));
        }

        @Test
        void coloursByCategoryAndNamesFreightWithoutOne() {
            List<Map<String, Object>> lines = List.of(line("category", "food"), line("category", ""));
            ColorScheme s = Colors.colorScheme(lines, List.of(box("line", 0L), box("step", 2L, "line", 1L, "unit", 1L)), "category", "light");
            assertEquals(List.of("food", "No category"), s.legend().stream().map(LegendEntry::label).toList());
        }

        @Test
        void coloursByDestinationFallingBackToTheStopNumber() {
            List<Map<String, Object>> lines = List.of(line("destination", "Dallas"), line("delivery_stop", 2L));
            ColorScheme s = Colors.colorScheme(lines, List.of(box("line", 0L), box("step", 2L, "line", 1L)), "destination", "light");
            assertEquals(List.of("Dallas", "Stop 2"), s.legend().stream().map(LegendEntry::label).sorted().toList());
        }

        @Test
        void bandsWeightAndKeepsUnknownWeightApart() {
            ColorScheme s = Colors.colorScheme(many, placed, "weight", "light", kg -> Js.toFixed(kg, 0) + " kg");
            LegendEntry unknown = s.legend().stream().filter(e -> e.key().equals("w:unknown")).findFirst().orElseThrow();
            assertEquals(10, unknown.count());
            assertEquals("Weight unknown", unknown.label());
            assertEquals(40, total(s.legend()));
            assertNotEquals(s.colorOf(placed.get(0)), s.colorOf(placed.get(29)));
            assertEquals("w:unknown", s.keyOf(placed.get(35)));
        }

        @Test
        void saysSoWhenNoWeightIsKnownAtAll() {
            ColorScheme s = Colors.colorScheme(List.of(line()), List.of(box()), "weight", "light");
            assertEquals(1, s.legend().size());
            LegendEntry e = s.legend().get(0);
            assertEquals("w:unknown", e.key());
            assertEquals("Weight unknown", e.label());
            assertNotNull(e.color());
            assertEquals(1, e.count());
        }

        @Test
        void bandsTheLoadingSequenceInStepRangesThatCoverEveryStepOnce() {
            ColorScheme s = Colors.colorScheme(many, placed, "sequence", "light");
            assertEquals("Steps 1–7", s.legend().get(0).label());
            assertEquals(40, total(s.legend()));
            assertEquals("seq:0", s.keyOf(placed.get(0)));
            assertEquals(s.legend().get(s.legend().size() - 1).key(), s.keyOf(placed.get(39)));
        }

        @Test
        void makesEqualBands() {
            List<double[]> two = Colors.bands(0, 10, 2);
            assertEquals(2, two.size());
            assertArrayEquals(new double[] {0, 5}, two.get(0));
            assertArrayEquals(new double[] {5, 10}, two.get(1));
            List<double[]> one = Colors.bands(3, 3, 5);
            assertEquals(1, one.size());
            assertArrayEquals(new double[] {3, 3}, one.get(0));
        }

        @Test
        void coloursByFreightType() {
            List<Map<String, Object>> lines = List.of(line("freight_type", "pallet"), line());
            ColorScheme s = Colors.colorScheme(lines, List.of(box("line", 0L), box("step", 2L, "line", 1L), box("step", 3L, "line", 1L, "unit", 2L)), "type", "dark");
            assertEquals(List.of(new LegendEntry("type:carton", "Carton", "#7d8798", 2), new LegendEntry("type:pallet", "Pallet", "#338ced", 1)), s.legend());
            assertEquals("type:pallet", s.keyOf(box("line", 0L)));
            assertNull(s.note());
        }
    }

    @Nested
    class OutdatedDetection {
        final List<Map<String, Object>> plans = List.of(Docs.of("id", "p1", "input_hash", "aaa"), Docs.of("id", "p2", "input_hash", "aaa"));

        Map<String, String> current(String... kv) {
            Map<String, String> m = new LinkedHashMap<>();
            for (int i = 0; i < kv.length; i += 2) {
                m.put(kv[i], kv[i + 1]);
            }
            return m;
        }

        @Test
        void isCurrentWhenEveryPlanCarriesTheHashOfTheInputsAsTheyAreNow() {
            assertFalse(Project.plansOutdated(plans, current("p1", "aaa", "p2", "aaa")));
        }

        @Test
        void isOutdatedWhenTheInputsHashDifferently() {
            assertTrue(Project.plansOutdated(plans, current("p1", "bbb", "p2", "bbb")));
            assertTrue(Project.plansOutdated(plans, current("p1", "aaa", "p2", "bbb")));
        }

        @Test
        void isOutdatedWhenThereIsNothingLeftToPlanWith() {
            assertTrue(Project.plansOutdated(plans, current("p1", null, "p2", null)));
        }

        @Test
        void hasNothingToSayWithoutPlansOrBeforeTheBackendAnswered() {
            assertFalse(Project.plansOutdated(List.of(), current()));
            assertFalse(Project.plansOutdated(plans, current()));
        }
    }

    @Nested
    class UndoAndRedo {
        @Test
        void walksBackAndForth() {
            History<String> h = History.startHistory("a");
            h = History.commit(h, "b");
            h = History.commit(h, "c");
            assertEquals("c", h.present());
            h = History.undo(h);
            assertEquals("b", h.present());
            h = History.undo(h);
            assertEquals("a", h.present());
            assertSame(h, History.undo(h));
            assertFalse(History.canUndo(h));
            assertTrue(History.canRedo(h));
            h = History.redo(History.redo(h));
            assertEquals("c", h.present());
            assertSame(h, History.redo(h));
            assertFalse(History.canUndo(null));
            assertFalse(History.canRedo(null));
        }

        @Test
        void dropsTheRedoBranchOnANewChange() {
            History<Integer> h = History.commit(History.commit(History.startHistory(1), 2), 3);
            h = History.commit(History.undo(h), 9);
            assertEquals(9, h.present());
            assertEquals(List.of(), h.future());
            assertEquals(2, History.undo(h).present());
        }

        @Test
        void keepsABoundedPast() {
            History<Integer> h = History.startHistory(0);
            for (int i = 1; i <= History.MAX_HISTORY + 50; i++) {
                h = History.commit(h, i);
            }
            assertEquals(History.MAX_HISTORY, h.past().size());
            assertEquals(History.MAX_HISTORY + 50, h.present());
        }
    }

    @Nested
    class CoordinateMapping {
        // engine x (front wall -> doors), y (left wall), z (up)  ->  scene x, z up as y, y as -z
        double[] toWorld(double x, double y, double z) {
            double rx = Coords.ENGINE_ROTATION[0];
            double c = Math.cos(rx);
            double s = Math.sin(rx);
            return new double[] {x * Coords.CM, (y * c - z * s) * Coords.CM, (y * s + z * c) * Coords.CM};
        }

        @Test
        void takesTheEngineFrameToTheYUpSceneInMetres() {
            double[] w = toWorld(1600, 250, 270);
            assertEquals(16, w[0], 0.005);
            assertEquals(2.7, w[1], 0.005);
            assertEquals(-2.5, w[2], 0.005);
            assertArrayEquals(new double[] {16, 2.7, -2.5}, Coords.engineToWorld(1600, 250, 270), 1e-12);
            assertArrayEquals(new double[] {1600, 250, 270}, Coords.worldToEngine(16, 2.7, -2.5), 1e-9);
            assertEquals(0.0, Coords.engineToWorld(1, 0, 1)[2]);
            assertArrayEquals(new double[] {30, 20, 20}, Coords.boxCenter(new Coords.Box(0, 0, 0, 60, 40, 40)));
        }

        @Test
        void looksAtTheMiddleOfTheTruckFromEveryNamedViewAndFitsIt() {
            for (String view : List.of("iso", "top", "left", "right", "rear", "front")) {
                Coords.Camera c = Coords.cameraFor(view, 1600, 250, 270, 1.6, 32);
                assertArrayEquals(new double[] {8, 1.35, -1.25}, c.target());
                double d = Math.sqrt(Math.pow(c.position()[0] - c.target()[0], 2) + Math.pow(c.position()[1] - c.target()[1], 2)
                        + Math.pow(c.position()[2] - c.target()[2], 2));
                assertTrue(d > 8);
            }
            assertTrue(Coords.cameraFor("top", 1600, 250, 270).position()[1] > 10);
            assertTrue(Coords.cameraFor("rear", 1600, 250, 270).position()[0] > 16);
            assertTrue(Coords.cameraFor("front", 1600, 250, 270).position()[0] < 0);
            assertTrue(Coords.cameraFor("left", 1600, 250, 270).position()[2] > 0);
        }
    }

    @Nested
    class ProjectHelpers {
        @Test
        void sumsFreightAndCountsAMissingWeightAsMissingNotAsZero() {
            Project.FreightTotals t = Project.freightTotals(List.of(line("quantity", 10L, "weight_kg", 12L), line("quantity", 5L, "weight_kg", null)));
            assertEquals(2, t.records());
            assertEquals(15, t.units());
            assertEquals(120, t.knownWeightKg());
            assertEquals(1, t.missingWeightRecords());
            assertEquals(5, t.missingWeightUnits());
            assertEquals(15 * 0.096, t.volumeM3(), 0.005);
        }

        @Test
        void namesTrucksUniquely() {
            assertEquals("53 ft dry van", Project.uniqueName("53 ft dry van", List.of()));
            assertEquals("53 ft dry van 2", Project.uniqueName("53 ft dry van", List.of("53 ft dry van")));
            assertEquals("Van 3", Project.uniqueName("Van 2", List.of("Van", "Van 2")));
            assertEquals("Truck", Project.uniqueName("  ", List.of()));
        }

        @Test
        void makesATruckFromAPresetWithoutSharingItsStructures() {
            Map<String, Object> structure = Docs.of("name", "w", "kind", "wheel_well", "x_cm", 0L, "y_cm", 0L, "z_cm", 0L,
                    "length_cm", 1L, "width_cm", 1L, "height_cm", 1L, "bears_load", false, "max_load_kg", null, "is_floor", false);
            List<Object> structures = Docs.listOf(structure);
            Map<String, Object> preset = Docs.of("length_cm", 1600L, "width_cm", 250L, "height_cm", 270L, "structures", structures);
            Map<String, Object> t = Project.truckFrom(preset, "Van", List.of("Van"), "dry_van_53");
            assertEquals("Van 2", t.get("name"));
            assertEquals("dry_van_53", t.get("preset"));
            assertEquals(false, t.get("verified"));
            assertNotSame(structures, t.get("structures"));
            assertNotSame(structure, Docs.list(t, "structures").get(0));
            assertEquals(structure, Docs.list(t, "structures").get(0));
            assertTrue(Docs.str(t, "id").matches("^t-[0-9a-f]{12}$"));
            assertEquals(1600L, t.get("length_cm"));
            assertEquals(1, preset.get("structures") == structures ? 1 : 0);
            Map<String, Object> bare = Project.truckFrom(null, "", List.of(), null);
            assertEquals("Truck", bare.get("name"));
            assertNull(bare.get("preset"));
            assertEquals(List.of("preset", "verified", "length_cm", "width_cm", "height_cm", "max_payload_kg", "door_width_cm", "door_height_cm",
                    "clearance_top_cm", "clearance_rear_cm", "front_support_cm", "rear_support_cm", "max_front_kg", "max_rear_kg", "axle_count",
                    "floor_limit_kg_m2", "structures", "note", "id", "name"), new ArrayList<>(bare.keySet()));
        }

        @Test
        void findsTheTiersOfALoad() {
            assertEquals(List.of(0.0, 40.0, 80.0), Project.tiers(List.of(Docs.of("z", 0L), Docs.of("z", 40L), Docs.of("z", 40.00001), Docs.of("z", 0L), Docs.of("z", 80L))));
        }

        Map<String, Object> p(long step, List<Object> on, boolean locked) {
            return Docs.of("step", step, "on", on, "locked", locked);
        }

        @Test
        void findsTheUnlockedUnitsThatLockedUnitsStandOnThroughOtherUnits() {
            assertEquals(List.of(1L, 2L), Project.unlockedSupports(List.of(p(1, Docs.listOf(), false), p(2, Docs.listOf(1L), false), p(3, Docs.listOf(2L), true), p(4, Docs.listOf(), false))));
            assertEquals(List.of(), Project.unlockedSupports(List.of(p(1, Docs.listOf(), true), p(2, Docs.listOf(1L), true), p(3, Docs.listOf(2L), false))));
            assertEquals(List.of(1L), Project.unlockedSupports(List.of(p(1, Docs.listOf(), false), p(2, Docs.listOf(1L), true), p(3, Docs.listOf(2L), true))));
        }

        @Test
        void keysAUnitByLineAndNumber() {
            assertEquals("3#7", Project.unitKey(Docs.of("line", 3L, "unit", 7L)));
            assertEquals("3#7", Project.unitKey(Docs.of("line", 3.0, "unit", 7.0)));
            assertEquals("3#7", Project.unitKey(3, 7));
        }

        @Test
        void keepsUnknownKeysOfAnOpenedProjectAndFillsInWhatIsMissing() {
            Map<String, Object> opened = Docs.of("name", "X", "trucks", Docs.listOf(Docs.of("id", "t1")), "extra", 1L);
            Map<String, Object> p = Project.normalizeProject(opened, null, Docs.of("length", "cm", "weight", "kg"));
            assertEquals("X", p.get("name"));
            assertEquals("t1", p.get("active_truck_id"));
            assertEquals(List.of(), p.get("lines"));
            assertEquals("balanced", Docs.map(p, "settings").get("mode"));
            assertEquals(1L, p.get("extra"));
            assertEquals(Docs.of("length", "cm", "weight", "kg"), p.get("units"));
            assertSame(opened.get("trucks"), p.get("trucks"));
            assertEquals(List.of(), Project.newProject(null, Docs.of("length", "in", "weight", "lb")).get("plans"));
            Map<String, Object> fresh = Project.newProject(Docs.of("default_settings", Docs.of("mode", "quick")), Docs.of("length", "in", "weight", "lb"));
            assertEquals("quick", Docs.map(fresh, "settings").get("mode"));
            assertEquals(20L, Docs.map(fresh, "settings").get("max_trucks"));
            assertEquals("{\"format\":\"warehousecube-project\",\"version\":2,\"name\":\"Untitled load\",\"units\":{\"length\":\"in\",\"weight\":\"lb\"},"
                    + "\"trucks\":[],\"active_truck_id\":null,\"lines\":[],\"settings\":{\"mode\":\"balanced\",\"time_limit_s\":null,\"objective\":\"max_volume\","
                    + "\"min_support\":0.75,\"require_centered_support\":true,\"enforce_access\":true,\"reach_limit_cm\":60,\"weight_guard_ratio\":1.5,"
                    + "\"keep_orders_together\":false,\"enforce_stop_order\":false,\"stack_rules\":[],\"planning\":\"single\",\"auto_allocate\":false,"
                    + "\"auto_truck_id\":null,\"max_trucks\":20},\"plans\":[],\"remaining\":[],\"import_info\":null,\"pallets\":[],"
                    + "\"pallet_settings\":{\"length_cm\":121.92,\"width_cm\":101.6,\"deck_height_cm\":15.24,\"tare_kg\":null,\"max_height_cm\":182.88,"
                    + "\"max_gross_kg\":null,\"overhang_cm\":0,\"stack_mode\":\"auto\",\"stack_clearance_cm\":5,\"stack_weight_ratio\":1,"
                    + "\"allow_unverified_stacks\":false,\"stack_same_destination\":true,\"min_top_coverage\":0.8,\"allow_mixed_destinations\":false,"
                    + "\"keep_orders_separate\":false,\"separation_rules\":[],\"equipment_max_kg\":null,\"equipment_lift_height_cm\":null,"
                    + "\"strategy\":\"stack_pallets\",\"volume_goal_m3\":null},\"consolidations\":[],"
                    + "\"load\":{\"mode\":\"by_truck\",\"reserve\":false,\"plan\":null,\"pending\":null,\"versions\":[],\"events\":[]}}",
                    Js.stringify(Project.newProject(null, Docs.of("length", "in", "weight", "lb"))));
        }

        @Test
        void sortsBySeverityAndComputesOverallUtilizationByVolume() {
            List<Map<String, Object>> sorted = Project.bySeverity(List.of(Docs.of("severity", "info"), Docs.of("severity", "danger"), Docs.of("severity", "warning")));
            assertEquals(List.of("danger", "warning", "info"), sorted.stream().map(w -> w.get("severity")).toList());
            assertEquals(0.5, Project.overallUtilization(List.of(plan(80, 100), plan(20, 100))));
            assertNull(Project.overallUtilization(List.of()));
        }

        Map<String, Object> plan(long loaded, long usable) {
            return Docs.of("summary", Docs.of("loaded_volume_m3", loaded, "usable_volume_m3", usable));
        }
    }

    @Nested
    class InstructionText {
        final List<Map<String, Object>> lines = List.of(line("sku", "BOX-M", "name", "Medium carton"));
        final Map<String, Object> truck = Docs.of("width_cm", 240L);
        final Map<String, Object> first = box();
        final Map<String, Object> second = box("step", 2L, "unit", 2L, "x", 60.96, "y", 200L, "z", 40L, "on", Docs.listOf(1L));
        final LongFunction<Map<String, Object>> byStep = s -> s == 1 ? first : s == 2 ? second : null;

        @Test
        void usesTheBackendTextForInchesAndCentimetres() {
            assertEquals("inch text", Instructions.instructionText(first, lines, truck, byStep, "in"));
            assertEquals("cm text", Instructions.instructionText(first, lines, truck, byStep, "cm"));
        }

        @Test
        void writesTheSameSentencesFromTheCoordinatesForOtherUnits() {
            assertEquals(
                    "Load Medium carton (BOX-M, #2).\nPlace it on top of Medium carton #1, 1.31 ft up, 2 ft from the front wall, against the right wall.\nIt is 1.97 long x 1.31 wide x 1.31 high (ft).",
                    Instructions.instructionText(second, lines, truck, byStep, "ft"));
        }

        @Test
        void describesAPositionOnTheFloorAgainstTheWalls() {
            assertEquals("on the floor, against the front wall, against the left wall", Instructions.positionText(first, lines, truck, byStep, "mm"));
        }
    }

    @Nested
    class StructureCases {
        @Test
        void makesAndChecksStructures() {
            Map<String, Object> s = Structures.newStructure("shelf");
            assertEquals("{\"name\":\"\",\"kind\":\"shelf\",\"x_cm\":0,\"y_cm\":0,\"z_cm\":0,\"length_cm\":null,\"width_cm\":null,\"height_cm\":null,"
                    + "\"bears_load\":true,\"max_load_kg\":null,\"is_floor\":false}", Js.stringify(s));
            assertEquals("Shelf", Structures.structureName(s));
            assertEquals("Shelf: enter its length, width and height.", Structures.structureProblems(List.of(s), 1600.0, 250.0, 270.0));
            Map<String, Object> sized = Docs.with(s, "length_cm", 100L, "width_cm", 50L, "height_cm", 20L, "max_load_kg", 300L, "name", " Rack ");
            assertNull(Structures.structureProblems(List.of(sized), 1600.0, 250.0, 270.0));
            assertEquals("Rack reaches outside the trailer.", Structures.structureProblems(List.of(Docs.with(sized, "x_cm", 1550L)), 1600.0, 250.0, 270.0));
            assertEquals("Rack: its position cannot be negative.", Structures.structureProblems(List.of(Docs.with(sized, "y_cm", -1L)), null, null, null));
            assertEquals("Rack and Area to keep clear reach into each other.",
                    Structures.structureProblems(List.of(sized, Docs.with(sized, "name", "", "kind", "keep_clear", "x_cm", 50L)), null, null, null));
            assertNull(Structures.structureProblems(List.of(sized, Docs.with(sized, "x_cm", 100L)), null, null, null));
            Map<String, Object> beam = Structures.withKind(sized, "beam");
            assertEquals(false, beam.get("bears_load"));
            assertNull(beam.get("max_load_kg"));
            assertEquals(300L, Structures.withKind(sized, "raised_floor").get("max_load_kg"));
            assertEquals(true, Structures.withKind(sized, "raised_floor").get("is_floor"));
            assertEquals(0.2, Structures.structureVolumeM3(List.of(sized, sized)), 1e-12);
            assertEquals(0, Structures.structureVolumeM3(null));
            assertEquals("Wheel well", Structures.STRUCTURE_LABELS.get("wheel_well"));
        }
    }
}
