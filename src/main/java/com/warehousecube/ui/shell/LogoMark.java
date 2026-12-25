package com.warehousecube.ui.shell;

import javafx.scene.Group;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.scene.transform.Scale;

/** The mark of the application: a cube of boxes, drawn on a 32 by 32 grid. */
public final class LogoMark extends StackPane {
    private static final String[][] FACES = {
        {"M4 10.2 15.2 16.6V29L4 22.6Z", "#1c64d0"},
        {"M28 10.2 16.8 16.6V29L28 22.6Z", "#12438f"},
        {"M16 3.4 27.2 9.8 21.6 13 10.4 6.6Z", "#5b9bf0"},
        {"M9.2 7.3 14.8 10.5 9.2 13.7 3.6 10.5Z", "#5b9bf0"},
        {"M16 11.2 21.6 14.4 16 17.6 10.4 14.4Z", "#ffd400"},
    };

    /** The mark at 28 pixels. */
    public LogoMark() {
        this(28);
    }

    public LogoMark(double size) {
        Group g = new Group();
        g.setManaged(false);
        for (String[] face : FACES) {
            SVGPath p = new SVGPath();
            p.setContent(face[0]);
            p.setFill(Color.web(face[1]));
            g.getChildren().add(p);
        }
        g.getTransforms().add(new Scale(size / 32.0, size / 32.0, 0, 0));
        getChildren().add(g);
        setMinSize(size, size);
        setPrefSize(size, size);
        setMaxSize(size, size);
        setAccessibleText("WarehouseCube");
    }
}
