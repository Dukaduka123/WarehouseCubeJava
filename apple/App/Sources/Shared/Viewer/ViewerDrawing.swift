import Metal
import SceneKit
import WarehouseCubeKit
import simd

/// Draws a `SceneModel` with SceneKit: its meshes under one node in the trailer's own axes, no light,
/// the colours as they are given, and a camera that stands where `OrbitCamera` says.
final class ViewerDrawing {
    /// A node and its place in the order of drawing (the higher, the earlier).
    private final class Item {
        let node: SCNNode
        let order: (OrbitCamera) -> Double

        init(_ node: SCNNode, _ order: @escaping (OrbitCamera) -> Double) {
            self.node = node
            self.order = order
        }
    }

    private static let LAYERS: [SceneModel.Layer] = [.SHELL, .GRID, .STRUCTURES, .FREE, .FRAMES]

    let scene = SCNScene()
    let cameraNode = SCNNode()

    private let model: SceneModel
    private let world = SCNNode()
    private let lens = SCNCamera()
    private var layers: [SceneModel.Layer: [Item]] = [:]
    private var freight: [[Item]] = []

    private var cameraStale = true
    private var orderStale = true

    // what the freight is drawn with, shared by all batches
    private let solid = ViewerDrawing.material(false, true, true)
    private let glass = ViewerDrawing.material(false, true, false)
    private let ghost = ViewerDrawing.material(true, true, false)
    private let labels = ViewerDrawing.material(false, true, false)
    private var paletteShown: PixelImage?
    private var ghostShown: Int?
    private var labelsShown: JList<PyDict>?

    init(_ model: SceneModel) {
        self.model = model
        world.simdEulerAngles = simd_float3(-Float.pi / 2, 0, 0)
        let cm = Float(Coords.CM)
        world.simdScale = simd_float3(cm, cm, cm)
        lens.projectionDirection = .vertical
        lens.fieldOfView = CGFloat(OrbitCamera.FOV)
        lens.automaticallyAdjustsZRange = false
        lens.wantsHDR = false
        cameraNode.camera = lens
        scene.rootNode.addChildNode(world)
        scene.rootNode.addChildNode(cameraNode)
        solid.blendMode = .replace
        labels.transparency = CGFloat(LabelAtlas.PAPER.a)
        labels.diffuse.mipFilter = .linear
        labels.diffuse.maxAnisotropy = 4
        ViewerDrawing.cells(solid.diffuse)
        ViewerDrawing.cells(glass.diffuse)
        ViewerDrawing.cells(glass.transparent)
    }

    // ------------------------------------------------------------------ materials

    private static func material(_ twoSided: Bool, _ depthTest: Bool, _ depthWrite: Bool) -> SCNMaterial {
        let m = SCNMaterial()
        m.lightingModel = .constant
        m.isLitPerPixel = false
        m.isDoubleSided = twoSided
        m.cullMode = .back
        m.transparencyMode = .aOne
        m.readsFromDepthBuffer = depthTest
        m.writesToDepthBuffer = depthWrite
        return m
    }

    /// A picture whose pixels are cells of one colour: never mixed with their neighbours.
    private static func cells(_ p: SCNMaterialProperty) {
        p.minificationFilter = .nearest
        p.magnificationFilter = .nearest
        p.mipFilter = .none
        p.wrapS = .clamp
        p.wrapT = .clamp
    }

    private static func plain(_ piece: SceneModel.Piece) -> SCNMaterial {
        let alpha: Int = (piece.argb >> 24) & 0xff
        // walls are see-through or not, as the user chose; a line that is nearly solid counts as solid
        let covers: Bool = alpha >= 225 && piece.depthTest
        let m = material(piece.twoSided, piece.depthTest, covers)
        m.diffuse.contents = ViewerPictures.color(piece.argb | 0xff000000)
        m.transparency = CGFloat(alpha) / 255
        return m
    }

    private static func pictured(_ piece: SceneModel.Piece, _ picture: PixelImage) -> SCNMaterial {
        let m = material(piece.twoSided, piece.depthTest, false)
        cells(m.diffuse)
        cells(m.transparent)
        m.diffuse.contents = ViewerPictures.colours(picture)
        m.transparent.contents = ViewerPictures.opacities(picture)
        return m
    }

    /// The palette, the colour of the outlines and the labels may be others than last time.
    private func refreshMaterials() {
        if let now = model.paletteImage(), now !== paletteShown {
            paletteShown = now
            let colours: CGImage? = ViewerPictures.colours(now)
            solid.diffuse.contents = colours
            glass.diffuse.contents = colours
            glass.transparent.contents = ViewerPictures.opacities(now)
        }
        if ghostShown != model.ghostColor {
            ghostShown = model.ghostColor
            ghost.diffuse.contents = ViewerPictures.color(model.ghostColor | 0xff000000)
            ghost.transparency = CGFloat((model.ghostColor >> 24) & 0xff) / 255
        }
        if let lines = model.atlasLines, let layout = model.atlas, lines !== labelsShown {
            labelsShown = lines
            labels.diffuse.contents = ViewerPictures.labels(lines, layout)
        }
    }

    // ------------------------------------------------------------------ meshes

    /// One number per corner, as SceneKit wants it: a vertex for every pair of point and texture point.
    /// (`Mesh.vertices()` with a table instead of a dictionary: a zoom rebuilds a big load at once.)
    private static func geometry(_ mesh: WarehouseCubeKit.Mesh) -> SCNGeometry? {
        let points: [Float] = mesh.points
        let texture: [Float] = mesh.texCoords
        let faces: [Int32] = mesh.faces
        let corners: Int = faces.count / 2
        if corners < 3 {
            return nil
        }
        var first = [Int32](repeating: -1, count: points.count / 3)
        var next: [Int32] = []
        var texOf: [Int32] = []
        var places: [Float] = []
        var uvs: [Float] = []
        var indices: [Int32] = []
        indices.reserveCapacity(corners)
        places.reserveCapacity(points.count * 2)
        uvs.reserveCapacity(points.count)
        for c in 0..<corners {
            let p = Int(faces[c * 2])
            let t: Int32 = faces[c * 2 + 1]
            var at: Int32 = first[p]
            while at >= 0 && texOf[Int(at)] != t {
                at = next[Int(at)]
            }
            if at < 0 {
                at = Int32(texOf.count)
                texOf.append(t)
                next.append(first[p])
                first[p] = at
                places.append(points[p * 3])
                places.append(points[p * 3 + 1])
                places.append(points[p * 3 + 2])
                uvs.append(texture[Int(t) * 2])
                uvs.append(texture[Int(t) * 2 + 1])
            }
            indices.append(at)
        }
        let count: Int = texOf.count
        let float: Int = MemoryLayout<Float>.size
        let placeData: Data = places.withUnsafeBufferPointer { Data(buffer: $0) }
        let uvData: Data = uvs.withUnsafeBufferPointer { Data(buffer: $0) }
        let vertices = SCNGeometrySource(data: placeData, semantic: .vertex, vectorCount: count, usesFloatComponents: true,
                                         componentsPerVector: 3, bytesPerComponent: float, dataOffset: 0, dataStride: 3 * float)
        let coordinates = SCNGeometrySource(data: uvData, semantic: .texcoord, vectorCount: count, usesFloatComponents: true,
                                            componentsPerVector: 2, bytesPerComponent: float, dataOffset: 0, dataStride: 2 * float)
        let element = SCNGeometryElement(indices: indices, primitiveType: .triangles)
        return SCNGeometry(sources: [vertices, coordinates], elements: [element])
    }

    private func item(_ mesh: WarehouseCubeKit.Mesh, _ material: SCNMaterial, _ order: @escaping (OrbitCamera) -> Double) -> Item? {
        guard let g = ViewerDrawing.geometry(mesh) else {
            return nil
        }
        g.materials = [material]
        let node = SCNNode(geometry: g)
        node.castsShadow = false
        world.addChildNode(node)
        return Item(node, order)
    }

    private static func remove(_ items: [Item]) {
        for i in items {
            i.node.removeFromParentNode()
        }
    }

    func rebuild(_ layer: SceneModel.Layer) {
        ViewerDrawing.remove(layers[layer] ?? [])
        var items: [Item] = []
        for piece in model.pieces(layer) {
            let m: SCNMaterial
            if let picture = piece.picture {
                m = ViewerDrawing.pictured(piece, picture)
            } else {
                m = ViewerDrawing.plain(piece)
            }
            if let one = item(piece.mesh, m, { camera in piece.viewOrder(camera) }) {
                items.append(one)
            }
        }
        layers[layer] = items
        orderStale = true
    }

    /// The batches with these numbers were built anew; `fresh`: all earlier ones are gone.
    func rebuild(_ rebuilt: JList<Int>, _ fresh: Bool) {
        refreshMaterials()
        if fresh || freight.count != model.batches.size() {
            for items in freight {
                ViewerDrawing.remove(items)
            }
            freight = [[Item]](repeating: [], count: model.batches.size())
        }
        for at in rebuilt {
            ViewerDrawing.remove(freight[at])
            freight[at] = drawn(model.batches.get(at))
        }
        orderStale = true
    }

    private func drawn(_ b: SceneModel.Batch) -> [Item] {
        var items: [Item] = []
        let sorted: (OrbitCamera) -> Double = { camera in SceneModel.sortedOrder(camera, b.cx, b.cy, b.cz) }
        if let mesh = b.solid, let one = item(mesh, solid, { _ in SceneModel.Batch.SOLID_ORDER }) {
            items.append(one)
        }
        if let mesh = b.glass, let one = item(mesh, glass, sorted) {
            items.append(one)
        }
        if let mesh = b.ghost, let one = item(mesh, ghost, sorted) {
            items.append(one)
        }
        if let mesh = b.labels, let one = item(mesh, labels, { _ in SceneModel.Batch.LABEL_ORDER }) {
            items.append(one)
        }
        return items
    }

    func rebuildAll() {
        for layer in ViewerDrawing.LAYERS {
            rebuild(layer)
        }
        rebuild(JList<Int>(Array(0..<model.batches.size())), true)
    }

    // ------------------------------------------------------------------ camera and order

    func cameraMoved() {
        cameraStale = true
        orderStale = true
    }

    /// Bring the camera and the order of drawing up to date, if something changed them.
    func finish() {
        if cameraStale {
            cameraStale = false
            placeCamera()
        }
        if orderStale {
            orderStale = false
            putInOrder()
        }
    }

    private static func vector(_ v: JList<Double>, _ w: Float) -> simd_float4 {
        return simd_float4(Float(v[0]), Float(v[1]), Float(v[2]), w)
    }

    private func placeCamera() {
        let camera: OrbitCamera = model.camera
        let at: JList<Double> = camera.position()
        let back: JList<Double> = camera.backAxis()
        if camera.flat() {
            // Without perspective only the direction counts, so the camera may stand anywhere along its line of
            // sight: far enough back that the whole trailer is in front of it. SceneKit's near plane then stays
            // above zero, and near and far hug the trailer.
            let room = flatRoom()
            for i in 0..<3 {
                at[i] += back[i] * (room.reach + 1 - room.depth)
            }
            lens.usesOrthographicProjection = true
            lens.orthographicScale = camera.height() / (2 * Swift.max(camera.zoom(), 1e-9))
            lens.zNear = 0.5
            lens.zFar = 2 * room.reach + 2
        } else {
            lens.usesOrthographicProjection = false
            let clip: SceneModel.Clip? = calmly { try model.clip() }
            if let c = clip {
                lens.zNear = c.near
                lens.zFar = c.far
            }
        }
        let right: simd_float4 = ViewerDrawing.vector(camera.rightAxis(), 0)
        let up: simd_float4 = ViewerDrawing.vector(camera.upAxis(), 0)
        let backward: simd_float4 = ViewerDrawing.vector(back, 0)
        let place: simd_float4 = ViewerDrawing.vector(at, 1)
        cameraNode.simdTransform = simd_float4x4(columns: (right, up, backward, place))
    }

    /// How far the middle of the trailer is in front of the camera, and how far everything reaches around it (metres).
    private func flatRoom() -> (depth: Double, reach: Double) {
        guard let truck = model.input?.truck else {
            return (0, 100)
        }
        let l: Double = Docs.num(truck, "length_cm", 0)
        let w: Double = Docs.num(truck, "width_cm", 0)
        let h: Double = Docs.num(truck, "height_cm", 0)
        let diagonal: Double = (l * l + w * w + h * h).squareRoot()
        let reach: Double = diagonal * 0.005 + Swift.max(l, w) * 0.006 + 1
        return (model.camera.depthOf(l / 2, w / 2, h / 2), reach)
    }

    /// The order as small whole numbers from 1: things of the same place in the order share a number.
    private func putInOrder() {
        let camera: OrbitCamera = model.camera
        var all: [(node: SCNNode, order: Double)] = []
        for layer in ViewerDrawing.LAYERS {
            for i in layers[layer] ?? [] {
                all.append((node: i.node, order: i.order(camera)))
            }
        }
        for batch in freight {
            for i in batch {
                all.append((node: i.node, order: i.order(camera)))
            }
        }
        all.sort { $0.order > $1.order }
        var rank = 0
        var last = Double.infinity
        for one in all {
            if one.order != last {
                rank += 1
                last = one.order
            }
            if one.node.renderingOrder != rank {
                one.node.renderingOrder = rank
            }
        }
    }

    // ------------------------------------------------------------------ pictures

    /// This scene on white, `w` by `h` pixels, drawn off screen.
    func picture(_ w: Double, _ h: Double) -> CGImage? {
        guard let device = MTLCreateSystemDefaultDevice() else {
            return nil
        }
        scene.background.contents = ViewerPictures.color(0xffffffff)
        cameraMoved()
        finish()
        SCNTransaction.flush()
        let renderer = SCNRenderer(device: device, options: nil)
        renderer.scene = scene
        renderer.pointOfView = cameraNode
        renderer.autoenablesDefaultLighting = false
        _ = renderer.prepare(scene, shouldAbortBlock: nil)
        let image = renderer.snapshot(atTime: 0, with: CGSize(width: w, height: h), antialiasingMode: .multisampling4X)
        #if os(iOS)
        return image.cgImage
        #else
        return image.cgImage(forProposedRect: nil, context: nil, hints: nil)
        #endif
    }
}
