package com.warehousecube.ui.kit;

import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/**
 * A dialog inside the window: a rounded panel in the middle, over the dimmed content. It
 * has a close button at the top right; Escape and a click beside the panel close it too.
 *
 * <pre>{@code
 * Modal dialog = new Modal().maxWidth(768).maxHeight(0.9).tid("add-truck-dialog");
 * dialog.header("Add a truck", "Choose a preset or describe your own.");
 * dialog.body().getChildren().add(Ui.grow(form));
 * dialog.footer(cancel, add);
 * dialog.onDismiss(() -> store.openDialog(null));   // the state decides; then call dialog.close()
 * dialog.open();
 * }</pre>
 *
 * The panel is a column with a gap of 16 pixels and a padding of 16: {@link #header} adds
 * the title and the words under it, {@link #body()} is where content goes, {@link #footer}
 * adds the grey strip of buttons at the bottom. The width is 384 pixels at most unless told
 * otherwise, and never more than the window less 16 pixels on each side.
 */
public class Modal {
    private final StackPane overlay = new StackPane();
    private final StackPane frame = new StackPane();
    private final VBox panel = new VBox();
    private final VBox body = new VBox();
    private final Btn closeButton = new Btn(Lucide.X).variant(Btn.Variant.GHOST).size(Btn.Size.ICON_SM).label("Close");
    private double maxWidth = 384;
    private double maxWidthFraction = 1;
    private double heightFraction = -1;
    private double maxHeightFraction = -1;
    private boolean closeOnOutside = true;
    private boolean closeOnEscape = true;
    private Runnable onDismiss;
    private Runnable onClosed;
    private AppRoot root;
    private Node focusBefore;
    private boolean bodyAdded;

    public Modal() {
        overlay.getStyleClass().add("modal-overlay");
        overlay.setAlignment(Pos.CENTER);
        panel.getStyleClass().add("modal");
        panel.setAccessibleRole(AccessibleRole.DIALOG);
        body.setSpacing(16);
        body.setMinHeight(0);
        VBox.setVgrow(body, Priority.ALWAYS);
        frame.getChildren().addAll(panel, closeButton);
        frame.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        frame.setFocusTraversable(false);
        StackPane.setAlignment(closeButton, Pos.TOP_RIGHT);
        StackPane.setMargin(closeButton, new Insets(8, 8, 0, 0));
        closeButton.onClick(this::dismiss);
        overlay.getChildren().add(frame);
        overlay.setOnMousePressed(e -> {
            if (e.getTarget() == overlay && e.getButton() == MouseButton.PRIMARY && closeOnOutside) {
                dismiss();
            }
            e.consume();
        });
        overlay.setOnScroll(javafx.event.Event::consume);
    }

    /** The whole dialog, for looking things up in tests. */
    Region frame() {
        return frame;
    }

    /** The rounded panel: a column, gap 16, padding 16. */
    public VBox panel() {
        return panel;
    }

    /** The part between header and footer: a column with a gap of 16 that takes the free height. */
    public VBox body() {
        if (!bodyAdded) {
            bodyAdded = true;
            int at = panel.getChildren().size();
            for (int i = 0; i < panel.getChildren().size(); i++) {
                if (panel.getChildren().get(i).getStyleClass().contains("modal-footer")) {
                    at = i;
                    break;
                }
            }
            panel.getChildren().add(at, body);
        }
        return body;
    }

    /** Add to the body. */
    public Modal add(Node... nodes) {
        body().getChildren().addAll(nodes);
        return this;
    }

    /** The title and, when given, the words under it, at the top. Returns the header's column. */
    public VBox header(String title, String description) {
        VBox header = new VBox(8);
        header.getStyleClass().add("modal-header");
        header.getChildren().add(title(title));
        if (description != null && !description.isEmpty()) {
            header.getChildren().add(description(description));
        }
        panel.getChildren().add(0, header);
        return header;
    }

    /** A title in the dialog's type, to build a header of one's own. */
    public static Label title(String text) {
        Label l = Ui.text(text, "modal-title");
        l.setWrapText(true);
        l.setMinHeight(Region.USE_PREF_SIZE);
        return l;
    }

    /** Grey words for under a title. */
    public static Label description(String text) {
        Label l = Ui.text(text, "modal-description");
        l.setWrapText(true);
        l.setMinHeight(Region.USE_PREF_SIZE);
        return l;
    }

    /** The grey strip at the bottom with the buttons at its right. Returns the strip. */
    public HBox footer(Node... buttons) {
        HBox footer = new HBox(buttons);
        footer.getStyleClass().add("modal-footer");
        VBox.setMargin(footer, new Insets(0, -15, -15, -15));
        panel.getChildren().removeIf(n -> n.getStyleClass().contains("modal-footer"));
        panel.getChildren().add(footer);
        return footer;
    }

    /** The widest the dialog gets, in pixels (the default is 384). */
    public Modal maxWidth(double px) {
        maxWidth = px;
        return this;
    }

    /** The widest the dialog gets as a part of the window's width (0.97), together with {@link #maxWidth}: the smaller counts. */
    public Modal maxWidthFraction(double fraction) {
        maxWidthFraction = fraction;
        return this;
    }

    /** A fixed height as a part of the window's height (0.92). */
    public Modal height(double fraction) {
        heightFraction = fraction;
        return this;
    }

    /** The tallest the dialog gets, as a part of the window's height (0.9). */
    public Modal maxHeight(double fraction) {
        maxHeightFraction = fraction;
        return this;
    }

    /** The gap between the parts of the panel in pixels (the default is 16). */
    public Modal gap(double px) {
        panel.setStyle("-fx-spacing: " + px + ";");
        return this;
    }

    /** Show or leave out the close button at the top right. */
    public Modal closeButton(boolean show) {
        closeButton.setVisible(show);
        closeButton.setManaged(show);
        return this;
    }

    /** Whether a click beside the dialog closes it (the default is yes). */
    public Modal closeOnOutside(boolean on) {
        closeOnOutside = on;
        return this;
    }

    /** Whether Escape closes it (the default is yes). */
    public Modal closeOnEscape(boolean on) {
        closeOnEscape = on;
        return this;
    }

    /** The identifier tests find the dialog's panel by. */
    public Modal tid(String id) {
        Tid.set(panel, id);
        return this;
    }

    /**
     * What happens when the user asks to close (the close button, Escape, a click beside
     * the dialog). Without it the dialog just closes; with it, closing is up to the
     * listener, which calls {@link #close()} or changes the state the dialog follows.
     */
    public Modal onDismiss(Runnable listener) {
        onDismiss = listener;
        return this;
    }

    /** Has {@link #onDismiss} been given a listener? */
    public boolean hasOnDismiss() {
        return onDismiss != null;
    }

    /** Be told after the dialog has closed, however that came about. */
    public Modal onClosed(Runnable listener) {
        onClosed = listener;
        return this;
    }

    /** Open in the application's window. */
    public Modal open() {
        return open(AppRoot.current());
    }

    /** Open in the window a node sits in. */
    public Modal open(Node anywhere) {
        return open(AppRoot.of(anywhere));
    }

    public Modal open(AppRoot in) {
        if (root != null || in == null) {
            return this;
        }
        root = in;
        focusBefore = in.getScene() == null ? null : in.getScene().getFocusOwner();
        frame.maxWidthProperty().bind(Bindings.createDoubleBinding(
                () -> Math.max(0, Math.min(Math.min(maxWidth, in.getWidth() * maxWidthFraction), in.getWidth() - 32)), in.widthProperty()));
        frame.prefWidthProperty().bind(frame.maxWidthProperty());
        if (heightFraction > 0) {
            frame.prefHeightProperty().bind(in.heightProperty().multiply(heightFraction));
            frame.maxHeightProperty().bind(in.heightProperty().multiply(heightFraction));
            frame.minHeightProperty().bind(in.heightProperty().multiply(heightFraction));
        } else if (maxHeightFraction > 0) {
            frame.maxHeightProperty().bind(Bindings.createDoubleBinding(
                    () -> Math.min(in.getHeight() * maxHeightFraction, Math.max(0, frame.prefHeight(frame.getMaxWidth()))),
                    in.heightProperty(), frame.maxWidthProperty(), panel.needsLayoutProperty()));
        }
        in.attach(this, overlay);
        FadeTransition fade = new FadeTransition(Duration.millis(100), overlay);
        fade.setFromValue(0);
        fade.setToValue(1);
        ScaleTransition zoom = new ScaleTransition(Duration.millis(100), frame);
        zoom.setFromX(0.95);
        zoom.setFromY(0.95);
        zoom.setToX(1);
        zoom.setToY(1);
        new ParallelTransition(fade, zoom).play();
        focusInside();
        return this;
    }

    /** Ask to close, as the close button does. */
    public void dismiss() {
        if (root == null) {
            return;
        }
        if (onDismiss != null) {
            onDismiss.run();
        } else {
            close();
        }
    }

    boolean escapeCloses() {
        return closeOnEscape;
    }

    /** Close the dialog. Nothing happens when it is not open. */
    public void close() {
        if (root == null) {
            return;
        }
        AppRoot was = root;
        root = null;
        frame.maxWidthProperty().unbind();
        frame.prefWidthProperty().unbind();
        frame.prefHeightProperty().unbind();
        frame.maxHeightProperty().unbind();
        frame.minHeightProperty().unbind();
        was.detach(this, overlay);
        if (focusBefore != null && focusBefore.getScene() != null && !was.hasModal()) {
            focusBefore.requestFocus();
        } else if (was.hasModal()) {
            was.top().focusInside();
        }
        focusBefore = null;
        if (onClosed != null) {
            onClosed.run();
        }
    }

    public boolean isOpen() {
        return root != null;
    }

    /** Which control gets the keyboard when the dialog opens; without it, the first one in the dialog. */
    public Modal initialFocus(Node node) {
        initialFocus = node;
        return this;
    }

    private Node initialFocus;

    void focusInside() {
        Node target = initialFocus != null && initialFocus.getScene() != null ? initialFocus : firstFocusable(panel);
        if (target == null) {
            target = closeButton.isVisible() ? closeButton : null;
        }
        if (target != null) {
            target.requestFocus();
        } else {
            frame.setFocusTraversable(true);
            frame.requestFocus();
        }
    }

    private static Node firstFocusable(Node node) {
        if (!node.isVisible() || node.isDisabled()) {
            return null;
        }
        if (node.isFocusTraversable() && !(node instanceof javafx.scene.control.ScrollPane)) {
            return node;
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                Node hit = firstFocusable(child);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }
}
