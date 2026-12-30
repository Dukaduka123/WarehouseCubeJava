import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The pictures of the PDF report and the texts of its information.
 */
// PORT: not a test of the Java program, whose library does this work. The recorded cases have only
// 8 bit PNG pictures without transparency and one JPEG, so the other kinds are tried here.
final class PdfWriterTest: XCTestCase {

    private static func be(_ v: Int) -> [UInt8] {
        return [UInt8((v >> 24) & 255), UInt8((v >> 16) & 255), UInt8((v >> 8) & 255), UInt8(v & 255)]
    }

    private static func chunk(_ type: String, _ data: [UInt8]) -> [UInt8] {
        let body: [UInt8] = jUtf8(type) + data
        return be(data.count) + body + be(Int(JZip.crc32(body)))
    }

    /** A sample of a picture: any number that differs from point to point. */
    private static func sample(_ x: Int, _ y: Int, _ k: Int, _ top: Int) -> Int {
        return (x * 37 + y * 91 + k * 53 + x * y * 7) % (top + 1)
    }

    /** The rows of one pass, each with another filter. */
    private static func rows(_ xs: [Int], _ ys: [Int], _ channels: Int, _ depth: Int) -> [UInt8] {
        var out: [UInt8] = []
        if xs.isEmpty {
            return out
        }
        let top: Int = (1 << depth) - 1
        let step: Int = Swift.max(1, channels * depth / 8)
        let length: Int = (xs.count * channels * depth + 7) / 8
        var above = [UInt8](repeating: 0, count: length)
        for n in 0..<ys.count {
            var row = [UInt8](repeating: 0, count: length)
            for i in 0..<xs.count {
                for k in 0..<channels {
                    let v: Int = sample(xs[i], ys[n], k, top)
                    let bit: Int = (i * channels + k) * depth
                    if depth == 16 {
                        row[bit / 8] = UInt8(v >> 8)
                        row[bit / 8 + 1] = UInt8(v & 255)
                    } else {
                        row[bit / 8] |= UInt8(v << (8 - depth - bit % 8))
                    }
                }
            }
            let filter: Int = n % 5
            out.append(UInt8(filter))
            for i in 0..<length {
                let a: Int = i >= step ? Int(row[i - step]) : 0
                let b: Int = Int(above[i])
                let c: Int = i >= step ? Int(above[i - step]) : 0
                var guess = 0
                if filter == 1 {
                    guess = a
                } else if filter == 2 {
                    guess = b
                } else if filter == 3 {
                    guess = (a + b) / 2
                } else if filter == 4 {
                    let p: Int = a + b - c
                    let da: Int = abs(p - a)
                    let db: Int = abs(p - b)
                    let dc: Int = abs(p - c)
                    guess = da <= db && da <= dc ? a : (db <= dc ? b : c)
                }
                out.append(UInt8((Int(row[i]) - guess + 256) % 256))
            }
            above = row
        }
        return out
    }

    private static let PASSES: [[Int]] = [[0, 0, 8, 8], [4, 0, 8, 8], [0, 4, 4, 8], [2, 0, 4, 4], [0, 2, 2, 4], [1, 0, 2, 2], [0, 1, 1, 2]]

    private static func png(_ w: Int, _ h: Int, _ type: Int, _ depth: Int, _ interlaced: Bool, _ extra: [UInt8]) -> [UInt8] {
        let channels: Int = type == 2 ? 3 : (type == 4 ? 2 : (type == 6 ? 4 : 1))
        var data: [UInt8] = []
        for p in interlaced ? PASSES : [[0, 0, 1, 1]] {
            let xs: [Int] = Array(stride(from: p[0], to: w, by: p[2]))
            let ys: [Int] = Array(stride(from: p[1], to: h, by: p[3]))
            data += rows(xs, ys, channels, depth)
        }
        let head: [UInt8] = be(w) + be(h) + [UInt8(depth), UInt8(type), 0, 0, interlaced ? 1 : 0]
        var out: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]
        out += chunk("IHDR", head)
        out += extra
        out += chunk("IDAT", JZip.zlibDeflate(data))
        out += chunk("IEND", [])
        return out
    }

    /** Every kind of PNG picture, interlaced, comes out with the colours that were put in. */
    func testPngPictures() throws {
        let w = 13
        let h = 11
        let kinds: [[Int]] = [[0, 1], [0, 2], [0, 4], [0, 8], [0, 16], [2, 8], [2, 16], [3, 1], [3, 2], [3, 4], [3, 8],
            [4, 8], [4, 16], [6, 8], [6, 16]]
        for kind in kinds {
            let type: Int = kind[0]
            let depth: Int = kind[1]
            let top: Int = (1 << depth) - 1
            var palette: [UInt8] = []
            if type == 3 {
                for i in 0...top {
                    palette += [UInt8(i), UInt8(255 - i), UInt8((i * 3) % 256)]
                }
            }
            let extra: [UInt8] = type == 3 ? PdfWriterTest.chunk("PLTE", palette) : []
            let what: String = "type " + String(type) + " depth " + String(depth)
            let image: PdfImage = try jNeed(PdfImage.getInstance(PdfWriterTest.png(w, h, type, depth, true, extra)))
            XCTAssertEqual("/DeviceRGB", image.colorSpace, what)
            let rgb: [UInt8] = try JZip.zlibInflate(image.data, 1 << 20)
            var expected: [UInt8] = []
            var alpha: [UInt8] = []
            for y in 0..<h {
                for x in 0..<w {
                    for k in 0..<3 {
                        if type == 3 {
                            expected.append(palette[PdfWriterTest.sample(x, y, 0, top) * 3 + k])
                        } else {
                            let channel: Int = type == 2 || type == 6 ? k : 0
                            expected.append(UInt8(PdfWriterTest.sample(x, y, channel, top) * 255 / top))
                        }
                    }
                    if type >= 4 {
                        alpha.append(UInt8(PdfWriterTest.sample(x, y, type == 4 ? 1 : 3, top) * 255 / top))
                    }
                }
            }
            XCTAssertEqual(expected, rgb, what)
            if type >= 4 {
                let mask: PdfImage = try jNeed(image.mask)
                XCTAssertEqual(alpha, try JZip.zlibInflate(mask.data, 1 << 20), what)
            } else {
                XCTAssertNil(image.mask, what)
            }
            // not interlaced and nothing transparent: the rows of the file as they are
            let plain: PdfImage = try jNeed(PdfImage.getInstance(PdfWriterTest.png(w, h, type, depth, false, extra)))
            XCTAssertEqual(type < 4 && depth <= 8, plain.entries.jContains("/Predictor 15"), what)
        }
    }

    /** The transparent colour of a gray picture, and the transparent places of a palette. */
    func testTransparentColours() throws {
        let gray: [UInt8] = PdfWriterTest.png(5, 4, 0, 8, false, PdfWriterTest.chunk("tRNS", [0, 37]))
        let mask: PdfImage = try jNeed(jNeed(PdfImage.getInstance(gray)).mask)
        let alpha: [UInt8] = try JZip.zlibInflate(mask.data, 1000)
        for y in 0..<4 {
            for x in 0..<5 {
                XCTAssertEqual(PdfWriterTest.sample(x, y, 0, 255) == 37 ? 0 : 255, alpha[y * 5 + x])
            }
        }
        let extra: [UInt8] = PdfWriterTest.chunk("PLTE", [1, 2, 3, 4, 5, 6]) + PdfWriterTest.chunk("tRNS", [128])
        let coloured: PdfImage = try jNeed(PdfImage.getInstance(PdfWriterTest.png(5, 4, 3, 1, false, extra)))
        let places: [UInt8] = try JZip.zlibInflate(jNeed(coloured.mask).data, 1000)
        for y in 0..<4 {
            for x in 0..<5 {
                XCTAssertEqual(PdfWriterTest.sample(x, y, 0, 1) == 0 ? 128 : 255, places[y * 5 + x])
            }
        }
    }

    /** A picture cut short at any place is an error or none at all, never the end of the program. */
    func testPicturesCutShort() throws {
        let whole: [UInt8] = PdfWriterTest.png(9, 9, 6, 8, true, [])
        for n in 0..<whole.count {
            let part = [UInt8](whole[0..<n])
            do {
                _ = try PdfImage.getInstance(part)
            } catch let e as IOException {
                XCTAssertNotNil(e.message)
            }
            _ = ExportsPdf.startsAsPicture(part)
        }
    }

    func testJpegPictures() throws {
        func jpeg(_ components: Int, _ adobe: Bool) -> [UInt8] {
            var out: [UInt8] = [0xFF, 0xD8]
            if adobe {
                out += [0xFF, 0xEE, 0, 14]
                out += jUtf8("Adobe")
                out += [0, 100, 0, 0, 0, 0, 2]
            }
            out += [0xFF, 0xC0, 0, 17, 8, 0, 30, 1, 4, UInt8(components), 0, 0, 0, 0, 0, 0, 0, 0, 0]
            return out
        }
        let spaces: [Int: String] = [1: "/DeviceGray", 3: "/DeviceRGB", 4: "/DeviceCMYK"]
        for (components, space) in spaces {
            let image: PdfImage = try jNeed(PdfImage.getInstance(jpeg(components, true)))
            XCTAssertEqual(260, image.width)
            XCTAssertEqual(30, image.height)
            XCTAssertEqual(space, image.colorSpace)
            XCTAssertEqual(components == 4, image.entries.hasPrefix("/Decode["))
        }
        let plain: PdfImage = try jNeed(PdfImage.getInstance(jpeg(4, false)))
        XCTAssertEqual("", plain.entries)
    }

    func testTextsOfTheInformation() {
        XCTAssertEqual(jUtf8("(a \\(b\\) \\\\)"), PdfWriter.docString("a (b) \\"))
        XCTAssertEqual([40, 0xFC, 0x85, 41], PdfWriter.docString("\u{fc}\u{2013}"))
        XCTAssertEqual([40, 0xFE, 0xFF, 0x04, 0x16, 41], PdfWriter.docString("\u{416}"))
    }
}
