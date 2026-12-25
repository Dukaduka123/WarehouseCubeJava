package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.List;
import java.util.function.Function;
import javafx.scene.Node;
import javafx.scene.Scene;

/**
 * Brings a screen in line with the state once per change, however many of the things it
 * shows changed together. The screen names what it depends on; it is drawn again only when
 * one of those is another value (texts, numbers and booleans by value, documents by identity).
 */
public final class Watch {
    private Watch() {
    }

    /** Call {@code render} when the node comes on screen and whenever what {@code deps} gives has changed while it is there. */
    public static void on(Node node, Store store, Function<AppState, Object[]> deps, Runnable render) {
        Object[][] last = {null};
        Ui.watch(node, store.select(s -> s), s -> {
            Object[] now = deps.apply(s);
            if (last[0] != null && same(last[0], now)) {
                return;
            }
            last[0] = now;
            render.run();
        });
        node.sceneProperty().addListener((o, was, scene) -> {
            if (scene == null) {
                last[0] = null;
            }
        });
    }

    /**
     * Draw a screen again and keep the keyboard where it was. When the control that had the
     * focus was replaced while drawing, the control that took its place gets the focus (the one
     * with the same test identifier, at the same place among those); when it was hidden or
     * disabled, or nothing took its place, the screen itself gets it: the focus never falls to
     * the first field of the window.
     */
    public static void keepingFocus(Node root, Runnable draw) {
        Scene scene = root.getScene();
        Node owner = scene == null ? null : scene.getFocusOwner();
        boolean inside = false;
        for (Node n = owner; n != null; n = n.getParent()) {
            if (n == root) {
                inside = true;
                break;
            }
        }
        if (!inside) {
            draw.run();
            return;
        }
        String id = Tid.get(owner);
        int index = id == null ? -1 : Tid.findAll(root, id).indexOf(owner);
        draw.run();
        if (root.getScene() == null || (Tid.isShown(owner) && !owner.isDisabled())) {
            return;
        }
        Node next = null;
        if (owner.getScene() == null && id != null && index >= 0) {
            List<Node> all = Tid.findAll(root, id);
            if (!all.isEmpty()) {
                next = all.get(Math.min(index, all.size() - 1));
            }
        }
        if (next != null && !next.isDisabled() && Tid.isShown(next)) {
            next.requestFocus();
        } else {
            root.requestFocus();
        }
    }

    /** Are two lists of values the same: each pair the same value, or the same document. */
    public static boolean same(Object[] a, Object[] b) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (!(a[i] == b[i] || Docs.same(a[i], b[i]) || (a[i] instanceof Record && a[i].equals(b[i])))) {
                return false;
            }
        }
        return true;
    }
}
