package com.warehousecube.ui.wh;

import javafx.scene.Parent;

/** The style sheet of the pallet sections' screens (classes {@code wh-*} that the building blocks do not have). */
public final class WhStyles {
    private WhStyles() {
    }

    /** The address of the style sheet. */
    public static final String STYLESHEET = WhStyles.class.getResource("/com/warehousecube/ui/wh/screens.css").toExternalForm();

    /** Give a root the screens' styles (and the building blocks'). Returns the node. */
    public static <T extends Parent> T add(T node) {
        Wh.styled(node);
        if (!node.getStylesheets().contains(STYLESHEET)) {
            node.getStylesheets().add(STYLESHEET);
        }
        return node;
    }

    /** Show a node or take it out of the layout. */
    public static <T extends javafx.scene.Node> T vis(T node, boolean on) {
        node.setVisible(on);
        node.setManaged(on);
        return node;
    }

    /** A figure card whose label goes on a second line where the card is narrow, instead of being cut short. Returns the card. */
    public static Stat wrapping(Stat stat) {
        if (!stat.getChildren().isEmpty() && stat.getChildren().get(0) instanceof javafx.scene.control.Label label) {
            label.setWrapText(true);
            label.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        }
        return stat;
    }
}
