import Foundation
import Measure
import WarehouseCubeKit

/// What a scan is for.
enum ScanTarget {
    case new
    /// The label of a pallet.
    case pallet(String)
    /// The identifier of a freight line, and what it is called.
    case line(String, String)
}

/// Takes the confirmed sizes of the scanner into the project of this app: what the desktop program
/// does with them when a phone sends them (Java: `PhoneLink`), with the same rules and, but for the
/// words about "the desktop", the same sentences. Main thread only.
final class ScanDesk: ScanReceiver {
    /// The smallest and the largest side a scanned size may have, in centimetres.
    private static let minSideCm = 1.0
    private static let maxSideCm = 400.0

    private let store: Store
    private let target: ScanTarget

    init(_ store: Store, _ target: ScanTarget) {
        self.store = store
        self.target = target
    }

    private struct Refusal: Error {
        let why: String

        init(_ why: String) {
            self.why = why
        }
    }

    private struct Size {
        let length: Double
        let width: Double
        let height: Double
    }

    var lengthUnit: String {
        let unit = calm("in") { try Store.lengthUnit(self.store.get()) }
        return unit == "mm" ? "cm" : unit                  // the scanner has no millimetres
    }

    // ------------------------------------------------------------------ what the scanner asks for

    func addBox(name: String, code: String, quantity: Int, measurement: Measurement, completion: @escaping (ScanAnswer) -> Void) {
        do {
            let words = try add(name, code, quantity, try ScanDesk.size(measurement))
            completion(ScanAnswer(ok: true, message: words, review: false))
        } catch {
            completion(ScanDesk.refused(error))
        }
    }

    func measurePallet(label: String, measurement: Measurement, check: Bool, completion: @escaping (ScanAnswer) -> Void) {
        do {
            let size = try ScanDesk.size(measurement)
            switch target {
            case .pallet(let pallet):
                try measure(pallet, size, check, completion)
            case .line(let id, _):
                completion(ScanAnswer(ok: true, message: try fill(id, size, check), review: false))
            case .new:
                throw Refusal("The request names no pallet.")
            }
        } catch {
            completion(ScanDesk.refused(error))
        }
    }

    // ------------------------------------------------------------------ the freight list

    private func add(_ givenName: String, _ givenCode: String, _ quantity: Int, _ size: Size) throws -> String {
        let name: String = Js.trim(givenName)
        let code: String = Js.trim(givenCode)
        if name.isEmpty {
            throw Refusal("Give the box a name, so that it can be found in the freight list.")
        }
        if name.jLength() > 120 || code.jLength() > 120 {
            throw Refusal("The name is too long.")
        }
        if quantity < 1 || quantity > 9999 {
            throw Refusal("The quantity is a whole number from 1 to 9999.")
        }
        let how: String = "Measured with WarehouseCube Scan on " + ScanDesk.today() + "."
        let fields: PyDict = Docs.of("name", name, "sku", code, "description", how,
                                     "length_cm", size.length, "width_cm", size.width, "height_cm", size.height,
                                     "weight_kg", nil, "quantity", quantity)
        let dims: String = try dimsText(size)
        let plan: Bool = try hasPlan()
        store.addLine(Project.newLine(fields))
        var words: String = name + " is added to the freight list: " + dims + ", weight not known"
        if quantity > 1 {
            words += ", " + String(quantity) + " pieces"
        }
        words += ". "
        words += plan ? "It is not in the loading plan: the plan has to be made again to take it in." : "It will be in the next loading plan."
        return words
    }

    private func fill(_ id: String, _ size: Size, _ check: Bool) throws -> String {
        let lines: JList<PyDict> = try Docs.maps(store.get().project, "lines")
        guard let line = Docs.byKey(lines, "id", id) else {
            throw Refusal("The freight line this scan was for is not in the freight list any more.")
        }
        let title: String = FreightNaming.title(lines, line)
        let dims: String = try dimsText(size)
        if check {
            return "Length, width and height of " + title + " will be " + dims + "."
        }
        // exactly what typing into the three cells of the freight table does
        store.updateLine(id, Docs.of("length_cm", size.length, "width_cm", size.width, "height_cm", size.height))
        return "Length, width and height of " + title + " are filled in: " + dims + "."
    }

    // ------------------------------------------------------------------ a pallet

    private func measure(_ label: String, _ size: Size, _ check: Bool, _ completion: @escaping (ScanAnswer) -> Void) throws {
        let s: AppState = store.get()
        if s.whJob != nil {
            throw Refusal("The program is calculating. Try again when it has finished.")
        }
        let pallets: JList<PyDict> = try Docs.maps(s.project, "pallets")
        guard let pallet = Docs.byKey(pallets, "label", label) else {
            throw Refusal(label + " is not a pallet of the project any more.")
        }
        if Vals.truthy(pallet, "loaded") {
            throw Refusal(label + " is recorded as loaded. A pallet is measured before it is loaded.")
        }
        // exactly what the measured fields of the Pallets screen send; a weight from the scale stays
        let before: PyDict? = try Docs.map(pallet, "measured")
        let measured: PyDict = Docs.of("length_cm", size.length, "width_cm", size.width, "height_cm", size.height,
                                       "gross_kg", before?.get("gross_kg"))
        let action: PyDict = Docs.of("type", "pallet_update", "label", label, "patch", Docs.of("measured", measured))
        let dims: String = try dimsText(size)
        let plan: Bool = try hasPlan()
        if check {
            ask(action, label, dims, plan, completion)
        } else {
            record(action, label, dims, plan, completion)
        }
    }

    /// Only what would happen: the backend carries it out on a copy, and the copy is thrown away.
    private func ask(_ action: PyDict, _ label: String, _ dims: String, _ plan: Bool, _ completion: @escaping (ScanAnswer) -> Void) {
        let asked: Promise<PyDict> = store.api().whApply(UiApi.whProject(store.get().project), action)
        asked.thenRun { (answer: PyDict) throws -> Void in
            let review: PyDict? = try Docs.map(answer, "review")
            var words: String = "Size of " + label + ": " + dims + "."
            if plan {
                words += " " + (try ScanDesk.reviewSentence(review, false))
            }
            completion(ScanAnswer(ok: true, message: words, review: plan && Vals.truthy(review, "needs_review")))
        }.rescue { (e: Error) -> Void in
            completion(ScanDesk.refused(e))
        }
    }

    private func record(_ action: PyDict, _ label: String, _ dims: String, _ plan: Bool, _ completion: @escaping (ScanAnswer) -> Void) {
        let store: Store = self.store
        store.whActTold(action).thenRun { (outcome: Store.WhOutcome) throws -> Void in
            if !outcome.done {
                let said: String = outcome.message ?? ""
                completion(ScanAnswer(ok: false, message: said.isEmpty ? "The program did not record it." : said, review: false))
                return
            }
            var words: String = "The measured size of " + label + " is recorded: " + dims + "."
            var needs: Bool = false
            // it is recorded, whatever the plan says to it: a review that cannot be read is no refusal
            if plan, let review = calmly({ try Docs.map(store.get().wh, "review") }) {
                needs = Vals.truthy(review, "needs_review")
                words += " " + calm("") { try ScanDesk.reviewSentence(review, true) }
            }
            completion(ScanAnswer(ok: true, message: words, review: needs))
        }.rescue { (e: Error) -> Void in
            completion(ScanDesk.refused(e))
        }
    }

    // ------------------------------------------------------------------ helpers

    /// What the plan says to a change, in a sentence for the loader. (Java: `PhoneLink.reviewSentence`.)
    private static func reviewSentence(_ review: PyDict?, _ done: Bool) throws -> String {
        if Vals.truthy(review, "needs_review") {
            let start: String = done ? "The plan now needs review before loading goes on: " : "The plan will need review before loading goes on: "
            return start + (try LoadingModel.reviewText(review))
        }
        return done ? "The approved plan stands as it is." : "The approved plan stands as it is with this size."
    }

    private func hasPlan() throws -> Bool {
        return try Docs.map(Docs.map(store.get().project, "load"), "plan") != nil
    }

    private func dimsText(_ size: Size) throws -> String {
        return try Units.formatDims(size.length, size.width, size.height, Store.lengthUnit(store.get()))
    }

    /// The three sides in centimetres, to a tenth of a millimetre, or why they are no size of a box.
    private static func size(_ m: Measurement) throws -> Size {
        return Size(length: try side(m.length), width: try side(m.width), height: try side(m.height))
    }

    private static func side(_ meters: Double) throws -> Double {
        if !meters.isFinite {
            throw Refusal("Length, width and height are needed: all three.")
        }
        let cm: Double = jRint(meters * 10000) / 100
        if cm < minSideCm || cm > maxSideCm {
            let least: String = Units.tidy(minSideCm)
            let most: String = Units.tidy(maxSideCm)
            throw Refusal("A side of " + Units.tidy(cm, 1) + " cm cannot be right: a scanned size is between " + least + " and " + most + " cm.")
        }
        return cm
    }

    /// The date where the device is: "2026-12-31".
    private static func today() -> String {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian)
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f.string(from: Date())
    }

    private static func refused(_ e: Error) -> ScanAnswer {
        let why: String = (e as? Refusal)?.why ?? UiApi.errorText(e)
        return ScanAnswer(ok: false, message: why, review: false)
    }
}
