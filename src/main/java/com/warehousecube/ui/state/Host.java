package com.warehousecube.ui.state;

/**
 * What the state needs from the window it lives in: choosing a file, handing over a download,
 * printing, and the theme. The application's window implements it; tests give a stand-in.
 */
public interface Host {

    /**
     * Let the user choose one file. {@code accept} lists what may be chosen, as file endings and
     * content types separated by commas (".xlsx,.xls,.csv"). Settles with null when the user
     * chose nothing.
     */
    Promise<FileRef> pickFile(String accept);

    /** Hand over a file the backend offers for download at this address. Only used when the backend has no file dialogs of its own. */
    void download(String url);

    /** Print a page the backend wrote. Throws when printing cannot start. */
    void print(String html);

    /** Does the system ask for dark windows? */
    boolean prefersDark();

    /** The theme on screen changed: {@code dark} says which one it is now. */
    void applyTheme(boolean dark);
}
