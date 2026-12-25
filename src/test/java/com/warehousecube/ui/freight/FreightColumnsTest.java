package com.warehousecube.ui.freight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.warehousecube.ui.freight.FreightColumns.Column;
import com.warehousecube.ui.freight.FreightColumns.Edit;
import com.warehousecube.ui.freight.FreightColumns.Outcome;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.wh.Tracks;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FreightColumnsTest {
    private static Column col(String key) {
        return FreightColumns.column(key);
    }

    private static Edit edit(String key, String text, String stored) {
        return FreightColumns.edit(col(key), text, stored, "in", "lb");
    }

    @Test
    void hasEveryColumnInOrder() {
        assertEquals(List.of("sku", "name", "quantity", "length_cm", "width_cm", "height_cm", "weight_kg", "freight_type", "rotation", "stackable",
                "floor_only", "fragile", "max_stack", "max_load_kg", "priority", "delivery_stop", "destination", "order_number", "category"),
                FreightColumns.COLUMNS.stream().map(Column::key).toList());
        assertEquals(List.of("SKU", "Description", "Qty", "Length", "Width", "Height", "Weight", "Type", "Rotation", "Stackable", "Floor only", "Fragile",
                "Max stack", "Max load", "Priority", "Stop", "Destination", "Order", "Category"),
                FreightColumns.COLUMNS.stream().map(Column::label).toList());
    }

    @Test
    void tracksAreTheStatusIconTheColumnsAndTheRemoveButton() {
        List<Tracks.Track> tracks = FreightColumns.template();
        assertEquals(21, tracks.size());
        assertEquals(36, tracks.get(0).min());
        assertEquals(0, tracks.get(0).weight());
        assertEquals(8 * 16, tracks.get(1).min());
        assertEquals(4.5 * 16, tracks.get(3).min());
        assertEquals(40, tracks.get(20).min());
    }

    @Test
    void headersCarryTheUnits() {
        assertEquals("Length (in)", FreightColumns.headerText(col("length_cm"), "in", "lb"));
        assertEquals("Weight (kg)", FreightColumns.headerText(col("weight_kg"), "cm", "kg"));
        assertEquals("Max load (lb)", FreightColumns.headerText(col("max_load_kg"), "in", "lb"));
        assertEquals("Qty", FreightColumns.headerText(col("quantity"), "in", "lb"));
    }

    @Test
    void showsValuesInTheChosenUnits() {
        Map<String, Object> line = Docs.of("sku", "A", "quantity", 4.0, "length_cm", 60.96, "width_cm", 0.0, "weight_kg", null, "stackable", true,
                "max_load_kg", 45.359237);
        assertEquals("A", FreightColumns.show(line, col("sku"), "in", "lb"));
        assertEquals("4", FreightColumns.show(line, col("quantity"), "in", "lb"));
        assertEquals("24", FreightColumns.show(line, col("length_cm"), "in", "lb"));
        assertEquals("60.96", FreightColumns.show(line, col("length_cm"), "cm", "kg"));
        assertEquals("", FreightColumns.show(line, col("width_cm"), "in", "lb"));
        assertEquals("", FreightColumns.show(line, col("height_cm"), "in", "lb"));
        assertEquals("", FreightColumns.show(line, col("weight_kg"), "in", "lb"));
        assertEquals("100", FreightColumns.show(line, col("max_load_kg"), "in", "lb"));
        assertEquals("true", FreightColumns.show(line, col("stackable"), "in", "lb"));
    }

    @Test
    void anUnchangedCellStoresNothing() {
        assertEquals(Outcome.SAME, edit("quantity", " 4 ", "4").outcome());
        assertEquals(Outcome.SAME, edit("sku", "A-1", "A-1").outcome());
        assertEquals(Outcome.SAME, edit("weight_kg", "", "").outcome());
    }

    @Test
    void textIsStoredTrimmed() {
        Edit e = edit("sku", "  DRUM-2 ", "DRUM");
        assertEquals(Outcome.STORE, e.outcome());
        assertEquals("DRUM-2", e.value());
        assertEquals("", edit("name", "   ", "Drum").value());
    }

    @Test
    void sizesAreReadInTheShownUnitAndStoredInCentimetres() {
        Edit e = edit("length_cm", "30", "24");
        assertEquals(Outcome.STORE, e.outcome());
        assertEquals(76.2, (Double) e.value(), 1e-9);
        assertEquals(30.0, (Double) FreightColumns.edit(col("length_cm"), "30", "24", "cm", "kg").value(), 1e-9);
        assertEquals(Outcome.REFUSED, edit("length_cm", "0", "24").outcome());
        assertEquals(Outcome.REFUSED, edit("length_cm", "-3", "24").outcome());
        assertEquals(Outcome.REFUSED, edit("length_cm", "abc", "24").outcome());
        assertEquals(Outcome.RESTORE, edit("length_cm", "", "24").outcome());
    }

    @Test
    void aWeightIsStoredInKilogramsAndCanBeUnknown() {
        Edit e = edit("weight_kg", "100", "");
        assertEquals(Outcome.STORE, e.outcome());
        assertEquals(45.359237, (Double) e.value(), 1e-6);
        Edit none = edit("weight_kg", "", "100");
        assertEquals(Outcome.STORE, none.outcome());
        assertNull(none.value());
        assertEquals(Outcome.REFUSED, edit("weight_kg", "0", "100").outcome());
        assertEquals(Outcome.REFUSED, edit("weight_kg", "-1", "100").outcome());
        assertEquals(Outcome.STORE, edit("max_load_kg", "0", "100").outcome());
    }

    @Test
    void wholeNumberColumnsTakeWholeNumbersOnly() {
        Edit e = edit("quantity", "12", "4");
        assertEquals(Outcome.STORE, e.outcome());
        assertEquals(12L, e.value());
        assertEquals(Outcome.REFUSED, edit("quantity", "2.5", "4").outcome());
        assertEquals(Outcome.REFUSED, edit("quantity", "0", "4").outcome());
        assertEquals(Outcome.REFUSED, edit("quantity", "many", "4").outcome());
        assertEquals(Outcome.RESTORE, edit("quantity", "", "4").outcome());
        assertEquals(-2L, edit("priority", "-2", "0").value());
        assertEquals(Outcome.REFUSED, edit("max_stack", "0", "").outcome());
        assertNull(edit("max_stack", "", "3").value());
        assertEquals(Outcome.STORE, edit("delivery_stop", "", "2").outcome());
    }

    @Test
    void saysWhyAValueIsRefused() {
        assertEquals("Enter a weight above 0, or leave it empty when it is not known", FreightColumns.refusal(col("weight_kg")));
        assertEquals("Not a valid value", FreightColumns.refusal(col("quantity")));
    }

    @Test
    void offersTheFilters() {
        assertEquals(List.of("all", "attention", "errors", "no_weight", "not_stackable", "fragile", "floor_only"),
                FreightColumns.FILTERS.stream().map(FreightColumns.FilterOption::key).toList());
    }
}
