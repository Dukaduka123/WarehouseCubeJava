package com.warehousecube.ui.shell;

import com.warehousecube.ui.kit.Modal;
import com.warehousecube.ui.state.Store;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.scene.Node;

/**
 * Where screens plug into the window. The window itself has the top bar, the row of
 * sections and the frame of the Truck section; what fills them is registered here.
 *
 * <p>A section's screen is registered under the section's key ("freight", "pallets",
 * "consolidation", "planner", "loading", "results"). The Truck section is a frame of three
 * areas, registered under {@link #TRUCK_LEFT}, {@link #TRUCK_CENTER} and
 * {@link #TRUCK_RIGHT}. A dialog is registered under the name the state opens it by
 * ("addTruck", "editTruck", "import", "freight").
 *
 * <p>A screen is made anew every time it comes on screen and dropped when it leaves, so it
 * keeps nothing of its own between visits: what must last lives in the store. Where nothing
 * is registered the window shows nothing in that place.
 */
public final class Sections {
    /** The panel at the left of the Truck section: the truck and the freight. */
    public static final String TRUCK_LEFT = "truck.left";
    /** The middle of the Truck section: the truck in 3D and what goes with it. */
    public static final String TRUCK_CENTER = "truck.center";
    /** The panel at the right of the Truck section: the results. */
    public static final String TRUCK_RIGHT = "truck.right";

    private static final Map<String, Function<Store, ? extends Node>> SCREENS = new LinkedHashMap<>();
    private static final Map<String, Function<Store, ? extends Modal>> DIALOGS = new LinkedHashMap<>();
    private static Runnable onChange;

    private Sections() {
    }

    /** Register what a place shows: {@code Sections.register("pallets", () -> new PalletsScreen(store))}. */
    public static void register(String key, Supplier<? extends Node> screen) {
        register(key, (Function<Store, ? extends Node>) store -> screen.get());
    }

    /** Register what a place shows, made from the store: {@code Sections.register("pallets", PalletsScreen::new)}. */
    public static void register(String key, Function<Store, ? extends Node> screen) {
        synchronized (SCREENS) {
            SCREENS.put(key, screen);
        }
        changed();
    }

    /**
     * Register a dialog under the name the state opens it by. The window makes it and opens
     * it when {@code store.openDialog(name)} is called and closes it when the state names
     * another dialog or none. A request to close it (the close button, Escape) calls
     * {@code store.openDialog(null)} unless the dialog has its own {@code onDismiss}.
     */
    public static void registerDialog(String name, Function<Store, ? extends Modal> dialog) {
        synchronized (SCREENS) {
            DIALOGS.put(name, dialog);
        }
        changed();
    }

    public static boolean isRegistered(String key) {
        synchronized (SCREENS) {
            return SCREENS.containsKey(key);
        }
    }

    public static boolean isDialogRegistered(String name) {
        synchronized (SCREENS) {
            return DIALOGS.containsKey(name);
        }
    }

    /** Take a registration away (tests). */
    public static void unregister(String key) {
        synchronized (SCREENS) {
            SCREENS.remove(key);
            DIALOGS.remove(key);
        }
        changed();
    }

    /** Make the screen of a place, or null when nothing is registered for it. */
    public static Node create(String key, Store store) {
        Function<Store, ? extends Node> f;
        synchronized (SCREENS) {
            f = SCREENS.get(key);
        }
        return f == null ? null : f.apply(store);
    }

    /** Make a dialog, or null when none is registered under the name. */
    public static Modal createDialog(String name, Store store) {
        Function<Store, ? extends Modal> f;
        synchronized (SCREENS) {
            f = DIALOGS.get(name);
        }
        return f == null ? null : f.apply(store);
    }

    /** The window asks to be told when a registration changes while it is open. */
    static void onChange(Runnable listener) {
        onChange = listener;
    }

    private static void changed() {
        Runnable r = onChange;
        if (r != null) {
            if (javafx.application.Platform.isFxApplicationThread()) {
                r.run();
            } else {
                javafx.application.Platform.runLater(r);
            }
        }
    }
}
