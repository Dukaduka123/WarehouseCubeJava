package com.warehousecube.ui.wh;

import com.warehousecube.ui.lib.Js;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

/**
 * What the app WarehouseCube Scan does when it has measured a box, for the scripted checks of
 * the window: one request to the address of the loader's phone, sent from a thread of its own
 * because the window answers it on the interface thread the check runs on.
 */
public final class ScanSend {
    private ScanSend() {
    }

    /** The answer of the last request, as text; null while there is none. */
    public static volatile String answer;

    /** Send {@code body} as JSON to {@code url} with POST and keep the answer in {@link #answer}. */
    public static void post(String url, Map<String, Object> body) {
        answer = null;
        Thread t = new Thread(() -> {
            try {
                HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url))
                        .POST(HttpRequest.BodyPublishers.ofString(Js.stringify(body))).build(), HttpResponse.BodyHandlers.ofString());
                answer = r.statusCode() + " " + r.body();
            } catch (Exception e) {
                answer = "failed: " + e;
            }
        }, "scan-send");
        t.setDaemon(true);
        t.start();
    }
}
