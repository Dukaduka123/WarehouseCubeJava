package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Modal;
import com.warehousecube.ui.kit.Switch;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.state.Store;
import java.util.List;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * The dialog "Loader's phone" of Loading Mode: switching the page for the phone on and off, its
 * address in words and as a QR code, and saving the page for a phone without a connection.
 */
public final class PhonePanel {
    /** The name the state opens the dialog by. */
    public static final String DIALOG = "phone";

    static final String ABOUT = "The loader follows the approved plan on a phone and confirms each pallet there. The phone must be on the "
            + "same network as this computer (the same Wi-Fi).";
    static final String WHO = "Anyone on this network who has the address can confirm pallets as loaded until you switch it off. Every time it "
            + "is switched on the address is a new one.";
    static final String FIREWALL = "If the phone cannot open the page: the first time, Windows may ask whether WarehouseCube may be reached "
            + "from the network. Allow it for the kind of network this computer is on (normally private).";
    static final String OFFLINE = "For a phone that cannot reach this computer: one file with the plan as it is now. Send it to the phone and "
            + "open it there. Ticks made in it stay on that phone and are not recorded here.";

    private final Store store;
    private final PhoneLink link;
    private final Switch on = new Switch().tid("phone-switch").label("Show the plan on phones in this network");
    private final Label state = Tid.set(Ui.text("", "text-sm font-medium"), "phone-state");
    private final ImageView code = Tid.set(new ImageView(), "phone-qr");
    /** The side of the code in the dialog, px. */
    private static final int CODE = 232;
    private final StackPane codeBox = new StackPane(code);
    private final Input address = new Input().label("Address of the page").tid("phone-url");
    private final Btn copy = new Btn("Copy", Lucide.COPY).size(Btn.Size.SM).variant(Btn.Variant.OUTLINE).tid("phone-copy");
    private final Label others = Tid.set(Ui.wrapped("", "text-xs text-muted-foreground"), "phone-others");
    private final Callout failed = new Callout(Tone.DANGER, "It could not be switched on").tid("phone-error");
    private final VBox shown = new VBox(12);
    private final Btn save = new Btn("Save page for offline use", Lucide.DOWNLOAD).variant(Btn.Variant.OUTLINE).tid("phone-save-offline");
    static final String CARD = "For measuring with the phone's camera: a square of 150 mm with a code, which gives a photo its scale. Print it "
            + "at 100 % (actual size, not fitted to the page) and check the 100 mm line on it with a ruler. The loader lays it flat on the "
            + "face that is photographed.";
    private final Btn cardLetter = new Btn("Measuring card · Letter", Lucide.DOWNLOAD).variant(Btn.Variant.OUTLINE).tid("phone-card-letter");
    private final Btn cardA4 = new Btn("Measuring card · A4", Lucide.DOWNLOAD).variant(Btn.Variant.OUTLINE).tid("phone-card-a4");
    private String drawn;

    private PhonePanel(Store store) {
        this.store = store;
        this.link = PhoneLink.of(store);
    }

    /** The dialog; registered under {@link #DIALOG}. */
    public static Modal create(Store store) {
        PhonePanel panel = new PhonePanel(store);
        Modal modal = new Modal().maxWidth(448).maxHeight(0.94).tid("phone-dialog");
        modal.header("Loader's phone", ABOUT);
        modal.add(scroller(panel.build()));
        Runnable stop = panel.link.onChange(panel::render);
        modal.onClosed(stop);
        panel.render();
        return modal;
    }

    /** The middle of the dialog: as high as what is in it, and it scrolls when the window is lower than that. */
    private static ScrollPane scroller(Region content) {
        ScrollPane scroll = new ScrollPane(content) {
            @Override
            public Orientation getContentBias() {
                return Orientation.HORIZONTAL;
            }

            @Override
            protected double computePrefHeight(double width) {
                double w = width > 0 ? width : getWidth();
                return w > 0 ? Math.ceil(content.prefHeight(w)) + 2 : super.computePrefHeight(width);
            }
        };
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setMinHeight(0);
        scroll.setFocusTraversable(false);
        scroll.getStyleClass().add("wh-phone-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        return scroll;
    }

    private VBox build() {
        on.onChange(wanted -> {
            if (wanted) {
                link.start();
            } else {
                link.stop();
            }
            render();
        });
        Label words = Ui.wrapped("Show the plan on phones in this network", "text-sm");
        HBox row = new HBox(10, on, Ui.grow(new VBox(2, words, state)));
        row.setAlignment(Pos.CENTER_LEFT);

        codeBox.getStyleClass().add("wh-phone-qr");
        codeBox.setMinSize(CODE + 8, CODE + 8);
        codeBox.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        address.placeholder("Switch it on to get an address");
        HBox codeRow = new HBox(codeBox);
        codeRow.setAlignment(Pos.CENTER);
        address.setEditable(false);
        copy.onClick(() -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(address.getText());
            Clipboard.getSystemClipboard().setContent(content);
            store.toasts().success("Address copied");
        });
        copy.setMinWidth(Region.USE_PREF_SIZE);
        HBox addressRow = new HBox(8, Ui.grow(address), copy);
        addressRow.setAlignment(Pos.CENTER_LEFT);
        shown.getChildren().addAll(Ui.wrapped("Scan the code with the phone's camera, or type the address into its browser.", "text-sm"),
                codeRow, addressRow, others, Ui.wrapped(WHO, "text-xs text-muted-foreground"), Ui.wrapped(FIREWALL, "text-xs text-muted-foreground"));

        save.onClick(() -> {
            save.disabled(true);
            link.saveOffline().finallyDo(() -> save.disabled(false));
        });
        save.setMaxWidth(Double.MAX_VALUE);
        VBox offline = new VBox(8, Ui.hline(), save, Ui.wrapped(OFFLINE, "text-xs text-muted-foreground"));
        for (Btn card : List.of(cardLetter, cardA4)) {
            card.onClick(() -> {
                card.disabled(true);
                link.saveCard(card == cardA4 ? "a4" : "letter").finallyDo(() -> card.disabled(false));
            });
            card.setMaxWidth(Double.MAX_VALUE);
        }
        HBox cards = new HBox(8, Ui.grow(cardLetter), Ui.grow(cardA4));
        VBox measuring = new VBox(8, Ui.hline(), cards, Ui.wrapped(CARD, "text-xs text-muted-foreground"));
        VBox all = new VBox(14, row, failed, shown, measuring, offline, new SafetyNote());
        WhStyles.add(all);
        all.setFillWidth(true);
        return all;
    }

    private void render() {
        boolean running = link.running();
        on.checked(running);
        state.setText(running ? "On · port " + link.port() : "Off: no port is open");
        WhStyles.vis(failed, link.error() != null);
        if (link.error() != null) {
            failed.body(link.error());
        }
        if (running) {
            String url = link.url();
            if (!url.equals(drawn)) {
                drawn = url;
                code.setImage(Qr.image(url, CODE));
                address.value(url);
            }
            List<String> more = link.otherUrls();
            WhStyles.vis(others, !more.isEmpty());
            others.setText(more.isEmpty() ? "" : "This computer has more than one network address. If the phone cannot open the page, try: "
                    + String.join("  ·  ", more));
        } else {
            drawn = null;
            code.setImage(null);
            address.value("");
            WhStyles.vis(others, false);
        }
        // the code and the address keep their place while it is off, so that the dialog has one height
        codeBox.setOpacity(running ? 1 : 0.35);
        address.setDisable(!running);
        copy.disabled(!running);
    }
}
