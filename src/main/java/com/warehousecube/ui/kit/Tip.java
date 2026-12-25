package com.warehousecube.ui.kit;

import javafx.animation.PauseTransition;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;

/**
 * Words that appear beside a control while it is pointed at: dark on light, with a small
 * arrow, 300 milliseconds after the pointer came to rest on it (at once when another tip
 * was showing a moment ago). Keyboard focus shows it too; a press or Escape hides it.
 *
 * <pre>{@code Tip.install(button, "Save the project (Ctrl+S)", Side.BOTTOM);}</pre>
 */
public final class Tip {
    /** The pause before a tip shows, in milliseconds. */
    public static final int DELAY_MS = 300;
    private static final String KEY = "wc.tip";
    private static final String TEXT_KEY = "wc.tip.text";
    private static Tip showing;
    private static long lastHidden;

    private final Node owner;
    private final Side side;
    private final Label label = new Label();
    private final Rectangle arrow = new Rectangle(10, 10);
    private final VBox box = new VBox();
    private final Floating floating;
    private final PauseTransition delay = new PauseTransition(Duration.millis(DELAY_MS));

    private Tip(Node owner, String text, Side side) {
        this.owner = owner;
        this.side = side;
        label.getStyleClass().add("tip");
        label.setText(text);
        label.setWrapText(true);
        label.setMaxWidth(320);
        label.setMnemonicParsing(false);
        arrow.getStyleClass().add("tip-arrow");
        arrow.setArcWidth(4);
        arrow.setArcHeight(4);
        arrow.setRotate(45);
        arrow.setManaged(false);
        StackPane stack = new StackPane(arrow, label);
        stack.setAlignment(Pos.CENTER);
        box.getChildren().add(stack);
        box.setMouseTransparent(true);
        floating = new Floating(box, false);
        floating.root.setMouseTransparent(true);
        delay.setOnFinished(e -> show());
        label.widthProperty().addListener((o, a, b) -> placeArrow(floating.shownSide));
        label.heightProperty().addListener((o, a, b) -> placeArrow(floating.shownSide));
        owner.addEventHandler(MouseEvent.MOUSE_ENTERED, e -> {
            if (System.currentTimeMillis() - lastHidden < 300) {
                show();
            } else {
                delay.playFromStart();
            }
        });
        owner.addEventHandler(MouseEvent.MOUSE_EXITED, e -> hide());
        owner.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> hide());
        owner.focusedProperty().addListener((o, a, focused) -> {
            if (focused && owner.isFocusVisible()) {
                show();
            } else if (!focused) {
                hide();
            }
        });
        owner.addEventHandler(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE && floating.isShowing()) {
                hide();
            }
        });
        owner.sceneProperty().addListener((o, a, b) -> {
            if (b == null) {
                hide();
            }
        });
        owner.disabledProperty().addListener((o, a, b) -> hide());
    }

    /** Give a node a tip above it. Calling again changes the words. */
    public static void install(Node node, String text) {
        install(node, text, Side.TOP);
    }

    /** Give a node a tip on a side of it. Calling again changes the words; null or empty words remove it from view. */
    public static void install(Node node, String text, Side side) {
        node.getProperties().put(TEXT_KEY, text == null ? "" : text);
        Object had = node.getProperties().get(KEY);
        if (had instanceof Tip tip && tip.side == side) {
            tip.label.setText(text == null ? "" : text);
            return;
        }
        node.getProperties().put(KEY, new Tip(node, text == null ? "" : text, side));
    }

    /** The words of a node's tip, or null when it has none. Tests read it. */
    public static String textOf(Node node) {
        Object v = node.getProperties().get(TEXT_KEY);
        return v == null ? null : v.toString();
    }

    /** Is a node's tip on screen now? */
    public static boolean isShowing(Node node) {
        return node.getProperties().get(KEY) instanceof Tip tip && tip.floating.isShowing();
    }

    private void show() {
        delay.stop();
        if (label.getText().isEmpty() || owner.getScene() == null || owner.isDisabled() || !Tid.isShown(owner)) {
            return;
        }
        if (showing != null && showing != this) {
            showing.hide();
        }
        showing = this;
        floating.show(owner, side, Floating.Align.CENTER, 6);
        placeArrow(floating.shownSide);
    }

    private void placeArrow(Side at) {
        double w = label.getWidth() > 0 ? label.getWidth() : label.prefWidth(-1);
        double h = label.getHeight() > 0 ? label.getHeight() : label.prefHeight(w);
        double ax = (w - 10) / 2;
        double ay = (h - 10) / 2;
        switch (at) {
            case TOP -> ay = h - 7;
            case BOTTOM -> ay = -3;
            case LEFT -> ax = w - 7;
            case RIGHT -> ax = -3;
            default -> { }
        }
        arrow.setLayoutX(ax);
        arrow.setLayoutY(ay);
    }

    private void hide() {
        delay.stop();
        if (floating.isShowing()) {
            floating.hide();
            lastHidden = System.currentTimeMillis();
        }
        if (showing == this) {
            showing = null;
        }
    }
}
