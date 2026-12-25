package com.warehousecube.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.core.Planner;
import com.warehousecube.engine.Engine;
import com.warehousecube.testing.Golden;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The presets, the constants, where the data folder is, and how files are written. */
class StorageFilesTest {
    @TempDir
    Path temp;

    @BeforeEach
    void setUp() {
        StorageFixture.dataFolder(temp.resolve("data"));
        StorageFixture.restart();
        StorageFixture.plain();
    }

    @Test
    void presetsAndConstantsAreThoseOfTheReference() {
        Map<String, Object> golden = Py.map(StorageFixture.json("presets.json"));
        Golden.assertSame(golden.get("presets"), Storage.presets(), 0.0);
        Map<String, Object> c = Py.map(golden.get("constants"));
        assertEquals(c.get("PROJECT_FORMAT"), Storage.PROJECT_FORMAT);
        assertEquals(c.get("PROJECT_VERSION"), Storage.PROJECT_VERSION);
        assertEquals(c.get("PROJECT_EXTENSION"), Storage.PROJECT_EXTENSION);
        assertEquals(c.get("MAX_PROJECT_BYTES"), Storage.MAX_PROJECT_BYTES);
        assertEquals(c.get("MAX_RECENT"), (long) Storage.MAX_RECENT);
        Golden.assertSame(c.get("DEFAULT_PREFS"), Storage.DEFAULT_PREFS, 0.0);
        Golden.assertSame(c.get("DEFAULT_PREFS"), Storage.defaultPrefs(), 0.0);
        assertEquals(c.get("LENGTH_UNITS"), Storage.LENGTH_UNITS);
        assertEquals(c.get("WEIGHT_UNITS"), Storage.WEIGHT_UNITS);
        assertEquals(c.get("PRESET_ORDER"), Storage.PRESET_ORDER);
        assertEquals(c.get("app_version"), Storage.APP_VERSION);
        assertEquals(c.get("engine_version"), Engine.ENGINE_VERSION);
    }

    @Test
    void presetsCoverTheRequiredEquipment() {
        Map<String, Map<String, Object>> presets = new LinkedHashMap<>();
        Storage.presets().forEach(p -> presets.put((String) p.get("key"), p));
        for (String key : List.of("dry_van_53", "dry_van_48", "pup_28", "straight_truck_26", "reefer_53")) {
            Map<String, Object> t = new LinkedHashMap<>(Py.map(presets.get(key).get("truck")));
            assertEquals(false, t.get("verified"));
            t.put("id", "x");
            assertEquals(List.of(), Planner.truckProblems(Planner.normalizeTruck(t)));
        }
        assertEquals(630 * 2.54, (Double) Py.map(presets.get("dry_van_53").get("truck")).get("length_cm"), 1e-9);
    }

    @Test
    void dataFolderIsTheOverrideWhenThereIsOne() {
        Path wanted = temp.resolve("deep").resolve("override");
        Storage.environment = name -> switch (name) {
            case "WAREHOUSECUBE_DATA_DIR" -> wanted.toString();
            case "APPDATA" -> temp.resolve("appdata").toString();
            default -> null;
        };
        assertEquals(wanted, Storage.dataDir());
        assertTrue(Files.isDirectory(wanted));
        assertFalse(Files.exists(temp.resolve("appdata")));
    }

    @Test
    void dataFolderIsUnderTheApplicationDataFolder() {
        Storage.environment = name -> switch (name) {
            case "WAREHOUSECUBE_DATA_DIR" -> "";                       // set but empty counts as not set
            case "APPDATA" -> temp.resolve("appdata").toString();
            default -> null;
        };
        Path wanted = temp.resolve("appdata").resolve("WarehouseCubeApp");
        assertEquals(wanted, Storage.dataDir());
        assertTrue(Files.isDirectory(wanted));
        assertEquals(wanted, Storage.dataDir());                       // and again, now that it exists
    }

    @Test
    void dataFolderWithoutAnApplicationDataFolderIsUnderTheHomeFolder() {
        String home = java.io.File.separatorChar == '\\' ? "USERPROFILE" : "HOME";
        Storage.environment = name -> name.equals(home) ? temp.resolve("home").toString() : null;
        Path wanted = temp.resolve("home").resolve(".config").resolve("WarehouseCubeApp");
        assertEquals(wanted, Storage.dataDir());
        assertTrue(Files.isDirectory(wanted));
    }

    @Test
    void writingReplacesTheWholeFileAndLeavesNothingBehind() throws IOException {
        Path target = temp.resolve("new").resolve("folders").resolve("file.bin");
        byte[] first = "first content, the longer one".getBytes(StandardCharsets.UTF_8);
        Storage.writeAtomic(target, first);
        assertArrayEquals(first, Files.readAllBytes(target));
        byte[] second = {0, 1, 2, (byte) 0xff};
        Storage.writeAtomic(target, second);
        assertArrayEquals(second, Files.readAllBytes(target));
        Storage.writeAtomic(target, new byte[0]);
        assertEquals(0, Files.size(target));
        try (Stream<Path> list = Files.list(target.getParent())) {
            assertEquals(List.of("file.bin"), list.map(p -> p.getFileName().toString()).toList());
        }
    }

    @Test
    void writingThatFailsLeavesTheOldFileAndNoTemporaryFile() throws IOException {
        Path folder = temp.resolve("occupied");
        Files.createDirectories(folder.resolve("target"));               // a folder where the file should go
        Files.writeString(folder.resolve("target").resolve("inside.txt"), "kept");
        assertThrows(IOException.class, () -> Storage.writeAtomic(folder.resolve("target"), new byte[] {1}));
        try (Stream<Path> list = Files.list(folder)) {
            assertEquals(List.of("target"), list.map(p -> p.getFileName().toString()).toList());
        }
        assertEquals("kept", Files.readString(folder.resolve("target").resolve("inside.txt")));
    }

    @Test
    void storedDocumentsAreIndentedByOneBlank() throws IOException {
        Path file = temp.resolve("doc.json");
        Storage.writeJson(file, Py.dict("a", Py.listOf(1L, 2.5, null, true), "b", new LinkedHashMap<>(), "c", "\u00e9"));
        assertEquals("{\n \"a\": [\n  1,\n  2.5,\n  null,\n  true\n ],\n \"b\": {},\n \"c\": \"\\u00e9\"\n}",
                Files.readString(file, StandardCharsets.UTF_8));
        assertEquals(Py.dict("a", 1L), Storage.readJson(temp.resolve("nothing.json"), Py.dict("a", 1L)));
        Files.write(file, new byte[] {(byte) 0xff});
        assertEquals("otherwise", Storage.readJson(file, "otherwise"));
    }

    @Test
    void aFileLargerThanTheLimitIsRefusedBeforeItIsRead() {
        byte[] data = new byte[(int) Storage.MAX_PROJECT_BYTES + 1];
        Storage.ProjectError e = assertThrows(Storage.ProjectError.class, () -> Storage.loadProjectBytes(data));
        assertEquals("The project file is too large.", e.getMessage());
        byte[] atTheLimit = new byte[16];                                 // not too large: refused for what it is
        assertEquals("This is not a WarehouseCube project file, or it is damaged.",
                assertThrows(Storage.ProjectError.class, () -> Storage.loadProjectBytes(atTheLimit)).getMessage());
    }

    @Test
    void aProjectCannotBeReCheckedBeforeTheSurroundingsAreConnected() {
        Storage.wire(null, null);
        Map<String, Object> raw = Py.dict("format", Storage.PROJECT_FORMAT, "version", 2L, "trucks", Py.listOf(), "lines", Py.listOf());
        assertThrows(IllegalStateException.class, () -> Storage.cleanProject(raw));
        assertEquals(List.of(), Storage.cleanProject(raw, false).notices());      // saving needs neither
        assertTrue(Storage.projectBytes(raw).length > 0);
    }

    @Test
    void savedAtIsTheTimeInUtcToTheSecond() {
        Storage.clock = () -> Instant.parse("2027-03-04T05:06:07.987654Z");
        Map<String, Object> raw = Py.dict("trucks", Py.listOf(), "lines", Py.listOf(), "name", "Clock");
        Map<String, Object> saved = Py.map(Json.loads(new String(Storage.projectBytes(raw), StandardCharsets.UTF_8)));
        assertEquals("2027-03-04T05:06:07+00:00", saved.get("saved_at"));
        assertEquals(Storage.APP_VERSION, saved.get("app_version"));
        assertEquals(Engine.ENGINE_VERSION, saved.get("engine_version"));
        assertEquals(List.of("app_version", "engine_version", "saved_at"),
                List.copyOf(saved.keySet()).subList(saved.size() - 3, saved.size()));
        assertEquals(List.of("format", "version", "name"), List.copyOf(saved.keySet()).subList(0, 3));
    }

    @Test
    void newIdentifiersAreEightRandomHexadecimalDigits() {
        Storage.randomHex = StorageFilesTest::unset;
        Storage.clock = Instant::now;
        Storage.environment = name -> name.equals("WAREHOUSECUBE_DATA_DIR") ? temp.resolve("data").toString() : null;
        Map<String, Object> truck = Py.dict("length_cm", 800.0, "width_cm", 240.0, "height_cm", 240.0);
        Storage.randomHex = () -> java.util.UUID.randomUUID().toString().replace("-", "");
        List<Map<String, Object>> rows = Storage.saveCustomTruck("One", truck, null);
        rows = Storage.saveCustomTruck("Two", truck, null);
        assertEquals(2, rows.size());
        for (Map<String, Object> r : rows) {
            assertTrue(((String) r.get("key")).matches("c-[0-9a-f]{8}"), (String) r.get("key"));
        }
        assertFalse(rows.get(0).get("key").equals(rows.get(1).get("key")));
        String at = (String) Storage.addRecent(temp.resolve("x.warehousecube").toString(), "X").get(0).get("saved_at");
        assertTrue(at.matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\+00:00"), at);
    }

    private static String unset() {
        throw new IllegalStateException();
    }

    @Test
    void namesOfRecentFilesComeFromTheLastPartOfThePath() {
        assertEquals("archive.tar", Storage.stem("C:/nowhere/dir.d/archive.tar.gz"));
        assertEquals(".hidden", Storage.stem(".hidden"));
        assertEquals("trailing.", Storage.stem("folder/trailing."));
        assertEquals("folder", Storage.stem("some/folder/"));
        assertEquals("plain", Storage.stem("plain"));
        assertEquals("", Storage.stem(""));
    }
}
