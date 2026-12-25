package com.warehousecube.ui.wh;

import java.util.List;

/**
 * Column widths of a table whose rows are laid out one by one ({@link GridRow}).
 *
 * <p>A track is either fixed ({@link #px}) or flexible ({@link #flex}): a flexible track is at
 * least its minimum wide and shares the room that is left with the other flexible tracks in
 * proportion to its weight.
 */
public final class Tracks {
    private Tracks() {
    }

    /** One column: at least {@code min} pixels wide; with a weight above 0 it takes a share of the free room. */
    public record Track(double min, double weight) {
    }

    /** A column of exactly this width. */
    public static Track px(double width) {
        return new Track(width, 0);
    }

    /** A column of at least {@code min} pixels that takes {@code weight} shares of the free room. */
    public static Track flex(double min, double weight) {
        return new Track(min, weight);
    }

    /** The narrowest the columns get together. */
    public static double minWidth(List<Track> tracks) {
        double sum = 0;
        for (Track t : tracks) {
            sum += t.min();
        }
        return sum;
    }

    /**
     * The width of every column for a row of the given width. Fixed columns keep their width.
     * The rest of the row is shared among the flexible columns by weight; a column whose share
     * would be under its minimum gets its minimum, and the others share what is left. A row
     * narrower than all minimums together gives every column its minimum.
     */
    public static double[] resolve(List<Track> tracks, double width) {
        int n = tracks.size();
        double[] out = new double[n];
        boolean[] frozen = new boolean[n];
        double left = width;
        double weights = 0;
        for (int i = 0; i < n; i++) {
            Track t = tracks.get(i);
            if (t.weight() <= 0) {
                out[i] = t.min();
                frozen[i] = true;
                left -= t.min();
            } else {
                weights += t.weight();
            }
        }
        boolean again = true;
        while (again && weights > 0) {
            again = false;
            double share = Math.max(0, left) / weights;
            for (int i = 0; i < n; i++) {
                Track t = tracks.get(i);
                if (!frozen[i] && t.weight() * share < t.min()) {
                    out[i] = t.min();
                    frozen[i] = true;
                    left -= t.min();
                    weights -= t.weight();
                    again = true;
                }
            }
            if (!again) {
                for (int i = 0; i < n; i++) {
                    if (!frozen[i]) {
                        out[i] = tracks.get(i).weight() * share;
                    }
                }
            }
        }
        return out;
    }
}
