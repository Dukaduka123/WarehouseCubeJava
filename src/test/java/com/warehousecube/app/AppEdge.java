package com.warehousecube.app;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.FileRef;
import com.warehousecube.ui.state.Store;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.scene.Node;

/**
 * Unusable input given to the complete application the way a user gives it: files dropped on the
 * window (wrong kinds, damaged workbooks, a damaged project file, empty manifests) and a truck with
 * impossible sizes. For each, the words the window answers with are printed on a line
 * {@code EDGE <what> | toasts: ... | dialog: ... | problems: ...}, so that they can be held against
 * the messages of the backend.
 *
 * <pre>
 * AppEdge --out DIR --project a-real.warehousecube --workbook a-real.xlsx
 * </pre>
 *
 * The environment variable {@code WAREHOUSECUBE_DATA_DIR} must name a scratch folder.
 */
public final class AppEdge {
    private AppEdge() {
    }

    public static void main(String[] args) throws Exception {
        Path out = Path.of("target-integration/edge");
        Path project = null;
        Path workbook = null;
        for (int i = 0; i + 1 < args.length; i += 2) {
            switch (args[i]) {
                case "--out" -> out = Path.of(args[i + 1]);
                case "--project" -> project = Path.of(args[i + 1]);
                case "--workbook" -> workbook = Path.of(args[i + 1]);
                default -> throw new IllegalArgumentException("Unknown option " + args[i]);
            }
        }
        byte[] xlsx = Files.readAllBytes(workbook);
        byte[] saved = Files.readAllBytes(project);
        Map<String, FileRef> files = new LinkedHashMap<>();
        files.put("a text file", FileRef.of("notes.txt", "just some words\n".getBytes(StandardCharsets.UTF_8)));
        files.put("a picture", FileRef.of("picture.png", new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 0}));
        files.put("a PDF", FileRef.of("report.pdf", "%PDF-1.4\n%%EOF\n".getBytes(StandardCharsets.UTF_8)));
        files.put("a picture named .xlsx", FileRef.of("freight.xlsx", new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 0}));
        files.put("words named .xls", FileRef.of("freight.xls", "not a workbook".getBytes(StandardCharsets.UTF_8)));
        files.put("a workbook cut in half", FileRef.of("damaged.xlsx", java.util.Arrays.copyOf(xlsx, xlsx.length / 2)));
        files.put("a workbook without its last bytes", FileRef.of("damaged.xlsx", java.util.Arrays.copyOf(xlsx, xlsx.length - 200)));
        files.put("an empty workbook file", FileRef.of("empty.xlsx", new byte[0]));
        files.put("an empty CSV file", FileRef.of("empty.csv", new byte[0]));
        files.put("a CSV file with a header only", FileRef.of("header-only.csv",
                "SKU,Length (in),Width (in),Height (in),Weight (lb),Quantity\n".getBytes(StandardCharsets.UTF_8)));
        files.put("a CSV file without sizes", FileRef.of("no-sizes.csv", "SKU,Quantity\nA,3\nB,4\n".getBytes(StandardCharsets.UTF_8)));
        files.put("a project file cut in half", FileRef.of("damaged.warehousecube", java.util.Arrays.copyOf(saved, saved.length / 2)));
        files.put("a project file that is not JSON", FileRef.of("damaged.warehousecube", "this is not a project".getBytes(StandardCharsets.UTF_8)));
        files.put("an empty project file", FileRef.of("empty.warehousecube", new byte[0]));
        files.put("a project file of another format", FileRef.of("other.warehousecube",
                new String(saved, StandardCharsets.UTF_8).replace("\"warehousecube-project\"", "\"something-else\"").getBytes(StandardCharsets.UTF_8)));
        files.put("a project file of a newer version", FileRef.of("newer.warehousecube",
                new String(saved, StandardCharsets.UTF_8).replaceFirst("\"version\": ?2", "\"version\": 99").getBytes(StandardCharsets.UTF_8)));
        ByteArrayOutputStream wide = new ByteArrayOutputStream();
        wide.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xFE});
        wide.writeBytes(new String(saved, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_16LE));
        files.put("a project file in another encoding", FileRef.of("wide.warehousecube", wide.toByteArray()));

        AppDriver d = new AppDriver(out);
        d.run(null, driver -> script(driver, files));
        System.out.println(d.failures == 0 ? "EDGE COMPLETE" : d.failures + " STEP(S) FAILED");
        System.exit(d.failures == 0 ? 0 : 1);
    }

    private static void script(AppDriver d, Map<String, FileRef> files) {
        d.step("the application started", () -> { }, () -> d.store.get().boot() != null && d.store.get().busy() == null);
        int n = 0;
        for (Map.Entry<String, FileRef> e : files.entrySet()) {
            int at = ++n;
            d.step(e.getKey(), () -> d.store.takeFile(e.getValue()), () -> d.store.get().busy() == null);
            d.rest(1800);
            d.step(e.getKey() + ": what the window says", () -> {
                Node toaster = d.find("toaster");
                Node dialog = d.find("import-dialog");
                Node confirm = d.find("confirm-dialog");
                System.out.println("EDGE " + e.getKey() + " (" + e.getValue().name() + ") | toasts: " + flat(toaster)
                        + " | dialog: " + cut(flat(dialog)) + (confirm == null ? "" : " | question: " + flat(confirm)));
                d.snap(String.format("edge-%02d", at));
                if (confirm != null) {
                    d.store.answer(false);
                }
                d.store.openDialog(null, (FileRef) null);
            }, () -> d.store.get().dialog() == null);
            d.rest(4300);
        }

        // ---- a truck with impossible sizes
        d.step("a truck", () -> {
            Map<String, Object> preset = Docs.maps(d.store.get().boot(), "presets").get(0);
            d.store.addTruck(Docs.map(preset, "truck"), "Impossible", Docs.str(preset, "key"));
        }, () -> !Docs.maps(d.store.get().project(), "trucks").isEmpty() && d.store.get().busy() == null);
        List<Object[]> trucks = new ArrayList<>();
        trucks.add(new Object[] {"zero length", Docs.of("length_cm", 0.0)});
        trucks.add(new Object[] {"negative width", Docs.of("width_cm", -10.0)});
        trucks.add(new Object[] {"all sizes zero", Docs.of("length_cm", 0.0, "width_cm", 0.0, "height_cm", 0.0)});
        trucks.add(new Object[] {"door wider and higher than the body", Docs.of("door_width_cm", 900.0, "door_height_cm", 900.0)});
        trucks.add(new Object[] {"clearance above the height", Docs.of("clearance_top_cm", 500.0)});
        trucks.add(new Object[] {"clearance longer than the truck", Docs.of("clearance_rear_cm", 5000.0)});
        trucks.add(new Object[] {"negative payload", Docs.of("max_payload_kg", -100.0)});
        trucks.add(new Object[] {"supports swapped", Docs.of("front_support_cm", 1400.0, "rear_support_cm", 100.0)});
        trucks.add(new Object[] {"a kilometre long", Docs.of("length_cm", 100000.0)});
        Map<String, Object>[] original = new Map[1];
        for (Object[] t : trucks) {
            @SuppressWarnings("unchecked")
            Map<String, Object> change = (Map<String, Object>) t[1];
            boolean[] sent = new boolean[1];
            d.step("truck: " + t[0], () -> {
                if (original[0] == null) {
                    original[0] = Store.activeTruck(d.store.get());
                }
                d.store.updateTruck(Docs.merge(original[0], change));
                sent[0] = true;
            }, () -> sent[0]);
            d.rest(1500);
            d.step("truck: " + t[0] + ": what the window says", () -> {
                StringBuilder sb = new StringBuilder();
                for (Map<String, Object> p : d.store.get().truckProblems()) {
                    sb.append('[').append(Docs.str(p, "field")).append("] ").append(Docs.str(p, "message")).append("  ");
                }
                System.out.println("EDGE truck, " + t[0] + " | problems: " + sb.toString().trim() + " | blocked: " + Store.optimizeBlocker(d.store.get())
                        + " | usable volume: " + d.store.get().usableVolumeM3());
            }, () -> true);
        }
        d.step("the truck's panel", () -> d.snap("edge-truck"), () -> true);
    }

    private static String flat(Node node) {
        return node == null ? "" : AppDriver.words(node).replaceAll("\\s+", " ").trim();
    }

    private static String cut(String text) {
        return text.length() > 500 ? text.substring(0, 500) + "…" : text;
    }
}
