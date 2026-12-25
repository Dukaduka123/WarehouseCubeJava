package com.warehousecube.app;

/**
 * The single entry point between the interface and everything behind it.
 *
 * <p>A call names a method of the API contract and passes its parameters as a JSON object;
 * the answer is a JSON object that always has {@code "ok"}: true with the result's fields, or
 * false with {@code "error"} (a message for the user). A call never throws. Calls may block
 * (reading a file, building a report) and are made off the interface thread.
 */
public interface Backend {
    String call(String method, String paramsJson);
}
