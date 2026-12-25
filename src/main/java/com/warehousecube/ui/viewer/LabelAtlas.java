package com.warehousecube.ui.viewer;

import com.warehousecube.ui.lib.Docs;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.List;
import java.util.Map;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;

/**
 * The labels printed on the freight, all in one picture: a white sticker with the SKU (else
 * the name, else "Row N") for every freight line, in cells laid out by
 * {@link SceneData#atlasLayout}. Line {@code i} is in column {@code i % cols} of row
 * {@code i / cols}, counted from the top left.
 */
public final class LabelAtlas {
    /** The largest picture the graphics card is asked to take. */
    static final int MAX_SIDE = 4096;

    private final WritableImage image;
    private final int cols;
    private final int rows;

    private LabelAtlas(WritableImage image, int cols, int rows) {
        this.image = image;
        this.cols = cols;
        this.rows = rows;
    }

    public WritableImage image() {
        return image;
    }

    public int cols() {
        return cols;
    }

    public int rows() {
        return rows;
    }

    /** What is written on the sticker of a freight line. */
    public static String textOf(Map<String, Object> line, int index) {
        String sku = Docs.str(line, "sku");
        if (sku != null && !sku.isEmpty()) {
            return sku;
        }
        String name = Docs.str(line, "name");
        return name != null && !name.isEmpty() ? name : "Row " + (index + 1);
    }

    public static LabelAtlas of(List<Map<String, Object>> lines) {
        SceneData.AtlasLayout layout = SceneData.atlasLayout(lines.size());
        int cellW = layout.cellW();
        int cellH = layout.cellH();
        int fullW = cellW * layout.cols();
        int fullH = cellH * layout.rows();
        // a very long freight list would ask for a bigger picture than the card takes: draw it smaller
        double shrink = Math.min(1.0, (double) MAX_SIDE / Math.max(fullW, fullH));
        int w = Math.max(1, (int) Math.floor(fullW * shrink));
        int h = Math.max(1, (int) Math.floor(fullH * shrink));
        double k = cellW / 256.0;
        BufferedImage canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.scale(shrink, shrink);
            java.awt.Color paper = new java.awt.Color(255, 255, 255, (int) Math.round(0.92 * 255));
            java.awt.Color ink = new java.awt.Color(0x0f, 0x17, 0x22);
            for (int i = 0; i < lines.size(); i++) {
                double cx = (i % layout.cols()) * (double) cellW;
                double cy = (i / layout.cols()) * (double) cellH;
                g.setColor(paper);
                g.fill(new RoundRectangle2D.Double(cx + 6 * k, cy + 8 * k, cellW - 12 * k, cellH - 16 * k, 16 * k, 16 * k));
                g.setColor(ink);
                String text = textOf(lines.get(i), i);
                double size = 30 * k;
                FontMetrics metrics;
                do {
                    g.setFont(font((float) size));
                    metrics = g.getFontMetrics();
                    size -= 2 * k;
                } while (metrics.stringWidth(text) > cellW - 28 * k && size > 12 * k);
                double tx = cx + cellW / 2.0 - metrics.stringWidth(text) / 2.0;
                double ty = cy + cellH / 2.0 + 1 + (metrics.getAscent() - metrics.getDescent()) / 2.0;
                g.drawString(text, (float) tx, (float) ty);
            }
        } finally {
            g.dispose();
        }
        int[] pixels = ((DataBufferInt) canvas.getRaster().getDataBuffer()).getData();
        WritableImage image = new WritableImage(w, h);
        image.getPixelWriter().setPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), pixels, 0, w);
        return new LabelAtlas(image, layout.cols(), layout.rows());
    }

    private static Font base;

    /** The semi-bold face of the system's interface type, else a bold sans-serif. */
    private static synchronized Font font(float size) {
        if (base == null) {
            Font semi = new Font("Segoe UI Semibold", Font.PLAIN, 12);
            base = semi.getFamily().toLowerCase(java.util.Locale.ROOT).startsWith("segoe") ? semi : new Font(Font.SANS_SERIF, Font.BOLD, 12);
        }
        return base.deriveFont(size);
    }
}
