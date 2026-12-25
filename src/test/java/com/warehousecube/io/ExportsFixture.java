package com.warehousecube.io;

import com.lowagie.text.pdf.PdfDictionary;
import com.lowagie.text.pdf.PdfName;
import com.lowagie.text.pdf.PdfObject;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCell;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCellAlignment;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCol;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTColor;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCols;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTFill;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTFont;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheetView;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTXf;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellType;

/**
 * What the reference tests of {@link Exports} share: the recorded cases, the fixed clock they
 * were recorded with, and the descriptions of workbooks and PDF files that are compared.
 */
final class ExportsFixture {
    private ExportsFixture() {
    }

    static final String GOLDEN = "/golden/io/exports/";

    /** The reports were recorded at 2026-01-31 09:05. */
    static void fixClock() {
        Exports.clock = () -> LocalDateTime.of(2026, 1, 31, 9, 5, 7);
    }

    static byte[] resource(String path) {
        try (InputStream in = ExportsFixture.class.getResourceAsStream(GOLDEN + path)) {
            if (in == null) {
                throw new IllegalStateException("No reference file " + GOLDEN + path);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Object load(String path) {
        byte[] raw = resource(path);
        if (path.endsWith(".gz")) {
            try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(raw))) {
                raw = in.readAllBytes();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return Json.loads(new String(raw, StandardCharsets.UTF_8));
    }

    static Map<String, Object> loadMap(String path) {
        return Py.map(load(path));
    }

    private static final Map<String, String> PROJECTS = new HashMap<>();

    /** A fresh copy of a recorded project. */
    static synchronized Map<String, Object> project(Object key) {
        String text = PROJECTS.computeIfAbsent((String) key, k -> {
            byte[] raw = resource("projects/" + k + ".json.gz");
            try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(raw))) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        return Py.map(Json.loads(text));
    }

    static List<String> names(String kind) {
        List<String> out = new ArrayList<>();
        for (Object n : Py.list(loadMap("index.json").get(kind))) {
            out.add((String) n);
        }
        return out;
    }

    /**
     * The result of a report as the reference records it: the value, {@code {"error": message}}
     * when the report refuses with a message, {@code {"crash": ...}} when it breaks down.
     */
    static Object outcome(Supplier<Object> call) {
        try {
            return call.get();
        } catch (NumberFormatException e) {
            return Py.dict("crash", e.getClass().getSimpleName(), "message", String.valueOf(e.getMessage()));
        } catch (IllegalArgumentException e) {
            return Py.dict("error", e.getMessage());
        } catch (RuntimeException | StackOverflowError e) {
            return Py.dict("crash", e.getClass().getSimpleName(), "message", String.valueOf(e.getMessage()));
        }
    }

    static boolean isCrash(Object recorded) {
        return recorded instanceof Map<?, ?> m && m.containsKey("crash");
    }

    static boolean isError(Object recorded) {
        return recorded instanceof Map<?, ?> m && m.containsKey("error");
    }

    /** Recorded answers of the pallet arranging module, by pallet. */
    static void recordedCapacities(Map<String, Object> project, Object recorded) {
        if (!(recorded instanceof Map<?, ?> m) || !m.containsKey("list")) {
            Exports.stackCapacity = (p, pallet, view) -> {
                throw new IllegalStateException("the recorded call broke down");
            };
            return;
        }
        Map<Object, Object> byPallet = new IdentityHashMap<>();
        List<Object> pallets = Py.list(project.get("pallets"));
        List<Object> answers = Py.list(m.get("list"));
        for (int i = 0; i < pallets.size(); i++) {
            byPallet.put(pallets.get(i), answers.get(i));
        }
        Exports.stackCapacity = (p, pallet, view) -> Py.copyMap(byPallet.get(pallet));
    }

    // ------------------------------------------------------------------------- workbooks
    private static String color(CTColor c, boolean present) {
        if (!present || c == null) {
            return null;
        }
        if (c.isSetRgb()) {
            return "rgb:" + HexFormat.of().withUpperCase().formatHex(c.getRgb());
        }
        if (c.isSetTheme()) {
            return "theme:" + c.getTheme();
        }
        if (c.isSetIndexed()) {
            return "indexed:" + c.getIndexed();
        }
        return "rgb:00000000";
    }

    private static String fillColor(CTColor c) {
        return c == null ? "rgb:00000000" : color(c, true);
    }

    private static Map<String, Object> style(StylesTable styles, int index) {
        CTXf xf = styles.getCellXfAt(index);
        Map<String, Object> out = new LinkedHashMap<>();
        String format = styles.getStyleAt(index).getDataFormatString();
        out.put("number_format", format);
        CTFont f = styles.getFontAt((int) xf.getFontId()).getCTFont();
        Map<String, Object> font = new LinkedHashMap<>();
        font.put("name", f.sizeOfNameArray() > 0 ? f.getNameArray(0).getVal() : null);
        font.put("size", f.sizeOfSzArray() > 0 ? (Object) f.getSzArray(0).getVal() : null);
        font.put("bold", f.sizeOfBArray() > 0 && f.getBArray(0).getVal());
        font.put("italic", f.sizeOfIArray() > 0 && f.getIArray(0).getVal());
        font.put("underline", f.sizeOfUArray() > 0 ? f.getUArray(0).getVal().toString() : null);
        font.put("strike", f.sizeOfStrikeArray() > 0 && f.getStrikeArray(0).getVal());
        font.put("color", f.sizeOfColorArray() > 0 ? color(f.getColorArray(0), true) : null);
        out.put("font", font);
        CTFill fill = styles.getFillAt((int) xf.getFillId()).getCTFill();
        Map<String, Object> fillOut = new LinkedHashMap<>();
        String type = fill.isSetPatternFill() && fill.getPatternFill().isSetPatternType()
                ? fill.getPatternFill().getPatternType().toString() : null;
        fillOut.put("type", "none".equals(type) ? null : type);
        fillOut.put("fg", fillColor(fill.isSetPatternFill() && fill.getPatternFill().isSetFgColor() ? fill.getPatternFill().getFgColor() : null));
        fillOut.put("bg", fillColor(fill.isSetPatternFill() && fill.getPatternFill().isSetBgColor() ? fill.getPatternFill().getBgColor() : null));
        out.put("fill", fillOut);
        CTCellAlignment a = xf.isSetAlignment() ? xf.getAlignment() : null;
        Map<String, Object> alignment = new LinkedHashMap<>();
        alignment.put("horizontal", a != null && a.isSetHorizontal() ? a.getHorizontal().toString() : null);
        alignment.put("vertical", a != null && a.isSetVertical() ? a.getVertical().toString() : null);
        alignment.put("wrap", a != null && a.isSetWrapText() && a.getWrapText());
        alignment.put("rotation", a != null && a.isSetTextRotation() ? a.getTextRotation().longValue() : 0L);
        alignment.put("indent", a != null && a.isSetIndent() ? a.getIndent() : 0L);
        out.put("alignment", alignment);
        List<Object> border = new ArrayList<>();
        var b = styles.getBorderAt((int) xf.getBorderId()).getCTBorder();
        border.add(b.isSetLeft() && b.getLeft().isSetStyle() ? b.getLeft().getStyle().toString() : null);
        border.add(b.isSetRight() && b.getRight().isSetStyle() ? b.getRight().getStyle().toString() : null);
        border.add(b.isSetTop() && b.getTop().isSetStyle() ? b.getTop().getStyle().toString() : null);
        border.add(b.isSetBottom() && b.getBottom().isSetStyle() ? b.getBottom().getStyle().toString() : null);
        out.put("border", border);
        return out;
    }

    /** A number as a reader of the file takes it: whole unless it is written with a point or an exponent. */
    private static Object number(String text) {
        if (text.indexOf('.') >= 0 || text.indexOf('e') >= 0 || text.indexOf('E') >= 0) {
            return Double.parseDouble(text);
        }
        return Long.parseLong(text);
    }

    /**
     * A workbook as a document: per sheet the title, state, frozen pane, merged ranges, column
     * widths, row heights, the distinct looks of cells and every cell that has a value or a look
     * of its own as {@code [address, kind, value, look]}. The same description
     * {@code parity/xlsx_describe.py} makes of the original's workbooks.
     */
    static Map<String, Object> describeWorkbook(byte[] data) {
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(data))) {
            StylesTable table = wb.getStylesSource();
            List<Object> sheets = new ArrayList<>();
            for (int n = 0; n < wb.getNumberOfSheets(); n++) {
                XSSFSheet ws = wb.getSheetAt(n);
                CTWorksheet ct = ws.getCTWorksheet();
                List<Object> styles = new ArrayList<>();
                Map<Object, Long> index = new HashMap<>();
                List<Object> cells = new ArrayList<>();
                Map<String, Object> heights = new LinkedHashMap<>();
                for (Row row : ws) {
                    if (((org.apache.poi.xssf.usermodel.XSSFRow) row).getCTRow().isSetHt()) {
                        heights.put(String.valueOf(row.getRowNum() + 1), ((org.apache.poi.xssf.usermodel.XSSFRow) row).getCTRow().getHt());
                    }
                    for (Cell cell : row) {
                        CTCell c = ((XSSFCell) cell).getCTCell();
                        boolean styled = c.isSetS() && c.getS() != 0;
                        String kind = "n";
                        Object value = null;
                        STCellType.Enum t = c.isSetT() ? c.getT() : STCellType.N;
                        if (c.isSetF()) {
                            kind = "f";
                            value = "=" + c.getF().getStringValue();
                        } else if (t == STCellType.S || t == STCellType.INLINE_STR || t == STCellType.STR) {
                            String text = cell.getStringCellValue();
                            if (!text.isEmpty()) {
                                kind = "s";
                                value = text;
                            }
                        } else if (t == STCellType.B) {
                            kind = "b";
                            value = "1".equals(c.getV());
                        } else if (t == STCellType.E) {
                            kind = "e";
                            value = c.getV();
                        } else if (c.isSetV() && !c.getV().isEmpty()) {
                            value = number(c.getV());
                        }
                        if (value == null && !styled) {
                            continue;
                        }
                        Map<String, Object> st = style(table, c.isSetS() ? (int) c.getS() : 0);
                        Long si = index.get(st);
                        if (si == null) {
                            si = (long) styles.size();
                            index.put(st, si);
                            styles.add(st);
                        }
                        cells.add(Py.listOf(new CellReference(cell).formatAsString(false), kind, value, si));
                    }
                }
                TreeMap<Integer, Double> widths = new TreeMap<>();
                for (CTCols cols : ct.getColsList()) {
                    for (CTCol col : cols.getColList()) {
                        if (!col.isSetWidth()) {
                            continue;
                        }
                        for (long i = col.getMin(); i <= col.getMax(); i++) {
                            widths.put((int) i, col.getWidth());
                        }
                    }
                }
                Map<String, Object> widthsOut = new LinkedHashMap<>();
                widths.forEach((i, w) -> widthsOut.put(CellReference.convertNumToColString(i - 1), w));
                String freeze = null;
                if (ct.isSetSheetViews() && ct.getSheetViews().sizeOfSheetViewArray() > 0) {
                    CTSheetView view = ct.getSheetViews().getSheetViewArray(0);
                    if (view.isSetPane()) {
                        freeze = view.getPane().getTopLeftCell();
                    }
                }
                List<Object> merged = new ArrayList<>();
                ws.getMergedRegions().stream().map(r -> r.formatAsString()).sorted().forEach(merged::add);
                Map<String, Object> sheet = new LinkedHashMap<>();
                sheet.put("title", ws.getSheetName());
                sheet.put("state", wb.isSheetHidden(n) ? "hidden" : wb.isSheetVeryHidden(n) ? "veryHidden" : "visible");
                sheet.put("freeze", freeze);
                sheet.put("merged", merged);
                sheet.put("widths", widthsOut);
                sheet.put("heights", heights);
                sheet.put("styles", styles);
                sheet.put("cells", cells);
                sheets.add(sheet);
            }
            return Py.dict("sheets", sheets);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------------------ PDF
    /** Text without any white space: what is compared between two reports. */
    static String squeeze(String text) {
        StringBuilder b = new StringBuilder();
        text.codePoints().filter(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c)).forEach(b::appendCodePoint);
        return b.toString();
    }

    /** What a PDF reader finds in a report: its pages with their size, their text and the number of pictures. */
    record PdfPage(double width, double height, String text, long images) {
    }

    static List<PdfPage> readPdf(byte[] data) {
        try {
            PdfReader reader = new PdfReader(data);
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            List<PdfPage> pages = new ArrayList<>();
            for (int i = 1; i <= reader.getNumberOfPages(); i++) {
                long images = 0;
                PdfDictionary resources = reader.getPageN(i).getAsDict(PdfName.RESOURCES);
                PdfDictionary xobjects = resources == null ? null : resources.getAsDict(PdfName.XOBJECT);
                if (xobjects != null) {
                    for (PdfName key : xobjects.getKeys()) {
                        PdfObject o = PdfReader.getPdfObject(xobjects.get(key));
                        if (o instanceof PdfDictionary d && PdfName.IMAGE.equals(d.getAsName(PdfName.SUBTYPE))) {
                            images++;
                        }
                    }
                }
                pages.add(new PdfPage(reader.getPageSize(i).getWidth(), reader.getPageSize(i).getHeight(),
                        extractor.getTextFromPage(i), images));
            }
            reader.close();
            return pages;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String upper(String s) {
        return s.toUpperCase(Locale.ROOT);
    }
}
