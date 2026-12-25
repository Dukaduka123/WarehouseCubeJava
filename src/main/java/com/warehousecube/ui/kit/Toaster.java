package com.warehousecube.ui.kit;

import com.warehousecube.ui.state.Toasts;
import java.util.ArrayList;
import java.util.List;
import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.PauseTransition;
import javafx.animation.TranslateTransition;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/**
 * Short messages at the bottom middle of the window: what was done, what went wrong. Each
 * stays for its time (four seconds unless it says otherwise) and can be closed with its
 * small button; while the pointer is on the messages their time stands still. At most
 * three show at once, the newest at the bottom; the rest wait their turn.
 *
 * <p>The window connects it to the store's messages with {@link #follow(Toasts)}; screens
 * send messages with {@code store.toasts().success("Saved")}.
 */
public class Toaster extends StackPane {
    /** How many messages show at once. */
    public static final int VISIBLE = 3;
    private static final double WIDTH = 356;

    private final VBox stack = new VBox(14);
    private final List<Entry> entries = new ArrayList<>();
    private boolean hovering;

    private final class Entry {
        final Toasts.Toast toast;
        final StackPane node;
        final PauseTransition timer;
        boolean shown;

        Entry(Toasts.Toast toast) {
            this.toast = toast;
            this.node = build(toast, () -> dismiss(toast.id()));
            this.timer = new PauseTransition(Duration.millis(Math.max(1, toast.durationMs())));
            timer.setOnFinished(e -> dismiss(toast.id()));
        }
    }

    public Toaster() {
        setAlignment(Pos.BOTTOM_CENTER);
        setPadding(new Insets(0, 0, 24, 0));
        stack.setAlignment(Pos.BOTTOM_CENTER);
        stack.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        stack.setPickOnBounds(false);
        Tid.set(stack, "toaster");
        getChildren().add(stack);
        stack.setOnMouseEntered(e -> {
            hovering = true;
            entries.forEach(en -> en.timer.pause());
        });
        stack.setOnMouseExited(e -> {
            hovering = false;
            entries.forEach(en -> {
                if (en.shown) {
                    en.timer.play();
                }
            });
        });
    }

    /** Show the messages of a store from now on. */
    public void follow(Toasts toasts) {
        toasts.onToast(this::show);
        toasts.onDismiss(this::dismiss);
    }

    /** Show one message. */
    public void show(Toasts.Toast toast) {
        entries.add(new Entry(toast));
        refill();
    }

    /** Take a message away before its time. */
    public void dismiss(long id) {
        for (Entry e : List.copyOf(entries)) {
            if (e.toast.id() == id) {
                entries.remove(e);
                e.timer.stop();
                if (e.shown) {
                    FadeTransition out = new FadeTransition(Duration.millis(150), e.node);
                    out.setToValue(0);
                    out.setOnFinished(x -> {
                        stack.getChildren().remove(e.node);
                        refill();
                    });
                    out.play();
                }
            }
        }
        refill();
    }

    /** The messages on screen now, the oldest first. */
    public List<Toasts.Toast> showing() {
        return entries.stream().filter(e -> e.shown).map(e -> e.toast).toList();
    }

    private void refill() {
        int shown = (int) entries.stream().filter(e -> e.shown).count();
        for (Entry e : entries) {
            if (shown >= VISIBLE) {
                break;
            }
            if (!e.shown) {
                e.shown = true;
                shown++;
                stack.getChildren().add(e.node);
                e.node.setOpacity(0);
                e.node.setTranslateY(16);
                FadeTransition in = new FadeTransition(Duration.millis(200), e.node);
                in.setToValue(1);
                TranslateTransition up = new TranslateTransition(Duration.millis(200), e.node);
                up.setToY(0);
                new ParallelTransition(in, up).play();
                if (!hovering) {
                    e.timer.play();
                }
            }
        }
    }

    private static StackPane build(Toasts.Toast toast, Runnable close) {
        HBox row = new HBox();
        row.getStyleClass().add("toast");
        row.setAlignment(Pos.CENTER_LEFT);
        String kind = toast.kind() == null ? "message" : toast.kind();
        Lucide icon = switch (kind) {
            case "success" -> Lucide.CIRCLE_CHECK;
            case "info" -> Lucide.INFO;
            case "warning" -> Lucide.TRIANGLE_ALERT;
            case "error" -> Lucide.OCTAGON_X;
            default -> null;
        };
        if (icon != null) {
            row.getStyleClass().add("toast-" + kind);
            Node i = Icons.of(icon, 16);
            HBox.setMargin(i, new Insets(0, 2, 0, 0));
            row.getChildren().add(i);
        }
        VBox text = new VBox(2);
        Label title = Ui.text(toast.title() == null ? "" : toast.title(), "toast-title");
        title.setWrapText(true);
        title.setMinHeight(Region.USE_PREF_SIZE);
        text.getChildren().add(title);
        if (toast.description() != null && !toast.description().isEmpty()) {
            Label d = Ui.text(toast.description(), "toast-description");
            d.setWrapText(true);
            d.setMinHeight(Region.USE_PREF_SIZE);
            text.getChildren().add(d);
        }
        HBox.setHgrow(text, Priority.ALWAYS);
        row.getChildren().add(text);
        row.setMinWidth(WIDTH);
        row.setPrefWidth(WIDTH);
        row.setMaxWidth(WIDTH);
        row.setAccessibleRole("error".equals(kind) ? AccessibleRole.TEXT : AccessibleRole.NODE);

        StackPane closer = new StackPane(Icons.of(Lucide.X, 12));
        closer.getStyleClass().add("toast-close");
        if (icon != null) {
            closer.getStyleClass().add("toast-" + kind);
        }
        Ui.fixed(closer, 20, 20);
        closer.setAccessibleText("Close toast");
        closer.setOnMouseClicked(e -> close.run());
        closer.setTranslateX(-7);
        closer.setTranslateY(-7);
        StackPane.setAlignment(closer, Pos.TOP_LEFT);
        Tid.set(closer, "toast-close");

        StackPane wrap = new StackPane(row, closer);
        wrap.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        Tid.set(wrap, "toast");
        wrap.getProperties().put("wc.toast.kind", kind);
        return wrap;
    }
}
