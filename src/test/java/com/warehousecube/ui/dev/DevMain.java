package com.warehousecube.ui.dev;

import com.warehousecube.ui.MainApp;

/**
 * Runs the interface against a development server on this computer.
 *
 * <p>The server's port is the system property {@code warehousecube.port} (8791 when not
 * given). A project file may be named as the first argument.
 */
public final class DevMain {
    private DevMain() {
    }

    /** The address of the development server. */
    public static String base() {
        return "http://127.0.0.1:" + System.getProperty("warehousecube.port", "8791");
    }

    public static void main(String[] args) {
        System.setProperty("warehousecube.downloads", base());
        MainApp.launchWith(new HttpBackend(base()), args);
    }
}
