package com.warehousecube.app;

import com.warehousecube.io.Storage;
import com.warehousecube.ui.MainApp;
import java.awt.GraphicsEnvironment;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import javax.swing.JOptionPane;

/**
 * The desktop application: one window showing the interface, with the backend in the same
 * process. There is no server and no open port. Optimizations run in a background job that is
 * started on demand and stopped with the application.
 *
 * <pre>
 * WarehouseCubeApp.exe                         start the application
 * WarehouseCubeApp.exe load.warehousecube      start and open a project
 * WarehouseCubeApp.exe --self-test OUT.json    run the backend end to end without a window (build check)
 * WarehouseCubeApp.exe --window-test OUT.json  open the window, check that the interface loaded, close
 * </pre>
 *
 * Nothing is written to the console, which the installed program does not have: what goes
 * wrong at start-up is appended to {@code errors.log} in the data folder and shown in a
 * message box.
 */
public final class Launcher {
    public static final String APP_NAME = "WarehouseCubeApp";

    private Launcher() {
    }

    public static void main(String[] args) {
        if (args.length == 2 && args[0].equals("--self-test")) {
            System.exit(SelfTest.run(args[1]));
        }
        String testOut = args.length == 2 && args[0].equals("--window-test") ? args[1] : null;
        int code;
        try {
            code = run(startupProject(args, testOut), testOut, args);
        } catch (Exception | LinkageError e) {
            logStartUp(e);
            messageBox(APP_NAME + " could not start.\n\n" + (e.getMessage() == null ? e.toString() : e.getMessage()));
            code = 1;
        }
        System.exit(code);
    }

    /** The project file named as the first argument, when there is such a file. */
    static String startupProject(String[] args, String testOut) {
        if (testOut != null || args.length == 0 || args[0].startsWith("-")) {
            return null;
        }
        try {
            Path file = Path.of(args[0]);
            return Files.isRegularFile(file) ? Storage.resolved(file.toString()) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Open the window and return when it has been closed. */
    private static int run(String startup, String testOut, String[] args) throws Exception {
        Api api = new Api(true);
        api.setStartupProject(startup);
        api.setDirty(false);
        api.setWindow(new FxDesktop());
        WindowTest test = null;
        if (testOut != null) {
            if (System.getProperty("warehousecube.window") == null) {
                System.setProperty("warehousecube.window", "1440x900");
            }
            test = new WindowTest();
            MainApp.onReady(test::start);
        }
        try {
            MainApp.launchWith(api, testOut != null ? new String[0] : args);
        } finally {
            api.shutdown();
        }
        if (test != null) {
            test.write(Path.of(testOut));
            return test.passed() ? 0 : 1;
        }
        return 0;
    }

    private static void logStartUp(Throwable e) {
        try {
            StringWriter stack = new StringWriter();
            e.printStackTrace(new PrintWriter(stack));
            Files.writeString(Storage.dataDir().resolve("errors.log"), "\n--- start-up\n" + stack, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {
            // without a log the message box still says what happened
        }
    }

    /** A message box that also works when the window does not. */
    private static void messageBox(String text) {
        try {
            if (!GraphicsEnvironment.isHeadless()) {
                JOptionPane.showMessageDialog(null, text, APP_NAME, JOptionPane.ERROR_MESSAGE);
                return;
            }
        } catch (RuntimeException | LinkageError e) {
            // fall through to the last resort
        }
        if (System.console() != null) {
            System.err.println(text);
        }
    }
}
