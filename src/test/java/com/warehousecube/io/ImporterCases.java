package com.warehousecube.io;

import com.warehousecube.io.Importer.ImportFailure;
import com.warehousecube.io.Importer.Table;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What the reference tests of the importer share: input files and the shape of recorded results. */
final class ImporterCases {
    private ImporterCases() {
    }

    static final String BASE = "io/importer/";

    static byte[] file(String name) {
        try (InputStream in = ImporterCases.class.getResourceAsStream("/golden/" + BASE + "files/" + name)) {
            if (in == null) {
                throw new IllegalStateException("No input file " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The bytes of a case: a stored file, or data that is made here because it is too large to store. */
    static byte[] data(Map<String, Object> c) {
        if (c.get("file") != null) {
            return file((String) c.get("file"));
        }
        Map<String, Object> g = Py.map(c.get("generate"));
        if (g.containsKey("zeros")) {
            return new byte[(int) (long) (Long) g.get("zeros")];
        }
        List<Object> r = Py.list(g.get("repeat"));
        StringBuilder b = new StringBuilder((String) r.get(0));
        String line = (String) r.get(1);
        long n = (Long) r.get(2);
        for (long i = 0; i < n; i++) {
            b.append(line);
        }
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    static Map<String, Object> tables(Map<String, Table> sheets) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Table> e : sheets.entrySet()) {
            Table t = e.getValue();
            if (!t.ok()) {
                out.put(e.getKey(), Py.dict("failure", t.failure.getMessage()));
            } else {
                out.put(e.getKey(), Py.dict("columns", t.columns, "rows", t.rows, "numbers", t.numbers));
            }
        }
        return out;
    }

    /** Line identities are random: they are replaced by their position, also where pallets refer to them. */
    static Map<String, Object> tidy(List<Map<String, Object>> lines, List<Map<String, Object>> pallets,
            Map<String, Object> result) {
        Map<String, String> ids = new LinkedHashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            String id = (String) lines.get(i).get("id");
            if (!id.matches("f-[0-9a-f]{10}")) {
                throw new AssertionError("line id " + id);
            }
            ids.put(id, "L" + i);
        }
        if (ids.size() != lines.size()) {
            throw new AssertionError("line ids are not unique");
        }
        for (Map<String, Object> line : lines) {
            line.put("id", ids.get(line.get("id")));
        }
        for (Map<String, Object> pallet : pallets) {
            for (Map<String, Object> c : Py.maps(pallet.get("contents"))) {
                String to = ids.get(c.get("line_id"));
                if (to == null) {
                    throw new AssertionError("pallet refers to an unknown line " + c.get("line_id"));
                }
                c.put("line_id", to);
            }
        }
        return result;
    }

    static List<Map<String, Object>> copyRows(Object rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object r : Py.list(Py.deepCopy(rows))) {
            out.add(Py.map(r));
        }
        return out;
    }

    static boolean isFailure(Throwable e) {
        return e instanceof ImportFailure;
    }
}
