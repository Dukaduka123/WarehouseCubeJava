package com.warehousecube.ui.wh;

import java.util.List;

/**
 * The columns the rows of one table share. Rows ask it for the column widths at their own
 * width; the answer for the last width asked is kept, so that a screenful of rows works it
 * out once.
 */
public final class TrackSet {
    private List<Tracks.Track> tracks = List.of();
    private double minWidth;
    private double floor;
    private double cachedFor = -1;
    private double[] cached = new double[0];

    public TrackSet() {
    }

    public TrackSet(List<Tracks.Track> tracks) {
        set(tracks, 0);
    }

    /** New columns. {@code floor}: a width the row never goes under even when its columns could (0 for none). */
    public void set(List<Tracks.Track> next, double floor) {
        tracks = List.copyOf(next);
        this.floor = floor;
        minWidth = Math.max(floor, Tracks.minWidth(tracks));
        cachedFor = -1;
    }

    public List<Tracks.Track> tracks() {
        return tracks;
    }

    public int size() {
        return tracks.size();
    }

    /** The narrowest a row gets: under it the table scrolls sideways. */
    public double minWidth() {
        return minWidth;
    }

    /** The column widths of a row this wide. */
    public double[] widths(double width) {
        double w = Math.max(width, minWidth);
        if (w != cachedFor) {
            cachedFor = w;
            cached = Tracks.resolve(tracks, w);
        }
        return cached;
    }
}
