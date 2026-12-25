package com.warehousecube.io;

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

/**
 * The half of the two-way check with the reference application that runs here (the other half is
 * {@code parity/check_io_storage_cross.py}, which says how to run both). In a work folder:
 *
 * <ul>
 * <li>reads the data folder the reference application wrote ({@code pydata}) and writes down what it found;</li>
 * <li>opens every project file the reference application saved ({@code pyproj}), writes down what it got and
 *     saves it again ({@code javaproj});</li>
 * <li>fills a data folder of its own ({@code javadata}) and writes down its answers.</li>
 * </ul>
 */
public final class StorageCrossCheck {
    private StorageCrossCheck() {
    }

    private static void write(Path file, Object value) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, Json.dumps(value).getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, Object> answers() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("prefs", Storage.getPrefs());
        out.put("recent", Storage.getRecent());
        out.put("custom_trucks", Storage.getCustomTrucks());
        return out;
    }

    public static void main(String[] args) throws IOException {
        Path work = Path.of(args[0]).toRealPath();
        // stand-ins for the pallet estimates and the pallet loading plan check, as in the other half
        Storage.wire(project -> { }, record -> !"fail".equals(record.get("test_recheck")));

        // ---- what the reference application left in its data folder
        Storage.environment = name -> name.equals("WAREHOUSECUBE_DATA_DIR") ? work.resolve("pydata").toString() : null;
        write(work.resolve("java_reads.json"), answers());

        // ---- the project files the reference application saved
        List<String> names = new ArrayList<>();
        try (Stream<Path> list = Files.list(work.resolve("pyproj"))) {
            list.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(Storage.PROJECT_EXTENSION)).sorted().forEach(names::add);
        }
        Files.createDirectories(work.resolve("javaproj"));
        for (String name : names) {
            Storage.Cleaned opened = Storage.loadProjectBytes(Files.readAllBytes(work.resolve("pyproj").resolve(name)));
            write(work.resolve("java_opened").resolve(name + ".json"), Py.dict("project", opened.project(), "notes", opened.notices()));
            Storage.writeAtomic(work.resolve("javaproj").resolve(name), Storage.projectBytes(opened.project()));
        }

        // ---- a data folder filled here
        Path files = work.resolve("files");
        Storage.environment = name -> name.equals("WAREHOUSECUBE_DATA_DIR") ? work.resolve("javadata").toString() : null;
        Storage.setPrefs(Py.dict("units", Py.dict("length", "cm", "weight", "kg"), "theme", "dark", "bogus", 1L,
                "viewer", Py.dict("labels", true, "opacity", 0.35, "title", "Qu\u00e9bec \ud83d\ude9a", "camera", Py.listOf(1L, 2.5, null))));
        Storage.setPrefs(Py.dict("viewer", Py.dict("grid", false)));
        for (String name : names) {
            Storage.addRecent(work.resolve("javaproj").resolve(name).toString(), "Saved here: " + name);
        }
        Storage.addRecent(files.resolve("missing.warehousecube").toString(), "Missing \u2013 \"quoted\"");
        Storage.addRecent(files.resolve("EXISTS.warehousecube").toString(), null);
        Storage.removeRecent(work.resolve("javaproj").resolve(names.get(0)).toString());
        Map<String, Object> van = Py.dict("id", "t-pup_28", "name", "x", "preset", null, "verified", true, "length_cm", 833.12,
                "width_cm", 251.46, "height_cm", 269.24, "max_payload_kg", 10205.83, "door_width_cm", 238.76, "door_height_cm", 264.16);
        Map<String, Object> box = Py.dict("length_cm", 792.48, "width_cm", 243.84, "height_cm", 243.84, "max_payload_kg", 4535.92,
                "note", "Liftgate", "axle_count", 2L, "structures", Py.listOf(Py.dict("name", "Wheel box", "kind", "obstruction",
                        "x_cm", 300L, "y_cm", 0L, "z_cm", 0L, "length_cm", 90L, "width_cm", 30L, "height_cm", 25L)));
        Storage.saveCustomTruck("Our reefer", van, null);
        String key = (String) Storage.saveCustomTruck("City box \u00fc", box, null).get(1).get("key");
        Storage.saveCustomTruck("Own key", van, "my-key");
        Storage.saveCustomTruck("City box, renamed", box, key);
        Storage.deleteCustomTruck("my-key");
        write(work.resolve("java_answers.json"), answers());
        System.out.println("read pydata, opened and saved " + names.size() + " projects, filled javadata");
    }
}
