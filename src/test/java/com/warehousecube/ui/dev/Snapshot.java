package com.warehousecube.ui.dev;

import com.warehousecube.ui.MainApp;
import com.warehousecube.ui.kit.AlertModal;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.image.WritableImage;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Window;
import javafx.util.Duration;
import javax.imageio.ImageIO;

/**
 * Starts the application against the development server, writes a picture of the window to
 * {@code target-ui/snapshots/<name>.png} and exits.
 *
 * <pre>
 * Snapshot [--name shell] [--size 1440x900] [--theme light|dark] [--section pallets]
 *          [--open file.warehousecube] [--wait 800] [--click test-id]... [--hover test-id]...
 *          [--show gallery|confirm|toasts|drop|modal|alert|dirty]...
 * </pre>
 *
 * {@code --click} presses the control with that test identifier and {@code --hover} points
 * at it (several are done in order, clicks first); {@code --show} puts something on screen
 * that needs no screen of its own: the gallery of all controls, the confirmation dialog,
 * the toasts, the overlay for a dragged file, a dialog, a question, a load with unsaved
 * changes. The folder is the system property {@code warehousecube.snapshots}
 * ({@code target-ui/snapshots} when not given). Menus, popovers and tooltips float in
 * windows of their own: each that is open is written to a picture of its own,
 * {@code <name>-float-1.png} and so on.
 */
public final class Snapshot {
    private Snapshot() {
    }

    public static void main(String[] args) {
        String name = "shell";
        String size = "1440x900";
        String theme = null;
        String section = null;
        String open = null;
        long wait = 800;
        List<String> clicks = new ArrayList<>();
        List<String> shows = new ArrayList<>();
        List<String> hovers = new ArrayList<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            String v = args[i + 1];
            switch (args[i]) {
                case "--name" -> name = v;
                case "--size" -> size = v;
                case "--theme" -> theme = v;
                case "--section" -> section = v;
                case "--open" -> open = v;
                case "--wait" -> wait = Long.parseLong(v);
                case "--click" -> clicks.add(v);
                case "--show" -> shows.add(v);
                case "--hover" -> hovers.add(v);
                default -> throw new IllegalArgumentException("Unknown option " + args[i]);
            }
        }
        System.setProperty("warehousecube.window", size);
        System.setProperty("warehousecube.downloads", DevMain.base());
        Path out = Path.of(System.getProperty("warehousecube.snapshots", "target-ui/snapshots"), name + ".png");
        String fTheme = theme;
        String fSection = section;
        long fWait = wait;
        MainApp.onReady(app -> whenStarted(app, 0, () -> {
            Store store = app.store();
            if (fTheme != null) {
                store.setTheme(fTheme);
            }
            if (fSection != null) {
                store.setSection(fSection);
            }
            for (String show : shows) {
                show(app, show);
            }
            later(300, () -> clickAll(app, clicks, 0, () -> {
                for (String id : hovers) {
                    Node node = Tid.find(id);
                    if (node == null) {
                        System.err.println("Nothing on screen has the test identifier " + id);
                    } else {
                        node.fireEvent(mouse(MouseEvent.MOUSE_ENTERED));
                    }
                }
                later(fWait, () -> {
                    write(app.stage().getScene(), out);
                    int n = 0;
                    for (Window w : List.copyOf(Window.getWindows())) {
                        if (w != app.stage() && w.isShowing() && w.getScene() != null) {
                            n++;
                            write(w.getScene(), out.resolveSibling(out.getFileName().toString().replace(".png", "-float-" + n + ".png")));
                        }
                    }
                    Platform.exit();
                });
            }));
        }));
        MainApp.launchWith(new HttpBackend(DevMain.base()), open == null ? new String[0] : new String[] {open});
        System.exit(0);
    }

    private static void whenStarted(MainApp app, int tries, Runnable then) {
        AppState s = app.store().get();
        if ((s.boot() != null && s.busy() == null) || s.bootError() != null || tries > 100) {
            later(200, then);
        } else {
            later(100, () -> whenStarted(app, tries + 1, then));
        }
    }

    private static void clickAll(MainApp app, List<String> ids, int at, Runnable then) {
        if (at >= ids.size()) {
            then.run();
            return;
        }
        Node node = Tid.find(ids.get(at));
        if (node == null) {
            System.err.println("Nothing on screen has the test identifier " + ids.get(at));
        } else {
            click(node);
        }
        later(400, () -> clickAll(app, ids, at + 1, then));
    }

    /** Press a control as the mouse does. */
    public static void click(Node node) {
        if (node instanceof javafx.scene.control.ButtonBase b) {
            b.fire();
            return;
        }
        node.fireEvent(mouse(MouseEvent.MOUSE_CLICKED));
    }

    private static MouseEvent mouse(javafx.event.EventType<MouseEvent> type) {
        return new MouseEvent(type, 1, 1, 1, 1, MouseButton.PRIMARY, 1, false, false, false, false, type == MouseEvent.MOUSE_PRESSED, false, false,
                true, false, true, null);
    }

    private static void show(MainApp app, String what) {
        Store store = app.store();
        switch (what) {
            case "gallery" -> app.root().setContent(KitGallery.build(store));
            case "confirm" -> store.ask("Delete the truck?", "Its plan is deleted with it. This cannot be undone.", "Delete", true);
            case "toasts" -> {
                store.toasts().success("Project saved", "C:\\Loads\\Monday.warehousecube");
                store.toasts().error("The file could not be read");
                store.toasts().info("Nothing to plan yet");
            }
            case "drop" -> app.shell().previewDrop(true);
            case "dirty" -> store.setName("Monday load");
            case "modal" -> KitGallery.sampleDialog().open(app.root());
            case "alert" -> new AlertModal("Start a new project?", "The changes of this load are not saved.").action("Start new", () -> { }).open(app.root());
            default -> throw new IllegalArgumentException("Nothing to show under the name " + what);
        }
    }

    private static void later(long millis, Runnable task) {
        PauseTransition p = new PauseTransition(Duration.millis(Math.max(1, millis)));
        p.setOnFinished(e -> task.run());
        p.play();
    }

    /** Write a picture of a scene as a PNG file. Interface thread only. */
    public static void write(Scene scene, Path file) {
        try {
            scene.setFill(scene.getFill() == null ? javafx.scene.paint.Color.TRANSPARENT : scene.getFill());
            WritableImage image = scene.snapshot(null);
            Files.createDirectories(file.toAbsolutePath().getParent());
            File target = file.toFile();
            ImageIO.write(SwingFXUtils.fromFXImage(image, null), "png", target);
            System.out.println("Snapshot written: " + target.getAbsolutePath());
        } catch (Exception e) {
            System.err.println("The snapshot could not be written: " + e);
        }
    }
}
