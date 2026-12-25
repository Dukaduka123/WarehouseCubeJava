package com.warehousecube.ui.kit;

/** Makes icon nodes. Every icon of {@link Lucide} at 16 pixels, or at a size of choice. */
public final class Icons {
    /** The size of an icon when none is given: 16 pixels. */
    public static final double DEFAULT_SIZE = 16;

    private Icons() {
    }

    public static Icon of(Lucide drawing) {
        return new Icon(drawing, DEFAULT_SIZE);
    }

    public static Icon of(Lucide drawing, double size) {
        return new Icon(drawing, size);
    }

    /** An icon with style classes: {@code Icons.of(Lucide.CHEVRON_DOWN, 14, "text-muted-foreground")}. */
    public static Icon of(Lucide drawing, double size, String classes) {
        return new Icon(drawing, size).cls(classes);
    }
}
