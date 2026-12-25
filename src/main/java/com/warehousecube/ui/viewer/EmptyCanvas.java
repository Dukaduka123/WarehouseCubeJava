package com.warehousecube.ui.viewer;

import com.warehousecube.ui.kit.Tid;
import javafx.scene.AccessibleRole;
import javafx.scene.layout.Region;

/** The area of the 3D view while there is no truck to draw: an empty surface that takes the room of the view. */
public final class EmptyCanvas extends Region {
    public EmptyCanvas() {
        Tid.set(this, "viewer-canvas-empty");
        setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        setAccessibleText("3D view, empty until a truck is added");
        setMinSize(0, 0);
    }
}
