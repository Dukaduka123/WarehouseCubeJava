package com.warehousecube.ui.freight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Docs;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FreightStatusModelTest {
    private static final List<Map<String, Object>> LINES = List.of(
            Docs.of("id", "a", "sku", "A-100", "name", "Carton A", "order_number", "SO-1", "order_line", "1", "destination", "Columbus, OH",
                    "quantity", 24.0, "qty_packed", 24.0),
            Docs.of("id", "c", "sku", "C-300", "name", "Carton C", "order_number", "SO-2", "order_line", "1", "destination", "Dayton, OH",
                    "quantity", 20.0, "qty_packed", 0.0));

    private static final List<Map<String, Object>> PALLETS = List.of(
            Docs.of("label", "PLT-001", "contents", new ArrayList<>(List.of(Docs.of("line_id", "a", "count", 8.0)))),
            Docs.of("label", "PLT-002", "contents", new ArrayList<>(List.of(Docs.of("line_id", "a", "count", 16.0), Docs.of("line_id", "b", "count", 3.0)))));

    private static final Map<String, Object> WH = Docs.of("orders", new ArrayList<>(List.of(
            Docs.of("order_number", "SO-1", "status", "packed", "destinations", new ArrayList<>(List.of("Columbus, OH"))),
            Docs.of("order_number", "SO-2", "status", "in_packing", "destinations", new ArrayList<>(List.of("Dayton, OH"))))));

    @Test
    void countsWhatStandsOnPallets() {
        assertEquals(Map.of("a", 24.0, "b", 3.0), FreightStatusModel.onPallets(PALLETS));
        assertEquals(List.of("PLT-001", "PLT-002"), FreightStatusModel.palletsOf(PALLETS).get("a"));
        assertEquals(List.of("PLT-002"), FreightStatusModel.palletsOf(PALLETS).get("b"));
        assertEquals("PLT-001, PLT-002", FreightStatusModel.joined(FreightStatusModel.palletsOf(PALLETS).get("a")));
        assertEquals("–", FreightStatusModel.joined(List.of()));
        assertEquals("–", FreightStatusModel.orDash(null));
        assertEquals("–", FreightStatusModel.orDash(""));
        assertEquals("SO-1", FreightStatusModel.orDash("SO-1"));
    }

    @Test
    void aLineIsPackedWhenAllItsBoxesAre() {
        assertTrue(FreightStatusModel.isPacked(LINES.get(0)));
        assertFalse(FreightStatusModel.isPacked(LINES.get(1)));
    }

    @Test
    void filtersAndSearchesOrderLines() {
        assertEquals(2, FreightStatusModel.shownLines(LINES, "all", "").size());
        assertEquals(List.of(LINES.get(0)), FreightStatusModel.shownLines(LINES, "packed", ""));
        assertEquals(List.of(LINES.get(1)), FreightStatusModel.shownLines(LINES, "in_packing", ""));
        assertEquals("so-2", FreightStatusModel.needle("  SO-2 "));
        assertEquals(List.of(LINES.get(1)), FreightStatusModel.shownLines(LINES, "all", "so-2"));
        assertEquals(List.of(LINES.get(0)), FreightStatusModel.shownLines(LINES, "all", "a-100"));
        assertEquals(List.of(LINES.get(1)), FreightStatusModel.shownLines(LINES, "all", "dayton"));
        assertEquals(List.of(LINES.get(1)), FreightStatusModel.shownLines(LINES, "all", "carton c"));
        assertEquals(List.of(), FreightStatusModel.shownLines(LINES, "packed", "so-2"));
    }

    @Test
    void filtersAndSearchesOrders() {
        assertEquals(2, FreightStatusModel.shownOrders(WH, "all", "").size());
        assertEquals("SO-1", FreightStatusModel.shownOrders(WH, "packed", "").get(0).get("order_number"));
        assertEquals("SO-2", FreightStatusModel.shownOrders(WH, "all", "dayton").get(0).get("order_number"));
        assertEquals(1, FreightStatusModel.shownOrders(WH, "all", "so-1").size());
        assertEquals(0, FreightStatusModel.shownOrders(WH, "packed", "so-2").size());
        assertEquals(0, FreightStatusModel.shownOrders(null, "all", "").size());
    }

    @Test
    void selection() {
        List<String> ids = FreightStatusModel.ids(true, LINES);
        assertEquals(List.of("a", "c"), ids);
        assertEquals(List.of("SO-1", "SO-2"), FreightStatusModel.ids(false, Docs.maps(WH, "orders")));
        assertEquals(List.of("c"), FreightStatusModel.chosen(ids, Set.of("c", "gone")));
        assertFalse(FreightStatusModel.allPicked(ids, Set.of("c")));
        assertTrue(FreightStatusModel.allPicked(ids, Set.of("a", "c", "x")));
        assertFalse(FreightStatusModel.allPicked(List.of(), Set.of()));
        assertEquals("Select rows to update them together", FreightStatusModel.pickedText(0));
        assertEquals("3 selected", FreightStatusModel.pickedText(3));
    }

    @Test
    void actions() {
        assertEquals(Docs.of("type", "set_packed", "line_ids", List.of("a", "c"), "status", "packed"),
                FreightStatusModel.markAction(true, List.of("a", "c"), "packed"));
        assertEquals(Docs.of("type", "order_status", "orders", List.of("SO-1"), "status", "in_packing"),
                FreightStatusModel.markAction(false, List.of("SO-1"), "in_packing"));
        assertEquals(Docs.of("type", "set_packed", "line_ids", List.of("c"), "qty", 8L), FreightStatusModel.packedAction("c", 8));
    }

    @Test
    void readsNumbersTheWayTheFieldAlwaysDid() {
        assertEquals(0, FreightStatusModel.number(""));
        assertEquals(0, FreightStatusModel.number("   "));
        assertEquals(12, FreightStatusModel.number(" 12 "));
        assertEquals(1200, FreightStatusModel.number("1.2e3"));
        assertEquals(16, FreightStatusModel.number("0x10"));
        assertEquals(5, FreightStatusModel.number("0b101"));
        assertEquals(8, FreightStatusModel.number("0o10"));
        assertEquals(0.5, FreightStatusModel.number(".5"));
        assertEquals(5, FreightStatusModel.number("5."));
        assertEquals(-3, FreightStatusModel.number("-3"));
        assertTrue(Double.isNaN(FreightStatusModel.number("12 boxes")));
        assertTrue(Double.isNaN(FreightStatusModel.number("1,5")));
        assertTrue(Double.isNaN(FreightStatusModel.number("NaN")));
        assertTrue(Double.isNaN(FreightStatusModel.number("12d")));
        assertTrue(Double.isInfinite(FreightStatusModel.number("Infinity")));
    }

    @Test
    void aPackedQuantityIsAWholeNumberThatDiffers() {
        assertEquals(8L, FreightStatusModel.packedEdit("8", 0));
        assertEquals(8L, FreightStatusModel.packedEdit(" 8.0 ", 0));
        assertEquals(-1L, FreightStatusModel.packedEdit("-1", 0));
        assertNull(FreightStatusModel.packedEdit("", 4));
        assertNull(FreightStatusModel.packedEdit("  ", 4));
        assertNull(FreightStatusModel.packedEdit("2.5", 4));
        assertNull(FreightStatusModel.packedEdit("four", 4));
        assertNull(FreightStatusModel.packedEdit("4", 4));
        assertNull(FreightStatusModel.packedEdit("Infinity", 4));
    }

    @Test
    void words() {
        assertEquals("24 on pallets: the packed quantity cannot be lower", FreightStatusModel.packedTip(24));
        assertNull(FreightStatusModel.packedTip(0));
        assertEquals("Showing the first 400 of 10,000 rows. Search or filter to narrow the list; the buttons act on every selected row.",
                FreightStatusModel.cutText(10000));
        assertEquals(400, FreightStatusModel.MAX_ROWS);
    }

    @Test
    void shareOfBoxesPacked() {
        assertEquals(0.75, FreightStatusModel.packedShare(Docs.of("boxes", 80.0, "packed", 60.0)));
        assertNull(FreightStatusModel.packedShare(Docs.of("boxes", 0.0, "packed", 0.0)));
        assertNull(FreightStatusModel.packedShare(null));
    }
}
