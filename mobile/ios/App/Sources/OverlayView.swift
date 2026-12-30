import Measure
import UIKit

/// The colours of the WarehouseCube window and of its page for phones (dark).
enum Colors {
    static func rgb(_ hex: UInt32, _ alpha: CGFloat = 1) -> UIColor {
        return UIColor(red: CGFloat((hex >> 16) & 0xff) / 255, green: CGFloat((hex >> 8) & 0xff) / 255, blue: CGFloat(hex & 0xff) / 255, alpha: alpha)
    }

    static let bg = rgb(0x121315)
    static let fg = rgb(0xe8e9ec)
    static let card = rgb(0x18191c)
    static let popover = rgb(0x1e2024)
    static let primary = rgb(0x2f7de6)
    static let secondary = rgb(0x222428)
    static let mutedFg = rgb(0x9a9fa8)
    static let hintFg = rgb(0x6b7079)
    static let border = rgb(0x26282d)
    static let input = rgb(0x33363c)
    static let success = rgb(0x3fae6f)
    static let green = rgb(0x35d07f)
    static let yellow = rgb(0xf2a90f)
    static let red = rgb(0xe5484d)
    static let scrim = rgb(0x121315, 0.7)
}

/// The fonts of the program (Geist), with the system's font where they are missing.
enum Fonts {
    static func regular(_ size: CGFloat) -> UIFont {
        return UIFont(name: "Geist-Regular", size: size) ?? UIFont.systemFont(ofSize: size)
    }

    static func medium(_ size: CGFloat) -> UIFont {
        return UIFont(name: "Geist-Medium", size: size) ?? UIFont.systemFont(ofSize: size, weight: .medium)
    }

    /// For numbers: every digit as wide as the next, so that a changing size does not jump.
    static func numbers(_ size: CGFloat) -> UIFont {
        return UIFont(name: "GeistTnum-Medium", size: size) ?? UIFont.monospacedDigitSystemFont(ofSize: size, weight: .medium)
    }
}

/// The box as a wire frame over the camera's picture, with its sizes on the edges, and the aiming mark.
final class OverlayView: UIView {
    /// The twelve edges of a box by its corners: 0–3 the base in order, 4–7 the top above them.
    private static let edges: [[Int]] = [[0, 1], [1, 2], [2, 3], [3, 0], [4, 5], [5, 6], [6, 7], [7, 4], [0, 4], [1, 5], [2, 6], [3, 7]]

    private var shown: Shown?
    private var unit = LengthUnit.of("in")
    private var aim = false
    private var vp = [Float](repeating: 0, count: 16)
    private var sx = [CGFloat](repeating: 0, count: 8)
    private var sy = [CGFloat](repeating: 0, count: 8)
    private var sw = [Float](repeating: 0, count: 8)
    var onTap: ((CGPoint) -> Void)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isOpaque = false
        backgroundColor = .clear
        contentMode = .redraw
        addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(tapped(_:))))
    }

    required init?(coder: NSCoder) {
        fatalError("not from a file")
    }

    @objc private func tapped(_ g: UITapGestureRecognizer) {
        onTap?(g.location(in: self))
    }

    /// aim: draw the aiming mark in the middle.
    func show(_ s: Shown, _ u: LengthUnit, _ aim: Bool) {
        shown = s
        unit = u
        self.aim = aim
        setNeedsDisplay()
    }

    private func project(_ x: Double, _ y: Double, _ z: Double, _ i: Int) -> Bool {
        let wx = Float(x), wy = Float(y), wz = Float(z)
        let cx = vp[0] * wx + vp[4] * wy + vp[8] * wz + vp[12]
        let cy = vp[1] * wx + vp[5] * wy + vp[9] * wz + vp[13]
        let cw = vp[3] * wx + vp[7] * wy + vp[11] * wz + vp[15]
        sw[i] = cw
        if cw < 0.02 {
            return false
        }
        sx[i] = CGFloat(cx / cw * 0.5 + 0.5) * bounds.width
        sy[i] = CGFloat(1 - (cy / cw * 0.5 + 0.5)) * bounds.height
        return true
    }

    override func draw(_ rect: CGRect) {
        guard let s = shown, let g = UIGraphicsGetCurrentContext() else {
            return
        }
        // projection × view, both column by column
        let p = s.projection, v = s.view
        for c in 0..<4 {
            for r in 0..<4 {
                var sum: Float = 0
                for k in 0..<4 {
                    sum += p[k * 4 + r] * v[c * 4 + k]
                }
                vp[c * 4 + r] = sum
            }
        }
        let color = s.look == .stable ? Colors.green : s.look == .unreliable ? Colors.red : Colors.yellow
        g.setLineCap(.round)
        g.setLineJoin(.round)
        if let corners = s.corners, corners.count >= 24 {
            var ok = [Bool](repeating: false, count: 8)
            for i in 0..<8 {
                ok[i] = project(corners[3 * i], corners[3 * i + 1], corners[3 * i + 2], i)
            }
            if ok[4] && ok[5] && ok[6] && ok[7] {
                g.beginPath()
                g.move(to: CGPoint(x: sx[4], y: sy[4]))
                g.addLine(to: CGPoint(x: sx[5], y: sy[5]))
                g.addLine(to: CGPoint(x: sx[6], y: sy[6]))
                g.addLine(to: CGPoint(x: sx[7], y: sy[7]))
                g.closePath()
                g.setFillColor(color.withAlphaComponent(0.2).cgColor)
                g.fillPath()
            }
            for pass in 0..<2 {
                g.setStrokeColor(pass == 0 ? UIColor.black.withAlphaComponent(0.6).cgColor : color.cgColor)
                g.setLineWidth(pass == 0 ? 5.5 : 3)
                for e in OverlayView.edges where ok[e[0]] && ok[e[1]] {
                    g.move(to: CGPoint(x: sx[e[0]], y: sy[e[0]]))
                    g.addLine(to: CGPoint(x: sx[e[1]], y: sy[e[1]]))
                }
                g.strokePath()
            }
            if s.h > 0.005 {
                // each size on the nearest edge it belongs to: along a, along b, upright
                label(nearer(ok, 4, 5, 7, 6), unit.format(s.a), color)
                label(nearer(ok, 5, 6, 4, 7), unit.format(s.b), color)
                var up = -1
                for i in 0..<4 {
                    if ok[i] && ok[i + 4] && (up < 0 || sw[i] + sw[i + 4] < sw[up] + sw[up + 4]) {
                        up = i
                    }
                }
                label(up < 0 ? nil : [up, up + 4], unit.format(s.h), color)
            }
        }
        if let points = s.manualPoints {
            g.setFillColor(UIColor.white.cgColor)
            g.setStrokeColor(UIColor.white.cgColor)
            g.setLineWidth(2)
            var px: CGFloat = 0, py: CGFloat = 0
            var before = false
            for i in 0..<(points.count / 3) {
                if !project(points[3 * i], points[3 * i + 1], points[3 * i + 2], 0) {
                    continue
                }
                if before && s.corners == nil {
                    g.move(to: CGPoint(x: px, y: py))
                    g.addLine(to: CGPoint(x: sx[0], y: sy[0]))
                    g.strokePath()
                }
                g.fillEllipse(in: CGRect(x: sx[0] - 6, y: sy[0] - 6, width: 12, height: 12))
                px = sx[0]
                py = sy[0]
                before = true
            }
        }
        if aim {
            let cx = bounds.midX, cy = bounds.midY
            for pass in 0..<2 {
                g.setStrokeColor(pass == 0 ? UIColor.black.withAlphaComponent(0.6).cgColor : UIColor.white.cgColor)
                g.setLineWidth(pass == 0 ? 4 : 2)
                let r: CGFloat = 14, gap: CGFloat = 5
                g.move(to: CGPoint(x: cx - r, y: cy))
                g.addLine(to: CGPoint(x: cx - gap, y: cy))
                g.move(to: CGPoint(x: cx + gap, y: cy))
                g.addLine(to: CGPoint(x: cx + r, y: cy))
                g.move(to: CGPoint(x: cx, y: cy - r))
                g.addLine(to: CGPoint(x: cx, y: cy - gap))
                g.move(to: CGPoint(x: cx, y: cy + gap))
                g.addLine(to: CGPoint(x: cx, y: cy + r))
                g.strokePath()
            }
        }
    }

    /// Of two parallel edges the one nearer to the camera, when it is in view.
    private func nearer(_ ok: [Bool], _ a0: Int, _ a1: Int, _ b0: Int, _ b1: Int) -> [Int]? {
        let a = ok[a0] && ok[a1], b = ok[b0] && ok[b1]
        if a && b {
            return sw[a0] + sw[a1] <= sw[b0] + sw[b1] ? [a0, a1] : [b0, b1]
        }
        return a ? [a0, a1] : b ? [b0, b1] : nil
    }

    private func label(_ edge: [Int]?, _ words: String, _ color: UIColor) {
        guard let edge = edge else {
            return
        }
        let attributes: [NSAttributedString.Key: Any] = [.font: Fonts.numbers(15), .foregroundColor: Colors.rgb(0x101114)]
        let text = NSAttributedString(string: words, attributes: attributes)
        let size = text.size()
        let w = size.width + 16, h: CGFloat = 26
        var x = (sx[edge[0]] + sx[edge[1]]) / 2
        let y = (sy[edge[0]] + sy[edge[1]]) / 2
        x = max(w / 2 + 4, min(bounds.width - w / 2 - 4, x))
        let box = CGRect(x: x - w / 2, y: y - h / 2, width: w, height: h)
        color.setFill()
        UIBezierPath(roundedRect: box, cornerRadius: h / 2).fill()
        text.draw(at: CGPoint(x: x - size.width / 2, y: y - size.height / 2))
    }
}
