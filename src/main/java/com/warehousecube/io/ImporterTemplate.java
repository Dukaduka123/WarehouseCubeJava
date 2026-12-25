package com.warehousecube.io;

import com.warehousecube.io.Importer.TemplateTable;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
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
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTFont;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTStylesheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellType;

/** Writes the import template as an Excel workbook. */
final class ImporterTemplate {
    private ImporterTemplate() {
    }

    private static final String MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";

    private static final String[] README = {
        "WarehouseCubeApp freight import template",
        "",
        "One row per kind of freight. Only Length, Width and Height are required; Quantity is 1 when the column is missing.",
        "Delete the example rows before importing your own freight.",
        "",
        "Units: the size and weight columns name their unit in the header, e.g. 'Length (in)'. If you rename a",
        "header so that it no longer names a unit, the application asks you for the unit. It never guesses.",
        "",
        "Weight: leave it empty if it is not known. Such freight is planned by size only, and the plan says so.",
        "Stackable / Upright only / Fragile / Floor only: yes or no.",
        "Max stacking weight: the weight one unit can carry on top of it.",
        "Max stacking layers: how many units high a stack may be, counting the bottom one.",
        "Allowed rotations: any (any side up), upright (this side up; may be turned on the floor), fixed (do not turn).",
        "Delivery stop: 1 = first delivery. Priority: higher numbers load first when not everything fits.",
        "Freight type: carton, pallet, crate, long, appliance, furniture, irregular.",
        "Product category: free text; used for stacking-compatibility rules and for colouring the 3D view.",
        "",
        "Packing and pallets (all optional):",
        "Quantity is the quantity ordered. Quantity packed: how many of them are packed so far (or give a",
        "'Quantity remaining' or a 'Packing status' column: Packed / In Packing).",
        "Pallet label: the label of the pallet this row's packed boxes stand on. Several rows may name one pallet",
        "(a mixed pallet), and one order line may be on several pallets: repeat the row with the same Order number,",
        "Order line and SKU, and give the boxes on each pallet in Quantity packed.",
    };

    /**
     * Puts a value in a cell. Whole numbers are stored without a decimal point, so that they are
     * whole numbers again when the workbook is read; an empty text is a cell without content.
     */
    private static void put(XSSFRow row, int column, Object value) {
        if (value == null) {
            return;
        }
        XSSFCell cell = row.createCell(column);
        if (value instanceof Boolean b) {
            cell.setCellValue(b);
        } else if (value instanceof Long || value instanceof Integer || value instanceof BigInteger) {
            cell.setCellValue(((Number) value).doubleValue());
            cell.getCTCell().setV(value.toString());
        } else if (value instanceof Number n) {
            cell.setCellValue(n.doubleValue());
            cell.getCTCell().setV(sixteenDigits(n.doubleValue()));
        } else {
            String text = value.toString();
            if (text.isEmpty()) {
                cell.getCTCell().setT(STCellType.INLINE_STR);
            } else {
                cell.setCellValue(text);
            }
        }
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

    private static void append(XSSFSheet sheet, List<?> values) {
        XSSFRow row = sheet.createRow(sheet.getPhysicalNumberOfRows());
        for (int i = 0; i < values.size(); i++) {
            put(row, i, values.get(i));
        }
    }

    /** A font that states only what is asked for: bold, and a colour or a size. */
    private static XSSFFont boldFont(XSSFWorkbook wb, byte[] argb, Double size) {
        XSSFFont font = wb.createFont();
        CTFont ct = font.getCTFont();
        while (ct.sizeOfNameArray() > 0) {
            ct.removeName(0);
        }
        while (ct.sizeOfSzArray() > 0) {
            ct.removeSz(0);
        }
        ct.addNewB().setVal(true);
        if (argb != null) {
            ct.addNewColor().setRgb(argb);
        }
        if (size != null) {
            ct.addNewSz().setVal(size);
        }
        return font;
    }

    static byte[] workbook(TemplateTable table, boolean examples, List<List<Object>> extraRows) {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            // the look every cell starts from: the theme's text colour, and the style named "Normal"
            CTFont base = wb.getFontAt(0).getCTFont();
            while (base.sizeOfColorArray() > 0) {
                base.removeColor(0);
            }
            base.addNewColor().setTheme(1);
            CTStylesheet sheetStyles = wb.getStylesSource().getCTStylesheet();
            try (XmlCursor at = sheetStyles.newCursor()) {
                at.toEndToken();
                at.beginElement(new QName(MAIN_NS, "cellStyles"));
                at.insertAttributeWithValue("count", "1");
                at.beginElement(new QName(MAIN_NS, "cellStyle"));
                at.insertAttributeWithValue("name", "Normal");
                at.insertAttributeWithValue("xfId", "0");
                at.insertAttributeWithValue("builtinId", "0");
            }
            XSSFSheet ws = wb.createSheet("Freight");
            append(ws, table.header());
            List<List<Object>> rows = new ArrayList<>(table.rows());
            if (extraRows != null) {
                rows.addAll(extraRows);
            }
            for (List<Object> r : rows) {
                append(ws, r);
            }
            XSSFCellStyle head = wb.createCellStyle();
            head.setFont(boldFont(wb, new byte[] {0, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}, null));
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setFillForegroundColor(new XSSFColor(new byte[] {0, 0x1C, 0x64, (byte) 0xD0}, null));
            head.setFillBackgroundColor(new XSSFColor(new byte[] {0, 0, 0, 0}, null));
            head.setWrapText(true);
            head.setVerticalAlignment(VerticalAlignment.CENTER);
            XSSFRow first = ws.getRow(0);
            for (int i = 0; i < table.header().size(); i++) {
                first.getCell(i).setCellStyle(head);
                String name = table.header().get(i);
                int width = Math.max(12, Math.min(34, name.codePointCount(0, name.length()) + 4));
                ws.setColumnWidth(i, width * 256);
            }
            first.setHeightInPoints(32);
            ws.createFreezePane(0, 1);

            XSSFSheet notes = wb.createSheet("Read me");
            for (int i = 0; i < README.length; i++) {
                List<Object> line = new ArrayList<>();
                line.add(i == 3 && !examples ? "" : README[i]);
                append(notes, line);
            }
            notes.setColumnWidth(0, 110 * 256);
            XSSFCellStyle title = wb.createCellStyle();
            title.setFont(boldFont(wb, null, 13.0));
            notes.getRow(0).getCell(0).setCellStyle(title);

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
