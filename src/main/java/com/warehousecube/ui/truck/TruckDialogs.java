package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Modal;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/** Adding a truck (presets, saved trucks, custom) and editing every field of one. */
public final class TruckDialogs {
    private TruckDialogs() {
    }

    /** The dialog that offers the saved trucks and the standard equipment, and the way to a truck of one's own. */
    public static Modal addTruck(Store store) {
        Modal dialog = new Modal().maxWidth(768).maxHeight(0.9).tid("add-truck-dialog");
        Bits.root(dialog.panel());
        dialog.header("Add a truck", "Pick the equipment you are loading. Every value can be changed afterwards.");

        VBox content = Bits.live(new VBox(16), store,
                s -> new Object[] {s.customTrucks(), s.boot(), Store.lengthUnit(s), Store.weightUnit(s)}, s -> sections(store, s));
        content.setPadding(new Insets(0, 4, 0, 4));
        content.setFillWidth(true);
        dialog.body().getChildren().add(scroller(content));

        Btn custom = new Btn("Custom truck: enter my own dimensions", Lucide.PENCIL_RULER).variant(Btn.Variant.OUTLINE).tid("custom-truck")
                .onClick(() -> store.openDialog("editTruck", "new"));
        Btn cancel = new Btn("Cancel").variant(Btn.Variant.GHOST).onClick(() -> store.openDialog(null));
        dialog.footer(custom, Ui.spacer(), cancel);
        return dialog;
    }

    /** The truck editor for the truck the state names ("new": a truck that does not exist yet). */
    public static Modal editTruck(Store store) {
        return new TruckEditor(store, store.get().editTruckId()).dialog();
    }

    /** The scrolling middle of a dialog: as high as its content until the dialog is as high as it may be. */
    static ScrollPane scroller(Region content) {
        ScrollPane scroll = Bits.fitScroll(content);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        VBox.setMargin(scroll, new Insets(0, -4, 0, -4));
        return scroll;
    }

    private static List<Node> sections(Store store, AppState s) {
        String length = Store.lengthUnit(s);
        String weight = Store.weightUnit(s);
        List<Node> out = new ArrayList<>();
        if (!s.customTrucks().isEmpty()) {
            List<Node> cards = new ArrayList<>();
            for (Map<String, Object> c : s.customTrucks()) {
                Map<String, Object> truck = Docs.map(c, "truck");
                String label = Docs.str(c, "label", "");
                String key = Docs.str(c, "key");
                cards.add(card(label, TruckModel.savedNote(c), truck, "saved-truck-" + key, length, weight,
                        () -> pick(store, truck, label, Docs.str(truck, "preset")), () -> store.deleteCustomTruck(key)));
            }
            out.add(new VBox(6, heading(Lucide.BOOKMARK, "Your saved trucks"), grid(cards)));
        }
        List<Node> cards = new ArrayList<>();
        for (Map<String, Object> p : Docs.maps(s.boot(), "presets")) {
            String label = Docs.str(p, "label", "");
            String key = Docs.str(p, "key");
            cards.add(card(label, Docs.str(p, "note"), Docs.map(p, "truck"), "preset-" + key, length, weight,
                    () -> pick(store, TruckModel.presetTemplate(p), label, key), null));
        }
        Callout warning = new Callout(Tone.WARNING, null, TruckModel.UNVERIFIED_TEXT + ". Real trailers differ by make, year and options.");
        VBox.setMargin(warning, new Insets(0, 0, 2, 0));
        out.add(new VBox(6, heading(Lucide.TRUCK, "Standard equipment"), warning, grid(cards)));
        return out;
    }

    private static void pick(Store store, Map<String, Object> template, String label, String presetKey) {
        store.addTruck(template, label, presetKey);
        store.openDialog(null);
    }

    private static Node heading(Lucide icon, String text) {
        return Ui.row(1.5, Icons.of(icon, 14), Ui.text(text, "text-sm font-medium"));
    }

    /** Cards three to a row, all of one width, those of a row of one height. */
    private static GridPane grid(List<Node> cards) {
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(8);
        for (int i = 0; i < 3; i++) {
            ColumnConstraints c = new ColumnConstraints();
            c.setPercentWidth(100.0 / 3);
            c.setFillWidth(true);
            grid.getColumnConstraints().add(c);
        }
        for (int i = 0; i < cards.size(); i++) {
            Node card = cards.get(i);
            GridPane.setFillHeight(card, true);
            GridPane.setVgrow(card, Priority.ALWAYS);
            grid.add(card, i % 3, i / 3);
        }
        return grid;
    }

    private static Node card(String label, String note, Map<String, Object> truck, String testId, String lengthUnit, String weightUnit, Runnable onPick,
            Runnable onDelete) {
        Label title = Ui.wrapped(label, "text-sm font-medium");
        title.setPadding(new Insets(0, 24, 0, 0));
        VBox lines = new VBox(2, title,
                Ui.wrapped(TruckModel.dimsText(truck, lengthUnit), "tnum text-xs text-muted-foreground"),
                Ui.wrapped(TruckModel.cardPayloadText(truck, weightUnit), "tnum text-xs text-muted-foreground"));
        if (note != null && !note.isEmpty()) {
            Label words = Ui.text(note, "text-xs text-muted-foreground");
            words.setWrapText(true);
            // two lines at most; what does not fit ends in an ellipsis
            words.setMaxHeight(36);
            VBox.setMargin(words, new Insets(2, 0, 0, 0));
            lines.getChildren().add(words);
        }
        lines.setMinWidth(0);
        HBox.setHgrow(lines, Priority.ALWAYS);
        Clickable button = new Clickable(lines).cls("template-card").tid(testId).onClick(onPick);
        button.setAlignment(Pos.TOP_LEFT);
        button.setMaxHeight(Double.MAX_VALUE);
        if (onDelete == null) {
            return button;
        }
        Btn delete = new Btn(Lucide.TRASH_2).variant(Btn.Variant.GHOST).size(Btn.Size.ICON_SM).iconSize(14).label("Delete saved truck " + label).onClick(onDelete);
        StackPane.setAlignment(delete, Pos.TOP_RIGHT);
        StackPane.setMargin(delete, new Insets(4, 4, 0, 0));
        StackPane stack = new StackPane(button, delete);
        stack.setMaxHeight(Double.MAX_VALUE);
        return stack;
    }
}
