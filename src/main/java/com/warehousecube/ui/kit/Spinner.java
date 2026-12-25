package com.warehousecube.ui.kit;

import javafx.animation.Interpolator;
import javafx.animation.RotateTransition;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

/** Work is going on: a turning arc, one turn a second. It turns only while it is on screen. */
public class Spinner extends StackPane {
    private final RotateTransition turn;

    public Spinner() {
        this(16);
    }

    public Spinner(double size) {
        Icon icon = Icons.of(Lucide.LOADER_2, size);
        getChildren().add(icon);
        getStyleClass().add("spinner");
        setMinSize(size, size);
        setPrefSize(size, size);
        setMaxSize(size, size);
        setMouseTransparent(true);
        turn = new RotateTransition(Duration.seconds(1), icon);
        turn.setByAngle(360);
        turn.setCycleCount(RotateTransition.INDEFINITE);
        turn.setInterpolator(Interpolator.LINEAR);
        sceneProperty().addListener((o, a, b) -> sync());
        visibleProperty().addListener((o, a, b) -> sync());
        sync();
    }

    private void sync() {
        if (getScene() != null && isVisible()) {
            turn.play();
        } else {
            turn.pause();
        }
    }

    public Spinner cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }

    public Spinner tid(String id) {
        Tid.set(this, id);
        return this;
    }
}
