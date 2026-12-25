package com.warehousecube.engine;

/**
 * A box-shaped structure inside the trailer that freight cannot occupy.
 *
 * <p>Measured like freight: {@code x} from the front wall, {@code y} from the left wall,
 * {@code z} from the floor. A solid structure blocks the straight path from the doors like
 * freight does. An area that only has to stay clear ({@code solid=false}) takes no freight but
 * can be carried through.
 *
 * @param bears   freight may stand on top of it
 * @param maxLoad kg it carries; null = not limited
 * @param deck    its top is a floor (a raised floor, the upper deck of a step deck)
 * @param solid   false: an area that must stay clear
 */
public record Obstacle(String name, double x, double y, double z, double length, double width, double height,
                       String kind, boolean bears, Double maxLoad, boolean deck, boolean solid) {

    /** A solid structure of kind "obstruction" that carries nothing. */
    public Obstacle(String name, double x, double y, double z, double length, double width, double height) {
        this(name, x, y, z, length, width, height, "obstruction", false, null, false, true);
    }

    public Obstacle(String name, double x, double y, double z, double length, double width, double height, String kind) {
        this(name, x, y, z, length, width, height, kind, false, null, false, true);
    }

    public double x2() {
        return x + length;
    }

    public double y2() {
        return y + width;
    }

    public double z2() {
        return z + height;
    }

    public double volume() {
        return length * width * height;
    }

    public Obstacle withName(String v) {
        return new Obstacle(v, x, y, z, length, width, height, kind, bears, maxLoad, deck, solid);
    }

    public Obstacle withX(double v) {
        return new Obstacle(name, v, y, z, length, width, height, kind, bears, maxLoad, deck, solid);
    }

    public Obstacle withY(double v) {
        return new Obstacle(name, x, v, z, length, width, height, kind, bears, maxLoad, deck, solid);
    }

    public Obstacle withZ(double v) {
        return new Obstacle(name, x, y, v, length, width, height, kind, bears, maxLoad, deck, solid);
    }

    public Obstacle withLength(double v) {
        return new Obstacle(name, x, y, z, v, width, height, kind, bears, maxLoad, deck, solid);
    }

    public Obstacle withWidth(double v) {
        return new Obstacle(name, x, y, z, length, v, height, kind, bears, maxLoad, deck, solid);
    }

    public Obstacle withHeight(double v) {
        return new Obstacle(name, x, y, z, length, width, v, kind, bears, maxLoad, deck, solid);
    }

    public Obstacle withKind(String v) {
        return new Obstacle(name, x, y, z, length, width, height, v, bears, maxLoad, deck, solid);
    }

    public Obstacle withBears(boolean v) {
        return new Obstacle(name, x, y, z, length, width, height, kind, v, maxLoad, deck, solid);
    }

    public Obstacle withMaxLoad(Double v) {
        return new Obstacle(name, x, y, z, length, width, height, kind, bears, v, deck, solid);
    }

    public Obstacle withDeck(boolean v) {
        return new Obstacle(name, x, y, z, length, width, height, kind, bears, maxLoad, v, solid);
    }

    public Obstacle withSolid(boolean v) {
        return new Obstacle(name, x, y, z, length, width, height, kind, bears, maxLoad, deck, v);
    }
}
