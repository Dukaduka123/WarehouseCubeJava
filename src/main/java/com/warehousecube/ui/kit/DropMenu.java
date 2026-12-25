package com.warehousecube.ui.kit;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Screen;

/**
 * A menu that drops from a button: rows to choose from, labels and hairlines between them.
 * The arrow keys move through the rows, Enter or Space chooses, Escape or a click elsewhere
 * closes. Fill it anew before every opening when what it lists changes.
 *
 * <pre>{@code
 * DropMenu menu = new DropMenu().width(320).align(DropMenu.Align.END).tid("recent-menu");
 * button.onClick(() -> {
 *     menu.clear();
 *     menu.label("Recent projects");
 *     menu.separator();
 *     menu.item("Open…", Lucide.FOLDER_OPEN, () -> store.openProject(null));
 *     menu.toggle(button);
 * });
 * }</pre>
 */
public class DropMenu {
    public enum Align { START, CENTER, END }

    /** One row of a menu. */
    public final class Item extends HBox {
        private Runnable action;
        private boolean keepOpen;

        private Item(Node... content) {
            super(content);
            getStyleClass().add("menu-row");
            setAccessibleRole(AccessibleRole.MENU_ITEM);
            setOnMouseEntered(e -> activate(this));
            setOnMouseMoved(e -> activate(this));
            setOnMouseExited(e -> {
                if (active == this) {
                    activate(null);
                }
            });
            setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY) {
                    choose(this);
                }
            });
        }

        public Item tid(String id) {
            Tid.set(this, id);
            return this;
        }

        /** Red: the row deletes something. */
        public Item destructive() {
            getStyleClass().add("menu-row-destructive");
            return this;
        }

        /** Indented, to line up with rows that have an icon. */
        public Item inset() {
            getStyleClass().add("inset");
            return this;
        }

        public Item disabled(boolean on) {
            setDisable(on);
            return this;
        }

        /** The keys that do the same, written at the right ("Ctrl+S"). */
        public Item shortcut(String keys) {
            Region gap = new Region();
            HBox.setHgrow(gap, Priority.ALWAYS);
            Label l = new Label(keys);
            l.getStyleClass().add("menu-shortcut");
            getChildren().addAll(gap, l);
            return this;
        }

        /** Leave the menu open when the row is chosen. */
        public Item keepOpen() {
            keepOpen = true;
            return this;
        }

        public Item cls(String classes) {
            Ui.cls(this, classes);
            return this;
        }

        /** Do what choosing the row does. */
        public void fire() {
            choose(this);
        }
    }

    private final VBox rows = new VBox();
    private final ScrollPane scroll = new ScrollPane(rows);
    private final VBox box = new VBox(scroll);
    private final Floating floating;
    private final List<Item> items = new ArrayList<>();
    private Item active;
    private Side side = Side.BOTTOM;
    private Align align = Align.START;
    private Node anchor;
    private double width = -1;
    private Consumer<Boolean> onOpenChange;
    private long hiddenAt;

    public DropMenu() {
        box.getStyleClass().add("menu");
        box.setMinWidth(128);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setFocusTraversable(false);
        rows.setFillWidth(true);
        box.setFocusTraversable(true);
        floating = new Floating(box, true);
        floating.popup.setOnHidden(e -> {
            hiddenAt = System.currentTimeMillis();
            if (anchor != null) {
                Ui.pseudo(anchor, "expanded", false);
            }
            if (onOpenChange != null) {
                onOpenChange.accept(false);
            }
        });
        box.addEventFilter(KeyEvent.KEY_PRESSED, this::key);
    }

    private void key(KeyEvent e) {
        List<Item> usable = items.stream().filter(i -> !i.isDisabled()).toList();
        int at = usable.indexOf(active);
        switch (e.getCode()) {
            case DOWN -> activate(usable.isEmpty() ? null : usable.get(Math.min(usable.size() - 1, at + 1)));
            case UP -> activate(usable.isEmpty() ? null : usable.get(Math.max(0, at < 0 ? usable.size() - 1 : at - 1)));
            case HOME -> activate(usable.isEmpty() ? null : usable.get(0));
            case END -> activate(usable.isEmpty() ? null : usable.get(usable.size() - 1));
            case ENTER, SPACE -> {
                if (active != null) {
                    choose(active);
                }
            }
            case ESCAPE, TAB -> hide();
            default -> {
                return;
            }
        }
        e.consume();
    }

    private void activate(Item item) {
        if (active == item) {
            return;
        }
        if (active != null) {
            Ui.pseudo(active, "active", false);
        }
        active = item != null && !item.isDisabled() ? item : null;
        if (active != null) {
            Ui.pseudo(active, "active", true);
        }
    }

    private void choose(Item item) {
        if (item.isDisabled()) {
            return;
        }
        if (!item.keepOpen) {
            hide();
        }
        if (item.action != null) {
            item.action.run();
        }
    }

    /** Take everything out, to fill the menu anew. */
    public DropMenu clear() {
        rows.getChildren().clear();
        items.clear();
        active = null;
        return this;
    }

    /** A row of words. */
    public Item item(String text, Runnable action) {
        return item(text, null, action);
    }

    /** A row with an icon before the words. */
    public Item item(String text, Lucide icon, Runnable action) {
        Label l = Ui.text(text);
        Item item = icon == null ? new Item(l) : new Item(Icons.of(icon, 16), l);
        return register(item, action);
    }

    /** A row with content of its own. */
    public Item item(Node content, Runnable action) {
        HBox.setHgrow(content, Priority.ALWAYS);
        return register(new Item(content), action);
    }

    private Item register(Item item, Runnable action) {
        item.action = action;
        items.add(item);
        rows.getChildren().add(item);
        return item;
    }

    /** A small grey heading. */
    public DropMenu label(String text) {
        Label l = Ui.text(text);
        l.getStyleClass().add("menu-label");
        l.setMaxWidth(Double.MAX_VALUE);
        rows.getChildren().add(l);
        return this;
    }

    /** A hairline from edge to edge. */
    public DropMenu separator() {
        Region line = new Region();
        line.getStyleClass().add("menu-sep");
        line.setMinHeight(1);
        line.setPrefHeight(1);
        line.setMaxHeight(1);
        VBox.setMargin(line, new Insets(4, -4, 4, -4));
        rows.getChildren().add(line);
        return this;
    }

    /** Anything else between the rows (a note that the list is empty). */
    public DropMenu node(Node node) {
        rows.getChildren().add(node);
        return this;
    }

    /** The rows that can be chosen, in order. */
    public List<Item> items() {
        return List.copyOf(items);
    }

    /** A fixed width in pixels; without one the menu is as wide as its rows, at least 128. */
    public DropMenu width(double px) {
        width = px;
        box.setMinWidth(px);
        box.setPrefWidth(px);
        box.setMaxWidth(px);
        return this;
    }

    public DropMenu side(Side s) {
        side = s;
        return this;
    }

    public DropMenu align(Align a) {
        align = a;
        return this;
    }

    public DropMenu tid(String id) {
        Tid.set(box, id);
        return this;
    }

    public DropMenu onOpenChange(Consumer<Boolean> listener) {
        onOpenChange = listener;
        return this;
    }

    public void show(Node opener) {
        anchor = opener;
        activate(null);
        double room = Screen.getPrimary().getVisualBounds().getHeight() * 0.6;
        scroll.setMaxHeight(room);
        if (width < 0 && opener instanceof Region r) {
            box.setMinWidth(Math.max(128, r.getWidth()));
        }
        floating.show(opener, side, Floating.Align.valueOf(align.name()), 4);
        Ui.pseudo(opener, "expanded", true);
        box.requestFocus();
        if (onOpenChange != null) {
            onOpenChange.accept(true);
        }
    }

    /** Open when closed, close when open: what a click on the opener does. */
    public void toggle(Node opener) {
        if (floating.isShowing()) {
            hide();
        } else if (System.currentTimeMillis() - hiddenAt > 150) {
            show(opener);
        }
    }

    public void hide() {
        floating.hide();
    }

    public boolean isShowing() {
        return floating.isShowing();
    }

    /** A row's alignment helper: content at the top of the row instead of its middle. */
    public static <T extends HBox> T top(T row) {
        row.setAlignment(Pos.TOP_LEFT);
        return row;
    }
}
