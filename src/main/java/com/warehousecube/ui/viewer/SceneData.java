package com.warehousecube.ui.viewer;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Structures;
import com.warehousecube.ui.lib.Units;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Plain data for the 3D view: its two colour themes, the floor-grid spacing and the text
 * labels. No rendering in here.
 */
public final class SceneData {
    private SceneData() {
    }

    /** The colours of the scene in one theme. Colours are written as {@code #rrggbb}. */
    public record SceneTheme(String background, String floor, String wall, double wallOpacity, String frame, String grid, String gridMajor,
            String edge, double edgeOpacity, String label, boolean dark) {

        /** The same theme with another opacity of the walls (1 for solid walls). */
        public SceneTheme withWallOpacity(double opacity) {
            return new SceneTheme(background, floor, wall, opacity, frame, grid, gridMajor, edge, edgeOpacity, label, dark);
        }
    }

    public static final SceneTheme LIGHT = new SceneTheme(
            "#eef1f5", "#d5dbe4", "#c3cbd7", 0.42, "#6b7789", "#b9c1cd", "#8e99a8", "#0f1722", 0.55, "#131c2b", false);
    public static final SceneTheme DARK = new SceneTheme(
            "#0d1420", "#1b2638", "#26344b", 0.5, "#7b8aa3", "#2c3a52", "#4a5b78", "#05080d", 0.8, "#e4e9f1", true);

    /** The scene colours of a theme, {@code "light"} or {@code "dark"}. */
    public static SceneTheme sceneTheme(String theme) {
        return "dark".equals(theme) ? DARK : LIGHT;
    }

    /** A text label anchored to a point of the trailer (engine centimetres). */
    public record SceneTag(String key, double x, double y, double z, String text, boolean strong) {
    }

    /** Step of the floor grid and of its distance markers. */
    public record GridSteps(double minor, double major) {
    }

    /** Step of the floor grid and of its distance markers, for the user's unit. */
    public static GridSteps gridSteps(String unit, double length) {
        if ("in".equals(unit) || "ft".equals(unit)) {
            double foot = 30.48;
            return new GridSteps(foot, foot * (length > 900 ? 8 : length > 400 ? 4 : 2));
        }
        return new GridSteps(50, length > 900 ? 200 : 100);
    }

    /** The distances from the front wall at which the grid has a heavier line. */
    public static List<Double> gridMarks(double length, double minor, double major) {
        List<Double> marks = new ArrayList<>();
        for (int k = 1; k * minor < length - 1e-6; k++) {
            double x = k * minor;
            if (Math.abs(x / major - Js.round(x / major)) < 1e-6) {
                marks.add(x);
            }
        }
        return marks;
    }

    /** Labels of the trailer itself: which end is which, and distances from the front wall. */
    public static List<SceneTag> trailerTags(Map<String, Object> trailer, String unit, boolean markers) {
        double length = Docs.num(trailer, "length_cm", Double.NaN);
        double width = Docs.num(trailer, "width_cm", Double.NaN);
        double height = Docs.num(trailer, "height_cm", Double.NaN);
        List<SceneTag> tags = new ArrayList<>();
        tags.add(new SceneTag("front", 0, width / 2, height + 16, "Front wall (cab)", true));
        tags.add(new SceneTag("rear", length, width / 2, height + 16, "Rear doors", true));
        if (markers) {
            GridSteps steps = gridSteps(unit, length);
            int decimals = "m".equals(unit) ? 1 : 0;
            for (double x : gridMarks(length, steps.minor(), steps.major())) {
                if (length - x > steps.major() * 0.45) {
                    tags.add(new SceneTag("m" + Js.str(x), x, -24, 0, Units.formatLength(x, unit, true, decimals), false));
                }
            }
            tags.add(new SceneTag("len", length, -24, 0, Units.formatLength(length, unit, true, "m".equals(unit) ? 2 : "ft".equals(unit) ? 1 : 0), false));
        }
        // what is built into the body is named, so a grey block is never mistaken for freight
        List<Map<String, Object>> structures = trailer.get("structures") == null ? List.of() : Docs.maps(trailer, "structures");
        for (int i = 0; i < structures.size(); i++) {
            Map<String, Object> s = structures.get(i);
            tags.add(new SceneTag("s" + i,
                    Docs.num(s, "x_cm", 0) + Docs.num(s, "length_cm", 0) / 2,
                    Docs.num(s, "y_cm", 0) + Docs.num(s, "width_cm", 0) / 2,
                    Docs.num(s, "z_cm", 0) + Docs.num(s, "height_cm", 0) + 10,
                    Structures.structureName(s), false));
        }
        return tags;
    }

    /** The cells of the picture that holds the labels printed on the freight. */
    public record AtlasLayout(int cellW, int cellH, int cols, int rows) {
    }

    /** How big a label cell is, and how many per row: fewer pixels each when there are very many SKUs. */
    public static AtlasLayout atlasLayout(int count) {
        int cellW = count <= 256 ? 256 : count <= 1024 ? 128 : 96;
        int cellH = cellW / 4;
        int cols = Math.max(4, (int) Math.ceil(Math.sqrt(Math.max(1, count) / 4.0)));
        return new AtlasLayout(cellW, cellH, cols, Math.max(1, (int) Math.ceil((double) count / cols)));
    }

    /** A stretch of the floor: where it starts (from the front wall) and how long it is. */
    public record FreeRegion(double x, double length) {
    }

    /**
     * The clear length at the doors: from where the load ends to the rear of the body.
     * Null when there is none worth showing.
     */
    public static FreeRegion freeRegion(Map<String, Object> trailer, double loadLength) {
        double total = Docs.num(trailer, "length_cm", Double.NaN);
        double end = Math.max(0, Math.min(total, loadLength));
        double length = total - end;
        return length > 1 ? new FreeRegion(end, length) : null;
    }

    public static List<SceneTag> freeTag(Map<String, Object> trailer, double loadLength, String unit) {
        FreeRegion free = freeRegion(trailer, loadLength);
        if (free == null) {
            return List.of();
        }
        return List.of(new SceneTag("free", free.x() + free.length() / 2, Docs.num(trailer, "width_cm", Double.NaN) / 2, 2,
                "Free at the doors: " + Units.formatLength(free.length(), unit), true));
    }

    /** Distances of one box (a placement: x, y, z, l, w, h) from the front wall, the left wall and the floor. */
    public static List<SceneTag> boxTags(Map<String, Object> box, String unit) {
        List<SceneTag> tags = new ArrayList<>();
        double z = 0.8;
        double bx = Docs.num(box, "x", 0);
        double by = Docs.num(box, "y", 0);
        double bz = Docs.num(box, "z", 0);
        double l = Docs.num(box, "l", 0);
        double w = Docs.num(box, "w", 0);
        if (bx > 0.5) {
            tags.add(new SceneTag("bx", bx / 2, by + w / 2, z, Units.formatLength(bx, unit), false));
        }
        if (by > 0.5) {
            tags.add(new SceneTag("by", bx + l / 2, by / 2, z, Units.formatLength(by, unit), false));
        }
        if (bz > 0.5) {
            tags.add(new SceneTag("bz", bx + l, by, bz / 2, Units.formatLength(bz, unit), false));
        }
        return tags;
    }
}
