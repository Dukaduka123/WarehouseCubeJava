package com.warehousecube.ui.wh;

import javafx.scene.Node;

/**
 * Named facts a node carries besides its test identifier, for tests that need to tell rows
 * and cells apart: the record a row shows ({@code line}), the column of a cell
 * ({@code field}), the state of a row ({@code status}).
 */
public final class Data {
    private Data() {
    }

    /** Give a node a fact. Returns the node. */
    public static <T extends Node> T set(T node, String name, String value) {
        node.getProperties().put("data-" + name, value);
        return node;
    }

    /** A fact of a node, or null. */
    public static String get(Node node, String name) {
        Object v = node.getProperties().get("data-" + name);
        return v == null ? null : v.toString();
    }

    /** The first node at or under {@code root} that carries this fact with this value, or null. */
    public static Node find(Node root, String name, String value) {
        if (root == null) {
            return null;
        }
        if (value.equals(get(root, name))) {
            return root;
        }
        if (root instanceof javafx.scene.Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                Node hit = find(child, name, value);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }
}
