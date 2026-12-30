package com.warehousecube.scan.link;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import com.warehousecube.scan.measure.Measurement;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The address of the desktop, the JSON that goes to and fro, and the requests themselves against a small server. */
class LinkTest {
    static final String TOKEN = "AbCdEfGhIjKlMnOpQrSt_-";

    @Test
    void onlyTheAddressTheDesktopShows() {
        DeskAddress a = DeskAddress.parse("http://192.168.1.20:53124/l/" + TOKEN + "/");
        assertNotNull(a);
        assertEquals("192.168.1.20", a.host);
        assertEquals(53124, a.port);
        assertEquals("http://192.168.1.20:53124/l/" + TOKEN + "/", a.base());
        assertEquals("192.168.1.20:53124", a.shown());
        assertNotNull(DeskAddress.parse(" http://10.0.0.7:8080/l/" + TOKEN + " "));
        assertNotNull(DeskAddress.parse("http://172.20.1.1:8080/l/" + TOKEN + "/#no-scan-app"));
        for (String no : new String[] {null, "", "https://192.168.1.20:53124/l/" + TOKEN + "/", "http://example.com:80/l/" + TOKEN + "/",
                "http://8.8.8.8:80/l/" + TOKEN + "/", "http://172.32.0.1:80/l/" + TOKEN + "/", "http://192.168.1.20:53124/x/" + TOKEN + "/",
                "http://192.168.1.20:53124/l/short/", "http://192.168.1.20:99999/l/" + TOKEN + "/", "http://192.168.1.999:80/l/" + TOKEN + "/",
                "http://192.168.1.20:53124/l/" + TOKEN + "/state", "http://192.168.1.20@evil.example:80/l/" + TOKEN + "/"}) {
            assertNull(DeskAddress.parse(no), String.valueOf(no));
        }
    }

    @Test
    void json() {
        Map<String, Object> doc = Json.object("{\"ok\": true, \"n\": -1.5e2, \"s\": \"a\\\"b\\u00e9\\n\", \"list\": [1, null, {\"x\": false}], \"o\": {}}");
        assertEquals(Boolean.TRUE, doc.get("ok"));
        assertEquals(-150.0, doc.get("n"));
        assertEquals("a\"b\u00e9\n", doc.get("s"));
        assertEquals(3, ((List<?>) doc.get("list")).size());
        assertEquals(doc, Json.object(Json.write(doc)));
        assertEquals("{\"a\":1,\"b\":2.5,\"c\":\"x\\\\y\"}", Json.write(ordered("a", 1, "b", 2.5, "c", "x\\y")));
        for (String bad : new String[] {"", "{", "[1,]", "{\"a\" 1}", "\"open", "{} x", "nul", "[1 2]"}) {
            assertThrows(Json.Malformed.class, () -> Json.read(bad), bad);
        }
        assertThrows(Json.Malformed.class, () -> Json.object("[1]"));
    }

    private static Map<String, Object> ordered(Object... kv) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    void theStateOfTheDesktop() {
        DeskClient.State s = DeskClient.stateOf(Json.object("{\"ok\":true,\"project\":\"Dock 4\",\"units\":{\"length\":\"in\",\"weight\":\"lb\"},\"plan\":null,"
                + "\"scan\":{\"id\":\"r7\",\"kind\":\"line\",\"title\":\"SKU-1 Widget\",\"text\":\"The computer is waiting for the size of SKU-1.\"}}"));
        assertTrue(s.ok);
        assertEquals("Dock 4", s.project);
        assertEquals("in", s.lengthUnit);
        assertEquals("r7", s.scan.id);
        assertEquals("line", s.scan.kind);
        assertNull(DeskClient.stateOf(Json.object("{\"ok\":true,\"scan\":null}")).scan);
        DeskClient.State no = DeskClient.stateOf(Json.object("{\"ok\":false,\"error\":\"The desktop program is not ready.\"}"));
        assertFalse(no.ok);
        assertEquals("The desktop program is not ready.", no.error);
    }

    @Test
    void whatIsSentAndWhatComesBack() throws Exception {
        List<String> seen = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 4);
        server.createContext("/", x -> {
            String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String path = x.getRequestURI().getPath();
            seen.add(x.getRequestMethod() + " " + path + " " + body);
            String answer;
            if (path.endsWith("/state")) {
                answer = "{\"ok\":true,\"project\":\"P\",\"units\":{\"length\":\"cm\"},\"scan\":null}";
            } else if (path.endsWith("/scan")) {
                answer = "{\"ok\":false,\"error\":\"The computer is not waiting for this scan any more.\",\"state\":{\"ok\":true}}";
            } else if (path.endsWith("/measure")) {
                answer = "{\"ok\":true,\"review\":true,\"message\":\"The plan will need review.\",\"state\":{\"ok\":true}}";
            } else if (path.endsWith("/add_box")) {
                answer = "{\"ok\":true,\"message\":\"Carton is added to the freight list.\",\"state\":{\"ok\":true}}";
            } else {
                answer = "not json";
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(200, bytes.length);
            x.getResponseBody().write(bytes);
            x.close();
        });
        server.start();
        try {
            // the loopback address is not one the app accepts from a code; the test reaches the client through its own door
            DeskAddress address = DeskAddress.parse("http://10.0.0.1:" + server.getAddress().getPort() + "/l/" + TOKEN + "/");
            java.lang.reflect.Field host = DeskAddress.class.getDeclaredField("host");
            host.setAccessible(true);
            host.set(address, "127.0.0.1");
            DeskClient client = new DeskClient(address);
            assertEquals("cm", client.state().lengthUnit);
            Measurement m = new Measurement(0.62234, 0.46228, 0.4064, Measurement.Quality.HIGH, new double[] {0.002, 0.0031, 0.001}, 30);
            DeskClient.Answer a = client.answerScan("r7", m);
            assertFalse(a.ok);
            assertFalse(a.unreachable);
            assertEquals("The computer is not waiting for this scan any more.", a.message);
            a = client.measurePallet("PAL-3", m, true);
            assertTrue(a.ok);
            assertTrue(a.review);
            a = client.addBox("Carton", "C-1", 3, null, m);
            assertTrue(a.ok);
            assertEquals("Carton is added to the freight list.", a.message);
            String prefix = "/l/" + TOKEN + "/";
            assertEquals("GET " + prefix + "state ", seen.get(0));
            assertEquals("POST " + prefix + "scan {\"length_cm\":62.23,\"width_cm\":46.23,\"height_cm\":40.64,\"request\":\"r7\",\"quality\":\"high\",\"spread_mm\":3.1}", seen.get(1));
            assertEquals("POST " + prefix + "measure {\"length_cm\":62.23,\"width_cm\":46.23,\"height_cm\":40.64,\"label\":\"PAL-3\",\"check\":true}", seen.get(2));
            assertEquals("POST " + prefix + "add_box {\"length_cm\":62.23,\"width_cm\":46.23,\"height_cm\":40.64,\"name\":\"Carton\",\"code\":\"C-1\",\"quantity\":3,\"source\":\"scan\"}", seen.get(3));
        } finally {
            server.stop(0);
        }
        // nobody there any more
        DeskAddress gone = DeskAddress.parse("http://10.0.0.1:" + server.getAddress().getPort() + "/l/" + TOKEN + "/");
        java.lang.reflect.Field host = DeskAddress.class.getDeclaredField("host");
        host.setAccessible(true);
        host.set(gone, "127.0.0.1");
        DeskClient client = new DeskClient(gone);
        client.connectMillis = 500;
        DeskClient.Answer a = client.addBox("Carton", "", 1, null, new Measurement(0.5, 0.4, 0.3, Measurement.Quality.MANUAL, null, 1));
        assertFalse(a.ok);
        assertTrue(a.unreachable);
        assertEquals(DeskClient.UNREACHABLE, a.message);
        assertFalse(client.state().ok);
    }
}
