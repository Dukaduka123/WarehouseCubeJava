package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Field;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Modal;
import com.warehousecube.ui.kit.Switch;
import com.warehousecube.ui.kit.Textarea;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.kit.UnitField;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.state.Api;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Loop;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * The form for every field of one truck. It works on a draft: nothing reaches the project
 * until the truck is saved. The draft is checked by the backend a moment after each change;
 * what it finds is shown under the fields and keeps the truck from being saved.
 */
final class TruckEditor {
    private final Store store;
    private final boolean isNew;
    private final Map<String, Object> original;
    private final Modal dialog = new Modal().maxWidth(768).maxHeight(0.92).tid("truck-editor");

    private Map<String, Object> draft;
    private List<Map<String, Object>> problems = List.of();
    private Double volume;
    private boolean checked;
    private int run;
    private Loop.Cancel timer;
    private boolean closed;

    private final Label description = Modal.description("");
    private final Input name = new Input().tid("truck-name");
    private final Field nameField = new Field("Name", name);
    private final Switch verified = new Switch().tid("truck-verified");
    private final Callout unverified = new Callout(Tone.WARNING, null, TruckModel.UNVERIFIED_TEXT + ".");
    /** The number fields by the key of the truck they edit, with how the stored value is shown in each. */
    private final Map<String, UnitField> fields = new LinkedHashMap<>();
    private final Map<String, Boolean> emptyWhenZero = new LinkedHashMap<>();
    private final StructuresEditor structures;
    private final Textarea note = new Textarea();
    private final VBox problemsHolder = new VBox();
    private final Btn saveCustom = new Btn("Save for future use", Lucide.BOOKMARK).variant(Btn.Variant.OUTLINE).tid("save-custom-truck");
    private final Label volumeText = Ui.text("", "tnum text-xs text-muted-foreground");
    private final Btn save = new Btn().tid("truck-save");

    TruckEditor(Store store, String id) {
        this.store = store;
        this.isNew = "new".equals(id);
        AppState s = store.get();
        List<Map<String, Object>> trucks = Docs.maps(s.project(), "trucks");
        this.original = Docs.byKey(trucks, "id", id);
        this.draft = original != null ? original : Project.truckFrom(null, "Custom truck", TruckModel.names(trucks), null);
        this.structures = new StructuresEditor(store, list -> patch("structures", list));
        build();
        refresh();
        check();
    }

    Modal dialog() {
        return dialog;
    }

    // ------------------------------------------------------------------ the draft

    private void patch(Object... kv) {
        draft = Docs.with(draft, kv);
        refresh();
        check();
    }

    /** Ask the backend about the draft once it has been left alone for 300 milliseconds; only the latest answer counts. */
    private void check() {
        int mine = ++run;
        if (timer != null) {
            timer.cancel();
        }
        if (closed) {
            return;
        }
        Map<String, Object> asked = draft;
        timer = store.loop().later(300, () -> store.api().checkTruck(asked).thenRun(r -> {
            if (mine == run) {
                problems = TruckModel.problemsOf(r);
                volume = Docs.num(r, "usable_volume_m3");
                checked = true;
                refresh();
            }
        }).rescue(e -> {
            if (mine == run) {
                problems = List.of(Docs.of("field", null, "message", Api.errorText(e)));
                checked = true;
                refresh();
            }
            return null;
        }));
    }

    private void close() {
        closed = true;
        run++;
        if (timer != null) {
            timer.cancel();
        }
    }

    private void saveTruck() {
        Map<String, Object> truck = TruckModel.trimmed(draft);
        if (isNew) {
            store.addTruck(truck, Docs.str(truck, "name"), null);
        } else {
            store.updateTruck(truck);
        }
        store.openDialog(null);
    }

    // ------------------------------------------------------------------ the form

    private UnitField number(String key, String label, UnitField.Quantity quantity, boolean zeroIsEmpty) {
        UnitField field = new UnitField(store, label, quantity);
        Bits.wrapLabel(field);
        fields.put(key, field);
        emptyWhenZero.put(key, zeroIsEmpty);
        return field;
    }

    /** A size that must be given: the field is empty while it is zero, and emptying it stores zero. */
    private UnitField size(String key, String label, String testId) {
        return number(key, label, UnitField.Quantity.LENGTH, true).required(true).testId(testId).onChange(v -> patch(key, TruckModel.orZero(v)));
    }

    /** A value that may be left open: emptying the field stores nothing. */
    private UnitField open(String key, String label, UnitField.Quantity quantity, Double min, String placeholder) {
        UnitField field = number(key, label, quantity, false).placeholder(placeholder).onChange(v -> patch(key, v));
        if (min != null) {
            field.min(min);
        }
        return field;
    }

    /** A clearance: emptying the field stores zero. */
    private UnitField clearance(String key, String label) {
        return number(key, label, UnitField.Quantity.LENGTH, false).min(0.0).onChange(v -> patch(key, TruckModel.orZero(v)));
    }

    private static GridPane grid(int columns, Node... cells) {
        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(12);
        for (int i = 0; i < columns; i++) {
            ColumnConstraints c = new ColumnConstraints();
            c.setPercentWidth(100.0 / columns);
            c.setFillWidth(true);
            grid.getColumnConstraints().add(c);
        }
        for (int i = 0; i < cells.length; i++) {
            GridPane.setValignment(cells[i], javafx.geometry.VPos.TOP);
            grid.add(cells[i], i % columns, i / columns);
        }
        return grid;
    }

    private static VBox section(String title, String words, Node content) {
        VBox box = new VBox();
        Label heading = Ui.text(title, "text-sm font-medium");
        box.getChildren().add(heading);
        if (words != null) {
            Label p = Ui.wrapped(words, "text-xs text-muted-foreground");
            VBox.setMargin(p, new Insets(2, 0, 0, 0));
            box.getChildren().add(p);
        }
        VBox.setMargin(content, new Insets(6, 0, 0, 0));
        box.getChildren().add(content);
        box.setFillWidth(true);
        return box;
    }

    private void build() {
        Bits.root(dialog.panel());
        VBox header = new VBox(8, Modal.title(TruckModel.editorTitle(isNew, original)), description);
        header.getStyleClass().add("modal-header");
        dialog.panel().getChildren().add(0, header);
        Ui.watch(description, store.select(s -> Store.lengthUnit(s) + "|" + Store.weightUnit(s)), u -> {
            description.setText(TruckModel.editorDescription(Store.lengthUnit(store.get()), Store.weightUnit(store.get())));
            refresh();
        });

        name.onInput(text -> patch("name", text));
        verified.onChange(v -> patch("verified", v));
        HBox.setHgrow(nameField, Priority.ALWAYS);
        Label verifiedWords = Ui.text("Verified dimensions", "text-sm");
        Label measured = Ui.text("(measured on this equipment)", "text-xs text-muted-foreground");
        Bits.clickToggles(verifiedWords, verified);
        Bits.clickToggles(measured, verified);
        HBox words = new HBox(4, verifiedWords, measured);
        words.setAlignment(Pos.BASELINE_LEFT);
        HBox verify = Ui.row(2, verified, words);
        verify.setPadding(new Insets(0, 0, 6, 0));
        verify.setMinWidth(Region.USE_PREF_SIZE);
        HBox top = new HBox(12, nameField, verify);
        top.setAlignment(Pos.BOTTOM_LEFT);
        top.setFillHeight(false);

        Node space = grid(4,
                size("length_cm", "Inside length", "truck-length"),
                size("width_cm", "Inside width", "truck-width"),
                size("height_cm", "Inside height", "truck-height"),
                open("max_payload_kg", "Maximum payload", UnitField.Quantity.WEIGHT, 0.0, "not limited").testId("truck-payload"),
                open("door_width_cm", "Door opening width", UnitField.Quantity.LENGTH, 0.0, "as the inside"),
                open("door_height_cm", "Door opening height", UnitField.Quantity.LENGTH, 0.0, "as the inside"),
                clearance("clearance_top_cm", "Keep free under the roof"),
                clearance("clearance_rear_cm", "Keep free at the doors"));

        Node axles = grid(3,
                open("front_support_cm", "Front support (kingpin / front axle) from front wall", UnitField.Quantity.LENGTH, null, "not set"),
                open("rear_support_cm", "Rear axle group from front wall", UnitField.Quantity.LENGTH, null, "not set"),
                open("axle_count", "Number of axles", UnitField.Quantity.PLAIN, 0.0, "not set").integer(true),
                open("max_front_kg", "Maximum weight on the front support", UnitField.Quantity.WEIGHT, 0.0, "not limited"),
                open("max_rear_kg", "Maximum weight on the rear axles", UnitField.Quantity.WEIGHT, 0.0, "not limited"),
                open("floor_limit_kg_m2", "Floor load limit", UnitField.Quantity.FLOOR, 0.0, "not limited"));

        note.onInput(text -> patch("note", text));
        Field noteField = new Field("Note", note);

        VBox form = new VBox(16, top, unverified,
                section("Loading space", null, space),
                section("Axles and supports", "Optional. Used to estimate how the weight is shared between the front and the rear.", axles),
                section("Built into the body", "Freight is never placed inside these.", structures.node()),
                noteField, problemsHolder);
        form.setPadding(new Insets(0, 4, 4, 4));
        form.setFillWidth(true);
        dialog.body().getChildren().add(TruckDialogs.scroller(form));

        saveCustom.onClick(() -> {
            Map<String, Object> truck = TruckModel.trimmed(draft);
            store.saveCustomTruck(truck, Docs.str(truck, "name"), null);
        });
        save.text(isNew ? "Add truck" : "Save changes").onClick(this::saveTruck);
        Btn cancel = new Btn("Cancel").variant(Btn.Variant.GHOST).onClick(() -> store.openDialog(null));
        HBox left = Ui.row(3, saveCustom, volumeText);
        dialog.footer(left, Ui.spacer(), cancel, save);
        dialog.initialFocus(name);
        dialog.onClosed(this::close);
    }

    /** Bring every control in line with the draft and with what the backend said about it. */
    private void refresh() {
        AppState s = store.get();
        BiFunction<String, Boolean, Double> shown = (key, zeroIsEmpty) -> zeroIsEmpty ? TruckModel.sizeOrNull(draft, key) : Docs.num(draft, key);
        Map<String, String> errors = TruckModel.fieldErrors(problems);
        String nameProblem = TruckModel.nameProblem(draft, Docs.maps(s.project(), "trucks"));

        name.value(Docs.str(draft, "name", ""));
        nameField.error(nameProblem);
        verified.checked(Docs.bool(draft, "verified"));
        Bits.shown(unverified, !Docs.bool(draft, "verified") && draft.get("preset") instanceof String p && !p.isEmpty());
        for (Map.Entry<String, UnitField> f : fields.entrySet()) {
            f.getValue().value(shown.apply(f.getKey(), emptyWhenZero.get(f.getKey())));
            f.getValue().error(errors.get(f.getKey()));
        }
        structures.show(Docs.maps(draft, "structures"));
        note.value(Docs.str(draft, "note", ""));

        if (problems.isEmpty()) {
            problemsHolder.getChildren().clear();
        } else {
            List<String> messages = new ArrayList<>();
            for (Map<String, Object> p : problems) {
                messages.add(Docs.str(p, "message", ""));
            }
            problemsHolder.getChildren().setAll(new Callout(Tone.DANGER, "This truck cannot be used yet").body(Bits.bullets(messages, "text-sm", 0)).tid("truck-problems"));
        }
        Bits.shown(problemsHolder, !problems.isEmpty());

        boolean canSave = TruckModel.canSave(checked, problems, nameProblem);
        saveCustom.setDisable(!canSave);
        save.setDisable(!canSave);
        boolean showVolume = volume != null && problems.isEmpty();
        Bits.shown(volumeText, showVolume);
        volumeText.setText(showVolume ? TruckModel.usableVolumeText(volume, Store.lengthUnit(s)) : "");
    }
}
