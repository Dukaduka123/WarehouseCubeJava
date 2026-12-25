package com.warehousecube.ui.state;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** A file the user chose or dropped on the window: its name and where its bytes come from. */
public record FileRef(String name, Path path, byte[] bytes) {

    public static FileRef of(Path path) {
        return new FileRef(path.getFileName().toString(), path, null);
    }

    /** A file that exists in memory only. */
    public static FileRef of(String name, byte[] bytes) {
        return new FileRef(name, null, bytes);
    }

    /** The content of the file. Reads the disk: not for the interface thread. */
    public byte[] read() throws IOException {
        return bytes != null ? bytes : Files.readAllBytes(path);
    }
}
