package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * One group of a {@link Side} or of a results column: an optional heading with an optional
 * control at its right, the content under it with a gap of 8, a padding of 12 and a hairline
 * under the whole. {@code noBorder()} leaves the hairline out (the last block of a column).
 */
public class Block extends VBox {
    private final HBox head = new HBox(8);
    private final Label heading = Ui.text("", "text-sm font-medium");
    private Node titleNode;
    private Node action;

    /** A block without a heading. */
    public Block(Node... children) {
        this((String) null, children);
    }

    public Block(String title, Node... children) {
        Wh.styled(this);
        getStyleClass().add("wh-block");
        head.setAlignment(Pos.CENTER_LEFT);
        heading.setMinWidth(0);
        getChildren().addAll(children);
        title(title);
    }

    /** The heading in words; null or empty for none. */
    public Block title(String title) {
        heading.setText(title == null ? "" : title);
        titleNode = null;
        arrange();
        return this;
    }

    /** Anything as the heading (words with a badge, say). */
    public Block title(Node title) {
        titleNode = title;
        arrange();
        return this;
    }

    /** A control at the right of the heading. */
    public Block action(Node node) {
        action = node;
        arrange();
        return this;
    }

    private void arrange() {
        getChildren().remove(head);
        boolean hasTitle = titleNode != null || !heading.getText().isEmpty();
        if (!hasTitle && action == null) {
            return;
        }
        Node title = titleNode != null ? titleNode : heading;
        head.getChildren().setAll(title, Ui.spacer());
        if (action != null) {
            head.getChildren().add(action);
        }
        getChildren().add(0, head);
    }

    /** Add to the content. */
    public Block add(Node... children) {
        getChildren().addAll(children);
        return this;
    }

    /** Replace the content; the heading stays. */
    public Block content(Node... children) {
        getChildren().removeIf(n -> n != head);
        getChildren().addAll(children);
        return this;
    }

    /** Leave the hairline under the block out. */
    public Block noBorder() {
        Ui.cls(this, "wh-block-last");
        return this;
    }

    public Block cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }

    public Block tid(String id) {
        Tid.set(this, id);
        return this;
    }
}
