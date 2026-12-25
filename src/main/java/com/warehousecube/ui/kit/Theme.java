package com.warehousecube.ui.kit;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.text.Font;

/**
 * The style sheet, the fonts and the light or dark theme.
 *
 * <p>Every scene of the application gets the style sheet with {@link #install(Scene)};
 * whatever floats over the window in a window of its own (menus, popovers, tooltips) gets
 * it with {@link #install(Parent)}. Switching the theme reaches all of them.
 */
public final class Theme {
    /** The family names of the bundled font, by weight. */
    public static final String FONT = "Geist";
    public static final String FONT_MEDIUM = "Geist Medium";
    public static final String FONT_SEMIBOLD = "Geist SemiBold";
    /** The same font with digits of equal width, for columns of numbers. */
    public static final String FONT_TNUM = "Geist Tnum";

    private static final String[] FONT_FILES = {
        "Geist-Regular.ttf", "Geist-Medium.ttf", "Geist-SemiBold.ttf", "Geist-Bold.ttf",
        "GeistTnum-Regular.ttf", "GeistTnum-Medium.ttf", "GeistTnum-SemiBold.ttf", "GeistTnum-Bold.ttf",
    };
    private static final Set<Parent> ROOTS = Collections.newSetFromMap(new WeakHashMap<>());
    private static final ReadOnlyBooleanWrapper DARK = new ReadOnlyBooleanWrapper(false);
    private static boolean fontsLoaded;
    private static volatile boolean systemDark;

    private Theme() {
    }

    /** The address of the style sheet. */
    public static String stylesheet() {
        return Theme.class.getResource("/com/warehousecube/ui/theme.css").toExternalForm();
    }

    /** Load the bundled fonts. Done once; later calls do nothing. */
    public static synchronized void loadFonts() {
        if (fontsLoaded) {
            return;
        }
        fontsLoaded = true;
        for (String file : FONT_FILES) {
            try (InputStream in = Theme.class.getResourceAsStream("/com/warehousecube/ui/fonts/" + file)) {
                if (in == null || Font.loadFont(in, 14) == null) {
                    System.err.println("Font not loaded: " + file);
                }
            } catch (Exception e) {
                System.err.println("Font not loaded: " + file + " (" + e + ")");
            }
        }
    }

    /** Give a scene the fonts, the style sheet and the current theme. */
    public static void install(Scene scene) {
        loadFonts();
        String sheet = stylesheet();
        if (!scene.getStylesheets().contains(sheet)) {
            scene.getStylesheets().add(sheet);
        }
        track(scene.getRoot());
        scene.rootProperty().addListener((o, a, b) -> {
            if (b != null) {
                track(b);
            }
        });
    }

    /** Give the root of a floating window the style sheet and the current theme. */
    public static void install(Parent root) {
        loadFonts();
        String sheet = stylesheet();
        if (!root.getStylesheets().contains(sheet)) {
            root.getStylesheets().add(sheet);
        }
        if (!root.getStyleClass().contains("root")) {
            root.getStyleClass().add("root");
        }
        track(root);
    }

    private static void track(Parent root) {
        ROOTS.add(root);
        Ui.toggleCls(root, "dark", DARK.get());
    }

    /** Switch every window to the dark or the light theme. */
    public static void setDark(boolean dark) {
        DARK.set(dark);
        for (Parent root : Set.copyOf(ROOTS)) {
            Ui.toggleCls(root, "dark", dark);
        }
    }

    public static boolean isDark() {
        return DARK.get();
    }

    /** Whether the dark theme is on screen. */
    public static ReadOnlyBooleanProperty darkProperty() {
        return DARK.getReadOnlyProperty();
    }

    /** Does the system ask for dark windows? The answer of the last {@link #readSystemTheme()}. */
    public static boolean systemPrefersDark() {
        return systemDark;
    }

    /**
     * Ask the system whether it wants dark windows and remember the answer. Starts a small
     * program and waits for it: not for the interface thread. Returns the answer.
     */
    public static boolean readSystemTheme() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        boolean dark = false;
        try {
            if (os.contains("win")) {
                String out = run("reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "/v", "AppsUseLightTheme");
                dark = out.contains("0x0");
            } else if (os.contains("mac")) {
                dark = run("defaults", "read", "-g", "AppleInterfaceStyle").toLowerCase(Locale.ROOT).contains("dark");
            }
        } catch (Exception e) {
            dark = false;
        }
        systemDark = dark;
        return dark;
    }

    private static String run(String... command) throws Exception {
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        if (!p.waitFor(3, TimeUnit.SECONDS)) {
            p.destroyForcibly();
        }
        return sb.toString();
    }
}
