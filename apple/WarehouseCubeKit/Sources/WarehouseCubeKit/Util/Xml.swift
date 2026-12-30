import Foundation

// Reading XML: what the Java program takes from the parser of its library (Xerces), with the same
// messages where the input is not well-formed. It does not validate, and never loads anything
// from outside the text. The parser works on bytes in UTF-8; other encodings are converted first.

/** The input is not well-formed XML. A handler may throw one of its own kind to end the reading early, as the Java program does. */
open class SAXException: JException {
}

public struct XmlAttribute {
    /** The namespace, empty when there is none. */
    public let uri: String
    public let localName: String
    /** The name as it is written, with its prefix. */
    public let qName: String
    public let value: String

    public init(_ uri: String, _ localName: String, _ qName: String, _ value: String) {
        self.uri = uri
        self.localName = localName
        self.qName = qName
        self.value = value
    }
}

/** Java's `DefaultHandler`: told of the parts of a text in their order. Whatever a method throws ends the reading and reaches the caller of `parse`. */
open class XmlHandler {
    public init() {
    }

    /** The start of an element. The declarations of namespaces (`xmlns`) are not among the attributes, as in Java. */
    open func startElement(_ uri: String, _ localName: String, _ qName: String, _ attributes: [XmlAttribute]) throws {
    }

    open func endElement(_ uri: String, _ localName: String, _ qName: String) throws {
    }

    /** Text; one run of text may come in several pieces. */
    open func characters(_ text: String) throws {
    }
}

/** Text inside an element, and before which of its child elements it stands. */
struct XmlText {
    let before: Int
    var text: String

    init(_ before: Int, _ text: String) {
        self.before = before
        self.text = text
    }
}

/** An element of a document that was read as a whole. */
public final class XmlElement {
    public let uri: String
    public let localName: String
    public let qName: String
    /** All attributes in their order, the declarations of namespaces too. */
    public let attributes: [XmlAttribute]
    /** The elements directly below. */
    public var children: [XmlElement] = []
    public weak var parent: XmlElement?
    var texts: [XmlText] = []

    public init(_ uri: String, _ localName: String, _ qName: String, _ attributes: [XmlAttribute]) {
        self.uri = uri
        self.localName = localName
        self.qName = qName
        self.attributes = attributes
    }

    deinit {
        // taken apart in a loop: elements nested very deep would otherwise use up the stack
        var rest = self.children
        self.children = []
        while !rest.isEmpty {
            var next = rest.removeLast()
            if isKnownUniquelyReferenced(&next) {
                rest.append(contentsOf: next.children)
                next.children = []
            }
        }
    }

    /** The value of an attribute by its name as written; nil when there is none. */
    public func attribute(_ qName: String) -> String? {
        for a in self.attributes where a.qName == qName {
            return a.value
        }
        return nil
    }

    public func attributeNS(_ uri: String, _ localName: String) -> String? {
        for a in self.attributes where a.localName == localName && a.uri == uri {
            return a.value
        }
        return nil
    }

    func addText(_ text: String) {
        let last = self.texts.count - 1
        if last >= 0 && self.texts[last].before == self.children.count {
            self.texts[last].text += text
        } else {
            self.texts.append(XmlText(self.children.count, text))
        }
    }

    /** All text below, in the order of the document: Java's `getTextContent()`. */
    public func text() -> String {
        var out = ""
        // the elements on the way down, and how many children and texts of each are done
        var way: [XmlElement] = [self]
        var childrenDone: [Int] = [0]
        var textsDone: [Int] = [0]
        while !way.isEmpty {
            let at = way.count - 1
            let e = way[at]
            let child = childrenDone[at]
            let t = textsDone[at]
            if t < e.texts.count && (e.texts[t].before <= child || child >= e.children.count) {
                out += e.texts[t].text
                textsDone[at] = t + 1
            } else if child < e.children.count {
                childrenDone[at] = child + 1
                way.append(e.children[child])
                childrenDone.append(0)
                textsDone.append(0)
            } else {
                way.removeLast()
                childrenDone.removeLast()
                textsDone.removeLast()
            }
        }
        return out
    }
}

/** Puts the elements together for `JXml.dom`. */
private final class XmlTreeBuilder: XmlHandler {
    var root: XmlElement?
    var open: [XmlElement] = []

    override func startElement(_ uri: String, _ localName: String, _ qName: String, _ attributes: [XmlAttribute]) throws {
        let e = XmlElement(uri, localName, qName, attributes)
        if let above = self.open.last {
            e.parent = above
            above.children.append(e)
        } else {
            self.root = e
        }
        self.open.append(e)
    }

    override func endElement(_ uri: String, _ localName: String, _ qName: String) throws {
        self.open.removeLast()
    }

    override func characters(_ text: String) throws {
        if let above = self.open.last {
            above.addText(text)
        }
    }
}

public enum JXml {
    /** Reads a text and tells the handler of its parts; a `SAXException` when it is not well-formed. */
    public static func parse(_ data: [UInt8], _ handler: XmlHandler) throws {
        var scanner = XmlScanner(data, handler, false)
        try scanner.run()
    }

    /** The root element of a text with everything below it. */
    public static func dom(_ data: [UInt8]) throws -> XmlElement {
        let builder = XmlTreeBuilder()
        var scanner = XmlScanner(data, builder, true)
        try scanner.run()
        guard let root = builder.root else {
            throw SAXException("Premature end of file.")
        }
        return root
    }

    /**
     * A text as it is written in XML, between tags or as the value of an attribute in either kind of
     * quotes. A character that XML cannot hold becomes a question mark, as in the Excel files of Java.
     */
    public static func escape(_ text: String) -> String {
        var out: [UInt8] = []
        out.reserveCapacity(text.utf8.count + 16)
        for scalar in text.unicodeScalars {
            let c = Int(scalar.value)
            if c == 38 {
                out.append(contentsOf: "&amp;".utf8)
            } else if c == 60 {
                out.append(contentsOf: "&lt;".utf8)
            } else if c == 62 {
                out.append(contentsOf: "&gt;".utf8)
            } else if c == 34 {
                out.append(contentsOf: "&quot;".utf8)
            } else if c == 39 {
                out.append(contentsOf: "&#39;".utf8)
            } else if c == 9 || c == 10 || c == 13 {
                // as they are they would become spaces in an attribute, or a line end of another kind
                out.append(contentsOf: ("&#" + String(c) + ";").utf8)
            } else if c < 32 || c == 0xFFFE || c == 0xFFFF {
                out.append(63)
            } else {
                XmlScanner.append(&out, c)
            }
        }
        return String(decoding: out, as: UTF8.self)
    }
}

/** A name that occurs in the text, kept once. */
private final class XmlName {
    /** Where its bytes stand among those of all names. */
    let start: Int
    let length: Int
    let text: String
    let prefix: String
    let local: String
    /** The number of the prefix; 0 for none. */
    let prefixId: Int
    /** Declares a namespace: the number of the prefix it declares (0 for `xmlns` itself); -1 for other names. */
    let declares: Int

    init(_ start: Int, _ length: Int, _ text: String, _ prefix: String, _ local: String, _ prefixId: Int, _ declares: Int) {
        self.start = start
        self.length = length
        self.text = text
        self.prefix = prefix
        self.local = local
        self.prefixId = prefixId
        self.declares = declares
    }
}

private final class XmlEntity {
    let name: String
    /** The replacement text; nil for an entity outside this text, which is never loaded. */
    let value: [UInt8]?
    let unparsed: Bool
    /** It is being read just now. */
    var active: Bool = false

    init(_ name: String, _ value: [UInt8]?, _ unparsed: Bool) {
        self.name = name
        self.value = value
        self.unparsed = unparsed
    }
}

/** A text that is set aside while an entity inside it is read. */
private struct XmlSource {
    let bytes: [UInt8]
    let at: Int
    /** The entity that is read in its place. */
    let entity: XmlEntity

    init(_ bytes: [UInt8], _ at: Int, _ entity: XmlEntity) {
        self.bytes = bytes
        self.at = at
        self.entity = entity
    }
}

/** An element that is not closed yet. */
private struct XmlOpen {
    let name: Int
    let uri: String
    /** How many namespace declarations were in force before it. */
    let bindings: Int
    /** How many texts were set aside where it started: it must end in the same one. */
    let sources: Int

    init(_ name: Int, _ uri: String, _ bindings: Int, _ sources: Int) {
        self.name = name
        self.uri = uri
        self.bindings = bindings
        self.sources = sources
    }
}

/** What a namespace declaration has replaced. */
private struct XmlBinding {
    let prefixId: Int
    let before: String?

    init(_ prefixId: Int, _ before: String?) {
        self.prefixId = prefixId
        self.before = before
    }
}

/** An attribute that the document type declares for an element. */
private struct XmlDeclared {
    let name: Int
    /** Of a kind other than CDATA: spaces at its ends and repeated ones do not count. */
    let tokens: Bool
    /** The value when it is not written; nil when it has none. */
    let value: String?

    init(_ name: Int, _ tokens: Bool, _ value: String?) {
        self.name = name
        self.tokens = tokens
        self.value = value
    }
}

private struct XmlScanner {
    /** The text being read: the document, or an entity in it. */
    var b: [UInt8]
    var end: Int
    var p: Int = 0
    /** The texts set aside, the document first. */
    var sources: [XmlSource] = []
    let handler: XmlHandler
    /** Whether the handler is given the declarations of namespaces as attributes. */
    let withDeclarations: Bool
    /** What each byte may be: 1 starts a name, 2 is part of one, 4 plain in text, 8 plain in the value of an attribute. */
    let kind: [UInt8]

    var names: [XmlName] = []
    /** The bytes of all names, one after the other. */
    var nameBytes: [UInt8] = []
    /** A hash table of the names: the number of a name plus one, 0 for a free place. */
    var nameSlots: [Int] = [Int](repeating: 0, count: 256)
    /** For each name the last tag that had it as an attribute. */
    var lastSeen: [Int] = []
    var tags: Int = 0
    var prefixIds: [String: Int] = ["": 0, "xml": 1, "xmlns": 2]
    /** The namespace of each prefix by its number; nil while it has none. */
    var bound: [String?] = ["", XmlScanner.XML_NS, XmlScanner.XMLNS_NS]
    var bindings: [XmlBinding] = []
    var open: [XmlOpen] = []

    var version11: Bool = false
    var standalone: Bool = false
    /** The document type names a file with more declarations: an entity that is not known may be declared there. */
    var external: Bool = false
    var entities: [String: XmlEntity] = [:]
    var parameters: [String: XmlEntity] = [:]
    var declared: [Int: [XmlDeclared]] = [:]
    var expansions: Int = 0
    var expandedSize: Int = 0
    /** Where the reference read last ends. */
    var referenceEnd: Int = 0

    static let XML_NS: String = "http://www.w3.org/XML/1998/namespace"
    static let XMLNS_NS: String = "http://www.w3.org/2000/xmlns/"

    /** The limits of the Java library against texts that are made to use up the memory. */
    static let MAX_EXPANSIONS: Int = 64000
    static let MAX_EXPANDED: Int = 50000000
    static let MAX_ATTRIBUTES: Int = 10000
    static let MAX_NAME: Int = 1000

    static let CUT_SHORT: String = "XML document structures must start and end within the same entity."
    static let PREMATURE: String = "Premature end of file."
    static let BEFORE_ROOT: String = "The markup in the document preceding the root element must be well-formed."
    static let BAD_DTD: String = "The markup declarations contained or pointed to by the document type declaration must be well-formed."
    static let XML_BINDING: String = "The prefix \"xml\" cannot be bound to any namespace other than its usual namespace; neither can the namespace for \"xml\" be bound to any prefix other than \"xml\"."
    static let XMLNS_BINDING: String = "The prefix \"xmlns\" cannot be bound to any namespace explicitly; neither can the namespace for \"xmlns\" be bound to any prefix explicitly."

    static let COMMENT: [UInt8] = [UInt8]("<!--".utf8)
    static let CDATA: [UInt8] = [UInt8]("<![CDATA[".utf8)
    static let DOCTYPE: [UInt8] = [UInt8]("<!DOCTYPE".utf8)
    static let DECLARATION: [UInt8] = [UInt8]("<?xml".utf8)
    static let ENTITY: [UInt8] = [UInt8]("<!ENTITY".utf8)
    static let ATTLIST: [UInt8] = [UInt8]("<!ATTLIST".utf8)
    static let ELEMENT: [UInt8] = [UInt8]("<!ELEMENT".utf8)
    static let NOTATION: [UInt8] = [UInt8]("<!NOTATION".utf8)
    static let PUBLIC: [UInt8] = [UInt8]("PUBLIC".utf8)
    static let SYSTEM: [UInt8] = [UInt8]("SYSTEM".utf8)
    static let NDATA: [UInt8] = [UInt8]("NDATA".utf8)

    static let KIND: [UInt8] = XmlScanner.makeKind()

    static func makeKind() -> [UInt8] {
        var out = [UInt8](repeating: 0, count: 256)
        for c in 0..<128 {
            var k = 0
            let letter = (c >= 65 && c <= 90) || (c >= 97 && c <= 122) || c == 95 || c == 58
            if letter {
                k += 3
            } else if (c >= 48 && c <= 57) || c == 45 || c == 46 {
                k += 2
            }
            // not < & ] in text, not < & and the quotes in values
            if (c >= 32 && c != 60 && c != 38 && c != 93) || c == 9 || c == 10 {
                k += 4
            }
            if c >= 32 && c != 60 && c != 38 && c != 34 && c != 39 {
                k += 8
            }
            out[c] = UInt8(k)
        }
        return out
    }

    init(_ data: [UInt8], _ handler: XmlHandler, _ withDeclarations: Bool) {
        self.b = data
        self.end = data.count
        self.handler = handler
        self.withDeclarations = withDeclarations
        self.kind = XmlScanner.KIND
    }

    // ------------------------------------------------------------------ bytes and characters

    /** The byte at a place; -1 after the end. */
    func at(_ i: Int) -> Int {
        return i >= 0 && i < self.end ? Int(self.b[i]) : -1
    }

    func looking(_ i: Int, _ what: [UInt8]) -> Bool {
        if what.count > self.end - i {
            return false
        }
        for k in 0..<what.count {
            if self.b[i + k] != what[k] {
                return false
            }
        }
        return true
    }

    /** The bytes from one place to another as text; they have been checked. */
    func slice(_ from: Int, _ to: Int) -> String {
        return String(decoding: self.b[from..<to], as: UTF8.self)
    }

    /** Skips white space; whether there was any. */
    @discardableResult
    mutating func space() -> Bool {
        let start = self.p
        while self.p < self.end {
            let c = self.b[self.p]
            if c != 32 && c != 10 && c != 13 && c != 9 {
                break
            }
            self.p += 1
        }
        return self.p > start
    }

    /** The character at a place, whose first byte is above 127: 8 times its number plus how many bytes it has. */
    func wide(_ i: Int) throws -> Int {
        let c = self.at(i)
        var n = 0
        var code = 0
        if c >= 0xC2 && c <= 0xDF {
            n = 2
            code = c & 31
        } else if c >= 0xE0 && c <= 0xEF {
            n = 3
            code = c & 15
        } else if c >= 0xF0 && c <= 0xF7 {
            n = 4
            code = c & 7
        } else {
            throw SAXException("Invalid byte 1 of 1-byte UTF-8 sequence.")
        }
        for k in 1..<n {
            let d = self.at(i + k)
            var good = d >= 0x80 && d <= 0xBF
            if k == 1 {
                // longer than needed, or half of a pair of UTF-16
                if (c == 0xE0 && d < 0xA0) || (c == 0xED && d > 0x9F) {
                    good = false
                }
                if c == 0xF0 && d < 0x90 {
                    good = false
                }
            }
            if !good {
                throw XmlScanner.bad("Invalid byte ", String(k + 1), " of ", String(n), "-byte UTF-8 sequence.")
            }
            code = code * 64 + (d & 63)
        }
        if code > 0x10FFFF {
            throw XmlScanner.bad("High surrogate bits in UTF-8 sequence must not exceed 0x10 but found 0x", jHex(code >> 16), ".")
        }
        return code * 8 + n
    }

    /** The exception with a message in pieces. */
    static func bad(_ parts: String...) -> SAXException {
        return SAXException(parts.joined())
    }

    /** The exception for a byte that is not what it should be: the text is cut short when it is -1, otherwise the message. */
    static func cut(_ byte: Int, _ parts: String...) -> SAXException {
        return SAXException(byte < 0 ? XmlScanner.CUT_SHORT : parts.joined())
    }

    /** The same in the document type, where the message for a text that is cut short is another. */
    static func premature(_ byte: Int, _ parts: String...) -> SAXException {
        return SAXException(byte < 0 ? XmlScanner.PREMATURE : parts.joined())
    }

    static func badCharacter(_ code: Int, _ place: String) -> SAXException {
        return XmlScanner.bad("An invalid XML character (Unicode: 0x", jHex(code), ") was found in the ", place, ".")
    }

    /** Checks that a character is one that XML allows; how many bytes it has. */
    func character(_ i: Int, _ place: String) throws -> Int {
        let c = self.at(i)
        if c < 128 {
            if c >= 32 || c == 9 || c == 10 || c == 13 {
                return 1
            }
            throw XmlScanner.badCharacter(Swift.max(c, 0), place)
        }
        let w = try self.wide(i)
        let code = w >> 3
        if code == 0xFFFE || code == 0xFFFF {
            throw XmlScanner.badCharacter(code, place)
        }
        return w & 7
    }

    /** Appends a character in UTF-8. */
    static func append(_ out: inout [UInt8], _ code: Int) {
        if code < 0x80 {
            out.append(UInt8(code))
        } else if code < 0x800 {
            out.append(UInt8(0xC0 + (code >> 6)))
            out.append(UInt8(0x80 + (code & 63)))
        } else if code < 0x10000 {
            out.append(UInt8(0xE0 + (code >> 12)))
            out.append(UInt8(0x80 + ((code >> 6) & 63)))
            out.append(UInt8(0x80 + (code & 63)))
        } else {
            out.append(UInt8(0xF0 + ((code >> 18) & 7)))
            out.append(UInt8(0x80 + ((code >> 12) & 63)))
            out.append(UInt8(0x80 + ((code >> 6) & 63)))
            out.append(UInt8(0x80 + (code & 63)))
        }
    }

    // ------------------------------------------------------------------ names

    static func inRanges(_ ranges: [UInt16], _ code: Int) -> Bool {
        var lo = 0
        var hi = ranges.count / 2
        while lo < hi {
            let mid = (lo + hi) / 2
            if code > Int(ranges[mid * 2 + 1]) {
                lo = mid + 1
            } else if code < Int(ranges[mid * 2]) {
                hi = mid
            } else {
                return true
            }
        }
        return false
    }

    /** How many bytes the character at a place has when it may be in a name (at its start, for `first`); otherwise 0. */
    func nameCharacter(_ i: Int, _ first: Bool) throws -> Int {
        let c = self.at(i)
        if c < 0 {
            return 0
        }
        if c < 128 {
            return (self.kind[c] & (first ? 1 : 2)) != 0 ? 1 : 0
        }
        let w = try self.wide(i)
        let code = w >> 3
        if XmlScanner.inRanges(XmlScanner.NAME_START, code) || (!first && XmlScanner.inRanges(XmlScanner.NAME_MORE, code)) {
            return w & 7
        }
        return 0
    }

    /** The end of the name that starts at a place; the place itself when none does. */
    func nameEnd(_ from: Int) throws -> Int {
        var i = from
        var n = try self.nameCharacter(i, true)
        while n > 0 {
            i += n
            n = try self.nameCharacter(i, false)
        }
        return i
    }

    /** Reads a name without regard to prefixes; empty when there is none. */
    mutating func plainName() throws -> String {
        let start = self.p
        self.p = try self.nameEnd(start)
        return self.slice(start, self.p)
    }

    /** Reads the name of an element or attribute: its number, or -1 when there is none. */
    mutating func name() throws -> Int {
        let start = self.p
        var i = start
        var colon = -1
        if try self.nameCharacter(i, true) == 0 {
            return -1
        }
        // a colon at the very start is taken as part of the name, a second one ends it, as in Java
        var hash: UInt32 = 0
        let b = self.b
        let kind = self.kind
        let end = self.end
        var scanning = true
        while scanning {
            while i < end && (kind[Int(b[i])] & 2) != 0 {
                if b[i] == 58 && i > start {
                    if colon >= 0 {
                        break
                    }
                    colon = i
                }
                hash = XmlScanner.mix(hash, b[i])
                i += 1
            }
            scanning = false
            if i < end && b[i] >= 128 {
                let n = try self.nameCharacter(i, i == start)
                for k in 0..<n {
                    hash = XmlScanner.mix(hash, b[i + k])
                }
                i += n
                scanning = n > 0
            }
        }
        self.p = i
        return try self.numberOf(start, i, colon, hash)
    }

    static func mix(_ hash: UInt32, _ c: UInt8) -> UInt32 {
        return (hash ^ UInt32(c)) &* 16777619
    }

    /** The number of the name that stands between two places; it is entered when it is new. */
    mutating func numberOf(_ start: Int, _ stop: Int, _ colon: Int, _ hash: UInt32) throws -> Int {
        let length = stop - start
        var slot = Int(hash ^ (hash >> 15)) & (self.nameSlots.count - 1)
        while self.nameSlots[slot] != 0 {
            let id = self.nameSlots[slot] - 1
            let known = self.names[id]
            if known.length == length {
                var k = 0
                while k < length && self.nameBytes[known.start + k] == self.b[start + k] {
                    k += 1
                }
                if k == length {
                    return id
                }
            }
            slot = (slot + 1) & (self.nameSlots.count - 1)
        }
        if length > XmlScanner.MAX_NAME {
            throw XmlScanner.bad("JAXP00010005: The length of entity \"[xml]\" is \"", String(length),
                "\" that exceeds the \"1,000\" limit set by \"FEATURE_SECURE_PROCESSING\".")
        }
        let text = self.slice(start, stop)
        var prefix = ""
        var local = text
        if colon >= 0 {
            prefix = self.slice(start, colon)
            local = self.slice(colon + 1, stop)
            if try self.nameCharacter(colon + 1, true) == 0 || colon + 1 >= stop {
                throw XmlScanner.bad("Element or attribute \"", text, "\" do not match QName production: QName::=(NCName:)?NCName.")
            }
        }
        var declares = -1
        if text == "xmlns" {
            declares = 0
        } else if prefix == "xmlns" {
            declares = self.prefixNumber(local)
        }
        let id = self.names.count
        self.names.append(XmlName(self.nameBytes.count, length, text, prefix, local, self.prefixNumber(prefix), declares))
        self.lastSeen.append(0)
        self.nameBytes.append(contentsOf: self.b[start..<stop])
        self.nameSlots[slot] = id + 1
        if self.names.count * 2 > self.nameSlots.count {
            self.growNames()
        }
        return id
    }

    mutating func prefixNumber(_ prefix: String) -> Int {
        if let known = self.prefixIds[prefix] {
            return known
        }
        let id = self.bound.count
        self.bound.append(nil)
        self.prefixIds[prefix] = id
        return id
    }

    mutating func growNames() {
        let size = self.nameSlots.count * 4
        var slots = [Int](repeating: 0, count: size)
        for id in 0..<self.names.count {
            let known = self.names[id]
            var hash: UInt32 = 0
            for k in 0..<known.length {
                hash = XmlScanner.mix(hash, self.nameBytes[known.start + k])
            }
            var slot = Int(hash ^ (hash >> 15)) & (size - 1)
            while slots[slot] != 0 {
                slot = (slot + 1) & (size - 1)
            }
            slots[slot] = id + 1
        }
        self.nameSlots = slots
    }

    // ------------------------------------------------------------------ encodings

    /** Finds out by the first bytes how the text is encoded, and converts it when it is UTF-16. */
    mutating func start() throws {
        let c0 = self.at(0)
        let c1 = self.at(1)
        let c2 = self.at(2)
        let c3 = self.at(3)
        if c0 == 0xEF && c1 == 0xBB && c2 == 0xBF {
            self.p = 3
            try self.declaration(0)
        } else if c0 == 0xFE && c1 == 0xFF {
            try self.fromUtf16(2, true)
            try self.declaration(2)
        } else if c0 == 0xFF && c1 == 0xFE {
            try self.fromUtf16(2, false)
            try self.declaration(1)
        } else if c0 == 0 && c1 == 60 && c2 == 0 && c3 == 63 {
            try self.fromUtf16(0, true)
            try self.declaration(2)
        } else if c0 == 60 && c1 == 0 && c2 == 63 && c3 == 0 {
            try self.fromUtf16(0, false)
            try self.declaration(1)
        } else {
            try self.declaration(0)
        }
    }

    mutating func fromUtf16(_ from: Int, _ big: Bool) throws {
        let source = self.b
        let high = big ? 0 : 1
        if (source.count - from) % 2 != 0 {
            throw SAXException("Expected byte 2 of 2-byte UTF-8 sequence.")
        }
        var out: [UInt8] = []
        out.reserveCapacity(source.count / 2 + 16)
        var i = from
        while i + 1 < source.count {
            let u = Int(source[i + high]) * 256 + Int(source[i + 1 - high])
            i += 2
            if u >= 0xD800 && u <= 0xDFFF {
                var low = 0
                if u < 0xDC00 && i + 1 < source.count {
                    low = Int(source[i + high]) * 256 + Int(source[i + 1 - high])
                }
                if low < 0xDC00 || low > 0xDFFF {
                    throw XmlScanner.badCharacter(u, "element content of the document")
                }
                i += 2
                XmlScanner.append(&out, 0x10000 + (u - 0xD800) * 1024 + (low - 0xDC00))
            } else {
                XmlScanner.append(&out, u)
            }
        }
        self.b = out
        self.end = out.count
        self.p = 0
    }

    /** Converts the rest of a text of one byte per character; `upper` has the characters of the bytes from 128 on. */
    mutating func fromBytes(_ upper: [UInt16]) {
        var out: [UInt8] = []
        out.reserveCapacity(self.end - self.p + 16)
        for i in self.p..<self.end {
            let c = Int(self.b[i])
            XmlScanner.append(&out, c < 128 ? c : (c - 128 < upper.count ? Int(upper[c - 128]) : c))
        }
        self.b = out
        self.end = out.count
        self.p = 0
    }

    /** The declaration `<?xml version="1.0" encoding="..."?>`, when there is one. `wideKind`: 0 for bytes, 1 and 2 for a text that was UTF-16, lowest and highest byte first. */
    mutating func declaration(_ wideKind: Int) throws {
        let after = self.at(self.p + 5)
        if !self.looking(self.p, XmlScanner.DECLARATION) || !(after == 32 || after == 9 || after == 10 || after == 13) {
            return
        }
        self.p += 5
        var encoding: String? = nil
        // 0 before the version, then 1, 2 and 3 after the version, the encoding and the standalone
        var stage = 0
        while true {
            let spaced = self.space()
            let c = self.at(self.p)
            if c == 63 {
                if stage == 0 {
                    throw SAXException("The version is required in the XML declaration.")
                }
                if self.at(self.p + 1) != 62 {
                    throw XmlScanner.cut(self.at(self.p + 1), "The XML declaration must end with \"?>\".")
                }
                self.p += 2
                break
            }
            if c < 0 {
                throw SAXException(XmlScanner.CUT_SHORT)
            }
            let name = try self.plainName()
            if name != "version" && name != "encoding" && name != "standalone" {
                throw SAXException("A pseudo attribute name is expected.")
            }
            if stage == 0 && name != "version" {
                throw SAXException("The version is required in the XML declaration.")
            }
            if stage == 3 {
                throw SAXException("No more pseudo attributes are allowed.")
            }
            if name == "version" && stage > 0 || name == "encoding" && stage > 1 {
                throw SAXException("The standalone name in XML declaration may be misspelled.")
            }
            if !spaced {
                throw XmlScanner.bad("White space is required before the ", name, " pseudo attribute in the XML declaration.")
            }
            self.space()
            if self.at(self.p) != 61 {
                throw XmlScanner.bad("The ' = ' character must follow \"", name, "\" in the XML declaration.")
            }
            self.p += 1
            self.space()
            let quote = self.at(self.p)
            if quote != 34 && quote != 39 {
                throw XmlScanner.bad("The value following \"", name, "\" in the XML declaration must be a quoted string.")
            }
            let from = self.p + 1
            var i = from
            while self.at(i) != quote {
                if i >= self.end {
                    throw SAXException(XmlScanner.CUT_SHORT)
                }
                i += try self.character(i, "XML declaration")
            }
            let value = self.slice(from, i)
            self.p = i + 1
            if name == "version" {
                stage = 1
                if value != "1.0" && value != "1.1" {
                    throw XmlScanner.bad("XML version \"", value, "\" is not supported, only XML 1.0 is supported.")
                }
                // PORT: of XML 1.1 only the references to control characters are known, not its other line ends and names
                self.version11 = value == "1.1"
            } else if name == "encoding" {
                stage = 2
                encoding = value
            } else {
                stage = 3
                if value != "yes" && value != "no" {
                    throw XmlScanner.bad("The standalone document declaration value must be \"yes\" or \"no\", not \"", value, "\".")
                }
                self.standalone = value == "yes"
            }
        }
        if let e = encoding {
            try self.encoded(e, wideKind)
        }
    }

    /** Applies the encoding that the text declares to the rest of it. */
    mutating func encoded(_ encoding: String, _ wideKind: Int) throws {
        var good = !encoding.isEmpty
        var first = true
        for c in encoding.utf8 {
            let letter = (c >= 65 && c <= 90) || (c >= 97 && c <= 122)
            let other = (c >= 48 && c <= 57) || c == 45 || c == 46 || c == 95
            if !letter && (first || !other) {
                good = false
            }
            first = false
        }
        if !good {
            throw XmlScanner.bad("Invalid encoding name \"", encoding, "\".")
        }
        let e = encoding.uppercased()
        if wideKind != 0 {
            let fits = e == "UTF-16" || (wideKind == 1 && e == "UTF-16LE") || (wideKind == 2 && e == "UTF-16BE")
            if !fits {
                // the library reads on in the encoding that is declared, and finds no text there
                throw SAXException("Content is not allowed in prolog.")
            }
            return
        }
        switch e {
        case "UTF-8", "UTF8":
            return
        case "ISO-8859-1", "ISO8859-1", "ISO8859_1", "ISO_8859-1", "ISO_8859_1", "8859_1", "LATIN1", "L1", "CP819", "IBM819", "CSISOLATIN1":
            self.fromBytes([])
        case "WINDOWS-1252", "CP1252", "IBM-1252":
            self.fromBytes(XmlScanner.WINDOWS_1252)
        case "US-ASCII", "ASCII", "ISO646-US", "ANSI_X3.4-1968":
            for i in self.p..<self.end {
                if self.b[i] > 127 {
                    throw XmlScanner.bad("Byte \"", String(self.b[i]), "\" is not a member of the (7-bit) ASCII character set.")
                }
            }
        case "UTF-16", "UTF-16LE", "UTF-16BE":
            throw SAXException("Content is not allowed in prolog.")
        default:
            // PORT: Java knows many more encodings. This is no SAXException there either
            throw IOException(encoding)
        }
    }

    static let WINDOWS_1252: [UInt16] = [
        0x20AC, 0xFFFD, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6, 0x2030, 0x0160, 0x2039, 0x0152, 0xFFFD, 0x017D, 0xFFFD,
        0xFFFD, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0xFFFD, 0x017E, 0x0178
    ]

    // ------------------------------------------------------------------ the document

    mutating func run() throws {
        try self.start()
        var typed = false
        while true {
            self.space()
            let c = self.at(self.p)
            if c < 0 {
                throw SAXException(XmlScanner.PREMATURE)
            }
            if c != 60 {
                throw SAXException(c == 38 ? "Reference is not allowed in prolog." : "Content is not allowed in prolog.")
            }
            let next = self.at(self.p + 1)
            if next == 63 {
                try self.instruction()
            } else if self.looking(self.p, XmlScanner.COMMENT) {
                try self.comment()
            } else if self.looking(self.p, XmlScanner.DOCTYPE) {
                if typed {
                    throw SAXException("Already seen doctype.")
                }
                typed = true
                try self.documentType()
            } else if next < 0 {
                throw SAXException(XmlScanner.CUT_SHORT)
            } else if try self.nameCharacter(self.p + 1, true) > 0 {
                break
            } else {
                throw SAXException(XmlScanner.BEFORE_ROOT)
            }
        }
        try self.startTag()
        while !self.open.isEmpty {
            try self.content()
        }
        while true {
            self.space()
            let c = self.at(self.p)
            if c < 0 {
                return
            }
            if c != 60 {
                throw SAXException("Content is not allowed in trailing section.")
            }
            let next = self.at(self.p + 1)
            if next == 63 {
                try self.instruction()
            } else if self.looking(self.p, XmlScanner.COMMENT) {
                try self.comment()
            } else if next == 33 {
                throw SAXException("Comment must start with \"<!--\".")
            } else {
                throw SAXException("The markup in the document following the root element must be well-formed.")
            }
        }
    }

    /** The next piece of the content of an element. */
    mutating func content() throws {
        let c = self.at(self.p)
        if c < 0 {
            guard let above = self.open.last, let source = self.sources.last else {
                throw SAXException(XmlScanner.CUT_SHORT)
            }
            // the end of an entity: what started in it has to end in it
            if above.sources == self.sources.count {
                throw SAXException(XmlScanner.CUT_SHORT)
            }
            self.back(source)
            return
        }
        if c == 60 {
            let next = self.at(self.p + 1)
            if next == 47 {
                try self.endTag()
            } else if next == 33 {
                if self.looking(self.p, XmlScanner.COMMENT) {
                    try self.comment()
                } else if self.looking(self.p, XmlScanner.CDATA) {
                    try self.characterData()
                } else {
                    throw XmlScanner.cut(self.at(self.p + 2), "The content of elements must consist of well-formed character data or markup.")
                }
            } else if next == 63 {
                try self.instruction()
            } else if next < 0 {
                throw SAXException(XmlScanner.CUT_SHORT)
            } else if try self.nameCharacter(self.p + 1, true) > 0 {
                try self.startTag()
            } else {
                throw SAXException("The content of elements must consist of well-formed character data or markup.")
            }
            return
        }
        if c == 38 {
            let code = try self.reference(self.p)
            if code < 0 {
                try self.expand()
                return
            }
        }
        try self.text()
    }

    /** Text up to the next tag or the next reference to a declared entity. */
    mutating func text() throws {
        let b = self.b
        let kind = self.kind
        let end = self.end
        // what was gathered before `start`, when the text cannot be taken as it stands
        var held: [UInt8] = []
        var start = self.p
        var i = start
        while i < end {
            let c = b[i]
            if (kind[Int(c)] & 4) != 0 {
                i += 1
            } else if c == 60 {
                break
            } else if c == 38 {
                let code = try self.reference(i)
                if code < 0 {
                    break
                }
                held.append(contentsOf: b[start..<i])
                XmlScanner.append(&held, code)
                i = self.referenceEnd
                start = i
            } else if c == 13 && self.sources.isEmpty {
                // every kind of line end is a line feed
                held.append(contentsOf: b[start..<i])
                held.append(10)
                i += 1
                if i < end && b[i] == 10 {
                    i += 1
                }
                start = i
            } else if c == 93 {
                if i + 2 < end && b[i + 1] == 93 && b[i + 2] == 62 {
                    throw SAXException("The character sequence \"]]>\" must not appear in content unless used to mark the end of a CDATA section.")
                }
                i += 1
            } else {
                i += try self.character(i, "element content of the document")
            }
        }
        self.p = i
        if held.isEmpty {
            if i > start {
                try self.handler.characters(self.slice(start, i))
            }
            return
        }
        held.append(contentsOf: b[start..<i])
        try self.handler.characters(String(decoding: held, as: UTF8.self))
    }

    /** `<![CDATA[...]]>` */
    mutating func characterData() throws {
        let b = self.b
        let end = self.end
        var held: [UInt8] = []
        var start = self.p + 9
        var i = start
        while true {
            if i >= end {
                throw SAXException(XmlScanner.CUT_SHORT)
            }
            let c = b[i]
            if c == 93 {
                if i + 2 < end && b[i + 1] == 93 && b[i + 2] == 62 {
                    break
                }
                i += 1
            } else if c >= 32 && c < 128 {
                i += 1
            } else if c == 13 && self.sources.isEmpty {
                held.append(contentsOf: b[start..<i])
                held.append(10)
                i += 1
                if i < end && b[i] == 10 {
                    i += 1
                }
                start = i
            } else {
                i += try self.character(i, "CDATA section")
            }
        }
        self.p = i + 3
        held.append(contentsOf: b[start..<i])
        if !held.isEmpty {
            try self.handler.characters(String(decoding: held, as: UTF8.self))
        }
    }

    mutating func comment() throws {
        var i = self.p + 4
        while true {
            let c = self.at(i)
            if c < 0 {
                throw SAXException(XmlScanner.CUT_SHORT)
            }
            if c == 45 && self.at(i + 1) == 45 {
                if self.at(i + 2) == 62 {
                    self.p = i + 3
                    return
                }
                throw XmlScanner.cut(self.at(i + 2), "The string \"--\" is not permitted within comments.")
            }
            i += try self.character(i, "comment")
        }
    }

    /** `<?target data?>`, which is skipped. */
    mutating func instruction() throws {
        self.p += 2
        let from = self.p
        let target = try self.plainName()
        if target.isEmpty {
            throw XmlScanner.cut(self.at(from), "The processing instruction must begin with the name of the target.")
        }
        if target.utf8.count == 3 && target.uppercased() == "XML" {
            throw SAXException("The processing instruction target matching \"[xX][mM][lL]\" is not allowed.")
        }
        if !self.space() {
            if self.at(self.p) == 63 && self.at(self.p + 1) == 62 {
                self.p += 2
                return
            }
            if self.at(self.p) < 0 {
                throw SAXException(XmlScanner.CUT_SHORT)
            }
            throw SAXException("White space is required between the processing instruction target and data.")
        }
        var i = self.p
        while !(self.at(i) == 63 && self.at(i + 1) == 62) {
            if i >= self.end {
                throw SAXException(XmlScanner.CUT_SHORT)
            }
            i += try self.character(i, "processing instruction")
        }
        self.p = i + 2
    }

    // ------------------------------------------------------------------ tags

    /** A start tag, or the tag of an empty element. */
    mutating func startTag() throws {
        self.p += 1
        let nameId = try self.name()
        if nameId < 0 {
            throw SAXException(XmlScanner.BEFORE_ROOT)
        }
        let element = self.names[nameId]
        self.tags += 1
        let tag = self.tags
        var ids: [Int] = []
        var values: [String] = []
        var empty = false
        while true {
            let spaced = self.space()
            let c = self.at(self.p)
            if c == 62 {
                self.p += 1
                break
            }
            if c == 47 && self.at(self.p + 1) == 62 {
                self.p += 2
                empty = true
                break
            }
            if c < 0 || (c == 47 && self.at(self.p + 1) < 0) {
                throw SAXException(XmlScanner.CUT_SHORT)
            }
            let id = try spaced ? self.name() : -1
            if id < 0 {
                throw XmlScanner.bad("Element type \"", element.text, "\" must be followed by either attribute specifications, \">\" or \"/>\".")
            }
            self.space()
            let equals = self.at(self.p)
            if equals < 0 {
                throw SAXException(XmlScanner.CUT_SHORT)
            }
            if equals != 61 {
                throw XmlScanner.bad("Attribute name \"", self.names[id].text, "\" associated with an element type \"", element.text,
                    "\" must be followed by the ' = ' character.")
            }
            self.p += 1
            self.space()
            let value = try self.value(id, nameId)
            if self.lastSeen[id] == tag {
                throw XmlScanner.bad("Attribute \"", self.names[id].text, "\" was already specified for element \"", element.text, "\".")
            }
            self.lastSeen[id] = tag
            ids.append(id)
            values.append(value)
            if ids.count > XmlScanner.MAX_ATTRIBUTES {
                throw XmlScanner.bad("JAXP00010002:  Element \"", element.text,
                    "\" has more than \"10,000\" attributes, \"10,000\" is the limit imposed by the JDK.")
            }
        }

        // what the document type says of the attributes of this element
        if !self.declared.isEmpty, let list = self.declared[nameId] {
            for d in list {
                if self.lastSeen[d.name] == tag {
                    if d.tokens {
                        for k in 0..<ids.count {
                            if ids[k] == d.name {
                                values[k] = XmlScanner.squeezed(values[k])
                            }
                        }
                    }
                } else if let value = d.value {
                    self.lastSeen[d.name] = tag
                    ids.append(d.name)
                    values.append(value)
                }
            }
        }

        // the namespaces
        let before = self.bindings.count
        for k in 0..<ids.count {
            let a = self.names[ids[k]]
            if a.declares >= 0 {
                try self.bind(a, values[k])
            }
        }
        if element.prefixId == 2 {
            throw XmlScanner.bad("Element \"", element.text, "\" cannot have \"xmlns\" as its prefix.")
        }
        guard let uri = self.bound[element.prefixId] else {
            throw XmlScanner.bad("The prefix \"", element.prefix, "\" for element \"", element.text, "\" is not bound.")
        }
        var attributes: [XmlAttribute] = []
        attributes.reserveCapacity(ids.count)
        var prefixed = 0
        for k in 0..<ids.count {
            let a = self.names[ids[k]]
            if a.declares >= 0 {
                if self.withDeclarations {
                    attributes.append(XmlAttribute(XmlScanner.XMLNS_NS, a.local, a.text, values[k]))
                }
            } else if a.prefixId == 0 {
                attributes.append(XmlAttribute("", a.local, a.text, values[k]))
            } else {
                guard let space = self.bound[a.prefixId] else {
                    throw XmlScanner.bad("The prefix \"", a.prefix, "\" for attribute \"", a.text, "\" associated with an element type \"",
                        element.text, "\" is not bound.")
                }
                prefixed += 1
                attributes.append(XmlAttribute(space, a.local, a.text, values[k]))
            }
        }
        if prefixed > 1 {
            // two prefixes may stand for the same namespace
            var seen = Set<[UInt8]>()
            for a in attributes {
                if a.uri.isEmpty {
                    continue
                }
                var key = [UInt8](a.uri.utf8)
                key.append(0)
                key.append(contentsOf: a.localName.utf8)
                if !seen.insert(key).inserted {
                    throw XmlScanner.bad("Attribute \"", a.localName, "\" bound to namespace \"", a.uri,
                        "\" was already specified for element \"", element.text, "\".")
                }
            }
        }

        try self.handler.startElement(uri, element.local, element.text, attributes)
        if empty {
            try self.handler.endElement(uri, element.local, element.text)
            self.unbind(before)
        } else {
            self.open.append(XmlOpen(nameId, uri, before, self.sources.count))
        }
    }

    mutating func endTag() throws {
        guard let above = self.open.last else {
            throw SAXException(XmlScanner.CUT_SHORT)
        }
        let element = self.names[above.name]
        self.p += 2
        var k = 0
        while k < element.length && self.p + k < self.end && self.b[self.p + k] == self.nameBytes[element.start + k] {
            k += 1
        }
        if k < element.length {
            throw XmlScanner.bad("The element type \"", element.text, "\" must be terminated by the matching end-tag \"</", element.text, ">\".")
        }
        self.p += k
        self.space()
        let c = self.at(self.p)
        if c != 62 {
            throw XmlScanner.cut(c, "The end-tag for element type \"", element.text, "\" must end with a '>' delimiter.")
        }
        self.p += 1
        if above.sources != self.sources.count {
            throw XmlScanner.bad("The element \"", element.text, "\" must start and end within the same entity.")
        }
        self.open.removeLast()
        try self.handler.endElement(above.uri, element.local, element.text)
        self.unbind(above.bindings)
    }

    /** Puts a namespace declaration in force. */
    mutating func bind(_ a: XmlName, _ uri: String) throws {
        if uri == XmlScanner.XMLNS_NS || a.declares == 2 {
            throw SAXException(XmlScanner.XMLNS_BINDING)
        }
        if (uri == XmlScanner.XML_NS) != (a.declares == 1) {
            throw SAXException(XmlScanner.XML_BINDING)
        }
        if uri.isEmpty && a.declares != 0 {
            throw XmlScanner.bad("The value of the attribute \"prefix=\"xmlns\",localpart=\"", a.local, "\",rawname=\"", a.text,
                "\"\" is invalid. Prefixed namespace bindings may not be empty.")
        }
        self.bindings.append(XmlBinding(a.declares, self.bound[a.declares]))
        self.bound[a.declares] = uri
    }

    /** Takes back the namespace declarations beyond the first `count`. */
    mutating func unbind(_ count: Int) {
        while self.bindings.count > count {
            let last = self.bindings.removeLast()
            self.bound[last.prefixId] = last.before
        }
    }

    /** The value of an attribute with its quotes, normalised: each kind of white space is a space. */
    mutating func value(_ attribute: Int, _ element: Int) throws -> String {
        let quote = self.at(self.p)
        if quote != 34 && quote != 39 {
            throw XmlScanner.cut(quote, "Open quote is expected for attribute \"", self.names[attribute].text,
                "\" associated with an  element type  \"", self.names[element].text, "\".")
        }
        self.p += 1
        let depth = self.sources.count
        var held: [UInt8] = []
        while true {
            let start = self.p
            var i = start
            let end = self.end
            while i < end && (self.kind[Int(self.b[i])] & 8) != 0 {
                i += 1
            }
            let c = self.at(i)
            if c == quote && self.sources.count == depth {
                self.p = i + 1
                if held.isEmpty {
                    return self.slice(start, i)
                }
                held.append(contentsOf: self.b[start..<i])
                return String(decoding: held, as: UTF8.self)
            }
            held.append(contentsOf: self.b[start..<i])
            self.p = i
            if c < 0 {
                guard let source = self.sources.last, self.sources.count > depth else {
                    throw SAXException(XmlScanner.CUT_SHORT)
                }
                self.back(source)
            } else if c == 34 || c == 39 {
                held.append(UInt8(c))
                self.p += 1
            } else if c == 60 {
                throw XmlScanner.bad("The value of attribute \"", self.names[attribute].text, "\" associated with an element type \"",
                    self.names[element].text, "\" must not contain the '<' character.")
            } else if c == 38 {
                let code = try self.reference(i)
                if code < 0 {
                    try self.expandInValue()
                } else {
                    XmlScanner.append(&held, code)
                    self.p = self.referenceEnd
                }
            } else if c == 9 || c == 10 || c == 13 {
                held.append(32)
                self.p += 1
                if c == 13 && self.sources.isEmpty && self.at(self.p) == 10 {
                    self.p += 1
                }
            } else {
                let place = "value of attribute \"" + self.names[attribute].text + "\" and element is \"" + self.names[element].text + "\""
                let n = try self.character(i, place)
                held.append(contentsOf: self.b[i..<(i + n)])
                self.p += n
            }
        }
    }

    /** Without spaces at the ends, and with one in the place of several. */
    static func squeezed(_ value: String) -> String {
        var out: [UInt8] = []
        for c in value.utf8 {
            if c != 32 || (!out.isEmpty && out[out.count - 1] != 32) {
                out.append(c)
            }
        }
        if !out.isEmpty && out[out.count - 1] == 32 {
            out.removeLast()
        }
        return String(decoding: out, as: UTF8.self)
    }

    // ------------------------------------------------------------------ references

    /**
     * The character that the reference at a place stands for, by its number or by one of the five
     * names that are always known; `referenceEnd` is then the place after it. -1 for any other name.
     */
    mutating func reference(_ i: Int) throws -> Int {
        let c = self.at(i + 1)
        if c < 0 {
            throw SAXException(XmlScanner.CUT_SHORT)
        }
        if c == 35 {
            return try self.numbered(i)
        }
        let d = self.at(i + 2)
        if (c == 108 || c == 103) && d == 116 && self.at(i + 3) == 59 {
            self.referenceEnd = i + 4
            return c == 108 ? 60 : 62
        }
        if c == 97 && d == 109 && self.at(i + 3) == 112 && self.at(i + 4) == 59 {
            self.referenceEnd = i + 5
            return 38
        }
        if c == 97 && d == 112 && self.at(i + 3) == 111 && self.at(i + 4) == 115 && self.at(i + 5) == 59 {
            self.referenceEnd = i + 6
            return 39
        }
        if c == 113 && d == 117 && self.at(i + 3) == 111 && self.at(i + 4) == 116 && self.at(i + 5) == 59 {
            self.referenceEnd = i + 6
            return 34
        }
        return -1
    }

    /** `&#65;` or `&#x41;` */
    mutating func numbered(_ i: Int) throws -> Int {
        let hex = self.at(i + 2) == 120
        let from = hex ? i + 3 : i + 2
        var k = from
        var code = 0
        while true {
            let c = self.at(k)
            var digit = -1
            if c >= 48 && c <= 57 {
                digit = c - 48
            } else if hex && c >= 97 && c <= 102 {
                digit = c - 87
            } else if hex && c >= 65 && c <= 70 {
                digit = c - 55
            }
            if digit < 0 {
                break
            }
            // beyond the last character it does not matter how far
            code = Swift.min(code * (hex ? 16 : 10) + digit, 0x110000)
            k += 1
        }
        if self.at(k) < 0 {
            throw SAXException(XmlScanner.CUT_SHORT)
        }
        if k == from {
            throw SAXException(hex ? "A hexadecimal representation must immediately follow the \"&#x\" in a character reference."
                : "A decimal representation must immediately follow the \"&#\" in a character reference.")
        }
        if self.at(k) != 59 {
            throw SAXException("The character reference must end with the ';' delimiter.")
        }
        var good = code >= 32 || code == 9 || code == 10 || code == 13
        if self.version11 && code > 0 {
            good = true
        }
        if (code >= 0xD800 && code <= 0xDFFF) || code == 0xFFFE || code == 0xFFFF || code > 0x10FFFF {
            good = false
        }
        if !good {
            throw XmlScanner.bad("Character reference \"", self.slice(i, k), "\" is an invalid XML character.")
        }
        self.referenceEnd = k + 1
        return code
    }

    /** Reads `&name;`, whose start is known to be there: the name. */
    mutating func entityName() throws -> String {
        self.p += 1
        let name = try self.plainName()
        if name.isEmpty {
            throw SAXException("The entity name must immediately follow the '&' in the entity reference.")
        }
        let c = self.at(self.p)
        if c != 59 {
            throw XmlScanner.cut(c, "The reference to entity \"", name, "\" must end with the ';' delimiter.")
        }
        self.p += 1
        return name
    }

    /** The entity of a name; nil for one that may be declared outside this text, which stands for nothing. */
    func entity(_ name: String) throws -> XmlEntity? {
        guard let e = self.entities[name] else {
            if self.external && !self.standalone {
                return nil
            }
            throw XmlScanner.bad("The entity \"", name, "\" was referenced, but not declared.")
        }
        if e.unparsed {
            throw XmlScanner.bad("The unparsed entity reference \"&", name, ";\" is not permitted.")
        }
        return e
    }

    /** A reference to a declared entity in the content of an element: its text is read in the place of the reference. */
    mutating func expand() throws {
        let name = try self.entityName()
        if let e = try self.entity(name) {
            try self.enter(e)
        }
    }

    mutating func expandInValue() throws {
        let name = try self.entityName()
        if let e = try self.entity(name) {
            if e.value == nil {
                throw XmlScanner.bad("The external entity reference \"&", name, ";\" is not permitted in an attribute value.")
            }
            try self.enter(e)
        }
    }

    mutating func enter(_ e: XmlEntity) throws {
        if e.active {
            var path = ""
            for s in self.sources {
                path += s.entity.name + " -> "
            }
            throw XmlScanner.bad("Recursive entity reference \"", e.name, "\". (Reference path: ", path, e.name, "),")
        }
        guard let value = e.value else {
            return
        }
        self.expansions += 1
        if self.expansions > XmlScanner.MAX_EXPANSIONS {
            throw SAXException("JAXP00010001: The parser has encountered more than \"64000\" entity expansions in this document; this is the limit imposed by the JDK.")
        }
        self.expandedSize += value.count
        if self.expandedSize > XmlScanner.MAX_EXPANDED {
            throw XmlScanner.bad("JAXP00010004: The accumulated size of entities is \"", String(self.expandedSize),
                "\" that exceeded the \"50,000,000\" limit set by \"FEATURE_SECURE_PROCESSING\".")
        }
        e.active = true
        self.sources.append(XmlSource(self.b, self.p, e))
        self.b = value
        self.end = value.count
        self.p = 0
    }

    /** The end of an entity: back to the text it stands in. */
    mutating func back(_ source: XmlSource) {
        source.entity.active = false
        self.b = source.bytes
        self.end = source.bytes.count
        self.p = source.at
        self.sources.removeLast()
    }

    // ------------------------------------------------------------------ the document type

    /** `<!DOCTYPE name SYSTEM "..." [...]>`: the entities and attributes that it declares are kept, the rest is skipped. */
    mutating func documentType() throws {
        self.p += 9
        if !self.space() {
            throw XmlScanner.cut(self.at(self.p), "White space is required after \"<!DOCTYPE\" in the document type declaration.")
        }
        let name = try self.plainName()
        if name.isEmpty {
            throw XmlScanner.cut(self.at(self.p), "The root element type must appear after \"<!DOCTYPE\" in the document type declaration.")
        }
        if self.space() {
            if try self.externalId("DOCTYPE decl") {
                self.external = true
                self.space()
            }
        }
        if self.at(self.p) == 91 {
            self.p += 1
            try self.subset()
            self.space()
        }
        let c = self.at(self.p)
        if c != 62 {
            throw XmlScanner.cut(c, "The document type declaration for root element type \"", name, "\" must end with '>'.")
        }
        self.p += 1
    }

    /** `SYSTEM "file"` or `PUBLIC "name" "file"`; false when neither is there. */
    mutating func externalId(_ place: String) throws -> Bool {
        let named = self.looking(self.p, XmlScanner.PUBLIC)
        if !named && !self.looking(self.p, XmlScanner.SYSTEM) {
            return false
        }
        let keyword = named ? "PUBLIC" : "SYSTEM"
        self.p += 6
        if !self.space() {
            throw XmlScanner.cut(self.at(self.p), "White space is required after keyword ", keyword, " in ", place, ".")
        }
        if named {
            try self.quoted("public identifier")
            if !self.space() {
                throw SAXException("White spaces are required between publicId and systemId.")
            }
        }
        try self.quoted("system identifier")
        return true
    }

    /** Skips a text in quotes. */
    mutating func quoted(_ place: String) throws {
        let quote = self.at(self.p)
        if quote != 34 && quote != 39 {
            throw XmlScanner.cut(quote, "The ", place, " must begin with either a single or double quote character.")
        }
        var i = self.p + 1
        while self.at(i) != quote {
            if i >= self.end {
                throw SAXException(XmlScanner.CUT_SHORT)
            }
            i += try self.character(i, place)
        }
        self.p = i + 1
    }

    /** The declarations between the brackets of the document type. */
    mutating func subset() throws {
        while true {
            self.space()
            let c = self.at(self.p)
            if c < 0 {
                guard let source = self.sources.last else {
                    throw SAXException(XmlScanner.PREMATURE)
                }
                self.back(source)
            } else if c == 93 && self.sources.isEmpty {
                self.p += 1
                return
            } else if c == 37 {
                self.p += 1
                let name = try self.plainName()
                if name.isEmpty || self.at(self.p) != 59 {
                    throw XmlScanner.bad("The parameter entity reference \"%", name, ";\" must end with the ';' delimiter.")
                }
                self.p += 1
                // one that is not known, or stands outside this text, is left out without a word, as in Java
                if let e = self.parameters[name] {
                    try self.enter(e)
                }
            } else if self.looking(self.p, XmlScanner.COMMENT) {
                try self.comment()
            } else if c == 60 && self.at(self.p + 1) == 63 {
                try self.instruction()
            } else if self.looking(self.p, XmlScanner.ENTITY) {
                self.p += 8
                try self.entityDeclaration()
            } else if self.looking(self.p, XmlScanner.ATTLIST) {
                self.p += 9
                try self.attributeDeclarations()
            } else if self.looking(self.p, XmlScanner.ELEMENT) || self.looking(self.p, XmlScanner.NOTATION) {
                // PORT: what these say is not checked, only where they end
                try self.skipDeclaration()
            } else {
                throw SAXException(XmlScanner.BAD_DTD)
            }
        }
    }

    /** White space that has to be there inside a declaration. */
    mutating func gap() throws {
        if !self.space() {
            throw XmlScanner.premature(self.at(self.p), XmlScanner.BAD_DTD)
        }
    }

    /** The `>` at the end of a declaration. */
    mutating func close() throws {
        self.space()
        let c = self.at(self.p)
        if c != 62 {
            throw XmlScanner.premature(c, XmlScanner.BAD_DTD)
        }
        self.p += 1
    }

    mutating func skipDeclaration() throws {
        self.p += 2
        while true {
            let c = self.at(self.p)
            if c < 0 {
                throw SAXException(XmlScanner.PREMATURE)
            }
            if c == 62 {
                self.p += 1
                return
            }
            if c == 34 || c == 39 {
                try self.quoted("system identifier")
            } else if c == 60 {
                throw SAXException(XmlScanner.BAD_DTD)
            } else {
                let n = try self.character(self.p, "DTD")
                self.p += n
            }
        }
    }

    mutating func entityDeclaration() throws {
        try self.gap()
        var parameter = false
        if self.at(self.p) == 37 {
            parameter = true
            self.p += 1
            try self.gap()
        }
        let name = try self.plainName()
        if name.isEmpty {
            throw XmlScanner.premature(self.at(self.p), "The name of the entity is required in the entity declaration.")
        }
        try self.gap()
        var value: [UInt8]? = nil
        var unparsed = false
        if try self.externalId("the entity declaration") {
            if self.space() && !parameter && self.looking(self.p, XmlScanner.NDATA) {
                self.p += 5
                try self.gap()
                if try self.plainName().isEmpty {
                    throw SAXException(XmlScanner.BAD_DTD)
                }
                unparsed = true
            }
        } else {
            value = try self.entityValue()
        }
        try self.close()
        // the first declaration of a name counts
        let e = XmlEntity(name, value, unparsed)
        if parameter {
            if self.parameters[name] == nil {
                self.parameters[name] = e
            }
        } else if self.entities[name] == nil {
            self.entities[name] = e
        }
    }

    /** The text of an entity in quotes: references by number are resolved, those by name stay for later. */
    mutating func entityValue() throws -> [UInt8] {
        let quote = self.at(self.p)
        if quote != 34 && quote != 39 {
            throw XmlScanner.premature(quote, XmlScanner.BAD_DTD)
        }
        self.p += 1
        var out: [UInt8] = []
        while true {
            let c = self.at(self.p)
            if c < 0 {
                throw SAXException(XmlScanner.CUT_SHORT)
            }
            if c == quote {
                self.p += 1
                return out
            }
            if c == 38 {
                if self.at(self.p + 1) == 35 {
                    let code = try self.numbered(self.p)
                    XmlScanner.append(&out, code)
                    self.p = self.referenceEnd
                } else {
                    let from = self.p
                    _ = try self.entityName()
                    out.append(contentsOf: self.b[from..<self.p])
                }
            } else if c == 37 {
                self.p += 1
                let name = try self.plainName()
                if self.at(self.p) != 59 {
                    throw XmlScanner.bad("The parameter entity reference \"%", name, ";\" must end with the ';' delimiter.")
                }
                throw XmlScanner.bad("The parameter entity reference \"%", name, ";\" cannot occur within markup in the internal subset of the DTD.")
            } else if c == 13 && self.sources.isEmpty {
                out.append(10)
                self.p += self.at(self.p + 1) == 10 ? 2 : 1
            } else {
                let n = try self.character(self.p, "literal entity value")
                out.append(contentsOf: self.b[self.p..<(self.p + n)])
                self.p += n
            }
        }
    }

    /** `<!ATTLIST element name type default ...>` */
    mutating func attributeDeclarations() throws {
        try self.gap()
        let element = try self.name()
        if element < 0 {
            throw XmlScanner.premature(self.at(self.p), "The element type is required in the attribute-list declaration.")
        }
        var list: [XmlDeclared] = self.declared[element] ?? []
        while true {
            let spaced = self.space()
            if self.at(self.p) == 62 {
                self.p += 1
                self.declared[element] = list
                return
            }
            let id = try spaced ? self.name() : -1
            if id < 0 {
                throw XmlScanner.premature(self.at(self.p), XmlScanner.BAD_DTD)
            }
            let about = "attribute \"" + self.names[id].text + "\" for element \"" + self.names[element].text + "\"."
            try self.gap()
            let kind = try self.plainName()
            if kind == "NOTATION" {
                try self.gap()
            }
            if kind.isEmpty || kind == "NOTATION" {
                if self.at(self.p) != 40 {
                    throw XmlScanner.bad("The attribute type is required in the declaration of ", about)
                }
                while self.at(self.p) != 41 {
                    let c = self.at(self.p)
                    if c < 0 {
                        throw SAXException(XmlScanner.PREMATURE)
                    }
                    if c == 62 || c == 60 {
                        throw SAXException(XmlScanner.BAD_DTD)
                    }
                    let n = try self.character(self.p, "DTD")
                    self.p += n
                }
                self.p += 1
            } else {
                switch kind {
                case "CDATA", "ID", "IDREF", "IDREFS", "ENTITY", "ENTITIES", "NMTOKEN", "NMTOKENS":
                    break
                default:
                    throw XmlScanner.bad("The attribute type is required in the declaration of ", about)
                }
            }
            if !self.space() {
                throw XmlScanner.premature(self.at(self.p), "White space is required before the attribute default in the declaration of ", about)
            }
            let tokens = kind != "CDATA"
            var value: String? = nil
            var written = true
            if self.at(self.p) == 35 {
                self.p += 1
                let word = try self.plainName()
                if word == "FIXED" {
                    try self.gap()
                } else if word == "REQUIRED" || word == "IMPLIED" {
                    written = false
                } else {
                    throw XmlScanner.premature(self.at(self.p), XmlScanner.BAD_DTD)
                }
            }
            if written {
                let text = try self.value(id, element)
                value = tokens ? XmlScanner.squeezed(text) : text
            }
            // the first declaration of an attribute counts
            var known = false
            for d in list where d.name == id {
                known = true
            }
            if !known {
                list.append(XmlDeclared(id, tokens, value))
            }
        }
    }

    // ------------------------------------------------------------------ the characters of names

    /** The characters above 127 that may start a name, as pairs of a first and a last one (XML 1.0, fourth edition, as in the Java library). */
    static let NAME_START: [UInt16] = [
        0xC0, 0xD6, 0xD8, 0xF6, 0xF8, 0x131, 0x134, 0x13E, 0x141, 0x148, 0x14A, 0x17E, 0x180, 0x1C3, 0x1CD, 0x1F0,
        0x1F4, 0x1F5, 0x1FA, 0x217, 0x250, 0x2A8, 0x2BB, 0x2C1, 0x386, 0x386, 0x388, 0x38A, 0x38C, 0x38C, 0x38E, 0x3A1,
        0x3A3, 0x3CE, 0x3D0, 0x3D6, 0x3DA, 0x3DA, 0x3DC, 0x3DC, 0x3DE, 0x3DE, 0x3E0, 0x3E0, 0x3E2, 0x3F3, 0x401, 0x40C,
        0x40E, 0x44F, 0x451, 0x45C, 0x45E, 0x481, 0x490, 0x4C4, 0x4C7, 0x4C8, 0x4CB, 0x4CC, 0x4D0, 0x4EB, 0x4EE, 0x4F5,
        0x4F8, 0x4F9, 0x531, 0x556, 0x559, 0x559, 0x561, 0x586, 0x5D0, 0x5EA, 0x5F0, 0x5F2, 0x621, 0x63A, 0x641, 0x64A,
        0x671, 0x6B7, 0x6BA, 0x6BE, 0x6C0, 0x6CE, 0x6D0, 0x6D3, 0x6D5, 0x6D5, 0x6E5, 0x6E6, 0x905, 0x939, 0x93D, 0x93D,
        0x958, 0x961, 0x985, 0x98C, 0x98F, 0x990, 0x993, 0x9A8, 0x9AA, 0x9B0, 0x9B2, 0x9B2, 0x9B6, 0x9B9, 0x9DC, 0x9DD,
        0x9DF, 0x9E1, 0x9F0, 0x9F1, 0xA05, 0xA0A, 0xA0F, 0xA10, 0xA13, 0xA28, 0xA2A, 0xA30, 0xA32, 0xA33, 0xA35, 0xA36,
        0xA38, 0xA39, 0xA59, 0xA5C, 0xA5E, 0xA5E, 0xA72, 0xA74, 0xA85, 0xA8B, 0xA8D, 0xA8D, 0xA8F, 0xA91, 0xA93, 0xAA8,
        0xAAA, 0xAB0, 0xAB2, 0xAB3, 0xAB5, 0xAB9, 0xABD, 0xABD, 0xAE0, 0xAE0, 0xB05, 0xB0C, 0xB0F, 0xB10, 0xB13, 0xB28,
        0xB2A, 0xB30, 0xB32, 0xB33, 0xB36, 0xB39, 0xB3D, 0xB3D, 0xB5C, 0xB5D, 0xB5F, 0xB61, 0xB85, 0xB8A, 0xB8E, 0xB90,
        0xB92, 0xB95, 0xB99, 0xB9A, 0xB9C, 0xB9C, 0xB9E, 0xB9F, 0xBA3, 0xBA4, 0xBA8, 0xBAA, 0xBAE, 0xBB5, 0xBB7, 0xBB9,
        0xC05, 0xC0C, 0xC0E, 0xC10, 0xC12, 0xC28, 0xC2A, 0xC33, 0xC35, 0xC39, 0xC60, 0xC61, 0xC85, 0xC8C, 0xC8E, 0xC90,
        0xC92, 0xCA8, 0xCAA, 0xCB3, 0xCB5, 0xCB9, 0xCDE, 0xCDE, 0xCE0, 0xCE1, 0xD05, 0xD0C, 0xD0E, 0xD10, 0xD12, 0xD28,
        0xD2A, 0xD39, 0xD60, 0xD61, 0xE01, 0xE2E, 0xE30, 0xE30, 0xE32, 0xE33, 0xE40, 0xE45, 0xE81, 0xE82, 0xE84, 0xE84,
        0xE87, 0xE88, 0xE8A, 0xE8A, 0xE8D, 0xE8D, 0xE94, 0xE97, 0xE99, 0xE9F, 0xEA1, 0xEA3, 0xEA5, 0xEA5, 0xEA7, 0xEA7,
        0xEAA, 0xEAB, 0xEAD, 0xEAE, 0xEB0, 0xEB0, 0xEB2, 0xEB3, 0xEBD, 0xEBD, 0xEC0, 0xEC4, 0xF40, 0xF47, 0xF49, 0xF69,
        0x10A0, 0x10C5, 0x10D0, 0x10F6, 0x1100, 0x1100, 0x1102, 0x1103, 0x1105, 0x1107, 0x1109, 0x1109, 0x110B, 0x110C, 0x110E, 0x1112,
        0x113C, 0x113C, 0x113E, 0x113E, 0x1140, 0x1140, 0x114C, 0x114C, 0x114E, 0x114E, 0x1150, 0x1150, 0x1154, 0x1155, 0x1159, 0x1159,
        0x115F, 0x1161, 0x1163, 0x1163, 0x1165, 0x1165, 0x1167, 0x1167, 0x1169, 0x1169, 0x116D, 0x116E, 0x1172, 0x1173, 0x1175, 0x1175,
        0x119E, 0x119E, 0x11A8, 0x11A8, 0x11AB, 0x11AB, 0x11AE, 0x11AF, 0x11B7, 0x11B8, 0x11BA, 0x11BA, 0x11BC, 0x11C2, 0x11EB, 0x11EB,
        0x11F0, 0x11F0, 0x11F9, 0x11F9, 0x1E00, 0x1E9B, 0x1EA0, 0x1EF9, 0x1F00, 0x1F15, 0x1F18, 0x1F1D, 0x1F20, 0x1F45, 0x1F48, 0x1F4D,
        0x1F50, 0x1F57, 0x1F59, 0x1F59, 0x1F5B, 0x1F5B, 0x1F5D, 0x1F5D, 0x1F5F, 0x1F7D, 0x1F80, 0x1FB4, 0x1FB6, 0x1FBC, 0x1FBE, 0x1FBE,
        0x1FC2, 0x1FC4, 0x1FC6, 0x1FCC, 0x1FD0, 0x1FD3, 0x1FD6, 0x1FDB, 0x1FE0, 0x1FEC, 0x1FF2, 0x1FF4, 0x1FF6, 0x1FFC, 0x2126, 0x2126,
        0x212A, 0x212B, 0x212E, 0x212E, 0x2180, 0x2182, 0x3007, 0x3007, 0x3021, 0x3029, 0x3041, 0x3094, 0x30A1, 0x30FA, 0x3105, 0x312C,
        0x4E00, 0x9FA5, 0xAC00, 0xD7A3
    ]

    /** The characters above 127 that may stand further on in a name. */
    static let NAME_MORE: [UInt16] = [
        0xB7, 0xB7, 0x2D0, 0x2D1, 0x300, 0x345, 0x360, 0x361, 0x387, 0x387, 0x483, 0x486, 0x591, 0x5A1, 0x5A3, 0x5B9,
        0x5BB, 0x5BD, 0x5BF, 0x5BF, 0x5C1, 0x5C2, 0x5C4, 0x5C4, 0x640, 0x640, 0x64B, 0x652, 0x660, 0x669, 0x670, 0x670,
        0x6D6, 0x6E4, 0x6E7, 0x6E8, 0x6EA, 0x6ED, 0x6F0, 0x6F9, 0x901, 0x903, 0x93C, 0x93C, 0x93E, 0x94D, 0x951, 0x954,
        0x962, 0x963, 0x966, 0x96F, 0x981, 0x983, 0x9BC, 0x9BC, 0x9BE, 0x9C4, 0x9C7, 0x9C8, 0x9CB, 0x9CD, 0x9D7, 0x9D7,
        0x9E2, 0x9E3, 0x9E6, 0x9EF, 0xA02, 0xA02, 0xA3C, 0xA3C, 0xA3E, 0xA42, 0xA47, 0xA48, 0xA4B, 0xA4D, 0xA66, 0xA71,
        0xA81, 0xA83, 0xABC, 0xABC, 0xABE, 0xAC5, 0xAC7, 0xAC9, 0xACB, 0xACD, 0xAE6, 0xAEF, 0xB01, 0xB03, 0xB3C, 0xB3C,
        0xB3E, 0xB43, 0xB47, 0xB48, 0xB4B, 0xB4D, 0xB56, 0xB57, 0xB66, 0xB6F, 0xB82, 0xB83, 0xBBE, 0xBC2, 0xBC6, 0xBC8,
        0xBCA, 0xBCD, 0xBD7, 0xBD7, 0xBE7, 0xBEF, 0xC01, 0xC03, 0xC3E, 0xC44, 0xC46, 0xC48, 0xC4A, 0xC4D, 0xC55, 0xC56,
        0xC66, 0xC6F, 0xC82, 0xC83, 0xCBE, 0xCC4, 0xCC6, 0xCC8, 0xCCA, 0xCCD, 0xCD5, 0xCD6, 0xCE6, 0xCEF, 0xD02, 0xD03,
        0xD3E, 0xD43, 0xD46, 0xD48, 0xD4A, 0xD4D, 0xD57, 0xD57, 0xD66, 0xD6F, 0xE31, 0xE31, 0xE34, 0xE3A, 0xE46, 0xE4E,
        0xE50, 0xE59, 0xEB1, 0xEB1, 0xEB4, 0xEB9, 0xEBB, 0xEBC, 0xEC6, 0xEC6, 0xEC8, 0xECD, 0xED0, 0xED9, 0xF18, 0xF19,
        0xF20, 0xF29, 0xF35, 0xF35, 0xF37, 0xF37, 0xF39, 0xF39, 0xF3E, 0xF3F, 0xF71, 0xF84, 0xF86, 0xF8B, 0xF90, 0xF95,
        0xF97, 0xF97, 0xF99, 0xFAD, 0xFB1, 0xFB7, 0xFB9, 0xFB9, 0x20D0, 0x20DC, 0x20E1, 0x20E1, 0x3005, 0x3005, 0x302A, 0x302F,
        0x3031, 0x3035, 0x3099, 0x309A, 0x309D, 0x309E, 0x30FC, 0x30FE
    ]
}
