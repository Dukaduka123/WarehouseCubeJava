import Foundation

// The collections of the Java program, as it uses them: lists, maps and sets are objects that are
// shared when they are handed on (a change made through one name is seen through every other),
// maps and sets keep the order in which keys were first put in. Swift's own arrays and
// dictionaries are values and keep no order, so the port does not use them for these.

/** Any list, whatever its elements: what the document helpers (`Py`, `Json`) read. */
public protocol AnyJList: AnyObject {
    var anyCount: Int { get }
    func anyGet(_ i: Int) -> Any?
    func anyItems() -> [Any?]
}

/** Any map, whatever its keys and values: what the document helpers read. */
public protocol AnyJMap: AnyObject {
    var anyCount: Int { get }
    func anyKeys() -> [AnyHashable]
    func anyHas(_ key: AnyHashable) -> Bool
    func anyGet(_ key: AnyHashable) -> Any?
}

/** An `Optional` inside an `Any`: taken out of it by `jValue`. */
protocol JOptional {
    var jFlattened: Any? { get }
}

extension Optional: JOptional {
    var jFlattened: Any? {
        switch self {
        case .none:
            return nil
        case .some(let w):
            if let o = w as? JOptional {
                return o.jFlattened
            }
            return w
        }
    }
}

/** A document value as it is: an optional that was put into an `Any` is taken out again (nil for an empty one). */
@inline(__always)
public func jValue(_ v: Any?) -> Any? {
    guard let x = v else {
        return nil
    }
    if let o = x as? JOptional {
        return o.jFlattened
    }
    return x
}

// ---------------------------------------------------------------------------------- sorting

/** Java's `List.sort`: stable. The comparator answers below zero, zero or above. */
public func jSort<T>(_ a: inout [T], _ cmp: (T, T) throws -> Int) rethrows {
    let n = a.count
    if n < 2 {
        return
    }
    if n <= 12 {
        for i in 1..<n {
            let x = a[i]
            var j = i - 1
            while j >= 0 {
                if try cmp(a[j], x) > 0 {
                    a[j + 1] = a[j]
                    j -= 1
                } else {
                    break
                }
            }
            a[j + 1] = x
        }
        return
    }
    var src = a
    var dst = a
    var width = 1
    while width < n {
        var lo = 0
        while lo < n {
            let mid = Swift.min(lo + width, n)
            let hi = Swift.min(lo + 2 * width, n)
            var i = lo
            var j = mid
            var k = lo
            while i < mid && j < hi {
                if try cmp(src[j], src[i]) < 0 {
                    dst[k] = src[j]
                    j += 1
                } else {
                    dst[k] = src[i]
                    i += 1
                }
                k += 1
            }
            while i < mid {
                dst[k] = src[i]
                i += 1
                k += 1
            }
            while j < hi {
                dst[k] = src[j]
                j += 1
                k += 1
            }
            lo += 2 * width
        }
        swap(&src, &dst)
        width *= 2
    }
    a = src
}

// ---------------------------------------------------------------------------------- lists

/**
 * Java's `ArrayList<T>`, and Java's arrays `T[]` too (`new double[n]` is
 * `JList<Double>(repeating: 0, count: n)`). An index out of range stops the program, as a
 * mistake would.
 */
public final class JList<T>: AnyJList, Sequence {
    public var a: [T]

    public init() {
        a = []
    }

    public init(_ items: [T]) {
        a = items
    }

    /** A copy of another list: `new ArrayList<>(other)`. */
    public init(_ other: JList<T>) {
        a = other.a
    }

    public init(repeating value: T, count: Int) {
        a = [T](repeating: value, count: count)
    }

    public init<S: Sequence>(from items: S) where S.Element == T {
        a = Array(items)
    }

    /** `List.of(...)`, `Arrays.asList(...)`. */
    public static func of(_ items: T...) -> JList<T> {
        return JList<T>(items)
    }

    public var count: Int {
        return a.count
    }

    /** The `length` of a Java array. */
    public var length: Int {
        return a.count
    }

    public func size() -> Int {
        return a.count
    }

    public func isEmpty() -> Bool {
        return a.isEmpty
    }

    public subscript(_ i: Int) -> T {
        get {
            return a[i]
        }
        set {
            a[i] = newValue
        }
    }

    public func get(_ i: Int) -> T {
        return a[i]
    }

    /**
     * The item at a position that comes from a document or from outside, which may be wrong: a
     * position that is not in the list is an error that can be caught, as in Java, where `get`
     * would stop the program.
     */
    public func getChecked(_ i: Int) throws -> T {
        if i < 0 || i >= a.count {
            throw IndexOutOfBoundsException("Index " + String(i) + " out of bounds for length " + String(a.count))
        }
        return a[i]
    }

    @discardableResult
    public func set(_ i: Int, _ v: T) -> T {
        let old = a[i]
        a[i] = v
        return old
    }

    @discardableResult
    public func add(_ v: T) -> Bool {
        a.append(v)
        return true
    }

    /** Java's `add(index, value)`. */
    public func insert(_ i: Int, _ v: T) {
        a.insert(v, at: i)
    }

    @discardableResult
    public func addAll(_ other: JList<T>) -> Bool {
        a.append(contentsOf: other.a)
        return !other.a.isEmpty
    }

    @discardableResult
    public func addAll(_ other: [T]) -> Bool {
        a.append(contentsOf: other)
        return !other.isEmpty
    }

    public func addAll<S: Sequence>(from other: S) where S.Element == T {
        a.append(contentsOf: other)
    }

    /** Java's `remove(int index)`. */
    @discardableResult
    public func removeAt(_ i: Int) -> T {
        return a.remove(at: i)
    }

    @discardableResult
    public func removeLast() -> T {
        return a.removeLast()
    }

    public func clear() {
        a.removeAll()
    }

    @discardableResult
    public func removeIf(_ test: (T) throws -> Bool) rethrows -> Bool {
        let before = a.count
        var kept: [T] = []
        kept.reserveCapacity(before)
        for x in a {
            if try !test(x) {
                kept.append(x)
            }
        }
        a = kept
        return kept.count != before
    }

    /** A new list of the items from `from` up to, not including, `to`. (Java's `subList` is a view: where the Java changes the list through it, change this list instead.) */
    public func subList(_ from: Int, _ to: Int) -> JList<T> {
        return JList<T>(Array(a[from..<to]))
    }

    public func copy() -> JList<T> {
        return JList<T>(a)
    }

    /** `Arrays.copyOf(array, n)` for a longer or shorter array: `fill` in the places that are new. */
    public func copyOf(_ n: Int, _ fill: T) -> JList<T> {
        var out = Array(a.prefix(n))
        while out.count < n {
            out.append(fill)
        }
        return JList<T>(out)
    }

    /** `Arrays.fill(array, value)`. */
    public func fill(_ value: T) {
        for i in 0..<a.count {
            a[i] = value
        }
    }

    public func sort(_ cmp: (T, T) throws -> Int) rethrows {
        try jSort(&a, cmp)
    }

    /** `Collections.reverse(list)`. */
    public func reverse() {
        a.reverse()
    }

    /** `Collections.swap(list, i, j)`. */
    public func swap(_ i: Int, _ j: Int) {
        a.swapAt(i, j)
    }

    public func forEach(_ body: (T) throws -> Void) rethrows {
        for x in a {
            try body(x)
        }
    }

    public func makeIterator() -> IndexingIterator<[T]> {
        return a.makeIterator()
    }

    public var anyCount: Int {
        return a.count
    }

    public func anyGet(_ i: Int) -> Any? {
        return jValue(a[i])
    }

    public func anyItems() -> [Any?] {
        return a.map { jValue($0) }
    }
}

extension JList where T: Equatable {
    public func contains(_ v: T) -> Bool {
        return a.contains(v)
    }

    public func indexOf(_ v: T) -> Int {
        return a.firstIndex(of: v) ?? -1
    }

    public func lastIndexOf(_ v: T) -> Int {
        return a.lastIndex(of: v) ?? -1
    }

    /** Java's `remove(Object)`: the first one that is equal. */
    @discardableResult
    public func removeValue(_ v: T) -> Bool {
        if let at = a.firstIndex(of: v) {
            a.remove(at: at)
            return true
        }
        return false
    }

    public func equals(_ other: JList<T>?) -> Bool {
        guard let o = other else {
            return false
        }
        return a == o.a
    }
}

extension JList where T: Comparable {
    /** `Collections.sort(list)`, `Arrays.sort(array)`: stable, in the natural order. */
    public func sort() {
        jSort(&a) { x, y in x < y ? -1 : (y < x ? 1 : 0) }
    }
}

extension JList where T == Any? {
    /** Java's `contains` on a list of document values: by `jEquals`. */
    public func contains(_ v: Any?) -> Bool {
        return indexOf(v) >= 0
    }

    public func indexOf(_ v: Any?) -> Int {
        for i in 0..<a.count {
            if jEquals(a[i], v) {
                return i
            }
        }
        return -1
    }

    @discardableResult
    public func removeValue(_ v: Any?) -> Bool {
        let at = indexOf(v)
        if at >= 0 {
            a.remove(at: at)
            return true
        }
        return false
    }
}

// ---------------------------------------------------------------------------------- ordered storage

/** Keys with their values in the order in which the keys were first put in. */
struct JOrdered<K: Hashable, V> {
    private var slots: [(key: K, value: V)?] = []
    private var index: [K: Int] = [:]

    var count: Int {
        return index.count
    }

    func has(_ k: K) -> Bool {
        return index[k] != nil
    }

    func value(_ k: K) -> V? {
        guard let at = index[k], let slot = slots[at] else {
            return nil
        }
        return slot.value
    }

    /** Puts a value; answers the one that was there. */
    mutating func put(_ k: K, _ v: V) -> V? {
        if let at = index[k] {
            let old = slots[at]?.value
            slots[at] = (key: k, value: v)
            return old
        }
        index[k] = slots.count
        slots.append((key: k, value: v))
        return nil
    }

    mutating func remove(_ k: K) -> V? {
        guard let at = index.removeValue(forKey: k) else {
            return nil
        }
        let old = slots[at]?.value
        slots[at] = nil
        if slots.count > 32 && index.count * 2 < slots.count {
            compact()
        }
        return old
    }

    private mutating func compact() {
        var kept: [(key: K, value: V)?] = []
        kept.reserveCapacity(index.count)
        for slot in slots {
            if let s = slot {
                index[s.key] = kept.count
                kept.append(s)
            }
        }
        slots = kept
    }

    mutating func clear() {
        slots.removeAll()
        index.removeAll()
    }

    var keys: [K] {
        var out: [K] = []
        out.reserveCapacity(index.count)
        for slot in slots {
            if let s = slot {
                out.append(s.key)
            }
        }
        return out
    }

    var values: [V] {
        var out: [V] = []
        out.reserveCapacity(index.count)
        for slot in slots {
            if let s = slot {
                out.append(s.value)
            }
        }
        return out
    }

    var entries: [(key: K, value: V)] {
        var out: [(key: K, value: V)] = []
        out.reserveCapacity(index.count)
        for slot in slots {
            if let s = slot {
                out.append(s)
            }
        }
        return out
    }
}

// ---------------------------------------------------------------------------------- maps

/**
 * Java's `LinkedHashMap<K, V>` (and `HashMap`: the order of the first putting-in is kept, which
 * is the order the reference results were made with). For `Map<String, Object>`, a document,
 * use `PyDict`.
 */
public final class JMap<K: Hashable, V>: AnyJMap, Sequence {
    var store = JOrdered<K, V>()

    public init() {
    }

    /** A copy of another map. */
    public init(_ other: JMap<K, V>) {
        store = other.store
    }

    public func size() -> Int {
        return store.count
    }

    public var count: Int {
        return store.count
    }

    public func isEmpty() -> Bool {
        return store.count == 0
    }

    /** The value of a key; nil when there is none. */
    public func get(_ k: K) -> V? {
        return store.value(k)
    }

    public subscript(_ k: K) -> V? {
        get {
            return store.value(k)
        }
        set {
            if let v = newValue {
                _ = store.put(k, v)
            } else {
                _ = store.remove(k)
            }
        }
    }

    public func getOrDefault(_ k: K, _ otherwise: V) -> V {
        return store.value(k) ?? otherwise
    }

    public func containsKey(_ k: K) -> Bool {
        return store.has(k)
    }

    @discardableResult
    public func put(_ k: K, _ v: V) -> V? {
        return store.put(k, v)
    }

    @discardableResult
    public func putIfAbsent(_ k: K, _ v: V) -> V? {
        if let old = store.value(k) {
            return old
        }
        _ = store.put(k, v)
        return nil
    }

    public func computeIfAbsent(_ k: K, _ make: (K) throws -> V) rethrows -> V {
        if let old = store.value(k) {
            return old
        }
        let v = try make(k)
        _ = store.put(k, v)
        return v
    }

    /** Java's `merge(key, value, function)`: the value when there is none yet, otherwise what the function makes of the old and the new one. */
    @discardableResult
    public func merge(_ k: K, _ v: V, _ combine: (V, V) throws -> V) rethrows -> V {
        if let old = store.value(k) {
            let made = try combine(old, v)
            _ = store.put(k, made)
            return made
        }
        _ = store.put(k, v)
        return v
    }

    @discardableResult
    public func remove(_ k: K) -> V? {
        return store.remove(k)
    }

    public func putAll(_ other: JMap<K, V>) {
        for e in other.store.entries {
            _ = store.put(e.key, e.value)
        }
    }

    public func clear() {
        store.clear()
    }

    /** The keys in their order, as they are now. */
    public func keySet() -> [K] {
        return store.keys
    }

    public func values() -> [V] {
        return store.values
    }

    public func entrySet() -> [(key: K, value: V)] {
        return store.entries
    }

    public func copy() -> JMap<K, V> {
        return JMap<K, V>(self)
    }

    public func forEach(_ body: (K, V) throws -> Void) rethrows {
        for e in store.entries {
            try body(e.key, e.value)
        }
    }

    public func makeIterator() -> IndexingIterator<[(key: K, value: V)]> {
        return store.entries.makeIterator()
    }

    public var anyCount: Int {
        return store.count
    }

    public func anyKeys() -> [AnyHashable] {
        return store.keys.map { AnyHashable($0) }
    }

    public func anyHas(_ key: AnyHashable) -> Bool {
        guard let k = key.base as? K else {
            return false
        }
        return store.has(k)
    }

    public func anyGet(_ key: AnyHashable) -> Any? {
        guard let k = key.base as? K else {
            return nil
        }
        return jValue(store.value(k))
    }
}

/**
 * A document: Java's `Map<String, Object>`, the shape of a project file. A value is nil (null),
 * a `Bool`, an `Int` (a whole number), a `Double`, a `String`, a list or another document.
 */
public final class PyDict: AnyJMap, Sequence {
    var store = JOrdered<String, Any?>()

    public init() {
    }

    /** A copy of another document (its values are shared, not copied). */
    public init(_ other: PyDict) {
        store = other.store
    }

    public func size() -> Int {
        return store.count
    }

    public var count: Int {
        return store.count
    }

    public func isEmpty() -> Bool {
        return store.count == 0
    }

    /** The value of a key; nil when there is none, or when it is null. */
    public func get(_ k: String) -> Any? {
        guard let v = store.value(k) else {
            return nil
        }
        return v
    }

    public subscript(_ k: String) -> Any? {
        get {
            return get(k)
        }
        set {
            _ = store.put(k, jValue(newValue))
        }
    }

    public func getOrDefault(_ k: String, _ otherwise: Any?) -> Any? {
        guard let v = store.value(k) else {
            return otherwise
        }
        return v
    }

    public func containsKey(_ k: String) -> Bool {
        return store.has(k)
    }

    @discardableResult
    public func put(_ k: String, _ v: Any?) -> Any? {
        guard let old = store.put(k, jValue(v)) else {
            return nil
        }
        return old
    }

    /** Java's `putIfAbsent`: puts when there is no value or it is null; answers the value that was there. */
    @discardableResult
    public func putIfAbsent(_ k: String, _ v: Any?) -> Any? {
        if let old = get(k) {
            return old
        }
        _ = store.put(k, jValue(v))
        return nil
    }

    public func computeIfAbsent(_ k: String, _ make: (String) throws -> Any?) rethrows -> Any? {
        if let old = get(k) {
            return old
        }
        let v = jValue(try make(k))
        if v != nil {
            _ = store.put(k, v)
        }
        return v
    }

    @discardableResult
    public func remove(_ k: String) -> Any? {
        guard let old = store.remove(k) else {
            return nil
        }
        return old
    }

    public func putAll(_ other: PyDict) {
        for e in other.store.entries {
            _ = store.put(e.key, e.value)
        }
    }

    public func clear() {
        store.clear()
    }

    public func keySet() -> [String] {
        return store.keys
    }

    public func values() -> [Any?] {
        return store.values
    }

    public func entrySet() -> [(key: String, value: Any?)] {
        return store.entries
    }

    public func copy() -> PyDict {
        return PyDict(self)
    }

    public func forEach(_ body: (String, Any?) throws -> Void) rethrows {
        for e in store.entries {
            try body(e.key, e.value)
        }
    }

    public func makeIterator() -> IndexingIterator<[(key: String, value: Any?)]> {
        return store.entries.makeIterator()
    }

    public var anyCount: Int {
        return store.count
    }

    public func anyKeys() -> [AnyHashable] {
        return store.keys.map { AnyHashable($0) }
    }

    public func anyHas(_ key: AnyHashable) -> Bool {
        guard let k = key.base as? String else {
            return false
        }
        return store.has(k)
    }

    public func anyGet(_ key: AnyHashable) -> Any? {
        guard let k = key.base as? String else {
            return nil
        }
        return get(k)
    }
}

/** A list of document values: Java's `List<Object>`. */
public typealias PyList = JList<Any?>

// ---------------------------------------------------------------------------------- sets

/** Java's `LinkedHashSet<T>` (and `HashSet`): the order of the first adding is kept. */
public final class JSet<T: Hashable>: Sequence {
    var store = JOrdered<T, Bool>()

    public init() {
    }

    public init(_ items: [T]) {
        for x in items {
            _ = store.put(x, true)
        }
    }

    public init(_ other: JSet<T>) {
        store = other.store
    }

    public init(_ other: JList<T>) {
        for x in other.a {
            _ = store.put(x, true)
        }
    }

    public static func of(_ items: T...) -> JSet<T> {
        return JSet<T>(items)
    }

    public func size() -> Int {
        return store.count
    }

    public var count: Int {
        return store.count
    }

    public func isEmpty() -> Bool {
        return store.count == 0
    }

    public func contains(_ v: T) -> Bool {
        return store.has(v)
    }

    /** True when it was not in the set yet. */
    @discardableResult
    public func add(_ v: T) -> Bool {
        if store.has(v) {
            return false
        }
        _ = store.put(v, true)
        return true
    }

    @discardableResult
    public func remove(_ v: T) -> Bool {
        return store.remove(v) != nil
    }

    @discardableResult
    public func addAll(_ other: JSet<T>) -> Bool {
        var changed = false
        for x in other.store.keys {
            if add(x) {
                changed = true
            }
        }
        return changed
    }

    @discardableResult
    public func addAll(_ other: JList<T>) -> Bool {
        return addAll(other.a)
    }

    @discardableResult
    public func addAll(_ other: [T]) -> Bool {
        var changed = false
        for x in other {
            if add(x) {
                changed = true
            }
        }
        return changed
    }

    @discardableResult
    public func removeAll(_ other: JSet<T>) -> Bool {
        var changed = false
        for x in other.store.keys {
            if remove(x) {
                changed = true
            }
        }
        return changed
    }

    @discardableResult
    public func retainAll(_ other: JSet<T>) -> Bool {
        var changed = false
        for x in store.keys where !other.contains(x) {
            _ = store.remove(x)
            changed = true
        }
        return changed
    }

    public func containsAll(_ other: JSet<T>) -> Bool {
        for x in other.store.keys where !store.has(x) {
            return false
        }
        return true
    }

    public func clear() {
        store.clear()
    }

    /** The members in their order, as they are now. */
    public func items() -> [T] {
        return store.keys
    }

    public func toList() -> JList<T> {
        return JList<T>(store.keys)
    }

    public func copy() -> JSet<T> {
        return JSet<T>(self)
    }

    public func equals(_ other: JSet<T>?) -> Bool {
        guard let o = other else {
            return false
        }
        return count == o.count && containsAll(o)
    }

    public func makeIterator() -> IndexingIterator<[T]> {
        return store.keys.makeIterator()
    }
}

// ---------------------------------------------------------------------------------- sorted maps and sets

/** Java's `TreeMap<K, V>`: the keys in the order of a comparator (their natural order when there is none). */
public final class JTreeMap<K: Hashable, V>: Sequence {
    private var keys: [K] = []
    private var dict: [K: V] = [:]
    private let cmp: (K, K) -> Int

    public init(_ cmp: @escaping (K, K) -> Int) {
        self.cmp = cmp
    }

    /** The place of a key among the sorted keys, or where it would go. */
    private func place(_ k: K) -> Int {
        var lo = 0
        var hi = keys.count
        while lo < hi {
            let mid = (lo + hi) / 2
            if cmp(keys[mid], k) < 0 {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }

    public func size() -> Int {
        return keys.count
    }

    public func isEmpty() -> Bool {
        return keys.isEmpty
    }

    public func get(_ k: K) -> V? {
        return dict[k]
    }

    public func getOrDefault(_ k: K, _ otherwise: V) -> V {
        return dict[k] ?? otherwise
    }

    public func containsKey(_ k: K) -> Bool {
        return dict[k] != nil
    }

    @discardableResult
    public func put(_ k: K, _ v: V) -> V? {
        let old = dict[k]
        if old == nil {
            keys.insert(k, at: place(k))
        }
        dict[k] = v
        return old
    }

    public func computeIfAbsent(_ k: K, _ make: (K) throws -> V) rethrows -> V {
        if let old = dict[k] {
            return old
        }
        let v = try make(k)
        put(k, v)
        return v
    }

    @discardableResult
    public func merge(_ k: K, _ v: V, _ combine: (V, V) throws -> V) rethrows -> V {
        if let old = dict[k] {
            let made = try combine(old, v)
            dict[k] = made
            return made
        }
        put(k, v)
        return v
    }

    @discardableResult
    public func remove(_ k: K) -> V? {
        guard let old = dict.removeValue(forKey: k) else {
            return nil
        }
        let at = place(k)
        if at < keys.count {
            keys.remove(at: at)
        }
        return old
    }

    public func clear() {
        keys.removeAll()
        dict.removeAll()
    }

    public func firstKey() -> K? {
        return keys.first
    }

    public func lastKey() -> K? {
        return keys.last
    }

    /** The greatest key not above `k`; nil when there is none. */
    public func floorKey(_ k: K) -> K? {
        let at = place(k)
        if at < keys.count && cmp(keys[at], k) == 0 {
            return keys[at]
        }
        return at > 0 ? keys[at - 1] : nil
    }

    /** The least key not below `k`; nil when there is none. */
    public func ceilingKey(_ k: K) -> K? {
        let at = place(k)
        return at < keys.count ? keys[at] : nil
    }

    public func keySet() -> [K] {
        return keys
    }

    public func values() -> [V] {
        return keys.map { dict[$0]! }
    }

    public func entrySet() -> [(key: K, value: V)] {
        return keys.map { (key: $0, value: dict[$0]!) }
    }

    public func makeIterator() -> IndexingIterator<[(key: K, value: V)]> {
        return entrySet().makeIterator()
    }
}

extension JTreeMap where K: Comparable {
    public convenience init() {
        self.init { x, y in x < y ? -1 : (y < x ? 1 : 0) }
    }
}

/** Java's `TreeSet<T>`. */
public final class JTreeSet<T: Hashable>: Sequence {
    private let map: JTreeMap<T, Bool>

    public init(_ cmp: @escaping (T, T) -> Int) {
        map = JTreeMap<T, Bool>(cmp)
    }

    public func size() -> Int {
        return map.size()
    }

    public func isEmpty() -> Bool {
        return map.isEmpty()
    }

    public func contains(_ v: T) -> Bool {
        return map.containsKey(v)
    }

    @discardableResult
    public func add(_ v: T) -> Bool {
        return map.put(v, true) == nil
    }

    @discardableResult
    public func remove(_ v: T) -> Bool {
        return map.remove(v) != nil
    }

    public func addAll(_ other: [T]) {
        for x in other {
            add(x)
        }
    }

    public func first() -> T? {
        return map.firstKey()
    }

    public func last() -> T? {
        return map.lastKey()
    }

    public func floor(_ v: T) -> T? {
        return map.floorKey(v)
    }

    public func ceiling(_ v: T) -> T? {
        return map.ceilingKey(v)
    }

    public func clear() {
        map.clear()
    }

    public func items() -> [T] {
        return map.keySet()
    }

    public func makeIterator() -> IndexingIterator<[T]> {
        return map.keySet().makeIterator()
    }
}

extension JTreeSet where T: Comparable {
    public convenience init() {
        self.init { x, y in x < y ? -1 : (y < x ? 1 : 0) }
    }
}
