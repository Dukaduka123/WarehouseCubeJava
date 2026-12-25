package com.warehousecube.ui.state;

import com.warehousecube.app.Backend;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * A backend that answers from a script and writes down every call: the method, the
 * parameters as sent, in the order they arrived.
 */
public final class FakeBackend implements Backend {
    public record Call(String method, String json, Map<String, Object> params) {
    }

    public final List<Call> calls = new ArrayList<>();
    private final Map<String, Function<Map<String, Object>, Object>> handlers = new HashMap<>();
    private final Map<String, ArrayDeque<Object>> queued = new HashMap<>();

    /** Answer every call of a method with what the function gives (a document, or raw text). */
    public FakeBackend on(String method, Function<Map<String, Object>, Object> handler) {
        handlers.put(method, handler);
        return this;
    }

    /** Answer the next call of a method with this, before the handler is asked. */
    public FakeBackend next(String method, Object answer) {
        queued.computeIfAbsent(method, k -> new ArrayDeque<>()).add(answer);
        return this;
    }

    @Override
    public String call(String method, String paramsJson) {
        Map<String, Object> params = Docs.map(Js.parse(paramsJson));
        calls.add(new Call(method, paramsJson, params));
        Object answer;
        ArrayDeque<Object> q = queued.get(method);
        if (q != null && !q.isEmpty()) {
            answer = q.poll();
        } else if (handlers.containsKey(method)) {
            answer = handlers.get(method).apply(params);
        } else {
            answer = Docs.of("ok", true);
        }
        if (answer instanceof RuntimeException e) {
            throw e;
        }
        return answer instanceof String s ? s : Js.stringify(answer);
    }

    /** The methods called so far, in order. */
    public List<String> methods() {
        List<String> out = new ArrayList<>();
        for (Call c : calls) {
            out.add(c.method());
        }
        return out;
    }

    /** The calls of one method, in order. */
    public List<Call> of(String method) {
        List<Call> out = new ArrayList<>();
        for (Call c : calls) {
            if (c.method().equals(method)) {
                out.add(c);
            }
        }
        return out;
    }

    public Call last(String method) {
        List<Call> list = of(method);
        return list.isEmpty() ? null : list.get(list.size() - 1);
    }

    public void forget() {
        calls.clear();
    }

    /** A successful answer with these fields. */
    public static Map<String, Object> ok(Object... kv) {
        Map<String, Object> m = Docs.of("ok", true);
        m.putAll(Docs.of(kv));
        return m;
    }

    /** A refusal with a message for the user. */
    public static Map<String, Object> refuse(String message) {
        return Docs.of("ok", false, "error", message);
    }
}
