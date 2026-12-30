package com.warehousecube.ui.wh;

import com.warehousecube.app.PhoneServer;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.state.Api;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Promise;
import com.warehousecube.ui.state.Store;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * The window's side of the loader's phone: it switches the {@link PhoneServer} on and off, keeps
 * the document the phone shows in line with the project in the window, and carries out what a
 * loader asks for as if it had been asked for in Loading Mode: through {@link Store#whActTold},
 * so in the same queue, with the same action and into the same state.
 *
 * <p>It also holds the one thing the window can wait for from the app WarehouseCube Scan: a
 * {@link ScanRequest}, opened and closed by {@link ScanPanel}, shown to the phone as the member
 * {@code scan} of the document and answered by the action "scan".
 *
 * <p>One per store, and it outlives the screens. Everything except {@link #state()},
 * {@link #version()} and {@link #act} is used on the interface thread; those three are called
 * from the server's threads.
 */
public final class PhoneLink implements PhoneServer.Desk {
    private static final Map<Store, PhoneLink> LINKS = new WeakHashMap<>();

    /** How long a request of a phone waits for the window to carry it out. */
    static final long WAIT_SECONDS = 60;
    /** The longest note a loader can send with a problem. */
    static final int MAX_NOTE = 300;

    /** The link of a store; made when first asked for. Interface thread. */
    public static PhoneLink of(Store store) {
        synchronized (LINKS) {
            return LINKS.computeIfAbsent(store, PhoneLink::new);
        }
    }

    /** Switch every phone link off: the program is closing. */
    public static void closeAll() {
        List<PhoneLink> all;
        synchronized (LINKS) {
            all = new ArrayList<>(LINKS.values());
        }
        for (PhoneLink link : all) {
            link.halt();
        }
    }

    private final Store store;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private PhoneServer server;
    private List<String> hosts = List.of();
    private String error;
    private Runnable unsubscribe;

    // ---- the document, as the server's threads read it
    private volatile String json;
    private volatile String version;
    private Object[] builtFor = {};

    // ---- the airbags of the approved plan: asked once for a plan and a pair of widths
    private String airbagKey;
    private Map<String, Object> airbags;
    private Promise<Void> airbagAsk;

    // ---- what the window waits for from WarehouseCube Scan
    private ScanRequest scan;
    private int scanCount;
    private boolean onForScan;
    private final List<Consumer<Scanned>> scanListeners = new CopyOnWriteArrayList<>();

    private PhoneLink(Store store) {
        this.store = store;
        store.onProjectReplaced(() -> {
            if (running()) {
                stop();
                store.toasts().info("The loader's phone was switched off", "Another project was opened. Switch it on again in Loading Mode.");
            }
            airbagKey = null;
            airbags = null;
            airbagAsk = null;
        });
    }

    // ------------------------------------------------------------------ on and off

    public boolean running() {
        return server != null && server.running();
    }

    /** Why it could not be switched on; null when nothing went wrong. */
    public String error() {
        return error;
    }

    /** The address to open on the phone; null while it is off. */
    public String url() {
        return running() && !hosts.isEmpty() ? server.url(hosts.get(0)) : null;
    }

    /** The same page on the other addresses of this computer, for when the first cannot be reached. */
    public List<String> otherUrls() {
        List<String> out = new ArrayList<>();
        for (int i = 1; running() && i < hosts.size(); i++) {
            out.add(server.url(hosts.get(i)));
        }
        return out;
    }

    /** The port it listens on; 0 while it is off. */
    public int port() {
        return running() ? server.port() : 0;
    }

    /** Be told when it was switched on or off. Returns what removes the listener. */
    public Runnable onChange(Runnable listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    private void changed() {
        for (Runnable l : listeners) {
            l.run();
        }
    }

    /** Switch it on: a free port, a new address that cannot be guessed. */
    public void start() {
        onForScan = false;                            // asked for by the user: it stays on until the user switches it off
        start(PhoneServer.addresses());
    }

    /**
     * Switch it on for a scan when it is off. It is then switched off again by {@link #stopAfterScan()};
     * when it was on already, it is left as it is. Returns whether it is running.
     */
    public boolean startForScan() {
        return startForScan(PhoneServer.addresses());
    }

    boolean startForScan(List<String> addresses) {
        if (!running()) {
            start(addresses);
            onForScan = running();
        }
        return running();
    }

    /** Was it switched on by {@link #startForScan()}, to be switched off when the scanning ends. */
    public boolean onForScan() {
        return onForScan && running();
    }

    /** Switch it off when it was switched on for a scan and nothing is waited for any more. */
    public void stopAfterScan() {
        if (onForScan && scan == null) {
            stop();
        }
    }

    /** {@code addresses}: the addresses of this computer to name, the likeliest first. */
    void start(List<String> addresses) {
        if (running()) {
            return;
        }
        error = null;
        if (addresses.isEmpty()) {
            error = "This computer has no address on a local network. Connect it to the network the phone uses (the same Wi-Fi) and try again.";
            changed();
            return;
        }
        try {
            builtFor = new Object[] {};
            rebuild();
            PhoneServer made = new PhoneServer(this);
            made.start();
            server = made;
            hosts = List.copyOf(addresses);
            unsubscribe = store.subscribe((now, before) -> rebuild());
        } catch (IOException | RuntimeException e) {
            server = null;
            error = "The page for the phone could not be switched on: " + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
        changed();
    }

    /** Switch it off: the port is closed and the address is gone for good. */
    public void stop() {
        if (halt()) {
            changed();
        }
    }

    private boolean halt() {
        PhoneServer was = server;
        server = null;
        hosts = List.of();
        scan = null;                                  // nothing is waited for from a phone that cannot reach this computer
        onForScan = false;
        if (unsubscribe != null) {
            unsubscribe.run();
            unsubscribe = null;
        }
        if (was == null) {
            return false;
        }
        was.stop();
        return true;
    }

    // ------------------------------------------------------------------ the document

    /** Bring the document in line with the window, when what it is made of is another one. */
    private void rebuild() {
        AppState s = store.get();
        Map<String, Object> project = s.project();
        Map<String, Object> review = Docs.map(s.wh(), "review");
        Map<String, Object> record = Docs.map(Docs.map(project, "load"), "plan");
        Map<String, Object> bags = record == null ? null : airbagsOf(record, Store.lengthUnit(s));
        Object[] of = {Docs.map(project, "load"), project.get("pallets"), project.get("units"), project.get("name"), review, bags, scan};
        if (json != null && Watch.same(of, builtFor)) {
            return;
        }
        builtFor = of;
        Map<String, Object> doc = PhoneState.of(project, review, bags, scan == null ? null : PhoneState.scan(scan.id(), scan.kind(), scan.title()));
        version = Docs.str(doc, "version");
        json = Js.stringify(doc);
    }

    /** The airbags of this plan when they are known; otherwise the backend is asked and the document made again when they arrive. */
    private Map<String, Object> airbagsOf(Map<String, Object> record, String lengthUnit) {
        double min = PlannerModel.airbagMinGap(lengthUnit);
        double max = PlannerModel.airbagMaxGap(lengthUnit);
        String key = Vals.str(record, "id") + "|" + Vals.str(record, "version") + "|" + min + "|" + max;
        if (key.equals(airbagKey)) {
            return airbags;
        }
        airbagKey = key;
        airbags = null;
        airbagAsk = store.api().call("wh_airbags", Docs.of("project", Docs.of("load", Docs.of("plan", record)),
                "which", "approved", "min_gap_cm", min, "max_gap_cm", max))
                .<Void>then(answer -> {
                    if (key.equals(airbagKey)) {
                        airbags = Docs.map(answer, "airbags");
                        if (running()) {
                            rebuild();
                        }
                    }
                    return null;
                })
                .rescue(e -> null);                   // no airbags on the phone then; the plan is shown all the same
        return null;
    }

    /** The document as it is now, with the airbags of the plan once the backend has said them. Interface thread. */
    public Promise<Map<String, Object>> document() {
        AppState s = store.get();
        Map<String, Object> record = Docs.map(Docs.map(s.project(), "load"), "plan");
        if (record != null) {
            airbagsOf(record, Store.lengthUnit(s));
        }
        Promise<Void> asked = record == null || airbagAsk == null ? Promise.resolved(store.loop(), null) : airbagAsk;
        return asked.then(x -> {
            AppState now = store.get();
            Map<String, Object> plan = Docs.map(Docs.map(now.project(), "load"), "plan");
            return PhoneState.of(now.project(), Docs.map(now.wh(), "review"), plan == null ? null : airbagsOf(plan, Store.lengthUnit(now)));
        });
    }

    /**
     * Save the page with the plan in it as one file for a phone that has no connection to this
     * computer. Settles with the path, or null when the user chose no place. Interface thread.
     */
    public Promise<String> saveOffline() {
        return document().thenAsync(doc -> store.api().call("phone_page", Docs.of("state", doc))).then(answer -> {
            String saved = Docs.str(answer, "saved");
            if (saved != null && !saved.isEmpty()) {
                store.toasts().success("Page saved for offline use", saved);
            }
            return saved;
        }).rescue(e -> {
            store.toasts().error("The page could not be saved", Api.errorText(e));
            return null;
        });
    }

    /** Save the measuring card as a page to print; the path it was saved to, null when cancelled. */
    public Promise<String> saveCard(String paper) {
        return store.api().call("measure_card", Docs.of("paper", paper)).then(answer -> {
            String saved = Docs.str(answer, "saved");
            if (saved != null && !saved.isEmpty()) {
                store.toasts().success("Measuring card saved", "Print it at 100 %, not fitted to the page: " + saved);
            }
            return saved;
        }).rescue(e -> {
            store.toasts().error("The measuring card could not be saved", Api.errorText(e));
            return null;
        });
    }

    // ------------------------------------------------------------------ WarehouseCube Scan (interface thread)

    /**
     * What the window waits for from WarehouseCube Scan.
     *
     * @param id     the request: a random text, another one for every request
     * @param kind   {@link PhoneState#SCAN_LINE}, {@link PhoneState#SCAN_NEW} or {@link PhoneState#SCAN_PALLET}
     * @param target the identifier of the freight line or the label of the pallet; empty for a new line
     * @param title  what is to be measured, in a few words for the phone
     */
    public record ScanRequest(String id, String kind, String target, String title) {
    }

    /**
     * A scan that arrived and was recorded.
     *
     * @param request  the request it answered
     * @param cm       length, width and height in centimetres, as recorded
     * @param quality  what the app said about the scan, in words; empty when it said nothing
     * @param message  what was filled, in a sentence: what the phone is told
     */
    public record Scanned(ScanRequest request, double[] cm, String quality, String message) {
    }

    /**
     * Wait for a scan: the size of a freight line ({@code target}: its identifier), a new freight
     * line for every scan, or the measured size of a pallet ({@code target}: its label). A
     * request that is open is replaced. Null while the phone link is off: there is nobody to ask.
     */
    public ScanRequest requestScan(String kind, String target, String title) {
        if (!running()) {
            return null;
        }
        byte[] random = new byte[9];
        new java.security.SecureRandom().nextBytes(random);
        scan = new ScanRequest(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(random), kind, target == null ? "" : target, title);
        scanCount = 0;
        rebuild();
        changed();
        return scan;
    }

    /** Stop waiting for the scan of this request. A request that is not the open one is left alone. */
    public void cancelScan(String id) {
        if (scan != null && scan.id().equals(id)) {
            scan = null;
            if (running()) {
                rebuild();
            }
            changed();
        }
    }

    /** The open request; null while the window waits for nothing. */
    public ScanRequest scan() {
        return scan;
    }

    /** Be told what arrived from WarehouseCube Scan, after it was recorded. Returns what removes the listener. */
    public Runnable onScan(Consumer<Scanned> listener) {
        scanListeners.add(listener);
        return () -> scanListeners.remove(listener);
    }

    /** Said to a scan the window does not wait for (any more). */
    static final String NOT_WAITING = "The computer is not waiting for this scan any more. Look at its screen.";

    /** What the app says about a scan, in words; empty for what it did not say. The words are information: no number comes from them. */
    static String qualityText(Object quality, Object spreadMm) {
        String words = "high".equals(quality) ? "scan quality: high" : "medium".equals(quality) ? "scan quality: medium"
                : "low".equals(quality) ? "scan quality: low" : "manual".equals(quality) ? "corners set by hand"
                : "adjusted".equals(quality) ? "corners adjusted by hand" : "";
        if (spreadMm instanceof Number n && Double.isFinite(n.doubleValue()) && n.doubleValue() >= 0 && n.doubleValue() < 10_000) {
            words += (words.isEmpty() ? "" : ", ") + "readings within " + Units.tidy(n.doubleValue(), 1) + " mm";
        }
        return words;
    }

    private static String sentence(String words) {
        return words.isEmpty() ? "" : " " + Character.toUpperCase(words.charAt(0)) + words.substring(1) + ".";
    }

    /** What a freight line is called on the phone and in the window: its SKU and its name, or its place in the list. */
    public static String lineTitle(List<Map<String, Object>> lines, Map<String, Object> line) {
        String sku = Js.trim(Docs.str(line, "sku", ""));
        String name = Js.trim(Docs.str(line, "name", ""));
        if (name.isEmpty()) {
            name = Js.trim(Docs.str(line, "description", ""));
        }
        if (name.equals(sku)) {
            name = "";                                // an import without names puts the SKU there: said once
        }
        if (name.length() > 60) {
            name = name.substring(0, 60) + "…";
        }
        if (!sku.isEmpty() || !name.isEmpty()) {
            return sku.isEmpty() ? name : name.isEmpty() ? sku : sku + " · " + name;
        }
        return "freight line " + (lines.indexOf(line) + 1);
    }

    /** A box measured with WarehouseCube Scan, for what the window waits for. Interface thread. */
    @SuppressWarnings("unchecked")
    private void scanned(Map<String, Object> request, CompletableFuture<Map<String, Object>> done) {
        ScanRequest open = scan;
        if (open == null || !(request.get("request") instanceof String id) || !open.id().equals(id)) {
            done.complete(refusal(NOT_WAITING));
            return;
        }
        Object size = sizeOf(request);
        if (size instanceof String why) {
            done.complete(refusal(why));
            return;
        }
        double[] cm = (double[]) size;
        String quality = qualityText(request.get("quality"), request.get("spread_mm"));
        AppState s = store.get();
        String dims = Units.formatDims(cm[0], cm[1], cm[2], Store.lengthUnit(s));
        String tail = quality.isEmpty() ? "." : " (" + quality + ").";
        switch (open.kind()) {
            case PhoneState.SCAN_LINE: {
                List<Map<String, Object>> lines = Docs.maps(s.project(), "lines");
                Map<String, Object> line = Docs.find(lines, l -> open.target().equals(Docs.str(l, "id")));
                if (line == null) {
                    done.complete(refusal("The freight line this scan was for is not in the freight list any more. Look at the computer's screen."));
                    return;
                }
                // exactly what typing into the three cells of the Freight table does
                store.updateLine(open.target(), Docs.of("length_cm", cm[0], "width_cm", cm[1], "height_cm", cm[2]));
                arrived(open, cm, quality, "Length, width and height of " + lineTitle(lines, line) + " are filled in: " + dims + tail, done);
                return;
            }
            case PhoneState.SCAN_NEW: {
                scanCount++;
                String name = scanCount == 1 ? "Scanned box" : "Scanned box " + scanCount;
                store.addLine(Project.newLine(Docs.of("name", name, "description",
                        "Measured with WarehouseCube Scan on " + java.time.LocalDate.now() + "." + sentence(quality),
                        "length_cm", cm[0], "width_cm", cm[1], "height_cm", cm[2])));
                arrived(open, cm, quality, name + " is added to the freight list: " + dims + ", weight not known" + tail, done);
                return;
            }
            case PhoneState.SCAN_PALLET: {
                if (s.whJob() != null) {
                    done.complete(refusal("The desktop program is calculating. Try again when it has finished."));
                    return;
                }
                String label = open.target();
                Map<String, Object> pallet = Docs.find(Docs.maps(s.project(), "pallets"), p -> label.equals(Vals.str(p, "label")));
                if (pallet == null) {
                    done.complete(refusal(label + " is not a pallet of the project any more. Look at the computer's screen."));
                    return;
                }
                // exactly what the measured fields of the Pallets screen send; a weight from the scale stays
                Map<String, Object> before = Docs.map(pallet, "measured");
                Map<String, Object> measured = Docs.of("length_cm", cm[0], "width_cm", cm[1], "height_cm", cm[2],
                        "gross_kg", before == null ? null : before.get("gross_kg"));
                store.whActTold(Docs.of("type", "pallet_update", "label", label, "patch", Docs.of("measured", measured))).thenRun(outcome -> {
                    if (!outcome.done()) {
                        String words = outcome.message() == null ? "" : outcome.message();
                        done.complete(refusal(words.isEmpty() ? "The desktop program did not record it." : words));
                        return;
                    }
                    AppState now = store.get();
                    boolean plan = Docs.map(Docs.map(now.project(), "load"), "plan") != null;
                    arrived(open, cm, quality, "The measured size of " + label + " is recorded: " + dims + tail
                            + (plan ? " " + reviewSentence(Docs.map(now.wh(), "review"), true) : ""), done);
                }).rescue(e -> {
                    done.complete(refusal(Api.errorText(e)));
                    return null;
                });
                return;
            }
            default:
                done.complete(refusal(NOT_WAITING));
        }
    }

    private void arrived(ScanRequest request, double[] cm, String quality, String message, CompletableFuture<Map<String, Object>> done) {
        done.complete(Docs.of("ok", true, "message", message));
        Scanned what = new Scanned(request, cm, quality, message);
        for (Consumer<Scanned> l : scanListeners) {
            l.accept(what);
        }
    }

    // ------------------------------------------------------------------ PhoneServer.Desk (server threads)

    @Override
    public String state() {
        String now = json;
        return now != null ? now : "{\"ok\":false,\"error\":\"The desktop program is not ready.\"}";
    }

    @Override
    public String version() {
        return version;
    }

    @Override
    public Map<String, Object> act(String what, Map<String, Object> request) {
        CompletableFuture<Map<String, Object>> done = new CompletableFuture<>();
        store.loop().post(() -> {
            try {
                perform(what, request, done);
            } catch (RuntimeException e) {
                done.complete(refusal("The desktop program could not carry it out."));
            }
        });
        try {
            return done.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            return refusal("The desktop program did not answer in time. Look at the step list before you tap again: it shows what is recorded.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return refusal("The page for the phone was switched off.");
        } catch (ExecutionException e) {
            return refusal("The desktop program could not carry it out.");
        }
    }

    private static Map<String, Object> refusal(String why) {
        return Docs.of("ok", false, "error", why);
    }

    /** The pallet action a request of the phone stands for; a text instead when it is refused here. Interface thread. */
    Object actionOf(String what, Map<String, Object> request) {
        if (store.get().whJob() != null && "measure".equals(what)) {
            return "The desktop program is calculating. Try again when it has finished.";
        }
        String label = request.get("label") instanceof String text ? Js.trim(text) : "";
        if (label.isEmpty() || label.length() > 200) {
            return "The request names no pallet.";
        }
        AppState s = store.get();
        Map<String, Object> record = Docs.map(Docs.map(s.project(), "load"), "plan");
        if (record == null) {
            return PhoneState.NO_PLAN;
        }
        List<Map<String, Object>> pallets = Docs.maps(s.project(), "pallets");
        switch (what) {
            case "confirm":
                // exactly what the button and the scan field of Loading Mode send; the backend decides
                return Docs.of("type", "confirm_load", "label", label);
            case "undo": {
                Map<String, Object> last = LoadingModel.lastLoaded(pallets);
                if (last == null || !label.equals(Vals.str(last, "label"))) {
                    return label + " is not the pallet that was loaded last. Look at the plan again.";
                }
                return Docs.of("type", "pallet_unload", "label", label);
            }
            case "problem": {
                LoadingModel.Sequence seq = LoadingModel.sequence(record, pallets);
                Map<String, Object> unit = Docs.find(seq.steps(), u -> label.equals(Vals.str(u, "label")));
                if (unit == null || !seq.mayGoElsewhere(unit)) {
                    return "A problem can be reported for a packed pallet of the plan that is not loaded. " + label + " is not one.";
                }
                String note = request.get("note") instanceof String text ? Js.trim(text) : "";
                if (note.length() > MAX_NOTE) {
                    note = note.substring(0, MAX_NOTE);
                }
                return Docs.of("type", "pallet_exception", "label", label, "reason", "hold",
                        "note", "Reported from the loader's phone" + (note.isEmpty() ? "" : ": " + note));
            }
            case "measure": {
                LoadingModel.Sequence seq = LoadingModel.sequence(record, pallets);
                Map<String, Object> unit = Docs.find(seq.steps(), u -> label.equals(Vals.str(u, "label")));
                if (unit == null) {
                    return label + " is not a move of the plan.";
                }
                Map<String, Object> top = seq.topOf(unit);
                String no = PhoneState.measureRefusal(label, Labels.showKind(unit, seq.kinds().get(label)), top == null ? null : Vals.str(top, "label"));
                Map<String, Object> pallet = Docs.find(pallets, p -> label.equals(Vals.str(p, "label")));
                if (no != null || pallet == null) {
                    return no != null ? no : label + " is not a pallet of the project.";
                }
                Object size = sizeOf(request);
                if (size instanceof String why) {
                    return why;
                }
                double[] cm = (double[]) size;
                Object weight = weightOf(request.get("gross_kg"));
                if (weight instanceof String why) {
                    return why;
                }
                // what was measured before stays where the phone sends nothing: a weight from the scale, say
                Map<String, Object> before = Docs.map(pallet, "measured");
                Map<String, Object> measured = Docs.of("length_cm", cm[0], "width_cm", cm[1], "height_cm", cm[2],
                        "gross_kg", weight != null ? weight : before == null ? null : before.get("gross_kg"));
                // exactly what the measured fields of the Pallets screen send
                return Docs.of("type", "pallet_update", "label", label, "patch", Docs.of("measured", measured));
            }
            default:
                return "That cannot be done from the phone.";
        }
    }

    /** The smallest and the largest side a measurement from the phone may have, in centimetres. */
    static final double MIN_SIDE_CM = 1;
    static final double MAX_SIDE_CM = 400;
    static final double MAX_KG = 5000;

    /** Length, width and height of a request in centimetres; a text when they are not three sensible sizes. */
    static Object sizeOf(Map<String, Object> request) {
        double[] cm = new double[3];
        String[] keys = {"length_cm", "width_cm", "height_cm"};
        for (int i = 0; i < 3; i++) {
            Object v = request.get(keys[i]);
            if (!(v instanceof Number n) || !Double.isFinite(n.doubleValue())) {
                return "Length, width and height are needed: all three.";
            }
            cm[i] = Math.rint(n.doubleValue() * 100) / 100;
            if (cm[i] < MIN_SIDE_CM || cm[i] > MAX_SIDE_CM) {
                return "A side of " + Units.tidy(cm[i], 1) + " cm cannot be right: a size from the phone is between "
                        + Units.tidy(MIN_SIDE_CM) + " and " + Units.tidy(MAX_SIDE_CM) + " cm.";
            }
        }
        return cm;
    }

    /** The weight of a request in kilograms, null when none was sent; a text when it is no sensible weight. */
    static Object weightOf(Object sent) {
        if (sent == null) {
            return null;
        }
        if (!(sent instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() <= 0 || n.doubleValue() > MAX_KG) {
            return "That weight cannot be right.";
        }
        return Math.rint(n.doubleValue() * 1000) / 1000;
    }

    /** What the plan says to a change, in a sentence for the loader. */
    static String reviewSentence(Map<String, Object> review, boolean done) {
        if (Vals.truthy(review, "needs_review")) {
            return (done ? "The plan now needs review on the desktop before loading goes on: " : "The plan will need review on the desktop before loading goes on: ")
                    + LoadingModel.reviewText(review);
        }
        return done ? "The approved plan stands as it is." : "The approved plan stands as it is with this size.";
    }

    /** Add a box that was measured on the phone to the freight list. Interface thread. */
    private Map<String, Object> addBox(Map<String, Object> request) {
        Object size = sizeOf(request);
        if (size instanceof String why) {
            return refusal(why);
        }
        double[] cm = (double[]) size;
        Object weight = weightOf(request.get("weight_kg"));
        if (weight instanceof String why) {
            return refusal(why);
        }
        String name = request.get("name") instanceof String text ? Js.trim(text) : "";
        String code = request.get("code") instanceof String text ? Js.trim(text) : "";
        if (name.isEmpty()) {
            return refusal("Give the box a name, so that it can be found in the freight list.");
        }
        if (name.length() > 120 || code.length() > 120) {
            return refusal("The name is too long.");
        }
        long quantity = request.get("quantity") instanceof Number n && Double.isFinite(n.doubleValue()) ? Math.round(n.doubleValue()) : 1;
        if (quantity < 1 || quantity > 9999) {
            return refusal("The quantity is a whole number from 1 to 9999.");
        }
        AppState s = store.get();
        String day = java.time.LocalDate.now().toString();
        // "source": "scan" says the sizes come from the app WarehouseCube Scan and not from a photo
        String how = "scan".equals(request.get("source")) ? "Measured with WarehouseCube Scan on " : "Measured with the camera of the loader's phone on ";
        store.addLine(Project.newLine(Docs.of("name", name, "sku", code, "description", how + day + ".",
                "length_cm", cm[0], "width_cm", cm[1], "height_cm", cm[2], "weight_kg", weight, "quantity", quantity)));
        String lengthUnit = Store.lengthUnit(s);
        boolean plan = Docs.map(Docs.map(s.project(), "load"), "plan") != null;
        return Docs.of("ok", true, "message", name + " is added to the freight list: " + Units.formatDims(cm[0], cm[1], cm[2], lengthUnit)
                + (weight == null ? ", weight not known" : ", " + Units.formatWeight((Double) weight, Store.weightUnit(s)))
                + (quantity > 1 ? ", " + quantity + " pieces" : "") + ". "
                + (plan ? "It is not in the loading plan: the plan has to be made again on the desktop to take it in." : "It will be in the next loading plan."));
    }

    @SuppressWarnings("unchecked")
    private void perform(String what, Map<String, Object> request, CompletableFuture<Map<String, Object>> done) {
        if ("add_box".equals(what)) {
            done.complete(addBox(request));
            return;
        }
        if ("scan".equals(what)) {
            scanned(request, done);
            return;
        }
        Object action = actionOf(what, request);
        if (action instanceof String why) {
            done.complete(refusal(why));
            return;
        }
        boolean measure = "measure".equals(what);
        if (measure && Boolean.TRUE.equals(request.get("check"))) {
            // only asked what would happen: the backend carries it out on a copy, and the copy is thrown away
            store.api().whApply(Api.whProject(store.get().project()), (Map<String, Object>) action).thenRun(answer -> {
                Map<String, Object> review = Docs.map(answer, "review");
                done.complete(Docs.of("ok", true, "message", reviewSentence(review, false), "review", Vals.truthy(review, "needs_review")));
            }).rescue(e -> {
                done.complete(refusal(Api.errorText(e)));
                return null;
            });
            return;
        }
        store.whActTold((Map<String, Object>) action).thenRun(outcome -> {
            String words = outcome.message() == null ? "" : outcome.message();
            if (measure && outcome.done()) {
                Map<String, Object> review = Docs.map(store.get().wh(), "review");
                done.complete(Docs.of("ok", true, "message", "The measured size of " + Vals.str((Map<String, Object>) action, "label")
                        + " is recorded. " + reviewSentence(review, true), "review", Vals.truthy(review, "needs_review")));
                return;
            }
            done.complete(outcome.done() ? Docs.of("ok", true, "message", words)
                    : refusal(words.isEmpty() ? "The desktop program did not record it." : words));
        }).rescue(e -> {
            done.complete(refusal(Api.errorText(e)));
            return null;
        });
    }
}
