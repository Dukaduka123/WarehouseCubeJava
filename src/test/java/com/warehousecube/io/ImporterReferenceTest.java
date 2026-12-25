package com.warehousecube.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.warehousecube.engine.CsvIo;
import com.warehousecube.io.Importer.Import;
import com.warehousecube.io.Importer.ImportFailure;
import com.warehousecube.testing.Golden;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Replays the recorded imports (parity/make_io_importer_golden.py): every file is opened, the
 * recorded choices are applied, and each preview, import and error is compared in full with the
 * reference, without tolerance. Only the session token and the time of import differ between
 * runs; line identities are compared by position.
 */
class ImporterReferenceTest {
    private static final String[] GROUPS = {"original_tests", "examples", "units", "headers", "cells", "structure",
        "xls", "csv", "validation", "pallets", "apply", "limits"};

    @TestFactory
    Stream<DynamicTest> cases() {
        List<DynamicTest> tests = new ArrayList<>();
        for (String group : GROUPS) {
            for (Map<String, Object> c : Py.maps(Golden.loadMap(ImporterCases.BASE + group + ".json").get("cases"))) {
                tests.add(DynamicTest.dynamicTest(group + "/" + c.get("name"), () -> run(c)));
            }
        }
        assertTrue(tests.size() > 150, "reference cases are missing");
        return tests.stream();
    }

    private static String sha1(String text) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-1").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder b = new StringBuilder();
        for (byte x : d) {
            b.append(String.format("%02x", x));
        }
        return b.toString();
    }

    private static void run(Map<String, Object> c) throws Exception {
        String filename = (String) c.get("filename");
        byte[] data = ImporterCases.data(c);
        List<Map<String, Object>> steps = Py.maps(c.get("steps"));
        List<Map<String, Object>> results = Py.maps(c.get("results"));
        assertEquals(steps.size(), results.size());
        Import imp = null;
        for (int i = 0; i < steps.size(); i++) {
            Map<String, Object> step = steps.get(i);
            Map<String, Object> expected = results.get(i);
            String op = (String) step.get("op");
            String where = c.get("name") + " step " + i + " (" + op + ")";
            Object actual;
            try {
                switch (op) {
                    case "open": {
                        imp = new Import(filename, data);
                        actual = Py.dict("sheet", imp.sheet, "filename", imp.filename,
                                "tables", ImporterCases.tables(imp.sheets));
                        break;
                    }
                    case "open_brief": {
                        imp = new Import(filename, data);
                        actual = Py.dict("sheet", imp.sheet, "filename", imp.filename,
                                "rows", (long) imp.sheets.get(imp.sheet).rows.size());
                        break;
                    }
                    case "read":
                        actual = ImporterCases.tables(Importer.readFile(filename, data));
                        break;
                    case "apply": {
                        if (imp == null) {
                            assertTrue(expected.containsKey("skipped"), where);
                            continue;
                        }
                        imp.apply(Py.map(step.get("opts")));
                        Map<String, Object> overrides = new LinkedHashMap<>();
                        for (Map.Entry<Long, Map<String, String>> e : imp.overrides.entrySet()) {
                            overrides.put(String.valueOf(e.getKey()), e.getValue());
                        }
                        actual = Py.dict("sheet", imp.sheet, "length_unit", imp.lengthUnit, "weight_unit", imp.weightUnit,
                                "overrides", overrides);
                        break;
                    }
                    case "analyse":
                    case "public":
                    case "digest": {
                        if (imp == null) {
                            assertTrue(expected.containsKey("skipped"), where);
                            continue;
                        }
                        Map<String, Object> r = imp.analyse();
                        assertTrue(((String) r.get("token")).matches("imp-[0-9a-f]{12}"), where + " token " + r.get("token"));
                        assertEquals(imp.token, r.get("token"));
                        if (op.equals("public")) {
                            r = Importer.publicResult(r);
                        }
                        if (op.equals("digest")) {
                            r.put("token", "imp-x");
                            String text = Json.dumps(r);
                            actual = Py.dict("sha1", sha1(text), "length", (long) text.length(), "summary", r.get("summary"),
                                    "rows", (long) Py.list(r.get("rows")).size(), "rows_truncated", r.get("rows_truncated"),
                                    "issues", (long) Py.list(r.get("issues")).size(),
                                    "issues_truncated", r.get("issues_truncated"));
                        } else {
                            actual = r;
                        }
                        break;
                    }
                    case "commit": {
                        if (imp == null) {
                            assertTrue(expected.containsKey("skipped"), where);
                            continue;
                        }
                        Map<String, Object> r = imp.commit(Py.b(step.get("skip_invalid")));
                        String at = (String) Py.map(r.get("import_info")).get("imported_at");
                        assertTrue(at.matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\+00:00"), where + " imported_at " + at);
                        actual = ImporterCases.tidy(Py.maps(r.get("lines")), Py.maps(r.get("pallets")), r);
                        break;
                    }
                    default:
                        throw new IllegalStateException(op);
                }
            } catch (RuntimeException | StackOverflowError e) {
                Map<String, Object> error = Py.map(expected.get("error"));
                if (error == null) {
                    throw new AssertionError(where + ": the reference has a result, but this was thrown: " + e, e);
                }
                String type = (String) error.get("type");
                String message = (String) error.get("message");
                switch (type) {
                    case "ImportFailure":
                        assertTrue(e instanceof ImportFailure, where + ": expected a refusal with a reason, got " + e);
                        assertEquals(message, e.getMessage(), where);
                        break;
                    case "Error":
                        assertTrue(e instanceof CsvIo.FormatError, where + ": expected a table format error, got " + e);
                        assertEquals(message, e.getMessage(), where);
                        break;
                    case "ValueError":
                        assertTrue(e instanceof IllegalArgumentException && !(e instanceof ImportFailure),
                                where + ": expected a value error, got " + e);
                        assertEquals(message, e.getMessage(), where);
                        break;
                    case "OverflowError":
                        assertTrue(e instanceof ArithmeticException, where + ": expected an overflow, got " + e);
                        assertEquals(message, e.getMessage(), where);
                        break;
                    case "IndexError":
                        assertTrue(e instanceof IndexOutOfBoundsException, where + ": expected an index error, got " + e);
                        break;
                    default:
                        fail(where + ": the reference has an error of a kind this test does not know: " + type);
                }
                continue;
            }
            if (expected.containsKey("error")) {
                fail(where + ": expected " + expected.get("error") + " but got a result");
            }
            try {
                Golden.assertSame(expected.get("result"), actual, 0.0, "token", "imported_at");
            } catch (AssertionError e) {
                throw new AssertionError(where + ": " + e.getMessage());
            }
        }
    }
}
