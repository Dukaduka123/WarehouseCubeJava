package com.warehousecube.ui.wh;

import com.warehousecube.app.Backend;
import com.warehousecube.ui.MainApp;
import com.warehousecube.ui.dev.DevMain;
import com.warehousecube.ui.dev.HttpBackend;
import com.warehousecube.ui.dev.Snapshot;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.Store;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Labeled;
import javafx.scene.control.Slider;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;
import javafx.scene.text.Text;
import javafx.util.Duration;

/**
 * Starts the window against the development server and drives the pallet workflow the way a
 * user does: a manifest with pallet labels, packing statuses, the Pallets section (list,
 * search, filter, detail, measuring, Optimize Pallet, contents, exceptions, deleting,
 * simulated picking), Consolidation with every strategy (boxes moved, and whole pallets
 * stacked and banded), the Load Planner in both modes with versions and replanning, Loading
 * Mode (stepping, scanning, out-of-order refusal, a banded stack as one move, an actual
 * position, unloading) and Results. Prints one line per check and exits with 0 when all of
 * them held.
 *
 * <pre>
 * -Dwarehousecube.port=8795        the development server
 * -Dwarehousecube.examples=DIR     the folder with frontend/e2e/fixtures/
 * -Dwarehousecube.snapshots=DIR    where pictures of the stages are written
 * -Dwarehousecube.window=1280x720  the size of the window
 * -Dwhcheck.theme=dark             the theme to run in
 * -Dwhcheck.tag=large              a word added to the names of the pictures
 * </pre>
 */
public final class WhCheck {
    private static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());
    private static final List<String> PARAMS = Collections.synchronizedList(new ArrayList<>());

    private record Step(String name, Runnable action, BooleanSupplier until) {
    }

    private static final List<Step> STEPS = new ArrayList<>();
    private static final List<String> PRINTS = java.util.Collections.synchronizedList(new ArrayList<>());
    private static final List<String> EXPORTS = java.util.Collections.synchronizedList(new ArrayList<>());
    private static int failures;
    private static int checks;
    private static MainApp app;
    private static Store store;
    private static Scene scene;
    private static Path examples;
    private static Path work;

    private WhCheck() {
    }

    public static void main(String[] args) throws Exception {
        if (System.getProperty("warehousecube.window") == null) {
            System.setProperty("warehousecube.window", "1280x720");
        }
        System.setProperty("warehousecube.downloads", DevMain.base());
        examples = Path.of(System.getProperty("warehousecube.examples", "../WarehouseCubeApp"));
        work = Path.of(System.getProperty("warehousecube.snapshots", "target-wh/snapshots")).toAbsolutePath();
        Files.createDirectories(work);
        Backend real = new HttpBackend(DevMain.base());
        Backend backend = (method, params) -> {
            CALLS.add(method);
            PARAMS.add(method + " " + (params.length() > 200000 ? params.substring(params.length() - 4000) : params));
            if ("print_pallets".equals(method)) {
                // the page the backend writes is kept and read here; no browser window is opened to print it
                PRINTS.add(real.call(method, params));
                throw new IllegalStateException("The check keeps the printout and does not print it");
            }
            if ("export_pallets_xlsx".equals(method)) {
                // the workbook is fetched and looked at here; the window is not asked to save it, which would open a file dialog
                String answer = real.call(method, params);
                EXPORTS.add(fetched(answer));
                return answer.replace("\"download\"", "\"download_kept\"");
            }
            return real.call(method, params);
        };
        MainApp.onReady(a -> waitFor(() -> a.store().get().boot() != null || a.store().get().bootError() != null, () -> {
            app = a;
            store = a.store();
            scene = a.stage().getScene();
            WhScript.script();
            run(0);
        }));
        MainApp.launchWith(backend, new String[0]);
        System.out.println(checks + " checks, " + (failures == 0 ? "ALL CHECKS PASSED" : failures + " CHECK(S) FAILED"));
        System.exit(failures == 0 ? 0 : 1);
    }

    static Store store() {
        return store;
    }

    static Scene scene() {
        return scene;
    }

    static Path examples() {
        return examples;
    }

    // ------------------------------------------------------------------ the steps

    static void act(String name, Runnable action, BooleanSupplier until) {
        STEPS.add(new Step(name, action, until));
    }

    private static void run(int at) {
        if (at >= STEPS.size()) {
            return;
        }
        Step step = STEPS.get(at);
        try {
            // what was built a moment ago is laid out first, so that everything on screen can be found
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            step.action().run();
        } catch (Throwable t) {
            failures++;
            System.out.println("FAILED  step \"" + step.name() + "\" threw " + t);
            t.printStackTrace(System.out);
        }
        await(step, System.nanoTime(), () -> pause(180, () -> run(at + 1)));
    }

    private static void await(Step step, long since, Runnable then) {
        pause(60, () -> {
            boolean ok;
            try {
                ok = step.until().getAsBoolean();
            } catch (Throwable t) {
                ok = false;
            }
            if (ok) {
                then.run();
            } else if (System.nanoTime() - since > 90_000_000_000L) {
                failures++;
                checks++;
                System.out.println("FAILED  nothing came of: " + step.name());
                snap("failed-" + step.name().replaceAll("[^a-z0-9]+", "-"));
                then.run();
            } else {
                await(step, since, then);
            }
        });
    }

    private static void pause(long millis, Runnable then) {
        PauseTransition p = new PauseTransition(Duration.millis(millis));
        p.setOnFinished(e -> then.run());
        p.play();
    }

    private static void waitFor(BooleanSupplier ready, Runnable then) {
        pause(150, () -> {
            if (ready.getAsBoolean()) {
                then.run();
            } else {
                waitFor(ready, then);
            }
        });
    }

    static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failures++;
        }
        System.out.println((ok ? "ok      " : "FAILED  ") + what);
    }

    static void say(String words) {
        System.out.println("        (" + words + ")");
    }

    // ------------------------------------------------------------------ the hands and eyes

    static void snap(String name) {
        String theme = System.getProperty("whcheck.theme");
        String tag = System.getProperty("whcheck.tag");
        Snapshot.write(scene, work.resolve("wh-" + name + (tag == null ? "" : "-" + tag) + (theme == null ? "" : "-" + theme) + ".png"));
    }

    static void pick(Path file) {
        System.setProperty("warehousecube.pick", file.toAbsolutePath().toString());
    }

    /** The dialog on top, or the whole window: what the user can reach. */
    private static Node reach() {
        for (String dialog : List.of("confirm-dialog", "import-dialog", "freight-dialog")) {
            for (Node n : Tid.findAll(scene, dialog)) {
                if (Tid.isShown(n)) {
                    return n;
                }
            }
        }
        return scene.getRoot();
    }

    static Node find(String id) {
        Node best = null;
        for (Node n : Tid.findAll(reach(), id)) {
            if (Tid.isShown(n)) {
                best = n;
                break;
            }
        }
        for (Node n : best == null ? Tid.findAll(scene, id) : List.<Node>of()) {
            if (Tid.isShown(n)) {
                best = n;
                break;
            }
        }
        if (best == null) {
            throw new IllegalStateException("Nothing on screen has the test identifier " + id);
        }
        return best;
    }

    static boolean shown(String id) {
        for (Node n : Tid.findAll(scene, id)) {
            if (Tid.isShown(n)) {
                return true;
            }
        }
        return false;
    }

    static boolean disabled(String id) {
        return find(id).isDisabled();
    }

    static void click(String id) {
        click(find(id), id);
    }

    static void click(Node node, String what) {
        if (node.isDisabled()) {
            throw new IllegalStateException(what + " is disabled");
        }
        if (node instanceof ButtonBase b) {
            b.fire();
        } else if (node instanceof Region r && r.getStyleClass().contains("wh-press")) {
            Press.fire(r);
        } else {
            Snapshot.click(node);
        }
    }

    static void key(Node target, KeyCode code) {
        Event.fireEvent(target, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false));
    }

    static void type(String id, String text) {
        TextInputControl field = (TextInputControl) find(id);
        field.requestFocus();
        field.setText(text);
    }

    static void enter(String id) {
        key(find(id), KeyCode.ENTER);
    }

    static String value(String id) {
        return ((TextInputControl) find(id)).getText();
    }

    static NativeSelect select(String id) {
        return (NativeSelect) find(id);
    }

    static void choose(String id, String value) {
        choose(select(id), value);
    }

    static void choose(NativeSelect s, String value) {
        for (NativeSelect.Option o : s.getItems()) {
            if (o.value().equals(value)) {
                s.getSelectionModel().select(o);
                return;
            }
        }
        throw new IllegalStateException("The list does not offer " + value);
    }

    static List<String> optionLabels(String id) {
        List<String> out = new ArrayList<>();
        for (NativeSelect.Option o : select(id).getItems()) {
            out.add(o.label());
        }
        return out;
    }

    static List<String> optionValues(String id) {
        List<String> out = new ArrayList<>();
        for (NativeSelect.Option o : select(id).getItems()) {
            out.add(o.value());
        }
        return out;
    }

    static void setChecked(String id, boolean on) {
        setChecked((CheckBox) find(id), on);
    }

    static void setChecked(CheckBox box, boolean on) {
        if (box.isSelected() != on) {
            box.fire();
        }
    }

    static boolean checked(CheckBox box) {
        return box.isSelected();
    }

    static boolean checked(String id) {
        return ((CheckBox) find(id)).isSelected();
    }

    static void slide(String id, double value) {
        Slider slider = (Slider) find(id);
        slider.requestFocus();
        slider.setValue(value);
    }

    /** The nodes on screen with a test identifier, from the top down. */
    static List<Node> rows(String id) {
        List<Node> out = new ArrayList<>();
        for (Node n : Tid.findAll(scene, id)) {
            if (Tid.isShown(n)) {
                out.add(n);
            }
        }
        out.sort(Comparator.comparingDouble(n -> n.localToScene(0, 0).getY()));
        return out;
    }

    static Node rowWith(String id, String words) {
        for (Node n : rows(id)) {
            if (text(n).contains(words)) {
                return n;
            }
        }
        throw new IllegalStateException("No row " + id + " with " + words);
    }

    static ButtonBase buttonNamed(String within, String words) {
        Node root = within == null ? scene.getRoot() : find(within);
        for (Node n : all(root, ButtonBase.class)) {
            if (Tid.isShown(n) && (text(n).equals(words) || words.equals(n.getAccessibleText()))) {
                return (ButtonBase) n;
            }
        }
        return null;
    }

    static List<Node> all(Node root, Class<?> type) {
        List<Node> out = new ArrayList<>();
        collect(root, type, out);
        return out;
    }

    private static void collect(Node node, Class<?> type, List<Node> out) {
        if (type.isInstance(node)) {
            out.add(node);
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                collect(child, type, out);
            }
        }
    }

    static String text(String id) {
        return text(find(id));
    }

    static String textOfScene() {
        return text(scene.getRoot());
    }

    /** The words on a node, in the order of the tree: labels, buttons, fields. */
    static String text(Node node) {
        StringBuilder sb = new StringBuilder();
        words(node, sb);
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    private static void words(Node node, StringBuilder sb) {
        if (!node.isVisible()) {
            return;
        }
        if (node instanceof Labeled l) {
            if (l.getText() != null && !l.getText().isEmpty()) {
                sb.append(l.getText()).append(' ');
            }
            if (l.getGraphic() != null) {
                words(l.getGraphic(), sb);
            }
            return;
        }
        if (node instanceof TextInputControl t) {
            sb.append(t.getText()).append(' ');
            return;
        }
        if (node instanceof NativeSelect s) {
            NativeSelect.Option o = s.getValue();
            sb.append(o == null ? "" : o.label()).append(' ');
            return;
        }
        if (node instanceof Text t) {
            sb.append(t.getText());
            if (!(node.getParent() instanceof javafx.scene.text.TextFlow)) {
                sb.append(' ');
            }
            return;
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                words(child, sb);
            }
            if (node instanceof javafx.scene.text.TextFlow) {
                sb.append(' ');
            }
        }
    }

    static Map<String, Object> project() {
        return store.get().project();
    }

    static List<Map<String, Object>> pallets() {
        return Docs.maps(project(), "pallets");
    }

    static Map<String, Object> palletNamed(String label) {
        return Docs.byKey(pallets(), "label", label);
    }

    static Map<String, Object> viewNamed(String label) {
        return Docs.byKey(Docs.maps(store.get().wh(), "views"), "label", label);
    }

    static boolean idle() {
        return store.get().whJob() == null && !store.get().whBusy() && store.get().busy() == null;
    }

    static boolean toast(String title) {
        return store.toasts().history().stream().anyMatch(t -> title.equals(t.title()));
    }

    static boolean toastContaining(String words) {
        return store.toasts().history().stream().anyMatch(t -> (t.title() != null && t.title().contains(words))
                || (t.description() != null && t.description().contains(words)));
    }

    static String lastToast() {
        List<com.warehousecube.ui.state.Toasts.Toast> all = store.toasts().history();
        return all.isEmpty() ? "" : all.get(all.size() - 1).title() + " | " + all.get(all.size() - 1).description();
    }

    /** What the backend offers for download in an answer: "xlsx" and its size when it is a workbook, else what was wrong. */
    private static String fetched(String answer) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"download\"\\s*:\\s*\"([^\"]+)\"").matcher(answer);
        if (!m.find()) {
            return "no download in " + answer;
        }
        String address = (m.group(1).startsWith("http") ? m.group(1) : DevMain.base() + m.group(1)).replace(" ", "%20");
        try {
            java.net.http.HttpResponse<byte[]> got = java.net.http.HttpClient.newHttpClient().send(
                    java.net.http.HttpRequest.newBuilder(java.net.URI.create(address)).GET().build(), java.net.http.HttpResponse.BodyHandlers.ofByteArray());
            byte[] bytes = got.body();
            boolean zip = bytes.length > 4 && bytes[0] == 'P' && bytes[1] == 'K';
            return got.statusCode() == 200 && zip && address.endsWith(".xlsx") ? "xlsx " + bytes.length : "status " + got.statusCode() + " for " + address;
        } catch (Exception e) {
            return "failed: " + e;
        }
    }

    /** The last workbook the backend wrote: "xlsx" and its size in bytes, or what went wrong; empty when none was asked for. */
    static String exported() {
        synchronized (EXPORTS) {
            return EXPORTS.isEmpty() ? "" : EXPORTS.get(EXPORTS.size() - 1);
        }
    }

    /** The last page the backend wrote for printing, as its answer; empty when none was asked for. */
    static String printed() {
        synchronized (PRINTS) {
            return PRINTS.isEmpty() ? "" : PRINTS.get(PRINTS.size() - 1);
        }
    }

    static int prints() {
        return PRINTS.size();
    }

    /** Take the notices off the screen and the keyboard out of the fields, so that a picture shows the screen itself. */
    static void quiet() {
        for (com.warehousecube.ui.state.Toasts.Toast t : store.toasts().history()) {
            store.toasts().dismiss(t.id());
        }
        scene.getRoot().requestFocus();
    }

    static void clearCalls() {
        CALLS.clear();
        PARAMS.clear();
    }

    static boolean called(String method) {
        return CALLS.contains(method);
    }

    static String lastParams(String method) {
        synchronized (PARAMS) {
            for (int i = PARAMS.size() - 1; i >= 0; i--) {
                if (PARAMS.get(i).startsWith(method + " ")) {
                    return PARAMS.get(i);
                }
            }
        }
        return "";
    }

    /** The action of the last pallet action sent to the backend, as its JSON text (the end of the request). */
    static String lastAction() {
        String p = lastParams("wh_apply");
        int at = p.lastIndexOf("\"action\"");
        return at < 0 ? "" : p.substring(at);
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    static void exit() {
        Platform.exit();
    }
}
