package com.warehousecube.ui.truck;

import com.warehousecube.app.Backend;
import com.warehousecube.ui.MainApp;
import com.warehousecube.ui.dev.DevMain;
import com.warehousecube.ui.dev.HttpBackend;
import com.warehousecube.ui.dev.Snapshot;
import com.warehousecube.ui.kit.DropMenu;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Switch;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.shell.Sections;
import com.warehousecube.ui.state.Store;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.Labeled;
import javafx.scene.control.Slider;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.text.Text;
import javafx.util.Duration;

/**
 * Starts the window against the development server and uses every control of the side
 * panels of the Truck section and of the truck dialogs: adding trucks from the standard
 * equipment and by hand, editing, what is built into the body, saved trucks, the list of
 * trucks, the freight block, the search settings, running and cancelling an optimization,
 * the results, several trucks, adjusting and the exports. Prints one line per check and
 * exits with 0 when all of them held.
 *
 * <pre>{@code TruckCheck [--theme light|dark] [--size 1440x900] [--snapshots folder]}</pre>
 *
 * <p>The backend's answers are passed through, except that it is made to look like the
 * desktop backend (so nothing is handed to a browser), that saving the project and writing
 * a printout are refused (so no dialog of the system comes up), and that every call is noted.
 * With {@code --snapshots} pictures of the window are written along the way.
 */
public final class TruckCheck {
    private static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());
    private static final Map<String, String> LAST = new ConcurrentHashMap<>();
    private static final List<Object[]> STEPS = new ArrayList<>();
    private static int failures;
    private static int checks;
    private static Scene scene;
    private static Store store;
    private static Path snapshots;
    private static String suffix = "";

    private TruckCheck() {
    }

    public static void main(String[] args) throws Exception {
        String size = "1440x900";
        String theme = "light";
        for (int i = 0; i + 1 < args.length; i += 2) {
            switch (args[i]) {
                case "--size" -> size = args[i + 1];
                case "--theme" -> theme = args[i + 1];
                case "--snapshots" -> snapshots = Path.of(args[i + 1]);
                default -> throw new IllegalArgumentException("Unknown option " + args[i]);
            }
        }
        suffix = "-" + theme + "-" + size;
        if (snapshots != null) {
            Files.createDirectories(snapshots);
        }
        Path examples = Path.of(System.getProperty("warehousecube.examples", "../WarehouseCubeApp/examples")).toAbsolutePath().normalize();
        Path freight = examples.resolve("example-freight.xlsx");
        Path manifest = examples.resolve("example-pallet-manifest.xlsx");
        System.setProperty("warehousecube.window", size);
        // the Import button "chooses" this file instead of asking
        System.setProperty("warehousecube.pick", freight.toString());
        Backend real = new HttpBackend(DevMain.base());
        Backend backend = (method, params) -> {
            CALLS.add(method);
            LAST.put(method, params == null ? "" : params);
            if (method.equals("project_save") || method.equals("project_open") || method.equals("print_html")) {
                return "{\"ok\":false,\"error\":\"Refused by the check\"}";
            }
            String answer = real.call(method, params);
            return method.equals("bootstrap") ? answer.replace("\"desktop\": false", "\"desktop\": true") : answer;
        };
        String wantedTheme = theme;
        MainApp.onReady(app -> waitFor(() -> app.store().get().boot() != null || app.store().get().bootError() != null, () -> {
            scene = app.stage().getScene();
            store = app.store();
            String themeBefore = store.get().theme();
            store.setTheme(wantedTheme);
            if (Tid.find(scene, "left-panel") == null) {
                // the middle of the section belongs to other screens: when it cannot be made, an empty one stands in for it
                System.out.println("NOTE    the section could not be built (" + store.get().bootError() + "): the check runs with an empty middle");
                Sections.register(Sections.TRUCK_CENTER, s -> new javafx.scene.layout.StackPane());
                store.clearBootError();
                store.setSection("freight");
                store.setSection("truck");
            }
            script(freight, manifest);
            step(() -> store.setTheme(themeBefore));
            step(Platform::exit);
            runSteps(0);
        }));
        MainApp.launchWith(backend, new String[0]);
        System.out.println(failures == 0 ? "ALL " + checks + " CHECKS PASSED" : failures + " OF " + checks + " CHECKS FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ the script

    private static void script(Path freight, Path manifest) {
        emptyState();
        addFromStandardEquipment();
        unitsAndVerified();
        editor();
        savedAndCustomTrucks();
        truckList();
        freightBlock(freight);
        searchSettings();
        optimizeAndResults();
        cancelling();
        outdated();
        adjustAndExports();
        severalTrucks();
        byPallet(manifest);
    }

    private static void emptyState() {
        // one pause first: the panels are laid out
        step(() -> { });
        step(() -> {
            check("the backend answered the start", store.get().boot() != null);
            check("the left panel and the results panel are shown", shown("left-panel") && shown("results-panel"));
            check("the three steps are shown", shown("step-truck") && shown("step-freight") && shown("step-optimize"));
            check("no truck: the list is not shown, Add truck is", !shown("truck-list") && shown("add-truck") && !shown("truck-summary"));
            check("no plan: the results say so", shown("results-empty") && text("results-empty").contains("No plan yet")
                    && text("results-empty").contains("Add a truck, import the freight and click Optimize Load. The result appears here."));
            check("the results are titled Results", text("results-panel").startsWith("Results"));
            check("Optimize Load is disabled", shown("optimize-button") && find("optimize-button").isDisabled());
            check("the blocker asks for a truck", text("optimize-blocker").equals("Add a truck first (step 1)."));
            check("the import button says Import Excel", text("import-button").equals("Import Excel"));
            check("freight is entered by hand while there is none", text("view-freight").equals("Enter freight by hand"));
            check("Balanced is the chosen mode", current("mode-balanced") && !current("mode-quick") && !current("mode-max_cube"));
            check("one truck is planned", pressed("planning-single") && !pressed("planning-multi") && !shown("multi-options"));
            check("the advanced settings are folded", !shown("advanced-settings"));
            snap("01-empty");
            click("add-truck");
        });
    }

    private static void addFromStandardEquipment() {
        step(() -> {
            check("Add truck opens its dialog", "addTruck".equals(store.get().dialog()) && shown("add-truck-dialog"));
            String words = text("add-truck-dialog");
            check("the dialog has its texts", words.contains("Add a truck") && words.contains("Pick the equipment you are loading. Every value can be changed afterwards.")
                    && words.contains("Standard equipment")
                    && words.contains("Typical preset dimensions — verify against your equipment. Real trailers differ by make, year and options.")
                    && words.contains("Custom truck: enter my own dimensions") && words.contains("Cancel"));
            check("no saved trucks yet", !words.contains("Your saved trucks"));
            check("every preset has its card", Docs.maps(store.get().boot(), "presets").stream().allMatch(p -> shown("preset-" + Docs.str(p, "key"))));
            check("a card shows size and payload", text("preset-dry_van_53").contains("53 ft dry van") && text("preset-dry_van_53").contains("630 × 99 × 108 in")
                    && text("preset-dry_van_53").contains("Payload 45,000 lb"));
            snap("02-add-truck");
            click("preset-dry_van_53");
        });
        step(() -> {
            List<Map<String, Object>> trucks = trucks();
            check("the preset is added and the dialog closed", trucks.size() == 1 && store.get().dialog() == null && !shown("add-truck-dialog"));
            check("it carries the preset's name and key and is not verified", "53 ft dry van".equals(trucks.get(0).get("name"))
                    && "dry_van_53".equals(trucks.get(0).get("preset")) && !Docs.bool(trucks.get(0), "verified"));
            check("the list shows it as the truck in use", shown("truck-list") && all("truck-row").size() == 1 && current(all("truck-row").get(0)));
            check("the summary shows the size in inches", text("truck-dims").equals("630 × 99 × 108 in"));
            check("payload and door are shown", text("truck-summary").contains("45,000 lb") && text("truck-summary").contains("Door"));
            check("the preset notice is shown", text("unverified-notice").contains("Typical preset dimensions — verify against your equipment"));
            check("the blocker now asks for freight", text("optimize-blocker").equals("Import or enter freight first (step 2)."));
        });
        await("the truck is checked by the backend", () -> CALLS.contains("check_truck") && store.get().usableVolumeM3() != null);
        await("the usable volume the backend gave is shown", () -> text("truck-summary").contains("Usable volume") && text("truck-summary").contains("3,898 ft³"));
        step(() -> check("step 1 is done", done("step-truck") && !done("step-freight")));
    }

    private static void unitsAndVerified() {
        step(() -> store.setUnits("cm", "kg"));
        step(() -> {
            check("centimetres", text("truck-dims").equals("1,600.2 × 251.5 × 274.3 cm"));
            store.setUnits("ft", "lb");
        });
        step(() -> {
            check("feet", text("truck-dims").equals("52.5 × 8.25 × 9 ft"));
            store.setUnits("in", "lb");
        });
        step(() -> {
            check("inches again", text("truck-dims").equals("630 × 99 × 108 in"));
            toggle("verified-toggle");
        });
        step(() -> {
            check("the switch marks the dimensions verified", Docs.bool(trucks().get(0), "verified") && !shown("unverified-notice"));
            toggle("verified-toggle");
        });
        step(() -> {
            check("and not verified again", !Docs.bool(trucks().get(0), "verified") && shown("unverified-notice"));
            click("edit-truck");
            check("nothing is saved before the backend has checked the truck", find("truck-save") != null && find("truck-save").isDisabled()
                    && find("save-custom-truck").isDisabled());
        });
    }

    private static void editor() {
        step(() -> {
            check("Edit dimensions opens the editor for this truck", "editTruck".equals(store.get().dialog()) && shown("truck-editor")
                    && Docs.same(store.get().editTruckId(), trucks().get(0).get("id")));
            String words = text("truck-editor");
            check("the editor has its texts", words.contains("Edit 53 ft dry van") && words.contains("Inside dimensions of the loading space, in in and lb.")
                    && words.contains("Verified dimensions") && words.contains("(measured on this equipment)") && words.contains("Loading space")
                    && words.contains("Inside length") && words.contains("Inside width") && words.contains("Inside height") && words.contains("Maximum payload")
                    && words.contains("Door opening width") && words.contains("Door opening height") && words.contains("Keep free under the roof")
                    && words.contains("Keep free at the doors") && words.contains("Axles and supports")
                    && words.contains("Optional. Used to estimate how the weight is shared between the front and the rear.")
                    && words.contains("Front support (kingpin / front axle) from front wall") && words.contains("Rear axle group from front wall")
                    && words.contains("Number of axles") && words.contains("Maximum weight on the front support") && words.contains("Maximum weight on the rear axles")
                    && words.contains("Floor load limit") && words.contains("Built into the body") && words.contains("Freight is never placed inside these.")
                    && words.contains("Nothing is built into the body. Add wheel wells, a refrigeration unit or an area to keep clear if this truck has them.")
                    && words.contains("Note") && words.contains("Save for future use") && words.contains("Save changes") && words.contains("Cancel")
                    && words.contains("Typical preset dimensions — verify against your equipment."));
            check("the fields show the truck", value("truck-name").equals("53 ft dry van") && value("truck-length").equals("630") && value("truck-width").equals("99")
                    && value("truck-height").equals("108") && value("truck-payload").equals("45000"));
        });
        await("the backend checked the draft", () -> !find("truck-save").isDisabled());
        step(() -> {
            check("then both save buttons are enabled", !find("save-custom-truck").isDisabled() && !shown("truck-problems"));
            check("the usable volume stands in the footer", text("truck-editor").contains("Usable volume 3,898 ft³"));
            snap("03-editor");
            type("truck-length", "0");
        });
        step(() -> {
            check("a length of zero is refused by the field itself", text("truck-editor").contains("Must be greater than 0"));
            type("truck-length", "abc");
        });
        step(() -> {
            check("letters are not a number", text("truck-editor").contains("Not a number"));
            type("truck-length", "");
        });
        step(() -> {
            check("an empty length is asked for", text("truck-editor").contains("Required"));
            type("truck-length", "600");
        });
        await("the changed draft is checked", () -> text("truck-editor").contains("Usable volume 3,713 ft³"));
        step(() -> type("truck-payload", "-5"));
        step(() -> {
            check("a negative payload is refused", text("truck-editor").contains("Cannot be negative"));
            type("truck-payload", "");
        });
        step(() -> type("truck-width", "5"));
        await("the backend finds the door wider than the body", () -> shown("truck-problems"));
        step(() -> {
            check("its problems are listed", text("truck-problems").contains("This truck cannot be used yet"));
            check("and nothing can be saved", find("truck-save").isDisabled() && find("save-custom-truck").isDisabled());
            check("the volume is not shown with problems", !text("truck-editor").contains("Usable volume"));
            snap("04-editor-problems");
            type("truck-width", "99");
        });
        await("the problems are gone", () -> !shown("truck-problems") && !find("truck-save").isDisabled());
        step(() -> type("truck-name", "   "));
        step(() -> {
            check("a truck needs a name", text("truck-editor").contains("Give the truck a name") && find("truck-save").isDisabled());
            type("truck-name", "Trailer 12");
        });
        step(() -> click("add-structure-wheel_well"));
        step(() -> {
            check("a wheel well is added as a row", all("structure-row").size() == 1 && !text("truck-editor").contains("Nothing is built into the body."));
            String row = textOf(all("structure-row").get(0));
            check("the row has its fields", row.contains("Kind") && row.contains("Name (optional)") && row.contains("From front wall") && row.contains("From left wall")
                    && row.contains("Above floor") && row.contains("Length") && row.contains("Width") && row.contains("Height")
                    && row.contains("Freight may stand on it") && row.contains("It carries at most") && row.contains("It is part of the floor")
                    && row.contains("A box over a wheel, at the floor along a side wall."));
        });
        await("a structure without a size is a problem", () -> shown("truck-problems"));
        step(() -> {
            List<TextInputControl> inputs = inputs(all("structure-row").get(0));
            // name, from front, from left, above floor, length, width, height, carries at most
            check("the row has eight inputs", inputs.size() == 8);
            inputs.get(0).setText("Left wheel");
            inputs.get(1).setText("400");
            inputs.get(4).setText("40");
            inputs.get(5).setText("12");
            inputs.get(6).setText("10");
            inputs.get(7).setText("500");
        });
        await("the structure is accepted", () -> !shown("truck-problems") && !find("truck-save").isDisabled());
        step(() -> {
            snap("05-editor-structure");
            switches(all("structure-row").get(0)).get(0).toggle();
        });
        step(() -> {
            String row = textOf(all("structure-row").get(0));
            check("a structure that carries nothing has no load fields", !row.contains("It carries at most") && !row.contains("It is part of the floor"));
            check("what was typed stays", inputs(all("structure-row").get(0)).get(0).getText().equals("Left wheel"));
            select(selects(all("structure-row").get(0)).get(0), "keep_clear");
        });
        step(() -> {
            String row = textOf(all("structure-row").get(0));
            check("an area to keep clear has no switch for freight", !row.contains("Freight may stand on it"));
            click("add-structure-shelf");
        });
        step(() -> {
            check("a second structure is added", all("structure-row").size() == 2);
            buttons(all("structure-row").get(1)).get(0).fire();
        });
        step(() -> {
            check("and removed by its button", all("structure-row").size() == 1);
            buttons(all("structure-row").get(0)).get(0).fire();
        });
        step(() -> {
            check("the list is empty again", all("structure-row").isEmpty() && text("truck-editor").contains("Nothing is built into the body."));
            toggle("truck-verified");
        });
        await("the draft is checked again", () -> !find("truck-save").isDisabled());
        step(() -> {
            check("verified: the preset notice leaves the editor", !text("truck-editor").contains("Typical preset dimensions"));
            check("the project is untouched until the truck is saved", "53 ft dry van".equals(trucks().get(0).get("name")));
            click("truck-save");
        });
        step(() -> {
            Map<String, Object> truck = trucks().get(0);
            check("Save changes writes the truck and closes", store.get().dialog() == null && !shown("truck-editor") && "Trailer 12".equals(truck.get("name"))
                    && Math.abs(Docs.num(truck, "length_cm") - 1524.0) < 1e-6 && truck.get("max_payload_kg") == null && Docs.bool(truck, "verified")
                    && Docs.list(truck, "structures").isEmpty());
            check("the panel shows the changed truck", text("truck-dims").equals("600 × 99 × 108 in") && text("truck-summary").contains("not limited")
                    && !shown("unverified-notice") && textOf(all("truck-row").get(0)).contains("Trailer 12"));
        });
    }

    private static void savedAndCustomTrucks() {
        step(() -> click("add-truck"));
        step(() -> click("custom-truck"));
        step(() -> {
            check("Custom truck opens the editor for a new truck", "editTruck".equals(store.get().dialog()) && "new".equals(store.get().editTruckId()) && shown("truck-editor"));
            check("it is titled Custom truck and adds", text("truck-editor").contains("Custom truck") && text("truck-save").equals("Add truck"));
            check("the sizes are empty", value("truck-length").isEmpty() && value("truck-width").isEmpty() && value("truck-height").isEmpty()
                    && value("truck-name").equals("Custom truck"));
        });
        await("a truck without a size has problems", () -> shown("truck-problems") && find("truck-save").isDisabled());
        step(() -> {
            type("truck-length", "200");
            type("truck-width", "80");
            type("truck-height", "70");
            type("truck-name", "Trailer 12");
        });
        step(() -> {
            check("a name another truck has is refused", text("truck-editor").contains("Another truck already has this name") && find("truck-save").isDisabled());
            type("truck-name", "Yard van");
        });
        await("the custom truck is accepted", () -> !shown("truck-problems") && !find("truck-save").isDisabled());
        step(() -> {
            CALLS.clear();
            click("save-custom-truck");
        });
        await("the truck is saved for future use", () -> CALLS.contains("save_custom_truck") && store.get().customTrucks().size() == 1);
        step(() -> {
            check("the saved truck carries the name", "Yard van".equals(store.get().customTrucks().get(0).get("label")));
            click("truck-save");
        });
        step(() -> {
            check("Add truck adds it and makes it the truck in use", trucks().size() == 2 && "Yard van".equals(trucks().get(1).get("name"))
                    && Docs.same(store.get().project().get("active_truck_id"), trucks().get(1).get("id")) && store.get().dialog() == null);
            check("a truck of one's own has the other notice", text("unverified-notice").contains("Dimensions not verified — measure your equipment and confirm"));
            click("add-truck");
        });
        step(() -> {
            String key = Docs.str(store.get().customTrucks().get(0), "key");
            check("the saved truck is offered", text("add-truck-dialog").contains("Your saved trucks") && shown("saved-truck-" + key)
                    && text("saved-truck-" + key).contains("Yard van") && text("saved-truck-" + key).contains("200 × 80 × 70 in")
                    && text("saved-truck-" + key).contains("Payload not set"));
            snap("06-add-truck-saved");
            click("saved-truck-" + key);
        });
        step(() -> {
            check("a saved truck is added under a free name", trucks().size() == 3 && "Yard van 2".equals(trucks().get(2).get("name")) && store.get().dialog() == null);
            click("add-truck");
        });
        step(() -> {
            CALLS.clear();
            ButtonBase delete = buttons(find("add-truck-dialog")).stream().filter(b -> "Delete saved truck Yard van".equals(b.getAccessibleText())).findFirst().orElse(null);
            check("the saved truck has its delete button", delete != null);
            if (delete != null) {
                delete.fire();
            }
        });
        await("the saved truck is deleted", () -> CALLS.contains("delete_custom_truck") && store.get().customTrucks().isEmpty());
        step(() -> {
            check("the dialog no longer offers saved trucks", !text("add-truck-dialog").contains("Your saved trucks") && shown("add-truck-dialog"));
            buttons(find("add-truck-dialog")).stream().filter(b -> "Cancel".equals(b.getText())).findFirst().ifPresent(ButtonBase::fire);
        });
        step(() -> check("Cancel closes the dialog and adds nothing", store.get().dialog() == null && trucks().size() == 3));
    }

    private static DropMenu.Item menuItem(String id) {
        Node node = Tid.find(id);
        return node instanceof DropMenu.Item item ? item : null;
    }

    private static void fireItem(String id) {
        DropMenu.Item item = menuItem(id);
        if (item == null) {
            fail("no menu item " + id);
        } else {
            item.fire();
        }
    }

    private static void truckList() {
        step(() -> {
            check("three rows, the last one in use", all("truck-row").size() == 3 && current(all("truck-row").get(2)) && !current(all("truck-row").get(0)));
            check("a row says what a click does", "Show this truck".equals(Tip.textOf(clickables(all("truck-row").get(0)).get(0)))
                    || "Use this truck".equals(Tip.textOf(clickables(all("truck-row").get(0)).get(0))));
            Snapshot.click(clickables(all("truck-row").get(0)).get(0));
        });
        step(() -> {
            check("a click on a row makes it the truck in use", Docs.same(store.get().project().get("active_truck_id"), trucks().get(0).get("id"))
                    && current(all("truck-row").get(0)) && text("truck-dims").equals("600 × 99 × 108 in"));
            click(Tid.find(all("truck-row").get(2), "truck-menu"));
        });
        step(() -> {
            check("the menu of a row opens with its entries", menuItem("truck-edit") != null && menuItem("truck-rename") != null && menuItem("truck-duplicate") != null
                    && menuItem("truck-remove") != null);
            fireItem("truck-rename");
        });
        step(() -> {
            check("Rename puts an input in the row", shown("truck-rename-input") && value("truck-rename-input").equals("Yard van 2"));
            type("truck-rename-input", "  Spare van ");
            key(find("truck-rename-input"), KeyCode.ENTER);
        });
        step(() -> {
            check("Enter renames, trimmed", "Spare van".equals(trucks().get(2).get("name")) && !shown("truck-rename-input"));
            click(Tid.find(all("truck-row").get(2), "truck-menu"));
        });
        step(() -> fireItem("truck-rename"));
        step(() -> {
            type("truck-rename-input", "Thrown away");
            key(find("truck-rename-input"), KeyCode.ESCAPE);
        });
        step(() -> {
            check("Escape leaves the name", "Spare van".equals(trucks().get(2).get("name")) && !shown("truck-rename-input") && store.get().dialog() == null);
            click(Tid.find(all("truck-row").get(2), "truck-menu"));
        });
        step(() -> fireItem("truck-rename"));
        step(() -> {
            type("truck-rename-input", "Trailer 12");
            key(find("truck-rename-input"), KeyCode.ENTER);
        });
        step(() -> {
            check("a name another truck has is not taken", "Spare van".equals(trucks().get(2).get("name")));
            click(Tid.find(all("truck-row").get(1), "truck-menu"));
        });
        step(() -> fireItem("truck-duplicate"));
        step(() -> {
            check("Duplicate adds a copy under a free name", trucks().size() == 4 && trucks().stream().anyMatch(t -> "Yard van 2".equals(t.get("name"))));
            Map<String, Object> copy = trucks().stream().filter(t -> "Yard van 2".equals(t.get("name"))).findFirst().orElse(null);
            int at = trucks().indexOf(copy);
            click(Tid.find(all("truck-row").get(at), "truck-menu"));
        });
        step(() -> fireItem("truck-remove"));
        step(() -> {
            check("Remove takes the truck away", trucks().size() == 3 && trucks().stream().noneMatch(t -> "Yard van 2".equals(t.get("name"))));
            click(Tid.find(all("truck-row").get(1), "truck-menu"));
        });
        step(() -> fireItem("truck-edit"));
        step(() -> {
            check("Edit dimensions… opens the editor for that row", shown("truck-editor") && Docs.same(store.get().editTruckId(), trucks().get(1).get("id"))
                    && value("truck-name").equals("Yard van"));
            key(scene.getFocusOwner() != null ? scene.getFocusOwner() : scene.getRoot(), KeyCode.ESCAPE);
        });
        step(() -> {
            check("Escape closes the editor", store.get().dialog() == null && !shown("truck-editor"));
            store.removeTruck(Docs.str(trucks().get(2), "id"));
            store.removeTruck(Docs.str(trucks().get(1), "id"));
        });
        step(() -> {
            // back to the standard trailer for the plans that follow
            Map<String, Object> preset = Docs.byKey(Docs.maps(store.get().boot(), "presets"), "key", "dry_van_53");
            store.updateTruck(Docs.merge(trucks().get(0), Docs.with(TruckModel.presetTemplate(preset), "name", "53 ft dry van")));
        });
        await("the truck is in order", () -> trucks().size() == 1 && text("truck-dims").equals("630 × 99 × 108 in") && done("step-truck"));
    }

    private static void freightBlock(Path freight) {
        step(() -> {
            CALLS.clear();
            click("template-xlsx");
        });
        await("the Excel template is asked for", () -> CALLS.contains("template") && LAST.get("template").contains("xlsx") && LAST.get("template").contains("imperial"));
        step(() -> {
            CALLS.clear();
            click("template-csv");
        });
        await("the CSV template is asked for", () -> CALLS.contains("template") && LAST.get("template").contains("csv"));
        step(() -> click("view-freight"));
        step(() -> {
            check("Enter freight by hand opens the freight table", "freight".equals(store.get().dialog()));
            store.openDialog(null);
        });
        step(() -> click("import-button"));
        await("Import Excel takes the chosen file to the import dialog", () -> "import".equals(store.get().dialog()) && store.get().importFile() != null
                && store.get().importFile().name().equals("example-freight.xlsx"));
        step(() -> {
            store.openDialog(null);
            importFile(freight, false);
        });
        await("the example freight is in the project", () -> Docs.list(store.get().project(), "lines").size() == 28 && shown("freight-summary"));
        await("the freight is checked", () -> CALLS.contains("check_lines") && shown("freight-attention"));
        step(() -> {
            check("28 records", text("freight-records").equals("28"));
            check("774 units", text("freight-units").equals("774"));
            String words = text("freight-summary");
            check("the summary names the file and the figures", words.contains("example-freight.xlsx · Freight") && words.contains("Records") && words.contains("Units")
                    && words.contains("Volume") && words.contains("3,842 ft³") && words.contains("Known weight") && words.contains("43,549 lb")
                    && words.contains("Weight unknown") && words.contains("2 records"));
            check("two records need attention", text("freight-attention").contains("2 records need attention"));
            check("the buttons speak of the freight that is there", text("import-button").equals("Import another Excel file") && text("view-freight").equals("View / edit freight"));
            check("step 2 is done and the plan can be made", done("step-freight") && !find("optimize-button").isDisabled() && !shown("optimize-blocker"));
            click("view-freight");
        });
        step(() -> {
            check("View / edit freight opens the freight table", "freight".equals(store.get().dialog()));
            store.openDialog(null);
        });
    }

    private static Map<String, Object> settings() {
        return Docs.map(store.get().project(), "settings");
    }

    private static void searchSettings() {
        step(() -> click("mode-quick"));
        step(() -> {
            check("a click on a mode chooses it", "quick".equals(settings().get("mode")) && current("mode-quick") && !current("mode-balanced"));
            check("a mode names its target", text("mode-quick").contains("Quick") && text("mode-quick").contains("target 2 s"));
            key(find("mode-max_cube"), KeyCode.SPACE);
        });
        step(() -> {
            check("the space bar chooses a mode too", "max_cube".equals(settings().get("mode")) && current("mode-max_cube"));
            click("mode-quick");
        });
        step(() -> click("advanced-toggle"));
        step(() -> {
            check("the advanced settings unfold", shown("advanced-settings"));
            has("the advanced settings have their texts", text("advanced-settings"), "Time limit per truck (seconds)", "Objective",
                    TruckModel.minSupportLabel(defaults()), "Share of a unit's base that must rest on something.", "Support must be under the middle",
                    "Every unit needs a clear path from the doors", "Reach limit over freight", "How far a loader reaches over freight that is already in.",
                    "Weight guard (times heavier than what is below)", "A unit weighs at most this many times each unit it rests on. Empty: off.",
                    "Keep orders together", "Load in delivery stop order", "Stacking rules by category");
            check("the time limit shows the mode's own as placeholder", "2 (Quick)".equals(((TextInputControl) find("time-limit")).getPromptText()));
            snapScrolled("07-advanced", "left-panel", 1);
            type("time-limit", "7");
        });
        step(() -> {
            check("the time limit is stored", Docs.num(settings(), "time_limit_s") == 7.0);
            type("time-limit", "0");
        });
        step(() -> {
            check("less than a second is refused", text("advanced-settings").contains("At least 1") && Docs.num(settings(), "time_limit_s") == 7.0);
            type("time-limit", "");
        });
        step(() -> {
            check("an empty time limit means the mode's own", settings().get("time_limit_s") == null);
            NativeSelect objective = (NativeSelect) find("objective");
            List<Map<String, Object>> objectives = Docs.maps(store.get().boot(), "objectives");
            check("every objective is offered", objective.getItems().size() == objectives.size());
            select(objective, Docs.str(objectives.get(objectives.size() - 1), "key"));
        });
        step(() -> {
            List<Map<String, Object>> objectives = Docs.maps(store.get().boot(), "objectives");
            Map<String, Object> last = objectives.get(objectives.size() - 1);
            check("the objective is stored and described", Docs.same(settings().get("objective"), last.get("key"))
                    && text("advanced-settings").contains(Docs.str(last, "description", "")));
            select((NativeSelect) find("objective"), Docs.str(objectives.get(0), "key"));
            ((Slider) find("min-support")).setValue(65);
        });
        step(() -> {
            check("the slider sets the support", Math.abs(Docs.num(settings(), "min_support") - 0.65) < 1e-9
                    && text("advanced-settings").contains("Minimum support under each unit: 65%"));
            ((Slider) find("min-support")).setValue(TruckModel.minSupportPercent(defaults()));
            for (Switch sw : switches(find("advanced-settings"))) {
                sw.toggle();
            }
        });
        step(() -> {
            Map<String, Object> st = settings();
            check("the four switches write their settings", Docs.bool(st, "require_centered_support") == !Docs.bool(defaults(), "require_centered_support")
                    && Docs.bool(st, "enforce_access") == !Docs.bool(defaults(), "enforce_access")
                    && Docs.bool(st, "keep_orders_together") == !Docs.bool(defaults(), "keep_orders_together")
                    && Docs.bool(st, "enforce_stop_order") == !Docs.bool(defaults(), "enforce_stop_order"));
            for (Switch sw : switches(find("advanced-settings"))) {
                sw.toggle();
            }
            List<TextInputControl> inputs = inputs(find("advanced-settings"));
            check("three number fields", inputs.size() == 3);
            inputs.get(1).setText("40");
            inputs.get(2).setText("1.5");
        });
        step(() -> {
            check("the reach limit is stored in centimetres", Math.abs(Docs.num(settings(), "reach_limit_cm") - 101.6) < 1e-6);
            check("the weight guard is stored", Docs.num(settings(), "weight_guard_ratio") == 1.5);
            List<TextInputControl> inputs = inputs(find("advanced-settings"));
            inputs.get(1).setText("");
            inputs.get(2).setText("");
            click("add-stack-rule");
        });
        step(() -> {
            check("both are off when emptied", settings().get("reach_limit_cm") == null && settings().get("weight_guard_ratio") == null);
            store.setSettings(Docs.of("reach_limit_cm", defaults().get("reach_limit_cm"), "weight_guard_ratio", defaults().get("weight_guard_ratio")));
            List<Map<String, Object>> rules = Docs.maps(settings(), "stack_rules");
            List<String> categories = TruckModel.categories(Docs.maps(store.get().project(), "lines"));
            check("Add rule adds a rule from the categories of the freight", rules.size() == 1 && all("stack-rule").size() == 1
                    && rules.get(0).equals(TruckModel.newRule(categories)));
            List<NativeSelect> selects = selects(all("stack-rule").get(0));
            check("a rule has three selects", selects.size() == 3 && selects.get(1).getItems().size() == 2 && selects.get(0).getItems().size() == categories.size() + 1);
            check("the middle one reads must not stand on", "must not stand on".equals(selects.get(1).getValue().label()));
            snapScrolled("08-stack-rule", "left-panel", 1);
            select(selects.get(1), "yes");
        });
        step(() -> {
            check("allowed is stored", Docs.bool(Docs.maps(settings(), "stack_rules").get(0), "allowed"));
            select(selects(all("stack-rule").get(0)).get(0), "*");
        });
        step(() -> {
            check("the upper category is stored", "*".equals(Docs.maps(settings(), "stack_rules").get(0).get("upper")));
            select(selects(all("stack-rule").get(0)).get(2), "*");
        });
        step(() -> {
            check("the lower category is stored", "*".equals(Docs.maps(settings(), "stack_rules").get(0).get("lower")));
            buttons(all("stack-rule").get(0)).get(0).fire();
        });
        step(() -> {
            check("a rule is removed by its button", Docs.list(settings(), "stack_rules").isEmpty() && all("stack-rule").isEmpty());
            click("advanced-toggle");
        });
        step(() -> check("the advanced settings fold again", !shown("advanced-settings")));
    }

    private static Map<String, Object> defaults() {
        return Docs.map(store.get().boot(), "default_settings");
    }

    private static Map<String, Object> plan() {
        return Store.activePlan(store.get());
    }

    private static void optimizeAndResults() {
        step(() -> {
            check("Quick, one truck, defaults otherwise", "quick".equals(settings().get("mode")) && !TruckModel.multi(store.get()));
            CALLS.clear();
            click("optimize-button");
        });
        await("the optimization is running", () -> store.get().job() != null && shown("job-progress"));
        step(() -> {
            check("the progress replaces the button", !shown("optimize-button") && shown("cancel-button") && shown("job-percent") && shown("job-stage"));
            check("the modes and the planning are locked", find("mode-quick").isDisabled() && find("planning-multi").isDisabled());
            check("the results wait", !shown("results-summary"));
            snap("09-running");
        });
        await("the optimization finished", () -> store.get().job() == null && plan() != null, 120_000);
        step(() -> {
            check("the backend was asked to optimize in Quick mode", CALLS.contains("optimize_start") && LAST.get("optimize_start").contains("\"mode\":\"quick\"")
                    && CALLS.contains("job_status"));
            check("the button is back and no error is shown", shown("optimize-button") && !shown("job-progress") && !shown("job-error"));
            check("step 3 is done", done("step-optimize"));
            Map<String, Object> sum = Docs.map(plan(), "summary");
            check("the results are titled with the truck", text("results-panel").startsWith("Results · Truck 1") && !shown("results-empty"));
            check("the message of the run is shown", shown("job-message") && text("job-message").equals(store.get().jobMessage()));
            check("the cube utilization is the plan's", text("cube-utilization").equals(com.warehousecube.ui.lib.Format.percent(Docs.num(sum, "cube_utilization"), 1)));
            check("weights are missing: geometry only", shown("geometry-only") && text("geometry-only").contains("Geometry-only plan — weights not verified")
                    && text("geometry-only").contains("so payload, stacking weight and weight distribution were not checked.") && !shown("weight-utilization"));
            check("units loaded", text("loaded-units").equals(count(sum, "loaded_units") + " of 774"));
            check("units not loaded", text("unplaced-units").equals(count(sum, "unplaced_units")));
            check("the loaded weight is the known part", text("loaded-weight").endsWith("(known part only)"));
            check("the sections are there", shown("results-load") && shown("results-remaining") && shown("results-run") && shown("results-validation")
                    && shown("results-unplaced") && shown("results-adjust") && shown("results-export") && shown("remaining-length"));
            has("the remaining capacity", text("results-remaining"), "Remaining capacity", "Volume", "Payload", "not verified", "Length at the doors", "Load length");
            check("the run is described", text("result-statement").equals(Docs.str(sum, "result_statement")) && !text("runtime").isEmpty() && !text("strategy").isEmpty()
                    && text("results-run").contains("Strategies tried"));
            check("the plan passed the checks", text("validation-status").equals("Passed") && Docs.bool(plan(), "valid") && !shown("invalid-result") && !shown("violations"));
            List<Map<String, Object>> checksList = Docs.maps(Docs.map(plan(), "validation"), "checks");
            check("every check has its line", !checksList.isEmpty() && checksList.stream().allMatch(c -> {
                Node line = find("check-" + Docs.str(c, "key"));
                return line != null && ResultsModel.checkState(c).equals(line.getProperties().get("data-state")) && textOf(line).contains(ResultsModel.checkWord(c));
            }));
            double left = Docs.num(sum, "unplaced_units");
            check("what was left behind is listed", left > 0 ? shown("unplaced-table") && !all("unplaced-row").isEmpty()
                    && text("results-unplaced").contains("Freight not loaded") : text("results-unplaced").contains("Everything is loaded"));
            check("one plan: no overview of trucks", !shown("multi-overview"));
            check("the exports are offered", shown("export-pdf") && shown("export-xlsx") && shown("export-csv") && shown("export-png") && shown("export-print")
                    && shown("export-save-project") && !find("export-print").isDisabled());
            snap("10-results");
        });
        step(() -> snapScrolled("10b-results-middle", "results-panel", 0.5));
        step(() -> snapScrolled("10c-results-end", "results-panel", 1));
        step(() -> {
            scroll("results-panel", 0);
        });
        step(() -> {
            click("mode-balanced");
        });
        await("another mode makes the plan outdated", () -> store.get().outdated() && shown("outdated-pill") && shown("results-outdated"));
        step(() -> {
            check("the outdated notice has its words", text("results-outdated").contains("Freight or truck changed — re-optimize")
                    && text("results-outdated").contains("These figures describe the earlier data, not what is on the left now."));
            check("the message of the run gives way to it", !shown("job-message"));
            check("adjusting waits for a current plan", find("adjust-button").isDisabled());
            snap("11-outdated");
            click("optimize-button");
        });
        await("the Balanced optimization is running", () -> store.get().job() != null);
        await("and finished", () -> store.get().job() == null && !store.get().outdated(), 180_000);
        step(() -> {
            Map<String, Object> sum = Docs.map(plan(), "summary");
            check("the units loaded are the plan's", text("loaded-units").equals(count(sum, "loaded_units") + " of 774")
                    && text("unplaced-units").equals(count(sum, "unplaced_units")));
            check("the cube utilization is the plan's", text("cube-utilization").equals(com.warehousecube.ui.lib.Format.percent(Docs.num(sum, "cube_utilization"), 1)));
            check("the volumes are in cubic feet", text("results-summary").contains(com.warehousecube.ui.lib.Units.formatVolume(Docs.num(sum, "loaded_volume_m3"), "in"))
                    && text("results-summary").contains("of 3,898 ft³ usable"));
            check("the plan was made in Balanced mode", "balanced".equals(Docs.str(Docs.map(plan(), "settings"), "mode"))
                    && text("result-statement").contains("Balanced"));
            check("the notice counts the units without a weight", text("geometry-only").contains(count(sum, "unknown_weight_units") + " loaded units have no known weight"));
            check("the plan is valid and current", text("validation-status").equals("Passed") && !shown("outdated-pill") && !shown("results-outdated"));
            check("the table of freight not loaded has a row per record", all("unplaced-row").size() == Docs.list(plan(), "unplaced").size());
            snap("12-results-balanced");
            store.setUnits("cm", "kg");
        });
        step(() -> {
            check("metric: the volumes are in cubic metres", text("results-summary").contains("m³") && text("results-remaining").contains("cm"));
            store.setUnits("in", "lb");
        });
    }

    private static void cancelling() {
        step(() -> click("mode-max_cube"));
        await("the plan is outdated", () -> store.get().outdated());
        step(() -> {
            CALLS.clear();
            click("optimize-button");
        });
        await("the long optimization is running and can be cancelled", () -> store.get().job() != null && !store.get().job().id().isEmpty() && shown("cancel-button")
                && !find("cancel-button").isDisabled());
        step(() -> click("cancel-button"));
        await("it stops", () -> store.get().job() == null, 30_000);
        step(() -> {
            check("the backend was told to cancel", CALLS.contains("job_cancel"));
            check("no error is shown and the window stays usable", !shown("job-error") && shown("optimize-button") && !find("optimize-button").isDisabled());
            click("mode-balanced");
        });
    }

    private static void outdated() {
        await("back in Balanced", () -> "balanced".equals(settings().get("mode")));
        step(() -> {
            if (store.get().outdated() || plan() == null || !"balanced".equals(Docs.str(Docs.map(plan(), "settings"), "mode"))) {
                click("optimize-button");
            }
        });
        await("a current Balanced plan", () -> store.get().job() == null && plan() != null && !store.get().outdated(), 180_000);
    }

    private static void adjustAndExports() {
        step(() -> {
            check("Adjust manually is offered", text("adjust-button").equals("Adjust manually") && !find("adjust-button").isDisabled()
                    && text("results-adjust").contains("Move, turn, lock or remove single units. Every change is checked again."));
            click("adjust-button");
        });
        step(() -> {
            check("it switches to adjusting", "adjust".equals(store.get().mode()) && text("adjust-button").equals("Finish adjusting"));
            click("adjust-button");
        });
        step(() -> {
            check("and back", "view".equals(store.get().mode()) && text("adjust-button").equals("Adjust manually"));
            CALLS.clear();
            click("export-csv");
        });
        await("the CSV assignment is written", () -> CALLS.contains("export_csv") && store.get().busy() == null);
        step(() -> {
            CALLS.clear();
            click("export-xlsx");
        });
        await("the Excel report is written", () -> CALLS.contains("export_xlsx") && store.get().busy() == null, 60_000);
        step(() -> {
            CALLS.clear();
            click("export-pdf");
        });
        await("the PDF report is written", () -> CALLS.contains("export_pdf") && store.get().busy() == null, 120_000);
        step(() -> {
            CALLS.clear();
            click("export-png");
        });
        await("the picture is asked for", () -> store.get().busy() == null, 60_000);
        step(() -> {
            CALLS.clear();
            click("export-print");
        });
        await("the printout is asked for", () -> CALLS.contains("print_html") && store.get().busy() == null, 60_000);
        step(() -> {
            CALLS.clear();
            click("export-save-project");
        });
        await("Save project saves", () -> CALLS.contains("project_save"));
    }

    private static void severalTrucks() {
        step(() -> click("planning-multi"));
        step(() -> {
            check("Several trucks is stored and its options appear", TruckModel.multi(store.get()) && pressed("planning-multi") && shown("multi-options")
                    && text("multi-options").contains("The trucks of step 1 are filled in the order listed, each with what the earlier ones left.")
                    && text("multi-options").contains("Add trucks automatically until everything is loaded"));
            check("the truck type to add is preset to the first truck", Docs.same(settings().get("auto_truck_id"), trucks().get(0).get("id")));
            check("without automatic trucks there is no type to choose", !shown("auto-truck") && !shown("max-trucks"));
            check("rows carry their place in the order", textOf(all("truck-row").get(0)).contains("#1"));
            toggle("auto-allocate");
        });
        step(() -> {
            check("automatic trucks are stored and ask for a type and a limit", Docs.bool(settings(), "auto_allocate") && shown("auto-truck") && shown("max-trucks")
                    && text("multi-options").contains("Truck type to add") && text("multi-options").contains("Max trucks"));
            click("add-truck");
        });
        step(() -> click("preset-box_truck_16"));
        step(() -> {
            check("a second truck is added", trucks().size() == 2 && "16 ft box truck".equals(trucks().get(1).get("name")));
            NativeSelect type = (NativeSelect) find("auto-truck");
            check("both trucks are offered as the type to add", type.getItems().size() == 2);
            select(type, Docs.str(trucks().get(1), "id"));
            type("max-trucks", "6");
        });
        step(() -> {
            check("the type to add and the limit are stored", Docs.same(settings().get("auto_truck_id"), trucks().get(1).get("id")) && Docs.num(settings(), "max_trucks") == 6.0);
            type("max-trucks", "0");
        });
        step(() -> {
            check("no fewer than one truck", text("multi-options").contains("At least 1") && Docs.num(settings(), "max_trucks") == 6.0);
            type("max-trucks", "1.5");
        });
        step(() -> {
            check("a whole number of trucks", text("multi-options").contains("Whole number") && Docs.num(settings(), "max_trucks") == 6.0);
            type("max-trucks", "6");
            click(Tid.find(all("truck-row").get(1), "truck-menu"));
        });
        step(() -> {
            List<DropMenu.Item> order = new ArrayList<>();
            DropMenu.Item edit = menuItem("truck-edit");
            if (edit != null && edit.getParent() != null) {
                for (Node n : edit.getParent().getChildrenUnmodifiable()) {
                    if (n instanceof DropMenu.Item item && (textOf(item).contains("Load earlier") || textOf(item).contains("Load later"))) {
                        order.add(item);
                    }
                }
            }
            check("with several trucks a row can be loaded earlier or later", order.size() == 2 && !order.get(0).isDisabled() && order.get(1).isDisabled());
            if (!order.isEmpty()) {
                order.get(0).fire();
            }
        });
        step(() -> {
            check("Load earlier moves the truck up", "16 ft box truck".equals(trucks().get(0).get("name")));
            store.moveTruck(Docs.str(trucks().get(0), "id"), 1);
        });
        await("the plan is outdated by all this", () -> store.get().outdated() && "53 ft dry van".equals(trucks().get(0).get("name")));
        step(() -> {
            snapScrolled("13-multi-options", "left-panel", 1);
            CALLS.clear();
            click("optimize-button");
        });
        await("the optimization for several trucks is running", () -> store.get().job() != null);
        await("and finished", () -> store.get().job() == null && !store.get().outdated(), 400_000);
        step(() -> {
            List<Map<String, Object>> plans = Docs.maps(store.get().project(), "plans");
            check("more than one load came out", plans.size() >= 2 && shown("multi-overview"));
            check("the overview counts the loads", text("loads-required").equals(String.valueOf(plans.size())) && !text("overall-utilization").isEmpty()
                    && shown("multi-remaining") && text("multi-overview").contains("Trailer loads required")
                    && text("multi-overview").contains("Overall cube utilization") && text("multi-overview").contains("Units not loaded on any truck"));
            check("the fleet note is shown", text("fleet-note").equals(ResultsModel.FLEET_NOTE));
            check("every load has its row", plans.stream().allMatch(p -> shown("multi-row-" + Js.str(Docs.num(p, "load_number")))));
            check("what is left is counted over all trucks", text("results-unplaced").contains("Freight not loaded on any truck"));
            snapScrolled("14-multi", "results-panel", 0.85);
            click("multi-row-2");
        });
        step(() -> {
            check("a click on a row shows that load", text("results-panel").startsWith("Results · Truck 2") && current("multi-row-2") && !current("multi-row-1"));
            snap("15-multi-truck-2");
            key(find("multi-row-1"), KeyCode.ENTER);
        });
        step(() -> {
            check("Enter on a row does the same", text("results-panel").startsWith("Results · Truck 1") && current("multi-row-1"));
            CALLS.clear();
            click("export-print");
        });
        await("several loads are printed together", () -> CALLS.contains("print_html") && store.get().busy() == null
                && Docs.maps(store.get().project(), "plans").stream().allMatch(p -> LAST.get("print_html").contains("\"" + Docs.str(p, "id") + "\"")), 120_000);
        step(() -> {
            toggle("auto-allocate");
            click("planning-single");
        });
        step(() -> check("One truck is stored again", !TruckModel.multi(store.get()) && !shown("multi-options") && !Docs.bool(settings(), "auto_allocate")));
    }

    private static void byPallet(Path manifest) {
        step(() -> importFile(manifest, true));
        await("the pallet manifest is in the project", () -> TruckModel.loadedPallets(store.get()) > 0 && shown("plan-by-pallet"), 60_000);
        step(() -> {
            long pallets = TruckModel.loadedPallets(store.get());
            check("freight on pallets is planned by pallet", text("plan-by-pallet").equals("Plan the Load by Pallet") && !find("plan-by-pallet").isDisabled());
            check("the hint counts the pallets", text("pallet-plan-hint").equals(TruckModel.palletHint(pallets)));
            check("box by box stays possible", text("optimize-button").equals("Plan box by box instead (ignores the pallets)"));
            snap("16-by-pallet");
            CALLS.clear();
            click("plan-by-pallet");
        });
        await("the load plan is started in the Load Planner", () -> "planner".equals(store.get().section()) && CALLS.contains("wh_job_start")
                && LAST.get("wh_job_start").contains("load_plan"));
        step(() -> {
            if (store.get().whJob() != null) {
                store.cancelWhJob();
            }
        });
        await("the pallet job is over", () -> store.get().whJob() == null, 120_000);
        step(() -> store.setSection("truck"));
    }

    /** Read a freight file through the backend and put it into the project, as the import dialog does with its defaults. */
    private static void importFile(Path file, boolean warehouse) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (Exception e) {
            fail("cannot read " + file + ": " + e);
            return;
        }
        store.api().importOpen(file.getFileName().toString(), com.warehousecube.ui.state.Api.bytesToBase64(bytes))
                .thenAsync(preview -> store.api().importCommit(Docs.of("token", Docs.str(preview, "token"), "skip_invalid", false)))
                .thenRun(r -> {
                    if (warehouse) {
                        store.importWarehouse(Docs.maps(r, "lines"), Docs.maps(r, "pallets"), "replace", Docs.map(r, "import_info"));
                    } else {
                        store.setLines(Docs.maps(r, "lines"), Docs.map(r, "import_info"));
                    }
                }).rescue(e -> {
                    fail("import of " + file.getFileName() + ": " + e);
                    return null;
                });
    }

    // ------------------------------------------------------------------ looking at the window

    private static List<Map<String, Object>> trucks() {
        return Docs.maps(store.get().project(), "trucks");
    }

    private static String count(Map<String, Object> doc, String key) {
        return com.warehousecube.ui.lib.Format.count(Docs.num(doc, key));
    }

    private static Node find(String id) {
        Node node = Tid.find(scene, id);
        return node != null ? node : Tid.find(id);
    }

    private static List<Node> all(String id) {
        return Tid.findAll(scene, id);
    }

    private static boolean shown(String id) {
        Node node = find(id);
        return node != null && Tid.isShown(node);
    }

    private static boolean pseudo(Node node, String name) {
        return node != null && node.getPseudoClassStates().stream().anyMatch(p -> p.getPseudoClassName().equals(name));
    }

    private static boolean current(String id) {
        return current(find(id));
    }

    private static boolean current(Node node) {
        return pseudo(node, "current");
    }

    private static boolean pressed(String id) {
        return pseudo(find(id), "pressed-on");
    }

    /** A step is done when its badge shows the tick instead of its number. */
    private static boolean done(String stepId) {
        Node step = find(stepId);
        return step != null && Boolean.TRUE.equals(step.getProperties().get("data-done"));
    }

    private static String text(String id) {
        Node node = find(id);
        return node == null ? "" : textOf(node);
    }

    /** Every text a node shows, in the order of the scene graph, separated by line breaks. */
    private static String textOf(Node node) {
        StringBuilder sb = new StringBuilder();
        gather(node, sb);
        return sb.toString().strip();
    }

    private static void gather(Node node, StringBuilder sb) {
        if (!node.isVisible()) {
            return;
        }
        if (node instanceof Text t) {
            sb.append(t.getText());
            return;
        }
        if (node instanceof Labeled l) {
            if (l.getText() != null && !l.getText().isEmpty()) {
                sb.append(l.getText()).append('\n');
            }
            if (l.getGraphic() != null) {
                gather(l.getGraphic(), sb);
            }
            return;
        }
        if (node instanceof TextInputControl) {
            return;
        }
        if (node instanceof Parent p) {
            boolean flow = node instanceof javafx.scene.text.TextFlow;
            for (Node child : p.getChildrenUnmodifiable()) {
                gather(child, sb);
            }
            if (flow) {
                sb.append('\n');
            }
        }
    }

    private static <T> void collect(Node node, Class<T> type, List<T> out) {
        if (type.isInstance(node)) {
            out.add(type.cast(node));
            if (!(node instanceof Clickable)) {
                return;
            }
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                collect(child, type, out);
            }
        }
    }

    private static <T> List<T> inside(Node node, Class<T> type) {
        List<T> out = new ArrayList<>();
        if (node != null) {
            collect(node, type, out);
        }
        return out;
    }

    private static List<TextInputControl> inputs(Node node) {
        return inside(node, TextInputControl.class);
    }

    private static List<Switch> switches(Node node) {
        return inside(node, Switch.class);
    }

    private static List<NativeSelect> selects(Node node) {
        return inside(node, NativeSelect.class);
    }

    private static List<ButtonBase> buttons(Node node) {
        List<ButtonBase> out = inside(node, ButtonBase.class);
        out.removeIf(b -> b.getParent() instanceof NativeSelect);
        return out;
    }

    private static List<Clickable> clickables(Node node) {
        return inside(node, Clickable.class);
    }

    private static String value(String id) {
        return find(id) instanceof TextInputControl t ? t.getText() : "";
    }

    // ------------------------------------------------------------------ using the window

    private static void click(String id) {
        Node node = find(id);
        if (node == null) {
            fail("nothing to click: " + id);
            return;
        }
        click(node);
    }

    private static void click(Node node) {
        if (node == null) {
            fail("nothing to click");
        } else if (node.isDisabled()) {
            fail("disabled, cannot be clicked: " + Tid.get(node));
        } else {
            Snapshot.click(node);
        }
    }

    private static void toggle(String id) {
        if (find(id) instanceof Switch sw) {
            sw.toggle();
        } else {
            fail("no switch " + id);
        }
    }

    private static void type(String id, String text) {
        if (find(id) instanceof TextInputControl t) {
            t.requestFocus();
            t.setText(text);
        } else {
            fail("no input " + id);
        }
    }

    private static void select(NativeSelect select, String value) {
        for (NativeSelect.Option o : select.getItems()) {
            if (o.value().equals(value)) {
                select.getSelectionModel().select(o);
                return;
            }
        }
        fail("no option " + value);
    }

    private static void key(Node target, KeyCode code) {
        Event.fireEvent(target, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false));
    }

    private static void scroll(String panelId, double to) {
        for (javafx.scene.control.ScrollPane pane : inside(find(panelId), javafx.scene.control.ScrollPane.class)) {
            pane.setVvalue(to);
            return;
        }
    }

    /** Scroll a panel and take the picture once it is laid out again. */
    private static void snapScrolled(String name, String panelId, double to) {
        scroll(panelId, to);
        pause(250, () -> snap(name));
    }

    private static void snap(String name) {
        if (snapshots != null) {
            Snapshot.write(scene, snapshots.resolve(name + suffix + ".png"));
        }
    }

    // ------------------------------------------------------------------ steps and checks

    private static void step(Runnable r) {
        STEPS.add(new Object[] {r});
    }

    private static void await(String what, BooleanSupplier ready) {
        await(what, ready, 15_000);
    }

    /** Wait until something holds, and count it as a check. */
    private static void await(String what, BooleanSupplier ready, long timeoutMillis) {
        STEPS.add(new Object[] {what, ready, timeoutMillis});
    }

    private static void runSteps(int at) {
        if (at >= STEPS.size()) {
            return;
        }
        Object[] step = STEPS.get(at);
        if (step.length == 1) {
            try {
                ((Runnable) step[0]).run();
            } catch (Throwable t) {
                failures++;
                checks++;
                System.out.println("FAILED  step " + at + " threw " + t);
                t.printStackTrace(System.out);
            }
            pause(450, () -> runSteps(at + 1));
        } else {
            poll((String) step[0], (BooleanSupplier) step[1], System.currentTimeMillis() + (Long) step[2], () -> pause(300, () -> runSteps(at + 1)));
        }
    }

    private static void poll(String what, BooleanSupplier ready, long deadline, Runnable then) {
        boolean ok;
        try {
            ok = ready.getAsBoolean();
        } catch (Throwable t) {
            ok = false;
        }
        if (ok || System.currentTimeMillis() > deadline) {
            check(what, ok);
            then.run();
        } else {
            pause(150, () -> poll(what, ready, deadline, then));
        }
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

    /** A check that a text has every one of these parts; the first one missing is named. */
    private static void has(String what, String text, String... parts) {
        for (String part : parts) {
            if (!text.contains(part)) {
                check(what + " (missing: " + part + ")", false);
                return;
            }
        }
        check(what, true);
    }

    private static void fail(String what) {
        checks++;
        failures++;
        System.out.println("FAILED  " + what);
    }
}
