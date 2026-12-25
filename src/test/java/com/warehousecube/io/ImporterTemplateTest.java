package com.warehousecube.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.io.Importer.Import;
import com.warehousecube.io.Importer.ImportFailure;
import com.warehousecube.testing.Golden;
import com.warehousecube.util.Py;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The template workbook. It is written here, then read back by the reference application's own
 * workbook library and compared with the reference template cell by cell and property by
 * property (values and their types, fonts, fills, alignment, number formats, column widths, row
 * heights, frozen panes, sheets). That comparison needs the reference application next to this
 * repository; without it the test is skipped, not passed.
 */
class ImporterTemplateTest {
    private static Map<String, Object> reference(String name, int step) {
        for (Map<String, Object> c : Py.maps(Golden.loadMap(ImporterCases.BASE + "suite.json").get("cases"))) {
            if (name.equals(c.get("name"))) {
                return Py.map(Py.maps(c.get("results")).get(step).get("result"));
            }
        }
        throw new IllegalStateException(name);
    }

    private static List<List<Object>> extraRows() {
        List<List<Object>> rows = new ArrayList<>();
        rows.add(new ArrayList<>(Arrays.asList((Object) "X-1", "Extra", 3L, 10.5, 20L, 30L, 4.25, "no", "", "", "no",
                "fixed", "no", "no", "K\u00f6ln", 1L, 0L, "SO-9", "Misc", "crate", "", "", "", "")));
        rows.add(new ArrayList<>(Arrays.asList((Object) "X-2", null, true, 1e20, -0.5)));
        return rows;
    }

    @Test
    void theTemplateReadsLikeTheReference() {
        // the same preview as for the reference template workbooks
        for (String units : new String[] {"imperial", "metric"}) {
            Import imp = new Import("t.xlsx", Importer.templateXlsx(units));
            Golden.assertSame(reference("t_template_" + units, 1), imp.analyse(), 0.0, "token");
            Golden.assertSame(Py.map(reference("t_template_" + units, 0)).get("tables"), ImporterCases.tables(imp.sheets), 0.0);
        }
        Import none = new Import("t.xlsx", Importer.templateXlsx("imperial", false));
        Golden.assertSame(reference("t_template_no_examples", 1), none.analyse(), 0.0, "token");
        List<List<Object>> extra = extraRows();
        Import more = new Import("t.xlsx", Importer.templateXlsx("metric", true, extra.subList(0, 1)));
        Golden.assertSame(reference("t_template_extra_rows", 1), more.analyse(), 0.0, "token");
    }

    @Test
    void theTemplateWorkbookEqualsTheReferenceWhenReadBack() throws Exception {
        Path repo = Path.of(System.getProperty("user.dir"));
        Path reference = repo.resolveSibling("WarehouseCubeApp");
        Path interpreter = reference.resolve(".venv/Scripts/python.exe");
        if (!Files.isRegularFile(interpreter)) {
            interpreter = reference.resolve(".venv/bin/python");
        }
        Path script = repo.resolve("parity/make_io_importer_golden.py");
        Assumptions.assumeTrue(Files.isRegularFile(interpreter) && Files.isRegularFile(script),
                "the reference application is not next to this repository: the workbook comparison was not run");
        Path dir = Files.createTempDirectory("importer-template");
        try {
            Files.write(dir.resolve("imperial.xlsx"), Importer.templateXlsx("imperial"));
            Files.write(dir.resolve("metric.xlsx"), Importer.templateXlsx("metric"));
            Files.write(dir.resolve("imperial-no-examples.xlsx"), Importer.templateXlsx("imperial", false));
            Files.write(dir.resolve("metric-extra.xlsx"), Importer.templateXlsx("metric", true, extraRows()));
            ProcessBuilder pb = new ProcessBuilder(interpreter.toString(), script.toString(), "--check-template",
                    dir.toString());
            pb.environment().put("PYTHONPATH", reference.resolve("src").toString());
            pb.environment().put("PYTHONIOENCODING", "utf-8");
            pb.redirectErrorStream(true);
            File log = dir.resolve("check.log").toFile();
            pb.redirectOutput(log);
            Process p = pb.start();
            assertTrue(p.waitFor(180, TimeUnit.SECONDS), "the comparison did not finish");
            String output = Files.readString(log.toPath(), StandardCharsets.UTF_8);
            assertEquals(0, p.exitValue(), "the template differs from the reference:\n" + output);
            assertTrue(output.contains("imperial.xlsx:") && output.contains("metric-extra.xlsx:")
                    && output.contains(" 0 difference(s)"), output);
            System.out.println(output);
        } finally {
            try (var files = Files.list(dir)) {
                files.forEach(f -> f.toFile().delete());
            }
            dir.toFile().delete();
        }
    }

    @Test
    void aTruncatedLegacyWorkbookIsRefusedWithAReason() {
        // the detail of the reason comes from the workbook library; its frame is the application's
        byte[] whole = ImporterCases.file("t_old_xls.xls");
        ImportFailure e = org.junit.jupiter.api.Assertions.assertThrows(ImportFailure.class,
                () -> new Import("book.xls", Arrays.copyOf(whole, 700)));
        assertTrue(e.getMessage().startsWith("The .xls workbook could not be opened: "), e.getMessage());
        assertTrue(e.getMessage().endsWith(". Save it as .xlsx and try again."), e.getMessage());
    }
}
