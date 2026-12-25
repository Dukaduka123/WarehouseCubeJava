package com.warehousecube.io;

import com.warehousecube.core.Planner;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * What the reference tests of {@link Storage} share: a data folder of their own, the fixed clock
 * and identifiers the reference results were recorded with, and the two ways of opening a project
 * ("plain", with fixed stand-ins for the pallet estimates and the pallet loading plan check, and
 * "full", with the real ones).
 */
final class StorageFixture {
    private StorageFixture() {
    }

    static final String GOLDEN = "io/storage/";
    private static final Instant START = Instant.parse("2026-01-31T12:00:00Z");
    private static final AtomicLong CLOCK = new AtomicLong();
    private static final AtomicLong IDS = new AtomicLong();

    /** The clock starts again at 2026-01-31T12:00:00+00:00 and the identifiers at 1. */
    static void restart() {
        CLOCK.set(0);
        IDS.set(0);
        Storage.clock = () -> START.plusSeconds(CLOCK.getAndIncrement());
        Storage.randomHex = () -> String.format("%08x", IDS.incrementAndGet()) + "0".repeat(24);
    }

    /** Points the data folder at {@code folder} (which need not exist yet). */
    static void dataFolder(Path folder) {
        Storage.environment = name -> name.equals("WAREHOUSECUBE_DATA_DIR") ? folder.toString() : null;
    }

    /** Estimating pallet sizes does nothing; a stored pallet loading plan passes unless its record is marked. */
    static void plain() {
        Storage.wire(project -> { }, record -> !"fail".equals(record.get("test_recheck")));
    }

    /** The real pallet estimates and pallet loading plan check, when those parts exist. */
    static boolean full() {
        try {
            Class<?> palletize = Class.forName("com.warehousecube.core.Palletize");
            Class<?> loadPlan = Class.forName("com.warehousecube.core.LoadPlan");
            Method recheck = loadPlan.getMethod("recheck", Map.class);
            Method one = find(palletize, "refresh", 1);
            Method two = find(palletize, "refresh", 2);
            if (one == null && two == null) {
                return false;
            }
            Storage.wire(project -> call(one != null ? one : two, one != null ? new Object[] {project} : new Object[] {project, null}),
                    record -> (Boolean) call(recheck, record));
            return true;
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    private static Method find(Class<?> c, String name, int parameters) {
        for (Method m : c.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == parameters && m.getParameterTypes()[0] == Map.class
                    && (parameters == 1 || m.getParameterTypes()[1] == Set.class)) {
                return m;
            }
        }
        return null;
    }

    private static Object call(Method m, Object... args) {
        try {
            return m.invoke(null, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException r) {
                throw r;
            }
            throw new IllegalStateException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The result of a call as the reference records it: the value, or {@code {"error": ...}} for a
     * refused project, {@code {"plan_error": ...}} for a refused request, {@code {"crash": ...}} for
     * anything else that was thrown.
     */
    static Object outcome(Supplier<Object> call) {
        restart();
        try {
            return call.get();
        } catch (Storage.ProjectError e) {
            return Py.dict("error", e.getMessage());
        } catch (Planner.PlanError e) {
            return Py.dict("plan_error", e.getMessage());
        } catch (RuntimeException | StackOverflowError | OutOfMemoryError e) {
            return Py.dict("crash", e.getClass().getSimpleName(), "message", String.valueOf(e.getMessage()));
        }
    }

    static boolean isCrash(Object recorded) {
        return recorded instanceof Map<?, ?> m && m.containsKey("crash");
    }

    static Map<String, Object> opened(byte[] data) {
        Storage.Cleaned c = Storage.loadProjectBytes(data);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("project", c.project());
        out.put("notes", c.notices());
        return out;
    }

    static Map<String, Object> cleaned(Object raw, boolean recheck) {
        Storage.Cleaned c = Storage.cleanProject(raw, recheck);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("project", c.project());
        out.put("notes", c.notices());
        return out;
    }

    static byte[] resource(String path) {
        try (InputStream in = StorageFixture.class.getResourceAsStream("/golden/" + GOLDEN + path)) {
            if (in == null) {
                throw new IllegalStateException("No reference file golden/" + GOLDEN + path);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static Object json(String path) {
        return Json.loads(new String(resource(path), StandardCharsets.UTF_8));
    }

    static byte[] b64(Object text) {
        return Base64.getDecoder().decode((String) text);
    }

    /** Where two byte sequences first differ, with the text around it, or null when they are the same. */
    static String difference(byte[] expected, byte[] actual) {
        int n = Math.min(expected.length, actual.length);
        int i = 0;
        while (i < n && expected[i] == actual[i]) {
            i++;
        }
        if (i == n && expected.length == actual.length) {
            return null;
        }
        return "bytes differ at " + i + " (expected " + expected.length + " bytes, was " + actual.length + "): expected ..."
                + around(expected, i) + "... but was ..." + around(actual, i) + "...";
    }

    private static String around(byte[] data, int at) {
        int from = Math.max(0, at - 60);
        int to = Math.min(data.length, at + 60);
        return new String(data, from, to - from, StandardCharsets.UTF_8);
    }

    static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            List<Path> all = new ArrayList<>(walk.toList());
            all.sort(Comparator.reverseOrder());
            for (Path p : all) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            // a temporary folder that stays behind does no harm
        }
    }
}
