package com.warehousecube.ui.dev;

import com.warehousecube.app.Backend;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * A backend for development: every call is sent to a development server on this computer
 * ({@code POST http://127.0.0.1:<port>/api/call/<method>} with the parameters as the JSON
 * body). The interface can be run and looked at before the application's own backend exists.
 */
public final class HttpBackend implements Backend {
    private final String base;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** @param base the server's address without a slash at the end ("http://127.0.0.1:8791") */
    public HttpBackend(String base) {
        this.base = base;
    }

    public String base() {
        return base;
    }

    @Override
    public String call(String method, String paramsJson) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/api/call/" + method))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(paramsJson == null || paramsJson.isEmpty() ? "{}" : paramsJson, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> answer = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (answer.statusCode() != 200) {
                return refusal("The development server answered " + answer.statusCode() + " to " + method);
            }
            return answer.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return refusal("The call was interrupted");
        } catch (Exception e) {
            return refusal("The development server at " + base + " cannot be reached (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static String refusal(String message) {
        StringBuilder sb = new StringBuilder("{\"ok\":false,\"error\":\"");
        for (char c : message.toCharArray()) {
            if (c == '"' || c == '\\') {
                sb.append('\\').append(c);
            } else if (c < 0x20) {
                sb.append(' ');
            } else {
                sb.append(c);
            }
        }
        return sb.append("\"}").toString();
    }
}
