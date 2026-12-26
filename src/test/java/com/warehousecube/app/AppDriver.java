package com.warehousecube.app;

import com.warehousecube.io.Storage;
import com.warehousecube.ui.MainApp;
import com.warehousecube.ui.dev.Snapshot;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.state.Store;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Labeled;
import javafx.scene.control.TextInputControl;
import javafx.scene.text.Text;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * The complete application as {@link Launcher} starts it (the backend in the same process, the
 * system's file dialogs, the data folder of {@code WAREHOUSECUBE_DATA_DIR}), driven by a list of
 * steps: each step does something on the interface thread and the next one runs when its
 * condition holds. Used by {@link AppTour} and {@link AppLoad}.
 *
 * <p>While the steps run, a timer that fires on every pulse of the interface thread measures how
 * long the thread was away between two pulses: {@link #phase(String)} starts a measurement and
 * prints the one before.
 */
final class AppDriver {
    private record Step(String name, Runnable action, BooleanSupplier until, long timeoutMillis) {
    }

    private final List<Step> steps = new ArrayList<>();
    private final Path out;
    int failures;
    MainApp app;
    Store store;
    Scene scene;

    private String phase;
    private long phaseStart;
    private long lastPulse;
    private double worstGap;
    private long pulses;

    AppDriver(Path out) {
        this.out = out;
    }

    /** Start the application with this project file (or none) and run the steps {@code script} adds; returns when the window closed. */
    void run(String project, Consumer<AppDriver> script) {
        if (System.getenv("WAREHOUSECUBE_DATA_DIR") == null) {
            throw new IllegalStateException("Set WAREHOUSECUBE_DATA_DIR to a scratch folder: the user's own settings must not be touched");
        }
        if (System.getProperty("warehousecube.window") == null) {
            System.setProperty("warehousecube.window", "1440x900");
        }
        Api api = new Api(true);
        api.setStartupProject(project == null ? null : Storage.resolved(project));
        api.setDirty(false);
        api.setWindow(new FxDesktop());
        MainApp.onReady(started -> {
            app = started;
            store = started.store();
            scene = started.stage().getScene();
            new AnimationTimer() {
                @Override
                public void handle(long now) {
                    if (lastPulse != 0) {
                        worstGap = Math.max(worstGap, (now - lastPulse) / 1e6);
                    }
                    lastPulse = now;
                    pulses++;
                }
            }.start();
            script.accept(this);
            step("close", Platform::exit, () -> true);
            next(0);
        });
        try {
            MainApp.launchWith(api, project == null ? new String[0] : new String[] {project});
        } finally {
            api.shutdown();
        }
    }

    void step(String name, Runnable action, BooleanSupplier until) {
        step(name, action, until, 120_000);
    }

    void step(String name, Runnable action, BooleanSupplier until, long timeoutMillis) {
        steps.add(new Step(name, action, until, timeoutMillis));
    }

    /** A step that only waits this long. */
    void rest(long millis) {
        long[] since = new long[1];
        step("rest", () -> since[0] = System.nanoTime(), () -> System.nanoTime() - since[0] >= millis * 1_000_000L);
    }

    private void next(int at) {
        if (at >= steps.size()) {
            return;
        }
        Step step = steps.get(at);
        try {
            step.action().run();
        } catch (Throwable t) {
            failures++;
            System.out.println("FAILED  step \"" + step.name() + "\" threw " + t);
            t.printStackTrace(System.out);
        }
        await(step, System.nanoTime(), () -> pause(120, () -> next(at + 1)));
    }

    private void await(Step step, long since, Runnable then) {
        pause(40, () -> {
            boolean ok;
            try {
                ok = step.until().getAsBoolean();
            } catch (Throwable t) {
                ok = false;
            }
            if (ok) {
                then.run();
            } else if (System.nanoTime() - since > step.timeoutMillis() * 1_000_000L) {
                failures++;
                System.out.println("FAILED  nothing came of: " + step.name());
                snap("failed-" + step.name().replaceAll("[^A-Za-z0-9]+", "-"));
                then.run();
            } else {
                await(step, since, then);
            }
        });
    }

    private static void pause(long millis, Runnable then) {
        PauseTransition p = new PauseTransition(Duration.millis(millis));
        p.setOnFinished(e -> then.run());
        p.play();
    }

    void check(String what, boolean ok) {
        if (!ok) {
            failures++;
        }
        System.out.println((ok ? "ok      " : "FAILED  ") + what);
    }

    /** End the measurement that runs and start one under this name (null: none). */
    void phase(String name) {
        if (phase != null) {
            System.out.println(String.format(java.util.Locale.ROOT, "MEASURE %s: %.1f s, %d pulses of the interface thread, longest pause between two %.0f ms",
                    phase, (System.nanoTime() - phaseStart) / 1e9, pulses, worstGap));
        }
        phase = name;
        phaseStart = System.nanoTime();
        worstGap = 0;
        pulses = 0;
    }

    double worstGap() {
        return worstGap;
    }

    // ------------------------------------------------------------------ eyes

    /** A picture of the window, of every floating window, and the words on screen next to it. */
    void snap(String name) {
        Snapshot.write(scene, out.resolve(name + ".png"));
        int n = 0;
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w != app.stage() && w.isShowing() && w.getScene() != null) {
                n++;
                Snapshot.write(w.getScene(), out.resolve(name + "-float-" + n + ".png"));
            }
        }
        try {
            Files.createDirectories(out);
            Files.writeString(out.resolve(name + ".txt"), words(scene.getRoot()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            System.out.println("The words of " + name + " could not be written: " + e);
        }
    }

    Node find(String id) {
        Node best = null;
        for (Node n : Tid.findAll(scene, id)) {
            if (Tid.isShown(n)) {
                best = n;
            }
        }
        return best;
    }

    boolean shown(String id) {
        return find(id) != null;
    }

    String sceneWords() {
        return words(scene.getRoot());
    }

    /** The words on a node in the order of the tree, one per line. */
    static String words(Node node) {
        StringBuilder sb = new StringBuilder();
        collect(node, sb);
        return sb.toString();
    }

    private static void collect(Node node, StringBuilder sb) {
        if (!node.isVisible()) {
            return;
        }
        if (node instanceof TextInputControl t) {
            sb.append('[').append(t.getText() == null ? "" : t.getText()).append("]\n");
        } else if (node instanceof Labeled l) {
            if (l.getText() != null && !l.getText().isBlank()) {
                sb.append(l.getText()).append('\n');
            }
            if (l.getGraphic() != null) {
                collect(l.getGraphic(), sb);
            }
        } else if (node instanceof Text t) {
            if (!t.getText().isBlank()) {
                sb.append(t.getText()).append('\n');
            }
        } else if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                collect(child, sb);
            }
        }
    }
}
