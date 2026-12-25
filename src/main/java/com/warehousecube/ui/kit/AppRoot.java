package com.warehousecube.ui.kit;

import java.util.ArrayList;
import java.util.List;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.effect.GaussianBlur;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

/**
 * The root of a window: the content, and over it the dialogs, a layer for whatever covers
 * the whole window, and the toasts. Dialogs open inside the window, over a dimmed and
 * softened content; while one is open the keyboard stays inside it and Escape closes it.
 *
 * <pre>{@code
 * AppRoot root = new AppRoot();
 * root.setContent(shell);
 * Scene scene = new Scene(root, 1440, 900);
 * Theme.install(scene);
 * }</pre>
 */
public class AppRoot extends StackPane {
    private static AppRoot current;

    private final StackPane content = new StackPane();
    private final StackPane modals = new StackPane();
    private final StackPane cover = new StackPane();
    private final Toaster toaster = new Toaster();
    private final List<Modal> open = new ArrayList<>();

    public AppRoot() {
        getStyleClass().add("app-root");
        modals.setPickOnBounds(false);
        cover.setPickOnBounds(false);
        toaster.setPickOnBounds(false);
        getChildren().addAll(content, modals, cover, toaster);
        current = this;
        addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE && !open.isEmpty()) {
                e.consume();
                if (top().escapeCloses()) {
                    top().dismiss();
                }
            }
        });
        sceneProperty().addListener((o, was, scene) -> {
            if (scene != null) {
                scene.focusOwnerProperty().addListener((f, a, owner) -> keepFocusInside(owner));
            }
        });
    }

    /** The root of the application's window (the one made last). Null before the window exists. */
    public static AppRoot current() {
        return current;
    }

    /** The root a node sits in, or the application's when it sits in none (a node in a popover). */
    public static AppRoot of(Node node) {
        if (node != null) {
            Scene scene = node.getScene();
            if (scene != null && scene.getRoot() instanceof AppRoot root) {
                return root;
            }
        }
        return current;
    }

    /** What the window shows. */
    public void setContent(Node node) {
        if (node == null) {
            content.getChildren().clear();
        } else {
            content.getChildren().setAll(node);
        }
    }

    public Node getContent() {
        return content.getChildren().isEmpty() ? null : content.getChildren().get(0);
    }

    /** The layer above the dialogs, for something that covers the whole window. It lets clicks through where it is empty. */
    public StackPane cover() {
        return cover;
    }

    /** The toasts of this window. */
    public Toaster toaster() {
        return toaster;
    }

    /** The dialogs that are open, the top one last. */
    public List<Modal> openModals() {
        return List.copyOf(open);
    }

    /** Is any dialog open? */
    public boolean hasModal() {
        return !open.isEmpty();
    }

    Modal top() {
        return open.get(open.size() - 1);
    }

    void attach(Modal modal, Region overlay) {
        open.add(modal);
        modals.getChildren().add(overlay);
        soften();
    }

    void detach(Modal modal, Region overlay) {
        open.remove(modal);
        modals.getChildren().remove(overlay);
        soften();
    }

    private void soften() {
        content.setEffect(open.isEmpty() ? null : new GaussianBlur(4));
    }

    private void keepFocusInside(Node owner) {
        if (open.isEmpty() || owner == null) {
            return;
        }
        Modal top = top();
        for (Node n = owner; n != null; n = n.getParent()) {
            if (n == top.frame()) {
                return;
            }
        }
        javafx.application.Platform.runLater(() -> {
            if (!open.isEmpty() && top() == top) {
                top.focusInside();
            }
        });
    }
}
