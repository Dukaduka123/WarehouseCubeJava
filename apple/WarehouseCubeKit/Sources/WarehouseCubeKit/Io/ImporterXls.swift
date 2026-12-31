import Foundation

/**
 * Reads the sheets of a legacy Excel workbook (.xls) as tables of text. Numbers are floats here
 * (a date is its serial number), truth values are yes or no, errors and blank cells are empty,
 * and a formula gives the value last calculated for it.
 */
// PORT: the Java program opens the file with Apache POI; what that does is written out in Biff.swift
enum ImporterXls {

    private static let SIGNATURE: [UInt8] = [0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1]

    static func isCompoundDocument(_ data: [UInt8]) -> Bool {
        if data.count < 8 {
            return false
        }
        for i in 0..<8 {
            if data[i] != SIGNATURE[i] {
                return false
            }
        }
        return true
    }

    /** Bytes the way they are shown in a message: `b'not a wo'`, with escapes for what cannot be printed. */
    static func bytesText(_ data: [UInt8], _ from: Int, _ to: Int) throws -> String {
        if from < 0 || to > data.count {
            throw IndexOutOfBoundsException("Index " + String(from < 0 ? from : data.count) + " out of bounds for length "
                + String(data.count))
        }
        var single = false
        var double = false
        var i = from
        while i < to {
            if data[i] == 39 {              // a single quote
                single = true
            } else if data[i] == 34 {       // a double quote
                double = true
            }
            i += 1
        }
        let q: UInt16 = single && !double ? 34 : 39
        let b = StringBuilder("b")
        b.append(q)
        i = from
        while i < to {
            let c = UInt16(data[i])
            if c == q || c == 92 {          // a backslash
                b.append(UInt16(92))
                b.append(c)
            } else if c == 9 {
                b.append("\\t")
            } else if c == 10 {
                b.append("\\n")
            } else if c == 13 {
                b.append("\\r")
            } else if c < 32 || c >= 0x7F {
                b.append("\\x" + jHex(Int(c), 2))
            } else {
                b.append(c)
            }
            i += 1
        }
        b.append(q)
        return b.toString()
    }

    private static func cannotOpen(_ why: String) -> Importer.ImportFailure {
        return Importer.ImportFailure("The .xls workbook could not be opened: " + why + ". Save it as .xlsx and try again.")
    }

    private static func text(_ cell: BiffCell) throws -> String {
        if cell.kind == BiffCell.NUMBER {
            return try ImporterXlsx.floatText(cell.number)
        }
        if cell.kind == BiffCell.TEXT {
            return ImporterText.strip(cell.text)
        }
        if cell.kind == BiffCell.TRUTH {
            return cell.number != 0 ? "yes" : "no"
        }
        return ""
    }

    private static func open(_ data: [UInt8]) throws -> BiffWorkbook {
        let file = try CompoundFile(data)
        var found = false
        for e in try file.root().children {
            let name = e.name.jToLowerCase()
            if name == "workbook" || name == "book" {
                found = true
            }
        }
        if !found {
            throw cannotOpen("Can't find workbook in OLE2 compound document")
        }
        return try BiffWorkbook(file)
    }

    /** {sheet name: table, or why the sheet cannot be used}, for the visible sheets in workbook order. */
    static func read(_ data: [UInt8]) throws -> JMap<ExactText, Importer.Table> {
        if !isCompoundDocument(data) {
            // a bare record stream must begin with the record that opens a workbook or sheet
            if data.count < 2 {
                throw cannotOpen("Unsupported format, or corrupt file: Expected BOF record; met end of file")
            }
            let opcode = Int(data[0]) | (Int(data[1]) << 8)
            if opcode != 0x0809 && opcode != 0x0409 && opcode != 0x0209 && opcode != 0x0009 {
                let start: String = try bytesText(data, 0, Swift.min(8, data.count))
                throw cannotOpen("Unsupported format, or corrupt file: Expected BOF record; found " + start)
            }
            throw cannotOpen("Unsupported format, or corrupt file: workbooks older than Excel 97 that are not "
                + "compound documents cannot be read")
        }
        let book: BiffWorkbook
        do {
            book = try open(data)
        } catch let e as Importer.ImportFailure {
            throw e
        } catch let e as JException {
            throw cannotOpen(e.message ?? String(describing: type(of: e)))
        }
        let out = JMap<ExactText, Importer.Table>()
        for i in 0..<book.sheets.size() {
            let name: BiffSheetName = try book.names.getChecked(i)
            if !name.visible {
                continue
            }
            let builder = Importer.TableBuilder()
            for row in book.sheets.get(i) {
                let cells = JList<String>()
                // the library keeps the length of a row in 16 bits: beyond column 32766 it is negative
                let last: Int = row.last + 1 > 32767 ? 0 : row.last + 1
                for c in 0..<last {
                    if let cell: BiffCell = row.cells.get(c) {
                        cells.add(try text(cell))
                    } else {
                        cells.add("")
                    }
                }
                try builder.add(row.number + 1, cells)
            }
            out.put(ExactText(name.name), try builder.finish())
        }
        if out.isEmpty() {
            throw Importer.ImportFailure("The workbook has no visible sheet.")
        }
        return out
    }
}
