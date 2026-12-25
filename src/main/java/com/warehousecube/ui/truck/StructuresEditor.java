package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Field;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Switch;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.kit.UnitField;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Structures;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * What is built into the body of a truck, as a list of rows: the kind of each structure,
 * where it is, how large, and whether freight may stand on it. Every change is reported
 * as a new list.
 */
final class StructuresEditor {
    private final Store store;
    private final Consumer<List<Map<String, Object>>> onChange;
    private final List<TruckModel.Choice> kinds;
    private final Label empty = Ui.wrapped(
            "Nothing is built into the body. Add wheel wells, a refrigeration unit or an area to keep clear if this truck has them.", "text-sm text-muted-foreground");
    private final VBox rowsBox = new VBox(8);
    private final VBox root;
    private final List<Row> rows = new ArrayList<>();
    private List<Map<String, Object>> list = List.of();

    StructuresEditor(Store store, Consumer<List<Map<String, Object>>> onChange) {
        this.store = store;
        this.onChange = onChange;
        this.kinds = TruckModel.structureKinds(store.get().boot());
        FlowPane add = new FlowPane(6, 6);
        for (TruckModel.Choice k : kinds) {
            add.getChildren().add(new Btn(k.label(), Lucide.PLUS).variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("add-structure-" + k.value())
                    .onClick(() -> onChange.accept(Docs.append(list, TruckModel.newStructure(k.value())))));
        }
        root = new VBox(8, empty, rowsBox, add);
        root.setFillWidth(true);
    }

    Node node() {
        return root;
    }

    /**
     * Show a list. A row is made anew only when it needs other controls than before (another
     * kind, carrying freight or not); otherwise its fields are brought in line and what is being typed stays.
     */
    void show(List<Map<String, Object>> next) {
        list = next;
        while (rows.size() > next.size()) {
            rows.remove(rows.size() - 1);
            rowsBox.getChildren().remove(rowsBox.getChildren().size() - 1);
        }
        for (int i = 0; i < next.size(); i++) {
            String shape = TruckModel.structuresShape(List.of(next.get(i)));
            if (i >= rows.size()) {
                Row row = new Row(i, next.get(i), shape);
                rows.add(row);
                rowsBox.getChildren().add(row.node);
            } else if (!rows.get(i).shape.equals(shape)) {
                Row before = rows.get(i);
                boolean onKind = before.kind.isFocused();
                boolean onBears = before.bears != null && before.bears.isFocused();
                Row row = new Row(i, next.get(i), shape);
                rows.set(i, row);
                rowsBox.getChildren().set(i, row.node);
                // the keyboard stays on the control that was used
                if (onKind) {
                    row.kind.requestFocus();
                } else if (onBears && row.bears != null) {
                    row.bears.requestFocus();
                }
            }
        }
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).sync(next.get(i));
        }
        Bits.shown(empty, next.isEmpty());
        Bits.shown(rowsBox, !next.isEmpty());
    }

    private void patch(int index, Object... kv) {
        onChange.accept(TruckModel.patchStructure(list, index, Docs.of(kv)));
    }

    private final class Row {
        final VBox node = new VBox();
        /** The kind and whether it carries freight: what decides which controls the row has. */
        final String shape;
        private final NativeSelect kind = new NativeSelect();
        private final Input name = new Input();
        private final UnitField x;
        private final UnitField y;
        private final UnitField z;
        private final UnitField length;
        private final UnitField width;
        private final UnitField height;
        private Switch bears;
        private UnitField maxLoad;
        private Switch floor;

        Row(int i, Map<String, Object> s, String shape) {
            this.shape = shape;
            Structures.Kind info = TruckModel.kindInfo(Docs.str(s, "kind"));
            for (TruckModel.Choice k : kinds) {
                kind.option(k.value(), k.label());
            }
            kind.onChange(v -> onChange.accept(TruckModel.patchStructure(list, i, TruckModel.kindPatch(list.get(i), v))));
            Field kindField = new Field("Kind", kind);
            Ui.fixed(kindField, 176, -1);
            name.placeholder(info == null ? null : info.label()).onInput(text -> patch(i, "name", text));
            Field nameField = new Field("Name (optional)", name);
            HBox.setHgrow(nameField, Priority.ALWAYS);
            Btn remove = new Btn(Lucide.TRASH_2).variant(Btn.Variant.GHOST).size(Btn.Size.ICON).label("Remove this structure")
                    .onClick(() -> onChange.accept(TruckModel.removeStructure(list, i)));
            HBox head = new HBox(8, kindField, nameField, remove);
            head.setAlignment(Pos.BOTTOM_LEFT);
            node.getChildren().add(head);
            if (info != null && info.note() != null && !info.note().isEmpty()) {
                node.getChildren().add(Bits.top(Ui.wrapped(info.note(), "text-xs text-muted-foreground"), 4));
            }

            x = new UnitField(store, "From front wall", UnitField.Quantity.LENGTH).min(0.0).onChange(v -> patch(i, "x_cm", TruckModel.orZero(v)));
            y = new UnitField(store, "From left wall", UnitField.Quantity.LENGTH).min(0.0).onChange(v -> patch(i, "y_cm", TruckModel.orZero(v)));
            z = new UnitField(store, "Above floor", UnitField.Quantity.LENGTH).min(0.0).onChange(v -> patch(i, "z_cm", TruckModel.orZero(v)));
            length = new UnitField(store, "Length", UnitField.Quantity.LENGTH).required(true).onChange(v -> patch(i, "length_cm", TruckModel.orZero(v)));
            width = new UnitField(store, "Width", UnitField.Quantity.LENGTH).required(true).onChange(v -> patch(i, "width_cm", TruckModel.orZero(v)));
            height = new UnitField(store, "Height", UnitField.Quantity.LENGTH).required(true).onChange(v -> patch(i, "height_cm", TruckModel.orZero(v)));
            GridPane grid = new GridPane();
            grid.setHgap(8);
            grid.setVgap(8);
            UnitField[] cells = {x, y, z, length, width, height};
            for (int c = 0; c < cells.length; c++) {
                ColumnConstraints col = new ColumnConstraints();
                col.setPercentWidth(100.0 / cells.length);
                col.setFillWidth(true);
                grid.getColumnConstraints().add(col);
                GridPane.setValignment(cells[c], VPos.TOP);
                grid.add(cells[c], c, 0);
            }
            node.getChildren().add(Bits.top(grid, 8));

            if (!"keep_clear".equals(Docs.str(s, "kind"))) {
                FlowPane load = new FlowPane(16, 8);
                load.setRowValignment(VPos.BOTTOM);
                bears = new Switch().onChange(v -> onChange.accept(TruckModel.patchStructure(list, i, TruckModel.bearsPatch(list.get(i), v))));
                load.getChildren().add(switchLabel(bears, "Freight may stand on it"));
                if (Docs.bool(s, "bears_load")) {
                    maxLoad = new UnitField(store, "It carries at most", UnitField.Quantity.WEIGHT).min(0.0).placeholder("not limited")
                            .onChange(v -> patch(i, "max_load_kg", v));
                    Ui.fixed(maxLoad, 160, -1);
                    floor = new Switch().onChange(v -> patch(i, "is_floor", v));
                    load.getChildren().addAll(maxLoad, switchLabel(floor, "It is part of the floor"));
                }
                node.getChildren().add(Bits.top(load, 8));
            }
            node.getStyleClass().add("structure-card");
            node.setFillWidth(true);
            Tid.set(node, "structure-row");
        }

        private HBox switchLabel(Switch sw, String words) {
            Label l = Ui.text(words, "text-sm");
            Bits.clickToggles(l, sw);
            HBox row = Ui.row(2, sw, l);
            row.setMinHeight(32);
            row.setPadding(Insets.EMPTY);
            return row;
        }

        void sync(Map<String, Object> s) {
            kind.value(Docs.str(s, "kind"));
            name.value(Docs.str(s, "name", ""));
            x.value(Docs.num(s, "x_cm"));
            y.value(Docs.num(s, "y_cm"));
            z.value(Docs.num(s, "z_cm"));
            length.value(TruckModel.sizeOrNull(s, "length_cm"));
            width.value(TruckModel.sizeOrNull(s, "width_cm"));
            height.value(TruckModel.sizeOrNull(s, "height_cm"));
            if (bears != null) {
                bears.checked(Docs.bool(s, "bears_load"));
            }
            if (maxLoad != null) {
                maxLoad.value(Docs.num(s, "max_load_kg"));
                floor.checked(Docs.bool(s, "is_floor"));
            }
        }
    }
}
