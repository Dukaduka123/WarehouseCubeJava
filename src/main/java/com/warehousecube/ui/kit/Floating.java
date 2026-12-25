package com.warehousecube.ui.kit;

import javafx.geometry.Bounds;
import javafx.geometry.Rectangle2D;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.stage.Popup;
import javafx.stage.Screen;
import javafx.stage.Window;

/**
 * Something that floats beside the node it belongs to, in a small window of its own, so it
 * may reach over the edge of the main window: the base of popovers, menus and tooltips.
 */
final class Floating {
    /** Where along the side the floating thing sits. */
    enum Align { START, CENTER, END }

    /** Room around the content for its shadow; the same as the padding of {@code .popup-root}. */
    static final double MARGIN = 12;

    final Popup popup = new Popup();
    final StackPane root = new StackPane();

    Floating(Region content, boolean autoHide) {
        root.getStyleClass().add("popup-root");
        root.getChildren().add(content);
        Theme.install(root);
        popup.getContent().add(root);
        popup.setAutoHide(autoHide);
        popup.setAutoFix(false);
        popup.setHideOnEscape(autoHide);
        popup.setConsumeAutoHidingEvents(false);
    }

    /** Show beside the anchor, {@code offset} pixels away, flipping to the other side when there is no room. */
    void show(Node anchor, Side side, Align align, double offset) {
        if (anchor.getScene() == null || anchor.getScene().getWindow() == null) {
            return;
        }
        Window owner = anchor.getScene().getWindow();
        Ui.toggleCls(root, "dark", Theme.isDark());
        if (!popup.isShowing()) {
            popup.show(owner, -10000, -10000);
        }
        root.applyCss();
        root.layout();
        double w = root.prefWidth(-1);
        double h = root.prefHeight(w);
        root.resize(w, h);
        Bounds b = anchor.localToScreen(anchor.getBoundsInLocal());
        if (b == null) {
            popup.hide();
            return;
        }
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        for (Screen s : Screen.getScreensForRectangle(b.getMinX(), b.getMinY(), Math.max(1, b.getWidth()), Math.max(1, b.getHeight()))) {
            screen = s.getVisualBounds();
            break;
        }
        double cw = w - 2 * MARGIN;
        double ch = h - 2 * MARGIN;
        Side at = side;
        if (side == Side.BOTTOM && b.getMaxY() + offset + ch > screen.getMaxY() && b.getMinY() - offset - ch >= screen.getMinY()) {
            at = Side.TOP;
        } else if (side == Side.TOP && b.getMinY() - offset - ch < screen.getMinY()) {
            at = Side.BOTTOM;
        } else if (side == Side.RIGHT && b.getMaxX() + offset + cw > screen.getMaxX()) {
            at = Side.LEFT;
        } else if (side == Side.LEFT && b.getMinX() - offset - cw < screen.getMinX()) {
            at = Side.RIGHT;
        }
        double x;
        double y;
        if (at == Side.BOTTOM || at == Side.TOP) {
            x = switch (align) {
                case START -> b.getMinX();
                case CENTER -> b.getMinX() + (b.getWidth() - cw) / 2;
                case END -> b.getMaxX() - cw;
            };
            y = at == Side.BOTTOM ? b.getMaxY() + offset : b.getMinY() - offset - ch;
            x = Math.max(screen.getMinX() + 4, Math.min(x, screen.getMaxX() - cw - 4));
        } else {
            y = switch (align) {
                case START -> b.getMinY();
                case CENTER -> b.getMinY() + (b.getHeight() - ch) / 2;
                case END -> b.getMaxY() - ch;
            };
            x = at == Side.RIGHT ? b.getMaxX() + offset : b.getMinX() - offset - cw;
            y = Math.max(screen.getMinY() + 4, Math.min(y, screen.getMaxY() - ch - 4));
        }
        shownSide = at;
        popup.setX(Math.round(x - MARGIN));
        popup.setY(Math.round(y - MARGIN));
    }

    Side shownSide = Side.BOTTOM;

    void hide() {
        popup.hide();
    }

    boolean isShowing() {
        return popup.isShowing();
    }
}
