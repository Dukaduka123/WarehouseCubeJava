package com.warehousecube.ui.kit;

import java.util.function.Consumer;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.layout.VBox;

/**
 * A small panel that opens beside the control that asked for it and closes on a click
 * elsewhere or on Escape. It is 288 pixels wide unless told otherwise.
 *
 * <pre>{@code
 * Popover units = new Popover().width(256).padding(3).align(Popover.Align.END);
 * units.content().getChildren().addAll(title, words, choices);
 * button.onClick(() -> units.toggle(button));
 * }</pre>
 */
public class Popover {
    /** Where along the opener's side the panel sits. */
    public enum Align { START, CENTER, END }

    private final VBox content = new VBox();
    private final Floating floating;
    private Side side = Side.BOTTOM;
    private Align align = Align.CENTER;
    private double offset = 4;
    private Node anchor;
    private Consumer<Boolean> onOpenChange;
    private long hiddenAt;

    public Popover() {
        content.getStyleClass().add("popover");
        width(288);
        floating = new Floating(content, true);
        floating.popup.setOnHidden(e -> {
            hiddenAt = System.currentTimeMillis();
            if (anchor != null) {
                Ui.pseudo(anchor, "expanded", false);
            }
            if (onOpenChange != null) {
                onOpenChange.accept(false);
            }
        });
    }

    /** The panel: a column with a gap of 10 pixels. Put the content here. */
    public VBox content() {
        return content;
    }

    public Popover add(Node... nodes) {
        content.getChildren().addAll(nodes);
        return this;
    }

    /** The width in pixels. */
    public Popover width(double px) {
        content.setMinWidth(px);
        content.setPrefWidth(px);
        content.setMaxWidth(px);
        return this;
    }

    /** The padding in steps of the spacing scale (the default is 2.5). */
    public Popover padding(double units) {
        content.setStyle("-fx-padding: " + Ui.sp(units) + ";");
        return this;
    }

    /** The gap between the things in the panel, in steps of the spacing scale (the default is 2.5). */
    public Popover gap(double units) {
        content.setSpacing(Ui.sp(units));
        return this;
    }

    public Popover side(Side s) {
        side = s;
        return this;
    }

    public Popover align(Align a) {
        align = a;
        return this;
    }

    /** The distance from the opener in pixels (the default is 4). */
    public Popover offset(double px) {
        offset = px;
        return this;
    }

    public Popover tid(String id) {
        Tid.set(content, id);
        return this;
    }

    /** Be told when the panel opens (true) and closes (false). */
    public Popover onOpenChange(Consumer<Boolean> listener) {
        onOpenChange = listener;
        return this;
    }

    public void show(Node opener) {
        anchor = opener;
        floating.show(opener, side, Floating.Align.valueOf(align.name()), offset);
        Ui.pseudo(opener, "expanded", true);
        content.requestFocus();
        if (onOpenChange != null) {
            onOpenChange.accept(true);
        }
    }

    /** Open when closed, close when open: what a click on the opener does. */
    public void toggle(Node opener) {
        if (floating.isShowing()) {
            hide();
        } else if (System.currentTimeMillis() - hiddenAt > 150) {
            // a click on the opener closes the panel before the click arrives: do not open it again
            show(opener);
        }
    }

    public void hide() {
        floating.hide();
    }

    public boolean isShowing() {
        return floating.isShowing();
    }
}
