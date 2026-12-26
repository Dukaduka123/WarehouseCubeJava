package com.warehousecube.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Airbags from hand-built plans: every rule of {@link Airbags} with positions that can be checked by eye. */
class AirbagsTest {
    private static Map<String, Object> unit(String label, double x, double y, double z, double l, double w, double h) {
        return Py.dict("label", label, "placed", true, "x", x, "y", y, "z", z, "l", l, "w", w, "h", h);
    }

    private static Map<String, Object> truck(double width) {
        return Py.dict("id", "t1", "length_cm", 1200.0, "width_cm", width, "height_cm", 260.0, "structures", new ArrayList<>());
    }

    @SafeVarargs
    private static Map<String, Object> record(double width, Map<String, Object>... units) {
        return Py.dict("id", "lp-1", "plan", Py.dict("truck", truck(width)), "units", new ArrayList<Object>(List.of(units)));
    }

    private static List<Map<String, Object>> bags(Map<String, Object> doc) {
        return Py.maps(doc.get("bags"));
    }

    private static List<Map<String, Object>> wide(Map<String, Object> doc) {
        return Py.maps(doc.get("too_wide"));
    }

    private static void box(Map<String, Object> row, double x, double y, double z, double length, double width, double height) {
        assertEquals(List.of(x, y, z, length, width, height),
                List.of(row.get("x"), row.get("y"), row.get("z"), row.get("length"), row.get("width"), row.get("height")), String.valueOf(row));
    }

    @Test
    void aLoadWithoutGapsHasNoAirbags() {
        Map<String, Object> doc = Airbags.of(record(240, unit("A", 0, 0, 0, 120, 120, 150), unit("B", 0, 120, 0, 120, 120, 150),
                unit("C", 120, 0, 0, 120, 120, 150), unit("D", 120, 120, 0, 120, 120, 150)), null, null);
        assertEquals(0L, doc.get("count"));
        assertEquals(0.0, doc.get("volume_m3"));
        assertTrue(bags(doc).isEmpty());
        assertTrue(wide(doc).isEmpty());
        assertEquals(0.0, doc.get("too_wide_volume_m3"));
        assertEquals(Py.dict("min_gap_cm", 10.0, "max_gap_cm", 45.0), doc.get("options"));
    }

    @Test
    void aSmallGapIsLeftAlone() {
        // 5 cm between the two and 5 cm to the right wall: below the 10 cm from which a gap counts
        Map<String, Object> doc = Airbags.of(record(240, unit("A", 0, 0, 0, 120, 115, 150), unit("B", 0, 120, 0, 120, 115, 150)), null, null);
        assertEquals(0L, doc.get("count"));
        assertTrue(wide(doc).isEmpty());
    }

    @Test
    void aGapAtASideWall() {
        Map<String, Object> doc = Airbags.of(record(240, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 100, 0, 120, 120, 150)), null, null);
        assertEquals(1L, doc.get("count"));
        Map<String, Object> bag = bags(doc).get(0);
        assertEquals("A1", bag.get("id"));
        box(bag, 0.0, 220.0, 0.0, 120.0, 20.0, 150.0);
        assertEquals(20.0, bag.get("gap_cm"));
        assertEquals("width", bag.get("across"));
        assertEquals(List.of("B", "right wall"), bag.get("between"));
        assertEquals(0.36, bag.get("volume_m3"));
        assertEquals(0.36, doc.get("volume_m3"));

        Map<String, Object> left = Airbags.of(record(240, unit("A", 0, 20, 0, 120, 100, 150), unit("B", 0, 120, 0, 120, 120, 150)), null, null);
        assertEquals(1L, left.get("count"));
        assertEquals(List.of("left wall", "A"), bags(left).get(0).get("between"));
        box(bags(left).get(0), 0.0, 0.0, 0.0, 120.0, 20.0, 150.0);
    }

    @Test
    void aGapBetweenTwoPalletsAcrossTheWidth() {
        Map<String, Object> doc = Airbags.of(record(230, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 130, 0, 120, 100, 180)), null, null);
        assertEquals(1L, doc.get("count"));
        Map<String, Object> bag = bags(doc).get(0);
        box(bag, 0.0, 100.0, 0.0, 120.0, 30.0, 150.0);
        assertEquals(30.0, bag.get("gap_cm"));
        assertEquals("width", bag.get("across"));
        assertEquals(List.of("A", "B"), bag.get("between"));
        assertEquals(0.54, bag.get("volume_m3"), "120 x 30 x the lower of the two heights");
        assertTrue(wide(doc).isEmpty());
    }

    @Test
    void aGapBetweenTwoRowsAlongTheLength() {
        Map<String, Object> doc = Airbags.of(record(240, unit("A", 0, 0, 0, 120, 240, 150), unit("B", 140, 0, 0, 120, 240, 120)), null, null);
        assertEquals(1L, doc.get("count"));
        Map<String, Object> bag = bags(doc).get(0);
        box(bag, 120.0, 0.0, 0.0, 20.0, 240.0, 120.0);
        assertEquals(20.0, bag.get("gap_cm"));
        assertEquals("length", bag.get("across"));
        assertEquals(List.of("A", "B"), bag.get("between"));
        assertEquals(0.576, bag.get("volume_m3"));
    }

    @Test
    void aGapAtTheFrontWall() {
        Map<String, Object> doc = Airbags.of(record(240, unit("A", 15, 0, 0, 120, 240, 150)), null, null);
        assertEquals(1L, doc.get("count"));
        assertEquals(List.of("front wall", "A"), bags(doc).get(0).get("between"));
        assertEquals("length", bags(doc).get(0).get("across"));
        box(bags(doc).get(0), 0.0, 0.0, 0.0, 15.0, 240.0, 150.0);
    }

    @Test
    void aGapWiderThanOneBagIsListedAndGetsNoBag() {
        Map<String, Object> doc = Airbags.of(record(260, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 160, 0, 120, 100, 150)), null, null);
        assertEquals(0L, doc.get("count"));
        assertEquals(0.0, doc.get("volume_m3"));
        assertEquals(1, wide(doc).size());
        Map<String, Object> gap = wide(doc).get(0);
        box(gap, 0.0, 100.0, 0.0, 120.0, 60.0, 150.0);
        assertEquals(60.0, gap.get("gap_cm"));
        assertEquals(List.of("A", "B"), gap.get("between"));
        assertEquals(1.08, doc.get("too_wide_volume_m3"));
    }

    @Test
    void theLimitsBelongToTheRange() {
        // exactly 10 cm and exactly 45 cm both get an airbag
        Map<String, Object> doc = Airbags.of(record(255, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 110, 0, 120, 100, 150)), null, null);
        assertEquals(List.of(10.0, 45.0), bags(doc).stream().map(b -> b.get("gap_cm")).toList());
        assertTrue(wide(doc).isEmpty());
    }

    @Test
    void aThirdUnitInBetweenMakesTwoNeighbourlyGapsNotOneWideGap() {
        Map<String, Object> doc = Airbags.of(record(210, unit("A", 0, 0, 0, 120, 60, 150), unit("C", 0, 75, 0, 120, 60, 150),
                unit("B", 0, 150, 0, 120, 60, 150)), null, null);
        assertEquals(2L, doc.get("count"));
        assertEquals(List.of(List.of("A", "C"), List.of("C", "B")), bags(doc).stream().map(b -> b.get("between")).toList());
        assertTrue(wide(doc).isEmpty(), "A and B are not neighbours: C stands between them");
    }

    @Test
    void aThirdUnitInPartOfTheVoidLeavesTheRestOfIt() {
        // C covers the first 50 cm of the 120 cm the faces of A and B share
        Map<String, Object> doc = Airbags.of(record(210, unit("A", 0, 0, 0, 120, 60, 150), unit("C", 0, 75, 0, 50, 60, 150),
                unit("B", 0, 150, 0, 120, 60, 150)), null, null);
        assertEquals(2L, doc.get("count"));
        for (Map<String, Object> bag : bags(doc)) {
            assertEquals(50.0, bag.get("length"));
            assertEquals(15.0, bag.get("gap_cm"));
        }
        assertEquals(1, wide(doc).size());
        box(wide(doc).get(0), 50.0, 60.0, 0.0, 70.0, 90.0, 150.0);
        assertEquals(List.of("A", "B"), wide(doc).get(0).get("between"));
    }

    @Test
    void facesThatOverlapOnlyInPart() {
        Map<String, Object> doc = Airbags.of(record(220, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 80, 120, 0, 120, 100, 150)), null, null);
        assertEquals(1L, doc.get("count"));
        box(bags(doc).get(0), 80.0, 100.0, 0.0, 40.0, 20.0, 150.0);
        // the 80 cm of A's side that B does not cover look at the right wall, 120 cm away: too wide for one bag. The void in
        // front of B is the same space and is not counted a second time. Behind A, the 80 cm of B's side that A does not cover
        // look at the left wall, 120 cm away
        assertEquals(2, wide(doc).size());
        assertEquals(List.of("A", "right wall"), wide(doc).get(0).get("between"));
        box(wide(doc).get(0), 0.0, 100.0, 0.0, 80.0, 120.0, 150.0);
        assertEquals(List.of("left wall", "B"), wide(doc).get(1).get("between"));
        box(wide(doc).get(1), 120.0, 0.0, 0.0, 80.0, 120.0, 150.0);

        // faces that share less than 30 cm hold no bag
        Map<String, Object> barely = Airbags.of(record(220, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 100, 120, 0, 120, 100, 150)), null, null);
        assertEquals(0L, barely.get("count"));
    }

    @Test
    void unitsOfVeryDifferentHeightShareOnlyTheLowerHeight() {
        Map<String, Object> low = Airbags.of(record(220, unit("A", 0, 0, 0, 120, 100, 20), unit("B", 0, 120, 0, 120, 100, 150)), null, null);
        assertEquals(0L, low.get("count"), "a face 20 cm high holds no bag");
    }

    @Test
    void aStackIsOneColumn() {
        Map<String, Object> upper = unit("A2", 0, 0, 100, 120, 100, 80);
        upper.put("on", "A");
        Map<String, Object> doc = Airbags.of(record(220, unit("A", 0, 0, 0, 120, 100, 100), upper, unit("B", 0, 120, 0, 120, 100, 150)), null, null);
        assertEquals(1L, doc.get("count"), "one bag beside the stack, not one per level");
        Map<String, Object> bag = bags(doc).get(0);
        assertEquals(List.of("A + A2", "B"), bag.get("between"));
        box(bag, 0.0, 100.0, 0.0, 120.0, 20.0, 150.0);

        // two stacks side by side: the bag is as high as the lower stack
        Map<String, Object> upperB = unit("B2", 0, 120, 100, 120, 100, 60);
        Map<String, Object> two = Airbags.of(record(220, unit("A", 0, 0, 0, 120, 100, 100), upper, unit("B", 0, 120, 0, 120, 100, 100), upperB), null, null);
        assertEquals(1L, two.get("count"));
        assertEquals(160.0, bags(two).get(0).get("height"));
        assertEquals(List.of("A + A2", "B + B2"), bags(two).get(0).get("between"));
    }

    @Test
    void severalPiecesOnOneBaseBelongToItsColumn() {
        // two pieces side by side on A and a third on top of one of them; B stands 20 cm beside the column
        Map<String, Object> doc = Airbags.of(record(220, unit("A", 0, 0, 0, 120, 100, 60), unit("P1", 0, 0, 60, 60, 100, 50),
                unit("P2", 60, 0, 60, 60, 100, 40), unit("P3", 0, 0, 110, 60, 100, 30), unit("B", 0, 120, 0, 120, 100, 200)), null, null);
        assertEquals(1L, doc.get("count"), "the pieces are no units of their own with gaps between them");
        assertEquals(List.of("A + 3 more", "B"), bags(doc).get(0).get("between"));
        box(bags(doc).get(0), 0.0, 100.0, 0.0, 120.0, 20.0, 140.0);
        assertTrue(wide(doc).isEmpty());
    }

    @Test
    void aTurnedUnitCountsWithTheSizesItHasInTheTrailer() {
        // a 120 x 100 pallet turned a quarter: the record holds it as 100 long and 120 wide
        Map<String, Object> turned = unit("B", 0, 100, 0, 100, 120, 150);
        turned.put("rotated", true);
        Map<String, Object> doc = Airbags.of(record(240, unit("A", 0, 0, 0, 120, 100, 150), turned), null, null);
        assertEquals(1L, doc.get("count"));
        box(bags(doc).get(0), 0.0, 220.0, 0.0, 100.0, 20.0, 150.0);
        assertEquals(List.of("B", "right wall"), bags(doc).get(0).get("between"));
    }

    @Test
    void theFreeLengthBehindTheLoadIsNoGap() {
        // 1,080 cm of trailer behind the only row, and 20 cm behind A where B reaches further back
        Map<String, Object> doc = Airbags.of(record(240, unit("A", 0, 0, 0, 100, 120, 150), unit("B", 0, 120, 0, 120, 120, 150)), null, null);
        assertEquals(0L, doc.get("count"));
        assertTrue(wide(doc).isEmpty());
    }

    @Test
    void unitsWithoutAPositionAreLeftOut() {
        Map<String, Object> unplaced = Py.dict("label", "X", "placed", false, "x", null, "y", null);
        Map<String, Object> doc = Airbags.of(record(240, unit("A", 0, 0, 0, 120, 120, 150), unit("B", 0, 120, 0, 120, 120, 150), unplaced), null, null);
        assertEquals(0L, doc.get("count"));
        assertEquals(0L, Airbags.of(Py.dict("id", "lp-0"), null, null).get("count"), "a record without units has no airbags");
    }

    @Test
    void aStructureOfTheTruckIsNotMeasuredThrough() {
        Map<String, Object> truck = truck(240);
        Py.list(truck.get("structures")).add(Py.dict("name", "Wheel well", "kind", "obstacle", "x_cm", 0.0, "y_cm", 220.0, "z_cm", 0.0,
                "length_cm", 60.0, "width_cm", 20.0, "height_cm", 40.0));
        Map<String, Object> record = record(240, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 100, 0, 120, 120, 150));
        Map<String, Object> doc = Airbags.of(record, truck, null);
        assertEquals(1L, doc.get("count"));
        box(bags(doc).get(0), 60.0, 220.0, 0.0, 60.0, 20.0, 150.0);
        // the truck kept in the plan has no structure: the whole face gets the bag
        assertEquals(120.0, bags(Airbags.of(record, null, null)).get(0).get("length"));
    }

    @Test
    void theOrderIsFrontToBackThenLeftToRightAndTheTotalsAddUp() {
        Map<String, Object> doc = Airbags.of(record(240,
                unit("D", 140, 120, 0, 120, 100, 100), unit("C", 140, 0, 0, 120, 120, 100),
                unit("B", 0, 130, 0, 120, 110, 150), unit("A", 0, 0, 0, 120, 100, 150)), null, null);
        // row 1: A | 30 | B ; row 2, 20 cm behind row 1: C D | 20 | right wall. B and C do not face each other
        List<Map<String, Object>> bags = bags(doc);
        assertEquals(List.of("A1", "A2", "A3", "A4"), bags.stream().map(b -> b.get("id")).toList());
        assertEquals(List.of(List.of("A", "B"), List.of("A", "C"), List.of("B", "D"), List.of("D", "right wall")),
                bags.stream().map(b -> b.get("between")).toList());
        assertEquals(4L, doc.get("count"));
        double sum = 0;
        for (Map<String, Object> b : bags) {
            sum += (Double) b.get("length") * (Double) b.get("width") * (Double) b.get("height") / 1e6;
            assertEquals(Py.round((Double) b.get("length") * (Double) b.get("width") * (Double) b.get("height") / 1e6, 4), b.get("volume_m3"));
        }
        assertEquals(Py.round(sum, 4), doc.get("volume_m3"));
        // no two bags share space
        for (int i = 0; i < bags.size(); i++) {
            for (int j = i + 1; j < bags.size(); j++) {
                assertTrue(apart(bags.get(i), bags.get(j)), bags.get(i) + " and " + bags.get(j));
            }
        }
    }

    private static boolean apart(Map<String, Object> a, Map<String, Object> b) {
        return apart(a, b, "x", "length") || apart(a, b, "y", "width") || apart(a, b, "z", "height");
    }

    private static boolean apart(Map<String, Object> a, Map<String, Object> b, String at, String size) {
        return (Double) a.get(at) + (Double) a.get(size) <= (Double) b.get(at) + 0.05 || (Double) b.get(at) + (Double) b.get(size) <= (Double) a.get(at) + 0.05;
    }

    @Test
    void theRangeCanBeChosen() {
        Map<String, Object> record = record(260, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 160, 0, 120, 100, 150));
        Map<String, Object> wider = Airbags.of(record, null, Py.dict("max_gap_cm", 60L));
        assertEquals(1L, wider.get("count"));
        assertEquals(Py.dict("min_gap_cm", 10.0, "max_gap_cm", 60.0), wider.get("options"));
        Map<String, Object> coarse = Airbags.of(record, null, Py.dict("min_gap_cm", 70.0, "max_gap_cm", 90.0));
        assertEquals(0L, coarse.get("count"));
        assertTrue(wide(coarse).isEmpty(), "below the smallest gap nothing is listed at all");
    }

    @Test
    void optionsThatAreNoRangeAreRefused() {
        Map<String, Object> record = record(240, unit("A", 0, 0, 0, 120, 100, 150));
        assertEquals("The smallest gap that gets an airbag must be a length greater than 0.",
                assertThrows(IllegalArgumentException.class, () -> Airbags.of(record, null, Py.dict("min_gap_cm", 0L))).getMessage());
        assertEquals("The largest gap one airbag fills must be a length greater than 0.",
                assertThrows(IllegalArgumentException.class, () -> Airbags.of(record, null, Py.dict("max_gap_cm", "wide"))).getMessage());
        assertEquals("The largest gap one airbag fills must not be smaller than the smallest gap that gets an airbag.",
                assertThrows(IllegalArgumentException.class, () -> Airbags.of(record, null, Py.dict("min_gap_cm", 30.0, "max_gap_cm", 20.0))).getMessage());
        assertThrows(IllegalArgumentException.class, () -> Airbags.of(record, null, Py.dict("min_gap_cm", Double.NaN)));
        assertThrows(IllegalArgumentException.class, () -> Airbags.of(record, null, Py.dict("min_gap_cm", true)));
    }

    @Test
    void thePlanIsNotChanged() {
        Map<String, Object> record = record(230, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 130, 0, 120, 100, 180));
        Object before = Py.deepCopy(record);
        Map<String, Object> first = Airbags.of(record, null, null);
        assertEquals(before, record);
        assertEquals(first, Airbags.of(record, null, null), "the same plan gives the same airbags");
    }
}
