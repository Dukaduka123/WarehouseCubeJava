package com.warehousecube.io;

import com.warehousecube.io.Importer.ImportFailure;
import com.warehousecube.io.Importer.Table;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.utils.SeekableInMemoryByteChannel;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Reads the sheets of an Excel workbook (.xlsx, .xlsm) as tables of text, from the stored values:
 * a formula gives the value last calculated for it.
 *
 * <p>What a cell gives: text as it is; a whole number written without a decimal point as that
 * whole number, any other number as a float; a truth value as yes or no; a number in a cell
 * formatted as a date, time or duration as that date ({@code 2024-01-15 00:00:00}), time
 * ({@code 13:30:00}) or duration; an error as its code ({@code #DIV/0!}).
 *
 * <p>A sheet that states its size (the {@code dimension} entry) is read only within that size, and
 * rows are numbered as the sheet numbers them.
 */
final class ImporterXlsx {
    private ImporterXlsx() {
    }

    private static final String MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String CONTENT_TYPES = "[Content_Types].xml";
    private static final String SHARED_STRINGS =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml";
    private static final String XLSM = "application/vnd.ms-excel.sheet.macroEnabled.main+xml";
    private static final String XLTX = "application/vnd.openxmlformats-officedocument.spreadsheetml.template.main+xml";
    private static final String XLTM = "application/vnd.ms-excel.template.macroEnabled.main+xml";
    private static final String STYLES = "xl/styles.xml";

    /** The workbook cannot be opened; the message says why. */
    private static final class LoadError extends RuntimeException {
        private static final long serialVersionUID = 1L;

        LoadError(String message) {
            super(message);
        }
    }

    /** A part of the workbook cannot be understood; reported as a workbook that cannot be read. */
    private static final class ValueProblem extends RuntimeException {
        private static final long serialVersionUID = 1L;

        ValueProblem(String message) {
            super(message);
        }
    }

    /** Ends the reading of a part early. */
    private static final class Stop extends SAXException {
        private static final long serialVersionUID = 1L;

        Stop() {
            super("stop");
        }
    }

    // ------------------------------------------------------------------ the archive
    private static InputStream open(ZipFile zip, String name) throws IOException {
        ZipArchiveEntry entry = zip.getEntry(name);
        if (entry == null) {
            throw new LoadError("\"There is no item named '" + name + "' in the archive\"");
        }
        return zip.getInputStream(entry);
    }

    private static Document dom(ZipFile zip, String name) throws IOException, SAXException {
        try (InputStream in = open(zip, name)) {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setExpandEntityReferences(true);
            var builder = f.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            return builder.parse(in);
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void sax(InputStream in, DefaultHandler handler) throws IOException, SAXException {
        try {
            SAXParserFactory f = SAXParserFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            XMLReader reader = f.newSAXParser().getXMLReader();
            reader.setContentHandler(handler);
            reader.setErrorHandler(handler);
            reader.parse(new InputSource(in));
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Element> children(Element parent, String localName) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && localName.equals(local(e))) {
                out.add(e);
            }
        }
        return out;
    }

    private static String local(Element e) {
        return e.getLocalName() != null ? e.getLocalName() : e.getTagName();
    }

    private static String attr(Element e, String name) {
        return e.hasAttribute(name) ? e.getAttribute(name) : null;
    }

    // ------------------------------------------------------------------ paths
    private static String dirname(String path) {
        int at = path.lastIndexOf('/');
        if (at < 0) {
            return "";
        }
        String head = path.substring(0, at + 1);
        String stripped = ImporterText.stripEnd(head, "/");
        return stripped.isEmpty() ? head : stripped;
    }

    private static String basename(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static String join(String a, String b) {
        if (b.startsWith("/")) {
            return b;
        }
        if (a.isEmpty() || a.endsWith("/")) {
            return a + b;
        }
        return a + "/" + b;
    }

    private static String normpath(String path) {
        if (path.isEmpty()) {
            return ".";
        }
        int slashes = path.startsWith("/") ? (path.startsWith("//") && !path.startsWith("///") ? 2 : 1) : 0;
        List<String> parts = new ArrayList<>();
        for (String comp : path.split("/", -1)) {
            if (comp.isEmpty() || comp.equals(".")) {
                continue;
            }
            if (!comp.equals("..") || (slashes == 0 && parts.isEmpty())
                    || (!parts.isEmpty() && parts.get(parts.size() - 1).equals(".."))) {
                parts.add(comp);
            } else if (!parts.isEmpty()) {
                parts.remove(parts.size() - 1);
            }
        }
        String out = "/".repeat(slashes) + String.join("/", parts);
        return out.isEmpty() ? "." : out;
    }

    /** Where the relationships of a part are kept: {@code xl/workbook.xml} has {@code xl/_rels/workbook.xml.rels}. */
    private static String relsPath(String path) {
        return join(join(dirname(path), "_rels"), basename(path) + ".rels");
    }

    private record Rel(String type, String target) {
    }

    /** The relationships of a part by id, with targets as paths in the archive. */
    private static Map<String, Rel> dependents(ZipFile zip, String filename) throws IOException, SAXException {
        Document doc = dom(zip, filename);
        String folder = dirname(filename);
        String parent = dirname(folder);
        Map<String, Rel> out = new LinkedHashMap<>();
        for (Element r : children(doc.getDocumentElement(), "Relationship")) {
            String target = attr(r, "Target");
            String mode = attr(r, "TargetMode");
            if (target != null && !"External".equals(mode)) {
                if (target.startsWith("/")) {
                    target = target.substring(1);
                } else {
                    target = normpath(join(parent, target));
                }
            }
            out.put(attr(r, "Id"), new Rel(attr(r, "Type"), target));
        }
        return out;
    }

    // ------------------------------------------------------------------ number formats
    private static final Map<Long, String> BUILTIN_FORMATS = new HashMap<>();

    static {
        Object[] f = {0L, "General", 1L, "0", 2L, "0.00", 3L, "#,##0", 4L, "#,##0.00",
            5L, "\"$\"#,##0_);(\"$\"#,##0)", 6L, "\"$\"#,##0_);[Red](\"$\"#,##0)",
            7L, "\"$\"#,##0.00_);(\"$\"#,##0.00)", 8L, "\"$\"#,##0.00_);[Red](\"$\"#,##0.00)",
            9L, "0%", 10L, "0.00%", 11L, "0.00E+00", 12L, "# ?/?", 13L, "# ??/??", 14L, "mm-dd-yy",
            15L, "d-mmm-yy", 16L, "d-mmm", 17L, "mmm-yy", 18L, "h:mm AM/PM", 19L, "h:mm:ss AM/PM", 20L, "h:mm",
            21L, "h:mm:ss", 22L, "m/d/yy h:mm", 37L, "#,##0_);(#,##0)", 38L, "#,##0_);[Red](#,##0)",
            39L, "#,##0.00_);(#,##0.00)", 40L, "#,##0.00_);[Red](#,##0.00)",
            41L, "_(* #,##0_);_(* \\(#,##0\\);_(* \"-\"_);_(@_)",
            42L, "_(\"$\"* #,##0_);_(\"$\"* \\(#,##0\\);_(\"$\"* \"-\"_);_(@_)",
            43L, "_(* #,##0.00_);_(* \\(#,##0.00\\);_(* \"-\"??_);_(@_)",
            44L, "_(\"$\"* #,##0.00_)_(\"$\"* \\(#,##0.00\\)_(\"$\"* \"-\"??_)_(@_)",
            45L, "mm:ss", 46L, "[h]:mm:ss", 47L, "mmss.0", 48L, "##0.0E+0", 49L, "@"};
        for (int i = 0; i < f.length; i += 2) {
            BUILTIN_FORMATS.put((Long) f[i], (String) f[i + 1]);
        }
    }

    /** Anything in quotes, and anything in square brackets except hours, minutes or seconds. */
    private static final Pattern STRIP = Pattern.compile("\"[^\\n]*?\"|\\[(?!hh?\\]|mm?\\]|ss?\\])[^\\]]*\\]");
    private static final Pattern DATE_LETTER = Pattern.compile("(?<![_\\\\])[dmhysDMHYS]");
    private static final Pattern TIMEDELTA = Pattern.compile(
            "\\[hh?\\](:mm(:ss(\\.0*)?)?)?|\\[mm?\\](:ss(\\.0*)?)?|\\[ss?\\](\\.0*)?", Pattern.CASE_INSENSITIVE);

    private static String firstSection(String fmt) {
        int at = fmt.indexOf(';');
        return at < 0 ? fmt : fmt.substring(0, at);
    }

    /** A number format shows a date or time when its first section has a date or time letter outside quotes and brackets. */
    static boolean isDateFormat(String fmt) {
        if (fmt == null) {
            return false;
        }
        return DATE_LETTER.matcher(STRIP.matcher(firstSection(fmt)).replaceAll("")).find();
    }

    /** A number format shows a duration when it counts hours, minutes or seconds in brackets: {@code [h]:mm:ss}. */
    static boolean isTimedeltaFormat(String fmt) {
        if (fmt == null) {
            return false;
        }
        return TIMEDELTA.matcher(firstSection(fmt)).find();
    }

    // ------------------------------------------------------------------ numbers written as text
    private static final Pattern FLOAT = Pattern.compile("[+-]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?");

    private static long wholeNumber(String text) {
        Long n = ImporterText.wholeNumber(text);
        if (n == null) {
            throw new ValueProblem("invalid literal for int() with base 10: '" + text + "'");
        }
        return n;
    }

    private static double floatNumber(String text) {
        String s = ImporterText.strip(text);
        if (FLOAT.matcher(s).matches()) {
            return Double.parseDouble(s);
        }
        String word = ImporterText.lower(s);
        boolean negative = word.startsWith("-");
        if (word.startsWith("+") || word.startsWith("-")) {
            word = word.substring(1);
        }
        if (word.equals("inf") || word.equals("infinity")) {
            return negative ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        if (word.equals("nan")) {
            return Double.NaN;
        }
        throw new ValueProblem("could not convert string to float: '" + text + "'");
    }

    /** The number a cell stores: whole when written without a decimal point or exponent, else a float. */
    private static Number number(String text) {
        if (text.indexOf('.') >= 0 || text.indexOf('E') >= 0 || text.indexOf('e') >= 0) {
            return floatNumber(text);
        }
        String s = ImporterText.strip(text);
        if (s.matches("[+-]?\\d+")) {
            return new BigInteger(s.startsWith("+") ? s.substring(1) : s);
        }
        Long n = ImporterText.wholeNumber(text);
        if (n == null) {
            throw new ValueProblem("invalid literal for int() with base 10: '" + text + "'");
        }
        return BigInteger.valueOf(n);
    }

    /** A float as a cell of the table shows it: whole values without a decimal point, nothing for not-a-number. */
    static String floatText(double value) {
        if (value != value) {
            return "";
        }
        if (Double.isInfinite(value)) {
            throw new ArithmeticException("cannot convert float infinity to integer");
        }
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            return Long.toString((long) value);
        }
        return Py.repr(value);
    }

    // ------------------------------------------------------------------ sheet sizes
    private static final Pattern RANGE = Pattern.compile(
            "^[$]?(?<mincol>[A-Za-z]{1,3})?[$]?(?<minrow>\\d+)?(?<sep>:[$]?(?<maxcol>[A-Za-z]{1,3})?[$]?(?<maxrow>\\d+)?)?$");

    private static long columnIndex(String letters) {
        if (letters.isEmpty() || letters.length() > 3) {
            throw new ValueProblem("'" + letters + "' is not a valid column name. Column names are from A to ZZZ");
        }
        long n = 0;
        for (int i = 0; i < letters.length(); i++) {
            char c = Character.toUpperCase(letters.charAt(i));
            if (c < 'A' || c > 'Z') {
                throw new ValueProblem("'" + letters + "' is not a valid column name. Column names are from A to ZZZ");
            }
            n = n * 26 + (c - 'A' + 1);
        }
        if (n > 18278) {
            throw new ValueProblem("'" + letters + "' is not a valid column name. Column names are from A to ZZZ");
        }
        return n;
    }

    /** The last column and the last row a sheet says it has; either may be null. */
    private record Size(Long maxCol, Long maxRow) {
    }

    private static Size boundaries(String ref) {
        String msg = ref + " is not a valid coordinate or range";
        Matcher m = RANGE.matcher(ref);
        if (!m.matches()) {
            throw new ValueProblem(msg);
        }
        String minCol = m.group("mincol");
        String minRow = m.group("minrow");
        String sep = m.group("sep");
        String maxCol = m.group("maxcol");
        String maxRow = m.group("maxrow");
        if (sep != null) {
            boolean cols = minCol != null && maxCol != null;
            boolean rows = minRow != null && maxRow != null;
            boolean anyCols = minCol != null || maxCol != null;
            boolean anyRows = minRow != null || maxRow != null;
            if (!((cols && rows) || (cols && !anyRows) || (rows && !anyCols))) {
                throw new ValueProblem(msg);
            }
        }
        Long c0 = minCol == null ? null : columnIndex(minCol);
        Long r0 = minRow == null ? null : wholeNumber(minRow);
        Long c1 = maxCol == null ? c0 : Long.valueOf(columnIndex(maxCol));
        Long r1 = maxRow == null ? r0 : Long.valueOf(wholeNumber(maxRow));
        return new Size(c1, r1);
    }

    /** The size a sheet states before its rows, or null when it states none. */
    private static Size statedSize(ZipFile zip, String path) throws IOException, SAXException {
        Size[] found = new Size[1];
        boolean[] seen = new boolean[1];
        try (InputStream in = open(zip, path)) {
            sax(in, new DefaultHandler() {
                @Override
                public void startElement(String uri, String localName, String qName, Attributes a) throws SAXException {
                    if (MAIN_NS.equals(uri) && "dimension".equals(localName)) {
                        String ref = a.getValue("", "ref");
                        if (ref == null) {
                            throw new LoadError("SheetDimension.__init__() missing 1 required positional argument: 'ref'");
                        }
                        found[0] = boundaries(ref);
                        seen[0] = true;
                        throw new Stop();
                    }
                }

                @Override
                public void endElement(String uri, String localName, String qName) throws SAXException {
                    if (MAIN_NS.equals(uri) && "sheetData".equals(localName)) {
                        throw new Stop();
                    }
                }
            });
        } catch (Stop e) {
            // enough has been read
        }
        return seen[0] ? found[0] : null;
    }

    // ------------------------------------------------------------------ text with formatting
    /**
     * Collects the text of a string entry: its plain text, then the text of each formatted run.
     * Phonetic hints are left out.
     */
    private static final class TextCollector {
        private int depth;
        private String plain;
        private final List<String> runs = new ArrayList<>();
        private String runText;
        private boolean inRun;
        private StringBuilder chars;
        private int charsDepth;

        void start(String localName) {
            depth++;
            if (depth == 1) {
                if ("t".equals(localName)) {
                    chars = new StringBuilder();
                    charsDepth = depth;
                } else if ("r".equals(localName)) {
                    inRun = true;
                    runText = null;
                }
            } else if (depth == 2 && inRun && "t".equals(localName)) {
                chars = new StringBuilder();
                charsDepth = depth;
            }
        }

        void characters(char[] ch, int start, int length) {
            if (chars != null && depth == charsDepth) {
                chars.append(ch, start, length);
            }
        }

        /** False when the entry itself has ended. */
        boolean end() {
            if (depth == 0) {
                return false;
            }
            if (chars != null && depth == charsDepth) {
                String text = chars.length() == 0 ? null : chars.toString();
                if (depth == 1) {
                    plain = text;
                } else {
                    runText = text;
                }
                chars = null;
            } else if (depth == 1 && inRun) {
                if (runText != null) {
                    runs.add(runText);
                }
                inRun = false;
            }
            depth--;
            return true;
        }

        String content() {
            StringBuilder b = new StringBuilder();
            if (plain != null) {
                b.append(plain);
            }
            for (String r : runs) {
                b.append(r);
            }
            return b.toString();
        }
    }

    private static List<String> sharedStrings(ZipFile zip, String path) throws IOException, SAXException {
        List<String> strings = new ArrayList<>();
        try (InputStream in = open(zip, path)) {
            sax(in, new DefaultHandler() {
                private TextCollector text;

                @Override
                public void startElement(String uri, String localName, String qName, Attributes a) {
                    if (text != null) {
                        text.start(localName);
                    } else if (MAIN_NS.equals(uri) && "si".equals(localName)) {
                        text = new TextCollector();
                    }
                }

                @Override
                public void characters(char[] ch, int start, int length) {
                    if (text != null) {
                        text.characters(ch, start, length);
                    }
                }

                @Override
                public void endElement(String uri, String localName, String qName) {
                    if (text != null && !text.end()) {
                        strings.add(text.content().replace("x005F_", ""));
                        text = null;
                    }
                }
            });
        }
        return strings;
    }

    // ------------------------------------------------------------------ rows
    private interface RowSink {
        /** False to stop reading. */
        boolean row(long index, List<long[]> columns, List<String> values);
    }

    private static final class SheetHandler extends DefaultHandler {
        private final List<String> strings;
        private final Set<Long> dateFormats;
        private final Set<Long> timedeltaFormats;
        private final boolean epoch1904;
        private final RowSink sink;

        private int depth;
        private int rowDepth = -1;
        private long rowCounter;
        private long colCounter;
        private List<long[]> columns;
        private List<String> values;
        // the cell being read
        private String type;
        private String coordinate;
        private String style;
        private boolean hasValue;
        private StringBuilder value;
        private boolean inValue;
        private boolean hasInline;
        private TextCollector inline;

        SheetHandler(List<String> strings, Set<Long> dateFormats, Set<Long> timedeltaFormats, boolean epoch1904,
                RowSink sink) {
            this.strings = strings;
            this.dateFormats = dateFormats;
            this.timedeltaFormats = timedeltaFormats;
            this.epoch1904 = epoch1904;
            this.sink = sink;
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes a) {
            depth++;
            if (rowDepth < 0) {
                if (MAIN_NS.equals(uri) && "row".equals(localName)) {
                    rowDepth = depth;
                    String r = a.getValue("", "r");
                    if (r != null) {
                        Long n = ImporterText.wholeNumber(r);
                        if (n != null) {
                            rowCounter = n;
                        } else {
                            double f = floatNumber(r);
                            if (f == Math.rint(f) && !Double.isInfinite(f)) {
                                rowCounter = (long) f;
                            } else {
                                throw new IllegalArgumentException(r + " is not a valid row number");
                            }
                        }
                    } else {
                        rowCounter++;
                    }
                    colCounter = 0;
                    columns = new ArrayList<>();
                    values = new ArrayList<>();
                }
                return;
            }
            if (inline != null) {
                inline.start(localName);
                return;
            }
            if (depth == rowDepth + 1) {
                type = a.getValue("", "t");
                if (type == null) {
                    type = "n";
                }
                coordinate = a.getValue("", "r");
                style = a.getValue("", "s");
                hasValue = false;
                value = null;
                hasInline = false;
            } else if (depth == rowDepth + 2 && MAIN_NS.equals(uri)) {
                if ("v".equals(localName) && !hasValue) {
                    hasValue = true;
                    value = new StringBuilder();
                    inValue = true;
                } else if ("is".equals(localName) && !hasInline) {
                    hasInline = true;
                    inline = new TextCollector();
                }
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (inline != null) {
                inline.characters(ch, start, length);
            } else if (inValue && depth == rowDepth + 2) {
                value.append(ch, start, length);
            }
        }

        private String inlineText;

        @Override
        public void endElement(String uri, String localName, String qName) throws SAXException {
            if (rowDepth < 0) {
                depth--;
                return;
            }
            if (inline != null) {
                if (!inline.end()) {
                    inlineText = inline.content();
                    inline = null;
                }
                depth--;
                return;
            }
            if (depth == rowDepth + 2) {
                inValue = false;
            } else if (depth == rowDepth + 1) {
                endCell();
            } else if (depth == rowDepth) {
                rowDepth = -1;
                depth--;
                if (!sink.row(rowCounter, columns, values)) {
                    throw new Stop();
                }
                return;
            }
            depth--;
        }

        private void endCell() {
            long styleId = 0;
            if (style != null && !style.isEmpty()) {
                styleId = wholeNumberOrFail(style);
            }
            String v = "inlineStr".equals(type) ? null : (value == null || value.length() == 0 ? null : value.toString());
            long column;
            if (coordinate != null && !coordinate.isEmpty()) {
                int idx = 0;
                for (int i = 0; i < coordinate.length(); i++) {
                    idx = i;
                    if (coordinate.charAt(i) >= '0' && coordinate.charAt(i) <= '9') {
                        break;
                    }
                }
                wholeNumberOrFail(coordinate.substring(idx));
                column = columnIndexOrFail(coordinate.substring(0, idx));
                colCounter = column;
            } else {
                colCounter++;
                column = colCounter;
            }
            String text = "";
            if (v != null) {
                switch (type) {
                    case "n": {
                        Number n;
                        try {
                            n = number(v);
                        } catch (ValueProblem e) {
                            throw new IllegalArgumentException(e.getMessage());
                        }
                        if (dateFormats.contains(styleId)) {
                            try {
                                text = timedeltaFormats.contains(styleId) ? ImporterDates.duration(n)
                                        : ImporterDates.dateTime(n, epoch1904);
                            } catch (ImporterDates.OutOfRange | IllegalArgumentException e) {
                                // marked as a date, but outside what a date can be: taken as an error value
                                text = "#VALUE!";
                            }
                        } else if (n instanceof BigInteger) {
                            text = n.toString();
                        } else {
                            text = floatText(n.doubleValue());
                        }
                        break;
                    }
                    case "s":
                        text = ImporterText.strip(strings.get((int) wholeNumberOrFail(v)));
                        break;
                    case "b":
                        text = wholeNumberOrFail(v) != 0 ? "yes" : "no";
                        break;
                    case "d":
                        text = ImporterDates.iso(v);
                        break;
                    default:
                        text = ImporterText.strip(v);
                        break;
                }
            } else if ("inlineStr".equals(type) && hasInline) {
                text = ImporterText.strip(inlineText == null ? "" : inlineText);
            }
            inlineText = null;
            columns.add(new long[] {column});
            values.add(text);
        }

        private static long wholeNumberOrFail(String text) {
            Long n = ImporterText.wholeNumber(text);
            if (n == null) {
                throw new IllegalArgumentException("invalid literal for int() with base 10: '" + text + "'");
            }
            return n;
        }

        private static long columnIndexOrFail(String letters) {
            try {
                return columnIndex(letters);
            } catch (ValueProblem e) {
                throw new IllegalArgumentException(e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ the workbook
    private record SheetRef(String title, String state, String path, Size size) {
    }

    private static final class Book {
        List<String> strings = new ArrayList<>();
        boolean epoch1904;
        Set<Long> dateFormats = new HashSet<>();
        Set<Long> timedeltaFormats = new HashSet<>();
        List<SheetRef> sheets = new ArrayList<>();
    }

    private static boolean flag(String value) {
        if (value == null) {
            return false;
        }
        return !(value.equals("false") || value.equals("f") || value.equals("0") || value.isEmpty());
    }

    private static Book load(ZipFile zip) throws IOException, SAXException {
        Book book = new Book();
        Set<String> names = new HashSet<>();
        for (Enumeration<ZipArchiveEntry> e = zip.getEntries(); e.hasMoreElements(); ) {
            names.add(e.nextElement().getName());
        }
        // the list of parts and their kinds
        Element manifest = dom(zip, CONTENT_TYPES).getDocumentElement();
        List<Element> overrides = children(manifest, "Override");
        for (Element o : overrides) {
            if (SHARED_STRINGS.equals(attr(o, "ContentType"))) {
                book.strings = sharedStrings(zip, attr(o, "PartName").substring(1));
                break;
            }
        }
        String workbookPath = null;
        outer:
        for (String type : new String[] {XLTM, XLTX, XLSM, XLSX}) {
            for (Element o : overrides) {
                if (type.equals(attr(o, "ContentType"))) {
                    workbookPath = attr(o, "PartName").substring(1);
                    break outer;
                }
            }
        }
        if (workbookPath == null) {
            // some applications reassign the default for application/xml
            for (Element d : children(manifest, "Default")) {
                String type = attr(d, "ContentType");
                if (XLTM.equals(type) || XLTX.equals(type) || XLSM.equals(type) || XLSX.equals(type)) {
                    workbookPath = "xl/workbook.xml";
                    break;
                }
            }
        }
        if (workbookPath == null) {
            throw new LoadError("File contains no valid workbook part");
        }
        Element workbook = dom(zip, workbookPath).getDocumentElement();
        for (Element pr : children(workbook, "workbookPr")) {
            book.epoch1904 = flag(attr(pr, "date1904"));
        }
        List<Element> sheetElements = new ArrayList<>();
        for (Element sheets : children(workbook, "sheets")) {
            sheetElements = children(sheets, "sheet");
        }
        // number formats: which cell styles show dates, times and durations
        if (names.contains(STYLES)) {
            Element styles = dom(zip, STYLES).getDocumentElement();
            Map<Long, String> custom = new HashMap<>();
            for (Element numFmts : children(styles, "numFmts")) {
                custom.clear();
                for (Element f : children(numFmts, "numFmt")) {
                    custom.put(wholeNumber(attr(f, "numFmtId")), attr(f, "formatCode"));
                }
            }
            List<Element> xfs = new ArrayList<>();
            for (Element cellXfs : children(styles, "cellXfs")) {
                xfs = children(cellXfs, "xf");
            }
            long idx = 0;
            for (Element xf : xfs) {
                String id = attr(xf, "numFmtId");
                long numFmtId = id == null ? 0 : wholeNumber(id);
                String fmt = custom.containsKey(numFmtId) ? custom.get(numFmtId) : BUILTIN_FORMATS.get(numFmtId);
                if (isDateFormat(fmt)) {
                    book.dateFormats.add(idx);
                }
                if (isTimedeltaFormat(fmt)) {
                    book.timedeltaFormats.add(idx);
                }
                idx++;
            }
        }
        // the sheets, in the order of the workbook
        Map<String, Rel> rels = null;
        for (Element s : sheetElements) {
            String id = s.hasAttributeNS(REL_NS, "id") ? s.getAttributeNS(REL_NS, "id") : null;
            if (id == null || id.isEmpty()) {
                continue;
            }
            if (rels == null) {
                rels = dependents(zip, relsPath(workbookPath));
            }
            Rel rel = rels.get(id);
            if (rel == null) {
                throw new LoadError("'" + id + "'");
            }
            if (rel.target() == null || !names.contains(rel.target())) {
                continue;
            }
            if (rel.type() != null && rel.type().contains("chartsheet")) {
                // a chart sheet holds no table; one without its own relationships cannot be opened at all
                if (!names.contains(relsPath(rel.target()))) {
                    throw new LoadError("'list' object has no attribute 'find'");
                }
                continue;
            }
            String state = attr(s, "state");
            book.sheets.add(new SheetRef(attr(s, "name"), state == null ? "visible" : state, rel.target(),
                    statedSize(zip, rel.target())));
        }
        return book;
    }

    private static String describe(Throwable e) {
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : m;
    }

    /** {sheet name: table, or why the sheet cannot be used}, for the visible sheets in workbook order. */
    static Map<String, Table> read(byte[] data) {
        ZipFile zip;
        try {
            zip = ZipFile.builder().setSeekableByteChannel(new SeekableInMemoryByteChannel(data)).get();
        } catch (IOException | RuntimeException e) {
            throw new ImportFailure("This is not an Excel workbook (.xlsx). If it is an old .xls file, check its "
                    + "extension.");
        }
        try (zip) {
            long total = 0;
            for (Enumeration<ZipArchiveEntry> e = zip.getEntries(); e.hasMoreElements(); ) {
                total += Math.max(0, e.nextElement().getSize());
            }
            if (total > Importer.MAX_UNZIPPED) {
                throw new ImportFailure("The workbook is too large to open.");
            }
            Book book;
            try {
                book = load(zip);
            } catch (ValueProblem e) {
                throw new ImportFailure("The workbook could not be opened: Unable to read workbook: could not read "
                        + "worksheets from None.\nThis is most probably because the workbook source files contain "
                        + "some invalid XML.\nPlease see the exception for more details.");
            } catch (IOException | SAXException | RuntimeException e) {
                throw new ImportFailure("The workbook could not be opened: " + describe(e));
            }
            Map<String, Table> out = new LinkedHashMap<>();
            for (SheetRef sheet : book.sheets) {
                if (!"visible".equals(sheet.state())) {
                    continue;
                }
                Importer.TableBuilder builder = new Importer.TableBuilder();
                Long maxCol = sheet.size() == null ? null : sheet.size().maxCol();
                Long maxRow = sheet.size() == null ? null : sheet.size().maxRow();
                long[] counter = {1};
                RowSink sink = (index, columns, values) -> {
                    if (maxRow != null && index > maxRow) {
                        return false;
                    }
                    if (counter[0] > index) {
                        return true;        // a row number that was already passed
                    }
                    counter[0] = index + 1;
                    if (columns.isEmpty() && (maxCol == null || maxCol == 0)) {
                        return true;
                    }
                    long width = maxCol != null && maxCol != 0 ? maxCol : columns.get(columns.size() - 1)[0];
                    // only the cells within the width count; a later cell replaces an earlier one in its column
                    Map<Long, String> byColumn = new HashMap<>();
                    long last = 0;
                    for (int i = 0; i < columns.size(); i++) {
                        long c = columns.get(i)[0];
                        if (c >= 1 && c <= width) {
                            byColumn.put(c, values.get(i));
                        }
                    }
                    for (Map.Entry<Long, String> e : byColumn.entrySet()) {
                        if (!e.getValue().isEmpty()) {
                            last = Math.max(last, e.getKey());
                        }
                    }
                    List<String> cells = new ArrayList<>((int) Math.min(last, 1 << 16));
                    for (long c = 1; c <= last; c++) {
                        String v = byColumn.get(c);
                        cells.add(v == null ? "" : v);
                    }
                    builder.add(index, cells);
                    return true;
                };
                try (InputStream in = open(zip, sheet.path())) {
                    sax(in, new SheetHandler(book.strings, book.dateFormats, book.timedeltaFormats, book.epoch1904,
                            sink));
                } catch (Stop e) {
                    // the stated last row has been passed
                } catch (SAXException e) {
                    throw new IllegalStateException(describe(e), e);
                }
                out.put(sheet.title(), builder.finish());
            }
            if (out.isEmpty()) {
                throw new ImportFailure("The workbook has no visible sheet.");
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
