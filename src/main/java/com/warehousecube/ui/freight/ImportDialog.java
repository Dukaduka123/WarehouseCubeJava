package com.warehousecube.ui.freight;

import com.warehousecube.ui.freight.ImportModel.Choices;
import com.warehousecube.ui.freight.ImportModel.Status;
import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Check;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Modal;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.Spinner;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.state.Api;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.FileRef;
import com.warehousecube.ui.state.Promise;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.wh.Data;
import com.warehousecube.ui.wh.FlowRow;
import com.warehousecube.ui.wh.GridRow;
import com.warehousecube.ui.wh.Hint;
import com.warehousecube.ui.wh.RowList;
import com.warehousecube.ui.wh.TrackSet;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * Import wizard on one screen: sheet, units, column mapping, preview with corrections, import.
 *
 * <p>The backend reads the file and says what it found; every choice of the user is sent back
 * and answered with a new reading. Answers to choices that were overtaken by a later one are
 * dropped.
 */
public final class ImportDialog {
    private static final String STYLESHEET = ImportDialog.class.getResource("/com/warehousecube/ui/freight/freight.css").toExternalForm();

    private final Store store;
    private final Modal modal = new Modal();
    private Wizard wizard;
    private String wizardKey;
    private int keyRun;

    /** The dialog the state opens under the name "import", for the file the state names. */
    public static Modal create(Store store) {
        return new ImportDialog(store).modal;
    }

    private ImportDialog(Store store) {
        this.store = store;
        modal.height(0.92).maxWidth(1280).maxWidthFraction(0.96).gap(12).tid("import-dialog").closeOnOutside(false);
        modal.onDismiss(() -> store.openDialog(null, (FileRef) null));
        modal.onClosed(() -> {
            if (wizard != null) {
                wizard.alive = false;
            }
        });
        modal.panel().getStylesheets().add(STYLESHEET);
        modal.panel().setOnMousePressed(e -> {
            if (e.getTarget() instanceof Node n && !insideControl(n)) {
                modal.panel().requestFocus();
            }
        });
        Ui.watch(modal.panel(), store.select(AppState::importFile), this::take);
    }

    private boolean insideControl(Node node) {
        for (Node n = node; n != null && n != modal.panel(); n = n.getParent()) {
            if (n instanceof javafx.scene.control.Control && !(n instanceof Label)) {
                return true;
            }
        }
        return false;
    }

    /** A file to import. The same file again (same name, size and time of change) leaves the work on it as it is. */
    private void take(FileRef file) {
        if (file == null || (wizard != null && wizard.file == file)) {
            return;
        }
        int run = ++keyRun;
        if (wizard == null) {
            start(file, null);
        }
        store.loop().background(() -> {
            String key = keyOf(file);
            store.loop().post(() -> {
                if (run != keyRun) {
                    return;
                }
                if (wizard != null && wizard.file == file) {
                    wizardKey = key;
                } else if (wizard == null || wizardKey == null || !wizardKey.equals(key)) {
                    start(file, key);
                }
            });
        });
    }

    private static String keyOf(FileRef file) {
        long size = -1;
        long changed = -1;
        try {
            if (file.path() != null) {
                size = Files.size(file.path());
                changed = Files.getLastModifiedTime(file.path()).toMillis();
            } else if (file.bytes() != null) {
                size = file.bytes().length;
            }
        } catch (Exception e) {
            // a file that cannot be looked at is told apart by its name alone
        }
        return file.name() + "|" + size + "|" + changed;
    }

    private void start(FileRef file, String key) {
        if (wizard != null) {
            wizard.alive = false;
        }
        wizardKey = key;
        wizard = new Wizard(file);
        wizard.open();
    }

    // ------------------------------------------------------------------ the work on one file

    private final class Wizard {
        private final FileRef file;
        private boolean alive = true;
        private Map<String, Object> preview;
        private String error;
        private boolean loading = true;
        private boolean committing;
        private boolean skipInvalid;
        private Boolean append;
        private boolean onlyProblems;
        private final Choices choices = new Choices();
        private int run;
        private boolean built;

        // the parts of the dialog once the file was read
        private final Label title = Modal.title("Import freight");
        private final Label description = Modal.description("");
        private final VBox header = new VBox(8, title, description);
        private final VBox body = new VBox(12);
        private final VBox sheetBox = new VBox(4);
        private final NativeSelect sheet = new NativeSelect().tid("import-sheet");
        private final NativeSelect lengthUnit = new NativeSelect().tid("import-length-unit");
        private final NativeSelect weightUnit = new NativeSelect().tid("import-weight-unit");
        private final VBox notes = new VBox(2);
        private final HBox checking = new HBox(6, new Spinner(14), Ui.text("Checking…", "text-xs text-muted-foreground"));
        private final VBox mapping = Tid.set(new VBox(), "import-mapping");
        private final Map<String, NativeSelect> mapSelects = new LinkedHashMap<>();
        private final Map<String, Label> mapLabels = new LinkedHashMap<>();
        private String fieldsShown = "";
        private String columnsShown = "";
        private final StackPane summarySlot = new StackPane();
        private final RowList<Map<String, Object>> table = new RowList<>(29, 30);
        private final Label emptyRows = Ui.wrapped("", "text-sm text-muted-foreground");
        private List<Map<String, Object>> columns = List.of();
        private String columnsKey = "";
        private final Check onlyProblemsBox = new Check("Show only rows with problems").tid("import-only-problems");
        private final FlowRow under = new FlowRow(16, 4);
        private final Callout errorBox = new Callout(Tone.DANGER, null).tid("import-error");
        private final FlowRow footLeft = new FlowRow(16, 4);
        private final RadioButton replace = Tid.set(new RadioButton("Replace"), "import-replace");
        private final RadioButton add = Tid.set(new RadioButton("Add to it / update"), "import-append");
        private final Label existingLabel = Ui.text("", "text-sm text-muted-foreground");
        private final HBox existingBox = new HBox(8);
        private final Check skipBox = new Check("").tid("import-skip-invalid");
        private final Label whyLabel = Tid.set(Ui.text("", "text-xs text-warning-fg"), "import-why");
        private final Label mappingWhy = Ui.text("", "text-xs text-danger-fg");
        private final Btn cancel = new Btn("Cancel").variant(Btn.Variant.GHOST);
        private final Btn commit = new Btn("Import").tid("import-commit");

        Wizard(FileRef file) {
            this.file = file;
        }

        void open() {
            header.getStyleClass().add("modal-header");
            body.setMinHeight(0);
            VBox.setVgrow(body, Priority.ALWAYS);
            modal.panel().getChildren().setAll(header, body);
            showReading();
            store.api().fileToBase64(file).thenAsync(data -> store.api().importOpen(file.name(), data)).thenRun(p -> {
                if (alive) {
                    preview = p;
                    loading = false;
                    render();
                }
            }).rescue(e -> {
                if (alive) {
                    error = Api.errorText(e);
                    loading = false;
                    render();
                }
                return null;
            });
            Ui.watch(body, store.select(s -> Docs.list(s.project(), "lines").size() + "|" + Store.lengthUnit(s) + "|" + Store.weightUnit(s)), v -> {
                if (alive && preview != null) {
                    render();
                }
            });
        }

        private void close() {
            store.openDialog(null, (FileRef) null);
        }

        // -------------------------------------------------------------- before the file was read

        private void showReading() {
            title.setGraphic(null);
            description.setText(file.name());
            StackPane middle = new StackPane();
            VBox.setVgrow(middle, Priority.ALWAYS);
            if (error != null) {
                Callout failed = new Callout(Tone.DANGER, "This file could not be read", error).tid("import-error");
                failed.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
                middle.getChildren().add(failed);
            } else {
                HBox reading = new HBox(8, new Spinner(), Ui.text("Reading " + file.name() + "…", "text-sm text-muted-foreground"));
                reading.setAlignment(Pos.CENTER);
                reading.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
                middle.getChildren().add(reading);
            }
            body.getChildren().setAll(middle);
            modal.footer(new Btn("Close").variant(Btn.Variant.GHOST).onClick(this::close));
        }

        // -------------------------------------------------------------- choices

        /** Change the choices and ask the backend to read the file again with them. */
        private void refresh(Consumer<Choices> change) {
            if (preview == null) {
                return;
            }
            change.accept(choices);
            int mine = ++run;
            loading = true;
            error = null;
            render();
            store.api().importPreview(ImportModel.options(Docs.str(preview, "token"), choices)).thenRun(p -> {
                if (alive && mine == run) {
                    preview = p;
                    loading = false;
                    render();
                }
            }).rescue(e -> {
                if (alive && mine == run) {
                    error = Api.errorText(e);
                    loading = false;
                    render();
                }
                return null;
            });
        }

        private void commit() {
            if (preview == null) {
                return;
            }
            committing = true;
            error = null;
            render();
            Map<String, Object> options = ImportModel.options(Docs.str(preview, "token"), choices);
            options.put("skip_invalid", skipInvalid);
            store.api().importCommit(options).thenAsync(r -> {
                Map<String, Object> project = store.get().project();
                List<Map<String, Object>> current = Docs.maps(project, "lines");
                List<Map<String, Object>> lines = Docs.maps(r, "lines");
                String skipped = ImportModel.skippedText(r.get("skipped_rows") == null ? null : Docs.list(r, "skipped_rows"));
                if (ImportModel.isWarehouse(r, project)) {
                    // packing progress and pallet labels: the backend merges them, so that no box is assigned twice
                    return store.importWarehouse(lines, Docs.maps(r, "pallets"), ImportModel.mode(append, current.size()), Docs.map(r, "import_info"))
                            .then(message -> {
                                store.toasts().success(message, skipped);
                                List<Object> noteList = Docs.list(r, "notes");
                                for (Object note : noteList.subList(0, Math.min(6, noteList.size()))) {
                                    store.toasts().info(String.valueOf(note));
                                }
                                return (Void) null;
                            });
                }
                store.setLines(ImportModel.merged(append, current, lines), Docs.map(r, "import_info"));
                store.toasts().success(ImportModel.importedText(lines), skipped);
                return Promise.resolved(store.loop(), (Void) null);
            }).thenRun(done -> close()).rescue(e -> {
                error = Api.errorText(e);
                return null;
            }).finallyDo(() -> {
                committing = false;
                if (alive) {
                    render();
                }
            });
        }

        // -------------------------------------------------------------- after the file was read

        private void render() {
            if (!alive) {
                return;
            }
            if (preview == null) {
                showReading();
                return;
            }
            if (!built) {
                build();
                built = true;
            }
            update();
        }

        private Node unitBox(String words, NativeSelect select, double width) {
            Label label = Ui.text(words, "text-xs font-medium text-muted-foreground");
            select.cls("text-foreground");
            VBox box = new VBox(4, label, select);
            Ui.fixed(box, width, -1);
            return box;
        }

        private void build() {
            title.setGraphic(Icons.of(Lucide.FILE_SPREADSHEET, 16));
            title.setGraphicTextGap(8);

            // sheet and units
            sheetBox.getChildren().setAll(Ui.text("Sheet", "text-xs font-medium text-muted-foreground"), sheet.cls("text-foreground"));
            Ui.fixed(sheetBox, 192, -1);
            sheet.onChange(v -> refresh(c -> ImportModel.chooseSheet(c, v)));
            lengthUnit.onChange(v -> {
                if (!v.isEmpty()) {
                    refresh(c -> c.lengthUnit = v);
                }
            });
            weightUnit.onChange(v -> {
                if (!v.isEmpty()) {
                    refresh(c -> c.weightUnit = v);
                }
            });
            notes.setPadding(new Insets(0, 0, 4, 0));
            notes.setMinWidth(0);
            notes.setAlignment(Pos.BOTTOM_LEFT);
            HBox.setHgrow(notes, Priority.ALWAYS);
            checking.setAlignment(Pos.CENTER_LEFT);
            checking.setPadding(new Insets(0, 0, 6, 0));
            checking.setMinWidth(Region.USE_PREF_SIZE);
            HBox top = new HBox(12, sheetBox, unitBox("Unit of the size columns", lengthUnit, 320),
                    unitBox("Unit of the weight column", weightUnit, 320), notes, checking);
            top.setAlignment(Pos.BOTTOM_LEFT);

            // mapping
            Label heading = Ui.text("Columns", "text-sm font-medium");
            Label about = Ui.wrapped("Which column of the file holds what. Suggested from the headers.", "text-xs text-muted-foreground");
            VBox head = new VBox(heading, about);
            head.getStyleClass().add("import-panel-head");
            head.setMinHeight(Region.USE_PREF_SIZE);
            mapping.setPadding(new Insets(8, 0, 8, 8));
            ScrollPane scroll = new ScrollPane(mapping);
            scroll.setFitToWidth(true);
            scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
            scroll.setMinHeight(0);
            VBox.setVgrow(scroll, Priority.ALWAYS);
            VBox panel = new VBox(head, scroll);
            panel.getStyleClass().add("import-panel");
            panel.setMinHeight(0);
            Ui.fixed(panel, 304, -1);

            // summary and preview
            table.tid("import-preview");
            emptyRows.setPadding(new Insets(24));
            emptyRows.setAlignment(Pos.CENTER);
            table.empty(emptyRows);
            table.rows(() -> new PreviewRow(table.trackSet()));
            onlyProblemsBox.getStyleClass().addAll("import-option", "text-xs", "text-muted-foreground");
            onlyProblemsBox.onChange(on -> {
                onlyProblems = on;
                render();
            });
            VBox right = new VBox(8, summarySlot, Ui.grow(table), under);
            right.setMinSize(0, 0);
            HBox.setHgrow(right, Priority.ALWAYS);
            HBox main = new HBox(12, panel, right);
            main.setMinHeight(0);
            VBox.setVgrow(main, Priority.ALWAYS);

            body.getChildren().setAll(top, main, errorBox);

            // what happens to the freight that is already in the project, and the buttons
            ToggleGroup group = new ToggleGroup();
            replace.setToggleGroup(group);
            add.setToggleGroup(group);
            replace.getStyleClass().add("import-radio");
            add.getStyleClass().add("import-radio");
            replace.setMnemonicParsing(false);
            add.setMnemonicParsing(false);
            group.selectedToggleProperty().addListener((o, a, chosen) -> {
                Boolean next = chosen == null ? null : Boolean.valueOf(chosen == add);
                if (next != append) {
                    append = next;
                    render();
                }
            });
            existingBox.setAlignment(Pos.CENTER_LEFT);
            existingBox.getChildren().setAll(existingLabel, replace, add);
            existingBox.setAccessibleText("What happens to the freight that is already in the project");
            skipBox.getStyleClass().add("import-option");
            skipBox.onChange(on -> {
                skipInvalid = on;
                render();
            });
            footLeft.getChildren().setAll(existingBox, skipBox, whyLabel, mappingWhy);
            HBox.setHgrow(footLeft, Priority.ALWAYS);
            cancel.onClick(this::close);
            commit.onClick(this::commit);
            HBox buttons = new HBox(8, cancel, commit);
            buttons.setAlignment(Pos.CENTER_RIGHT);
            buttons.setMinWidth(Region.USE_PREF_SIZE);
            HBox footer = modal.footer(footLeft, buttons);
            footer.setSpacing(12);
            footer.setAlignment(Pos.CENTER_LEFT);
        }

        private static void shown(Node node, boolean on) {
            node.setVisible(on);
            node.setManaged(on);
        }

        private void update() {
            Map<String, Object> boot = store.get().boot();
            int existing = Docs.list(store.get().project(), "lines").size();
            String lengthShown = Store.lengthUnit(store.get());
            String weightShown = Store.weightUnit(store.get());
            List<Map<String, Object>> fields = ImportModel.fields(preview, boot);
            Status st = ImportModel.status(preview, fields, existing, append, skipInvalid, loading, committing);
            Map<String, Object> s = Docs.map(preview, "summary");
            description.setText(Docs.str(preview, "filename", ""));

            // sheet and units
            List<Object> sheets = Docs.list(preview, "sheets");
            shown(sheetBox, sheets.size() > 1);
            List<NativeSelect.Option> sheetOptions = new ArrayList<>();
            for (Object n : sheets) {
                sheetOptions.add(new NativeSelect.Option(String.valueOf(n), String.valueOf(n)));
            }
            sheet.options(sheetOptions);
            sheet.value(Docs.str(preview, "sheet", ""));

            List<NativeSelect.Option> lengths = new ArrayList<>();
            if (st.needsLength()) {
                lengths.add(new NativeSelect.Option("", "Choose the unit of the size columns"));
            }
            for (String u : ImportModel.unitKeys(boot, "length_units", Units.LENGTH_UNITS)) {
                lengths.add(new NativeSelect.Option(u, ImportModel.unitName(u)));
            }
            lengthUnit.options(lengths);
            lengthUnit.value(Docs.str(preview, "length_unit", ""));
            Ui.toggleCls(lengthUnit, "needs-unit", st.needsLength());

            List<NativeSelect.Option> weights = new ArrayList<>();
            if (preview.get("weight_unit") == null) {
                weights.add(new NativeSelect.Option("", st.weightMapped() ? "Choose the unit of the weight column" : "No weight column"));
            }
            for (String u : ImportModel.unitKeys(boot, "weight_units", Units.WEIGHT_UNITS)) {
                weights.add(new NativeSelect.Option(u, ImportModel.unitName(u)));
            }
            weightUnit.options(weights);
            weightUnit.value(Docs.str(preview, "weight_unit", ""));
            Ui.toggleCls(weightUnit, "needs-unit", st.needsWeight());

            notes.getChildren().clear();
            if ("header".equals(preview.get("length_unit_source"))) {
                notes.getChildren().add(Ui.wrapped("Size unit read from a column header.", "text-xs text-muted-foreground"));
            }
            if ("cells".equals(preview.get("length_unit_source"))) {
                notes.getChildren().add(Ui.wrapped("Size unit read from the size cells.", "text-xs text-muted-foreground"));
            }
            if ("header".equals(preview.get("weight_unit_source"))) {
                notes.getChildren().add(Ui.wrapped("Weight unit read from a column header.", "text-xs text-muted-foreground"));
            }
            if (st.needsLength() || st.needsWeight()) {
                notes.getChildren().add(Tid.set(Ui.wrapped("The file does not say its units. They are never guessed: choose them.",
                        "text-xs font-medium text-warning-fg"), "import-needs-unit"));
            }
            shown(checking, loading);

            updateMapping(fields);

            // summary, or what is still needed
            if (st.ready()) {
                summarySlot.getChildren().setAll(summary(s, lengthShown, weightShown));
            } else {
                summarySlot.getChildren().setAll(new Callout(Tone.WARNING, "Before the rows can be read", st.why()).tid("import-needs"));
            }

            // preview
            List<Map<String, Object>> nextColumns = ImportModel.columns(preview, fields);
            String key = Js.stringify(nextColumns) + "|" + Js.stringify(Docs.map(preview, "mapping"));
            if (!key.equals(columnsKey)) {
                columnsKey = key;
                columns = nextColumns;
                table.tracks(ImportModel.tracks(columns), ImportModel.minWidth(columns.size()));
                GridRow head = table.header();
                head.getChildren().clear();
                head.getChildren().add(headCell("Row", null));
                head.getChildren().add(headCell("Status", null));
                for (Map<String, Object> c : columns) {
                    head.getChildren().add(headCell(Docs.str(c, "label", ""), Docs.str(Docs.map(preview, "mapping"), Docs.str(c, "key"), "")));
                }
                head.getChildren().add(headCell("What to check", null));
            }
            table.items(ImportModel.rows(preview, onlyProblems));
            table.refresh();
            emptyRows.setText(ImportModel.emptyText(preview, onlyProblems));

            if (under.getChildren().isEmpty()) {
                under.getChildren().add(onlyProblemsBox);
            }
            under.getChildren().remove(1, under.getChildren().size());
            if (ImportModel.truthy(preview.get("rows_truncated"))) {
                under.getChildren().add(Ui.text("Showing the first " + Format.count(Docs.list(preview, "rows").size()) + " rows. All rows are imported.",
                        "text-xs text-muted-foreground"));
            }
            for (String issue : ImportModel.fileIssues(preview)) {
                under.getChildren().add(Ui.text(issue, "text-xs text-warning-fg"));
            }

            shown(errorBox, error != null);
            errorBox.body(error);

            // footer
            shown(existingBox, existing > 0);
            existingLabel.setText(ImportModel.existingText(existing));
            boolean skippable = st.ready() && ImportModel.count(s, "invalid") > 0;
            shown(skipBox, skippable);
            skipBox.setText(ImportModel.skipText(s));
            skipBox.checked(skipInvalid);
            shown(whyLabel, st.why() != null && st.ready());
            whyLabel.setText(st.why() == null ? "" : st.why());
            boolean mappingMissing = st.needMapping() && !st.needsLength() && !st.needsWeight();
            shown(mappingWhy, mappingMissing);
            mappingWhy.setText(st.why() == null ? "" : st.why());
            commit.disabled(!st.canImport());
            commit.setText(ImportModel.commitText(preview, st, skipInvalid));
            commit.setGraphic(committing ? new Spinner() : null);
        }

        private Node headCell(String words, String tip) {
            Label label = Ui.text(words, "text-xs font-medium");
            label.setTextOverrun(OverrunStyle.ELLIPSIS);
            if (tip != null) {
                Hint.set(label, tip);
            }
            return GridRow.cell(label, Pos.CENTER_LEFT, 8);
        }

        private Node figure(String before, String number, String after) {
            HBox box = new HBox();
            box.setAlignment(Pos.BASELINE_LEFT);
            if (before != null) {
                box.getChildren().add(Ui.text(before, "text-sm"));
            }
            box.getChildren().add(Ui.text(number, "text-sm tnum font-medium"));
            if (after != null) {
                box.getChildren().add(Ui.text(after, "text-sm"));
            }
            return box;
        }

        private Node summary(Map<String, Object> s, String lengthShown, String weightShown) {
            FlowRow pills = new FlowRow(6, 4);
            pills.getChildren().add(new Pill(Tone.SUCCESS, Format.count(ImportModel.count(s, "valid")) + " valid").tid("import-valid"));
            if (ImportModel.count(s, "invalid") > 0) {
                pills.getChildren().add(new Pill(Tone.DANGER, Format.count(ImportModel.count(s, "invalid")) + " with errors").tid("import-invalid"));
            }
            if (ImportModel.count(s, "attention") > 0) {
                pills.getChildren().add(new Pill(Tone.WARNING, Format.count(ImportModel.count(s, "attention")) + " need attention"));
            }
            if (ImportModel.count(s, "missing_weight_records") > 0) {
                pills.getChildren().add(new Pill(Tone.NEUTRAL, Format.count(ImportModel.count(s, "missing_weight_records")) + " without weight"));
            }
            if (ImportModel.count(s, "duplicate_records") > 0) {
                pills.getChildren().add(new Pill(Tone.NEUTRAL, Format.count(ImportModel.count(s, "duplicate_records")) + " duplicates"));
            }
            FlowRow row = new FlowRow(16, 4,
                    figure(null, Format.count(Docs.num(s, "records")), " records"),
                    figure(null, Format.count(Docs.num(s, "units")), " units"),
                    figure(null, Units.formatVolume(Docs.num(s, "volume_m3"), lengthShown), null),
                    figure("Known weight ", Units.formatWeight(Docs.num(s, "known_weight_kg"), weightShown), null),
                    pills).pushRight(pills);
            row.getStyleClass().add("import-summary");
            return Tid.set(row, "import-summary");
        }

        private void updateMapping(List<Map<String, Object>> fields) {
            List<Object> missing = Docs.list(preview, "missing_required");
            Map<String, Object> current = Docs.map(preview, "mapping");
            String fieldsNow = Js.stringify(fields);
            if (!fieldsNow.equals(fieldsShown)) {
                fieldsShown = fieldsNow;
                columnsShown = "";
                mapping.getChildren().clear();
                mapSelects.clear();
                mapLabels.clear();
                for (ImportModel.Group g : ImportModel.groups(fields)) {
                    VBox group = new VBox();
                    group.setPadding(new Insets(0, 0, 8, 0));
                    Label name = Ui.text(g.name(), "label-caps");
                    name.setPadding(new Insets(0, 4, 4, 4));
                    group.getChildren().add(name);
                    for (Map<String, Object> f : g.fields()) {
                        String key = Docs.str(f, "key");
                        boolean required = ImportModel.truthy(f.get("required"));
                        Label label = Ui.text(Docs.str(f, "label", "") + (required ? " *" : ""), "text-xs");
                        label.setTextOverrun(OverrunStyle.ELLIPSIS);
                        Ui.fixed(label, 120, -1);
                        Hint.set(label, Docs.str(f, "label", ""));
                        NativeSelect select = new NativeSelect().tid("map-" + key).cls("map-select");
                        select.setUserData(required);
                        select.onChange(v -> refresh(c -> ImportModel.chooseColumn(c, preview, key, v)));
                        HBox.setHgrow(select, Priority.ALWAYS);
                        HBox line = new HBox(6, label, select);
                        line.setAlignment(Pos.CENTER_LEFT);
                        line.setPadding(new Insets(2, 4, 2, 4));
                        group.getChildren().add(line);
                        mapSelects.put(key, select);
                        mapLabels.put(key, label);
                    }
                    mapping.getChildren().add(group);
                }
            }
            List<Object> fileColumns = Docs.list(preview, "columns");
            String columnsNow = Js.stringify(fileColumns);
            boolean newColumns = !columnsNow.equals(columnsShown);
            columnsShown = columnsNow;
            mapSelects.forEach((key, select) -> {
                if (newColumns) {
                    List<NativeSelect.Option> options = new ArrayList<>();
                    options.add(new NativeSelect.Option("", Boolean.TRUE.equals(select.getUserData()) ? "Choose a column…" : "Not in the file"));
                    for (Object col : fileColumns) {
                        options.add(new NativeSelect.Option(String.valueOf(col), String.valueOf(col)));
                    }
                    select.options(options);
                }
                Object chosen = current.get(key);
                select.value(chosen == null ? "" : chosen.toString());
                boolean lacks = missing.contains(key);
                select.invalid(lacks);
                Label label = mapLabels.get(key);
                Ui.toggleCls(label, "font-medium", lacks);
                Ui.toggleCls(label, "text-danger-fg", lacks);
            });
        }

        // -------------------------------------------------------------- one row of the preview

        /** A cell with an error: typed into, and sent as a correction on leaving it or on Enter. */
        private final class FixCell extends Input {
            private String value = "";
            private String seenKey = "";
            private long row;
            private String field = "";
            private String sent;

            FixCell() {
                cls("fix-input");
                tid("import-fix");
                invalid(true);
                setMaxWidth(Double.MAX_VALUE);
                focusedProperty().addListener((o, a, focused) -> {
                    if (!focused && getScene() != null && isVisible()) {
                        commit();
                    }
                });
                addEventHandler(KeyEvent.KEY_PRESSED, e -> {
                    if (e.getCode() == KeyCode.ENTER) {
                        commit();
                        table.requestFocus();
                        e.consume();
                    }
                });
            }

            private void commit() {
                String text = getText();
                if (text.equals(value) || text.equals(sent)) {
                    return;
                }
                sent = text;
                long r = row;
                String f = field;
                refresh(c -> ImportModel.override(c, r, f, text));
            }

            void show(long row, String field, String value, String message, String label) {
                String key = row + "|" + field + "|" + value;
                this.row = row;
                this.field = field;
                this.value = value;
                if (!key.equals(seenKey)) {
                    seenKey = key;
                    sent = null;
                    value(value);
                }
                Hint.set(this, message);
                label(label);
            }
        }

        private final class PreviewRow extends RowList.Row<Map<String, Object>> {
            private final Label number = Ui.text("", "text-xs tnum text-muted-foreground");
            private final Label status = Ui.text("", "text-xs");
            private final Label notes = Ui.text("", "text-xs");
            private final List<Label> texts = new ArrayList<>();
            private final List<FixCell> fixes = new ArrayList<>();
            private final List<StackPane> cells = new ArrayList<>();
            private String builtFor = "";
            private String statusShown = "";

            PreviewRow(TrackSet tracks) {
                super(tracks, 30);
                cls("row-line");
                Tid.set(this, "import-row");
                notes.setTextOverrun(OverrunStyle.ELLIPSIS);
                status.setGraphicTextGap(4);
                status.setMinWidth(Region.USE_PREF_SIZE);
            }

            private void rebuild() {
                builtFor = columnsKey;
                texts.clear();
                fixes.clear();
                cells.clear();
                getChildren().clear();
                getChildren().add(GridRow.cell(number, Pos.CENTER_LEFT, 8));
                getChildren().add(GridRow.cell(status, Pos.CENTER_LEFT, 8));
                for (int i = 0; i < columns.size(); i++) {
                    Label text = Ui.text("", "text-xs tnum");
                    text.setTextOverrun(OverrunStyle.ELLIPSIS);
                    text.setMinWidth(0);
                    text.setMaxWidth(Double.MAX_VALUE);
                    StackPane cell = GridRow.cell(text, Pos.CENTER_LEFT, 6);
                    texts.add(text);
                    fixes.add(null);
                    cells.add(cell);
                    getChildren().add(cell);
                }
                getChildren().add(GridRow.cell(notes, Pos.CENTER_LEFT, 8));
            }

            @Override
            protected void show(Map<String, Object> r, int index) {
                if (!builtFor.equals(columnsKey)) {
                    rebuild();
                }
                String state = Docs.str(r, "status", "ok");
                long rowNumber = Docs.integer(r, "row", 0);
                Data.set(this, "status", state);
                Ui.toggleCls(this, "row-danger", "error".equals(state));
                number.setText(Js.str(Docs.num(r, "row", 0)));
                if (!state.equals(statusShown)) {
                    statusShown = state;
                    status.setText(ImportModel.statusWord(state));
                    status.getStyleClass().removeAll("text-danger-fg", "text-muted-foreground", "text-warning-fg", "text-success-fg");
                    switch (state) {
                        case "error" -> {
                            status.getStyleClass().add("text-danger-fg");
                            status.setGraphic(Icons.of(Lucide.CIRCLE_ALERT, 14));
                        }
                        case "pending" -> {
                            status.getStyleClass().add("text-muted-foreground");
                            status.setGraphic(null);
                        }
                        case "warning" -> {
                            status.getStyleClass().add("text-warning-fg");
                            status.setGraphic(Icons.of(Lucide.TRIANGLE_ALERT, 14));
                        }
                        default -> {
                            status.getStyleClass().add("text-success-fg");
                            status.setGraphic(Icons.of(Lucide.CIRCLE_CHECK, 14));
                        }
                    }
                }
                for (int i = 0; i < columns.size(); i++) {
                    Map<String, Object> c = columns.get(i);
                    String key = Docs.str(c, "key");
                    Map<String, Object> e = ImportModel.errorOf(r, key);
                    String raw = ImportModel.raw(r, key);
                    Label text = texts.get(i);
                    FixCell fix = fixes.get(i);
                    if (e != null) {
                        if (fix == null) {
                            fix = new FixCell();
                            fixes.set(i, fix);
                            cells.get(i).getChildren().add(fix);
                        }
                        Object value = e.get("value");
                        fix.show(rowNumber, key, value == null ? raw : value.toString(), Docs.str(e, "message", ""),
                                Docs.str(c, "label", "") + ", row " + Js.str(Docs.num(r, "row", 0)));
                    }
                    if (fix != null) {
                        fix.setVisible(e != null);
                        fix.setManaged(e != null);
                    }
                    text.setVisible(e == null);
                    text.setManaged(e == null);
                    text.setText(raw);
                    Hint.set(text, raw);
                }
                List<String> all = ImportModel.notes(r);
                notes.setText(String.join(" · ", all));
                Hint.set(notes, String.join("\n", all));
                Ui.toggleCls(notes, "text-danger-fg", "error".equals(state));
                Ui.toggleCls(notes, "text-muted-foreground", !"error".equals(state));
            }
        }
    }
}
