package com.warehousecube.ui.kit;

/**
 * The icons of the interface: line drawings on a 24 by 24 grid, drawn with a stroke of 2 and
 * round ends and corners. The drawings are those of the Lucide icon set (ISC licence, see
 * {@code icons/LUCIDE-LICENSE.txt}); each constant names the drawing it carries.
 *
 * <p>Make a node with {@link Icons#of(Lucide)} or {@link Icons#of(Lucide, double)}.
 */
public enum Lucide {
    /** ArrowDown (lucide "arrow-down"). */
    ARROW_DOWN("arrow-down", "M12 5v14 M19 12l-7 7-7-7", null),
    /** ArrowLeft (lucide "arrow-left"). */
    ARROW_LEFT("arrow-left", "M12 19l-7-7 7-7 M19 12H5", null),
    /** ArrowRight (lucide "arrow-right"). */
    ARROW_RIGHT("arrow-right", "M5 12h14 M12 5l 7 7-7 7", null),
    /** ArrowUp (lucide "arrow-up"). */
    ARROW_UP("arrow-up", "M5 12l 7-7 7 7 M12 19V5", null),
    /** Bookmark (lucide "bookmark"). */
    BOOKMARK("bookmark", "M17 3a2 2 0 0 1 2 2v15a1 1 0 0 1-1.496.868l-4.512-2.578a2 2 0 0 0-1.984 0l-4.512 2.578A1 1 0 0 1 5 20V5a2 2 0 0 1 2-2z", null),
    /** Boxes (lucide "boxes"). */
    BOXES("boxes", "M2.97 12.92A2 2 0 0 0 2 14.63v3.24a2 2 0 0 0 .97 1.71l3 1.8a2 2 0 0 0 2.06 0L12 19v-5.5l-5-3z M7 16.5l-4.74-2.85 M7 16.5l 5-3 M7 16.5v5.17 M12 13.5V19l3.97 2.38a2 2 0 0 0 2.06 0l3-1.8a2 2 0 0 0 .97-1.71v-3.24a2 2 0 0 0-.97-1.71L17 10.5z M17 16.5l-5-3 M17 16.5l 4.74-2.85 M17 16.5v5.17 M7.97 4.42A2 2 0 0 0 7 6.13v4.37l5 3 5-3V6.13a2 2 0 0 0-.97-1.71l-3-1.8a2 2 0 0 0-2.06 0z M12 8 7.26 5.15 M12 8l 4.74-2.85 M12 13.5V8", null),
    /** Check, CheckIcon (lucide "check"). */
    CHECK("check", "M20 6 9 17l-5-5", null),
    /** ChevronDown, ChevronDownIcon (lucide "chevron-down"). */
    CHEVRON_DOWN("chevron-down", "M6 9l 6 6 6-6", null),
    /** ChevronFirst (lucide "chevron-first"). */
    CHEVRON_FIRST("chevron-first", "M17 18l-6-6 6-6 M7 6v12", null),
    /** ChevronLast (lucide "chevron-last"). */
    CHEVRON_LAST("chevron-last", "M7 18l 6-6-6-6 M17 6v12", null),
    /** ChevronLeft (lucide "chevron-left"). */
    CHEVRON_LEFT("chevron-left", "M15 18l-6-6 6-6", null),
    /** ChevronRight, ChevronRightIcon (lucide "chevron-right"). */
    CHEVRON_RIGHT("chevron-right", "M9 18l 6-6-6-6", null),
    /** ChevronUpIcon (lucide "chevron-up"). */
    CHEVRON_UP("chevron-up", "M18 15l-6-6-6 6", null),
    /** ChevronsDown (lucide "chevrons-down"). */
    CHEVRONS_DOWN("chevrons-down", "M7 6l 5 5 5-5 M7 13l 5 5 5-5", null),
    /** ChevronsUp (lucide "chevrons-up"). */
    CHEVRONS_UP("chevrons-up", "M17 11l-5-5-5 5 M17 18l-5-5-5 5", null),
    /** CircleAlert (lucide "circle-exclamation-point"). */
    CIRCLE_ALERT("circle-exclamation-point", "M2 12A10 10 0 1 0 22 12A10 10 0 1 0 2 12Z M12 8L12 12 M12 16L12.01 16", null),
    /** CircleCheck, CircleCheckIcon (lucide "circle-check"). */
    CIRCLE_CHECK("circle-check", "M2 12A10 10 0 1 0 22 12A10 10 0 1 0 2 12Z M16 9l-5.5 5.5L8 12", null),
    /** CircleMinus (lucide "circle-minus"). */
    CIRCLE_MINUS("circle-minus", "M2 12A10 10 0 1 0 22 12A10 10 0 1 0 2 12Z M8 12h8", null),
    /** Combine (lucide "combine"). */
    COMBINE("combine", "M14 3a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1 M19 3a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1 M7 15l 3 3 M7 21l 3-3H5a2 2 0 0 1-2-2v-2 M15 14H20A1 1 0 0 1 21 15V20A1 1 0 0 1 20 21H15A1 1 0 0 1 14 20V15A1 1 0 0 1 15 14Z M4 3H9A1 1 0 0 1 10 4V9A1 1 0 0 1 9 10H4A1 1 0 0 1 3 9V4A1 1 0 0 1 4 3Z", null),
    /** Copy (lucide "copy"). */
    COPY("copy", "M10 8H20A2 2 0 0 1 22 10V20A2 2 0 0 1 20 22H10A2 2 0 0 1 8 20V10A2 2 0 0 1 10 8Z M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2", null),
    /** Dices (lucide "dices"). */
    DICES("dices", "M4 10H12A2 2 0 0 1 14 12V20A2 2 0 0 1 12 22H4A2 2 0 0 1 2 20V12A2 2 0 0 1 4 10Z M17.92 14l 3.5-3.5a2.24 2.24 0 0 0 0-3l-5-4.92a2.24 2.24 0 0 0-3 0L10 6 M6 18h.01 M10 14h.01 M15 6h.01 M18 9h.01", null),
    /** Download (lucide "download"). */
    DOWNLOAD("download", "M12 15V3 M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4 M7 10l 5 5 5-5", null),
    /** Eye (lucide "eye"). */
    EYE("eye", "M2.062 12.348a1 1 0 0 1 0-.696 10.75 10.75 0 0 1 19.876 0 1 1 0 0 1 0 .696 10.75 10.75 0 0 1-19.876 0 M9 12A3 3 0 1 0 15 12A3 3 0 1 0 9 12Z", null),
    /** EyeOff (lucide "eye-off"). */
    EYE_OFF("eye-off", "M10.733 5.076a10.744 10.744 0 0 1 11.205 6.575 1 1 0 0 1 0 .696 10.8 10.8 0 0 1-1.444 2.49 M14.084 14.158a3 3 0 0 1-4.242-4.242 M17.479 17.499a10.75 10.75 0 0 1-15.417-5.151 1 1 0 0 1 0-.696 10.75 10.75 0 0 1 4.446-5.143 M2 2l 20 20", null),
    /** FileImage (lucide "file-image"). */
    FILE_IMAGE("file-image", "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z M14 2v5a1 1 0 0 0 1 1h5 M8 12A2 2 0 1 0 12 12A2 2 0 1 0 8 12Z M20 17l-1.296-1.296a2.41 2.41 0 0 0-3.408 0L9 22", null),
    /** FilePlus2 (lucide "file-plus-corner"). */
    FILE_PLUS_2("file-plus-corner", "M11.35 22H6a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.706.706l3.588 3.588A2.4 2.4 0 0 1 20 8v5.35 M14 2v5a1 1 0 0 0 1 1h5 M14 19h6 M17 16v6", null),
    /** FileSpreadsheet (lucide "file-spreadsheet"). */
    FILE_SPREADSHEET("file-spreadsheet", "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z M14 2v5a1 1 0 0 0 1 1h5 M8 13h2 M14 13h2 M8 17h2 M14 17h2", null),
    /** FileText (lucide "file-text"). */
    FILE_TEXT("file-text", "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z M14 2v5a1 1 0 0 0 1 1h5 M10 9H8 M16 13H8 M16 17H8", null),
    /** FolderOpen (lucide "folder-open"). */
    FOLDER_OPEN("folder-open", "M6 14l 1.5-2.9A2 2 0 0 1 9.24 10H20a2 2 0 0 1 1.94 2.5l-1.54 6a2 2 0 0 1-1.95 1.5H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h3.9a2 2 0 0 1 1.69.9l.81 1.2a2 2 0 0 0 1.67.9H18a2 2 0 0 1 2 2v2", null),
    /** Info, InfoIcon (lucide "info"). */
    INFO("info", "M2 12A10 10 0 1 0 22 12A10 10 0 1 0 2 12Z M12 16v-4 M12 8h.01", null),
    /** Layers (lucide "layers"). */
    LAYERS("layers", "M12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58 3.91a2 2 0 0 0 1.66 0l8.58-3.9a1 1 0 0 0 0-1.83z M2 12a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 12 M2 17a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 17", null),
    /** ListOrdered (lucide "list-ordered"). */
    LIST_ORDERED("list-ordered", "M11 5h10 M11 12h10 M11 19h10 M4 4h1v5 M4 9h2 M6.5 20H3.4c0-1 2.6-1.925 2.6-3.5a1.5 1.5 0 0 0-2.6-1.02", null),
    /** Loader2, Loader2Icon (lucide "loader-circle"). */
    LOADER_2("loader-circle", "M21 12a9 9 0 1 1-6.219-8.56", null),
    /** Lock (lucide "lock"). */
    LOCK("lock", "M5 11H19A2 2 0 0 1 21 13V20A2 2 0 0 1 19 22H5A2 2 0 0 1 3 20V13A2 2 0 0 1 5 11Z M7 11V7a5 5 0 0 1 10 0v4", null),
    /** LockOpen (lucide "lock-open"). */
    LOCK_OPEN("lock-open", "M5 11H19A2 2 0 0 1 21 13V20A2 2 0 0 1 19 22H5A2 2 0 0 1 3 20V13A2 2 0 0 1 5 11Z M7 11V7a5 5 0 0 1 9.9-1", null),
    /** Moon (lucide "moon"). */
    MOON("moon", "M20.985 12.486a9 9 0 1 1-9.473-9.472c.405-.022.617.46.402.803a6 6 0 0 0 8.268 8.268c.344-.215.825-.004.803.401", null),
    /** MoreHorizontal (lucide "ellipsis"). */
    MORE_HORIZONTAL("ellipsis", "M11 12A1 1 0 1 0 13 12A1 1 0 1 0 11 12Z M18 12A1 1 0 1 0 20 12A1 1 0 1 0 18 12Z M4 12A1 1 0 1 0 6 12A1 1 0 1 0 4 12Z", null),
    /** OctagonXIcon (lucide "octagon-x"). */
    OCTAGON_X("octagon-x", "M15 9l-6 6 M2.586 16.726A2 2 0 0 1 2 15.312V8.688a2 2 0 0 1 .586-1.414l4.688-4.688A2 2 0 0 1 8.688 2h6.624a2 2 0 0 1 1.414.586l4.688 4.688A2 2 0 0 1 22 8.688v6.624a2 2 0 0 1-.586 1.414l-4.688 4.688a2 2 0 0 1-1.414.586H8.688a2 2 0 0 1-1.414-.586z M9 9l 6 6", null),
    /** PanelLeftClose (lucide "panel-left-close"). */
    PANEL_LEFT_CLOSE("panel-left-close", "M5 3H19A2 2 0 0 1 21 5V19A2 2 0 0 1 19 21H5A2 2 0 0 1 3 19V5A2 2 0 0 1 5 3Z M9 3v18 M16 15l-3-3 3-3", null),
    /** PanelLeftOpen (lucide "panel-left-open"). */
    PANEL_LEFT_OPEN("panel-left-open", "M5 3H19A2 2 0 0 1 21 5V19A2 2 0 0 1 19 21H5A2 2 0 0 1 3 19V5A2 2 0 0 1 5 3Z M9 3v18 M14 9l 3 3-3 3", null),
    /** PanelRightClose (lucide "panel-right-close"). */
    PANEL_RIGHT_CLOSE("panel-right-close", "M5 3H19A2 2 0 0 1 21 5V19A2 2 0 0 1 19 21H5A2 2 0 0 1 3 19V5A2 2 0 0 1 5 3Z M15 3v18 M8 9l 3 3-3 3", null),
    /** PanelRightOpen (lucide "panel-right-open"). */
    PANEL_RIGHT_OPEN("panel-right-open", "M5 3H19A2 2 0 0 1 21 5V19A2 2 0 0 1 19 21H5A2 2 0 0 1 3 19V5A2 2 0 0 1 5 3Z M15 3v18 M10 15l-3-3 3-3", null),
    /** Pause (lucide "pause"). */
    PAUSE("pause", "M15 3H18A1 1 0 0 1 19 4V20A1 1 0 0 1 18 21H15A1 1 0 0 1 14 20V4A1 1 0 0 1 15 3Z M6 3H9A1 1 0 0 1 10 4V20A1 1 0 0 1 9 21H6A1 1 0 0 1 5 20V4A1 1 0 0 1 6 3Z", null),
    /** Pencil (lucide "pencil"). */
    PENCIL("pencil", "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z M15 5l 4 4", null),
    /** PencilRuler (lucide "pencil-ruler"). */
    PENCIL_RULER("pencil-ruler", "M13 7 8.7 2.7a2.41 2.41 0 0 0-3.4 0L2.7 5.3a2.41 2.41 0 0 0 0 3.4L7 13 M8 6l 2-2 M18 16l 2-2 M17 11l 4.3 4.3c.94.94.94 2.46 0 3.4l-2.6 2.6c-.94.94-2.46.94-3.4 0L11 17 M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z M15 5l 4 4", null),
    /** Play (lucide "play"). */
    PLAY("play", "M5 5a2 2 0 0 1 3.008-1.728l11.997 6.998a2 2 0 0 1 .003 3.458l-12 7A2 2 0 0 1 5 19z", null),
    /** Plus (lucide "plus"). */
    PLUS("plus", "M5 12h14 M12 5v14", null),
    /** Printer (lucide "printer"). */
    PRINTER("printer", "M6 18H4a2 2 0 0 1-2-2v-5a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v5a2 2 0 0 1-2 2h-2 M6 9V3a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v6 M7 14H17A1 1 0 0 1 18 15V21A1 1 0 0 1 17 22H7A1 1 0 0 1 6 21V15A1 1 0 0 1 7 14Z", null),
    /** Redo2 (lucide "redo-2"). */
    REDO_2("redo-2", "M15 14l 5-5-5-5 M20 9H9.5A5.5 5.5 0 0 0 4 14.5 5.5 5.5 0 0 0 9.5 20H13", null),
    /** RefreshCw (lucide "refresh-cw"). */
    REFRESH_CW("refresh-cw", "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8 M21 3v5h-5 M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16 M8 16H3v5", null),
    /** RotateCcw (lucide "rotate-ccw"). */
    ROTATE_CCW("rotate-ccw", "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8 M3 3v5h5", null),
    /** Route (lucide "route"). */
    ROUTE("route", "M9 5h8.5a1 1 0 0 1 0 7h-11a1 1 0 0 0 0 7H15 M15 19A3 3 0 1 0 21 19A3 3 0 1 0 15 19Z M3 5A3 3 0 1 0 9 5A3 3 0 1 0 3 5Z", null),
    /** Ruler (lucide "ruler"). */
    RULER("ruler", "M21.3 15.3a2.4 2.4 0 0 1 0 3.4l-2.6 2.6a2.4 2.4 0 0 1-3.4 0L2.7 8.7a2.41 2.41 0 0 1 0-3.4l2.6-2.6a2.41 2.41 0 0 1 3.4 0Z M14.5 12.5l 2-2 M11.5 9.5l 2-2 M8.5 6.5l 2-2 M17.5 15.5l 2-2", null),
    /** Save (lucide "save"). */
    SAVE("save", "M15.2 3a2 2 0 0 1 1.4.6l3.8 3.8a2 2 0 0 1 .6 1.4V19a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z M17 21v-7a1 1 0 0 0-1-1H8a1 1 0 0 0-1 1v7 M7 3v4a1 1 0 0 0 1 1h7", null),
    /** SaveAll (lucide "save-all"). */
    SAVE_ALL("save-all", "M10 2v3a1 1 0 0 0 1 1h5 M18 18v-6a1 1 0 0 0-1-1h-6a1 1 0 0 0-1 1v6 M18 22H4a2 2 0 0 1-2-2V6 M8 18a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9.172a2 2 0 0 1 1.414.586l2.828 2.828A2 2 0 0 1 22 6.828V16a2 2 0 0 1-2.01 2z", null),
    /** ScanLine (lucide "scan-line"). */
    SCAN_LINE("scan-line", "M3 7V5a2 2 0 0 1 2-2h2 M17 3h2a2 2 0 0 1 2 2v2 M21 17v2a2 2 0 0 1-2 2h-2 M7 21H5a2 2 0 0 1-2-2v-2 M7 12h10", null),
    /** Search (lucide "search"). */
    SEARCH("search", "M21 21l-4.34-4.34 M3 11A8 8 0 1 0 19 11A8 8 0 1 0 3 11Z", null),
    /** Settings2 (lucide "settings-2"). */
    SETTINGS_2("settings-2", "M14 17H5 M19 7h-9 M14 17A3 3 0 1 0 20 17A3 3 0 1 0 14 17Z M4 7A3 3 0 1 0 10 7A3 3 0 1 0 4 7Z", null),
    /** Sparkles (lucide "sparkles"). */
    SPARKLES("sparkles", "M11.017 2.814a1 1 0 0 1 1.966 0l1.051 5.558a2 2 0 0 0 1.594 1.594l5.558 1.051a1 1 0 0 1 0 1.966l-5.558 1.051a2 2 0 0 0-1.594 1.594l-1.051 5.558a1 1 0 0 1-1.966 0l-1.051-5.558a2 2 0 0 0-1.594-1.594l-5.558-1.051a1 1 0 0 1 0-1.966l5.558-1.051a2 2 0 0 0 1.594-1.594z M20 2v4 M22 4h-4 M2 20A2 2 0 1 0 6 20A2 2 0 1 0 2 20Z", null),
    /** Sun (lucide "sun"). */
    SUN("sun", "M8 12A4 4 0 1 0 16 12A4 4 0 1 0 8 12Z M12 2v2 M12 20v2 M4.93 4.93l 1.41 1.41 M17.66 17.66l 1.41 1.41 M2 12h2 M20 12h2 M6.34 17.66l-1.41 1.41 M19.07 4.93l-1.41 1.41", null),
    /** Table2 (lucide "table-2"). */
    TABLE_2("table-2", "M3 9h18 M9 3v18 M5 3H19A2 2 0 0 1 21 5V19A2 2 0 0 1 19 21H5A2 2 0 0 1 3 19V5A2 2 0 0 1 5 3Z", null),
    /** Tag (lucide "tag"). */
    TAG("tag", "M12.586 2.586A2 2 0 0 0 11.172 2H4a2 2 0 0 0-2 2v7.172a2 2 0 0 0 .586 1.414l8.704 8.704a2.426 2.426 0 0 0 3.42 0l6.58-6.58a2.426 2.426 0 0 0 0-3.42z M7 7.5A0.5 0.5 0 1 0 8 7.5A0.5 0.5 0 1 0 7 7.5Z", "M7 7.5A0.5 0.5 0 1 0 8 7.5A0.5 0.5 0 1 0 7 7.5Z"),
    /** Trash2 (lucide "trash"). */
    TRASH_2("trash", "M10 11v6 M14 11v6 M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6 M3 6h18 M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2", null),
    /** TriangleAlert, TriangleAlertIcon (lucide "triangle-exclamation-point"). */
    TRIANGLE_ALERT("triangle-exclamation-point", "M21.73 18l-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3 M12 9v4 M12 17h.01", null),
    /** Truck (lucide "truck"). */
    TRUCK("truck", "M14 18V6a2 2 0 0 0-2-2H4a2 2 0 0 0-2 2v11a1 1 0 0 0 1 1h2 M15 18H9 M19 18h2a1 1 0 0 0 1-1v-3.65a1 1 0 0 0-.22-.624l-3.48-4.35A1 1 0 0 0 17.52 8H14 M15 18A2 2 0 1 0 19 18A2 2 0 1 0 15 18Z M5 18A2 2 0 1 0 9 18A2 2 0 1 0 5 18Z", null),
    /** Undo2 (lucide "undo-2"). */
    UNDO_2("undo-2", "M9 14 4 9l5-5 M4 9h10.5a5.5 5.5 0 0 1 5.5 5.5 5.5 5.5 0 0 1-5.5 5.5H11", null),
    /** Upload (lucide "upload"). */
    UPLOAD("upload", "M12 3v12 M17 8l-5-5-5 5 M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", null),
    /** Wrench (lucide "wrench"). */
    WRENCH("wrench", "M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.106-3.105c.32-.322.863-.22.983.218a6 6 0 0 1-8.259 7.057l-7.91 7.91a1 1 0 0 1-2.999-3l7.91-7.91a6 6 0 0 1 7.057-8.259c.438.12.54.662.219.984z", null),
    /** X, XIcon (lucide "x"). */
    X("x", "M18 6 6 18 M6 6l 12 12", null);

    private final String id;
    private final String stroke;
    private final String fill;

    Lucide(String id, String stroke, String fill) {
        this.id = id;
        this.stroke = stroke;
        this.fill = fill;
    }

    /** The name of the drawing in the icon set ("save-all"). */
    public String id() {
        return id;
    }

    /** Everything that is drawn with the stroke, as SVG path data. */
    public String stroke() {
        return stroke;
    }

    /** What is filled in as well, as SVG path data, or null. */
    public String fill() {
        return fill;
    }
}
