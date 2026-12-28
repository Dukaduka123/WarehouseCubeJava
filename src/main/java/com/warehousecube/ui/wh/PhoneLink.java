package com.warehousecube.ui.wh;

import com.warehousecube.app.PhoneServer;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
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

/**
 * The window's side of the loader's phone: it switches the {@link PhoneServer} on and off, keeps
 * the document the phone shows in line with the project in the window, and carries out what a
 * loader asks for as if it had been asked for in Loading Mode: through {@link Store#whActTold},
 * so in the same queue, with the same action and into the same state.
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
        start(PhoneServer.addresses());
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
        Object[] of = {Docs.map(project, "load"), project.get("pallets"), project.get("units"), project.get("name"), review, bags};
        if (json != null && Watch.same(of, builtFor)) {
            return;
        }
        builtFor = of;
        Map<String, Object> doc = PhoneState.of(project, review, bags);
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
            default:
                return "That cannot be done from the phone.";
        }
    }

    @SuppressWarnings("unchecked")
    private void perform(String what, Map<String, Object> request, CompletableFuture<Map<String, Object>> done) {
        Object action = actionOf(what, request);
        if (action instanceof String why) {
            done.complete(refusal(why));
            return;
        }
        store.whActTold((Map<String, Object>) action).thenRun(outcome -> {
            String words = outcome.message() == null ? "" : outcome.message();
            done.complete(outcome.done() ? Docs.of("ok", true, "message", words)
                    : refusal(words.isEmpty() ? "The desktop program did not record it." : words));
        }).rescue(e -> {
            done.complete(refusal(Api.errorText(e)));
            return null;
        });
    }
}
