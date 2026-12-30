package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.io.Storage;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The server of the loader's phone by itself, with a desk that writes down what it is asked: the
 * token, the few addresses that exist, the size of a request, the answers, and that nothing
 * listens after it was stopped.
 */
class PhoneServerTest {
    /** A desk with one pallet to confirm: "PLT-001" is done, everything else is refused in the words given. */
    private static final class Desk implements PhoneServer.Desk {
        final List<String> asked = new ArrayList<>();
        volatile String version = "v1";

        @Override
        public String state() {
            return "{\"ok\":true,\"plan\":{\"done\":" + (version.equals("v1") ? 0 : 1) + "},\"version\":\"" + version + "\"}";
        }

        @Override
        public String version() {
            return version;
        }

        @Override
        public Map<String, Object> act(String what, Map<String, Object> request) {
            asked.add(what + " " + Json.dumps(request));
            if ("measure".equals(what)) {
                return Py.dict("ok", true, "message", "The plan will need review.", "review", true, "secret", "not for the phone");
            }
            if ("add_box".equals(what)) {
                return Py.dict("ok", true, "message", "Added.");
            }
            if ("scan".equals(what)) {
                return "r1".equals(request.get("request")) ? Py.dict("ok", true, "message", "Length, width and height of W-1 are filled in.", "secret", "not for the phone")
                        : Py.dict("ok", false, "error", "The computer is not waiting for this scan any more. Look at its screen.");
            }
            if ("confirm".equals(what) && "PLT-001".equals(request.get("label"))) {
                version = "v2";
                return Py.dict("ok", true, "message", "PLT-001 is confirmed as loaded (step 1).");
            }
            return Py.dict("ok", false, "error", "PLT-005 is step 5 of the plan, and the next step is 2: PLT-002 comes first.");
        }
    }

    private Desk desk;
    private PhoneServer server;
    private String host;
    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    @BeforeEach
    void start() throws IOException {
        desk = new Desk();
        server = new PhoneServer(desk, InetAddress.getLoopbackAddress());
        server.start();
        host = "http://127.0.0.1:" + server.port();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(host + path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> send(String method, String path, String body) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(host + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, Object> doc(HttpResponse<String> r) {
        return Py.map(Json.loads(r.body()));
    }

    @Test
    void theAddressCarriesATokenThatCannotBeGuessed() throws IOException {
        assertTrue(server.token().matches("[A-Za-z0-9_-]{22}"), server.token());
        assertEquals("/l/" + server.token() + "/", server.path());
        assertEquals("http://192.168.1.20:" + server.port() + "/l/" + server.token() + "/", server.url("192.168.1.20"));
        PhoneServer other = new PhoneServer(desk, InetAddress.getLoopbackAddress());
        try {
            assertNotEquals(server.token(), other.token(), "every server has a token of its own");
        } finally {
            other.stop();
        }
    }

    @Test
    void thePageIsServedUnderTheTokenOnly() throws Exception {
        HttpResponse<String> page = get(server.path());
        assertEquals(200, page.statusCode());
        assertEquals("text/html; charset=utf-8", page.headers().firstValue("Content-Type").orElse(""));
        assertEquals("no-store", page.headers().firstValue("Cache-Control").orElse(""));
        assertEquals("nosniff", page.headers().firstValue("X-Content-Type-Options").orElse(""));
        assertTrue(page.headers().firstValue("Content-Security-Policy").orElse("").startsWith("default-src 'none'"));
        assertEquals(PhoneServer.page(), page.body());
        assertTrue(page.body().startsWith("<!DOCTYPE html>"));

        for (String path : List.of("/", "/l/", "/l", "/index.html", "/l/" + "A".repeat(22) + "/", "/l/" + server.token().substring(1) + "/",
                "/l/" + server.token() + "x/", "/L/" + server.token() + "/", "/l/" + server.token().toLowerCase(java.util.Locale.ROOT) + "X/state",
                "/x/l/" + server.token() + "/", "/l/" + "A".repeat(22) + "/state")) {
            HttpResponse<String> r = get(path);
            assertEquals(404, r.statusCode(), path);
            assertEquals("", r.body(), path + " says nothing");
        }
        assertEquals(404, send("POST", "/l/" + "A".repeat(22) + "/confirm", "{\"label\":\"PLT-001\"}").statusCode());
        assertEquals(404, send("POST", "/confirm", "{\"label\":\"PLT-001\"}").statusCode());
        assertTrue(desk.asked.isEmpty(), "nothing reached the desk without the token");
    }

    @Test
    void theAddressWithoutItsLastStrokeLeadsToThePage() throws Exception {
        HttpResponse<String> r = get(server.path().substring(0, server.path().length() - 1));
        assertEquals(302, r.statusCode());
        assertEquals(server.path(), r.headers().firstValue("Location").orElse(""));
    }

    @Test
    void onlyTheLoadersAddressesExist() throws Exception {
        String p = server.path();
        // nothing of the backend, no file, no other method
        for (String rest : List.of("api/call/bootstrap", "api/file/x", "wh_apply", "wh_state", "project_save", "bootstrap", "index.html", "phone.html",
                "state/", "state/x", "confirm/x", "../", "..%2f..%2fpom.xml", "%2e%2e/%2e%2e/pom.xml", "favicon.ico", "errors.log")) {
            assertEquals(404, get(p + rest).statusCode(), "GET " + rest);
            assertEquals(404, send("POST", p + rest, "{}").statusCode(), "POST " + rest);
        }
        assertEquals(404, send("POST", "/api/call/bootstrap", "{}").statusCode());
        assertEquals(404, get("/api/file/errors.log").statusCode());
        // the right address with the wrong method
        for (String rest : PhoneServer.ACTIONS) {
            HttpResponse<String> r = get(p + rest);
            assertEquals(405, r.statusCode(), rest);
            assertEquals("POST", r.headers().firstValue("Allow").orElse(""));
        }
        assertEquals(405, send("POST", p + "state", "{}").statusCode());
        assertEquals(405, send("POST", p, "{}").statusCode());
        assertEquals(405, send("PUT", p + "confirm", "{\"label\":\"PLT-001\"}").statusCode());
        assertEquals(405, send("DELETE", p + "state", null).statusCode());
        assertEquals(List.of("confirm", "undo", "problem", "measure", "add_box", "scan"), PhoneServer.ACTIONS);
        // a photo is sent, never fetched
        for (String rest : PhoneServer.PHOTO) {
            HttpResponse<String> r = get(p + rest);
            assertEquals(405, r.statusCode(), rest);
            assertEquals("POST", r.headers().firstValue("Allow").orElse(""));
            assertEquals(404, send("POST", "/l/" + "x".repeat(22) + "/" + rest, "{}").statusCode(), "not without the token: " + rest);
            assertEquals(404, send("POST", p + rest + "/x", "{}").statusCode());
        }
        assertEquals(404, send("POST", p + "measure/", "{}").statusCode());
        assertEquals(404, send("POST", p + "measure/card", "{}").statusCode());
        assertTrue(desk.asked.isEmpty());
    }

    private HttpResponse<String> sendBytes(String path, byte[] body) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(host + path)).POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aPhotoMayBeLargeAndIsAnsweredWithoutTheDesk() throws Exception {
        java.util.function.Function<java.awt.image.BufferedImage, BoxText.Read> before = PhotoMeasure.reader;
        PhotoMeasure.reader = image -> new BoxText.Read(true, "", List.of("GW 12 kg"));
        try {
            MeasureScene scene = new MeasureScene();
            scene.noise = 6;                             // grain makes the file large: far more than a request may be
            byte[] photo = scene.photo();
            assertTrue(photo.length > 20 * PhoneServer.MAX_BODY, "a photo of " + photo.length + " bytes");
            HttpResponse<String> r = sendBytes(server.path() + "measure/photo", photo);
            assertEquals(200, r.statusCode());
            assertEquals("application/json", r.headers().firstValue("Content-Type").orElse(""));
            Map<String, Object> answer = doc(r);
            assertEquals(Boolean.TRUE, answer.get("ok"));
            assertEquals(150.0, ((Number) Py.map(answer.get("card")).get("side_mm")).doubleValue());
            assertEquals(4, ((List<?>) Py.map(answer.get("face")).get("corners")).size());
            assertEquals(12.0, ((Number) Py.map(((List<?>) Py.map(answer.get("text")).get("weights")).get(0)).get("kg")).doubleValue());
            assertFalse(answer.containsKey("state"), "a photo changes nothing: no plan comes back with it");

            // the corners moved, and two faces put together: small questions
            String size = Json.dumps(Py.dict("side_mm", 150.0, "card", Py.map(answer.get("card")).get("corners"), "corners", Py.map(answer.get("face")).get("corners")));
            Map<String, Object> sized = doc(send("POST", server.path() + "measure/size", size));
            assertEquals(Boolean.TRUE, sized.get("ok"), String.valueOf(sized));
            Map<String, Object> box = doc(send("POST", server.path() + "measure/box", Json.dumps(Py.dict("faces", List.of(sized, sized)))));
            assertEquals(Boolean.TRUE, box.get("ok"), String.valueOf(box));
            assertEquals(3, ((List<?>) box.get("sides")).size());

            // one photo without the card: the height of the camera comes with the address
            ShotScene corner = new ShotScene();
            Map<String, Object> shot = doc(sendBytes(server.path() + "measure/shot?h=160&dh=3", withData(corner.photo())));
            assertEquals(Boolean.TRUE, shot.get("ok"), String.valueOf(shot));
            assertEquals(26.0, ((Number) shot.get("focal_35")).doubleValue());
            assertEquals(127.0, ((Number) Py.map(shot.get("size")).get("h_cm")).doubleValue(), 2.0);
            Map<String, Object> fitted = doc(send("POST", server.path() + "measure/fit", Json.dumps(Py.dict("width", 1600.0, "height", 1200.0,
                    "focal_px", shot.get("focal_px"), "h_cm", 160.0, "corners", shot.get("corners")))));
            assertEquals(((Number) Py.map(shot.get("size")).get("h_cm")).doubleValue(), ((Number) Py.map(fitted.get("size")).get("h_cm")).doubleValue(), 0.05);
            assertEquals(Boolean.FALSE, doc(sendBytes(server.path() + "measure/shot", corner.photo())).get("ok"), "not without the height");

            // what is no picture
            Map<String, Object> bad = doc(sendBytes(server.path() + "measure/photo", "this is not a photo".getBytes()));
            assertEquals(Boolean.FALSE, bad.get("ok"));
            assertFalse(String.valueOf(bad.get("error")).isEmpty());
            assertEquals(Boolean.FALSE, doc(sendBytes(server.path() + "measure/photo", new byte[0])).get("ok"));
            // a picture without the card: an answer that says so
            scene.card = false;
            Map<String, Object> none = doc(sendBytes(server.path() + "measure/photo", scene.photo()));
            assertEquals(Boolean.TRUE, none.get("ok"));
            assertEquals("no_card", Py.map(none.get("refused")).get("code"));
        } finally {
            PhotoMeasure.reader = before;
        }
        assertTrue(desk.asked.isEmpty(), "the desk is not asked about photos");
    }

    /** A photo as the page sends it: the data of the camera in front of the picture. */
    private static byte[] withData(byte[] photo) {
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        byte[] exif = ExifTest.segment(true, 1, 26, 1, 1);
        body.writeBytes(new byte[] {'W', 'C', 'X', '1', 0, 0, (byte) (exif.length >> 8), (byte) exif.length});
        body.writeBytes(exif);
        body.writeBytes(photo);
        return body.toByteArray();
    }

    @Test
    void onlyThePhotoItselfMayBeLarge() throws Exception {
        HttpResponse<String> r = sendBytes(server.path() + "measure/photo", new byte[PhotoMeasure.MAX_PHOTO + 1]);
        assertEquals(413, r.statusCode());
        assertEquals("The photo is too large.", doc(r).get("error"));
        String large = "{\"faces\": \"" + "x".repeat(PhoneServer.MAX_BODY) + "\"}";
        assertEquals(413, sendBytes(server.path() + "measure/shot?h=160", new byte[PhotoMeasure.MAX_PHOTO + 1]).statusCode());
        for (String rest : List.of("measure/size", "measure/box", "measure/fit", "measure", "add_box", "scan")) {
            assertEquals(413, send("POST", server.path() + rest, large).statusCode(), rest);
        }
        for (String rest : List.of("measure/size", "measure/box", "measure/fit")) {
            assertEquals(400, send("POST", server.path() + rest, "not json").statusCode(), rest);
            assertEquals(400, send("POST", server.path() + rest, "[1]").statusCode(), rest);
            Map<String, Object> empty = doc(send("POST", server.path() + rest, "{}"));
            assertEquals(Boolean.FALSE, empty.get("ok"));
            assertEquals("The request could not be read.", empty.get("error"));
        }
        assertTrue(desk.asked.isEmpty());
    }

    @Test
    void aMeasurementGoesToTheDeskAndSaysWhatThePlanSays() throws Exception {
        Map<String, Object> answer = doc(send("POST", server.path() + "measure", "{\"label\": \"PLT-001\", \"length_cm\": 120, \"check\": true}"));
        assertEquals(Boolean.TRUE, answer.get("ok"));
        assertEquals("The plan will need review.", answer.get("message"));
        assertEquals(Boolean.TRUE, answer.get("review"));
        assertFalse(answer.containsKey("secret"), "nothing else of the desk's answer is passed on");
        assertEquals(Boolean.TRUE, doc(send("POST", server.path() + "add_box", "{\"name\": \"Crate\"}")).get("ok"));
        assertEquals(2, desk.asked.size());
        assertTrue(desk.asked.get(0).startsWith("measure {"), desk.asked.get(0));
    }

    @Test
    void theStateIsTheDesksAndShortWhileNothingChanged() throws Exception {
        HttpResponse<String> full = get(server.path() + "state");
        assertEquals(200, full.statusCode());
        assertEquals("application/json", full.headers().firstValue("Content-Type").orElse(""));
        assertEquals(desk.state(), full.body());
        HttpResponse<String> same = get(server.path() + "state?v=v1");
        assertEquals(Py.dict("ok", true, "unchanged", true, "version", "v1"), doc(same));
        assertEquals(desk.state(), get(server.path() + "state?v=v0").body(), "another version: the whole plan");
        assertEquals(desk.state(), get(server.path() + "state?v=").body());
        desk.version = "v2";
        assertEquals(desk.state(), get(server.path() + "state?v=v1").body());
    }

    @Test
    void aConfirmationGoesToTheDeskAndComesBackWithThePlan() throws Exception {
        HttpResponse<String> r = send("POST", server.path() + "confirm", "{\"label\": \"PLT-001\"}");
        assertEquals(200, r.statusCode());
        Map<String, Object> answer = doc(r);
        assertEquals(Boolean.TRUE, answer.get("ok"));
        assertEquals("PLT-001 is confirmed as loaded (step 1).", answer.get("message"));
        assertEquals("v2", Py.map(answer.get("state")).get("version"), "the plan as it is after the confirmation");
        assertEquals(1L, Py.map(Py.map(answer.get("state")).get("plan")).get("done"));
        assertEquals(List.of("confirm {\"label\": \"PLT-001\"}"), desk.asked);
    }

    @Test
    void aRefusalIsPassedOnWordForWord() throws Exception {
        HttpResponse<String> r = send("POST", server.path() + "confirm", "{\"label\": \"PLT-005\"}");
        assertEquals(200, r.statusCode());
        Map<String, Object> answer = doc(r);
        assertEquals(Boolean.FALSE, answer.get("ok"));
        assertEquals("PLT-005 is step 5 of the plan, and the next step is 2: PLT-002 comes first.", answer.get("error"));
        assertFalse(answer.containsKey("message"));
        assertEquals("v1", Py.map(answer.get("state")).get("version"), "nothing changed");
        assertEquals(Boolean.FALSE, doc(send("POST", server.path() + "undo", "{\"label\": \"PLT-001\"}")).get("ok"));
        assertEquals(Boolean.FALSE, doc(send("POST", server.path() + "problem", "{\"label\": \"PLT-001\", \"note\": \"wet\"}")).get("ok"));
        assertEquals(3, desk.asked.size());
        assertEquals("problem {\"label\": \"PLT-001\", \"note\": \"wet\"}", desk.asked.get(2));
    }

    @Test
    void aScanGoesToTheDeskAndComesBackWithTheState() throws Exception {
        String sent = "{\"request\": \"r1\", \"length_cm\": 61.2, \"width_cm\": 40.4, \"height_cm\": 35, \"quality\": \"high\", \"spread_mm\": 4}";
        HttpResponse<String> r = send("POST", server.path() + "scan", sent);
        assertEquals(200, r.statusCode());
        assertEquals("application/json", r.headers().firstValue("Content-Type").orElse(""));
        Map<String, Object> answer = doc(r);
        assertEquals(Boolean.TRUE, answer.get("ok"));
        assertEquals("Length, width and height of W-1 are filled in.", answer.get("message"));
        assertFalse(answer.containsKey("secret"), "nothing else of the desk's answer is passed on");
        assertEquals(Py.map(Json.loads(desk.state())), answer.get("state"), "the state goes back with the answer, as with every action");
        assertEquals(1, desk.asked.size());
        assertEquals("scan " + Json.dumps(Json.loads(sent)), desk.asked.get(0), "the desk gets the request as it was sent");

        // a request the desk does not wait for: its refusal, word for word
        Map<String, Object> refused = doc(send("POST", server.path() + "scan", "{\"request\": \"old\", \"length_cm\": 61.2, \"width_cm\": 40.4, \"height_cm\": 35}"));
        assertEquals(Boolean.FALSE, refused.get("ok"));
        assertEquals("The computer is not waiting for this scan any more. Look at its screen.", refused.get("error"));
        assertFalse(refused.containsKey("message"));
        assertTrue(refused.containsKey("state"));

        // the limits of every action
        desk.asked.clear();
        assertEquals(413, send("POST", server.path() + "scan", "{\"request\": \"" + "x".repeat(PhoneServer.MAX_BODY) + "\"}").statusCode());
        assertEquals(400, send("POST", server.path() + "scan", "not json").statusCode());
        assertEquals(400, send("POST", server.path() + "scan", "[1]").statusCode());
        HttpResponse<String> get = send("GET", server.path() + "scan", null);
        assertEquals(405, get.statusCode());
        assertEquals("POST", get.headers().firstValue("Allow").orElse(""));
        assertEquals(404, send("POST", server.path().replace(server.token(), "A".repeat(22)) + "scan", sent).statusCode(), "not without the token");
        assertEquals(404, send("POST", server.path() + "scan/", sent).statusCode());
        assertTrue(desk.asked.isEmpty());
    }

    @Test
    void aRequestThatIsTooLargeOrNoObjectNeverReachesTheDesk() throws Exception {
        String large = "{\"label\": \"" + "x".repeat(PhoneServer.MAX_BODY) + "\"}";
        HttpResponse<String> r = send("POST", server.path() + "confirm", large);
        assertEquals(413, r.statusCode());
        assertEquals("The request is too large.", doc(r).get("error"));
        String atLimit = "{\"label\": \"" + "x".repeat(PhoneServer.MAX_BODY - 13) + "\"}";
        assertEquals(PhoneServer.MAX_BODY, atLimit.length());
        assertEquals(200, send("POST", server.path() + "confirm", atLimit).statusCode(), "exactly the limit is read");
        desk.asked.clear();
        for (String body : List.of("not json", "[1, 2]", "\"PLT-001\"", "{\"label\": ", "12")) {
            HttpResponse<String> bad = send("POST", server.path() + "confirm", body);
            assertEquals(400, bad.statusCode(), body);
            assertEquals("The request could not be read.", doc(bad).get("error"));
        }
        assertTrue(desk.asked.isEmpty());
        assertEquals(200, send("POST", server.path() + "confirm", null).statusCode(), "no body is an empty request; the desk refuses it");
        assertEquals(List.of("confirm {}"), desk.asked);
    }

    @Test
    void nothingListensAfterItWasStopped() throws Exception {
        assertTrue(server.running());
        assertEquals(200, get(server.path()).statusCode());
        server.stop();
        assertFalse(server.running());
        assertThrows(IOException.class, () -> get(server.path()));
    }

    @Test
    void aFaultOfTheDeskIsNoAnswerOfTheBackend() throws Exception {
        PhoneServer broken = new PhoneServer(new PhoneServer.Desk() {
            @Override
            public String state() {
                throw new IllegalStateException("boom");
            }

            @Override
            public String version() {
                return "v";
            }

            @Override
            public Map<String, Object> act(String what, Map<String, Object> request) {
                throw new IllegalStateException("boom");
            }
        }, InetAddress.getLoopbackAddress());
        broken.start();
        try {
            HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + broken.port() + broken.path() + "state")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(500, r.statusCode());
            assertEquals("The desktop program could not answer.", doc(r).get("error"));
            assertFalse(r.body().contains("boom"));
        } finally {
            broken.stop();
        }
    }

    @Test
    void thePageForOfflineUseCarriesThePlan() {
        String page = PhoneServer.page();
        assertTrue(page.contains("<script id=\"embedded\" type=\"application/json\"></script>"), "the served page carries no plan");
        assertFalse(page.contains("http://") && page.replace("http://www.w3.org/2000/svg", "").contains("http://"), "the page asks no other site for anything");
        assertFalse(page.contains("https://"));
        assertFalse(page.contains("<link") || page.contains("src="), "one file: no style sheet, script or picture beside it");
        String state = "{\"ok\": true, \"project\": \"</script><script>alert(1)</script> <!-- x\", \"version\": \"v1\"}";
        String offline = PhoneServer.offlinePage(state);
        assertEquals(page.length() + state.replace("<", "\\u003c").length(), offline.length());
        int from = offline.indexOf("<script id=\"embedded\" type=\"application/json\">") + "<script id=\"embedded\" type=\"application/json\">".length();
        String inside = offline.substring(from, offline.indexOf("</script>", from));
        assertFalse(inside.contains("<"), "nothing in the plan can end the script element");
        assertEquals(Json.loads(state), Json.loads(inside), "and it reads back as the same document");
        assertTrue(offline.contains("Not connected to the desktop — ticks are kept on this phone only"));
    }

    @Test
    void thePageSaysWhatItMust() {
        String page = PhoneServer.page();
        // large targets: the buttons are at least 56 px high
        assertTrue(page.contains(".btn {") && page.contains("width: 100%; min-height: 56px"));
        assertTrue(page.contains(".btn.big { min-height: 68px"));
        assertTrue(page.contains("prefers-color-scheme: dark"));
        assertTrue(page.contains("NOT recorded"), "a confirmation that did not arrive is said to be lost");
        // Scan Box: the link that opens the app, what is said without it, and no button in the saved copy
        assertTrue(page.contains("'intent://scan?u=' + encodeURIComponent(pageBase()) + '&t=' + kind + '&id=' + encodeURIComponent(id || '')"));
        assertTrue(page.contains("'#Intent;scheme=warehousecube;package=com.warehousecube.scan;S.browser_fallback_url='"));
        assertTrue(page.contains("encodeURIComponent(location.href.split('#')[0] + '#no-scan-app') + ';end'"));
        assertTrue(page.contains("Scan Box needs the WarehouseCube Scan app, which is for Android phones."));
        assertTrue(page.contains("The WarehouseCube Scan app is not installed on this phone") && page.contains("WarehouseCube-Scan.apk")
                && page.contains("history.replaceState"));
        assertTrue(page.contains("if (OFFLINE || !S || !S.scan) { return null; }"), "the saved copy waits for no scan");
        assertFalse(page.toLowerCase(java.util.Locale.ROOT).contains("is safe"), "nothing is called safe");
    }

    @Test
    void thePageCarriesTheTypeAndTheColoursOfTheProgram() throws Exception {
        String page = PhoneServer.page();
        assertFalse(page.contains("/*@fonts*/"), "the place for the type is filled");
        assertEquals(3, page.split("@font-face \\{ font-family: \"Geist\"", -1).length - 1, "regular, medium and semibold");
        byte[] regular;
        try (java.io.InputStream in = PhoneServer.class.getResourceAsStream("/com/warehousecube/ui/fonts/Geist-Regular.ttf")) {
            regular = in.readAllBytes();
        }
        assertTrue(page.contains("font-weight: 400; font-display: swap; src: url(data:font/ttf;base64," + java.util.Base64.getEncoder().encodeToString(regular) + ")"),
                "the font file of the window, unchanged");
        assertTrue(page.length() < 700_000, "still a small page: " + page.length());
        assertTrue(get(server.path()).headers().firstValue("Content-Security-Policy").orElse("").contains("font-src data:"));
        // a page without the place for it, or a program without the font files, keeps the system's type
        assertEquals("<style>a {}</style>", PhoneServer.withFonts("<style>a {}</style>"));
        // the colours of the window's theme, light and dark, and its mark
        for (String token : List.of("--primary: #1c64d0", "--bg: #f6f7f8", "--border: #e1e3e7", "--primary: #2f7de6", "--bg: #121315", "--border: #26282d",
                "M16 11.2 21.6 14.4 16 17.6 10.4 14.4Z", "'Warehouse', h('b', { text: 'Cube' })")) {
            assertTrue(page.contains(token), token);
        }
        // the 3D view asks nobody for anything either, and has a way without the graphics card
        assertTrue(page.contains("getContext('webgl'") && page.contains("getContext('2d')"));
    }

    @Test
    void theAddressesOfThisComputerAreLocalOnes() {
        List<String> all = PhoneServer.addresses();
        for (String a : all) {
            assertTrue(a.matches("(10\\.\\d+\\.\\d+\\.\\d+)|(192\\.168\\.\\d+\\.\\d+)|(172\\.(1[6-9]|2\\d|3[01])\\.\\d+\\.\\d+)"), a);
        }
        assertEquals(all.size(), all.stream().distinct().count());
    }

    @Test
    void theOfflinePageIsSavedLikeEveryFile() throws Exception {
        Path work = Files.createTempDirectory("wcphone-").toRealPath();
        Storage.useDataDir(work.resolve("data"));
        Api api = new Api(false, work.resolve("out").toString());
        try {
            Map<String, Object> state = Py.dict("ok", true, "project", "Load 7", "plan", null, "version", "abc");
            Map<String, Object> saved = Py.map(Json.loads(api.call("phone_page", Json.dumps(Py.dict("state", state)))));
            assertEquals(Boolean.TRUE, saved.get("ok"), String.valueOf(saved));
            Path file = Path.of((String) saved.get("saved"));
            assertEquals("Load 7 - loading on the phone.html", file.getFileName().toString());
            assertEquals(PhoneServer.offlinePage(Json.dumps(state, Json.style().noNan())), Files.readString(file));
            Map<String, Object> none = Py.map(Json.loads(api.call("phone_page", "{}")));
            assertEquals(Py.dict("ok", false, "error", "There is no plan to save for the phone."), none);
            assertEquals(Boolean.FALSE, Py.map(Json.loads(api.call("phone_page", "{\"state\": {\"ok\": true}}"))).get("ok"));
        } finally {
            api.shutdown();
        }
    }
}
