package com.warehousecube.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.warehousecube.io.Importer.Assembled;
import com.warehousecube.io.Importer.TemplateTable;
import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** The importer's tables and its single functions against the reference (functions.json). */
class ImporterFunctionsReferenceTest {
    private static final Map<String, Object> REF = Golden.loadMap(ImporterCases.BASE + "functions.json");

    @SuppressWarnings("unchecked")
    private static List<String> strings(Object v) {
        return (List<String>) v;
    }

    @Test
    void constants() {
        Map<String, Object> ours = new LinkedHashMap<>();
        ours.put("LENGTH_TO_CM", Importer.LENGTH_TO_CM);
        ours.put("WEIGHT_TO_KG", Importer.WEIGHT_TO_KG);
        ours.put("MAX_ROWS", Importer.MAX_ROWS);
        ours.put("MAX_ROWS_SHOWN", Importer.MAX_ROWS_SHOWN);
        ours.put("MAX_ISSUES", Importer.MAX_ISSUES);
        ours.put("MAX_FILE_BYTES", Importer.MAX_FILE_BYTES);
        ours.put("MAX_UNZIPPED", Importer.MAX_UNZIPPED);
        ours.put("FIELDS", Importer.FIELDS);
        ours.put("FIELD_KEYS", Importer.FIELD_KEYS);
        ours.put("LENGTH_FIELDS", Importer.LENGTH_FIELDS);
        ours.put("WEIGHT_FIELDS", Importer.WEIGHT_FIELDS);
        ours.put("ALIAS_TABLE", Importer.ALIAS_TABLE);
        ours.put("TYPE_WORDS", Importer.TYPE_WORDS);
        ours.put("ROTATION_WORDS", Importer.ROTATION_WORDS);
        ours.put("PACKED_WORDS", new ArrayList<>(new TreeSet<>(Importer.PACKED_WORDS)));
        ours.put("PACKING_WORDS", new ArrayList<>(new TreeSet<>(Importer.PACKING_WORDS)));
        ours.put("LENGTH_WORDS", Importer.LENGTH_WORDS);
        ours.put("WEIGHT_WORDS", Importer.WEIGHT_WORDS);
        ours.put("SIZE_LABELS", Importer.SIZE_LABELS);
        ours.put("SIZE_UNITS", Importer.SIZE_UNITS);
        ours.put("TEMPLATE_COLUMNS", Importer.TEMPLATE_COLUMNS);
        ours.put("EXAMPLE_ROWS", Importer.EXAMPLE_ROWS);
        Golden.assertSame(REF.get("constants"), ours, 0.0);
    }

    @Test
    void parseSize() {
        List<Object> ours = new ArrayList<>();
        for (Map<String, Object> c : Py.maps(REF.get("parse_size"))) {
            ours.add(Py.dict("text", c.get("text"), "result", Importer.parseSize((String) c.get("text"))));
        }
        Golden.assertSame(REF.get("parse_size"), ours, 0.0);
    }

    @Test
    void suggestMapping() {
        List<Object> ours = new ArrayList<>();
        for (Map<String, Object> c : Py.maps(REF.get("suggest_mapping"))) {
            List<String> columns = strings(c.get("columns"));
            Map<String, String> mapping = Importer.suggestMapping(columns);
            assertEquals(Importer.FIELD_KEYS, new ArrayList<>(mapping.keySet()));
            Map<String, Object> matched = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : mapping.entrySet()) {
                if (Py.truthy(e.getValue())) {
                    matched.put(e.getKey(), e.getValue());
                }
            }
            List<Object> norm = new ArrayList<>();
            List<Object> stripped = new ArrayList<>();
            for (String x : columns) {
                norm.add(Importer.norm(x));
                stripped.add(Importer.stripUnit(Importer.norm(x)));
            }
            ours.add(Py.dict("columns", columns, "matched", matched, "norm", norm, "strip_unit", stripped));
        }
        Golden.assertSame(REF.get("suggest_mapping"), ours, 0.0);
    }

    @Test
    void headerUnit() {
        List<Object> ours = new ArrayList<>();
        for (Map<String, Object> c : Py.maps(REF.get("header_unit"))) {
            String column = (String) c.get("column");
            ours.add(Py.dict("column", column, "length", Importer.headerUnit(column, Importer.LENGTH_WORDS),
                    "weight", Importer.headerUnit(column, Importer.WEIGHT_WORDS)));
        }
        Golden.assertSame(REF.get("header_unit"), ours, 0.0);
    }

    @Test
    void groupKeyAndCaseFolding() {
        List<Object> ours = new ArrayList<>();
        for (Map<String, Object> c : Py.maps(REF.get("group_key"))) {
            Map<String, Object> line = Py.map(c.get("line"));
            ours.add(Py.dict("line", line, "key", line.containsKey("order_line") ? Importer.groupKey(line)
                    : Importer.groupKey(line)));
        }
        Golden.assertSame(REF.get("group_key"), ours, 0.0);
        ours = new ArrayList<>();
        for (Map<String, Object> c : Py.maps(REF.get("casefold"))) {
            String text = (String) c.get("text");
            ours.add(Py.dict("text", text, "folded", ImporterText.casefold(text), "lower", ImporterText.lower(text)));
        }
        Golden.assertSame(REF.get("casefold"), ours, 0.0);
    }

    @Test
    void assemble() {
        for (Map<String, Object> c : Py.maps(REF.get("assemble"))) {
            Assembled done = Importer.assemble(ImporterCases.copyRows(c.get("rows")), Py.b(c.get("grouped")));
            Map<String, Object> ours = Py.dict("lines", done.lines(), "pallets", done.pallets(), "notes", done.notes());
            ImporterCases.tidy(done.lines(), done.pallets(), ours);
            try {
                Golden.assertSame(c.get("result"), ours, 0.0);
            } catch (AssertionError e) {
                throw new AssertionError(c.get("name") + ": " + e.getMessage());
            }
        }
    }

    @Test
    void templateTableAndCsv() {
        List<Object> ours = new ArrayList<>();
        for (Map<String, Object> c : Py.maps(REF.get("template_table"))) {
            TemplateTable t = Importer.templateTable((String) c.get("units"), Py.b(c.get("examples")));
            ours.add(Py.dict("units", c.get("units"), "examples", c.get("examples"), "header", t.header(),
                    "rows", t.rows()));
        }
        Golden.assertSame(REF.get("template_table"), ours, 0.0);
        Golden.assertSame(Py.map(Py.list(REF.get("template_table")).get(0)).get("rows"),
                Importer.templateTable("imperial").rows(), 0.0);
        for (Map<String, Object> c : Py.maps(REF.get("template_csv"))) {
            assertArrayEquals(Base64.getDecoder().decode((String) c.get("base64")),
                    Importer.templateCsv((String) c.get("units")), "template CSV, " + c.get("units"));
        }
    }
}
