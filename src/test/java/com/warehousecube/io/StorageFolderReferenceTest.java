package com.warehousecube.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/**
 * Sequences of preference, recent-list and saved-truck operations: after every step the answer
 * and the bytes of {@code prefs.json} and {@code trucks.json} are those of the reference. Each
 * sequence runs in a data folder of its own. The paths in the reference are those of Windows.
 */
@EnabledOnOs(OS.WINDOWS)
class StorageFolderReferenceTest {

    @TestFactory
    List<DynamicTest> sequences() {
        List<DynamicTest> tests = new ArrayList<>();
        for (Map<String, Object> sequence : Py.maps(StorageFixture.json("folder.json"))) {
            tests.add(DynamicTest.dynamicTest((String) sequence.get("name"), () -> run(Py.maps(sequence.get("steps")))));
        }
        return tests;
    }

    private static Object replace(Object v, String from, String to) {
        if (v instanceof String s) {
            return s.replace(from, to);
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            l.forEach(x -> out.add(replace(x, from, to)));
            return out;
        }
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            m.forEach((k, x) -> out.put((String) k, replace(x, from, to)));
            return out;
        }
        return v;
    }

    private static String escaped(String path) {
        String quoted = Json.dumps(path);
        return quoted.substring(1, quoted.length() - 1);
    }

    private static byte[] fileShown(Path file, String root) throws IOException {
        if (!Files.exists(file)) {
            return null;
        }
        // bytes as Latin-1 text, so that nothing is changed by the replacement
        String text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
        return text.replace(escaped(root), "<ROOT>").getBytes(StandardCharsets.ISO_8859_1);
    }

    private void run(List<Map<String, Object>> steps) throws IOException {
        Path root = Files.createTempDirectory("wc-storage-seq-").toRealPath();
        try {
            Path data = root.resolve("data");
            Path files = root.resolve("files");
            Files.createDirectories(files);
            Files.write(files.resolve("exists.warehousecube"), "{}".getBytes(StandardCharsets.UTF_8));
            StorageFixture.dataFolder(data);
            StorageFixture.plain();
            int n = 0;
            for (Map<String, Object> step : steps) {
                n++;
                List<Object> op = Py.list(replace(replace(step.get("op"), "<ROOT>", root.toString()), "<FILES>", files.toString()));
                String kind = (String) op.get(0);
                String at = "step " + n + " " + Json.dumps(step.get("op"));
                Object result = null;
                switch (kind) {
                    case "write" -> {
                        Files.createDirectories(data);
                        String content = new String(StorageFixture.b64(op.get(2)), StandardCharsets.ISO_8859_1)
                                .replace("<FILES>", escaped(files.toString()));
                        Files.write(data.resolve((String) op.get(1)), content.getBytes(StandardCharsets.ISO_8859_1));
                    }
                    case "touch" -> {
                        Path f = files.resolve((String) op.get(1));
                        Files.createDirectories(f.getParent());
                        Files.write(f, "{}".getBytes(StandardCharsets.UTF_8));
                    }
                    case "delete" -> Files.delete(files.resolve((String) op.get(1)));
                    default -> result = StorageFixture.outcome(() -> call(kind, op));
                }
                Object expected = step.get("result");
                Object shown = replace(result, root.toString(), "<ROOT>");
                try {
                    if (StorageFixture.isCrash(expected)) {
                        assertTrue(StorageFixture.isCrash(shown), "expected a failure but was " + Json.dumps(shown));
                    } else {
                        Golden.assertSame(expected, shown, 0.0);
                    }
                    for (String name : List.of("prefs", "trucks")) {
                        byte[] wanted = step.get(name + "_b64") == null ? null : StorageFixture.b64(step.get(name + "_b64"));
                        byte[] found = fileShown(data.resolve(name + ".json"), root.toString());
                        assertEquals(wanted == null, found == null, name + ".json exists");
                        if (wanted != null) {
                            assertNull(StorageFixture.difference(wanted, found), name + ".json");
                        }
                    }
                    if (Files.exists(data)) {
                        try (Stream<Path> list = Files.list(data)) {
                            assertEquals(List.of(), list.map(p -> p.getFileName().toString())
                                    .filter(x -> !x.equals("prefs.json") && !x.equals("trucks.json")).toList(), "files left behind");
                        }
                    }
                } catch (AssertionError e) {
                    throw new AssertionError(at + ": " + e.getMessage(), e);
                }
            }
        } finally {
            StorageFixture.deleteTree(root);
        }
    }

    private static Object call(String kind, List<Object> op) {
        return switch (kind) {
            case "get_prefs" -> Storage.getPrefs();
            case "set_prefs" -> Storage.setPrefs(Py.map(op.get(1)));
            case "get_recent" -> Storage.getRecent();
            case "add_recent" -> Storage.addRecent((String) op.get(1), op.get(2));
            case "remove_recent" -> Storage.removeRecent((String) op.get(1));
            case "get_custom_trucks" -> Storage.getCustomTrucks();
            case "save_custom_truck" -> Storage.saveCustomTruck(op.get(1), Py.map(op.get(2)), op.get(3));
            case "delete_custom_truck" -> Storage.deleteCustomTruck(op.get(1));
            default -> throw new IllegalStateException(kind);
        };
    }
}
