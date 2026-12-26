package com.warehousecube.app;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compares a document of this program with a recorded one of the reference, every number
 * exactly, leaving out only what differs from run to run: random identifiers are matched one to
 * one where they first appear (the same recorded identifier stands for the same identifier ever
 * after), time stamps and run times are skipped (the
 * seconds a search took, also where a sentence names them), the work folder is written {@code <WORK>}.
 */
final class Matching {
    private static final Pattern ID = Pattern.compile("(?<![0-9A-Za-z])(?:f|p|job|imp|con|c|lp|t)-[0-9a-f]{8,12}(?![0-9a-f])");
    private static final Pattern ID_OR_DIGEST = Pattern.compile(
            "(?<![0-9A-Za-z])(?:f|p|job|imp|con|c|lp|t)-[0-9a-f]{8,12}(?![0-9a-f])|(?<![0-9a-f])(?:[0-9a-f]{40}|[0-9a-f]{16})(?![0-9a-f])");
    private static final Pattern TIME = Pattern.compile("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\+00:00");
    private static final Pattern SECONDS = Pattern.compile("\\(\\d+\\.\\d s");
    private static final Pattern FOUND_IN = Pattern.compile("found in \\d+\\.\\d s");
    static final String[] IGNORED = {"elapsed_s", "runtime_s"};


    final Map<String, String> ids = new LinkedHashMap<>();
    /** This run's identifiers that already stand for a recorded one: two recorded identifiers never share one. */
    private final java.util.Set<String> taken = new java.util.HashSet<>();
    private final Pattern idPattern;
    private final Path work;

    /**
     * @param digests match fingerprints as well (sessions whose freight has random identifiers)
     * @param work    the work folder of this run, or null
     */
    Matching(boolean digests, Path work) {
        this.idPattern = digests ? ID_OR_DIGEST : ID;
        this.work = work;
    }

    /** A recorded text with every identifier that has been matched replaced by this run's. */
    String translate(String recorded) {
        Matcher m = idPattern.matcher(recorded);
        StringBuilder out = null;
        int from = 0;
        while (m.find()) {
            String mine = ids.get(m.group());
            if (mine != null) {
                if (out == null) {
                    out = new StringBuilder();
                }
                out.append(recorded, from, m.start()).append(mine);
                from = m.end();
            }
        }
        return out == null ? recorded : out.append(recorded, from, recorded.length()).toString();
    }

    private void learn(Object e, Object a) {
        if (e instanceof Map<?, ?> em && a instanceof Map<?, ?> am) {
            var ei = Py.map(em).entrySet().iterator();
            var ai = Py.map(am).entrySet().iterator();
            while (ei.hasNext() && ai.hasNext()) {
                var x = ei.next();
                var y = ai.next();
                learnText(x.getKey(), y.getKey());
                learn(x.getValue(), y.getValue());
            }
        } else if (e instanceof List<?> el && a instanceof List<?> al) {
            for (int i = 0; i < el.size() && i < al.size(); i++) {
                learn(el.get(i), al.get(i));
            }
        } else if (e instanceof String es && a instanceof String as) {
            learnText(es, as);
        }
    }

    private void learnText(String e, String a) {
        if (e.equals(a)) {
            return;
        }
        List<String> mine = new ArrayList<>();
        List<String> theirs = new ArrayList<>();
        String skeletonE = split(e, theirs);
        String skeletonA = split(a, mine);
        if (theirs.isEmpty() || theirs.size() != mine.size() || !skeletonE.equals(skeletonA)) {
            return;
        }
        for (int i = 0; i < theirs.size(); i++) {
            // an identifier keeps its kind: "p-..." never stands for "f-..."
            String kindE = theirs.get(i).contains("-") ? theirs.get(i).substring(0, theirs.get(i).indexOf('-')) : "";
            String kindA = mine.get(i).contains("-") ? mine.get(i).substring(0, mine.get(i).indexOf('-')) : "";
            if (kindE.equals(kindA) && theirs.get(i).length() == mine.get(i).length() && !ids.containsKey(theirs.get(i))
                    && taken.add(mine.get(i))) {
                ids.put(theirs.get(i), mine.get(i));
            }
        }
    }

    private String split(String text, List<String> found) {
        Matcher m = idPattern.matcher(text);
        StringBuilder skeleton = new StringBuilder();
        int from = 0;
        while (m.find()) {
            skeleton.append(text, from, m.start()).append('\u0000');
            found.add(m.group());
            from = m.end();
        }
        return skeleton.append(text, from, text.length()).toString();
    }

    // ------------------------------------------------------------------ comparing

    /** A document as it is compared: recorded identifiers translated, time stamps, seconds and the work folder neutral. */
    private Object settle(Object v, boolean recorded) {
        if (v instanceof Map<?, ?>) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : Py.map(v).entrySet()) {
                String key = recorded ? translate(e.getKey()) : e.getKey();
                Object value = settle(e.getValue(), recorded);
                if (value instanceof String s && ("result_statement".equals(key) || "statement".equals(key) || "message".equals(key))) {
                    value = FOUND_IN.matcher(SECONDS.matcher(s).replaceAll("(T s")).replaceAll("found in T s");
                }
                out.put(key, value);
            }
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>(l.size());
            for (Object x : l) {
                out.add(settle(x, recorded));
            }
            return out;
        }
        if (v instanceof String s) {
            String t = recorded ? translate(s) : (work == null ? s : s.replace(work.toString(), "<WORK>"));
            return TIME.matcher(t).replaceAll("<time>");
        }
        return v;
    }

    void same(Object expected, Object actual) {
        learn(expected, actual);
        Golden.assertSame(settle(expected, true), settle(actual, false), 0.0, IGNORED);
    }
}
