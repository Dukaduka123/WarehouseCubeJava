package com.warehousecube.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.io.Storage;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The development server: calls, exported files, the check of where a request comes from. */
class ApiDevServerTest {
    private DevServer server;
    private Path work;
    private String base;
    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void start() throws IOException {
        work = Files.createTempDirectory("wcdev-").toRealPath();
        Storage.useDataDir(work.resolve("data"));
        Files.createDirectories(work.resolve("static/assets"));
        Files.writeString(work.resolve("static/index.html"), "<html>interface</html>");
        Files.writeString(work.resolve("static/assets/app.js"), "let a = 1;");
        Files.writeString(work.resolve("secret.txt"), "not served");
        server = new DevServer(0, work.resolve("out").toString(), work.resolve("static").toString());
        server.start();
        base = "http://127.0.0.1:" + server.port();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    private HttpResponse<String> post(String path, String body, String origin) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                .POST(body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (origin != null) {
            b.header("Origin", origin);
        }
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String origin) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).GET();
        if (origin != null) {
            b.header("Origin", origin);
        }
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void callsAnswerWithTheBackendsJson() throws Exception {
        HttpResponse<String> r = post("/api/call/bootstrap", "{}", null);
        assertEquals(200, r.statusCode());
        assertEquals("application/json", r.headers().firstValue("Content-Type").orElse(""));
        assertEquals("no-store", r.headers().firstValue("Cache-Control").orElse(""));
        assertEquals(String.valueOf(r.body().getBytes("UTF-8").length), r.headers().firstValue("Content-Length").orElse(""));
        assertEquals(Boolean.TRUE, Py.map(Json.loads(r.body())).get("ok"));
        // without a body the parameters are empty; what the backend refuses is still an answer
        assertEquals(Boolean.TRUE, Py.map(Json.loads(post("/api/call/bootstrap", null, null).body())).get("ok"));
        r = post("/api/call/no_such_method", "{}", "http://localhost:5173");
        assertEquals(200, r.statusCode());
        assertEquals("{\"ok\": false, \"error\": \"Unknown method 'no_such_method'.\"}", r.body());
        assertEquals(200, post("/api/call/set_dirty", "{\"dirty\": true}", "http://127.0.0.1:5173").statusCode());
        assertTrue(server.api().dirty());
    }

    @Test
    void pagesOfOtherSitesAreRefused() throws Exception {
        HttpResponse<String> r = post("/api/call/bootstrap", "{}", "https://example.com");
        assertEquals(403, r.statusCode());
        assertEquals("{}", r.body());
        assertEquals(403, post("/other", "{}", "https://example.com").statusCode());
        r = get("/api/file/x.csv", "http://evil.test");
        assertEquals(403, r.statusCode());
        assertEquals("", r.body());
        assertEquals(403, get("/", "null").statusCode());
    }

    @Test
    void unknownAddresses() throws Exception {
        HttpResponse<String> r = post("/api/other", "{}", null);
        assertEquals(404, r.statusCode());
        assertEquals("{}", r.body());
        assertEquals(404, get("/api/file/missing.csv", null).statusCode());
        assertEquals(404, get("/api/file/", null).statusCode());
        assertEquals("0", get("/api/file/missing.csv", null).headers().firstValue("Content-Length").orElse(""));
    }

    @Test
    void exportedFilesAreHandedOut() throws Exception {
        Map<String, Object> made = Py.map(Json.loads(post("/api/call/template", "{\"units\": \"metric\", \"format\": \"csv\"}", null).body()));
        assertEquals(Boolean.TRUE, made.get("ok"), String.valueOf(made));
        String download = (String) made.get("download");
        assertTrue(download.startsWith("/api/file/"), download);
        HttpResponse<String> r = get(download.replace(" ", "%20"), null);
        assertEquals(200, r.statusCode());
        String name = Path.of((String) made.get("saved")).getFileName().toString();
        assertEquals("attachment; filename=\"" + name + "\"", r.headers().firstValue("Content-Disposition").orElse(""));
        assertEquals("text/csv", r.headers().firstValue("Content-Type").orElse(""));
        assertEquals("no-store", r.headers().firstValue("Cache-Control").orElse(""));
        assertEquals(Files.readString(Path.of((String) made.get("saved"))), r.body());
        // only the file's name counts: nothing outside the output folder is handed out
        assertEquals(404, get("/api/file/..%2Fsecret.txt", null).statusCode());
        assertEquals(200, get("/api/file/sub/" + name.replace(" ", "%20"), null).statusCode());
    }

    @Test
    void theInterfacesFiles() throws Exception {
        HttpResponse<String> r = get("/assets/app.js", null);
        assertEquals(200, r.statusCode());
        assertEquals("let a = 1;", r.body());
        assertEquals("text/javascript", r.headers().firstValue("Content-Type").orElse(""));
        assertEquals("<html>interface</html>", get("/", null).body());
        assertEquals("<html>interface</html>", get("/any/page", null).body());
        assertEquals("<html>interface</html>", get("/..%2Fsecret.txt", null).body());
        assertEquals("text/html", get("/", null).headers().firstValue("Content-Type").orElse(""));
    }
}
