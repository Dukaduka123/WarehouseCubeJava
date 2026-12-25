package com.warehousecube.ui.viewer;

import java.util.HashMap;
import java.util.Map;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;

/**
 * The colours of the freight as one small picture: a row per colour, and in the row the
 * shade of each side of a box under the light of the scene. Every box of a load is then drawn
 * from one picture, whatever the number of boxes or colours.
 *
 * <p>Columns of a row: {@link #FACE} + side for the six sides, {@link #EDGE} + side for the
 * outline along the rim of a side, {@link #GLASS} + side and {@link #GLASS_EDGE} + side for the
 * same on see-through boxes. Sides are numbered +x, -x, +y, -y, +z, -z.
 */
public final class Palette {
    /** Columns of the picture. */
    public static final int WIDTH = 32;
    public static final int FACE = 0;
    public static final int EDGE = 6;
    public static final int GLASS = 12;
    public static final int GLASS_EDGE = 18;
    /** How see-through a see-through box is. */
    public static final double GLASS_OPACITY = 0.5;

    static final double[][] NORMALS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private final int edge;
    private final double edgeOpacity;
    private final double glassOpacity;
    private final Map<String, Integer> rows = new HashMap<>();
    private int[] pixels;
    private int height;
    private WritableImage image;
    private boolean stale = true;
    private int layout;

    /**
     * @param edgeColor   the colour of the outlines, as it comes out on screen
     * @param edgeOpacity how strongly the outline covers the side under it
     */
    public Palette(int edgeColor, double edgeOpacity) {
        this(edgeColor, edgeOpacity, GLASS_OPACITY);
    }

    /** A palette whose see-through columns have another opacity than {@link #GLASS_OPACITY}. */
    public Palette(int edgeColor, double edgeOpacity, double glassOpacity) {
        this.edge = edgeColor;
        this.edgeOpacity = edgeOpacity;
        this.glassOpacity = glassOpacity;
        this.height = 64;
        this.pixels = new int[WIDTH * height];
    }

    /** The row of a colour; a colour not seen before gets the next free row. */
    public int row(String color) {
        Integer known = rows.get(color);
        if (known != null) {
            return known;
        }
        int row = rows.size();
        if (row >= height) {
            int[] grown = new int[WIDTH * height * 2];
            System.arraycopy(pixels, 0, grown, 0, pixels.length);
            pixels = grown;
            height *= 2;
            layout++;
        }
        rows.put(color, row);
        for (int side = 0; side < 6; side++) {
            double[] n = NORMALS[side];
            int lit = Shade.lit(color, n[0], n[1], n[2]);
            pixels[row * WIDTH + FACE + side] = lit;
            pixels[row * WIDTH + EDGE + side] = Shade.over(edge, edgeOpacity, lit);
            pixels[row * WIDTH + GLASS + side] = Shade.withOpacity(lit, glassOpacity);
            pixels[row * WIDTH + GLASS_EDGE + side] = Shade.overGlass(edge, edgeOpacity, lit, glassOpacity);
        }
        stale = true;
        return row;
    }

    /** The colour in a cell, packed as {@code 0xAARRGGBB}. */
    public int argb(int row, int column) {
        return pixels[row * WIDTH + column];
    }

    /** Rows of the picture. */
    public int height() {
        return height;
    }

    /** Changes when the picture got more rows: meshes built for the earlier size point at the wrong cells. */
    public int layout() {
        return layout;
    }

    /** Where the middle of a cell is, across the picture (0..1). */
    public float u(int column) {
        return (column + 0.5f) / WIDTH;
    }

    /** Where the middle of a row is, down the picture (0..1). */
    public float v(int row) {
        return (row + 0.5f) / height;
    }

    /** True when colours were added since {@link #image} was last asked for. */
    public boolean stale() {
        return stale;
    }

    /** The picture as it is now. A new one is made whenever colours were added. */
    public WritableImage image() {
        if (stale || image == null) {
            WritableImage made = new WritableImage(WIDTH, height);
            made.getPixelWriter().setPixels(0, 0, WIDTH, height, PixelFormat.getIntArgbInstance(), pixels, 0, WIDTH);
            image = made;
            stale = false;
        }
        return image;
    }
}
