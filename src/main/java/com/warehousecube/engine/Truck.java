package com.warehousecube.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Inside of a trailer, container or truck body. */
public final class Truck {
    public double length;
    public double width;
    public double height;
    public double maxWeight = Models.INF;
    /** What kind of equipment this is (an equipment type's code), for rules that tie freight to equipment. */
    public String equipment = "";
    /** Door opening. Null means the opening is as wide / high as the inside. */
    public Double doorWidth;
    public Double doorHeight;
    /** Highest permitted floor loading in kg per square metre of floor. Null = not limited. */
    public Double floorLoadLimit;
    /**
     * Optional support geometry for an estimate of how the payload is shared between the front
     * support (kingpin / front axle) and the rear axle group. Distances from the front wall.
     */
    public Double frontSupportX;
    public Double rearSupportX;
    public Double maxFrontLoad;
    public Double maxRearLoad;
    /** Structures inside the body: wheel wells, a refrigeration unit, raised floors, areas to keep clear. */
    public List<Obstacle> obstacles = List.of();

    public Truck(double length, double width, double height) {
        this.length = length;
        this.width = width;
        this.height = height;
    }

    public Truck(double length, double width, double height, double maxWeight) {
        this(length, width, height);
        this.maxWeight = maxWeight;
    }

    public Truck(double length, double width, double height, double maxWeight, String equipment, Double doorWidth,
                 Double doorHeight, Double floorLoadLimit, Double frontSupportX, Double rearSupportX,
                 Double maxFrontLoad, Double maxRearLoad, List<Obstacle> obstacles) {
        this(length, width, height);
        this.maxWeight = maxWeight;
        this.equipment = equipment;
        this.doorWidth = doorWidth;
        this.doorHeight = doorHeight;
        this.floorLoadLimit = floorLoadLimit;
        this.frontSupportX = frontSupportX;
        this.rearSupportX = rearSupportX;
        this.maxFrontLoad = maxFrontLoad;
        this.maxRearLoad = maxRearLoad;
        this.obstacles = frozen(obstacles);
    }

    private static List<Obstacle> frozen(List<Obstacle> v) {
        return v == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(v));
    }

    public double volume() {
        return length * width * height;
    }

    /** The inside volume less what built-in structures and keep-clear areas take. */
    public double usableVolume() {
        Models.Sum taken = new Models.Sum();
        for (Obstacle o : obstacles) {
            taken.add(o.volume());
        }
        double left = volume() - taken.value();
        return left > 0.0 ? left : 0.0;
    }

    public double doorW() {
        return doorWidth == null ? width : (width < doorWidth ? width : doorWidth);
    }

    public double doorH() {
        return doorHeight == null ? height : (height < doorHeight ? height : doorHeight);
    }

    /** A copy with the same values. */
    public Truck copy() {
        return new Truck(length, width, height, maxWeight, equipment, doorWidth, doorHeight, floorLoadLimit,
                frontSupportX, rearSupportX, maxFrontLoad, maxRearLoad, obstacles);
    }

    public Truck withLength(double v) {
        Truck t = copy();
        t.length = v;
        return t;
    }

    public Truck withWidth(double v) {
        Truck t = copy();
        t.width = v;
        return t;
    }

    public Truck withHeight(double v) {
        Truck t = copy();
        t.height = v;
        return t;
    }

    public Truck withMaxWeight(double v) {
        Truck t = copy();
        t.maxWeight = v;
        return t;
    }

    public Truck withEquipment(String v) {
        Truck t = copy();
        t.equipment = v;
        return t;
    }

    public Truck withDoorWidth(Double v) {
        Truck t = copy();
        t.doorWidth = v;
        return t;
    }

    public Truck withDoorHeight(Double v) {
        Truck t = copy();
        t.doorHeight = v;
        return t;
    }

    public Truck withFloorLoadLimit(Double v) {
        Truck t = copy();
        t.floorLoadLimit = v;
        return t;
    }

    public Truck withFrontSupportX(Double v) {
        Truck t = copy();
        t.frontSupportX = v;
        return t;
    }

    public Truck withRearSupportX(Double v) {
        Truck t = copy();
        t.rearSupportX = v;
        return t;
    }

    public Truck withMaxFrontLoad(Double v) {
        Truck t = copy();
        t.maxFrontLoad = v;
        return t;
    }

    public Truck withMaxRearLoad(Double v) {
        Truck t = copy();
        t.maxRearLoad = v;
        return t;
    }

    public Truck withObstacles(List<Obstacle> v) {
        Truck t = copy();
        t.obstacles = frozen(v);
        return t;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Truck t && length == t.length && width == t.width && height == t.height
                && maxWeight == t.maxWeight && Objects.equals(equipment, t.equipment)
                && Objects.equals(doorWidth, t.doorWidth) && Objects.equals(doorHeight, t.doorHeight)
                && Objects.equals(floorLoadLimit, t.floorLoadLimit) && Objects.equals(frontSupportX, t.frontSupportX)
                && Objects.equals(rearSupportX, t.rearSupportX) && Objects.equals(maxFrontLoad, t.maxFrontLoad)
                && Objects.equals(maxRearLoad, t.maxRearLoad) && Objects.equals(obstacles, t.obstacles);
    }

    @Override
    public int hashCode() {
        return Objects.hash(length, width, height, maxWeight, equipment, doorWidth, doorHeight);
    }

    @Override
    public String toString() {
        return "Truck(length=" + length + ", width=" + width + ", height=" + height + ", maxWeight=" + maxWeight
                + ", equipment=" + equipment + ", obstacles=" + obstacles.size() + ")";
    }
}
