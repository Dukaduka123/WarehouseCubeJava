package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tip;
import javafx.event.EventHandler;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.input.MouseEvent;

/**
 * A tooltip for the cells of long tables. It costs nothing until the mouse first comes over
 * the node: only then is the node given its {@link Tip}. Setting the words again changes
 * them; null or empty words leave the node without a tooltip.
 */
public final class Hint {
    private static final String KEY = "wc.hint";
    private static final String ARMED = "wc.hint.armed";

    private Hint() {
    }

    /** Give a node its words. */
    public static void set(Node node, String text) {
        String words = text == null ? "" : text;
        Object had = node.getProperties().put(KEY, words);
        if (words.equals(had)) {
            return;
        }
        if (Tip.textOf(node) != null) {
            Tip.install(node, words, Side.TOP);
            return;
        }
        if (words.isEmpty() || node.getProperties().containsKey(ARMED)) {
            return;
        }
        node.getProperties().put(ARMED, Boolean.TRUE);
        EventHandler<MouseEvent> first = new EventHandler<>() {
            @Override
            public void handle(MouseEvent e) {
                node.removeEventHandler(MouseEvent.MOUSE_ENTERED, this);
                Tip.install(node, textOf(node), Side.TOP);
                node.fireEvent(e.copyFor(node, node, MouseEvent.MOUSE_ENTERED));
            }
        };
        node.addEventHandler(MouseEvent.MOUSE_ENTERED, first);
    }

    /** The words of a node's tooltip; empty when it has none. */
    public static String textOf(Node node) {
        Object v = node.getProperties().get(KEY);
        return v == null ? "" : v.toString();
    }
}
