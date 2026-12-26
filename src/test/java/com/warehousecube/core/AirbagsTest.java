package com.warehousecube.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    private static List<Map<String, Object>> voids(Map<String, Object> doc) {
        return Py.maps(doc.get("voids"));
    }

    private static List<Object> between(Map<String, Object> doc) {
        return new ArrayList<>(bags(doc).stream().map(b -> b.get("between")).toList());
    }

    private static void box(Map<String, Object> row, double x, double y, double z, double length, double width, double height) {
        assertEquals(List.of(x, y, z, length, width, height),
                List.of(row.get("x"), row.get("y"), row.get("z"), row.get("length"), row.get("width"), row.get("height")), String.valueOf(row));
    }

    private static boolean apart(Map<String, Object> a, Map<String, Object> b, String at, String size) {
        return (Double) a.get(at) + (Double) a.get(size) <= (Double) b.get(at) + 0.05 || (Double) b.get(at) + (Double) b.get(size) <= (Double) a.get(at) + 0.05;
    }

    /**
     * What must hold for every plan: no two bags share space, no bag reaches into a unit that stands on the floor, the bags
     * of a void lie inside it, and the totals are the sums.
     */
    private static void sound(Map<String, Object> record, Map<String, Object> doc) {
        List<Map<String, Object>> bags = bags(doc);
        for (int i = 0; i < bags.size(); i++) {
            assertEquals("A" + (i + 1), bags.get(i).get("id"));
            for (int j = i + 1; j < bags.size(); j++) {
                assertTrue(apart(bags.get(i), bags.get(j), "x", "length") || apart(bags.get(i), bags.get(j), "y", "width"), bags.get(i) + " and " + bags.get(j));
            }
            for (Map<String, Object> u : Py.maps(record.get("units"))) {
                if (!Py.truthy(u.get("placed")) || (Double) u.get("z") > 0) {
                    continue;
                }
                Map<String, Object> foot = Py.dict("x", u.get("x"), "length", u.get("l"), "y", u.get("y"), "width", u.get("w"));
                assertTrue(apart(bags.get(i), foot, "x", "length") || apart(bags.get(i), foot, "y", "width"), bags.get(i) + " reaches into " + u.get("label"));
            }
        }
        double total = 0;
        long count = 0;
        for (Map<String, Object> v : voids(doc)) {
            double volume = 0;
            long n = 0;
            for (Map<String, Object> b : bags) {
                if (v.get("id").equals(b.get("void"))) {
                    n++;
                    volume += (Double) b.get("length") * (Double) b.get("width") * (Double) b.get("height") / 1e6;
                    assertEquals(v.get("side_by_side"), b.get("of"));
                    assertEquals(v.get("gap_cm"), b.get("gap_cm"));
                    assertTrue((Double) b.get("x") >= (Double) v.get("x") - 0.05 && (Double) b.get("y") >= (Double) v.get("y") - 0.05
                            && (Double) b.get("x") + (Double) b.get("length") <= (Double) v.get("x") + (Double) v.get("length") + 0.05
                            && (Double) b.get("y") + (Double) b.get("width") <= (Double) v.get("y") + (Double) v.get("width") + 0.05, b + " in " + v);
                }
            }
            assertEquals(n, v.get("bags"));
            assertEquals(volume, (Double) v.get("volume_m3"), 0.0002);
            total += volume;
            count += n;
        }
        assertEquals(count, doc.get("count"));
        assertEquals((long) bags.size(), doc.get("count"));
        assertEquals(total, (Double) doc.get("volume_m3"), 0.0002);
    }

    private static Map<String, Object> airbags(Map<String, Object> record) {
        Map<String, Object> doc = Airbags.of(record, null, null);
        sound(record, doc);
        return doc;
    }

    @Test
    void aLoadWithoutGapsHasNoAirbags() {
        Map<String, Object> doc = airbags(record(240, unit("A", 0, 0, 0, 120, 120, 150), unit("B", 0, 120, 0, 120, 120, 150),
                unit("C", 120, 0, 0, 120, 120, 150), unit("D", 120, 120, 0, 120, 120, 150)));
        assertEquals(0L, doc.get("count"));
        assertEquals(0.0, doc.get("volume_m3"));
        assertTrue(bags(doc).isEmpty());
        assertTrue(voids(doc).isEmpty());
        assertEquals(Py.dict("min_gap_cm", 10.0, "max_gap_cm", 45.0), doc.get("options"));
        assertFalse(doc.containsKey("too_wide"));
    }

    @Test
    void aSmallGapIsLeftAlone() {
        // 5 cm between the two and 5 cm to the right wall: below the 10 cm from which a gap counts
        Map<String, Object> doc = airbags(record(240, unit("A", 0, 0, 0, 120, 115, 150), unit("B", 0, 120, 0, 120, 115, 150)));
        assertEquals(0L, doc.get("count"));
        assertTrue(voids(doc).isEmpty());
    }

    @Test
    void aGapAtASideWall() {
        Map<String, Object> doc = airbags(record(240, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 100, 0, 120, 120, 150)));
        assertEquals(1L, doc.get("count"));
        Map<String, Object> bag = bags(doc).get(0);
        assertEquals("A1", bag.get("id"));
        assertEquals("V1", bag.get("void"));
        assertEquals(1L, bag.get("of"));
        box(bag, 0.0, 220.0, 0.0, 120.0, 20.0, 150.0);
        assertEquals(20.0, bag.get("gap_cm"));
        assertEquals("width", bag.get("across"));
        assertEquals(List.of("B", "right wall"), bag.get("between"));
        assertEquals(0.36, bag.get("volume_m3"));
        assertEquals(0.36, doc.get("volume_m3"));
        Map<String, Object> v = voids(doc).get(0);
        assertEquals("V1", v.get("id"));
        box(v, 0.0, 220.0, 0.0, 120.0, 20.0, 150.0);
        assertEquals(1L, v.get("side_by_side"));
        assertEquals(1L, v.get("bags"));
        assertEquals(0.36, v.get("volume_m3"));

        Map<String, Object> left = airbags(record(240, unit("A", 0, 20, 0, 120, 100, 150), unit("B", 0, 120, 0, 120, 120, 150)));
        assertEquals(1L, left.get("count"));
        assertEquals(List.of("left wall", "A"), bags(left).get(0).get("between"));
        box(bags(left).get(0), 0.0, 0.0, 0.0, 120.0, 20.0, 150.0);
    }

    @Test
    void aGapBetweenTwoPalletsAcrossTheWidth() {
        Map<String, Object> doc = airbags(record(230, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 130, 0, 120, 100, 180)));
        assertEquals(1L, doc.get("count"));
        Map<String, Object> bag = bags(doc).get(0);
        box(bag, 0.0, 100.0, 0.0, 120.0, 30.0, 150.0);
        assertEquals(30.0, bag.get("gap_cm"));
        assertEquals("width", bag.get("across"));
        assertEquals(List.of("A", "B"), bag.get("between"));
        assertEquals(0.54, bag.get("volume_m3"), "120 x 30 x the lower of the two heights");
    }

    @Test
    void aGapBetweenTwoRowsAlongTheLength() {
        Map<String, Object> doc = airbags(record(240, unit("A", 0, 0, 0, 120, 240, 150), unit("B", 140, 0, 0, 120, 240, 120)));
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
        Map<String, Object> doc = airbags(record(240, unit("A", 15, 0, 0, 120, 240, 150)));
        assertEquals(1L, doc.get("count"));
        assertEquals(List.of("front wall", "A"), bags(doc).get(0).get("between"));
        assertEquals("length", bags(doc).get(0).get("across"));
        box(bags(doc).get(0), 0.0, 0.0, 0.0, 15.0, 240.0, 150.0);
    }

    @Test
    void aGapWiderThanOneBagGetsSeveralSideBySide() {
        // 60 cm: two bags of 30 cm
        Map<String, Object> doc = airbags(record(260, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 160, 0, 120, 100, 150)));
        assertEquals(2L, doc.get("count"));
        box(bags(doc).get(0), 0.0, 100.0, 0.0, 120.0, 30.0, 150.0);
        box(bags(doc).get(1), 0.0, 130.0, 0.0, 120.0, 30.0, 150.0);
        for (Map<String, Object> bag : bags(doc)) {
            assertEquals(2L, bag.get("of"));
            assertEquals("V1", bag.get("void"));
            assertEquals(60.0, bag.get("gap_cm"));
            assertEquals(List.of("A", "B"), bag.get("between"));
        }
        Map<String, Object> v = voids(doc).get(0);
        box(v, 0.0, 100.0, 0.0, 120.0, 60.0, 150.0);
        assertEquals(2L, v.get("side_by_side"));
        assertEquals(2L, v.get("bags"));
        assertEquals(1.08, v.get("volume_m3"));
        assertEquals(1.08, doc.get("volume_m3"), "the bags fill the whole void");

        // 180 cm: four bags of 45 cm; 181 cm would take five
        Map<String, Object> large = airbags(record(300, unit("A", 0, 0, 0, 120, 60, 150), unit("B", 0, 240, 0, 120, 60, 150)));
        assertEquals(4L, large.get("count"));
        assertEquals(4L, voids(large).get(0).get("side_by_side"));
        assertEquals(List.of(60.0, 105.0, 150.0, 195.0), bags(large).stream().map(b -> b.get("y")).toList());
        assertEquals(5L, airbags(record(301, unit("A", 0, 0, 0, 120, 60, 150), unit("B", 0, 241, 0, 120, 60, 150))).get("count"));
    }

    @Test
    void theLimitsBelongToTheRange() {
        // exactly 10 cm gets an airbag, and exactly 45 cm is still one airbag
        Map<String, Object> doc = airbags(record(255, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 110, 0, 120, 100, 150)));
        assertEquals(List.of(10.0, 45.0), bags(doc).stream().map(b -> b.get("gap_cm")).toList());
        assertEquals(List.of(1L, 1L), bags(doc).stream().map(b -> b.get("of")).toList());
    }

    @Test
    void aThirdUnitInBetweenMakesTwoGaps() {
        Map<String, Object> doc = airbags(record(210, unit("A", 0, 0, 0, 120, 60, 150), unit("C", 0, 75, 0, 120, 60, 150),
                unit("B", 0, 150, 0, 120, 60, 150)));
        assertEquals(2L, doc.get("count"));
        assertEquals(List.of(List.of("A", "C"), List.of("C", "B")), between(doc));
    }

    @Test
    void aThirdUnitInPartOfTheVoidLeavesTheRestOfIt() {
        // C covers the first 50 cm of the 120 cm the faces of A and B share
        Map<String, Object> doc = airbags(record(210, unit("A", 0, 0, 0, 120, 60, 150), unit("C", 0, 75, 0, 50, 60, 150),
                unit("B", 0, 150, 0, 120, 60, 150)));
        assertEquals(List.of(List.of("A", "C"), List.of("C", "B"), List.of("A", "B"), List.of("A", "B")), between(doc));
        box(bags(doc).get(0), 0.0, 60.0, 0.0, 50.0, 15.0, 150.0);
        box(bags(doc).get(1), 0.0, 135.0, 0.0, 50.0, 15.0, 150.0);
        // behind C the gap between A and B is 90 cm: two bags of 45
        box(bags(doc).get(2), 50.0, 60.0, 0.0, 70.0, 45.0, 150.0);
        box(bags(doc).get(3), 50.0, 105.0, 0.0, 70.0, 45.0, 150.0);
        assertEquals(3, voids(doc).size());
    }

    @Test
    void emptyFloorThatIsNoGapBetweenTwoFacesIsFoundToo() {
        // A at the left in front, B at the right further back: an S of empty floor between and around them
        Map<String, Object> record = record(220, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 80, 120, 0, 120, 100, 150));
        Map<String, Object> doc = airbags(record);
        assertEquals(3, voids(doc).size());
        // in front of B, from the front wall: 80 cm, two bags along the length
        box(voids(doc).get(0), 0.0, 100.0, 0.0, 80.0, 120.0, 150.0);
        assertEquals("length", voids(doc).get(0).get("across"));
        assertEquals(List.of("front wall", "B"), bags(doc).get(0).get("between"));
        box(bags(doc).get(0), 0.0, 100.0, 0.0, 40.0, 120.0, 150.0);
        box(bags(doc).get(1), 40.0, 100.0, 0.0, 40.0, 120.0, 150.0);
        // the 20 cm between A and B where they pass each other
        box(bags(doc).get(2), 80.0, 100.0, 0.0, 40.0, 20.0, 150.0);
        assertEquals(List.of("A", "B"), bags(doc).get(2).get("between"));
        // behind A, beside B: nothing stands behind it, so three bags across the width from the left wall to B
        box(voids(doc).get(2), 120.0, 0.0, 0.0, 80.0, 120.0, 150.0);
        assertEquals("width", voids(doc).get(2).get("across"));
        assertEquals(3L, voids(doc).get(2).get("side_by_side"));
        assertEquals(List.of("left wall", "B"), bags(doc).get(3).get("between"));
        assertEquals(6L, doc.get("count"));
        // all the empty floor inside the load is covered: 220 x 200 less the two footprints
        double floor = 0;
        for (Map<String, Object> v : voids(doc)) {
            floor += (Double) v.get("length") * (Double) v.get("width");
        }
        assertEquals(220.0 * 200 - 2 * 120 * 100, floor, 1e-6);
    }

    @Test
    void aHoleInTheMiddleOfTheLoadIsFilled() {
        // freight all around a hole of 120 by 120 cm
        Map<String, Object> record = record(240, unit("F", 0, 0, 0, 100, 240, 100), unit("L", 100, 0, 0, 120, 60, 110),
                unit("R", 100, 180, 0, 120, 60, 130), unit("K", 220, 0, 0, 100, 240, 100));
        Map<String, Object> doc = airbags(record);
        assertEquals(1, voids(doc).size());
        Map<String, Object> v = voids(doc).get(0);
        box(v, 100.0, 60.0, 0.0, 120.0, 120.0, 110.0);
        assertEquals(120.0, v.get("gap_cm"));
        assertEquals(3L, v.get("side_by_side"));
        assertEquals(3L, doc.get("count"));
        assertEquals(List.of(60.0, 100.0, 140.0), bags(doc).stream().map(b -> b.get("y")).toList());
        for (Map<String, Object> bag : bags(doc)) {
            assertEquals(List.of("L", "R"), bag.get("between"));
            assertEquals(110.0, bag.get("height"), "as high as the lower of the two it presses against");
            assertEquals(40.0, bag.get("width"));
        }
        assertEquals(1.584, doc.get("volume_m3"));
    }

    @Test
    void aLongVoidIsDividedWhereItsNeighboursChange() {
        // a 30 cm lane along the right wall past three units of different height
        Map<String, Object> doc = airbags(record(240, unit("A", 0, 0, 0, 120, 210, 150), unit("B", 120, 0, 0, 120, 210, 100),
                unit("C", 240, 0, 0, 120, 210, 180)));
        assertEquals(1, voids(doc).size());
        assertEquals(3L, doc.get("count"));
        assertEquals(List.of(List.of("A", "right wall"), List.of("B", "right wall"), List.of("C", "right wall")), between(doc));
        assertEquals(List.of(150.0, 100.0, 180.0), bags(doc).stream().map(b -> b.get("height")).toList());
        assertEquals(List.of(0.0, 120.0, 240.0), bags(doc).stream().map(b -> b.get("x")).toList());
        assertEquals(180.0, voids(doc).get(0).get("height"));
    }

    @Test
    void aVeryLowUnitHoldsNoBag() {
        // A is 20 cm high: the bag beside B is as high as B
        Map<String, Object> low = airbags(record(220, unit("A", 0, 0, 0, 120, 100, 20), unit("B", 0, 120, 0, 120, 100, 150)));
        assertEquals(1L, low.get("count"));
        assertEquals(150.0, bags(low).get(0).get("height"));
        assertEquals(List.of("empty floor", "B"), bags(low).get(0).get("between"));
    }

    @Test
    void aStackIsOneColumn() {
        Map<String, Object> upper = unit("A2", 0, 0, 100, 120, 100, 80);
        upper.put("on", "A");
        Map<String, Object> doc = airbags(record(220, unit("A", 0, 0, 0, 120, 100, 100), upper, unit("B", 0, 120, 0, 120, 100, 150)));
        assertEquals(1L, doc.get("count"), "one bag beside the stack, not one per level");
        Map<String, Object> bag = bags(doc).get(0);
        assertEquals(List.of("A + A2", "B"), bag.get("between"));
        box(bag, 0.0, 100.0, 0.0, 120.0, 20.0, 150.0);

        // two stacks side by side: the bag is as high as the lower stack
        Map<String, Object> upperB = unit("B2", 0, 120, 100, 120, 100, 60);
        Map<String, Object> two = airbags(record(220, unit("A", 0, 0, 0, 120, 100, 100), upper, unit("B", 0, 120, 0, 120, 100, 100), upperB));
        assertEquals(1L, two.get("count"));
        assertEquals(160.0, bags(two).get(0).get("height"));
        assertEquals(List.of("A + A2", "B + B2"), bags(two).get(0).get("between"));
    }

    @Test
    void aBagEndsBelowFreightThatReachesOverTheVoid() {
        // the piece on A is wider than A and reaches 15 cm out over the 20 cm between A and B
        Map<String, Object> record = record(220, unit("A", 0, 0, 0, 120, 100, 100), unit("A2", 0, 0, 100, 120, 115, 80), unit("B", 0, 120, 0, 120, 100, 200));
        Map<String, Object> doc = airbags(record);
        assertEquals(1L, doc.get("count"));
        box(bags(doc).get(0), 0.0, 100.0, 0.0, 120.0, 20.0, 100.0);
        assertEquals(0.24, doc.get("volume_m3"));
        // so low over the floor that no bag fits below it: none, and no void either
        Map<String, Object> low = airbags(record(220, unit("A", 0, 0, 0, 120, 100, 20), unit("A2", 0, 0, 20, 120, 115, 160), unit("B", 0, 120, 0, 120, 100, 200)));
        assertEquals(0L, low.get("count"));
        assertTrue(voids(low).isEmpty());
    }

    @Test
    void severalPiecesOnOneBaseBelongToItsColumn() {
        // two pieces side by side on A and a third on top of one of them; B stands 20 cm beside the column
        Map<String, Object> doc = airbags(record(220, unit("A", 0, 0, 0, 120, 100, 60), unit("P1", 0, 0, 60, 60, 100, 50),
                unit("P2", 60, 0, 60, 60, 100, 40), unit("P3", 0, 0, 110, 60, 100, 30), unit("B", 0, 120, 0, 120, 100, 200)));
        assertEquals(1L, doc.get("count"), "the pieces are no units of their own with gaps between them");
        assertEquals(List.of("A + 3 more", "B"), bags(doc).get(0).get("between"));
        box(bags(doc).get(0), 0.0, 100.0, 0.0, 120.0, 20.0, 140.0);
    }

    @Test
    void aTurnedUnitCountsWithTheSizesItHasInTheTrailer() {
        // a 120 x 100 pallet turned a quarter: the record holds it as 100 long and 120 wide
        Map<String, Object> turned = unit("B", 0, 100, 0, 100, 120, 150);
        turned.put("rotated", true);
        Map<String, Object> doc = airbags(record(240, unit("A", 0, 0, 0, 120, 100, 150), turned));
        assertEquals(1L, doc.get("count"));
        box(bags(doc).get(0), 0.0, 220.0, 0.0, 100.0, 20.0, 150.0);
        assertEquals(List.of("B", "right wall"), bags(doc).get(0).get("between"));
    }

    @Test
    void theFreeLengthBehindTheLoadIsNoGap() {
        // 1,080 cm of trailer behind the only row, and 20 cm behind A where B reaches further back
        Map<String, Object> doc = airbags(record(240, unit("A", 0, 0, 0, 100, 120, 150), unit("B", 0, 120, 0, 120, 120, 150)));
        assertEquals(0L, doc.get("count"));
        assertTrue(voids(doc).isEmpty());
    }

    @Test
    void besideTheLastUnitTheBagsGoAcrossTheWidth() {
        // one pallet in the last row: nothing stands behind the floor beside it, so the bags press between it and the wall
        Map<String, Object> doc = airbags(record(240, unit("A", 0, 0, 0, 120, 240, 150), unit("B", 120, 0, 0, 120, 150, 150)));
        assertEquals(1, voids(doc).size());
        assertEquals("width", voids(doc).get(0).get("across"));
        assertEquals(2L, doc.get("count"));
        assertEquals(List.of("B", "right wall"), bags(doc).get(0).get("between"));
        box(bags(doc).get(0), 120.0, 150.0, 0.0, 120.0, 45.0, 150.0);
    }

    @Test
    void unitsWithoutAPositionAreLeftOut() {
        Map<String, Object> unplaced = Py.dict("label", "X", "placed", false, "x", null, "y", null);
        Map<String, Object> doc = Airbags.of(record(240, unit("A", 0, 0, 0, 120, 120, 150), unit("B", 0, 120, 0, 120, 120, 150), unplaced), null, null);
        assertEquals(0L, doc.get("count"));
        assertEquals(0L, Airbags.of(Py.dict("id", "lp-0"), null, null).get("count"), "a record without units has no airbags");
    }

    @Test
    void aStructureOfTheTruckTakesItsFloor() {
        Map<String, Object> truck = truck(240);
        Py.list(truck.get("structures")).add(Py.dict("name", "Wheel well", "kind", "obstacle", "x_cm", 0.0, "y_cm", 220.0, "z_cm", 0.0,
                "length_cm", 60.0, "width_cm", 20.0, "height_cm", 40.0));
        Map<String, Object> record = record(240, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 100, 0, 120, 120, 150));
        Map<String, Object> doc = Airbags.of(record, truck, null);
        assertEquals(1L, doc.get("count"));
        box(bags(doc).get(0), 60.0, 220.0, 0.0, 60.0, 20.0, 150.0);
        // the truck kept in the plan has no structure: the whole lane gets the bag
        assertEquals(120.0, bags(Airbags.of(record, null, null)).get(0).get("length"));
    }

    @Test
    void theOrderIsFrontToBackThenLeftToRight() {
        Map<String, Object> doc = airbags(record(240,
                unit("D", 140, 120, 0, 120, 100, 100), unit("C", 140, 0, 0, 120, 120, 100),
                unit("B", 0, 130, 0, 120, 110, 150), unit("A", 0, 0, 0, 120, 100, 150)));
        // row 1: A | 30 | B ; 20 cm behind it row 2: C D | 20 | right wall
        assertEquals(List.of("V1", "V2", "V3"), voids(doc).stream().map(v -> v.get("id")).toList());
        assertEquals(List.of(0.0, 120.0, 140.0), voids(doc).stream().map(v -> v.get("x")).toList());
        assertEquals(List.of(List.of("A", "B"), List.of("A", "C"), List.of("empty floor", "C"), List.of("B", "D"), List.of("D", "right wall")), between(doc));
        assertEquals(List.of("V1", "V2", "V2", "V2", "V3"), bags(doc).stream().map(b -> b.get("void")).toList());
        // between the rows the lane is divided where the neighbours change; behind the gap of row 1 nothing stands in front
        assertEquals(List.of(100.0, 30.0, 110.0), bags(doc).subList(1, 4).stream().map(b -> b.get("width")).toList());
        assertEquals(List.of(150.0, 100.0, 100.0, 100.0, 100.0), bags(doc).stream().map(b -> b.get("height")).toList());
    }

    @Test
    void theRangeCanBeChosen() {
        Map<String, Object> record = record(260, unit("A", 0, 0, 0, 120, 100, 150), unit("B", 0, 160, 0, 120, 100, 150));
        Map<String, Object> wider = Airbags.of(record, null, Py.dict("max_gap_cm", 60L));
        assertEquals(1L, wider.get("count"));
        assertEquals(Py.dict("min_gap_cm", 10.0, "max_gap_cm", 60.0), wider.get("options"));
        Map<String, Object> thin = Airbags.of(record, null, Py.dict("max_gap_cm", 20.0));
        assertEquals(3L, thin.get("count"));
        assertEquals(wider.get("volume_m3"), thin.get("volume_m3"), "the same void, whatever the thickness of a bag");
        Map<String, Object> coarse = Airbags.of(record, null, Py.dict("min_gap_cm", 70.0, "max_gap_cm", 90.0));
        assertEquals(0L, coarse.get("count"), "below the smallest gap there is nothing");
        assertTrue(voids(coarse).isEmpty());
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
