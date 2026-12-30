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
        palletWorkStage();
        consolidationStage();
        plannerStage();
        stackingStage();
        loadingStage();
        resultsStage();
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
            quiet();
        }, () -> true);
        act("picture of the detail", () -> snap("pallet-detail"), () -> true);
    }

    // ------------------------------------------------------------------ work on one pallet

    private static void palletWorkStage() {
        act("the build step slider", () -> slide("pallet-step", 5), () -> text("pallet-detail").contains("5 of 18"));
        act("measure: can carry on top", () -> {
            slide("pallet-step", 18);
            clearCalls();
            type("max-top-load", "900");
        }, () -> idle() && Docs.num(palletNamed("PLT-002"), "max_top_load_kg") != null);
        act("measured figures", () -> {
            check("900 lb is stored in kilograms", Math.abs(Docs.num(palletNamed("PLT-002"), "max_top_load_kg") - 408.233) < 0.01);
            check("the action is a pallet update", lastAction().contains("\"type\":\"pallet_update\"") && lastAction().contains("max_top_load_kg"));
            say("capacity now: " + text("pallet-capacity"));
            type("measured-height", "50");
        }, () -> idle() && text("pallet-dims").contains("50 in"));
        act("measured height shows as measured", () -> {
            say("dims: " + text("pallet-dims"));
            check("no longer an estimate", text("pallet-dims").equals("48 × 40 × 50 in (height measured)"));
            check("with a measured size the block folds", !shown("measured-height"));
            click("pallet-measure-toggle");
        }, () -> shown("measured-height"));
        act("the measured height is taken back", () -> {
            check("the field shows what was measured", value("measured-height").equals("50"));
            type("measured-height", "");
        }, () -> idle() && text("pallet-dims").contains("ESTIMATE") && shown("measured-height"));
        act("stacking and may stand on another", () -> {
            say("stacking options: " + optionLabels("pallet-stacking"));
            setChecked("pallet-may-top", false);
        }, () -> idle() && Boolean.FALSE.equals(palletNamed("PLT-002").get("may_top")));
        act("may stand on another again", () -> setChecked("pallet-may-top", true), () -> idle() && !Boolean.FALSE.equals(palletNamed("PLT-002").get("may_top")));
        act("the measure block folds", () -> click("pallet-measure-toggle"), () -> !shown("measured-height"));
        act("and opens", () -> click("pallet-measure-toggle"), () -> shown("measured-height"));

        // ---- Scan box: the measured size from the app WarehouseCube Scan
        PhoneLink phone = PhoneLink.of(store());
        Object[] measuredBefore = {null};
        act("Scan box opens its panel", () -> {
            check("Scan box stands with the measured fields, its panel closed", shown("pallet-scan") && !shown("pallet-scan-panel"));
            measuredBefore[0] = palletNamed("PLT-002").get("measured");
            click("pallet-scan");
        }, () -> shown("pallet-scan-panel"));
        act("the scan panel of a pallet", () -> {
            check("it says what the scan fills in", text("pallet-scan-panel-target-text").equals("The measured size of PLT-002") && !shown("pallet-scan-panel-target"));
            check("and what is needed", text("pallet-scan-panel").contains("Needs the WarehouseCube Scan app on an Android phone with ARCore"));
            if (phone.running()) {
                check("the loader's phone was switched on for it", phone.onForScan());
                check("the address is shown, with its code", value("pallet-scan-panel-url").equals(phone.url()) && shown("pallet-scan-panel-qr"));
                check("a request for this pallet is open", phone.scan() != null && "pallet".equals(phone.scan().kind()) && "PLT-002".equals(phone.scan().target()));
                check("it waits", text("pallet-scan-panel-state").equals("Waiting for the phone…"));
                snap("pallet-scan-panel");
                ScanSend.post(phone.url() + "scan", Docs.of("request", phone.scan().id(), "length_cm", 121.92, "width_cm", 101.6, "height_cm", 127.0,
                        "quality", "medium"));
            } else {
                say("this computer has no address on a local network: the panel says so, nothing is sent");
                check("why the phone cannot reach this computer is said", shown("pallet-scan-panel-error"));
            }
        }, () -> !phone.running() || idle() && text("pallet-scan-panel-state").startsWith("Received at "));
        act("what the phone sent is the measured size", () -> {
            if (phone.running()) {
                Map<String, Object> measured = Docs.map(palletNamed("PLT-002"), "measured");
                check("the phone was answered: " + ScanSend.answer, ScanSend.answer != null && ScanSend.answer.startsWith("200 {\"ok\": true"));
                check("length, width and height are recorded as measured", measured != null && Double.valueOf(121.92).equals(Docs.num(measured, "length_cm"))
                        && Double.valueOf(101.6).equals(Docs.num(measured, "width_cm")) && Double.valueOf(127.0).equals(Docs.num(measured, "height_cm")));
                check("no weight came with it", measured != null && measured.get("gross_kg") == null);
                check("the action is the one of the measured fields", lastAction().contains("\"type\":\"pallet_update\"") && lastAction().contains("\"measured\""));
                check("the fields show it under the open panel", shown("measured-height") && value("measured-height").equals("50") && shown("pallet-scan-panel"));
                say("the panel: " + text("pallet-scan-panel-result"));
                check("the panel says what was recorded", text("pallet-scan-panel-result").startsWith("The measured size of PLT-002 is recorded: 48 × 40 × 50 in (scan quality: medium)."));
                snap("pallet-scan-received");
            }
            click("pallet-scan-panel-close");
        }, () -> !shown("pallet-scan-panel"));
        act("the scan panel is closed", () -> {
            check("nothing is waited for, and the loader's phone is off again", phone.scan() == null && !phone.running());
            // the pallet as it was before the scan, for what follows
            store().whAct(Docs.of("type", "pallet_update", "label", "PLT-002", "patch", Docs.of("measured", measuredBefore[0])), true);
        }, () -> idle() && text("pallet-dims").contains("ESTIMATE"));
        act("the measure block is open again", () -> {
            if (!shown("measured-height")) {
                click("pallet-measure-toggle");
            }
        }, () -> shown("measured-height"));

        act("Optimize Pallet", () -> click("optimize-pallet"), () -> shown("pallet-proposal") && idle());
        act("the proposal", () -> {
            check("Proposed arrangement — not applied", text("pallet-proposal").contains("Proposed arrangement — not applied"));
            check("the comparison", text("proposal-compare").contains("Loaded height"));
            say("compare: " + text("proposal-compare"));
            say("proposal: " + text("pallet-proposal"));
            check("still an estimate", text("pallet-dims").contains("ESTIMATE"));
            check("the proposed arrangement is shown", shown("show-current") && shown("show-proposed")
                    && text("arrangement-kind").contains("Proposed"));
            say("kind: " + text("arrangement-kind"));
            click("proposal-steps-toggle");
        }, () -> rows("proposal-step").size() > 0);
        act("the building steps", () -> {
            int steps = ((javafx.scene.Parent) com.warehousecube.ui.kit.Tid.find(find("proposal-steps"), "proposal-step").getParent())
                    .getChildrenUnmodifiable().size();
            check("18 steps", steps == 18);
            say("first step: " + text(rows("proposal-step").get(0)));
            quiet();
        }, () -> true);
        act("picture of the proposal", () -> {
            snap("pallet-proposal");
            click("show-current");
        }, () -> text("arrangement-kind").contains("Estimated arrangement"));
        act("back to the proposal", () -> click("show-proposed"), () -> text("arrangement-kind").contains("Proposed"));
        act("reject it", () -> click("proposal-reject"), () -> !shown("pallet-proposal") && idle());
        act("optimize again", () -> click("optimize-pallet"), () -> shown("pallet-proposal") && idle());
        act("confirm asks first", () -> click("proposal-confirm"), () -> shown("confirm-dialog"));
        act("the question", () -> {
            say("question: " + text("confirm-dialog"));
            click("confirm-ok");
        }, () -> !shown("pallet-proposal") && idle() && text("pallet-dims").contains("from the confirmed arrangement"));
        act("the confirmed arrangement", () -> {
            say("dims: " + text("pallet-dims") + " | kind: " + text("arrangement-kind"));
            check("the proposal is gone", !shown("pallet-proposal"));
            clearCalls();
            click("pallet-print-label");
        }, () -> prints() == 1);
        act("a label was written", () -> {
            check("the page names the pallet", printed().contains("PLT-002"));
            check("asked for labels of this pallet", lastParams("print_pallets").contains("\"what\":\"labels\"")
                    && lastParams("print_pallets").contains("\"labels\":[\"PLT-002\"]"));
            click("pallet-mark-in-packing");
        }, () -> idle() && text("detail-packing").equals("In Packing"));
        act("reopened", () -> {
            check("Mark Packed is offered", shown("pallet-mark-packed") && !shown("pallet-mark-in-packing"));
            click("pallet-mark-packed");
        }, () -> idle() && text("detail-packing").equals("Packed"));

        // ---- simulated picking of what is on no pallet
        act("simulate", () -> {
            check("20 boxes are free", !disabled("simulate"));
            type("sim-seed", "7");
            clearCalls();
            click("simulate");
        }, () -> idle() && pallets().size() > 6);
        act("simulated pallets", () -> {
            check("seed 7 was sent", lastAction().contains("\"seed\":7"));
            check("SIM- pallets are marked", rows("pallet-row").stream().anyMatch(r -> text(r).contains("SIMULATED")) || listed() > 6);
            say("after simulate: " + text("pallet-count"));
            check("Remove is offered", shown("simulate-clear"));
            click("simulate-clear");
        }, () -> idle() && pallets().size() == 6);

        // ---- a pallet by hand
        act("a new pallet", () -> {
            check("Remove is gone", !shown("simulate-clear"));
            type("new-pallet-label", "PLT-900");
            click("new-pallet");
        }, () -> idle() && shown("pallet-title") && text("pallet-title").equals("PLT-900"));
        act("an empty pallet", () -> {
            check("the label field is emptied", value("new-pallet-label").isEmpty());
            say("empty pallet: " + text("pallet-detail"));
            say("lines to add: " + optionLabels("add-boxes-line"));
            check("C-300 can be added", optionLabels("add-boxes-line").stream().anyMatch(l -> l.contains("C-300")));
            choose("add-boxes-line", optionValues("add-boxes-line").get(1));
            type("add-boxes-count", "20");
            click("add-boxes");
        }, () -> idle() && shown("pallet-contents") && text("pallet-contents").contains("C-300"));
        act("20 boxes on it", () -> {
            check("86 boxes on pallets", text("pallet-count").equals("7 pallets · 86 boxes on them"));
            click("pallet-mark-packed");
        }, () -> idle() && text("detail-packing").equals("Packed"));
        act("move boxes", () -> click(rows("move-boxes").get(0), "move-boxes"), () -> shown("move-count"));
        act("the move editor", () -> {
            say("move to: " + optionLabels("move-to"));
            check("the count starts with all", value("move-count").equals("20"));
            type("move-count", "4");
            choose("move-to", "PLT-001");
            clearCalls();
            click("move-confirm");
        }, () -> idle() && called("wh_apply"));
        act("moved or refused", () -> {
            say("move: " + lastAction() + " -> " + lastToast() + " | error: " + store().get().whError());
            say("PLT-900 now: " + text("pallet-contents"));
        }, () -> true);

        // ---- rename, exception, delete
        act("another pallet to rename", () -> {
            type("new-pallet-label", "TMP-1");
            click("new-pallet");
        }, () -> idle() && shown("pallet-title") && text("pallet-title").equals("TMP-1"));
        act("rename", () -> click("pallet-title"), () -> shown("pallet-rename"));
        act("type the new name", () -> {
            type("pallet-rename", "TMP-2");
            enter("pallet-rename");
        }, () -> idle() && shown("pallet-title") && text("pallet-title").equals("TMP-2"));
        act("report an exception", () -> {
            check("renamed in the project", palletNamed("TMP-2") != null && palletNamed("TMP-1") == null);
            click("pallet-exception");
        }, () -> shown("pallet-exception-mark"));
        act("mark it", () -> {
            say("reasons: " + optionLabels("pallet-exception-reason"));
            choose("pallet-exception-reason", "damaged");
            click("pallet-exception-mark");
        }, () -> idle() && palletNamed("TMP-2").get("exception") != null);
        act("the exception shows", () -> {
            say("exception: " + text("pallet-detail"));
            check("the exception is named", text("pallet-detail").contains("Exception: Freight is damaged"));
            click(button(find("pallet-detail"), "Clear the exception"), "clear");
        }, () -> idle() && palletNamed("TMP-2").get("exception") == null);
        act("delete asks", () -> click("pallet-delete"), () -> shown("confirm-dialog"));
        act("delete", () -> {
            say("question: " + text("confirm-dialog"));
            click("confirm-ok");
        }, () -> idle() && palletNamed("TMP-2") == null);
        act("print and export", () -> {
            check("7 pallets again", pallets().size() == 7);
            clearCalls();
            click("print-labels");
        }, () -> prints() == 2);
        act("export", () -> {
            check("all labels", printed().contains("PLT-001") && printed().contains("PLT-900"));
            click("export-pallets");
        }, () -> called("export_pallets_xlsx") && toast("Pallet workbook saved"));
        act("the workbook of the pallets", () -> {
            say("workbook: " + exported());
            check("a workbook came from the backend", exported().startsWith("xlsx "));
        }, () -> true);
    }

    // ------------------------------------------------------------------ Consolidation

    private static List<Map<String, Object>> plans() {
        return Docs.maps(project(), "consolidations");
    }

    private static Map<String, Object> lastPlan() {
        List<Map<String, Object>> all = plans();
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    /** What the last calculation was asked for, as the end of its request. */
    private static String lastRequest() {
        String p = lastParams("wh_job_start");
        int at = p.lastIndexOf("\"request\"");
        return at < 0 ? "" : p.substring(at);
    }

    private static boolean proposed(String strategy) {
        Map<String, Object> plan = lastPlan();
        return idle() && plan != null && strategy.equals(plan.get("strategy")) && "proposed".equals(plan.get("status")) && shown("consolidation-status");
    }

    private static void consolidationStage() {
        act("open Consolidation", () -> store().setSection("consolidation"), () -> shown("section-consolidation-page") && rows("consolidation-pick").size() == 7);
        act("before anything is chosen", () -> {
            check("No consolidation plan yet", text("section-consolidation-page").contains("No consolidation plan yet")
                    && text("section-consolidation-page").contains("To rearrange the boxes of a single pallet, use Optimize Pallet in the Pallets section."));
            check("the strategies of the backend", optionValues("consolidation-strategy").equals(List.of("stack_pallets", "balanced", "min_pallets",
                    "max_utilization", "min_handling", "best_trailer_fit")));
            say("strategies: " + optionLabels("consolidation-strategy"));
            check("nothing chosen: no consolidation", disabled("consolidate-button") && text("consolidate-button").equals("Consolidate Pallets"));
            check("the hint", text("section-consolidation-page").contains("Choose at least two pallets. Loaded pallets and pallets with an exception "
                    + "cannot be chosen."));
            check("pick all names the number", text("pick-all-eligible").equals("All eligible (7)"));
            say("a pallet: " + text(rows("consolidation-pallet").get(0)));
            say("destinations: " + (shown("consolidation-destination") ? optionLabels("consolidation-destination").toString() : "one only"));
            setChecked((CheckBox) rows("consolidation-pick").get(0), true);
        }, () -> text("consolidate-button").equals("Consolidate Pallets") && checked((CheckBox) rows("consolidation-pick").get(0)));
        act("one pallet is not enough", () -> {
            check("still disabled", disabled("consolidate-button"));
            setChecked((CheckBox) rows("consolidation-pick").get(1), true);
        }, () -> text("consolidate-button").equals("Consolidate 2 pallets") && !disabled("consolidate-button"));
        act("pick all", () -> click("pick-all-eligible"), () -> text("consolidate-button").equals("Consolidate 7 pallets")
                && text("pick-all-eligible").equals("Clear"));
        act("clear", () -> click("pick-all-eligible"), () -> text("consolidate-button").equals("Consolidate Pallets"));
        act("the settings", () -> {
            clearCalls();
            setChecked("allow-mixed-destinations", true);
        }, () -> idle() && Boolean.TRUE.equals(Docs.map(project(), "pallet_settings").get("allow_mixed_destinations")));
        act("keep orders separate", () -> {
            check("a settings action", lastAction().contains("\"type\":\"settings\"") && lastAction().contains("\"allow_mixed_destinations\":true"));
            setChecked("keep-orders-separate", true);
        }, () -> idle() && Boolean.TRUE.equals(Docs.map(project(), "pallet_settings").get("keep_orders_separate")));
        act("and not", () -> setChecked("keep-orders-separate", false),
                () -> idle() && !Boolean.TRUE.equals(Docs.map(project(), "pallet_settings").get("keep_orders_separate")));

        for (String strategy : List.of("balanced", "max_utilization", "min_handling", "best_trailer_fit")) {
            act("strategy " + strategy, () -> {
                choose("consolidation-strategy", strategy);
                if (!text("pick-all-eligible").equals("Clear")) {
                    click("pick-all-eligible");
                }
            }, () -> idle() && strategy.equals(Docs.map(project(), "pallet_settings").get("strategy")) && !disabled("consolidate-button"));
            act("consolidate with " + strategy, () -> {
                clearCalls();
                click("consolidate-button");
            }, () -> proposed(strategy));
            act("the proposal of " + strategy, () -> {
                check("asked with the strategy and the seven pallets", lastRequest().contains("\"strategy\":\"" + strategy + "\"")
                        && lastRequest().contains("\"PLT-900\"") && lastRequest().contains("\"target\":null"));
                check("one plan: a new proposal replaces the last", plans().size() == 1);
                check("Proposed", text("consolidation-status").equals("Proposed — nothing changed"));
                check("a heuristic, and without the tare weight NOT validated", text("consolidation-statement").contains("not a proven minimum")
                        && text("consolidation-statement").contains("NOT validated"));
                say(strategy + ": " + text("consolidation-statement"));
                say(strategy + " figures: " + text("con-pallets") + " | " + text("con-transfers"));
            }, () -> true);
        }
        act("what was compared", () -> {
            say("compared: " + (shown("consolidation-candidates") ? text("consolidation-candidates") : "nothing"));
            say("trailer: " + (shown("con-trailer") ? text("con-trailer") : "none"));
            check("the note on modifying", text("consolidation-plan").contains("To modify it, change the pallets, the strategy or the target on the "
                    + "left and consolidate again: the new proposal replaces this one."));
            click("consolidation-reject");
        }, () -> idle() && "rejected".equals(lastPlan().get("status")));
        act("a rejected plan", () -> {
            check("Rejected", text("consolidation-status").equals("Rejected"));
            check("no approval any more", !shown("consolidation-approve") && !shown("consolidation-reject") && shown("consolidation-delete"));
            click("consolidation-delete");
        }, () -> idle() && plans().isEmpty() && text("section-consolidation-page").contains("No consolidation plan yet"));

        // ---- stacking whole pallets without weights: nothing can be verified, so nothing is proposed
        act("stacking without weights", () -> choose("consolidation-strategy", "stack_pallets"),
                () -> idle() && "stack_pallets".equals(Docs.map(project(), "pallet_settings").get("strategy")));
        act("consolidate by stacking", () -> click("consolidate-button"), () -> proposed("stack_pallets"));
        act("no stack without weights", () -> {
            say("stacking, no weights: " + text("consolidation-statement"));
            say("plan: " + text("consolidation-plan"));
            check("nothing to do, so nothing to approve", Docs.list(lastPlan(), "transfers").isEmpty() && disabled("consolidation-approve"));
            check("no list of steps", !shown("transfer-list") && !shown("print-transfers"));
            click("consolidation-delete");
        }, () -> idle() && plans().isEmpty());

        // ---- fewest pallets, with a target: proposal, approval, transfers, confirmation
        act("fewest pallets", () -> {
            choose("consolidation-strategy", "min_pallets");
            type("consolidation-target", "5");
        }, () -> idle() && "min_pallets".equals(Docs.map(project(), "pallet_settings").get("strategy")));
        act("consolidate to a target", () -> {
            clearCalls();
            click("consolidate-button");
        }, () -> proposed("min_pallets"));
        act("the target was sent", () -> {
            check("target 5", lastRequest().contains("\"target\":5"));
            say("target 5: " + text("consolidation-statement"));
            check("seven pallets become five", text("con-pallets").startsWith("Pallets 7 → 5"));
            type("consolidation-target", "");
            click("pick-all-eligible");
        }, () -> text("consolidate-button").equals("Consolidate Pallets"));
        act("two pallets only", () -> {
            // the other pallets stay as low as they are, so that whole pallets can be stacked later
            setChecked(pickOf("PLT-002"), true);
            setChecked(pickOf("PLT-003"), true);
        }, () -> text("consolidate-button").equals("Consolidate 2 pallets"));
        act("consolidate the two", () -> {
            clearCalls();
            click("consolidate-button");
        }, () -> called("wh_job_start") && proposed("min_pallets") && lastRequest().contains("\"target\":null"));
        act("the proposal", () -> {
            check("Proposed", text("consolidation-status").contains("Proposed"));
            check("only the two were sent", lastRequest().contains("\"labels\":[\"PLT-002\",\"PLT-003\"]"));
            check("not a proven minimum", text("consolidation-statement").contains("not a proven minimum"));
            check("weights NOT validated", text("consolidation-statement").contains("NOT validated"));
            check("a transfer in words", text(rows("transfer-row").get(0)).matches("Transfer \\d+ box(es)? of .+ from PLT-\\d+ to .+"));
            say("transfer: " + text(rows("transfer-row").get(0)));
            say("figures: " + text("con-pallets") + " | " + text("con-transfers"));
            say("results: " + text("result-pallets"));
            check("nothing to tick before approval", rows("transfer-done").isEmpty() && !shown("consolidation-confirm"));
            check("the note under the transfers", text("consolidation-plan").contains("Nothing is moved by approving. After approval, tick each "
                    + "transfer as it is done; the pallet records change only when you confirm them all."));
            click(rows("result-pallet").get(0), "result-pallet");
        }, () -> shown("result-pallet-detail"));
        act("a resulting pallet", () -> {
            say("result: " + text("result-pallet-detail"));
            check("its boxes and where they come from", text("result-pallet-detail").contains("From: "));
            quiet();
        }, () -> true);
        act("picture of the proposal", () -> {
            snap("consolidation-proposal");
            click(rows("result-pallet").get(0), "result-pallet");
        }, () -> !shown("result-pallet-detail"));
        act("nothing changed yet", () -> store().setSection("pallets"), () -> shown("pallet-count") && text("pallet-count").startsWith("7 pallets"));
        act("back", () -> store().setSection("consolidation"), () -> shown("consolidation-approve"));
        act("approve", () -> {
            check("can be approved", !disabled("consolidation-approve"));
            click("consolidation-approve");
        }, () -> idle() && text("consolidation-status").equals("Approved — transfers not confirmed"));
        act("approved: tick the transfers", () -> {
            check("confirmation waits for the ticks", disabled("consolidation-confirm") && text("consolidation-confirm").equals("Confirm transfers carried out"));
            check("an approved plan cannot be removed", !shown("consolidation-delete") && shown("consolidation-reject"));
            clearCalls();
            setChecked((CheckBox) rows("transfer-done").get(0), true);
        }, () -> idle() && Boolean.TRUE.equals(Docs.maps(lastPlan(), "transfers").get(0).get("done")));
        act("one ticked", () -> {
            check("ticked by its index", lastAction().contains("\"type\":\"transfer_done\"") && lastAction().contains("\"index\":0")
                    && lastAction().contains("\"done\":true"));
            check("struck through", rows("transfer-row").get(0).lookupAll(".wh-strike").size() == 1);
            click("print-transfers");
        }, () -> prints() == 3);
        act("the transfer list on paper", () -> {
            check("asked for the transfers of this plan", lastParams("print_pallets").contains("\"what\":\"transfers\"")
                    && lastParams("print_pallets").contains("\"id\":\"" + lastPlan().get("id") + "\""));
            setChecked((CheckBox) rows("transfer-done").get(0), false);
        }, () -> idle() && !Boolean.TRUE.equals(Docs.maps(lastPlan(), "transfers").get(0).get("done")) && disabled("consolidation-confirm"));
        act("tick all", () -> {
            check("not struck any more", rows("transfer-row").get(0).lookupAll(".wh-strike").isEmpty());
            click("transfers-all-done");
        }, () -> idle() && !disabled("consolidation-confirm"));
        act("confirm asks", () -> {
            check("all ticked", disabled("transfers-all-done"));
            click("consolidation-confirm");
        }, () -> shown("confirm-dialog"));
        act("confirm", () -> {
            say("question: " + text("confirm-dialog"));
            check("the question", text("confirm-dialog").contains("Were all transfers carried out?") && text("confirm-dialog").contains("Yes, update the pallets"));
            click("confirm-ok");
        }, () -> idle() && text("consolidation-status").equals("Carried out and confirmed"));
        act("carried out", () -> {
            check("labels of the results can be printed", shown("print-result-labels") && shown("consolidation-delete") && !shown("consolidation-reject"));
            say("emptied: " + Docs.list(lastPlan(), "eliminated"));
            check("the emptied pallets are named", Docs.list(lastPlan(), "eliminated").isEmpty() || text("consolidation-plan").contains("Pallets emptied: "));
            say("pallets to consolidate now: " + rows("consolidation-pick").size());
            click("print-result-labels");
        }, () -> prints() == 4);
    }

    // ------------------------------------------------------------------ Load Planner

    private static Map<String, Object> load() {
        return Docs.map(project(), "load");
    }

    private static Map<String, Object> settings() {
        return Docs.map(project(), "pallet_settings");
    }

    private static boolean pendingPlan() {
        return idle() && Docs.map(load(), "pending") != null && shown("plan-state") && text("plan-state").equals("New plan — not approved");
    }

    private static boolean approvedVersion(long n) {
        Map<String, Object> plan = Docs.map(load(), "plan");
        return idle() && Docs.map(load(), "pending") == null && plan != null && Docs.num(plan, "version") == n
                && shown("plan-state") && text("plan-state").equals("Approved plan, version " + n);
    }

    private static void plannerStage() {
        act("open the Load Planner", () -> store().setSection("planner"), () -> shown("section-planner-page") && shown("planner-truck"));
        act("before a plan", () -> {
            check("the truck", text("planner-truck").contains("53"));
            say("truck block: " + text(find("planner-truck").getParent()));
            say("counts: " + text("planner-counts"));
            check("No pallet loading plan yet", text("section-planner-page").contains("No pallet loading plan yet")
                    && text("section-planner-page").contains("Loose freight that is not on pallets is planned box by box in the Truck section."));
            check("Plan the load", text("plan-load").equals("Plan the load") && !disabled("plan-load"));
            check("the stacking modes", optionValues("stack-mode").equals(List.of("single", "double", "auto")));
            say("stacking: " + optionLabels("stack-mode") + " now " + select("stack-mode").value());
            check("the tare is not entered", value("tare").isEmpty() && text("section-planner-page").contains("Not entered: gross weights are unknown"));
            check("the volume goal has its unit", text("section-planner-page").contains("ft³ of freight (boxes only)"));
            quiet();
        }, () -> true);
        act("picture without a plan", () -> {
            snap("planner-empty");
            clearCalls();
            type("tare", "48");
        }, () -> idle() && Docs.num(settings(), "tare_kg") != null && Math.abs(Docs.num(settings(), "tare_kg") - 21.772) < 0.01);
        act("the tare is entered", () -> {
            check("a settings action", lastAction().contains("\"type\":\"settings\"") && lastAction().contains("\"tare_kg\""));
            check("the hint is gone", !text("section-planner-page").contains("Not entered: gross weights are unknown"));
            choose("stack-mode", "single");
        }, () -> idle() && "single".equals(settings().get("stack_mode")) && !shown("allow-unverified"));
        act("single stack hides the stacking rules", () -> {
            check("no rules for stacks", !shown("stack-same-destination") && !shown("allow-unverified"));
            choose("stack-mode", "double");
        }, () -> idle() && "double".equals(settings().get("stack_mode")) && shown("allow-unverified"));
        act("stacking rules", () -> {
            check("the warning under unverified stacks", text("section-planner-page").contains("Stacks without known weights or load-bearing "
                    + "information. They are marked UNVERIFIED and are not a validated arrangement."));
            setChecked("allow-unverified", true);
        }, () -> idle() && Boolean.TRUE.equals(settings().get("allow_unverified_stacks")));
        act("and back", () -> setChecked("allow-unverified", false), () -> idle() && !Boolean.TRUE.equals(settings().get("allow_unverified_stacks")));
        act("one destination per stack", () -> setChecked("stack-same-destination", !checked("stack-same-destination")), WhCheck::idle);
        act("and back again", () -> setChecked("stack-same-destination", !checked("stack-same-destination")), WhCheck::idle);
        act("automatic stacking", () -> choose("stack-mode", "auto"), () -> idle() && "auto".equals(settings().get("stack_mode")));

        act("Plan by Packed Status", () -> click("mode-by-packed"), () -> idle() && "by_packed".equals(load().get("mode")) && shown("reserve-space"));
        act("the mode", () -> {
            check("pressed", "true".equals(Data.get(find("mode-by-packed"), "pressed")) && "false".equals(Data.get(find("mode-by-truck"), "pressed")));
            check("the mode action", lastAction().contains("\"type\":\"load_mode\"") && lastAction().contains("\"mode\":\"by_packed\""));
            setChecked("reserve-space", true);
        }, () -> idle() && Boolean.TRUE.equals(load().get("reserve")));
        act("no reserve", () -> setChecked("reserve-space", false), () -> idle() && !Boolean.TRUE.equals(load().get("reserve")));
        act("plan the load", () -> {
            clearCalls();
            click("plan-load");
        }, WhScript::pendingPlan);
        act("the new plan", () -> {
            check("a load plan was asked for", lastParams("wh_job_start").contains("\"kind\":\"load_plan\""));
            check("Passed the checks", text("plan-valid").equals("Passed the checks"));
            check("not a proven optimum", text("plan-statement").contains("not a proven optimum"));
            say("statement: " + text("plan-statement"));
            check("the legend", text("status-legend").contains("Packed, ready to load") && text("status-legend").contains("Pallet (deck)"));
            say("legend: " + text("status-legend"));
            say("result: " + text(find("plan-placed").getParent()));
            say("checks: " + text("plan-checks"));
            say("units: " + text("plan-units"));
            check("the first plan has nothing to compare with", !shown("plan-diff") && !shown("show-pending-plan"));
            check("Replan the load", text("plan-load").equals("Replan the load"));
            check("the panel is the pending plan", "true".equals(Data.get(find("plan-panel"), "pending")));
            click(rows("plan-unit").get(0), "plan-unit");
        }, () -> rows("plan-unit").get(0).getStyleClass().contains("wh-row-selected"));
        act("a pallet picked in the list", WhCheck::quiet, () -> true);
        act("picture of the plan", () -> {
            snap("load-plan");
            type("plan-reason", "First plan of the shift");
            clearCalls();
            click("plan-approve");
        }, () -> approvedVersion(1));
        act("version 1", () -> {
            check("approved with the reason", lastAction().contains("\"decision\":\"approve\"") && lastAction().contains("First plan of the shift"));
            check("the history", text("plan-versions").contains("First plan of the shift") && rows("plan-version").size() == 1);
            say("version: " + text("plan-versions"));
            check("on to loading", shown("go-loading") && shown("print-steps") && !shown("plan-approve"));
            click("print-steps");
        }, () -> lastParams("print_pallets").contains("\"what\":\"loading\""));

        // ---- a volume goal, and the whole manifest
        act("a volume goal", () -> {
            type("volume-goal", "2000");
            enter("volume-goal");
        }, () -> idle() && Docs.num(settings(), "volume_goal_m3") != null);
        act("the goal is stored in cubic metres", () -> {
            check("2000 ft³", Math.abs(Docs.num(settings(), "volume_goal_m3") - 2000 * PlannerModel.M3_PER_FT3) < 1e-6);
            say("goal field: " + value("volume-goal"));
            click("mode-by-truck");
        }, () -> idle() && "by_truck".equals(load().get("mode")) && !shown("reserve-space"));
        act("replan by truck", () -> click("plan-load"), () -> pendingPlan() && shown("show-approved-plan"));
        act("two plans side by side", () -> {
            check("the new plan is shown", "true".equals(Data.get(find("show-pending-plan"), "pressed")));
            check("the choice", text("show-pending-plan").equals("New plan (not approved)") && text("show-approved-plan").equals("Approved plan, version 1"));
            check("the comparison", shown("plan-diff") && text("plan-diff").startsWith("Compared with the approved plan: "));
            say("diff: " + text("plan-diff"));
            check("the goal is compared", shown("plan-volume-goal") && text("plan-volume-goal").startsWith("Volume goal 2,000 ft³"));
            say("goal: " + text("plan-volume-goal"));
            click("show-approved-plan");
        }, () -> text("plan-state").equals("Approved plan, version 1"));
        act("the approved plan again", () -> {
            check("no decision on the approved plan", !shown("plan-approve") && shown("go-loading"));
            click("show-pending-plan");
        }, () -> text("plan-state").equals("New plan — not approved"));
        act("reject the new plan", () -> click("plan-reject"), () -> approvedVersion(1) && !shown("show-pending-plan"));
        act("no goal", () -> {
            type("volume-goal", "");
            enter("volume-goal");
        }, () -> idle() && settings().get("volume_goal_m3") == null);
        act("by packed status again", () -> click("mode-by-packed"), () -> idle() && "by_packed".equals(load().get("mode")));
    }

    // ------------------------------------------------------------------ stacks built before loading

    private static void stackingStage() {
        act("what each pallet may carry", () -> {
            // every pallet is told what it may carry, as the measuring block of the Pallets section does for one pallet
            for (Map<String, Object> p : pallets()) {
                if (Docs.list(p, "contents").isEmpty()) {
                    continue;
                }
                store().whAct(Docs.of("type", "pallet_update", "label", p.get("label"), "patch", Docs.of("max_top_load_kg", 400.0)), true);
            }
        }, () -> idle() && pallets().stream().allMatch(p -> Docs.list(p, "contents").isEmpty() || Docs.num(p, "max_top_load_kg") != null));
        act("open Consolidation for stacking", () -> store().setSection("consolidation"), () -> shown("consolidation-strategy"));
        act("stack whole pallets", () -> {
            choose("consolidation-strategy", "stack_pallets");
            if (!text("pick-all-eligible").equals("Clear")) {
                click("pick-all-eligible");
            }
        }, () -> idle() && "stack_pallets".equals(settings().get("strategy")) && !disabled("consolidate-button"));
        act("consolidate by stacking, with weights", () -> click("consolidate-button"), () -> proposed("stack_pallets"));
        act("a stacking plan", () -> {
            say("stacking: " + text("consolidation-statement"));
            say("plan: " + text("consolidation-plan"));
            check("two plans: the list of plans appears", plans().size() == 2 && shown("consolidation-select") && optionLabels("consolidation-select").size() == 2);
            say("plans: " + optionLabels("consolidation-select"));
            check("stacks to build", !Docs.list(lastPlan(), "transfers").isEmpty() && text("consolidation-plan").contains("Stacks to build"));
            check("no box is moved", Docs.num(Docs.map(lastPlan(), "metrics"), "boxes_to_transfer") == 0 && text("con-transfers").startsWith("Boxes moved by hand 0"));
            check("floor positions", text("con-pallets").startsWith("Floor positions"));
            check("a plan that moves no box can be approved", !disabled("consolidation-approve"));
            check("a stack in words", text(rows("transfer-row").get(0)).matches("Set .+ on top of .+ and band them together · .+ high · .+"));
            say("stack: " + text(rows("transfer-row").get(0)));
            quiet();
        }, () -> true);
        act("picture of the stacking plan", () -> {
            snap("consolidation-stacking");
            choose("consolidation-select", Docs.str(plans().get(0), "id"));
        }, () -> text("consolidation-status").equals("Carried out and confirmed"));
        act("the newer plan again", () -> choose("consolidation-select", Docs.str(lastPlan(), "id")), () -> text("consolidation-status").contains("Proposed"));
        act("approve the stacks", () -> click("consolidation-approve"), () -> idle() && text("consolidation-status").contains("Approved"));
        act("tick the stacks", () -> {
            check("Confirm stacks built", text("consolidation-confirm").equals("Confirm stacks built") && disabled("consolidation-confirm"));
            click("transfers-all-done");
        }, () -> idle() && !disabled("consolidation-confirm"));
        act("confirm the stacks", () -> click("consolidation-confirm"), () -> shown("confirm-dialog"));
        act("the stacks are built", () -> {
            check("the question", text("confirm-dialog").contains("Were all stacks built and banded?") && text("confirm-dialog").contains("Yes, record the stacks"));
            click("confirm-ok");
        }, () -> idle() && text("consolidation-status").equals("Carried out and confirmed"));
        act("a stacked pallet in the Pallets section", () -> {
            Map<String, Object> first = Docs.maps(lastPlan(), "transfers").get(0);
            store().selectPallet(Docs.str(first, "from"));
            store().setSection("pallets");
        }, () -> shown("pallet-stack") && shown("pallet-unstack"));
        act("stacked on", () -> {
            say("stack fact: " + text("pallet-stack"));
            check("the stack is a fact of the pallet", text("pallet-stack").matches("Stands on .+, banded to it Unstack"));
            store().setSection("planner");
        }, () -> shown("plan-load"));
        act("replan with the stacks", () -> {
            check("Replan the load", text("plan-load").equals("Replan the load"));
            click("plan-load");
        }, WhScript::pendingPlan);
        act("the plan with banded stacks", () -> {
            say("statement: " + text("plan-statement"));
            say("units: " + text("plan-units"));
            check("banded stacks are named", text("plan-units").contains("Banded stack, loaded as one"));
            check("the comparison with version 1", shown("plan-diff"));
            say("diff: " + text("plan-diff"));
            quiet();
        }, () -> true);
        act("picture of the stacked plan", () -> {
            snap("load-plan-stacks");
            click("plan-approve");
        }, () -> approvedVersion(2));
        act("version 2", () -> {
            check("two versions, the newest first", rows("plan-version").size() == 2 && text(rows("plan-version").get(0)).startsWith("Version 2"));
            click("go-loading");
        }, () -> "loading".equals(store().get().section()) && shown("loading-steps"));
    }

    // ------------------------------------------------------------------ Loading Mode

    private static final String[] NAMES = new String[4];
    private static final int[] COUNTS = new int[4];

    /** The check box of a pallet in the list of the Consolidation section. */
    private static CheckBox pickOf(String label) {
        for (Node row : rows("consolidation-pallet")) {
            if (label.equals(Data.get(row, "label"))) {
                return (CheckBox) com.warehousecube.ui.kit.Tid.find(row, "consolidation-pick");
            }
        }
        throw new IllegalStateException("No pallet " + label + " in the list");
    }

    private static int moves() {
        return rows("loading-step").size();
    }

    private static String stepLabel(int i) {
        return Data.get(rows("loading-step").get(i), "label");
    }

    private static void loadingStage() {
        act("the sequence", () -> {
            int n = moves();
            check("more than one move", n > 1);
            say("progress: " + text("loading-progress") + " | steps: " + text("loading-steps"));
            check("nothing loaded", text("loading-progress").startsWith("0 of " + n + " moves confirmed loaded"));
            check("the view starts with the empty truck", text("loading-shown").equals("Empty truck") && disabled("loading-prev") && disabled("loading-first")
                    && disabled("loading-follow"));
            check("the first is next", "next".equals(Data.get(rows("loading-step").get(0), "state")));
            check("at least three moves for what follows", n >= 3);
            click("loading-next");
        }, () -> text("loading-shown").startsWith("Step 1 of "));
        act("next again", () -> click("loading-next"), () -> text("loading-shown").startsWith("Step 2 of "));
        act("previous", () -> {
            check("the second move is selected", rows("loading-step").get(1).getStyleClass().contains("wh-row-selected")
                    && text("loading-panel").contains("Selected · step 2 of " + moves()));
            click("loading-prev");
        }, () -> text("loading-shown").startsWith("Step 1 of "));
        act("the slider to the end", () -> slide("loading-slider", moves()), () -> text("loading-shown").equals("Step " + moves() + " of " + moves()));
        act("at the end", () -> {
            check("no further", disabled("loading-next") && disabled("loading-last") && !disabled("loading-follow"));
            click("loading-first");
        }, () -> text("loading-shown").equals("Empty truck"));
        act("last", () -> click("loading-last"), () -> text("loading-shown").equals("Step " + moves() + " of " + moves()));
        act("as loaded now", () -> click("loading-follow"), () -> text("loading-shown").equals("Empty truck") && disabled("loading-follow"));
        act("a banded stack is one move", () -> {
            for (Node row : rows("loading-step")) {
                if (text(row).contains(" + ")) {
                    click(row, "loading-step");
                    return;
                }
            }
            throw new IllegalStateException("No banded stack in the sequence");
        }, () -> shown("loading-stack"));
        act("the stack in the panel", () -> {
            say("stack: " + text("loading-panel"));
            check("with the upper pallet banded on top", text("loading-stack").matches("with .+ banded on top: one stack, one move"));
            check("the size is that of the stack", text("loading-panel").contains("(length along the trailer × width × height of the stack)"));
            check("one move for two pallets", text(rows("loading-step").stream().filter(r -> text(r).contains(" + ")).findFirst().get())
                    .contains("banded stack of two, one move"));
            click("loading-follow");
        }, () -> disabled("loading-follow"));
        act("the pallet to load", () -> {
            NAMES[0] = text("loading-label");
            NAMES[1] = stepLabel(1);
            say("panel: " + text("loading-panel"));
            check("the first of the sequence", NAMES[0].equals(stepLabel(0)) && text("loading-panel").contains("Load now · step 1 of " + moves()));
            check("its position", text("loading-position").contains("from the front wall"));
            check("a banded stack is one move", shown("loading-stack") == text(rows("loading-step").get(0)).contains(" + "));
            check("the confirm button names it", text("confirm-loaded").startsWith(NAMES[0]) && text("confirm-loaded").endsWith("loaded as shown"));
            check("the scan button waits for a label", disabled("loading-scan-confirm"));
            quiet();
        }, () -> true);
        act("picture before loading", () -> {
            snap("loading-start");
            clearCalls();
            type("loading-scan", NAMES[1]);
            enter("loading-scan");
        }, () -> called("wh_apply") && idle() && toastContaining("comes first"));
        act("out of order is refused", () -> {
            say("refusal: " + lastToast());
            check("comes first", lastToast().contains("comes first") && lastAction().contains("\"label\":\"" + NAMES[1] + "\""));
            check("nothing loaded", text("loading-progress").startsWith("0 of "));
            check("the scanned pallet is shown", text("loading-label").equals(NAMES[1]) && text("loading-shown").startsWith("Step 2 of "));
            type("loading-scan", lower(NAMES[0]));
            enter("loading-scan");
        }, () -> idle() && text("loading-progress").startsWith("1 of "));
        act("one loaded", () -> {
            check("the first move is loaded", "loaded".equals(Data.get(rows("loading-step").get(0), "state")));
            check("the scan field is emptied", value("loading-scan").isEmpty());
            check("the view follows the loading", text("loading-shown").startsWith("Step 1 of ") && disabled("loading-follow"));
            check("a mistake can be recorded", shown("undo-last") && text("undo-last").startsWith("Record that "));
            say("undo: " + text("undo-last"));
            quiet();
        }, () -> true);
        act("picture while loading", () -> {
            snap("loading-mode");
            click(rows("loading-step").get(0), "loading-step");
        }, () -> text("loading-panel").contains("Loaded · step 1 of "));
        act("a loaded move", () -> {
            check("nothing else to record for it", !shown("record-elsewhere"));
            click("loading-follow");
        }, () -> disabled("loading-follow"));
        act("confirm with the button", () -> {
            COUNTS[0] = (int) pallets().stream().filter(p -> p.get("loaded") != null).count();
            COUNTS[2] = text("confirm-loaded").contains(" + ") ? 1 : 0;
            COUNTS[3] = 2;
            check("the words of the button", text("confirm-loaded").endsWith(COUNTS[2] == 1 ? " are loaded as shown" : " is loaded as shown"));
            click("confirm-loaded");
        }, () -> idle() && text("loading-progress").startsWith("2 of "));
        act("an exception while loading", () -> {
            COUNTS[1] = (int) pallets().stream().filter(p -> p.get("loaded") != null).count();
            check("a banded stack is loaded with both its pallets", COUNTS[1] - COUNTS[0] == (COUNTS[2] == 1 ? 2 : 1));
            NAMES[3] = text("loading-label");
            say("next now: " + text("loading-panel"));
            click("loading-exception");
        }, () -> shown("confirm-dialog"));
        act("put on hold", () -> {
            check("the question", text("confirm-dialog").contains("Report an exception for " + NAMES[3] + "?") && text("confirm-dialog").contains("Put on hold"));
            clearCalls();
            click("confirm-ok");
        }, () -> idle() && palletNamed(NAMES[3]).get("exception") != null);
        act("on hold", () -> {
            check("the note says where", lastAction().contains("\"reason\":\"hold\"") && lastAction().contains("Reported in Loading Mode"));
            say("after the exception: " + text("loading-panel") + " | review: " + (shown("loading-review") ? text("loading-review") : "none"));
            check("it cannot be loaded now", shown("next-not-ready") && disabled("confirm-loaded") && !shown("record-elsewhere")
                    && text("next-not-ready").startsWith(NAMES[3] + " is not ready"));
            check("the step says so", text(rows("loading-step").get(COUNTS[3])).contains("Not ready"));
            check("the plan asks for review", shown("loading-review") && text("loading-review").contains("The plan needs review before loading goes on"));
            store().whAct(Docs.of("type", "pallet_exception", "label", NAMES[3], "clear", true), true);
        }, () -> idle() && palletNamed(NAMES[3]).get("exception") == null && !shown("next-not-ready"));
        act("somewhere else", () -> {
            NAMES[2] = text("loading-label");
            check("it can be put elsewhere", shown("record-elsewhere") && shown("loading-exception"));
            click("record-elsewhere");
        }, () -> shown("actual-x") && shown("record-elsewhere-confirm"));
        act("the actual position", () -> {
            say("planned: " + value("actual-x") + " / " + value("actual-y"));
            check("the button names the pallet", text("record-elsewhere-confirm").equals("Record " + NAMES[2] + " there"));
            type("actual-x", "");
        }, () -> disabled("record-elsewhere-confirm"));
        act("a position is needed", () -> {
            type("actual-x", "300");
            type("actual-y", "0");
        }, () -> !disabled("record-elsewhere-confirm"));
        act("record it", () -> click("record-elsewhere-confirm"), () -> shown("confirm-dialog"));
        act("recorded", () -> {
            check("the question", text("confirm-dialog").contains("Record " + NAMES[2] + " where it actually stands?"));
            clearCalls();
            click("confirm-ok");
        }, () -> idle() && shown("loading-review"));
        act("the plan needs review", () -> {
            check("300 in is 762 cm", lastAction().contains("\"x_cm\":762") && lastAction().contains("\"y_cm\":0") && lastAction().contains("\"on\":\"\""));
            say("review: " + text("loading-review"));
            check("a different position", text("loading-review").contains("different position"));
            check("the editor is closed", !shown("actual-x"));
            quiet();
        }, () -> true);
        act("picture of the review", () -> {
            snap("loading-review");
            click(button(find("loading-review"), "Replan in the Load Planner"), "replan link");
        }, () -> "planner".equals(store().get().section()) && shown("plan-review"));
        act("replan around it", () -> click("replan"), WhScript::pendingPlan);
        act("loaded pallets stay", () -> {
            check("the diff says so", text("plan-diff").contains("loaded pallets stay exactly where they are"));
            click("plan-approve");
        }, () -> approvedVersion(3));
        act("back to loading", () -> click("go-loading"), () -> shown("loading-steps") && text("loading-progress").startsWith("3 of "));
        act("loaded where it stands", () -> {
            say("after the replan: " + text("loading-panel"));
            say("steps: " + text("loading-steps"));
            store().selectPallet(NAMES[2]);
            store().setSection("pallets");
        }, () -> shown("pallet-detail") && text("pallet-title").equals(NAMES[2]));
        act("the loaded pallet in the Pallets section", () -> {
            say("loaded pallet: " + text("pallet-detail"));
            check("Loaded, and not as planned", text("detail-loading").equals("Loaded") && text("pallet-detail").contains("300 in from the front wall")
                    && text("pallet-detail").contains("(not as planned)"));
            check("a loaded pallet is locked", shown("pallet-unload") && !shown("pallet-delete") && !shown("optimize-pallet"));
            store().setSection("loading");
        }, () -> shown("loading-steps") && shown("undo-last"));
        act("a mistake", () -> {
            Map<String, Object> last = LoadingModel.lastLoaded(pallets());
            NAMES[1] = Docs.str(last, "label");
            check("the last loaded pallet is named", text("undo-last").equals("Record that " + NAMES[1] + " was unloaded"));
            check("everything is loaded", !shown("loading-complete") || text("loading-complete").contains("Every planned pallet is confirmed loaded"));
            say("complete: " + (shown("loading-complete") ? text("loading-complete") : "not yet"));
            click("undo-last");
        }, () -> shown("confirm-dialog"));
        act("unloaded", () -> {
            check("the question", text("confirm-dialog").contains("Was " + NAMES[1] + " taken off the trailer?")
                    && text("confirm-dialog").contains("Yes, it was unloaded"));
            clearCalls();
            click("confirm-ok");
        }, () -> idle() && called("wh_apply") && palletNamed(NAMES[1]).get("loaded") == null);
        act("print the sequence", () -> {
            say("after unloading: " + text("loading-progress") + " | " + text("loading-panel"));
            check("an unload action", lastAction().contains("\"type\":\"pallet_unload\"") && lastAction().contains("\"label\":\"" + NAMES[1] + "\""));
            clearCalls();
            click(button(find("section-loading-page"), "Print"), "print");
        }, () -> lastParams("print_pallets").contains("\"what\":\"loading\""));
    }

    // ------------------------------------------------------------------ Results

    private static void resultsStage() {
        act("open Results", () -> store().setSection("results"), () -> shown("results-table"));
        act("the figures", () -> {
            say("results: " + text("section-results-page"));
            check("every box is accounted for", text("results-accounting").startsWith("Every box is accounted for: 86 on the manifest = "));
            check("the table", text("results-table").contains("Product cube utilization") && text("results-table").contains("Pallet outline cube utilization")
                    && text("results-table").contains("Actual confirmed loaded") && text("results-table").contains("Forecast final with freight not ready yet"));
            long loaded = pallets().stream().filter(p -> p.get("loaded") != null).count();
            check("confirmed loaded", shown("res-confirmed") && text("res-confirmed").startsWith("Confirmed loaded " + loaded));
            check("boxes and pallets", text("res-boxes").equals("Boxes 86") && shown("res-pallets")
                    && text("res-loaded").startsWith("Pallets loaded " + loaded + " confirmed by the loader"));
            check("the statement of the plan", shown("results-statement"));
            check("the sections", text("section-results-page").contains("Packing and pallets (as recorded)")
                    && text("section-results-page").contains("Trailer, planned from pallets") && text("section-results-page").contains(SafetyNote.TEXT));
            quiet();
        }, () -> true);
        act("picture of the results", () -> {
            snap("results");
            clearCalls();
            click("results-export");
        }, () -> called("export_pallets_xlsx") && idle());
        act("the workbook", () -> {
            say("export: " + exported() + " | " + lastToast());
            check("a workbook was written", exported().startsWith("xlsx ") && lastToast().startsWith("Pallet workbook saved"));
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
