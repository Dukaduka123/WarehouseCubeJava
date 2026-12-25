package com.warehousecube.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

/**
 * Real project files (made through the application's interface, edited outside it, and the
 * sample files): opening one gives the recorded project and notices, exactly, and saving what
 * was opened gives the recorded bytes.
 */
class StorageProjectsReferenceTest {
    @TempDir
    Path temp;

    @BeforeEach
    void setUp() {
        StorageFixture.dataFolder(temp.resolve("data"));
        StorageFixture.restart();
    }

    @AfterEach
    void noDataWritten() {
        // opening and saving project bytes touches nothing in the data folder
        assertEquals(false, Files.exists(temp.resolve("data")));
    }

    private List<DynamicTest> cases(String mode) {
        List<DynamicTest> tests = new ArrayList<>();
        for (Map<String, Object> entry : Py.maps(StorageFixture.json("projects/index.json"))) {
            boolean same = Py.b(entry.get("full_same"));
            String recorded = (String) (mode.equals("full") && !same ? entry.get("full") : entry.get("plain"));
            String saved = (String) (mode.equals("full") && !same ? entry.get("full_saved") : entry.get("plain_saved"));
            if (mode.equals("plain") || !same || true) {
                tests.add(DynamicTest.dynamicTest(entry.get("name") + " (" + mode + ")", () -> {
                    byte[] data = StorageFixture.resource("projects/" + entry.get("file"));
                    Object expected = StorageFixture.json("projects/" + recorded);
                    Object actual = StorageFixture.outcome(() -> StorageFixture.opened(data));
                    Golden.assertSame(expected, actual, 0.0);
                    if (saved != null) {
                        Object copy = Py.deepCopy(Py.map(actual).get("project"));
                        StorageFixture.restart();
                        byte[] bytes = Storage.projectBytes(Py.map(copy));
                        assertNull(StorageFixture.difference(StorageFixture.resource("projects/" + saved), bytes));
                    }
                }));
            }
        }
        return tests;
    }

    /** With stand-ins for the pallet estimates and the pallet loading plan check: the result depends on this class alone. */
    @TestFactory
    List<DynamicTest> plain() {
        StorageFixture.plain();
        return cases("plain");
    }

    /** With the real pallet estimates and pallet loading plan check, once those parts are there. */
    @TestFactory
    List<DynamicTest> full() {
        assumeTrue(StorageFixture.full(), "the pallet arranging and pallet loading parts are not there yet");
        return cases("full");
    }
}
