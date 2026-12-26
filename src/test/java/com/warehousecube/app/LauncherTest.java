package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** What the program makes of its arguments. */
class LauncherTest {

    @Test
    void aProjectFileNamedFirstIsOpenedAtStartUp() throws IOException {
        Path folder = Files.createTempDirectory("wclauncher-").toRealPath();
        Path file = Files.writeString(folder.resolve("load.warehousecube"), "{}");
        assertEquals(file.toString(), Launcher.startupProject(new String[] {file.toString()}, null));
        assertEquals(file.toString(), Launcher.startupProject(new String[] {folder.resolve("sub/../load.warehousecube").toString()}, null));
        assertEquals(file.toString(), Launcher.startupProject(new String[] {file.toString(), "more"}, null));
    }

    @Test
    void anythingElseIsNotAProject() throws IOException {
        Path folder = Files.createTempDirectory("wclauncher-");
        assertNull(Launcher.startupProject(new String[0], null));
        assertNull(Launcher.startupProject(new String[] {folder.toString()}, null));
        assertNull(Launcher.startupProject(new String[] {folder.resolve("missing.warehousecube").toString()}, null));
        assertNull(Launcher.startupProject(new String[] {"--window-test", "out.json"}, "out.json"));
        assertNull(Launcher.startupProject(new String[] {"-x"}, null));
        assertNull(Launcher.startupProject(new String[] {"bad|name?"}, null));
        Path file = Files.writeString(folder.resolve("load.warehousecube"), "{}");
        assertNull(Launcher.startupProject(new String[] {file.toString()}, "out.json"));
    }
}
