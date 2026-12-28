package com.warehousecube.ui.state;

import com.warehousecube.app.Backend;
import com.warehousecube.ui.lib.Capture;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.History;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Project;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.InvalidationListener;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;

/**
 * The state of the application: the project (shaped like the contract's Project), what the
 * backend said about it, the running job, and what the screen is showing — and every action
 * that changes it.
 *
 * <p>Everything here is used on the interface thread only. State is read with {@link #get()}
 * or observed with {@link #select}; it changes only through the actions of this class.
 * Backend calls go through {@link #api()}.
 */
public final class Store {

    /** One section of the window. */
    public record Section(String key, String label, String hint) {
    }

    /** The sections of the window. "truck" is the workspace the application always had. */
    public static final List<Section> SECTIONS = List.of(
            new Section("truck", "Truck", "The truck, the freight list and box-by-box plans"),
            new Section("freight", "Freight", "What is packed and what is still in packing"),
            new Section("pallets", "Pallets", "Pallet labels, their contents and their arrangement"),
            new Section("consolidation", "Consolidation", "Combine partial pallets"),
            new Section("planner", "Load Planner", "Plan the trailer from pallets"),
            new Section("loading", "Loading Mode", "Load pallet by pallet and confirm each one"),
            new Section("results", "Results", "Pallet and trailer figures"));

    /** The options of the 3D view as they are before the user changes any. */
    public static final Map<String, Object> DEFAULT_VIEWER = Collections.unmodifiableMap(Docs.of(
            "projection", "perspective", "colorBy", "sku", "labels", false, "measurements", true, "outlines", true,
            "freeSpace", true, "seeThrough", true, "ghostRemaining", false,
            "walls", Collections.unmodifiableMap(Docs.of("left", true, "right", true, "front", true, "doors", true, "roof", false, "floor", true))));

    private final Loop loop;
    private final Api api;
    private final Host host;
    private final Toasts toasts = new Toasts();
    private final List<BiConsumer<AppState, AppState>> subscribers = new CopyOnWriteArrayList<>();
    private AppState state;

    public Store(Backend backend, Loop loop, Host host) {
        this.loop = loop;
        this.api = new Api(backend, loop);
        this.host = host;
        AppState s = new AppState();
        s.project = Project.newProject(null, Docs.of("length", "in", "weight", "lb"));
        s.viewer = DEFAULT_VIEWER;
        this.state = s;
    }

    public Api api() {
        return api;
    }

    public Loop loop() {
        return loop;
    }

    public Toasts toasts() {
        return toasts;
    }

    public Host host() {
        return host;
    }

    // ------------------------------------------------------------------ reading and observing

    /** The state as it is now. */
    public AppState get() {
        return state;
    }

    /**
     * Be told after every change, with the state as it is now and as it was before. The
     * listener is called for every change, whatever changed. Returns what removes it again.
     */
    public Runnable subscribe(BiConsumer<AppState, AppState> listener) {
        subscribers.add(listener);
        return () -> subscribers.remove(listener);
    }

    /**
     * One part of the state as an observable value: {@code store.select(AppState::dirty)},
     * {@code store.select(s -> s.project().get("name"))}. Its listeners are called only when
     * the selected value changes (text, numbers and flags by value, everything else by identity),
     * after the whole change was made, so everything read in a listener fits together.
     * A value with no listeners costs nothing and holds on to nothing.
     */
    public <T> ObservableValue<T> select(Function<AppState, T> selector) {
        return new Selected<>(selector);
    }

    void set(Consumer<AppState> patch) {
        AppState before = state;
        AppState next = before.copy();
        patch.accept(next);
        state = next;
        for (BiConsumer<AppState, AppState> l : subscribers) {
            l.accept(next, before);
        }
    }

    private final class Selected<T> implements ObservableValue<T> {
        private final Function<AppState, T> selector;
        private final List<ChangeListener<? super T>> changes = new CopyOnWriteArrayList<>();
        private final List<InvalidationListener> invalidations = new CopyOnWriteArrayList<>();
        private Runnable unsubscribe;

        Selected(Function<AppState, T> selector) {
            this.selector = selector;
        }

        @Override
        public T getValue() {
            return selector.apply(state);
        }

        private void attach() {
            if (unsubscribe == null) {
                unsubscribe = Store.this.subscribe((now, before) -> {
                    T a = selector.apply(before);
                    T b = selector.apply(now);
                    if (Docs.same(a, b)) {
                        return;
                    }
                    for (InvalidationListener l : invalidations) {
                        l.invalidated(this);
                    }
                    for (ChangeListener<? super T> l : changes) {
                        l.changed(this, a, b);
                    }
                });
            }
        }

        private void detach() {
            if (unsubscribe != null && changes.isEmpty() && invalidations.isEmpty()) {
                unsubscribe.run();
                unsubscribe = null;
            }
        }

        @Override
        public void addListener(ChangeListener<? super T> listener) {
            changes.add(listener);
            attach();
        }

        @Override
        public void removeListener(ChangeListener<? super T> listener) {
            changes.remove(listener);
            detach();
        }

        @Override
        public void addListener(InvalidationListener listener) {
            invalidations.add(listener);
            attach();
        }

        @Override
        public void removeListener(InvalidationListener listener) {
            invalidations.remove(listener);
            detach();
        }
    }

    private <T> Promise<T> done(T value) {
        return Promise.resolved(loop, value);
    }

    private static String errorText(Throwable e) {
        return Api.errorText(e);
    }

    // ------------------------------------------------------------------ selectors

    /** The selected truck: the one the project names, else the first, else null. */
    public static Map<String, Object> activeTruck(AppState s) {
        List<Map<String, Object>> trucks = Docs.maps(s.project, "trucks");
        Map<String, Object> t = Docs.byKey(trucks, "id", s.project.get("active_truck_id"));
        return t != null ? t : trucks.isEmpty() ? null : trucks.get(0);
    }

    /** The plan on screen: the selected one, else the first, else null. */
    public static Map<String, Object> activePlan(AppState s) {
        List<Map<String, Object>> plans = Docs.maps(s.project, "plans");
        Map<String, Object> p = Docs.byKey(plans, "id", s.activePlanId);
        return p != null ? p : plans.isEmpty() ? null : plans.get(0);
    }

    /** The display units of the project: {@code {length, weight}}. */
    public static Map<String, Object> units(AppState s) {
        return Docs.map(s.project, "units");
    }

    /** The length unit on screen ("in", "ft", "cm", "m", "mm"). */
    public static String lengthUnit(AppState s) {
        return Docs.str(units(s), "length");
    }

    /** The weight unit on screen ("lb", "kg"). */
    public static String weightUnit(AppState s) {
        return Docs.str(units(s), "weight");
    }

    public static boolean isRunning(AppState s) {
        return s.job != null;
    }

    /** The step of the selected unit in a plan, or null. */
    public static Long selectedStep(Map<String, Object> plan, String selected) {
        if (plan == null || selected == null || selected.isEmpty()) {
            return null;
        }
        for (Map<String, Object> p : Docs.maps(plan, "placements")) {
            if (Project.unitKey(p).equals(selected)) {
                Double step = Docs.num(p, "step");
                return step == null ? null : (long) step.doubleValue();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ theme

    /** The theme a choice comes to: "system" follows the system. */
    public String resolveTheme(String theme) {
        if (!"system".equals(theme)) {
            return theme;
        }
        return host.prefersDark() ? "dark" : "light";
    }

    private void applyTheme() {
        String resolved = resolveTheme(state.theme);
        if (!resolved.equals(state.resolvedTheme)) {
            set(s -> s.resolvedTheme = resolved);
        }
        host.applyTheme("dark".equals(resolved));
    }

    /** The system changed between light and dark windows: follow it when the theme says so. */
    public void systemThemeChanged() {
        applyTheme();
    }

    // ------------------------------------------------------------------ preferences
    private Loop.Cancel prefsTimer;

    private void savePrefs() {
        if (prefsTimer != null) {
            prefsTimer.cancel();
        }
        prefsTimer = loop.later(400, () -> {
            AppState s = state;
            if (s.boot == null) {
                return;
            }
            api.setPrefs(Docs.of("units", s.project.get("units"), "theme", s.theme, "viewer", s.viewer,
                    "panels", Docs.of("left", s.leftOpen, "right", s.rightOpen))).rescue(e -> null);
        });
    }

    /** {@code theme}: "system", "light" or "dark". */
    public void setTheme(String theme) {
        set(s -> s.theme = theme);
        applyTheme();
        savePrefs();
    }

    /** Change options of the 3D view: the keys of {@link #DEFAULT_VIEWER}. */
    public void setViewer(Map<String, Object> patch) {
        set(s -> s.viewer = Docs.merge(s.viewer, patch));
        savePrefs();
    }

    /** Show or hide one wall of the trailer: left, right, front, doors, roof or floor. */
    public void setWall(String wall, boolean on) {
        set(s -> s.viewer = Docs.with(s.viewer, "walls", Docs.with(Docs.map(s.viewer, "walls"), wall, on)));
        savePrefs();
    }

    /** Open or close the side panels of the Truck section. Null leaves a panel as it is. */
    public void setPanels(Boolean leftOpen, Boolean rightOpen) {
        set(s -> {
            if (leftOpen != null) {
                s.leftOpen = leftOpen;
            }
            if (rightOpen != null) {
                s.rightOpen = rightOpen;
            }
        });
        savePrefs();
    }

    /** Display units belong to the project and are remembered as the preference for new ones. */
    public void setUnits(String length, String weight) {
        AppState s = state;
        if (length.equals(lengthUnit(s)) && weight.equals(weightUnit(s))) {
            return;
        }
        set(n -> {
            n.project = Docs.with(s.project, "units", Docs.of("length", length, "weight", weight));
            n.dirty = true;
        });
        savePrefs();
    }

    // ------------------------------------------------------------------ start
    private boolean initRunning;

    private static Map<String, Object> prefUnits(Map<String, Object> boot) {
        Map<String, Object> units = Docs.map(Docs.map(boot, "prefs"), "units");
        return Docs.of("length", Docs.str(units, "length", "in"), "weight", Docs.str(units, "weight", "lb"));
    }

    /** Start: ask the backend for its bootstrap, take the preferences, open the project given at start-up. */
    public Promise<Void> init() {
        if (initRunning || state.boot != null) {
            return done(null);
        }
        initRunning = true;
        applyTheme();
        return api.bootstrap().<Void>then(boot -> {
            Map<String, Object> prefs = Docs.map(boot, "prefs");
            Map<String, Object> viewer = Docs.map(prefs, "viewer");
            Map<String, Object> panels = Docs.map(prefs, "panels");
            Map<String, Object> walls = Docs.merge(Docs.map(DEFAULT_VIEWER, "walls"), Docs.map(viewer, "walls"));
            set(s -> {
                s.boot = boot;
                s.bootError = null;
                s.desktop = Docs.bool(boot, "desktop");
                s.customTrucks = boot.get("custom_trucks") == null ? List.of() : Docs.maps(boot, "custom_trucks");
                s.recent = boot.get("recent") == null ? List.of() : Docs.maps(boot, "recent");
                s.theme = Docs.str(prefs, "theme", "system");
                s.viewer = Docs.with(Docs.merge(DEFAULT_VIEWER, viewer), "walls", walls);
                s.leftOpen = Docs.bool(panels, "left", true);
                s.rightOpen = Docs.bool(panels, "right", true);
                s.project = Project.newProject(boot, prefUnits(boot));
                s.path = null;
                s.dirty = false;
            });
            applyTheme();
            watchDirty();
            watchWarehouse();
            String startup = Docs.str(boot, "startup_project");
            if (startup != null && !startup.isEmpty()) {
                openProject(startup);
            }
            return null;
        }).rescue(e -> {
            set(s -> s.bootError = errorText(e));
            return null;
        }).finallyDo(() -> initRunning = false);
    }

    /** Forget why the start failed, before trying again with {@link #init()}. */
    public void clearBootError() {
        set(s -> s.bootError = null);
    }

    // ------------------------------------------------------------------ confirmation

    /**
     * Ask the user to confirm something in the one confirmation dialog. Settles with true when
     * the user confirmed, false when they cancelled or closed the dialog.
     *
     * @param description more words under the title, or null
     * @param confirm     the text of the confirming button, or null for "Confirm"
     */
    public Promise<Boolean> ask(String title, String description, String confirm, boolean destructive) {
        Promise<Boolean> answer = new Promise<>(loop);
        set(s -> s.confirm = new ConfirmRequest(title, description, confirm, destructive, answer));
        return answer;
    }

    public Promise<Boolean> ask(String title, String description, String confirm) {
        return ask(title, description, confirm, false);
    }

    /** The user's answer to the question on screen. */
    public void answer(boolean ok) {
        ConfirmRequest c = state.confirm;
        set(s -> s.confirm = null);
        if (c != null) {
            c.resolve().resolve(ok);
        }
    }

    // ------------------------------------------------------------------ checks that follow every change
    private Loop.Cancel checkTimer;
    private int checkRun;
    private boolean pendingLines;
    private boolean pendingTruck;
    private boolean pendingHash;

    /** The trucks an optimization is started with: the selected one, or all of them in the order listed. */
    public static List<Map<String, Object>> trucksToPlan(Map<String, Object> project) {
        List<Map<String, Object>> trucks = Docs.maps(project, "trucks");
        if ("multi".equals(Docs.str(Docs.map(project, "settings"), "planning"))) {
            return trucks;
        }
        Map<String, Object> truck = Docs.byKey(trucks, "id", project.get("active_truck_id"));
        if (truck == null && !trucks.isEmpty()) {
            truck = trucks.get(0);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        if (truck != null) {
            out.add(truck);
        }
        return out;
    }

    /** The hash of what an optimization would be started with now. Every plan of one run carries that hash. */
    private Promise<String> currentHash(Map<String, Object> project) {
        List<Map<String, Object>> trucks = trucksToPlan(project);
        if (trucks.isEmpty()) {
            return done(null);
        }
        return api.inputHash(trucks, Docs.maps(project, "lines"), Docs.map(project, "settings")).then(r -> Docs.str(r, "hash"));
    }

    private Promise<Void> runChecks(boolean lines, boolean truckToo, boolean hash) {
        int mine = ++checkRun;
        AppState s = state;
        Map<String, Object> project = s.project;
        Map<String, Object> truck = activeTruck(s);
        List<Promise<Void>> tasks = new ArrayList<>();
        if (lines) {
            List<Map<String, Object>> list = Docs.maps(project, "lines");
            Promise<Map<String, Object>> asked = list.isEmpty() ? done(Docs.of("problems", new ArrayList<>())) : api.checkLines(list);
            tasks.add(asked.<Void>then(r -> {
                if (mine == checkRun) {
                    List<Map<String, Object>> problems = r.get("problems") == null ? List.of() : Docs.maps(r, "problems");
                    set(n -> n.lineProblems = problems);
                }
                return null;
            }).rescue(e -> null));
        }
        if (truckToo) {
            Promise<Map<String, Object>> asked = truck != null ? api.checkTruck(truck)
                    : done(Docs.of("problems", new ArrayList<>(), "usable_volume_m3", null));
            tasks.add(asked.<Void>then(r -> {
                if (mine == checkRun) {
                    List<Map<String, Object>> problems = r.get("problems") == null ? List.of() : Docs.maps(r, "problems");
                    Double usable = Docs.num(r, "usable_volume_m3");
                    set(n -> {
                        n.truckProblems = problems;
                        n.usableVolumeM3 = usable;
                    });
                }
                return null;
            }).rescue(e -> null));
        }
        List<Map<String, Object>> plans = Docs.maps(project, "plans");
        if (hash && !plans.isEmpty()) {
            // when the backend cannot say, what the change itself implied is kept
            tasks.add(currentHash(project).<Void>then(h -> {
                Map<String, String> current = new LinkedHashMap<>();
                for (Map<String, Object> plan : plans) {
                    current.put(Docs.str(plan, "id"), h);
                }
                if (mine == checkRun && Docs.maps(state.project, "plans") == plans) {
                    boolean outdated = Project.plansOutdated(plans, current);
                    set(n -> n.outdated = outdated);
                }
                return null;
            }).rescue(e -> null));
        }
        return Promise.all(loop, tasks);
    }

    private void scheduleChecks(boolean lines, boolean truck, boolean hash) {
        pendingLines |= lines;
        pendingTruck |= truck;
        pendingHash |= hash;
        if (checkTimer != null) {
            checkTimer.cancel();
        }
        checkTimer = loop.later(250, () -> {
            boolean l = pendingLines;
            boolean t = pendingTruck;
            boolean h = pendingHash;
            pendingLines = pendingTruck = pendingHash = false;
            runChecks(l, t, h);
        });
    }

    /**
     * Change the project. The flags say the change touches what plans are made from (trucks,
     * freight, settings): existing plans are then outdated until the backend says the hash
     * is the same after all.
     */
    private void mutate(Function<Map<String, Object>, Map<String, Object>> change, boolean lines, boolean truck, boolean settings) {
        AppState s = state;
        Map<String, Object> project = change.apply(s.project);
        if (project == s.project) {
            return;
        }
        boolean touches = lines || truck || settings;
        set(n -> {
            n.project = project;
            n.dirty = true;
            n.outdated = touches && !Docs.list(project, "plans").isEmpty() ? true : s.outdated;
            if (touches && "adjust".equals(s.mode)) {
                n.mode = "view";
                n.adjust = null;
            }
        });
        if (touches) {
            scheduleChecks(lines, truck, true);
        }
    }

    // ------------------------------------------------------------------ trucks

    /**
     * Add a truck made from a template (a preset's or saved configuration's truck, another truck,
     * or null for an empty one) and select it. The name is made unique.
     */
    public Map<String, Object> addTruck(Map<String, Object> template, String name, String presetKey) {
        List<String> taken = new ArrayList<>();
        for (Map<String, Object> t : Docs.maps(state.project, "trucks")) {
            taken.add(Docs.str(t, "name"));
        }
        Map<String, Object> truck = Project.truckFrom(template, name, taken, presetKey);
        mutate(p -> Docs.with(p, "trucks", Docs.append(Docs.maps(p, "trucks"), truck), "active_truck_id", truck.get("id")), false, true, false);
        return truck;
    }

    public Map<String, Object> addTruck(Map<String, Object> template, String name) {
        return addTruck(template, name, null);
    }

    /** Put a changed truck in the place of the one with the same id. */
    public void updateTruck(Map<String, Object> truck) {
        mutate(p -> Docs.with(p, "trucks", Docs.replaceByKey(Docs.maps(p, "trucks"), "id", truck.get("id"), truck)), false, true, false);
    }

    public void duplicateTruck(String id) {
        Map<String, Object> src = Docs.byKey(Docs.maps(state.project, "trucks"), "id", id);
        if (src != null) {
            addTruck(src, Docs.str(src, "name"), Docs.str(src, "preset"));
        }
    }

    public void removeTruck(String id) {
        mutate(p -> {
            List<Map<String, Object>> trucks = Docs.filter(Docs.maps(p, "trucks"), t -> !id.equals(t.get("id")));
            Map<String, Object> settings = Docs.map(p, "settings");
            return Docs.with(p, "trucks", trucks,
                    "active_truck_id", id.equals(p.get("active_truck_id")) ? (trucks.isEmpty() ? null : trucks.get(0).get("id")) : p.get("active_truck_id"),
                    "settings", id.equals(settings.get("auto_truck_id")) ? Docs.with(settings, "auto_truck_id", null) : settings);
        }, false, true, false);
    }

    public void setActiveTruck(String id) {
        mutate(p -> id.equals(p.get("active_truck_id")) ? p : Docs.with(p, "active_truck_id", id), false, true, false);
    }

    /** Move a truck one place up ({@code by} = -1) or down (+1) in the list. */
    public void moveTruck(String id, int by) {
        mutate(p -> {
            List<Map<String, Object>> list = Docs.maps(p, "trucks");
            int i = -1;
            for (int k = 0; k < list.size(); k++) {
                if (id.equals(list.get(k).get("id"))) {
                    i = k;
                    break;
                }
            }
            int j = i + by;
            if (i < 0 || j < 0 || j >= list.size()) {
                return p;
            }
            List<Map<String, Object>> trucks = new ArrayList<>(list);
            Collections.swap(trucks, i, j);
            return Docs.with(p, "trucks", trucks);
        }, false, true, false);
    }

    /** Save a truck for future use under a label. {@code key}: the saved configuration to replace, or null for a new one. */
    public Promise<Void> saveCustomTruck(Map<String, Object> truck, String label, String key) {
        return api.saveCustomTruck(label, truck, key).<Void>then(r -> {
            List<Map<String, Object>> custom = Docs.maps(r, "custom_trucks");
            set(s -> s.customTrucks = custom);
            toasts.success("\"" + label + "\" saved for future use.");
            return null;
        }).rescue(e -> {
            toasts.error(errorText(e));
            return null;
        });
    }

    public Promise<Void> deleteCustomTruck(String key) {
        return api.deleteCustomTruck(key).<Void>then(r -> {
            List<Map<String, Object>> custom = Docs.maps(r, "custom_trucks");
            set(s -> s.customTrucks = custom);
            return null;
        }).rescue(e -> {
            toasts.error(errorText(e));
            return null;
        });
    }

    // ------------------------------------------------------------------ freight

    /** Replace the freight list. What is known about the imported file stays as it is. */
    public void setLines(List<Map<String, Object>> lines) {
        mutate(p -> Docs.with(p, "lines", lines, "import_info", p.get("import_info")), true, false, false);
    }

    /** Replace the freight list and what is known about the file it came from (null: nothing). */
    public void setLines(List<Map<String, Object>> lines, Map<String, Object> importInfo) {
        mutate(p -> Docs.with(p, "lines", lines, "import_info", importInfo), true, false, false);
    }

    /** Change fields of one freight record. */
    public void updateLine(String id, Map<String, Object> patch) {
        mutate(p -> Docs.with(p, "lines", Docs.mapEach(Docs.maps(p, "lines"), l -> id.equals(l.get("id")) ? Docs.merge(l, patch) : l)), true, false, false);
    }

    public void addLine(Map<String, Object> line) {
        mutate(p -> Docs.with(p, "lines", Docs.append(Docs.maps(p, "lines"), line)), true, false, false);
    }

    public void removeLines(Set<String> ids) {
        mutate(p -> Docs.with(p, "lines", Docs.filter(Docs.maps(p, "lines"), l -> !ids.contains(Docs.str(l, "id")))), true, false, false);
    }

    // ------------------------------------------------------------------ settings and name

    /** Change optimization settings. */
    public void setSettings(Map<String, Object> patch) {
        mutate(p -> Docs.with(p, "settings", Docs.merge(Docs.map(p, "settings"), patch)), false, false, true);
    }

    public void setName(String name) {
        mutate(p -> name.equals(p.get("name")) ? p : Docs.with(p, "name", name), false, false, false);
    }

    // ------------------------------------------------------------------ what the screen shows

    public void selectPlan(String id) {
        AppState now = state;
        if (id.equals(now.activePlanId)) {
            return;
        }
        set(s -> {
            s.activePlanId = id;
            s.selected = null;
            s.upTo = "instructions".equals(now.mode) ? Integer.valueOf(1) : null;
            s.playing = false;
            s.adjust = null;
            s.adjustError = null;
            s.mode = "adjust".equals(now.mode) ? "view" : now.mode;
        });
    }

    /** Select a unit by its key (see {@link Project#unitKey}), or nothing with null. */
    public void select(String key) {
        set(s -> s.selected = key);
    }

    /** {@code mode}: "view", "instructions" or "adjust". */
    public void setMode(String mode) {
        AppState s = state;
        if (s.mode.equals(mode)) {
            return;
        }
        Map<String, Object> plan = activePlan(s);
        int n = plan == null ? 0 : Docs.list(plan, "placements").size();
        if ("instructions".equals(mode)) {
            set(x -> {
                x.mode = mode;
                x.upTo = plan != null && n > 0 ? Integer.valueOf(Math.min(s.upTo == null ? 1 : s.upTo, n)) : null;
                x.playing = false;
                x.adjust = null;
                x.selected = null;
            });
        } else if ("adjust".equals(mode)) {
            set(x -> {
                x.mode = mode;
                x.upTo = null;
                x.playing = false;
                x.adjust = plan != null ? History.startHistory(plan) : null;
                x.adjustError = null;
            });
        } else {
            set(x -> {
                x.mode = mode;
                x.upTo = null;
                x.playing = false;
                x.adjust = null;
            });
        }
    }

    /** Show the loading sequence up to a step (kept inside 1..number of steps), or everything with null. */
    public void setUpTo(Integer step) {
        Map<String, Object> plan = activePlan(state);
        int n = plan == null ? 0 : Docs.list(plan, "placements").size();
        Integer value = step == null ? null : Integer.valueOf(Math.max(n > 0 ? 1 : 0, Math.min(n, step)));
        set(s -> s.upTo = value);
    }

    public void setPlaying(boolean playing) {
        AppState s = state;
        Map<String, Object> plan = activePlan(s);
        int n = plan == null ? 0 : Docs.list(plan, "placements").size();
        if (playing && n > 0 && (s.upTo == null || s.upTo >= n)) {
            set(x -> {
                x.upTo = 1;
                x.playing = playing;
            });
        } else {
            set(x -> x.playing = playing);
        }
    }

    public void setSpeed(double speed) {
        set(s -> s.speed = speed);
    }

    /** Open a dialog ("addTruck", "editTruck", "import", "freight") or close the open one with null. */
    public void openDialog(String dialog) {
        set(s -> s.dialog = dialog);
    }

    /** Open the truck editor for a truck. */
    public void openDialog(String dialog, String editTruckId) {
        set(s -> {
            s.dialog = dialog;
            s.editTruckId = editTruckId;
        });
    }

    /** Open the import dialog for a file. */
    public void openDialog(String dialog, FileRef importFile) {
        set(s -> {
            s.dialog = dialog;
            s.importFile = importFile;
        });
    }

    // ------------------------------------------------------------------ optimization

    private void adoptPlans(List<Map<String, Object>> plans, List<Object> remaining) {
        AppState s = state;
        set(n -> {
            n.project = Docs.with(s.project, "plans", plans, "remaining", remaining);
            n.dirty = true;
            n.outdated = false;
            n.activePlanId = plans.isEmpty() ? null : Docs.str(plans.get(0), "id");
            n.selected = null;
            n.upTo = null;
            n.playing = false;
            n.mode = "view";
            n.adjust = null;
            n.adjustError = null;
        });
        scheduleChecks(false, false, true);
    }

    private static String orText(String text, String otherwise) {
        return text == null || text.isEmpty() ? otherwise : text;
    }

    private void finishJob(Job job, Map<String, Object> status) {
        Map<String, Object> result = Docs.map(status, "result");
        if ("error".equals(status.get("state"))) {
            String error = orText(Docs.str(status, "error"), "The optimization failed.");
            set(s -> {
                s.job = null;
                s.jobError = error;
            });
            return;
        }
        List<Map<String, Object>> plans = result == null || result.get("plans") == null ? List.of() : Docs.maps(result, "plans");
        boolean cancelled = "cancelled".equals(status.get("state")) || (result != null && com.warehousecube.util.Py.truthy(result.get("cancelled")));
        String message = Docs.str(result, "message");
        if (plans.isEmpty()) {
            set(s -> {
                s.job = null;
                s.jobMessage = null;
                s.jobError = cancelled ? null : orText(message, "No plan could be made.");
            });
            if (cancelled) {
                toasts.info(orText(message, "Optimization cancelled. No plan was found before it stopped."));
            }
            return;
        }
        set(s -> {
            s.job = null;
            s.jobError = null;
            s.jobMessage = message;
        });
        if (job.replacePlanId() != null) {
            AppState s = state;
            List<Map<String, Object>> current = Docs.maps(s.project, "plans");
            Map<String, Object> old = Docs.byKey(current, "id", job.replacePlanId());
            Object loadNumber = old != null && old.get("load_number") != null ? old.get("load_number") : plans.get(0).get("load_number");
            Map<String, Object> fresh = Docs.with(plans.get(0), "load_number", loadNumber);
            List<Map<String, Object>> next = Docs.replaceByKey(current, "id", job.replacePlanId(), fresh);
            Object remaining = result.get("remaining") != null ? result.get("remaining") : s.project.get("remaining");
            set(n -> {
                n.project = Docs.with(s.project, "plans", next, "remaining", remaining);
                n.dirty = true;
                n.activePlanId = Docs.str(fresh, "id");
                n.selected = null;
                n.mode = "adjust";
                n.adjustError = null;
                n.upTo = null;
                // one more step of the history, so Undo brings back the arrangement from before
                n.adjust = s.adjust != null && job.replacePlanId().equals(s.adjust.present().get("id"))
                        ? History.commit(s.adjust, fresh) : History.startHistory(fresh);
            });
            scheduleChecks(false, false, true);
        } else {
            adoptPlans(plans, result.get("remaining") == null ? new ArrayList<>() : Docs.list(result, "remaining"));
        }
        if (cancelled) {
            toasts.info(orText(message, "Optimization cancelled. Showing the best plan found before it stopped."));
        }
    }

    private void poll(String jobId) {
        Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            Job job = state.job;
            if (job == null || !job.id().equals(jobId)) {
                return;
            }
            api.jobStatus(jobId).<Void>then(status -> {
                Job now = state.job;
                if (now == null || !now.id().equals(jobId)) {
                    return null;
                }
                if ("running".equals(status.get("state"))) {
                    set(s -> s.job = now.withStatus(status));
                    loop.later(350, tick[0]);
                } else {
                    finishJob(now, status);
                }
                return null;
            }).rescue(e -> {
                set(s -> {
                    s.job = null;
                    s.jobError = errorText(e);
                });
                return null;
            });
        };
        loop.later(200, tick[0]);
    }

    /** Why the Optimize button cannot be used right now, or null. */
    public static String optimizeBlocker(AppState s) {
        if (s.whJob != null) {
            return "Wait for the pallet planning to finish, or cancel it.";
        }
        List<Map<String, Object>> trucks = Docs.maps(s.project, "trucks");
        if (trucks.isEmpty()) {
            return "Add a truck first (step 1).";
        }
        if (Docs.list(s.project, "lines").isEmpty()) {
            return "Import or enter freight first (step 2).";
        }
        if (!s.truckProblems.isEmpty()) {
            return "The truck has a problem: fix it in step 1.";
        }
        Set<Object> bad = new HashSet<>();
        for (Map<String, Object> p : s.lineProblems) {
            if ("error".equals(p.get("severity"))) {
                bad.add(p.get("line_id"));
            }
        }
        int errors = bad.size();
        if (errors > 0) {
            return errors + " freight " + (errors == 1 ? "record has" : "records have") + " an error: fix or remove "
                    + (errors == 1 ? "it" : "them") + " in the freight table.";
        }
        Map<String, Object> settings = Docs.map(s.project, "settings");
        if ("multi".equals(settings.get("planning")) && com.warehousecube.util.Py.truthy(settings.get("auto_allocate"))
                && Docs.byKey(trucks, "id", settings.get("auto_truck_id")) == null) {
            return "Choose which truck type to add automatically.";
        }
        return null;
    }

    /** Start an optimization of the project as it is, unless one is running or something blocks it. */
    public Promise<Void> optimize() {
        AppState s = state;
        if (s.job != null || optimizeBlocker(s) != null) {
            return done(null);
        }
        Map<String, Object> project = s.project;
        List<Map<String, Object>> trucks = trucksToPlan(project);
        set(n -> {
            n.jobError = null;
            n.jobMessage = null;
            n.job = new Job("", null, null, false);
        });
        return api.optimizeStart(trucks, Docs.maps(project, "lines"), Docs.map(project, "settings"), null).<Void>then(r -> {
            String jobId = Docs.str(r, "job_id");
            set(n -> n.job = new Job(jobId, null, null, false));
            poll(jobId);
            return null;
        }).rescue(e -> {
            set(n -> {
                n.job = null;
                n.jobError = errorText(e);
            });
            return null;
        });
    }

    /** Ask the running optimization to stop. The best plan found so far is shown. */
    public Promise<Void> cancelJob() {
        Job job = state.job;
        if (job == null || job.id().isEmpty() || job.cancelling()) {
            return done(null);
        }
        set(s -> s.job = job.withCancelling(true));
        return api.jobCancel(job.id()).<Void>then(status -> {
            Job now = state.job;
            if (now != null && now.id().equals(job.id()) && !"running".equals(status.get("state"))) {
                finishJob(now, status);
            }
            return null;
        }).rescue(e -> {
            toasts.error(errorText(e));
            Job now = state.job;
            if (now != null && now.id().equals(job.id())) {
                set(s -> s.job = now.withCancelling(false));
            }
            return null;
        });
    }

    // ------------------------------------------------------------------ manual adjustment

    private void showAdjusted(History<Map<String, Object>> h) {
        AppState s = state;
        Map<String, Object> plan = h.present();
        // the plan on screen is the one being adjusted, whatever id the backend gave its versions
        Map<String, Object> active = activePlan(s);
        Object shown = active == null ? null : active.get("id");
        set(n -> {
            n.adjust = h;
            n.project = Docs.with(s.project, "plans", Docs.mapEach(Docs.maps(s.project, "plans"), p -> Docs.same(p.get("id"), shown) && shown != null ? plan : p));
            n.activePlanId = Docs.str(plan, "id");
            n.dirty = true;
        });
    }

    /**
     * Send a changed arrangement to the backend's check and show what it says. {@code change}
     * gets the placements of the plan being adjusted and returns the changed list, or null for
     * no change. Settles with whether the change was made.
     */
    public Promise<Boolean> adjustPlacements(Function<List<Map<String, Object>>, List<Map<String, Object>>> change) {
        AppState s = state;
        History<Map<String, Object>> h = s.adjust;
        if (h == null || s.adjustBusy) {
            return done(false);
        }
        List<Map<String, Object>> next;
        try {
            next = change.apply(Docs.maps(h.present(), "placements"));
        } catch (Throwable t) {
            return Promise.rejected(loop, t);
        }
        if (next == null) {
            return done(false);
        }
        set(n -> {
            n.adjustBusy = true;
            n.adjustError = null;
        });
        return api.planCheck(Docs.with(h.present(), "placements", next, "edited", true)).then(r -> {
            History<Map<String, Object>> now = state.adjust;
            if (now != h) {
                return false;
            }
            showAdjusted(History.commit(h, Docs.map(r, "plan")));
            return true;
        }).rescue(e -> {
            set(n -> n.adjustError = errorText(e));
            return false;
        }).finallyDo(() -> set(n -> n.adjustBusy = false));
    }

    public void adjustUndo() {
        History<Map<String, Object>> h = state.adjust;
        if (h != null && !h.past().isEmpty() && !state.adjustBusy) {
            showAdjusted(History.undo(h));
        }
    }

    public void adjustRedo() {
        History<Map<String, Object>> h = state.adjust;
        if (h != null && !h.future().isEmpty() && !state.adjustBusy) {
            showAdjusted(History.redo(h));
        }
    }

    /** Keep every locked unit where it is and plan the rest of that truck's freight again. */
    public Promise<Void> reoptimizeRest() {
        AppState s = state;
        Map<String, Object> first = s.adjust != null ? s.adjust.present() : activePlan(s);
        if (first == null || s.job != null || s.adjustBusy) {
            return done(null);
        }
        // a locked unit that stands on freight stays only if that freight stays too
        List<Long> under = Project.unlockedSupports(Docs.maps(first, "placements"));
        Promise<Map<String, Object>> ready;
        if (!under.isEmpty()) {
            boolean one = under.size() == 1;
            ready = ask("Lock what the locked units stand on?",
                    (one ? "1 unit that is not locked carries" : under.size() + " units that are not locked carry")
                            + " a locked unit. To keep the locked units where they are, " + (one ? "it has" : "they have")
                            + " to stay too and will be locked.",
                    one ? "Lock it and continue" : "Lock them and continue").thenAsync(ok -> {
                        if (!ok) {
                            return done(null);
                        }
                        Set<Long> set = new HashSet<>(under);
                        return adjustPlacements(list -> Docs.mapEach(list, p -> {
                            Double step = Docs.num(p, "step");
                            return step != null && set.contains((long) step.doubleValue()) ? Docs.with(p, "locked", true) : p;
                        })).then(changed -> {
                            if (!changed) {
                                return null;
                            }
                            return state.adjust != null ? state.adjust.present() : first;
                        });
                    });
        } else {
            ready = done(first);
        }
        return ready.thenAsync(plan -> {
            if (plan == null) {
                return done(null);
            }
            List<Object> steps = new ArrayList<>();
            for (Map<String, Object> p : Docs.maps(plan, "placements")) {
                if (com.warehousecube.util.Py.truthy(p.get("locked"))) {
                    steps.add(p.get("step"));
                }
            }
            String planId = Docs.str(plan, "id");
            set(n -> {
                n.jobError = null;
                n.jobMessage = null;
                n.job = new Job("", null, planId, false);
            });
            List<Map<String, Object>> trucks = new ArrayList<>();
            trucks.add(Docs.map(plan, "truck"));
            return api.optimizeStart(trucks, Docs.maps(plan, "lines"), Docs.map(plan, "settings"), Docs.of("plan", plan, "steps", steps))
                    .<Void>then(r -> {
                        String jobId = Docs.str(r, "job_id");
                        set(n -> n.job = new Job(jobId, null, planId, false));
                        poll(jobId);
                        return null;
                    }).rescue(e -> {
                        set(n -> {
                            n.job = null;
                            n.jobError = errorText(e);
                        });
                        toasts.error(errorText(e));
                        return null;
                    });
        });
    }

    // ------------------------------------------------------------------ files

    /** Tell the user where a file went. Returns false when the user cancelled the save. */
    public boolean announce(Map<String, Object> result, String what) {
        if (com.warehousecube.util.Py.truthy(result.get("cancelled"))) {
            return false;
        }
        String download = Docs.str(result, "download");
        if (download != null && !download.isEmpty() && !state.desktop) {
            host.download(download);
        }
        toasts.success(what + " saved", Docs.str(result, "saved"));
        return true;
    }

    private Promise<Boolean> confirmDiscard(String action) {
        if (!state.dirty) {
            return done(true);
        }
        return ask("Discard unsaved changes?", "This project has changes that are not saved. " + action + " discards them.", "Discard changes", true);
    }

    private final List<Runnable> replaced = new CopyOnWriteArrayList<>();

    /**
     * Be told when the project in the window is replaced by another one (a new project, a
     * project that was opened), before the new one is on screen. Returns what removes the listener.
     */
    public Runnable onProjectReplaced(Runnable listener) {
        replaced.add(listener);
        return () -> replaced.remove(listener);
    }

    private void resetView(Consumer<AppState> extra) {
        for (Runnable r : replaced) {
            r.run();
        }
        set(s -> {
            s.lineProblems = List.of();
            s.truckProblems = List.of();
            s.usableVolumeM3 = null;
            s.outdated = false;
            s.job = null;
            s.jobError = null;
            s.jobMessage = null;
            s.selected = null;
            s.mode = "view";
            s.upTo = null;
            s.playing = false;
            s.adjust = null;
            s.adjustError = null;
            s.dialog = null;
            s.wh = null;
            s.whJob = null;
            s.whError = null;
            s.palletLabel = null;
            s.consolidationId = null;
            extra.accept(s);
        });
        scheduleChecks(true, true, true);
    }

    /** Start a new, empty project (after asking about unsaved changes). */
    public Promise<Void> newProjectAction() {
        if (state.job != null) {
            toasts.error("Cancel the running optimization first.");
            return done(null);
        }
        return confirmDiscard("Starting a new project").then(ok -> {
            if (!ok) {
                return null;
            }
            AppState s = state;
            Map<String, Object> project = Project.newProject(s.boot, units(s));
            resetView(n -> {
                n.project = project;
                n.path = null;
                n.dirty = false;
                n.activePlanId = null;
            });
            return null;
        });
    }

    private void adoptOpened(Map<String, Object> r) {
        if (com.warehousecube.util.Py.truthy(r.get("cancelled")) || r.get("project") == null) {
            return;
        }
        AppState s = state;
        Map<String, Object> project = Project.normalizeProject(Docs.map(r, "project"), s.boot, units(s));
        List<Map<String, Object>> plans = Docs.maps(project, "plans");
        resetView(n -> {
            n.project = project;
            n.path = Docs.str(r, "path");
            n.dirty = false;
            n.activePlanId = plans.isEmpty() ? null : Docs.str(plans.get(0), "id");
            n.recent = r.get("recent") != null ? Docs.maps(r, "recent") : s.recent;
        });
        toasts.success("Opened \"" + Docs.str(project, "name") + "\"");
        if (r.get("notices") != null) {
            for (Object n : Docs.list(r, "notices")) {
                toasts.info(String.valueOf(n));
            }
        }
    }

    /**
     * Open a project: by path (recent list), through the backend's file dialog (path null, when
     * the backend has one), or from a file the user chooses in the window.
     */
    public Promise<Void> openProject(String path) {
        if (state.job != null) {
            toasts.error("Cancel the running optimization first.");
            return done(null);
        }
        return confirmDiscard("Opening another project").thenAsync(ok -> {
            if (!ok) {
                return done(null);
            }
            if (path == null && !state.desktop) {
                return pickFile(".warehousecube,application/json").thenAsync(file -> file != null ? openProjectFile(file, true) : done(null));
            }
            set(s -> s.busy = "Opening…");
            return api.projectOpen(path).<Void>then(r -> {
                adoptOpened(r);
                return null;
            }).rescue(e -> {
                toasts.error(errorText(e));
                return null;
            }).finallyDo(() -> set(s -> s.busy = null));
        });
    }

    public Promise<Void> openProjectFile(FileRef file) {
        return openProjectFile(file, false);
    }

    /** Open a project from a file's content. {@code confirmed}: the user was already asked about unsaved changes. */
    public Promise<Void> openProjectFile(FileRef file, boolean confirmed) {
        if (state.job != null) {
            toasts.error("Cancel the running optimization first.");
            return done(null);
        }
        Promise<Boolean> go = confirmed ? done(true) : confirmDiscard("Opening another project");
        return go.thenAsync(ok -> {
            if (!ok) {
                return done(null);
            }
            set(s -> s.busy = "Opening…");
            return api.fileToBase64(file).thenAsync(data -> api.projectOpenBytes(file.name(), data)).<Void>then(r -> {
                adoptOpened(r);
                return null;
            }).rescue(e -> {
                toasts.error(errorText(e));
                return null;
            }).finallyDo(() -> set(s -> s.busy = null));
        });
    }

    /** Let the user choose one file: see {@link Host#pickFile}. */
    public Promise<FileRef> pickFile(String accept) {
        return host.pickFile(accept);
    }

    private Promise<Boolean> confirmInvalid(String what) {
        int bad = 0;
        for (Map<String, Object> p : Docs.maps(state.project, "plans")) {
            if (!com.warehousecube.util.Py.truthy(p.get("valid"))) {
                bad++;
            }
        }
        if (bad == 0) {
            return done(true);
        }
        return ask("This plan is INVALID",
                (bad == 1 ? "A plan" : bad + " plans") + " in this project did not pass the checks and must not be used for loading. "
                        + what + " anyway? It stays marked as invalid.",
                what + " anyway", true);
    }

    public Promise<Boolean> saveProject() {
        return saveProject(false);
    }

    /** Save the project to its file, or to a file the user chooses ({@code saveAs}, or no file yet). Settles with whether it was saved. */
    public Promise<Boolean> saveProject(boolean saveAs) {
        AppState s = state;
        return confirmInvalid("Save").thenAsync(ok -> {
            if (!ok) {
                return done(false);
            }
            set(n -> n.busy = "Saving…");
            return api.projectSave(s.project, saveAs ? null : s.path).then(r -> {
                if (com.warehousecube.util.Py.truthy(r.get("cancelled"))) {
                    return false;
                }
                String download = Docs.str(r, "download");
                if (download != null && !download.isEmpty() && !s.desktop) {
                    host.download(download);
                }
                String saved = Docs.str(r, "saved");
                set(n -> {
                    n.path = saved != null ? saved : s.path;
                    n.dirty = state.project != s.project;
                    n.recent = r.get("recent") != null ? Docs.maps(r, "recent") : state.recent;
                });
                toasts.success("Project saved", saved);
                return true;
            }).rescue(e -> {
                toasts.error(errorText(e));
                return false;
            }).finallyDo(() -> set(n -> n.busy = null));
        });
    }

    /** Take a project off the recent list. */
    public Promise<Void> removeRecent(String path) {
        return api.recentRemove(path).<Void>then(r -> {
            List<Map<String, Object>> recent = Docs.maps(r, "recent");
            set(s -> s.recent = recent);
            return null;
        }).rescue(e -> {
            toasts.error(errorText(e));
            return null;
        });
    }

    // ------------------------------------------------------------------ exports

    /** A picture of every plan's trailer, taken from the 3D view with the whole load shown. */
    private Promise<Map<String, Object>> pictures(List<String> planIds) {
        AppState before = state;
        Map<String, Object> images = new LinkedHashMap<>();
        Promise<Void> chain = done(null);
        for (String id : planIds) {
            chain = chain.thenAsync(x -> {
                String mode = "adjust".equals(state.mode) && id.equals(before.activePlanId) ? "adjust" : "view";
                set(s -> {
                    s.activePlanId = id;
                    s.selected = null;
                    s.upTo = null;
                    s.playing = false;
                    s.mode = mode;
                });
                return Capture.nextFrames(loop, 3).then(y -> {
                    String image = Capture.capture();
                    if (image != null && !image.isEmpty()) {
                        images.put(id, image);
                    }
                    return null;
                });
            });
        }
        return chain.then(x -> {
            set(s -> {
                s.activePlanId = before.activePlanId;
                s.selected = before.selected;
                s.upTo = before.upTo;
                s.mode = before.mode;
                s.adjust = before.adjust;
            });
            return images;
        });
    }

    /** Export the plans: {@code kind} is "pdf", "xlsx", "csv" or "png" (a picture of the plan on screen). */
    public Promise<Void> exportPlans(String kind) {
        AppState s = state;
        Map<String, Object> plan = activePlan(s);
        if (plan == null) {
            return done(null);
        }
        Promise<Boolean> go = s.outdated
                ? ask("The plan is outdated", "Freight, truck or settings changed after this plan was made. The export would describe the old plan. Export anyway?", "Export anyway")
                : done(true);
        return go.thenAsync(ok -> ok ? confirmInvalid("Export") : done(false)).thenAsync(ok -> {
            if (!ok) {
                return done(null);
            }
            set(n -> n.busy = "Exporting…");
            Map<String, Object> project = state.project;
            List<String> ids = new ArrayList<>();
            for (Map<String, Object> p : Docs.maps(project, "plans")) {
                ids.add(Docs.str(p, "id"));
            }
            Promise<Void> work;
            String planId = Docs.str(plan, "id");
            if ("png".equals(kind)) {
                work = pictures(List.of(planId)).thenAsync(images -> {
                    String image = (String) images.get(planId);
                    if (image == null) {
                        throw new IllegalStateException("The 3D view is not available, so there is no picture to save.");
                    }
                    String name = Docs.str(project, "name");
                    Double load = Docs.num(plan, "load_number");
                    return api.exportPng(image, (name == null || name.isEmpty() ? "load" : name) + "-truck-" + (load == null ? "undefined" : Js.str(load)));
                }).then(r -> {
                    announce(r, "Image");
                    return null;
                });
            } else {
                Map<String, Object> args = Docs.of("project", project, "plan_ids", null, "units", project.get("units"));
                if ("pdf".equals(kind)) {
                    work = pictures(ids).thenAsync(images -> api.exportPdf(Docs.with(args, "images", images))).then(r -> {
                        announce(r, "PDF report");
                        return null;
                    });
                } else if ("xlsx".equals(kind)) {
                    work = api.exportXlsx(args).then(r -> {
                        announce(r, "Excel report");
                        return null;
                    });
                } else {
                    work = api.exportCsv(args).then(r -> {
                        announce(r, "CSV assignment");
                        return null;
                    });
                }
            }
            return work.rescue(e -> {
                toasts.error(errorText(e));
                return null;
            }).finallyDo(() -> set(n -> n.busy = null));
        });
    }

    private void printDocument(String html) {
        try {
            host.print(html);
        } catch (Throwable e) {
            toasts.error("Printing could not start: " + errorText(e));
        }
    }

    /** Loading instructions on paper: the backend writes the page, the window prints it. */
    public Promise<Void> printInstructions(boolean allPlans) {
        AppState s = state;
        Map<String, Object> plan = activePlan(s);
        if (plan == null) {
            return done(null);
        }
        return confirmInvalid("Print").thenAsync(ok -> {
            if (!ok) {
                return done(null);
            }
            set(n -> n.busy = "Preparing the printout…");
            List<String> ids = new ArrayList<>();
            if (allPlans) {
                for (Map<String, Object> p : Docs.maps(s.project, "plans")) {
                    ids.add(Docs.str(p, "id"));
                }
            } else {
                ids.add(Docs.str(plan, "id"));
            }
            return pictures(ids)
                    .thenAsync(images -> api.printHtml(Docs.of("project", state.project, "plan_ids", ids, "units", s.project.get("units"), "images", images)))
                    .<Void>then(r -> {
                        printDocument(Docs.str(r, "html"));
                        return null;
                    }).rescue(e -> {
                        toasts.error(errorText(e));
                        return null;
                    }).finallyDo(() -> set(n -> n.busy = null));
        });
    }

    /** Save the empty freight template: {@code format} is "xlsx" or "csv". */
    public Promise<Void> downloadTemplate(String format) {
        String length = lengthUnit(state);
        return api.template("in".equals(length) || "ft".equals(length) ? "imperial" : "metric", format).<Void>then(r -> {
            announce(r, "Template");
            return null;
        }).rescue(e -> {
            toasts.error(errorText(e));
            return null;
        });
    }

    /** A file dropped on the window or chosen with the Import button. */
    public void takeFile(FileRef file) {
        String name = file.name().toLowerCase(Locale.ROOT);
        if (name.endsWith(".warehousecube")) {
            openProjectFile(file);
            return;
        }
        if (name.endsWith(".xlsx") || name.endsWith(".xls") || name.endsWith(".csv")) {
            if (state.job != null) {
                toasts.error("Cancel the running optimization first.");
                return;
            }
            openDialog("import", file);
            return;
        }
        toasts.error("\"" + file.name() + "\" is not a file this application reads.", "Freight: .xlsx, .xls or .csv. Project: .warehousecube.");
    }

    /** A name not used yet: see {@link Project#uniqueName}. */
    public static String uniqueName(String wanted, List<String> taken) {
        return Project.uniqueName(wanted, taken);
    }

    /** Let the user choose a freight file or a project file and take it. */
    public Promise<Void> chooseImportFile() {
        return pickFile(".xlsx,.xls,.csv,.warehousecube").then(file -> {
            if (file != null) {
                takeFile(file);
            }
            return null;
        });
    }

    private boolean dirtyWatched;

    /** The backend is asked before the window closes while there are unsaved changes: keep it told. */
    private void watchDirty() {
        if (dirtyWatched) {
            return;
        }
        dirtyWatched = true;
        boolean[] last = {state.dirty};
        api.setDirty(last[0]).rescue(e -> null);
        subscribe((s, before) -> {
            if (s.dirty == last[0]) {
                return;
            }
            last[0] = s.dirty;
            api.setDirty(last[0]).rescue(e -> null);
        });
    }

    // ------------------------------------------- packing status, pallets, consolidation, pallet loading
    // The rules live in the backend. Every change is one action sent with the project; the answer
    // is the changed part of the project and everything the screen shows about it.

    /** Open a section of the window. Every section but "truck" asks the backend for the pallet figures. */
    public void setSection(String section) {
        if (state.section.equals(section)) {
            return;
        }
        set(s -> s.section = section);
        if (!"truck".equals(section)) {
            whRefresh();
        }
    }

    public void selectPallet(String label) {
        set(s -> s.palletLabel = label);
    }

    public void selectConsolidation(String id) {
        set(s -> s.consolidationId = id);
    }

    /** The project the warehouse figures on screen were worked out for. */
    private Map<String, Object> whFor;
    private int whRun;
    private Loop.Cancel whTimer;

    private static boolean sameLine(Map<String, Object> a, Map<String, Object> b) {
        return Js.stringify(a).equals(Js.stringify(b));
    }

    private void adoptWh(Map<String, Object> answer, boolean dirty, boolean takeLines) {
        AppState s = state;
        Map<String, Object> patch = Docs.map(answer, "project");
        List<Map<String, Object>> lines = Docs.maps(s.project, "lines");
        boolean linesChanged = false;
        if (takeLines) {
            Map<Object, Map<String, Object>> old = new HashMap<>();
            for (Map<String, Object> l : lines) {
                old.put(l.get("id"), l);
            }
            // unchanged records keep their identity, so tables and checks do not start over
            List<Map<String, Object>> next = new ArrayList<>();
            for (Map<String, Object> l : Docs.maps(patch, "lines")) {
                Map<String, Object> o = old.get(l.get("id"));
                next.add(o != null && sameLine(o, l) ? o : l);
            }
            linesChanged = next.size() != lines.size();
            for (int i = 0; !linesChanged && i < next.size(); i++) {
                linesChanged = next.get(i) != lines.get(i);
            }
            if (linesChanged) {
                lines = next;
            }
        }
        Map<String, Object> project = Docs.with(s.project, "lines", lines, "pallets", patch.get("pallets"),
                "pallet_settings", patch.get("pallet_settings"), "consolidations", patch.get("consolidations"), "load", patch.get("load"));
        whFor = project;
        Map<String, Object> data = Docs.of("views", answer.get("views"), "totals", answer.get("totals"), "orders", answer.get("orders"),
                "review", answer.get("review"), "results", answer.get("results"));
        boolean changed = linesChanged;
        set(n -> {
            n.project = project;
            n.wh = data;
            n.whError = null;
            n.dirty = s.dirty || dirty;
            n.outdated = changed && !Docs.list(project, "plans").isEmpty() ? true : s.outdated;
        });
        if (linesChanged) {
            scheduleChecks(true, false, true);
        }
    }

    /** Ask the backend what it makes of the project as it is now (estimates, statuses, totals). */
    public Promise<Void> whRefresh() {
        int run = ++whRun;
        Map<String, Object> asked = state.project;
        return api.whState(Api.whProject(asked)).<Void>then(answer -> {
            if (run != whRun) {
                return null;
            }
            if (state.project != asked) {
                scheduleWh();                         // edited meanwhile: ask again
                return null;
            }
            adoptWh(answer, false, false);
            return null;
        }).rescue(e -> {
            if (run == whRun) {
                set(s -> s.whError = errorText(e));
            }
            return null;
        });
    }

    private void scheduleWh() {
        if (whTimer != null) {
            whTimer.cancel();
        }
        whTimer = loop.later(200, () -> {
            if (!"truck".equals(state.section) && !state.whBusy) {
                whRefresh();
            }
        });
    }

    private boolean whWatched;

    private void watchWarehouse() {
        if (whWatched) {
            return;
        }
        whWatched = true;
        subscribe((s, before) -> {
            if (s.project == before.project || s.project == whFor) {
                return;
            }
            Map<String, Object> a = s.project;
            Map<String, Object> b = before.project;
            if (a.get("lines") != b.get("lines") || a.get("pallets") != b.get("pallets") || a.get("trucks") != b.get("trucks")
                    || !Docs.same(a.get("active_truck_id"), b.get("active_truck_id"))
                    || a.get("pallet_settings") != b.get("pallet_settings") || a.get("load") != b.get("load")
                    || a.get("consolidations") != b.get("consolidations") || a.get("settings") != b.get("settings")) {
                whFor = null;
                if (!"truck".equals(s.section)) {
                    scheduleWh();
                }
            }
        });
    }

    private Promise<Object> whQueue;
    private int whWaiting;

    /**
     * Carry out one pallet action ({@code {type: ..., ...}}). Settles with whether it was done;
     * a refusal is shown to the user as it is. Actions are carried out one at a time, in the
     * order asked: each starts from the project the one before left.
     */
    public Promise<Boolean> whAct(Map<String, Object> action) {
        return whAct(action, false);
    }

    /** {@code quiet}: do not show the backend's message when the action was done. */
    public Promise<Boolean> whAct(Map<String, Object> action, boolean quiet) {
        return whAct(action, quiet, null);
    }

    /** How a pallet action ended, for a caller that says so itself: done or not, and the backend's message or the reason of the refusal. */
    public record WhOutcome(boolean done, String message) {
    }

    /**
     * Carry out one pallet action for a caller outside the window (the loader's phone). It goes
     * the same way as {@link #whAct(Map)}: in the same queue, through the same call, into the
     * same state. The backend's message is shown in the window as always; a refusal is not
     * shown there but handed back, so that the caller can show it where the action was asked for.
     */
    public Promise<WhOutcome> whActTold(Map<String, Object> action) {
        String[] said = {null};
        return whAct(action, false, words -> said[0] = words).then(done -> new WhOutcome(done, said[0]));
    }

    /** {@code told} (may be null): receives the message of the action, or the reason it was not done instead of a toast. */
    private Promise<Boolean> whAct(Map<String, Object> action, boolean quiet, Consumer<String> told) {
        whWaiting++;
        set(s -> s.whBusy = true);
        if (whQueue == null) {
            whQueue = done(null);
        }
        Promise<Boolean> run = whQueue.thenAsync(x -> whActNow(action, quiet, told)).finallyDo(() -> {
            whWaiting--;
            set(s -> s.whBusy = whWaiting > 0);
            if (whWaiting == 0 && state.project != whFor) {
                scheduleWh();
            }
        });
        whQueue = run.<Object>then(b -> b).rescue(e -> false);
        return run;
    }

    /** A pallet action was not done: said in the window, or to the caller that asked to be told. */
    private void notDone(Consumer<String> told, String why) {
        if (told != null) {
            told.accept(why);
        } else {
            toasts.error(why);
        }
    }

    private Promise<Boolean> whActNow(Map<String, Object> action, boolean quiet, Consumer<String> told) {
        if (state.whJob != null) {
            notDone(told, "Wait for the running calculation to finish, or cancel it.");
            return done(false);
        }
        Map<String, Object> asked = state.project;
        whRun++;
        return api.whApply(Api.whProject(asked), action).then(answer -> {
            if (state.project != asked) {
                notDone(told, "The project changed while this was being done. Try again.");
                return false;
            }
            adoptWh(answer, true, true);
            String message = Docs.str(answer, "message");
            if (message != null && !message.isEmpty() && !quiet) {
                toasts.success(message);
            }
            if (told != null) {
                told.accept(message);
            }
            return true;
        }).rescue(e -> {
            notDone(told, errorText(e));
            return false;
        });
    }

    /**
     * Bring an imported file with packing or pallet columns into the project. {@code mode} is
     * "replace" or "update". Settles with the backend's message; fails with the backend's refusal.
     */
    public Promise<String> importWarehouse(List<Map<String, Object>> lines, List<Map<String, Object>> pallets, String mode, Map<String, Object> info) {
        Map<String, Object> asked = state.project;
        whRun++;
        return api.whImport(Api.whProject(asked), lines, pallets, mode).then(answer -> {
            set(s -> s.project = Docs.with(state.project, "import_info", info));
            adoptWh(answer, true, true);
            String message = Docs.str(answer, "message");
            return message != null ? message : "Imported.";
        });
    }

    private void finishWhJob(WhJob job, Map<String, Object> status) {
        Map<String, Object> result = Docs.map(status, "result");
        if ("error".equals(status.get("state"))) {
            set(s -> s.whJob = null);
            toasts.error(orText(Docs.str(status, "error"), "The calculation failed."));
            return;
        }
        if ("cancelled".equals(status.get("state")) || (result != null && com.warehousecube.util.Py.truthy(result.get("cancelled")))
                || result == null || result.get("project") == null) {
            set(s -> s.whJob = null);
            toasts.info(orText(Docs.str(result, "message"), "Cancelled. Nothing was changed."));
            return;
        }
        AppState s = state;
        Map<String, Object> project = Docs.merge(s.project, Docs.map(result, "project"));
        boolean consolidate = "consolidate".equals(job.kind());
        String planId = Docs.str(result, "plan_id");
        set(n -> {
            n.project = project;
            n.dirty = true;
            n.whJob = null;
            n.consolidationId = consolidate ? (planId != null ? planId : s.consolidationId) : s.consolidationId;
        });
        String message = Docs.str(result, "message");
        if (message != null && !message.isEmpty()) {
            toasts.success(consolidate ? "Consolidation proposed" : "Loading plan ready for review", message);
        }
        whRefresh();
    }

    private void pollWh(String jobId) {
        Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            WhJob job = state.whJob;
            if (job == null || !job.id().equals(jobId)) {
                return;
            }
            api.jobStatus(jobId).<Void>then(status -> {
                WhJob now = state.whJob;
                if (now == null || !now.id().equals(jobId)) {
                    return null;
                }
                if ("running".equals(status.get("state"))) {
                    set(s -> s.whJob = now.withStatus(status));
                    loop.later(300, tick[0]);
                } else {
                    finishWhJob(now, status);
                }
                return null;
            }).rescue(e -> {
                set(s -> s.whJob = null);
                toasts.error(errorText(e));
                return null;
            });
        };
        loop.later(150, tick[0]);
    }

    /**
     * Start a calculation that may take a while: a pallet loading plan ("load_plan") or a
     * consolidation ("consolidate"). {@code request}: what the calculation is asked for, or null.
     */
    public Promise<Void> startWhJob(String kind, Map<String, Object> request) {
        AppState s = state;
        if (s.job != null) {
            toasts.error("Cancel the running optimization first.");
            return done(null);
        }
        if (s.whJob != null) {
            return done(null);
        }
        set(n -> n.whJob = new WhJob("", kind, null, false));
        // changes still on their way are part of what is planned
        Promise<Object> queue = whQueue == null ? done(null) : whQueue;
        return queue.thenAsync(x -> api.whJobStart(kind, Api.whProject(state.project), request == null ? Docs.of() : request)).<Void>then(r -> {
            String jobId = Docs.str(r, "job_id");
            set(n -> n.whJob = new WhJob(jobId, kind, null, false));
            pollWh(jobId);
            return null;
        }).rescue(e -> {
            set(n -> n.whJob = null);
            toasts.error(errorText(e));
            return null;
        });
    }

    public Promise<Void> startWhJob(String kind) {
        return startWhJob(kind, null);
    }

    public Promise<Void> cancelWhJob() {
        WhJob job = state.whJob;
        if (job == null || job.id().isEmpty() || job.cancelling()) {
            return done(null);
        }
        set(s -> s.whJob = job.withCancelling(true));
        return api.jobCancel(job.id()).<Void>then(r -> null).rescue(e -> {
            toasts.error(errorText(e));
            return null;
        });
    }

    /**
     * Print pallet papers: {@code what} is "labels", "loading" or "transfers"; {@code extra}
     * optionally names the labels (a list under "labels") or the consolidation ("id"), or is null.
     */
    public Promise<Void> printPallets(String what, Map<String, Object> extra) {
        AppState s = state;
        set(n -> n.busy = "Preparing the printout…");
        return api.printPallets(Api.whProject(s.project), what, units(s), extra).<Void>then(r -> {
            printDocument(Docs.str(r, "html"));
            return null;
        }).rescue(e -> {
            toasts.error(errorText(e));
            return null;
        }).finallyDo(() -> set(n -> n.busy = null));
    }

    public Promise<Void> printPallets(String what) {
        return printPallets(what, null);
    }

    public Promise<Void> exportPallets() {
        AppState s = state;
        set(n -> n.busy = "Writing the workbook…");
        return api.exportPalletsXlsx(Api.whProject(s.project), units(s)).<Void>then(r -> {
            announce(r, "Pallet workbook");
            return null;
        }).rescue(e -> {
            toasts.error(errorText(e));
            return null;
        }).finallyDo(() -> set(n -> n.busy = null));
    }
}
