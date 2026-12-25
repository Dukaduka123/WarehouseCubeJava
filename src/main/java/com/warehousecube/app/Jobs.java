package com.warehousecube.app;

import com.warehousecube.core.LoadPlan;
import com.warehousecube.core.Palletize;
import com.warehousecube.core.Planner;
import com.warehousecube.core.Values;
import com.warehousecube.core.Warehouse;
import com.warehousecube.util.Py;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Optimization jobs.
 *
 * <p>A job runs on a thread of its own, so the window stays responsive and a job can be
 * cancelled at once. The worker hands every improved, checked plan to the job as soon as it
 * has one; cancelling stops the worker and keeps what was received.
 */
public final class Jobs {

    /** Receives what a running job reports: {@code progress}, {@code truck_done}. */
    @FunctionalInterface
    public interface Emit {
        void accept(String kind, Map<String, Object> payload);
    }

    private final Object guard = new Object();
    private Map<String, Job> jobs = new LinkedHashMap<>();

    // ------------------------------------------------------------------ preparing a request

    /** Validate a job request and bring it into the shape the worker uses. Throws PlanError. */
    public static Map<String, Object> prepare(Map<String, Object> request) {
        Object kind = request.get("kind");
        if ("load_plan".equals(kind) || "consolidate".equals(kind)) {
            Map<String, Object> project = Warehouse.prepare(Args.project(request.get("project")));
            if ("load_plan".equals(kind)) {
                LoadPlan.activeTruck(project);      // fail now, with a message, rather than in the worker
            }
            Map<String, Object> job = new LinkedHashMap<>();
            job.put("kind", kind);
            job.put("project", project);
            job.put("request", Py.truthy(request.get("request")) ? request.get("request") : new LinkedHashMap<String, Object>());
            job.put("keep", null);
            job.put("lines", new ArrayList<>());
            job.put("settings", Args.required(project, "settings"));
            job.put("trucks", new ArrayList<>());
            return job;
        }
        Map<String, Object> settings = Planner.normalizeSettings(Args.record(request.get("settings"), "items"));
        List<Map<String, Object>> trucks = new ArrayList<>();
        for (Object t : Args.each(request.get("trucks"))) {
            trucks.add(Planner.normalizeTruck(Args.record(t, "items")));
        }
        if (trucks.isEmpty()) {
            throw new Planner.PlanError("Add a truck before optimizing.");
        }
        for (Map<String, Object> t : trucks) {
            List<Map<String, Object>> problems = Planner.truckProblems(t);
            if (!problems.isEmpty()) {
                throw new Planner.PlanError((Py.truthy(t.get("name")) ? Py.str(t.get("name")) : "The truck") + ": "
                        + problems.get(0).get("message"));
            }
        }
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Object line : Args.each(request.get("lines"))) {
            lines.add(Planner.normalizeLine(Args.record(line, "items")));
        }
        java.util.Set<Object> ids = new java.util.HashSet<>();
        for (Map<String, Object> line : lines) {
            ids.add(line.get("id"));
        }
        if (ids.size() != lines.size()) {
            throw new Planner.PlanError("Two freight records have the same identifier. Import the freight again.");
        }
        List<Object> quantities = new ArrayList<>();
        for (Map<String, Object> line : lines) {
            if (Planner.plannable(line) && Values.gt(line.get("quantity"), 0L)) {
                quantities.add(line.get("quantity"));
            }
        }
        Number units = Values.sum(quantities);
        if (!Py.truthy(units)) {
            throw new Planner.PlanError("There is no freight that can be planned. Import freight, or correct the records "
                    + "that are marked as invalid.");
        }
        if (Values.gt(units, Planner.MAX_UNITS)) {
            throw new Planner.PlanError("This freight list has " + grouped(units) + " units. One optimization handles up to "
                    + Py.grouped(Planner.MAX_UNITS) + ".");
        }
        Map<String, Object> keep = null;
        Object rawKeepValue = request.get("keep");
        if (Py.truthy(rawKeepValue)) {
            Map<String, Object> rawKeep = Args.mustBeRecord(rawKeepValue, "get");
            Map<String, Object> plan = Args.recordOrEmpty(rawKeep.get("plan"), "get");
            List<Number> steps = new ArrayList<>();
            for (Object s : Args.each(rawKeep.get("steps"))) {
                steps.add(Values.toInt(s));
            }
            List<Map<String, Object>> keepLines = new ArrayList<>();
            for (Object line : Args.each(plan.get("lines"))) {
                keepLines.add(Planner.normalizeLine(Args.record(line, "items")));
            }
            List<Map<String, Object>> placements = new ArrayList<>();
            for (Object p : Args.each(plan.get("placements"))) {
                placements.add(Args.mustBeRecord(p, "get"));
            }
            List<Map<String, Object>> sorted = new ArrayList<>(placements);
            sorted.sort((a, b) -> compareSteps(a.containsKey("step") ? a.get("step") : 0L,
                    b.containsKey("step") ? b.get("step") : 0L));
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Map<String, Object> p : sorted) {
                if (among(steps, p.get("step"))) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("line", Values.toInt(Args.required(p, "line")));
                    row.put("unit", Values.toInt(Args.required(p, "unit")));
                    row.put("locked", true);
                    for (String k : new String[] {"x", "y", "z", "l", "w", "h"}) {
                        row.put(k, Values.toFloat(Args.required(p, k)));
                    }
                    rows.add(row);
                }
            }
            // what stays must stand by itself: a locked unit cannot rest on freight that will be moved
            for (Map<String, Object> p : placements) {
                if (among(steps, p.get("step"))) {
                    for (Object below : Args.each(p.get("on"))) {
                        if (!among(steps, below)) {
                            throw new Planner.PlanError("A locked unit stands on freight that is not locked. Lock the freight it "
                                    + "stands on as well, then re-optimize.");
                        }
                    }
                }
            }
            Map<String, Object> truck = Planner.normalizeTruck(Args.recordOrEmpty(plan.get("truck"), "items"));
            boolean allPlannable = true;
            for (Map<String, Object> line : keepLines) {
                allPlannable &= Planner.plannable(line);
            }
            if (!Planner.truckProblems(truck).isEmpty() || keepLines.isEmpty() || !allPlannable) {
                throw new Planner.PlanError("That plan cannot be re-optimized. Optimize the load again.");
            }
            Map<String, Object> merged = new LinkedHashMap<>(Args.recordOrEmpty(plan.get("settings"), "keys"));
            merged.put("mode", settings.get("mode"));
            merged.put("time_limit_s", settings.get("time_limit_s"));
            keep = new LinkedHashMap<>();
            keep.put("truck", truck);
            keep.put("lines", keepLines);
            keep.put("rows", rows);
            keep.put("load_number", Values.toInt(Py.truthy(plan.get("load_number")) ? plan.get("load_number") : 1L));
            keep.put("offsets", plan.get("unit_offsets"));
            keep.put("hash", Py.truthy(plan.get("input_hash")) ? Py.str(plan.get("input_hash")) : "");
            keep.put("settings", Planner.normalizeSettings(merged));
        }
        if ("single".equals(settings.get("planning")) && keep == null) {
            trucks = new ArrayList<>(trucks.subList(0, 1));
        }
        Map<String, Object> job = new LinkedHashMap<>();
        job.put("settings", settings);
        job.put("trucks", trucks);
        job.put("lines", lines);
        job.put("keep", keep);
        job.put("hash", Planner.inputHash(trucks, lines, settings));
        return job;
    }

    private static String grouped(Number n) {
        return n instanceof Double d ? Py.repr(d) : n instanceof BigInteger b ? String.format(java.util.Locale.ROOT, "%,d", b)
                : Py.grouped(n.longValue());
    }

    /** The order of two step numbers of any numeric kind; values that have no order cannot be sorted. */
    private static int compareSteps(Object a, Object b) {
        if (!(Values.isNumeric(a) || a instanceof Boolean) || !(Values.isNumeric(b) || b instanceof Boolean)) {
            if (a instanceof String x && b instanceof String y) {
                return com.warehousecube.util.Json.compareCodePoints(x, y);
            }
            throw new Args.BadRequest("'<' not supported between instances of '" + Args.kind(b) + "' and '" + Args.kind(a) + "'");
        }
        return Values.lt(a, b) ? -1 : Values.lt(b, a) ? 1 : 0;
    }

    /** Is a step number one of the given whole numbers (3.0 is 3; text and nothing are not). */
    private static boolean among(List<Number> steps, Object step) {
        if (step instanceof List<?> || step instanceof Map<?, ?>) {
            throw new Args.BadRequest("unhashable type: '" + Args.kind(step) + "'");
        }
        if (!(step instanceof Number || step instanceof Boolean)) {
            return false;
        }
        for (Number s : steps) {
            if (Values.eq(s, step)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------------ the work

    /** Do the work of a prepared job. {@code emit} receives progress; returns the result. */
    public static Map<String, Object> run(Map<String, Object> job, Emit emit) {
        Planner.Progress stageOnly = ev -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("stage", Args.required(ev, "stage"));
            out.put("fraction", Args.required(ev, "fraction"));
            emit.accept("progress", out);
        };
        if ("load_plan".equals(job.get("kind"))) {
            Map<String, Object> project = Py.map(job.get("project"));
            Map<String, Object> record = LoadPlan.makePlan(project, stageOnly);
            Py.map(project.get("load")).put("pending", record);
            Map<String, Object> part = new LinkedHashMap<>();
            part.put("pallets", project.get("pallets"));
            part.put("load", project.get("load"));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("kind", "load_plan");
            result.put("project", part);
            result.put("plans", new ArrayList<>());
            result.put("remaining", null);
            result.put("cancelled", false);
            result.put("message", record.get("statement"));
            return result;
        }
        if ("consolidate".equals(job.get("kind"))) {
            Map<String, Object> project = Py.map(job.get("project"));
            Palletize.TrailerFit fit = Py.truthy(project.get("trucks")) ? LoadPlan::trailerFit : null;
            Map<String, Object> plan = Palletize.consolidate(project, Py.map(job.get("request")), stageOnly, fit, LoadPlan::stackPairs);
            List<Object> consolidations = new ArrayList<>();
            for (Map<String, Object> c : Py.maps(project.get("consolidations"))) {
                if (!Py.eq(c.get("status"), "proposed")) {
                    consolidations.add(c);
                }
            }
            consolidations.add(plan);
            project.put("consolidations", consolidations);
            Map<String, Object> part = new LinkedHashMap<>();
            part.put("pallets", project.get("pallets"));
            part.put("consolidations", project.get("consolidations"));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("kind", "consolidate");
            result.put("project", part);
            result.put("plan_id", plan.get("id"));
            result.put("plans", new ArrayList<>());
            result.put("remaining", null);
            result.put("cancelled", false);
            result.put("message", plan.get("statement"));
            return result;
        }
        Map<String, Object> settings = Py.map(job.get("settings"));
        List<Map<String, Object>> lines = Py.maps(job.get("lines"));
        List<Map<String, Object>> jobTrucks = Py.maps(job.get("trucks"));

        if (Py.truthy(job.get("keep"))) {
            Map<String, Object> k = Py.map(job.get("keep"));
            Map<String, Object> keptTruck = Py.map(k.get("truck"));
            Map<String, Object> plan = Planner.planTruck(keptTruck, Py.maps(k.get("lines")), Py.map(k.get("settings")),
                    ev -> {
                        Map<String, Object> out = new LinkedHashMap<>(ev);
                        out.put("truck", 1L);
                        out.put("trucks", 1L);
                        emit.accept("progress", out);
                    },
                    ((Number) k.get("load_number")).longValue(),
                    k.get("offsets") instanceof List<?> ? Py.list(k.get("offsets")) : null,
                    (String) k.get("hash"), "", Py.maps(k.get("rows")), 20240601);
            plan.put("truck_id", keptTruck.get("id"));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("plans", new ArrayList<>(List.of(plan)));
            result.put("remaining", null);
            result.put("cancelled", false);
            result.put("message", "The freight that was not locked was planned again around the locked units.");
            return result;
        }

        Map<String, Object> remaining = new LinkedHashMap<>();
        Map<String, Object> used = new LinkedHashMap<>();
        for (Map<String, Object> line : lines) {
            String id = (String) line.get("id");
            remaining.put(id, Planner.plannable(line) && Values.gt(line.get("quantity"), 0L) ? line.get("quantity") : 0L);
        }
        for (Map<String, Object> line : lines) {
            used.put((String) line.get("id"), 0L);
        }
        Map<String, String> lastReason = new LinkedHashMap<>();
        List<Map<String, Object>> queue = new ArrayList<>(jobTrucks);
        boolean multi = "multi".equals(settings.get("planning"));
        Map<String, Object> auto = null;
        if (multi && Py.truthy(settings.get("auto_allocate"))) {
            for (Map<String, Object> t : jobTrucks) {
                if (Py.eq(t.get("id"), settings.get("auto_truck_id"))) {
                    auto = t;
                    break;
                }
            }
            if (auto == null) {
                auto = jobTrucks.get(jobTrucks.size() - 1);
            }
        }
        List<Map<String, Object>> plans = new ArrayList<>();
        long autoCount = 0;
        long n = 0;
        while (any(remaining)) {
            Map<String, Object> truck;
            if (!queue.isEmpty()) {
                truck = queue.remove(0);
            } else if (auto != null && Values.lt((long) plans.size(), settings.get("max_trucks"))) {
                autoCount += 1;
                truck = new LinkedHashMap<>(auto);
                truck.put("id", Py.str(auto.get("id")) + "-auto" + autoCount);
                truck.put("name", (Py.truthy(auto.get("name")) ? Py.str(auto.get("name")) : "Truck") + " (added " + autoCount + ")");
            } else {
                break;
            }
            n += 1;
            List<Map<String, Object>> offered = new ArrayList<>();
            for (Map<String, Object> line : lines) {
                Object left = remaining.get((String) line.get("id"));
                if (Values.gt(left, 0L)) {
                    Map<String, Object> copy = new LinkedHashMap<>(line);
                    copy.put("quantity", left);
                    offered.add(copy);
                }
            }
            List<Object> offsets = new ArrayList<>();
            for (Map<String, Object> line : offered) {
                offsets.add(used.get((String) line.get("id")));
            }
            long expected = Math.max(n, jobTrucks.size());
            if (auto != null) {
                List<Object> volumes = new ArrayList<>();
                for (Map<String, Object> l : offered) {
                    volumes.add(Values.dbl(l.get("length_cm")) * Values.dbl(l.get("width_cm")) * Values.dbl(l.get("height_cm"))
                            * Values.dbl(l.get("quantity")));
                }
                double volume = Values.sum(volumes).doubleValue() / 1e6;
                double space = Planner.effectiveTruck(auto).usableVolume() / 1e6;
                long other = space != 0.0 ? n - 1 + ceil(volume / (0.8 * space)) : n;
                expected = Math.max(expected, other);
            }
            String label = "Truck " + n + (auto == null ? " of " + expected : "") + ": ";
            final long number = n;
            final long of = expected;
            Planner.Progress progress = ev -> {
                Map<String, Object> out = new LinkedHashMap<>(ev);
                out.put("truck", number);
                out.put("trucks", of);
                out.put("fraction", (number - 1 + Values.dbl(ev.get("fraction"))) / Math.max(of, number));
                emit.accept("progress", out);
            };
            Map<String, Object> plan = Planner.planTruck(truck, offered, settings, progress, n, offsets, (String) job.get("hash"),
                    label, null, 20240601);
            Map<String, Long> loaded = new LinkedHashMap<>();
            for (Map<String, Object> p : Py.maps(plan.get("placements"))) {
                String lid = (String) offered.get(((Number) p.get("line")).intValue()).get("id");
                loaded.merge(lid, 1L, Long::sum);
            }
            for (Map<String, Object> u : Py.maps(plan.get("unplaced"))) {
                lastReason.put((String) offered.get(((Number) u.get("line")).intValue()).get("id"), (String) u.get("reason"));
            }
            boolean placed = !Py.list(plan.get("placements")).isEmpty();
            if (!placed && auto != null && queue.isEmpty()) {
                break;                      // another truck like this one would take nothing either
            }
            if (placed || !multi) {
                plans.add(plan);
                Map<String, Object> done = new LinkedHashMap<>();
                done.put("plan", plan);
                emit.accept("truck_done", done);
            }
            for (Map.Entry<String, Long> e : loaded.entrySet()) {
                remaining.put(e.getKey(), Values.sub(remaining.get(e.getKey()), e.getValue()));
                used.put(e.getKey(), Values.add(used.get(e.getKey()), e.getValue()));
            }
            if (!multi) {
                break;
            }
        }
        boolean hitLimit = auto != null && any(remaining) && Values.ge((long) plans.size(), settings.get("max_trucks"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("plans", plans);
        result.put("remaining", remainingRows(lines, plans, lastReason, hitLimit));
        result.put("cancelled", false);
        result.put("message", finishMessage(lines, plans, multi));
        return result;
    }

    private static boolean any(Map<String, Object> remaining) {
        for (Object v : remaining.values()) {
            if (Py.truthy(v)) {
                return true;
            }
        }
        return false;
    }

    /** The smallest whole number that is not below {@code x}. */
    private static long ceil(double x) {
        if (Double.isNaN(x)) {
            throw new NumberFormatException("cannot convert float NaN to integer");
        }
        if (Double.isInfinite(x)) {
            throw new ArithmeticException("cannot convert float infinity to integer");
        }
        return (long) Math.ceil(x);
    }

    /** What is on no truck, per freight record: every unit is either on a plan or listed here. */
    public static List<Map<String, Object>> remainingRows(List<Map<String, Object>> lines, List<Map<String, Object>> plans,
                                                          Map<String, String> reasonsGiven, boolean hitLimit) {
        Map<String, Long> loaded = new LinkedHashMap<>();
        Map<String, String> reasons = new LinkedHashMap<>();
        if (reasonsGiven != null) {
            reasons.putAll(reasonsGiven);
        }
        for (Map<String, Object> plan : plans) {
            List<Map<String, Object>> planLines = Py.maps(plan.get("lines"));
            for (Map<String, Object> p : Py.maps(plan.get("placements"))) {
                String lid = (String) planLines.get(((Number) p.get("line")).intValue()).get("id");
                loaded.merge(lid, 1L, Long::sum);
            }
            for (Map<String, Object> u : Py.maps(plan.get("unplaced"))) {
                reasons.putIfAbsent((String) planLines.get(((Number) u.get("line")).intValue()).get("id"), (String) u.get("reason"));
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> line : lines) {
            Object quantity = line.get("quantity");
            if (!Planner.plannable(line)) {
                Object q = Values.isWholeType(quantity) && Values.gt(quantity, 0L) ? quantity : 0L;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("line_id", line.get("id"));
                row.put("count", q);
                row.put("reason", "missing_info");
                out.add(row);
                continue;
            }
            Number left = Values.sub(quantity, loaded.getOrDefault((String) line.get("id"), 0L));
            if (Values.gt(left, 0L)) {
                String reason = reasons.get((String) line.get("id"));
                if (reason == null || reason.isEmpty()) {
                    reason = plans.isEmpty() ? "not_planned" : "no_truck";
                }
                if (hitLimit && "space".equals(reason)) {
                    reason = "no_truck";
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("line_id", line.get("id"));
                row.put("count", left);
                row.put("reason", reason);
                out.add(row);
            }
        }
        for (Map<String, Object> row : out) {
            String reason = (String) row.get("reason");
            row.put("reason_text", Planner.UNPLACED_REASONS.getOrDefault(reason, reason));
        }
        return out;
    }

    public static String finishMessage(List<Map<String, Object>> lines, List<Map<String, Object>> plans, boolean multi) {
        List<Object> quantities = new ArrayList<>();
        for (Map<String, Object> line : lines) {
            if (Planner.plannable(line)) {
                quantities.add(line.get("quantity"));
            }
        }
        Number total = Values.sum(quantities);
        long loaded = 0;
        for (Map<String, Object> p : plans) {
            loaded += Py.list(p.get("placements")).size();
        }
        if (!multi) {
            return Py.grouped(loaded) + " of " + grouped(total) + " units are on the truck.";
        }
        return Py.grouped(loaded) + " of " + grouped(total) + " units are on " + plans.size() + " truck load"
                + (plans.size() != 1 ? "s" : "") + ". "
                + "The number of loads is not the number of vehicles needed: one vehicle can make several trips.";
    }

    // ------------------------------------------------------------------------- one job

    /** One running or finished job. */
    public static final class Job {
        public final String id = "job-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        private final Map<String, Object> job;
        private String state = "running";
        private String stage = "Starting";
        private Object fraction = 0.0;
        private final double started = System.nanoTime() / 1e9;
        private Double ended;
        private String error;
        private String trace;
        private Map<String, Object> result;
        /** Trucks that are finished. */
        private final List<Map<String, Object>> donePlans = new ArrayList<>();
        /** Best checked plan of the truck being planned. */
        private Map<String, Object> current;
        private final Object lock = new Object();
        private final Py.Stoppable worker;

        Job(Map<String, Object> job) {
            this.job = job;
            worker = new Py.Stoppable(this::work, "optimization-" + id);
            worker.setDaemon(true);
            worker.start();
        }

        private static double clock() {
            return System.nanoTime() / 1e9;
        }

        /** The worker: does the job and hands over what comes out of it. */
        private void work() {
            try {
                Map<String, Object> done = run(job, this::receive);
                synchronized (lock) {
                    if (!"running".equals(state)) {
                        return;
                    }
                    result = done;
                    state = "done";
                    fraction = 1.0;
                    ended = clock();
                }
            } catch (Py.Stopped e) {
                // cancelled: what was received so far has been kept
            } catch (Planner.PlanError e) {
                fail(e.getMessage(), null);
            } catch (Exception e) {                 // a fault in the engine or here: say so, do not hang
                StringWriter text = new StringWriter();
                e.printStackTrace(new PrintWriter(text));
                fail("The optimization stopped because of an internal error: " + (e.getMessage() == null ? e.toString() : e.getMessage()),
                        text.toString());
            } catch (Throwable e) {                 // out of memory, a search nested too deep: the worker is gone
                StringWriter text = new StringWriter();
                e.printStackTrace(new PrintWriter(text));
                fail("The optimization process stopped unexpectedly.", text.toString());
            }
        }

        private void fail(String message, String stack) {
            synchronized (lock) {
                if (!"running".equals(state)) {
                    return;
                }
                state = "error";
                error = message;
                trace = stack;
                ended = clock();
            }
        }

        /** What the worker reports while it runs. A job that is no longer running takes nothing and ends its worker. */
        private void receive(String kind, Map<String, Object> payload) {
            synchronized (lock) {
                if (!"running".equals(state)) {
                    throw new Py.Stopped();
                }
                if ("progress".equals(kind)) {
                    stage = (String) payload.get("stage");
                    fraction = payload.get("fraction");
                    if (Py.truthy(payload.get("plan"))) {
                        current = Py.map(payload.get("plan"));
                    }
                } else if ("truck_done".equals(kind)) {
                    donePlans.add(Py.map(payload.get("plan")));
                    current = null;
                }
            }
        }

        public void cancel() {
            synchronized (lock) {
                if (!"running".equals(state)) {
                    return;
                }
                state = "cancelled";
                ended = clock();
                List<Map<String, Object>> plans = new ArrayList<>(donePlans);
                if (current != null) {
                    plans.add(current);
                }
                Object keep = job.get("keep");
                Map<String, Object> r = new LinkedHashMap<>();
                if (Py.truthy(job.get("kind"))) {
                    r.put("kind", job.get("kind"));
                    r.put("plans", new ArrayList<>());
                    r.put("remaining", null);
                    r.put("cancelled", true);
                    r.put("message", "Cancelled. Nothing was changed.");
                } else {
                    r.put("plans", plans);
                    r.put("remaining", Py.truthy(keep) ? null : remainingRows(Py.maps(job.get("lines")), plans, null, false));
                    r.put("cancelled", true);
                    r.put("message", "Optimization cancelled. " + (!plans.isEmpty() ? "The best checked plan found so far was kept."
                            : "No plan had been found yet."));
                }
                result = r;
            }
            kill();
        }

        /** Stop the worker: it ends where it next reports or looks at the clock. */
        public void kill() {
            worker.stopWork();
        }

        /** Is the worker still at it (it may run on for a moment after a cancellation). */
        public boolean working() {
            return worker.isAlive();
        }

        /** The stack of the fault that ended the job, when there was one. */
        public String trace() {
            synchronized (lock) {
                return trace;
            }
        }

        public Map<String, Object> status() {
            synchronized (lock) {
                Map<String, Object> best = null;
                Map<String, Object> shown = Py.truthy(current) ? current : donePlans.isEmpty() ? null : donePlans.get(donePlans.size() - 1);
                if (Py.truthy(shown)) {
                    Map<String, Object> s = Py.map(shown.get("summary"));
                    best = new LinkedHashMap<>();
                    best.put("truck", shown.get("load_number"));
                    best.put("cube_utilization", s.get("cube_utilization"));
                    best.put("loaded_units", s.get("loaded_units"));
                    best.put("total_units", s.get("total_units"));
                }
                boolean running = "running".equals(state);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("ok", true);
                out.put("job_id", id);
                out.put("state", state);
                out.put("progress", Values.round(running ? fraction : (Object) 1.0, 4));
                out.put("stage", running ? stage : state.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + state.substring(1));
                out.put("elapsed_s", Py.round((ended != null && ended != 0.0 ? ended : clock()) - started, 2));
                out.put("best", best);
                out.put("error", error);
                out.put("result", "done".equals(state) || "cancelled".equals(state) ? result : null);
                return out;
            }
        }
    }

    // ------------------------------------------------------------------------ all jobs

    public Job start(Map<String, Object> request) {
        Map<String, Object> prepared = prepare(request);
        synchronized (guard) {
            Job job = new Job(prepared);
            // one optimization at a time: a new one replaces what is still running
            for (Job other : jobs.values()) {
                other.cancel();
            }
            List<Map.Entry<String, Job>> entries = new ArrayList<>(jobs.entrySet());
            Map<String, Job> kept = new LinkedHashMap<>();
            for (Map.Entry<String, Job> e : entries.subList(Math.max(0, entries.size() - 3), entries.size())) {
                kept.put(e.getKey(), e.getValue());
            }
            kept.put(job.id, job);
            jobs = kept;
            return job;
        }
    }

    public Job get(String jobId) {
        synchronized (guard) {
            Job job = jobs.get(jobId);
            if (job == null) {
                throw new Planner.PlanError("That optimization is no longer available.");
            }
            return job;
        }
    }

    public void shutdown() {
        synchronized (guard) {
            for (Job job : jobs.values()) {
                job.kill();
            }
        }
    }
}
