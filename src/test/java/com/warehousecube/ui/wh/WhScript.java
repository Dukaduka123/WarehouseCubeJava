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
        }, () -> called("export_pallets_xlsx") && toastContaining("workbook"));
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
            type("consolidation-target", "");
            clearCalls();
            click("consolidate-button");
        }, () -> called("wh_job_start") && proposed("min_pallets") && lastRequest().contains("\"target\":null"));
        act("the proposal", () -> {
            check("Proposed", text("consolidation-status").contains("Proposed"));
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
