package com.warehousecube.ui.kit;

import java.util.ArrayList;
import java.util.List;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Window;

/**
 * Identifiers for tests. A node that tests look for carries the same identifier as in the
 * browser tests of the application ("save-button", "section-pallets", "confirm-ok"); it is
 * the node's id. Several nodes may carry the same identifier (the rows of a list).
 */
public final class Tid {
    private static final String KEY = "wc.tid";

    private Tid() {
    }

    /** Give a node its identifier. Returns the node. */
    public static <T extends Node> T set(T node, String id) {
        node.setId(id);
        node.getProperties().put(KEY, id);
        return node;
    }

    /** The identifier of a node, or null. */
    public static String get(Node node) {
        Object v = node.getProperties().get(KEY);
        return v == null ? null : v.toString();
    }

    /** The first node with this identifier in a scene, or null. Hidden nodes are found too. */
    public static Node find(Scene scene, String id) {
        return scene == null ? null : find(scene.getRoot(), id);
    }

    /** The first node with this identifier at or under a node, or null. */
    public static Node find(Node root, String id) {
        if (root == null) {
            return null;
        }
        if (id.equals(get(root))) {
            return root;
        }
        if (root instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                Node hit = find(child, id);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    /** Every node with this identifier in a scene, in the order they are drawn. */
    public static List<Node> findAll(Scene scene, String id) {
        List<Node> out = new ArrayList<>();
        if (scene != null) {
            collect(scene.getRoot(), id, out);
        }
        return out;
    }

    /** Every node with this identifier at or under a node. */
    public static List<Node> findAll(Node root, String id) {
        List<Node> out = new ArrayList<>();
        collect(root, id, out);
        return out;
    }

    /**
     * The first node with this identifier in any open window: the main window and whatever
     * floats over it (menus, popovers, tooltips).
     */
    public static Node find(String id) {
        for (Window w : List.copyOf(Window.getWindows())) {
            Node hit = find(w.getScene(), id);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    /** Every node with this identifier in any open window. */
    public static List<Node> findAll(String id) {
        List<Node> out = new ArrayList<>();
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w.getScene() != null) {
                collect(w.getScene().getRoot(), id, out);
            }
        }
        return out;
    }

    private static void collect(Node node, String id, List<Node> out) {
        if (node == null) {
            return;
        }
        if (id.equals(get(node))) {
            out.add(node);
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                collect(child, id, out);
            }
        }
    }

    /** Is the node on screen: in a scene, and neither it nor anything it sits in hidden? */
    public static boolean isShown(Node node) {
        if (node == null || node.getScene() == null) {
            return false;
        }
        for (Node n = node; n != null; n = n.getParent()) {
            if (!n.isVisible()) {
                return false;
            }
        }
        return true;
    }
}
