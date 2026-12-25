package com.warehousecube.ui.kit;

import javafx.scene.layout.Region;
import javafx.scene.paint.Paint;
import javafx.scene.shape.SVGPath;
import javafx.scene.transform.Scale;

/**
 * One icon as a node of a fixed square size. It takes the colour of the text around it
 * ({@code -color-current}); give it a style class such as {@code text-muted-foreground} or
 * call {@link #color} to set another.
 */
public final class Icon extends Region {
    private final Lucide drawing;
    private final SVGPath stroke = new SVGPath();
    private SVGPath fill;
    private double size;

    Icon(Lucide drawing, double size) {
        this.drawing = drawing;
        getStyleClass().add("icon");
        setMouseTransparent(true);
        stroke.getStyleClass().add("icon-stroke");
        stroke.setContent(drawing.stroke());
        stroke.setManaged(false);
        getChildren().add(stroke);
        if (drawing.fill() != null) {
            fill = new SVGPath();
            fill.getStyleClass().add("icon-fill");
            fill.setContent(drawing.fill());
            fill.setManaged(false);
            getChildren().add(fill);
        }
        size(size);
    }

    public Lucide drawing() {
        return drawing;
    }

    /** The side of the square, in pixels. The stroke scales with it, as the drawing does. */
    public Icon size(double px) {
        this.size = px;
        setMinSize(px, px);
        setPrefSize(px, px);
        setMaxSize(px, px);
        Scale scale = new Scale(px / 24.0, px / 24.0, 0, 0);
        stroke.getTransforms().setAll(scale);
        if (fill != null) {
            fill.getTransforms().setAll(scale);
        }
        return this;
    }

    public double size() {
        return size;
    }

    /** A fixed colour instead of the colour of the surrounding text. */
    public Icon color(Paint paint) {
        setStyle("-color-current: " + Ui.css(paint) + ";");
        return this;
    }

    /** Add style classes ("text-muted-foreground"). */
    public Icon cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }
}
