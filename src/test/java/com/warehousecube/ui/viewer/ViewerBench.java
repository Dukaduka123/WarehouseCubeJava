package com.warehousecube.ui.viewer;

import static com.warehousecube.ui.state.FakeBackend.ok;

import com.warehousecube.ui.kit.Theme;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.state.FakeBackend;
import com.warehousecube.ui.state.FakeHost;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.state.TestLoop;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Scene;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.util.Duration;
import javax.imageio.ImageIO;

/**
 * Measures the 3D view with a large load: how long the freight takes to build, what one step
 * of the loading sequence costs, and the time between frames while the camera turns and
 * while the sequence plays. Prints the figures, writes pictures to the snapshot folder and exits.
 *
 * <pre>
 * ViewerBench [units]      (10000 when not given)
 * </pre>
 */
public final class ViewerBench {
    private ViewerBench() {
    }

    private static List<Map<String, Object>> lines(int count) {
        List<Map<String, Object>> lines = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            lines.add(Project.newLine(Docs.of("id", "f" + i, "sku", String.format(Locale.ROOT, "SKU-%04d", 1000 + i), "name", "Carton " + i, "quantity", 250L,
                    "length_cm", 20L, "width_cm", 20L, "height_cm", 22L)));
        }
        return lines;
    }

    /** A trailer filled from the front wall, row by row and layer by layer, in loading order. */
    private static List<Map<String, Object>> placements(int count, int lineCount) {
        List<Map<String, Object>> out = new ArrayList<>(count);
        long step = 0;
        for (int ix = 0; ix < 80 && step < count; ix++) {
            for (int iz = 0; iz < 12 && step < count; iz++) {
                for (int iy = 0; iy < 12 && step < count; iy++) {
                    step++;
                    out.add(Docs.of("step", step, "line", (long) ((ix * 7 + iz) % lineCount), "unit", step, "x", ix * 20.0, "y", iy * 20.8, "z", iz * 22.5,
                            "l", 20.0, "w", 20.8, "h", 22.5, "turn", "none", "support", 1.0, "on", Docs.listOf(), "access", "clear"));
                }
            }
        }
        return out;
    }

    public static void main(String[] args) {
        int count = args.length > 0 ? Integer.parseInt(args[0]) : 10000;
        Platform.startup(() -> run(count));
    }

    private static void run(int count) {
        TestLoop loop = new TestLoop();
        FakeBackend backend = new FakeBackend();
        backend.on("bootstrap", p -> ok("app_version", "1.1.1", "desktop", true, "custom_trucks", Docs.listOf(), "recent", Docs.listOf(),
                "default_settings", Docs.of("mode", "quick"), "prefs", Docs.of("theme", "light")));
        Store store = new Store(backend, loop, new FakeHost(loop));
        store.init();
        loop.run();

        Map<String, Object> truck = Docs.of("id", "t1", "name", "53 ft dry van", "length_cm", 1600.2, "width_cm", 251.46, "height_cm", 274.32,
                "door_width_cm", 248.92, "door_height_cm", 269.24);
        List<Map<String, Object>> lines = lines(40);
        long t0 = System.nanoTime();
        List<Map<String, Object>> placed = placements(count, lines.size());
        double made = (System.nanoTime() - t0) / 1e6;

        TrailerViewer viewer = new TrailerViewer(store);
        StackPane root = new StackPane(viewer);
        Scene scene = new Scene(root, 1200, 800);
        Theme.install(scene);
        Stage stage = new Stage();
        stage.setScene(scene);
        stage.show();

        viewer.truck(truck).lines(lines).placements(placed).upTo(placed.size()).loadLength(1600.0);
        t0 = System.nanoTime();
        viewer.flush();
        double first = (System.nanoTime() - t0) / 1e6;
        SceneView view = viewer.scene();
        System.out.printf(Locale.ROOT, "units                         %d (made in %.0f ms)%n", placed.size(), made);
        System.out.printf(Locale.ROOT, "first build, everything       %.1f ms (meshes of the freight alone %.1f ms)%n", first, view.lastBuildMillis());
        System.out.printf(Locale.ROOT, "drawn with                    %d triangles in %d meshes%n", view.triangles(), view.meshes());

        List<Runnable> steps = new ArrayList<>();
        steps.add(() -> {
            // one step back and forth in the loading sequence, many times
            double worst = 0;
            double sum = 0;
            int built = 0;
            int n = placed.size();
            for (int i = 1; i <= 200; i++) {
                viewer.upTo(n - i);
                long a = System.nanoTime();
                viewer.flush();
                double ms = (System.nanoTime() - a) / 1e6;
                worst = Math.max(worst, ms);
                sum += ms;
                built = Math.max(built, view.lastBuiltBatches());
            }
            System.out.printf(Locale.ROOT, "one step of the sequence      %.2f ms on average, %.2f ms at worst, at most %d mesh(es) rebuilt%n", sum / 200, worst, built);
            viewer.upTo(n);
            viewer.flush();
            long a = System.nanoTime();
            store.setViewer(Docs.of("colorBy", "stop"));
            viewer.flush();
            System.out.printf(Locale.ROOT, "another colouring             %.1f ms (%d meshes rebuilt)%n", (System.nanoTime() - a) / 1e6, view.lastBuiltBatches());
            a = System.nanoTime();
            store.setViewer(Docs.of("colorBy", "sku", "labels", true));
            viewer.flush();
            System.out.printf(Locale.ROOT, "labels on                     %.1f ms (%d meshes rebuilt, %d triangles)%n", (System.nanoTime() - a) / 1e6,
                    view.lastBuiltBatches(), view.triangles());
            a = System.nanoTime();
            store.setViewer(Docs.of("labels", false, "outlines", false));
            viewer.flush();
            System.out.printf(Locale.ROOT, "outlines off                  %.1f ms (%d triangles)%n", (System.nanoTime() - a) / 1e6, view.triangles());
            store.setViewer(Docs.of("outlines", true));
            viewer.flush();
            a = System.nanoTime();
            int at = view.unitAt(600, 400);
            System.out.printf(Locale.ROOT, "finding the unit at a point   %.3f ms (unit %d)%n", (System.nanoTime() - a) / 1e6, at);
        });
        steps.add(() -> frames("turning the camera", 180, i -> {
            javafx.geometry.Point2D p = view.localToScene(300 + i * 3, 300);
            if (i == 0) {
                view.fireEvent(mouse(MouseEvent.MOUSE_PRESSED, p.getX(), p.getY()));
            } else {
                view.fireEvent(mouse(MouseEvent.MOUSE_DRAGGED, p.getX(), p.getY()));
            }
        }, () -> next(steps)));
        steps.add(() -> {
            javafx.geometry.Point2D p = view.localToScene(900, 300);
            view.fireEvent(mouse(MouseEvent.MOUSE_RELEASED, p.getX(), p.getY()));
            int n = placed.size();
            frames("playing the sequence, a unit a frame", 180, i -> viewer.upTo(n - 180 + i), () -> next(steps));
        });
        steps.add(() -> {
            viewer.view("iso");
            viewer.upTo(placed.size());
            viewer.flush();
            later(600, () -> next(steps));
        });
        steps.add(() -> {
            try {
                Path folder = Path.of(System.getProperty("warehousecube.snapshots", "target-viewer/snapshots"));
                Files.createDirectories(folder);
                ImageIO.write(SwingFXUtils.fromFXImage(scene.snapshot(null), null), "png", new File(folder.toFile(), "bench-" + placed.size() + ".png"));
                long a = System.nanoTime();
                String png = viewer.capturePng();
                double ms = (System.nanoTime() - a) / 1e6;
                byte[] bytes = Base64.getDecoder().decode(png.substring(png.indexOf(',') + 1));
                Files.write(folder.resolve("bench-" + placed.size() + "-capture.png"), bytes);
                java.awt.image.BufferedImage image = ImageIO.read(folder.resolve("bench-" + placed.size() + "-capture.png").toFile());
                System.out.printf(Locale.ROOT, "picture for the exports       %d x %d pixels for a view of %.0f x %.0f at screen scale %.2f, %.0f ms%n", image.getWidth(),
                        image.getHeight(), viewer.getWidth(), viewer.getHeight(), stage.getOutputScaleX(), ms);
            } catch (Exception e) {
                System.out.println("The pictures could not be written: " + e);
            }
            Platform.exit();
        });
        later(800, () -> next(steps));
    }

    private static void next(List<Runnable> steps) {
        if (!steps.isEmpty()) {
            steps.remove(0).run();
            if (!steps.isEmpty() && steps.size() == 4) {
                later(300, () -> next(steps));
            }
        }
    }

    /** Do something on every frame and report the time between frames. */
    private static void frames(String what, int count, java.util.function.IntConsumer each, Runnable then) {
        long[] last = {0};
        int[] i = {0};
        List<Double> gaps = new ArrayList<>();
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (last[0] != 0) {
                    gaps.add((now - last[0]) / 1e6);
                }
                last[0] = now;
                if (i[0] >= count) {
                    stop();
                    List<Double> sorted = new ArrayList<>(gaps);
                    sorted.sort(null);
                    double sum = 0;
                    for (double g : gaps) {
                        sum += g;
                    }
                    System.out.printf(Locale.ROOT, "%-29s %.1f ms between frames on average (%.0f a second), median %.1f, 95%% under %.1f, worst %.1f%n", what,
                            sum / gaps.size(), 1000 * gaps.size() / sum, sorted.get(sorted.size() / 2), sorted.get((int) (sorted.size() * 0.95)),
                            sorted.get(sorted.size() - 1));
                    then.run();
                    return;
                }
                each.accept(i[0]++);
            }
        }.start();
    }

    private static MouseEvent mouse(javafx.event.EventType<MouseEvent> type, double x, double y) {
        return new MouseEvent(type, x, y, x, y, MouseButton.PRIMARY, 1, false, false, false, false, true, false, false, true, false, type != MouseEvent.MOUSE_DRAGGED,
                null);
    }

    private static void later(long millis, Runnable task) {
        PauseTransition p = new PauseTransition(Duration.millis(millis));
        p.setOnFinished(e -> task.run());
        p.play();
    }
}
