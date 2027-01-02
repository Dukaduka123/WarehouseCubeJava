import SwiftUI
import WarehouseCubeKit

/// The airbags of the plan on screen. The two widths and the answer are kept while the app runs;
/// neither the preferences nor the project file hold them.
final class PlannerAirbags: ObservableObject {
    static let shared = PlannerAirbags()

    /// The widths that are in use, when the user chose other ones than usual (cm).
    @Published private var minTyped: Double? = nil
    @Published private var maxTyped: Double? = nil
    /// What was typed and is not a range yet, together with the other width.
    @Published private var minTried: Double? = nil
    @Published private var maxTried: Double? = nil

    @Published private var answer: PyDict? = nil
    private var widest: Double? = nil
    private var answerFor: PyDict? = nil
    private var asked: Asked? = nil

    private final class Asked {
        let record: PyDict
        let min: Double
        let max: Double

        init(_ record: PyDict, _ min: Double, _ max: Double) {
            self.record = record
            self.min = min
            self.max = max
        }
    }

    func minCm(_ lengthUnit: String) -> Double {
        calm(10.0) { try PlannerLogic.airbagMinCm(minTyped, lengthUnit) }
    }

    func maxCm(_ lengthUnit: String) -> Double {
        calm(45.0) { try PlannerLogic.airbagMaxCm(maxTyped, lengthUnit) }
    }

    func error(_ lengthUnit: String) -> String? {
        calmly { try PlannerLogic.airbagError(minTried ?? minCm(lengthUnit), maxTried ?? maxCm(lengthUnit)) }
    }

    func typeMin(_ v: Double?, _ lengthUnit: String) {
        minTried = v
        take(lengthUnit)
    }

    func typeMax(_ v: Double?, _ lengthUnit: String) {
        maxTried = v
        take(lengthUnit)
    }

    private func take(_ lengthUnit: String) {
        let low: Double = minTried ?? minCm(lengthUnit)
        let high: Double = maxTried ?? maxCm(lengthUnit)
        guard PlannerModel.airbagRange(low, high) else {
            return
        }
        if calm(false, { try PlannerLogic.airbagRangeTaken(low, high, minCm(lengthUnit), maxCm(lengthUnit)) }) {
            minTyped = low
            maxTyped = high
        }
        minTried = nil
        maxTried = nil
    }

    /// The airbags that were worked out for this plan; nil until they are there, and when there are none.
    func of(_ record: PyDict) -> PyDict? {
        calmly { try PlannerLogic.airbagsFor(record, answerFor, answer) }
    }

    /// What to say when the plan has none; nil until that is known.
    func none(_ record: PyDict, _ lengthUnit: String) -> PalletsLogic.EmptyText? {
        calmly { try PlannerLogic.airbagsNone(record, answerFor, answer, widest, lengthUnit) }
    }

    /// Ask for the airbags of a plan, once for a plan and a pair of widths. An answer that came too late is dropped.
    func ask(_ store: Store, _ record: PyDict, _ pending: Bool, _ lengthUnit: String) {
        let low: Double = minCm(lengthUnit)
        let high: Double = maxCm(lengthUnit)
        if let a = asked, a.record === record, a.min == low, a.max == high {
            return
        }
        guard let request: PyDict = calmly({ try PlannerLogic.airbagsRequest(record, pending, low, high) }) else {
            return
        }
        let mark = Asked(record, low, high)
        asked = mark
        store.api().call("wh_airbags", request).thenRun { [weak self] (found: PyDict) throws -> Void in
            guard let me = self, me.asked === mark else {
                return
            }
            let bags: PyDict? = try Docs.map(found, "airbags")
            me.answerFor = record
            me.widest = calmly { try PlannerModel.hasAirbags(bags) ? nil : PlannerLogic.airbagWidest(record, low) }
            me.answer = bags
        }.rescue { [weak self] (e: Error) throws -> Void in
            guard let me = self, me.asked === mark else {
                return
            }
            me.answerFor = nil
            me.answer = nil
            _ = store.toasts().error("The airbags could not be worked out", UiApi.errorText(e))
        }
    }
}

/// What the airbags are asked for: another value means asking again.
struct PlannerAirbagKey: Equatable {
    let record: ObjectIdentifier
    let pending: Bool
    let min: Double
    let max: Double
}

/// The airbags one by one, and what the list is and is not.
struct PlannerAirbagList: View {
    let airbags: PyDict
    let lengthUnit: String

    var body: some View {
        Card("Airbags") {
            if let large: String = calmly({ try PlannerModel.airbagLarge(airbags) }) {
                Label(large, systemImage: Tone.WARNING.symbol)
                    .font(.sm)
                    .foregroundStyle(Tone.WARNING.color)
            }
            LazyVStack(alignment: .leading, spacing: 10) {
                ForEach(Array(bags.enumerated()), id: \.offset) { item in
                    row(item.element)
                }
            }
            Text(PlannerModel.AIRBAG_NOTE)
                .font(.xs)
                .foregroundStyle(Color.faded)
        }
    }

    private var bags: [PyDict] {
        calm([]) { try Docs.maps(airbags, "bags").a }
    }

    private func row(_ bag: PyDict) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Text(Docs.str(bag, "id", ""))
                .font(.sm)
                .monospacedDigit()
                .foregroundStyle(Color.faded)
                .frame(minWidth: 28, alignment: .leading)
            VStack(alignment: .leading, spacing: 2) {
                Text(calm("") { try PlannerModel.airbagWhere(bag) })
                    .font(.smMedium)
                Text(calm("") { try PlannerModel.airbagLine(bag, lengthUnit) })
                    .font(.xs)
                    .foregroundStyle(Color.faded)
            }
        }
        .accessibilityElement(children: .combine)
    }
}
