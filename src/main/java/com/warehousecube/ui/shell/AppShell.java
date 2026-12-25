package com.warehousecube.ui.shell;

import com.warehousecube.ui.kit.AppRoot;
import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Modal;
import com.warehousecube.ui.kit.Spinner;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.FileRef;
import com.warehousecube.ui.state.Store;
import java.io.File;
import java.util.List;
import java.util.Map;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.Label;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.DragEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * One window. The Truck section is the three-area workspace: truck and freight on the left,
 * the 3D truck in the middle, results on the right. The other sections cover packing status,
 * pallets, consolidation and loading by pallet. No router, no login.
 *
 * <p>The shell draws the top bar, the row of sections and the frame of the Truck section,
 * and puts into them what is registered with {@link Sections}. It also owns what belongs to
 * the whole window: the keyboard shortcuts, files dropped on the window, the dialogs the
 * state opens, and the start-up screen.
 */
public final class AppShell extends StackPane {
    private final Store store;
    private final AppRoot root;
    private StackPane area;
    private HBox truckPage;
    private Node truckCenter;
    private Modal dialog;
    private String dialogName;
    private StackPane dropOverlay;

    public AppShell(Store store, AppRoot root) {
        this.store = store;
        this.root = root;
        getStyleClass().add("bg-background");
        Ui.watch(this, store.select(s -> (s.boot() != null ? "app" : "boot") + "|" + (s.bootError() == null ? "" : s.bootError())), x -> render());
        Ui.watch(this, store.select(s -> s.section() + "|" + s.leftOpen() + "|" + s.rightOpen()), x -> renderSection());
        Ui.watch(this, store.select(AppState::dialog), this::showDialog);
        Sections.onChange(() -> {
            truckPage = null;
            renderSection();
            showDialog(store.get().dialog());
        });
        sceneProperty().addListener((o, was, scene) -> {
            if (scene != null) {
                install(scene);
            }
        });
    }

    // ------------------------------------------------------------------ what is on screen

    private void render() {
        AppState s = store.get();
        if (s.boot() == null) {
            area = null;
            truckPage = null;
            truckCenter = null;
            StackPane boot = new StackPane();
            boot.getStyleClass().add("boot-screen");
            Tid.set(boot, "boot-screen");
            if (s.bootError() != null) {
                Callout error = new Callout(Tone.DANGER, "WarehouseCube could not start", s.bootError()).tid("boot-error");
                Btn again = new Btn("Try again").tid("boot-retry").onClick(() -> {
                    store.clearBootError();
                    store.init();
                });
                VBox box = new VBox(12, error, again);
                box.setMaxWidth(448);
                box.setMaxHeight(USE_PREF_SIZE);
                boot.getChildren().add(box);
            } else {
                HBox starting = new HBox(8, new Spinner(), Ui.text("Starting WarehouseCube…", "text-sm"));
                starting.getStyleClass().add("text-muted-foreground");
                starting.setAlignment(Pos.CENTER);
                starting.setMaxSize(USE_PREF_SIZE, USE_PREF_SIZE);
                boot.getChildren().add(starting);
            }
            getChildren().setAll(boot);
            return;
        }
        if (area != null) {
            return;
        }
        area = new StackPane();
        area.setMinHeight(0);
        VBox.setVgrow(area, Priority.ALWAYS);
        VBox app = new VBox(new TopBar(store), new SectionNav(store), area);
        Tid.set(app, "app");
        getChildren().setAll(app);
        renderSection();
        // nothing has the keyboard until the user goes somewhere
        requestFocus();
    }

    private void renderSection() {
        if (area == null) {
            return;
        }
        AppState s = store.get();
        if (!"truck".equals(s.section())) {
            truckPage = null;
            truckCenter = null;
            Node screen = Sections.create(s.section(), store);
            if (screen == null) {
                area.getChildren().clear();
            } else {
                area.getChildren().setAll(screen);
            }
            return;
        }
        // the middle stays while the section does: opening or closing a side panel must not start the 3D view anew
        if (truckPage == null || !area.getChildren().contains(truckPage)) {
            truckPage = new HBox();
            truckPage.setFillHeight(true);
            Tid.set(truckPage, "section-truck-page");
            truckCenter = Sections.create(Sections.TRUCK_CENTER, store);
            if (truckCenter == null) {
                truckCenter = new StackPane();
            }
            area.getChildren().setAll(truckPage);
        }
        HBox page = truckPage;
        page.getChildren().clear();
        if (s.leftOpen()) {
            add(page, Sections.create(Sections.TRUCK_LEFT, store), false);
        }
        page.getChildren().add(rail(true, s.leftOpen()));
        add(page, truckCenter, true);
        page.getChildren().add(rail(false, s.rightOpen()));
        if (s.rightOpen()) {
            add(page, Sections.create(Sections.TRUCK_RIGHT, store), false);
        }
    }

    private static void add(HBox page, Node node, boolean grow) {
        if (node == null) {
            return;
        }
        if (grow) {
            HBox.setHgrow(node, Priority.ALWAYS);
        }
        page.getChildren().add(node);
    }

    private Node rail(boolean left, boolean open) {
        String label = left ? (open ? "Hide the truck and freight panel" : "Show the truck and freight panel")
                : (open ? "Hide the results panel" : "Show the results panel");
        Lucide icon = left ? (open ? Lucide.PANEL_LEFT_CLOSE : Lucide.PANEL_LEFT_OPEN) : (open ? Lucide.PANEL_RIGHT_CLOSE : Lucide.PANEL_RIGHT_OPEN);
        Btn toggle = new Btn(icon).variant(Btn.Variant.GHOST).size(Btn.Size.ICON_SM).label(label).tid(left ? "toggle-left-panel" : "toggle-right-panel");
        Tip.install(toggle, label, left ? Side.RIGHT : Side.LEFT);
        toggle.getProperties().put("expanded", open);
        toggle.onClick(() -> {
            if (left) {
                store.setPanels(!open, null);
            } else {
                store.setPanels(null, !open);
            }
        });
        VBox rail = new VBox(toggle);
        rail.getStyleClass().addAll("rail", left ? "rail-left" : "rail-right");
        if (!open) {
            Label words = Ui.text(left ? "Truck and freight" : "Results", "rail-label");
            words.setMinWidth(USE_PREF_SIZE);
            words.setRotate(90);
            Group turned = new Group(words);
            VBox.setMargin(turned, new javafx.geometry.Insets(12, 0, 0, 0));
            rail.getChildren().add(turned);
        }
        return rail;
    }

    // ------------------------------------------------------------------ dialogs the state opens

    private void showDialog(String name) {
        if (name != null && name.equals(dialogName) && dialog != null && dialog.isOpen()) {
            return;
        }
        if (dialog != null) {
            Modal old = dialog;
            dialog = null;
            dialogName = null;
            old.close();
        }
        if (name == null || store.get().boot() == null) {
            return;
        }
        Modal made = Sections.createDialog(name, store);
        if (made == null) {
            return;
        }
        if (!made.hasOnDismiss()) {
            made.onDismiss(() -> store.openDialog(null));
        }
        dialog = made;
        dialogName = name;
        made.open(root);
    }

    // ------------------------------------------------------------------ keys and dropped files

    private void install(Scene scene) {
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::onKey);
        scene.addEventFilter(DragEvent.DRAG_OVER, e -> {
            if (e.getDragboard().hasFiles()) {
                e.acceptTransferModes(TransferMode.COPY);
                showDrop(true);
                e.consume();
            }
        });
        scene.addEventFilter(DragEvent.DRAG_EXITED_TARGET, e -> {
            if (e.getTarget() == scene.getRoot() || e.getTarget() == scene) {
                showDrop(false);
            }
        });
        scene.setOnDragExited(e -> showDrop(false));
        scene.addEventFilter(DragEvent.DRAG_DROPPED, e -> {
            if (!e.getDragboard().hasFiles()) {
                return;
            }
            showDrop(false);
            List<File> files = e.getDragboard().getFiles();
            e.setDropCompleted(true);
            e.consume();
            if (!files.isEmpty()) {
                store.takeFile(FileRef.of(files.get(0).toPath()));
            }
        });
    }

    private static boolean typing(Node target) {
        return target instanceof TextInputControl || target instanceof ComboBoxBase<?>;
    }

    private void onKey(KeyEvent e) {
        AppState s = store.get();
        if (s.boot() == null) {
            return;
        }
        boolean mod = e.isControlDown() || e.isMetaDown();
        KeyCode key = e.getCode();
        Node target = getScene() == null ? null : getScene().getFocusOwner();
        if (mod && key == KeyCode.S) {
            e.consume();
            if (s.confirm() == null) {
                store.saveProject(e.isShiftDown());
            }
            return;
        }
        if (mod && key == KeyCode.O) {
            e.consume();
            if (s.confirm() == null) {
                store.openProject(null);
            }
            return;
        }
        if (s.dialog() != null || s.confirm() != null || !"truck".equals(s.section())) {
            return;
        }
        if ("adjust".equals(s.mode()) && mod && !typing(target)) {
            if (key == KeyCode.Z && !e.isShiftDown()) {
                e.consume();
                store.adjustUndo();
                return;
            }
            if (key == KeyCode.Y || (key == KeyCode.Z && e.isShiftDown())) {
                e.consume();
                store.adjustRedo();
                return;
            }
        }
        if ("instructions".equals(s.mode()) && !mod && !typing(target)) {
            Map<String, Object> plan = Store.activePlan(s);
            int n = plan != null && plan.get("placements") instanceof List<?> l ? l.size() : 0;
            if (n == 0) {
                return;
            }
            int at = s.upTo() == null ? 1 : s.upTo();
            if (key == KeyCode.RIGHT || key == KeyCode.DOWN) {
                e.consume();
                store.setPlaying(false);
                store.setUpTo(at + 1);
            } else if (key == KeyCode.LEFT || key == KeyCode.UP) {
                e.consume();
                store.setPlaying(false);
                store.setUpTo(at - 1);
            } else if (key == KeyCode.HOME) {
                e.consume();
                store.setPlaying(false);
                store.setUpTo(1);
            } else if (key == KeyCode.END) {
                e.consume();
                store.setPlaying(false);
                store.setUpTo(n);
            } else if (key == KeyCode.SPACE && !(target instanceof ButtonBase)) {
                e.consume();
                store.setPlaying(!s.playing());
            }
        }
    }

    /** Files dropped anywhere on the window: a spreadsheet is imported, a project file is opened. */
    private void showDrop(boolean over) {
        if (over == (dropOverlay != null)) {
            return;
        }
        if (!over) {
            root.cover().getChildren().remove(dropOverlay);
            dropOverlay = null;
            return;
        }
        HBox card = new HBox(Icons.of(Lucide.UPLOAD, 24, "text-primary"), Ui.text("Drop the file to import it", "text-base font-medium"),
                Ui.text(".xlsx · .xls · .csv · .warehousecube", "text-sm font-normal text-muted-foreground"));
        card.getStyleClass().add("drop-card");
        card.setMaxSize(USE_PREF_SIZE, USE_PREF_SIZE);
        dropOverlay = new StackPane(card);
        dropOverlay.getStyleClass().add("drop-overlay");
        dropOverlay.setMouseTransparent(true);
        Tid.set(dropOverlay, "drop-overlay");
        root.cover().getChildren().add(dropOverlay);
    }

    /** Show or hide the overlay for a dragged file (tests and snapshots). */
    public void previewDrop(boolean over) {
        showDrop(over);
    }
}
