package com.warehousecube.ui.dev;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class HttpBackendTest {
    @Test
    void aCallIsPostedWithItsParametersAndTheAnswerComesBack() throws Exception {
        List<String> seen = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/call/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " " + body);
            byte[] answer = "{\"ok\": true, \"name\": \"Ünïcode\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(exchange.getRequestURI().getPath().endsWith("/missing") ? 404 : 200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
        try {
            HttpBackend backend = new HttpBackend("http://127.0.0.1:" + server.getAddress().getPort());
            assertEquals("{\"ok\": true, \"name\": \"Ünïcode\"}", backend.call("bootstrap", "{\"a\":1}"));
            assertEquals(List.of("POST /api/call/bootstrap {\"a\":1}"), seen);
            backend.call("ping", null);
            assertEquals("POST /api/call/ping {}", seen.get(1));
            String refused = backend.call("missing", "{}");
            assertTrue(refused.startsWith("{\"ok\":false,\"error\":\"") && refused.contains("404"), refused);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aServerThatIsNotThereIsARefusalNotAnException() {
        String answer = new HttpBackend("http://127.0.0.1:1").call("bootstrap", "{}");
        assertTrue(answer.startsWith("{\"ok\":false,\"error\":\""), answer);
        assertTrue(answer.endsWith("\"}"), answer);
    }
}
