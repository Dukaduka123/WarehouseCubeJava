import SwiftUI
import WarehouseCubeKit

/// The loading of the approved plan as it stands, worked out once for a plan and the pallet records.
final class LoadingMemo: ObservableObject {
    private var record: PyDict? = nil
    private var pallets: PyList? = nil
    private var made: LoadingModel.Sequence? = nil
    private(set) var kinds: JMap<String, String>? = nil

    func sequence(_ r: PyDict, _ p: PyList) -> LoadingModel.Sequence? {
        if record === r, pallets === p, let seq = made {
            return seq
        }
        let seq: LoadingModel.Sequence? = calmly { try LoadingModel.sequence(r, p) }
        record = r
        pallets = p
        made = seq
        kinds = calmly { try seq?.kinds() }
        return seq
    }
}

/// Loading Mode: the approved pallet plan, one pallet at a time. A pallet counts as loaded only when
/// the loader confirms it; where it really went is recorded.
struct LoadingScreen: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var memo = LoadingMemo()

    /// The step looked at; nil follows the loading.
    @State private var at: Int? = nil
    /// What was confirmed last, said next to the button.
    @State private var said: LoadingSaid? = nil

    var body: some View {
        Group {
            if let r = record {
                if let seq = memo.sequence(r, pallets) {
                    LoadingBoard(record: r, pallets: pallets, seq: seq, kinds: memo.kinds, at: $at, said: $said)
                } else {
                    Page {
                        PlannerWhError(error: app.state.whError)
                        Callout(.DANGER, LoadingLogic.INVALID_TITLE, [LoadingLogic.INVALID_TEXT]) {
                            Button("Go to the Load Planner") { app.store.setSection("planner") }
                        }
                    }
                }
            } else {
                Page {
                    EmptyNote("list.number", LoadingLogic.NO_PLAN.title, LoadingLogic.NO_PLAN.words.a) {
                        Button("Go to the Load Planner") { app.store.setSection("planner") }
                            .buttonStyle(.main)
                    }
                }
            }
        }
        .background(Color.page)
        .onChange(of: recordId) { _ in
            at = nil
            said = nil
        }
    }

    private var record: PyDict? {
        calmly { try Docs.map(Docs.map(app.state.project, "load"), "plan") }
    }

    private var recordId: String? {
        Docs.str(record, "id")
    }

    private var pallets: PyList {
        calm(PyList()) { try Docs.list(app.state.project, "pallets") }
    }
}

/// How the last confirmation ended.
struct LoadingSaid: Equatable {
    let words: String
    let done: Bool
}

/// The parts of Loading Mode, arranged by the room there is.
struct LoadingBoard: View {
    @EnvironmentObject private var app: AppModel
    let record: PyDict
    let pallets: PyList
    let seq: LoadingModel.Sequence
    let kinds: JMap<String, String>?
    @Binding var at: Int?
    @Binding var said: LoadingSaid?

    var body: some View {
        GeometryReader { geo in
            content(geo.size.width)
        }
    }

    @ViewBuilder private func content(_ width: CGFloat) -> some View {
        if width >= 1120 {
            widest
        } else if width >= 760 {
            wide
        } else {
            narrow
        }
    }

    /// The sequence, the trailer and the pallet beside each other.
    private var widest: some View {
        HStack(spacing: 0) {
            sequenceColumn
                .frame(width: 310)
            Divider()
            VStack(alignment: .leading, spacing: 12) {
                notices
                trailer
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                LoadingStepper(seq: seq, at: $at)
            }
            .padding(16)
            Divider()
            panelColumn
                .frame(width: 384)
        }
    }

    /// The trailer over the sequence, the pallet beside them.
    private var wide: some View {
        HStack(spacing: 0) {
            VStack(spacing: 0) {
                VStack(alignment: .leading, spacing: 12) {
                    notices
                    trailer
                        .frame(minHeight: 200, idealHeight: 320, maxHeight: 380)
                    LoadingStepper(seq: seq, at: $at)
                }
                .padding(12)
                Divider()
                sequenceColumn
            }
            Divider()
            panelColumn
                .frame(width: 360)
                .sidePanel()
        }
    }

    /// For one hand: the pallet first, and the button that confirms it always under the thumb.
    private var narrow: some View {
        Page {
            notices
            LoadingProgress(seq: seq)
            LoadingPalletCard(seq: seq, at: $at)
            pictureButton
            if seq.next() != nil {
                LoadingConfirmCard(seq: seq, at: $at, said: $said, withButton: false)
            }
            VStack(alignment: .leading, spacing: 10) {
                trailer
                    .frame(height: 300)
                LoadingStepper(seq: seq, at: $at)
            }
            LoadingElsewhereCard(seq: seq, at: $at)
            LoadingMistakeCard(pallets: pallets)
            Card(title) {
                printButton
                LoadingSteps(seq: seq, at: $at)
            }
            PlannerSafetyNote()
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if seq.next() != nil {
                LoadingConfirmButton(seq: seq, at: $at, said: $said)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(Color.card)
            }
        }
    }

    // ------------------------------------------------------------------ the parts

    private var title: String {
        calm("Loading sequence") { try LoadingLogic.sequenceTitle(record) }
    }

    /// Only on a device with a camera to take along.
    @ViewBuilder private var pictureButton: some View {
        #if os(iOS)
        PalletPhotoButton(record: record, seq: seq, at: $at)
        #endif
    }

    private var printButton: some View {
        Button {
            app.store.printPallets("loading")
        } label: {
            Label("Print", systemImage: "printer")
        }
        .buttonStyle(.outline)
    }

    private var sequenceColumn: some View {
        VStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .firstTextBaseline) {
                    Text(title)
                        .font(.heading)
                        .accessibilityAddTraits(.isHeader)
                    Spacer(minLength: 8)
                    printButton
                }
                LoadingProgress(seq: seq)
            }
            .padding(12)
            Divider()
            ScrollViewReader { proxy in
                ScrollView {
                    LoadingSteps(seq: seq, at: $at)
                        .padding(8)
                }
                .onAppear { reveal(proxy) }
                .onChange(of: currentNumber) { _ in reveal(proxy) }
            }
        }
    }

    private var currentNumber: Int {
        seq.numberOf(seq.current(at))
    }

    private func reveal(_ proxy: ScrollViewProxy) {
        if currentNumber > 0 {
            proxy.scrollTo(currentNumber)
        }
    }

    private var panelColumn: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                LoadingPalletCard(seq: seq, at: $at)
                pictureButton
                if seq.next() != nil {
                    LoadingConfirmCard(seq: seq, at: $at, said: $said, withButton: true)
                }
                LoadingElsewhereCard(seq: seq, at: $at)
                LoadingMistakeCard(pallets: pallets)
                PlannerSafetyNote()
            }
            .padding(12)
        }
        .scrollDismissesKeyboard(.interactively)
    }

    private var trailer: some View {
        let upTo: Double? = calmly { try seq.shownStep(at) }
        let marked: Int? = calmly { try PalletScene.step(seq.viewed(at)) }
        let done: Bool = calm(false) { try seq.viewed(at).map { try seq.isLoaded($0) } ?? false }
        let beingLoaded: Int? = done ? nil : marked
        return PalletTrailerView(record, pallets, upTo, marked, kinds) { step in
            let label: String? = PlannerDoing.label(record, step)
            at = calmly { try seq.pick(label) }
        }
        .current(beingLoaded)
        .clipShape(RoundedRectangle(cornerRadius: 5))
    }

    @ViewBuilder private var notices: some View {
        PlannerWhError(error: app.state.whError)
        if app.state.wh == nil && app.state.whError == nil {
            // until the answer is there, no warning does not mean that there is none
            Callout(.INFO, "Checking whether the plan still stands…", ["Wait for this before you confirm a pallet."])
        }
        if calm(true, { try LoadingLogic.invalid(record) }) {
            Callout(.DANGER, LoadingLogic.INVALID_TITLE, [LoadingLogic.INVALID_TEXT])
        }
        if let words: String = calmly({ try LoadingLogic.reviewText(app.state.wh) }) {
            Callout(.WARNING, LoadingLogic.REVIEW_TITLE, [words]) {
                Button("Replan in the Load Planner") { app.store.setSection("planner") }
            }
        }
    }
}
