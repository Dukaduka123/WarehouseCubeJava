import SwiftUI
import WarehouseCubeKit

/// One pallet with its boxes, built up to a step. `title` is what VoiceOver calls the picture. (Java: PalletViewer)
struct PalletBoxesView: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var stage = ViewerStage()
    @StateObject private var drawn = ViewerPalletBoxes()
    @State private var selected: Int?
    private let scene: PalletScene.Pallet
    private let upTo: Int?
    private let title: String

    init(_ scene: PalletScene.Pallet, _ upTo: Int?, _ title: String) {
        self.scene = scene
        self.upTo = upTo
        self.title = title
    }

    var body: some View {
        drawn.take(scene)
        return ViewerPanel(stage: stage, feed: feed, label: title, onSelect: { step in selected = step })
            .onChange(of: drawn.version) { _ in selected = nil }
    }

    private var feed: ViewerFeed {
        var f = ViewerFeed(app.state)
        f.truck = drawn.truck
        f.lines = calm(f.lines) { try Docs.maps(app.state.project, "lines") }
        f.placements = drawn.placements
        f.upTo = Double(upTo ?? drawn.placements.size())
        f.selected = selected.map { Double($0) }
        f.inspectorOn = false
        f.pallet = true
        return f
    }
}

/// Holds on to what is drawn while the same pallet is worked out again: only another content is drawn anew.
private final class ViewerPalletBoxes: ObservableObject {
    private var last: PalletScene.Pallet?
    private var content = ""
    private(set) var truck: PyDict?
    private(set) var placements = JList<PyDict>()
    private(set) var version = 0

    func take(_ scene: PalletScene.Pallet) {
        if last === scene {
            return
        }
        last = scene
        var now = ""
        ViewerPalletBoxes.write(scene.truck, &now)
        ViewerPalletBoxes.write(scene.placements, &now)
        if now == content {
            return
        }
        content = now
        version += 1
        truck = scene.truck
        placements = calm(JList<PyDict>()) { try Docs.maps(scene.placements) }
    }

    /// The content of a document as text, to compare it.
    private static func write(_ value: Any?, _ out: inout String) {
        guard let v = jValue(value) else {
            out += "null,"
            return
        }
        if let map = v as? PyDict {
            out += "{"
            for (key, inner) in map {
                out += key + ":"
                write(inner, &out)
            }
            out += "}"
        } else if let list = v as? AnyJList {
            out += "["
            for inner in list.anyItems() {
                write(inner, &out)
            }
            out += "]"
        } else {
            out += "\(v),"
        }
    }
}

/// The trailer with the pallets of a plan: every pallet as its deck and the boxes on it, coloured by what
/// it is right now. `selected` and `onPick` speak of steps of the loading sequence. (Java: PalletTrailer)
struct PalletTrailerView: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var stage = ViewerStage()
    @StateObject private var drawn = ViewerPalletTrailer()
    private let record: PyDict
    private let pallets: PyList
    private let upTo: Double?
    private let selected: Int?
    private let kinds: JMap<String, String>?
    private let onPick: ((Int?) -> Void)?
    private var bags: JList<PyDict>?
    private var now: Int?

    init(_ record: PyDict, _ pallets: PyList, _ upTo: Double?, _ selected: Int?, _ kinds: JMap<String, String>?, _ onPick: ((Int?) -> Void)?) {
        self.record = record
        self.pallets = pallets
        self.upTo = upTo
        self.selected = selected
        self.kinds = kinds
        self.onPick = onPick
    }

    /// The airbags drawn with the plan: solid boxes of their own, named in the legend, counted apart and
    /// numbered while the labels are on. Nil or empty: none.
    func airbags(_ bags: JList<PyDict>?) -> PalletTrailerView {
        var copy = self
        copy.bags = bags
        return copy
    }

    /// The step being loaded now; nil for none.
    func current(_ step: Int?) -> PalletTrailerView {
        var copy = self
        copy.now = step
        return copy
    }

    var body: some View {
        let deck: Double = calm(0) { Docs.num(try Docs.map(app.state.project, "pallet_settings"), "deck_height_cm", 0) }
        calm(()) { try drawn.take(record, pallets, deck, kinds, bags) }
        return ViewerPanel(stage: stage, feed: feed, label: "3D view of the trailer with pallets", onSelect: pick)
    }

    private var feed: ViewerFeed {
        var f = ViewerFeed(app.state)
        let plan: PyDict? = calmly { try Docs.map(record, "plan") }
        f.truck = calmly { try Docs.map(plan, "truck") }
        f.lines = calm(f.lines) { try Docs.maps(plan, "lines") }
        f.placements = drawn.parts
        f.upTo = calm(0) { try PalletScene.shownUpTo(upTo, record, drawn.bags) }
        f.current = now.map { Double($0) }
        f.selected = selected.map { Double($0) }
        f.loadLength = calmly { Docs.num(try Docs.map(plan, "summary"), "load_length_cm") }
        f.inspectorOn = false
        f.paint = drawn.paint
        f.frames = drawn.scene
        f.marks = drawn.marks
        f.airbags = !drawn.bags.isEmpty()
        return f
    }

    /// Only units of the plan can be picked: an airbag is none.
    private func pick(_ step: Int?) {
        guard let s = step, drawn.scene?.byStep.get(s) != nil else {
            onPick?(nil)
            return
        }
        onPick?(s)
    }
}

/// The parts of the trailer, their colours and the marks, each worked out again only when what it follows from changed.
private final class ViewerPalletTrailer: ObservableObject {
    private var record: PyDict?
    private var pallets: [PyDict] = []
    private var deck: Double = 0
    private var kinds: [String: String]?
    private var given: [PyDict] = []

    private(set) var scene: PalletScene.Trailer?
    private(set) var parts = JList<PyDict>()
    private(set) var marks = JList<SceneData.SceneTag>()
    private(set) var paint: ViewerPaint?
    private(set) var bags = PyList()

    func take(_ record: PyDict, _ pallets: PyList, _ deck: Double, _ kinds: JMap<String, String>?, _ bags: JList<PyDict>?) throws {
        let list: [PyDict] = try Docs.maps(pallets).a
        let wanted: [PyDict] = bags?.a ?? []
        var names: [String: String]?
        if let k = kinds {
            var plain: [String: String] = [:]
            for (label, kind) in k {
                plain[label] = kind
            }
            names = plain
        }

        let otherScene: Bool = scene == nil || self.record !== record || self.deck != deck || !ViewerPalletTrailer.same(self.pallets, list)
        let otherBags: Bool = !ViewerPalletTrailer.same(given, wanted)
        if !otherScene && !otherBags && names == self.kinds {
            return
        }
        let whole: PalletScene.Trailer
        if otherScene {
            whole = try PalletScene.trailer(record, pallets, deck)
        } else {
            whole = try jNeed(scene)
        }
        if otherScene || otherBags {
            let next = PyList()
            for bag in wanted {
                next.add(bag)
            }
            parts = try Docs.maps(PalletScene.drawnParts(whole, next))
            marks = try PalletScene.airbagMarks(next)
            self.bags = next
        }
        paint = try PalletScene.paint(record, kinds, whole, !wanted.isEmpty)
        scene = whole
        self.record = record
        self.pallets = list
        self.deck = deck
        self.kinds = names
        given = wanted
    }

    /// The same documents in the same order.
    private static func same(_ a: [PyDict], _ b: [PyDict]) -> Bool {
        return a.count == b.count && zip(a, b).allSatisfy { $0 === $1 }
    }
}
