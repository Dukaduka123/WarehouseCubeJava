import CoreText
import ImageIO
import SwiftUI
import UniformTypeIdentifiers
import WarehouseCubeKit

#if os(iOS)
import UIKit
typealias ViewerNativeColor = UIColor
typealias ViewerNativeFont = UIFont
#else
import AppKit
typealias ViewerNativeColor = NSColor
typealias ViewerNativeFont = NSFont
#endif

/// Colours and pictures as the drawing needs them, all in sRGB.
enum ViewerPictures {
    private static let sRGB: CGColorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()

    /// A packed colour, `0xAARRGGBB`.
    static func color(_ argb: Int) -> ViewerNativeColor {
        let r = CGFloat((argb >> 16) & 0xff) / 255
        let g = CGFloat((argb >> 8) & 0xff) / 255
        let b = CGFloat(argb & 0xff) / 255
        let a = CGFloat((argb >> 24) & 0xff) / 255
        #if os(iOS)
        return UIColor(red: r, green: g, blue: b, alpha: a)
        #else
        return NSColor(srgbRed: r, green: g, blue: b, alpha: a)
        #endif
    }

    private static func image(_ width: Int, _ height: Int, _ bytes: [UInt8], _ alpha: CGImageAlphaInfo) -> CGImage? {
        guard let provider = CGDataProvider(data: Data(bytes) as CFData) else {
            return nil
        }
        return CGImage(width: width, height: height, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: width * 4, space: sRGB,
                       bitmapInfo: CGBitmapInfo(rawValue: alpha.rawValue), provider: provider, decode: nil, shouldInterpolate: false,
                       intent: .defaultIntent)
    }

    // A picture with an opacity is handed over as two, the colours and the opacities: in one picture the
    // colours would be darkened by the opacity before SceneKit takes them for light.

    /// The colours of a picture, all solid.
    static func colours(_ p: PixelImage) -> CGImage? {
        var bytes: [UInt8] = []
        bytes.reserveCapacity(p.argb.count * 4)
        for c in p.argb {
            bytes.append(UInt8((c >> 16) & 0xff))
            bytes.append(UInt8((c >> 8) & 0xff))
            bytes.append(UInt8(c & 0xff))
            bytes.append(255)
        }
        return image(p.width, p.height, bytes, .noneSkipLast)
    }

    /// White, as see-through as the picture.
    static func opacities(_ p: PixelImage) -> CGImage? {
        var bytes: [UInt8] = []
        bytes.reserveCapacity(p.argb.count * 4)
        for c in p.argb {
            let a = UInt8((c >> 24) & 0xff)
            bytes.append(a)
            bytes.append(a)
            bytes.append(a)
            bytes.append(a)
        }
        return image(p.width, p.height, bytes, .premultipliedLast)
    }

    // ------------------------------------------------------------------ the labels on the freight

    private static func line(_ text: String, _ size: Double) -> CTLine {
        let font = ViewerNativeFont.systemFont(ofSize: CGFloat(size), weight: .semibold)
        let ink: Rgba = LabelAtlas.INK
        let color = CGColor(srgbRed: CGFloat(ink.r), green: CGFloat(ink.g), blue: CGFloat(ink.b), alpha: 1)
        let attributes: [NSAttributedString.Key: Any] = [
            NSAttributedString.Key(kCTFontAttributeName as String): font,
            NSAttributedString.Key(kCTForegroundColorAttributeName as String): color
        ]
        return CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: attributes) as CFAttributedString)
    }

    /// The labels of all freight lines in one picture. How see-through the paper is belongs to the material.
    static func labels(_ lines: JList<PyDict>, _ layout: SceneData.AtlasLayout) -> CGImage? {
        let sheet: LabelAtlas.Sheet = LabelAtlas.sheet(layout)
        guard let g = CGContext(data: nil, width: sheet.width, height: sheet.height, bitsPerComponent: 8, bytesPerRow: 0, space: sRGB,
                                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
            return nil
        }
        // from the top left; y runs up in the context, so a place y below the top is at -y
        g.translateBy(x: 0, y: CGFloat(sheet.height))
        g.scaleBy(x: CGFloat(sheet.shrink), y: CGFloat(sheet.shrink))
        g.textMatrix = .identity
        for i in 0..<lines.size() {
            let s: LabelAtlas.Sticker = LabelAtlas.sticker(layout, i)
            let r = CGRect(x: s.x, y: -(s.y + s.height), width: s.width, height: s.height)
            g.setFillColor(CGColor(srgbRed: 1, green: 1, blue: 1, alpha: 1))
            g.addPath(CGPath(roundedRect: r, cornerWidth: CGFloat(s.radius), cornerHeight: CGFloat(s.radius), transform: nil))
            g.fillPath()

            let text: String = calm("") { try LabelAtlas.textOf(lines.get(i), i) }
            let size: Double = LabelAtlas.fontSize(layout) { (tried: Double) -> Double in
                CTLineGetTypographicBounds(line(text, tried), nil, nil, nil)
            }
            var ascent: CGFloat = 0
            var descent: CGFloat = 0
            let words: CTLine = line(text, size)
            let wide: Double = CTLineGetTypographicBounds(words, &ascent, &descent, nil)
            let baseline: Double = s.middleY + Double(ascent - descent) / 2
            g.saveGState()
            g.clip(to: r)
            g.textPosition = CGPoint(x: s.middleX - wide / 2, y: -baseline)
            CTLineDraw(words, g)
            g.restoreGState()
        }
        return g.makeImage()
    }

    // ------------------------------------------------------------------ files

    /// A picture as a PNG without see-through parts: what is left of them is laid on white.
    static func png(_ picture: CGImage) -> Data? {
        let w: Int = picture.width
        let h: Int = picture.height
        guard let g = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: sRGB,
                                bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else {
            return nil
        }
        let all = CGRect(x: 0, y: 0, width: w, height: h)
        g.setFillColor(CGColor(srgbRed: 1, green: 1, blue: 1, alpha: 1))
        g.fill(all)
        g.draw(picture, in: all)
        let out = NSMutableData()
        guard let flat = g.makeImage(),
              let file = CGImageDestinationCreateWithData(out as CFMutableData, UTType.png.identifier as CFString, 1, nil) else {
            return nil
        }
        CGImageDestinationAddImage(file, flat, nil)
        return CGImageDestinationFinalize(file) ? (out as Data) : nil
    }
}

/// The pictures of the trailer that reports, printouts and the PNG export take (`Capture`). They are drawn
/// off screen, from the camera of the view in the Truck section as the user has turned it; while there is
/// no such view, from a view of its own.
enum ViewerCapture {
    private static weak var live: ViewerStage?
    private static weak var store: Store?

    /// Say how pictures are taken. Once is enough: it holds until the app ends.
    static func register(_ store: Store) {
        ViewerCapture.store = store
        Capture.registerCapture { () throws -> String? in try ViewerCapture.take() }
    }

    static func attach(_ stage: ViewerStage, _ store: Store) {
        live = stage
        register(store)
    }

    static func detach(_ stage: ViewerStage) {
        if live === stage {
            live = nil
        }
    }

    private static func take() throws -> String? {
        guard ViewerStage.supported, let s = store?.get() else {
            return nil
        }
        let panel: CenterLogic.Panel = try CenterLogic.panel(s)
        if !panel.drawn {
            return nil
        }
        let feed: ViewerFeed = try ViewerFeed.truck(s, panel)
        let stage: ViewerStage
        if let shown = live, shown.width >= 280, shown.height >= 160 {
            stage = shown
        } else {
            stage = ViewerStage()
            stage.resize(1000, 625)
        }
        stage.takeNow(feed)
        guard let png = stage.picture(2) else {
            return nil
        }
        return "data:image/png;base64," + png.base64EncodedString()
    }
}
