package com.warehousecube.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The truck loading reports against the recorded reference: the CSV file and the page to print
 * character for character, the workbook cell for cell, the PDF page for page.
 */
class ExportsTruckTest {
    @BeforeAll
    static void clock() {
        ExportsFixture.fixClock();
    }

    static Stream<String> cases() {
        return ExportsFixture.names("truck").stream();
    }

    private static Map<String, Object> mapOrNull(Object v) {
        return v == null ? null : Py.map(v);
    }

    private static void sameFailure(Object recorded, Object actual, String what) {
        if (ExportsFixture.isError(recorded)) {
            assertEquals(recorded, actual, what);
        } else {
            assertTrue(ExportsFixture.isCrash(actual), what + ": the original breaks down (" + recorded + "), here: " + brief(actual));
        }
    }

    private static String brief(Object v) {
        String s = String.valueOf(v);
        return s.length() > 200 ? s.substring(0, 200) : s;
    }

    @ParameterizedTest
    @MethodSource("cases")
    void csv(String name) {
        Map<String, Object> c = ExportsFixture.loadMap("truck/" + name + ".json.gz");
        Map<String, Object> recorded = Py.map(c.get("csv"));
        Object actual = ExportsFixture.outcome(() -> Exports.csvBytes(ExportsFixture.project(c.get("project")), c.get("plan_ids"),
                mapOrNull(c.get("units"))));
        if (recorded.containsKey("b64")) {
            assertTrue(actual instanceof byte[], name + ": " + brief(actual));
            byte[] expected = Base64.getDecoder().decode((String) recorded.get("b64"));
            assertEquals(new String(expected, java.nio.charset.StandardCharsets.UTF_8),
                    new String((byte[]) actual, java.nio.charset.StandardCharsets.UTF_8), name);
            assertArrayEquals(expected, (byte[]) actual, name);
        } else {
            sameFailure(recorded, actual, name);
        }
    }

    @ParameterizedTest
    @MethodSource("cases")
    void printPage(String name) {
        Map<String, Object> c = ExportsFixture.loadMap("truck/" + name + ".json.gz");
        Map<String, Object> recorded = Py.map(c.get("html"));
        Object actual = ExportsFixture.outcome(() -> Exports.printHtml(ExportsFixture.project(c.get("project")), c.get("plan_ids"),
                mapOrNull(c.get("units")), mapOrNull(c.get("images"))));
        if (recorded.containsKey("text")) {
            assertEquals(recorded.get("text"), actual, name);
        } else {
            sameFailure(recorded, actual, name);
        }
    }

    @ParameterizedTest
    @MethodSource("cases")
    void workbook(String name) {
        Map<String, Object> c = ExportsFixture.loadMap("truck/" + name + ".json.gz");
        Map<String, Object> recorded = Py.map(c.get("xlsx"));
        Object actual = ExportsFixture.outcome(() -> Exports.xlsxBytes(ExportsFixture.project(c.get("project")), c.get("plan_ids"),
                mapOrNull(c.get("units"))));
        if (recorded.containsKey("sheets")) {
            assertTrue(actual instanceof byte[], name + ": " + brief(actual));
            Golden.assertSame(recorded, ExportsFixture.describeWorkbook((byte[]) actual), 0.0);
        } else {
            sameFailure(recorded, actual, name);
        }
    }

    /**
     * The PDF report. The reference records the number of pages, their size and the pictures on
     * them; the text is compared with the original's own PDF file, both read with the same PDF
     * reader, page by page in reading order. Only white space is left out of the comparison: a
     * reader of a PDF reconstructs blanks and line ends from positions, which says nothing about
     * the words.
     */
    @ParameterizedTest
    @MethodSource("cases")
    void pdf(String name) {
        Map<String, Object> c = ExportsFixture.loadMap("truck/" + name + ".json.gz");
        Map<String, Object> recorded = Py.map(c.get("pdf"));
        Object actual = ExportsFixture.outcome(() -> Exports.pdfBytes(ExportsFixture.project(c.get("project")), c.get("plan_ids"),
                mapOrNull(c.get("units")), mapOrNull(c.get("images"))));
        if (!recorded.containsKey("page_count")) {
            sameFailure(recorded, actual, name);
            return;
        }
        assertTrue(actual instanceof byte[], name + ": " + brief(actual));
        List<ExportsFixture.PdfPage> pages = ExportsFixture.readPdf((byte[]) actual);
        List<Object> expected = Py.list(recorded.get("pages"));
        assertEquals(((Number) recorded.get("page_count")).intValue(), pages.size(), name + ": pages");
        for (int i = 0; i < pages.size(); i++) {
            Map<String, Object> page = Py.map(expected.get(i));
            List<Object> size = Py.list(page.get("size"));
            assertEquals(((Number) size.get(0)).doubleValue(), pages.get(i).width(), 0.0, name + ": width of page " + (i + 1));
            assertEquals(((Number) size.get(1)).doubleValue(), pages.get(i).height(), 0.0, name + ": height of page " + (i + 1));
            assertEquals(((Number) page.get("images")).longValue(), pages.get(i).images(), name + ": pictures on page " + (i + 1));
        }
        if (ExportsFixture.names("pdf").contains(name)) {
            List<ExportsFixture.PdfPage> original = ExportsFixture.readPdf(ExportsFixture.resource("pdf/" + name + ".pdf"));
            assertEquals(original.size(), pages.size(), name);
            for (int i = 0; i < pages.size(); i++) {
                assertEquals(ExportsFixture.squeeze(original.get(i).text()), ExportsFixture.squeeze(pages.get(i).text()),
                        name + ": text of page " + (i + 1));
            }
        }
    }
}
