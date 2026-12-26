package com.warehousecube.core;

import com.warehousecube.app.Jobs;
import com.warehousecube.engine.Pallets;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Answers consolidation requests with the clock taken out: the clock the consolidation reads stands
 * at zero, so the search for whole pallets to empty never meets its 20 second deadline, and every
 * arrangement search gets a thousand times its time. On loads where that deadline is met (80 pallets
 * and more) the result otherwise depends on the speed of the computer and cannot be held against
 * another program's. {@code parity/compare_unhurried.py} writes the requests and compares the answers.
 *
 * <pre>
 * ConsolidationUnhurried requests.json answers.json
 * </pre>
 */
public final class ConsolidationUnhurried {
    private ConsolidationUnhurried() {
    }

    public static void main(String[] args) throws Exception {
        List<Object> requests = Py.list(Json.loads(Files.readString(Path.of(args[0]), StandardCharsets.UTF_8)));
        Palletize.perf = () -> 0.0;
        Palletize.builder = (p, items, mixed, options, timeLimit) -> Pallets.build(p, items, mixed, options, timeLimit * 1000.0);
        List<Object> answers = new ArrayList<>();
        for (Object request : requests) {
            Map<String, Object> answer = new LinkedHashMap<>();
            try {
                Map<String, Object> job = Jobs.prepare(Py.map(Py.deepCopy(request)));
                answer.put("result", Jobs.run(job, (kind, payload) -> { }));
            } catch (RuntimeException e) {
                answer.put("refused", e.getMessage());
                answer.put("type", e.getClass().getSimpleName());
            }
            answers.add(answer);
            System.out.println(Py.map(Py.map(request).get("request")).get("strategy") + " "
                    + (answer.get("result") == null ? answer.get("refused") : Py.map(answer.get("result")).get("message")));
        }
        Files.writeString(Path.of(args[1]), Json.dumps(answers), StandardCharsets.UTF_8);
        System.exit(0);
    }
}
