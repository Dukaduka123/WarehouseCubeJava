package com.warehousecube.scan.measure;

/** The conditions one camera frame was taken under, as the AR session reports them. */
public final class FrameInfo {
    /** Why the AR session lost track of the phone's position. */
    public enum Trouble { NONE, DARK, FAST, FEATURELESS, OTHER }

    /** False while the AR session does not know where the phone is: nothing is measured then. */
    public boolean tracking = true;
    public Trouble trouble = Trouble.NONE;
    /** True while the session has given no depth yet: a phone that works depth out from motion needs the user to move first. */
    public boolean waiting;
    /** The brightness of the camera image, 0..1; NaN when it is not known. */
    public double light = Double.NaN;
    /** How fast the phone moves (m/s) and turns (rad/s); NaN before two frames were seen. */
    public double speed = Double.NaN, turn = Double.NaN;
}
