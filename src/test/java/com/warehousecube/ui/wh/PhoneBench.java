package com.warehousecube.ui.wh;

import com.warehousecube.app.Api;
import com.warehousecube.io.Storage;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.state.FakeHost;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.state.ThreadLoop;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The program without its window, for the tests of the loader's phone: the real backend, the
 * store on a loop with threads of its own, and the phone link of that store. What the window
 * would do is done on the loop's interface thread ({@link #ui}).
 */
final class PhoneBench implements AutoCloseable {
    final ThreadLoop loop = new ThreadLoop();
    final Api api;
    final Store store;
    final Path out;

    /** {@code out}: where files are saved (there are no dialogs). The data folder must have been set by the caller. */
    PhoneBench(Path out) {
        this.out = out;
        api = new Api(false, out.toString());
        store = loop.on(() -> new Store(api, loop, new FakeHost(loop)));
        loop.run(() -> store.init());
        if (!loop.until(() -> store.get().boot() != null, 30_000)) {
            throw new IllegalStateException("The store did not start.");
        }
    }

    PhoneLink link() {
        return loop.on(() -> PhoneLink.of(store));
    }

    Map<String, Object> project() {
        return loop.on(() -> store.get().project());
    }

    Map<String, Object> load() {
        return Docs.map(project(), "load");
    }

    /** Open a project file and wait for the pallet figures. */
    void open(String path) {
        loop.run(() -> store.openProject(path));
        if (!loop.until(() -> path.equals(store.get().path()) && store.get().busy() == null, 60_000)) {
            throw new IllegalStateException("The project was not opened: " + path);
        }
        loop.run(() -> store.setSection("loading"));
        loop.run(() -> store.whRefresh());
        if (!loop.until(() -> store.get().wh() != null && !store.get().whBusy(), 120_000)) {
            throw new IllegalStateException("The pallet figures did not arrive.");
        }
    }

    /** Carry out a pallet action as the window does; true when it was done. */
    boolean act(Map<String, Object> action) {
        boolean[] done = {false};
        boolean[] settled = {false};
        loop.run(() -> store.whAct(action).thenRun(ok -> {
            done[0] = ok;
            settled[0] = true;
        }));
        if (!loop.until(() -> settled[0], 120_000)) {
            throw new IllegalStateException("The action did not end: " + action);
        }
        return done[0];
    }

    /** Make sure the project has an approved loading plan: approve the pending one, or plan the load first. */
    void approvedPlan() {
        if (Docs.map(load(), "plan") != null) {
            return;
        }
        if (Docs.map(load(), "pending") == null) {
            loop.run(() -> store.startWhJob("load_plan"));
            if (!loop.until(() -> store.get().whJob() == null && !store.get().whBusy() && Docs.map(Docs.map(store.get().project(), "load"), "pending") != null,
                    600_000)) {
                throw new IllegalStateException("The load was not planned: " + loop.on(() -> store.toasts().history()));
            }
        }
        if (!act(Docs.of("type", "load_decide", "decision", "approve")) || Docs.map(load(), "plan") == null) {
            throw new IllegalStateException("The plan was not approved: " + loop.on(() -> store.toasts().history()));
        }
    }

    /** A project of {@code n} packed pallets, 110 cm square, for the first trailer the program offers: two side by side leave a gap. Returns its file. */
    String ownProject(int n) {
        Map<String, Object> boot = Py.map(Json.loads(api.call("bootstrap", "{}")));
        Map<String, Object> truck = new java.util.LinkedHashMap<>(Py.map(Py.maps(boot.get("presets")).get(0).get("truck")));
        truck.put("id", "t1");
        truck.put("name", "Trailer 1");
        List<Object> lines = new ArrayList<>();
        List<Object> pallets = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            lines.add(Py.dict("length_cm", 55.0, "width_cm", 55.0, "height_cm", 40.0, "weight_kg", 12.0, "quantity", 12L, "qty_packed", 12L,
                    "max_load_kg", 200.0, "id", "w" + i, "sku", "W-" + i, "order_number", "SO-1"));
            pallets.add(Py.dict("label", String.format(java.util.Locale.ROOT, "PLT-%03d", i + 1), "packing_status", "packed",
                    "contents", List.of(Py.dict("line_id", "w" + i, "count", 12L))));
        }
        Map<String, Object> project = Py.dict("name", "Gaps at the wall", "units", Py.dict("length", "in", "weight", "lb"), "trucks", List.of(truck),
                "active_truck_id", "t1", "lines", lines, "pallets", pallets,
                "pallet_settings", Py.dict("length_cm", 110.0, "width_cm", 110.0, "tare_kg", 22.0, "stack_mode", "single"),
                "load", Py.dict("mode", "by_packed"), "plans", new ArrayList<>(), "remaining", new ArrayList<>());
        String path = out.resolve("gaps-at-the-wall.warehousecube").toString();
        Map<String, Object> saved = Py.map(Json.loads(api.call("project_save", Json.dumps(Py.dict("project", project, "path", path)))));
        if (!Py.truthy(saved.get("ok"))) {
            throw new IllegalStateException("The project could not be written: " + saved.get("error"));
        }
        return Storage.resolved(path);
    }

    /** The document the phone is shown, as the phone reads it. */
    Map<String, Object> state() {
        return Docs.map(Js.parse(link().state()));
    }

    @Override
    public void close() {
        loop.run(() -> PhoneLink.of(store).stop());
        api.shutdown();
        loop.close();
    }
}
