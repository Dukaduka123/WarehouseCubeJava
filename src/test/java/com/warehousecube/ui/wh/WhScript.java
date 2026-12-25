package com.warehousecube.ui.wh;

import static com.warehousecube.ui.wh.WhCheck.*;

import com.warehousecube.ui.lib.Docs;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javafx.scene.Node;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.CheckBox;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;

/** What {@link WhCheck} does, stage by stage. */
final class WhScript {
    private WhScript() {
    }

    static void script() {
        startStage();
        palletsStage();
        act("done", WhCheck::exit, () -> true);
    }

    // ------------------------------------------------------------------ a truck, a manifest, packing statuses

    private static void startStage() {
        String theme = System.getProperty("whcheck.theme", "light");
        Path manifest = examples().resolve("frontend/e2e/fixtures/pallet-manifest.csv");
        act("start", () -> {
            store().setTheme(theme);
            store().setUnits("in", "lb");
            check("the backend answered the start", store().get().boot() != null);
            Map<String, Object> preset = Docs.byKey(Docs.maps(store().get().boot(), "presets"), "key", "dry_van_53");
            store().addTruck(Docs.map(preset, "truck"), Docs.str(preset, "label"), "dry_van_53");
            store().setSection("pallets");
        }, () -> shown("section-pallets-page"));
        act("Pallets without freight", () -> {
            check("No freight yet", text("section-pallets-page").contains("No freight yet")
                    && text("section-pallets-page").contains("Import a manifest first. A manifest with a pallet label column creates the pallets too."));
            check("0 pallets", text("pallet-count").equals("0 pallets · 0 boxes on them"));
            check("nothing to print or export", disabled("print-labels") && disabled("export-pallets") && disabled("pallets-mark-packed"));
            check("nothing to simulate", disabled("simulate") && !shown("simulate-clear"));
            check("the list says so", text("pallet-list").contains("No pallet matches."));
            snap("pallets-no-freight");
            buttonNamed("section-pallets-page", "Go to Freight").fire();
        }, () -> "freight".equals(store().get().section()) && shown("freight-import"));
        act("import the pallet manifest", () -> {
            pick(manifest);
            click("freight-import");
        }, () -> shown("import-summary") && shown("import-valid"));
        act("commit the import", () -> click("import-commit"), () -> !shown("import-dialog") && pallets().size() == 6 && idle()
                && store().get().wh() != null && Docs.maps(store().get().wh(), "views").size() == 6);
        act("pack one line by quantity", () -> {
            check("86 boxes, 66 packed", text("total-boxes").contains("86") && text("total-packed").contains("66"));
            TextInputControl qty = (TextInputControl) com.warehousecube.ui.kit.Tid.find(rowWith("freight-status-row", "C-300"), "qty-packed");
            qty.requestFocus();
            qty.setText("8");
            key(qty, KeyCode.ENTER);
        }, () -> text("total-packed").contains("74") && idle());
        act("orders in bulk", () -> click("freight-by-orders"), () -> rows("order-status-row").size() == 2);
        act("mark them packed", () -> {
            ((CheckBox) find("pick-all")).fire();
            click("mark-packed");
        }, () -> text("total-in-packing").equals("In Packing 0") && idle());
    }

    // ------------------------------------------------------------------ Pallets

    private static void palletsStage() {
        act("open Pallets", () -> store().setSection("pallets"), () -> listed() == 6);
        act("the list", () -> {
            check("6 rows", listed() == 6);
            check("the count", text("pallet-count").equals("6 pallets · 66 boxes on them"));
            check("the filter names the number", optionLabels("pallet-filter").equals(List.of("All pallets (6)", "In Packing", "Packed", "Loaded",
                    "With an exception", "Emptied by a consolidation")));
            check("a row", text(rows("pallet-row").get(0)).equals("PLT-001 Packed Ready to Load 8 boxes · A-100 · 30 in high · Columbus, OH"));
            check("a mixed row", text(rowWith("pallet-row", "PLT-002")).contains("18 boxes · 2 SKUs · 46 in high"));
            check("Choose a pallet", text("section-pallets-page").contains("Choose a pallet")
                    && text("section-pallets-page").contains("Pick a pallet on the left, or scan its label.")
                    && text("section-pallets-page").contains("A pallet is identified by its own label. A SKU never identifies a box or a pallet."));
            check("simulated picking is explained", text("section-pallets-page").contains("For trying the planner without real pallet data: puts the "
                    + "boxes that are on no pallet on random, partly filled pallets labelled SIM-. Recorded pallets are never changed."));
            check("buttons without a selection", disabled("pallets-mark-packed") && !disabled("print-labels") && !disabled("export-pallets"));
            javafx.scene.layout.Region first = (javafx.scene.layout.Region) rows("pallet-row").get(0);
            StringBuilder sizes = new StringBuilder("row " + first.getParent().getBoundsInLocal().getHeight());
            for (Node n : first.getChildrenUnmodifiable()) {
                sizes.append(" | ").append(n.getClass().getSimpleName()).append(' ').append(n.getBoundsInLocal().getHeight());
            }
            say(sizes.toString());
            snap("pallets-list");
            type("pallet-search", "b-200");
        }, () -> listed() < 6);
        act("search by SKU", () -> {
            say("b-200: " + listed() + " rows");
            check("only pallets with B-200", listed() == 3 && rows("pallet-row").stream().allMatch(r -> {
                String label = Data.get(r, "label");
                return Docs.maps(viewNamed(label), "contents").stream().anyMatch(c -> "B-200".equals(c.get("sku")));
            }));
            type("pallet-search", "nothing like this");
        }, () -> listed() == 0);
        act("no match", () -> {
            check("No pallet matches.", text("pallet-list").contains("No pallet matches."));
            type("pallet-search", "");
            choose("pallet-filter", "in_packing");
        }, () -> listed() == 0);
        act("filters", () -> choose("pallet-filter", "packed"), () -> listed() == 6);
        act("filter loaded", () -> choose("pallet-filter", "loaded"), () -> listed() == 0);
        act("filter all", () -> choose("pallet-filter", "all"), () -> listed() == 6);
        act("scan a label", () -> {
            type("pallet-search", "plt-002");
            enter("pallet-search");
        }, () -> shown("pallet-title") && text("pallet-title").equals("PLT-002"));
        act("the detail", () -> {
            check("the search field is emptied", value("pallet-search").isEmpty());
            check("selected in the state", "PLT-002".equals(store().get().palletLabel()));
            check("Mixed SKU", text("pallet-detail").contains("Mixed SKU"));
            check("Packed", text("detail-packing").equals("Packed"));
            check("Ready to Load", text("detail-loading").equals("Ready to Load"));
            check("the outline is an estimate", text("pallet-dims").equals("48 × 40 × 46 in (ESTIMATE, not measured)"));
            check("gross not known", text("pallet-gross").contains("not known"));
            check("capacity unverified", text("pallet-capacity").contains("UNVERIFIED"));
            check("estimated arrangement", text("arrangement-kind").equals("Estimated arrangement — nobody recorded how this pallet is built"));
            check("the 3D view is there", shown("viewer-canvas"));
            check("the build step", text("pallet-detail").contains("Build step") && text("pallet-detail").contains("18 of 18"));
            check("facts", text("pallet-detail").contains("Boxes 18 (2 SKUs)") && text("pallet-detail").contains("Box weight 240 lb")
                    && text("pallet-detail").contains("Pallet (tare) not entered") && text("pallet-detail").contains("Destination Columbus, OH")
                    && text("pallet-detail").contains("Orders SO-1") && text("pallet-detail").contains("Source Imported with the manifest"));
            check("the weight note", text("pallet-detail").contains("Gross weight not known: the pallet's own (tare) weight is not entered."));
            check("measuring is open for an estimate", shown("measured-height") && shown("max-top-load"));
            check("the header's buttons", shown("pallet-mark-in-packing") && shown("optimize-pallet") && shown("pallet-delete") && !shown("pallet-unload"));
            check("contents", text("pallet-contents").startsWith("SKU Order Boxes Box size Box weight") && text("pallet-contents").contains("A-100")
                    && text("pallet-contents").contains("B-200") && rows("move-boxes").size() == 2);
            check("the row is highlighted", rowWith("pallet-row", "PLT-002").getParent().getStyleClass().contains("wh-row-selected"));
            check("the safety note", text("pallet-detail").contains(SafetyNote.TEXT));
            say("contents: " + text("pallet-contents"));
            say("capacity: " + text("pallet-capacity"));
            snap("pallet-detail");
        }, () -> true);
    }

    /** How many pallets the list of the Pallets section holds (only those on screen have rows). */
    static int listed() {
        return ((javafx.scene.control.ListView<?>) find("pallet-list")).getItems().size();
    }

    static ButtonBase button(Node within, String words) {
        for (Node n : all(within, ButtonBase.class)) {
            if (text(n).equals(words)) {
                return (ButtonBase) n;
            }
        }
        throw new IllegalStateException("No button " + words);
    }
}
