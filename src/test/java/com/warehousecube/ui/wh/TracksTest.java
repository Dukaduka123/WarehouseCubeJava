package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class TracksTest {
    @Test
    void fixedColumnsKeepTheirWidthAndTheOthersShareTheRest() {
        List<Tracks.Track> tracks = List.of(Tracks.px(40), Tracks.flex(50, 1), Tracks.flex(50, 3));
        assertArrayEquals(new double[] {40, 100, 300}, Tracks.resolve(tracks, 440), 1e-9);
        assertEquals(140, Tracks.minWidth(tracks));
    }

    @Test
    void aColumnNeverGetsNarrowerThanItsMinimum() {
        List<Tracks.Track> tracks = List.of(Tracks.flex(100, 1), Tracks.flex(20, 3));
        assertArrayEquals(new double[] {100, 100}, Tracks.resolve(tracks, 200), 1e-9);
        assertArrayEquals(new double[] {100, 300}, Tracks.resolve(tracks, 400), 1e-9);
    }

    @Test
    void aRowThatIsTooNarrowGivesEveryColumnItsMinimum() {
        List<Tracks.Track> tracks = List.of(Tracks.px(40), Tracks.flex(100, 1), Tracks.flex(60, 2));
        assertArrayEquals(new double[] {40, 100, 60}, Tracks.resolve(tracks, 120), 1e-9);
    }

    @Test
    void onlyFixedColumns() {
        assertArrayEquals(new double[] {30, 50}, Tracks.resolve(List.of(Tracks.px(30), Tracks.px(50)), 500), 1e-9);
        assertArrayEquals(new double[0], Tracks.resolve(List.of(), 500), 1e-9);
    }

    @Test
    void aTrackSetRemembersItsColumnsAndItsFloor() {
        TrackSet set = new TrackSet();
        set.set(List.of(Tracks.px(40), Tracks.flex(60, 1)), 300);
        assertEquals(300, set.minWidth());
        assertArrayEquals(new double[] {40, 260}, set.widths(300), 1e-9);
        assertArrayEquals(new double[] {40, 460}, set.widths(500), 1e-9);
        set.set(List.of(Tracks.px(40), Tracks.flex(60, 1)), 0);
        assertEquals(100, set.minWidth());
    }
}
