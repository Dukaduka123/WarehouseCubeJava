package com.warehousecube.ui.shell;

import com.warehousecube.ui.kit.Theme;
import com.warehousecube.ui.state.FileRef;
import com.warehousecube.ui.state.Host;
import com.warehousecube.ui.state.Loop;
import com.warehousecube.ui.state.Promise;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import javafx.application.HostServices;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * What the state needs from the window: choosing a file, handing over a download, printing,
 * and the theme.
 */
public final class WindowHost implements Host {
    private final Stage stage;
    private final Loop loop;
    private final HostServices services;
    private final String downloadBase;
    private final Consumer<String> problems;
    private File lastFolder;

    /**
     * @param downloadBase where addresses of downloads are relative to ("http://127.0.0.1:8791"), or null
     * @param problems     told what went wrong with a download, in words for the user
     */
    public WindowHost(Stage stage, Loop loop, HostServices services, String downloadBase, Consumer<String> problems) {
        this.stage = stage;
        this.loop = loop;
        this.services = services;
        this.downloadBase = downloadBase;
        this.problems = problems;
    }

    @Override
    public Promise<FileRef> pickFile(String accept) {
        // development and scripted checks: the file named by this setting is "chosen" without a dialog (empty: nothing is chosen)
        String scripted = System.getProperty("warehousecube.pick");
        if (scripted != null) {
            return Promise.resolved(loop, scripted.isEmpty() ? null : FileRef.of(java.nio.file.Path.of(scripted)));
        }
        FileChooser chooser = new FileChooser();
        List<String> patterns = new ArrayList<>();
        if (accept != null) {
            for (String part : accept.split(",")) {
                String p = part.trim();
                if (p.startsWith(".")) {
                    patterns.add("*" + p);
                }
            }
        }
        if (!patterns.isEmpty()) {
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(String.join(", ", patterns), patterns));
        }
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("All files", "*.*"));
        if (lastFolder != null && lastFolder.isDirectory()) {
            chooser.setInitialDirectory(lastFolder);
        }
        File chosen = chooser.showOpenDialog(stage);
        if (chosen == null) {
            return Promise.resolved(loop, null);
        }
        lastFolder = chosen.getParentFile();
        return Promise.resolved(loop, FileRef.of(chosen.toPath()));
    }

    @Override
    public void download(String url) {
        String address = url.startsWith("http://") || url.startsWith("https://") || downloadBase == null ? url : downloadBase + url;
        Thread t = new Thread(() -> {
            try {
                HttpResponse<byte[]> answer = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(address)).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                if (answer.statusCode() != 200) {
                    throw new IOException("The file is not there any more (" + answer.statusCode() + ")");
                }
                String name = fileName(answer.headers().firstValue("Content-Disposition").orElse(null), address);
                loop.post(() -> save(name, answer.body()));
            } catch (Exception e) {
                loop.post(() -> problems.accept(e.getMessage() == null ? e.toString() : e.getMessage()));
            }
        }, "download");
        t.setDaemon(true);
        t.start();
    }

    private static String fileName(String disposition, String address) {
        if (disposition != null) {
            int at = disposition.toLowerCase(Locale.ROOT).indexOf("filename=");
            if (at >= 0) {
                String name = disposition.substring(at + 9).trim();
                int end = name.indexOf(';');
                if (end >= 0) {
                    name = name.substring(0, end);
                }
                name = name.replace("\"", "").trim();
                if (!name.isEmpty()) {
                    return name;
                }
            }
        }
        String path = URI.create(address).getPath();
        String tail = path == null ? "" : path.substring(path.lastIndexOf('/') + 1);
        tail = URLDecoder.decode(tail, StandardCharsets.UTF_8);
        return tail.isEmpty() ? "download" : tail;
    }

    private void save(String name, byte[] bytes) {
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName(name);
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            String ending = name.substring(dot);
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("*" + ending, "*" + ending));
        }
        if (lastFolder != null && lastFolder.isDirectory()) {
            chooser.setInitialDirectory(lastFolder);
        }
        File target = chooser.showSaveDialog(stage);
        if (target == null) {
            return;
        }
        lastFolder = target.getParentFile();
        try {
            Files.write(target.toPath(), bytes);
        } catch (IOException e) {
            problems.accept(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /**
     * Print a page: it is written to a file and opened in the system's browser, where the
     * print dialog comes up by itself.
     */
    @Override
    public void print(String html) {
        String script = "<script>window.addEventListener('load', function () { setTimeout(function () { window.print(); }, 150); });</script>";
        int at = html.toLowerCase(Locale.ROOT).lastIndexOf("</body>");
        String page = at >= 0 ? html.substring(0, at) + script + html.substring(at) : html + script;
        try {
            Path file = Files.createTempFile("warehousecube-print-", ".html");
            Files.writeString(file, page, StandardCharsets.UTF_8);
            file.toFile().deleteOnExit();
            services.showDocument(file.toUri().toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public boolean prefersDark() {
        return Theme.systemPrefersDark();
    }

    @Override
    public void applyTheme(boolean dark) {
        Theme.setDark(dark);
    }
}
