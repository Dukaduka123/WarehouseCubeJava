package com.warehousecube.app;

import java.util.List;

/**
 * What the backend asks of the window it runs in: the system's dialogs for choosing where to
 * save a file and which file to open. Without a window (the development server, the
 * self-test) there is no desktop and files go to an output folder instead.
 */
public interface Desktop {
    /**
     * Ask where to save a file.
     *
     * @param filename the name offered
     * @param types    the kinds of file offered, each as {@code "PDF document (*.pdf)"}
     * @return the path chosen, or null when the user closed the dialog without choosing
     */
    String saveDialog(String filename, List<String> types);

    /**
     * Ask which file to open.
     *
     * @param types the kinds of file offered, each as {@code "WarehouseCube project (*.warehousecube)"}
     * @return the path chosen, or null when the user closed the dialog without choosing
     */
    String openDialog(List<String> types);
}
