package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.io.ReportDescriptions;
import com.warehousecube.io.Storage;
import com.warehousecube.testing.Golden;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * Replays a recorded session of the reference application against an {@link Api} and compares
 * every answer, every number exactly.
 *
 * <p>What differs from run to run is not compared literally: random identifiers are matched one
 * to one where they first appear (the same recorded identifier must stand for the same
 * identifier ever after), time stamps and run times are left out, and the session's work
 * folder is written {@code <WORK>} on both sides. In sessions whose freight gets random
 * identifiers from an import, fingerprints that cover those identifiers are matched the same
 * way; everywhere else they must be equal.
 *
 * <p>Where the reference answered with a fault it does not explain itself ("The request could
 * not be handled: ..." with the interpreter's own words, "Something went wrong inside the
 * application: ..."), the kind of answer must be the same; the words behind it are compared and,
 * where they differ, counted in {@link #wordings}, not failed.
 */
final class ApiReplay {
    static final String REQUEST = "The request could not be handled: ";
    static final String STOPPED = "The optimization stopped because of an internal error: ";
    static final String INTERNAL = "Something went wrong inside the application: ";
    /** Answers whose words behind a fault differ from the reference's: "session step method: expected | actual". */
    static final List<String> wordings = java.util.Collections.synchronizedList(new ArrayList<>());

    final Map<String, Object> doc;
    final Path work;
    final Api api;
    final Matching match;
    final Deque<Map<String, Object>> dialogAnswers = new ArrayDeque<>();
    final List<Map<String, Object>> dialogsAsked = new ArrayList<>();
    final List<String> failures = new ArrayList<>();
    int calls;

    static Map<String, Object> load(String name) {
        try (InputStream in = ApiReplay.class.getResourceAsStream("/golden/app/" + name + ".json.gz")) {
            if (in == null) {
                throw new IllegalStateException("no reference session " + name);
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            new GZIPInputStream(in).transferTo(bytes);
            return Py.map(Json.loads(bytes.toString(StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    ApiReplay(String name) {
        this(load(name));
    }

    ApiReplay(Map<String, Object> doc) {
        this.doc = doc;
        try {
            work = Files.createTempDirectory("wcreplay-").toRealPath();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Storage.useDataDir(work.resolve("data"));
        ReportDescriptions.fixClock();
        boolean desktop = Py.truthy(doc.get("desktop"));
        api = new Api(desktop, Py.truthy(doc.get("output")) ? work.resolve("out").toString() : null);
        if (desktop) {
            api.setWindow(new Desktop() {
                @Override
                public String saveDialog(String filename, List<String> types) {
                    return asked("SAVE", filename, types);
                }

                @Override
                public String openDialog(List<String> types) {
                    return asked("OPEN", "", types);
                }
            });
        }
        match = new Matching(Py.truthy(doc.get("random_ids")), work);
    }

    private String asked(String kind, String filename, List<String> types) {
        Map<String, Object> scripted = dialogAnswers.poll();
        Map<String, Object> seen = new LinkedHashMap<>();
        seen.put("kind", kind);
        seen.put("filename", filename);
        seen.put("types", new ArrayList<Object>(types));
        Object returns = scripted == null ? null : scripted.get("returns");
        seen.put("returns", returns);
        dialogsAsked.add(seen);
        return returns == null ? null : real((String) returns);
    }

    String real(String text) {
        return text.replace("<WORK>", work.toString());
    }

    /** Replay every step; fails with the list of what differs. */
    void run() {
        try {
            int n = 0;
            for (Map<String, Object> step : Py.maps(doc.get("steps"))) {
                n++;
                String where = doc.get("name") + " step " + n + " " + step.get("op") + " " + (step.containsKey("method") ? step.get("method") : "");
                try {
                    step(step, where);
                } catch (AssertionError | RuntimeException | IOException e) {
                    failures.add(where + ": " + brief(String.valueOf(e.getMessage() == null ? e : e.getMessage())));
                    if (failures.size() >= 40) {
                        break;
                    }
                }
            }
        } finally {
            api.shutdown();
            deleteWork();
        }
        if (!failures.isEmpty()) {
            throw new AssertionError(failures.size() + " step(s) of session " + doc.get("name") + " differ:\n" + String.join("\n", failures));
        }
    }

    private static String brief(String s) {
        return s.length() > 900 ? s.substring(0, 900) + "..." : s;
    }

    private void deleteWork() {
        try (Stream<Path> all = Files.walk(work)) {
            all.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            // a folder left behind in the temporary files does no harm
        }
    }

    private void step(Map<String, Object> step, String where) throws IOException {
        String op = (String) step.get("op");
        switch (op) {
            case "write" -> {
                Path file = Path.of(real((String) step.get("path")));
                Files.createDirectories(file.getParent());
                // identifiers inside a prepared file are this run's, as everywhere else
                String content = new String(Base64.getDecoder().decode((String) step.get("b64")), StandardCharsets.ISO_8859_1);
                Files.write(file, match.translate(content).getBytes(StandardCharsets.ISO_8859_1));
            }
            case "call" -> {
                dialogAnswers.clear();
                dialogsAsked.clear();
                if (step.containsKey("dialogs")) {
                    dialogAnswers.addAll(Py.maps(step.get("dialogs")));
                }
                String sent = step.containsKey("raw") ? (String) step.get("raw") : params(step.get("params"));
                Object answer = Json.loads(api.call((String) step.get("method"), sent));
                calls++;
                sameAnswer(step.get("answer"), answer, where);
                if (step.containsKey("dialogs")) {
                    Golden.assertSame(step.get("dialogs"), new ArrayList<Object>(dialogsAsked), 0.0);
                } else {
                    assertTrue(dialogsAsked.isEmpty(), "a file dialog was opened: " + dialogsAsked);
                }
                if (step.containsKey("file")) {
                    sameFile(Py.map(step.get("file")), Py.map(answer));
                }
            }
            case "wait" -> {
                String jobId = match.translate((String) step.get("job_id"));
                Map<String, Object> status;
                long end = System.currentTimeMillis() + 900_000;
                while (true) {
                    status = Py.map(Json.loads(api.call("job_status", Json.dumps(Py.dict("job_id", jobId)))));
                    if (!"running".equals(status.get("state"))) {
                        break;
                    }
                    running(status);
                    assertTrue(System.currentTimeMillis() < end, "the job did not finish");
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }
                calls++;
                sameAnswer(step.get("answer"), status, where);
            }
            default -> throw new IllegalStateException("unknown step " + op);
        }
    }

    /** What a status looks like while the job runs. */
    static void running(Map<String, Object> st) {
        assertEquals(List.of("ok", "job_id", "state", "progress", "stage", "elapsed_s", "best", "error", "result"),
                new ArrayList<>(st.keySet()));
        assertEquals(Boolean.TRUE, st.get("ok"));
        assertTrue(st.get("job_id") instanceof String && st.get("stage") instanceof String, st.toString());
        assertTrue(st.get("progress") instanceof Double p && p >= 0.0 && p <= 1.0, "progress " + st.get("progress"));
        assertTrue(st.get("elapsed_s") instanceof Double, "elapsed_s " + st.get("elapsed_s"));
        assertTrue(st.get("error") == null && st.get("result") == null, st.toString());
        if (st.get("best") != null) {
            Map<String, Object> best = Py.map(st.get("best"));
            assertEquals(List.of("truck", "cube_utilization", "loaded_units", "total_units"), new ArrayList<>(best.keySet()));
            assertTrue(best.get("truck") instanceof Long && best.get("cube_utilization") instanceof Double
                    && best.get("loaded_units") instanceof Long && best.get("total_units") instanceof Long, best.toString());
        }
    }

    // ------------------------------------------------------------------ parameters

    private String params(Object recorded) {
        Object resolved = files(Py.deepCopy(recorded));
        String text = match.translate(Json.dumps(resolved));
        String folder = Json.dumps(work.toString());
        return text.replace("<WORK>", folder.substring(1, folder.length() - 1));
    }

    /** {@code {"$file_b64": path}} stands for the content of that file now. */
    private Object files(Object v) {
        if (v instanceof Map<?, ?> m) {
            if (m.size() == 1 && m.containsKey("$file_b64")) {
                try {
                    return Base64.getEncoder().encodeToString(Files.readAllBytes(Path.of(real((String) m.get("$file_b64")))));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : Py.map(v).entrySet()) {
                out.put(e.getKey(), files(e.getValue()));
            }
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object x : l) {
                out.add(files(x));
            }
            return out;
        }
        return v;
    }

    private void sameAnswer(Object expected, Object actual, String where) {
        if (expected instanceof Map<?, ?> e && Boolean.FALSE.equals(e.get("ok")) && e.get("error") instanceof String text
                && (text.startsWith(REQUEST) || text.startsWith(INTERNAL))) {
            String prefix = text.startsWith(REQUEST) ? REQUEST : INTERNAL;
            Map<String, Object> a = Py.map(actual);
            assertEquals(List.of("ok", "error"), new ArrayList<>(a.keySet()), "expected " + brief(text) + " but was " + brief(Json.dumps(actual)));
            assertEquals(Boolean.FALSE, a.get("ok"));
            String mine = String.valueOf(a.get("error"));
            assertTrue(mine.startsWith(prefix), "expected \"" + brief(text) + "\" but was \"" + brief(mine) + "\"");
            if (!match.translate(text).equals(mine)) {
                wordings.add(where + ": " + text + " | " + mine);
            }
            return;
        }
        if (expected instanceof Map<?, ?> e && e.get("error") instanceof String text && text.startsWith(STOPPED)
                && actual instanceof Map<?, ?> a && a.get("error") instanceof String mine && mine.startsWith(STOPPED)) {
            // a job that failed without a message of its own: everything but the words behind the sentence
            if (!match.translate(text).equals(mine)) {
                wordings.add(where + ": " + text + " | " + mine);
            }
            Map<String, Object> left = new LinkedHashMap<>(Py.map(expected));
            Map<String, Object> right = new LinkedHashMap<>(Py.map(actual));
            left.put("error", STOPPED);
            right.put("error", STOPPED);
            match.same(left, right);
            return;
        }
        match.same(expected, actual);
    }

    private void sameFile(Map<String, Object> recorded, Map<String, Object> answer) throws IOException {
        assertTrue(answer.get("saved") instanceof String, "nothing was saved: " + brief(Json.dumps(answer)));
        byte[] data = Files.readAllBytes(Path.of((String) answer.get("saved")));
        String kind = (String) recorded.get("kind");
        switch (kind) {
            case "json" -> {
                boolean ascii = true;
                for (byte b : data) {
                    ascii &= b >= 0;
                }
                assertEquals(recorded.get("ascii"), ascii, "only ASCII in the file");
                match.same(recorded.get("doc"), Json.loads(new String(data, StandardCharsets.UTF_8)));
            }
            case "text" -> assertEquals(match.translate(new String(Base64.getDecoder().decode((String) recorded.get("b64")), StandardCharsets.UTF_8)),
                    new String(data, StandardCharsets.UTF_8));
            case "xlsx" -> match.same(recorded.get("doc"), ReportDescriptions.workbook(data));
            case "pdf" -> {
                List<Map<String, Object>> mine = ReportDescriptions.pdf(data);
                List<Map<String, Object>> theirs = ReportDescriptions.pdf(Base64.getDecoder().decode((String) recorded.get("b64")));
                List<Map<String, Object>> pages = Py.maps(recorded.get("pages"));
                assertEquals(((Number) recorded.get("page_count")).intValue(), mine.size(), "pages");
                for (int i = 0; i < mine.size(); i++) {
                    List<Object> size = Py.list(pages.get(i).get("size"));
                    assertEquals(((Number) size.get(0)).doubleValue(), (Double) mine.get(i).get("width"), 0.0, "width of page " + (i + 1));
                    assertEquals(((Number) size.get(1)).doubleValue(), (Double) mine.get(i).get("height"), 0.0, "height of page " + (i + 1));
                    assertEquals(((Number) pages.get(i).get("images")).longValue(), mine.get(i).get("images"), "pictures on page " + (i + 1));
                    assertEquals(match.translate((String) theirs.get(i).get("text")), mine.get(i).get("text"), "text of page " + (i + 1));
                }
            }
            default -> assertEquals(recorded.get("b64"), Base64.getEncoder().encodeToString(data));
        }
    }
}
