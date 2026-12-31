import AVFoundation
import ImageIO
import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers
import WarehouseCubeKit

// The picture guide: a picture of the open truck with the boxes of the plan drawn into their places,
// one step at a time. The picture stays in the app's memory and goes nowhere by itself.

// ---------------------------------------------------------------------- what is loaded

/// One step of a plan as the guide shows it.
struct PhotoStep {
    /// The boxes that go in with this step: one, or a stack of two pallets.
    let boxes: [Coords.Box]
    let color: Color
}

/// The words for the step on screen.
struct PhotoWords {
    var step: String = ""
    var title: String = ""
    var text: String = ""
    var facts: String = ""
    var notes: [String] = []
}

/// A plan as the guide needs it.
struct PhotoPlan {
    /// Of the truck: a picture belongs to it.
    let key: String
    let truckName: String
    let room: TruckPhoto.Room
    let steps: [PhotoStep]
    /// The step on screen, from 0.
    let at: Int
    let words: PhotoWords
    let go: (Int) -> Void
}

// ---------------------------------------------------------------------- the picture

/// A picture with the corners marked in it, in pixels of the picture.
struct PhotoShot {
    let image: UIImage
    /// The focal length the picture tells, as on 35 mm film.
    let film: Double?
    var door: [TruckPhoto.Spot]
    var front: [TruckPhoto.Spot]?
    var marked: Bool = false

    init(image: UIImage, film: Double?) {
        self.image = image
        self.film = film
        let w: Double = Double(image.size.width)
        let h: Double = Double(image.size.height)
        door = [TruckPhoto.Spot(w * 0.15, h * 0.2), TruckPhoto.Spot(w * 0.85, h * 0.2),
                TruckPhoto.Spot(w * 0.85, h * 0.8), TruckPhoto.Spot(w * 0.15, h * 0.8)]
    }

    var size: CGSize {
        return image.size
    }

    func fit(_ room: TruckPhoto.Room) -> TruckPhoto.Fit? {
        return TruckPhoto.fit(room, Double(size.width), Double(size.height), film, door, front)
    }

    /// Upright, one point to a pixel, and no larger than the screen can use.
    static func prepared(_ from: UIImage) -> UIImage {
        let pixels = CGSize(width: from.size.width * from.scale, height: from.size.height * from.scale)
        let k: CGFloat = Swift.min(1, 3000 / Swift.max(pixels.width, pixels.height, 1))
        let size = CGSize(width: (pixels.width * k).rounded(), height: (pixels.height * k).rounded())
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).image { _ in
            from.draw(in: CGRect(origin: .zero, size: size))
        }
    }

    static func film(_ properties: [String: Any]?) -> Double? {
        let exif = properties?[kCGImagePropertyExifDictionary as String] as? [String: Any]
        return (exif?[kCGImagePropertyExifFocalLenIn35mmFilm as String] as? NSNumber)?.doubleValue
    }
}

/// The pictures taken since the app was started, by truck, so that closing the guide loses none.
private final class PhotoShelf {
    static let shared = PhotoShelf()
    var shots: [String: PhotoShot] = [:]
}

// ---------------------------------------------------------------------- the way in

/// Opens the guide for the truck plan on screen.
struct TruckPhotoButton: View {
    @EnvironmentObject private var app: AppModel
    let panel: CenterLogic.Panel
    @State private var open = false

    var body: some View {
        PhotoButton(open: $open)
            .disabled(panel.running || panel.outdated || panel.invalid || panel.placements.isEmpty())
            .fullScreenCover(isPresented: $open) {
                PhotoGuide(plan: plan)
            }
    }

    private var plan: PhotoPlan? {
        guard let made = panel.plan, let truck = panel.truck,
              let room = calmly({ try TruckPhoto.Room.of(truck) }) else {
            return nil
        }
        let lines: JList<PyDict> = calm(JList<PyDict>()) { try Docs.maps(made, "lines") }
        let colors: WarehouseCubeKit.Colors.ColorScheme? = calmly {
            try WarehouseCubeKit.Colors.colorScheme(lines, panel.placements, "sku", app.state.resolvedTheme)
        }
        let steps: [PhotoStep] = panel.placements.a.map { p in
            let box: Coords.Box? = calmly { try TruckPhoto.box(p) }
            return PhotoStep(boxes: box.map { [$0] } ?? [], color: colors.map { Color(hex: $0.colorOf(p)) } ?? Color.brand)
        }
        var words = PhotoWords()
        if let i = calmly({ try CenterLogic.instructions(app.state, made, panel.placements) }) {
            words.step = i.stepText
            words.title = i.product + " · " + i.unit
            words.text = i.text
            words.facts = i.dims + " · " + i.weight
            words.notes = i.notes.a + (i.blocked.map { [$0] } ?? [])
        }
        return PhotoPlan(key: Docs.str(truck, "id", ""), truckName: Docs.str(truck, "name", ""), room: room, steps: steps,
                         at: CenterLogic.instructionStep(app.state.upTo, steps.count) - 1, words: words) { step in
            calm(()) { try CenterLogic.go(app.store, step + 1) }
        }
    }
}

/// Opens the guide for the pallets of Loading Mode.
struct PalletPhotoButton: View {
    @EnvironmentObject private var app: AppModel
    let record: PyDict
    let seq: LoadingModel.Sequence
    @Binding var at: Int?
    @State private var open = false

    var body: some View {
        PhotoButton(open: $open)
            .disabled(seq.total() == 0 || calm(true) { try LoadingLogic.invalid(record) })
            .fullScreenCover(isPresented: $open) {
                PhotoGuide(plan: plan)
            }
    }

    private var plan: PhotoPlan? {
        let made: PyDict? = calmly { try Docs.map(record, "plan") }
        guard let truck = calmly({ try Docs.map(made, "truck") }), let room = calmly({ try TruckPhoto.Room.of(truck) }) else {
            return nil
        }
        var places: [Int: Coords.Box] = [:]
        for p in calm(JList<PyDict>(), { try Docs.maps(made, "placements") }).a {
            if let step = calmly({ try PalletScene.step(p) }), let box = calmly({ try TruckPhoto.box(p) }) {
                places[step] = box
            }
        }
        let units: [PyDict] = calm(JList<PyDict>()) { try Docs.maps(seq.steps()) }.a
        let steps: [PhotoStep] = units.map { u in
            let top: PyDict? = calmly { try seq.topOf(u) }
            let boxes: [Coords.Box] = [u, top].compactMap { x in
                calmly { try PalletScene.step(x) }.flatMap { places[$0] }
            }
            return PhotoStep(boxes: boxes, color: Color(hex: "#338ced"))
        }
        let current: PyDict? = seq.current(at) ?? units.last
        let number: Int = Swift.max(1, seq.numberOf(current))
        var words = PhotoWords()
        words.step = "Step " + String(number) + " of " + String(units.count)
        if let u = current {
            words.title = Docs.str(u, "label", "")
            words.text = calm("") { try WhLabels.positionText(u, app.lengthUnit) }
            words.facts = calm("") { try seq.dimsLine(u, app.lengthUnit) } + "\n" + calm("") { try seq.grossLine(u, app.weightUnit) }
            words.notes = calmly { try LoadingLogic.ridingText(seq, u) }.map { [$0] } ?? []
        }
        return PhotoPlan(key: Docs.str(truck, "id", ""), truckName: Docs.str(truck, "name", ""), room: room, steps: steps,
                         at: number - 1, words: words) { step in
            if step >= 0 && step < units.count {
                at = calmly { try seq.pick(Docs.str(units[step], "label")) }
            }
        }
    }
}

private struct PhotoButton: View {
    @Binding var open: Bool

    var body: some View {
        Button {
            open = true
        } label: {
            Label("Show it in a picture of the truck", systemImage: "camera.viewfinder")
        }
        .buttonStyle(.outline)
        #if DEBUG
        .onAppear {
            if Look.value("PHOTO") != nil {
                open = true
            }
        }
        #endif
    }
}

// ---------------------------------------------------------------------- the guide

/// Take a picture, mark the door, load by the picture.
private struct PhotoGuide: View {
    let plan: PhotoPlan?
    @Environment(\.dismiss) private var dismiss
    @State private var shot: PhotoShot? = nil
    @State private var taking = false
    @State private var choosing = false
    @State private var problem: String? = nil

    var body: some View {
        VStack(spacing: 0) {
            bar
            Rectangle().fill(Color.line).frame(height: 1)
            if let p = plan {
                content(p)
            } else {
                EmptyNote("camera.viewfinder", "No plan to show", ["The truck has no sizes, or its plan is gone."])
                Spacer(minLength: 0)
            }
        }
        .background(Color.page.ignoresSafeArea())
        .themed()
        .fullScreenCover(isPresented: $taking) {
            PhotoCamera { image, film in
                taking = false
                take(image, film)
            }
            .ignoresSafeArea()
        }
        .sheet(isPresented: $choosing) {
            PhotoLibrary { data in
                choosing = false
                choose(data)
            }
            .ignoresSafeArea()
        }
        .onAppear(perform: begin)
    }

    private var bar: some View {
        HStack(spacing: 8) {
            Button("Close") { dismiss() }
                .buttonStyle(.words)
            Spacer(minLength: 8)
            Text(plan?.truckName ?? "")
                .font(.heading)
                .foregroundStyle(Color.ink)
                .lineLimit(1)
            Spacer(minLength: 8)
            Menu {
                if PhotoCamera.there {
                    Button { takePicture() } label: { Label("Take a new picture", systemImage: "camera") }
                }
                Button { choosing = true } label: { Label("Choose a picture", systemImage: "photo") }
                if shot?.marked == true {
                    Button { shot?.marked = false; keep() } label: { Label("Correct the corners", systemImage: "viewfinder") }
                }
            } label: {
                Image(systemName: "ellipsis")
                    .foregroundStyle(Color.ink)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel("Picture")
        }
        .padding(.horizontal, 12)
        .frame(minHeight: 48)
        .background(Color.card.ignoresSafeArea(edges: [.top, .horizontal]))
    }

    @ViewBuilder private func content(_ p: PhotoPlan) -> some View {
        if let s = shot {
            if s.marked, let fit = s.fit(p.room) {
                PhotoLoading(plan: p, shot: s, camera: fit.camera)
            } else {
                PhotoMarking(room: p.room, shot: Binding(get: { shot ?? s }, set: { shot = $0 })) {
                    shot?.marked = true
                    keep()
                }
            }
        } else {
            start
        }
    }

    private var start: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Image(systemName: "camera.viewfinder")
                    .font(.system(size: 34))
                    .foregroundStyle(Color.brand)
                Text("See in a picture where each box goes")
                    .font(.xlMedium)
                VStack(alignment: .leading, spacing: 10) {
                    row("1.circle.fill", "Stand behind the truck with the doors open, far enough back to see the whole opening.")
                    row("2.circle.fill", "Take a picture and drag four marks onto the corners of the opening.")
                    row("3.circle.fill", "The box to load next is drawn in its place, step by step.")
                }
                if let words = problem {
                    Callout(.WARNING, "", [words])
                }
                if PhotoCamera.there {
                    Button { takePicture() } label: {
                        Label("Take a picture", systemImage: "camera").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.main)
                    .controlSize(.large)
                }
                Button { choosing = true } label: {
                    Label("Choose a picture", systemImage: "photo").frame(maxWidth: .infinity)
                }
                .buttonStyle(.outline)
                .controlSize(.large)
                Text("The picture stays on this device. Use one that was not cropped.")
                    .font(.xs)
                    .foregroundStyle(Color.faded)
            }
            .padding(20)
            .frame(maxWidth: 520, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
    }

    private func row(_ symbol: String, _ words: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Image(systemName: symbol)
                .foregroundStyle(Color.brand)
                .accessibilityHidden(true)
            Text(words)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    // ---- getting a picture

    private func begin() {
        guard shot == nil, let p = plan else {
            return
        }
        shot = PhotoShelf.shared.shots[p.key]
        #if DEBUG
        if let want = Look.value("PHOTO"), shot == nil {
            shot = PhotoTrial.shot(p.room, marked: want != "mark")
        }
        #endif
    }

    private func keep() {
        if let p = plan {
            PhotoShelf.shared.shots[p.key] = shot
        }
    }

    private func takePicture() {
        let allowed: AVAuthorizationStatus = AVCaptureDevice.authorizationStatus(for: .video)
        if allowed == .denied || allowed == .restricted {
            problem = "The app may not use the camera. Allow it in Settings, under WarehouseCube, or choose a picture you already have."
            if shot != nil {
                shot = nil
            }
            return
        }
        problem = nil
        taking = true
    }

    private func take(_ image: UIImage?, _ film: Double?) {
        guard let raw = image else {
            return
        }
        problem = nil
        shot = PhotoShot(image: PhotoShot.prepared(raw), film: film)
        keep()
    }

    private func choose(_ data: Data?) {
        guard let bytes = data else {
            return
        }
        guard let image = UIImage(data: bytes) else {
            problem = "This picture could not be read."
            shot = nil
            return
        }
        let source: CGImageSource? = CGImageSourceCreateWithData(bytes as CFData, nil)
        let told = source.flatMap { CGImageSourceCopyPropertiesAtIndex($0, 0, nil) } as? [String: Any]
        take(image, PhotoShot.film(told))
    }
}

// ---------------------------------------------------------------------- marking the corners

/// Four marks to drag onto the corners of the door opening, and four more for the front wall.
private struct PhotoMarking: View {
    let room: TruckPhoto.Room
    @Binding var shot: PhotoShot
    let done: () -> Void

    /// The mark that is dragged, and where it was when the finger came down.
    @State private var held: (index: Int, from: TruckPhoto.Spot)? = nil

    var body: some View {
        let fit: TruckPhoto.Fit? = shot.fit(room)
        return PhotoSplit {
            GeometryReader { geo in
                picture(PhotoPlace(shot.size, geo.size, 20), fit)
            }
        } panel: {
            panel(fit)
        }
    }

    private func picture(_ place: PhotoPlace, _ fit: TruckPhoto.Fit?) -> some View {
        Canvas { g, _ in
            g.draw(Image(uiImage: shot.image), in: place.frame)
            if let f = fit {
                for line in TruckPhoto.outline(f.camera, room) {
                    g.stroke(place.path(line), with: .color(.white.opacity(0.75)), style: StrokeStyle(lineWidth: 1.5, dash: [5, 4]))
                }
            }
            g.stroke(place.path(shot.door), with: .color(PhotoInk.box), lineWidth: 2)
            if let front = shot.front {
                g.stroke(place.path(front), with: .color(PhotoInk.front), lineWidth: 2)
            }
            for (i, m) in marks.enumerated() {
                let at: CGPoint = place.point(m)
                let r: CGFloat = i < 4 ? 11 : 9
                let ring = Path(ellipseIn: CGRect(x: at.x - r, y: at.y - r, width: 2 * r, height: 2 * r))
                g.fill(ring, with: .color(.black.opacity(0.25)))
                g.stroke(ring, with: .color(.black.opacity(0.6)), lineWidth: 4)
                g.stroke(ring, with: .color(i < 4 ? PhotoInk.box : PhotoInk.front), lineWidth: 2.5)
                g.fill(Path(ellipseIn: CGRect(x: at.x - 1.5, y: at.y - 1.5, width: 3, height: 3)), with: .color(.white))
            }
        }
        .background(Color.black)
        .contentShape(Rectangle())
        .gesture(drag(place))
        .overlay(alignment: glassSide(place)) {
            if let h = held {
                PhotoGlass(image: shot.image, at: marks[h.index], scale: place.scale * 3)
                    .padding(12)
            }
        }
        .accessibilityElement()
        .accessibilityLabel("Picture of the truck. Drag the marks onto the corners of the door opening.")
    }

    private var marks: [TruckPhoto.Spot] {
        return shot.door + (shot.front ?? [])
    }

    /// The enlarged spot stands away from the finger.
    private func glassSide(_ place: PhotoPlace) -> Alignment {
        guard let h = held, h.index < marks.count else {
            return .topLeading
        }
        return place.point(marks[h.index]).x < place.view.width / 2 ? .topTrailing : .topLeading
    }

    /// The nearest mark moves as far as the finger does, so that the finger need not cover it.
    private func drag(_ place: PhotoPlace) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { g in
                if held == nil {
                    let away: [CGFloat] = marks.map { m in
                        let p: CGPoint = place.point(m)
                        return hypot(p.x - g.startLocation.x, p.y - g.startLocation.y)
                    }
                    if let i = away.indices.min(by: { away[$0] < away[$1] }), away[i] < 90 {
                        held = (index: i, from: marks[i])
                    }
                }
                guard let h = held else {
                    return
                }
                let x: Double = h.from.x + Double(g.translation.width / place.scale)
                let y: Double = h.from.y + Double(g.translation.height / place.scale)
                // a corner may lie a little outside the picture
                let edge: Double = Double(14 / place.scale)
                let to = TruckPhoto.Spot(Swift.min(Double(shot.size.width) + edge, Swift.max(-edge, x)),
                                         Swift.min(Double(shot.size.height) + edge, Swift.max(-edge, y)))
                if h.index < 4 {
                    shot.door[h.index] = to
                } else {
                    shot.front?[h.index - 4] = to
                }
            }
            .onEnded { _ in held = nil }
    }

    private func panel(_ fit: TruckPhoto.Fit?) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(shot.front == nil ? "Drag the yellow marks onto the corners of the door opening"
                                   : "Now the blue marks onto the corners of the front wall")
                .font(.heading)
            Text("The dashed lines show the inside of the truck as the app sees it. They should run along the walls.")
                .font(.xs)
                .foregroundStyle(Color.faded)
            Toggle("The front wall can be seen", isOn: Binding(get: { shot.front != nil }, set: { on in
                shot.front = on ? wall(fit) : nil
            }))
            .disabled(fit == nil)
            if shot.front == nil {
                Text("Marking it too makes the places far inside fit better.")
                    .font(.xs)
                    .foregroundStyle(Color.faded)
            }
            if fit == nil {
                Callout(.WARNING, "", ["The marks do not form an opening seen from outside. Put each mark on its own corner."])
            } else if fit?.poor == true {
                Callout(.WARNING, "", ["The marks do not fit the sizes of this truck. Check the corners, and the inside and door sizes of the truck."])
            }
            Button(action: done) {
                Text("Show the boxes").frame(maxWidth: .infinity)
            }
            .buttonStyle(.main)
            .controlSize(.large)
            .disabled(fit == nil)
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    /// The marks of the front wall begin where the door says that it is.
    private func wall(_ fit: TruckPhoto.Fit?) -> [TruckPhoto.Spot]? {
        guard let f = fit else {
            return nil
        }
        let all: [TruckPhoto.Spot] = room.front.compactMap { f.camera.project($0) }
        return all.count == 4 ? all : nil
    }
}

/// A part of the picture enlarged, with a cross where the mark is.
private struct PhotoGlass: View {
    let image: UIImage
    let at: TruckPhoto.Spot
    let scale: CGFloat

    var body: some View {
        Canvas { g, room in
            let k: CGFloat = Swift.max(scale, 0.6)
            let frame = CGRect(x: room.width / 2 - CGFloat(at.x) * k, y: room.height / 2 - CGFloat(at.y) * k,
                               width: image.size.width * k, height: image.size.height * k)
            g.fill(Path(CGRect(origin: .zero, size: room)), with: .color(.black))
            g.draw(Image(uiImage: image), in: frame)
            var cross = Path()
            cross.move(to: CGPoint(x: room.width / 2, y: room.height / 2 - 18))
            cross.addLine(to: CGPoint(x: room.width / 2, y: room.height / 2 + 18))
            cross.move(to: CGPoint(x: room.width / 2 - 18, y: room.height / 2))
            cross.addLine(to: CGPoint(x: room.width / 2 + 18, y: room.height / 2))
            g.stroke(cross, with: .color(.black.opacity(0.7)), lineWidth: 3)
            g.stroke(cross, with: .color(PhotoInk.box), lineWidth: 1)
        }
        .frame(width: 132, height: 132)
        .clipShape(Circle())
        .overlay(Circle().strokeBorder(Color.white, lineWidth: 2))
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

// ---------------------------------------------------------------------- loading by the picture

/// What is drawn into the picture.
private enum PhotoShown: Hashable {
    case one
    case loaded
    case all
}

private struct PhotoLoading: View {
    let plan: PhotoPlan
    let shot: PhotoShot
    let camera: TruckPhoto.Camera

    @State private var shown: PhotoShown = .one
    /// How much the picture is enlarged, around which place.
    @State private var zoom: CGFloat = 1
    @State private var centre: CGPoint? = nil
    /// The box stays in the middle from step to step.
    @State private var follows = false
    @State private var before: (zoom: CGFloat, centre: CGPoint)? = nil

    var body: some View {
        PhotoSplit {
            GeometryReader { geo in
                picture(PhotoPlace(shot.size, geo.size, 0, zoom, centre))
            }
        } panel: {
            panel
        }
        .onChange(of: plan.at) { _ in
            if follows {
                near()
            }
        }
        #if DEBUG
        .onAppear {
            switch Look.value("PHOTO") {
            case "all": shown = .all
            case "loaded": shown = .loaded
            case "near": near()
            default: break
            }
        }
        #endif
    }

    private func picture(_ place: PhotoPlace) -> some View {
        PhotoDrawing(plan: plan, shot: shot, camera: camera, shown: shown, place: place)
            .contentShape(Rectangle())
            .gesture(MagnificationGesture()
                .onChanged { k in
                    let from = before ?? (zoom: zoom, centre: place.middle)
                    before = from
                    follows = false
                    zoom = Swift.min(12, Swift.max(1, from.zoom * k))
                    centre = from.centre
                }
                .onEnded { _ in before = nil })
            .simultaneousGesture(DragGesture(minimumDistance: 8)
                .onChanged { g in
                    if zoom > 1 {
                        let from = before ?? (zoom: zoom, centre: place.middle)
                        before = from
                        follows = false
                        centre = CGPoint(x: from.centre.x - g.translation.width / place.scale,
                                         y: from.centre.y - g.translation.height / place.scale)
                    }
                }
                .onEnded { _ in before = nil })
            .overlay(alignment: .bottomTrailing) {
                Button {
                    if zoom > 1 {
                        zoom = 1
                        centre = nil
                        follows = false
                    } else {
                        near()
                    }
                } label: {
                    Image(systemName: zoom > 1 ? "minus.magnifyingglass" : "plus.magnifyingglass")
                        .font(.system(size: 18, weight: .medium))
                        .foregroundStyle(Color.ink)
                        .frame(width: 44, height: 44)
                        .background(Color.card.opacity(0.92), in: RoundedRectangle(cornerRadius: 6))
                        .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Color.line))
                }
                .buttonStyle(.plain)
                .padding(10)
                .accessibilityLabel(zoom > 1 ? "Show the whole picture" : "Go closer to the box")
            }
            .accessibilityElement(children: .contain)
            .accessibilityLabel("Picture of the truck. " + plan.words.title + ". " + plan.words.text)
    }

    /// The box of this step large in the middle.
    private func near() {
        guard plan.steps.indices.contains(plan.at) else {
            return
        }
        let spots: [TruckPhoto.Spot] = plan.steps[plan.at].boxes.flatMap { TruckPhoto.faces(camera, $0) }.flatMap { $0.points }
        guard let x0 = spots.map({ $0.x }).min(), let x1 = spots.map({ $0.x }).max(),
              let y0 = spots.map({ $0.y }).min(), let y1 = spots.map({ $0.y }).max() else {
            return
        }
        let share: Double = Swift.max((x1 - x0) / Double(shot.size.width), (y1 - y0) / Double(shot.size.height), 0.001)
        zoom = CGFloat(Swift.min(10, Swift.max(1.5, 0.35 / share)))
        centre = CGPoint(x: (x0 + x1) / 2, y: (y0 + y1) / 2)
        follows = true
    }

    private var panel: some View {
        VStack(alignment: .leading, spacing: 10) {
            Picker("Drawn", selection: $shown) {
                Text("This box").tag(PhotoShown.one)
                Text("Loaded so far").tag(PhotoShown.loaded)
                Text("Whole plan").tag(PhotoShown.all)
            }
            .pickerStyle(.segmented)
            .labelsHidden()
            VStack(alignment: .leading, spacing: 4) {
                Text(plan.words.step)
                    .font(.xs)
                    .monospacedDigit()
                    .foregroundStyle(Color.faded)
                Text(plan.words.title)
                    .font(.lgMedium)
                    .lineLimit(2)
                Text(plan.words.text)
                    .font(.md)
                Text(plan.words.facts)
                    .font(.xs)
                    .foregroundStyle(Color.faded)
                ForEach(Array(plan.words.notes.enumerated()), id: \.offset) { item in
                    Label(item.element, systemImage: Tone.WARNING.symbol)
                        .font(.xs)
                        .foregroundStyle(Tone.WARNING.color)
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            HStack(spacing: 8) {
                Button { plan.go(plan.at - 1) } label: {
                    Label("Back", systemImage: "chevron.left").frame(maxWidth: .infinity)
                }
                .buttonStyle(.outline)
                .disabled(plan.at <= 0)
                Button { plan.go(plan.at + 1) } label: {
                    Label("Next box", systemImage: "chevron.right").frame(maxWidth: .infinity)
                }
                .buttonStyle(.main)
                .disabled(plan.at + 1 >= plan.steps.count)
                Button { share() } label: {
                    Image(systemName: "square.and.arrow.up")
                }
                .buttonStyle(.outline)
                .accessibilityLabel("Share this picture")
            }
            .controlSize(.large)
            Text("Drawn from the marks and the sizes of the truck. Go by the distances where the picture looks different.")
                .font(.xs)
                .foregroundStyle(Color.faded)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    /// The picture as drawn, whole, to send to somebody.
    @MainActor private func share() {
        let k: CGFloat = Swift.min(1, 1800 / Swift.max(shot.size.width, shot.size.height))
        let size = CGSize(width: shot.size.width * k, height: shot.size.height * k)
        let drawing = PhotoDrawing(plan: plan, shot: shot, camera: camera, shown: shown, place: PhotoPlace(shot.size, size, 0))
            .frame(width: size.width, height: size.height)
        let renderer = ImageRenderer(content: drawing)
        renderer.scale = 1
        guard let image = renderer.uiImage, let top = DeviceFiles.top() else {
            return
        }
        let words: String = plan.words.step + ": " + plan.words.title + "\n" + plan.words.text
        let sheet = UIActivityViewController(activityItems: [image, words], applicationActivities: nil)
        sheet.popoverPresentationController?.sourceView = top.view
        sheet.popoverPresentationController?.sourceRect = CGRect(x: top.view.bounds.midX, y: top.view.bounds.midY, width: 1, height: 1)
        sheet.popoverPresentationController?.permittedArrowDirections = []
        top.present(sheet, animated: true)
    }
}

/// The picture with the boxes in it.
private struct PhotoDrawing: View {
    let plan: PhotoPlan
    let shot: PhotoShot
    let camera: TruckPhoto.Camera
    let shown: PhotoShown
    let place: PhotoPlace

    var body: some View {
        Canvas { g, _ in
            g.draw(Image(uiImage: shot.image), in: place.frame)
            for line in TruckPhoto.outline(camera, plan.room) {
                g.stroke(place.path(line), with: .color(.white.opacity(0.35)), lineWidth: 1)
            }
            others(&g)
            if plan.steps.indices.contains(plan.at) {
                for box in plan.steps[plan.at].boxes {
                    current(&g, box)
                }
            }
        }
        .background(Color.black)
        .clipped()
    }

    private func others(_ g: inout GraphicsContext) {
        guard shown != .one else {
            return
        }
        var boxes: [Coords.Box] = []
        var colors: [Color] = []
        for (i, step) in plan.steps.enumerated() where i != plan.at && (shown == .all || i < plan.at) {
            for b in step.boxes {
                boxes.append(b)
                colors.append(step.color)
            }
        }
        for i in TruckPhoto.farFirst(camera, boxes) {
            for face in TruckPhoto.faces(camera, boxes[i]) {
                let path: Path = place.path(face.points)
                g.fill(path, with: .color(colors[i].opacity(0.8)))
                g.fill(path, with: .color(.black.opacity(shade(face.side))))
                g.stroke(path, with: .color(.black.opacity(0.55)), lineWidth: 0.7)
            }
        }
    }

    /// Always in front: where it goes has to be seen, whatever stands before it in the picture.
    private func current(_ g: inout GraphicsContext, _ box: Coords.Box) {
        let faces: [TruckPhoto.Face] = TruckPhoto.faces(camera, box)
        for face in faces {
            let path: Path = place.path(face.points)
            g.fill(path, with: .color(PhotoInk.box.opacity(0.55)))
            g.fill(path, with: .color(.black.opacity(shade(face.side) * 0.7)))
        }
        for face in faces {
            let path: Path = place.path(face.points)
            g.stroke(path, with: .color(.black.opacity(0.7)), style: StrokeStyle(lineWidth: 5, lineJoin: .round))
        }
        for face in faces {
            let path: Path = place.path(face.points)
            g.stroke(path, with: .color(PhotoInk.box), style: StrokeStyle(lineWidth: 2.5, lineJoin: .round))
        }
    }

    private func shade(_ side: TruckPhoto.Side) -> Double {
        switch side {
        case .rear: return 0.08
        case .top: return 0
        case .side: return 0.25
        case .other: return 0.35
        }
    }
}

// ---------------------------------------------------------------------- parts

private enum PhotoInk {
    static let box = Color(hex: WarehouseCubeKit.Colors.HIGHLIGHT)
    static let front = Color(hex: "#5b9bf0")
}

/// How the picture lies in its place on the screen.
private struct PhotoPlace {
    let view: CGSize
    let scale: CGFloat
    let origin: CGPoint
    private let picture: CGSize

    /// `centre`: the place of the picture in the middle of the view, as far as the picture reaches.
    init(_ picture: CGSize, _ view: CGSize, _ inset: CGFloat, _ zoom: CGFloat = 1, _ centre: CGPoint? = nil) {
        let room = CGSize(width: Swift.max(1, view.width - 2 * inset), height: Swift.max(1, view.height - 2 * inset))
        let k: CGFloat = Swift.min(room.width / picture.width, room.height / picture.height) * zoom
        func start(_ have: CGFloat, _ size: CGFloat, _ at: CGFloat) -> CGFloat {
            let all: CGFloat = size * k
            return all <= have ? (have - all) / 2 : Swift.min(0, Swift.max(have - all, have / 2 - at * k))
        }
        self.view = view
        self.picture = picture
        scale = k
        origin = CGPoint(x: start(view.width, picture.width, centre?.x ?? picture.width / 2),
                         y: start(view.height, picture.height, centre?.y ?? picture.height / 2))
    }

    var frame: CGRect {
        return CGRect(x: origin.x, y: origin.y, width: picture.width * scale, height: picture.height * scale)
    }

    /// The place of the picture that is in the middle now.
    var middle: CGPoint {
        return CGPoint(x: (view.width / 2 - origin.x) / scale, y: (view.height / 2 - origin.y) / scale)
    }

    func point(_ s: TruckPhoto.Spot) -> CGPoint {
        return CGPoint(x: origin.x + CGFloat(s.x) * scale, y: origin.y + CGFloat(s.y) * scale)
    }

    func path(_ spots: [TruckPhoto.Spot]) -> Path {
        var p = Path()
        p.addLines(spots.map { point($0) })
        p.closeSubpath()
        return p
    }
}

/// The picture, and what belongs to it: below it, or beside it on a screen on its side.
private struct PhotoSplit<Picture: View, Panel: View>: View {
    @ViewBuilder let picture: () -> Picture
    @ViewBuilder let panel: () -> Panel

    var body: some View {
        GeometryReader { geo in
            if geo.size.width > geo.size.height {
                HStack(spacing: 0) {
                    picture()
                    ScrollView { panel().padding(14) }
                        .frame(width: Swift.min(380, geo.size.width * 0.42))
                        .background(Color.card)
                }
            } else {
                VStack(spacing: 0) {
                    picture()
                    ViewerFitScroll((geo.size.height * 0.5).rounded(.down)) {
                        panel()
                            .padding(14)
                            .frame(maxWidth: 620)
                            .frame(maxWidth: .infinity)
                    }
                    .background(Color.card.ignoresSafeArea(edges: .bottom))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- camera and library

private struct PhotoCamera: UIViewControllerRepresentable {
    /// The picture and its focal length; nil: given up.
    let done: (UIImage?, Double?) -> Void

    static var there: Bool {
        return UIImagePickerController.isSourceTypeAvailable(.camera)
    }

    func makeCoordinator() -> Taker {
        return Taker(done)
    }

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let c = UIImagePickerController()
        c.sourceType = .camera
        c.delegate = context.coordinator
        return c
    }

    func updateUIViewController(_ c: UIImagePickerController, context: Context) {
    }

    final class Taker: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        private let done: (UIImage?, Double?) -> Void

        init(_ done: @escaping (UIImage?, Double?) -> Void) {
            self.done = done
        }

        func imagePickerController(_ picker: UIImagePickerController,
                                   didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            done(info[.originalImage] as? UIImage, PhotoShot.film(info[.mediaMetadata] as? [String: Any]))
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            done(nil, nil)
        }
    }
}

/// The photo library. The system shows it; the app gets only the picture that is picked.
private struct PhotoLibrary: UIViewControllerRepresentable {
    let done: (Data?) -> Void

    func makeCoordinator() -> Chooser {
        return Chooser(done)
    }

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var wanted = PHPickerConfiguration()
        wanted.filter = .images
        wanted.selectionLimit = 1
        let c = PHPickerViewController(configuration: wanted)
        c.delegate = context.coordinator
        return c
    }

    func updateUIViewController(_ c: PHPickerViewController, context: Context) {
    }

    final class Chooser: NSObject, PHPickerViewControllerDelegate {
        private let done: (Data?) -> Void

        init(_ done: @escaping (Data?) -> Void) {
            self.done = done
        }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            guard let item = results.first?.itemProvider else {
                done(nil)
                return
            }
            let finish = done
            item.loadDataRepresentation(forTypeIdentifier: UTType.image.identifier) { data, _ in
                DispatchQueue.main.async {
                    // nothing read is not the same as nothing picked
                    finish(data ?? Data())
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- trying it out

#if DEBUG
/// A drawn picture of an empty truck for the simulator, which has no camera. What the guide draws
/// into it has to lie on its walls. See .github/workflows/apple-look.yml.
private enum PhotoTrial {
    static func shot(_ room: TruckPhoto.Room, marked: Bool) -> PhotoShot {
        let size = CGSize(width: 1512, height: 2016)
        let focal: Double = TruckPhoto.focalPixels(26, 1512, 2016)
        let camera = TruckPhoto.Camera.looking([room.length + 330, room.width * 0.42, 165],
                                               [room.length * 0.3, room.width * 0.52, room.height * 0.42], focal, 1512, 2016)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image: UIImage = UIGraphicsImageRenderer(size: size, format: format).image { c in
            func fill(_ corners: [[Double]], _ white: CGFloat) {
                let spots: [TruckPhoto.Spot] = camera.polygon(corners)
                guard let first = spots.first else {
                    return
                }
                let path = UIBezierPath()
                path.move(to: CGPoint(x: first.x, y: first.y))
                for s in spots.dropFirst() {
                    path.addLine(to: CGPoint(x: s.x, y: s.y))
                }
                path.close()
                UIColor(white: white, alpha: 1).setFill()
                path.fill()
            }
            let l: Double = room.length, w: Double = room.width, h: Double = room.height
            UIColor(white: 0.62, alpha: 1).setFill()
            c.fill(CGRect(origin: .zero, size: size))
            fill([[l, -12, -110], [l, w + 12, -110], [l, w + 12, h + 14], [l, -12, h + 14]], 0.9)
            fill(room.door, 0.2)
            fill(room.front, 0.5)
            var x: Double = 0
            while x < l {
                let to: Double = Swift.min(l, x + 40)
                let odd: CGFloat = Int(x / 40) % 2 == 0 ? 0 : 0.05
                fill([[x, 0, 0], [to, 0, 0], [to, w, 0], [x, w, 0]], 0.4 + odd)
                fill([[x, 0, 0], [to, 0, 0], [to, 0, h], [x, 0, h]], 0.7 + odd)
                fill([[x, w, 0], [to, w, 0], [to, w, h], [x, w, h]], 0.62 + odd)
                fill([[x, 0, h], [to, 0, h], [to, w, h], [x, w, h]], 0.76 + odd)
                x = to
            }
        }
        var out = PhotoShot(image: image, film: 26)
        out.door = room.door.compactMap { camera.project($0) }
        if marked {
            out.marked = true
        } else {
            out.front = room.front.compactMap { camera.project($0) }
        }
        return out
    }
}
#endif
