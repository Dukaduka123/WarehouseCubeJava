package com.warehousecube.ui.shell;

import com.warehousecube.ui.state.Store;

/**
 * A set of screens that plugs itself into the window. The application finds every module
 * named in {@code META-INF/services/com.warehousecube.ui.shell.ScreenModule} and calls it
 * once at start-up, before anything is shown:
 *
 * <pre>{@code
 * public final class PalletScreens implements ScreenModule {
 *     public void install(Store store) {
 *         Sections.register("pallets", () -> new PalletsScreen(store));
 *     }
 * }
 * }</pre>
 */
public interface ScreenModule {
    void install(Store store);
}
