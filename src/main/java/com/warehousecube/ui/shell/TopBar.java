package com.warehousecube.ui.shell;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.DropMenu;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Popover;
import com.warehousecube.ui.kit.Sep;
import com.warehousecube.ui.kit.Spinner;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.List;
import java.util.Map;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/** The top bar: project name, New / Open / Save, recent projects, units, theme. */
public final class TopBar extends HBox {
    private final Store store;

    public TopBar(Store store) {
        this.store = store;
        getStyleClass().add("top-bar");
        Tid.set(this, "top-bar");

        Label warehouse = Ui.text("Warehouse", "brand leading-none");
        Label cube = Ui.text("Cube", "brand leading-none text-primary");
        HBox brand = new HBox(8, new LogoMark(), new HBox(warehouse, cube));
        brand.setAlignment(Pos.CENTER_LEFT);
        brand.setPadding(new Insets(0, 4, 0, 0));
        brand.setMinWidth(USE_PREF_SIZE);
        ((HBox) brand.getChildren().get(1)).setAlignment(Pos.CENTER_LEFT);

        Label unsaved = Ui.text("", "text-xs");
        unsaved.setMinWidth(USE_PREF_SIZE);
        Tid.set(unsaved, "unsaved-indicator");
        Ui.watch(this, store.select(s -> (s.dirty() ? "1" : "0") + (s.path() == null ? "" : s.path())), x -> {
            AppState s = store.get();
            unsaved.setText(s.dirty() ? "● Unsaved changes" : s.path() != null ? "Saved" : "");
            unsaved.getStyleClass().removeAll("font-medium", "text-warning-fg", "text-muted-foreground");
            unsaved.getStyleClass().addAll(s.dirty() ? List.of("font-medium", "text-warning-fg") : List.of("text-muted-foreground"));
            unsaved.getProperties().put("dirty", s.dirty());
            Tip.install(unsaved, s.path() != null ? s.path() : "Not saved to a file yet", Side.BOTTOM);
        });

        Label busyText = Ui.text("", "text-xs");
        HBox busy = new HBox(6, new Spinner(14), busyText);
        busy.getStyleClass().add("text-muted-foreground");
        busy.setAlignment(Pos.CENTER_LEFT);
        busy.setMinWidth(USE_PREF_SIZE);
        Ui.watch(this, store.select(AppState::busy), text -> {
            boolean on = text != null && !text.isEmpty();
            busyText.setText(on ? text : "");
            busy.setVisible(on);
            busy.setManaged(on);
        });

        Btn newButton = new Btn("New", Lucide.FILE_PLUS_2).variant(Btn.Variant.GHOST).size(Btn.Size.SM).height(32).tid("new-button")
                .tip("Start a new, empty project", Side.BOTTOM).onClick(store::newProjectAction);
        Btn open = new Btn("Open", Lucide.FOLDER_OPEN).variant(Btn.Variant.GHOST).size(Btn.Size.SM).height(32).cls("rounded-r-none").tid("open-button")
                .tip("Open a project file (Ctrl+O)", Side.BOTTOM).onClick(() -> store.openProject(null));
        Btn recent = new Btn(Lucide.CHEVRON_DOWN).variant(Btn.Variant.GHOST).size(Btn.Size.ICON).iconSize(14).width(24).cls("rounded-l-none")
                .label("Recent projects").tid("recent-button");
        DropMenu recentMenu = new DropMenu().width(320).align(DropMenu.Align.END).tid("recent-menu");
        recent.onClick(() -> {
            fillRecent(recentMenu);
            recentMenu.toggle(recent);
        });
        Ui.watch(this, store.select(AppState::recent), r -> {
            if (recentMenu.isShowing()) {
                fillRecent(recentMenu);
            }
        });
        HBox openGroup = new HBox(open, recent);
        openGroup.setAlignment(Pos.CENTER_LEFT);

        Btn save = new Btn("Save", Lucide.SAVE).variant(Btn.Variant.GHOST).size(Btn.Size.SM).height(32).tid("save-button")
                .tip("Save the project (Ctrl+S)", Side.BOTTOM).onClick(() -> store.saveProject(false));
        Ui.watch(this, store.select(AppState::dirty), dirty -> save.variant(dirty ? Btn.Variant.DEFAULT : Btn.Variant.GHOST));
        Btn saveAs = new Btn("Save As", Lucide.SAVE_ALL).variant(Btn.Variant.GHOST).size(Btn.Size.SM).height(32).tid("save-as-button")
                .tip("Save under another name (Ctrl+Shift+S)", Side.BOTTOM).onClick(() -> store.saveProject(true));

        Sep divider = Sep.vertical(24);
        HBox.setMargin(divider, new Insets(0, 4, 0, 4));

        Btn theme = new Btn(Lucide.MOON).variant(Btn.Variant.GHOST).size(Btn.Size.ICON).tid("theme-toggle");
        theme.onClick(() -> store.setTheme("dark".equals(store.get().resolvedTheme()) ? "light" : "dark"));
        Ui.watch(this, store.select(s -> s.resolvedTheme() + "|" + (s.boot() == null ? "" : String.valueOf(s.boot().get("app_version")))), x -> {
            AppState s = store.get();
            boolean dark = "dark".equals(s.resolvedTheme());
            theme.icon(dark ? Lucide.SUN : Lucide.MOON);
            theme.label(dark ? "Switch to the light theme" : "Switch to the dark theme");
            theme.tip((dark ? "Light theme" : "Dark theme") + (s.boot() != null ? " · version " + s.boot().get("app_version") : ""), Side.BOTTOM);
        });

        HBox actions = new HBox(4, newButton, openGroup, save, saveAs, divider, unitsMenu(), theme);
        actions.setAlignment(Pos.CENTER_LEFT);
        actions.setMinWidth(USE_PREF_SIZE);

        getChildren().addAll(brand, Sep.vertical(24), projectName(), unsaved, busy, Ui.spacer(), actions);
    }

    private Input projectName() {
        Input name = new Input().cls("input-ghost").tid("project-name").label("Project name");
        name.getStyleClass().remove("input");
        name.setPrefWidth(224);
        name.setMaxWidth(224);
        name.setMinWidth(60);
        HBox.setHgrow(name, Priority.SOMETIMES);
        Tip.install(name, "Project name (click to rename)", Side.BOTTOM);
        Ui.watch(this, store.select(s -> Docs.str(s.project(), "name", "")), name::value);
        Runnable commit = () -> {
            String next = Js.trim(name.getText() == null ? "" : name.getText());
            if (next.isEmpty()) {
                next = "Untitled load";
            }
            name.value(next);
            store.setName(next);
        };
        name.focusedProperty().addListener((o, was, focused) -> {
            if (was && !focused) {
                commit.run();
            }
        });
        name.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                e.consume();
                requestFocus();
            } else if (e.getCode() == KeyCode.ESCAPE) {
                e.consume();
                name.value(Docs.str(store.get().project(), "name", ""));
                requestFocus();
            }
        });
        setFocusTraversable(false);
        return name;
    }

    private void fillRecent(DropMenu menu) {
        menu.clear();
        menu.label("Recent projects");
        menu.separator();
        List<Map<String, Object>> recent = store.get().recent();
        if (recent.isEmpty()) {
            Label none = Ui.text("No project has been saved yet.", "text-sm text-muted-foreground");
            none.setPadding(new Insets(12, 8, 12, 8));
            menu.node(none);
        }
        for (Map<String, Object> r : recent) {
            String path = Docs.str(r, "path", "");
            String title = Docs.str(r, "name", "");
            boolean exists = Docs.bool(r, "exists");
            VBox text = new VBox();
            text.setMinWidth(0);
            Label nameLabel = Ui.text(title, "text-sm font-medium");
            Label pathLabel = Ui.text(exists ? path : "File not found: " + path, "text-xs text-muted-foreground");
            Tip.install(pathLabel, path, Side.BOTTOM);
            text.getChildren().addAll(nameLabel, pathLabel);
            String savedAt = Docs.str(r, "saved_at");
            if (savedAt != null && !savedAt.isEmpty()) {
                text.getChildren().add(Ui.text(Format.dateTime(savedAt), "text-xs text-muted-foreground"));
            }
            HBox.setHgrow(text, Priority.ALWAYS);
            StackPane remove = new StackPane(Icons.of(Lucide.X, 14));
            remove.getStyleClass().addAll("recent-remove", "text-muted-foreground");
            remove.setPadding(new Insets(4));
            remove.setMaxSize(USE_PREF_SIZE, USE_PREF_SIZE);
            remove.setAccessibleText("Remove " + title + " from the list");
            Tid.set(remove, "recent-remove");
            remove.setOnMouseClicked(e -> {
                e.consume();
                store.removeRecent(path);
            });
            HBox row = new HBox(8, text, remove);
            row.setAlignment(Pos.TOP_LEFT);
            DropMenu.Item item = menu.item(row, exists ? () -> store.openProject(path) : null).tid("recent-item");
            item.setAlignment(Pos.TOP_LEFT);
            // a file that is gone cannot be opened, but it can still be taken off the list
            if (!exists) {
                text.setOpacity(0.5);
                item.keepOpen();
                item.getProperties().put("missing", true);
            }
        }
    }

    private Btn unitsMenu() {
        Label shown = Ui.text("", "tnum");
        HBox inside = new HBox(6, Icons.of(Lucide.RULER, 14), shown, Icons.of(Lucide.CHEVRON_DOWN, 14, "text-muted-foreground"));
        inside.setAlignment(Pos.CENTER);
        Btn button = new Btn().variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).height(32).tid("units-button");
        button.setGraphic(inside);
        button.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);

        Popover popover = new Popover().width(256).padding(3).gap(0).align(Popover.Align.END);
        Label title = Ui.text("Units", "text-sm font-medium");
        Label words = Ui.wrapped("How sizes and weights are shown and typed. Switching never changes the data.", "text-xs text-muted-foreground");
        VBox.setMargin(words, new Insets(2, 0, 0, 0));

        Button imperial = segment("Imperial", "in · lb", "units-imperial");
        Button metric = segment("Metric", "cm · kg", "units-metric");
        imperial.setOnAction(e -> store.setUnits("in", "lb"));
        metric.setOnAction(e -> store.setUnits("cm", "kg"));
        GridPane system = new GridPane();
        system.getStyleClass().add("segmented");
        system.setAccessibleText("Unit system");
        system.getColumnConstraints().addAll(half(), half());
        system.add(imperial, 0, 0);
        system.add(metric, 1, 0);
        VBox.setMargin(system, new Insets(10, 0, 0, 0));

        NativeSelect length = new NativeSelect().tid("units-length").cls("text-foreground");
        for (Units.Option u : Units.LENGTH_UNITS) {
            length.option(u.key(), u.label() + " (" + u.key() + ")");
        }
        NativeSelect weight = new NativeSelect().tid("units-weight").cls("text-foreground");
        for (Units.Option u : Units.WEIGHT_UNITS) {
            weight.option(u.key(), u.label() + " (" + u.key() + ")");
        }
        length.onChange(v -> store.setUnits(v, Store.weightUnit(store.get())));
        weight.onChange(v -> store.setUnits(Store.lengthUnit(store.get()), v));
        GridPane selects = new GridPane();
        selects.setHgap(8);
        selects.getColumnConstraints().addAll(half(), half());
        selects.add(labelled("Length", length), 0, 0);
        selects.add(labelled("Weight", weight), 1, 0);
        VBox.setMargin(selects, new Insets(12, 0, 0, 0));
        popover.add(title, words, system, selects);

        button.onClick(() -> popover.toggle(button));
        Ui.watch(this, store.select(s -> Store.lengthUnit(s) + " · " + Store.weightUnit(s)), text -> {
            String l = Store.lengthUnit(store.get());
            String w = Store.weightUnit(store.get());
            shown.setText(text);
            button.label("Units: " + l + " and " + w + ". Change units");
            boolean imp = Units.isImperial(l);
            Ui.pseudo(imperial, "pressed-on", imp);
            Ui.pseudo(metric, "pressed-on", !imp);
            imperial.getProperties().put("pressed", imp);
            metric.getProperties().put("pressed", !imp);
            length.value(l);
            weight.value(w);
        });
        return button;
    }

    private static ColumnConstraints half() {
        ColumnConstraints c = new ColumnConstraints();
        c.setPercentWidth(50);
        c.setFillWidth(true);
        return c;
    }

    private static Button segment(String text, String units, String tid) {
        Button b = new Button(text);
        b.getStyleClass().setAll("segment");
        b.setMnemonicParsing(false);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setGraphic(Ui.text(units, "text-xs text-muted-foreground"));
        b.setContentDisplay(ContentDisplay.RIGHT);
        b.setGraphicTextGap(4);
        Tid.set(b, tid);
        return b;
    }

    private static VBox labelled(String text, NativeSelect select) {
        Label l = Ui.text(text, "text-xs text-muted-foreground");
        l.setLabelFor(select);
        return new VBox(4, l, select);
    }
}
