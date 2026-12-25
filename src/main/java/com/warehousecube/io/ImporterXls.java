package com.warehousecube.io;

import com.warehousecube.io.Importer.ImportFailure;
import com.warehousecube.io.Importer.Table;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.hssf.usermodel.HSSFCell;
import org.apache.poi.hssf.usermodel.HSSFRow;
import org.apache.poi.hssf.usermodel.HSSFSheet;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.poifs.filesystem.DirectoryNode;
import org.apache.poi.poifs.filesystem.Entry;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.SheetVisibility;

/**
 * Reads the sheets of a legacy Excel workbook (.xls) as tables of text. Numbers are floats here
 * (a date is its serial number), truth values are yes or no, errors and blank cells are empty,
 * and a formula gives the value last calculated for it.
 */
final class ImporterXls {
    private ImporterXls() {
    }

    private static final byte[] SIGNATURE = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1,
        0x1A, (byte) 0xE1};

    static boolean isCompoundDocument(byte[] data) {
        if (data.length < 8) {
            return false;
        }
        for (int i = 0; i < 8; i++) {
            if (data[i] != SIGNATURE[i]) {
                return false;
            }
        }
        return true;
    }

    /** Bytes the way they are shown in a message: {@code b'not a wo'}, with escapes for what cannot be printed. */
    static String bytesText(byte[] data, int from, int to) {
        boolean single = false;
        boolean dbl = false;
        for (int i = from; i < to; i++) {
            single |= data[i] == '\'';
            dbl |= data[i] == '"';
        }
        char q = single && !dbl ? '"' : '\'';
        StringBuilder b = new StringBuilder("b").append(q);
        for (int i = from; i < to; i++) {
            int c = data[i] & 0xFF;
            if (c == q || c == '\\') {
                b.append('\\').append((char) c);
            } else if (c == '\t') {
                b.append("\\t");
            } else if (c == '\n') {
                b.append("\\n");
            } else if (c == '\r') {
                b.append("\\r");
            } else if (c < ' ' || c >= 0x7F) {
                b.append(String.format(Locale.ROOT, "\\x%02x", c));
            } else {
                b.append((char) c);
            }
        }
        return b.append(q).toString();
    }

    private static ImportFailure cannotOpen(String why) {
        return new ImportFailure("The .xls workbook could not be opened: " + why + ". Save it as .xlsx and try again.");
    }

    private static String text(HSSFCell cell, CellType type) {
        switch (type) {
            case NUMERIC:
                return ImporterXlsx.floatText(cell.getNumericCellValue());
            case STRING:
                return ImporterText.strip(cell.getRichStringCellValue().getString());
            case BOOLEAN:
                return cell.getBooleanCellValue() ? "yes" : "no";
            default:
                return "";
        }
    }

    /** {sheet name: table, or why the sheet cannot be used}, for the visible sheets in workbook order. */
    static Map<String, Table> read(byte[] data) {
        if (!isCompoundDocument(data)) {
            // a bare record stream must begin with the record that opens a workbook or sheet
            if (data.length < 2) {
                throw cannotOpen("Unsupported format, or corrupt file: Expected BOF record; met end of file");
            }
            int opcode = (data[0] & 0xFF) | ((data[1] & 0xFF) << 8);
            if (opcode != 0x0809 && opcode != 0x0409 && opcode != 0x0209 && opcode != 0x0009) {
                throw cannotOpen("Unsupported format, or corrupt file: Expected BOF record; found "
                        + bytesText(data, 0, Math.min(8, data.length)));
            }
            throw cannotOpen("Unsupported format, or corrupt file: workbooks older than Excel 97 that are not "
                    + "compound documents cannot be read");
        }
        HSSFWorkbook book;
        try {
            POIFSFileSystem fs = new POIFSFileSystem(new ByteArrayInputStream(data));
            DirectoryNode root = fs.getRoot();
            boolean found = false;
            for (Entry e : root) {
                String name = e.getName().toLowerCase(Locale.ROOT);
                if (name.equals("workbook") || name.equals("book")) {
                    found = true;
                }
            }
            if (!found) {
                throw cannotOpen("Can't find workbook in OLE2 compound document");
            }
            book = new HSSFWorkbook(fs);
        } catch (IOException | RuntimeException e) {
            if (e instanceof ImportFailure f) {
                throw f;
            }
            String why = e.getMessage();
            throw cannotOpen(why == null ? e.getClass().getSimpleName() : why);
        }
        Map<String, Table> out = new LinkedHashMap<>();
        try (book) {
            for (int i = 0; i < book.getNumberOfSheets(); i++) {
                if (book.getSheetVisibility(i) != SheetVisibility.VISIBLE) {
                    continue;
                }
                HSSFSheet sheet = book.getSheetAt(i);
                Importer.TableBuilder builder = new Importer.TableBuilder();
                for (int r = sheet.getFirstRowNum(); r >= 0 && r <= sheet.getLastRowNum(); r++) {
                    HSSFRow row = sheet.getRow(r);
                    if (row == null) {
                        continue;
                    }
                    List<String> cells = new ArrayList<>();
                    int last = row.getLastCellNum();
                    for (int c = 0; c < last; c++) {
                        HSSFCell cell = row.getCell(c);
                        if (cell == null) {
                            cells.add("");
                            continue;
                        }
                        CellType type = cell.getCellType();
                        if (type == CellType.FORMULA) {
                            type = cell.getCachedFormulaResultType();
                        }
                        cells.add(text(cell, type));
                    }
                    builder.add(r + 1L, cells);
                }
                out.put(book.getSheetName(i), builder.finish());
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        if (out.isEmpty()) {
            throw new ImportFailure("The workbook has no visible sheet.");
        }
        return out;
    }
}
