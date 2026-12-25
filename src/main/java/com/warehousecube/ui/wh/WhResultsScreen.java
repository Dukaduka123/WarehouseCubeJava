package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Results: pallets, consolidation and the trailer plan in figures. What is actual, what
 * could be loaded now and what is only forecast are separate columns; boxes are counted once.
 */
public final class WhResultsScreen extends Page {
    private final Store store;
    private final VBox column = new VBox();
    private final ScrollPane scroll = new ScrollPane(column);
    private String shape = "";

    public WhResultsScreen(Store store) {
        super("section-results-page");
        this.store = store;
        WhStyles.add(this);
        column.getStyleClass().add("wh-results");
        column.setFillWidth(true);
        scroll.getStyleClass().add("wh-xscroll");
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setMinSize(0, 0);
        Watch.on(this, store, s -> new Object[] {s.wh(), !Docs.list(s.project(), "lines").isEmpty(), Docs.list(s.project(), "plans").size(),
            Store.lengthUnit(s), Store.weightUnit(s)}, this::render);
    }

    private void render() {
        Watch.keepingFocus(this, this::draw);
    }

    private void draw() {
        AppState s = store.get();
        Map<String, Object> wh = s.wh();
        if (wh == null) {
            if (!"working".equals(shape)) {
                shape = "working";
                VBox error = new VBox(new WhError(store));
                error.setPadding(new Insets(12));
                getChildren().setAll(error, Ui.grow(new Empty("Working out the figures…")));
            }
            return;
        }
        if (Docs.list(s.project(), "lines").isEmpty()) {
            if (!"nothing".equals(shape)) {
                shape = "nothing";
                getChildren().setAll(Ui.grow(new Empty("Nothing to report yet").words("Import freight first.")));
            }
            return;
        }
        if (!"figures".equals(shape)) {
            shape = "figures";
            getChildren().setAll(Ui.grow(scroll));
        }
        String lengthUnit = Store.lengthUnit(s);
        String weightUnit = Store.weightUnit(s);
        Map<String, Object> results = Docs.map(wh, "results");
        Map<String, Object> t = Docs.map(results, "totals");
        Map<String, Object> c = Docs.map(results, "consolidation");
        Map<String, Object> plan = Docs.map(results, "plan");
        Map<String, Object> m = Docs.map(plan, "metrics");
        List<Node> out = new ArrayList<>();
        out.add(new WhError(store));

        // ---- the heading
        HBox buttons = new HBox(8, new Btn("Export to Excel", Lucide.FILE_SPREADSHEET).size(Btn.Size.SM).variant(Btn.Variant.OUTLINE).iconSize(16)
                .tid("results-export").onClick(store::exportPallets));
        if (plan != null) {
            buttons.getChildren().add(new Btn("Print the loading steps", Lucide.PRINTER).size(Btn.Size.SM).variant(Btn.Variant.OUTLINE).iconSize(16)
                    .tid("results-print").onClick(() -> store.printPallets("loading")));
        }
        out.add(new FlowRow(8, Ui.text("Results", "text-lg font-medium"), buttons).pushRight(buttons));
        List<String> accounting = Vals.texts(results, "accounting");
        out.add(accounting.isEmpty() ? new Callout(Tone.SUCCESS, null, WhResultsModel.accounted(t)).tid("results-accounting")
                : new Callout(Tone.DANGER, "The freight count does not add up", String.join(" ", accounting)).tid("results-accounting"));

        // ---- packing and pallets
        VBox packing = section("Packing and pallets (as recorded)", grid(WhResultsModel.packing(t), 6));
        String simulated = WhResultsModel.simulated(t);
        if (simulated != null) {
            packing.getChildren().add(new Callout(Tone.WARNING, null, simulated));
        }
        out.add(packing);

        // ---- consolidation
        out.add(section("Consolidation", grid(WhResultsModel.consolidation(c), 4)));

        // ---- the trailer
        FlowRow head = new FlowRow(8, Ui.text("Trailer, planned from pallets", "text-sm font-medium"));
        if (plan != null) {
            head.getChildren().addAll(new Pill(Vals.truthy(plan, "valid") ? Tone.SUCCESS : Tone.DANGER, WhResultsModel.planPill(plan)),
                    Ui.text(WhResultsModel.planMode(plan), "text-xs text-muted-foreground"));
        }
        VBox trailer = new VBox(8, head);
        if (plan == null || m == null) {
            trailer.getChildren().add(Txt.flow("text-sm text-muted-foreground", Txt.t("No approved pallet loading plan. "),
                    Txt.link("Open the Load Planner.", () -> store.setSection("planner"))));
        } else {
            trailer.getChildren().add(Tid.set(Ui.wrapped(Vals.str(plan, "statement"), "text-sm"), "results-statement"));
            AutoTable table = new AutoTable(10, 6).tid("results-table").columns(AutoTable.col().shrinkTo(160), AutoTable.col().right(),
                    AutoTable.col().right(), AutoTable.col().right());
            table.head(new Label(), headCell("Actual", "confirmed loaded"), headCell("Loadable now", "loaded + ready pallets"),
                    headCell("Forecast final", "with freight not ready yet"));
            for (WhResultsModel.Three r : WhResultsModel.table(m, lengthUnit)) {
                VBox label = new VBox(Ui.wrapped(r.label(), "text-sm"));
                label.setMinWidth(0);
                if (r.note() != null) {
                    label.getChildren().add(Ui.wrapped(r.note(), "text-xs text-muted-foreground"));
                }
                table.row(label, Ui.text(r.actual(), "tnum text-sm font-medium"), Ui.text(r.loadableNow(), "tnum text-sm font-medium"),
                        Ui.text(r.forecastFinal(), "tnum text-sm font-medium"));
            }
            XScroll frame = new XScroll(table);
            frame.getStyleClass().add("wh-table-frame");
            trailer.getChildren().addAll(frame, grid(WhResultsModel.trailer(m, lengthUnit, weightUnit), 6));
            if (WhResultsModel.hasLeftOut(plan)) {
                VBox list = new VBox(2);
                VBox.setMargin(list, new Insets(4, 0, 0, 0));
                for (String[] u : WhResultsModel.leftOut(plan)) {
                    list.getChildren().add(Txt.flow("text-sm", Txt.b(u[0]), Txt.t(u[1])));
                }
                VBox box = new VBox(Ui.text("Pallets without a position", "text-sm font-medium"), list);
                box.getStyleClass().add("wh-card");
                trailer.getChildren().add(Tid.set(box, "results-left-out"));
            }
            for (Map<String, Object> w : PlannerModel.warnings(Docs.maps(plan, "warnings"), 8)) {
                trailer.getChildren().add(new Callout(PlannerModel.warningTone(w), null, Vals.str(w, "message")));
            }
        }
        out.add(trailer);

        int boxPlans = Docs.list(s.project(), "plans").size();
        if (boxPlans > 0) {
            out.add(Txt.flow("text-sm text-muted-foreground", Txt.t(WhResultsModel.boxPlans(boxPlans)),
                    Txt.link("Truck section", () -> store.setSection("truck")), Txt.t(".")));
        }
        out.add(new SafetyNote());
        column.getChildren().setAll(out);
    }

    private static VBox section(String title, Node... children) {
        VBox section = new VBox(8, Ui.text(title, "text-sm font-medium"));
        section.getChildren().addAll(children);
        return section;
    }

    /** Two cards in a row, four from a window of 768, and more from 1280 when the section has that many. */
    private static CardGrid grid(List<WhResultsModel.Figure> figures, int widest) {
        CardGrid grid = new CardGrid(8, 2).from(768, 4);
        if (widest > 4) {
            grid.from(1280, widest);
        }
        for (WhResultsModel.Figure f : figures) {
            Stat stat = WhStyles.wrapping(new Stat(f.label(), f.value()).note(f.note()).tone(f.tone()));
            if (f.tid() != null) {
                stat.tid(f.tid());
            }
            grid.getChildren().add(stat);
        }
        return grid;
    }

    private static Node headCell(String title, String note) {
        VBox cell = new VBox(Ui.text(title, "text-xs font-medium"), Ui.text(note, "text-xs"));
        cell.setAlignment(Pos.TOP_RIGHT);
        return cell;
    }
}
