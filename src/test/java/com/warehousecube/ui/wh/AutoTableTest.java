package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

class AutoTableTest {
    @Test
    void spareWidthIsSharedInProportionToTheContent() {
        assertArrayEquals(new double[] {200, 100}, AutoTable.share(new double[] {100, 50}, new double[] {100, 50}, 300), 1e-9);
        assertArrayEquals(new double[] {100, 50}, AutoTable.share(new double[] {100, 50}, new double[] {100, 50}, 150), 1e-9);
    }

    @Test
    void columnsWithoutContentShareEvenly() {
        assertArrayEquals(new double[] {50, 50}, AutoTable.share(new double[] {0, 0}, new double[] {0, 0}, 100), 1e-9);
        assertArrayEquals(new double[] {}, AutoTable.share(new double[] {}, new double[] {}, 100), 1e-9);
    }

    @Test
    void whenTheWidthIsShortOnlyTheColumnsThatMayGiveWay() {
        // 300 needed, 240 there: the first may shrink by 100, the third by 20; the second not at all
        assertArrayEquals(new double[] {150, 50, 40}, AutoTable.share(new double[] {200, 50, 50}, new double[] {100, 50, 30}, 240), 1e-9);
    }

    @Test
    void neverBelowTheLeast() {
        assertArrayEquals(new double[] {100, 50, 30}, AutoTable.share(new double[] {200, 50, 50}, new double[] {100, 50, 30}, 100), 1e-9);
        assertArrayEquals(new double[] {200, 50}, AutoTable.share(new double[] {200, 50}, new double[] {200, 50}, 100), 1e-9);
    }
}
