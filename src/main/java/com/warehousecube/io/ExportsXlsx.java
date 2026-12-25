package com.warehousecube.io;

import com.warehousecube.core.Values;
import com.warehousecube.util.Py;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.List;
import java.util.Set;
import javax.xml.namespace.QName;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.xmlbeans.XmlCursor;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCell;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTFont;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTStylesheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellType;

/**
 * The workbooks of the reports: sheets of a header row (bold white on blue, wrapped, frozen)
 * and plain rows under it, with a width for every column of the header.
 */
final class ExportsXlsx {
    private static final String MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final Set<String> ERROR_CODES = Set.of("#NULL!", "#DIV/0!", "#VALUE!", "#REF!", "#NAME?", "#NUM!", "#N/A");

    private final XSSFWorkbook wb = new XSSFWorkbook();
    private final XSSFCellStyle head;
    private XSSFCellStyle bold;
    private XSSFSheet last;

    ExportsXlsx() {
        // the look every cell starts from: the theme's text colour, and the style named "Normal"
        CTFont base = wb.getFontAt(0).getCTFont();
        while (base.sizeOfColorArray() > 0) {
            base.removeColor(0);
        }
        base.addNewColor().setTheme(1);
        CTStylesheet styles = wb.getStylesSource().getCTStylesheet();
        if (!styles.isSetCellStyles()) {
            try (XmlCursor at = styles.newCursor()) {
                at.toEndToken();
                at.beginElement(new QName(MAIN_NS, "cellStyles"));
                at.insertAttributeWithValue("count", "1");
                at.beginElement(new QName(MAIN_NS, "cellStyle"));
                at.insertAttributeWithValue("name", "Normal");
                at.insertAttributeWithValue("xfId", "0");
                at.insertAttributeWithValue("builtinId", "0");
            }
        }
        head = wb.createCellStyle();
        head.setFont(boldFont(new byte[] {0, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}));
        head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        head.setFillForegroundColor(new XSSFColor(new byte[] {0, 0x1C, 0x64, (byte) 0xD0}, null));
        head.setFillBackgroundColor(new XSSFColor(new byte[] {0, 0, 0, 0}, null));
        head.setWrapText(true);
        head.setVerticalAlignment(VerticalAlignment.CENTER);
    }

    /** A font that states only that it is bold, and its colour when one is given. */
    private XSSFFont boldFont(byte[] argb) {
        XSSFFont font = wb.createFont();
        CTFont ct = font.getCTFont();
        while (ct.sizeOfNameArray() > 0) {
            ct.removeName(0);
        }
        while (ct.sizeOfSzArray() > 0) {
            ct.removeSz(0);
        }
        while (ct.sizeOfFamilyArray() > 0) {
            ct.removeFamily(0);
        }
        while (ct.sizeOfSchemeArray() > 0) {
            ct.removeScheme(0);
        }
        while (ct.sizeOfColorArray() > 0) {
            ct.removeColor(0);
        }
        ct.addNewB().setVal(true);
        if (argb != null) {
            ct.addNewColor().setRgb(argb);
        }
        return font;
    }

    /**
     * A float with at most 16 significant digits and no trailing zeros ({@code 127}, {@code 121.9},
     * {@code 1e+20}): the form in which numbers are stored in the workbook.
     */
    static String sixteenDigits(double x) {
        if (Double.isNaN(x)) {
            return "nan";
        }
        if (Double.isInfinite(x)) {
            return x > 0 ? "inf" : "-inf";
        }
        if (x == 0) {
            return 1 / x < 0 ? "-0" : "0";
        }
        BigDecimal d = new BigDecimal(x).round(new MathContext(16, RoundingMode.HALF_EVEN));
        String sign = d.signum() < 0 ? "-" : "";
        d = d.abs().stripTrailingZeros();
        String digits = d.unscaledValue().toString();
        int exp10 = digits.length() - 1 - d.scale();
        if (exp10 < -4 || exp10 >= 16) {
            String mantissa = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
            return sign + mantissa + "e" + (exp10 < 0 ? "-" : "+") + (Math.abs(exp10) < 10 ? "0" : "") + Math.abs(exp10);
        }
        return sign + d.toPlainString();
    }

    /**
     * Text as a cell holds it: at most 32,767 characters, none of the control characters a sheet
     * cannot hold, and line feeds for carriage returns.
     */
    private static String checked(String value) {
        if (value.codePointCount(0, value.length()) > 32767) {
            value = value.substring(0, value.offsetByCodePoints(0, 32767));
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c <= 0x08 || c == 0x0B || c == 0x0C || (c >= 0x0E && c <= 0x1F)) {
                throw new IllegalStateException(value + " cannot be used in worksheets.");
            }
        }
        // A carriage return in a sheet's text is read as a line feed by every reader of the file.
        return value.replace('\r', '\n');
    }

    /**
     * Puts a value in a cell: numbers as numbers, text as text; text that starts with an equals
     * sign is a formula and the names of error values are error values, as a spreadsheet takes
     * them when typed in.
     */
    private static void put(XSSFRow row, int column, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof Boolean b) {
            row.createCell(column).setCellValue(b);
        } else if (value instanceof Number n) {
            XSSFCell cell = row.createCell(column);
            double d = n instanceof BigInteger big ? big.doubleValue() : n.doubleValue();
            cell.setCellValue(d);
            cell.getCTCell().setV(sixteenDigits(d));
        } else if (value instanceof String s) {
            String text = checked(s);
            XSSFCell cell = row.createCell(column);
            CTCell ct = cell.getCTCell();
            if (text.length() > 1 && text.startsWith("=")) {
                ct.addNewF().setStringValue(text.substring(1));
                ct.setV("");
            } else if (ERROR_CODES.contains(text)) {
                ct.setT(STCellType.E);
                ct.setV(text);
            } else if (text.isEmpty()) {
                ct.setT(STCellType.INLINE_STR);
            } else {
                cell.setCellValue(text);
            }
        } else {
            throw new IllegalArgumentException("Cannot convert " + Values.repr(value) + " to Excel");
        }
    }

    /** Adds a sheet: the header, the rows, a width for every header column, the header kept in view. */
    void sheet(String title, List<String> header, List<? extends List<?>> rows, int[] widths) {
        XSSFSheet ws = wb.createSheet(title);
        int at = 0;
        XSSFRow first = ws.createRow(at++);
        for (int i = 0; i < header.size(); i++) {
            put(first, i, header.get(i));
        }
        for (int i = 0; i < first.getLastCellNum(); i++) {
            XSSFCell cell = first.getCell(i);
            if (cell != null) {
                cell.setCellStyle(head);
            }
        }
        for (List<?> r : rows) {
            int n = at++;
            if (r.isEmpty()) {
                continue;
            }
            XSSFRow row = ws.createRow(n);
            for (int i = 0; i < r.size(); i++) {
                put(row, i, r.get(i));
            }
        }
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i);
            int width = widths != null && i < widths.length ? widths[i]
                    : Math.max(12, Math.min(40, name.codePointCount(0, name.length()) + 4));
            ws.setColumnWidth(i, width * 256);
        }
        ws.createFreezePane(0, 1);
        last = ws;
        lastRows = rows;
    }

    private List<? extends List<?>> lastRows;

    /** In the sheet just added: a row that has a first cell and nothing next to it is a title, in bold. */
    void boldTitles() {
        if (bold == null) {
            bold = wb.createCellStyle();
            bold.setFont(boldFont(null));
        }
        for (int i = 0; i < lastRows.size(); i++) {
            List<?> r = lastRows.get(i);
            if (r.isEmpty() || !Py.truthy(r.get(0)) || (r.size() > 1 && r.get(1) != null)) {
                continue;
            }
            XSSFRow row = last.getRow(i + 1);
            XSSFCell cell = row == null ? null : row.getCell(0);
            if (cell != null) {
                cell.setCellStyle(bold);
            }
        }
    }

    byte[] bytes() {
        try (wb) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
