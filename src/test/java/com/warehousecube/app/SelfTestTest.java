package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.io.Storage;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The self-test of the packaged program, run here: every step passes and the result has the form the build reads. */
class SelfTestTest {

    @Test
    void everyStepPasses() throws IOException {
        Path out = Files.createTempDirectory("wcselftest-").resolve("result.json");
        int code = SelfTest.run(out.toString());
        String text = Files.readString(out, StandardCharsets.UTF_8);
        Map<String, Object> result = Py.map(Json.loads(text));
        List<String> failed = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Map<String, Object> step : Py.maps(result.get("steps"))) {
            assertEquals(List.of("step", "ok", "detail"), new ArrayList<>(step.keySet()));
            names.add((String) step.get("step"));
            if (!Boolean.TRUE.equals(step.get("ok"))) {
                failed.add(step.get("step") + ": " + step.get("detail"));
            }
        }
        assertTrue(failed.isEmpty(), "failed steps: " + failed);
        assertEquals(List.of("ok", "app_version", "frozen", "steps"), new ArrayList<>(result.keySet()));
        assertEquals(Boolean.TRUE, result.get("ok"));
        assertEquals(Storage.APP_VERSION, result.get("app_version"));
        assertEquals(Boolean.FALSE, result.get("frozen"));
        assertEquals(0, code);
        assertEquals(List.of("bootstrap", "interface files are bundled", "read Excel workbook", "import freight",
                "legacy .xls reader is bundled", "start optimization", "optimization finished in the background",
                "plan passed the independent checks", "save and reopen a project", "export_pdf", "export_xlsx", "export_csv",
                "pallets: statuses and totals", "consolidation proposed in the background",
                "consolidation confirmed, every box accounted for", "pallet loading plan made in the background",
                "plan approved and a pallet confirmed as loaded", "save and reopen a project with pallets",
                "export_pallets_xlsx"), names);
        // written with one space of indentation, as the build's reader has always had it
        assertTrue(text.startsWith("{\n \"ok\": true,\n \"app_version\": "), text.substring(0, Math.min(60, text.length())));
    }
}
