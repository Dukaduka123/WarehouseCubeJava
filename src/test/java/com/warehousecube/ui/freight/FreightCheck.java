package com.warehousecube.ui.freight;

import com.warehousecube.app.Backend;
import com.warehousecube.ui.MainApp;
import com.warehousecube.ui.dev.DevMain;
import com.warehousecube.ui.dev.HttpBackend;
import com.warehousecube.ui.dev.Snapshot;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.wh.Data;
import com.warehousecube.ui.wh.Hint;
import com.warehousecube.ui.wh.PhoneLink;
import com.warehousecube.ui.wh.ScanSend;
import com.warehousecube.ui.wh.RowList;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Labeled;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.text.Text;
import javafx.util.Duration;

/**
 * Starts the window against the development server and drives the freight screens the way a
 * user does: the import dialog (units to choose, columns, corrections, wrong files, adding
 * and replacing), the freight table (search, filter, sort, edit, add, remove, clear), the
 * Freight section of the pallet workflow (quantities packed, marking rows, orders), and the
 * table with 10,000 lines, whose speed it measures. Prints one line per check and exits with
 * 0 when all of them held.
 *
 * <pre>
 * -Dwarehousecube.port=8794        the development server
 * -Dwarehousecube.examples=DIR     the folder with examples/ and frontend/e2e/fixtures/
 * -Dwarehousecube.snapshots=DIR    where pictures of the stages are written
 * -Dfreightcheck.theme=dark        the theme to run in
 * -Dfreightcheck.only=look         only the stages that are looked at (no 10,000 lines)
 * </pre>
 */
public final class FreightCheck {
    private static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());
    private static final List<String> PARAMS = Collections.synchronizedList(new ArrayList<>());

    private record Step(String name, Runnable action, BooleanSupplier until) {
    }

    private static final List<Step> STEPS = new ArrayList<>();
    private static int failures;
    private static int checks;
    private static MainApp app;
    private static Store store;
    private static Scene scene;
    private static Path examples;
    private static Path work;

    private FreightCheck() {
    }

    public static void main(String[] args) throws Exception {
        if (System.getProperty("warehousecube.window") == null) {
            System.setProperty("warehousecube.window", "1280x720");
        }
        examples = Path.of(System.getProperty("warehousecube.examples", "../WarehouseCubeApp"));
        work = Path.of(System.getProperty("warehousecube.snapshots", "target-freight/snapshots")).toAbsolutePath();
        Files.createDirectories(work);
        Backend real = new HttpBackend(DevMain.base());
        Backend backend = (method, params) -> {
            CALLS.add(method);
            PARAMS.add(method + " " + (params.length() > 20000 ? params.substring(0, 20000) : params));
            return real.call(method, params);
        };
        MainApp.onReady(a -> waitFor(() -> a.store().get().boot() != null || a.store().get().bootError() != null, () -> {
            app = a;
            store = a.store();
            scene = a.stage().getScene();
            script();
            run(0);
        }));
        MainApp.launchWith(backend, new String[0]);
        System.out.println(checks + " checks, " + (failures == 0 ? "ALL CHECKS PASSED" : failures + " CHECK(S) FAILED"));
        System.exit(failures == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ the script

    private static void script() throws RuntimeException {
        String theme = System.getProperty("freightcheck.theme");
        boolean lookOnly = "look".equals(System.getProperty("freightcheck.only"));
        Path fixtures = examples.resolve("frontend/e2e/fixtures");
        Path noUnits = fixtures.resolve("freight-no-units.csv");
        Path manifest = fixtures.resolve("pallet-manifest.csv");
        Path exampleXlsx = examples.resolve("examples/example-freight.xlsx");
        Path exampleCsv = examples.resolve("examples/example-freight.csv");
        Path exampleManifest = examples.resolve("examples/example-pallet-manifest.xlsx");

        act("start", () -> {
            if (theme != null) {
                store.setTheme(theme);
            }
            check("the backend answered the start", store.get().boot() != null);
            store.setSection("freight");
        }, () -> shown("section-freight-page"));

        // ---- the Freight section without freight
        act("empty Freight section", () -> {
            check("empty section says No freight yet", text("section-freight-page").contains("No freight yet"));
            check("and what to import", text("section-freight-page").contains("Import the order manifest: order number, SKU, quantities ordered and "
                    + "packed, box sizes, and the pallet label of what is already on a pallet."));
            check("Import a manifest and Enter freight by hand are offered", shown("freight-import")
                    && text("section-freight-page").contains("Enter freight by hand"));
            snap("freight-section-empty");
            for (Node n : all("section-freight-page", ButtonBase.class)) {
                if (text(n).equals("Enter freight by hand")) {
                    ((ButtonBase) n).fire();
                }
            }
        }, () -> "truck".equals(store.get().section()));
        act("Enter freight by hand leads to the Truck section", () -> {
            check("section is truck", "truck".equals(store.get().section()));
            store.setSection("freight");
        }, () -> shown("freight-import"));

        // ---- a file that is no table
        act("a file that cannot be read", () -> {
            Path wrong = work.resolve("not-a-workbook.xlsx");
            write(wrong, "This is not a workbook.\n");
            pick(wrong);
            click("freight-import");
        }, () -> shown("import-error"));
        act("the error of a wrong file", () -> {
            check("the dialog is open", shown("import-dialog"));
            check("title of the error", text("import-error").startsWith("This file could not be read"));
            check("the backend's reason is shown", text("import-error").length() > "This file could not be read".length() + 5);
            check("the file name is shown", text("import-dialog").contains("not-a-workbook.xlsx"));
            check("no import button, only Close", !shown("import-commit") && buttonNamed("import-dialog", "Close") != null);
            snap("import-wrong-file");
            buttonNamed("import-dialog", "Close").fire();
        }, () -> !shown("import-dialog"));

        // ---- a file that does not say its units, with one bad row
        act("import a file without units", () -> {
            check("Close closed the dialog through the state", store.get().dialog() == null);
            CALLS.clear();
            pick(noUnits);
            click("freight-import");
        }, () -> shown("import-needs") && !loading());
        act("units are asked for", () -> {
            check("import_open was called", CALLS.contains("import_open"));
            check("title and file name", text("import-dialog").contains("Import freight") && text("import-dialog").contains("freight-no-units.csv"));
            check("the size unit is not chosen", "".equals(select("import-length-unit").value()));
            check("its placeholder", "Choose the unit of the size columns".equals(shownOption("import-length-unit")));
            check("the weight unit is not chosen", "Choose the unit of the weight column".equals(shownOption("import-weight-unit")));
            System.out.println("        (units: " + optionLabels("import-length-unit") + ")");
            check("units offered: inches, feet, centimetres, millimetres, metres",
                    optionLabels("import-length-unit").equals(List.of("Choose the unit of the size columns", "Inches (in)", "Feet (ft)",
                            "Centimeters (cm)", "Millimeters (mm)", "Meters (m)")));
            check("weights offered: pounds, kilograms",
                    optionLabels("import-weight-unit").equals(List.of("Choose the unit of the weight column", "Pounds (lb)", "Kilograms (kg)")));
            check("the note that units are never guessed",
                    text("import-needs-unit").equals("The file does not say its units. They are never guessed: choose them."));
            check("what is needed before the rows can be read",
                    text("import-needs").equals("Before the rows can be read Choose the unit of the size columns."));
            check("Import is disabled", find("import-commit").isDisabled());
            check("no sheet choice for a text file", !shown("import-sheet"));
            check("every row waits", rows("import-row").size() == 6 && rows("import-row").stream().allMatch(r -> "pending".equals(Data.get(r, "status"))));
            check("rows say Waiting", text(rows("import-row").get(0)).contains("Waiting"));
            check("columns were suggested from the headers", "Length".equals(select("map-length").value()) && "Qty".equals(select("map-quantity").value()));
            check("required fields are starred", text("import-mapping").contains("Length *") && text("import-mapping").contains("Width *")
                    && text("import-mapping").contains("Height *"));
            check("groups of fields", text("import-mapping").contains("Identity") && text("import-mapping").contains("Size and weight"));
            check("optional fields offer Not in the file", "Not in the file".equals(optionLabels("map-sku").get(0)));
            check("required fields offer Choose a column…", "Choose a column…".equals(optionLabels("map-length").get(0)));
            snap("import-needs-units");
            CALLS.clear();
            choose("map-sku", "Item");
        }, () -> CALLS.contains("import_preview") && !loading());
        act("choose the size unit", () -> {
            check("the SKU column is taken", "Item".equals(select("map-sku").value()));
            choose("import-length-unit", "in");
        }, () -> "in".equals(select("import-length-unit").value()) && !loading());
        act("choose the weight unit", () -> {
            check("now the weight unit is what is needed", text("import-needs").contains("Choose the unit of the weight column."));
            choose("import-weight-unit", "lb");
        }, () -> shown("import-summary") && !loading());
        act("the preview with one bad row", () -> {
            check("5 valid", text("import-valid").equals("5 valid"));
            check("1 with errors", text("import-invalid").equals("1 with errors"));
            check("Import is disabled while a row has errors", find("import-commit").isDisabled());
            check("why", text("import-why").equals("1 row has errors: correct it below, or import the valid rows only."));
            check("skipping is offered", shown("import-skip-invalid"));
            check("the bad row is marked", rows("import-row").stream().filter(r -> "error".equals(Data.get(r, "status"))).count() == 1);
            check("its cell can be corrected", fixes().size() == 1 && "abc".equals(fixes().get(0).getText()));
            check("the reason is the tooltip of the cell", Hint.textOf(fixes().get(0)) != null && !Hint.textOf(fixes().get(0)).isEmpty());
            snap("import-preview");
            setChecked("import-only-problems", true);
        }, () -> rows("import-row").size() == 2);
        act("only rows with problems", () -> {
            check("the row with an error and the row to check are left", rows("import-row").size() == 2
                    && "warning".equals(Data.get(rows("import-row").get(0), "status")) && "error".equals(Data.get(rows("import-row").get(1), "status")));
            setChecked("import-only-problems", false);
        }, () -> rows("import-row").size() == 6);
        act("skip the bad row", () -> setChecked("import-skip-invalid", true), () -> !find("import-commit").isDisabled());
        act("skipping enables the import", () -> {
            check("the button says what is imported", text("import-commit").equals("Import 5 records"));
            setChecked("import-skip-invalid", false);
        }, () -> find("import-commit").isDisabled());
        act("correct the cell", () -> {
            CALLS.clear();
            TextInputControl fix = fixes().get(0);
            fix.requestFocus();
            fix.setText("20");
            key(fix, KeyCode.ENTER);
        }, () -> shown("import-valid") && text("import-valid").equals("6 valid") && !loading());
        act("the corrected preview", () -> {
            check("the correction was sent to the backend", lastParams("import_preview").contains("overrides") && lastParams("import_preview").contains("\"20\""));
            check("no row with errors is left", !shown("import-invalid") && fixes().isEmpty());
            check("Import 6 records", text("import-commit").equals("Import 6 records") && !find("import-commit").isDisabled());
            check("no question about existing freight", !shown("import-replace") && !shown("import-append"));
            click("import-commit");
        }, () -> !shown("import-dialog") && lines().size() == 6);
        act("the freight is in the project", () -> {
            check("import_commit was called", CALLS.contains("import_commit"));
            check("6 records, 165 units", lines().size() == 6 && units() == 165);
            check("the message", toast("6 records imported (165 units)"));
            check("the Freight section now shows the lines", shown("freight-status-table") && rows("freight-status-row").size() == 6);
            store.openDialog("freight");
        }, () -> shown("freight-dialog") && rows("freight-row").size() == 6);

        // ---- the freight table
        act("the freight table", () -> {
            check("6 rows", rows("freight-row").size() == 6);
            check("summary", text("freight-table-summary").startsWith("6 records · 165 units · "));
            check("the units are named", text("freight-dialog").contains("Sizes in in, weights in lb. Click a cell to change it."));
            check("the header names the units", text("sort-length_cm").contains("Length (in)") && text("sort-weight_kg").contains("Weight (lb)"));
            snap("freight-table");
            choose("freight-filter", "no_weight");
        }, () -> rows("freight-row").size() == 1);
        act("filter: without weight", () -> {
            TextInputControl weight = cell(rows("freight-row").get(0), "weight_kg");
            check("the weight is unknown", "".equals(weight.getText()) && "unknown".equals(weight.getPromptText()));
            check("how many are shown", text("freight-shown").contains("1"));
            choose("freight-filter", "all");
        }, () -> rows("freight-row").size() == 6);
        act("search", () -> type("freight-search", "drum"), () -> rows("freight-row").size() == 1);
        act("edit the quantity", () -> {
            check("the row found is the drum", cell(rows("freight-row").get(0), "sku").getText().toLowerCase(Locale.ROOT).contains("drum"));
            TextInputControl qty = cell(rows("freight-row").get(0), "quantity");
            qty.requestFocus();
            qty.setText("4");
            key(qty, KeyCode.ENTER);
        }, () -> units() == 163);
        act("a quantity that is no number is refused", () -> {
            TextInputControl qty = cell(rows("freight-row").get(0), "quantity");
            qty.requestFocus();
            qty.setText("many");
            key(qty, KeyCode.ENTER);
        }, () -> cell(rows("freight-row").get(0), "quantity").getPseudoClassStates().toString().contains("invalid"));
        act("the refusal", () -> {
            TextInputControl qty = cell(rows("freight-row").get(0), "quantity");
            check("nothing was stored", units() == 163);
            check("the tooltip says what is allowed", Hint.textOf(qty) != null && !Hint.textOf(qty).isEmpty());
            System.out.println("        (refusal text: " + Hint.textOf(qty) + ")");
            qty.requestFocus();
            qty.setText("4");
            key(qty, KeyCode.ENTER);
            TextInputControl length = cell(rows("freight-row").get(0), "length_cm");
            length.requestFocus();
            length.setText("30");
            key(length, KeyCode.ENTER);
        }, () -> Math.abs(Docs.num(lineWithSku("DRUM"), "length_cm", 0) - 76.2) < 1e-9);
        act("sizes are typed in the shown unit and stored in centimetres", () -> {
            check("30 in is 76.2 cm", Math.abs(Docs.num(lineWithSku("DRUM"), "length_cm", 0) - 76.2) < 1e-9);
            TextInputControl length = cell(rows("freight-row").get(0), "length_cm");
            length.requestFocus();
            length.setText("24");
            key(length, KeyCode.ENTER);
            type("freight-search", "");
        }, () -> rows("freight-row").size() == 6 && Math.abs(Docs.num(lineWithSku("DRUM"), "length_cm", 0) - 60.96) < 1e-9);
        act("sort by quantity", () -> click("sort-quantity"), () -> "4".equals(cell(rows("freight-row").get(0), "quantity").getText()));
        act("sorted ascending, then descending", () -> {
            check("the smallest quantity is first", "4".equals(cell(rows("freight-row").get(0), "quantity").getText()));
            click("sort-quantity");
        }, () -> "80".equals(cell(rows("freight-row").get(0), "quantity").getText()));
        act("a third click ends the sorting", () -> click("sort-quantity"),
                () -> Docs.str(lines().get(0), "id").equals(Data.get(rows("freight-row").get(0), "line")));
        act("flags and choices", () -> {
            Node first = rows("freight-row").get(0);
            CheckBox stackable = (CheckBox) Data.find(first, "field", "stackable");
            check("the row has its stackable box", stackable != null);
            stackable.fire();
        }, () -> !Boolean.TRUE.equals(lines().get(0).get("stackable")) || !Boolean.FALSE.equals(lines().get(0).get("stackable")));
        Object[] stackableBefore = new Object[1];
        act("the flag is stored", () -> {
            stackableBefore[0] = lines().get(0).get("stackable");
            CheckBox stackable = (CheckBox) Data.find(rows("freight-row").get(0), "field", "stackable");
            check("the box shows the stored flag", Boolean.valueOf(stackable.isSelected()).equals(stackableBefore[0]));
            stackable.fire();
        }, () -> !lines().get(0).get("stackable").equals(stackableBefore[0]));
        act("add a row", () -> click("freight-add"), () -> rows("freight-row").size() == 7
                && cell(rows("freight-row").get(6), "length_cm").getPseudoClassStates().toString().contains("invalid"));
        act("the new row", () -> {
            check("7 rows", rows("freight-row").size() == 7 && lines().size() == 7);
            Node last = rows("freight-row").get(6);
            check("the new row is the last", Docs.str(lines().get(6), "id").equals(Data.get(last, "line")));
            check("its SKU cell has the focus", scene.getFocusOwner() == cell(last, "sku"));
            check("the sizes of the new row are marked as missing", cell(last, "length_cm").getPseudoClassStates().toString().contains("invalid")
                    && cell(last, "height_cm").getPseudoClassStates().toString().contains("invalid"));
            check("the row is marked as wrong", last.getStyleClass().contains("row-danger"));
            check("what is wrong is the tooltip of the cell", Hint.textOf(cell(last, "length_cm")) != null);
            check("2 records need attention", text("freight-dialog").contains("2 records need attention"));
            snap("freight-table-new-row");
            ((ButtonBase) Tid.find(last, "freight-remove")).fire();
        }, () -> rows("freight-row").size() == 6);

        // ---- Scan box: the size of a box from the app WarehouseCube Scan
        PhoneLink phone = PhoneLink.of(store);
        String[] scanLine = {null};
        Object[] sizeBefore = new Object[3];
        List<String> sizeKeys = List.of("length_cm", "width_cm", "height_cm");
        act("Scan box opens its panel", () -> {
            check("the toolbar offers Scan box, and its panel is closed", shown("freight-scan") && !shown("freight-scan-panel"));
            check("the loader's phone is off", !phone.running());
            click("freight-scan");
        }, () -> shown("freight-scan-panel"));
        act("the scan panel", () -> {
            check("it names what is needed", text("freight-scan-panel").contains("Needs the WarehouseCube Scan app on an Android phone with ARCore"));
            check("without a line in hand every scan is a new line", text("freight-scan-panel-target-text").equals("A new freight line for every scan")
                    && !shown("freight-scan-panel-target"));
            if (phone.running()) {
                check("the loader's phone was switched on for it", phone.onForScan());
                check("the address is shown, with its code", ((TextInputControl) find("freight-scan-panel-url")).getText().equals(phone.url())
                        && shown("freight-scan-panel-qr") && !shown("freight-scan-panel-error"));
                check("a request for a new line is open", phone.scan() != null && "new".equals(phone.scan().kind()));
                check("it waits", text("freight-scan-panel-state").equals("Waiting for the phone…"));
                check("it says who can use the address and when that ends", text("freight-scan-panel").contains("Closing this panel switches it off."));
            } else {
                System.out.println("        this computer has no address on a local network: the panel says so, nothing is sent");
                check("why the phone cannot reach this computer is said", shown("freight-scan-panel-error") && !shown("freight-scan-panel-qr"));
            }
            snap("freight-scan-panel");
            cell(rows("freight-row").get(1), "sku").requestFocus();
        }, () -> shown("freight-scan-panel-target"));
        act("the line in hand can be filled", () -> {
            scanLine[0] = Data.get(rows("freight-row").get(1), "line");
            Map<String, Object> line = Docs.find(lines(), l -> scanLine[0].equals(Docs.str(l, "id")));
            for (int i = 0; i < 3; i++) {
                sizeBefore[i] = line.get(sizeKeys.get(i));
            }
            check("the choice names the line", optionLabels("freight-scan-panel-target").equals(
                    List.of("Fill in " + PhoneLink.lineTitle(lines(), line), "A new freight line for every scan")));
            check("what was chosen stays chosen", "new:".equals(select("freight-scan-panel-target").value()));
            choose("freight-scan-panel-target", "line:" + scanLine[0]);
            if (phone.running()) {
                check("the request is for that line now", "line".equals(phone.scan().kind()) && scanLine[0].equals(phone.scan().target()));
                ScanSend.post(phone.url() + "scan", Docs.of("request", phone.scan().id(), "length_cm", 61.2, "width_cm", 40.4, "height_cm", 35.0,
                        "quality", "high"));
            }
        }, () -> !phone.running() || text("freight-scan-panel-state").startsWith("Received at "));
        act("what the phone sent is in the table", () -> {
            if (phone.running()) {
                Map<String, Object> line = Docs.find(lines(), l -> scanLine[0].equals(Docs.str(l, "id")));
                check("the phone was answered: " + ScanSend.answer, ScanSend.answer != null && ScanSend.answer.startsWith("200 {\"ok\": true"));
                check("length, width and height of the line are the scanned ones", Double.valueOf(61.2).equals(Docs.num(line, "length_cm"))
                        && Double.valueOf(40.4).equals(Docs.num(line, "width_cm")) && Double.valueOf(35.0).equals(Docs.num(line, "height_cm")));
                check("the panel says what was filled in", text("freight-scan-panel-result").startsWith("Length, width and height of ")
                        && text("freight-scan-panel-result").endsWith("(scan quality: high)."));
                check("the request stays open for a correction", phone.scan() != null && text("freight-scan-panel-state").endsWith("Scan again to correct it, or close."));
                snap("freight-scan-received");
                store.updateLine(scanLine[0], Docs.of("length_cm", sizeBefore[0], "width_cm", sizeBefore[1], "height_cm", sizeBefore[2]));
            }
            click("freight-scan-panel-close");
        }, () -> !shown("freight-scan-panel"));
        act("the scan panel is closed", () -> {
            check("nothing is waited for", phone.scan() == null);
            check("the loader's phone is off again", !phone.running());
            Map<String, Object> line = Docs.find(lines(), l -> scanLine[0].equals(Docs.str(l, "id")));
            check("the line has the sizes it had", java.util.Objects.equals(line.get("length_cm"), sizeBefore[0])
                    && java.util.Objects.equals(line.get("width_cm"), sizeBefore[1]) && java.util.Objects.equals(line.get("height_cm"), sizeBefore[2]));
        }, () -> true);
        act("removed again", () -> {
            check("6 rows, 163 units", lines().size() == 6 && units() == 163);
            key(scene.getFocusOwner() != null ? scene.getFocusOwner() : scene.getRoot(), KeyCode.ESCAPE);
        }, () -> !shown("freight-dialog"));

        // ---- a second file: add to the freight, or replace it
        act("import the example workbook on top", () -> {
            check("Escape closed the table", store.get().dialog() == null);
            pick(exampleXlsx);
            store.chooseImportFile();
        }, () -> shown("import-summary") && !loading());
        act("the example workbook", () -> {
            check("its units were read from the headers", "in".equals(select("import-length-unit").value()) && "lb".equals(select("import-weight-unit").value()));
            check("28 valid", text("import-valid").equals("28 valid"));
            check("the question about the existing freight", shown("import-replace") && shown("import-append")
                    && text("import-dialog").contains("Current freight (6 records): Replace Add to it / update"));
            check("Import waits for the answer", find("import-commit").isDisabled()
                    && text("import-why").equals("Choose whether to replace the current freight or add to it."));
            snap("import-example");
            ((ButtonBase) find("import-append")).fire();
        }, () -> !find("import-commit").isDisabled());
        act("add to the freight", () -> click("import-commit"), () -> !shown("import-dialog") && lines().size() > 6);
        act("replace the freight", () -> {
            check("28 records were added to the 6", lines().size() == 34);
            check("the message", toast("28 records imported (774 units)"));
            pick(exampleXlsx);
            store.chooseImportFile();
        }, () -> shown("import-summary") && !loading());
        act("choose Replace", () -> ((ButtonBase) find("import-replace")).fire(), () -> !find("import-commit").isDisabled());
        act("import replacing", () -> click("import-commit"), () -> !shown("import-dialog") && lines().size() == 28);
        act("the example freight", () -> {
            check("28 records, 774 units", lines().size() == 28 && units() == 774);
            pick(exampleCsv);
            store.chooseImportFile();
        }, () -> shown("import-summary") && !loading());
        act("the example as a text file", () -> {
            check("28 valid", text("import-valid").equals("28 valid"));
            buttonNamed("import-dialog", "Cancel").fire();
        }, () -> !shown("import-dialog"));
        act("Cancel imports nothing", () -> {
            check("still 28 records", lines().size() == 28);
            store.openDialog("freight");
        }, () -> shown("freight-dialog") && !rows("freight-row").isEmpty());
        act("clear all freight", () -> {
            snap("freight-table-example");
            click("freight-clear");
        }, () -> shown("confirm-dialog") || buttonNamed(null, "Remove all") != null);
        act("the question before clearing", () -> {
            check("the question", textOfScene().contains("Remove all freight?"));
            buttonNamed(null, "Remove all").fire();
        }, () -> lines().isEmpty());
        act("the empty table", () -> {
            check("no rows", rows("freight-row").isEmpty());
            check("what the empty table says", shown("freight-empty") && !text("freight-empty").isEmpty());
            System.out.println("        (empty table: " + text("freight-empty") + ")");
            snap("freight-table-empty");
            click("freight-import");
        }, () -> true);

        // ---- the manifest with packing quantities and pallet labels
        act("import the pallet manifest", () -> {
            store.openDialog(null);
            store.setSection("freight");
            pick(manifest);
        }, () -> !shown("freight-dialog") && shown("freight-import"));
        act("open it from the empty section", () -> click("freight-import"), () -> shown("import-summary") && !loading());
        act("the manifest's columns", () -> {
            check("pallet label column", "Pallet ID".equals(select("map-pallet_label").value()));
            check("quantity packed column", "Qty packed".equals(select("map-qty_packed").value()));
            check("order line column", "Line".equals(select("map-order_line").value()));
            check("8 valid", text("import-valid").equals("8 valid"));
            snap("import-manifest");
            click("import-commit");
        }, () -> !shown("import-dialog") && rows("freight-status-row").size() == 4 && text("total-boxes").contains("86"));
        act("the Freight section", () -> {
            check("4 order lines", rows("freight-status-row").size() == 4);
            check("86 boxes", text("total-boxes").equals("Boxes on the manifest 86"));
            check("66 packed", text("total-packed").startsWith("Packed 66"));
            check("20 in packing", text("total-in-packing").equals("In Packing 20"));
            check("66 on pallets", text("total-on-pallets").equals("On pallets 66"));
            check("the header of the table", text(table("freight-status-table").header()).equals(
                    "Order Line SKU Description Ordered Packed Remaining On pallets Status Pallets Destination"));
            check("a row", text(rowWith("freight-status-row", "A-100")).equals("SO-1 1 A-100 Carton A 24 24 0 24 Packed PLT-001, PLT-002, PLT-003 Columbus, OH"));
            check("a line in packing has a dash for its pallets", text(rowWith("freight-status-row", "C-300")).contains("In Packing –"));
            check("nothing is selected", text("freight-picked").equals("Select rows to update them together")
                    && find("mark-packed").isDisabled() && find("mark-in-packing").isDisabled());
            check("the footnote", text("section-freight-page").contains("A line is Packed when all its boxes are packed. Sizes, weights and handling "
                    + "rules of the freight are edited in the Truck section."));
            check("tooltip of a packed quantity with boxes on pallets",
                    "24 on pallets: the packed quantity cannot be lower".equals(Hint.textOf(packedField("A-100"))));
            snap("freight-status");
            TextInputControl qty = packedField("C-300");
            qty.requestFocus();
            qty.setText("8");
            key(qty, KeyCode.ENTER);
        }, () -> text("total-packed").startsWith("Packed 74"));
        act("a quantity below what is on pallets is refused", () -> {
            check("74 packed", text("total-packed").startsWith("Packed 74") && text("total-in-packing").equals("In Packing 12"));
            TextInputControl qty = packedField("A-100");
            qty.requestFocus();
            qty.setText("3");
            key(qty, KeyCode.ENTER);
        }, () -> "24".equals(packedField("A-100").getText()) && !store.get().whBusy());
        act("Escape puts the stored quantity back", () -> {
            check("the refused quantity went back to 24", "24".equals(packedField("A-100").getText()) && text("total-packed").startsWith("Packed 74"));
            TextInputControl qty = packedField("B-200");
            qty.requestFocus();
            qty.setText("1");
            key(qty, KeyCode.ESCAPE);
        }, () -> "30".equals(packedField("B-200").getText()));
        act("text that is no whole number goes back", () -> {
            TextInputControl qty = packedField("B-200");
            qty.requestFocus();
            qty.setText("2.5");
            key(qty, KeyCode.ENTER);
        }, () -> "30".equals(packedField("B-200").getText()));
        act("filter: in packing", () -> choose("freight-filter", "in_packing"), () -> rows("freight-status-row").size() == 1);
        act("filter: packed", () -> {
            check("the line in packing is C-300", text(rows("freight-status-row").get(0)).contains("C-300"));
            choose("freight-filter", "packed");
        }, () -> rows("freight-status-row").size() == 3);
        act("search", () -> {
            choose("freight-filter", "all");
            type("freight-search", "so-2");
        }, () -> rows("freight-status-row").size() == 2);
        act("search without a match", () -> type("freight-search", "nothing like this"), () -> rows("freight-status-row").isEmpty());
        act("select a line and mark it in packing", () -> {
            check("Nothing matches.", text("freight-status-table").contains("Nothing matches."));
            type("freight-search", "");
        }, () -> rows("freight-status-row").size() == 4);
        act("pick one line", () -> ((CheckBox) all(rowWith("freight-status-row", "D-400"), CheckBox.class).get(0)).fire(),
                () -> text("freight-picked").equals("1 selected"));
        act("mark it In Packing", () -> {
            check("the buttons are enabled", !find("mark-packed").isDisabled() && !find("mark-in-packing").isDisabled());
            CALLS.clear();
            click("mark-in-packing");
        }, () -> CALLS.contains("wh_act") || CALLS.stream().anyMatch(c -> c.startsWith("wh")));
        act("after marking", () -> { }, () -> !store.get().whBusy() && text("freight-picked").startsWith("Select rows")
                || store.toasts().history().stream().anyMatch(t -> "error".equals(t.kind())));
        act("by orders", () -> {
            System.out.println("        (after Mark In Packing of D-400: " + text("total-packed") + "; " + text(rowWith("freight-status-row", "D-400")) + ")");
            click("freight-by-orders");
        }, () -> rows("order-status-row").size() == 2);
        act("the orders", () -> {
            check("2 orders", rows("order-status-row").size() == 2 && rows("freight-status-row").isEmpty());
            check("the header of the table", text(table("freight-status-table").header()).equals(
                    "Order Lines Ordered Packed Remaining On pallets Status Pallets Destination"));
            check("an order", text(rowWith("order-status-row", "SO-1")).startsWith("SO-1 2 54 54 0 54 Packed"));
            snap("freight-status-orders");
            ((CheckBox) find("pick-all")).fire();
        }, () -> text("freight-picked").equals("2 selected"));
        act("mark all packed", () -> click("mark-packed"), () -> text("total-in-packing").equals("In Packing 0"));
        act("everything is packed", () -> {
            check("86 packed, 0 in packing", text("total-packed").startsWith("Packed 86") && text("total-in-packing").equals("In Packing 0"));
            check("the selection is cleared", text("freight-picked").equals("Select rows to update them together"));
            check("the message of the backend", store.toasts().history().stream().anyMatch(t -> "success".equals(t.kind())));
            click("freight-by-lines");
        }, () -> rows("freight-status-row").size() == 4);
        act("the example manifest", () -> {
            check("every line is packed", rows("freight-status-row").stream().allMatch(r -> text(r).contains("Packed")));
            pick(exampleManifest);
            store.chooseImportFile();
        }, () -> (shown("import-summary") || shown("import-needs") || shown("import-error")) && !loading());
        act("replace with the example manifest", () -> {
            check("the example manifest is read", shown("import-summary"));
            System.out.println("        (example manifest: " + text("import-summary") + ")");
            snap("import-example-manifest");
            ((ButtonBase) find("import-replace")).fire();
        }, () -> !find("import-commit").isDisabled());
        act("import it", () -> click("import-commit"), () -> !shown("import-dialog") && !rows("freight-status-row").isEmpty() && !store.get().whBusy());
        act("the example manifest in the Freight section", () -> {
            System.out.println("        (totals: " + text("freight-totals") + ")");
            check("its totals are shown", text("total-boxes").startsWith("Boxes on the manifest") && !text("total-boxes").endsWith(" 0"));
            snap("freight-status-example");
        }, () -> true);

        if (!lookOnly) {
            tenThousand();
        }
        act("done", Platform::exit, () -> true);
    }

    // ------------------------------------------------------------------ 10,000 lines

    private static void tenThousand() {
        Path big = work.resolve("ten-thousand-lines.csv");
        long[] t = new long[4];
        act("10,000 lines: read the file", () -> {
            StringBuilder sb = new StringBuilder("SKU,Description,Qty,Length (in),Width (in),Height (in),Weight (lb),Order,Destination\n");
            for (int i = 0; i < 10000; i++) {
                sb.append("SKU-").append(String.format(Locale.ROOT, "%05d", i)).append(",Carton ").append(i % 97).append(',').append(1 + i % 9).append(',')
                        .append(10 + i % 20).append(',').append(8 + i % 12).append(',').append(6 + i % 10).append(',').append(i % 50 == 0 ? "" : String.valueOf(5 + i % 40))
                        .append(",SO-").append(i / 25).append(",Stop ").append(i % 7).append('\n');
            }
            write(big, sb.toString());
            pick(big);
            t[0] = System.nanoTime();
            store.chooseImportFile();
        }, () -> shown("import-summary") && !loading());
        act("10,000 lines: the preview", () -> {
            System.out.println("MEASURE read and preview 10,000 rows (backend and window): " + ms(t[0]) + " ms");
            check("10,000 valid", text("import-valid").equals("10,000 valid"));
            check("the preview is cut and says so", text("import-dialog").contains("All rows are imported."));
            snap("import-ten-thousand");
            ((ButtonBase) find("import-replace")).fire();
        }, () -> !find("import-commit").isDisabled());
        act("10,000 lines: import", () -> {
            t[0] = System.nanoTime();
            click("import-commit");
        }, () -> !shown("import-dialog") && lines().size() == 10000 && !store.get().whBusy());
        act("10,000 lines: the Freight section", () -> {
            System.out.println("MEASURE import 10,000 rows (backend and window): " + ms(t[0]) + " ms");
            check("the section shows the first 400 and says so", text("freight-status-table").contains("Showing the first 400 of 10,000 rows.")
                    || table("freight-status-table").items().size() == 401);
            RowList<?> list = table("freight-status-table");
            list.scrollTo(400);
        }, () -> true);
        act("10,000 lines: the note under 400 rows", () -> {
            check("the note is the last row", text("freight-status-table").contains("Showing the first 400 of 10,000 rows. Search or filter to narrow "
                    + "the list; the buttons act on every selected row."));
            snap("freight-status-ten-thousand");
            t[0] = System.nanoTime();
            store.openDialog("freight");
        }, () -> shown("freight-dialog") && !rows("freight-row").isEmpty());
        act("10,000 lines: the table opens", () -> {
            System.out.println("MEASURE open the freight table with 10,000 lines: " + ms(t[0]) + " ms");
            check("10,000 rows in the list", table("freight-table").items().size() == 10000);
            int made = Tid.findAll(scene, "freight-row").size();
            System.out.println("MEASURE rows built for 10,000 lines: " + made);
            check("only the rows on screen are built", made < 80);
            snap("freight-table-ten-thousand");
        }, () -> true);
        double[] frames = new double[3];
        boolean[] done = new boolean[1];
        act("10,000 lines: scroll", () -> {
            RowList<?> list = table("freight-table");
            new AnimationTimer() {
                private long last;
                private int n;
                private double sum;
                private double worst;

                @Override
                public void handle(long now) {
                    if (last != 0) {
                        double d = (now - last) / 1e6;
                        sum += d;
                        worst = Math.max(worst, d);
                    }
                    last = now;
                    n++;
                    if (n > 240) {
                        stop();
                        frames[0] = sum / (n - 1);
                        frames[1] = worst;
                        frames[2] = n - 1;
                        done[0] = true;
                        return;
                    }
                    // a different part of the list every frame: 41 rows further, to the end and back
                    int at = n <= 120 ? n * 83 : (240 - n) * 83;
                    list.scrollTo(Math.min(9999, at));
                }
            }.start();
        }, () -> done[0]);
        act("10,000 lines: scrolling speed", () -> {
            System.out.println(String.format(Locale.ROOT, "MEASURE scrolling 10,000 lines, a new part of the list every frame: %.1f ms per frame on average, "
                    + "%.1f ms the slowest, over %.0f frames", frames[0], frames[1], frames[2]));
            check("scrolling keeps up (under 34 ms per frame on average)", frames[0] < 34);
            table("freight-table").scrollTo(5000);
        }, () -> rows("freight-row").stream().anyMatch(r -> Docs.str(lines().get(5000), "id").equals(Data.get(r, "line"))));
        act("10,000 lines: edit a cell", () -> {
            Node row = rows("freight-row").stream().filter(r -> Docs.str(lines().get(5000), "id").equals(Data.get(r, "line"))).findFirst().orElseThrow();
            TextInputControl qty = cell(row, "quantity");
            qty.requestFocus();
            qty.setText("77");
            t[0] = System.nanoTime();
            key(qty, KeyCode.ENTER);
            t[1] = System.nanoTime();
            check("the edit is in the project at once", Docs.num(lines().get(5000), "quantity", 0) == 77);
            Platform.runLater(() -> t[2] = System.nanoTime());
        }, () -> t[2] != 0);
        act("10,000 lines: editing speed", () -> {
            System.out.println(String.format(Locale.ROOT, "MEASURE edit one cell among 10,000 lines: %.1f ms to store it, %.1f ms until the window is free again",
                    (t[1] - t[0]) / 1e6, (t[2] - t[0]) / 1e6));
            check("an edit takes under 100 ms", (t[2] - t[0]) / 1e6 < 100);
            t[0] = System.nanoTime();
            type("freight-search", "SKU-0999");
            t[1] = System.nanoTime();
        }, () -> rows("freight-row").size() == 10);
        act("10,000 lines: search", () -> {
            System.out.println(String.format(Locale.ROOT, "MEASURE search in 10,000 lines: %.1f ms", (t[1] - t[0]) / 1e6));
            check("10 lines match SKU-0999", table("freight-table").items().size() == 10 && text("freight-shown").contains("10"));
            type("freight-search", "");
            t[0] = System.nanoTime();
            click("sort-sku");
            click("sort-sku");
            t[1] = System.nanoTime();
        }, () -> "SKU-09999".equals(cell(rows("freight-row").get(0), "sku").getText()));
        act("10,000 lines: sort", () -> {
            System.out.println(String.format(Locale.ROOT, "MEASURE sort 10,000 lines twice (ascending, descending): %.1f ms", (t[1] - t[0]) / 1e6));
            click("sort-sku");
            t[0] = System.nanoTime();
            click("freight-add");
        }, () -> lines().size() == 10001 && rows("freight-row").stream().anyMatch(r -> Docs.str(lines().get(10000), "id").equals(Data.get(r, "line"))));
        act("10,000 lines: add a row", () -> {
            System.out.println("MEASURE add a row to 10,000 lines and show it: " + ms(t[0]) + " ms");
            Node last = rows("freight-row").stream().filter(r -> Docs.str(lines().get(10000), "id").equals(Data.get(r, "line"))).findFirst().orElseThrow();
            check("the new row is scrolled to and focused", scene.getFocusOwner() == cell(last, "sku"));
            ((ButtonBase) Tid.find(last, "freight-remove")).fire();
        }, () -> lines().size() == 10000);
        act("10,000 lines: close", () -> store.openDialog(null), () -> !shown("freight-dialog"));
    }

    // ------------------------------------------------------------------ the steps

    private static void act(String name, Runnable action, BooleanSupplier until) {
        STEPS.add(new Step(name, action, until));
    }

    private static void run(int at) {
        if (at >= STEPS.size()) {
            return;
        }
        Step step = STEPS.get(at);
        try {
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
            } else if (System.nanoTime() - since > 60_000_000_000L) {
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

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failures++;
        }
        System.out.println((ok ? "ok      " : "FAILED  ") + what);
    }

    private static long ms(long since) {
        return (System.nanoTime() - since) / 1_000_000;
    }

    // ------------------------------------------------------------------ the hands and eyes

    private static void snap(String name) {
        String theme = System.getProperty("freightcheck.theme");
        Snapshot.write(scene, work.resolve("check-" + name + (theme == null ? "" : "-" + theme) + ".png"));
    }

    private static void pick(Path file) {
        System.setProperty("warehousecube.pick", file.toAbsolutePath().toString());
    }

    private static void write(Path file, String text) {
        try {
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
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

    private static Node find(String id) {
        Node best = null;
        for (Node n : Tid.findAll(reach(), id)) {
            if (Tid.isShown(n)) {
                best = n;
            }
        }
        for (Node n : best == null ? Tid.findAll(scene, id) : List.<Node>of()) {
            if (Tid.isShown(n)) {
                best = n;
            }
        }
        if (best == null) {
            throw new IllegalStateException("Nothing on screen has the test identifier " + id);
        }
        return best;
    }

    private static boolean shown(String id) {
        if (id.equals("freight-import") && reach() != scene.getRoot()) {
            return Tid.isShown(Tid.find(reach(), id));
        }
        for (Node n : Tid.findAll(scene, id)) {
            if (Tid.isShown(n)) {
                return true;
            }
        }
        return false;
    }

    private static boolean loading() {
        return textOfScene().contains("Checking…") || textOfScene().contains("Reading ");
    }

    private static void click(String id) {
        Node node = find(id);
        if (node.isDisabled()) {
            throw new IllegalStateException(id + " is disabled");
        }
        if (node instanceof ButtonBase b) {
            b.fire();
        } else {
            Snapshot.click(node);
        }
    }

    private static void key(Node target, KeyCode code) {
        Event.fireEvent(target, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false));
    }

    private static void type(String id, String text) {
        TextInputControl field = (TextInputControl) find(id);
        field.requestFocus();
        field.setText(text);
    }

    private static NativeSelect select(String id) {
        return (NativeSelect) find(id);
    }

    private static void choose(String id, String value) {
        NativeSelect s = select(id);
        for (NativeSelect.Option o : s.getItems()) {
            if (o.value().equals(value)) {
                s.getSelectionModel().select(o);
                return;
            }
        }
        throw new IllegalStateException(id + " does not offer " + value);
    }

    private static String shownOption(String id) {
        NativeSelect.Option o = select(id).getValue();
        return o == null ? null : o.label();
    }

    private static List<String> optionLabels(String id) {
        List<String> out = new ArrayList<>();
        for (NativeSelect.Option o : select(id).getItems()) {
            out.add(o.label());
        }
        return out;
    }

    private static void setChecked(String id, boolean on) {
        CheckBox box = (CheckBox) find(id);
        if (box.isSelected() != on) {
            box.fire();
        }
    }

    /** The rows on screen with a test identifier, from the top down. */
    private static List<Node> rows(String id) {
        List<Node> out = new ArrayList<>();
        for (Node n : Tid.findAll(scene, id)) {
            if (Tid.isShown(n) && n.getParent() != null && n.getParent().getParent() != null) {
                out.add(n);
            }
        }
        out.sort(Comparator.comparingDouble(n -> n.localToScene(0, 0).getY()));
        return out;
    }

    private static Node rowWith(String id, String words) {
        for (Node n : rows(id)) {
            if (text(n).contains(words)) {
                return n;
            }
        }
        throw new IllegalStateException("No row " + id + " with " + words);
    }

    private static RowList<?> table(String id) {
        return (RowList<?>) find(id);
    }

    private static TextInputControl cell(Node row, String field) {
        return (TextInputControl) Data.find(row, "field", field);
    }

    private static TextInputControl packedField(String sku) {
        return (TextInputControl) Tid.find(rowWith("freight-status-row", sku), "qty-packed");
    }

    private static List<TextInputControl> fixes() {
        List<TextInputControl> out = new ArrayList<>();
        for (Node n : Tid.findAll(scene, "import-fix")) {
            if (Tid.isShown(n)) {
                out.add((TextInputControl) n);
            }
        }
        return out;
    }

    private static ButtonBase buttonNamed(String within, String words) {
        Node root = within == null ? scene.getRoot() : find(within);
        for (Node n : all(root, ButtonBase.class)) {
            if (Tid.isShown(n) && text(n).equals(words)) {
                return (ButtonBase) n;
            }
        }
        return null;
    }

    private static List<Node> all(String id, Class<?> type) {
        return all(find(id), type);
    }

    private static List<Node> all(Node root, Class<?> type) {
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

    private static String text(String id) {
        return text(find(id));
    }

    private static String textOfScene() {
        return text(scene.getRoot());
    }

    /** The words on a node, in the order of the tree: labels, buttons, fields. */
    private static String text(Node node) {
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
            sb.append(t.getText()).append(' ');
            return;
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                words(child, sb);
            }
        }
    }

    private static List<Map<String, Object>> lines() {
        return Docs.maps(store.get().project(), "lines");
    }

    private static Map<String, Object> lineWithSku(String sku) {
        for (Map<String, Object> l : lines()) {
            if (sku.equals(l.get("sku"))) {
                return l;
            }
        }
        throw new IllegalStateException("No line " + sku);
    }

    private static long units() {
        long n = 0;
        for (Map<String, Object> l : lines()) {
            n += (long) Docs.num(l, "quantity", 0);
        }
        return n;
    }

    private static boolean toast(String title) {
        return store.toasts().history().stream().anyMatch(t -> title.equals(t.title()));
    }

    private static String lastParams(String method) {
        synchronized (PARAMS) {
            for (int i = PARAMS.size() - 1; i >= 0; i--) {
                if (PARAMS.get(i).startsWith(method + " ")) {
                    return PARAMS.get(i);
                }
            }
        }
        return "";
    }
}
