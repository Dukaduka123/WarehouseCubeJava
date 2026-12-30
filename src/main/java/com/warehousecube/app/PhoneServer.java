package com.warehousecube.app;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The loader's phone: one page for a phone, served to the local network while the user has
 * switched it on, and the three things a loader does from it.
 *
 * <p>It is no door to the backend. It knows nothing of {@link Api}; what it hands out and what
 * it accepts is exactly this, under an address that carries a random token:
 *
 * <pre>
 * GET  /l/TOKEN/            the page
 * GET  /l/TOKEN/state       the plan for the phone (JSON); with ?v=VERSION a short answer while nothing changed
 * POST /l/TOKEN/confirm     {"label": ...}            the next step is loaded
 * POST /l/TOKEN/undo        {"label": ...}            the pallet loaded last was taken off again
 * POST /l/TOKEN/problem     {"label": ..., "note": ...}   the pallet cannot be loaded
 * POST /l/TOKEN/measure     {"label", "length_cm", "width_cm", "height_cm", "gross_kg", "check"}   a pallet was measured
 * POST /l/TOKEN/add_box     {"name", "code", "length_cm", "width_cm", "height_cm", "weight_kg", "quantity", "source"}   a box for the freight list
 * POST /l/TOKEN/scan        {"request", "length_cm", "width_cm", "height_cm", "quality", "spread_mm"}   a box measured with WarehouseCube Scan, for what the window waits for
 * POST /l/TOKEN/measure/photo   a photo (JPEG or PNG, at most {@link PhotoMeasure#MAX_PHOTO} bytes): where the measuring card and the face are
 * POST /l/TOKEN/measure/size    {"side_mm", "card", "corners", "by_hand"}   the size of a face for corners the loader moved
 * POST /l/TOKEN/measure/box     {"faces": [..., ...]}   the three sizes of a box from two faces
 * POST /l/TOKEN/measure/shot?h=&dh=   one photo of a box on the floor, without the card: its corners and its size from the camera's height
 * POST /l/TOKEN/measure/fit     {"width", "height", "focal_px", "h_cm", "dh_cm", "corners"}   the same for corners the loader moved
 * </pre>
 *
 * Everything else answers 404 with no content, as does every address without the right token.
 * A request body is at most {@link #MAX_BODY} bytes, a photo excepted. No file of this computer is served, and no photo is kept.
 *
 * <p>What the plan is and what a confirmation does is decided by the {@link Desk}: the window
 * with the open project, which carries a confirmation out exactly as one made in Loading Mode.
 * Requests arrive on the server's own threads; the desk is called from them.
 */
public final class PhoneServer {

    /** The open project as the phone sees it. Called from the server's threads. */
    public interface Desk {
        /** The plan for the phone, as JSON text of one object that has a {@code version}. */
        String state();

        /** The {@code version} of {@link #state()}: another text whenever the phone has something new to show. */
        String version();

        /**
         * Carry out what the loader asked for: {@code what} is one of {@link #ACTIONS},
         * {@code request} the object that was sent. Waits until it is done or refused and
         * returns {@code {ok: true, message}} or {@code {ok: false, error}}.
         */
        Map<String, Object> act(String what, Map<String, Object> request);
    }

    /** The largest request body that is read, in bytes. */
    public static final int MAX_BODY = 4096;

    /** What a loader can ask for with a POST. */
    public static final List<String> ACTIONS = List.of("confirm", "undo", "problem", "measure", "add_box", "scan");

    /** What a loader can ask about a photo of a box; answered here, without the desk ({@link PhotoMeasure}). */
    static final List<String> PHOTO = List.of("measure/photo", "measure/size", "measure/box", "measure/shot", "measure/fit");

    /** One photo is looked at at a time: it takes a second or two and a good deal of memory. */
    private final java.util.concurrent.Semaphore looking = new java.util.concurrent.Semaphore(1);

    private static final String PAGE = "/com/warehousecube/app/phone.html";
    /** Where the page takes an embedded plan from; empty in the page as it is served. */
    private static final String SLOT = "<script id=\"embedded\" type=\"application/json\"></script>";

    private final Desk desk;
    private final HttpServer server;
    private final ExecutorService threads;
    private final String token;
    private final byte[] page;
    private volatile boolean running;

    /** A server on every address of this computer, on a free port. Nothing listens before {@link #start()}. */
    public PhoneServer(Desk desk) throws IOException {
        this(desk, null);
    }

    /** {@code bind}: the one address to listen on, or null for every address of this computer. */
    public PhoneServer(Desk desk, InetAddress bind) throws IOException {
        this.desk = desk;
        byte[] random = new byte[16];
        new SecureRandom().nextBytes(random);
        token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        page = page().getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(bind == null ? new InetSocketAddress(0) : new InetSocketAddress(bind, 0), 16);
        server.createContext("/", this::handle);
        threads = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "loader-phone");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(threads);
    }

    public void start() {
        server.start();
        running = true;
    }

    /** Stop listening; requests that are being answered are dropped. */
    public void stop() {
        running = false;
        server.stop(0);
        threads.shutdownNow();
    }

    public boolean running() {
        return running;
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String token() {
        return token;
    }

    /** The part of the address after host and port: {@code /l/TOKEN/}. */
    public String path() {
        return "/l/" + token + "/";
    }

    /** The address of the page on one of this computer's addresses. */
    public String url(String host) {
        return "http://" + host + ":" + port() + path();
    }

    // ------------------------------------------------------------------ the page

    /** The page as it is served: it asks the desktop for the plan. */
    public static String page() {
        String made = madePage;
        if (made == null) {
            made = withFonts(read(PAGE));
            madePage = made;
        }
        return made;
    }

    private static volatile String madePage;

    /** Where the page takes its type from; empty in the file, filled when the page is made. */
    private static final String FONT_SLOT = "/*@fonts*/";
    /** The program's own type, as the window uses it: weight and file. */
    private static final String[][] FONTS = {{"400", "Geist-Regular.ttf"}, {"500", "Geist-Medium.ttf"}, {"600", "Geist-SemiBold.ttf"}};

    /**
     * The page with the type of the program inside it, so that it reads like the window and
     * still asks no other address for anything. Without the font files the page keeps the
     * system's type.
     */
    static String withFonts(String html) {
        int at = html.indexOf(FONT_SLOT);
        if (at < 0) {
            return html;
        }
        StringBuilder css = new StringBuilder();
        for (String[] font : FONTS) {
            try (InputStream in = PhoneServer.class.getResourceAsStream("/com/warehousecube/ui/fonts/" + font[1])) {
                if (in == null) {
                    return html.substring(0, at) + html.substring(at + FONT_SLOT.length());
                }
                css.append("@font-face { font-family: \"Geist\"; font-style: normal; font-weight: ").append(font[0])
                        .append("; font-display: swap; src: url(data:font/ttf;base64,")
                        .append(Base64.getEncoder().encodeToString(in.readAllBytes())).append(") format(\"truetype\"); }\n");
            } catch (IOException e) {
                return html.substring(0, at) + html.substring(at + FONT_SLOT.length());
            }
        }
        return html.substring(0, at) + css + html.substring(at + FONT_SLOT.length());
    }

    private static String read(String resource) {
        try (InputStream in = PhoneServer.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("The page for the phone is missing from the program.");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("The page for the phone could not be read.", e);
        }
    }

    /**
     * The same page as one file that carries the plan ({@code stateJson}: what {@link Desk#state()}
     * gives) and talks to nobody: opened from the phone's storage, it keeps its ticks on the phone.
     */
    public static String offlinePage(String stateJson) {
        String html = page();
        int at = html.indexOf(SLOT);
        if (at < 0) {
            throw new IllegalStateException("The page for the phone has no place for a plan.");
        }
        // inside a script element nothing may look like the start of a tag or a comment
        String safe = stateJson.replace("<", "\\u003c").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        String slot = SLOT.substring(0, SLOT.indexOf("></script>") + 1) + safe + "</script>";
        return html.substring(0, at) + slot + html.substring(at + SLOT.length());
    }

    // ------------------------------------------------------------------ this computer on the network

    /**
     * The addresses of this computer a phone on the same network can reach, the likeliest first:
     * site-local IPv4 addresses (10.x, 172.16–31.x, 192.168.x) of network adapters that are up,
     * are no loopback and are not virtual. The adapter the system would use to reach other
     * networks comes first, adapters of virtual machines and tunnels last.
     */
    public static List<String> addresses() {
        List<String> real = new ArrayList<>();
        List<String> doubtful = new ArrayList<>();
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback() || nic.isVirtual() || nic.isPointToPoint()) {
                    continue;
                }
                String name = (nic.getName() + " " + nic.getDisplayName()).toLowerCase(Locale.ROOT);
                boolean guest = false;
                for (String word : List.of("virtual", "vethernet", "hyper-v", "vmware", "vbox", "wsl", "docker", "tap-", "tunnel", "vpn", "bluetooth")) {
                    guest |= name.contains(word);
                }
                for (InetAddress a : Collections.list(nic.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        (guest ? doubtful : real).add(a.getHostAddress());
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // no list of adapters: only the routed address below, if there is one
        }
        List<String> out = new ArrayList<>();
        String routed = routed();
        if (routed != null) {
            out.add(routed);
        }
        for (String a : real) {
            if (!out.contains(a)) {
                out.add(a);
            }
        }
        for (String a : doubtful) {
            if (!out.contains(a)) {
                out.add(a);
            }
        }
        return out;
    }

    /** The site-local address the system would send from to reach other networks; nothing is sent to find it out. */
    private static String routed() {
        try (DatagramSocket probe = new DatagramSocket()) {
            probe.connect(InetAddress.getByAddress(new byte[] {(byte) 192, 0, 2, 1}), 9);
            InetAddress local = probe.getLocalAddress();
            return local instanceof Inet4Address && local.isSiteLocalAddress() ? local.getHostAddress() : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ requests

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            try {
                route(x);
            } catch (RuntimeException e) {
                send(x, 500, json(refusal("The desktop program could not answer.")), "application/json");
            }
        }
    }

    private void route(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getRawPath();
        String prefix = path();
        // the token is compared as a whole and in constant time; an address that is not one of ours says nothing about why
        if (path != null && path.length() == prefix.length() - 1) {
            path += "/";                              // the address typed without its last stroke
        }
        String start = path != null && path.length() >= prefix.length() ? path.substring(0, prefix.length()) : "";
        if (!MessageDigest.isEqual(start.getBytes(StandardCharsets.UTF_8), prefix.getBytes(StandardCharsets.UTF_8))) {
            send(x, 404, new byte[0], "text/plain");
            return;
        }
        String rest = path.substring(prefix.length());
        String method = x.getRequestMethod();
        boolean get = "GET".equals(method);
        boolean post = "POST".equals(method);
        if (rest.isEmpty() && get && !x.getRequestURI().getRawPath().endsWith("/")) {
            // the page asks for "state" and "confirm" beside itself, so it must be opened under the address with the stroke
            x.getResponseHeaders().set("Location", prefix);
            send(x, 302, new byte[0], "text/plain");
        } else if (rest.isEmpty() && get) {
            send(x, 200, page, "text/html; charset=utf-8");
        } else if (rest.equals("state") && get) {
            send(x, 200, state(x.getRequestURI().getRawQuery()).getBytes(StandardCharsets.UTF_8), "application/json");
        } else if (ACTIONS.contains(rest) && post) {
            act(x, rest);
        } else if (PHOTO.contains(rest) && post) {
            photo(x, rest);
        } else if (rest.isEmpty() || rest.equals("state") || ACTIONS.contains(rest) || PHOTO.contains(rest)) {
            x.getResponseHeaders().set("Allow", rest.isEmpty() || rest.equals("state") ? "GET" : "POST");
            send(x, 405, new byte[0], "text/plain");
        } else {
            send(x, 404, new byte[0], "text/plain");
        }
    }

    /** The plan, or a short answer when the phone already has this version of it. */
    private String state(String query) {
        if (query != null) {
            String version = desk.version();
            for (String part : query.split("&")) {
                if (part.startsWith("v=") && part.length() > 2 && part.substring(2).equals(version)) {
                    return json(Py.dict("ok", true, "unchanged", true, "version", version));
                }
            }
        }
        return desk.state();
    }

    private void act(HttpExchange x, String what) throws IOException {
        byte[] sent = body(x);
        if (sent == null) {
            send(x, 413, json(refusal("The request is too large.")), "application/json");
            return;
        }
        Object request;
        try {
            request = sent.length == 0 ? new LinkedHashMap<String, Object>() : Json.loads(new String(sent, StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            request = null;
        }
        if (!(request instanceof Map<?, ?>)) {
            send(x, 400, json(refusal("The request could not be read.")), "application/json");
            return;
        }
        Map<String, Object> answer = desk.act(what, Py.map(request));
        Map<String, Object> out = new LinkedHashMap<>();
        boolean ok = answer != null && Boolean.TRUE.equals(answer.get("ok"));
        out.put("ok", ok);
        if (ok && answer.get("review") instanceof Boolean review) {
            out.put("review", review);                // a measurement: does the plan need review because of it
        }
        Object words = answer == null ? null : answer.get(ok ? "message" : "error");
        out.put(ok ? "message" : "error", words != null ? words : ok ? "" : "The desktop program did not record it.");
        // the plan as it is now goes back with the answer, so that the phone shows at once what was recorded
        String text = json(out);
        String state = desk.state();
        send(x, 200, (text.substring(0, text.length() - 1) + ", \"state\": " + state + "}").getBytes(StandardCharsets.UTF_8), "application/json");
    }

    /** A photo of a box, or a question about one that was sent before. Only the photo itself may be large. */
    private void photo(HttpExchange x, String what) throws IOException {
        boolean picture = what.equals("measure/photo") || what.equals("measure/shot");
        String query = x.getRequestURI().getRawQuery();
        byte[] sent = body(x, picture ? PhotoMeasure.MAX_PHOTO : MAX_BODY);
        if (sent == null) {
            if (picture) {
                // a phone that is still sending would not read the answer: take what it sends, up to a limit, and drop it
                byte[] drop = new byte[65536];
                long left = 4L * PhotoMeasure.MAX_PHOTO;
                for (int n; left > 0 && (n = x.getRequestBody().read(drop)) > 0; left -= n) {
                    // nothing is kept
                }
            }
            send(x, 413, json(refusal(picture ? "The photo is too large." : "The request is too large.")), "application/json");
            return;
        }
        Map<String, Object> answer;
        if (picture) {
            boolean mine = false;
            try {
                mine = looking.tryAcquire(40, java.util.concurrent.TimeUnit.SECONDS);
                answer = !mine ? refusal("The desktop program is busy with another photo. Try again.")
                        : what.equals("measure/shot") ? PhotoMeasure.shot(sent, query) : PhotoMeasure.photo(sent);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                answer = refusal("The page for the phone was switched off.");
            } catch (OutOfMemoryError e) {
                answer = refusal("The desktop program has too little memory for this photo.");
            } finally {
                if (mine) {
                    looking.release();
                }
            }
        } else {
            Object request;
            try {
                request = Json.loads(new String(sent, StandardCharsets.UTF_8));
            } catch (RuntimeException e) {
                request = null;
            }
            if (!(request instanceof Map<?, ?>)) {
                send(x, 400, json(refusal("The request could not be read.")), "application/json");
                return;
            }
            answer = what.equals("measure/size") ? PhotoMeasure.size(Py.map(request))
                    : what.equals("measure/fit") ? PhotoMeasure.fit(Py.map(request)) : PhotoMeasure.box(Py.map(request));
        }
        send(x, 200, json(answer), "application/json");
    }

    /** The body of a request; null when it is larger than {@link #MAX_BODY}. */
    private static byte[] body(HttpExchange x) throws IOException {
        return body(x, MAX_BODY);
    }

    private static byte[] body(HttpExchange x, int most) throws IOException {
        String length = x.getRequestHeaders().getFirst("Content-Length");
        if (length != null) {
            try {
                if (Long.parseLong(length.trim()) > most) {
                    return null;
                }
            } catch (NumberFormatException e) {
                return null;
            }
        }
        byte[] read = x.getRequestBody().readNBytes(most + 1);
        return read.length > most ? null : read;
    }

    private static Map<String, Object> refusal(String why) {
        return Py.dict("ok", false, "error", why);
    }

    private static String json(Map<String, Object> doc) {
        return Json.dumps(doc);
    }

    private static void send(HttpExchange x, int code, String body, String kind) throws IOException {
        send(x, code, body.getBytes(StandardCharsets.UTF_8), kind);
    }

    private static void send(HttpExchange x, int code, byte[] body, String kind) throws IOException {
        var headers = x.getResponseHeaders();
        headers.set("Content-Type", kind);
        headers.set("Cache-Control", "no-store");
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Referrer-Policy", "no-referrer");
        headers.set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; "
                + "img-src data:; font-src data:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
        if (body.length == 0) {
            x.sendResponseHeaders(code, -1);
            return;
        }
        x.sendResponseHeaders(code, body.length);
        try (OutputStream out = x.getResponseBody()) {
            out.write(body);
        }
    }
}
