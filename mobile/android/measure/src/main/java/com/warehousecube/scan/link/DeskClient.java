package com.warehousecube.scan.link;

import com.warehousecube.scan.measure.Measurement;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The talk with the desktop program over the address of its page for phones. Three things are
 * sent, each a measured size in centimetres: the answer to a scan the desktop asked for, a box
 * for the freight list, the measured size of a pallet of the plan. Calls wait for the answer:
 * not for the interface thread.
 */
public final class DeskClient {
    /** What the desktop said to a request. */
    public static final class Answer {
        public final boolean ok;
        /** The sentence of the desktop, or why it could not be reached. */
        public final String message;
        /** True when the desktop was not reached at all: nothing was recorded. */
        public final boolean unreachable;
        /** For a pallet: whether the plan needs review because of the size. */
        public final boolean review;
        public final Map<String, Object> state;

        Answer(boolean ok, String message, boolean unreachable, boolean review, Map<String, Object> state) {
            this.ok = ok;
            this.message = message;
            this.unreachable = unreachable;
            this.review = review;
            this.state = state;
        }
    }

    /** What the desktop waits for: the member {@code scan} of its state. */
    public static final class Request {
        public final String id, kind, title, text;

        Request(String id, String kind, String title, String text) {
            this.id = id;
            this.kind = kind;
            this.title = title;
            this.text = text;
        }
    }

    /** What the desktop shows the phone. */
    public static final class State {
        public final boolean ok;
        public final String error;
        public final String project;
        /** The length unit of the project: "in" or "cm". */
        public final String lengthUnit;
        public final Request scan;

        State(boolean ok, String error, String project, String lengthUnit, Request scan) {
            this.ok = ok;
            this.error = error;
            this.project = project;
            this.lengthUnit = lengthUnit;
            this.scan = scan;
        }
    }

    public static final String UNREACHABLE = "The computer was not reached. The phone must be on the same network (the same Wi-Fi), "
            + "and the page for phones must be switched on in WarehouseCube. Nothing was recorded.";

    private final DeskAddress address;
    public int connectMillis = 4000;
    /** The desktop may take up to a minute to carry an action out. */
    public int readMillis = 70000;

    public DeskClient(DeskAddress address) {
        this.address = address;
    }

    public DeskAddress address() {
        return address;
    }

    public State state() {
        try {
            return stateOf(Json.object(request("GET", "state", null)));
        } catch (IOException | RuntimeException e) {
            return new State(false, UNREACHABLE, null, null, null);
        }
    }

    static State stateOf(Map<String, Object> doc) {
        if (!Boolean.TRUE.equals(doc.get("ok"))) {
            String why = Json.str(doc, "error");
            return new State(false, why != null ? why : "The desktop program is not ready.", null, null, null);
        }
        Map<String, Object> scan = Json.map(doc.get("scan"));
        Request request = null;
        if (scan != null && Json.str(scan, "id") != null) {
            request = new Request(Json.str(scan, "id"), Json.str(scan, "kind"), Json.str(scan, "title"), Json.str(scan, "text"));
        }
        String unit = Json.str(Json.map(doc.get("units")), "length");
        return new State(true, null, Json.str(doc, "project"), unit, request);
    }

    /** Answer a scan the desktop asked for. */
    public Answer answerScan(String requestId, Measurement m) {
        Map<String, Object> body = size(m);
        body.put("request", requestId);
        body.put("quality", m.quality.key);
        if (m.spread != null) {
            body.put("spread_mm", Math.rint(m.worstSpread() * 10000) / 10);
        }
        return post("scan", body);
    }

    /** A box for the freight list. {@code weightKg} null: not known. */
    public Answer addBox(String name, String code, int quantity, Double weightKg, Measurement m) {
        Map<String, Object> body = size(m);
        body.put("name", name);
        body.put("code", code == null ? "" : code);
        body.put("quantity", quantity);
        if (weightKg != null) {
            body.put("weight_kg", weightKg);
        }
        body.put("source", "scan");
        return post("add_box", body);
    }

    /** The measured size of a pallet of the plan. {@code check}: only ask what the plan would say to it. */
    public Answer measurePallet(String label, Measurement m, boolean check) {
        Map<String, Object> body = size(m);
        body.put("label", label);
        body.put("check", check);
        return post("measure", body);
    }

    /** Length, width and height in centimetres, to a tenth of a millimetre. */
    static Map<String, Object> size(Measurement m) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("length_cm", Math.rint(m.length * 10000) / 100);
        body.put("width_cm", Math.rint(m.width * 10000) / 100);
        body.put("height_cm", Math.rint(m.height * 10000) / 100);
        return body;
    }

    private Answer post(String what, Map<String, Object> body) {
        String text;
        try {
            text = request("POST", what, Json.write(body));
        } catch (IOException e) {
            return new Answer(false, UNREACHABLE, true, false, null);
        }
        try {
            Map<String, Object> doc = Json.object(text);
            boolean ok = Boolean.TRUE.equals(doc.get("ok"));
            String words = Json.str(doc, ok ? "message" : "error");
            return new Answer(ok, words != null ? words : ok ? "Recorded." : "The desktop program did not record it.", false,
                    Boolean.TRUE.equals(doc.get("review")), Json.map(doc.get("state")));
        } catch (RuntimeException e) {
            return new Answer(false, "The answer of the desktop program could not be read. Look at its screen: it shows what is recorded.", false, false, null);
        }
    }

    private String request(String method, String what, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address.base() + what).openConnection();
        try {
            c.setConnectTimeout(connectMillis);
            c.setReadTimeout(readMillis);
            c.setRequestMethod(method);
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(bytes.length);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(bytes);
                }
            }
            int code = c.getResponseCode();
            try (InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream()) {
                if (in == null) {
                    throw new IOException("no answer (" + code + ")");
                }
                ByteArrayOutputStream all = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) > 0; ) {
                    all.write(buffer, 0, n);
                    if (all.size() > 8 * 1024 * 1024) {
                        throw new IOException("the answer is too large");
                    }
                }
                if (all.size() == 0) {
                    throw new IOException("empty answer (" + code + ")");
                }
                return new String(all.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }
}
