import SwiftUI
import WarehouseCubeKit

/// The freight that was left behind: the first records in the panel, all of them in a list of their own.
struct TruckUnplacedCard: View {
    @EnvironmentObject private var app: AppModel
    @State private var memo = TruckMemo<JList<ResultsModel.UnplacedRow>>()
    @State private var listOpen: Bool = false
    private let plan: PyDict
    private let several: Bool
    private static let FEW: Int = 6

    init(plan: PyDict, several: Bool) {
        self.plan = plan
        self.several = several
    }

    var body: some View {
        let rows: JList<ResultsModel.UnplacedRow> = self.rows
        let total: Double = ResultsModel.unplacedTotal(rows)
        TruckResultsCard(ResultsModel.unplacedTitle(several), TruckLogic.unplacedPill(total), TruckLogic.unplacedTone(total)) {
            if rows.isEmpty() {
                Text("No freight was left behind.")
                    .font(.sm)
                    .foregroundStyle(Color.faded)
            } else {
                ForEach(Array(rows.a.prefix(TruckUnplacedCard.FEW)), id: \.key) { row in
                    TruckUnplacedLine(row: row)
                    Divider()
                }
                if rows.size() > TruckUnplacedCard.FEW {
                    TruckWideButton(title: "Show all " + Format.plural(rows.size(), "record"), symbol: "list.bullet") { listOpen = true }
                }
            }
        }
        .sheet(isPresented: $listOpen) {
            TruckUnplacedList(title: ResultsModel.unplacedTitle(several), rows: rows) { listOpen = false }
        }
    }

    private var rows: JList<ResultsModel.UnplacedRow> {
        let project: PyDict = app.state.project
        let length: String = app.lengthUnit
        let weight: String = app.weightUnit
        let from: [AnyObject?] = [plan, truckObject(project, "lines"), truckObject(project, "remaining")]
        return memo.get(from, (several ? "all|" : "one|") + length + "|" + weight) {
            calm(JList<ResultsModel.UnplacedRow>()) {
                try ResultsModel.unplacedRows(plan, truckMaps(project, "lines"), truckMaps(project, "remaining"), several, length, weight)
            }
        }
    }
}

/// One record that was left behind: what it is, how many, how large, and why.
struct TruckUnplacedLine: View {
    let row: ResultsModel.UnplacedRow

    var body: some View {
        // SKU, description, quantity left, size, weight, why
        let texts: [String] = TruckLogic.unplacedTexts(row).a
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline) {
                Text(texts[0])
                    .font(.smMedium)
                Spacer(minLength: 8)
                Text(texts[2] + " left")
                    .font(.sm)
                    .monospacedDigit()
            }
            if !texts[1].isEmpty {
                Text(texts[1])
                    .font(.xs)
            }
            Text(texts[3] + " · " + texts[4])
                .font(.xs)
                .monospacedDigit()
                .foregroundStyle(Color.faded)
            if !texts[5].isEmpty {
                Text(texts[5])
                    .font(.xs)
                    .foregroundStyle(Color.faded)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// All records that were left behind.
struct TruckUnplacedList: View {
    let title: String
    let rows: JList<ResultsModel.UnplacedRow>
    let close: () -> Void

    var body: some View {
        NavigationStack {
            List {
                ForEach(rows.a, id: \.key) { row in
                    TruckUnplacedLine(row: row)
                }
                .listRowBackground(Color.card)
            }
            .listGround()
            .navigationTitle(title)
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done", action: close)
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 520, idealWidth: 640, minHeight: 420, idealHeight: 600)
        #endif
    }
}
