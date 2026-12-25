package com.warehousecube.engine;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Reading freight lists and writing plans as CSV, against reference results
 * (parity/make_engine_rest_golden.py): every column alias, separators and quoting as they are
 * guessed from the text, every message for a row that cannot be used, and the plan file byte for
 * byte.
 */
class CsvIoReferenceTest {

    private static final Map<String, Object> DATA = Golden.loadMap("engine/csvio.json");

    private static Map<String, Object> outcome(Supplier<List<ItemType>> read) {
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            out.put("items", RestCases.itemDocs(read.get()));
        } catch (CsvIo.CsvError e) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("message", e.getMessage());
            d.put("errors", e.errors);
            out.put("csv_error", d);
        } catch (CsvIo.FormatError e) {
            out.put("format_error", e.getMessage());
        }
        return out;
    }

    private static String textOf(Map<String, Object> c) {
        if (c.containsKey("text")) {
            return Py.s(c.get("text"));
        }
        StringBuilder b = new StringBuilder();
        for (Object piece : Py.list(c.get("pieces"))) {
            List<Object> p = Py.list(piece);
            b.append(Py.s(p.get(0)).repeat(((Number) p.get(1)).intValue()));
        }
        return b.toString();
    }

    @Test
    void readingText() {
        int n = RestCases.replay("csvio.json read", Py.list(DATA.get("read")), c -> {
            Map<String, Object> got = outcome(() -> CsvIo.readItemsText(textOf(c)));
            if (Py.map(c.get("expected")).containsKey("items_sha1")) {
                List<Object> items = Py.list(got.get("items"));
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("items_sha1", EngineCases.digest(items));
                d.put("count", (long) items.size());
                return d;
            }
            return got;
        });
        assertTrue(n >= 600, "cases: " + n);
    }

    @Test
    void readingFiles(@TempDir Path tmp) {
        int n = RestCases.replay("csvio.json files", Py.list(DATA.get("files")), c -> {
            Path path = tmp.resolve("items.csv");
            try {
                Files.write(path, Base64.getDecoder().decode(Py.s(c.get("bytes"))));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return outcome(() -> CsvIo.readItemsCsv(path.toString()));
        });
        assertTrue(n >= 8);
        assertThrows(UncheckedIOException.class, () -> CsvIo.readItemsCsv(tmp.resolve("no such file.csv").toString()));
    }

    @Test
    void numbers() {
        List<Object> rows = Py.list(DATA.get("parse_number"));
        assertTrue(rows.size() >= 70);
        List<String> wrong = new ArrayList<>();
        for (Object row : rows) {
            List<Object> r = Py.list(row);
            String text = Py.s(r.get(0));
            Object got;
            try {
                got = EngineCases.clean(CsvIo.parseNumber(text));
            } catch (NumberFormatException e) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("error", true);
                got = d;
            }
            try {
                Golden.assertSame(r.get(1), got, 0.0);
            } catch (AssertionError e) {
                wrong.add("'" + text + "': " + e.getMessage());
            }
        }
        assertTrue(wrong.isEmpty(), String.join("\n", wrong));
    }

    @Test
    void yesAndNo() {
        List<Object> rows = Py.list(DATA.get("parse_bool"));
        assertTrue(rows.size() >= 40);
        for (Object row : rows) {
            List<Object> r = Py.list(row);
            String text = Py.s(r.get(0));
            Object got;
            try {
                got = CsvIo.parseBool(text, Py.b(r.get(1)));
            } catch (IllegalArgumentException e) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("error", e.getMessage());
                got = d;
            }
            Golden.assertSame(r.get(2), got, 0.0);
        }
    }

    @Test
    void longFreightIsGuessedFromTheSize() {
        List<Object> rows = Py.list(DATA.get("guess_long"));
        assertTrue(rows.size() >= 13);
        for (Object row : rows) {
            List<Object> r = Py.list(row);
            assertEquals(r.get(3), CsvIo.guessLong(EngineCases.num(r.get(0)), EngineCases.num(r.get(1)),
                    EngineCases.num(r.get(2))), r.toString());
        }
    }

    @Test
    void columnNamesAndWords() {
        Map<String, Object> aliases = new LinkedHashMap<>();
        CsvIo.ALIASES.forEach((k, v) -> aliases.put(k, new ArrayList<Object>(v)));
        Golden.assertSame(DATA.get("aliases"), aliases, 0.0);
        assertEquals(DATA.get("true_words"), new ArrayList<>(new TreeSet<>(CsvIo.TRUE_WORDS)));
        assertEquals(DATA.get("false_words"), new ArrayList<>(new TreeSet<>(CsvIo.FALSE_WORDS)));
        assertEquals(DATA.get("plan_columns"), CsvIo.PLAN_COLUMNS);
    }

    @Test
    void writingAPlan(@TempDir Path tmp) throws Exception {
        List<Object> cases = Py.list(DATA.get("write"));
        assertTrue(cases.size() >= 12);
        for (Object o : cases) {
            Map<String, Object> c = Py.map(o);
            String name = Py.s(c.get("name"));
            Truck truck = EngineCases.truck(Py.map(c.get("truck")));
            List<ItemType> items = EngineCases.items(c.get("items"));
            PackOptions opts = RestCases.options(Py.map(c.get("options")));
            PackResult res = Optimizer.assess(truck, EngineCases.placements(c.get("placements"), items), opts,
                    RestCases.unplaced(c.get("unplaced"), items), "");
            List<Object> rows = new ArrayList<>();
            for (List<Object> row : CsvIo.planRows(res)) {
                rows.add(row);
            }
            try {
                Golden.assertSame(c.get("rows"), EngineCases.clean(rows), 0.0);
            } catch (AssertionError e) {
                throw new AssertionError(name + ": " + e.getMessage());
            }
            assertEquals(c.get("expected"), CsvIo.planText(res), name);
            Path path = tmp.resolve("plan.csv");
            CsvIo.writePlanCsv(res, path.toString());
            byte[] raw = Files.readAllBytes(path);
            assertArrayEquals(Py.s(c.get("expected")).getBytes(StandardCharsets.UTF_8), raw, name);
            StringBuilder hex = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-1").digest(raw)) {
                hex.append(String.format("%02x", x));
            }
            assertEquals(c.get("sha1_of_bytes"), hex.toString(), name);
        }
    }
}
