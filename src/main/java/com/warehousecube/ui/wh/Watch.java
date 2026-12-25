package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.function.Function;
import javafx.scene.Node;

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
