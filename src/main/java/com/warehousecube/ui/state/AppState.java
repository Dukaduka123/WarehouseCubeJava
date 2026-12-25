package com.warehousecube.ui.state;

import com.warehousecube.ui.lib.History;
import java.util.List;
import java.util.Map;

/**
 * Everything the window shows, at one moment: the project, what the backend said about it,
 * the running job, and what the screen is showing. A state is never changed; the
 * {@link Store} replaces it with the next one.
 *
 * <p>Documents (project, trucks, plans, …) are maps and lists as the contract describes
 * them. They are shared, never copied: do not write to them.
 */
public final class AppState implements Cloneable {
    String section = "truck";
    Map<String, Object> wh;
    boolean whBusy;
    WhJob whJob;
    String whError;
    String palletLabel;
    String consolidationId;
    Map<String, Object> boot;
    String bootError;
    boolean desktop;
    List<Map<String, Object>> customTrucks = List.of();
    List<Map<String, Object>> recent = List.of();

    Map<String, Object> project;
    String path;
    boolean dirty;

    String theme = "system";
    String resolvedTheme = "light";
    Map<String, Object> viewer;
    boolean leftOpen = true;
    boolean rightOpen = true;

    List<Map<String, Object>> lineProblems = List.of();
    List<Map<String, Object>> truckProblems = List.of();
    Double usableVolumeM3;
    boolean outdated;

    Job job;
    String jobError;
    String jobMessage;

    String activePlanId;
    String selected;
    String mode = "view";
    Integer upTo;
    boolean playing;
    double speed = 1;
    History<Map<String, Object>> adjust;
    boolean adjustBusy;
    String adjustError;

    String dialog;
    String editTruckId;
    FileRef importFile;
    ConfirmRequest confirm;
    String busy;

    AppState() {
    }

    AppState copy() {
        try {
            return (AppState) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    /** The section of the window that is open: one of the keys of {@link Store#SECTIONS}. */
    public String section() {
        return section;
    }

    /**
     * What the backend worked out about packing, pallets and the pallet plan (views, totals,
     * orders, review, results). Null until asked.
     */
    public Map<String, Object> wh() {
        return wh;
    }

    /** A pallet action is on its way to the backend, or waiting for its turn. */
    public boolean whBusy() {
        return whBusy;
    }

    /** The running pallet calculation, or null. */
    public WhJob whJob() {
        return whJob;
    }

    public String whError() {
        return whError;
    }

    /** The pallet shown in the Pallets section. */
    public String palletLabel() {
        return palletLabel;
    }

    /** The consolidation plan shown in the Consolidation section. */
    public String consolidationId() {
        return consolidationId;
    }

    /** The answer to {@code bootstrap}: presets, options, limits, preferences. Null until the application has started. */
    public Map<String, Object> boot() {
        return boot;
    }

    /** Why the application could not start, or null. */
    public String bootError() {
        return bootError;
    }

    /** The backend opens the file dialogs itself (true in the installed application). */
    public boolean desktop() {
        return desktop;
    }

    /** The truck configurations the user saved for future use. */
    public List<Map<String, Object>> customTrucks() {
        return customTrucks;
    }

    /** The recently saved projects. */
    public List<Map<String, Object>> recent() {
        return recent;
    }

    public Map<String, Object> project() {
        return project;
    }

    /** The file the project was opened from or saved to, or null. */
    public String path() {
        return path;
    }

    /** The project has changes that are not saved. */
    public boolean dirty() {
        return dirty;
    }

    /** The chosen theme: {@code system}, {@code light} or {@code dark}. */
    public String theme() {
        return theme;
    }

    /** The theme that is on screen right now: {@code light} or {@code dark}. */
    public String resolvedTheme() {
        return resolvedTheme;
    }

    /** The options of the 3D view: see {@link Store#DEFAULT_VIEWER}. */
    public Map<String, Object> viewer() {
        return viewer;
    }

    public boolean leftOpen() {
        return leftOpen;
    }

    public boolean rightOpen() {
        return rightOpen;
    }

    /** What {@code check_lines} said about the freight list. */
    public List<Map<String, Object>> lineProblems() {
        return lineProblems;
    }

    /** What {@code check_truck} said about the selected truck. */
    public List<Map<String, Object>> truckProblems() {
        return truckProblems;
    }

    public Double usableVolumeM3() {
        return usableVolumeM3;
    }

    /** The plans on screen were made for other trucks, freight or settings than the current ones. */
    public boolean outdated() {
        return outdated;
    }

    /** The running optimization, or null. */
    public Job job() {
        return job;
    }

    public String jobError() {
        return jobError;
    }

    public String jobMessage() {
        return jobMessage;
    }

    public String activePlanId() {
        return activePlanId;
    }

    /** The selected unit, as "&lt;line index&gt;#&lt;unit&gt;" of the active plan (stable when steps are renumbered). */
    public String selected() {
        return selected;
    }

    /** {@code view}, {@code instructions} or {@code adjust}. */
    public String mode() {
        return mode;
    }

    /** Loading sequence: steps 1..upTo are shown. null = everything. */
    public Integer upTo() {
        return upTo;
    }

    public boolean playing() {
        return playing;
    }

    public double speed() {
        return speed;
    }

    /** The undo history of manual adjustment, or null outside it. */
    public History<Map<String, Object>> adjust() {
        return adjust;
    }

    public boolean adjustBusy() {
        return adjustBusy;
    }

    public String adjustError() {
        return adjustError;
    }

    /** The open dialog: {@code addTruck}, {@code editTruck}, {@code import}, {@code freight} or null. */
    public String dialog() {
        return dialog;
    }

    public String editTruckId() {
        return editTruckId;
    }

    /** The file the import dialog is working on. */
    public FileRef importFile() {
        return importFile;
    }

    /** The question the confirmation dialog is asking, or null. */
    public ConfirmRequest confirm() {
        return confirm;
    }

    /** What the top bar says is going on ("Saving…"), or null. */
    public String busy() {
        return busy;
    }
}
