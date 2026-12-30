package com.warehousecube.scan;

import com.warehousecube.scan.measure.Hint;
import com.warehousecube.scan.measure.Measurement;
import com.warehousecube.scan.measure.ScanTracker;

/** What one frame leaves for the screen: made on the camera's thread, read on the interface thread, never changed. */
public final class Shown {
    ScanTracker.State state = ScanTracker.State.SEARCHING;
    Hint hint = Hint.START;
    double progress;
    /** The eight corners of the box in the world ({@code [x, y, z] × 8}), or null. */
    double[] corners;
    /** The sides along corners 0–1, 1–2 and 0–4, in metres. */
    double a, b, h;
    Measurement measurement;
    /** View and projection of the camera for this frame (OpenGL, column by column). */
    float[] view, projection;
    boolean tracking;
    /** True when the phone gives a depth image; false when only feature points are used. */
    boolean depth;

    // ---- corners set by hand
    /** The corners set so far in the world, three numbers each. */
    double[] manualPoints;
    /** Why the last corner was not taken; null when it was. */
    String manualRefusal;
    boolean manualDone;

    /** Text of a QR code that was read while looking for the computer; null otherwise. */
    String code;
    /** The state of the drawing of the camera image, in a line. */
    String drawing;
}
