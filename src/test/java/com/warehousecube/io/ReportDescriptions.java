package com.warehousecube.io;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The descriptions of exported files that the reference tests of the reports compare, for tests
 * of other packages (the API sessions save reports as well).
 */
public final class ReportDescriptions {
    private ReportDescriptions() {
    }

    /** The reports of the reference were made with the clock standing at 2026-01-31 09:05. */
    public static void fixClock() {
        ExportsFixture.fixClock();
    }

    /** A workbook as a document: sheets, cells, looks. */
    public static Map<String, Object> workbook(byte[] data) {
        return ExportsFixture.describeWorkbook(data);
    }

    /** The pages of a PDF: {@code width}, {@code height}, {@code images} and the {@code text} without white space. */
    public static List<Map<String, Object>> pdf(byte[] data) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ExportsFixture.PdfPage page : ExportsFixture.readPdf(data)) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("width", (double) page.width());
            p.put("height", (double) page.height());
            p.put("images", (long) page.images());
            p.put("text", ExportsFixture.squeeze(page.text()));
            out.add(p);
        }
        return out;
    }
}
