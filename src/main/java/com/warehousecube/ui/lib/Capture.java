package com.warehousecube.ui.lib;

import com.warehousecube.ui.state.Loop;
import com.warehousecube.ui.state.Promise;
import java.util.function.Supplier;

/** Taking a picture of the 3D view. The viewer registers how; exports ask for one. */
public final class Capture {
    private static Supplier<String> grab;

    private Capture() {
    }

    /** The viewer says how a picture is taken (a PNG as a data URL, or null), or takes its way back with null. */
    public static void registerCapture(Supplier<String> fn) {
        grab = fn;
    }

    /** The trailer as a PNG data URL, or null when there is no 3D view. */
    public static String capture() {
        try {
            return grab != null ? grab.get() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Wait until the window has been drawn {@code n} more times (state changes reach the 3D view). */
    public static Promise<Void> nextFrames(Loop loop, int n) {
        Promise<Void> done = new Promise<>(loop);
        loop.frames(n, () -> loop.later(30, () -> done.resolve(null)));
        return done;
    }

    public static Promise<Void> nextFrames(Loop loop) {
        return nextFrames(loop, 2);
    }
}
