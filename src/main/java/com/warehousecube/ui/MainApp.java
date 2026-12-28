package com.warehousecube.ui;

import com.warehousecube.app.Backend;
import com.warehousecube.ui.kit.AppRoot;
import com.warehousecube.ui.kit.ConfirmHost;
import com.warehousecube.ui.kit.Theme;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.shell.AppShell;
import com.warehousecube.ui.shell.ScreenModule;
import com.warehousecube.ui.shell.WindowHost;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.FxLoop;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.wh.PhoneLink;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ServiceLoader;
import java.util.function.Consumer;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.image.Image;
import javafx.scene.paint.Color;
import javafx.stage.Stage;

/**
 * The application's window.
 *
 * <pre>{@code MainApp.launchWith(backend, args);}</pre>
 *
 * It opens one window, 1440 by 900 and maximized, never smaller than 1180 by 700, makes the
 * store on the backend it was given, lets every {@link ScreenModule} register its screens
 * and starts the store. A project file named as the first argument is opened at start-up.
 * Closing the window while the load has unsaved changes asks first.
 *
 * <p>Settings for development, as system properties: {@code warehousecube.window} =
 * {@code WIDTHxHEIGHT} opens the window at that size instead of maximized;
 * {@code warehousecube.downloads} = the address downloads are relative to, for a backend
 * that hands files over as downloads.
 */
public class MainApp extends Application {
    /** The name on message boxes of the system. */
    public static final String APP_NAME = "WarehouseCubeApp";

    private static Backend backend;
    private static String[] arguments = new String[0];
    private static Consumer<MainApp> onReady;
    private static MainApp current;

    private Stage stage;
    private Store store;
    private AppRoot root;
    private AppShell shell;
    private FxLoop loop;
    private volatile boolean closed;

    /** Start the application on a backend. Returns when the window has been closed. */
    public static void launchWith(Backend backend, String[] args) {
        MainApp.backend = backend;
        MainApp.arguments = args == null ? new String[0] : args.clone();
        Theme.readSystemTheme();
        Application.launch(MainApp.class, MainApp.arguments);
    }

    /** Be called on the interface thread once the window is showing (tests and snapshots). Set it before {@link #launchWith}. */
    public static void onReady(Consumer<MainApp> listener) {
        onReady = listener;
    }

    /** The running application, or null. */
    public static MainApp current() {
        return current;
    }

    public Stage stage() {
        return stage;
    }

    public Store store() {
        return store;
    }

    public AppRoot root() {
        return root;
    }

    public AppShell shell() {
        return shell;
    }

    @Override
    public void start(Stage stage) {
        if (backend == null) {
            throw new IllegalStateException("Start the application with MainApp.launchWith(backend, args)");
        }
        current = this;
        this.stage = stage;
        loop = new FxLoop();
        root = new AppRoot();
        WindowHost host = new WindowHost(stage, loop, getHostServices(), System.getProperty("warehousecube.downloads"),
                problem -> store.toasts().error("The file could not be saved", problem));
        store = new Store(backend, loop, host);
        for (ScreenModule module : ServiceLoader.load(ScreenModule.class)) {
            module.install(store);
        }
        shell = new AppShell(store, root);
        root.setContent(shell);
        root.toaster().follow(store.toasts());
        ConfirmHost.install(store, root);

        double width = 1440;
        double height = 900;
        boolean maximized = true;
        String size = System.getProperty("warehousecube.window");
        if (size != null && size.matches("\\d+x\\d+")) {
            width = Double.parseDouble(size.substring(0, size.indexOf('x')));
            height = Double.parseDouble(size.substring(size.indexOf('x') + 1));
            maximized = false;
        }
        Scene scene = new Scene(root, width, height, Color.web("#f6f7f8"));
        Theme.install(scene);
        stage.setScene(scene);
        stage.setMinWidth(1180);
        stage.setMinHeight(700);
        stage.setTitle(title(store.get()));
        try (InputStream in = MainApp.class.getResourceAsStream("/com/warehousecube/ui/icon.png")) {
            if (in != null) {
                stage.getIcons().add(new Image(in));
            }
        } catch (Exception e) {
            // the window does without its icon
        }
        store.select(MainApp::title).addListener((o, a, b) -> stage.setTitle(b));
        stage.setOnCloseRequest(e -> {
            if (store.get().dirty() && !confirmClose()) {
                e.consume();
            }
        });
        stage.setMaximized(maximized);
        stage.show();

        store.init().thenRun(x -> openFromCommandLine());
        watchSystemTheme();
        if (onReady != null) {
            onReady.accept(this);
        }
    }

    private static String title(AppState s) {
        return (s.dirty() ? "● " : "") + Docs.str(s.project(), "name", "") + " – WarehouseCube";
    }

    /** A project file given on the command line is opened, unless the backend already opened one. */
    private void openFromCommandLine() {
        AppState s = store.get();
        if (s.boot() == null || arguments.length == 0 || arguments[0].startsWith("-")) {
            return;
        }
        String already = Docs.str(s.boot(), "startup_project");
        if (already != null && !already.isEmpty()) {
            return;
        }
        try {
            Path file = Path.of(arguments[0]);
            if (Files.isRegularFile(file)) {
                store.openProject(file.toAbsolutePath().normalize().toString());
            }
        } catch (RuntimeException e) {
            // not a path: nothing to open
        }
    }

    private boolean confirmClose() {
        Alert alert = new Alert(Alert.AlertType.WARNING, "This load has changes that are not saved.\n\nClose without saving?", ButtonType.YES, ButtonType.NO);
        alert.setTitle(APP_NAME);
        alert.setHeaderText(null);
        alert.initOwner(stage);
        return alert.showAndWait().orElse(ButtonType.NO) == ButtonType.YES;
    }

    /** The system's choice between light and dark is looked at every few seconds, for the theme "system". */
    private void watchSystemTheme() {
        Thread t = new Thread(() -> {
            boolean was = Theme.systemPrefersDark();
            while (!closed) {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    return;
                }
                boolean now = Theme.readSystemTheme();
                if (now != was) {
                    was = now;
                    Platform.runLater(store::systemThemeChanged);
                }
            }
        }, "system-theme");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void stop() {
        closed = true;
        PhoneLink.closeAll();
        if (loop != null) {
            loop.shutdown();
        }
        current = null;
    }
}
