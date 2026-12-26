package com.warehousecube.ui.dev;

import com.warehousecube.app.Backend;
import com.warehousecube.ui.MainApp;
import com.warehousecube.ui.kit.Modal;
import com.warehousecube.ui.kit.Theme;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.shell.Sections;
import com.warehousecube.ui.state.Promise;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.util.Duration;

/**
 * Starts the window against the development server and goes through what the shell does:
 * the sections, the registry of screens and dialogs, the keyboard shortcuts, the
 * confirmation dialog, the project name, the theme. Prints one line per check and exits
 * with 0 when all of them held.
 *
 * <p>The backend's answers are passed through, except that it is made to look like the
 * desktop backend (which has file dialogs of its own) and that opening and saving are
 * refused, so that no file dialog of the system comes up.
 */
public final class ShellCheck {
    private static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());
    private static final List<Runnable> STEPS = new ArrayList<>();
    private static int failures;
    private static int centresMade;
    private static int centresAtStart;

    private ShellCheck() {
    }

    public static void main(String[] args) {
        System.setProperty("warehousecube.window", "1440x900");
        Backend real = new HttpBackend(DevMain.base());
        Backend backend = (method, params) -> {
            CALLS.add(method);
            if (method.equals("project_open") || method.equals("project_save")) {
                return "{\"ok\":false,\"error\":\"Refused by the check\"}";
            }
            String answer = real.call(method, params);
            return method.equals("bootstrap") ? answer.replace("\"desktop\": false", "\"desktop\": true") : answer;
        };
        MainApp.onReady(app -> waitFor(() -> app.store().get().boot() != null || app.store().get().bootError() != null, () -> {
            standIns();
            // the window was built with the application's own screens and makes the section anew from the stand-ins
            step(() -> centresAtStart = centresMade);
            script(app);
        }));
        MainApp.launchWith(backend, new String[0]);
        System.out.println(failures == 0 ? "ALL CHECKS PASSED" : failures + " CHECK(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    /**
     * Screens of the check's own in the places it looks at, and none for Freight. They are registered once the
     * window is there, because the application's screens register themselves while it starts and would
     * take these places again.
     */
    private static void standIns() {
        Sections.unregister("freight");
        Sections.register("pallets", store -> Tid.set(new Label("Pallets screen"), "check-pallets"));
        Sections.register(Sections.TRUCK_LEFT, () -> Tid.set(new Label("Left"), "check-left"));
        Sections.register(Sections.TRUCK_CENTER, () -> {
            centresMade++;
            return Tid.set(new Label("Centre"), "check-centre");
        });
        Sections.registerDialog("freight", store -> {
            Modal m = new Modal().tid("check-freight-dialog");
            m.header("Freight", null);
            return m;
        });
    }

    private static void script(MainApp app) {
        Store store = app.store();
        Scene scene = app.stage().getScene();
        String themeBefore = store.get().theme();
        step(() -> {
            check("the backend answered the start", store.get().boot() != null);
            check("window title", app.stage().getTitle().equals("Untitled load – WarehouseCube"));
            check("minimum size 1180 x 700", app.stage().getMinWidth() == 1180 && app.stage().getMinHeight() == 700);
            check("the window has its icon", !app.stage().getIcons().isEmpty());
            check("top bar and sections are shown", shown("top-bar") && shown("section-nav") && shown("section-truck-page"));
            check("every section has its tab", Store.SECTIONS.stream().allMatch(s -> shown("section-" + s.key())));
            check("the registered left panel is shown", shown("check-left"));
            check("tooltip of Save", "Save the project (Ctrl+S)".equals(Tip.textOf(Tid.find(scene, "save-button"))));
            check("tooltip of Open", "Open a project file (Ctrl+O)".equals(Tip.textOf(Tid.find(scene, "open-button"))));
            check("nothing is marked unsaved", ((Label) Tid.find(scene, "unsaved-indicator")).getText().isEmpty());
            click(scene, "toggle-left-panel");
        });
        step(() -> {
            check("the left panel is hidden by its rail button", !store.get().leftOpen() && !shown("check-left"));
            click(scene, "toggle-left-panel");
        });
        step(() -> {
            check("and shown again", store.get().leftOpen() && shown("check-left"));
            check("the middle of the Truck section stayed the same all along", centresMade == centresAtStart && shown("check-centre"));
            click(scene, "section-pallets");
        });
        step(() -> {
            check("a click on a tab changes the section", "pallets".equals(store.get().section()));
            check("the registered screen of the section is shown", shown("check-pallets") && !shown("section-truck-page"));
            click(scene, "section-freight");
        });
        step(() -> {
            check("a section without a screen shows only the shell", "freight".equals(store.get().section()) && !shown("check-pallets") && shown("top-bar"));
            click(scene, "section-truck");
        });
        step(() -> {
            CALLS.clear();
            key(scene, KeyCode.S, true, false);
        });
        step(() -> {
            check("Ctrl+S saves", CALLS.contains("project_save"));
            CALLS.clear();
            key(scene, KeyCode.O, true, false);
        });
        step(() -> {
            check("Ctrl+O opens", CALLS.contains("project_open"));
            TextField name = (TextField) Tid.find(scene, "project-name");
            name.requestFocus();
            name.setText("  Monday load  ");
            key(scene, KeyCode.ENTER, false, false);
        });
        step(() -> {
            check("the project name is committed on Enter, trimmed", "Monday load".equals(Docs.str(store.get().project(), "name")));
            check("the load is marked unsaved", store.get().dirty() && "● Unsaved changes".equals(((Label) Tid.find(scene, "unsaved-indicator")).getText()));
            check("the title shows it", app.stage().getTitle().equals("● Monday load – WarehouseCube"));
            store.openDialog("freight");
        });
        step(() -> {
            check("a dialog the state names is opened", shown("check-freight-dialog") && app.root().hasModal());
            key(scene, KeyCode.ESCAPE, false, false);
        });
        step(() -> {
            check("Escape closes it through the state", store.get().dialog() == null && !shown("check-freight-dialog"));
            Promise<Boolean> answer = store.ask("Sure?", "Really.", "Yes");
            answer.thenRun(ok -> check("Escape answers a question with no", !ok));
        });
        step(() -> {
            check("the question is shown", shown("confirm-dialog") && shown("confirm-ok") && shown("confirm-cancel"));
            check("the keyboard starts on Cancel", scene.getFocusOwner() == Tid.find(scene, "confirm-cancel"));
            CALLS.clear();
            key(scene, KeyCode.S, true, false);
        });
        step(() -> {
            check("Ctrl+S does nothing while a question is open", !CALLS.contains("project_save"));
            key(scene, KeyCode.ESCAPE, false, false);
        });
        step(() -> {
            check("the question is gone", store.get().confirm() == null && !shown("confirm-dialog"));
            Promise<Boolean> answer = store.ask("Sure?", null, "Yes", true);
            answer.thenRun(ok -> check("the confirming button answers yes", ok));
        });
        step(() -> click(scene, "confirm-ok"));
        step(() -> {
            check("the question is gone again", store.get().confirm() == null && !shown("confirm-dialog"));
            store.ask("Sure?", null, "Yes");
        });
        step(() -> key(scene, KeyCode.ENTER, false, false));
        step(() -> {
            check("Enter presses the button that has the keyboard (Cancel)", store.get().confirm() == null);
            click(scene, "theme-toggle");
        });
        step(() -> {
            boolean dark = "dark".equals(store.get().resolvedTheme());
            check("the theme button switches the theme", Theme.isDark() == dark && app.root().getStyleClass().contains("dark") == dark);
            click(scene, "theme-toggle");
        });
        step(() -> {
            store.toasts().success("Done");
            click(scene, "units-button");
        });
        step(() -> {
            check("a toast is on screen", Tid.find(scene, "toast") != null);
            check("the units popover opens", Tid.find("units-metric") != null && Tid.isShown(Tid.find("units-metric")));
            click(null, "units-metric");
        });
        step(() -> {
            check("Metric switches the units", "cm".equals(Store.lengthUnit(store.get())) && "kg".equals(Store.weightUnit(store.get())));
            click(null, "units-imperial");
        });
        step(() -> {
            check("Imperial switches back", "in".equals(Store.lengthUnit(store.get())) && "lb".equals(Store.weightUnit(store.get())));
            click(scene, "recent-button");
        });
        step(() -> {
            check("the recent menu opens", Tid.find("recent-menu") != null && Tid.isShown(Tid.find("recent-menu")));
            store.setTheme(themeBefore);
        });
        step(Platform::exit);
        runSteps(0);
    }

    private static void step(Runnable r) {
        STEPS.add(r);
    }

    private static void runSteps(int at) {
        if (at >= STEPS.size()) {
            return;
        }
        try {
            STEPS.get(at).run();
        } catch (Throwable t) {
            failures++;
            System.out.println("FAILED  step " + at + " threw " + t);
            t.printStackTrace(System.out);
        }
        PauseTransition p = new PauseTransition(Duration.millis(450));
        p.setOnFinished(e -> runSteps(at + 1));
        p.play();
    }

    private static void waitFor(java.util.function.BooleanSupplier ready, Runnable then) {
        PauseTransition p = new PauseTransition(Duration.millis(150));
        p.setOnFinished(e -> {
            if (ready.getAsBoolean()) {
                then.run();
            } else {
                waitFor(ready, then);
            }
        });
        p.play();
    }

    private static void check(String what, boolean ok) {
        if (!ok) {
            failures++;
        }
        System.out.println((ok ? "ok      " : "FAILED  ") + what);
    }

    private static boolean shown(String id) {
        return Tid.isShown(Tid.find(id));
    }

    private static void click(Scene scene, String id) {
        Node node = scene == null ? Tid.find(id) : Tid.find(scene, id);
        if (node == null) {
            failures++;
            System.out.println("FAILED  nothing to click: " + id);
            return;
        }
        if (node instanceof ButtonBase b) {
            b.fire();
        } else {
            Snapshot.click(node);
        }
    }

    private static void key(Scene scene, KeyCode code, boolean ctrl, boolean shift) {
        Node target = scene.getFocusOwner() != null ? scene.getFocusOwner() : scene.getRoot();
        Event.fireEvent(target, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, ctrl, false, false));
    }
}
