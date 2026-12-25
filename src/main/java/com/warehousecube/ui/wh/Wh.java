package com.warehousecube.ui.wh;

import javafx.scene.Parent;

/** The style sheet of the pallet sections' building blocks. Every block adds it to itself. */
public final class Wh {
    private Wh() {
    }

    /** The address of the style sheet. */
    public static final String STYLESHEET = Wh.class.getResource("/com/warehousecube/ui/wh/wh.css").toExternalForm();

    /** Give a node the building blocks' styles. Returns the node. */
    public static <T extends Parent> T styled(T node) {
        if (!node.getStylesheets().contains(STYLESHEET)) {
            node.getStylesheets().add(STYLESHEET);
        }
        return node;
    }
}
