package com.warehousecube.app;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Development server: the backend over HTTP on this computer, for development of the interface
 * and automated tests.
 *
 * <pre>java -cp ... com.warehousecube.app.DevServer [--port 8765] [--out DIR] [--static DIR]</pre>
 *
 * It is not part of the desktop application, which calls the backend directly and opens no
 * port. It listens on 127.0.0.1 only and refuses requests that come from another site's page
 * (Origin check).
 *
 * <p>{@code POST /api/call/<method>} with the parameters as JSON answers with the backend's
 * JSON; {@code GET /api/file/<name>} hands out a file the backend exported; with
 * {@code --static} every other address is served from that folder (its {@code index.html}
 * for anything that is not a file in it).
 */
public final class DevServer {
    private static final Map<String, String> KINDS = Map.ofEntries(
            Map.entry("html", "text/html"), Map.entry("htm", "text/html"), Map.entry("js", "text/javascript"),
            Map.entry("mjs", "text/javascript"), Map.entry("css", "text/css"), Map.entry("json", "application/json"),
            Map.entry("csv", "text/csv"), Map.entry("txt", "text/plain"), Map.entry("svg", "image/svg+xml"),
            Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"), Map.entry("ico", "image/vnd.microsoft.icon"), Map.entry("webp", "image/webp"),
            Map.entry("pdf", "application/pdf"), Map.entry("woff", "font/woff"), Map.entry("woff2", "font/woff2"),
            Map.entry("ttf", "font/ttf"), Map.entry("wasm", "application/wasm"), Map.entry("xml", "text/xml"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("xls", "application/vnd.ms-excel"), Map.entry("map", "application/json"));

    private final Api api;
    private final Path fixed;
    private final HttpServer server;

    /**
     * @param port   the port on 127.0.0.1 (0: any free port)
     * @param out    the folder that exported files are written to (null: {@code warehousecubeapp-dev} in the temporary files)
     * @param fixed  serve the files of this folder as well, or null
     */
    public DevServer(int port, String out, String fixed) throws IOException {
        String folder = out != null && !out.isEmpty() ? out
                : Path.of(System.getProperty("java.io.tmpdir"), "warehousecubeapp-dev").toString();
        this.api = new Api(false, folder);
        this.fixed = fixed != null && !fixed.isEmpty() ? Path.of(fixed) : null;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "dev-server");
            t.setDaemon(true);
            return t;
        }));
    }

    public Api api() {
        return api;
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void start() {
        server.start();
    }

    /** Stop listening and stop the backend's jobs. */
    public void stop() {
        server.stop(0);
        api.shutdown();
    }

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            switch (x.getRequestMethod()) {
                case "POST" -> post(x);
                case "GET" -> get(x);
                default -> send(x, 501, new byte[0], "application/json", null);
            }
        } catch (RuntimeException e) {
            send(x, 500, new byte[0], "application/json", null);
        }
    }

    /** Is the request from a page of this computer (or from no page at all). */
    private static boolean local(HttpExchange x) {
        String origin = x.getRequestHeaders().getFirst("Origin");
        if (origin == null || origin.isEmpty()) {
            return true;
        }
        String host;
        try {
            host = URI.create(origin).getHost();
        } catch (IllegalArgumentException e) {
            host = null;
        }
        return "127.0.0.1".equals(host) || "localhost".equals(host == null ? null : host.toLowerCase(Locale.ROOT));
    }

    private static void send(HttpExchange x, int code, byte[] body, String kind, Map<String, String> extra) throws IOException {
        x.getResponseHeaders().set("Content-Type", kind);
        x.getResponseHeaders().set("Cache-Control", "no-store");
        if (extra != null) {
            extra.forEach(x.getResponseHeaders()::set);
        }
        if (body.length == 0) {
            x.sendResponseHeaders(code, -1);
            return;
        }
        x.sendResponseHeaders(code, body.length);
        try (OutputStream out = x.getResponseBody()) {
            out.write(body);
        }
    }

    private void post(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getRawPath();
        byte[] sent = x.getRequestBody().readAllBytes();
        if (!local(x) || !path.startsWith("/api/call/")) {
            send(x, !local(x) ? 403 : 404, "{}".getBytes(StandardCharsets.UTF_8), "application/json", null);
            return;
        }
        String body = sent.length > 0 ? new String(sent, StandardCharsets.UTF_8) : "{}";
        send(x, 200, api.call(path.substring("/api/call/".length()), body).getBytes(StandardCharsets.UTF_8), "application/json", null);
    }

    private void get(HttpExchange x) throws IOException {
        String path = URLDecoder.decode(x.getRequestURI().getRawPath().replace("+", "%2B"), StandardCharsets.UTF_8);
        if (!local(x)) {
            send(x, 403, new byte[0], "application/json", null);
            return;
        }
        if (path.startsWith("/api/file/")) {
            String name = lastPart(path);
            Path file = api.outputDir() == null || name.isEmpty() ? null : resolve(api.outputDir(), name);
            if (file == null || !Files.isRegularFile(file)) {
                send(x, 404, new byte[0], "application/json", null);
                return;
            }
            Map<String, String> extra = new LinkedHashMap<>();
            extra.put("Content-Disposition", "attachment; filename=\"" + file.getFileName() + "\"");
            send(x, 200, Files.readAllBytes(file), kind(file), extra);
            return;
        }
        if (fixed == null) {
            send(x, 404, new byte[0], "application/json", null);
            return;
        }
        Path base = fixed.toAbsolutePath().normalize();
        String inside = path;
        while (inside.startsWith("/")) {
            inside = inside.substring(1);
        }
        Path file = inside.isEmpty() ? null : resolve(base, inside);
        if (file == null || !Files.isRegularFile(file) || !file.startsWith(base) || file.equals(base)) {
            file = base.resolve("index.html");
        }
        if (!Files.isRegularFile(file)) {
            send(x, 404, new byte[0], "application/json", null);
            return;
        }
        send(x, 200, Files.readAllBytes(file), kind(file), null);
    }

    private static Path resolve(Path folder, String name) {
        try {
            return folder.resolve(name).toAbsolutePath().normalize();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String lastPart(String path) {
        String p = path.replace('\\', '/');
        while (p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p.substring(p.lastIndexOf('/') + 1);
    }

    private static String kind(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String known = dot < 0 ? null : KINDS.get(name.substring(dot + 1).toLowerCase(Locale.ROOT));
        return known != null ? known : "application/octet-stream";
    }

    public static void main(String[] args) throws IOException {
        int port = 8765;
        String out = null;
        String fixed = null;
        for (int i = 0; i < args.length; i++) {
            String name = args[i];
            String value = null;
            int eq = name.indexOf('=');
            if (eq > 0) {
                value = name.substring(eq + 1);
                name = name.substring(0, eq);
            } else if (i + 1 < args.length) {
                value = args[++i];
            }
            if (value == null || !(name.equals("--port") || name.equals("--out") || name.equals("--static"))) {
                System.err.println("usage: DevServer [--port PORT] [--out OUT] [--static STATIC]");
                System.exit(2);
            }
            switch (name) {
                case "--port" -> port = Integer.parseInt(value);
                case "--out" -> out = value;
                default -> fixed = value;
            }
        }
        DevServer server = new DevServer(port, out, fixed);
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
        server.start();
        System.out.println("WarehouseCubeApp dev server on http://127.0.0.1:" + server.port() + "  (exports: " + server.api.outputDir() + ")");
        System.out.flush();
    }
}
