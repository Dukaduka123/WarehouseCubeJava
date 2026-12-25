package com.warehousecube.engine;

/**
 * Two freight categories that must be kept apart.
 *
 * <p>kind "trailer": never in the same trailer.
 * kind "distance": at least {@code distance} cm of clear space between them, measured along the
 * trailer or across it (so they are never stacked on each other either).
 */
public record Segregation(String a, String b, String kind, double distance) {

    /** Never in the same trailer. */
    public Segregation(String a, String b) {
        this(a, b, "trailer", 0.0);
    }

    public Segregation(String a, String b, String kind) {
        this(a, b, kind, 0.0);
    }

    public Segregation withA(String v) {
        return new Segregation(v, b, kind, distance);
    }

    public Segregation withB(String v) {
        return new Segregation(a, v, kind, distance);
    }

    public Segregation withKind(String v) {
        return new Segregation(a, b, v, distance);
    }

    public Segregation withDistance(double v) {
        return new Segregation(a, b, kind, v);
    }
}
