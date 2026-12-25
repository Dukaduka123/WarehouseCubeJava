package com.warehousecube.ui.freight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.freight.ImportModel.Choices;
import com.warehousecube.ui.freight.ImportModel.Status;
import com.warehousecube.ui.lib.Docs;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ImportModelTest {
    private static final List<Map<String, Object>> FIELDS = List.of(
            Docs.of("key", "sku", "label", "SKU / item ID", "group", "Identity", "required", false),
            Docs.of("key", "length", "label", "Length", "group", "Size and weight", "required", true),
            Docs.of("key", "weight", "label", "Weight per unit", "group", "Size and weight", "required", false));

    private static Map<String, Object> preview(Object lengthUnit, Object weightUnit, List<Object> needs, List<Object> missing, long valid, long invalid) {
        return Docs.of("token", "t1", "length_unit", lengthUnit, "weight_unit", weightUnit, "needs", needs, "missing_required", missing,
                "mapping", Docs.of("sku", "Item", "length", "Length", "weight", "Weight"),
                "summary", Docs.of("valid", (double) valid, "invalid", (double) invalid, "records", (double) (valid + invalid)));
    }

    private static Status status(Map<String, Object> preview, int existing, Boolean append, boolean skip) {
        return ImportModel.status(preview, FIELDS, existing, append, skip, false, false);
    }

    @Test
    void namesTheUnits() {
        assertEquals("Inches (in)", ImportModel.unitName("in"));
        assertEquals("Kilograms (kg)", ImportModel.unitName("kg"));
        assertEquals("furlong", ImportModel.unitName("furlong"));
    }

    @Test
    void sendsOnlyWhatWasChosen() {
        Choices c = new Choices();
        assertEquals(Docs.of("token", "t1"), ImportModel.options("t1", c));
        c.lengthUnit = "in";
        c.weightUnit = "lb";
        ImportModel.override(c, 6, "length", "20");
        ImportModel.override(c, 6, "width", "21");
        ImportModel.override(c, 9, "length", "5");
        Map<String, Object> sent = ImportModel.options("t1", c);
        assertEquals("in", sent.get("length_unit"));
        assertEquals("lb", sent.get("weight_unit"));
        assertEquals(Docs.of("6", Docs.of("length", "20", "width", "21"), "9", Docs.of("length", "5")), sent.get("overrides"));
        assertFalse(sent.containsKey("sheet"));
        assertFalse(sent.containsKey("mapping"));
    }

    @Test
    void aColumnChoiceKeepsTheSuggestedColumnsOfTheOtherFields() {
        Choices c = new Choices();
        Map<String, Object> p = preview("in", "lb", new ArrayList<>(), new ArrayList<>(), 5, 0);
        ImportModel.chooseColumn(c, p, "sku", "Code");
        assertEquals("Code", c.mapping.get("sku"));
        assertEquals("Length", c.mapping.get("length"));
        ImportModel.chooseColumn(c, p, "weight", "");
        assertTrue(c.mapping.containsKey("weight"));
        assertNull(c.mapping.get("weight"));
        assertEquals("Code", c.mapping.get("sku"));
    }

    @Test
    void anotherSheetDropsColumnsAndCorrections() {
        Choices c = new Choices();
        c.lengthUnit = "in";
        ImportModel.chooseColumn(c, preview("in", "lb", new ArrayList<>(), new ArrayList<>(), 5, 0), "sku", "Code");
        ImportModel.override(c, 2, "length", "1");
        ImportModel.chooseSheet(c, "Second");
        assertEquals("Second", c.sheet);
        assertNull(c.mapping);
        assertTrue(c.overrides.isEmpty());
        assertEquals("in", c.lengthUnit);
    }

    @Test
    void unitsAreAskedForFirst() {
        Status s = status(preview(null, null, new ArrayList<>(List.of("length_unit", "weight_unit")), new ArrayList<>(), 0, 0), 0, null, false);
        assertTrue(s.needsLength());
        assertTrue(s.needsWeight());
        assertFalse(s.ready());
        assertFalse(s.canImport());
        assertEquals("Choose the unit of the size columns.", s.why());
        Status w = status(preview("in", null, new ArrayList<>(List.of("weight_unit")), new ArrayList<>(), 0, 0), 0, null, false);
        assertFalse(w.needsLength());
        assertEquals("Choose the unit of the weight column.", w.why());
    }

    @Test
    void missingColumnsAreNamedByTheirLabels() {
        Status s = status(preview("in", "lb", new ArrayList<>(List.of("mapping")), new ArrayList<>(List.of("length", "height")), 0, 0), 0, null, false);
        assertTrue(s.needMapping());
        assertEquals("Choose a column for: Length, height.", s.why());
        Status none = status(preview("in", "lb", new ArrayList<>(List.of("mapping")), new ArrayList<>(), 0, 0), 0, null, false);
        assertEquals("Choose a column for: the required fields.", none.why());
    }

    @Test
    void rowsWithErrorsBlockTheImportUntilTheyAreSkipped() {
        Map<String, Object> p = preview("in", "lb", new ArrayList<>(), new ArrayList<>(), 5, 1);
        Status s = status(p, 0, null, false);
        assertTrue(s.ready());
        assertFalse(s.canImport());
        assertEquals("1 row has errors: correct it below, or import the valid rows only.", s.why());
        assertEquals("Import 6 records", ImportModel.commitText(p, s, false));
        Status skipping = status(p, 0, null, true);
        assertTrue(skipping.canImport());
        assertNull(skipping.why());
        assertEquals("Import 5 records", ImportModel.commitText(p, skipping, true));
        Map<String, Object> three = preview("in", "lb", new ArrayList<>(), new ArrayList<>(), 5, 3);
        assertEquals("3 rows have errors: correct them below, or import the valid rows only.", status(three, 0, null, false).why());
        assertEquals("Import valid rows only (5 of 8)", ImportModel.skipText(Docs.map(three, "summary")));
    }

    @Test
    void existingFreightNeedsAnAnswer() {
        Map<String, Object> p = preview("in", "lb", new ArrayList<>(), new ArrayList<>(), 5, 0);
        Status s = status(p, 6, null, false);
        assertTrue(s.mustChooseAppend());
        assertFalse(s.canImport());
        assertEquals("Choose whether to replace the current freight or add to it.", s.why());
        assertTrue(status(p, 6, true, false).canImport());
        assertTrue(status(p, 6, false, false).canImport());
        assertTrue(status(p, 0, null, false).canImport());
        assertEquals("Current freight (6 records):", ImportModel.existingText(6));
        assertEquals("Current freight (1 record):", ImportModel.existingText(1));
    }

    @Test
    void nothingIsImportedWhileReadingOrWithoutValidRows() {
        Map<String, Object> p = preview("in", "lb", new ArrayList<>(), new ArrayList<>(), 5, 0);
        assertFalse(ImportModel.status(p, FIELDS, 0, null, false, true, false).canImport());
        assertFalse(ImportModel.status(p, FIELDS, 0, null, false, false, true).canImport());
        Map<String, Object> empty = preview("in", "lb", new ArrayList<>(), new ArrayList<>(), 0, 0);
        Status s = status(empty, 0, null, false);
        assertEquals("No row can be imported yet.", s.why());
        assertEquals("Import", ImportModel.commitText(empty, s, false));
        Map<String, Object> waiting = preview(null, null, new ArrayList<>(List.of("length_unit")), new ArrayList<>(), 0, 0);
        assertEquals("Import", ImportModel.commitText(waiting, status(waiting, 0, null, false), false));
    }

    @Test
    void groupsFieldsInTheOrderGiven() {
        List<ImportModel.Group> groups = ImportModel.groups(FIELDS);
        assertEquals(List.of("Identity", "Size and weight"), groups.stream().map(ImportModel.Group::name).toList());
        assertEquals(2, groups.get(1).fields().size());
    }

    @Test
    void rowsAndTheirCells() {
        Map<String, Object> ok = Docs.of("row", 2.0, "status", "ok", "raw", Docs.of("length", "48"), "errors", new ArrayList<>(), "warnings", new ArrayList<>());
        Map<String, Object> warn = Docs.of("row", 4.0, "status", "warning", "raw", Docs.of("length", "16"), "errors", new ArrayList<>(),
                "warnings", new ArrayList<>(List.of(Docs.of("field", "weight", "message", "No weight."))));
        Map<String, Object> bad = Docs.of("row", 6.0, "status", "error", "raw", Docs.of("length", "abc"),
                "errors", new ArrayList<>(List.of(Docs.of("field", "length", "message", "First.", "value", "abc"), Docs.of("field", "length", "message", "Last."))),
                "warnings", new ArrayList<>(List.of(Docs.of("field", "weight", "message", "No weight."))));
        Map<String, Object> p = Docs.of("rows", new ArrayList<>(List.of(ok, warn, bad)), "needs", new ArrayList<>(), "missing_required", new ArrayList<>());
        assertEquals(3, ImportModel.rows(p, false).size());
        assertEquals(List.of(warn, bad), ImportModel.rows(p, true));
        assertEquals("Last.", ImportModel.errorOf(bad, "length").get("message"));
        assertNull(ImportModel.errorOf(bad, "width"));
        assertNull(ImportModel.errorOf(ok, "length"));
        assertEquals("abc", ImportModel.raw(bad, "length"));
        assertEquals("", ImportModel.raw(bad, "width"));
        assertEquals(List.of("First.", "Last.", "No weight."), ImportModel.notes(bad));
        assertEquals("Error", ImportModel.statusWord("error"));
        assertEquals("Waiting", ImportModel.statusWord("pending"));
        assertEquals("Check", ImportModel.statusWord("warning"));
        assertEquals("OK", ImportModel.statusWord("ok"));
    }

    @Test
    void saysWhyThePreviewIsEmpty() {
        Map<String, Object> waiting = Docs.of("needs", new ArrayList<>(List.of("length_unit")), "missing_required", new ArrayList<>());
        Map<String, Object> ready = Docs.of("needs", new ArrayList<>(), "missing_required", new ArrayList<>());
        assertEquals("The rows appear here once the units and the required columns are chosen.", ImportModel.emptyText(waiting, false));
        assertEquals("No row has a problem.", ImportModel.emptyText(ready, true));
        assertEquals("The file has no data rows.", ImportModel.emptyText(ready, false));
    }

    @Test
    void previewColumnsAreAtLeastTheirMinimumWide() {
        assertEquals((10 * 5.5 + 22) * 16, ImportModel.minWidth(10));
        var tracks = ImportModel.tracks(List.of(Docs.of("key", "name"), Docs.of("key", "quantity")));
        assertEquals(5, tracks.size());
        assertEquals(56, tracks.get(0).min());
        assertEquals(72, tracks.get(1).min());
        assertEquals(112, tracks.get(2).min());
        assertEquals(1.6, tracks.get(2).weight());
        assertEquals(72, tracks.get(3).min());
        assertEquals(192, tracks.get(4).min());
    }

    @Test
    void fileIssuesAreThoseWithoutARowAndAtMostThree() {
        Map<String, Object> p = Docs.of("issues", new ArrayList<>(List.of(Docs.of("row", 3.0, "message", "row"), Docs.of("row", null, "message", "a"),
                Docs.of("row", null, "message", "b"), Docs.of("row", null, "message", "c"), Docs.of("row", null, "message", "d"))));
        assertEquals(List.of("a", "b", "c"), ImportModel.fileIssues(p));
    }

    @Test
    void afterTheImport() {
        assertNull(ImportModel.skippedText(null));
        assertNull(ImportModel.skippedText(List.of()));
        assertEquals("2 rows with errors left out: 3, 9", ImportModel.skippedText(List.of(3.0, 9.0)));
        List<Object> many = new ArrayList<>();
        for (int i = 1; i <= 14; i++) {
            many.add((double) i);
        }
        assertEquals("14 rows with errors left out: 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12…", ImportModel.skippedText(many));
        List<Map<String, Object>> imported = List.of(Docs.of("quantity", 160.0), Docs.of("quantity", 5.0));
        assertEquals("2 records imported (165 units)", ImportModel.importedText(imported));
        assertEquals("1 record imported (1 unit)", ImportModel.importedText(List.of(Docs.of("quantity", 1.0))));
        List<Map<String, Object>> current = List.of(Docs.of("quantity", 1.0));
        assertEquals(3, ImportModel.merged(true, current, imported).size());
        assertEquals(imported, ImportModel.merged(false, current, imported));
        assertEquals(imported, ImportModel.merged(null, current, imported));
        assertEquals(imported, ImportModel.merged(true, List.of(), imported));
        assertEquals("update", ImportModel.mode(true, 3));
        assertEquals("replace", ImportModel.mode(true, 0));
        assertEquals("replace", ImportModel.mode(false, 3));
        assertEquals("replace", ImportModel.mode(null, 3));
    }

    @Test
    void packingAndPalletDataGoThroughTheBackend() {
        Map<String, Object> plain = Docs.of("lines", new ArrayList<>(List.of(Docs.of("quantity", 4.0, "qty_packed", 0.0))), "pallets", new ArrayList<>());
        Map<String, Object> packed = Docs.of("lines", new ArrayList<>(List.of(Docs.of("quantity", 4.0, "qty_packed", 2.0))), "pallets", new ArrayList<>());
        Map<String, Object> labelled = Docs.of("lines", new ArrayList<>(), "pallets", new ArrayList<>(List.of(Docs.of("label", "PLT-1"))));
        Map<String, Object> empty = Docs.of("pallets", new ArrayList<>());
        assertFalse(ImportModel.isWarehouse(plain, empty));
        assertTrue(ImportModel.isWarehouse(packed, empty));
        assertTrue(ImportModel.isWarehouse(labelled, empty));
        assertTrue(ImportModel.isWarehouse(plain, Docs.of("pallets", new ArrayList<>(List.of(Docs.of("label", "PLT-1"))))));
    }
}
