package com.warehousecube.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.core.Planner;
import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The small pieces of the reports against the recorded reference: units, percentages, pictures, barcodes. */
class ExportsFunctionsTest {
    private static final Map<String, Object> REF = ExportsFixture.loadMap("functions.json");

    @Test
    void constants() {
        Map<String, Object> c = Py.map(REF.get("constants"));
        Golden.assertSame(c.get("CM_PER"), Exports.CM_PER, 0.0);
        Golden.assertSame(c.get("KG_PER"), Exports.KG_PER, 0.0);
        Map<String, Object> decimals = Py.map(c.get("LEN_DECIMALS"));
        assertEquals(new ArrayList<>(decimals.keySet()), new ArrayList<>(Exports.LEN_DECIMALS.keySet()));
        decimals.forEach((k, v) -> assertEquals(((Number) v).intValue(), Exports.LEN_DECIMALS.get(k)));
        assertEquals(c.get("DISCLAIMER"), Exports.DISCLAIMER);
        assertEquals(c.get("PALLET_DISCLAIMER"), Exports.PALLET_DISCLAIMER);
        Golden.assertSame(c.get("TURN"), Exports.TURN, 0.0);
        assertEquals(c.get("STEP_HEADER"), Exports.STEP_HEADER);
        assertEquals(c.get("LOAD_HEADER"), Exports.LOAD_HEADER);
        assertEquals(c.get("version"), Exports.VERSION);
    }

    @Test
    void unitsAndTheirTexts() {
        int checked = 0;
        for (Object o : Py.list(REF.get("units"))) {
            Map<String, Object> ref = Py.map(o);
            Exports.Units u = new Exports.Units(ref.get("units") == null ? null : Py.map(ref.get("units")));
            String what = String.valueOf(ref.get("units"));
            assertEquals(ref.get("length"), u.length, what);
            assertEquals(ref.get("weight"), u.weight, what);
            assertEquals(ref.get("imperial"), u.imperial, what);
            assertEquals(ref.get("vol_unit"), u.volUnit(), what);
            for (Object r : Py.list(ref.get("len"))) {
                List<Object> row = Py.list(r);
                Golden.assertSame(row.get(1), u.len(row.get(0)), 0.0);
                assertEquals(row.get(2), u.lenText(row.get(0)), what + " " + row.get(0));
                checked++;
            }
            for (Object r : Py.list(ref.get("wt"))) {
                List<Object> row = Py.list(r);
                Golden.assertSame(row.get(1), u.wt(row.get(0)), 0.0);
                assertEquals(row.get(2), u.wtText(row.get(0)), what + " " + row.get(0));
                checked++;
            }
            for (Object r : Py.list(ref.get("vol"))) {
                List<Object> row = Py.list(r);
                Golden.assertSame(row.get(1), u.vol(row.get(0)), 0.0);
                assertEquals(row.get(2), u.volText(row.get(0)), what + " " + row.get(0));
                checked++;
            }
            for (Object r : Py.list(ref.get("dims"))) {
                List<Object> row = Py.list(r);
                assertEquals(row.get(3), u.dims(row.get(0), row.get(1), row.get(2)), what);
                checked++;
            }
        }
        assertTrue(checked > 900, "cases: " + checked);
    }

    @Test
    void percentages() {
        for (Object r : Py.list(REF.get("pct"))) {
            List<Object> row = Py.list(r);
            assertEquals(row.get(1), Exports.pct(row.get(0)), String.valueOf(row.get(0)));
        }
    }

    @Test
    void pictureData() {
        for (Object r : Py.list(REF.get("images"))) {
            List<Object> row = Py.list(r);
            byte[] raw = Exports.imageBytes(row.get(0));
            if (row.get(1) == null) {
                assertNull(raw, String.valueOf(row.get(0)));
            } else {
                assertArrayEquals(Base64.getDecoder().decode((String) row.get(1)), raw, String.valueOf(row.get(0)));
            }
        }
    }

    @Test
    void barcodes() {
        int withBars = 0;
        for (Object r : Py.list(REF.get("codes"))) {
            Map<String, Object> row = Py.map(r);
            Object text = row.get("text");
            assertEquals(row.get("svg"), Exports.code39Svg(text), "barcode of " + text);
            String value = Exports.code39Value(text);
            if (row.containsKey("bars")) {
                assertEquals(row.get("encoded"), "*" + value + "*", "characters of " + text);
                assertEquals(row.get("bars"), Exports.code39Bars(value), "bars of " + text);
                withBars++;
            } else {
                assertNull(Exports.code39Bars(value), "bars of " + text);
            }
        }
        assertTrue(withBars > 500, "barcodes: " + withBars);
        Map<String, Object> patterns = Py.map(Py.map(REF.get("code39")).get("patterns"));
        assertEquals(patterns.size(), Exports.CODE39.size());
        patterns.forEach((k, v) -> assertEquals(v, Exports.CODE39.get(k.charAt(0)), k));
    }

    @Test
    void kindsAndReasons() {
        for (Object r : Py.list(REF.get("kinds"))) {
            List<Object> row = Py.list(r);
            assertEquals(row.get(1), Exports.kindText(Py.map(row.get(0))), String.valueOf(row.get(0)));
        }
        for (Object r : Py.list(REF.get("reasons"))) {
            List<Object> row = Py.list(r);
            Golden.assertSame(row.get(1), Exports.reason(Py.map(row.get(0))), 0.0);
        }
        assertTrue(Planner.UNPLACED_REASONS.size() > 0);
    }

    private static ExportsPdf.Look look(String name) {
        return switch (name) {
            case "small" -> ExportsPdf.SMALL;
            case "body" -> ExportsPdf.BODY;
            case "h1" -> ExportsPdf.H1;
            case "h2" -> ExportsPdf.H2;
            default -> new ExportsPdf.Look(ExportsPdf.BOLD, 7.5, 9, 6, 0, "1 1 1");
        };
    }

    /** Lines of the PDF report: the same words on every line, the same spare width, the same height. */
    @Test
    void linesOfParagraphs() {
        Map<String, Object> ref = ExportsFixture.loadMap("paragraphs.json.gz");
        for (Object r : Py.list(ref.get("widths"))) {
            List<Object> row = Py.list(r);
            int font = "Helvetica".equals(row.get(1)) ? ExportsPdf.HELVETICA : ExportsPdf.BOLD;
            assertEquals(((Number) row.get(3)).doubleValue(),
                    ExportsPdf.stringWidth((String) row.get(0), font, ((Number) row.get(2)).doubleValue()), 0.0,
                    "width of " + row.get(0));
        }
        int checked = 0;
        for (Object r : Py.list(ref.get("paragraphs"))) {
            Map<String, Object> p = Py.map(r);
            ExportsPdf.Look look = look((String) p.get("look"));
            double width = ((Number) p.get("width")).doubleValue();
            String what = p.get("look") + " " + width + " [" + p.get("text") + "]";
            List<ExportsPdf.Line> lines = ExportsPdf.breakLines((String) p.get("text"), look, width);
            List<Object> expected = Py.list(p.get("lines"));
            List<String> texts = new ArrayList<>();
            lines.forEach(l -> texts.add(l.text()));
            List<Object> expectedTexts = new ArrayList<>();
            expected.forEach(l -> expectedTexts.add(Py.list(l).get(1)));
            assertEquals(expectedTexts, texts, what);
            for (int i = 0; i < lines.size(); i++) {
                assertEquals(((Number) Py.list(expected.get(i)).get(0)).doubleValue(), lines.get(i).extra(), 0.0, what + " line " + i);
            }
            assertEquals(((Number) p.get("height")).doubleValue(), lines.size() * look.leading(), 0.0, what);
            checked++;
        }
        assertTrue(checked > 2000, "paragraphs: " + checked);
    }
}
