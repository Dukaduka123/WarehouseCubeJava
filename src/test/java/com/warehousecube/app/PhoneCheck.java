package com.warehousecube.app;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.warehousecube.io.Storage;
import com.warehousecube.ui.kit.Switch;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.wh.PhoneLink;
import com.warehousecube.ui.wh.SafetyNote;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javafx.scene.Node;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.TextInputControl;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;

/**
 * The loader's phone in the complete application: plans and approves a load, opens Loading
 * Mode, presses "Loader's phone", switches the page on and checks that the dialog shows an
 * address and a code that reads as that address, and that the page and the plan are served
 * there. Then a pallet is confirmed the way a phone does it and Loading Mode must show it; one
 * is confirmed with the button of Loading Mode and the phone's plan must show it. Switching off
 * must close the port. Writes pictures of the dialog and of Loading Mode.
 *
 * <pre>
 * PhoneCheck --out DIR [--theme light|dark]
 * </pre>
 *
 * It writes a project of its own into DIR: twelve packed pallets. The environment variable
 * {@code WAREHOUSECUBE_DATA_DIR} must name a scratch folder.
 */
public final class PhoneCheck {
    private PhoneCheck() {
    }

    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public static void main(String[] args) throws Exception {
        String out = "target-phone/check";
        String theme = "light";
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--out" -> out = args[++i];
                case "--theme" -> theme = args[++i];
                default -> throw new IllegalArgumentException(args[i]);
            }
        }
        Path folder = Path.of(out).toAbsolutePath();
        Files.createDirectories(folder);
        String project = ownProject(folder);
        AppDriver d = new AppDriver(folder);
        String fTheme = theme;
        d.run(project, driver -> script(driver, "phone-" + fTheme + "-", fTheme));
        System.out.println(d.failures == 0 ? "ALL CHECKS PASSED" : d.failures + " CHECK(S) FAILED");
        System.exit(d.failures == 0 ? 0 : 1);
    }

    /** A project with twelve packed pallets of 110 by 110 cm and the first trailer the program offers; returns its file. */
    private static String ownProject(Path folder) {
        if (System.getenv("WAREHOUSECUBE_DATA_DIR") == null) {
            throw new IllegalStateException("Set WAREHOUSECUBE_DATA_DIR to a scratch folder: the user's own settings must not be touched");
        }
        Api api = new Api(false, null);
        try {
            Map<String, Object> boot = Py.map(Json.loads(api.call("bootstrap", "{}")));
            Map<String, Object> truck = new java.util.LinkedHashMap<>(Py.map(Py.maps(boot.get("presets")).get(0).get("truck")));
            truck.put("id", "t1");
            truck.put("name", "Trailer 1");
            List<Object> lines = new ArrayList<>();
            List<Object> pallets = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                lines.add(Py.dict("length_cm", 55.0, "width_cm", 55.0, "height_cm", 40.0, "weight_kg", 12.0, "quantity", 12L, "qty_packed", 12L,
                        "max_load_kg", 200.0, "id", "w" + i, "sku", "W-" + i, "order_number", "SO-1"));
                pallets.add(Py.dict("label", String.format(java.util.Locale.ROOT, "PLT-%03d", i + 1), "packing_status", "packed",
                        "contents", List.of(Py.dict("line_id", "w" + i, "count", 12L))));
            }
            Map<String, Object> project = Py.dict("name", "Gaps at the wall", "units", Py.dict("length", "in", "weight", "lb"), "trucks", List.of(truck),
                    "active_truck_id", "t1", "lines", lines, "pallets", pallets,
                    "pallet_settings", Py.dict("length_cm", 110.0, "width_cm", 110.0, "tare_kg", 22.0, "stack_mode", "single"),
                    "load", Py.dict("mode", "by_packed"), "plans", new ArrayList<>(), "remaining", new ArrayList<>());
            String path = folder.resolve("gaps-at-the-wall.warehousecube").toString();
            Map<String, Object> saved = Py.map(Json.loads(api.call("project_save", Json.dumps(Py.dict("project", project, "path", path)))));
            if (!Py.truthy(saved.get("ok"))) {
                throw new IllegalStateException("The project of the check could not be written: " + saved.get("error"));
            }
            return Storage.resolved(path);
        } finally {
            api.shutdown();
        }
    }

    private static Map<String, Object> load(AppDriver d) {
        return Docs.map(d.store.get().project(), "load");
    }

    private static String text(AppDriver d, String id) {
        Node n = d.find(id);
        return n == null ? "" : n instanceof TextInputControl t ? t.getText() : AppDriver.words(n).strip().replace('\n', ' ');
    }

    /** The picture of the code in the dialog; null while there is none. */
    private static Image code(AppDriver d) {
        for (Node n : com.warehousecube.ui.kit.Tid.findAll(d.scene, "phone-qr")) {
            if (n instanceof ImageView view) {
                return view.getImage();
            }
        }
        return null;
    }

    private static void press(AppDriver d, String id) {
        if (d.find(id) instanceof ButtonBase button) {
            button.fire();
        }
    }

    /** A request as a phone sends it, off the interface thread; settles with "status body", or with the fault. */
    private static CompletableFuture<String> ask(String method, String url, String body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build();
        return CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(r -> r.statusCode() + " " + r.body())
                .exceptionally(e -> "failed " + e);
    }

    private static Map<String, Object> doc(CompletableFuture<String> answer) {
        String text = answer.getNow("");
        return text.startsWith("200 ") ? Docs.map(Js.parse(text.substring(4))) : null;
    }

    /** What the code in the dialog says, read from its picture the way a camera reads it. */
    private static String read(Image image) {
        try {
            int w = (int) image.getWidth();
            int h = (int) image.getHeight();
            int[] pixels = new int[w * h];
            image.getPixelReader().getPixels(0, 0, w, h, javafx.scene.image.PixelFormat.getIntArgbInstance(), pixels, 0, w);
            return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(w, h, pixels)))).getText();
        } catch (Exception e) {
            return "not readable: " + e;
        }
    }

    @SuppressWarnings("unchecked")
    private static void script(AppDriver d, String prefix, String theme) {
        CompletableFuture<String>[] asked = new CompletableFuture[4];
        String[] url = {null};
        d.step("the application started and opened the project", () -> { },
                () -> d.store.get().boot() != null && d.store.get().busy() == null && d.store.get().path() != null);
        d.step("theme", () -> d.store.setTheme(theme), () -> theme.equals(d.store.get().resolvedTheme()));
        d.step("pallet figures", () -> { }, () -> !d.store.get().whBusy());
        d.step("plan the load", () -> d.store.startWhJob("load_plan"),
                () -> d.store.get().whJob() == null && !d.store.get().whBusy() && Docs.map(load(d), "pending") != null, 300_000);
        d.step("approve the plan", () -> d.store.whAct(Docs.of("type", "load_decide", "decision", "approve")),
                () -> !d.store.get().whBusy() && Docs.map(load(d), "plan") != null, 60_000);
        d.step("Loading Mode", () -> d.store.setSection("loading"), () -> d.shown("loader-phone") && d.shown("confirm-loaded"));
        d.rest(800);
        d.step("the button opens the dialog", () -> {
            d.check("no page is served before it is asked for", !PhoneLink.of(d.store).running());
            d.snap(prefix + "1-loading-mode");
            press(d, "loader-phone");
        }, () -> d.shown("phone-dialog") && d.shown("phone-switch"));
        d.rest(600);
        d.step("switch it on", () -> {
            d.check("the dialog starts switched off", !((Switch) d.find("phone-switch")).isSelected() && text(d, "phone-state").equals("Off: no port is open"));
            d.check("no address and no code while it is off", text(d, "phone-url").isEmpty() && code(d) == null);
            d.check("the note of every screen is in the dialog", d.sceneWords().replace('\n', ' ').contains(SafetyNote.TEXT));
            d.snap(prefix + "2-dialog-off");
            ((Switch) d.find("phone-switch")).toggle();
        }, () -> !text(d, "phone-url").isEmpty() || d.shown("phone-error"));
        d.rest(600);
        d.step("an address and a code", () -> {
            PhoneLink link = PhoneLink.of(d.store);
            d.check("it is switched on", link.running() && !d.shown("phone-error"));
            url[0] = text(d, "phone-url");
            System.out.println("address: " + url[0] + "   others: " + text(d, "phone-others"));
            d.check("the address is one of this computer in a local network, with a port and a token",
                    url[0].matches("http://(10|192\\.168|172\\.(1[6-9]|2\\d|3[01]))\\.[0-9.]+:\\d+/l/[A-Za-z0-9_-]{22}/") && url[0].equals(link.url()));
            d.check("the state says the port", text(d, "phone-state").equals("On · port " + link.port()));
            Image image = code(d);
            d.check("a code is shown", image != null && image.getWidth() >= 200);
            String read = image == null ? "" : read(image);
            System.out.println("the code reads: " + read);
            d.check("the code reads as the address", read.equals(url[0]));
            d.check("the dialog says who can open it and what the firewall asks", d.sceneWords().contains("Windows") && d.sceneWords().contains("same network"));
            d.snap(prefix + "3-dialog-on");
            asked[0] = ask("GET", url[0], null);
            asked[1] = ask("GET", url[0] + "state", null);
            asked[2] = ask("GET", url[0].replaceAll("/l/.*", "/l/" + "A".repeat(22) + "/state"), null);
        }, () -> asked[0] != null && asked[0].isDone() && asked[1].isDone() && asked[2].isDone(), 30_000);
        d.step("the page and the plan are served; a phone confirms the first pallet", () -> {
            d.check("the page is served at the address shown", asked[0].getNow("").startsWith("200 <!DOCTYPE html>"));
            Map<String, Object> state = doc(asked[1]);
            d.check("the plan is served", state != null && Docs.num(Docs.map(state, "plan"), "total", 0) == 12 && Docs.num(Docs.map(state, "plan"), "done", -1) == 0);
            d.check("another token is answered with 404", asked[2].getNow("").startsWith("404"));
            d.store.openDialog(null);
            asked[3] = ask("POST", url[0] + "confirm", "{\"label\": \"PLT-001\"}");
        }, () -> asked[3] != null && asked[3].isDone() && !d.store.get().whBusy(), 60_000);
        d.rest(1200);
        d.step("Loading Mode shows what the phone confirmed", () -> {
            Map<String, Object> answer = doc(asked[3]);
            System.out.println("the phone was told: " + (answer == null ? asked[3].getNow("") : answer.get("message")));
            d.check("the phone's confirmation was recorded", answer != null && Boolean.TRUE.equals(answer.get("ok")));
            d.check("the page stays on while the dialog is closed", PhoneLink.of(d.store).running() && !d.shown("phone-dialog"));
            System.out.println("Loading Mode: " + text(d, "loading-progress") + " · next " + text(d, "loading-label"));
            d.check("the progress of Loading Mode counts it", text(d, "loading-progress").startsWith("1"));
            d.check("Loading Mode moved on to the second pallet", text(d, "loading-label").equals("PLT-002"));
            d.snap(prefix + "4-loading-mode-after-phone");
            press(d, "confirm-loaded");
        }, () -> !d.store.get().whBusy() && text(d, "loading-label").equals("PLT-003"), 60_000);
        d.step("ask as the phone does every few seconds", () -> asked[1] = ask("GET", url[0] + "state", null), () -> asked[1].isDone(), 30_000);
        d.step("the phone's plan shows what the window confirmed", () -> {
            Map<String, Object> state = doc(asked[1]);
            d.check("two are loaded and the third is next", state != null && Docs.num(Docs.map(state, "plan"), "done", 0) == 2
                    && Docs.num(Docs.map(state, "plan"), "next", 0) == 3);
            press(d, "loader-phone");
        }, () -> d.shown("phone-switch"));
        d.rest(600);
        d.step("switch it off", () -> {
            d.check("the dialog shows it is still on", ((Switch) d.find("phone-switch")).isSelected() && text(d, "phone-url").equals(url[0]));
            ((Switch) d.find("phone-switch")).toggle();
            asked[0] = null;
        }, () -> !PhoneLink.of(d.store).running() && text(d, "phone-url").isEmpty());
        d.step("ask the old address", () -> asked[0] = ask("GET", url[0] + "state", null), () -> asked[0] != null && asked[0].isDone(), 30_000);
        d.step("the port is closed", () -> {
            System.out.println("after switching off: " + asked[0].getNow(""));
            d.check("nothing answers at the address any more", asked[0].getNow("").startsWith("failed"));
            d.check("the dialog says so", text(d, "phone-state").equals("Off: no port is open") && code(d) == null);
            d.snap(prefix + "5-dialog-off-again");
        }, () -> true);
    }
}
