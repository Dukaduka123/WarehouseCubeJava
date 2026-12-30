package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.state.Store;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * "Scan box": the panel that waits for the size of a box from the app WarehouseCube Scan. It
 * stands inside the screen that asks for the size (the Freight dialog, a pallet of the Pallets
 * section) and is no dialog of its own.
 *
 * <p>While it is open, one {@link PhoneLink.ScanRequest} is open for what the user chose; the
 * phone link is switched on for it when it is off, and off again on closing when this panel
 * switched it on. What arrives is recorded by {@link PhoneLink}; the panel only says so.
 *
 * <pre>{@code
 * ScanPanel scan = new ScanPanel(store, "freight-scan");
 * button.onClick(() -> scan.open(List.of(ScanPanel.newLine())));
 * }</pre>
 */
public final class ScanPanel extends VBox {
    /**
     * One thing a scan can be for.
     *
     * @param kind   {@link PhoneState#SCAN_LINE}, {@link PhoneState#SCAN_NEW} or {@link PhoneState#SCAN_PALLET}
     * @param id     the identifier of the freight line or the label of the pallet; empty for a new line
     * @param title  what is measured, in a few words: what the phone is shown
     * @param choice what the panel calls it
     */
    public record Target(String kind, String id, String title, String choice) {
        String key() {
            return kind + ":" + id;
        }
    }

    /** A new freight line for every scan. */
    public static Target newLine() {
        return new Target(PhoneState.SCAN_NEW, "", "A new freight line", "A new freight line for every scan");
    }

    /** The length, width and height of one freight line; {@code title}: what the line is called ({@link PhoneLink#lineTitle}). */
    public static Target line(String id, String title) {
        return new Target(PhoneState.SCAN_LINE, id, title, "Fill in " + title);
    }

    /** The measured length, width and height of one pallet. */
    public static Target pallet(String label) {
        return new Target(PhoneState.SCAN_PALLET, label, label, "The measured size of " + label);
    }

    static final String NEED = "Needs the WarehouseCube Scan app on an Android phone with ARCore, on the same network as this computer "
            + "(the same Wi-Fi). See docs/scan-app.md.";
    static final String HOW = "Read this code in the app, or open the address in the phone's browser and tap Scan Box there.";
    static final String ON_FOR_THIS = "The loader's phone was switched on for this. Anyone on this network who has the address can use it "
            + "until it is switched off. Closing this panel switches it off.";
    static final String ON_BEFORE = "The loader's phone is on. Anyone on this network who has the address can use it until it is switched "
            + "off in Loading Mode. Closing this panel leaves it on.";
    static final String WAITING = "Waiting for the phone…";

    /** The side of the code in the panel, px. */
    private static final int CODE = 160;

    private final Store store;
    private final PhoneLink link;
    private final Label what = Ui.text("What the scan fills in", "text-xs font-medium text-muted-foreground");
    private final NativeSelect choice = new NativeSelect().label("What the scan fills in");
    private final Label only;
    private final Callout failed;
    private final ImageView code = new ImageView();
    private final StackPane codeBox = new StackPane(code);
    private final Input address = new Input().label("Address for the phone");
    private final Btn copy = new Btn("Copy", Lucide.COPY).size(Btn.Size.SM).variant(Btn.Variant.OUTLINE);
    private final Label who = Ui.wrapped("", "text-xs text-muted-foreground");
    private final Label state;
    private final Label result;
    private final Btn close = new Btn("Close").size(Btn.Size.SM).variant(Btn.Variant.OUTLINE);
    private final VBox shown = new VBox(10);

    private List<Target> targets = List.of();
    private PhoneLink.ScanRequest request;
    private boolean open;
    private boolean mine;
    private String drawn;
    private Runnable unChange;
    private Runnable unScan;
    private Consumer<Boolean> onOpenChange;

    /** {@code tid}: the test id of the panel and the start of the ids of what is in it ({@code tid + "-state"} and so on). */
    public ScanPanel(Store store, String tid) {
        super(10);
        this.store = store;
        this.link = PhoneLink.of(store);
        WhStyles.add(this);
        getStyleClass().add("wh-scan-panel");
        Tid.set(this, tid);
        setFillWidth(true);
        setMinWidth(0);

        only = Tid.set(Ui.wrapped("", "text-sm"), tid + "-target-text");
        choice.tid(tid + "-target");
        choice.setMaxWidth(Double.MAX_VALUE);
        choice.setMinWidth(0);
        choice.onChange(key -> {
            if (open && !mine) {
                ask();
            }
        });
        failed = new Callout(Tone.DANGER, "The phone cannot reach this computer").tid(tid + "-error");

        Tid.set(code, tid + "-qr");
        codeBox.getStyleClass().add("wh-phone-qr");
        codeBox.setMinSize(CODE + 8, CODE + 8);
        codeBox.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        HBox codeRow = new HBox(codeBox);
        codeRow.setAlignment(Pos.CENTER);
        address.tid(tid + "-url");
        address.setEditable(false);
        address.setMinWidth(0);
        copy.tid(tid + "-copy");
        copy.setMinWidth(Region.USE_PREF_SIZE);
        copy.onClick(() -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(address.getText());
            Clipboard.getSystemClipboard().setContent(content);
            store.toasts().success("Address copied");
        });
        HBox addressRow = new HBox(8, Ui.grow(address), copy);
        addressRow.setAlignment(Pos.CENTER_LEFT);
        state = Tid.set(Ui.wrapped("", "text-sm font-medium"), tid + "-state");
        result = Tid.set(Ui.wrapped("", "text-sm"), tid + "-result");
        shown.setFillWidth(true);
        // what arrived stands above the code: it is what the user looks for, and the panel may be higher than its place
        shown.getChildren().addAll(state, result, Ui.hline(), Ui.wrapped(HOW, "text-sm"), codeRow, addressRow, who,
                Ui.wrapped(PhonePanel.FIREWALL, "text-xs text-muted-foreground"));

        close.tid(tid + "-close");
        close.onClick(this::close);
        close.setMinWidth(Region.USE_PREF_SIZE);
        Label title = Ui.text("Scan box", "text-sm font-medium");
        title.setMaxWidth(Double.MAX_VALUE);
        HBox head = new HBox(8, Ui.grow(title), close);
        head.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(head, Ui.wrapped(NEED, "text-xs text-muted-foreground"), new VBox(4, what, choice, only), failed, shown);
        WhStyles.vis(this, false);

        // the screen it stands in went away: nothing is waited for any more
        sceneProperty().addListener((o, was, scene) -> {
            if (scene == null && open) {
                // a screen that only lays itself out anew takes its parts out and puts them back at once
                store.loop().post(() -> {
                    if (getScene() == null) {
                        close();
                    }
                });
            }
        });
    }

    public boolean isOpen() {
        return open;
    }

    /** The request the panel waits for; null while it is closed or the phone link could not be switched on. */
    public PhoneLink.ScanRequest request() {
        return request;
    }

    /** Be told when the panel was opened or closed. */
    public ScanPanel onOpenChange(Consumer<Boolean> listener) {
        onOpenChange = listener;
        return this;
    }

    /**
     * Open the panel: switch the phone link on when it is off and wait for a scan for the first
     * of {@code targets}. With more than one the user chooses.
     */
    public void open(List<Target> targets) {
        if (open || targets.isEmpty()) {
            targets(targets);
            return;
        }
        open = true;
        mine = true;
        try {
            link.startForScan();
        } finally {
            mine = false;
        }
        unChange = link.onChange(this::linkChanged);
        unScan = link.onScan(this::arrived);
        state.setText(WAITING);
        result.setText("");
        WhStyles.vis(result, false);
        this.targets = List.of();
        WhStyles.vis(this, true);
        targets(targets);
        if (onOpenChange != null) {
            onOpenChange.accept(true);
        }
    }

    /**
     * What a scan can be for, when that changes while the panel is open. The kind the user
     * chose stays chosen when it is still offered, and the request follows it.
     */
    public void targets(List<Target> now) {
        if (!open || now.isEmpty()) {
            return;
        }
        String chosenKind = chosen() == null ? null : chosen().kind();
        targets = List.copyOf(now);
        Target keep = targets.get(0);
        for (Target t : targets) {
            if (t.kind().equals(chosenKind)) {
                keep = t;
            }
        }
        mine = true;
        try {
            List<NativeSelect.Option> options = new ArrayList<>();
            for (Target t : targets) {
                options.add(new NativeSelect.Option(t.key(), t.choice()));
            }
            choice.options(options);
            choice.value(keep.key());
        } finally {
            mine = false;
        }
        WhStyles.vis(choice, targets.size() > 1);
        WhStyles.vis(only, targets.size() == 1);
        only.setText(keep.choice());
        ask();
    }

    private Target chosen() {
        String key = targets.size() == 1 ? targets.get(0).key() : choice.value();
        for (Target t : targets) {
            if (t.key().equals(key)) {
                return t;
            }
        }
        return targets.isEmpty() ? null : targets.get(0);
    }

    /** Wait for a scan for what is chosen, unless that is waited for already. */
    private void ask() {
        Target t = chosen();
        if (t != null && link.running() && (request == null || !request.kind().equals(t.kind()) || !request.target().equals(t.id()))) {
            mine = true;
            try {
                request = link.requestScan(t.kind(), t.id(), t.title());
            } finally {
                mine = false;
            }
            state.setText(WAITING);
        }
        render();
    }

    /** Close the panel: nothing is waited for any more, and the phone link is switched off when this panel switched it on. */
    public void close() {
        if (!open) {
            return;
        }
        open = false;
        if (unChange != null) {
            unChange.run();
            unChange = null;
        }
        if (unScan != null) {
            unScan.run();
            unScan = null;
        }
        if (request != null) {
            link.cancelScan(request.id());
            request = null;
        }
        link.stopAfterScan();
        drawn = null;
        code.setImage(null);
        WhStyles.vis(this, false);
        if (onOpenChange != null) {
            onOpenChange.accept(false);
        }
    }

    private void linkChanged() {
        if (!open || mine) {
            return;
        }
        PhoneLink.ScanRequest now = link.scan();
        if (request != null && (now == null || !now.id().equals(request.id()))) {
            // switched off, another project, or another screen asked for a scan: this one waits for nothing
            request = null;
            close();
            return;
        }
        ask();
    }

    private void arrived(PhoneLink.Scanned scan) {
        if (!open || request == null || !scan.request().id().equals(request.id())) {
            return;
        }
        String at = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
        state.setText(PhoneState.SCAN_NEW.equals(request.kind()) ? "Received at " + at + ". Waiting for the next box…"
                : "Received at " + at + ". Scan again to correct it, or close.");
        result.setText(scan.message());
        WhStyles.vis(result, true);
    }

    private void render() {
        boolean running = link.running();
        WhStyles.vis(failed, !running);
        WhStyles.vis(shown, running);
        if (!running) {
            failed.body(link.error() != null ? link.error() : "The loader's phone is switched off.");
            return;
        }
        String url = link.url();
        if (url != null && !url.equals(drawn)) {
            drawn = url;
            code.setImage(Qr.image(url, CODE));
            address.value(url);
        }
        who.setText(link.onForScan() ? ON_FOR_THIS : ON_BEFORE);
    }
}
