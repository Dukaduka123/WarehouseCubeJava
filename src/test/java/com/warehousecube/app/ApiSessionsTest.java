package com.warehousecube.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The recorded sessions of the reference application, replayed call by call: every method with
 * usable and unusable input, the optimization in every mode, several trucks, saving and opening
 * projects, the reports, the pallet workflow and the file dialogs of the desktop.
 *
 * <p>Every optimization in the sessions has a time limit far above what it needs, so the
 * searches end by themselves and give the same plan in both programs.
 */
class ApiSessionsTest {

    @ParameterizedTest
    @ValueSource(strings = {"basics", "nowhere", "freight", "import", "optimize", "multi", "project", "desktop", "pallets",
            "manifest", "cancel"})
    void session(String name) {
        new ApiReplay(name).run();
    }

    /** Where the words behind an unexplained fault differ from the reference's, they are listed next to the test classes. */
    @AfterAll
    static void listWordings() throws IOException {
        try {
            Path classes = Path.of(ApiSessionsTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Files.write(classes.resolveSibling("app-fault-wordings.txt"), ApiReplay.wordings, StandardCharsets.UTF_8);
        } catch (java.net.URISyntaxException | RuntimeException e) {
            // the list is a help for the reader of the build, not part of the test
        }
    }
}
