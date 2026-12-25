package com.warehousecube.io;

import com.warehousecube.util.Py;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Writes the workbooks and PDF reports of every recorded case into a folder, for
 * {@code parity/check_io_exports_cross.py}, which reads them with the original's own tools and
 * compares them with the original's files.
 *
 * <p>Arguments: the folder to write into.
 */
public final class ExportsCrossCheck {
    private ExportsCrossCheck() {
    }

    public static void main(String[] args) throws IOException {
        Path out = Path.of(args[0]);
        ExportsFixture.fixClock();
        Files.createDirectories(out.resolve("truck"));
        Files.createDirectories(out.resolve("pallets"));
        int files = 0;
        for (String name : ExportsFixture.names("truck")) {
            Map<String, Object> c = ExportsFixture.loadMap("truck/" + name + ".json.gz");
            Map<String, Object> units = c.get("units") == null ? null : Py.map(c.get("units"));
            Map<String, Object> images = c.get("images") == null ? null : Py.map(c.get("images"));
            Object xlsx = ExportsFixture.outcome(() -> Exports.xlsxBytes(ExportsFixture.project(c.get("project")), c.get("plan_ids"), units));
            if (xlsx instanceof byte[] data) {
                Files.write(out.resolve("truck").resolve(name + ".xlsx"), data);
                files++;
            }
            Object pdf = ExportsFixture.outcome(() -> Exports.pdfBytes(ExportsFixture.project(c.get("project")), c.get("plan_ids"), units,
                    images));
            if (pdf instanceof byte[] data) {
                Files.write(out.resolve("truck").resolve(name + ".pdf"), data);
                files++;
            }
        }
        for (String name : ExportsFixture.names("pallets")) {
            Map<String, Object> c = ExportsFixture.loadMap("pallets/" + name + ".json.gz");
            Map<String, Object> results = Py.map(c.get("results"));
            Exports.wire(project -> {
                if (results.containsKey("value")) {
                    return Py.copyMap(results.get("value"));
                }
                if (results.containsKey("error")) {
                    throw new IllegalArgumentException((String) results.get("error"));
                }
                throw new IllegalStateException(String.valueOf(results.get("message")));
            });
            Object xlsx = ExportsFixture.outcome(() -> Exports.palletsXlsxBytes(ExportsFixture.project(c.get("project")),
                    c.get("units") == null ? null : Py.map(c.get("units"))));
            if (xlsx instanceof byte[] data) {
                Files.write(out.resolve("pallets").resolve(name + ".xlsx"), data);
                files++;
            }
        }
        System.out.println("written: " + files + " files to " + out);
    }
}
