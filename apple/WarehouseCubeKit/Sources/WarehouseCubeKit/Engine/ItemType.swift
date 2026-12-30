import Foundation

/**
 * One line of the freight list: a kind of item and how many are available.
 *
 * The first ten fields keep the order of the first engine version, so the short constructors
 * (`ItemType(id, name, length, width, height)`) stay valid.
 */
public final class ItemType: Hashable {
    public var itemId: String
    public var name: String
    public var length: Double
    public var width: Double
    public var height: Double
    /** Weight of one unit in kg; 0 = not known (it then takes no part in any weight rule). */
    public var weight: Double = 0.0
    public var quantity: Int = 1
    /** May be turned on its side (not just spun on the floor); used when `rotation` is null. */
    public var rotatable: Bool = true
    /** Other freight may be placed on top of it. */
    public var stackable: Bool = true
    /** Higher loads first when not everything fits. */
    public var priority: Int = 0
    /** "any" | "upright" | "fixed"; null follows the `rotatable` flag. */
    public var rotation: String? = nil
    /** One of `Models.FREIGHT_TYPES`. */
    public var freightType: String = "carton"
    /** Carries nothing on top unless `maxLoad` is given. */
    public var fragile: Bool = false
    /** How many units high a stack starting at this item may be (it counts as 1). */
    public var maxStack: Int? = nil
    /** kg this item can carry on top. Null = not limited. */
    public var maxLoad: Double? = nil
    /** Delivery stop (1 = first delivery). Null = final destination. */
    public var stop: Int? = nil
    public var destination: String = ""
    /** Freight category, for the stacking matrix, segregation and zones. */
    public var category: String? = ""
    /** One of `Models.PLACEMENTS`. */
    public var placement: String = "any"
    /** Stacked only with units of the same item (below it and on it). */
    public var sameSkuStack: Bool = false
    /** cm above the floor that it, and anything stacked on it, may reach. */
    public var maxStackHeight: Double? = nil
    /** Share of its base that must be supported (null: the plan's rule). */
    public var minSupport: Double? = nil
    /** With rotation "any": which entered dimensions may point up. */
    public var upAxes: JList<String>? = nil
    /** "any" | "upright": carries freight only while standing as entered. */
    public var bearsLoad: String = "any"
    /** Freight with the same group (an order, a customer) belongs together. */
    public var group: String? = ""
    /** Loading zone it must stand in (null/"" = anywhere). */
    public var zone: String? = ""

    public init(_ itemId: String, _ name: String, _ length: Double, _ width: Double, _ height: Double) {
        self.itemId = itemId
        self.name = name
        self.length = length
        self.width = width
        self.height = height
    }

    public convenience init(_ itemId: String, _ name: String, _ length: Double, _ width: Double, _ height: Double,
                            _ weight: Double) {
        self.init(itemId, name, length, width, height)
        self.weight = weight
    }

    public convenience init(_ itemId: String, _ name: String, _ length: Double, _ width: Double, _ height: Double,
                            _ weight: Double, _ quantity: Int) {
        self.init(itemId, name, length, width, height)
        self.weight = weight
        self.quantity = quantity
    }

    public convenience init(_ itemId: String, _ name: String, _ length: Double, _ width: Double, _ height: Double,
                            _ weight: Double, _ quantity: Int, _ rotatable: Bool, _ stackable: Bool, _ priority: Int) {
        self.init(itemId, name, length, width, height, weight, quantity)
        self.rotatable = rotatable
        self.stackable = stackable
        self.priority = priority
    }

    /** Every field, in declaration order. */
    public init(_ itemId: String, _ name: String, _ length: Double, _ width: Double, _ height: Double,
                _ weight: Double, _ quantity: Int, _ rotatable: Bool, _ stackable: Bool, _ priority: Int,
                _ rotation: String?, _ freightType: String, _ fragile: Bool, _ maxStack: Int?, _ maxLoad: Double?,
                _ stop: Int?, _ destination: String, _ category: String?, _ placement: String, _ sameSkuStack: Bool,
                _ maxStackHeight: Double?, _ minSupport: Double?, _ upAxes: JList<String>?, _ bearsLoad: String,
                _ group: String?, _ zone: String?) {
        self.itemId = itemId
        self.name = name
        self.length = length
        self.width = width
        self.height = height
        self.weight = weight
        self.quantity = quantity
        self.rotatable = rotatable
        self.stackable = stackable
        self.priority = priority
        self.rotation = rotation
        self.freightType = freightType
        self.fragile = fragile
        self.maxStack = maxStack
        self.maxLoad = maxLoad
        self.stop = stop
        self.destination = destination
        self.category = category
        self.placement = placement
        self.sameSkuStack = sameSkuStack
        self.maxStackHeight = maxStackHeight
        self.minSupport = minSupport
        self.upAxes = upAxes
        self.bearsLoad = bearsLoad
        self.group = group
        self.zone = zone
    }

    public func volume() -> Double {
        return length * width * height
    }

    public func rotationMode() -> String {
        if rotation != nil && Models.ROTATIONS.contains(rotation!) {
            return rotation!
        }
        return rotatable ? "any" : "upright"
    }

    /** Weight (kg) that may rest on this item. 0 means nothing may be placed on it. */
    public func topLoadLimit() -> Double {
        if !stackable || freightType == "irregular" {
            return 0.0
        }
        if maxLoad != nil {
            return maxLoad! > 0.0 ? maxLoad! : 0.0
        }
        return fragile ? 0.0 : Models.INF
    }

    /** The different ways of assigning the three sizes to (length, width, height), each once, in turn order. */
    static func turns(_ l: Double, _ w: Double, _ h: Double) -> JList<JList<Double>> {
        let all = JList<JList<Double>>()
        all.add(JList<Double>.of(l, w, h))
        all.add(JList<Double>.of(l, h, w))
        all.add(JList<Double>.of(w, l, h))
        all.add(JList<Double>.of(w, h, l))
        all.add(JList<Double>.of(h, l, w))
        all.add(JList<Double>.of(h, w, l))
        let out = JList<JList<Double>>()
        for d in all {
            addOnce(out, d)
        }
        return out
    }

    static func addOnce(_ out: JList<JList<Double>>, _ d: JList<Double>) {
        for e in out {
            if e[0] == d[0] && e[1] == d[1] && e[2] == d[2] {
                return
            }
        }
        out.add(d)
    }

    /**
     * Allowed (length, width, height) orientations, flattest first.
     *
     * Long freight is never stood on its end: a 2 m tube on a 20 cm base is not a placement
     * anyone should be asked to make.
     */
    public func orientations() -> JList<JList<Double>> {
        let l = length
        let w = width
        let h = height
        let mode = rotationMode()
        var dims: JList<JList<Double>>
        if mode == "any" {
            dims = ItemType.turns(l, w, h)
            if upAxes != nil {
                let up = JList<Double>()
                for a in upAxes! {
                    if a == "length" {
                        up.add(l)
                    } else if a == "width" {
                        up.add(w)
                    } else if a == "height" {
                        up.add(h)
                    }
                }
                if up.isEmpty() {
                    up.add(h)
                }
                let kept = JList<JList<Double>>()
                for d in dims {
                    for v in up {
                        if abs(d[2] - v) < Models.EPS {
                            kept.add(d)
                            break
                        }
                    }
                }
                dims = kept
            }
            if freightType == "long" {
                var longest = l
                if w > longest {
                    longest = w
                }
                if h > longest {
                    longest = h
                }
                let lying = JList<JList<Double>>()
                for d in dims {
                    if d[2] < longest - Models.EPS {
                        lying.add(d)
                    }
                }
                if !lying.isEmpty() {
                    dims = lying
                }
            }
        } else if mode == "upright" {     // keep "this side up": only spin around the vertical axis
            dims = JList<JList<Double>>()
            ItemType.addOnce(dims, JList<Double>.of(l, w, h))
            ItemType.addOnce(dims, JList<Double>.of(w, l, h))
        } else {
            dims = JList<JList<Double>>()
            dims.add(JList<Double>.of(l, w, h))
        }
        // lowest height first: flatter placements are more stable
        dims.sort { (a: JList<Double>, b: JList<Double>) -> Int in
            var c = Models.cmp(a[2], b[2])
            if c == 0 {
                c = Models.cmp(-a[0] * a[1], -b[0] * b[1])
            }
            if c == 0 {
                c = Models.cmp(a[0], b[0])
            }
            return c
        }
        return dims
    }

    /** A copy with the same values. */
    public func copy() -> ItemType {
        return ItemType(itemId, name, length, width, height, weight, quantity, rotatable, stackable, priority,
                rotation, freightType, fragile, maxStack, maxLoad, stop, destination, category, placement,
                sameSkuStack, maxStackHeight, minSupport, upAxes, bearsLoad, group, zone)
    }

    public func withItemId(_ v: String) -> ItemType {
        let t = copy()
        t.itemId = v
        return t
    }

    public func withName(_ v: String) -> ItemType {
        let t = copy()
        t.name = v
        return t
    }

    public func withLength(_ v: Double) -> ItemType {
        let t = copy()
        t.length = v
        return t
    }

    public func withWidth(_ v: Double) -> ItemType {
        let t = copy()
        t.width = v
        return t
    }

    public func withHeight(_ v: Double) -> ItemType {
        let t = copy()
        t.height = v
        return t
    }

    public func withWeight(_ v: Double) -> ItemType {
        let t = copy()
        t.weight = v
        return t
    }

    public func withQuantity(_ v: Int) -> ItemType {
        let t = copy()
        t.quantity = v
        return t
    }

    public func withRotatable(_ v: Bool) -> ItemType {
        let t = copy()
        t.rotatable = v
        return t
    }

    public func withStackable(_ v: Bool) -> ItemType {
        let t = copy()
        t.stackable = v
        return t
    }

    public func withPriority(_ v: Int) -> ItemType {
        let t = copy()
        t.priority = v
        return t
    }

    public func withRotation(_ v: String?) -> ItemType {
        let t = copy()
        t.rotation = v
        return t
    }

    public func withFreightType(_ v: String) -> ItemType {
        let t = copy()
        t.freightType = v
        return t
    }

    public func withFragile(_ v: Bool) -> ItemType {
        let t = copy()
        t.fragile = v
        return t
    }

    public func withMaxStack(_ v: Int?) -> ItemType {
        let t = copy()
        t.maxStack = v
        return t
    }

    public func withMaxLoad(_ v: Double?) -> ItemType {
        let t = copy()
        t.maxLoad = v
        return t
    }

    public func withStop(_ v: Int?) -> ItemType {
        let t = copy()
        t.stop = v
        return t
    }

    public func withDestination(_ v: String) -> ItemType {
        let t = copy()
        t.destination = v
        return t
    }

    public func withCategory(_ v: String?) -> ItemType {
        let t = copy()
        t.category = v
        return t
    }

    public func withPlacement(_ v: String) -> ItemType {
        let t = copy()
        t.placement = v
        return t
    }

    public func withSameSkuStack(_ v: Bool) -> ItemType {
        let t = copy()
        t.sameSkuStack = v
        return t
    }

    public func withMaxStackHeight(_ v: Double?) -> ItemType {
        let t = copy()
        t.maxStackHeight = v
        return t
    }

    public func withMinSupport(_ v: Double?) -> ItemType {
        let t = copy()
        t.minSupport = v
        return t
    }

    public func withUpAxes(_ v: JList<String>?) -> ItemType {
        let t = copy()
        t.upAxes = v
        return t
    }

    public func withBearsLoad(_ v: String) -> ItemType {
        let t = copy()
        t.bearsLoad = v
        return t
    }

    public func withGroup(_ v: String?) -> ItemType {
        let t = copy()
        t.group = v
        return t
    }

    public func withZone(_ v: String?) -> ItemType {
        let t = copy()
        t.zone = v
        return t
    }

    public func equals(_ o: ItemType?) -> Bool {
        guard let t = o else {
            return false
        }
        if !(itemId == t.itemId && name == t.name) {
            return false
        }
        if !(length == t.length && width == t.width && height == t.height && weight == t.weight) {
            return false
        }
        if !(quantity == t.quantity && rotatable == t.rotatable && stackable == t.stackable && priority == t.priority) {
            return false
        }
        if !(rotation == t.rotation && freightType == t.freightType && fragile == t.fragile) {
            return false
        }
        if !(maxStack == t.maxStack && itemSameBoxed(maxLoad, t.maxLoad) && stop == t.stop) {
            return false
        }
        if !(destination == t.destination && category == t.category && placement == t.placement) {
            return false
        }
        if !(sameSkuStack == t.sameSkuStack && itemSameBoxed(maxStackHeight, t.maxStackHeight)
                && itemSameBoxed(minSupport, t.minSupport)) {
            return false
        }
        if !itemSameTexts(upAxes, t.upAxes) {
            return false
        }
        return bearsLoad == t.bearsLoad && group == t.group && zone == t.zone
    }

    public func hashCode() -> Int {
        return jHash(itemId.jHashCode(), name.jHashCode(), jHashCode(length), jHashCode(width), jHashCode(height),
                jHashCode(weight), quantity)
    }

    public func toString() -> String {
        var s: String = "ItemType(" + itemId + ", " + name + ", "
        s += jStr(length) + " x " + jStr(width) + " x " + jStr(height)
        s += ", quantity=" + String(quantity) + ")"
        return s
    }

    public static func == (a: ItemType, b: ItemType) -> Bool {
        return a.equals(b)
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(hashCode())
    }
}

// PORT: helper. Java's `Objects.equals` of two `Double` objects: both null, or the same number by
// its bits (not-a-number equals itself, 0.0 is not -0.0).
private func itemSameBoxed(_ a: Double?, _ b: Double?) -> Bool {
    guard let x = a else {
        return b == nil
    }
    guard let y = b else {
        return false
    }
    return x.bitPattern == y.bitPattern || (x.isNaN && y.isNaN)
}

// PORT: helper. Java's `Objects.equals` of two lists of texts, either of which may be null.
private func itemSameTexts(_ a: JList<String>?, _ b: JList<String>?) -> Bool {
    guard let x = a else {
        return b == nil
    }
    guard let y = b else {
        return false
    }
    return x.equals(y)
}
