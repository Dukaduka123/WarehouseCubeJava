package com.warehousecube.ui.freight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.freight.FreightRows.Sort;
import com.warehousecube.ui.lib.Docs;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FreightRowsTest {
    private static final List<Map<String, Object>> LINES = List.of(
            Docs.of("id", "a", "sku", "PAL-A", "name", "Pallet of cans", "quantity", 10.0, "weight_kg", 408.0, "stackable", true, "fragile", false,
                    "floor_only", false, "destination", "Columbus", "order_number", "SO-1", "category", "food"),
            Docs.of("id", "b", "sku", "BOX-S", "name", "Small carton", "quantity", 80.0, "weight_kg", null, "stackable", true, "fragile", true,
                    "floor_only", false, "destination", "Dayton", "order_number", "SO-2", "category", "general"),
            Docs.of("id", "c", "sku", "DRUM", "name", "Cleaning chemical", "quantity", 4.0, "weight_kg", 190.0, "stackable", false, "fragile", false,
                    "floor_only", true, "destination", "Columbus", "order_number", "SO-10", "category", "chemicals"));

    private static final List<Map<String, Object>> PROBLEMS = List.of(
            Docs.of("line_id", "b", "severity", "warning", "field", "weight", "message", "The weight is not known."),
            Docs.of("line_id", "c", "severity", "error", "field", "length_cm", "message", "Length is missing."),
            Docs.of("line_id", "c", "severity", "warning", "field", null, "message", "Check the rotation."));

    private static List<String> ids(String query, String filter, Sort sort) {
        return FreightRows.rows(LINES, query, filter, sort, FreightRows.byLine(PROBLEMS), Locale.US).stream().map(l -> Docs.str(l, "id")).toList();
    }

    @Test
    void aHeaderSortsAscendingThenDescendingThenNotAtAll() {
        Sort up = FreightRows.toggle(null, "quantity");
        assertEquals(new Sort("quantity", 1), up);
        Sort down = FreightRows.toggle(up, "quantity");
        assertEquals(new Sort("quantity", -1), down);
        assertNull(FreightRows.toggle(down, "quantity"));
        assertEquals(new Sort("sku", 1), FreightRows.toggle(down, "sku"));
    }

    @Test
    void searchesSeveralFieldsWhateverTheCase() {
        assertEquals(List.of("c"), ids("drum", "all", null));
        assertEquals(List.of("c"), ids("  CHEMICAL ", "all", null));
        assertEquals(List.of("a", "c"), ids("columbus", "all", null));
        assertEquals(List.of("b"), ids("so-2", "all", null));
        assertEquals(List.of("a"), ids("food", "all", null));
        assertEquals(List.of(), ids("nothing", "all", null));
        assertEquals(List.of("a", "b", "c"), ids("", "all", null));
    }

    @Test
    void filters() {
        assertEquals(List.of("b", "c"), ids("", "attention", null));
        assertEquals(List.of("c"), ids("", "errors", null));
        assertEquals(List.of("b"), ids("", "no_weight", null));
        assertEquals(List.of("c"), ids("", "not_stackable", null));
        assertEquals(List.of("b"), ids("", "fragile", null));
        assertEquals(List.of("c"), ids("", "floor_only", null));
        assertEquals(List.of(), ids("drum", "fragile", null));
    }

    @Test
    void sortsNumbersTextsAndFlagsWithUnknownValuesLast() {
        assertEquals(List.of("c", "a", "b"), ids("", "all", new Sort("quantity", 1)));
        assertEquals(List.of("b", "a", "c"), ids("", "all", new Sort("quantity", -1)));
        assertEquals(List.of("c", "a", "b"), ids("", "all", new Sort("weight_kg", 1)));
        assertEquals(List.of("a", "c", "b"), ids("", "all", new Sort("weight_kg", -1)));
        assertEquals(List.of("a", "b", "c"), ids("", "all", new Sort("order_number", 1)));
        assertEquals(List.of("c", "b", "a"), ids("", "all", new Sort("order_number", -1)));
        assertEquals(List.of("c", "a", "b"), ids("", "all", new Sort("stackable", 1)));
        assertEquals(List.of("a", "c", "b"), ids("", "all", new Sort("destination", 1)));
    }

    @Test
    void findsTheProblemsOfARecordAndOfACell() {
        Map<String, List<Map<String, Object>>> by = FreightRows.byLine(PROBLEMS);
        assertEquals(2, by.size());
        assertFalse(FreightRows.hasError(by.get("b")));
        assertTrue(FreightRows.hasError(by.get("c")));
        assertFalse(FreightRows.hasError(null));
        assertEquals("The weight is not known.", FreightRows.fieldProblem(by.get("b"), "weight_kg").get("message"));
        assertNull(FreightRows.fieldProblem(by.get("b"), "width_cm"));
        assertEquals("Length is missing.", FreightRows.fieldProblem(by.get("c"), "length_cm").get("message"));
        assertNull(FreightRows.fieldProblem(null, "sku"));
        assertEquals("Length is missing.\nCheck the rotation.", FreightRows.messages(by.get("c")));
        assertEquals("", FreightRows.messages(null));
    }

    @Test
    void words() {
        assertEquals(" Sizes in in, weights in lb. Click a cell to change it.", FreightRows.unitsNote("in", "lb"));
        assertEquals("1 record needs attention", FreightRows.attentionText(1));
        assertEquals("3 records need attention", FreightRows.attentionText(3));
        assertEquals("", FreightRows.shownText(340, 340));
        assertEquals("12 of 10,000 shown", FreightRows.shownText(12, 10000));
        assertEquals("6 records will be removed from this project.", FreightRows.clearQuestion(6, false));
        assertEquals("1 record will be removed from this project. The plan will be outdated.", FreightRows.clearQuestion(1, true));
        assertEquals("Remove PAL-A", FreightRows.removeLabel(LINES.get(0)));
        assertEquals("Remove Drum", FreightRows.removeLabel(Docs.of("sku", "", "name", "Drum")));
        assertEquals("Remove this record", FreightRows.removeLabel(Docs.of("sku", "", "name", "")));
        assertEquals("Qty. Click to sort", FreightRows.sortLabel(FreightColumns.column("quantity"), null));
        assertEquals("Qty, sorted ascending. Click to sort", FreightRows.sortLabel(FreightColumns.column("quantity"), new Sort("quantity", 1)));
        assertEquals("Qty, sorted descending. Click to sort", FreightRows.sortLabel(FreightColumns.column("quantity"), new Sort("quantity", -1)));
        assertEquals("Qty. Click to sort", FreightRows.sortLabel(FreightColumns.column("quantity"), new Sort("sku", 1)));
    }

    @Test
    void summaryCountsRecordsUnitsVolumeAndWeight() {
        List<Map<String, Object>> lines = List.of(
                Docs.of("quantity", 2.0, "length_cm", 100.0, "width_cm", 100.0, "height_cm", 100.0, "weight_kg", 10.0),
                Docs.of("quantity", 1.0, "length_cm", 100.0, "width_cm", 100.0, "height_cm", 100.0, "weight_kg", null));
        assertEquals("2 records · 3 units · 3 m³ · known weight 20 kg · 1 record without weight", FreightRows.summary(lines, "m", "kg"));
        assertTrue(FreightRows.summary(lines.subList(1, 2), "m", "kg").contains("known weight unknown"));
    }
}
