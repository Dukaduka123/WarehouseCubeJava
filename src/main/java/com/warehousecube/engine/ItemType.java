package com.warehousecube.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One line of the freight list: a kind of item and how many are available.
 *
 * <p>The first ten fields keep the order of the first engine version, so the short constructors
 * ({@code new ItemType(id, name, length, width, height)}) stay valid.
 */
public final class ItemType {
    public String itemId;
    public String name;
    public double length;
    public double width;
    public double height;
    /** Weight of one unit in kg; 0 = not known (it then takes no part in any weight rule). */
    public double weight = 0.0;
    public int quantity = 1;
    /** May be turned on its side (not just spun on the floor); used when {@code rotation} is null. */
    public boolean rotatable = true;
    /** Other freight may be placed on top of it. */
    public boolean stackable = true;
    /** Higher loads first when not everything fits. */
    public int priority = 0;
    /** "any" | "upright" | "fixed"; null follows the {@code rotatable} flag. */
    public String rotation;
    /** One of {@link Models#FREIGHT_TYPES}. */
    public String freightType = "carton";
    /** Carries nothing on top unless {@code maxLoad} is given. */
    public boolean fragile = false;
    /** How many units high a stack starting at this item may be (it counts as 1). */
    public Integer maxStack;
    /** kg this item can carry on top. Null = not limited. */
    public Double maxLoad;
    /** Delivery stop (1 = first delivery). Null = final destination. */
    public Integer stop;
    public String destination = "";
    /** Freight category, for the stacking matrix, segregation and zones. */
    public String category = "";
    /** One of {@link Models#PLACEMENTS}. */
    public String placement = "any";
    /** Stacked only with units of the same item (below it and on it). */
    public boolean sameSkuStack = false;
    /** cm above the floor that it, and anything stacked on it, may reach. */
    public Double maxStackHeight;
    /** Share of its base that must be supported (null: the plan's rule). */
    public Double minSupport;
    /** With rotation "any": which entered dimensions may point up. */
    public List<String> upAxes;
    /** "any" | "upright": carries freight only while standing as entered. */
    public String bearsLoad = "any";
    /** Freight with the same group (an order, a customer) belongs together. */
    public String group = "";
    /** Loading zone it must stand in (null/"" = anywhere). */
    public String zone = "";

    public ItemType(String itemId, String name, double length, double width, double height) {
        this.itemId = itemId;
        this.name = name;
        this.length = length;
        this.width = width;
        this.height = height;
    }

    public ItemType(String itemId, String name, double length, double width, double height, double weight) {
        this(itemId, name, length, width, height);
        this.weight = weight;
    }

    public ItemType(String itemId, String name, double length, double width, double height, double weight,
                    int quantity) {
        this(itemId, name, length, width, height);
        this.weight = weight;
        this.quantity = quantity;
    }

    public ItemType(String itemId, String name, double length, double width, double height, double weight,
                    int quantity, boolean rotatable, boolean stackable, int priority) {
        this(itemId, name, length, width, height, weight, quantity);
        this.rotatable = rotatable;
        this.stackable = stackable;
        this.priority = priority;
    }

    /** Every field, in declaration order. */
    public ItemType(String itemId, String name, double length, double width, double height, double weight, int quantity, boolean rotatable, boolean stackable, int priority, String rotation, String freightType, boolean fragile, Integer maxStack, Double maxLoad, Integer stop, String destination, String category, String placement, boolean sameSkuStack, Double maxStackHeight, Double minSupport, List<String> upAxes, String bearsLoad, String group, String zone) {
        this.itemId = itemId;
        this.name = name;
        this.length = length;
        this.width = width;
        this.height = height;
        this.weight = weight;
        this.quantity = quantity;
        this.rotatable = rotatable;
        this.stackable = stackable;
        this.priority = priority;
        this.rotation = rotation;
        this.freightType = freightType;
        this.fragile = fragile;
        this.maxStack = maxStack;
        this.maxLoad = maxLoad;
        this.stop = stop;
        this.destination = destination;
        this.category = category;
        this.placement = placement;
        this.sameSkuStack = sameSkuStack;
        this.maxStackHeight = maxStackHeight;
        this.minSupport = minSupport;
        this.upAxes = upAxes;
        this.bearsLoad = bearsLoad;
        this.group = group;
        this.zone = zone;
    }

    public double volume() {
        return length * width * height;
    }

    public String rotationMode() {
        if (rotation != null && Models.ROTATIONS.contains(rotation)) {
            return rotation;
        }
        return rotatable ? "any" : "upright";
    }

    /** Weight (kg) that may rest on this item. 0 means nothing may be placed on it. */
    public double topLoadLimit() {
        if (!stackable || "irregular".equals(freightType)) {
            return 0.0;
        }
        if (maxLoad != null) {
            return maxLoad > 0.0 ? maxLoad : 0.0;
        }
        return fragile ? 0.0 : Models.INF;
    }

    /** The different ways of assigning the three sizes to (length, width, height), each once, in turn order. */
    static List<double[]> turns(double l, double w, double h) {
        double[][] all = {{l, w, h}, {l, h, w}, {w, l, h}, {w, h, l}, {h, l, w}, {h, w, l}};
        List<double[]> out = new ArrayList<>(6);
        for (double[] d : all) {
            addOnce(out, d);
        }
        return out;
    }

    static void addOnce(List<double[]> out, double[] d) {
        for (double[] e : out) {
            if (e[0] == d[0] && e[1] == d[1] && e[2] == d[2]) {
                return;
            }
        }
        out.add(d);
    }

    /**
     * Allowed (length, width, height) orientations, flattest first.
     *
     * <p>Long freight is never stood on its end: a 2 m tube on a 20 cm base is not a placement
     * anyone should be asked to make.
     */
    public List<double[]> orientations() {
        double l = length;
        double w = width;
        double h = height;
        String mode = rotationMode();
        List<double[]> dims;
        if (mode.equals("any")) {
            dims = turns(l, w, h);
            if (upAxes != null) {
                List<Double> up = new ArrayList<>();
                for (String a : upAxes) {
                    if ("length".equals(a)) {
                        up.add(l);
                    } else if ("width".equals(a)) {
                        up.add(w);
                    } else if ("height".equals(a)) {
                        up.add(h);
                    }
                }
                if (up.isEmpty()) {
                    up.add(h);
                }
                List<double[]> kept = new ArrayList<>();
                for (double[] d : dims) {
                    for (double v : up) {
                        if (Math.abs(d[2] - v) < Models.EPS) {
                            kept.add(d);
                            break;
                        }
                    }
                }
                dims = kept;
            }
            if ("long".equals(freightType)) {
                double longest = l;
                if (w > longest) {
                    longest = w;
                }
                if (h > longest) {
                    longest = h;
                }
                List<double[]> lying = new ArrayList<>();
                for (double[] d : dims) {
                    if (d[2] < longest - Models.EPS) {
                        lying.add(d);
                    }
                }
                if (!lying.isEmpty()) {
                    dims = lying;
                }
            }
        } else if (mode.equals("upright")) {     // keep "this side up": only spin around the vertical axis
            dims = new ArrayList<>(2);
            addOnce(dims, new double[] {l, w, h});
            addOnce(dims, new double[] {w, l, h});
        } else {
            dims = new ArrayList<>(1);
            dims.add(new double[] {l, w, h});
        }
        // lowest height first: flatter placements are more stable
        dims.sort((a, b) -> {
            int c = Models.cmp(a[2], b[2]);
            if (c == 0) {
                c = Models.cmp(-a[0] * a[1], -b[0] * b[1]);
            }
            if (c == 0) {
                c = Models.cmp(a[0], b[0]);
            }
            return c;
        });
        return dims;
    }

    /** A copy with the same values. */
    public ItemType copy() {
        return new ItemType(itemId, name, length, width, height, weight, quantity, rotatable, stackable, priority, rotation, freightType, fragile, maxStack, maxLoad, stop, destination, category, placement, sameSkuStack, maxStackHeight, minSupport, upAxes, bearsLoad, group, zone);
    }

    public ItemType withItemId(String v) {
        ItemType t = copy();
        t.itemId = v;
        return t;
    }

    public ItemType withName(String v) {
        ItemType t = copy();
        t.name = v;
        return t;
    }

    public ItemType withLength(double v) {
        ItemType t = copy();
        t.length = v;
        return t;
    }

    public ItemType withWidth(double v) {
        ItemType t = copy();
        t.width = v;
        return t;
    }

    public ItemType withHeight(double v) {
        ItemType t = copy();
        t.height = v;
        return t;
    }

    public ItemType withWeight(double v) {
        ItemType t = copy();
        t.weight = v;
        return t;
    }

    public ItemType withQuantity(int v) {
        ItemType t = copy();
        t.quantity = v;
        return t;
    }

    public ItemType withRotatable(boolean v) {
        ItemType t = copy();
        t.rotatable = v;
        return t;
    }

    public ItemType withStackable(boolean v) {
        ItemType t = copy();
        t.stackable = v;
        return t;
    }

    public ItemType withPriority(int v) {
        ItemType t = copy();
        t.priority = v;
        return t;
    }

    public ItemType withRotation(String v) {
        ItemType t = copy();
        t.rotation = v;
        return t;
    }

    public ItemType withFreightType(String v) {
        ItemType t = copy();
        t.freightType = v;
        return t;
    }

    public ItemType withFragile(boolean v) {
        ItemType t = copy();
        t.fragile = v;
        return t;
    }

    public ItemType withMaxStack(Integer v) {
        ItemType t = copy();
        t.maxStack = v;
        return t;
    }

    public ItemType withMaxLoad(Double v) {
        ItemType t = copy();
        t.maxLoad = v;
        return t;
    }

    public ItemType withStop(Integer v) {
        ItemType t = copy();
        t.stop = v;
        return t;
    }

    public ItemType withDestination(String v) {
        ItemType t = copy();
        t.destination = v;
        return t;
    }

    public ItemType withCategory(String v) {
        ItemType t = copy();
        t.category = v;
        return t;
    }

    public ItemType withPlacement(String v) {
        ItemType t = copy();
        t.placement = v;
        return t;
    }

    public ItemType withSameSkuStack(boolean v) {
        ItemType t = copy();
        t.sameSkuStack = v;
        return t;
    }

    public ItemType withMaxStackHeight(Double v) {
        ItemType t = copy();
        t.maxStackHeight = v;
        return t;
    }

    public ItemType withMinSupport(Double v) {
        ItemType t = copy();
        t.minSupport = v;
        return t;
    }

    public ItemType withUpAxes(List<String> v) {
        ItemType t = copy();
        t.upAxes = v;
        return t;
    }

    public ItemType withBearsLoad(String v) {
        ItemType t = copy();
        t.bearsLoad = v;
        return t;
    }

    public ItemType withGroup(String v) {
        ItemType t = copy();
        t.group = v;
        return t;
    }

    public ItemType withZone(String v) {
        ItemType t = copy();
        t.zone = v;
        return t;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ItemType t && Objects.equals(itemId, t.itemId)
                && Objects.equals(name, t.name)
                && length == t.length
                && width == t.width
                && height == t.height
                && weight == t.weight
                && quantity == t.quantity
                && rotatable == t.rotatable
                && stackable == t.stackable
                && priority == t.priority
                && Objects.equals(rotation, t.rotation)
                && Objects.equals(freightType, t.freightType)
                && fragile == t.fragile
                && Objects.equals(maxStack, t.maxStack)
                && Objects.equals(maxLoad, t.maxLoad)
                && Objects.equals(stop, t.stop)
                && Objects.equals(destination, t.destination)
                && Objects.equals(category, t.category)
                && Objects.equals(placement, t.placement)
                && sameSkuStack == t.sameSkuStack
                && Objects.equals(maxStackHeight, t.maxStackHeight)
                && Objects.equals(minSupport, t.minSupport)
                && Objects.equals(upAxes, t.upAxes)
                && Objects.equals(bearsLoad, t.bearsLoad)
                && Objects.equals(group, t.group)
                && Objects.equals(zone, t.zone);
    }

    @Override
    public int hashCode() {
        return Objects.hash(itemId, name, length, width, height, weight, quantity);
    }

    @Override
    public String toString() {
        return "ItemType(" + itemId + ", " + name + ", " + length + " x " + width + " x " + height + ", quantity="
                + quantity + ")";
    }
}
