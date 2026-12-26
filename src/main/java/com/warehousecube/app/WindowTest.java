package com.warehousecube.app;

import com.warehousecube.io.Storage;
import com.warehousecube.ui.MainApp;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.util.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.ConditionalFeature;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.SubScene;
import javafx.scene.control.Labeled;
import javafx.scene.text.Text;

/**
 * Checks, in the real window, that the interface loaded and reached the backend, then closes
 * the window: the start-up answer has arrived ({@code ready}), the Optimize button is there
 * ({@code optimize}), the 3D view is there ({@code canvas}) and the computer can draw it
 * ({@code webgl}). Up to a minute is given for that. The result also carries the window's
 * {@code title}, the first 300 characters of its {@code text} and the {@code app_version}.
 */
final class WindowTest {
    private final Map<String, Object> result = new LinkedHashMap<>();

    WindowTest() {
        result.put("ok", false);
    }

    /** Called on the interface thread once the window is showing. */
    void start(MainApp app) {
        Thread t = new Thread(() -> watch(app), "window-test");
        t.setDaemon(true);
        t.start();
    }

    boolean passed() {
        return Boolean.TRUE.equals(result.get("ok"));
    }

    void write(Path out) throws IOException {
        Files.writeString(out, Json.dumps(result, Json.style().indent(1)), StandardCharsets.UTF_8);
    }

    private void watch(MainApp app) {
        try {
            Map<String, Object> state = new LinkedHashMap<>();
            long end = System.currentTimeMillis() + 60_000;
            while (System.currentTimeMillis() < end) {
                Thread.sleep(1000);
                CompletableFuture<Map<String, Object>> looked = new CompletableFuture<>();
                Platform.runLater(() -> {
                    try {
                        looked.complete(look(app));
                    } catch (RuntimeException e) {
                        Map<String, Object> failed = new LinkedHashMap<>();
                        failed.put("error", String.valueOf(e));
                        looked.complete(failed);
                    }
                });
                state = looked.get(30, TimeUnit.SECONDS);
                if (Boolean.TRUE.equals(state.get("ready")) && Boolean.TRUE.equals(state.get("optimize"))) {
                    break;
                }
            }
            synchronized (result) {
                result.putAll(state);
                result.put("ok", Boolean.TRUE.equals(state.get("ready")) && Boolean.TRUE.equals(state.get("optimize"))
                        && Boolean.TRUE.equals(state.get("webgl")));
                result.put("app_version", Storage.APP_VERSION);
            }
        } catch (Exception e) {
            synchronized (result) {
                result.put("error", String.valueOf(e));
            }
        } finally {
            // closed by the program itself, the window does not ask about unsaved changes
            Platform.runLater(() -> app.stage().close());
        }
    }

    private static Map<String, Object> look(MainApp app) {
        Map<String, Object> state = new LinkedHashMap<>();
        Parent root = app.stage().getScene().getRoot();
        state.put("ready", app.store().get().boot() != null);
        state.put("optimize", Tid.find(root, "optimize-button") != null);
        state.put("canvas", has3d(root));
        state.put("webgl", Platform.isSupported(ConditionalFeature.SCENE3D));
        state.put("title", app.stage().getTitle());
        StringBuilder text = new StringBuilder();
        collect(root, text);
        state.put("text", text.length() > 300 ? text.substring(0, 300) : text.toString());
        return state;
    }

    private static boolean has3d(Node node) {
        if (node instanceof SubScene) {
            return true;
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                if (has3d(child)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void collect(Node node, StringBuilder text) {
        if (text.length() > 300 || !node.isVisible()) {
            return;
        }
        if (node instanceof Text t && !t.getText().isBlank()) {
            text.append(t.getText()).append('\n');
        } else if (node instanceof Labeled l && l.getText() != null && !l.getText().isBlank()) {
            text.append(l.getText()).append('\n');
        } else if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                collect(child, text);
            }
        }
    }
}
